package dev.pampa.mycloudgallery.feature.integrations.picker

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import dev.pampa.mycloudgallery.feature.integrations.contract.IntegrationPorts
import dev.pampa.mycloudgallery.feature.integrations.provider.DeliveryPreparer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIssuer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounter
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.NoPreparation
import dev.pampa.mycloudgallery.feature.integrations.query.DateSlice
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationCategory
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChip
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.NoIntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.NoIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.QueryFilter
import dev.pampa.mycloudgallery.feature.integrations.query.QueryScope
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLimits
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers

// Fase 5B (P10, docs/fase5-progetto.md §2.7, D23, C17; E-H1, E-X1, E-X4, E-X6, E-X7): lo stato del selettore. Decide cosa si vede e quando
// qualcosa puo' uscire; non sa niente di Compose ne' di Android a parte gli URI.
//
// Il cammino di un media verso l'altra app:
//   1. il **cancello** (`EntryGate`): pronta e sbloccata, bloccata (prima lo sblocco, E-X7: finche' non c'e' non esiste nemmeno la griglia, ne' la
//      selezione), non pronta;
//   2. la **vista** della Libreria di adesso, senza i nascosti (E-H1): la griglia ne e' la copia; se cambia, la selezione perde cio' che non c'e' piu';
//   3. un **tocco**: scegliere e poi "Scegli", oppure il tocco su un solo elemento. Mai niente da solo (C17);
//   4. la **consegna** ([PickerDeliverer]): ricontrolla la vista e il cancello, i tetti, il NAS; solo allora nascono gli id dei solo-NAS;
//   5. il cancello **un'ultima volta**: se il blocco si e' richiuso durante le attese, niente esce e gli id si revocano.
//
// Cantiere 7 (Wave 2D): la griglia passa dal nucleo condiviso (`IntegrationQuery`) con le schede rapide (Recenti · Album · Preferiti · Video · Solo sul
// NAS), la barra di ricerca (il motore della Libreria, con i chip interpretati) e il filtro finale dei nascosti, che fallisce chiuso: una scelta piccola
// (una scheda, un album, una ricerca) si mostra solo dopo il filtro; la Libreria intera si mostra subito (la vista non ha i nascosti, E-H1) e il filtro la
// rifinisce a lotti. La consegna lo richiede comunque prima di creare gli id. La scelta attraversa le schede (si sceglie da "Video" e da "Preferiti").

/** Che cosa mostra il selettore. */
enum class PickerScreenState {
  /** Non ancora deciso: non si mostra niente. */
  CHECKING,

  /** L'app e' bloccata (E-X7): lo sblocco, e basta. Nessun media in composizione. */
  LOCKED,

  /** L'app non e' pronta (onboarding, famiglia, dispositivo): non si offre niente. */
  NOT_READY,

  /** CA-2 (Fase 10): questa versione e' stata fermata dal manifest: non si offre niente e si dice di aggiornare. */
  STOPPED,

  /** La griglia. */
  GRID,

  /** La consegna e' in corso (prove del NAS, creazione degli id): niente si tocca. */
  DELIVERING,
}

