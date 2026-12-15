package dev.pampa.mycloudgallery.core.mediastore.sync

import android.database.sqlite.SQLiteFullException
import dev.pampa.mycloudgallery.core.common.coroutines.DefaultDispatcherProvider
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.database.MediaStoreCursor
import dev.pampa.mycloudgallery.core.database.PhoneSuspect
import dev.pampa.mycloudgallery.core.database.PhoneStamp
import dev.pampa.mycloudgallery.core.mediastore.contract.ChangedRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreSource
import dev.pampa.mycloudgallery.core.mediastore.contract.MetaPriority
import dev.pampa.mycloudgallery.core.mediastore.contract.MetadataPass
import dev.pampa.mycloudgallery.core.mediastore.contract.PauseReason
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccessReader
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneLibrarySync
import dev.pampa.mycloudgallery.core.mediastore.contract.RereadLedger
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.contract.RunResult
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReport
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncStatus
import dev.pampa.mycloudgallery.core.mediastore.noop.NoMetaPriority
import dev.pampa.mycloudgallery.core.metadata.contract.SourceClassifier
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationKey
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.domain.ContentCandidate
import dev.pampa.mycloudgallery.core.model.domain.LinkDecision
import dev.pampa.mycloudgallery.core.model.domain.Observation
import dev.pampa.mycloudgallery.core.model.isValidMediaStoreVolume
import java.util.EnumMap
import java.util.Locale
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * La lettura della libreria del telefono verso il catalogo (docs/fase3-progetto.md §2.1, piano 3.1). Un oggetto per
 * processo; i giri sono in fila (un `Mutex`), idempotenti e riprendibili.
 *
 * **Il giro, per volume.**
 * - *Scansione completa* (prima lettura, `getVersion` cambiata, volume tornato, API 29 senza generazioni): dai piu'
 *   recenti, a lotti, con la **scorciatoia del timbro** (stesso posto, dimensione e data di modifica: nessun byte letto)
 *   e la generazione ignorata (E-P22). Il cursore salva l'ultimo `_ID` fatto **dopo** il lotto: dopo un riavvio si
 *   riprende da li' con lo stesso `scan_epoch` (E-P4, E-P8). A fine volume, solo con accesso completo anche dopo l'ultima
 *   lettura, con il volume e la versione di prima e con gli `_ID` che rispondono, la scansione si chiude; le posizioni non
 *   viste **non** diventano assenti qui: le giudica il confronto degli `_ID` (pacchetto F).
 * - *Assenze dedotte* (un `_ID` che manca, una posizione non vista): in due tempi. Alla prima osservazione si annotano; diventano
 *   assenti solo a un confronto successivo, dopo [PhoneSyncConfig.absenceConfirmAfter], se mancano ancora, se il controllo
 *   puntuale ([MediaStorePointCheck], anche le righe `IS_PENDING`) non le trova e se non sono un'ondata sospetta. Una posizione
 *   assente che ricompare con lo stesso `_ID` torna presente anche a generazione ferma.
 * - *Incrementale*: le righe con `GENERATION_MODIFIED` oltre quella salvata; la generazione si legge **prima** della
 *   query e si salva dopo il commit. Poi `deleted_files` come **accelerazione**: ogni riga cancellata (e non ricomparsa)
 *   diventa assente; la verita' resta il confronto degli `_ID`: al ritorno in primo piano, con "Aggiorna", quando la generazione
 *   sale piu' delle righe viste e nella manutenzione quotidiana ([SyncReason.MAINTENANCE]).
 * - *Accesso parziale* (E-P1): si leggono solo le righe selezionate, **mai** un'assenza; il cursore torna a "scansione
 *   completa da fare" per quando l'accesso tornera' completo. [partialSelection] dice alla Libreria cosa e' accessibile.
 *
 * **Il percorso rapido** (audit 7, cantiere 1). Gli avvisi del MediaStore che indicano la riga ([MediaStoreSource.liveChanges]: un nuovo
 * scatto, uno screenshot, un download) si accodano e le righe si leggono **subito per `_ID`** ([MediaStoreRowLookup.rowsById]) e si
 * registrano ([syncLive]), senza aspettare l'accorpamento da 1,5 s ne' il giro per generazione (che resta, come rete di sicurezza). Durante un
 * giro lungo (la prima lettura, un incrementale grosso) le righe accodate si servono fra un lotto e l'altro e ogni
 * [PhoneSyncConfig.liveCheckEvery] righe lette di un lotto: una foto appena scattata non resta dietro lotti da 500. Solo con l'accesso
 * completo; il cursore non si tocca (l'incrementale dopo le ritrova con la scorciatoia del timbro).
 *
 * **Righe che non entrano.** `IS_PENDING` e cestinate non arrivano dalla query; zero byte, byte non da media e nomi
 * impossibili si contano ([IgnoreReason], E-M12). Le foto senza `ACCESS_MEDIA_LOCATION` (audit 7): si leggono i byte come li vede l'app
 * ([PhotoBytesAsSeen]) e, se l'oscuramento della posizione non li ha toccati ([RedactionProbe]: nessun GPS, nessun luogo nell'XMP), sono gli
 * originali ed entrano **subito** (senza coordinate: il luogo lo legge META quando il permesso arriva). Le altre (uno scatto con il GPS) restano
 * "in attesa" (E-P21, D9: mai un'impronta su byte oscurati) e la generazione salvata non le supera, cosi' il conteggio sopravvive a un riavvio
 * e, quando il permesso torna, l'incrementale le ritrova. Se il posto era gia' noto resta vivo con il suo timbro di prima: nessuna assenza per
 * una foto che c'e'.
 *
 * **Permessi.** Senza accesso: `Paused(NO_PERMISSION)` e nessuna scrittura (E-P15). L'accesso si rilegge a ogni giro e
 * a ogni lotto di una scansione completa: se cambia, la scansione si ferma e il giro dopo decide.
 *
 * @param clock l'orologio di riferimento (`scan_epoch`, "visto a").
 * @param monotonicMs l'orologio dei budget, che non salta.
 * @param metadataPass la fase META, lanciata in primo piano dopo ogni giro ([attach]).
 * @param storageReady falso prima del primo sblocco (E-P2, E-P10, E-P13): `Paused(STORAGE_LOCKED)`.
 * @param pointCheck il controllo puntuale prima di un'assenza dedotta (pacchetto F, FS-1); senza, nessuna assenza dedotta.
 * @param fileProbe la prova sul disco (pacchetto F, FS2-2, FS3-1): un file che il disco vede ancora non diventa mai assente; uno che il disco
 *   dice con certezza di non avere (con i vivi di controllo visti) e' la prova positiva. Senza, nessuna assenza: si annota e basta.
 */
class DefaultPhoneLibrarySync(
  private val source: MediaStoreSource,
  private val access: PhoneAccessReader,
  private val catalog: MediaCatalog,
  private val reads: PhoneCatalogReads,
  private val clock: () -> Long = System::currentTimeMillis,
  private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
  private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
  private val config: PhoneSyncConfig = PhoneSyncConfig(),
  val stats: PhoneLibraryStats = PhoneLibraryStats(),
  private val metadataPass: MetadataPass? = null,
  private val priority: MetaPriority = NoMetaPriority,
  private val storageReady: () -> Boolean = { true },
  private val selectionChanged: () -> Unit = {},
  /**
   * Chi aspetta che la rilettura copra un avviso di Android ([RereadLedger]): il numero d'ordine degli avvisi si legge **all'inizio** di ogni giro,
   * prima di toccare il MediaStore, e si dichiara alla fine solo se il giro e' finito bene con l'accesso completo. Null = nessuno: il giro e' quello di sempre.
   */
  private val rereads: RereadLedger? = null,
  private val pointCheck: MediaStorePointCheck? = source as? MediaStorePointCheck,
  private val fileProbe: PhoneFileProbe? = source as? PhoneFileProbe,
  /** Audit 7: la lettura per `_ID` del percorso rapido; senza, gli avvisi mirati non fanno niente (resta il giro per generazione). */
  private val rowLookup: MediaStoreRowLookup? = source as? MediaStoreRowLookup,
  /** Audit 7: i byte come li vede l'app, per le foto senza `ACCESS_MEDIA_LOCATION`; senza, quelle foto aspettano tutte il permesso. */
  private val asSeen: PhotoBytesAsSeen? = source as? PhotoBytesAsSeen,
) : PhoneLibrarySync {

  private val statusFlow = MutableStateFlow<SyncStatus>(SyncStatus.Idle(atMs = 0))
  override val status: StateFlow<SyncStatus> = statusFlow.asStateFlow()

  private val selectionFlow = MutableStateFlow<Set<MediaId>?>(null)

  /**
   * Con l'accesso parziale (E-P1): i media accessibili adesso, dall'ultima lettura della selezione; con nessun accesso un
   * insieme vuoto; con l'accesso completo null (tutto). La Libreria mostra solo questi, senza dedurre assenze.
   */
  val partialSelection: StateFlow<Set<MediaId>?> = selectionFlow.asStateFlow()

  private fun publishSelection(value: Set<MediaId>?) {
    if (selectionFlow.value == value) return
    selectionFlow.value = value
    selectionChanged()
  }

  private val runLock = Mutex()

  /**
   * Pacchetto F (FS-1, FS3-2): le posizioni che il MediaStore non mostra piu', annotate e in attesa di una prova, per volume. Copia in memoria
   * delle annotazioni su disco ([MediaCatalog.phoneSuspects]), letta la prima volta che il processo incontra il volume: la manutenzione notturna
   * o la prossima apertura riprendono da li'. Un'annotazione non scade mai da sola: resta finche' non arriva una prova (o la posizione torna).
   * Solo dentro un giro (sotto [runLock]).
   */
  private val suspects = HashMap<String, HashMap<LocationKey, Suspect>>()

  /** Se su disco possono esserci annotazioni (all'avvio non si sa): evita una scrittura a vuoto a ogni giro con l'accesso ridotto. */
  private var suspectsOnDisk = true

  /** Il numero del giro di questo processo (il primo e' 1). */
  private var runNumber = 0L

  /** Quando (orologio monotono) il prossimo giro da solo in primo piano: un'annotazione che matura, o un nuovo tentativo dopo un "non so". */
  @Volatile private var nextConfirmAtMono: Long? = null

  /** FS3-7: il prossimo tentativo in primo piano dopo una conferma finita in "non so" (orologio monotono), con il suo limite di frequenza. */
  private val unknownRetryAtMono = HashMap<LocationKey, Long>()

  /**
   * Wave A3 (P0-3): per volume, la versione e la generazione del MediaStore (letta prima della fotografia) a cui **questo processo** ha finito
   * l'ultimo confronto degli `_ID`. Al ritorno in primo piano con la generazione ancora li' e nessuna annotazione, il confronto si salta: niente e'
   * cambiato da allora (ogni inserimento, modifica o cancellazione alza la generazione). Un processo nuovo confronta comunque la prima volta;
   * la manutenzione ([SyncReason.MAINTENANCE]) confronta sempre. Solo dentro un giro (sotto [runLock]).
   *
   * P1 (revisione di Wave A): si registra solo un confronto **finito fino in fondo** (non fermato da un'ondata senza vivi di controllo, da un
   * accesso ridotto o da un volume cambiato), e un confronto che ha chiesto il controllo puntuale per il recupero vale al piu'
   * [PhoneSyncConfig.absenceUnknownRetry] ([Settled.untilMono]): un "niente da recuperare" puo' venire da una lettura incompleta del provider
   * (in ricostruzione dopo un riavvio, a generazione ferma) e si riprova anche se nulla cambia.
   */
  private val reconciledAtGeneration = HashMap<String, Settled>()

  /** Un confronto finito (vedi [reconciledAtGeneration]): versione e generazione, e fino a quando vale (orologio monotono; null = finche' non cambia). */
  private class Settled(val version: String, val generation: Long, val untilMono: Long?)

  /** L'esito del recupero di un confronto (vedi `Run.recover`). */
  private enum class Recovery {
    /** Niente da recuperare senza chiedere al MediaStore: nessuna assente, nessun `_ID` vivo sconosciuto. */
    NOTHING,

    /** Il controllo puntuale c'e' stato e non ha lasciato niente: vale finche' non scade ([PhoneSyncConfig.absenceUnknownRetry]). */
    CHECKED,

    /** Resta qualcosa per il giro dopo (pezzi degli sconosciuti, assenti con l'`_ID` vivo, una lettura incompleta): il confronto non e' fatto. */
    UNFINISHED,
  }

  /**
   * Un'annotazione. [firstAt] (orologio di riferimento, su disco) dice da quando manca anche fra un processo e l'altro; [firstMono] (orologio
   * monotono) c'e' solo se e' nata in questo processo, e allora l'attesa si misura con lui (un salto dell'orologio non la accorcia). [seenRun]
   * e' il giro di questo processo che l'ha vista mancare per la prima volta: 0 = ripresa dal disco e non ancora rivista (FS3-2: una ripresa si
   * prova solo dopo una nuova osservazione in questo processo).
   */
  private class Suspect(val firstAt: Long, val firstMono: Long?, var seenRun: Long, val msVersion: String)

  private val attachLock = Any()
  private var attached: Job? = null

  /** Audit 7: le righe indicate da Android e non ancora servite (in ordine d'arrivo, senza doppioni). */
  private val liveLock = Any()
  private val liveQueue = LinkedHashSet<ChangedRow>()

  override suspend fun syncNow(reason: SyncReason): SyncReport = runWithin(reason, budget = null)

  /**
   * Audit 7 (cantiere 1): accoda le righe che un avviso del MediaStore indica. Le serve [syncLive] o, se un giro lungo e' in corso, quel giro fra
   * un lotto e l'altro. Oltre [LIVE_QUEUE_CAP] righe in attesa le altre si lasciano al giro per generazione (che le trova comunque).
   */
  fun noteLive(rows: Collection<ChangedRow>) {
    synchronized(liveLock) {
      for (row in rows) {
        if (liveQueue.size >= LIVE_QUEUE_CAP) break
        liveQueue += row
      }
    }
  }

  /** Quante righe indicate da Android aspettano ancora di essere servite. */
  val liveBacklog: Int get() = synchronized(liveLock) { liveQueue.size }

  /**
   * Audit 7 (cantiere 1): il percorso rapido. Le righe accodate ([noteLive]) si leggono per `_ID` e si registrano adesso: una foto appena scattata
   * compare in Libreria in un attimo, senza aspettare l'accorpamento ne' il giro per generazione. Se un giro e' in corso si aspetta il suo turno
   * (e intanto quel giro le serve fra un lotto e l'altro: qui resta poco o niente). Solo con l'accesso completo; il cursore non si tocca.
   */
  suspend fun syncLive(): SyncReport {
    if (liveBacklog == 0) return SyncReport(completed = true)
    return runLock.withLock {
      if (liveBacklog == 0) return@withLock SyncReport(completed = true)
      withContext(dispatchers.io) { Run(SyncReason.CONTENT_CHANGE, deadline = null).executeLive() }
    }
  }

  private fun takeLive(exclude: Set<Long>): List<ChangedRow> = synchronized(liveLock) {
    val taken = liveQueue.filter { it.id !in exclude }
    liveQueue.removeAll(taken.toSet())
    taken
  }

  private fun clearLive() {
    synchronized(liveLock) { liveQueue.clear() }
  }

  /** Un giro che si ferma (riprendibile) quando finisce [budget]: il corpo di `PhoneSyncWorker`. */
  suspend fun runWithin(reason: SyncReason, budget: Duration?): SyncReport = runLock.withLock {
    val deadline = budget?.let { monotonicMs() + it.inWholeMilliseconds }
    withContext(dispatchers.io) { Run(reason, deadline).execute() }
  }

  override fun attach(scope: CoroutineScope) {
    synchronized(attachLock) {
      if (attached?.isActive == true) return
      attached = scope.launch { foregroundLoop() }
    }
  }

  override fun detach() {
    synchronized(attachLock) {
      attached?.cancel()
      attached = null
    }
  }

  /**
   * In primo piano: un giro subito, poi uno per ogni cambiamento del MediaStore (gia' accorpato dalla sorgente) e per
   * ogni cambio dei permessi. Le richieste arrivate durante un giro diventano **un** giro dopo (canale accorpato). Dopo
   * ogni giro la fase META lavora finche' non arriva la richiesta successiva.
   *
   * Audit 7 (cantiere 1): gli avvisi con la riga ([MediaStoreSource.liveChanges]) si accodano appena arrivano ([noteLive]) e passano **prima**
   * di ogni altra richiesta ([syncLive]): una foto appena scattata non aspetta l'accorpamento da 1,5 s. Se un giro lungo e' in corso le serve
   * lui fra un lotto e l'altro.
   */
  private suspend fun foregroundLoop() = coroutineScope {
    val triggers = Channel<SyncReason>(Channel.CONFLATED)
    val live = Channel<Unit>(Channel.CONFLATED)
    // Prima ci si iscrive ai segnali, poi si legge: con un `launch` normale gli ascoltatori partivano quando il thread era libero, cioe' dopo
    // l'inizio della prima lettura, e una foto scattata (o un permesso cambiato) in quell'intervallo non lasciava traccia fino al segnale
    // dopo. `UNDISPATCHED` li fa partire qui, subito: quando la prima lettura comincia, qualunque cambiamento arriva in `triggers`.
    launch(start = CoroutineStart.UNDISPATCHED) {
      source.liveChanges().collect { change ->
        noteLive(change.rows)
        live.trySend(Unit)
      }
    }
    launch(start = CoroutineStart.UNDISPATCHED) { source.changes().collect { triggers.trySend(SyncReason.CONTENT_CHANGE) } }
    launch(start = CoroutineStart.UNDISPATCHED) { access.state.drop(1).collect { triggers.trySend(SyncReason.PERMISSION_CHANGED) } }
    triggers.trySend(SyncReason.FOREGROUND)
    var meta: Job? = null
    var recheck: Job? = null
    while (true) {
      // Il percorso rapido ha la precedenza (la prima clausola di `select` vince a parita').
      val reason: SyncReason? = select {
        live.onReceive { null }
        triggers.onReceive { it }
      }
      meta?.cancelAndJoin()
      if (reason == null) {
        try {
          syncLive()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          GalleryLog.w(TAG) { "percorso rapido fallito: ${e.javaClass.simpleName}" }
        }
      } else {
        recheck?.cancel()
        try {
          syncNow(reason)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          GalleryLog.w(TAG) { "giro in primo piano fallito: ${e.javaClass.simpleName}" }
        }
        // Pacchetto F: con assenze annotate che maturano (o un "non so" da riprovare, FS3-7), un giro da solo a quell'istante (piu' un margine),
        // con l'orologio monotono: senza, la prova aspettava il prossimo ritorno in primo piano o un cambiamento.
        nextConfirmAtMono?.takeIf { it > monotonicMs() }?.let { at ->
          recheck = launch {
            delay(at - monotonicMs() + config.absenceRecheckMargin.inWholeMilliseconds)
            triggers.trySend(SyncReason.FOREGROUND)
          }
        }
      }
      val pass = metadataPass ?: continue
      meta = launch {
        try {
          runMetaSlices(pass)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          GalleryLog.w(TAG) { "META in primo piano fallita: ${e.javaClass.simpleName}" }
        }
      }
    }
  }

  /**
   * La fase META in primo piano, a fette (GA-6). Una fetta dura al massimo `foregroundMetaBudget`; se il budget finisce prima del
   * lavoro (nella prima lettura di migliaia di foto: luogo, foto in movimento, raffiche) la fetta dopo parte da sola, dopo una
   * pausa che lascia respirare il telefono. Finisce con `Done` o con una pausa/un fallimento (permessi, memoria): da li' riparte
   * solo il giro seguente, che e' quello che sa se la causa e' passata. Un giro nuovo ferma tutto prima (`cancelAndJoin`).
   */
  private suspend fun runMetaSlices(pass: MetadataPass) {
    while (true) {
      if (pass.run(config.foregroundMetaBudget, priority) !is RunResult.BudgetExhausted) return
      delay(config.foregroundMetaPause)
    }
  }

  private enum class VolumeOutcome { CONTINUE, STOP }

  /** Pacchetto F: perche' una posizione e' candidata a diventare assente. */
  private enum class Evidence {
    /** Il MediaStore l'ha detta cancellata o nel cestino (`deleted_files`): una prova positiva, ma storica. */
    REPORTED,

    /** Il MediaStore non la mostra piu' (manca dagli `_ID`, non vista da una scansione completa): un'omissione, non una prova. */
    OMITTED,
  }

  /** Una riga con il suo posto. */
  private class Item(val row: MediaStoreRow, val location: Location.Phone)

  /** Un'osservazione per cui le regole chiedono l'hash completo. */
  private class Undecided(val item: Item, val observation: Observation, val decision: LinkDecision)

  /** Lo stato di un giro. */
  private inner class Run(private val reason: SyncReason, private val deadline: Long?) {
    private var seen = 0
    private var added = 0
    private var updated = 0
    private var vanished = 0
    private var ignored = 0
    private var pending = 0
    private var fullScan = false
    private var completed = true
    private var pause: PauseReason? = null
    private var failure: SyncFailure? = null
    private var mediaLocation = false
    private var deletedFilesAvailable: Boolean? = null
    private var absencesBlocked = 0

    /** P1 (revisione di Wave A): le righe che un lotto ha lasciato ad aspettare (permesso della posizione, byte non leggibili), per [recover]. */
    private var waitingRows = 0
    private var fullScansCompleted = 0
    private var reconcileVanished = 0
    private var purged = 0
    private var selection: MutableSet<MediaId>? = null
    private val ignoredBy = EnumMap<IgnoreReason, Int>(IgnoreReason::class.java)

    /** Il giro comincia con l'accesso completo: solo allora puo' dire di avere riletto tutto il telefono (e dedurre assenze). */
    private var startedWithFullAccess = false

    /** Audit 7: si stanno servendo le righe del percorso rapido (niente rientri da dentro un loro lotto). */
    private var servingLive = false

    /**
     * Audit 7 (cantiere 1): il giro del percorso rapido, da solo. Le righe accodate si leggono per `_ID` su ogni volume montato e si registrano;
     * niente cursore, niente assenze, niente stato pubblicato (il giro per generazione che segue lo aggiorna). Con un accesso non completo o il
     * telefono bloccato la coda si svuota: le righe le trova il giro per generazione quando potra'.
     */
    suspend fun executeLive(): SyncReport {
      if (!storageReady() || rowLookup == null) {
        clearLive()
        return SyncReport(completed = false)
      }
      access.refresh()
      val start = access.state.value
      if (start.media != MediaAccess.FULL) {
        clearLive()
        return SyncReport(completed = false)
      }
      mediaLocation = start.mediaLocation
      startedWithFullAccess = true
      try {
        serveLive(exclude = emptySet())
      } catch (e: CancellationException) {
        throw e
      } catch (e: SecurityException) {
        completed = false
        failure = SyncFailure.PERMISSION_LOST
      } catch (e: Exception) {
        completed = false
        if (isDiskFull(e)) failure = SyncFailure.DISK_FULL
        GalleryLog.w(TAG) { "percorso rapido interrotto: ${e.javaClass.simpleName}" }
      }
      if (ignoredBy.isNotEmpty()) {
        stats.update { s ->
          val counts = HashMap(s.ignored)
          ignoredBy.forEach { (k, v) -> counts[k] = (counts[k] ?: 0L) + v }
          s.copy(ignored = counts)
        }
      }
      return SyncReport(
        seen = liveSeen,
        added = added,
        updated = updated,
        ignored = ignored,
        pendingMediaLocation = pending,
        completed = completed,
      )
    }

    /** Righe del percorso rapido lette in questo giro (non contano nell'avanzamento della scansione). */
    private var liveSeen = 0

    /**
     * Audit 7 (cantiere 1): serve le righe indicate da Android, adesso. Dentro un giro lungo si chiama fra un lotto e l'altro e ogni
     * [PhoneSyncConfig.liveCheckEvery] righe di un lotto; [exclude] sono gli `_ID` del lotto in corso, che restano in coda e si servono dopo (il
     * lotto li ha gia' letti: registrarli qui prima di lui farebbe arrivare la sua lettura, piu' vecchia, per ultima).
     */
    private suspend fun serveLive(exclude: Set<Long>) {
      val lookup = rowLookup ?: return
      // Solo con l'accesso completo dall'inizio del giro: con le "foto selezionate" le righe nuove non sono dell'app.
      if (servingLive || !startedWithFullAccess) return
      val wanted = takeLive(exclude)
      if (wanted.isEmpty()) return
      servingLive = true
      try {
        for (volume in source.volumes().filter(::isValidMediaStoreVolume).sortedWith(PRIMARY_FIRST)) {
          val ids = wanted.filter { it.volume == null || it.volume == volume }.map { it.id }.distinct()
          if (ids.isEmpty()) continue
          val version = try {
            source.version(volume)
          } catch (e: CancellationException) {
            throw e
          } catch (e: SecurityException) {
            throw e
          } catch (e: Exception) {
            continue
          }
          val rows = lookup.rowsById(volume, ids)
          if (rows.isEmpty()) continue
          processBatch(version, rows, seenAt = clock(), ignoreGeneration = true) { null }
          // Le righe del percorso rapido non sono avanzamento della scansione: si contano a parte.
          seen -= rows.size
          liveSeen += rows.size
        }
      } finally {
        servingLive = false
      }
    }

    suspend fun execute(): SyncReport {
      // Il numero d'ordine degli avvisi di Android **prima di toccare il MediaStore**: un avviso arrivato dopo non e' coperto da questo giro.
      val ledger = rereads
      val noticeOrder = ledger?.noticeOrder()
      if (!storageReady()) {
        pause = PauseReason.STORAGE_LOCKED
        completed = false
        return finish()
      }
      access.refresh()
      val start = access.state.value
      runNumber++
      // Pacchetto F: le annotazioni valgono solo finche' l'accesso resta completo; con un accesso ridotto si ricomincia da capo.
      if (start.media != MediaAccess.FULL) forgetAllSuspects()
      if (start.media == MediaAccess.NONE) {
        // E-P15: permessi ritirati non vuol dire "il telefono e' vuoto". Nessuna lettura, nessuna scrittura.
        pause = PauseReason.NO_PERMISSION
        completed = false
        publishSelection(emptySet())
        return finish()
      }
      mediaLocation = start.mediaLocation
      startedWithFullAccess = start.media == MediaAccess.FULL
      if (start.media == MediaAccess.PARTIAL) selection = HashSet()
      try {
        val mounted = source.volumes().filter(::isValidMediaStoreVolume).sortedWith(PRIMARY_FIRST)
        handleUnmounted(mounted.toSet())
        for (volume in mounted) {
          if (syncVolume(volume, start.media) == VolumeOutcome.STOP) break
        }
        if (reason == SyncReason.MAINTENANCE && completed && start.media == MediaAccess.FULL) maintenance(mounted)
      } catch (e: CancellationException) {
        throw e
      } catch (e: OriginalBytesUnavailableException) {
        // Non dovrebbe risalire fin qui (le foto senza permesso restano in attesa), ma non e' una perdita di permessi.
        completed = false
        failure = SyncFailure.UNEXPECTED
      } catch (e: SecurityException) {
        completed = false
        failure = SyncFailure.PERMISSION_LOST
        access.refresh()
        if (access.state.value.media == MediaAccess.NONE) pause = PauseReason.NO_PERMISSION
      } catch (e: Exception) {
        completed = false
        if (isDiskFull(e)) {
          failure = SyncFailure.DISK_FULL
          pause = PauseReason.DISK_FULL
        } else {
          failure = SyncFailure.MEDIASTORE_ERROR
          GalleryLog.w(TAG) { "giro interrotto: ${e.javaClass.simpleName}" }
        }
      }
      val chosen = selection
      publishSelection(when {
        chosen != null -> chosen.toSet()
        pause == PauseReason.NO_PERMISSION -> emptySet()
        else -> null
      })
      val report = finish()
      if (ledger != null && noticeOrder != null) declareReread(ledger, noticeOrder)
      return report
    }

    /**
     * Il giro e' finito **bene** (completo, nessun errore ne' pausa, accesso completo dall'inizio alla fine): chi aspettava un avviso di Android con numero
     * minore o uguale a [order] puo' contare su questo giro. Il `change_seq` si legge **dopo** l'ultima scrittura del giro. Mai un'eccezione verso il chiamante:
     * senza dichiarazione chi aspetta resta chiuso fino al giro dopo, che e' il lato sicuro.
     */
    private suspend fun declareReread(ledger: RereadLedger, order: Long) {
      if (!startedWithFullAccess || !completed || failure != null || pause != null) return
      try {
        if (access.state.value.media != MediaAccess.FULL) return
        ledger.rereadFinished(order, catalog.changeSeq())
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        GalleryLog.w(TAG) { "rilettura non dichiarata: ${e.javaClass.simpleName}" }
      }
    }

    private fun finish(): SyncReport {
      scheduleConfirm()
      val report = SyncReport(
        seen = seen,
        added = added,
        updated = updated,
        vanished = vanished,
        ignored = ignored,
        pendingMediaLocation = pending,
        fullScan = fullScan,
        completed = completed,
      )
      statusFlow.value = when {
        pause != null -> SyncStatus.Paused(pause!!)
        pending > 0 -> SyncStatus.Paused(PauseReason.MEDIA_LOCATION_DENIED)
        else -> SyncStatus.Idle(clock())
      }
      stats.update { s ->
        val counts = HashMap(s.ignored)
        ignoredBy.forEach { (k, v) -> counts[k] = (counts[k] ?: 0L) + v }
        s.copy(
          lastRunAtMs = clock(),
          lastReason = reason,
          lastReport = report,
          lastFailure = failure,
          ignored = counts,
          deletedFilesAvailable = deletedFilesAvailable ?: s.deletedFilesAvailable,
          absencesBlocked = s.absencesBlocked + absencesBlocked,
          fullScansCompleted = s.fullScansCompleted + fullScansCompleted,
          reconcileVanished = s.reconcileVanished + reconcileVanished,
          purgedAbsences = s.purgedAbsences + purged,
          suspectedAbsences = suspects.values.sumOf { it.size },
        )
      }
      return report
    }

    // --- Volumi ------------------------------------------------------------------------------------------

    /** Volumi conosciuti e non montati (microSD tolta, E-P6): non raggiungibili, mai assenti. Al ritorno, completa. */
    private suspend fun handleUnmounted(mounted: Set<String>) {
      for (cursor in catalog.mediaStoreCursors()) {
        if (cursor.volume in mounted) continue
        forgetVolumeSuspects(cursor.volume)
        catalog.markVolumeUnavailable(cursor.volume)
        if (cursor.generation != null || cursor.deletedGeneration != null || cursor.scanEpoch != null) {
          catalog.saveMediaStoreCursor(cursor.copy(generation = null, deletedGeneration = null, scanEpoch = null, scanResumeAfterId = null))
        }
      }
    }

    private suspend fun syncVolume(volume: String, media: MediaAccess): VolumeOutcome {
      val version = try {
        source.version(volume)
      } catch (e: CancellationException) {
        throw e
      } catch (e: SecurityException) {
        throw e
      } catch (e: Exception) {
        // Volume in montaggio o sparito tra la lista e la domanda: lo si rivede al prossimo giro.
        completed = false
        return VolumeOutcome.CONTINUE
      }
      val cursor = catalog.mediaStoreCursor(volume)
      return when {
        media == MediaAccess.PARTIAL -> selectionScan(volume, version, cursor)
        cursor == null || cursor.msVersion != version || cursor.scanEpoch != null || cursor.generation == null ->
          fullScan(volume, version, cursor)
        else -> incremental(volume, version, cursor)
      }
    }

    /** Scansione completa, riprendibile; nessuna assenza scritta qui (pacchetto F): le non viste le giudica il confronto degli _ID. */
    private suspend fun fullScan(volume: String, version: String, previous: MediaStoreCursor?): VolumeOutcome {
      fullScan = true
      var cursor = if (previous != null && previous.scanEpoch != null && previous.msVersion == version) {
        previous
      } else {
        // La generazione si legge PRIMA di leggere le righe: cio' che cambia durante la scansione lo vede l'incrementale.
        val g0 = source.generation(volume)
        MediaStoreCursor(
          volume = volume,
          msVersion = version,
          generation = g0,
          deletedGeneration = g0,
          scanEpoch = clock(),
          scanResumeAfterId = null,
          lastFullScanAt = previous?.lastFullScanAt,
          lastReconcileAt = previous?.lastReconcileAt,
        ).also { catalog.saveMediaStoreCursor(it) }
      }
      val epoch = checkNotNull(cursor.scanEpoch)
      val total = try {
        source.allIds(volume).size
      } catch (e: CancellationException) {
        throw e
      } catch (e: SecurityException) {
        throw e
      } catch (e: Exception) {
        null
      }
      statusFlow.value = SyncStatus.Scanning(seen, total, full = true)
      while (true) {
        if (overBudget()) return interrupted()
        if (!stillFullAccess()) return interrupted()
        // Audit 7: fra un lotto e l'altro, prima le foto appena indicate da Android.
        serveLive(exclude = emptySet())
        val rows = source.query(volume, sinceGeneration = null, afterId = cursor.scanResumeAfterId, limit = config.batchSize)
        if (rows.isEmpty()) break
        val next = cursor.copy(scanResumeAfterId = rows.last().id)
        val floor = processBatch(version, rows, seenAt = epoch, ignoreGeneration = true) { f ->
          next.copy(generation = lower(next.generation, f))
        }
        cursor = next.copy(generation = lower(next.generation, floor))
        statusFlow.value = SyncStatus.Scanning(seen, total, full = true)
      }
      // Pacchetto F (FS-1, FS-2, FS-5): la fine della lettura **non scrive assenze**. Prima di chiudere la scansione gli _ID del volume devono
      // rispondere, non vuoti, e DOPO quella lettura l'accesso deve essere ancora completo e il volume montato con la stessa versione; se no
      // la scansione resta aperta (non conclusa: il giro dopo ripete solo questa parte). Le posizioni non viste le giudica il confronto degli
      // _ID, in due tempi: la prima osservazione e' subito dopo.
      val live = liveIdsOrNull(volume)
      if (live != null && live.isEmpty()) absencesBlocked++
      if (live == null || live.isEmpty() || !stillFullAccess() || !stillSameVolume(volume, version)) {
        // FS2-3: la fase finale non si e' conclusa. Il giro dopo rilegge dalla testa, non dopo la vecchia coda: le foto nuove (in testa)
        // entrano anche mentre la scansione resta aperta. Le righe gia' viste passano dalla scorciatoia del timbro.
        catalog.saveMediaStoreCursor(cursor.copy(scanResumeAfterId = null))
        // FS3-5: un volume senza righe (tutto cancellato, anche dopo un cambio di versione) non chiude la scansione, ma le sue posizioni si
        // annotano e si provano file per file come le altre: senza, i fantasmi restavano per sempre.
        if (live != null && live.isEmpty() && stillFullAccess() && stillSameVolume(volume, version)) reconcile(volume, scanOpen = true)
        return interrupted()
      }
      catalog.saveMediaStoreCursor(cursor.copy(scanEpoch = null, scanResumeAfterId = null, lastFullScanAt = clock()))
      fullScansCompleted++
      reconcile(volume)
      return VolumeOutcome.CONTINUE
    }

    /** Gli `_ID` del volume, o null se il MediaStore non risponde (un errore non e' "nessuna riga"). */
    private suspend fun liveIdsOrNull(volume: String): LongArray? = try {
      source.allIds(volume)
    } catch (e: CancellationException) {
      throw e
    } catch (e: SecurityException) {
      throw e
    } catch (e: Exception) {
      null
    }

    /** Pacchetto F (FS-1, FS-2): il volume e' ancora montato e con la stessa versione del MediaStore (un errore vale "no"). */
    private suspend fun stillSameVolume(volume: String, version: String): Boolean = try {
      volume in source.volumes() && source.version(volume) == version
    } catch (e: CancellationException) {
      throw e
    } catch (e: SecurityException) {
      throw e
    } catch (e: Exception) {
      false
    }

    /** Le righe cambiate dopo la generazione salvata, poi le cancellazioni come accelerazione. */
    private suspend fun incremental(volume: String, version: String, cursor: MediaStoreCursor): VolumeOutcome {
      val since = checkNotNull(cursor.generation)
      val now = source.generation(volume)
      // Generazioni sparite o tornate indietro senza cambio di versione: non ci si fida, scansione completa.
      if (now == null || now < since) return fullScan(volume, version, cursor.copy(generation = null))
      // Pacchetto F (12/11): al ritorno in primo piano (e con "Aggiorna") gli _ID si confrontano con la cache anche se la generazione e' ferma.
      // Le cancellazioni fatte ad app chiusa possono non lasciare traccia: `deleted_files` puo' rispondere vuoto alle app, la stima "generazione
      // salita piu' delle righe viste" sbaglia quando una transazione porta piu' righe (Quick Share, WhatsApp), e il giro in background puo'
      // aver gia' portato avanti la generazione. Prima restava solo la manutenzione notturna in carica.
      val onReturn = reason in RETURN_REASONS
      if (now == since) {
        if (onReturn && quickReconcileDue(cursor, volume) && !settledAt(volume, version, now)) reconcile(volume)
        return VolumeOutcome.CONTINUE
      }
      val seenIds = HashSet<Long>()
      var after: Long? = null
      var floor: Long? = null
      var returned = 0L
      statusFlow.value = SyncStatus.Scanning(seen, null, full = false)
      while (true) {
        if (overBudget()) return interrupted()
        // Audit 7: fra un lotto e l'altro, prima le foto appena indicate da Android.
        serveLive(exclude = emptySet())
        val rows = source.query(volume, sinceGeneration = since, afterId = after, limit = config.batchSize)
        if (rows.isEmpty()) break
        rows.forEach { seenIds += it.id }
        returned += rows.size
        val f = processBatch(version, rows, seenAt = clock(), ignoreGeneration = false) { null }
        floor = minOfNullable(floor, f)
        after = rows.last().id
        statusFlow.value = SyncStatus.Scanning(seen, null, full = false)
      }
      val deletedFrom = cursor.deletedGeneration ?: since
      val deleted = try {
        source.deletedSince(volume, deletedFrom)
      } catch (e: CancellationException) {
        throw e
      } catch (e: SecurityException) {
        throw e
      } catch (e: Exception) {
        null
      }
      deletedFilesAvailable = deleted != null
      var explained = returned
      var reported: List<PhonePosition> = emptyList()
      if (deleted != null) {
        explained += deleted.count { (it.generationModified ?: Long.MIN_VALUE) in (since + 1)..now }
        // Solo fino alla generazione letta prima della query (le altre al prossimo giro, con le righe che le seguono) e
        // mai una riga che la query ha appena visto viva (cestino svuotato e ripristinato con lo stesso _ID).
        val gone = deleted.asSequence()
          .filter { (it.generationModified ?: Long.MIN_VALUE) <= now && it.id !in seenIds }
          .map { it.id }
          .distinct()
          .toList()
        reported = gone.flatMap { reads.positionsAtMediaStoreRow(volume, it, version) }.distinctBy { it.key }
      }
      // Un provider che ha risposto senza permessi non deve far avanzare la generazione oltre righe mai viste.
      if (!stillFullAccess()) return interrupted()
      catalog.saveMediaStoreCursor(
        cursor.copy(
          generation = minOf(now, floor ?: now),
          deletedGeneration = if (deleted != null) now else cursor.deletedGeneration,
        ),
      )
      // Pacchetto F (FS2-1, FS3-3): una riga che il MediaStore dice cancellata (o finita nel cestino) e' una notizia **storica**: puo' essere
      // gia' tornata. Diventa assente subito solo con la prova attuale ([confirmGone]: controllo puntuale e disco certo); con un "non so" entra
      // fra le annotazioni, come un'omissione.
      if (reported.isNotEmpty()) confirmGone(volume, version, reported, Evidence.REPORTED, alive = null, wave = false)
      // La generazione e' salita piu' di quanto spieghino le righe viste e quelle tolte: probabilmente cancellazioni che
      // `deleted_files` non dice (sull'emulatore API 37 risponde vuoto alle app). Si confrontano gli _ID con la cache
      // subito, al massimo ogni [PhoneSyncConfig.quickReconcileEvery], invece di aspettare la manutenzione quotidiana.
      if ((now - since > explained || onReturn) && quickReconcileDue(cursor, volume)) reconcile(volume)
      return VolumeOutcome.CONTINUE
    }

    /**
     * Wave A3: con annotazioni da provare sul volume vale [PhoneSyncConfig.suspectReconcileEvery] (la prova non aspetta il confronto lento),
     * altrimenti [PhoneSyncConfig.quickReconcileEvery]. P1 (revisione di Wave A): le annotazioni si chiedono a [notedFor], che dopo un riavvio
     * le riprende dal disco: prima la memoria era vuota finche' un confronto non le leggeva, e il primo confronto aspettava l'intervallo lento
     * (30 minuti) anche con annotazioni da provare dopo 2.
     */
    private suspend fun quickReconcileDue(cursor: MediaStoreCursor, volume: String): Boolean {
      val every = (if (notedFor(volume).isEmpty()) config.quickReconcileEvery else config.confirmEvery) ?: return false
      val last = cursor.lastReconcileAt ?: return true
      return clock() - last >= every.inWholeMilliseconds || clock() < last
    }

    /**
     * Wave A3 (P0-3): questo processo ha gia' confrontato il volume con la versione [version] alla generazione [generation] e non resta niente da
     * provare (vedi [reconciledAtGeneration]). Le generazioni ripartono con una versione nuova: per questo conta anche la versione.
     */
    private suspend fun settledAt(volume: String, version: String, generation: Long): Boolean {
      val settled = reconciledAtGeneration[volume] ?: return false
      if (settled.version != version || settled.generation != generation) return false
      // P1: un recupero puntuale senza esito scade: si rifa' il confronto anche a generazione ferma.
      if (settled.untilMono != null && monotonicMs() >= settled.untilMono) {
        reconciledAtGeneration.remove(volume)
        return false
      }
      return notedFor(volume).isEmpty()
    }

    /**
     * Accesso parziale (E-P1): solo le righe selezionate, nessuna assenza, nessuna ripresa. Il cursore torna a
     * "scansione completa da fare": con l'accesso completo si riparte da una scansione intera, che e' l'unica a poter
     * dedurre assenze.
     */
    private suspend fun selectionScan(volume: String, version: String, previous: MediaStoreCursor?): VolumeOutcome {
      val reset = MediaStoreCursor(
        volume = volume,
        msVersion = version,
        lastFullScanAt = previous?.lastFullScanAt,
        lastReconcileAt = previous?.lastReconcileAt,
      )
      if (previous != reset) catalog.saveMediaStoreCursor(reset)
      var after: Long? = null
      statusFlow.value = SyncStatus.Scanning(seen, null, full = false)
      while (true) {
        if (overBudget()) return interrupted()
        val rows = source.query(volume, sinceGeneration = null, afterId = after, limit = config.batchSize)
        if (rows.isEmpty()) break
        processBatch(version, rows, seenAt = clock(), ignoreGeneration = true) { null }
        val chosen = checkNotNull(selection)
        for (row in rows) {
          val location = row.locationOrNull(version) ?: continue
          reads.mediaIdAt(location.key)?.let { chosen += it }
        }
        after = rows.last().id
      }
      return VolumeOutcome.CONTINUE
    }

    // --- Manutenzione ------------------------------------------------------------------------------------

    /** La riconciliazione quotidiana degli `_ID` (la verita' dietro `deleted_files`) e la pulizia delle assenze scadute. */
    private suspend fun maintenance(mounted: List<String>) {
      for (volume in mounted) {
        if (overBudget()) return
        reconcile(volume)
      }
      purged += catalog.purgeExpiredAbsences(config.purgeCap)
    }

    /**
     * Il confronto degli `_ID` con la cache (la verita' dietro `deleted_files`), pacchetto F (FS-1, FS2-2, FS3-1..7):
     * - prima le posizioni del catalogo, poi gli `_ID` del MediaStore (un file salvato dall'app in mezzo non sembra sparito); con un accesso non
     *   piu' completo o il volume cambiato DOPO la lettura non si conclude niente;
     * - **recupero**: una posizione assente torna presente, anche a generazione ferma, se il suo `_ID` e' di nuovo vivo o se nel suo posto c'e'
     *   di nuovo una riga con un `_ID` che il catalogo non conosce (a scorrimento, FS3-4);
     * - una posizione presente con un `_ID` che manca, o con un `_ID` di un'altra versione, si **annota** (su disco) e basta: un'omissione non e'
     *   una prova. Anche con zero `_ID` vivi (FS3-5: l'ultima foto, tutto il volume);
     * - un'annotazione si prova in un giro successivo di questo processo e dopo [PhoneSyncConfig.absenceConfirmAfter] (orologio monotono; una
     *   ripresa dal disco vuole prima una nuova osservazione in questo processo), con la stessa versione. Diventa assente solo se il controllo
     *   puntuale non la trova **e** il disco dice con certezza che il file non c'e' ([confirmGone]); "non so" la lascia annotata, senza scadenza;
     * - un'ondata (almeno `max(vanishAlarmMin, vivi)` mancanti) si prova solo con [PhoneSyncConfig.waveProbeSample] vivi di controllo: con meno
     *   non si prova e non si annota niente (le annotazioni non potrebbero diventare niente).
     */
    private suspend fun reconcile(volume: String, scanOpen: Boolean = false) {
      val cursor = catalog.mediaStoreCursor(volume) ?: return
      // Una scansione completa da fare viene prima (salvo un volume senza righe, FS3-5, che la tiene aperta). Su API 29 la generazione non c'e'
      // mai: li' ogni giro e' una scansione completa, e il confronto viene dopo.
      if (cursor.scanEpoch != null && !scanOpen) return
      // Wave A3: letta prima della fotografia, cosi' un cambiamento durante il confronto la fa salire (vedi [reconciledAtGeneration]).
      val generationAtStart = source.generation(volume)
      if (cursor.generation == null && generationAtStart != null) return
      val version = source.version(volume)
      if (cursor.msVersion != version) return
      // P1 (revisione di Wave A): un confronto cominciato non conta come fatto finche' non arriva in fondo (sotto): se si ferma prima (accesso
      // ridotto, volume cambiato, ondata senza vivi di controllo), il ritorno dopo lo rifa' anche a generazione ferma.
      reconciledAtGeneration.remove(volume)
      // Wave A3 (P0-3): la fotografia senza le revisioni delle osservazioni (una sottoquery per riga): servono solo a chi va provato (sotto).
      val positions = reads.phonePositionsUnrevised(volume)
      val live = source.allIds(volume)
      // Un permesso ridotto mentre si leggevano gli _ID ("foto selezionate") li riduce alla selezione; un volume tolto li svuota a meta'.
      if (!stillFullAccess() || !stillSameVolume(volume, version)) {
        completed = false
        return
      }
      // Con la scansione aperta si confronta solo un volume senza righe (FS3-5): se adesso risponde, la chiude il giro dopo.
      if (scanOpen && live.isNotEmpty()) return
      if (live.isEmpty() && !scanOpen) absencesBlocked++
      val liveSet = HashSet<Long>(live.size * 2)
      live.forEach { liveSet += it }

      val recovery = recover(volume, version, positions, liveSet)

      val missing = positions.filter { it.present && it.idFor(version).let { id -> id == null || id !in liveSet } }
      catalog.saveMediaStoreCursor(cursor.copy(lastReconcileAt = clock()))
      val wave = missing.size >= maxOf(config.vanishAlarmMin, live.size)
      // Wave A3 (P0-3): i vivi (decine di migliaia, ordinati per chiave) servono solo alla prova; qui basta quanti sono, e solo in un'ondata.
      if (wave && positions.count { it.isAliveIn(version, liveSet) } < config.waveProbeSample) {
        // Un'ondata senza abbastanza vivi di controllo (un provider vuoto, un volume svuotato tutto): nessuna prova possibile.
        absencesBlocked++
        return
      }
      val noted = notedFor(volume)
      val missingKeys = missing.mapTo(HashSet()) { it.key }
      val now = clock()
      val nowMono = monotonicMs()
      // Fuori chi non manca piu' o e' di un'altra versione; rifatta adesso una ripresa dal disco "dal futuro" (l'orologio e' tornato indietro).
      val dropped = noted.filter { (key, s) -> key !in missingKeys || s.msVersion != version || (s.firstMono == null && s.firstAt > now) }
      dropped.keys.forEach { noted.remove(it) }
      val added = missing.filter { it.key !in noted }
      added.forEach { noted[it.key] = Suspect(now, nowMono, runNumber, version) }
      // Una ripresa dal disco che manca ancora: vista in questo processo adesso; la prova, in un giro dopo.
      missing.forEach { p -> noted[p.key]?.takeIf { it.seenRun == 0L }?.seenRun = runNumber }
      if (dropped.isNotEmpty() || added.isNotEmpty()) {
        catalog.updatePhoneSuspects(
          volume,
          put = added.associate { it.key to PhoneSuspect(now, version) },
          remove = dropped.mapValues { (_, s) -> PhoneSuspect(s.firstAt, s.msVersion) },
        )
        if (added.isNotEmpty()) suspectsOnDisk = true
      }
      val due = missing.filter { p -> noted[p.key]?.let { isDue(it, now, nowMono) } == true }
      if (due.isNotEmpty()) {
        val alive = positions.filter { it.isAliveIn(version, liveSet) }.sortedBy { it.key.value }
        // FS4-1: la revisione dell'osservazione si legge adesso, prima del controllo puntuale e del disco: una nuova osservazione da qui in poi
        // la cambia e la posizione non si segna.
        confirmGone(volume, version, reads.withRevisions(due), Evidence.OMITTED, alive, wave)
      }
      // P1 (revisione di Wave A): il confronto e' arrivato in fondo. Conta come fatto a [generationAtStart] solo se nessuna lettura del giro si e'
      // fermata ([completed]: accesso ridotto, volume cambiato, budget) e il recupero non ha lasciato niente per il giro dopo (FS3-4: pezzi degli
      // sconosciuti, assenti con l'`_ID` vivo, righe volute in scrittura o non leggibili adesso). Un recupero che ha chiesto il controllo puntuale
      // senza trovare niente vale al piu' [PhoneSyncConfig.absenceUnknownRetry].
      if (generationAtStart != null && completed && recovery != Recovery.UNFINISHED) {
        val until = if (recovery == Recovery.CHECKED) monotonicMs() + config.absenceUnknownRetry.inWholeMilliseconds else null
        reconciledAtGeneration[volume] = Settled(version, generationAtStart, until)
      }
    }

    /** Presente con l'`_ID` della versione [version] fra quelli vivi del MediaStore (un vivo di controllo possibile). */
    private fun PhonePosition.isAliveIn(version: String, liveSet: Set<Long>): Boolean = present && idFor(version)?.let { it in liveSet } == true

    /**
     * FS3-2: un'annotazione e' matura se e' stata vista mancare in un giro precedente di questo processo e da abbastanza tempo: con l'orologio
     * monotono se e' nata qui; con quello di riferimento (salvato su disco) se e' ripresa da un processo prima, dopo la nuova osservazione.
     */
    private fun isDue(s: Suspect, now: Long, nowMono: Long): Boolean {
      if (s.seenRun == 0L || s.seenRun >= runNumber) return false
      val wait = config.absenceConfirmAfter.inWholeMilliseconds
      val first = s.firstMono
      return if (first != null) nowMono - first >= wait else now >= s.firstAt && now - s.firstAt >= wait
    }

    /**
     * Il prossimo giro da solo in primo piano (orologio monotono): quando matura un'annotazione vista in questo processo, o il nuovo tentativo
     * dopo un "non so" (FS3-7), mai prima che un confronto sia di nuovo permesso ([PhoneSyncConfig.quickReconcileEvery]). Solo istanti futuri:
     * un'annotazione matura e non provata non fa girare a vuoto. Senza controllo puntuale o prova del disco, nessuno (non si proverebbe niente).
     */
    private fun scheduleConfirm() {
      val every = config.confirmEvery?.inWholeMilliseconds
      if (fileProbe == null || pointCheck == null || every == null) {
        nextConfirmAtMono = null
        return
      }
      val now = clock()
      val nowMono = monotonicMs()
      val wait = config.absenceConfirmAfter.inWholeMilliseconds
      val ready = suspects.values.asSequence().flatMap { it.values.asSequence() }.filter { it.seenRun != 0L }.map { s ->
        val first = s.firstMono
        val matureAt = if (first != null) first + wait else nowMono + (s.firstAt + wait - now).coerceAtLeast(0)
        // Vista solo in questo giro: la prova e' in un giro dopo.
        if (s.seenRun >= runNumber) maxOf(matureAt, nowMono + 1) else matureAt
      }.filter { it > nowMono }.minOrNull()
      val next = listOfNotNull(ready, unknownRetryAtMono.values.filter { it > nowMono }.minOrNull()).minOrNull()
      nextConfirmAtMono = next?.let { maxOf(it, nowMono + every) }
    }

    /**
     * La prova, uguale per tutte le strade (pacchetto F, criterio del terzo giro): una posizione diventa assente **solo** se il controllo
     * puntuale non la trova (per `_ID` e per posto, chiavi canoniche) **e** il disco dice con certezza che il file non c'e' (`stat` con ENOENT
     * confermato dalla cartella visibile, e tutti i vivi di controllo visti). Ogni candidato si chiede sempre al disco: un "c'e'" e' un veto.
     * "Non so" non scrive mai: un'omissione resta annotata, una cancellazione detta dal MediaStore entra fra le annotazioni (FS3-3). Accesso,
     * volume, versione e generazione si ricontrollano dopo l'ultima lettura e prima di ogni lotto (con la generazione cambiata il controllo si
     * rifa' una volta); ogni lotto e' una transazione che segna solo le posizioni ancora come le ha lette la fotografia (FS3-6).
     *
     * Limite dichiarato: un file in scrittura di un'altra app che ne' il MediaStore ne' FUSE mostrano risponde come un file cancellato; torna
     * presente da solo quando viene pubblicato.
     */
    private suspend fun confirmGone(
      volume: String,
      version: String,
      candidates: List<PhonePosition>,
      evidence: Evidence,
      alive: List<PhonePosition>?,
      wave: Boolean,
    ) {
      val check = pointCheck
      val probe = fileProbe
      if (check == null || probe == null) {
        // Senza controllo puntuale o senza prova del disco nessuna assenza: meglio un fantasma in piu'.
        if (evidence == Evidence.REPORTED) noteReported(volume, version, candidates)
        return
      }
      candidates.forEach { unknownRetryAtMono.remove(it.key) }
      var pending = candidates
      repeat(2) {
        val generation = source.generation(volume)
        val found = check.stillThere(volume, pending.mapNotNull { it.idFor(version) }, pending.map { it.place })
        val foundIds = found.mapTo(HashSet()) { it.row.id }
        // Il posto si confronta con la chiave del catalogo (maiuscole e Unicode normalizzati), non con le stringhe del MediaStore.
        val foundKeys = found.mapNotNullTo(HashSet()) { it.row.locationOrNull(version)?.key }
        val there = pending.filterTo(HashSet()) { p -> p.idFor(version)?.let { it in foundIds } == true || p.key in foundKeys }
        forgetSuspects(volume, there.map { it.key })
        // Chi c'e' e non e' in scrittura si rilegge: una posizione con l'_ID di un'altra versione impara quello nuovo.
        val readable = found.filter { !it.pending }.map { it.row }.distinctBy { it.id }
        if (readable.isNotEmpty()) processBatch(version, readable, seenAt = clock(), ignoreGeneration = true) { null }
        val gone = pending.filter { it !in there }
        if (gone.isEmpty()) return
        // Il disco: ogni candidato sempre, poi i vivi di controllo, che deve vedere tutti perche' un suo "non c'e'" valga.
        val answers = gone.associateWith { probe.exists(volume, it.place) }
        val controls = controlsFor(volume, gone, alive, wave)
        val trusted = controls.all { probe.exists(volume, it.place) == true }
        if (!trusted) absencesBlocked++
        val proven = if (trusted) gone.filter { answers[it] == false } else emptyList()
        val unsure = gone.filter { answers[it] == null || (answers[it] == false && !trusted) }
        if (unsure.isNotEmpty()) retryAfterUnknown(unsure)
        if (evidence == Evidence.REPORTED) noteReported(volume, version, unsure)
        // Dopo l'ultima lettura (controllo puntuale, disco): accesso completo, stesso volume, stessa versione. Se no il giro non e' concluso.
        if (!stillFullAccess() || !stillSameVolume(volume, version)) {
          completed = false
          if (evidence == Evidence.REPORTED) noteReported(volume, version, proven)
          return
        }
        if (proven.isEmpty()) return
        // La generazione e' cambiata dopo il controllo puntuale (una riga ripristinata, pubblicata): il controllo si rifa', una volta.
        if (source.generation(volume) != generation) {
          pending = proven
          return@repeat
        }
        writeAbsent(volume, version, proven, evidence, generation)
        return
      }
      // La generazione non sta ferma: niente si scrive adesso, si riprova.
      retryAfterUnknown(pending)
      if (evidence == Evidence.REPORTED) noteReported(volume, version, pending)
    }

    /** Le assenze provate, a lotti: ognuno una transazione, con accesso, volume, versione e generazione ricontrollati prima. */
    private suspend fun writeAbsent(volume: String, version: String, proven: List<PhonePosition>, evidence: Evidence, generation: Long?) {
      for ((index, chunk) in proven.chunked(config.vanishCap).withIndex()) {
        val stop = when {
          overBudget() || !stillFullAccess() || !stillSameVolume(volume, version) -> {
            completed = false
            true
          }
          source.generation(volume) != generation -> {
            retryAfterUnknown(proven.drop(index * config.vanishCap))
            true
          }
          else -> false
        }
        if (stop) {
          if (evidence == Evidence.REPORTED) noteReported(volume, version, proven.drop(index * config.vanishCap))
          return
        }
        val marked = catalog.markPhoneVanishedIfUnchanged(chunk.map { it.observed() })
        vanished += marked
        if (evidence == Evidence.OMITTED) reconcileVanished += marked
        forgetSuspects(volume, chunk.map { it.key })
      }
    }

    /**
     * FS3-1: i vivi di controllo, che il disco deve vedere tutti perche' un suo "non c'e'" valga: fino a [PhoneSyncConfig.probeSample] nella
     * cartella di ogni candidato (lo stesso contesto di visibilita') e, sparsi in ordine di chiave su tutto il volume, altri
     * [PhoneSyncConfig.probeSample]; in un'ondata [PhoneSyncConfig.waveProbeSample] (che ci siano tutti lo garantisce [reconcile], che senza
     * abbastanza vivi non prova un'ondata). Mai un candidato o una posizione annotata. Senza vivi affatto (l'ultima foto) la lista e' vuota:
     * decide la cartella visibile del disco (FS3-5). [alive] sono le posizioni con l'`_ID` vivo (dal confronto); null per le cancellazioni
     * dette, che li prendono dal catalogo.
     */
    private suspend fun controlsFor(volume: String, gone: List<PhonePosition>, alive: List<PhonePosition>?, wave: Boolean): List<PhonePosition> {
      val noted = suspects[volume].orEmpty()
      val excluded = gone.mapTo(HashSet()) { it.key }
      val folders = gone.mapNotNull { folderOf(volume, it) }.distinct()
      val pool: List<PhonePosition>
      val sameFolder: List<PhonePosition>
      if (alive != null) {
        pool = alive.filter { it.key !in excluded && it.key !in noted }
        val byFolder = pool.groupBy { folderOf(volume, it) }
        sameFolder = folders.flatMap { byFolder[it].orEmpty().take(config.probeSample) }
      } else {
        val limit = config.probeSample + excluded.size + CONTROL_SLACK
        sameFolder = folders.flatMap { f ->
          reads.presentInFolder(f, limit).filter { it.key !in excluded && it.key !in noted }.take(config.probeSample)
        }
        pool = reads.presentOnVolume(volume, limit).filter { it.key !in excluded && it.key !in noted }
      }
      val need = if (wave) config.waveProbeSample else config.probeSample
      return (sameFolder + spread(pool, need)).distinctBy { it.key }
    }

    private fun folderOf(volume: String, p: PhonePosition): String? = try {
      Location.Phone(volume, p.place.relativePath, p.place.displayName).folderKey
    } catch (e: IllegalArgumentException) {
      null
    }

    /** FS3-7: una prova finita in "non so" (o con la generazione che non sta ferma) si riprova in primo piano, non prima del limite. */
    private fun retryAfterUnknown(positions: List<PhonePosition>) {
      val at = monotonicMs() + config.absenceUnknownRetry.inWholeMilliseconds
      positions.forEach { unknownRetryAtMono[it.key] = at }
    }

    /** FS3-3: una cancellazione detta dal MediaStore senza prova attuale entra fra le annotazioni, vista adesso in questo processo. */
    private suspend fun noteReported(volume: String, version: String, positions: List<PhonePosition>) {
      if (positions.isEmpty()) return
      val noted = notedFor(volume)
      val now = clock()
      val nowMono = monotonicMs()
      val added = positions.filter { it.key !in noted }.distinctBy { it.key }
      if (added.isEmpty()) return
      added.forEach { noted[it.key] = Suspect(now, nowMono, runNumber, version) }
      catalog.updatePhoneSuspects(volume, put = added.associate { it.key to PhoneSuspect(now, version) }, remove = emptyMap())
      suspectsOnDisk = true
    }

    /**
     * Recupero (FS-1, FS2-5, FS3-4): posizioni assenti il cui `_ID` (della stessa versione) e' di nuovo vivo, o nel cui posto c'e' di nuovo una
     * riga con un `_ID` che il catalogo non conosce. Le righe si rileggono e la registrazione le rimette presenti (stesso media, dalle impronte).
     * Gli `_ID` sconosciuti si guardano a scorrimento, al piu' [PhoneSyncConfig.recoverCap] per giro, dal piu' alto: il giro dopo riprende sotto
     * l'ultimo (punto di ripresa su disco) e, finiti, ricomincia. Cosi' un ripristinato "sotto" migliaia di sconosciuti torna in pochi giri.
     * Wave A3: [Recovery.UNFINISHED] se resta qualcosa da guardare al giro dopo: un pezzo degli sconosciuti, un'assente con l'`_ID` vivo (quelle
     * appena rilette si ricontrollano una volta, a generazione ferma, prima di dare il confronto per fatto) e, P1 (revisione di Wave A), una
     * lettura incompleta: una riga voluta in scrittura (`IS_PENDING`) o che la registrazione non ha potuto leggere adesso. [Recovery.CHECKED]
     * se il controllo puntuale c'e' stato e non ha lasciato niente (un esito che scade: vedi [reconciledAtGeneration]); [Recovery.NOTHING] se
     * non serviva.
     */
    private suspend fun recover(volume: String, version: String, positions: List<PhonePosition>, liveSet: Set<Long>): Recovery {
      val check = pointCheck ?: return Recovery.NOTHING
      val absent = positions.filter { !it.present }
      if (absent.isEmpty()) return Recovery.NOTHING
      val sameId = absent.mapNotNullTo(HashSet()) { p -> p.idFor(version)?.takeIf { it in liveSet } }
      val known = positions.mapNotNullTo(HashSet()) { it.idFor(version) }
      val after = catalog.phoneRecoverCursor(volume)
      val below = liveSet.filter { it !in known && (after == null || it < after) }.sortedDescending()
      val unknown = below.take(config.recoverCap)
      val next = if (below.size > unknown.size) unknown.lastOrNull() else null
      if (next != after) catalog.savePhoneRecoverCursor(volume, next)
      if (sameId.isEmpty() && unknown.isEmpty()) return if (next == null) Recovery.NOTHING else Recovery.UNFINISHED
      val absentKeys = absent.mapTo(HashSet()) { it.key }
      val wanted = check.stillThere(volume, sameId + unknown, emptyList())
        .filter { it.row.id in sameId || it.row.locationOrNull(version)?.key in absentKeys }
      val rows = wanted.filter { !it.pending }.map { it.row }.distinctBy { it.id }
      val waitingBefore = waitingRows
      if (rows.isNotEmpty()) processBatch(version, rows, seenAt = clock(), ignoreGeneration = true) { null }
      // P1: una riga voluta in scrittura, o rimasta ad aspettare (permesso della posizione, byte non leggibili), non e' recuperata: si riguarda.
      val incomplete = wanted.any { it.pending } || waitingRows > waitingBefore
      return if (next == null && sameId.isEmpty() && !incomplete) Recovery.CHECKED else Recovery.UNFINISHED
    }

    // --- Annotazioni ------------------------------------------------------------------------------------

    /** Le annotazioni di [volume]: dalla memoria, o dal disco la prima volta che il processo incontra il volume (non ancora riviste). */
    private suspend fun notedFor(volume: String): HashMap<LocationKey, Suspect> = suspects.getOrPut(volume) {
      HashMap<LocationKey, Suspect>().apply {
        catalog.phoneSuspects(volume).forEach { (key, s) -> put(key, Suspect(s.firstAtMillis, firstMono = null, seenRun = 0, msVersion = s.msVersion)) }
      }
    }

    private suspend fun forgetSuspects(volume: String, keys: Collection<LocationKey>) {
      val noted = suspects[volume] ?: return
      keys.forEach { unknownRetryAtMono.remove(it) }
      val removed = keys.mapNotNull { key -> noted.remove(key)?.let { key to PhoneSuspect(it.firstAt, it.msVersion) } }.toMap()
      if (removed.isNotEmpty()) catalog.updatePhoneSuspects(volume, emptyMap(), removed)
    }

    private suspend fun forgetVolumeSuspects(volume: String) {
      suspects.remove(volume)
      if (suspectsOnDisk) catalog.clearPhoneSuspects(volume)
    }

    private suspend fun forgetAllSuspects() {
      suspects.clear()
      // Wave A3: anche i confronti fatti valgono solo con l'accesso completo; tornato completo si riconfronta.
      reconciledAtGeneration.clear()
      nextConfirmAtMono = null
      unknownRetryAtMono.clear()
      if (!suspectsOnDisk) return
      try {
        catalog.clearPhoneSuspects()
        suspectsOnDisk = false
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        GalleryLog.w(TAG) { "annotazioni non tolte: ${e.javaClass.simpleName}" }
      }
    }

    // --- Un lotto ----------------------------------------------------------------------------------------

    /**
     * Un lotto di righe: scorciatoia del timbro, impronte, registrazione. [cursorAfter] costruisce, dato il "pavimento"
     * delle righe vive ma non elaborabili adesso, il cursore da salvare **con l'ultima scrittura** del lotto. Restituisce
     * il pavimento: la generazione salvata non deve superarlo, cosi' quelle righe tornano al prossimo incrementale.
     */
    private suspend fun processBatch(
      version: String,
      rows: List<MediaStoreRow>,
      seenAt: Long,
      ignoreGeneration: Boolean,
      cursorAfter: (floor: Long?) -> MediaStoreCursor?,
    ): Long? {
      seen += rows.size
      val items = ArrayList<Item>(rows.size)
      for (row in rows) {
        val location = row.locationOrNull(version)
        when {
          location == null -> ignore(IgnoreReason.INVALID_NAME)
          row.size <= 0L -> ignore(IgnoreReason.ZERO_BYTES)
          else -> items += Item(row, location)
        }
      }

      // 1. Scorciatoia del timbro: nessun byte letto per cio' che non e' cambiato.
      val confirmed = if (items.isEmpty()) {
        emptyList()
      } else {
        confirmInChunks(items.map { PhoneStamp(it.location, it.row.stamp()) }, seenAt, ignoreGeneration)
      }

      // 2. Impronte rapide per il resto. Le foto senza il permesso della posizione (audit 7): dai byte come li vede l'app, solo se
      //    l'oscuramento non li ha toccati; le altre aspettano (D9, E-P21). Ogni tanto, le righe appena indicate da Android (percorso rapido).
      val waiting = ArrayList<Item>()
      val observed = ArrayList<Pair<Item, Observation>>()
      val batchIds = if (servingLive) emptySet() else rows.mapTo(HashSet()) { it.id }
      var opened = 0
      items.forEachIndexed { index, item ->
        if (confirmed[index]) return@forEachIndexed
        if (!servingLive && opened > 0 && opened % config.liveCheckEvery == 0) serveLive(exclude = batchIds)
        opened++
        when (val read = quickRead(item.row)) {
          is QuickRead.Ok -> observed += item to observationOf(item, read.fingerprint)
          QuickRead.ZeroBytes -> ignore(IgnoreReason.ZERO_BYTES)
          QuickRead.NotMedia -> ignore(IgnoreReason.NOT_MEDIA)
          QuickRead.OriginalUnavailable -> {
            // Senza il permesso della posizione (o ritirato a meta' giro: da qui in poi le foto si leggono come le vede l'app) una foto
            // con la posizione nei byte aspetta il permesso.
            if (item.row.type == RowType.IMAGE) mediaLocation = false
            pending++
            waiting += item
          }
          QuickRead.Unreadable -> {
            ignoredBy.merge(IgnoreReason.UNREADABLE, 1) { a, b -> a + b }
            waiting += item
          }
        }
      }

      // 3. I posti conosciuti che non si possono leggere adesso restano vivi con il timbro di prima: mai un'assenza per
      //    un file che c'e' (una foto modificata mentre il permesso della posizione e' negato, un file in scrittura).
      if (waiting.isNotEmpty()) keepAlive(waiting, seenAt)
      waitingRows += waiting.size
      val floor = waiting.mapNotNull { it.row.generationModified }.minOrNull()?.minus(1)

      // 4. Registrazione, con il cursore nell'ultima scrittura del lotto.
      record(observed, seenAt, cursorAfter(floor))
      return floor
    }

    /** L'impronta rapida di una riga: le foto senza il permesso della posizione solo dai byte che l'oscuramento non ha toccato (audit 7). */
    private suspend fun quickRead(row: MediaStoreRow): QuickRead {
      if (row.type != RowType.IMAGE || mediaLocation) return PhoneFingerprints.quick(source, row)
      val seenBytes = asSeen ?: return QuickRead.OriginalUnavailable
      return PhoneFingerprints.quickAsSeen(seenBytes, row)
    }

    private suspend fun keepAlive(waiting: List<Item>, seenAt: Long) {
      val stamps = waiting.mapNotNull { item -> reads.storedStamp(item.location.key)?.let { PhoneStamp(item.location, it) } }
      if (stamps.isNotEmpty()) confirmInChunks(stamps, seenAt, ignoreGeneration = true)
    }

    /**
     * Wave A3 (P1-3): [MediaCatalog.confirmAllPresent] a pezzi di [PhoneSyncConfig.writeBatch] righe, cedendo il passo fra un pezzo e l'altro:
     * una transazione di 500 righe teneva il catalogo (e la griglia che legge) fermo troppo a lungo. Un riavvio a meta' ripete il lotto.
     */
    private suspend fun confirmInChunks(stamps: List<PhoneStamp>, seenAt: Long, ignoreGeneration: Boolean): List<Boolean> {
      if (stamps.size <= config.writeBatch) return catalog.confirmAllPresent(stamps, seenAt, ignoreGeneration)
      val out = ArrayList<Boolean>(stamps.size)
      stamps.chunked(config.writeBatch).forEachIndexed { i, chunk ->
        if (i > 0) yield()
        out += catalog.confirmAllPresent(chunk, seenAt, ignoreGeneration)
      }
      return out
    }

    /**
     * Wave A3 (P1-3): [MediaCatalog.recordAll] a pezzi di [PhoneSyncConfig.writeBatch] osservazioni, cedendo il passo fra un pezzo e l'altro;
     * [cursor] va con l'**ultimo** pezzo (un riavvio a meta' ripete il lotto, senza perderlo). Gli esiti nell'ordine delle osservazioni.
     */
    private suspend fun recordInChunks(
      observations: List<Observation>,
      whenUndecided: MediaCatalog.WhenUndecided,
      seenAt: Long,
      cursor: MediaStoreCursor? = null,
    ): List<MediaCatalog.RecordOutcome> {
      if (observations.size <= config.writeBatch) return catalog.recordAll(observations, whenUndecided, cursor = cursor, seenAt = seenAt)
      val chunks = observations.chunked(config.writeBatch)
      val out = ArrayList<MediaCatalog.RecordOutcome>(observations.size)
      chunks.forEachIndexed { i, chunk ->
        if (i > 0) yield()
        out += catalog.recordAll(chunk, whenUndecided, cursor = if (i == chunks.lastIndex) cursor else null, seenAt = seenAt)
      }
      return out
    }

    /**
     * Registra le osservazioni. Prima con `WAIT`; a chi resta indeciso (stesso hash rapido di un altro media) si calcola
     * l'hash completo, se il file e' sotto la soglia, e si rilegge per intero anche la copia gia' nota quando e' sul
     * telefono; chi resta ancora indeciso nasce separato (`KEEP_SEPARATE`: nel dubbio non si unisce, si unira' quando le
     * impronte lo proveranno). Il cursore va con l'ultima scrittura: un riavvio a meta' ripete il lotto, senza perderlo.
     */
    private suspend fun record(observed: List<Pair<Item, Observation>>, seenAt: Long, cursor: MediaStoreCursor?) {
      if (observed.isEmpty()) {
        cursor?.let { catalog.saveMediaStoreCursor(it) }
        return
      }
      val first = recordInChunks(observed.map { it.second }, MediaCatalog.WhenUndecided.WAIT, seenAt = seenAt)
      val undecided = ArrayList<Undecided>()
      first.forEachIndexed { i, outcome ->
        if (outcome.decision.isUndecided()) {
          undecided += Undecided(observed[i].first, observed[i].second, outcome.decision)
        } else {
          tally(outcome.decision)
        }
      }
      if (undecided.isEmpty()) {
        cursor?.let { catalog.saveMediaStoreCursor(it) }
        return
      }
      val separate = ArrayList<Observation>()
      var retry = ArrayList<Undecided>()
      for (u in undecided) {
        val full = if (u.observation.fingerprint.size <= config.fullHashMaxBytes) {
          PhoneFingerprints.full(source, u.item.row, u.observation.fingerprint)
        } else {
          null
        }
        if (full == null) separate += u.observation else retry += Undecided(u.item, u.observation.copy(fingerprint = full), u.decision)
      }
      var round = 0
      while (retry.isNotEmpty() && round < 2) {
        val outcomes = recordInChunks(retry.map { it.observation }, MediaCatalog.WhenUndecided.WAIT, seenAt = seenAt)
        val still = ArrayList<Undecided>()
        outcomes.forEachIndexed { i, outcome ->
          if (outcome.decision.isUndecided()) still += Undecided(retry[i].item, retry[i].observation, outcome.decision) else tally(outcome.decision)
        }
        retry = still
        round++
        // Le copie gia' note non hanno l'hash completo: si rileggono (solo telefono, sotto la soglia) e si riprova.
        if (retry.isEmpty() || round >= 2 || !learnCandidates(retry.flatMap { candidatesOf(it.decision) }, seenAt)) break
      }
      separate += retry.map { it.observation }
      if (separate.isEmpty()) {
        cursor?.let { catalog.saveMediaStoreCursor(it) }
        return
      }
      recordInChunks(separate, MediaCatalog.WhenUndecided.KEEP_SEPARATE, seenAt = seenAt, cursor = cursor)
        .forEach { tally(it.decision) }
    }

    /** Rilegge per intero le copie sul telefono dei candidati senza hash completo e lo fa imparare al catalogo. */
    private suspend fun learnCandidates(candidates: List<ContentCandidate>, seenAt: Long): Boolean {
      var learned = false
      var budget = config.maxCandidateHashesPerBatch
      for (candidate in candidates.distinctBy { it.version.id }) {
        if (budget <= 0) break
        val fingerprint = candidate.version.fingerprint
        if (fingerprint.fullHash != null || fingerprint.size > config.fullHashMaxBytes) continue
        val media = catalog.media(candidate.mediaId) ?: continue
        val known = media.locations.firstOrNull {
          it.versionId == candidate.version.id && it.isPresent && (it.location as? Location.Phone)?.mediaStoreId != null
        } ?: continue
        val phone = known.location as Location.Phone
        val current = try {
          source.version(phone.volume)
        } catch (e: CancellationException) {
          throw e
        } catch (e: SecurityException) {
          throw e
        } catch (e: Exception) {
          continue
        }
        if (phone.mediaStoreVersion != current) continue
        val type = if (media.kind.isVideo) RowType.VIDEO else RowType.IMAGE
        if (type == RowType.IMAGE && !mediaLocation) continue
        budget--
        val row = MediaStoreRow(
          volume = phone.volume,
          id = checkNotNull(phone.mediaStoreId),
          type = type,
          displayName = phone.displayName,
          relativePath = phone.relativePath,
          mime = null,
          size = known.stamp.size,
          dateModifiedMs = known.stamp.modifiedAtMillis,
          generationModified = known.stamp.generation,
        )
        val full = PhoneFingerprints.full(source, row, fingerprint) ?: continue
        val outcome = catalog.recordAll(
          listOf(Observation(phone, known.stamp, full, media.kind, media.source)),
          MediaCatalog.WhenUndecided.WAIT,
          seenAt = seenAt,
        ).single()
        if (outcome.decision is LinkDecision.SameFile) learned = true
      }
      return learned
    }

    private fun observationOf(item: Item, fingerprint: Fingerprint): Observation {
      val row = item.row
      val classified = SourceClassifier.classify(row.volume, row.relativePath, row.displayName, row.ownerPackage, row.mime)
      return Observation(
        location = item.location,
        // La dimensione vera e' quella dei byte letti: timbro e impronta devono parlare dello stesso file.
        stamp = FileStamp(fingerprint.size, row.dateModifiedMs, row.generationModified),
        fingerprint = fingerprint,
        kind = provisionalKind(row),
        source = classified.source,
        captureTimeHintMillis = row.dateTakenMs?.takeIf { it > 0 },
      )
    }

    private fun tally(decision: LinkDecision) {
      when (decision) {
        LinkDecision.NewMedia -> added++
        is LinkDecision.Replaced -> if (decision.next == LinkDecision.NewMedia) added++ else updated++
        is LinkDecision.SameFile -> if (decision.reappeared || decision.stampChanged) updated++
        is LinkDecision.NeedsFullHash -> Unit
        else -> updated++
      }
    }

    private fun ignore(reason: IgnoreReason) {
      ignored++
      ignoredBy.merge(reason, 1) { a, b -> a + b }
    }

    private fun overBudget(): Boolean = deadline != null && monotonicMs() >= deadline

    private fun interrupted(): VolumeOutcome {
      completed = false
      if (access.state.value.media == MediaAccess.NONE) pause = PauseReason.NO_PERMISSION
      return VolumeOutcome.STOP
    }

    /** L'accesso si rilegge a ogni lotto di una scansione completa: le assenze si deducono solo con l'accesso completo. */
    private fun stillFullAccess(): Boolean {
      access.refresh()
      val now = access.state.value
      if (!now.mediaLocation) mediaLocation = false
      return now.media == MediaAccess.FULL
    }
  }

  private companion object {
    const val TAG = "PhoneSync"

    /** Pacchetto F (FS3-1): posizioni in piu' lette dal catalogo per scegliere i vivi di controllo (alcune possono essere annotate). */
    const val CONTROL_SLACK = 50

    /** Audit 7: righe del percorso rapido in attesa al piu'; oltre le trova il giro per generazione. */
    const val LIVE_QUEUE_CAP = 2_000

    /** I giri dopo i quali gli `_ID` si confrontano con la cache anche a generazione ferma: l'app torna davanti all'utente. */
    val RETURN_REASONS: Set<SyncReason> = setOf(SyncReason.APP_START, SyncReason.FOREGROUND, SyncReason.MANUAL)

    val PRIMARY_FIRST: Comparator<String> = compareBy<String> { it != "external_primary" }.thenBy { it }

    private val RAW_MIMES = setOf("image/x-adobe-dng", "image/dng", "image/x-canon-cr2", "image/x-nikon-nef", "image/x-sony-arw")

    /** Al piu' [n] elementi presi a intervalli regolari su tutta la lista. */
    fun <T> spread(list: List<T>, n: Int): List<T> = if (list.size <= n) list else List(n) { list[it * list.size / n] }

    fun MediaStoreRow.locationOrNull(version: String): Location.Phone? = try {
      phoneLocation(version)
    } catch (e: IllegalArgumentException) {
      null
    }

    /** Il tipo provvisorio, prima di META (che decide motion photo e animate). */
    fun provisionalKind(row: MediaStoreRow): MediaKind = when {
      row.type == RowType.VIDEO -> MediaKind.VIDEO
      row.mime?.lowercase(Locale.ROOT)?.let { it in RAW_MIMES } == true -> MediaKind.RAW_PHOTO
      else -> MediaKind.PHOTO
    }

    fun LinkDecision.isUndecided(): Boolean =
      this is LinkDecision.NeedsFullHash || (this is LinkDecision.Replaced && next is LinkDecision.NeedsFullHash)

    fun candidatesOf(decision: LinkDecision): List<ContentCandidate> = when (decision) {
      is LinkDecision.NeedsFullHash -> decision.candidates
      is LinkDecision.Replaced -> (decision.next as? LinkDecision.NeedsFullHash)?.candidates.orEmpty()
      else -> emptyList()
    }

    /** Il pavimento abbassa la generazione salvata; null (API 29, nessuna generazione) resta null. */
    fun lower(generation: Long?, floor: Long?): Long? = when {
      generation == null -> null
      floor == null -> generation
      else -> minOf(generation, floor)
    }

    fun minOfNullable(a: Long?, b: Long?): Long? = when {
      a == null -> b
      b == null -> a
      else -> minOf(a, b)
    }

    fun isDiskFull(e: Throwable): Boolean {
      var t: Throwable? = e
      while (t != null) {
        if (t is SQLiteFullException) return true
        t = t.cause
      }
      return false
    }
  }
}
