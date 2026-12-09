package dev.pampa.mycloudgallery.feature.albums.choose

import dev.pampa.mycloudgallery.core.albums.contract.AddOutcome
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.AlbumOp
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.CreateOutcome
import dev.pampa.mycloudgallery.core.albums.contract.EditOutcome
import dev.pampa.mycloudgallery.core.albums.contract.SharePlanOutcome
import dev.pampa.mycloudgallery.core.albums.contract.ShareRunner
import dev.pampa.mycloudgallery.core.albums.contract.SharedAlbums
import dev.pampa.mycloudgallery.core.albums.contract.SharedState
import dev.pampa.mycloudgallery.core.albums.contract.TitleProblem
import dev.pampa.mycloudgallery.core.library.contract.VisibleMedia
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.ShareLevel
import dev.pampa.mycloudgallery.feature.albums.contract.AddToAlbumRequest
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumMessage
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumScreensClock
import dev.pampa.mycloudgallery.feature.albums.contract.WhyBlocked
import dev.pampa.mycloudgallery.feature.albums.share.ShareSheetController
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// "AGGIUNGI AD ALBUM" (Fase 7, P10; docs/fase7-progetto.md D35, D12, D22, §2.1 "Aggiunta", E-SH9): la scelta dell'album per dei media, da ogni
// punto d'ingresso (selezione in Libreria, viewer, Cerca, condivisione in arrivo). Offre i miei album manuali e i condivisi dove la tabella
// mi lascia aggiungere, piu' "Nuovo album" e "Nuovo album condiviso".
//  - su un album **personale** i media entrano subito (voci `item:` con impronta, nessun file toccato);
//  - su un album **condiviso** si apre sempre il foglio di conferma di D12, col conteggio (mai un'aggiunta diretta).
//
// **Nascosti** (D22, C27): fuori dai Nascosti un nascosto non si offre mai. I media arrivano da chi chiama (la selezione, il viewer), e qui
// passano comunque da `VisibleMedia` prima di contare e di aggiungere; senza quella porta non se ne offre nessuno (fallisce chiuso). Dai
// Nascosti ([AddToAlbumRequest.fromHidden]) l'album riceve il media ma non lo mostra finche' e' nascosto. Il foglio non mostra mai miniature
// dei media da aggiungere: solo il numero, e le copertine degli album (che vengono da `Albums`, senza nascosti).
//
// Wave 2C, **a prova di doppio tocco**:
//  - una scrittura alla volta ([writing], atomica: il secondo tocco arrivato prima che la schermata veda "occupato" non fa niente);
//  - "Nuovo album" e' **idempotente** per questo foglio: l'album nato da qui ([created]) si riusa se l'aggiunta delle foto fallisce e l'utente riprova (anche con
//    un altro titolo: si rinomina), mai un secondo album uguale;
//  - gli errori recuperabili (memoria piena, album sparito, niente da aggiungere) lasciano com'erano la scelta dei media e il titolo scritto: si riprova senza
//    rifare niente;
//  - l'elenco e gli ascolti vivono in un ambito figlio ([own]) che [close] chiude quando il foglio passa a un'altra richiesta: niente collettori dimenticati.
//    Le scritture invece restano nell'ambito di chi ospita (non si interrompono a meta' chiudendo il foglio).

/** Dove sono finiti i media. */
sealed interface AddResult {
  /** In un album personale: [added] nuovi, [alreadyThere] gia' elementi. */
  data class Added(val album: AlbumId, val added: Int, val alreadyThere: Int) : AddResult

  /** Il foglio di conferma di un album condiviso e' partito: la schermata porta alla pagina dell'album. */
  data class Sharing(val album: AlbumId) : AddResult
}

data class AddToAlbumUi(
  /** Quanti media si aggiungono (senza nascosti, salvo dai Nascosti). */
  val count: Int = 0,
  /** Gli album dove si puo' aggiungere, nell'ordine dell'elenco. */
  val choices: List<Album> = emptyList(),
  val busy: Boolean = false,
  val result: AddResult? = null,
  val message: AlbumMessage? = null,
  /** Il titolo di "Nuovo album" non va bene. */
  val titleProblem: TitleProblem? = null,
  val ready: Boolean = false,
)