/** Lo stato del selettore. [items] e [selected] sono vuoti finche' non si e' nella griglia, e si svuotano appena l'app si blocca. */
class PickerUi(
  val screen: PickerScreenState = PickerScreenState.CHECKING,
  val items: PickerItems = PickerItems.Empty,
  val selected: Set<MediaId> = emptySet(),
  val notice: PickerNotice? = null,
  val unlocking: Boolean = false,
  val unlockFailed: Boolean = false,
  /** IN-10: perche' lo sblocco non e' riuscito, se lo si sa (annullato: nessuna frase; senza blocco schermo: cosa fare). */
  val unlockFailure: UnlockFailure? = null,
  /** "Rimuovi la posizione" acceso: l'avanzamento delle copie mentre si consegna (media fatti su totale, byte del media in corso). Null: niente da preparare. */
  val progress: PickerProgress? = null,
  /** Cantiere 7: la scheda rapida. */
  val category: IntegrationCategory = IntegrationCategory.RECENT,
  /** Cantiere 7: il testo della barra di ricerca. E' un dato dell'utente: mai nei log ([toString] non lo scrive). */
  val query: String = "",
  /** Cantiere 7: c'e' un motore di ricerca (la barra compare). */
  val searchAvailable: Boolean = false,
  /** Cantiere 7: una ricerca e' in corso. */
  val searching: Boolean = false,
  /** Cantiere 7: i chip interpretati dell'ultima ricerca (date, luoghi, tipi, persone). */
  val chips: List<IntegrationChip> = emptyList(),
  /** Cantiere 7: la scheda "Album" senza un album aperto: gli album (null = non ancora letti). */
  val albums: List<IntegrationAlbum>? = null,
  /** Cantiere 7: l'album aperto nella scheda "Album". */
  val album: IntegrationAlbum? = null,
) {
  fun copy(
    screen: PickerScreenState = this.screen,
    items: PickerItems = this.items,
    selected: Set<MediaId> = this.selected,
    notice: PickerNotice? = this.notice,
    unlocking: Boolean = this.unlocking,
    unlockFailed: Boolean = this.unlockFailed,
    unlockFailure: UnlockFailure? = this.unlockFailure,
    progress: PickerProgress? = this.progress,
    category: IntegrationCategory = this.category,
    query: String = this.query,
    searchAvailable: Boolean = this.searchAvailable,
    searching: Boolean = this.searching,
    chips: List<IntegrationChip> = this.chips,
    albums: List<IntegrationAlbum>? = this.albums,
    album: IntegrationAlbum? = this.album,
  ): PickerUi = PickerUi(
    screen, items, selected, notice, unlocking, unlockFailed, unlockFailure, progress, category, query, searchAvailable, searching, chips, albums, album,
  )

  /** La barra di ricerca ha del testo: la griglia mostra i risultati. */
  val searchActive: Boolean get() = query.isNotBlank()

  /** La scheda "Album" mostra l'elenco degli album (nessun album aperto, nessuna ricerca). */
  val showsAlbumList: Boolean get() = category == IntegrationCategory.ALBUMS && album == null && !searchActive

  override fun toString(): String = "PickerUi($screen, ${selected.size} scelti)"
}

/** Come finisce il selettore. */
sealed interface PickerOutcome {

  /** Gli URI scelti. [skipped]: quanti elementi non erano piu' disponibili. */
  class Deliver(val uris: List<Uri>, val skipped: Int) : PickerOutcome

  /** L'utente ha annullato (o l'app non e' pronta / e' rimasta bloccata): `RESULT_CANCELED`. */
  data object Cancel : PickerOutcome
}

