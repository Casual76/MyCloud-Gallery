package dev.pampa.mycloudgallery.core.backup.upload

import dev.pampa.mycloudgallery.core.backup.contract.BackupCandidate
import dev.pampa.mycloudgallery.core.backup.contract.BackupCatalog
import dev.pampa.mycloudgallery.core.backup.contract.BackupClock
import dev.pampa.mycloudgallery.core.backup.contract.BackupGate
import dev.pampa.mycloudgallery.core.backup.contract.BackupGateState
import dev.pampa.mycloudgallery.core.backup.contract.BackupItem
import dev.pampa.mycloudgallery.core.backup.contract.BackupItemId
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupPlanner
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupRunResult
import dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep
import dev.pampa.mycloudgallery.core.backup.contract.BackupSource
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupLive
import dev.pampa.mycloudgallery.core.backup.contract.BackupStore
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.DeviceFolder
import dev.pampa.mycloudgallery.core.backup.contract.ExistingCopyFinder
import dev.pampa.mycloudgallery.core.backup.contract.ExistingCopyResult
import dev.pampa.mycloudgallery.core.backup.contract.HashRecord
import dev.pampa.mycloudgallery.core.backup.contract.NewBackupItem
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneDenied
import dev.pampa.mycloudgallery.core.backup.contract.PhoneFile
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhoneOpen
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRowNow
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.backup.contract.UploadKind
import dev.pampa.mycloudgallery.core.backup.contract.UploadState
import dev.pampa.mycloudgallery.core.backup.contract.UploadStateMachine
import dev.pampa.mycloudgallery.core.backup.contract.VerifiedCopy
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.SafetyStatus
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.nas.contract.NasError
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.ops.CopyOutcome
import dev.pampa.mycloudgallery.core.nas.ops.DeleteOutcome
import dev.pampa.mycloudgallery.core.nas.ops.PublishOutcome
import dev.pampa.mycloudgallery.core.nas.ops.TempFinish
import dev.pampa.mycloudgallery.core.nas.ops.backup.BackupTempWriter
import dev.pampa.mycloudgallery.core.nas.ops.backup.NasBackupOps
import dev.pampa.mycloudgallery.core.nas.ops.backup.NasBackupPaths
import dev.pampa.mycloudgallery.core.nas.ops.backup.ReopenOutcome
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Il **motore vero** del caricamento sicuro (Fase 5A, P2; docs/fase5-progetto.md §2.2, D3-D6, D10, D11, D15, D32, D33): la macchina di
 * [UploadStateMachine] sopra le primitive in sola aggiunta ([NasBackupOps]), la lettura del NAS ([NasMediaReader]), il telefono
 * ([PhoneBytes]), il diario ([BackupStore]) e il catalogo ([BackupCatalog]). Le stesse regole di sicurezza dell'esecutore di riferimento
 * (`InMemoryBackupEngine`), che il banco delle interruzioni prova su entrambi:
 *
 * - **il diario si scrive prima di ogni effetto**: il temporaneo `<io>-bk-<id>` e il punto di ripresa 0 prima di `openTemp`, il punto
 *   di ripresa solo dopo che lo scrittore ha confermato la lunghezza **sullo stesso handle** (e dopo il registro del traffico), il nome
 *   finale prima di `publishTemp`, "da capo" prima di togliere un temporaneo che si rifa'; ogni passo ripetuto e' idempotente;
 * - **hash e preparazione nella stessa lettura** dei byte del telefono (D10), con il timbro uguale prima e dopo; la deduplica (D8) passa
 *   dalla porta [ExistingCopyFinder] dopo la lettura e prima del temporaneo;
 * - **nessun file visibile non verificato** (D4): rilettura completa del temporaneo dal NAS (`readAll`, 4 flussi) prima del nome
 *   definitivo; dopo la pubblicazione basta il timbro (dimensione, data, `fileId`), un timbro diverso = rilettura completa; tre verifiche
 *   non tornate = `FAILED` con `VERIFY_FAILED` (E-B18);
 * - **mai una sostituzione** (D2, D6, E-B3): `publishTemp` non sostituisce; nome occupato da un file identico = collegato, da uno diverso
 *   = "nome (2)" scritto nel diario prima di riprovare; la risposta persa si riconosce come in F4-D24;
 * - **ripresa** (D5, E-B1): un punto ogni 64 MiB, con l'identita' del temporaneo letta sull'handle dello scrittore; dopo un'interruzione
 *   `reopenTemp(keep = punto)` riapre il proprio temporaneo senza crearlo e lo accorcia **solo se e' ancora lui** (R3 della revisione 5A:
 *   stessa identita', un nome solo, `tmp/` vera); altrimenti niente si tocca e l'elemento ricomincia da capo con un temporaneo nuovo;
 * - **file del telefono cambiato** (E-B15, L38, decisione dell'orchestratore del 16/10): prima che il temporaneo sia completo, la
 *   versione non c'e' piu' e il temporaneo si toglie; a temporaneo **completo** non si scarta niente: la verifica decide, e se la
 *   rilettura da' lo SHA-256 dei byte letti **prima** del cambiamento quei byte (l'originale, che sul telefono non c'e' piu') si
 *   pubblicano come copia di **quella** versione. Una foto ancora in memoria dalla lettura (fino a 64 MiB, con la preparazione) si
 *   carica dalla memoria: il telefono non serve piu' (anche se nel frattempo la foto e' stata riscritta o cancellata);
 * - **due file in volo** (D11): uno in caricamento ([Round.uploadLane]), l'altro in lettura, preparazione o verifica ([Round.readLane]);
 *   lettura e preparazione a priorita' bassa con l'app in primo piano ([foreground]);
 * - un errore del NAS ferma il giro, non l'elemento; un file aperto dal PC e' un'attesa crescente (E-N13); `DISK_FULL` a meta' toglie il
 *   temporaneo e ferma il giro con `NAS_FULL` o `QUOTA` (E-R9); il cancello si controlla prima di ogni passo (D32);
 * - si pubblica **solo** dentro le radici ammesse ([UploadConfig.allowedRoots], `Backup/`), mai un temporaneo che non sia `<io>-bk-`.
 *
 * - **un errore inatteso di un elemento non ferma gli altri** (R1 della revisione 5A, difesa in profondita'): l'elemento si parcheggia
 *   (`FAILED` con [BackupProblemCode.UNEXPECTED], il media esce dai candidati finche' l'utente non tocca "Riprova") e il giro continua;
 *   un errore del giro intero (il diario che non risponde) chiude lo stato del motore e risale;
 * - **un rifiuto del telefono per una sola riga** (`NOT_SELECTED`, "foto selezionate") fa aspettare quell'elemento, non il giro (R5);
 *   il giro si ferma solo per i rifiuti globali (permessi, posizione delle foto);
 * - **la fine del file del telefono** si controlla dopo la lettura (R6): un file piu' lungo del MediaStore e' cambiato (E-B15), mai un
 *   prefisso "al sicuro";
 * - **l'elemento di un'altra share aspetta** (R7): se l'area privata cambia a motore costruito, niente si scrive nella share di prima;
 * - **"Proteggi subito le foto nuove" guida solo le foto nuove** (BK-1, D34): un giro `QUICK_NEW_PHOTOS` porta avanti solo gli elementi che ha
 *   creato lui, non l'arretrato gia' nel diario (un primo backup a meta' avrebbe fatto passare la foto appena scattata dopo centinaia di vecchie);
 * - **la copia appena pubblicata e poi spostata da un'altra via non si rifa'** (F2, lo schema del guardiano): se al collegamento il file non e' piu'
 *   al suo nome, prima di ricaricare si cerca nell'area privata una copia con gli stessi byte (la deduplica D8, riletta qui per intero) e ci si
 *   collega; senza, si ricarica come sempre;
 * - **i file in arrivo** (5B, P14; D24, E-X8: elementi `INCOMING`, con [incoming]): lo stesso caricamento sicuro, con i byte della copia locale
 *   in `incoming/` (lo SHA-256 e' gia' nel diario e la lettura lo deve ritrovare), la destinazione scelta dall'utente nell'area privata o comune
 *   ([IncomingUploadPorts.allows], con D13 sotto la radice di prova) e il cancello della share di destinazione ([IncomingUploadPorts.gate]).
 *   Pubblicato senza sostituire ("nome (2)"), riletto, collegato nel catalogo, **poi** la copia locale si toglie. Mai prima.
 *
 * Audit 1, cantiere 3 (telefoni da 3-4 GB, Android 10-13, video oltre 1 GB):
 * - **C2**: la verifica di un temporaneo grande ([UploadConfig.resumableVerifyBytes]) e' riprendibile ([verifyResumable]): stato dello SHA-256
 *   salvato ogni 64 MiB accanto al diario, regole e tempo controllati durante la rilettura;
 * - **C3**: il piano ha un tetto di elementi aperti per tipo di media e il diario si legge per tipo di media, a pagine ([planAndDrive]);
 * - **C4**: niente video in memoria, un tetto che dipende dalla RAM ([MemoryBudget]), memoria lasciata a fine tappa, dopo un errore e su
 *   richiesta di Android ([TrimmableMemory]); dai byte in memoria si scrive senza copie; una memoria che non basta fa rileggere il telefono;
 * - **A1-A3**: i guasti passeggeri della rete si riprovano nello stesso giro ([UploadConfig.transientRetries]).
 *
 * Non cattura mai `Error` (la "morte del processo" dei test passa) ne' l'annullamento: solo gli errori di I/O della lettura del telefono
 * e, per un elemento alla volta, le eccezioni inattese (vedi sopra). Unica eccezione: l'`OutOfMemoryError` dell'allocazione di un file da tenere
 * in memoria (C4, [PhoneReading]). I log dicono solo numeri e codici (§4.3): mai nomi, percorsi, share, id o impronte.
 */
class SafeUploadEngine(
  private val deviceId: String,
  private val share: String,
  private val ops: NasBackupOps,
  private val reader: NasMediaReader,
  private val store: BackupStore,
  private val catalog: BackupCatalog,
  private val phone: PhoneBytes,
  private val gate: BackupGate,
  private val clock: BackupClock,
  private val planner: BackupPlanner,
  private val folder: () -> DeviceFolder?,
  private val existing: ExistingCopyFinder,
  private val facts: UploadFacts = UploadFacts.UNKNOWN,
  private val indexing: UploadIndexing = UploadIndexing.NONE,
  private val config: UploadConfig = UploadConfig(),
  /** L'app e' in primo piano: lettura e preparazione dei byte del telefono girano a priorita' bassa (§4.4, riga P2). */
  private val foreground: () -> Boolean = { false },
  /** Dove gira la lettura con l'app in primo piano (di default un thread a priorita' minima). */
  private val lowPriority: () -> CoroutineContext = { LowPriority.dispatcher },
  /** Le attese crescenti di un file aperto dal PC (E-N13): nei test l'orologio finto. */
  private val sleep: suspend (Long) -> Unit = { delay(it) },
  /** 5B (P14, D24): i file in arrivo da caricare (elementi `INCOMING`); null = aspettano. */
  private val incoming: IncomingUploadPorts? = null,
  /** C2 (audit 1): dove si salvano i punti di ripresa delle riletture di verifica dei file grandi (`noBackupFilesDir/backup-verify/`). */
  private val verifyCheckpoints: VerifyCheckpoints = VerifyCheckpoints.NONE,
) : StagedBackupEngine, TrimmableMemory {

  init {
    require(ops.ownerDeviceId == deviceId) { "Le primitive devono essere di questo dispositivo." }
  }

  /** C2: la rilettura di verifica riprendibile dei file da [UploadConfig.resumableVerifyBytes] in su. */
  private val verifier = ResumableNasVerifier(verifyCheckpoints, config.chunkBytes, config.checkpointBytes)

  /** C2: i punti di ripresa rimasti di elementi finiti si tolgono una volta per motore (al primo giro). */
  @Volatile private var verifyPointsPruned = false

  private val state = MutableStateFlow<BackupStatus>(BackupStatus.NotConfigured(setOf(BackupSetupStep.DEVICE_FOLDER)))

  override val status: StateFlow<BackupStatus> = state

  private val liveLock = Any()
  private val liveFlow = MutableStateFlow(BackupLive.EMPTY)
  override val live: StateFlow<BackupLive> = liveFlow

  private fun liveStarted(id: MediaId) = synchronized(liveLock) {
    val old = liveFlow.value
    liveFlow.value = old.copy(active = (old.active + id).distinct(), next = old.next - id)
  }

  private fun liveEnded(id: MediaId, success: Boolean) = synchronized(liveLock) {
    val old = liveFlow.value
    liveFlow.value = old.copy(
      active = old.active - id,
      recent = if (success) (listOf(id) + old.recent.filter { it != id }).take(BackupLive.WINDOW) else old.recent,
      finished = old.finished + if (success) 1L else 0L,
    )
  }

  @Volatile private var stopRequested: StopBy? = null

  /** Le uscite della preparazione fra la lettura del telefono e il collegamento (D10), per elemento; poche e con un tetto. */
  private val preparedCache = object : LinkedHashMap<Long, PreparedUpload>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, PreparedUpload>?): Boolean =
      size > MAX_PREPARED || values.sumOf { it.bytesInMemory } > MAX_PREPARED_BYTES
  }

  /**
   * I byte del telefono letti per l'hash e ancora in memoria (D10: foto fino a 64 MiB con la preparazione), per elemento, fino alla
   * verifica: il caricamento li usa al posto di una seconda lettura del telefono (E-B15). Al piu' due, come i file in volo.
   */
  private class Raw(val sha256: Sha256, val bytes: ByteArray)

  private val rawCache = object : LinkedHashMap<Long, Raw>(4, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Raw>?): Boolean = size > MAX_RAW
  }

  /** L'esito di un passo. */
  private sealed interface Step {
    /** Si va avanti con l'elemento riscritto (eventualmente terminale). */
    class Next(val item: BackupItem) : Step

    /**
     * L'elemento aspetta: [retryAfterMs] null = il prossimo giro; altrimenti si riprova in questo giro dopo l'attesa (E-N13). [busy] (D-13): aspetta
     * un file che il NAS tiene occupato; se il giro finisce cosi', non e' "completo" ([RunStop.BUSY]).
     */
    class Wait(val retryAfterMs: Long? = null, val busy: Boolean = false) : Step

    /** Il giro si ferma. */
    class Stop(val stop: RunStop, val problem: BackupProblemCode? = null) : Step
  }

  private class Halt(val stop: RunStop, val problem: BackupProblemCode?)

  // --- I giri --------------------------------------------------------------------------------------------------------------------

  override suspend fun run(kind: BackupKind, budget: Duration, trigger: BackupTrigger): BackupRunResult =
    run(kind, budget, trigger, UploadControl.FREE)

  override suspend fun resumeAll(budget: Duration): BackupRunResult = resumeAll(budget, UploadControl.FREE)

  override suspend fun stop(by: StopBy) {
    stopRequested = by
  }

  override suspend fun run(kind: BackupKind, budget: Duration, trigger: BackupTrigger, control: UploadControl): BackupRunResult {
    stopRequested = null
    if (trigger == BackupTrigger.INCOMING) {
      // D24 (P14): solo i file in arrivo, di ogni tipo, ognuno con il cancello della sua share. Nessun piano: li ha messi in coda l'utente.
      val round = Round(null, trigger, control, clock.monotonicMs() + budget.inWholeMilliseconds)
      return releasingMemory { closingOnError { drive(round, kinds = setOf(UploadKind.INCOMING)) } }
    }
    val round = Round(kind, trigger, control, clock.monotonicMs() + budget.inWholeMilliseconds)
    val gateState = gate.stateOf(share)
    if (!gateState.open) return finish(round, haltFor(gateState))
    val device = folder()
    if (device == null) {
      state.value = BackupStatus.NotConfigured(setOf(BackupSetupStep.DEVICE_FOLDER))
      return BackupRunResult.nothing(RunStop.GATE)
    }
    return releasingMemory {
      closingOnError {
        if (trigger == BackupTrigger.QUICK_NEW_PHOTOS) {
          // BK-1 (D34): "Proteggi subito" porta al sicuro la foto nuova, non l'arretrato che il diario ha gia' aperto (ripresa per `item_id`: le
          // vecchie verrebbero per prime). L'arretrato lo riprendono i giri normali, con le regole del preset.
          drive(round, only = plan(round, kind, trigger, device).created)
        } else {
          planAndDrive(round, kind, trigger, device)
        }
      }
    }
  }

  /**
   * **C3 (audit 1)**: il piano ha un tetto di elementi aperti per tipo di media ([UploadConfig.maxOpenPerKind]) e la ripresa legge il diario a pagine
   * per tipo di media ([UploadConfig.resumePerKind], dopo il cursore del giro). Finche' il giro puo' continuare (tempo, regole, "Ferma", cancello)
   * si porta avanti la pagina, poi la pagina dopo dell'arretrato o, finita quella, si pianifica ancora: un giro lungo fa quanto prima, ma il diario
   * non arriva piu' a migliaia di righe aperte e una fetta non costa piu' decine di migliaia di query.
   */
  private suspend fun planAndDrive(round: Round, kind: BackupKind, trigger: BackupTrigger, device: DeviceFolder): BackupRunResult {
    var planned = plan(round, kind, trigger, device)
    while (true) {
      val loaded = driveQueue(round, only = null, kinds = null)
      if (round.halt.get() != null) break
      // Una pagina piena: nel diario ce ne sono forse altri aperti, oltre il cursore (l'arretrato).
      val backlog = store.resumesByMedia && loaded >= config.resumePerKind
      if (!backlog && !planned.more) break
      if (!round.mayContinue()) break
      if (!backlog) {
        planned = plan(round, kind, trigger, device)
        if (planned.created.isEmpty()) break
      }
    }
    return finish(round, round.halt.get())
  }

  override suspend fun resumeAll(budget: Duration, control: UploadControl): BackupRunResult {
    stopRequested = null
    return releasingMemory {
      closingOnError { drive(Round(null, BackupTrigger.SCHEDULED, control, clock.monotonicMs() + budget.inWholeMilliseconds)) }
    }
  }

  /**
   * **C4 (audit 1)**: un giro che finisce con un errore o un annullamento (Android ferma il lavoro, l'azzeramento) lascia **subito** i byte dei file
   * tenuti in memoria (letture e uscite della preparazione). A fine tappa li lascia chi guida il lavoro ([UploadStages.stage], in `finally`, con
   * [trimMemory]): fra i giri da 60 secondi della stessa tappa restano (D10, E-B15: una foto letta si carica dagli stessi byte), fra un lavoro e
   * l'altro mai piu' (prima restavano fino al lavoro dopo: circa 192 MiB fermi, e i telefoni da 3-4 GB morivano per memoria).
   */
  private suspend fun <T> releasingMemory(block: suspend () -> T): T = try {
    block()
  } catch (e: Throwable) {
    releaseMemory()
    throw e
  }

  /** C4: fine tappa, o Android che chiede memoria (`onTrimMemory`, `onLowMemory`): i byte tenuti fra un passo e l'altro si lasciano subito. */
  override fun trimMemory() = releaseMemory()

  private fun releaseMemory() {
    synchronized(rawCache) { rawCache.clear() }
    synchronized(preparedCache) { preparedCache.clear() }
  }

  /**
   * Un errore che nemmeno il parcheggio di un elemento ha potuto assorbire (il diario o il piano che non rispondono): lo stato del motore
   * non resta "in corso" per sempre, diventa [BackupProblemCode.UNEXPECTED] e l'eccezione risale a chi guida il lavoro (`:app` salva il
   * problema e non riprogramma all'infinito). L'annullamento e `Error` passano come sono.
   */
  private suspend fun <T> closingOnError(block: suspend () -> T): T = try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    GalleryLog.e(TAG) { "giro interrotto da un errore inatteso (${e::class.java.simpleName})" }
    state.value = BackupStatus.Problem(BackupProblemCode.UNEXPECTED, 0)
    throw e
  }

  /** Il cancello chiuso come fermata del giro: la pausa dell'utente (R4) e' un "Ferma", ogni altra ragione e' del cancello. */
  private fun haltFor(gateState: BackupGateState): Halt =
    if (gateState == BackupGateState.PAUSED) Halt(RunStop.STOPPED, null) else Halt(RunStop.GATE, gateState.problem)

  /** C3: l'esito del piano: gli elementi creati e se il piano ha lasciato altri candidati (il tetto per tipo di media era pieno o raggiunto). */
  private class Planned(val created: Set<BackupItemId>, val more: Boolean)

  /**
   * I candidati nuovi del piano diventano elementi `PLANNED` (D3): solo dati locali, solo destinazioni dentro le radici ammesse. Il piano
   * riceve il trigger del giro (D34: con `QUICK_NEW_PHOTOS` solo le foto nuove della fotocamera). C3: al piu' fino a [UploadConfig.maxOpenPerKind]
   * elementi aperti per tipo di media ("Proteggi subito" ha il suo tetto, D34).
   */
  private suspend fun plan(round: Round, kind: BackupKind, trigger: BackupTrigger, device: DeviceFolder): Planned {
    val quick = trigger == BackupTrigger.QUICK_NEW_PHOTOS
    val room = if (quick) config.planPage else config.maxOpenPerKind - openOfKind(round, kind)
    if (room <= 0) return Planned(emptySet(), more = true)
    val limit = minOf(config.planPage, room)
    val proposed = planner.next(kind, limit, trigger)
    val more = !quick && proposed.size >= limit
    val fresh = proposed.filter { store.openFor(it.versionId) == null }
    if (fresh.isEmpty()) return Planned(emptySet(), more = false)
    var refused = 0
    val items = fresh.mapNotNull { c ->
      val destination = try {
        planner.destination(c, device)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // R1: un media la cui destinazione non si costruisce non ferma il piano degli altri: porta il segno e il piano lo salta.
        GalleryLog.e(TAG) { "destinazione non costruita (${e::class.java.simpleName}): media fermo con ${BackupProblemCode.UNEXPECTED.code}" }
        try {
          catalog.markProblem(c.mediaId, BackupProblemCode.UNEXPECTED)
        } catch (marking: CancellationException) {
          throw marking
        } catch (_: Exception) {
          GalleryLog.w(TAG) { "segno del problema non scritto" }
        }
        return@mapNotNull null
      }
      if (!config.allows(destination)) {
        refused++
        return@mapNotNull null
      }
      NewBackupItem(
        kind = UploadKind.NEW_COPY, mediaId = c.mediaId, versionId = c.versionId, size = c.size, phone = c.phone, expected = c.stamp,
        share = share, planned = destination, quickHash = c.quickHash,
      )
    }
    if (refused > 0) GalleryLog.w(TAG) { "destinazioni fuori dalle radici ammesse scartate: $refused" }
    val created = if (items.isNotEmpty()) store.create(items).mapTo(HashSet()) { it.id } else emptySet()
    return Planned(created, more && created.isNotEmpty())
  }

  /**
   * C3: quanti elementi aperti (copie nuove) ha gia' il tipo di media [kind], fino al tetto: il diario su Room li conta nella query (per tipo di
   * media, con il tetto); un diario che non sa il tipo li filtra qui con la descrizione del catalogo (i test).
   */
  private suspend fun openOfKind(round: Round, kind: BackupKind): Int {
    val open = store.itemsToResume(config.maxOpenPerKind, NEW_COPIES, kind)
    return if (store.resumesByMedia) open.size else open.count { round.isOfKind(it, kind) }
  }

  /**
   * Il lavoro di un giro: gli elementi aperti del diario, al piu' [UploadConfig.parallel] in volo. Con [only] solo quelli (BK-1: gli elementi
   * creati da questo giro di "Proteggi subito le foto nuove"), gli altri restano aperti per i giri normali.
   */
  private suspend fun drive(round: Round, only: Set<BackupItemId>? = null, kinds: Set<UploadKind>? = null): BackupRunResult {
    driveQueue(round, only, kinds)
    return finish(round, round.halt.get())
  }

  /**
   * Una coda del giro: gli elementi aperti che il giro non ha ancora visto, al piu' [UploadConfig.parallel] in volo. Con [only] solo quelli (BK-1:
   * gli elementi creati da questo giro di "Proteggi subito le foto nuove", letti per id), gli altri restano aperti per i giri normali. C3: il diario
   * si legge **per tipo di media** e a pagine ([UploadConfig.resumePerKind], dopo il cursore del giro); senza tipo (la ripresa di tutto) una pagina
   * di foto e una di video, cosi' nessuno dei due affama l'altro. Restituisce quante righe ha letto dal diario (una pagina piena = forse altre).
   */
  private suspend fun driveQueue(round: Round, only: Set<BackupItemId>?, kinds: Set<UploadKind>?): Int {
    pruneVerifyPoints()
    val base = buildSet {
      add(UploadKind.NEW_COPY)
      if (config.driveGuardCopies) add(UploadKind.GUARD_COPY)
      if (incoming != null) add(UploadKind.INCOMING)
    }
    val wanted = if (kinds == null) base else base intersect kinds
    if (wanted.isEmpty()) return 0
    val loaded: List<BackupItem> = when {
      only != null -> only.sortedBy { it.value }.mapNotNull { id -> store.item(id)?.takeIf { !it.state.terminal } }
      round.kind == null && kinds == null -> balancedPage(wanted)
      else -> {
        val page = store.itemsToResume(config.resumePerKind, wanted, round.kind, afterId = round.cursor)
        page.maxOfOrNull { it.id.value }?.let { last -> round.cursor = maxOf(round.cursor, last) }
        page
      }
    }
    val open = loaded.filter { it.kind in wanted && round.firstTime(it) }
    // Il diario su Room filtra gia' il tipo di media nella query; un diario che non lo sa (i test) e gli elementi letti per id si filtrano qui.
    val kind = round.kind
    val ofKind = if (kind == null || (only == null && store.resumesByMedia)) open else open.filter { round.isOfKind(it, kind) }
    // R7: l'area privata puo' cambiare a motore costruito (l'admin corregge la configurazione). L'elemento di un'altra share aspetta: niente
    // si scrive nella share di prima, ma non ferma neppure gli elementi della share di adesso. Un file in arrivo ha la sua share (privata o
    // comune) e il suo cancello ([gateOf]).
    val (mine, foreign) = ofKind.partition { it.kind == UploadKind.INCOMING || it.share.equals(share, ignoreCase = true) }
    if (foreign.isNotEmpty()) GalleryLog.w(TAG) { "elementi di un'altra area: ${foreign.size} aspettano (la share non e' piu' quella del motore)" }
    val queue = WorkQueue(round, mine)
    round.add(queue)
    synchronized(liveLock) {
      liveFlow.value = liveFlow.value.copy(active = emptyList(), next = mine.map { it.mediaId }.distinct().take(BackupLive.WINDOW))
    }
    repeat(foreign.size) { queue.park() }
    round.queue = queue
    round.publishRunning(queue)
    try {
      coroutineScope {
        repeat(config.parallel) { launch { worker(round, queue) } }
      }
    } catch (e: CancellationException) {
      // D-6 (prove sul campo): Android ha fermato il lavoro (la sua rete e' sparita, la morte del lavoro, l'azzeramento) a meta' giro. Lo stato
      // non resta "in corso": la pagina diceva "Backup in corso, avviato da te" per un lavoro che non c'era piu'. Ogni elemento resta con il suo
      // punto di ripresa nel diario.
      if (state.value is BackupStatus.Running) state.value = BackupStatus.Stopped(stopRequested ?: StopBy.SYSTEM)
      throw e
    } finally {
      synchronized(liveLock) { liveFlow.value = liveFlow.value.copy(active = emptyList(), next = emptyList()) }
    }
    return loaded.size
  }

  /** C3: la ripresa di tutto (senza tipo): una pagina di foto e una di video, in ordine di diario. */
  private suspend fun balancedPage(kinds: Set<UploadKind>): List<BackupItem> {
    val photos = store.itemsToResume(config.resumePerKind, kinds, BackupKind.PHOTOS)
    val videos = store.itemsToResume(config.resumePerKind, kinds, BackupKind.VIDEOS)
    return (photos + videos).distinctBy { it.id }.sortedBy { it.id.value }
  }

  private fun finish(round: Round, halt: Halt?): BackupRunResult {
    val queues = round.queues()
    val waiting = queues.sumOf { it.waiting() }
    // D-13: un elemento rimasto ad aspettare un file occupato sul NAS non lascia il giro "completo" (prima: "fatti=0 · aperti=3 · stop=complete",
    // il lavoro finiva e il backup aspettava sei ore). Neanche "a tempo scaduto", se non resta altro da fare che aspettare: si riprova presto con
    // l'attesa crescente di chi guida il lavoro, non con un lotto dopo l'altro a vuoto.
    val busy = queues.isNotEmpty() && round.busyCount() > 0
    val stop = when {
      halt == null -> if (busy) RunStop.BUSY else RunStop.COMPLETE
      // Solo il tempo del giro: una fermata delle regole (la rete, la batteria, il tetto dei dati, la tappa) resta `BUDGET`, cosi' chi guida il
      // lavoro la vede e aspetta come sempre (D-6: il lavoro dell'utente aspetta la rete).
      halt.stop == RunStop.BUDGET && !round.stoppedByRules && busy && queues.all { it.onlyBusyLeft() } -> RunStop.BUSY
      else -> halt.stop
    }
    state.value = when {
      halt?.problem != null -> BackupStatus.Problem(halt.problem, 0)
      stop == RunStop.STOPPED -> BackupStatus.Stopped(stopRequested ?: StopBy.USER)
      stop == RunStop.BUSY -> BackupStatus.Waiting(waiting, 0, WaitReason.NAS_BUSY)
      waiting > 0 -> BackupStatus.Waiting(waiting, 0, WaitReason.NEXT_RUN)
      else -> BackupStatus.UpToDate(round.done.get() + round.linked.get(), clock.nasNowMs())
    }
    return BackupRunResult(
      done = round.done.get(),
      linked = round.linked.get(),
      gone = round.gone.get(),
      failed = round.failed.get(),
      waiting = waiting,
      bytesUploaded = round.uploaded.get(),
      bytesReread = round.reread.get(),
      stoppedBy = stop,
      problem = halt?.problem,
    )
  }

  private suspend fun worker(round: Round, queue: WorkQueue) {
    while (true) {
      if (!round.mayContinue()) return
      val taken = queue.take() ?: return
      val item = store.item(taken.id)?.takeIf { !it.state.terminal } ?: run {
        round.notBusy(taken)
        null
      } ?: continue
      val gateState = gateOf(item)
      if (!gateState.open) {
        // R5: un arrivo diretto a una share chiusa (l'area comune congelata, una sola lettura, il backup in prova) aspetta da solo: il giro
        // continua con gli altri. Per tutti gli altri, e per i cancelli che valgono per tutto (pausa, emergenza, famiglia non pronta), si ferma.
        if (waitsAlone(item, gateState)) {
          queue.park()
          continue
        }
        round.stopForGate(gateState)
        queue.park()
        return
      }
      round.active.incrementAndGet()
      liveStarted(item.mediaId)
      try {
        driveItem(round, queue, item)
      } finally {
        val completed = store.item(item.id)?.state
        liveEnded(item.mediaId, completed == UploadState.DONE || completed == UploadState.LINKED_EXISTING)
        round.active.decrementAndGet()
      }
      round.publishRunning(queue)
    }
  }

  /** Porta avanti un elemento finche' non e' terminale, aspetta o ferma il giro. */
  private suspend fun driveItem(round: Round, queue: WorkQueue, start: BackupItem) {
    var item = start
    var steps = 0
    while (true) {
      val step = try {
        advance(round, item)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // R1: un errore inatteso di questo elemento non ferma il giro degli altri.
        parkOnError(round, item, e)
        return
      }
      when (step) {
        is Step.Next -> {
          // D-13: l'elemento e' andato avanti: se aspettava un file occupato, non lo aspetta piu'.
          round.notBusy(start)
          // A1-A3: l'elemento e' passato a uno stato nuovo (la rete ha risposto davvero): il conto dei guasti passeggeri riparte. Un passo che
          // rifa' lo stesso stato (il temporaneo da togliere e ricreare dopo il guasto) non conta.
          if (step.item.state != item.state) round.transientFailures.set(0)
          item = step.item
          if (item.state.terminal) {
            dropRaw(item)
            dropVerifyPoint(item)
            round.count(item.state)
            return
          }
        }
        is Step.Wait -> {
          // D-13: un elemento trovato occupato in questo giro resta "occupato" finche' non va avanti, anche se dopo aspetta altro (la riga del
          // telefono): il NAS tiene ancora il file e il giro non e' "completo".
          if (step.busy) round.markBusy(item)
          queue.defer(item, step.retryAfterMs, step.busy || round.isBusy(item.id.value))
          return
        }
        is Step.Stop -> {
          round.stopWith(step.stop, step.problem)
          queue.park()
          return
        }
      }
      // Difesa contro un ciclo che non avanza: l'elemento aspetta il prossimo giro (nessun effetto in piu').
      if (++steps >= config.maxStepsPerItem) {
        GalleryLog.w(TAG) { "elemento fermo dopo $steps passi nello stesso giro" }
        queue.park()
        return
      }
      // Fra un passo e l'altro: "Ferma", tempo, regole, cancello (D32: si ferma al passo successivo, nessun file a meta').
      if (!round.mayContinue()) {
        queue.park()
        return
      }
      val gateState = gateOf(item)
      if (!gateState.open) {
        if (!waitsAlone(item, gateState)) round.stopForGate(gateState)
        queue.park()
        return
      }
      // L'altro file in volo va avanti (D11).
      yield()
    }
  }

  /**
   * R1 (difesa in profondita'): un'eccezione inattesa di un solo elemento. L'elemento si **parcheggia**: `FAILED` con
   * [BackupProblemCode.UNEXPECTED] e il segno sul media (che esce dai candidati finche' l'utente non tocca "Riprova"); non torna per
   * primo a ogni giro (il diario riprende solo gli elementi aperti) e il giro continua con gli altri. Il proprio temporaneo, se c'e', si
   * toglie senza insistere (comunque la pulizia di D33 lo toglie dopo un giorno). Se nemmeno il diario riesce a scrivere il parcheggio
   * l'errore non e' piu' di un elemento: risale e il giro intero si chiude ([closingOnError]).
   */
  private suspend fun parkOnError(round: Round, item: BackupItem, error: Exception) {
    GalleryLog.e(TAG) { "errore inatteso (${error::class.java.simpleName}): elemento fermo con ${BackupProblemCode.UNEXPECTED.code}" }
    round.notBusy(item)
    val stored = store.item(item.id)
    if (stored != null && stored.state.terminal) {
      // L'elemento era gia' arrivato a un'uscita: niente da parcheggiare.
      round.count(stored.state)
      return
    }
    val fresh = stored ?: item
    val temp = fresh.temp
    if (temp != null && fresh.state in TEMP_STATES) {
      try {
        ops.deleteOwnTemp(fresh.share, temp, config.purpose)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        GalleryLog.w(TAG) { "temporaneo non tolto dopo l'errore: lo togliera' la pulizia" }
      }
    }
    try {
      markMedia(fresh, BackupProblemCode.UNEXPECTED)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      GalleryLog.w(TAG) { "segno del problema non scritto" }
    }
    dropRaw(fresh)
    dropVerifyPoint(fresh)
    saveItem(fresh.copy(state = UploadState.FAILED, problem = BackupProblemCode.UNEXPECTED))
    round.count(UploadState.FAILED)
  }

  /** Il cancello di un elemento: quello del backup per la sua share, o (D24) quello dei file in arrivo per la share di destinazione. */
  private fun gateOf(item: BackupItem): BackupGateState =
    if (item.kind == UploadKind.INCOMING) incoming?.gate?.stateOf(item.share) ?: BackupGateState.NOT_READY else gate.stateOf(item.share)

  /**
   * R5 della revisione di sicurezza 5B: il cancello chiuso di un file in arrivo ferma solo lui se riguarda la sua share di destinazione
   * (congelata, in sola lettura, non piu' dell'utente, backup in prova): chiude le scritture di **quella** share, non il backup privato. Pausa
   * dell'utente (R4), emergenza e famiglia non pronta valgono per tutto, e fermano il giro come per ogni altro elemento.
   */
  private fun waitsAlone(item: BackupItem, gateState: BackupGateState): Boolean =
    item.kind == UploadKind.INCOMING && gateState != BackupGateState.PAUSED && gateState != BackupGateState.WRITES_STOPPED && gateState != BackupGateState.NOT_READY

  /** Dove si puo' pubblicare un elemento: le radici del backup, o (D24) la cartella scelta per un file in arrivo. */
  private fun allows(item: BackupItem, path: SharePath): Boolean = when {
    item.kind != UploadKind.INCOMING -> config.allows(path)
    // Fase 7 (E-SH1): la cartella di un album condiviso, con le sue regole ([IncomingUploadPorts.allowsAlbum]).
    item.phone != null -> incoming?.allowsAlbum(path) == true
    else -> incoming?.allows(path) == true
  }

  /** Un file in arrivo finito: la copia locale si toglie solo se e' sul NAS e collegata (lo decide [IncomingLocalFiles.finished]). */
  private suspend fun afterTerminal(item: BackupItem) {
    // Fase 7 (E-SH1): un caricamento dal telefono verso un album non ha una copia locale da sistemare.
    if (item.kind != UploadKind.INCOMING || item.phone != null) return
    try {
      incoming?.files?.finished(item.id, item.state)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // La copia locale resta: la pulizia all'avvio la toglie se nessun elemento aperto la cita piu'.
      GalleryLog.w(TAG) { "copia locale di un arrivo non sistemata" }
    }
  }

  private suspend fun advance(round: Round, item: BackupItem): Step = when (item.kind) {
    UploadKind.NEW_COPY -> when (item.state) {
      UploadState.PLANNED -> readPhone(round, item)
      UploadState.HASHED -> afterHash(round, item)
      UploadState.UPLOADING -> upload(round, item)
      UploadState.UPLOADED -> verify(round, item, back = UploadState.UPLOADING)
      UploadState.VERIFIED -> toPublishing(round, item)
      UploadState.PUBLISHING -> publish(round, item, back = UploadState.UPLOADING)
      UploadState.PUBLISHED -> link(round, item, back = UploadState.UPLOADING)
      UploadState.LINKED -> finishLinked(round, item)
      else -> error("Stato ${item.state.code} fuori dal cammino della copia nuova.")
    }
    UploadKind.GUARD_COPY -> when (item.state) {
      UploadState.PLANNED -> save(item.copy(state = UploadState.COPYING, temp = tempOf(item), resumeAt = 0))
      UploadState.COPYING -> guardCopy(round, item)
      UploadState.COPIED -> verify(round, item, back = UploadState.COPYING)
      UploadState.VERIFIED -> toPublishing(round, item)
      UploadState.PUBLISHING -> publish(round, item, back = UploadState.COPYING)
      UploadState.PUBLISHED -> link(round, item, back = UploadState.COPYING)
      UploadState.LINKED -> save(item.copy(state = UploadState.DONE))
      else -> error("Stato ${item.state.code} fuori dal cammino del guardiano.")
    }
    // D24 (P14): i file in arrivo, con il caricamento sicuro di sempre e i byte della copia locale.
    UploadKind.INCOMING -> if (incoming == null) {
      Step.Wait()
    } else {
      when (item.state) {
        // Fase 7 (E-SH1): un media del telefono verso la cartella di un album condiviso si legge dal telefono, come una copia nuova.
        UploadState.PLANNED -> if (item.phone != null) readAlbumPhone(round, item) else readIncoming(round, item)
        UploadState.HASHED -> beforeUpload(round, item)
        UploadState.UPLOADING -> if (item.phone != null) upload(round, item) else uploadIncoming(round, item)
        UploadState.UPLOADED -> verify(round, item, back = UploadState.UPLOADING)
        UploadState.VERIFIED -> toPublishing(round, item)
        UploadState.PUBLISHING -> publish(round, item, back = UploadState.UPLOADING)
        UploadState.PUBLISHED -> link(round, item, back = UploadState.UPLOADING)
        // Collegato nel catalogo: DONE (la copia locale si toglie prima del passo, in [saveItem]).
        UploadState.LINKED -> exit(round, item.copy(state = UploadState.DONE))
        else -> error("Stato ${item.state.code} fuori dal cammino dei file in arrivo.")
      }
    }
    // Versioni e scambi li esegue il motore delle versioni (P8), non questo.
    UploadKind.VERSION, UploadKind.SWAP -> Step.Wait()
  }

  private suspend fun saveItem(item: BackupItem): BackupItem {
    // D24 (P14): un file in arrivo che finisce sistema la sua copia locale **prima** del passo terminale del diario (idempotente): una morte fra
    // i due rifa' il passo, mai una copia locale dimenticata. La copia si toglie solo se e' sul NAS e collegata (DONE, LINKED_EXISTING: il
    // collegamento nel catalogo viene prima di questi passi).
    if (item.kind == UploadKind.INCOMING && item.state.terminal) afterTerminal(item)
    store.update(item)
    return item
  }

  private suspend fun save(item: BackupItem): Step = Step.Next(saveItem(item))

  /**
   * Audit 8 (Cantiere 2): `recordFullHash` o `attach` nel catalogo possono aver unito il media con un gemello del NAS nella stessa
   * transazione (`settleDisplaced`), ripuntando `media_id` e `version_id` della riga nel diario al media sopravvissuto. Rilegge l'identita'
   * corrente dal diario cosi' `store.update` e `publishIndex` vedono sempre il sopravvissuto.
   */
  private suspend fun syncedIdentity(item: BackupItem): BackupItem {
    val stored = store.item(item.id) ?: return item
    return if (stored.mediaId == item.mediaId && stored.versionId == item.versionId) item
    else item.copy(mediaId = stored.mediaId, versionId = stored.versionId)
  }

  /**
   * Il segno di un problema sul media dell'elemento (lo toglie dai candidati del piano finche' l'utente non tocca "Riprova"). R15 della revisione di
   * sicurezza 5B: **mai per un file in arrivo**. Il suo media puo' essere uno che esisteva gia' (gli stessi byte, ritrovati per SHA-256): un arrivo
   * che non riesce non deve togliere dal backup una foto dell'utente che non c'entra. Il problema resta sull'elemento del diario (`FAILED`, con la
   * sua copia locale che non si perde).
   */
  private suspend fun markMedia(item: BackupItem, problem: BackupProblemCode) {
    if (item.kind != UploadKind.INCOMING) catalog.markProblem(item.mediaId, problem)
  }

  private fun tempOf(item: BackupItem): SharePath = NasBackupPaths.tempFor(deviceId, item.id.value)

  // --- PLANNED: lettura completa dal telefono, hash e preparazione dagli stessi byte (D10) ------------------------------------------

  private class PhoneRead(val sha256: Sha256, val quickHash: QuickHash, val prepared: PreparedUpload?, val memory: ByteArray?, val endsAtSize: Boolean)

  /**
   * Fase 7 (E-SH1): `PLANNED` di un media del telefono verso la cartella di un album condiviso (`INCOMING` con la riga del telefono): la
   * destinazione si controlla prima di leggere (mai un temporaneo fuori posto), poi la lettura completa dal telefono come per una copia nuova
   * (impronta, timbro uguale prima e dopo, E-B15), senza preparazione dell'indice (la copia non e' nell'area privata). Nessuna deduplica: il file
   * va nella cartella dell'album (un file uguale gia' li', allo stesso nome, si collega: `LINKED_EXISTING`).
   */
  private suspend fun readAlbumPhone(round: Round, item: BackupItem): Step {
    if (!allows(item, item.planned)) return refuse(round, item)
    return readPhone(round, item, prepare = false)
  }

  private suspend fun readPhone(round: Round, item: BackupItem, prepare: Boolean = true): Step {
    val ref = item.phone ?: return Step.Wait()
    val expected = item.expected ?: return Step.Wait()
    // E-M12: un file vuoto non e' un media da salvare (la lettura del telefono non lo mette nemmeno nel catalogo).
    if (item.size == 0L) return unreadable(round, item)
    val description = round.describe(item)
    val file = when (val opened = phone.open(ref)) {
      PhoneOpen.Stale -> return refreshPhone(round, item)
      PhoneOpen.Gone -> return gone(round, item, lost = true)
      is PhoneOpen.Denied -> return denied(opened.reason)
      is PhoneOpen.Opened -> opened.file
    }
    file.use {
      // La versione e' cambiata prima della lettura (Samsung "Salva", E-B15): non e' piu' sul telefono, la nuova ha il suo elemento.
      if (file.stamp != expected) return gone(round, item, lost = false)
      val read = round.readLane.withPermit { withContext(readContext()) { readAndPrepare(item, file, if (prepare) description else null) } }
        ?: return afterPhoneFailure(round, item)
      // R6: il file continua oltre la dimensione del MediaStore (rimasto indietro): i byte letti sono un prefisso, non la versione. Come un
      // file riscritto (E-B15): la versione non si salva da qui, quella nuova avra' il suo elemento quando il MediaStore l'avra' vista.
      if (!read.endsAtSize) return gone(round, item, lost = false)
      // Il timbro uguale prima e dopo la lettura (§2.2): un file riscritto a meta' non e' la versione.
      when (val after = phone.lookup(ref)) {
        is PhoneLookup.Present -> if (after.stamp != expected) return gone(round, item, lost = false)
        PhoneLookup.Gone -> return gone(round, item, lost = true)
        PhoneLookup.Stale -> return refreshPhone(round, item)
        is PhoneLookup.Denied -> return denied(after.reason)
      }
      when (catalog.recordFullHash(item.mediaId, item.versionId, read.sha256)) {
        HashRecord.RECORDED, HashRecord.SAME -> Unit
        // I byte letti non sono quelli della versione (o la versione non c'e' piu'): questa versione non si salva da qui.
        HashRecord.CONFLICT, HashRecord.UNKNOWN_VERSION -> return gone(round, item, lost = false)
      }
      read.prepared?.let { keepPrepared(item, it) }
      val current = syncedIdentity(item)
      val hashed = save(current.copy(state = UploadState.HASHED, sha256 = read.sha256, quickHash = read.quickHash))
      read.memory?.let { keepRaw(item, Raw(read.sha256, it)) }
      return hashed
    }
  }

  /** Una lettura e, con la porta dell'indice, la preparazione dagli stessi byte; null se la lettura non e' riuscita. */
  private suspend fun readAndPrepare(item: BackupItem, file: PhoneFile, description: UploadDescription?): PhoneRead? {
    val prepare = indexing.enabled && description != null
    val read = try {
      PhoneReading.read(file.bytes, item.size, config.chunkBytes, keepInMemory = prepare && memoryAllowed(item, description))
    } catch (_: IOException) {
      null
    } ?: return null
    var prepared: PreparedUpload? = null
    // Un file che continua oltre la dimensione del MediaStore (R6) non e' la versione: niente si prepara dai suoi byte.
    if (prepare && read.endsAtSize) {
      val subject = UploadSubject(item.mediaId, item.versionId, item.size, read.sha256, read.quickHash, description)
      prepared = indexing.prepare(subject, read.memory?.let { InMemoryMediaBytes(it) } ?: file.bytes)
    }
    return PhoneRead(read.sha256, read.quickHash, prepared, read.memory, read.endsAtSize)
  }

  private fun readContext(): CoroutineContext = if (foreground()) lowPriority() else EmptyCoroutineContext

  /**
   * C4 (audit 1): [item] si puo' tenere in memoria fra l'hash e il caricamento? Solo sotto il tetto ([UploadConfig.inMemoryMaxBytes]: 0 sui telefoni
   * con poca memoria, vedi [MemoryBudget]) e **mai un video** (di serie): un video si rilegge a pezzi dal telefono.
   */
  private fun memoryAllowed(item: BackupItem, description: UploadDescription?): Boolean =
    config.inMemoryMaxBytes > 0 && item.size <= config.inMemoryMaxBytes && (config.videosInMemory || description?.kind?.isVideo != true)

  /**
   * La versione del MediaStore e' cambiata (E-P12): l'`_ID` dell'elemento non vale piu' e la riga si chiede al catalogo. Riga nuova = si
   * riprende da li'; la stessa riga (catalogo in ritardo) o la lettura del telefono non ancora finita = si aspetta, mai un `GONE` in
   * anticipo; assente dopo una rilettura completa = `GONE` (F1, docs/prova-500.md §B6), "persa prima del backup" solo se il media non e'
   * piu' da nessuna parte (un file riscritto ha la sua versione nuova, E-B15, e il segno toglierebbe il media dal piano).
   */
  private suspend fun refreshPhone(round: Round, item: BackupItem): Step {
    val stale = item.phone ?: return Step.Wait()
    return when (val now = catalog.phoneRowOf(item.mediaId, item.versionId, stale)) {
      is PhoneRowNow.At -> if (now.ref != stale) save(item.copy(phone = now.ref)) else Step.Wait()
      PhoneRowNow.Rereading -> Step.Wait()
      PhoneRowNow.Absent -> gone(round, item, lost = catalog.mediaSafety(item.mediaId)?.status == SafetyStatus.LOST)
    }
  }

  /** Una lettura del telefono e' fallita a meta': si guarda la riga e si decide (E-B4, E-B15, D15). */
  private suspend fun afterPhoneFailure(round: Round, item: BackupItem): Step {
    val ref = item.phone ?: return Step.Wait()
    return when (val now = phone.lookup(ref)) {
      PhoneLookup.Gone -> gone(round, item, lost = true)
      is PhoneLookup.Present -> when {
        now.stamp != item.expected -> gone(round, item, lost = false)
        round.readFailed(item) >= config.phoneReadRetries -> unreadable(round, item)
        else -> Step.Next(item)
      }
      PhoneLookup.Stale -> refreshPhone(round, item)
      is PhoneLookup.Denied -> denied(now.reason)
    }
  }

  /**
   * Il telefono nega i byte (R5). `NOT_SELECTED` ("foto selezionate", E-P1) riguarda **una riga sola**: quell'elemento aspetta (il diario
   * tiene le righe che non vede piu', il piano le propone ancora) e le foto scelte vanno avanti. I rifiuti globali (i permessi dei media,
   * la posizione delle foto) fermano il giro: nessun altro elemento andrebbe meglio.
   */
  private fun denied(reason: PhoneDenied): Step {
    if (reason == PhoneDenied.NOT_SELECTED) {
      GalleryLog.d(TAG) { "riga non fra le foto selezionate: l'elemento aspetta" }
      return Step.Wait()
    }
    return Step.Stop(RunStop.PHONE, reason.problem)
  }

  /** `GONE` (E-B4, E-B15): prima il proprio temporaneo incompleto (citato dal diario finche' l'elemento e' aperto), poi l'uscita. */
  private suspend fun gone(round: Round, item: BackupItem, lost: Boolean): Step {
    dropTempIfAny(round, item)?.let { return it }
    if (lost) markMedia(item, BackupProblemCode.LOST_BEFORE_BACKUP)
    return exit(round, item.copy(state = UploadState.GONE, problem = if (lost) BackupProblemCode.LOST_BEFORE_BACKUP else null))
  }

  /** D15: un file che non si legge (o vuoto, E-M12): mai caricato, mai "al sicuro", segno del problema sul media. */
  private suspend fun unreadable(round: Round, item: BackupItem): Step {
    dropTempIfAny(round, item)?.let { return it }
    markMedia(item, BackupProblemCode.UNREADABLE)
    GalleryLog.w(TAG) { "file del telefono illeggibile: elemento fermo con ${BackupProblemCode.UNREADABLE.code}" }
    return exit(round, item.copy(state = UploadState.FAILED, problem = BackupProblemCode.UNREADABLE))
  }

  // --- INCOMING (D24, P14): la copia locale di un file in arrivo ------------------------------------------------------------------

  /**
   * `PLANNED` di un file in arrivo: la copia locale si rilegge per intero e deve dare lo SHA-256 scritto nel diario quando l'utente ha toccato
   * "Salva sul NAS" (la copia non e' cambiata). Copia sparita = `GONE` (niente da caricare); byte diversi o file illeggibile = `FAILED` con
   * `UNREADABLE` (la copia resta per l'utente). Nessuna deduplica: l'utente ha scelto una cartella e il file va li'.
   */
  private suspend fun readIncoming(round: Round, item: BackupItem): Step {
    val files = incoming?.files ?: return Step.Wait()
    // La destinazione si controlla prima di leggere: una cartella non ammessa (D13 fuori dalla radice di prova, l'area dell'app, `Versioni/`)
    // non riceve niente, nemmeno un temporaneo.
    if (!allows(item, item.planned)) return refuse(round, item)
    val expected = item.sha256 ?: return unreadable(round, item)
    val local = files.open(item.id) ?: return gone(round, item, lost = false)
    var ioError = false
    val inMemory = memoryAllowed(item, round.describe(item))
    val read = local.use { file ->
      if (file.bytes.size != item.size) {
        null
      } else {
        round.readLane.withPermit {
          withContext(readContext()) {
            try {
              PhoneReading.read(file.bytes, item.size, config.chunkBytes, keepInMemory = inMemory)
            } catch (_: IOException) {
              ioError = true
              null
            }
          }
        }
      }
    }
    // Un errore di lettura (non dei byte diversi): si riprova subito, al piu' [UploadConfig.phoneReadRetries] volte per giro (D15).
    if (ioError) return if (round.readFailed(item) >= config.phoneReadRetries) unreadable(round, item) else Step.Next(item)
    if (read == null || !read.endsAtSize || read.sha256 != expected) return unreadable(round, item)
    when (catalog.recordFullHash(item.mediaId, item.versionId, read.sha256)) {
      HashRecord.RECORDED, HashRecord.SAME -> Unit
      // Il catalogo non ha piu' la versione (un'unione l'ha tradotta in un'altra) o dice altri byte: non si carica da qui.
      HashRecord.CONFLICT, HashRecord.UNKNOWN_VERSION -> return gone(round, item, lost = false)
    }
    val current = syncedIdentity(item)
    val hashed = save(current.copy(state = UploadState.HASHED, quickHash = read.quickHash))
    read.memory?.let { keepRaw(item, Raw(read.sha256, it)) }
    return hashed
  }

  /** `UPLOADING` di un file in arrivo: come la copia nuova, con i byte in memoria o quelli della copia locale. */
  private suspend fun uploadIncoming(round: Round, item: BackupItem): Step {
    if (item.verifyAttempts >= UploadStateMachine.MAX_VERIFY_ATTEMPTS) return verifyFailed(round, item)
    val temp = item.temp ?: return save(item.copy(temp = tempOf(item), resumeAt = 0))
    rawOf(item)?.let { raw ->
      return afterPump(round, round.uploadLane.withPermit { writeTemp(round, item, temp, InMemoryMediaBytes(raw.bytes)) })
    }
    val files = incoming?.files ?: return Step.Wait()
    val local = files.open(item.id) ?: return gone(round, item, lost = false)
    val pumped = local.use { file ->
      // La copia locale non e' piu' quella letta: non si carica (la verifica lo scoprirebbe comunque).
      if (file.bytes.size != item.size) return unreadable(round, item)
      round.uploadLane.withPermit { writeTemp(round, item, temp, file.bytes) }
    }
    return afterPump(round, pumped)
  }

  // --- HASHED: deduplica (D8) o inizio del caricamento ------------------------------------------------------------------------

  private suspend fun afterHash(round: Round, item: BackupItem): Step {
    val sha = item.sha256 ?: return Step.Wait()
    when (val found = round.readLane.withPermit { findExisting(round, item, sha) }) {
      is ExistingCopyResult.Found -> {
        val copy = found.copy
        // Solo una copia di questo media e versione nell'area privata del proprietario, con la dimensione giusta: altrimenti si carica.
        if (sameCopy(item, copy)) {
          if (!attach(copy)) return Step.Wait()
          val current = syncedIdentity(item)
          return save(current.copy(state = UploadState.LINKED_EXISTING, finalPath = copy.path, finalStamp = copy.stamp))
        }
        GalleryLog.w(TAG) { "copia proposta dalla deduplica scartata: si carica" }
      }
      ExistingCopyResult.None -> Unit
      is ExistingCopyResult.Interrupted -> return Step.Stop(RunStop.NAS, found.problem ?: BackupProblemCode.NAS_UNREACHABLE)
    }
    return beforeUpload(round, item)
  }

  /** §2.2 "Spazio" e l'inizio del caricamento (il temporaneo nel diario prima di scrivere). */
  private suspend fun beforeUpload(round: Round, item: BackupItem): Step {
    // §2.2 "Spazio": prima di un file oltre 1 GB lo spazio deve bastare con 1 GiB di margine (tocca i dischi: solo qui).
    if (item.size > config.spaceCheckBytes) {
      when (val space = ops.space(item.share, config.purpose)) {
        is NasResult.Err -> return stopFor(round, item, space.error)
        is NasResult.Ok -> if (space.value.callerFreeBytes < item.size + config.spaceMarginBytes) {
          return Step.Stop(RunStop.NAS, if (space.value.quotaLimited) BackupProblemCode.QUOTA else BackupProblemCode.NAS_FULL)
        }
      }
    }
    return save(item.copy(state = UploadState.UPLOADING, temp = tempOf(item), resumeAt = 0))
  }

  /** La copia proposta e' di questo media e di questa versione, nell'area privata dell'elemento, con la sua dimensione (altrimenti non e' sua). */
  private fun sameCopy(item: BackupItem, copy: VerifiedCopy): Boolean =
    copy.share.equals(item.share, ignoreCase = true) && copy.mediaId == item.mediaId && copy.versionId == item.versionId && copy.stamp.size == item.size

  /**
   * **F2 (lo schema del guardiano di P3)**: la copia appena pubblicata non e' piu' al suo nome (o ci e' un altro file) e il collegamento non e'
   * ancora avvenuto. Un'altra strada puo' averla spostata nel frattempo (una versione che la porta in `Versioni/`, "Cartelle NAS", il PC): rifarla
   * lascerebbe due copie degli stessi byte nell'area privata. Prima di ricaricare si cerca allora una copia con gli stessi byte
   * ([ExistingCopyFinder], la deduplica D8: **riletta qui per intero**, mai un hash o un timbro dell'indice): se c'e', la si collega dov'e' (`LINKED`:
   * da `PUBLISHED` e' il passo successivo del cammino, il nome finale diventa il suo); altrimenti si ricarica come prima ([redo]).
   * "Al sicuro" nasce sempre da una rilettura fatta qui (F4-D8): l'aggancio al catalogo (`attach`) viene prima del diario, come in [link].
   */
  private suspend fun movedOrRedo(round: Round, item: BackupItem, redo: BackupItem): Step {
    val sha = item.sha256
    if (sha != null) {
      when (val found = round.readLane.withPermit { findExisting(round, item, sha) }) {
        is ExistingCopyResult.Found -> {
          val copy = found.copy
          if (sameCopy(item, copy)) {
            if (!attach(copy)) return Step.Wait()
            val current = syncedIdentity(item)
            GalleryLog.d(TAG) { "la copia pubblicata e' stata spostata: collegata dov'e'" }
            return save(current.copy(state = UploadState.LINKED, finalPath = copy.path, finalStamp = copy.stamp))
          }
        }
        ExistingCopyResult.None -> Unit
        is ExistingCopyResult.Interrupted -> return Step.Stop(RunStop.NAS, found.problem ?: BackupProblemCode.NAS_UNREACHABLE)
      }
    }
    return save(redo)
  }

  /** La porta della deduplica (P3) con il candidato ricostruito dal diario: dimensione, `qh1` letto qui, media e versione. */
  private suspend fun findExisting(round: Round, item: BackupItem, sha: Sha256): ExistingCopyResult {
    val ref = item.phone ?: return ExistingCopyResult.None
    val stamp = item.expected ?: return ExistingCopyResult.None
    val candidate = BackupCandidate(
      mediaId = item.mediaId, versionId = item.versionId, phone = ref, stamp = stamp, size = item.size,
      kind = round.describe(item)?.kind ?: MediaKind.PHOTO, source = BackupSource.Camera, localDay = null, dateEstimated = false,
      fileName = item.planned.name, sortTime = 0L, quickHash = item.quickHash,
    )
    return existing.find(candidate, sha, item.share)
  }

  // --- UPLOADING: scrittura del temporaneo con il punto di ripresa (D5) ----------------------------------------------------------

  /** Come e' finita la scrittura (lo scrittore e' gia' chiuso quando si decide: un handle esclusivo non lascerebbe togliere il file). */
  private sealed interface Pumped {
    class Done(val item: BackupItem) : Pumped

    class Then(val step: Step) : Pumped

    class PhoneFailed(val item: BackupItem) : Pumped

    class DiskFull(val item: BackupItem, val error: NasError) : Pumped
  }

  private suspend fun upload(round: Round, item: BackupItem): Step {
    if (item.verifyAttempts >= UploadStateMachine.MAX_VERIFY_ATTEMPTS) return verifyFailed(round, item)
    val temp = item.temp ?: return save(item.copy(temp = tempOf(item), resumeAt = 0))
    // E-B15, D10: i byte letti per l'hash sono ancora in memoria: si caricano quelli (sono la versione, qualunque cosa sia successa al
    // file del telefono nel frattempo).
    rawOf(item)?.let { raw ->
      return afterPump(round, round.uploadLane.withPermit { writeTemp(round, item, temp, InMemoryMediaBytes(raw.bytes)) })
    }
    val ref = item.phone ?: return Step.Wait()
    val file = when (val opened = phone.open(ref)) {
      PhoneOpen.Stale -> return refreshPhone(round, item)
      PhoneOpen.Gone -> return gone(round, item, lost = true)
      is PhoneOpen.Denied -> return denied(opened.reason)
      is PhoneOpen.Opened -> opened.file
    }
    val pumped = file.use {
      // D5, E-B15: il file del telefono e' cambiato prima che il temporaneo fosse completo: si ricomincia da zero, con l'elemento della
      // versione nuova (questi byte non sono piu' la versione). Anche se e' piu' lungo di cio' che dice il MediaStore (R6).
      if (file.stamp != item.expected || file.bytes.size != item.size) return gone(round, item, lost = false)
      round.uploadLane.withPermit { writeTemp(round, item, temp, file.bytes) }
    }
    return afterPump(round, pumped)
  }

  private suspend fun afterPump(round: Round, pumped: Pumped): Step = when (pumped) {
    is Pumped.Then -> pumped.step
    is Pumped.PhoneFailed -> afterPhoneFailure(round, pumped.item)
    is Pumped.DiskFull -> diskFull(round, pumped.item, pumped.error)
    // Temporaneo completo: non si scarta piu' niente, nemmeno se il file del telefono e' cambiato dopo la lettura (E-B15, L38). Decide
    // la verifica: byte misti = rilettura diversa = si rifa' (e il telefono cambiato chiude con GONE); byte giusti = l'originale e' salvo.
    // C2: un punto di una rilettura di prima (un temporaneo rifatto) non vale per questo: la verifica parte da zero.
    is Pumped.Done -> {
      dropVerifyPoint(pumped.item)
      save(pumped.item.copy(state = UploadState.UPLOADED, resumeAt = pumped.item.size))
    }
  }

  private suspend fun writeTemp(round: Round, start: BackupItem, temp: SharePath, source: MediaBytes): Pumped {
    val writer: BackupTempWriter
    val from: Long
    if (start.resumeAt > 0) {
      // R3 (revisione 5A): senza l'identita' del temporaneo al punto di ripresa non si accorcia niente: da capo.
      val tempId = start.resumeId ?: return Pumped.Then(save(start.copy(resumeAt = 0)))
      when (val r = ops.reopenTemp(start.share, temp, start.resumeAt, tempId, config.purpose)) {
        is NasResult.Err -> return Pumped.Then(
          // Un temporaneo che non si puo' riprendere (il server non accorcia, non e' un file): "da capo" nel diario, mai un errore che
          // si ripete a ogni giro. Gli errori di rete fermano il giro come sempre.
          if (r.error is NasError.Unexpected) save(start.copy(resumeAt = 0)) else stopFor(round, start, r.error),
        )
        is NasResult.Ok -> when (val o = r.value) {
          is ReopenOutcome.Reopened -> {
            writer = o.writer
            from = start.resumeAt
            // D-13: il NAS l'ha lasciato: l'elemento non aspetta piu' un file occupato (un giro fermato dal tempo a meta' file non e' `BUSY`).
            round.notBusy(start)
          }
          // Assente o piu' corto del punto salvato: da capo ("da capo" nel diario prima di tutto).
          ReopenOutcome.Missing, is ReopenOutcome.TooShort -> return Pumped.Then(save(start.copy(resumeAt = 0)))
          // D-13: il NAS tiene ancora occupato il proprio temporaneo (una nostra connessione morta che non ha ancora chiuso).
          ReopenOutcome.Locked -> return Pumped.Then(ownTempBusy(round, start))
          // R3: al nome del temporaneo c'e' un altro file (un collegamento, un'altra identita') e niente e' stato toccato. Da capo: il passo
          // dopo trova il nome occupato e lo toglie con deleteOwnTemp, che toglie solo il NOME (un collegamento fisico lascia il file al suo
          // altro nome, uno simbolico la sua destinazione; un punto di rianalisi non si toglie), poi crea un temporaneo nuovo.
          ReopenOutcome.Foreign -> {
            GalleryLog.w(TAG) { "al nome del temporaneo c'e' un altro file: la ripresa ricomincia da capo" }
            return Pumped.Then(save(start.copy(resumeAt = 0, resumeId = null)))
          }
        }
      }
    } else {
      when (val r = ops.openTemp(start.share, temp, config.purpose)) {
        is NasResult.Ok -> {
          writer = r.value
          from = 0
          round.notBusy(start)
        }
        is NasResult.Err -> {
          if (r.error != NasError.Exists) return Pumped.Then(stopFor(round, start, r.error))
          // Il diario dice "da capo": il temporaneo rimasto (senza punto di ripresa) e' solo nostro e si toglie, poi si ricrea.
          return Pumped.Then(dropTemp(round, start, temp, OnHeld.FORWARD) ?: Step.Next(start))
        }
      }
    }
    return writer.use {
      // D-13: un passo del diario appena il temporaneo e' stato riaperto per riprenderlo. Se il processo muore da qui con la rete gia' giu', il NAS
      // tiene occupato il file per conto della connessione morta; da quanto l'elemento e' fermo lo dice l'ora di questo passo
      // ([UploadConfig.busyRestartAfterMs]), non quella del punto di ripresa di ore prima. Un temporaneo nuovo ha appena il suo passo ("da capo").
      if (from > 0) saveItem(start)
      pump(round, start, writer, from, source)
    }
  }

  /** Le scritture da 1 MiB e i punti di ripresa ogni 64 MiB (D5); traffico registrato prima di ogni punto (§2.2 "Traffico"). */
  private suspend fun pump(round: Round, start: BackupItem, writer: BackupTempWriter, from: Long, source: MediaBytes): Pumped {
    var item = start
    var offset = from
    var lastPoint = from
    var unrecorded = 0L
    var published = from
    val buffer = config.chunkBytes.toLong()
    val memory = (source as? InMemoryMediaBytes)?.data?.takeIf { it.size.toLong() == start.size }
    try {
      while (offset < item.size) {
        // Revisione 5A, I4 (correzione D della Fase 10): il cancello si riguarda anche dentro il file, non solo fra un passo e l'altro.
        // "Ferma le scritture sul NAS", il blocco del manifest, la pausa e la famiglia non pronta fermano il giro qui, a meta' del file; un
        // arrivo diretto a una share chiusa aspetta da solo (R5 della 5B), come fra i passi.
        val gateNow = gateOf(item)
        if (!gateNow.open && !waitsAlone(item, gateNow)) round.stopForGate(gateNow)
        if (!gateNow.open || !round.mayContinue()) {
          // "Ferma", fine della tappa, regole o cancello: un punto di ripresa dove si e' arrivati (se lo scrittore lo conferma), poi si esce.
          if (offset > lastPoint) {
            val cp = writer.checkpoint()
            if (cp is NasResult.Ok && cp.value.length == offset) {
              round.traffic(unrecorded)
              unrecorded = 0
              item = saveItem(item.copy(resumeAt = offset, resumeId = cp.value.fileId))
            }
          }
          return Pumped.Then(Step.Wait())
        }
        val n = minOf(buffer, item.size - offset).toInt()
        // C4: dai byte gia' in memoria si scrive con un offset, senza copiarne un blocco per volta.
        val written = if (memory != null) {
          writer.write(offset, memory, offset.toInt(), n)
        } else {
          val bytes = try {
            source.read(offset until offset + n)
          } catch (_: IOException) {
            return Pumped.PhoneFailed(item)
          }
          if (bytes.size != n) return Pumped.PhoneFailed(item)
          writer.write(offset, bytes, 0, n)
        }
        when (written) {
          is NasResult.Err -> return failedWrite(round, item, written.error)
          is NasResult.Ok -> Unit
        }
        round.uploaded.addAndGet(n.toLong())
        unrecorded += n
        offset += n
        // D-11: i byte caricati si vedono mentre il file sale, non solo alla sua fine.
        if (offset - published >= PROGRESS_BYTES) {
          published = offset
          round.publishProgress()
        }
        if (offset - lastPoint >= config.checkpointBytes && offset < item.size) {
          when (val cp = writer.checkpoint()) {
            is NasResult.Err -> return failedWrite(round, item, cp.error)
            is NasResult.Ok -> {
              // Prima il registro del traffico, poi il punto di ripresa (StagedRun): mai il contrario.
              round.traffic(unrecorded)
              unrecorded = 0
              if (cp.value.length != offset) return Pumped.Then(save(item.copy(resumeAt = 0)))
              // Con il punto, l'identita' letta sullo stesso handle (R3): la riapertura accorcera' solo questo file.
              item = saveItem(item.copy(resumeAt = offset, resumeId = cp.value.fileId))
              lastPoint = offset
            }
          }
        }
      }
      return when (val f = writer.finish(item.size)) {
        is NasResult.Err -> failedWrite(round, item, f.error)
        is NasResult.Ok -> when (f.value) {
          is TempFinish.Complete -> Pumped.Done(item)
          is TempFinish.SizeMismatch -> Pumped.Then(save(item.copy(resumeAt = 0)))
        }
      }
    } finally {
      // Il traffico gia' passato si conta anche se la scrittura si e' interrotta (non durante un annullamento: il processo se ne va).
      if (unrecorded > 0 && currentCoroutineContext().isActive) round.traffic(unrecorded)
    }
  }

  private fun failedWrite(round: Round, item: BackupItem, error: NasError): Pumped =
    if (error == NasError.NasFull || error == NasError.QuotaExceeded) Pumped.DiskFull(item, error) else Pumped.Then(stopFor(round, item, error))

  /**
   * E-R9, E-N13: `DISK_FULL` a meta' (NAS pieno o quota esaurita). "Da capo" nel diario, poi il proprio temporaneo si toglie (libera
   * lo spazio, come nella 4B) e il giro si ferma con il codice giusto; riprende quando c'e' spazio.
   */
  private suspend fun diskFull(round: Round, item: BackupItem, error: NasError): Step {
    val again = saveItem(item.copy(resumeAt = 0))
    again.temp?.let { temp ->
      val dropped = ops.deleteOwnTemp(again.share, temp, config.purpose)
      if (dropped !is NasResult.Ok) GalleryLog.w(TAG) { "temporaneo non tolto dopo il disco pieno: si riprova al prossimo giro" }
    }
    GalleryLog.w(TAG) { "disco o quota pieni a meta' caricamento" }
    return Step.Stop(RunStop.NAS, UploadNames.problemFor(error))
  }

  // --- GUARD_COPY: copia lato server dall'area comune (D9), se il motore guida anche il guardiano ------------------------------

  private suspend fun guardCopy(round: Round, item: BackupItem): Step {
    val temp = item.temp ?: return save(item.copy(temp = tempOf(item), resumeAt = 0))
    val source = item.guardSource ?: return Step.Wait()
    return when (val r = ops.copyToTemp(source.share, source.path, item.share, temp, source.stamp, config.purpose)) {
      is NasResult.Err -> stopFor(round, item, r.error)
      is NasResult.Ok -> when (val o = r.value) {
        is CopyOutcome.Copied -> if (o.bytes == item.size) {
          save(item.copy(state = UploadState.COPIED, resumeAt = item.size))
        } else {
          dropTemp(round, item, temp) ?: Step.Wait()
        }
        CopyOutcome.SourceMissing, is CopyOutcome.SourceChanged -> gone(round, item, lost = false)
        CopyOutcome.TempExists -> dropTemp(round, item, temp) ?: Step.Next(item)
        // Il ripiego dal telefono (E-D12) e' del guardiano (P3).
        CopyOutcome.NotSupported -> Step.Wait()
        CopyOutcome.Locked -> lockedWait(round, item)
      }
    }
  }

  // --- UPLOADED / COPIED: verifica completa del temporaneo (D4) ---------------------------------------------------------------

  private suspend fun verify(round: Round, item: BackupItem, back: UploadState): Step {
    if (item.verifyAttempts >= UploadStateMachine.MAX_VERIFY_ATTEMPTS) return verifyFailed(round, item)
    val temp = item.temp ?: return save(item.copy(state = back, resumeAt = 0))
    val expected = item.sha256 ?: return Step.Wait()
    // C2: un file grande si rilegge a tratti, con i punti di ripresa: la verifica non ricomincia piu' da zero a ogni lavoro.
    if (item.size >= config.resumableVerifyBytes) return verifyResumable(round, item, back, temp, expected)
    return when (val read = round.readLane.withPermit { readSha(round, item.share, temp) }) {
      // Il temporaneo non c'e' piu': si rifa', senza contare un tentativo.
      Read.Missing -> save(item.copy(state = back, resumeAt = 0))
      // D-13: il NAS tiene occupato il proprio temporaneo (non si apre nemmeno in lettura).
      is Read.Fail -> if (read.error == NasError.FileBusy) ownTempBusy(round, item) else stopFor(round, item, read.error)
      is Read.Ok -> if (read.sha == expected && read.stamp.size == item.size) {
        save(item.copy(state = UploadState.VERIFIED, tempStamp = read.stamp)).also { dropRaw(item) }
      } else {
        mismatch(round, item, back, temp)
      }
    }
  }

  /**
   * **C2 (audit 1)**: la verifica completa (D4) di un temporaneo grande, **riprendibile**. Si rilegge a gruppi di blocchi con [ResumableNasVerifier]:
   * ogni 64 MiB il traffico si registra e lo stato dello SHA-256 si salva accanto al diario ([VerifyCheckpoints]); fra un gruppo e l'altro si
   * chiedono le regole, il tempo della tappa e "Ferma" ([Round.mayContinue]). Fermata a meta': l'elemento resta `UPLOADED` (o `COPIED`) e il giro
   * dopo riprende dal punto, se il temporaneo e' ancora lo stesso. Le decisioni sono quelle di sempre: tornata = `VERIFIED`, non tornata =
   * [mismatch], temporaneo sparito = da capo; il punto si toglie appena la verifica ha deciso.
   */
  private suspend fun verifyResumable(round: Round, item: BackupItem, back: UploadState, temp: SharePath, expected: Sha256): Step {
    val read: ResumableRead? = round.readLane.withPermit {
      val file = when (val opened = reader.open(item.share, temp, config.purpose)) {
        is NasResult.Err -> return@withPermit if (opened.error == NasError.NotFound) null else ResumableRead.Failed(opened.error)
        is NasResult.Ok -> opened.value
      }
      file.use { f ->
        verifier.read(
          file = f,
          itemId = item.id.value,
          identity = ResumableNasVerifier.identityOf(item.share, temp, expected),
          mayContinue = { round.mayContinue() },
          traffic = { bytes ->
            round.reread.addAndGet(bytes)
            round.traffic(bytes)
          },
        )
      }
    }
    return when (read) {
      // Il temporaneo non c'e' piu': si rifa', senza contare un tentativo.
      null -> {
        dropVerifyPoint(item)
        save(item.copy(state = back, resumeAt = 0))
      }
      // Regole, tempo o "Ferma": il punto e' salvato, l'elemento aspetta il giro dopo.
      ResumableRead.Paused -> Step.Wait()
      is ResumableRead.Failed -> when (read.error) {
        NasError.NotFound -> {
          dropVerifyPoint(item)
          save(item.copy(state = back, resumeAt = 0))
        }
        // D-13: il NAS tiene occupato il proprio temporaneo (non si apre nemmeno in lettura).
        NasError.FileBusy -> ownTempBusy(round, item)
        else -> stopFor(round, item, read.error)
      }
      ResumableRead.Short -> {
        dropVerifyPoint(item)
        mismatch(round, item, back, temp)
      }
      is ResumableRead.Done -> {
        dropVerifyPoint(item)
        if (read.sha256 == expected && read.stamp.size == item.size) {
          save(item.copy(state = UploadState.VERIFIED, tempStamp = read.stamp)).also { dropRaw(item) }
        } else {
          mismatch(round, item, back, temp)
        }
      }
    }
  }

  /** C2: il punto di ripresa della rilettura di [item] non serve piu' (verifica decisa, temporaneo rifatto, elemento finito). Mai un errore. */
  private suspend fun dropVerifyPoint(item: BackupItem) {
    if (item.size < config.resumableVerifyBytes) return
    dropVerifyPoint(item.id.value)
  }

  private suspend fun dropVerifyPoint(itemId: Long) {
    try {
      verifyCheckpoints.clear(itemId)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      GalleryLog.w(TAG) { "punto della rilettura non tolto: lo togliera' il prossimo motore" }
    }
  }

  /**
   * C2: una volta per motore, i punti di ripresa rimasti di elementi che non aspettano piu' una verifica (finiti, rifatti, tolti dall'azzeramento).
   * Pochi file piccoli; solo l'id numerico dell'elemento.
   */
  private suspend fun pruneVerifyPoints() {
    if (verifyPointsPruned) return
    verifyPointsPruned = true
    val ids = try {
      verifyCheckpoints.itemIds()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      return
    }
    for (id in ids) {
      val state = store.item(BackupItemId(id))?.state
      if (state != UploadState.UPLOADED && state != UploadState.COPIED) dropVerifyPoint(id)
    }
  }

  /** D4, E-B18: la verifica non torna. "Da capo" (tentativo + 1) nel diario prima di togliere il temporaneo; al terzo `FAILED`. */
  private suspend fun mismatch(round: Round, item: BackupItem, back: UploadState, temp: SharePath): Step {
    val attempts = item.verifyAttempts + 1
    GalleryLog.w(TAG) { "verifica non tornata, tentativo $attempts di ${UploadStateMachine.MAX_VERIFY_ATTEMPTS}" }
    if (attempts >= UploadStateMachine.MAX_VERIFY_ATTEMPTS) return verifyFailed(round, saveItem(item.copy(verifyAttempts = attempts)))
    val again = saveItem(item.copy(state = back, resumeAt = 0, verifyAttempts = attempts))
    return dropTemp(round, again, temp, OnHeld.FORWARD) ?: Step.Next(again)
  }

  private suspend fun verifyFailed(round: Round, item: BackupItem): Step {
    dropTempIfAny(round, item)?.let { return it }
    markMedia(item, BackupProblemCode.VERIFY_FAILED)
    return exit(round, item.copy(state = UploadState.FAILED, problem = BackupProblemCode.VERIFY_FAILED))
  }

  // --- VERIFIED / PUBLISHING: pubblicazione senza sostituire (D6, E-B3, F4-D24) -----------------------------------------------

  private suspend fun toPublishing(round: Round, item: BackupItem): Step {
    val final = item.finalPath ?: UploadNames.nameFor(item.planned, item.nameAttempt)
    if (!allows(item, final)) return refuse(round, item)
    return save(item.copy(state = UploadState.PUBLISHING, finalPath = final))
  }

  /** Una destinazione fuori dalle radici ammesse (un elemento non pianificato da qui): mai pubblicata; il temporaneo si toglie. */
  private suspend fun refuse(round: Round, item: BackupItem): Step {
    GalleryLog.e(TAG) { "destinazione fuori dalle radici ammesse: elemento fermo, niente pubblicato" }
    dropTempIfAny(round, item)?.let { return it }
    return exit(round, item.copy(state = UploadState.FAILED))
  }

  private suspend fun publish(round: Round, item: BackupItem, back: UploadState): Step {
    val temp = item.temp ?: return Step.Wait()
    val final = item.finalPath ?: return toPublishing(round, item)
    if (!allows(item, final)) return refuse(round, item)
    val r = ops.publishTemp(item.share, temp, final, config.purpose)
    if (r is NasResult.Err) {
      // Un file al posto di una cartella della destinazione: non si tocca niente, l'elemento aspetta (gli altri vanno avanti).
      return if (r.error == NasError.Exists) Step.Wait() else stopFor(round, item, r.error)
    }
    return when (val o = (r as NasResult.Ok).value) {
      is PublishOutcome.Published -> {
        val stamp = o.stamp ?: when (val st = stat(item.share, final)) {
          is Stat.Fail -> return stopFor(round, item, st.error)
          Stat.Missing -> return Step.Wait()
          is Stat.Found -> st.stamp
        }
        save(item.copy(state = UploadState.PUBLISHED, finalStamp = stamp))
      }
      // E-N13, D-13: il temporaneo e' occupato (aperto dal PC, o tenuto dal NAS per una nostra connessione morta).
      PublishOutcome.Locked -> ownTempBusy(round, item)
      PublishOutcome.Collision -> collision(round, item, temp, final)
      // La risposta persa (D3, F4-D24): temporaneo assente + finale con dimensione e SHA-256 giusti = pubblicato.
      PublishOutcome.TempMissing -> when (val existing = round.readLane.withPermit { readSha(round, item.share, final) }) {
        // Pubblicato (risposta persa) e poi spostato prima che ce ne accorgessimo, oppure mai pubblicato: prima si cerca la copia (F2).
        Read.Missing -> movedOrRedo(round, item, redo = item.copy(state = back, resumeAt = 0))
        is Read.Fail -> stopFor(round, item, existing.error)
        is Read.Ok -> if (existing.sha == item.sha256 && existing.stamp.size == item.size) {
          save(item.copy(state = UploadState.PUBLISHED, finalStamp = existing.stamp))
        } else {
          movedOrRedo(round, item, redo = item.copy(state = back, resumeAt = 0))
        }
      }
    }
  }

  /** E-B3, E-B16: il nome e' occupato. Si rilegge il file che c'e': identico = collegato; diverso = "nome (n)" nel diario. Mai sostituito. */
  private suspend fun collision(round: Round, item: BackupItem, temp: SharePath, final: SharePath): Step =
    when (val existing = round.readLane.withPermit { readSha(round, item.share, final) }) {
      // Sparito nel frattempo: si riprova la pubblicazione con lo stesso nome.
      Read.Missing -> Step.Next(item)
      is Read.Fail -> stopFor(round, item, existing.error)
      is Read.Ok -> if (existing.sha == item.sha256 && existing.stamp.size == item.size) {
        // Lo stesso file c'era gia' (ripresa, reinstallazione, copia dal PC): il proprio temporaneo si toglie e si collega. D-13: prima i
        // temporanei dei tentativi di prima, cosi' un errore di rete a meta' non lascia l'elemento senza il suo temporaneo ("pubblicato" al giro
        // dopo un file che c'era gia').
        dropEarlierTemps(round, item)?.let { return it }
        dropTemp(round, item, temp) ?: run {
          val at = clock.nasNowMs() ?: return@run Step.Wait()
          if (!attach(VerifiedCopy(item.mediaId, item.versionId, item.share, final, existing.stamp, at))) return@run Step.Wait()
          val current = syncedIdentity(item)
          exit(round, current.copy(state = UploadState.LINKED_EXISTING, finalStamp = existing.stamp))
        }
      } else {
        val attempt = item.nameAttempt + 1
        if (attempt > config.maxNameAttempts) {
          GalleryLog.w(TAG) { "troppi nomi occupati: l'elemento aspetta il prossimo giro" }
          Step.Wait()
        } else {
          // Un altro file con lo stesso nome: "nome (n)" nel diario prima di riprovare.
          save(item.copy(nameAttempt = attempt, finalPath = UploadNames.nameFor(item.planned, attempt)))
        }
      }
    }

  // --- PUBLISHED: timbro del finale, poi il catalogo (il media e' "al sicuro") ------------------------------------------------

  private suspend fun link(round: Round, item: BackupItem, back: UploadState): Step {
    val final = item.finalPath ?: return Step.Wait()
    var stamp = when (val st = stat(item.share, final)) {
      is Stat.Fail -> return stopFor(round, item, st.error)
      // Sparito (dal PC o spostato da un'altra via) fra la pubblicazione e il collegamento: prima si cerca altrove (F2), poi si ricarica.
      Stat.Missing -> return movedOrRedo(round, item, redo = item.copy(state = back, resumeAt = 0))
      is Stat.Found -> st.stamp
    }
    val same = item.tempStamp?.let { stamp.sameAs(it) } == true
    if (!same) {
      // Toccato dopo la rinomina: si rilegge tutto; byte diversi = non sono i nostri, si ricarica con un altro nome (mai toccarlo).
      when (val read = round.readLane.withPermit { readSha(round, item.share, final) }) {
        Read.Missing -> return movedOrRedo(round, item, redo = item.copy(state = back, resumeAt = 0))
        is Read.Fail -> return stopFor(round, item, read.error)
        is Read.Ok -> {
          if (read.sha != item.sha256 || read.stamp.size != item.size) {
            val attempt = item.nameAttempt + 1
            return movedOrRedo(
              round, item,
              redo = item.copy(state = back, resumeAt = 0, nameAttempt = attempt, finalPath = UploadNames.nameFor(item.planned, attempt)),
            )
          }
          stamp = read.stamp
        }
      }
    }
    val at = clock.nasNowMs() ?: return Step.Wait()
    if (!attach(VerifiedCopy(item.mediaId, item.versionId, item.share, final, stamp, at))) return Step.Wait()
    val current = syncedIdentity(item)
    return save(current.copy(state = UploadState.LINKED, finalStamp = stamp))
  }

  /**
   * La copia riletta qui diventa "al sicuro" nel catalogo, **prima** del passo del diario che la cita. Il catalogo vero rifiuta (e annulla
   * il lotto) una copia con una dimensione diversa dalla versione o senza l'hash completo della versione: il motore non ci arriva (la
   * dimensione e' controllata a ogni rilettura, l'hash e' registrato alla lettura del telefono), ma se succedesse l'elemento aspetta il
   * prossimo giro con il diario intatto, senza fermare gli altri e senza nessun "al sicuro".
   */
  private suspend fun attach(copy: VerifiedCopy): Boolean = try {
    catalog.attachVerifiedCopies(listOf(copy))
    true
  } catch (e: IllegalArgumentException) {
    GalleryLog.e(TAG) { "il catalogo ha rifiutato una copia verificata: l'elemento aspetta il prossimo giro" }
    false
  }

  // --- LINKED: record e immagini all'indice (D10), poi DONE -----------------------------------------------------------------

  private suspend fun finishLinked(round: Round, item: BackupItem): Step {
    // D-13: il media e' gia' al sicuro; prima di chiudere l'elemento si tolgono i temporanei dei tentativi di prima (finche' li cita il diario).
    dropEarlierTemps(round, item)?.let { return it }
    if (indexing.enabled) publishIndex(round, item)
    return save(item.copy(state = UploadState.DONE))
  }

  private suspend fun publishIndex(round: Round, item: BackupItem) {
    val final = item.finalPath ?: return
    val stamp = item.finalStamp ?: return
    val sha = item.sha256 ?: return
    val quick = item.quickHash ?: return
    val subject = UploadSubject(item.mediaId, item.versionId, item.size, sha, quick, round.describe(item))
    try {
      val prepared = takePrepared(item) ?: reprepare(round, item, subject)
      indexing.publish(subject, item.share, final, stamp, prepared)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // L'indice non decide niente della sicurezza: un errore qui non ferma il caricamento (la preparazione lo rifara').
      GalleryLog.w(TAG) { "pubblicazione nell'indice non riuscita (${e::class.java.simpleName})" }
    }
  }

  /** Dopo un riavvio le uscite non sono piu' in memoria: si rileggono dal telefono, se la riga e' ancora quella (D10). */
  private suspend fun reprepare(round: Round, item: BackupItem, subject: UploadSubject): PreparedUpload? {
    if (subject.description == null) return null
    val ref = item.phone ?: return null
    val file = (phone.open(ref) as? PhoneOpen.Opened)?.file ?: return null
    return file.use {
      if (file.stamp != item.expected) return@use null
      round.readLane.withPermit {
        withContext(readContext()) {
          val read = try {
            PhoneReading.read(file.bytes, item.size, config.chunkBytes, keepInMemory = memoryAllowed(item, subject.description))
          } catch (_: IOException) {
            null
          }
          if (read == null || !read.endsAtSize || read.sha256 != subject.sha256) null else indexing.prepare(subject, read.memory?.let { InMemoryMediaBytes(it) } ?: file.bytes)
        }
      }
    }
  }

  private fun keepRaw(item: BackupItem, raw: Raw) {
    if (raw.bytes.size.toLong() != item.size) return
    synchronized(rawCache) { rawCache[item.id.value] = raw }
  }

  /** I byte in memoria di [item], solo se sono esattamente quelli del suo hash. */
  private fun rawOf(item: BackupItem): Raw? = synchronized(rawCache) { rawCache[item.id.value] }
    ?.takeIf { it.sha256 == item.sha256 && it.bytes.size.toLong() == item.size }

  private fun dropRaw(item: BackupItem) {
    synchronized(rawCache) { rawCache.remove(item.id.value) }
  }

  private fun keepPrepared(item: BackupItem, prepared: PreparedUpload) {
    synchronized(preparedCache) { preparedCache[item.id.value] = prepared }
  }

  private fun takePrepared(item: BackupItem): PreparedUpload? = synchronized(preparedCache) { preparedCache.remove(item.id.value) }

  // --- Temporanei, attese, errori ----------------------------------------------------------------------------------------------

  /** Il proprio temporaneo, se l'elemento e' in uno stato in cui puo' esistere; null = tolto (o non c'era). */
  private suspend fun dropTempIfAny(round: Round, item: BackupItem): Step? {
    val temp = item.temp ?: return null
    if (item.state !in TEMP_STATES) return null
    return dropTemp(round, item, temp)
  }

  /** D-13: che cosa fa un elemento il cui temporaneo da togliere e' occupato sul NAS. */
  private enum class OnHeld {
    /** Aspetta (attese crescenti, poi il prossimo giro), come per un file aperto dal PC (E-N13): l'elemento e' occupato ([lockedWait]). */
    WAIT,

    /** Il temporaneo serve all'elemento per andare avanti: [ownTempBusy] (attese e, oltre il tetto, un temporaneo nuovo). */
    FORWARD,
  }

  /**
   * Toglie il **proprio** temporaneo del backup; null = tolto o assente. Un nome che non e' un nostro file non si tocca: si aspetta. Occupato:
   * secondo [onHeld].
   */
  private suspend fun dropTemp(round: Round, item: BackupItem, temp: SharePath, onHeld: OnHeld = OnHeld.WAIT): Step? =
    when (val d = ops.deleteOwnTemp(item.share, temp, config.purpose)) {
      is NasResult.Err -> stopFor(round, item, d.error)
      is NasResult.Ok -> when (d.value) {
        DeleteOutcome.Deleted, DeleteOutcome.Missing -> null
        DeleteOutcome.Locked -> when (onHeld) {
          OnHeld.WAIT -> lockedWait(round, item)
          OnHeld.FORWARD -> ownTempBusy(round, item)
        }
        DeleteOutcome.NotAFile, is DeleteOutcome.SizeChanged -> {
          GalleryLog.w(TAG) { "al nome del temporaneo c'e' altro: l'elemento aspetta" }
          Step.Wait()
        }
      }
    }

  /**
   * E-N13, D-13: un file che il NAS tiene occupato (aperto dal PC, o tenuto per conto di una nostra connessione morta). Attese crescenti nello
   * stesso giro, poi il prossimo giro; in ogni caso l'elemento e' **occupato** e il giro non e' "completo" ([RunStop.BUSY]).
   */
  private fun lockedWait(round: Round, item: BackupItem): Step {
    val n = round.lockedWaits(item)
    return if (n >= config.lockedRetries) Step.Wait(busy = true) else Step.Wait(config.lockedFirstWaitMs shl n, busy = true)
  }

  /**
   * **D-13**: il **proprio** temporaneo di [item] e' occupato sul NAS. Di solito e' l'handle di una nostra connessione morta (il processo e'
   * morto, o il Wi-Fi e' caduto, senza che il NAS lo sapesse): il NAS lo tiene finche' non si accorge che dall'altra parte non c'e' piu' nessuno
   * (misure sul WD in docs/decisioni.md). Se l'elemento e' fermo da oltre [UploadConfig.busyRestartAfterMs] riparte su un temporaneo nuovo
   * ([restartOnNewTemp]); altrimenti attese crescenti ([lockedWait]).
   */
  private suspend fun ownTempBusy(round: Round, item: BackupItem): Step = restartOnNewTemp(round, item) ?: lockedWait(round, item)

  /**
   * D-13: si riparte **da capo** su un temporaneo nuovo, il tentativo dopo dello stesso elemento (NasBackupPaths.nextAttempt), scritto nel
   * diario **prima** di ogni effetto (D3), come ogni temporaneo. Il vecchio non si tocca: resta citato dal diario finche' l'elemento e' aperto
   * ([BackupStore.citedTemps]) e lo toglie [dropEarlierTemps] quando il NAS lo lascia. Mai un file che non sia un nostro temporaneo del backup
   * (D2, E-B21). Solo per una copia nuova o un file in arrivo **ancora in caricamento** (`UPLOADING`: il temporaneo non e' completo, e un file del
   * telefono cambiato nel frattempo fa ricominciare comunque, E-B15), al piu' [UploadConfig.maxTempAttempts] volte; null = niente (si aspetta).
   * Mai da un temporaneo completo (`UPLOADED`, `VERIFIED`, `PUBLISHING`): da li' non si scarta piu' niente (L38), si aspetta che il NAS lo lasci.
   */
  private suspend fun restartOnNewTemp(round: Round, item: BackupItem): Step? {
    if (item.kind != UploadKind.NEW_COPY && item.kind != UploadKind.INCOMING) return null
    if (item.state != UploadState.UPLOADING) return null
    val temp = item.temp ?: return null
    val attempt = NasBackupPaths.attemptOf(temp) ?: return null
    if (attempt >= config.maxTempAttempts) return null
    val next = NasBackupPaths.nextAttempt(temp)?.takeIf { NasBackupPaths.isBackupTempOf(it, deviceId) } ?: return null
    val since = store.lastStepAt(item.id) ?: return null
    val now = clock.nasNowMs() ?: return null
    if (now - since < config.busyRestartAfterMs) return null
    GalleryLog.w(TAG) { "temporaneo occupato sul NAS da ${(now - since) / 60_000} min: si riparte da capo su un temporaneo nuovo (tentativo ${attempt + 1})" }
    round.earlierPending(item)
    return save(item.copy(state = UploadState.UPLOADING, temp = next, resumeAt = 0, resumeId = null, tempStamp = null))
  }

  /**
   * D-13: i temporanei dei tentativi **di prima** di [item] (ripartito su un temporaneo nuovo), tolti prima che l'elemento finisca: solo i nostri
   * temporanei del backup (deleteOwnTemp, D2). Finche' l'elemento e' aperto li cita il diario (derivati dal temporaneo di adesso), e la pulizia
   * dei propri file non li tocca (D33). Uno ancora occupato fa aspettare l'elemento **al prossimo giro, senza dire "occupato"**: non serve piu'
   * a niente (l'elemento va avanti sul temporaneo nuovo, il media e' gia' al sicuro o l'elemento sta per finire), il NAS lo tiene per ore, e un
   * giro `BUSY` farebbe dire alla pagina "riprovo tra poco" e riprovare i lavori per niente. Null = tolti.
   */
  private suspend fun dropEarlierTemps(round: Round, item: BackupItem): Step? {
    val temp = item.temp ?: return null
    val earlier = NasBackupPaths.earlierAttempts(temp)
    if (earlier.isEmpty() || round.earlierDone(item)) return null
    for (old in earlier) {
      when (val d = ops.deleteOwnTemp(item.share, old, config.purpose)) {
        is NasResult.Err -> return stopFor(round, item, d.error)
        is NasResult.Ok -> when (d.value) {
          DeleteOutcome.Deleted, DeleteOutcome.Missing -> Unit
          DeleteOutcome.Locked -> {
            GalleryLog.d(TAG) { "temporaneo di un tentativo di prima ancora occupato sul NAS: l'elemento lo riprova al prossimo giro" }
            return Step.Wait()
          }
          // Al nome c'e' altro (una cartella, un file cambiato da qualcuno): non si tocca.
          DeleteOutcome.NotAFile, is DeleteOutcome.SizeChanged -> GalleryLog.w(TAG) { "al nome di un temporaneo di prima c'e' altro: resta" }
        }
      }
    }
    round.earlierCleared(item)
    return null
  }

  /** L'uscita di un elemento (terminale): prima i temporanei dei tentativi di prima (D-13), poi il passo del diario. */
  private suspend fun exit(round: Round, item: BackupItem): Step {
    dropEarlierTemps(round, item)?.let { return it }
    return save(item)
  }

  private fun stopFor(round: Round, item: BackupItem, error: NasError): Step = when {
    error == NasError.FileBusy -> lockedWait(round, item)
    // R5: la share di destinazione di un arrivo che rifiuta la scrittura (sola lettura per questo account) o che non c'e' piu' e' un fatto di quella
    // share: l'arrivo aspetta (e il cancello, che lo sa, lo dira'), il giro dei media del telefono non si ferma per lui.
    item.kind == UploadKind.INCOMING && (error == NasError.PermissionDenied || error is NasError.ShareMissing) -> Step.Wait()
    config.transientRetries > 0 && isTransient(error) -> transientWait(round, error)
    else -> Step.Stop(RunStop.NAS, UploadNames.problemFor(error))
  }

  /**
   * **A1-A3 (audit 1)**: un guasto passeggero della rete (scadenza SMB, connessione caduta, sessione scaduta, servizio che non risponde per un
   * attimo) non ferma subito il giro con "NAS irraggiungibile": l'elemento si riprova **nello stesso giro** dopo un'attesa che cresce (2, 4, 8 s di
   * serie), al piu' [UploadConfig.transientRetries] volte di fila; il conto riparte quando un elemento va avanti. Ogni passo ripetuto e'
   * idempotente (il diario e' scritto prima di ogni effetto, la ripresa riparte dall'ultimo punto). Il conto riparte quando un elemento cambia
   * stato o quando dall'ultimo guasto sono passati i byte di un punto di ripresa. Oltre, il giro si ferma come sempre.
   */
  private fun transientWait(round: Round, error: NasError): Step {
    // Dall'ultimo guasto sono passati almeno i byte di un punto di ripresa: la rete funzionava, il conto riparte.
    val uploaded = round.uploaded.get()
    if (uploaded - round.uploadedAtLastFailure >= config.checkpointBytes) round.transientFailures.set(0)
    round.uploadedAtLastFailure = uploaded
    val n = round.transientFailures.incrementAndGet()
    if (n > config.transientRetries) return Step.Stop(RunStop.NAS, UploadNames.problemFor(error))
    val wait = config.transientFirstWaitMs shl (n - 1)
    GalleryLog.d(TAG) { "guasto passeggero della rete ($n di ${config.transientRetries}): si riprova fra ${wait / 1_000} s" }
    return Step.Wait(retryAfterMs = wait)
  }

  private fun isTransient(error: NasError): Boolean =
    error == NasError.Timeout || error == NasError.Stalled || error == NasError.SessionExpired || error == NasError.ServiceDown

  private sealed interface Read {
    class Ok(val sha: Sha256, val stamp: NasStamp) : Read

    data object Missing : Read

    class Fail(val error: NasError) : Read
  }

  /** Rilettura completa dal NAS (D4: `readAll` a 4 flussi, mai una cache): SHA-256 e timbro dell'apertura; il traffico si conta. */
  private suspend fun readSha(round: Round, share: String, path: SharePath): Read {
    val file = when (val opened = reader.open(share, path, config.purpose)) {
      is NasResult.Err -> return if (opened.error == NasError.NotFound) Read.Missing else Read.Fail(opened.error)
      is NasResult.Ok -> opened.value
    }
    return file.use { f ->
      var bytes = 0L
      val r = reader.readAll(f, { _, n -> bytes += n }, null)
      round.reread.addAndGet(bytes)
      round.traffic(bytes)
      when (r) {
        is NasResult.Ok -> Read.Ok(r.value, f.stamp)
        is NasResult.Err -> if (r.error == NasError.NotFound) Read.Missing else Read.Fail(r.error)
      }
    }
  }

  private sealed interface Stat {
    class Found(val stamp: NasStamp) : Stat

    data object Missing : Stat

    class Fail(val error: NasError) : Stat
  }

  private suspend fun stat(share: String, path: SharePath): Stat = when (val r = reader.stat(share, path, config.purpose)) {
    is NasResult.Err -> if (r.error == NasError.NotFound) Stat.Missing else Stat.Fail(r.error)
    is NasResult.Ok -> r.value?.takeIf { !it.isDirectory }?.let { Stat.Found(NasStamp(it.size, it.modifiedAt, it.fileId)) } ?: Stat.Missing
  }

  // --- Il giro ----------------------------------------------------------------------------------------------------------------

  /** Lo stato di un giro: conteggi, corsie, attese, la ragione dell'arresto. Vive quanto il giro (nessun dato dopo la morte). */
  private inner class Round(
    val kind: BackupKind?,
    val trigger: BackupTrigger,
    private val control: UploadControl,
    val deadline: Long,
  ) {
    val done = AtomicInteger()
    val linked = AtomicInteger()
    val gone = AtomicInteger()
    val failed = AtomicInteger()
    val uploaded = AtomicLong()
    val reread = AtomicLong()
    val halt = AtomicReference<Halt?>(null)

    /** D11: un file in caricamento, uno in lettura, preparazione o verifica. */
    val uploadLane = Semaphore(1)
    val readLane = Semaphore(1)

    private val controlLock = Mutex()
    private val lock = Any()
    private val locked = HashMap<Long, Int>()
    private val readFailures = HashMap<Long, Int>()
    private val descriptions = HashMap<Pair<MediaId, VersionId>, UploadDescription?>()

    /** I lavoratori che stanno portando avanti un elemento adesso (non quelli fermi su un'attesa della coda). */
    val active = AtomicInteger()

    /** D-13: il `BUDGET` del giro l'hanno deciso le regole della tappa (non il tempo del giro): resta `BUDGET` anche con solo file occupati. */
    @Volatile
    var stoppedByRules = false

    /** D-13: gli elementi che aspettano un file occupato sul NAS (l'ultimo esito del loro passo). */
    private val busyItems = HashSet<Long>()

    /** D-13: i temporanei dei tentativi di prima gia' tolti (o lasciati) in questo giro, per elemento. */
    private val earlierGone = HashSet<Long>()

    /** A1-A3: i guasti passeggeri della rete di fila (riparte da zero quando un elemento cambia stato o passano i byte di un punto di ripresa). */
    val transientFailures = AtomicInteger()

    /** A1-A3: i byte caricati nel giro all'ultimo guasto passeggero. */
    @Volatile var uploadedAtLastFailure: Long = 0L

    /** C3: gli elementi gia' messi in una coda di questo giro (chi aspetta il giro dopo non torna nello stesso giro). */
    private val seen = HashSet<Long>()

    /** C3: l'ultimo id letto dal diario in questo giro (le pagine dopo partono da qui). */
    @Volatile var cursor: Long = 0L

    /** C3: le code del giro (una per pagina del diario), per i conti di fine giro. */
    private val allQueues = ArrayList<WorkQueue>()

    /** C3: vero la prima volta che [item] entra in una coda di questo giro. */
    fun firstTime(item: BackupItem): Boolean = synchronized(lock) { seen.add(item.id.value) }

    fun add(queue: WorkQueue) = synchronized(lock) { allQueues += queue }

    fun queues(): List<WorkQueue> = synchronized(lock) { allQueues.toList() }

    /** Quanti elementi e byte hanno le code del giro (l'avanzamento di un giro con piu' pagine). */
    fun totals(): Pair<Int, Long> = synchronized(lock) { allQueues.sumOf { it.total } to allQueues.sumOf { it.totalBytes } }

    /** L'elemento e' del tipo di media [kind] (dalla descrizione del catalogo; senza descrizione vale per ogni tipo, come prima). */
    suspend fun isOfKind(item: BackupItem, kind: BackupKind): Boolean = describe(item)?.let { BackupKind.of(it.kind) == kind } ?: true

    fun earlierDone(item: BackupItem): Boolean = synchronized(lock) { item.id.value in earlierGone }

    fun earlierCleared(item: BackupItem) = synchronized(lock) { earlierGone += item.id.value }

    fun earlierPending(item: BackupItem) = synchronized(lock) { earlierGone -= item.id.value }

    fun markBusy(item: BackupItem) = synchronized(lock) { busyItems += item.id.value }

    fun notBusy(item: BackupItem) = synchronized(lock) { busyItems -= item.id.value }

    fun isBusy(id: Long): Boolean = synchronized(lock) { id in busyItems }

    fun busyCount(): Int = synchronized(lock) { busyItems.size }

    fun stopWith(stop: RunStop, problem: BackupProblemCode?) {
      halt.compareAndSet(null, Halt(stop, problem))
    }

    /** Il cancello si e' chiuso: la ragione di [gateState] ferma il giro ([haltFor]). */
    fun stopForGate(gateState: BackupGateState) {
      val h = haltFor(gateState)
      stopWith(h.stop, h.problem)
    }

    /** Si puo' continuare? "Ferma", tempo del giro e regole della tappa; la prima ragione vince. */
    suspend fun mayContinue(): Boolean {
      if (halt.get() != null) return false
      stopRequested?.let {
        stopWith(RunStop.STOPPED, null)
        return false
      }
      if (clock.monotonicMs() >= deadline) {
        stopWith(RunStop.BUDGET, null)
        return false
      }
      if (!controlLock.withLock { control.proceed() }) {
        if (halt.get() == null) stoppedByRules = true
        stopWith(RunStop.BUDGET, null)
        return false
      }
      return true
    }

    suspend fun traffic(bytes: Long) {
      if (bytes > 0) controlLock.withLock { control.traffic(bytes) }
    }

    fun count(state: UploadState) {
      when (state) {
        UploadState.DONE -> done.incrementAndGet()
        UploadState.LINKED_EXISTING -> linked.incrementAndGet()
        UploadState.GONE -> gone.incrementAndGet()
        UploadState.FAILED -> failed.incrementAndGet()
        else -> Unit
      }
    }

    fun lockedWaits(item: BackupItem): Int = synchronized(lock) {
      val n = locked[item.id.value] ?: 0
      locked[item.id.value] = n + 1
      n
    }

    fun readFailed(item: BackupItem): Int = synchronized(lock) {
      val n = (readFailures[item.id.value] ?: 0) + 1
      readFailures[item.id.value] = n
      n
    }

    suspend fun describe(item: BackupItem): UploadDescription? {
      val key = item.mediaId to item.versionId
      synchronized(lock) { if (key in descriptions) return descriptions[key] }
      val found = facts.describe(item.mediaId, item.versionId)
      synchronized(lock) { descriptions[key] = found }
      return found
    }

    /** La coda del giro, per l'avanzamento durante un file lungo ([publishProgress]). */
    @Volatile var queue: WorkQueue? = null

    /**
     * D-11 (prove sul campo): l'avanzamento anche **durante** un file lungo. Prima lo stato si ripubblicava solo a fine elemento: per i dieci
     * minuti del caricamento di un video da 2,5 GB la pagina restava ferma sui byte delle foto ("109 kB di 111 kB").
     */
    fun publishProgress() {
      queue?.let(::publishRunning)
    }

    /** D-13: il giro aspetta soltanto un file che il NAS tiene occupato: "Il NAS tiene ancora occupato un file: riprovo tra poco". */
    fun publishBusy(queue: WorkQueue) {
      if (halt.get() != null) return
      state.value = BackupStatus.Waiting(queue.waiting() + 1, 0, WaitReason.NAS_BUSY)
    }

    fun publishRunning(@Suppress("UNUSED_PARAMETER") queue: WorkQueue) {
      if (halt.get() != null) return
      // C3: un giro puo' avere piu' code (una pagina del diario dopo l'altra): il totale e' quello di tutte.
      val (items, bytes) = totals()
      state.value = BackupStatus.Running(
        kind = kind ?: BackupKind.PHOTOS,
        done = done.get() + linked.get(),
        total = items,
        bytesDone = uploaded.get(),
        bytesTotal = bytes,
        etaMillis = null,
        trigger = trigger,
      )
    }
  }

  /** Gli elementi del giro: pronti, rimandati di poco (E-N13) o al prossimo giro. */
  private inner class WorkQueue(private val round: Round, items: List<BackupItem>) {
    private val mutex = Mutex()
    private val ready = ArrayDeque(items)
    private val later = ArrayList<Pair<BackupItem, Long>>()
    private val parked = AtomicInteger()

    /** D-13: quanti degli elementi fermi al prossimo giro aspettano qualcos'altro che un file occupato (altro lavoro da fare). */
    private val parkedOther = AtomicInteger()
    val total: Int = items.size
    val totalBytes: Long = items.sumOf { it.size }

    /** Il prossimo elemento; se restano solo attese brevi, si aspetta la prima (se c'e' tempo nel giro). Null = finito. */
    suspend fun take(): BackupItem? {
      while (true) {
        val next = mutex.withLock {
          ready.removeFirstOrNull()?.let { return it }
          val first = later.minByOrNull { it.second } ?: return null
          later.remove(first)
          first
        }
        val wait = (next.second - clock.monotonicMs()).coerceAtLeast(0)
        val busy = round.isBusy(next.first.id.value)
        if (clock.monotonicMs() + wait >= round.deadline) {
          parked.incrementAndGet()
          if (!busy) parkedOther.incrementAndGet()
          continue
        }
        if (wait > 0) {
          // D-13: nessuno lavora e si aspetta un file che il NAS tiene occupato: lo stato lo dice, non "Backup in corso" (la Libreria diceva
          // "in corso: 0 di 3" con i video fermi). Torna "in corso" appena un elemento va avanti.
          if (busy && round.active.get() == 0) round.publishBusy(this)
          sleep(wait)
        }
        return next.first
      }
    }

    suspend fun defer(item: BackupItem, retryAfterMs: Long?, busy: Boolean = false) {
      if (retryAfterMs == null) {
        parked.incrementAndGet()
        if (!busy) parkedOther.incrementAndGet()
      } else {
        mutex.withLock { later += item to (clock.monotonicMs() + retryAfterMs) }
      }
    }

    fun park() {
      parked.incrementAndGet()
      parkedOther.incrementAndGet()
    }

    /** Gli elementi che aspettano il prossimo giro (o che il giro fermato non ha toccato). */
    fun waiting(): Int = parked.get() + ready.size + later.size

    /** D-13: nel giro fermato dal tempo resta solo da aspettare file occupati (nessun elemento pronto o fermo per altro). */
    fun onlyBusyLeft(): Boolean = ready.isEmpty() && parkedOther.get() == 0 && later.all { round.isBusy(it.first.id.value) }
  }

  companion object {
    private const val TAG = "BackupUpload"

    /** D-11: ogni quanti byte caricati di un file lo stato del giro si ripubblica (circa un secondo di caricamento sul Wi-Fi di casa). */
    private const val PROGRESS_BYTES = 8L shl 20

    /** C3: le copie nuove (il tetto del piano conta solo loro). */
    private val NEW_COPIES: Set<UploadKind> = setOf(UploadKind.NEW_COPY)

    /** Uscite della preparazione tenute in memoria al massimo (D10). */
    private const val MAX_PREPARED = 8
    private const val MAX_PREPARED_BYTES = 64L shl 20

    /** File letti tenuti in memoria al piu' (uno in caricamento, uno appena letto: D11). */
    private const val MAX_RAW = 2

    /** Gli stati in cui il proprio temporaneo puo' esistere (si toglie prima di un'uscita). */
    private val TEMP_STATES = setOf(
      UploadState.UPLOADING, UploadState.UPLOADED, UploadState.VERIFIED, UploadState.PUBLISHING, UploadState.COPYING, UploadState.COPIED,
    )
  }
}

/** Il thread a priorita' minima della lettura con l'app in primo piano (§4.4, riga P2): uno solo, creato al primo uso. */
internal object LowPriority {
  val dispatcher: CoroutineDispatcher by lazy {
    Executors.newSingleThreadExecutor { task ->
      Thread(task, "mcg-backup-lettura").apply {
        isDaemon = true
        priority = Thread.MIN_PRIORITY
      }
    }.asCoroutineDispatcher()
  }
}
