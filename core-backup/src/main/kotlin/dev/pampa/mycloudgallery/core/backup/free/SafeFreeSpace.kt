package dev.pampa.mycloudgallery.core.backup.free

import dev.pampa.mycloudgallery.core.backup.contract.BackupClock
import dev.pampa.mycloudgallery.core.backup.contract.BackupFence
import dev.pampa.mycloudgallery.core.backup.contract.BackupGate
import dev.pampa.mycloudgallery.core.backup.contract.BackupGateState
import dev.pampa.mycloudgallery.core.backup.contract.BackupStore
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpace
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceBlock
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceItem
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceKind
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpacePlan
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRules
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunId
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.GuardReport
import dev.pampa.mycloudgallery.core.backup.contract.GuardScope
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmation
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmationCheck
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmationRules
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhonePlanHash
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRowNow
import dev.pampa.mycloudgallery.core.backup.contract.PrivateCopyGuardian
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.TrashBatch
import dev.pampa.mycloudgallery.core.backup.contract.TrashItem
import dev.pampa.mycloudgallery.core.backup.contract.TrashMode
import dev.pampa.mycloudgallery.core.backup.contract.TrashOutcome
import dev.pampa.mycloudgallery.core.backup.contract.VersionKeeper
import dev.pampa.mycloudgallery.core.backup.safety.NasRereader
import dev.pampa.mycloudgallery.core.backup.safety.PhoneCopyReader
import dev.pampa.mycloudgallery.core.backup.safety.PhoneReread
import dev.pampa.mycloudgallery.core.backup.safety.Reread
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.NasAreaLookup
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * **"Libera spazio"** (Fase 5B, P9; `docs/fase5-progetto.md` §2.5, D21, D22, D31, E-B8, E-B9, E-B14, E-B22, E-S11, L39): l'unico flusso
 * dell'app che toglie copie dal telefono. **Nessun media lascia il telefono se la sua copia sul NAS non e' stata riletta per intero, qui e
 * da poco**: un hash dell'indice o un timbro non bastano (F4-D8, L28).
 *
 * I passi (uno per metodo del contratto [FreeSpace]):
 * 1. [plan]: dal **catalogo locale** ([FreeSpaceCatalog]) le copie del telefono liberabili, con gli esclusi per motivo ([FreeSpaceEvaluator]).
 *    Non legge il NAS (E-S11): il NAS fa solo da cancello, puo' togliere un elemento, mai aggiungerlo. Di default tutto il sicuro tranne
 *    gli ultimi 30 giorni (Q9);
 * 2. [verify]: la conferma ([PhoneConfirmation]) si controlla contro il piano che l'utente ha visto (impronta, 10 minuti, due tocchi per
 *    "Libera subito") e il giro prende solo i suoi elementi che il piano **ricalcolato adesso** ha ancora identici (LS-13: mai uno in piu');
 *    poi il giro si scrive nel diario ([FreeSpaceDiary]), con l'istante monotono e il conteggio dei riavvii (la validita');
 * 3. il guardiano ([PrivateCopyGuardian]) per i media con la sola copia comune (D9, E-B14); quelli che non riescono escono;
 * 4. la **verifica sul momento**: ogni copia privata da proteggere riletta per intero ([NasRereader]: SHA-256 adesso, timbro uguale prima e
 *    dopo), lo SHA-256 letto passato al catalogo ([FreeSpaceCatalog.markVerified], E-B8); una copia che non torna fa uscire l'elemento.
 *    Poi **il file del telefono si rilegge per intero** (1.1.1, P1; [PhoneCopyReader]): deve avere lo SHA-256 della versione verificata. Il timbro
 *    uguale non lo prova: un video letto senza il permesso della posizione arriva con il luogo cancellato, stessa dimensione e stessa data, e fino
 *    alla 1.1.0 quella copia e' finita sul NAS come verificata. Vale per ogni media. Diverso, illeggibile, senza permesso: resta sul telefono;
 * 5. [nextBatch]: **subito prima di ogni dialogo**, il timbro di ogni copia riletta (`stat`) e la riga del telefono (stessa riga, stesso
 *    timbro: un file modificato sul telefono e' una versione nuova, non al sicuro); un lotto di al massimo 2.000 elementi scritto nel diario
 *    come `IN_DIALOG` **prima** di arrivare alla UI;
 * 6. [recordOutcome]: cio' che Android ha confermato diventa `FREED` (il diario lo sa prima della lettura del telefono); un esito
 *    sconosciuto (app uccisa durante il dialogo) si risolve **solo con una prova**: la riga non c'e' piu' = liberata, c'e' = rimasta,
 *    altrimenti "in dubbio" finche' la lettura del telefono non lo dice. Mai un elemento dato per liberato senza prova.
 *
 * **La validita'** (D21, D31): un giro vale [FreeSpaceRules.VERIFICATION_VALID_MS] di orologio **monotono** dal suo inizio e solo nello
 * stesso avvio del telefono ([BootCounter]); se il conteggio dei riavvii non si legge, solo nello stesso processo. Mai l'orologio del
 * telefono; l'ora del NAS solo per l'istante scritto nel catalogo. Scaduto o riavviato: il giro e' `EXPIRED` e si rifa' dal piano.
 *
 * **Scritture sul telefono: nessuna.** Il telefono si legge soltanto ([PhoneBytes]); l'unico effetto e' un [TrashBatch] che la UI traduce nel
 * dialogo di sistema (`createTrashRequest`, o `createDeleteRequest` per "Libera subito"). **Sul NAS: solo letture** (il guardiano scrive
 * con le sue primitive in sola aggiunta).
 *
 * Nessuna eccezione per un errore del NAS o del telefono: il giro si ferma con il suo motivo. La morte del processo (un `Error`) non si
 * cattura mai: si riparte dal diario.
 */
class SafeFreeSpace(
  private val catalog: FreeSpaceCatalog,
  private val diary: FreeSpaceDiary,
  backupStore: BackupStore,
  versions: VersionKeeper,
  private val guardian: PrivateCopyGuardian,
  reader: NasMediaReader,
  private val phone: PhoneBytes,
  private val gate: BackupGate,
  private val clock: BackupClock,
  private val boot: BootCounter,
  /** L'account del dispositivo (proprietario dei media "miei"), null = nessuno. */
  private val account: () -> AccountId?,
  /** L'area privata del proprietario (`LocalDeviceProfile.privateShare`), null = nessuna. */
  private val privateShare: () -> String?,
  private val areas: () -> NasAreaLookup,
  /** D13: la recinzione del telefono (solo debug, account di prova); null = nessuna. */
  private val fence: BackupFence? = null,
  /** Android 11+: senza `createTrashRequest`/`createDeleteRequest` "Libera spazio" non esiste (D14). */
  private val systemDialogs: () -> Boolean = { true },
  /**
   * LS-11 della verifica funzionale 5B: l'ora del NAS vive solo in memoria e la mette la prima sessione SMB del processo. Senza, [verify] prova a
   * raggiungere il NAS (`:app`: una sessione sull'area privata, nessun file letto) prima di dire "il NAS non risponde": a casa, appena aperta
   * l'app, la verifica diceva "NAS non raggiungibile" solo perche' nessuno l'aveva ancora contattato.
   */
  private val reachNas: suspend () -> Unit = {},
  /** Il fuso per "oggi" (Q9); l'istante e' sempre l'ora del NAS. */
  zone: ZoneId = ZoneId.systemDefault(),
  /** Oggi, per i filtri "ultimi 30 giorni" e "piu' vecchi di un anno": dall'ora del NAS, mai dall'orologio del telefono. */
  private val today: () -> LocalDate? = { clock.nasNowMs()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } },
  purpose: Purpose = Purpose.BACKGROUND,
  private val pageSize: Int = DEFAULT_PAGE_SIZE,
  /** Dove si rilegge il telefono: `:app` ci mette un dispatcher di lavoro. */
  phoneReadContext: () -> CoroutineContext = { EmptyCoroutineContext },
) : FreeSpace {

  init {
    require(pageSize > 0) { "Pagina fuori misura." }
  }

  private val mutex = Mutex()

  /**
   * Chi scrive il giro nel diario e chi lo chiude passano di qui, uno alla volta e solo per il tempo di una scrittura: mai durante una lettura. Cosi'
   * "Annulla" vale subito anche con [mutex] preso da una rilettura lunga.
   */
  private val diaryDoor = Mutex()
  private val rules = FreeSpaceEvaluator(backupStore, versions)
  private val rereader = NasRereader(reader, purpose)
  private val phoneReader = PhoneCopyReader(phone, phoneReadContext)

  /**
   * I giri cominciati da questo processo e la loro validita': senza il conteggio dei riavvii (o con un diario che non conserva la validita')
   * la verifica vale solo qui.
   */
  private val liveRuns = HashMap<Long, FreeValidity>()

  /**
   * Cio' che questo processo ha scritto nel diario, per intero. Un diario che non conserva i campi facoltativi ([FreeItemRecord]: la riga e
   * il timbro del telefono, le copie rilette di tutte le versioni) li perde solo alla morte del processo: da li' il giro non va piu' avanti
   * (fallisce chiuso), ma la traccia delle righe consegnate ad Android resta.
   */
  private val written = ConcurrentHashMap<Long, ConcurrentHashMap<Int, FreeItemRecord>>()

  /** Perche' questo processo ha fermato un giro (un diario che non conserva il motivo lo perde solo alla morte del processo). */
  private val blockedRuns = ConcurrentHashMap<Long, FreeSpaceBlock>()

  /** La scelta della persona da cui e' nato ogni giro di questo processo (il diario conserva solo le copie, non la selezione). */
  private val choices = ConcurrentHashMap<Long, FreeSpaceFilter>()

  /** Il lotto che questo processo ha consegnato alla UI e di cui aspetta la risposta, per giro. */
  private val pendingBatch = HashMap<Long, Int>()

  // --- 1. Il piano -------------------------------------------------------------------------------------------------------------

  /**
   * Il piano non tocca lo stato del motore (solo il catalogo locale): non aspetta una tappa di verifica in corso.
   *
   * D-10: chi chiede un piano e' l'utente, nella pagina dell'app. Il dialogo di sistema di un processo morto sta sopra l'app, nello stesso task:
   * se l'utente e' qui, quel dialogo non c'e' piu' e la sua risposta, se c'e' stata, e' gia' nel telefono. Prima del piano quindi gli esiti rimasti
   * in dubbio per un dialogo che poteva ancora rispondere si chiudono ([closeDeadDialogs]): la riga ancora sul telefono e' rimasta e si puo'
   * proporre di nuovo, quella sparita e' liberata.
   */
  override suspend fun plan(filter: FreeSpaceFilter, permanent: Boolean): FreeSpacePlan {
    closeDeadDialogs()
    return draft(filter, permanent, scene()).plan
  }

  /** D-10: gli esiti dei dialoghi dei processi morti, con il dialogo ormai chiuso. Solo se il lucchetto e' libero: il piano non aspetta. */
  private suspend fun closeDeadDialogs() {
    if (!mutex.tryLock()) return
    try {
      for (rec in diary.runsToSettle()) settleForeignDialog(rec, alsoInDoubt = true, dialogOver = true)
    } finally {
      mutex.unlock()
    }
  }

  /** Un elemento del piano con cio' che serve dopo (copie da rileggere, guardiano). */
  internal class DraftItem(val outcome: CopyOutcome.Ready) {
    val item: FreeSpaceItem get() = outcome.item
  }

  internal class Draft(val plan: FreeSpacePlan, val items: List<DraftItem>)

  private suspend fun draft(filter: FreeSpaceFilter, permanent: Boolean, scene: FreeSpaceScene): Draft {
    val items = ArrayList<DraftItem>()
    val excluded = LinkedHashMap<FreeSpaceExclusion, Int>()
    fun skip(reason: FreeSpaceExclusion) {
      excluded[reason] = (excluded[reason] ?: 0) + 1
    }
    val guardedMedia = HashSet<MediaId>()
    var guardBytes = 0L
    val handed = diary.handedPhoneLocations()

    suspend fun consider(fm: FreeSpaceMedia) {
      if (filter.kind == FreeSpaceKind.VIDEOS_ONLY && !fm.media.kind.isVideo) return
      if (filter.kind == FreeSpaceKind.OLDER_THAN_A_YEAR && !FreeSpaceEvaluator.isOlderThanAYear(fm.localDay, scene.today)) return
      val outcomes = rules.evaluate(fm, scene, filter.excludeRecentDays)
      // Un media scelto dall'utente senza una copia sul telefono: non c'e' niente da liberare, e lo si dice.
      if (outcomes.isEmpty() && filter.selection != null) skip(FreeSpaceExclusion.GONE_FROM_PHONE)
      for (outcome in outcomes) {
        when (outcome) {
          is CopyOutcome.Excluded -> skip(outcome.reason)
          is CopyOutcome.Ready -> {
            // Gia' consegnata ad Android in un altro giro (dialogo aperto, esito in dubbio): non due volte. LS-12: con il suo motivo.
            if (outcome.phoneLocation in handed) {
              skip(FreeSpaceExclusion.AWAITING_PHONE)
              continue
            }
            if (outcome.guardVersions.isNotEmpty() && fm.id !in guardedMedia) {
              // D9: il guardiano di un giro copia al massimo 20 GB; un solo media piu' grande parte da solo.
              if (guardBytes > 0 && guardBytes + outcome.guardBytes > FreeSpaceRules.GUARD_MAX_BYTES) {
                skip(if (outcome.item.versionId in outcome.guardVersions) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE)
                continue
              }
              guardedMedia += fm.id
              guardBytes += outcome.guardBytes
            }
            items += DraftItem(outcome)
          }
        }
      }
    }

    val selection = filter.selection
    if (selection != null) {
      // La scelta dell'utente: al massimo quei media (un alias o un gruppo non allargano mai la scelta, I9 della revisione 5A).
      val found = catalog.media(selection).filter { it.id in selection }
      repeat(selection.size - found.map { it.id }.toSet().size) { skip(FreeSpaceExclusion.GONE_FROM_PHONE) }
      for (fm in found.sortedWith(NEWEST_FIRST)) consider(fm)
    } else {
      var after: FreeSpaceCursor? = null
      while (true) {
        val page = catalog.phoneMedia(after, pageSize)
        for (fm in page) consider(fm)
        if (page.size < pageSize) break
        val next = FreeSpaceCursor(page.last().sortTime, page.last().id)
        if (next == after) break
        after = next
      }
    }
    val plan = FreeSpacePlan(
      filter = filter,
      permanent = permanent,
      items = items.map { it.item },
      excluded = excluded,
      needsGuardian = items.count { it.outcome.guardVersions.isNotEmpty() },
    )
    return Draft(plan, items)
  }

  // --- 2. La conferma, il giro, il guardiano e la verifica ------------------------------------------------------------------

  override suspend fun verify(plan: FreeSpacePlan, confirmation: PhoneConfirmation, budget: Duration): FreeSpaceRun {
    val deadline = deadlineOf(budget)
    // LS-11: senza l'ora del NAS (nessuna sessione ancora in questo processo) si prova a raggiungerlo, fuori dal lucchetto.
    if (clock.nasNowMs() == null) reachNasQuietly()
    return when (val begun = mutex.withLock { begin(plan, confirmation) }) {
      is Begun.Refused -> begun.run
      is Begun.Started -> drive(begun.rec.id, deadline) { unknownRun(begun.rec.id, begun.rec.planHash, begun.rec.permanent) }
    }
  }

  /** Com'e' andato l'inizio di un giro. */
  private sealed interface Begun {
    class Started(val rec: FreeRunRecord) : Begun

    /** Il giro non parte: e' nel diario, bloccato con il suo motivo. */
    class Refused(val run: FreeSpaceRun) : Begun
  }

  /**
   * La conferma e il giro, sotto il lucchetto.
   *
   * **LS-13 della verifica funzionale 5B.** La conferma vale per il piano **che l'utente ha visto** ([plan]: impronta, 10 minuti, due tocchi per
   * "Libera subito"), e il giro prende solo gli elementi di quel piano che il piano **ricalcolato adesso** ha ancora **identici** (stesso media,
   * versione, riga, dimensione e copia decisa): un elemento diventato al sicuro dopo il foglio non entra mai (la lista non cresce), uno cambiato o
   * uscito resta sul telefono. Prima ogni differenza rifiutava la conferma: durante il primo backup, con media che diventano al sicuro ogni
   * minuto, "Qualcosa e' cambiato" a ogni tentativo. La sicurezza non cambia: ogni elemento del giro e' stato confermato dall'utente **e** passa
   * le regole adesso, e poi la verifica sul momento lo rilegge per intero.
   */
  private suspend fun begin(plan: FreeSpacePlan, confirmation: PhoneConfirmation): Begun {
    val startedAt = clock.monotonicMs()
    if (!systemDialogs()) return Begun.Refused(blockedRun(plan, FreeSpaceBlock.NO_SYSTEM_DIALOG))
    val scene = scene()
    blockOf(scene)?.let { return Begun.Refused(blockedRun(plan, it)) }
    // E-B9: senza l'ora del NAS nessuna sessione l'ha mai raggiunto, e una copia non si segna "verificata adesso".
    if (clock.nasNowMs() == null) return Begun.Refused(blockedRun(plan, FreeSpaceBlock.NAS_UNREACHABLE))
    if (PhoneConfirmationRules.check(plan, confirmation, startedAt) != PhoneConfirmationCheck.Valid) {
      return Begun.Refused(blockedRun(plan, FreeSpaceBlock.CONFIRMATION_REJECTED))
    }
    val fresh = draft(plan.filter, plan.permanent, scene)
    val confirmed = plan.items.mapTo(HashSet(), ::keyOf)
    val kept = fresh.items.filter { keyOf(it.item) in confirmed }
    val records = kept.mapIndexed { index, d ->
      val o = d.outcome
      FreeItemRecord(
        index = index,
        state = if (o.guardVersions.isEmpty()) FreeItemState.PLANNED else FreeItemState.GUARD,
        mediaId = o.item.mediaId,
        versionId = o.item.versionId,
        phoneLocation = o.phoneLocation,
        phone = o.item.phone,
        phoneStamp = o.phoneStamp,
        mime = o.item.mime,
        size = o.item.size,
        needsGuardian = o.guardVersions.isNotEmpty(),
        plannedCopy = o.item.safeCopy,
      )
    }
    val state = when {
      records.isEmpty() -> FreeSpaceRunState.DONE
      records.any { it.state == FreeItemState.GUARD } -> FreeSpaceRunState.GUARDING
      else -> FreeSpaceRunState.VERIFYING
    }
    // Un giro alla volta: uno ancora aperto (un foglio di ieri, un doppio tocco) si chiude. Un suo lotto gia' nel dialogo resta tracciato:
    // la risposta si registra lo stesso, o la risolve la prova del telefono.
    for (old in diary.openRuns()) end(old, FreeSpaceRunState.EXPIRED)
    val validity = FreeValidity(startedAt, boot.current())
    // L'impronta del giro e' quella del piano confermato (LS-13): e' cio' che l'utente ha visto.
    val created = diaryDoor.withLock {
      // Annullato mentre si preparava: il giro non nasce. Se e' gia' nel diario, lo trova [abandon].
      currentCoroutineContext().ensureActive()
      diary.create(NewFreeRun(state, plan.filter.kind, plan.filter.excludeRecentDays, plan.permanent, plan.hash, validity), records).also {
        choices[it.id.value] = plan.filter
        remember(it.id, records)
      }
    }
    liveRuns[created.id.value] = validity
    return Begun.Started(created)
  }

  override suspend fun resume(run: FreeSpaceRun, budget: Duration): FreeSpaceRun =
    drive(run.id, deadlineOf(budget)) { unknownRun(run.id, run.planHash, run.permanent) }

  /**
   * LS-2 della verifica funzionale 5B: il giro rimasto aperto (l'ultimo non finito), da riprendere all'apertura della pagina o dal lavoro avviato
   * dall'utente dopo la morte del processo. **Nei limiti di sempre**: vale 6 ore di orologio monotono dal suo inizio e solo nello stesso avvio
   * del telefono (con il conteggio dei riavvii; senza, solo nello stesso processo), altrimenti si chiude qui (`EXPIRED`) e si rifa' dal piano.
   * Prima la pagina ripartiva sempre dal riepilogo e il diario serviva solo dentro la stessa visita. Null = nessun giro aperto.
   */
  suspend fun active(): FreeSpaceRun? {
    // Nessun giro aperto: lo si sa subito, senza aspettare una rilettura che sta ancora smettendo.
    if (openRuns().isEmpty()) return null
    return mutex.withLock {
      val rec = diary.openRuns().lastOrNull() ?: return@withLock null
      runOf(checked(rec))
    }
  }

  /**
   * LS-2: "Annulla" durante la verifica. Il giro si chiude (`CANCELLED`) e non si riprende piu' (ne' dalla pagina ne' dal lavoro): prima
   * restava aperto nel diario. Un suo lotto gia' consegnato ad Android resta tracciato. Null = giro sconosciuto.
   *
   * Vale **subito**: non aspetta [mutex], che una rilettura puo' tenere per minuti. Quella rilettura, quando finisce, trova il giro chiuso e non lo
   * riapre ([write]). [id] null = il giro aperto, qualunque sia: chi annulla durante la prima tappa il suo numero non lo sa ancora.
   */
  suspend fun abandon(id: FreeSpaceRunId? = null): FreeSpaceRun? {
    val runs = if (id == null) openRuns() else listOfNotNull(diary.run(id))
    return runs.map { if (it.state.terminal) it else end(it, FreeSpaceRunState.CANCELLED) }.lastOrNull()?.let { runOf(it) }
  }

  /**
   * La persona ha fatto **un'altra scelta** ([selection]): il giro ancora aperto di una scelta diversa si chiude, subito, e non arriva piu' a un dialogo.
   * Dopo la morte del processo la selezione di un giro non si sa piu': e' la stessa solo se le sue copie sono proprio di quei media. Restituisce il giro
   * chiuso, o null.
   */
  suspend fun closeOthers(selection: Set<MediaId>): FreeSpaceRun? {
    val others = openRuns().filter { rec ->
      val chosen = choices[rec.id.value]
      if (chosen != null) chosen.selection != selection else diary.items(rec.id).mapTo(HashSet()) { it.mediaId } != selection
    }
    return others.map { end(it, FreeSpaceRunState.CANCELLED) }.lastOrNull()?.let { runOf(it) }
  }

  /** I giri aperti, dopo una scrittura in corso (un giro che sta nascendo si vede). */
  private suspend fun openRuns(): List<FreeRunRecord> = diaryDoor.withLock { diary.openRuns() }

  /** LS-13: cio' che rende "lo stesso" un elemento fra il piano confermato e quello di adesso (i campi dell'impronta del piano). */
  private data class ItemKey(
    val mediaId: MediaId,
    val versionId: dev.pampa.mycloudgallery.core.model.VersionId,
    val volume: String,
    val mediaStoreId: Long,
    val mediaStoreVersion: String,
    val size: Long,
    val copySize: Long?,
    val copyModifiedAt: Long?,
    val copyFileId: Long?,
  )

  private fun keyOf(item: FreeSpaceItem): ItemKey = ItemKey(
    item.mediaId, item.versionId, item.phone.volume, item.phone.mediaStoreId, item.phone.mediaStoreVersion, item.size,
    item.safeCopy?.size, item.safeCopy?.modifiedAtMillis, item.safeCopy?.fileId,
  )

  private fun deadlineOf(budget: Duration): Long = clock.monotonicMs() + budget.inWholeMilliseconds.coerceAtLeast(0)

  /** LS-11: una sessione del NAS (l'ora del NAS); un errore non esce di qui: senza l'ora, il giro dira' "il NAS non risponde". */
  private suspend fun reachNasQuietly() {
    try {
      reachNas()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Resta senza l'ora del NAS: [begin] lo dice.
    }
  }

  /**
   * Porta avanti il giro [id] fino a [deadline]: guardiano, poi verifica. Restituisce il giro com'e' ([unknown] se il diario non lo conosce).
   *
   * **LS-8 della verifica funzionale 5B.** Il guardiano aspetta il turno del backup (uno alla volta con il motore) e scrive le copie private:
   * gira **fuori** dal lucchetto di "Libera spazio". Prima lo teneva per tutta l'attesa (fino a 15 minuti con "Fai ora" in corso): intanto
   * `settle()` dopo la lettura del telefono, i lotti e "Annulla" aspettavano. Dopo, il giro si rilegge dal diario: se nel frattempo e' finito
   * (un giro nuovo, "Annulla") non si va avanti.
   */
  private suspend fun drive(id: FreeSpaceRunId, deadline: Long, unknown: () -> FreeSpaceRun): FreeSpaceRun {
    val waiting = mutex.withLock {
      val rec = checked(diary.run(id) ?: return unknown())
      if (rec.state != FreeSpaceRunState.GUARDING) return verifyNow(rec, deadline)
      itemsOf(rec.id).filter { it.state == FreeItemState.GUARD }
    }
    var report: GuardReport? = null
    if (waiting.isNotEmpty()) {
      val left = deadline - clock.monotonicMs()
      if (left <= 0) return mutex.withLock { runOf(diary.run(id) ?: return unknown()) }
      report = guardian.ensure(GuardScope.Media(waiting.mapTo(LinkedHashSet()) { it.mediaId }), left.milliseconds)
    }
    return mutex.withLock {
      var rec = diary.run(id) ?: return unknown()
      if (rec.state == FreeSpaceRunState.GUARDING) rec = guardStep(rec, report)
      verifyNow(rec, deadline)
    }
  }

  /** Il giro com'e' prima di lavorarci: gli esiti di un processo morto, la validita' (6 ore, stesso avvio), il cancello. */
  private suspend fun checked(start: FreeRunRecord): FreeRunRecord {
    val rec = settleForeignDialog(start)
    if (rec.state.terminal) return rec
    if (!isValid(rec)) return end(rec, FreeSpaceRunState.EXPIRED)
    blockOf(scene())?.let { return end(rec, FreeSpaceRunState.BLOCKED, it) }
    return rec
  }

  /** La verifica sul momento, se il giro e' a quel punto; poi il giro com'e'. */
  private suspend fun verifyNow(rec: FreeRunRecord, deadline: Long): FreeSpaceRun =
    runOf(if (rec.state == FreeSpaceRunState.VERIFYING) verifyStep(rec, deadline) else rec)

  /**
   * 3. Il guardiano (D9, E-B14) ha lavorato ([report], null = niente da fare): ogni elemento che aspettava si rivaluta dal catalogo; chi non ha
   * ancora la copia privata esce.
   */
  private suspend fun guardStep(rec: FreeRunRecord, report: GuardReport?): FreeRunRecord {
    when (report?.stoppedBy) {
      // La tappa e' finita (o il turno del backup non si e' liberato): il guardiano riprende dal suo diario alla prossima.
      RunStop.BUDGET -> return rec
      RunStop.NAS -> return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
      // Finito, o il cancello non lo lascia scrivere (pausa, sola lettura): conta cio' che c'e' adesso nel catalogo.
      else -> Unit
    }
    val waiting = itemsOf(rec.id).filter { it.state == FreeItemState.GUARD }
    val scene = scene()
    val facts = catalog.media(waiting.map { it.mediaId }.toSet()).associateBy { it.id }
    val changed = waiting.map { item ->
      val ready = outcomeFor(item, facts[item.mediaId], scene)
      when {
        ready is CopyOutcome.Excluded -> item.dropped(ready.reason)
        ready !is CopyOutcome.Ready -> item.dropped(FreeSpaceExclusion.GONE_FROM_PHONE)
        !sameItem(item, ready) -> item.dropped(FreeSpaceExclusion.NOT_VERIFIED)
        // Il guardiano non ha fatto la copia privata: l'elemento resta sul telefono.
        ready.guardVersions.isNotEmpty() ->
          item.dropped(if (item.versionId in ready.guardVersions) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE)
        else -> item.copy(state = FreeItemState.PLANNED)
      }
    }
    return write(rec.copy(state = FreeSpaceRunState.VERIFYING), changed)
  }

  /** L'esito di una rilettura per la verifica sul momento. */
  private sealed interface CheckResult {
    class Passed(val check: FreeCheck) : CheckResult

    data object Failed : CheckResult

    data object NasDown : CheckResult
  }

  /** 4. La verifica sul momento: ogni copia privata da proteggere riletta per intero, un elemento alla volta, scritto subito nel diario. */
  private suspend fun verifyStep(start: FreeRunRecord, deadline: Long): FreeRunRecord {
    val rec = start
    val items = itemsOf(rec.id)
    // Le copie gia' rilette in questo giro (altre copie del telefono dello stesso media, E-L3) non si rileggono.
    val cache = HashMap<LocationId, CheckResult>()
    for (done in items) {
      if (done.state != FreeItemState.VERIFIED) continue
      done.checks.orEmpty().forEach { cache[it.location] = CheckResult.Passed(it) }
    }
    for (item in items) {
      if (item.state != FreeItemState.PLANNED) continue
      if (clock.monotonicMs() >= deadline) return rec
      if (!isValid(rec)) return end(rec, FreeSpaceRunState.EXPIRED)
      val scene = scene()
      blockOf(scene)?.let { return end(rec, FreeSpaceRunState.BLOCKED, it) }
      val nasNow = clock.nasNowMs() ?: return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
      // Le regole di nuovo, dal catalogo di adesso: un caricamento partito, un errore, una versione nuova fanno uscire l'elemento.
      val fm = catalog.media(listOf(item.mediaId)).firstOrNull { it.id == item.mediaId }
      val outcome = outcomeFor(item, fm, scene)
      val ready = outcome as? CopyOutcome.Ready
      val reason = when {
        outcome is CopyOutcome.Excluded -> outcome.reason
        ready == null -> FreeSpaceExclusion.GONE_FROM_PHONE
        !sameItem(item, ready) || ready.guardVersions.isNotEmpty() -> FreeSpaceExclusion.NOT_VERIFIED
        // La copia confermata dall'utente non e' piu' quella che il catalogo conosce: non e' la copia decisa.
        item.plannedCopy != null && ready.checks.none { it.versionId == item.versionId && it.stamp.sameAs(item.plannedCopy) } ->
          FreeSpaceExclusion.NOT_VERIFIED
        else -> null
      }
      if (reason != null) {
        val now = write(rec, listOf(item.dropped(reason)))
        if (now.state.terminal) return now
        continue
      }
      val passed = ArrayList<FreeCheck>()
      var failed: FreeSpaceExclusion? = null
      for (check in ready!!.checks) {
        val result = cache[check.location] ?: reread(check, nasNow).also { cache[check.location] = it }
        when (result) {
          is CheckResult.Passed -> passed += result.check
          CheckResult.Failed -> {
            failed = if (check.versionId == item.versionId) FreeSpaceExclusion.NOT_VERIFIED else FreeSpaceExclusion.VERSION_NOT_SAFE
            break
          }
          // E-B9: il NAS non risponde. L'elemento non e' verificato e il giro si ferma: niente di questo giro arriva a un dialogo.
          CheckResult.NasDown -> return end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
        }
      }
      // P1: solo adesso, con la copia del NAS a posto, si rilegge il file del telefono.
      val kept = failed ?: phoneReason(item, ready.checks.first { it.versionId == item.versionId }.expected)
      val updated = if (kept != null) item.dropped(kept) else item.copy(state = FreeItemState.VERIFIED, checks = passed, phoneRead = true)
      val now = write(rec, listOf(updated))
      // Annullato durante la rilettura: il giro resta chiuso e non si legge altro.
      if (now.state.terminal) return now
    }
    val after = itemsOf(rec.id)
    return write(rec.copy(state = if (after.any { it.state == FreeItemState.VERIFIED }) FreeSpaceRunState.READY else FreeSpaceRunState.DONE))
  }

  /**
   * La rilettura completa di una copia: il timbro all'apertura dev'essere quello del catalogo, la dimensione quella della versione, e dopo
   * la lettura il file non deve essere cambiato. Lo SHA-256 letto va al catalogo **sempre** (uguale: verificata adesso; diverso: fuori da
   * "al sicuro" e il backup la rifa', E-B8). Assente, aperta dal PC o cambiata: non si sa, quindi non e' verificata.
   */
  private suspend fun reread(check: PlannedCheck, nasNow: Long): CheckResult =
    when (val read = rereader.reread(check.share, check.path, expectStamp = check.stamp, expectSize = check.size, stableAfter = true)) {
      is Reread.Ok -> {
        val marked = catalog.markVerified(check.location, read.sha, nasNow)
        if (read.sha == check.expected && marked) CheckResult.Passed(FreeCheck(check.versionId, check.location, check.share, check.path, read.stamp)) else CheckResult.Failed
      }
      is Reread.Fail -> CheckResult.NasDown
      Reread.Missing, Reread.Busy, Reread.Changed, Reread.Different -> CheckResult.Failed
    }

  /**
   * P1 (1.1.1): il file del telefono di [item], riletto adesso, e' quello della versione verificata ([expected])? Null = si'. Altrimenti il
   * motivo per cui resta sul telefono. Il catalogo lo sa ([FreeSpaceCatalog.markPhoneCopy]): un file diverso o illeggibile non e' "al sicuro". Un
   * permesso che manca (o l'accesso solo ad alcune foto) non dice niente del file ne' della sua copia: il segno resta com'e' (revisione 17).
   */
  private suspend fun phoneReason(item: FreeItemRecord, expected: Sha256): FreeSpaceExclusion? {
    val ref = item.phone ?: return FreeSpaceExclusion.NOT_VERIFIED
    val stamp = item.phoneStamp ?: return FreeSpaceExclusion.NOT_VERIFIED
    return when (val read = phoneReader.read(ref, stamp)) {
      is PhoneReread.Read -> {
        val same = read.fingerprint.fullHash == expected
        catalog.markPhoneCopy(item.phoneLocation, same)
        if (same) null else FreeSpaceExclusion.PHONE_DIFFERENT
      }
      PhoneReread.Changed -> FreeSpaceExclusion.NOT_VERIFIED
      PhoneReread.Gone -> FreeSpaceExclusion.GONE_FROM_PHONE
      is PhoneReread.Denied -> FreeSpaceExclusion.PHONE_NOT_READ
      PhoneReread.Unreadable -> {
        catalog.markPhoneCopy(item.phoneLocation, null)
        FreeSpaceExclusion.PHONE_NOT_READ
      }
    }
  }

  // --- 5. I lotti ------------------------------------------------------------------------------------------------------------

  override suspend fun nextBatch(run: FreeSpaceRun): TrashBatch? = mutex.withLock {
    val start = diary.run(run.id) ?: return@withLock null
    var rec = settleForeignDialog(start)
    if (rec.state != FreeSpaceRunState.READY) return@withLock null
    if (!isValid(rec)) {
      end(rec, FreeSpaceRunState.EXPIRED)
      return@withLock null
    }
    // Un lotto gia' consegnato da questo processo e senza risposta (la UI l'ha perso): si ricontrolla e si ripropone, mai due lotti aperti.
    var reoffer = pendingBatch[rec.id.value] == rec.batchesDone + 1
    while (true) {
      val index = rec.batchesDone + 1
      val scene = scene()
      blockOf(scene)?.let {
        end(rec, FreeSpaceRunState.BLOCKED, it)
        return@withLock null
      }
      val chunk = if (reoffer) reofferable(rec, index) else itemsOf(rec.id).filter { it.state == FreeItemState.VERIFIED }.take(FreeSpaceRules.MAX_BATCH)
      if (chunk.isEmpty()) {
        if (reoffer) {
          // Il lotto di prima non ha piu' righe da riproporre: e' chiuso, si passa al prossimo.
          reoffer = false
          pendingBatch.remove(rec.id.value)
          rec = write(rec.copy(batchesDone = index))
          if (rec.state.terminal) return@withLock null
          continue
        }
        write(rec.copy(state = FreeSpaceRunState.DONE))
        return@withLock null
      }
      val checked = finalCheck(chunk, scene)
      if (checked == null) {
        // E-B9 al controllo finale: nessun dialogo con copie non ricontrollate.
        end(rec, FreeSpaceRunState.BLOCKED, FreeSpaceBlock.NAS_UNREACHABLE)
        return@withLock null
      }
      val survivors = chunk.filter { it.index !in checked }.map { it.copy(state = FreeItemState.IN_DIALOG, batchIndex = index) }
      val drops = chunk.mapNotNull { item -> checked[item.index]?.let { item.copy(state = FreeItemState.DROPPED, reason = it, batchIndex = null) } }
      // Scritto PRIMA di consegnare il lotto: se il processo muore da qui in poi, il diario sa che queste righe sono (forse) nel dialogo.
      // Annullato mentre si ricontrollava: il lotto non esce.
      if (write(rec, drops + survivors).state.terminal) return@withLock null
      if (survivors.isEmpty()) continue
      pendingBatch[rec.id.value] = index
      val remaining = itemsOf(rec.id).count { it.state == FreeItemState.VERIFIED }
      return@withLock TrashBatch(
        runId = rec.id,
        index = index,
        of = index + batchesFor(remaining),
        mode = if (rec.permanent) TrashMode.DELETE_NOW else TrashMode.ANDROID_TRASH,
        items = survivors.map { TrashItem(it.mediaId, it.versionId, it.phone!!, it.mime, it.size) },
      )
    }
    @Suppress("UNREACHABLE_CODE")
    null
  }

  /**
   * Le righe del lotto [index] ancora da riproporre. Prima la prova del telefono: una riga che non c'e' piu' e' stata liberata da quel
   * dialogo (FREED, mai "uscita"); una riga che il telefono non sa dire resta in dubbio; solo quelle ancora presenti si ripropongono.
   */
  private suspend fun reofferable(rec: FreeRunRecord, index: Int): List<FreeItemRecord> {
    val open = itemsOf(rec.id).filter { it.state == FreeItemState.IN_DIALOG && it.batchIndex == index }
    val proofs = open.map { item -> item to item.phone?.let { phone.lookup(it) } }
    val settled = proofs.mapNotNull { (item, now) -> if (now is PhoneLookup.Present) null else provenBy(item, now) }
    if (settled.isNotEmpty()) {
      write(rec, settled)
      tellCatalog(settled)
    }
    return proofs.filter { it.second is PhoneLookup.Present }.map { it.first }
  }

  /**
   * 5. Il controllo finale di [chunk], subito prima del dialogo: per ogni elemento le regole dal catalogo di adesso, la riga del telefono
   * (stessa riga, stesso timbro) e il **timbro** di ogni copia riletta (`stat`: uguale a quello visto dalla rilettura); poi, finite tutte le attese
   * sul NAS, **di nuovo** la riga del telefono di ogni elemento. Restituisce gli elementi che escono con il loro motivo, o null se il NAS non risponde
   * (nessun dialogo).
   */
  private suspend fun finalCheck(chunk: List<FreeItemRecord>, scene: FreeSpaceScene): Map<Int, FreeSpaceExclusion>? {
    val out = HashMap<Int, FreeSpaceExclusion>()
    val facts = catalog.media(chunk.map { it.mediaId }.toSet()).associateBy { it.id }
    val stamps = HashMap<LocationId, Boolean>()
    for (item in chunk) {
      val reason = localReason(item, facts[item.mediaId], scene)
      if (reason != null) {
        out[item.index] = reason
        continue
      }
      phoneGone(item)?.let {
        out[item.index] = it
        continue
      }
      for (check in item.checks!!) {
        val same = stamps[check.location] ?: when (val st = rereader.stamp(check.share, check.path)) {
          is NasResult.Err -> return null
          is NasResult.Ok -> (st.value?.sameAs(check.stamp) == true).also { stamps[check.location] = it }
        }
        if (!same) {
          // L39: la copia e' cambiata (o sparita) dopo la rilettura.
          out[item.index] = FreeSpaceExclusion.COPY_CHANGED
          break
        }
      }
    }
    // Il NAS puo' rispondere dopo secondi, per ogni file del lotto: chi intanto e' cambiato sul telefono (anche il primo guardato) esce qui. Da questo
    // sguardo alla consegna non si aspetta piu' niente di lento.
    for (item in chunk) {
      if (item.index !in out) phoneGone(item)?.let { out[item.index] = it }
    }
    return out
  }

  /** La riga del telefono di [item] e' ancora quella riletta (stessa riga, stesso timbro)? Null = si'. */
  private suspend fun phoneGone(item: FreeItemRecord): FreeSpaceExclusion? = when (val now = phone.lookup(item.phone!!)) {
    // Il file del telefono e' cambiato dopo il piano (Samsung "Salva"): quei byte sono una versione nuova, non al sicuro.
    is PhoneLookup.Present -> if (item.phoneStamp != null && now.stamp.looksUnchangedFrom(item.phoneStamp)) null else FreeSpaceExclusion.NOT_VERIFIED
    PhoneLookup.Gone, PhoneLookup.Stale, is PhoneLookup.Denied -> FreeSpaceExclusion.GONE_FROM_PHONE
  }

  /**
   * Le regole di adesso per un elemento verificato, dal catalogo: stessa copia del telefono e stessa versione, nessun caricamento o errore,
   * dentro la recinzione, e **ogni** versione da proteggere di adesso con una copia riletta in questo giro che il catalogo considera
   * ancora privata, presente e verificata (una versione nuova nata dopo la verifica fa uscire l'elemento). Null = puo' andare al controllo
   * del NAS.
   */
  private suspend fun localReason(item: FreeItemRecord, fm: FreeSpaceMedia?, scene: FreeSpaceScene): FreeSpaceExclusion? {
    val checks = item.checks
    if (item.phone == null || checks.isNullOrEmpty() || !item.phoneRead) return FreeSpaceExclusion.NOT_VERIFIED
    return when (val outcome = outcomeFor(item, fm, scene)) {
      null -> FreeSpaceExclusion.GONE_FROM_PHONE
      is CopyOutcome.Excluded -> outcome.reason
      is CopyOutcome.Ready -> when {
        !sameItem(item, outcome) || outcome.guardVersions.isNotEmpty() -> FreeSpaceExclusion.NOT_VERIFIED
        outcome.required.any { v -> checks.none { c -> c.versionId == v && c.location in outcome.verifiedByVersion[v].orEmpty() } } ->
          if (checks.none { it.versionId == item.versionId && it.location in outcome.verifiedByVersion[item.versionId].orEmpty() }) {
            FreeSpaceExclusion.NOT_VERIFIED
          } else {
            FreeSpaceExclusion.VERSION_NOT_SAFE
          }
        else -> null
      }
    }
  }

  // --- "Elimina solo dal telefono" (D22, E-D14) -------------------------------------------------------------------------------

  /**
   * "Elimina solo dal telefono" per i media [ids]: che cosa propone il foglio per ognuno ([PhoneOnlyAssessment]), dalle stesse regole di
   * "Libera spazio" e dal catalogo locale (nessuna lettura del NAS). I media liberabili passano poi da [plan] con
   * [PhoneOnlyAssessment.freeFilter], [verify] e i lotti come ogni altro giro: guardiano, verifica sul momento, timbro, dialogo di sistema.
   */
  suspend fun assessPhoneOnly(ids: Set<MediaId>): PhoneOnlyAssessment {
    val scene = scene()
    val unavailable = blockOf(scene) == FreeSpaceBlock.NOT_AVAILABLE
    val found = catalog.media(ids).filter { it.id in ids }.associateBy { it.id }
    val handed = diary.handedPhoneLocations()
    val advice = LinkedHashMap<MediaId, PhoneOnlyAdvice>()
    for (id in ids) {
      val outcomes = found[id]?.let { rules.evaluate(it, scene, excludeRecentDays = 0) }.orEmpty()
        // Una copia gia' consegnata a un dialogo di sistema aspetta il suo esito.
        .map { if (it is CopyOutcome.Ready && it.phoneLocation in handed) CopyOutcome.Excluded(it.phoneLocation, FreeSpaceExclusion.AWAITING_PHONE) else it }
      advice[id] = PhoneOnlyAssessment.adviceOf(outcomes, unavailable)
    }
    return PhoneOnlyAssessment(advice)
  }

  // --- 6. Le risposte di Android -----------------------------------------------------------------------------------------------

  override suspend fun recordOutcome(batch: TrashBatch, outcome: TrashOutcome): FreeSpaceRun = mutex.withLock {
    val rec = diary.run(batch.runId) ?: return@withLock unknownRun(batch.runId, null, batch.mode == TrashMode.DELETE_NOW)
    val items = itemsOf(rec.id)
    // Solo le righe che il diario sa nel dialogo di quel lotto: una risposta ripetuta, o con righe di un altro lotto, non conta.
    val open = items.filter { it.batchIndex == batch.index && (it.state == FreeItemState.IN_DIALOG || it.state == FreeItemState.IN_DOUBT) }
    if (open.isEmpty()) return@withLock runOf(rec)
    val changed = when (outcome) {
      is TrashOutcome.Confirmed -> open.map { item ->
        when {
          item.phone == null -> item.copy(state = FreeItemState.IN_DOUBT)
          item.phone in outcome.confirmed -> item.copy(state = FreeItemState.FREED)
          else -> item.copy(state = FreeItemState.KEPT)
        }
      }
      TrashOutcome.Refused -> open.map { it.copy(state = FreeItemState.KEPT) }
      TrashOutcome.Unknown -> open.map { proven(it) }
    }
    val after = items.map { item -> changed.firstOrNull { it.index == item.index } ?: item }
    val state = when {
      rec.state.terminal -> rec.state
      outcome == TrashOutcome.Refused -> FreeSpaceRunState.CANCELLED
      after.any { it.state == FreeItemState.VERIFIED } -> FreeSpaceRunState.READY
      else -> FreeSpaceRunState.DONE
    }
    val next = write(rec.copy(state = state, batchesDone = if (batch.index == rec.batchesDone + 1) rec.batchesDone + 1 else rec.batchesDone), changed)
    if (pendingBatch[rec.id.value] == batch.index) pendingBatch.remove(rec.id.value)
    tellCatalog(changed)
    runOf(next)
  }

  /**
   * Risolve gli esiti in dubbio di tutti i giri (dopo la lettura del telefono, o all'avvio): un elemento consegnato a un dialogo di un
   * processo morto, o "in dubbio", diventa liberato se la sua riga non c'e' piu', rimasto se c'e'; altrimenti resta in dubbio. Restituisce
   * quanti elementi ha risolto. Lo chiama `:app` (P14) dopo la lettura del telefono.
   */
  suspend fun settle(): Int = mutex.withLock {
    var settled = 0
    // LS-15: solo i giri con righe consegnate e non risolte (prima tutta la storia dei giri, a ogni lettura del telefono).
    for (rec in diary.runsToSettle()) {
      val before = itemsOf(rec.id).count { it.state == FreeItemState.IN_DOUBT || it.state == FreeItemState.IN_DIALOG }
      if (before == 0) continue
      settleForeignDialog(rec, alsoInDoubt = true)
      settled += before - itemsOf(rec.id).count { it.state == FreeItemState.IN_DOUBT || it.state == FreeItemState.IN_DIALOG }
    }
    settled
  }

  /**
   * Gli elementi `IN_DIALOG` di un lotto che **questo** processo non ha consegnato (il processo di prima e' morto durante il dialogo o
   * subito dopo): si risolvono con la prova del telefono, mai dati per liberati senza.
   *
   * LS-12: anche il lotto di **questo** processo di un giro finito (scaduto, chiuso da un giro nuovo) la cui risposta non e' arrivata (il lavoro
   * della pagina chiuso prima di `recordOutcome`): nessuno lo riproporra' piu', e prima restava `IN_DIALOG` (fuori da ogni piano) fino alla
   * morte del processo. Ma il suo dialogo **puo' essere ancora aperto** e rispondere dopo (la risposta si registra anche a giro finito): per
   * questo vale solo la prova che la riga non c'e' piu' (liberata); una riga ancora sul telefono resta nel dialogo, con il suo motivo nel
   * riepilogo, finche' arriva la risposta o finche' il processo muore (allora e' un lotto "di un processo morto", qui sopra).
   */
  private suspend fun settleForeignDialog(rec: FreeRunRecord, alsoInDoubt: Boolean = false, dialogOver: Boolean = false): FreeRunRecord {
    val mine = pendingBatch[rec.id.value]
    val items = itemsOf(rec.id)
    val open = items.filter {
      (it.state == FreeItemState.IN_DIALOG && it.batchIndex != mine) || (alsoInDoubt && it.state == FreeItemState.IN_DOUBT)
    }
    val ownLeft = if (rec.state.terminal && mine != null) items.filter { it.state == FreeItemState.IN_DIALOG && it.batchIndex == mine } else emptyList()
    if (open.isEmpty() && ownLeft.isEmpty()) return rec
    // Un lotto consegnato da un processo morto e' chiuso: le righe che il telefono non sa dire passano a IN_DOUBT, mai piu' riproposte.
    val changed = open.map { afterDeadDialog(it, rec, dialogOver) }.filter { new -> open.first { it.index == new.index }.state != new.state } +
      ownLeft.map { proven(it) }.filter { it.state == FreeItemState.FREED }
    val closesBatch = open.any { it.state == FreeItemState.IN_DIALOG && it.batchIndex == rec.batchesDone + 1 }
    val after = items.map { item -> changed.firstOrNull { it.index == item.index } ?: item }
    val state = if (rec.state == FreeSpaceRunState.READY && after.none { it.state == FreeItemState.VERIFIED }) FreeSpaceRunState.DONE else rec.state
    val next = rec.copy(state = state, batchesDone = if (closesBatch) rec.batchesDone + 1 else rec.batchesDone)
    if (changed.isEmpty() && next == rec) return rec
    return write(next, changed).also { tellCatalog(changed) }
  }

  /** La prova del telefono per un elemento dal destino sconosciuto: assente = liberato, presente = rimasto, altrimenti in dubbio. */
  private suspend fun proven(item: FreeItemRecord): FreeItemRecord = provenBy(item, item.phone?.let { phone.lookup(it) })

  /**
   * **D-10** (prove sul campo): l'esito di un elemento consegnato al dialogo di un processo che non c'e' piu' (o rimasto in dubbio). Il dialogo
   * di sistema non muore con l'app: resta aperto, e l'utente puo' toccare "Consenti" dopo che il processo nuovo e' ripartito e ha gia' guardato
   * il telefono. Una riga ancora sul telefono quindi **non e' "rimasta" finche' quel dialogo puo' rispondere**: resta in dubbio (sempre fuori da
   * ogni altro dialogo, [FreeSpaceDiary.handedPhoneLocations]) e la lettura del telefono dopo la risolve: liberata se la riga se ne va. Diventa
   * rimasta quando il dialogo non conta piu': la verifica del giro e' scaduta (6 ore), il telefono si e' riavviato ([isValid]) o l'utente e' tornato
   * nella pagina a chiedere un piano ([dialogOver], vedi [plan]).
   *
   * Prima diventava subito `KEPT`, che e' finale: sull'S25 il processo e' ripartito con il dialogo aperto, i 5 elementi sono finiti `kept`, poi
   * "Consenti" ha tolto i file dal telefono e il diario diceva "rimasti" per righe che non c'erano piu' (invariante 14). Niente si libera di piu':
   * qui si decide solo come contare cio' che Android ha gia' fatto.
   */
  private suspend fun afterDeadDialog(item: FreeItemRecord, rec: FreeRunRecord, dialogOver: Boolean): FreeItemRecord {
    val now = item.phone?.let { phone.lookup(it) }
    // La stessa riga e' ancora li': il dialogo di allora puo' ancora toglierla.
    if (now is PhoneLookup.Present && !dialogOver && isValid(rec)) return item.copy(state = FreeItemState.IN_DOUBT)
    return provenBy(item, now)
  }

  /**
   * L'esito di un elemento consegnato ad Android dalla riga del telefono adesso ([now], null = l'elemento non sa la sua riga).
   *
   * LS-12: una riga `Stale` (MediaStore ricostruito, `_ID` rinumerati) restava in dubbio per sempre. Adesso la risolve la lettura del telefono, con
   * la stessa ricetta del backup ([FreeSpaceCatalog.phoneRowOf]): la versione non ha piu' una riga presente dopo la rilettura completa del
   * volume = liberata; ha una riga presente con un altro `_ID` = rimasta; altrimenti (lettura non finita, catalogo in ritardo, non si sa) resta in
   * dubbio. Mai "liberata" senza una prova.
   */
  private suspend fun provenBy(item: FreeItemRecord, now: PhoneLookup?): FreeItemRecord {
    val ref = item.phone
    val state = when (now) {
      PhoneLookup.Gone -> FreeItemState.FREED
      is PhoneLookup.Present -> FreeItemState.KEPT
      PhoneLookup.Stale -> when (val row = ref?.let { catalog.phoneRowOf(item.mediaId, item.versionId, it) }) {
        PhoneRowNow.Absent -> FreeItemState.FREED
        is PhoneRowNow.At -> if (row.ref == ref) FreeItemState.IN_DOUBT else FreeItemState.KEPT
        PhoneRowNow.Rereading, null -> FreeItemState.IN_DOUBT
      }
      null, is PhoneLookup.Denied -> FreeItemState.IN_DOUBT
    }
    return item.copy(state = state)
  }

  private suspend fun tellCatalog(changed: List<FreeItemRecord>) {
    // D-3: con la riga consegnata, cosi' una posizione gia' ricollegata a un'altra riga (ripristinata dal Cestino di Galleria) resta presente.
    val freed = changed.filter { it.state == FreeItemState.FREED }.associate { it.phoneLocation to it.phone?.mediaStoreId }
    if (freed.isNotEmpty()) catalog.freedRowsFromPhone(freed)
  }

  // --- Regole comuni -----------------------------------------------------------------------------------------------------------

  private fun scene(): FreeSpaceScene {
    val share = privateShare()
    return FreeSpaceScene(account(), share, areas(), share?.let { gate.stateOf(it) }, fence, today())
  }

  /** Perche' un giro non puo' andare avanti adesso, o null. */
  private fun blockOf(scene: FreeSpaceScene): FreeSpaceBlock? = when (scene.gate) {
    // E-B22: area congelata o scritture ferme, finche' dura.
    BackupGateState.FROZEN, BackupGateState.WRITES_STOPPED -> FreeSpaceBlock.AREA_FROZEN
    null, BackupGateState.NO_PRIVATE_AREA, BackupGateState.NOT_READY, BackupGateState.TEST_ONLY -> FreeSpaceBlock.NOT_AVAILABLE
    BackupGateState.OPEN, BackupGateState.PAUSED, BackupGateState.READ_ONLY_AREA -> if (scene.me == null) FreeSpaceBlock.NOT_AVAILABLE else null
  }

  /**
   * La verifica del giro vale ancora? Orologio **monotono** (mai indietro, al massimo 6 ore dall'inizio) e **stesso avvio**: lo stesso
   * conteggio dei riavvii, o, se non si legge, lo stesso processo. Senza validita' nel diario (un adattatore che non la conserva) no.
   */
  private fun isValid(rec: FreeRunRecord): Boolean {
    val validity = rec.validity ?: liveRuns[rec.id.value] ?: return false
    val now = clock.monotonicMs()
    if (now < validity.startMonotonicMs || now - validity.startMonotonicMs > FreeSpaceRules.VERIFICATION_VALID_MS) return false
    val bootNow = boot.current()
    return if (validity.bootCount != null && bootNow != null) validity.bootCount == bootNow else rec.id.value in liveRuns
  }

  /** Gli elementi del giro dal diario, completati con cio' che questo processo ha scritto (stesso stato, stesso lotto). */
  private suspend fun itemsOf(id: FreeSpaceRunId): List<FreeItemRecord> {
    val mine = written[id.value] ?: return diary.items(id)
    return diary.items(id).map { stored ->
      val full = mine[stored.index]?.takeIf { it.state == stored.state && it.batchIndex == stored.batchIndex } ?: return@map stored
      stored.copy(
        phone = stored.phone ?: full.phone,
        phoneStamp = stored.phoneStamp ?: full.phoneStamp,
        mime = stored.mime ?: full.mime,
        checks = if ((stored.checks?.size ?: 0) >= (full.checks?.size ?: 0)) stored.checks else full.checks,
        needsGuardian = stored.needsGuardian || full.needsGuardian,
        plannedCopy = full.plannedCopy ?: stored.plannedCopy,
        phoneRead = stored.phoneRead || full.phoneRead,
      )
    }
  }

  /**
   * Scrive nel diario (un passo solo), ricorda per intero cio' che ha scritto e restituisce il giro **com'e' nel diario**.
   *
   * Un giro chiuso mentre si lavorava ("Annulla", un'altra scelta) resta chiuso: chi finisce dopo aggiunge solo cio' che Android ha gia' fatto delle righe
   * che aveva in mano, mai uno stato nuovo del giro ne' righe da proporre.
   */
  private suspend fun write(run: FreeRunRecord, items: List<FreeItemRecord> = emptyList()): FreeRunRecord = diaryDoor.withLock {
    val stored = diary.run(run.id)
    val batches = maxOf(run.batchesDone, stored?.batchesDone ?: 0)
    val closed = stored != null && stored.state.terminal && stored.state != run.state
    val next = if (closed) stored.copy(batchesDone = batches) else run.copy(batchesDone = batches)
    val kept = if (closed) items.filter { it.state.handedToAndroid && it.state != FreeItemState.IN_DIALOG } else items
    if (next != stored || kept.isNotEmpty()) {
      diary.update(next, kept)
      remember(run.id, kept)
    }
    next
  }

  private fun remember(id: FreeSpaceRunId, items: List<FreeItemRecord>) {
    if (items.isEmpty()) return
    val map = written.getOrPut(id.value) { ConcurrentHashMap() }
    for (item in items) map[item.index] = item
  }

  private suspend fun outcomeFor(item: FreeItemRecord, fm: FreeSpaceMedia?, scene: FreeSpaceScene): CopyOutcome? {
    if (fm == null || fm.id != item.mediaId) return null
    return rules.evaluate(fm, scene, excludeRecentDays = 0).firstOrNull { it.phoneLocation == item.phoneLocation }
  }

  /** La copia del telefono e' ancora quella del piano: stessa versione e stessa riga del MediaStore. */
  private fun sameItem(item: FreeItemRecord, ready: CopyOutcome.Ready): Boolean =
    ready.item.versionId == item.versionId && (item.phone == null || ready.item.phone == item.phone)

  private fun FreeItemRecord.dropped(reason: FreeSpaceExclusion): FreeItemRecord = copy(state = FreeItemState.DROPPED, reason = reason, batchIndex = null)

  /** Chiude il giro con [state] (un lotto gia' nel dialogo resta tracciato: la sua risposta si registra lo stesso). */
  private suspend fun end(rec: FreeRunRecord, state: FreeSpaceRunState, blocked: FreeSpaceBlock? = null): FreeRunRecord {
    val next = write(rec.copy(state = state, blocked = blocked))
    if (blocked != null && next.state == state) blockedRuns[rec.id.value] = blocked
    return next
  }

  /** Un giro che non parte: nel diario anche lui (con il suo id), senza elementi. */
  private suspend fun blockedRun(plan: FreeSpacePlan, reason: FreeSpaceBlock): FreeSpaceRun {
    val created = diary.create(
      NewFreeRun(FreeSpaceRunState.BLOCKED, plan.filter.kind, plan.filter.excludeRecentDays, plan.permanent, plan.hash, validity = null, blocked = reason),
      emptyList(),
    )
    blockedRuns[created.id.value] = reason
    return runOf(created)
  }

  /** Un giro che il diario non conosce (azzeramento dell'app): fermo, niente da fare. */
  private fun unknownRun(id: FreeSpaceRunId, hash: PhonePlanHash?, permanent: Boolean): FreeSpaceRun = FreeSpaceRun(
    id = id,
    planHash = hash ?: PhonePlanHash.builder("free-space-unknown").build(),
    state = FreeSpaceRunState.BLOCKED,
    permanent = permanent,
    guardedDone = 0, guardedTotal = 0, verifiedDone = 0, verifiedTotal = 0, verifiedBytes = 0,
    readyItems = 0, readyBytes = 0, batchesTotal = 0, batchesDone = 0, freedItems = 0, freedBytes = 0,
    blocked = FreeSpaceBlock.NOT_AVAILABLE,
  )

  /** Il giro come lo vede la UI (§1.5 `FreeSpaceState`): soli numeri e codici. */
  private suspend fun runOf(rec: FreeRunRecord): FreeSpaceRun {
    val items = itemsOf(rec.id)
    val ready = items.filter { it.state == FreeItemState.VERIFIED }
    val inDialog = items.count { it.state == FreeItemState.IN_DIALOG && (it.batchIndex ?: 0) > rec.batchesDone }
    val passed = items.filter { it.state == FreeItemState.VERIFIED || it.state.handedToAndroid }
    val freed = items.filter { it.state == FreeItemState.FREED }
    return FreeSpaceRun(
      id = rec.id,
      planHash = rec.planHash,
      state = rec.state,
      permanent = rec.permanent,
      guardedDone = items.count { it.needsGuardian && it.state != FreeItemState.GUARD },
      guardedTotal = items.count { it.needsGuardian },
      verifiedDone = items.count { it.state != FreeItemState.GUARD && it.state != FreeItemState.PLANNED },
      verifiedTotal = items.size,
      verifiedBytes = passed.sumOf { it.size },
      readyItems = ready.size,
      readyBytes = ready.sumOf { it.size },
      batchesTotal = rec.batchesDone + batchesFor(ready.size + inDialog),
      batchesDone = rec.batchesDone,
      freedItems = freed.size,
      freedBytes = freed.sumOf { it.size },
      dropped = items.filter { it.state == FreeItemState.DROPPED }.groupingBy { it.reason!! }.eachCount(),
      validUntilMonotonicMs = rec.validity?.let { it.startMonotonicMs + FreeSpaceRules.VERIFICATION_VALID_MS },
      blocked = rec.blocked ?: blockedRuns[rec.id.value],
      inDoubt = items.count { it.state == FreeItemState.IN_DOUBT },
      kept = items.count { it.state == FreeItemState.KEPT },
    )
  }

  companion object {
    const val DEFAULT_PAGE_SIZE: Int = 500

    private val NEWEST_FIRST: Comparator<FreeSpaceMedia> = compareByDescending<FreeSpaceMedia> { it.sortTime }.thenByDescending { it.id }

    private fun batchesFor(items: Int): Int = (items + FreeSpaceRules.MAX_BATCH - 1) / FreeSpaceRules.MAX_BATCH
  }
}
