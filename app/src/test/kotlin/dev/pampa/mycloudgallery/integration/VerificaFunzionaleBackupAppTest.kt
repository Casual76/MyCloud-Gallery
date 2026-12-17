package dev.pampa.mycloudgallery.integration

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.backup.BackupActionsHost
import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.core.backup.contract.BackupAction
import dev.pampa.mycloudgallery.core.backup.contract.BackupGateState
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.network.link.NetworkObservation
import dev.pampa.mycloudgallery.core.rules.ConfirmationKind
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.TrafficEstimate
import dev.pampa.mycloudgallery.feature.backup.contract.BackupScreen
import dev.pampa.mycloudgallery.feature.nas.contract.NasScreen
import dev.pampa.mycloudgallery.work.BackupJobEnd
import dev.pampa.mycloudgallery.work.BackupJobs
import dev.pampa.mycloudgallery.work.BackupWorkScheduling
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Le correzioni della verifica funzionale del **backup 5A** (`docs/review/funzionale-fasi-1-5a.md`, sezione 2.5) sul grafo vero: `GalleryGraph`
 * con NAS e backup sopra il NAS finto, le azioni della pagina e il lavoro dell'utente come li monta l'app. Ogni test prova una voce BK; quelli
 * che si possono provare senza il grafo stanno accanto (`RunProgressTest`, `SummaryCacheTest`, `BackupSchedulingTest`, `BackupPermissionStepTest`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class VerificaFunzionaleBackupAppTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val time = TestTime()
  private val devices = mutableListOf<TestDevice>()
  private val rigs = mutableListOf<BackupRig>()

  @Before
  fun setUp() {
    WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
  }

  @After
  fun tearDown() {
    rigs.forEach { runBlocking { it.gallery.shutdown() } }
    devices.forEach { it.close() }
  }

  /** I lavori avviati dall'utente registrati (JobScheduler non c'e'); [accept] = l'esito che Android darebbe (BS2-2). */
  private class RecordingJobs(private val accept: Boolean = true) : BackupJobs {
    val started = AtomicInteger()
    val background = AtomicInteger()

    override fun quickWork() { background.incrementAndGet() }

    override fun versionWork(kind: BackupKind) { background.incrementAndGet() }

    override fun userInitiated(trigger: BackupTrigger, confirmed: Boolean): Boolean {
      started.incrementAndGet()
      return accept
    }

    override fun cancelAll() = Unit
  }

  /** Un telefono con [photos] foto (la prima e' la piu' recente), il backup aperto e la cartella scelta. */
  private suspend fun openRig(
    photos: Int = 1,
    jobs: BackupJobs = BackupJobs.NONE,
    monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
    chooseFolder: Boolean = true,
    hoursAgo: (Int) -> Long = { 3 + it.toLong() },
    /** Altre righe del telefono, prima della prima lettura. */
    extra: (BackupRig) -> Unit = {},
  ): BackupRig {
    val backend = TestNas.backend(time)
    val phone = TestDevice(app, File(temp.root, "telefono-${devices.size}"), TestPlatform(time, backend)).also { devices += it }
    phone.graph.start()
    phone.graph.foundFamily()
    val rig = BackupRig(app, phone, TestNas.ADMIN_USER, jobs = jobs, monotonicMs = monotonicMs).also { rigs += it }
    repeat(photos) { i ->
      BackupRig.photo(rig.store, id = i + 1L, bytes = BackupRig.jpeg(tone = 20 + i * 11), takenAt = time.now() - hoursAgo(i) * HOUR)
    }
    extra(rig)
    rig.open()
    if (chooseFolder) rig.chooseFolder("Pixel di prova")
    return rig
  }

  /** Aspetta, sul flusso dello stato, quello che soddisfa [predicate] (l'evento, non un tempo: vedi [Attese]). */
  private suspend fun BackupGraph.await(predicate: (BackupStatus) -> Boolean): BackupStatus = withTimeout(Attese.TETTO) { status.first(predicate) }

  @Test
  fun selectingAnExistingAlbumRequestsBackupWithoutAnotherMediaStoreScan() = runBlocking {
    val jobs = RecordingJobs()
    val rig = openRig(photos = 1, jobs = jobs)
    rig.backup.settings.setSources(dev.pampa.mycloudgallery.core.backup.contract.BackupSources.NONE)
    rig.backup.await { it is BackupStatus.NotConfigured && dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep.SOURCES in it.missing }
    val before = jobs.background.get()
    val album = dev.pampa.mycloudgallery.core.backup.contract.BackupSource.Folder(BackupRig.PRIMARY, "DCIM/Camera/")
    rig.backup.settings.setSources(dev.pampa.mycloudgallery.core.backup.contract.BackupSources(setOf(album)))
    until("scegliere l'album chiede il lavoro senza cambiare i media") { jobs.background.get() > before }
    assertThat(jobs.started.get()).isEqualTo(0)
  }

  /** Cio' che la Fase 5B riceve dall'app, per un `BackupGraph` costruito dal test accanto a quello di [rig]. */
  private fun isolatedFiveBInputs(rig: BackupRig) = dev.pampa.mycloudgallery.backup.FiveBInputs(
    intents = dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents(),
    rewriter = { dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaRewriter(rig.store) },
    fileCheck = {
      dev.pampa.mycloudgallery.core.metadata.write.WrittenFileCheck { _, _, _ ->
        dev.pampa.mycloudgallery.core.metadata.write.WrittenCheck.VALID
      }
    },
    bootCounter = dev.pampa.mycloudgallery.core.backup.free.BootCounter { 1L },
    rowFolders = null,
  )

  /**
   * Il primo calcolo dello stato parte da un altro thread appena il `BackupGraph` nasce, e la galleria che lo crea ha ancora campi da inizializzare: deve
   * aspettare che abbia finito. Prima leggeva un campo vuoto, falliva in silenzio e lo stato restava quello iniziale finche' non arrivava un altro evento.
   */
  @Test
  fun ilPrimoCalcoloDelloStatoAspettaCheLaGalleriaSiaCostruita() = runBlocking<Unit> {
    val rig = openRig(photos = 1)
    val core = rig.gallery.core()
    val built = CompletableDeferred<Unit>()
    val early = AtomicInteger()
    val reads = AtomicInteger()
    fun read() {
      if (!built.isCompleted) early.incrementAndGet()
      reads.incrementAndGet()
    }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    val fiveBInputs = isolatedFiveBInputs(rig)
    val graph = BackupGraph(
      context = rig.device.context,
      scope = scope,
      database = rig.gallery.database,
      nas = rig.nas,
      nasInputs = rig.device.graph.nasInputs,
      inputs = dev.pampa.mycloudgallery.backup.BackupInputs(
        settingsStorage = rig.device.graph.backupSettingsStorage,
        ruleSettings = rig.device.graph.ruleSettings,
        shareProbe = rig.device.graph.shareProbe,
        deviceName = { "Pixel di prova" },
        fence = null,
        jobs = RecordingJobs(),
        fiveB = fiveBInputs,
      ),
      catalogProvider = { read(); core.catalog },
      phoneProvider = { read(); core.phone },
      similar = checkNotNull(rig.gallery.similarCopies),
      familyReady = { true },
      monotonicMs = { System.nanoTime() / 1_000_000 },
      fiveBInputs = fiveBInputs,
      assembled = { built.await() },
    )
    try {
      graph.settings.awaitLoaded()
      graph.kick()
      delay(300) // Un'assenza: il calcolo era chiesto gia' dal costruttore, e senza l'attesa qui ha gia' letto.
      assertThat(early.get()).isEqualTo(0)

      built.complete(Unit)

      until("il calcolo tenuto fermo parte da solo, senza un altro evento") { reads.get() > 0 }
    } finally {
      graph.stop()
      scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
  }

  /**
   * Prova isolata da `GalleryGraph` (nessun evento `SyncStatus.Idle` iniziale a mascherare il risultato):
   * 1. Controllo negativo: un `BackupGraph` avviato a freddo con sorgenti gia' salvate sul magazzino NON chiede lavori di backup (`revision == 0`, CA-1).
   * 2. Corsa di avvio a freddo: se `setSources()` arriva PRIMA che il magazzino abbia emesso il valore iniziale e PRIMA di `start()`, la
   *    revisione > 0 di `sourcesSelection` imposta `afterReadPending` (barriera Dekker con `partsFlow`) e `start()` chiede il lavoro senza alcuna
   *    lettura del MediaStore.
   */
  @Test
  fun firstSourceSelectionDuringColdStartIsNeverDropped() = runBlocking {
    val rig = openRig(photos = 1)
    val core = rig.gallery.core()
    val album = dev.pampa.mycloudgallery.core.backup.contract.BackupSource.Folder(BackupRig.PRIMARY, "DCIM/Camera/")
    val fiveBInputs = isolatedFiveBInputs(rig)
    class DelayedStorage(
      initial: dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings,
      private val gate: CompletableDeferred<Unit>,
    ) : dev.pampa.mycloudgallery.core.backup.settings.BackupSettingsStorage {
      private val state = kotlinx.coroutines.flow.MutableStateFlow(initial)
      override val data: kotlinx.coroutines.flow.Flow<dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings> =
        kotlinx.coroutines.flow.flow {
          gate.await()
          state.collect { emit(it) }
        }
      override suspend fun update(
        transform: (dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings) -> dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings,
      ): dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings {
        while (true) {
          val before = state.value
          val after = transform(before)
          if (state.compareAndSet(before, after)) return after
        }
      }
    }
    fun isolatedGraph(
      storage: dev.pampa.mycloudgallery.core.backup.settings.BackupSettingsStorage,
      jobs: BackupJobs,
      scope: kotlinx.coroutines.CoroutineScope,
    ): BackupGraph = BackupGraph(
      context = rig.device.context,
      scope = scope,
      database = rig.gallery.database,
      nas = rig.nas,
      nasInputs = rig.device.graph.nasInputs,
      inputs = dev.pampa.mycloudgallery.backup.BackupInputs(
        settingsStorage = storage,
        ruleSettings = rig.device.graph.ruleSettings,
        shareProbe = rig.device.graph.shareProbe,
        deviceName = { "Pixel di prova" },
        fence = null,
        jobs = jobs,
        fiveB = fiveBInputs,
      ),
      catalogProvider = { core.catalog },
      phoneProvider = { core.phone },
      similar = checkNotNull(rig.gallery.similarCopies),
      familyReady = { true },
      monotonicMs = { System.nanoTime() / 1_000_000 },
      fiveBInputs = fiveBInputs,
    )

    // 1. Controllo negativo: caricamento a freddo con sorgenti gia' su disco (revision == 0) -> 0 lavori chiesti.
    val coldScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    val coldJobs = RecordingJobs()
    val coldGate = CompletableDeferred<Unit>()
    val coldStorage = DelayedStorage(
      dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings(sourceIds = setOf(album.id), deviceFolder = "Pixel di prova"),
      coldGate,
    )
    val coldGraph = isolatedGraph(coldStorage, coldJobs, coldScope)
    try {
      coldGate.complete(Unit)
      coldGraph.settings.awaitLoaded()
      check(coldGraph.start()) { "il grafo di controllo non parte" }
      delay(200)
      assertThat(coldJobs.background.get()).isEqualTo(0)
    } finally {
      coldGraph.stop()
      coldScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    // 2. Corsa di avvio a freddo: setSources() prima della prima emissione del magazzino e prima di start() -> lavoro chiesto.
    val raceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    val raceJobs = RecordingJobs()
    val raceGate = CompletableDeferred<Unit>()
    val raceStorage = DelayedStorage(
      dev.pampa.mycloudgallery.core.backup.settings.StoredBackupSettings(sourceIds = emptySet(), deviceFolder = "Pixel di prova"),
      raceGate,
    )
    val raceGraph = isolatedGraph(raceStorage, raceJobs, raceScope)
    try {
      raceGraph.settings.setSources(dev.pampa.mycloudgallery.core.backup.contract.BackupSources(setOf(album)))
      raceGate.complete(Unit)
      check(raceGraph.start()) { "il grafo in corsa non parte" }
      until("la prima scelta di una sorgente prima di start() chiede il lavoro senza letture del telefono") { raceJobs.background.get() > 0 }
      assertThat(raceJobs.started.get()).isEqualTo(0)
    } finally {
      raceGraph.stop()
      raceScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
  }

  /**
   * Aspetta che il problema ricordato (l'ultimo che ha fermato un giro) sia stato tolto **dal ricalcolo dello stato**: serve quando lo stato di prima
   * non era un problema e quindi nessun evento del flusso dice che il ricalcolo e' passato. Rilegge il file ogni 50 ms e **rilancia il ricalcolo a
   * ogni giro**, e questo non e' un vezzo: su Windows `File.delete()` fallisce in silenzio se in quel momento il test stesso ha il file aperto per
   * leggerlo (vedi [Attese]); il ricalcolo successivo ci riprova, e l'attesa converge. Per un'azione che cancella **una volta sola** (un tocco su
   * "Riprova", un ritorno alla pagina) questo ciclo non va bene, perche' nessuno ci riprova: li si aspetta dal flusso dello stato.
   */
  private suspend fun BackupGraph.awaitNoRememberedProblem() {
    withTimeout(Attese.TETTO) {
      while (memory.lastProblem() != null) {
        kick()
        delay(50)
      }
    }
  }

  /**
   * Ricorda [code] come ultimo problema di un giro, **e controlla che sia stato scritto**: la memoria scrive su un file temporaneo e lo rinomina, e su
   * Windows la rinomina fallisce, in silenzio, se un ricalcolo dello stato sta leggendo proprio quel file (vedi [Attese]). Il problema ricordato e'
   * la premessa dei test, non quello che provano: se la scrittura e' caduta si rifa'.
   */
  private suspend fun BackupGraph.remember(code: BackupProblemCode) {
    withTimeout(Attese.TETTO) {
      while (true) {
        memory.setProblem(code)
        if (memory.lastProblem() == code) break
        delay(Attese.SONDA_MS)
      }
    }
  }

  private val share = TestNas.ADMIN_USER

  // --- BK-3, BK-13: un permesso concesso toglie il problema dalla pagina --------------------------------------------------------------

  /**
   * L'utente ritira l'accesso ai media: il giro si ferma e la pagina dice "accesso alle foto ritirato" (`MEDIA_PERMISSION`). Lo concede di nuovo
   * dal dialogo di sistema: il problema era **ricordato** (`lastProblem`) e restava sulla pagina fino a un giro riuscito, cioe' fino alla
   * notte, con "Consenti" che non faceva piu' niente (il permesso c'e' gia'). Adesso il problema si confronta col mondo di adesso.
   */
  @Test
  fun bk3_unPermessoConcessoTogliIlProblemaDallaPagina() = runBlocking<Unit> {
    val rig = openRig(photos = 2)
    val backup = rig.backup
    rig.access.set(PhoneAccess(MediaAccess.NONE, mediaLocation = false, volumes = setOf(BackupRig.PRIMARY)))
    val stopped = checkNotNull(rig.round()) { "il giro non e' partito" }
    assertThat(stopped.last?.stoppedBy).isEqualTo(RunStop.PHONE)
    assertThat(backup.memory.lastProblem()).isEqualTo(BackupProblemCode.MEDIA_PERMISSION)

    rig.access.set(PhoneAccess(MediaAccess.FULL, mediaLocation = true, volumes = setOf(BackupRig.PRIMARY)))

    // Il problema ricordato non vale piu' e si toglie (prima restava fino a un giro riuscito); poi lo stato non e' piu' un problema.
    backup.awaitNoRememberedProblem()
    val status = backup.await { it !is BackupStatus.Problem && it !is BackupStatus.NotConfigured }
    assertWithMessage("stato: $status").that(status).isNotInstanceOf(BackupStatus.Problem::class.java)
    // E il backup riprende davvero: le due foto arrivano al sicuro.
    val done = checkNotNull(rig.round())
    assertThat(done.last?.done).isEqualTo(2)
  }

  @Test
  fun bk3_laPosizioneDeiMediaConcessaTogliIlProblemaEUnAccessoParzialeRestaFinoAlTuttoConsentito() = runBlocking<Unit> {
    val rig = openRig()
    val backup = rig.backup
    backup.remember(BackupProblemCode.MEDIA_LOCATION)
    backup.kick()
    // L'accesso adesso c'e' per intero (posizione compresa): il problema ricordato non vale piu'.
    backup.awaitNoRememberedProblem()
    backup.await { it !is BackupStatus.Problem }

    // Un accesso parziale e' vero finche' e' parziale: il problema resta, e passa solo con "tutto".
    rig.access.set(PhoneAccess(MediaAccess.PARTIAL, mediaLocation = true, volumes = setOf(BackupRig.PRIMARY)))
    backup.remember(BackupProblemCode.PARTIAL_ACCESS)
    backup.kick()
    backup.await { it == BackupStatus.Problem(BackupProblemCode.PARTIAL_ACCESS, 0) }
    rig.access.set(PhoneAccess(MediaAccess.FULL, mediaLocation = true, volumes = setOf(BackupRig.PRIMARY)))
    backup.awaitNoRememberedProblem()
    backup.await { it !is BackupStatus.Problem }
  }

  /**
   * Un problema che l'app non puo' verificare da sola (la password del NAS): l'utente esce dalla pagina per sistemarlo e, tornando, il problema
   * ricordato si toglie e il giro si rifa'. Senza un'uscita non si toglie niente (aprire la pagina non cancella i problemi).
   */
  @Test
  fun bk3_alRitornoDaUnAzioneIlProblemaSiTogliEIlGiroSiRifa() = runBlocking<Unit> {
    val rig = openRig(photos = 1)
    val backup = rig.backup
    val actions = rig.actions()
    val host = RecordingHost()
    actions.host = host
    backup.remember(BackupProblemCode.AUTH)
    backup.kick()
    backup.await { it == BackupStatus.Problem(BackupProblemCode.AUTH, 0) }

    // La pagina si riapre senza che sia successo niente: il problema e' ancora vero.
    actions.onPageResumed()
    assertThat(backup.memory.lastProblem()).isEqualTo(BackupProblemCode.AUTH)

    // L'utente tocca "Inserisci la password", la cambia e torna. Il ritorno cancella il file una volta sola, nessuno ci riprova: il test non lo
    // legge in ciclo (terrebbe il file aperto proprio mentre si cancella) e aspetta lo stato, che cambia quando il ricalcolo non trova piu' il problema.
    actions.perform(BackupAction.ENTER_PASSWORD)
    assertThat(host.opened).containsExactly("password")
    actions.onPageResumed()
    backup.await { it !is BackupStatus.Problem }
    assertThat(backup.memory.lastProblem()).isNull()
    // Un secondo ritorno non toglie piu' niente: il tocco e' stato consumato.
    backup.remember(BackupProblemCode.NAS_FULL)
    actions.onPageResumed()
    delay(300)
    assertThat(backup.memory.lastProblem()).isEqualTo(BackupProblemCode.NAS_FULL)
  }

  @Test
  fun bk3_riprovaTogliIlProblemaDiUnGiroChiTrovaUnNasPienoOUnaQuota() = runBlocking<Unit> {
    for (code in listOf(BackupProblemCode.NAS_FULL, BackupProblemCode.QUOTA, BackupProblemCode.AUTH, BackupProblemCode.READ_ONLY_AREA)) {
      assertWithMessage("$code offre Riprova").that(code.actions).contains(BackupAction.RETRY)
    }
    val rig = openRig(photos = 1)
    val backup = rig.backup
    backup.remember(BackupProblemCode.QUOTA)
    backup.kick()
    backup.await { it == BackupStatus.Problem(BackupProblemCode.QUOTA, 0) }

    rig.actions().perform(BackupAction.RETRY)

    // "Riprova" cancella il file una volta sola (vedi sopra): si aspetta lo stato, non si legge il file in ciclo.
    backup.await { it !is BackupStatus.Problem }
    assertThat(backup.memory.lastProblem()).isNull()
  }

  // --- BK-7: un'area in sola lettura si rimette alla prova -------------------------------------------------------------------------

  /**
   * Il NAS aveva rifiutato una scrittura (area "in sola lettura"); l'admin ha corretto i permessi. Il giro rimette alla prova la share
   * **prima** di guardare il cancello: prima la prova veniva dopo, e il cancello chiuso dalla sola lettura la saltava, quindi il backup restava
   * fermo fino alle verifiche giornaliere.
   */
  @Test
  fun bk7_unAreaInSolaLetturaSiRimetteAllaProvaEIlGiroCarica() = runBlocking<Unit> {
    val rig = openRig(photos = 2)
    val backup = rig.backup
    backup.noteReadOnly(share)
    assertThat(backup.gate.stateOf(share)).isEqualTo(BackupGateState.READ_ONLY_AREA)

    val outcome = checkNotNull(rig.round()) { "il giro non e' partito" }

    assertWithMessage("giro: ${outcome.last}").that(outcome.last?.done).isEqualTo(2)
    assertThat(backup.gate.stateOf(share)).isEqualTo(BackupGateState.OPEN)
  }

  // --- BK-4: la pausa si toglie solo quando il lavoro parte ------------------------------------------------------------------------

  /**
   * "Ferma", poi "Riprendi" sui dati mobili: il foglio chiede la conferma con la stima. Se l'utente tocca "Annulla" il backup deve restare **in
   * pausa**, come la pagina dice. Prima la pausa si toglieva al tocco su "Riprendi", prima della decisione, e il backup ripartiva al primo
   * Wi-Fi mentre la pagina diceva ancora "In pausa". La pausa finisce solo quando il lavoro parte davvero.
   */
  @Test
  fun bk4_annullareLaConfermaDeiDatiMobiliLasciaIlBackupInPausa() = runBlocking<Unit> {
    val jobs = RecordingJobs()
    val rig = openRig(photos = 1, jobs = jobs)
    val backup = rig.backup
    val mobile = RuleDecision.NeedsConfirmation(setOf(ConfirmationKind.MOBILE_DATA), TrafficEstimate(bytes = 1_000_000, monthlyUsedBytes = 0, monthlyCapBytes = null))
    val actions = rig.actions { _, confirmed -> if (confirmed) RuleDecision.Run(network = NetworkClass.MOBILE) else mobile }

    backup.requestStop(StopBy.USER)
    backup.await { it == BackupStatus.Stopped(StopBy.USER) }
    assertThat(backup.isPaused()).isTrue()

    // "Riprendi" sui dati mobili: il foglio chiede la conferma. "Annulla".
    actions.backupNow()
    withTimeout(Attese.TETTO) { actions.prompt.first { it != null } }
    actions.dismissPrompt()
    delay(300)
    assertWithMessage("la pausa resta").that(backup.isPaused()).isTrue()
    assertThat(backup.status.value).isEqualTo(BackupStatus.Stopped(StopBy.USER))
    assertThat(jobs.started.get()).isEqualTo(0)

    // Lo stesso tocco, questa volta confermato: il lavoro parte e la pausa finisce.
    actions.backupNow()
    withTimeout(Attese.TETTO) { actions.prompt.first { it != null } }
    actions.confirm()
    until("parte il lavoro dell'utente") { jobs.started.get() > 0 }
    assertThat(backup.isPaused()).isFalse()
  }

  @Test
  fun f2b_primoBackupIniziaOraEmetteAccettazioneSoloDopoConfermaDatiMobili() = runBlocking<Unit> {
    val jobs = RecordingJobs(accept = true)
    val rig = openRig(photos = 1, jobs = jobs)
    val mobile = RuleDecision.NeedsConfirmation(setOf(ConfirmationKind.MOBILE_DATA), TrafficEstimate(bytes = 1_000_000, monthlyUsedBytes = 0, monthlyCapBytes = null))
    val actions = rig.actions { _, confirmed -> if (confirmed) RuleDecision.Run(network = NetworkClass.MOBILE) else mobile }
    // «Inizia ora» con conferma dati mobili pendente: nessuna accettazione emessa prima della conferma dell'utente.
    actions.startFirstBackup(tonight = false)
    withTimeout(Attese.TETTO) { actions.prompt.first { it != null } }
    delay(200)
    assertThat(actions.firstBackupAccepted.value).isNull()

    // Annullare la conferma dati mobili non emette alcuna accettazione.
    actions.dismissPrompt()
    delay(200)
    assertThat(actions.firstBackupAccepted.value).isNull()

    // Confermare i dati mobili fa partire il lavoro e solo allora pubblica `false` («avviato ora»), consumabile una sola volta.
    actions.startFirstBackup(tonight = false)
    withTimeout(Attese.TETTO) { actions.prompt.first { it != null } }
    actions.confirm()
    until("accettazione primo backup emessa") { actions.firstBackupAccepted.value != null }
    assertThat(actions.firstBackupAccepted.value).isEqualTo(false)
    assertThat(actions.consumeFirstBackupAccepted()).isEqualTo(false)
    assertThat(actions.consumeFirstBackupAccepted()).isNull()
  }

  /** Senza dati mobili da confermare "Riprendi" finisce la pausa e programma il lavoro, come sempre; "Stanotte" la finisce senza lavoro dell'utente. */
  @Test
  fun bk4_riprendiESenzaConfermaFinisceLaPausaEProgrammaIlLavoro() = runBlocking<Unit> {
    val jobs = RecordingJobs()
    val rig = openRig(photos = 1, jobs = jobs)
    val backup = rig.backup
    val actions = rig.actions { _, _ -> RuleDecision.Run(network = NetworkClass.HOME_WIFI) }
    backup.requestStop(StopBy.USER)
    assertThat(backup.isPaused()).isTrue()

    actions.backupNow()

    until("parte il lavoro dell'utente") { jobs.started.get() > 0 }
    assertThat(backup.isPaused()).isFalse()
    // "Stanotte" del primo backup: niente lavoro dell'utente, ma la pausa e' finita.
    backup.requestStop(StopBy.USER)
    assertThat(backup.isPaused()).isTrue()
    actions.startFirstBackup(tonight = true)
    until("finisce la pausa") { !backup.isPaused() }
    assertThat(jobs.started.get()).isEqualTo(1)
  }

  // --- BS2-2: «Sto partendo» solo per un lavoro accettato, mai sopra un motivo che lo ferma ------------------------------------------------

  /**
   * Fase I (BS2-2), il produttore vero: «Fai ora» con le regole che lasciano partire e Android che **accetta** il lavoro: lo stato dice «sto partendo»
   * (un `Running` senza numeri, con il segno). «Ferma» lo toglie subito: la pausa, non piu' il segno.
   */
  @Test
  fun bs2_2_unLavoroAccettatoDiceStoPartendo_EFermaLoToglie() = runBlocking<Unit> {
    val jobs = RecordingJobs(accept = true)
    val rig = openRig(photos = 1, jobs = jobs)
    val backup = rig.backup
    val actions = rig.actions { _, _ -> RuleDecision.Run(network = NetworkClass.HOME_WIFI) }
    actions.backupNow()
    val starting = backup.await { it is BackupStatus.Running && it.starting }
    assertThat((starting as BackupStatus.Running).done).isEqualTo(0)
    assertThat(backup.userStartPending()).isTrue()
    actions.stop()
    assertThat(backup.userStartPending()).isFalse()
    backup.await { it == BackupStatus.Stopped(StopBy.USER) }
  }

  /**
   * Fase I (BS2-2): Android **rifiuta** il lavoro dell'utente (l'app non era in primo piano, un esito di JobScheduler): niente «sto partendo» (prima la
   * pagina lo diceva per un minuto, con «Ferma», per un lavoro che non c'era). Lo stato resta quello vero: il media in coda con il suo motivo.
   */
  @Test
  fun bs2_2_unLavoroRifiutatoNonDiceStoPartendo() = runBlocking<Unit> {
    val jobs = RecordingJobs(accept = false)
    val rig = openRig(photos = 1, jobs = jobs)
    val backup = rig.backup
    val actions = rig.actions { _, _ -> RuleDecision.Run(network = NetworkClass.HOME_WIFI) }
    actions.backupNow()
    until("il lavoro dell'utente e' stato chiesto") { jobs.started.get() > 0 }
    assertThat(backup.userStartPending()).isFalse()
    settle(backup)
    assertWithMessage("${backup.status.value}").that(backup.status.value.isStarting()).isFalse()
    assertThat(backup.status.value).isInstanceOf(BackupStatus.Waiting::class.java)
  }

  /**
   * Fase I (BS2-2): il lavoro e' accettato ma **adesso** una regola ferma proprio il lavoro dell'utente (qui: nessuna rete). La pagina dice quel motivo,
   * subito, e non «sto partendo» per un minuto: le regole di «Fai ora» (non quelle del lavoro di fondo), rilette a ogni ricalcolo dello stato.
   */
  @Test
  fun bs2_2_unaRegolaCheFermaIlLavoroDellUtenteSiDiceAlPostoDiStoPartendo() = runBlocking<Unit> {
    val jobs = RecordingJobs(accept = true)
    val rig = openRig(photos = 1, jobs = jobs)
    val backup = rig.backup
    val actions = rig.actions { _, _ -> RuleDecision.Run(network = NetworkClass.HOME_WIFI) }
    rig.device.platform.network.set(NetworkObservation.EMPTY)
    actions.backupNow()
    until("il lavoro dell'utente e' stato chiesto") { jobs.started.get() > 0 }
    // Il segno c'e' (il lavoro e' stato accettato) e vivrebbe un minuto: senza la regola rilette, lo stato sarebbe «sto partendo» a ogni ricalcolo.
    assertThat(backup.userStartPending()).isTrue()
    settle(backup)
    val now = backup.status.value
    assertWithMessage("$now").that(now.isStarting()).isFalse()
    assertThat(now).isInstanceOf(BackupStatus.Waiting::class.java)
    assertThat((now as BackupStatus.Waiting).reason).isNotEqualTo(dev.pampa.mycloudgallery.core.backup.contract.WaitReason.NEXT_RUN)
  }

  private fun BackupStatus.isStarting(): Boolean = this is BackupStatus.Running && starting

  /** Fa ricalcolare lo stato piu' volte (accorpato) e gli lascia il tempo: un «sto partendo» che durasse il suo minuto si vedrebbe alla fine. */
  private suspend fun settle(backup: BackupGraph) {
    repeat(SETTLE_ROUNDS) {
      backup.kick()
      delay(SETTLE_MS)
    }
  }

  // --- T-1: una foto cancellata prima del backup non tiene la pagina lontana da «Al sicuro» ------------------------------------------------

  /**
   * T-1 (dal telefono vero), sul grafo vero: tre foto, una cancellata dal telefono prima del backup (nessuna copia da nessuna parte: il catalogo la segna
   * «cancellata prima del backup»), le altre due caricate. Lo stato e' «Al sicuro», le righe contano le due (100%), la coda e' zero, e la foto persa resta
   * nei problemi della riga: la pagina la dice fra i problemi. Prima: «Foto cancellate prima del backup» in testata e l'anello al 66% per 60 giorni.
   */
  @Test
  fun t1_unaFotoCancellataPrimaDelBackupStaAParte_ETuttoIlRestoEAlSicuro() = runBlocking<Unit> {
    val rig = openRig(photos = 3, hoursAgo = { 30L + it })
    val backup = rig.backup
    rig.store.remove(BackupRig.PRIMARY, 3L)
    rig.readPhone()
    val outcome = checkNotNull(rig.round(BackupKind.PHOTOS, BackupTrigger.FIRST_BACKUP))
    assertThat(outcome.last?.done).isEqualTo(2)
    backup.kick()
    val safe = backup.await { it is BackupStatus.UpToDate }
    assertThat((safe as BackupStatus.UpToDate).safeCount).isEqualTo(2)
    val active = withTimeout(Attese.TETTO) {
      backup.sources.first { list -> list.filter { it.active }.sumOf { it.problems[BackupProblemCode.LOST_BEFORE_BACKUP] ?: 0 } == 1 }
    }.filter { it.active }
    assertThat(active.sumOf { it.media }).isEqualTo(2)
    assertThat(active.sumOf { it.safe }).isEqualTo(2)
    assertThat(active.sumOf { it.queued }).isEqualTo(0)
  }

  // --- BK-5: l'avanzamento non torna indietro ------------------------------------------------------------------------------------

  /**
   * Il primo backup su un grafo vero: gli stati `Running` che la pagina e la notifica vedono sono **cumulativi** (fatti piu' in coda): il totale
   * non cambia e i fatti non scendono mai. Il motore pubblica i numeri di un lotto da 60 secondi (ripartono da zero a ogni lotto); la parte che
   * lo prova a lotti veri sta in `RunProgressTest`.
   */
  @Test
  fun bk5_glIStatiInCorsoSonoCumulativiENonTornanoIndietro() = runBlocking<Unit> {
    val total = 24
    val rig = openRig(photos = total, hoursAgo = { 30L + it })
    val backup = rig.backup
    val seen = java.util.Collections.synchronizedList(ArrayList<BackupStatus.Running>())
    val collector = launch(Dispatchers.Default) { backup.status.collect { if (it is BackupStatus.Running) seen += it } }

    val outcome = checkNotNull(rig.round(BackupKind.PHOTOS, BackupTrigger.FIRST_BACKUP))
    delay(1_500)
    collector.cancel()

    assertThat(outcome.last?.done).isEqualTo(total)
    val states = seen.toList()
    var lastDone = 0
    for (state in states) {
      assertWithMessage("stato: $state").that(state.total).isEqualTo(total)
      assertWithMessage("stato: $state").that(state.done).isAtLeast(lastDone)
      assertThat(state.done).isAtMost(state.total)
      lastDone = state.done
    }
  }

  // --- BK-6: un tocco dell'utente non si perde -----------------------------------------------------------------------------------

  /**
   * Il turno e' tenuto da un altro lavoro del backup (le verifiche, il guardiano) e non si libera: "Inizia ora" non finisce piu' come "niente da
   * fare" (`DONE`, il lavoro sparisce) ma come "occupato" e si fa riprogrammare (`RESCHEDULE`). L'orologio monotono corre perche' il test non
   * aspetti i quindici minuti veri del turno.
   */
  @Test
  fun bk6_seIlTurnoEOccupatoIlLavoroDellUtenteSiFaRiprogrammareENonSparisce() = runBlocking<Unit> {
    val fast = AtomicBoolean(false)
    val ticks = AtomicLong(System.nanoTime() / 1_000_000)
    val rig = openRig(photos = 1, monotonicMs = { if (fast.get()) ticks.addAndGet(10 * 60_000L) else System.nanoTime() / 1_000_000 })
    val backup = rig.backup
    val release = CompletableDeferred<Unit>()
    val holder = launch(Dispatchers.Default) { backup.exclusive { release.await() } }
    withTimeout(Attese.TETTO) { while (!isLocked(backup)) delay(Attese.SONDA_MS) }
    fast.set(true)

    val end = rig.userJob()

    assertThat(end).isEqualTo(BackupJobEnd.RESCHEDULE)
    assertWithMessage("la foto non e' stata toccata").that(backup.store.counts().open).isEqualTo(0)
    fast.set(false)
    release.complete(Unit)
    holder.join()
  }

  /** Il tocco aspetta il suo turno invece di arrendersi dopo 90 secondi: appena il turno si libera il lavoro parte e la foto va al sicuro. */
  @Test
  fun bk6_unTocco_aspettaIlTurnoEPoiLavora() = runBlocking<Unit> {
    val rig = openRig(photos = 1)
    val backup = rig.backup
    val release = CompletableDeferred<Unit>()
    val holder = launch(Dispatchers.Default) { backup.exclusive { release.await() } }
    withTimeout(Attese.TETTO) { while (!isLocked(backup)) delay(Attese.SONDA_MS) }
    assertThat(backup.userIsWaiting).isFalse()

    val job = launch(Dispatchers.Default) { rig.userJob() }
    // Mentre aspetta, lo dice agli altri lavori: cedano il passo.
    until("il tocco aspetta il turno") { backup.userIsWaiting }
    release.complete(Unit)
    holder.join()
    job.join()

    assertThat(backup.userIsWaiting).isFalse()
    val safe = backup.catalogOrNull()!!.safetyCounts(backup.settings.sources.value)
    assertWithMessage("conti: $safe").that(safe.safe).isEqualTo(1)
  }

  // Il turno e' preso? Una prova a vuoto con un'attesa nulla: se il blocco non gira, il turno e' di qualcun altro.
  private suspend fun isLocked(backup: BackupGraph): Boolean = backup.exclusive(waitFor = kotlin.time.Duration.ZERO) { Unit } == null

  // --- BK-8: il riepilogo del primo backup si ricalcola ----------------------------------------------------------------------------

  @Test
  fun bk8_ilRiepilogoSiRicalcolaQuandoIlBackupHaFattoStrada() = runBlocking<Unit> {
    val rig = openRig(photos = 3, chooseFolder = false)
    val backup = rig.backup
    val before = backup.summary()
    assertThat(before.toUpload.items).isEqualTo(3)

    rig.chooseFolder("Pixel di prova")
    val outcome = checkNotNull(rig.round())
    assertThat(outcome.last?.done).isEqualTo(3)

    // Prima restava quello di un'ora fa ("3 da caricare") finche' non cambiavano le sorgenti: la stima di "Fai ora" sui dati mobili era
    // quella dell'intero primo backup.
    val after = backup.summary()
    assertWithMessage("riepilogo: $after").that(after.toUpload.items).isEqualTo(0)
    assertThat(backup.uploadEstimateBytes()).isEqualTo(0L)
  }

  // --- BK-10 e BK-2: tutti i giri che servono ----------------------------------------------------------------------------------------

  /**
   * Un video rimasto aperto nel diario (un giro interrotto, un file aperto dal PC): prima `next()` lo mandava al lavoro delle **foto**, che lo salta,
   * e il video riprendeva solo con il lavoro periodico delle sei ore. Adesso riprende dal lavoro dei video.
   */
  @Test
  fun bk10_unVideoInterrottoRiprendeDalLavoroDeiVideo() = runBlocking<Unit> {
    val rig = openRig(photos = 1) { r ->
      r.store.put(
        MediaStoreRow(
          volume = BackupRig.PRIMARY, id = 77, type = RowType.VIDEO, displayName = "VID_77.mp4", relativePath = "DCIM/Camera/", mime = "video/mp4",
          size = 40_000, dateModifiedMs = time.now() - HOUR, dateTakenMs = time.now() - 2 * HOUR, durationMs = 3_000,
        ),
      )
    }
    val backup = rig.backup
    // La foto e' gia' al sicuro; il video e' pianificato nel diario e un giro lo ha lasciato a meta'.
    assertThat(checkNotNull(rig.round(BackupKind.PHOTOS, BackupTrigger.USER_NOW)).last?.done).isEqualTo(1)
    val db = rig.gallery.database.openHelper.writableDatabase
    val ids = db.query("SELECT media_id, current_version_id FROM media WHERE kind = 'video' LIMIT 1").use { c -> check(c.moveToFirst()); c.getString(0) to c.getString(1) }
    db.execSQL(
      "INSERT INTO backup_item (kind, state, is_open, media_id, version_id, size, share, planned_path, name_attempt, temp_path, resume_at, " +
        "verify_attempts, created_at, updated_at, archive_attempt) VALUES ('new_copy', 'uploading', 1, ?, ?, 40000, ?, 'Backup/x/VID_77.mp4', 0, NULL, 0, 0, 0, 0, 0)",
      arrayOf<Any?>(ids.first, ids.second, share),
    )

    assertThat(backup.nextAll()).containsExactly(BackupGraph.Next.Videos)
    assertThat(backup.hasWork(BackupKind.VIDEOS, BackupTrigger.SCHEDULED)).isTrue()
    // Il lavoro delle foto non ha niente da fare per un video: non si chiede a vuoto.
    assertThat(backup.hasWork(BackupKind.PHOTOS, BackupTrigger.SCHEDULED)).isFalse()
    assertThat(BackupWorkScheduling.afterPhoneRead(app, backup)).containsExactly(BackupWorkScheduling.Kind.VIDEOS)
  }

  /**
   * Una foto appena scattata **e** altre foto da fare: il lavoro "foto nuove" non toglie quello delle foto. Prima `next()` ne dava uno solo
   * (`Quick`) e, se il giro rapido aspettava il Wi-Fi di casa, niente chiedeva il resto.
   */
  @Test
  fun bk2_laFotoNuovaNonToglieIlLavoroDelleFoto() = runBlocking<Unit> {
    // La prima foto di due minuti fa (D34), le altre di ieri.
    val rig = openRig(photos = 4, hoursAgo = { if (it == 0) 0L else 24L + it })
    val backup = rig.backup

    val all = backup.nextAll()
    assertThat(all).containsAtLeast(BackupGraph.Next.Quick, BackupGraph.Next.Photos).inOrder()
    assertThat(BackupWorkScheduling.afterPhoneRead(app, backup))
      .containsAtLeast(BackupWorkScheduling.Kind.QUICK, BackupWorkScheduling.Kind.PHOTOS)
  }

  // --- BK-11: le scelte sulle copie simili chiedono la sincronizzazione --------------------------------------------------------------

  @Test
  fun bk11_unaSceltaSulleCopieSimiliChiedeLaSincronizzazioneDeiDatiPersonali() = runBlocking<Unit> {
    val rig = openRig()
    val similar = checkNotNull(rig.gallery.similarCopies)
    assertThat(rig.backup.personalSyncRequests.get()).isEqualTo(0)

    similar.onChoiceSaved()

    assertThat(rig.backup.personalSyncRequests.get()).isEqualTo(1)
  }

  // --- BK-12: i codici che non arrivavano alla pagina ----------------------------------------------------------------------------------

  @Test
  fun bk12_unBackupFermoDaTreGiorniDiceStaleConLaGuidaDellaBatteria() = runBlocking<Unit> {
    val rig = openRig(photos = 2)
    val backup = rig.backup
    // L'ultimo giro che ha fatto strada e' un'eternita' fa (ora del dispositivo); due foto in coda.
    backup.memory.photoBeat.beat(1_000L)
    backup.kick()

    val status = backup.await { it is BackupStatus.Problem && it.code == BackupProblemCode.STALE }

    assertThat((status as BackupStatus.Problem).actions).containsExactly(BackupAction.BATTERY_GUIDE)
    // Appena il backup fa strada (due foto al sicuro, e il giro batte) lo stato torna "tutto al sicuro".
    checkNotNull(rig.round())
    backup.await { it is BackupStatus.UpToDate }
  }

  // --- BK-13: lo stato si ricalcola quando cambia il mondo -----------------------------------------------------------------------------

  @Test
  fun bk13_unCambioDeiPermessiCambiaLoStatoSenzaAltriEventi() = runBlocking<Unit> {
    val rig = openRig(photos = 1)
    val backup = rig.backup
    backup.await { it is BackupStatus.Waiting || it is BackupStatus.UpToDate }

    rig.access.set(PhoneAccess(MediaAccess.NONE, mediaLocation = false, volumes = setOf(BackupRig.PRIMARY)))

    val status = backup.await { it is BackupStatus.NotConfigured }
    assertThat((status as BackupStatus.NotConfigured).missing).contains(dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep.MEDIA_PERMISSION)
    rig.access.set(PhoneAccess(MediaAccess.FULL, mediaLocation = true, volumes = setOf(BackupRig.PRIMARY)))
    backup.await { it !is BackupStatus.NotConfigured }
  }

  /**
   * "Riattiva le scritture" si fa in Diagnostica e non ha un evento che il backup ascolti: la pagina, ogni volta che torna davanti all'utente,
   * ricalcola lo stato.
   *
   * **La premessa e' "nessun evento in volo", e puo' cadere.** Finche' la pagina non torna lo stato deve restare quello di prima; ma il backup
   * ascolta molte sorgenti (impostazioni, cartella, NAS, regole, catalogo, copie simili, accesso ai media) e un evento partito dall'apertura del
   * telefono puo' arrivare tardi, con il PC carico anche di secondi, e rinfrescare lo stato da solo, in modo legittimo. Prima la prova lo prendeva per
   * un difetto (`Waiting` al posto di `Problem`) e falliva solo sotto carico. Adesso la premessa si **verifica**, e se e' caduta la si rifa' da capo
   * (l'emergenza si riaccende, si aspetta lo stato, si rispegne): quello che il test prova, il ritorno alla pagina, gira solo con lo stato davvero
   * fermo, e senza il ricalcolo al ritorno resta rosso.
   */
  @Test
  fun bk13_riattivareLeScrittureSiVedeAlRitornoSullaPagina() = runBlocking<Unit> {
    val rig = openRig(photos = 1)
    val backup = rig.backup
    val actions = rig.actions()
    val stopped = BackupStatus.Problem(BackupProblemCode.WRITES_STOPPED, 0)

    var frozen = false
    var attempts = 0
    while (!frozen && attempts < PREMISE_ATTEMPTS) {
      attempts++
      rig.nas.emergency.set(true)
      backup.kick()
      backup.await { it == stopped }

      // Dalla Diagnostica: "Riattiva le scritture". Nessun evento arriva al backup.
      rig.nas.emergency.set(false)
      delay(1_500)
      frozen = backup.status.value == stopped
    }
    assertWithMessage("dopo $attempts tentativi lo stato non sta fermo: ${backup.status.value}").that(frozen).isTrue()

    actions.onPageResumed()

    backup.await { it !is BackupStatus.Problem }
  }

  // --- Gli altri: parita' fra il finto e il vero --------------------------------------------------------------------------------------

  /** `BackupActionsHost` che ricorda cosa gli e' stato chiesto. */
  private class RecordingHost : BackupActionsHost {
    val opened = mutableListOf<String>()

    override fun openScreen(screen: BackupScreen) {
      opened += "schermata"
    }

    override fun openDiagnostics() {
      opened += "diagnostica"
    }

    override fun openPassword() {
      opened += "password"
    }

    override fun openNas(screen: NasScreen) {
      opened += "nas"
    }

    override fun openGalleryTrash() {
      opened += "cestino"
    }

    override fun requestMediaAccess() {
      opened += "media"
    }

    override fun requestMediaLocation() {
      opened += "posizione"
    }

    override fun openStorageSettings() {
      opened += "memoria"
    }

    override fun openBatteryGuide() {
      opened += "batteria"
    }
  }

  private companion object {
    const val HOUR = 3_600_000L
    const val SETTLE_ROUNDS = 5
    const val SETTLE_MS = 200L

    /** Quante volte si rifa la premessa di BK-13 (nessun evento in volo) prima di dire che lo stato non sta fermo. */
    const val PREMISE_ATTEMPTS = 5
  }
}