class PickerViewModel(
  private val request: PickerRequest,
  private val gate: EntryGate,
  val library: IntegrationLibrary,
  private val issuer: DocumentIssuer?,
  authority: String,
  scope: CoroutineScope? = null,
  nasProbeDeadlineMs: Long = DocumentPolicy.NAS_PROBE_DEADLINE_MS,
  private val preparer: DeliveryPreparer = NoPreparation,
  /** Cantiere 7: il filtro finale dei nascosti (griglia, schede, ricerca, consegna). */
  hiddenMask: HiddenMask = HiddenMask { emptySet() },
  /** Cantiere 7: la ricerca della barra. */
  search: IntegrationSearch = NoIntegrationSearch,
  /** Cantiere 7: gli album della scheda "Album". */
  albums: IntegrationAlbums = NoIntegrationAlbums,
  /** Cantiere 7: quanto si aspetta dopo l'ultimo tasto prima di cercare. */
  private val searchDebounceMs: Long = SEARCH_DEBOUNCE_MS,
  /**
   * Wave A4: dove gira la scelta degli elementi (la vista intera e il filtro finale a lotti). Null: `Dispatchers.Default` nel selettore vero (senza [scope]),
   * il dispatcher dello scope dato nei test.
   */
  compute: CoroutineContext? = null,
) : ViewModel() {

  private val scope: CoroutineScope = scope ?: viewModelScope
  private val deliverer = PickerDeliverer(library, issuer, request, authority, nasProbeDeadlineMs, preparer, hiddenMask)

  /** Cantiere 7: il nucleo condiviso, con il cancello di questo selettore come secondo controllo. Wave A4: scelta e filtro fuori dal thread principale. */
  private val query = IntegrationQuery(library, hiddenMask, albums, search, compute ?: if (scope == null) Dispatchers.Default else EmptyCoroutineContext) {
    gate.decide()
  }

  private val filter = QueryFilter(images = request.images, videos = request.videos, localOnly = request.localOnly)

  private val _ui = MutableStateFlow(PickerUi())
  val ui: StateFlow<PickerUi> = _ui.asStateFlow()

  private val _outcome = MutableStateFlow<PickerOutcome?>(null)

  /** Quando non e' null il selettore ha finito: l'activity imposta il risultato e si chiude. */
  val outcome: StateFlow<PickerOutcome?> = _outcome.asStateFlow()

  val allowMultiple: Boolean get() = request.allowMultiple

  private var viewJob: Job? = null
  private var deliverJob: Job? = null
  private var loadingJob: Job? = null
  private var itemsJob: Job? = null

  /** Cantiere 7: il numero dell'ultima richiesta di elementi; una risposta di una richiesta vecchia (scheda cambiata, testo cambiato) si butta. */
  private var generation = 0L

  // --- Il cancello (E-X7) -----------------------------------------------------------------------------------------------

  /** Rilegge il cancello. Si chiama a ogni ritorno in primo piano: il blocco puo' essersi chiuso mentre si era altrove. */
  fun refreshGate() {
    if (_outcome.value != null) return
    apply(gate.decide())
  }

  private fun apply(decision: EntryDecision) {
    when (decision) {
      EntryDecision.ALLOWED -> enterGrid()
      EntryDecision.NEEDS_UNLOCK -> enter(PickerScreenState.LOCKED)
      EntryDecision.NOT_READY -> enter(PickerScreenState.NOT_READY)
      EntryDecision.STOPPED -> enter(PickerScreenState.STOPPED)
      EntryDecision.LOADING -> awaitLoaded()
    }
  }

  /**
   * IN-3: a processo freddo l'app sta ancora leggendo il suo stato (configurazione, impostazioni del blocco): non si decide e non si mostra niente,
   * si aspetta che l'abbia letto e allora si decide. Se l'attesa finisce senza risposta non si offre niente; il prossimo ritorno in primo piano riprova.
   */
  private fun awaitLoaded() {
    if (loadingJob?.isActive == true) return
    loadingJob = scope.launch {
      val decided = gate.decideAfterLoading()
      if (_outcome.value == null) apply(if (decided == EntryDecision.LOADING) EntryDecision.NOT_READY else decided)
    }
  }

  private fun enterGrid() {
    val screen = _ui.value.screen
    if (screen == PickerScreenState.GRID || screen == PickerScreenState.DELIVERING) return
    _ui.update { PickerUi(screen = PickerScreenState.GRID, searchAvailable = query.searchAvailable) }
    viewJob?.cancel()
    viewJob = scope.launch {
      library.items.view.collect { view ->
        // Un media che esce dalla vista (nascosto, sparito) esce anche dalla selezione (E-H1), subito.
        _ui.update { current ->
          if (!inGrid(current)) current else current.copy(selected = current.selected.filterTo(LinkedHashSet()) { view.viewIndexOf(it) >= 0 })
        }
        // IN-9: gli elementi della vista (con l'accesso parziale una parte dell'indice), non l'indice intero; Cantiere 7: della scheda, dell'album o della
        // ricerca, attraverso il nucleo condiviso.
        refresh(view, debounce = false)
      }
    }
  }

  // --- Schede, album e ricerca (Cantiere 7) -----------------------------------------------------------------------------

  /** Una scheda rapida: Recenti · Album · Preferiti · Video · Solo sul NAS. La scelta resta (si sceglie attraverso le schede). */
  fun selectCategory(category: IntegrationCategory) {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID) return
    if (state.category == category && state.album == null) return
    _ui.update { it.copy(category = category, album = null, albums = null, notice = null) }
    refresh(debounce = false)
  }

  /** Apre un album della scheda "Album". */
  fun openAlbum(album: IntegrationAlbum) {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID || state.category != IntegrationCategory.ALBUMS) return
    _ui.update { it.copy(album = album, items = PickerItems.Empty) }
    refresh(debounce = false)
  }

  /** Torna all'elenco degli album. */
  fun closeAlbum() {
    if (_ui.value.album == null) return
    _ui.update { it.copy(album = null) }
    refresh(debounce = false)
  }

  /** Il testo della barra di ricerca e' cambiato: si cerca dopo una breve pausa (non a ogni tasto). */
  fun updateQuery(text: String) {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID || !state.searchAvailable) return
    val clipped = text.take(IntegrationQuery.MAX_QUERY_CHARS)
    if (clipped == state.query) return
    _ui.update { it.copy(query = clipped, searching = clipped.isNotBlank(), chips = if (clipped.isBlank()) emptyList() else it.chips) }
    refresh(debounce = clipped.isNotBlank())
  }

  /** Svuota la barra di ricerca: si torna alla scheda. */
  fun clearQuery() = updateQuery("")

  /**
   * Ricalcola gli elementi della griglia per lo stato di adesso, attraverso il nucleo condiviso. Una richiesta nuova rende vecchie le precedenti
   * ([generation]): una risposta lenta di una scheda lasciata non sovrascrive mai quella nuova.
   */
  private fun refresh(view: TimelineView = library.items.view.value, debounce: Boolean) {
    itemsJob?.cancel()
    val mine = ++generation
    itemsJob = scope.launch {
      if (debounce) delay(searchDebounceMs)
      val state = _ui.value
      if (!inGrid(state)) return@launch
      when {
        state.searchActive -> {
          val found = query.search(state.query, scopeOf(state), filter, view)
          publish(mine, view, found.selection.indices, chips = found.chips)
        }
        state.showsAlbumList -> {
          val albums = query.albums()
          publish(mine, view, IntArray(0), albums = albums)
        }
        else -> {
          val selection = query.select(scopeOf(state), view, DateSlice.All, filter)
          // Una scelta piccola si mostra solo dopo il filtro finale; la Libreria intera subito (la vista non ha i nascosti) e poi rifinita a lotti.
          if (selection.size > SYNC_MASK_LIMIT) publish(mine, view, selection.indices)
          publish(mine, view, query.visible(selection).indices)
        }
      }
    }
  }

  /** Pubblica gli elementi di una richiesta, se e' ancora l'ultima e si e' ancora nella griglia; toglie dalla scelta cio' che adesso e' nascosto. */
  private suspend fun publish(
    mine: Long,
    view: TimelineView,
    positions: IntArray,
    chips: List<IntegrationChip> = emptyList(),
    albums: List<IntegrationAlbum>? = null,
  ) {
    if (mine != generation) return
    val hiddenSelected = query.hiddenAmong(_ui.value.selected)
    if (mine != generation) return
    val items = PickerItems.ofPositions(view.snapshot, positions, request)
    _ui.update { current ->
      if (!inGrid(current)) {
        current
      } else {
        current.copy(
          items = items,
          selected = current.selected.filterTo(LinkedHashSet()) { view.viewIndexOf(it) >= 0 && it !in hiddenSelected },
          chips = chips,
          searching = false,
          albums = albums ?: current.albums.takeIf { current.showsAlbumList },
        )
      }
    }
  }

  private fun scopeOf(state: PickerUi): QueryScope = state.album?.let { QueryScope.Album(it.key) } ?: QueryScope.of(state.category)

  private fun inGrid(state: PickerUi): Boolean = state.screen == PickerScreenState.GRID || state.screen == PickerScreenState.DELIVERING

  /** Bloccata o non pronta: **niente** della Libreria resta nello stato (ne' la griglia, ne' la selezione), e ogni consegna in corso si ferma. */
  private fun enter(screen: PickerScreenState) {
    val current = _ui.value
    if (current.screen == screen) return
    viewJob?.cancel()
    deliverJob?.cancel()
    itemsJob?.cancel()
    generation++
    _ui.value = PickerUi(
      screen = screen,
      unlockFailed = current.unlockFailed && screen == PickerScreenState.LOCKED,
      unlockFailure = current.unlockFailure.takeIf { screen == PickerScreenState.LOCKED },
    )
    IntegrationCounters.add(if (screen == PickerScreenState.LOCKED) IntegrationCounter.PICKER_LOCKED else IntegrationCounter.PICKER_NOT_READY)
  }

  /** Lo sblocco sta per partire: falso se non si e' bloccati o ce n'e' gia' uno in corso. */
  fun beginUnlock(): Boolean {
    val current = _ui.value
    if (current.screen != PickerScreenState.LOCKED || current.unlocking) return false
    _ui.value = current.copy(unlocking = true, unlockFailed = false, unlockFailure = null)
    return true
  }

  /** Lo sblocco e' finito. Dopo un `true` si rilegge il cancello: deve rispondere `ALLOWED`, altrimenti lo sblocco non vale. */
  fun endUnlock(success: Boolean, failure: UnlockFailure? = null) {
    _ui.update { it.copy(unlocking = false) }
    if (success) refreshGate()
    if (!success || _ui.value.screen == PickerScreenState.LOCKED) _ui.update { it.copy(unlockFailed = true, unlockFailure = failure) }
  }

  // --- La scelta --------------------------------------------------------------------------------------------------------

  /**
   * Un tocco su un elemento: sceglie, non consegna (R8 della revisione di sicurezza 5B). Senza `EXTRA_ALLOW_MULTIPLE` la scelta e' una sola (un
   * altro tocco la sostituisce, lo stesso la toglie); con, aggiunge o toglie dalla selezione. In tutti e due i casi esce solo con "Scegli" ([confirm]):
   * un tocco che arriva attraverso una sovrapposizione di un'altra app non consegna piu' una foto dell'utente da solo.
   */
  fun onTap(id: MediaId) {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID) return
    if (!request.allowMultiple) {
      _ui.update { it.copy(selected = if (id in it.selected) emptySet() else setOf(id), notice = null) }
      return
    }
    if (id in state.selected) {
      _ui.update { it.copy(selected = it.selected - id, notice = null) }
      return
    }
    // Con "Rimuovi la posizione" acceso ogni scelta e' una copia da preparare: il tetto e' quello di "Condividi" (100).
    val maxItems = if (preparer.removeLocation()) minOf(DocumentPolicy.MAX_PICKED_ITEMS, ShareLimits.MAX_ITEMS) else DocumentPolicy.MAX_PICKED_ITEMS
    if (state.selected.size >= maxItems) {
      IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
      _ui.update { it.copy(notice = PickerNotice.TooMany(maxItems)) }
      return
    }
    if (isNasOnly(state, id)) {
      val count = state.selected.count { isNasOnly(state, it) }
      if (count >= DocumentPolicy.MAX_NAS_ONLY_ITEMS) {
        IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
        _ui.update { it.copy(notice = PickerNotice.TooManyNasOnly(count + 1, 0L)) }
        return
      }
    }
    _ui.update { it.copy(selected = it.selected + id, notice = null) }
  }

  /**
   * Applica una selezione aggiornata da trascinamento (`fluidDragSelection`, Fase 3) rispettando gli stessi tetti di [onTap]
   * (massimo elementi, massimo solo-NAS, ordine di inserimento).
   */
  fun applySelection(desired: Set<MediaId>) {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID || !request.allowMultiple) return
    if (desired == state.selected) return
    val maxItems = if (preparer.removeLocation()) minOf(DocumentPolicy.MAX_PICKED_ITEMS, ShareLimits.MAX_ITEMS) else DocumentPolicy.MAX_PICKED_ITEMS
    val next = LinkedHashSet<MediaId>()
    var nasCount = 0
    var notice: PickerNotice? = null
    // Mantiene gli elementi ancora scelti nell'ordine precedente, poi aggiunge i nuovi nell'ordine del trascinamento.
    for (id in state.selected) {
      if (id in desired && state.items.snapshot.indexOf(id) >= 0) {
        next += id
        if (isNasOnly(state, id)) nasCount++
      }
    }
    for (id in desired) {
      if (id in next) continue
      if (state.items.snapshot.indexOf(id) < 0) continue
      if (next.size >= maxItems) {
        if (notice == null) {
          if (state.notice !is PickerNotice.TooMany) IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
          notice = PickerNotice.TooMany(maxItems)
        }
        break
      }
      if (isNasOnly(state, id)) {
        if (nasCount >= DocumentPolicy.MAX_NAS_ONLY_ITEMS) {
          if (notice == null) {
            if (state.notice !is PickerNotice.TooManyNasOnly) IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
            notice = PickerNotice.TooManyNasOnly(nasCount + 1, 0L)
          }
          continue
        }
        nasCount++
      }
      next += id
    }
    _ui.update { it.copy(selected = next, notice = notice) }
  }

  /** "Scegli": consegna la selezione. */
  fun confirm() {
    val state = _ui.value
    if (state.screen != PickerScreenState.GRID || state.selected.isEmpty()) return
    deliver(state.selected)
  }

  fun dismissNotice() {
    _ui.update { it.copy(notice = null) }
  }

  /**
   * "Annulla" mentre si preparano le copie senza posizione (un video solo-NAS puo' volerci un po'): la preparazione si ferma, le copie fatte si tolgono,
   * e si torna alla griglia con la scelta com'era. Niente e' stato consegnato.
   */
  fun cancelDelivery() {
    if (_ui.value.screen != PickerScreenState.DELIVERING) return
    deliverJob?.cancel()
    _ui.update { it.copy(screen = PickerScreenState.GRID, progress = null) }
  }

  /** L'utente annulla (chiude, indietro): una consegna in corso si ferma e non lascia id (E-X4). */
  fun cancel() {
    deliverJob?.cancel()
    viewJob?.cancel()
    loadingJob?.cancel()
    itemsJob?.cancel()
    if (_outcome.value == null) {
      IntegrationCounters.add(IntegrationCounter.PICKER_CANCELLED)
      _outcome.value = PickerOutcome.Cancel
    }
  }

  // --- La consegna ------------------------------------------------------------------------------------------------------

  private fun deliver(ids: Set<MediaId>) {
    if (deliverJob?.isActive == true || _outcome.value != null) return
    // Niente esce senza lo sblocco: il cancello si rilegge al momento del tocco.
    if (gate.decide() != EntryDecision.ALLOWED) {
      refreshGate()
      return
    }
    _ui.update { it.copy(screen = PickerScreenState.DELIVERING, notice = null, progress = null) }
    deliverJob = scope.launch {
      val delivery = try {
        deliverer.prepare(ids) { progress -> _ui.update { if (it.screen == PickerScreenState.DELIVERING) it.copy(progress = progress) else it } }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        PickerDelivery.Refused(PickerNotice.NothingAvailable)
      }
      when (delivery) {
        is PickerDelivery.Refused -> _ui.update { current ->
          // Se e' un file solo a fermare la consegna (la posizione non si toglie) si toglie dalla scelta: gli altri si consegnano con un altro "Scegli".
          val culprit = delivery.culprit
          current.copy(
            screen = PickerScreenState.GRID,
            notice = delivery.notice,
            progress = null,
            selected = if (culprit != null) current.selected - culprit else current.selected,
          )
        }
        is PickerDelivery.Ready -> {
          // L'ultimo cancello: il blocco puo' essersi richiuso durante le attese. Niente esce, e gli id appena creati si revocano.
          if (gate.decide() != EntryDecision.ALLOWED) {
            revoke(delivery.minted)
            refreshGate()
          } else {
            _outcome.value = PickerOutcome.Deliver(delivery.uris, delivery.skipped)
          }
        }
      }
    }
  }

  private fun revoke(ids: List<DocumentId>) {
    if (ids.isNotEmpty()) issuer?.revoke(ids)
  }

  private fun isNasOnly(state: PickerUi, id: MediaId): Boolean {
    // Cantiere 7: la scelta attraversa le schede (e l'elenco degli album non ha celle): si guarda l'indice della vista, non solo la scheda.
    val snapshot = if (state.items.size > 0) state.items.snapshot else library.items.view.value.snapshot
    val index = snapshot.indexOf(id)
    return index >= 0 && !snapshot.hasFlag(index, CellFlags.ON_PHONE) && snapshot.nasRefAt(index) != null
  }

  companion object {

    /** La fabbrica che legge le porte installate (le activity le crea il sistema: non si iniettano). */
    fun factory(request: PickerRequest, authority: String): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        PickerViewModel(
          request = request,
          gate = object : EntryGate {
            override fun decide(): EntryDecision = IntegrationPorts.entryGate.decide()

            override suspend fun decideAfterLoading(timeoutMs: Long): EntryDecision = IntegrationPorts.entryGate.decideAfterLoading(timeoutMs)
          },
          library = PickerPorts.library,
          issuer = IntegrationPorts.documents as? DocumentIssuer,
          authority = authority,
          preparer = PickerPorts.preparer,
          hiddenMask = PickerPorts.hiddenMask,
          search = PickerPorts.search,
          albums = PickerPorts.albums,
        )
      }
    }

    /** Cantiere 7: la pausa dopo l'ultimo tasto prima di cercare. */
    const val SEARCH_DEBOUNCE_MS: Long = 250L

    /** Cantiere 7: fino a quanti elementi una scelta si mostra solo dopo il filtro finale dei nascosti (oltre: subito, poi rifinita). */
    const val SYNC_MASK_LIMIT: Int = 2_000
  }
}