class AddToAlbumController(
  private val request: AddToAlbumRequest,
  private val albums: Albums,
  private val shared: SharedAlbums,
  private val visible: VisibleMedia?,
  runner: ShareRunner,
  clock: AlbumScreensClock,
  private val scope: CoroutineScope,
) {
  /** Il foglio di conferma dell'aggiunta a un album condiviso (D12). Le sue scritture vivono nell'ambito di chi ospita. */
  val share: ShareSheetController = ShareSheetController(runner, clock, scope)

  /** Wave 2C: l'ambito dell'elenco e degli ascolti di questo foglio, figlio di [scope]: [close] lo chiude senza toccare le scritture in corso. */
  private val own = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

  private data class Local(val busy: Boolean = false, val result: AddResult? = null, val message: AlbumMessage? = null, val titleProblem: TitleProblem? = null)

  private val offered = MutableStateFlow<List<MediaId>?>(null)
  private val local = MutableStateFlow(Local())

  /** Wave 2C: una scrittura alla volta (aggiunta, nuovo album, nuovo condiviso). Atomica: vale anche per due tocchi nello stesso fotogramma. */
  private val writing = AtomicBoolean(false)

  /** Wave 2C: [start] una volta sola, anche se la schermata lo chiama due volte prima che i media offerti siano pronti. */
  private val started = AtomicBoolean(false)

  /** Wave 2C: l'album manuale gia' nato da questo foglio: un nuovo tentativo dopo un errore lo riusa invece di crearne un altro. */
  @Volatile private var created: AlbumId? = null

  val ui: StateFlow<AddToAlbumUi> = combine(offered, albums.all, local) { media, list, loc ->
    if (media == null) {
      AddToAlbumUi()
    } else {
      AddToAlbumUi(media.size, list.albums.filter { canAdd(it) }, loc.busy, loc.result, loc.message, loc.titleProblem, ready = true)
    }
  }.stateIn(own, SharingStarted.Eagerly, AddToAlbumUi())

  /** I media offerti: i nascosti non si offrono fuori dai Nascosti (D22); senza la porta della visibilita' non se ne offre nessuno. */
  fun start() {
    if (offered.value != null || !started.compareAndSet(false, true)) return
    own.launch {
      val ids = request.media.distinct()
      offered.value = if (request.fromHidden) {
        ids
      } else {
        val ok = visible?.visible(ids).orEmpty()
        ids.filter { it in ok }
      }
      // P13: l'album scelto prima (la condivisione in arrivo): si aggiunge li', con le stesse regole di un tocco sull'elenco (un condiviso apre la
      // conferma col conteggio, D12). Un album che non c'e' piu' o che non riceve: resta l'elenco, e l'utente sceglie.
      request.album?.let { preset -> albums.all.value.albums.firstOrNull { it.id == preset }?.takeIf(::canAdd)?.let(::add) }
    }
  }

  /** Wave 2C: il foglio non serve piu' (un'altra richiesta, la schermata chiusa): l'elenco smette di ascoltare. Le scritture gia' partite finiscono. */
  fun close() {
    own.cancel()
  }

  /** Un album manuale e' sempre mio; uno smart non riceve media a mano da qui; un condiviso solo se la tabella mi lascia aggiungere. */
  private fun canAdd(album: Album): Boolean = when (album) {
    is Album.Manual -> true
    is Album.Smart -> false
    is Album.Shared -> album.state == SharedState.ACTIVE && shared.allowed(album.id, AlbumOp.ADD_MEDIA)
  }

  /**
   * Wave 2C: comincia una scrittura se nessun'altra e' in corso (falso: il tocco non fa niente). Il segno "occupato" della schermata arriva nello stesso
   * istante.
   */
  private fun begin(media: List<MediaId>, clearTitle: Boolean): Boolean {
    if (media.isEmpty() || !writing.compareAndSet(false, true)) return false
    local.update { if (clearTitle) it.copy(busy = true, message = null, titleProblem = null) else it.copy(busy = true, message = null) }
    return true
  }

  /** La scrittura e' finita (bene o male): un altro tocco vale di nuovo. */
  private fun end(change: (Local) -> Local) {
    local.update { change(it).copy(busy = false) }
    writing.set(false)
  }

  /** Aggiunge i media offerti a [album]: personale subito, condiviso con il foglio di conferma. */
  fun add(album: Album) {
    val media = offered.value.orEmpty()
    if (!begin(media, clearTitle = false)) return
    scope.launch {
      // R-1 (review generale): l'aggiunta scrive il registro dei dati personali (`FilePersonalLedger.save`), che con la memoria piena lancia `IOException`; da questo ambito
      // chiudeva l'app e lasciava "occupato" per sempre. Ora e' un messaggio ("Non salvato: la memoria del telefono e' piena") e **niente e' cambiato davvero**, nemmeno in
      // memoria: `LedgerPersonalStore.setAll` e' tutto o niente (K3b, OA-11), quindi il messaggio e' vero e riprovare e' sicuro.
      val out = try {
        albums.add(album.id, media)
      } catch (e: CancellationException) {
        end { it }
        throw e
      } catch (e: IOException) {
        end { it.copy(message = AlbumMessage.NotSaved) }
        return@launch
      }
      when (out) {
        is AddOutcome.Added -> end { it.copy(result = AddResult.Added(album.id, out.added, out.alreadyThere)) }
        is AddOutcome.NeedsShareConfirmation, is AddOutcome.Blocked -> {
          end { it }
          share.onAddOutcome(out)
        }
        is AddOutcome.NothingToAdd -> end { it.copy(message = AlbumMessage.NothingToAdd(out.excluded)) }
        is AddOutcome.NotAllowed -> end { it.copy(message = AlbumMessage.NotAllowed) }
        AddOutcome.NotFound -> end { it.copy(message = AlbumMessage.NotFound) }
      }
    }
  }

  /**
   * "Nuovo album": un album manuale con questi media. Wave 2C: **un album solo** per foglio. Se l'album e' nato ma le foto non sono entrate (memoria piena,
   * un esito che non e' "aggiunte"), riprovare riusa lo stesso album (rinominato se l'utente ha cambiato il titolo) e aggiunge le foto li'.
   */
  fun addToNewAlbum(title: String) {
    val media = offered.value.orEmpty()
    if (!begin(media, clearTitle = true)) return
    scope.launch {
      try {
        val reused = created
        val first = existingOrNew(title) ?: return@launch
        val firstOut = albums.add(first, media)
        val (target, out) = if (firstOut == AddOutcome.NotFound && first == reused) {
          // L'album nato dal tentativo di prima e' sparito (eliminato altrove): se ne crea uno nuovo, nello stesso tocco.
          created = null
          val fresh = createNew(title) ?: return@launch
          fresh to albums.add(fresh, media)
        } else {
          first to firstOut
        }
        when (out) {
          is AddOutcome.Added -> end { it.copy(result = AddResult.Added(target, out.added, out.alreadyThere)) }
          is AddOutcome.NothingToAdd -> end { it.copy(message = AlbumMessage.NothingToAdd(out.excluded)) }
          is AddOutcome.NotAllowed -> end { it.copy(message = AlbumMessage.NotAllowed) }
          AddOutcome.NotFound -> {
            // L'album appena nato e' gia' sparito: il prossimo tentativo ne crea uno nuovo.
            created = null
            end { it.copy(message = AlbumMessage.NotFound) }
          }
          is AddOutcome.NeedsShareConfirmation, is AddOutcome.Blocked -> end { it.copy(message = AlbumMessage.NotDone) }
        }
      } catch (e: CancellationException) {
        end { it }
        throw e
      } catch (e: IOException) {
        // R-1: stessa causa dell'aggiunta (memoria piena nel registro dei dati personali): un messaggio, mai la chiusura dell'app.
        // Se l'album era nato ma le foto no, l'album resta (vuoto) e il prossimo tentativo lo riusa ([created]): mai un secondo album.
        end { it.copy(message = AlbumMessage.NotSaved) }
      }
    }
  }

  /**
   * L'album dove mettere le foto di "Nuovo album": quello gia' nato da questo foglio (con il titolo di adesso), o uno nuovo. Null se non si puo' (titolo che
   * non va, nessun NAS): lo stato lo dice gia'.
   */
  private suspend fun existingOrNew(title: String): AlbumId? {
    created?.let { id ->
      val current = albums.all.value.albums.firstOrNull { it.id == id }
      if (current == null || current.title == title.trim()) return id
      return when (val renamed = albums.rename(id, title)) {
        EditOutcome.Done -> id
        is EditOutcome.Invalid -> {
          end { it.copy(titleProblem = renamed.problem) }
          null
        }
        // L'album non c'e' piu' (o non si puo' rinominare): se ne crea uno nuovo.
        else -> {
          created = null
          createNew(title)
        }
      }
    }
    return createNew(title)
  }

  private suspend fun createNew(title: String): AlbumId? = when (val made = albums.create(title, AlbumKind.MANUAL, null)) {
    is CreateOutcome.Created -> made.id.also { created = it }
    is CreateOutcome.Invalid -> {
      end { it.copy(titleProblem = made.problem) }
      null
    }
    CreateOutcome.RulesTooLong, CreateOutcome.Unavailable -> {
      end { it.copy(message = AlbumMessage.Blocked(WhyBlocked.NO_NAS)) }
      null
    }
  }

  /** "Nuovo album condiviso": il piano di un album nuovo con questi media (livello di partenza Q2, nascosti lasciati fuori, Q3). */
  fun addToNewSharedAlbum(title: String) {
    val media = offered.value.orEmpty()
    if (!begin(media, clearTitle = true)) return
    scope.launch {
      val out = try {
        shared.create(title, ShareLevel.DEFAULT, media)
      } catch (e: CancellationException) {
        end { it }
        throw e
      } catch (e: IOException) {
        // Wave 2C: come l'aggiunta (R-1): un messaggio, il titolo scritto resta, si puo' riprovare.
        end { it.copy(message = AlbumMessage.NotSaved) }
        return@launch
      }
      if (out is SharePlanOutcome.InvalidTitle) {
        end { it.copy(titleProblem = out.problem) }
      } else {
        end { it }
        share.onSharePlan(out)
      }
    }
  }

  fun dismissMessage() = local.update { it.copy(message = null, titleProblem = null) }

  /** Il foglio e' partito: l'album a cui e' stato avviato lo condivide, e la schermata porta alla sua pagina. */
  fun onShareStarted(album: AlbumId) = local.update { it.copy(result = AddResult.Sharing(album)) }
}
