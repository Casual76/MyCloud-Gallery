package dev.pampa.mycloudgallery.core.backup.upload

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupItem
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupStore
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.NewBackupItem
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.UploadKind
import dev.pampa.mycloudgallery.core.backup.contract.UploadState
import dev.pampa.mycloudgallery.core.backup.testing.InMemoryBackupCatalog
import dev.pampa.mycloudgallery.core.index.testing.FakeIndexPublisher
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.nas.testing.FaultPhase
import dev.pampa.mycloudgallery.core.nas.testing.FaultPlan
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.nas.testing.SimFault
import dev.pampa.mycloudgallery.core.nas.testing.SimOp
import dev.pampa.mycloudgallery.core.prepare.testing.FakePreparer
import dev.pampa.mycloudgallery.core.rules.BackgroundActivity
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.WorkRequest
import dev.pampa.mycloudgallery.core.rules.run.StageConfig
import dev.pampa.mycloudgallery.core.rules.run.StagedRun
import dev.pampa.mycloudgallery.core.rules.run.testing.InMemoryCheckpointStore
import dev.pampa.mycloudgallery.core.rules.run.testing.InMemoryTrafficLedger
import dev.pampa.mycloudgallery.core.rules.run.testing.ScriptedStageRules
import dev.pampa.mycloudgallery.core.trust.data.MetaFile
import java.nio.file.Files
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Audit 1, cantiere 3 (Android 10-13, telefoni da 3-4 GB, video oltre 1 GB): il motore vero sul banco del P0.
 * - **C3**: il piano non supera il tetto di elementi aperti per tipo di media e un giro lungo porta comunque avanti tutto;
 * - **C4**: niente in memoria con il tetto a 0 (telefoni da 3-4 GB), mai un video in memoria, memoria lasciata a fine giro, una memoria che non
 *   basta fa rileggere il telefono;
 * - **A1-A3**: un guasto passeggero della rete si riprova nello stesso giro, con un tetto;
 * - **C2**: la verifica riprendibile nel motore porta i file al sicuro e non lascia punti salvati.
 */
class AuditCantiere3EngineTest {

  /** Contenuti tutti diversi (il seme nei primi tre byte): la deduplica non collega un file all'altro. */
  private fun bytes(n: Int, seed: Int) = ByteArray(n) { i ->
    when (i) {
      0 -> seed.toByte()
      1 -> (seed shr 8).toByte()
      2 -> (seed shr 16).toByte()
      else -> (i * 131 + seed * 7 + (i shr 8)).toByte()
    }
  }

  /** Il diario del banco che ricorda il massimo di copie nuove aperte insieme. */
  private class CountingStore(private val inner: BackupStore) : BackupStore by inner {
    var maxOpen = 0

    override suspend fun create(items: List<NewBackupItem>): List<BackupItem> = inner.create(items).also {
      maxOpen = maxOf(maxOpen, inner.itemsToResume(Int.MAX_VALUE).count { item -> item.kind == UploadKind.NEW_COPY })
    }
  }

  /** Il record di base dal catalogo finto (come in `UploadWiringTest`). */
  private class KitRecords(private val catalog: InMemoryBackupCatalog) : UploadRecords {
    override suspend fun record(
      mediaId: dev.pampa.mycloudgallery.core.model.MediaId,
      versionId: dev.pampa.mycloudgallery.core.model.VersionId,
      stamp: dev.pampa.mycloudgallery.core.model.NasStamp,
      quickHash: dev.pampa.mycloudgallery.core.model.QuickHash,
      fullHash: dev.pampa.mycloudgallery.core.model.Sha256,
    ): MetaFile? {
      val m = catalog.media(mediaId)?.takeIf { it.versionId == versionId } ?: return null
      return MetaFile(stamp = stamp, quickHash = quickHash, mediaId = mediaId, versionId = versionId, kind = m.kind, source = MediaSource.OTHER)
    }
  }

  private fun RealEngineKit.withIndexing(): RealEngineKit = apply {
    indexing = PreparingUploadIndexing(FakePreparer(), FakeIndexPublisher(), KitRecords(kit.catalog))
    restart()
  }

  /**
   * **C3**: 400 foto e 3 video. Il piano crea al piu' 150 copie nuove aperte per volta (prima: una pagina da 500, e il diario arrivava a 10.000
   * righe aperte), ma un giro lungo pianifica di nuovo e porta al sicuro tutte le foto; il giro dei video porta i video.
   */
  @Test
  fun c3_ilPianoHaUnTettoPerTipoMaUnGiroLungoPortaAvantiTutto() = runTest {
    val h = RealEngineKit()
    val store = CountingStore(h.kit.store)
    val engine = h.newEngine(store = store)
    repeat(400) { h.kit.addPhoneMedia("IMG_$it.jpg", NasContent.of(bytes(64, it))) }
    repeat(3) { h.kit.addPhoneMedia("VID_$it.mp4", NasContent.of(bytes(256, 1_000 + it)), kind = MediaKind.VIDEO) }

    val photos = engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED)
    assertThat(photos.stoppedBy).isEqualTo(RunStop.COMPLETE)
    assertThat(photos.done).isEqualTo(400)
    assertThat(store.maxOpen).isAtMost(UploadConfig().maxOpenPerKind)
    assertThat(store.maxOpen).isGreaterThan(0)

    val videos = engine.run(BackupKind.VIDEOS, 1.hours, BackupTrigger.SCHEDULED)
    assertThat(videos.done).isEqualTo(3)
    assertThat(h.kit.store.all().map { it.state }.toSet()).containsExactly(UploadState.DONE)
  }

  /** **C3**: con il tetto pieno di elementi aperti il giro non ne pianifica altri, porta avanti quelli che ha e poi pianifica il resto. */
  @Test
  fun c3_unTettoPiccoloNonFermaIlBackup() = runTest {
    val h = RealEngineKit(config = UploadConfig(chunkBytes = 16 * 1024, checkpointBytes = 32L * 1024, maxOpenPerKind = 5, resumePerKind = 7))
    val store = CountingStore(h.kit.store)
    val engine = h.newEngine(store = store)
    repeat(23) { h.kit.addPhoneMedia("IMG_$it.jpg", NasContent.of(bytes(100, it))) }
    val result = engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED)
    assertThat(result.done).isEqualTo(23)
    assertThat(store.maxOpen).isAtMost(5)
  }

  /** **C4**: sui telefoni da 3-4 GB il tetto e' 0: niente si tiene in memoria, il caricamento rilegge il telefono (una lettura in piu' per foto). */
  @Test
  fun c4_conIlTettoAZeroNienteInMemoria() = runTest {
    val h = RealEngineKit(config = UploadConfig(chunkBytes = 16 * 1024, checkpointBytes = 32L * 1024, inMemoryMaxBytes = 0)).withIndexing()
    val photo = bytes(50_000, 1)
    h.kit.addPhoneMedia("IMG_1.jpg", NasContent.of(photo))
    h.resumeUntilQuiet()
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.DONE)
    // La lettura per l'hash, la preparazione e il caricamento rileggono il telefono (con un tetto alto basterebbe la prima).
    assertThat(h.kit.phone.bytesRead).isAtLeast(2L * photo.size)

    val roomy = RealEngineKit().withIndexing()
    roomy.kit.addPhoneMedia("IMG_1.jpg", NasContent.of(photo))
    roomy.resumeUntilQuiet()
    assertThat(roomy.kit.phone.bytesRead).isEqualTo(photo.size.toLong())
  }

  /** **C4**: mai un video in memoria, anche piccolo e con il tetto alto: lo si rilegge dal telefono; una foto sotto il tetto si legge una volta. */
  @Test
  fun c4_maiUnVideoInMemoria() = runTest {
    val h = RealEngineKit().withIndexing()
    val photo = bytes(40_000, 2)
    val video = bytes(120_000, 3)
    h.kit.addPhoneMedia("IMG_2.jpg", NasContent.of(photo))
    h.kit.addPhoneMedia("VID_3.mp4", NasContent.of(video), kind = MediaKind.VIDEO)
    h.resumeUntilQuiet()
    assertThat(h.kit.store.all().map { it.state }.toSet()).containsExactly(UploadState.DONE)
    // La foto una volta (hash, preparazione e caricamento dagli stessi byte in memoria); il video almeno due (hash e caricamento a pezzi dal
    // telefono), piu' quanto ne legge la preparazione (testa e coda).
    assertThat(h.kit.phone.bytesRead).isAtLeast(photo.size.toLong() + 2L * video.size)
    assertThat(h.kit.phone.bytesRead).isAtMost(photo.size.toLong() + 2L * video.size + 2L * 65_536)
  }

  /**
   * **C4**: la memoria si lascia **a fine tappa** (in `finally` di `UploadStages.stage`) e quando Android la chiede (`trimMemory`). Una tappa che si
   * ferma dopo la lettura (le regole dicono di fermarsi) non tiene i byte fino al lavoro dopo: il caricamento rilegge il telefono. Prima restavano
   * in memoria fra un lavoro e l'altro. Fra i giri della stessa tappa restano (D10, E-B15: `UploadOriginalBytesTest`).
   */
  @Test
  fun c4_aFineTappaLaMemoriaSiLascia() = runTest {
    val h = RealEngineKit(parallel = 1).withIndexing()
    val photo = bytes(30_000, 4)
    h.kit.addPhoneMedia("IMG_4.jpg", NasContent.of(photo))
    val ledger = InMemoryTrafficLedger()
    var runningChecks = 0
    // Le regole lasciano partire la tappa e il primo passo, poi dicono "fermati": il giro si ferma dopo la lettura del telefono.
    val rules = ScriptedStageRules { call ->
      if (call.running && ++runningChecks > 1) RuleDecision.Stop(WaitReason.NeedsPower) else RuleDecision.Run(network = NetworkClass.HOME_WIFI)
    }
    val staged = StagedRun(
      WorkRequest.Background(BackgroundActivity.PHOTO_BACKUP, writesToNas = true), rules, ledger, InMemoryCheckpointStore<Unit>(),
      config = StageConfig(recheckEvery = Duration.ZERO),
    )
    UploadStages.stage(staged, h.engine, BackupKind.PHOTOS, BackupTrigger.SCHEDULED)
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.HASHED)
    assertThat(h.kit.phone.bytesRead).isEqualTo(photo.size.toLong())
    // Stesso motore (nessuna morte del processo), tappa nuova: i byte letti non ci sono piu', il caricamento rilegge il telefono.
    h.engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED)
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.DONE)
    assertThat(h.kit.phone.bytesRead).isAtLeast(2L * photo.size)
  }

  /** **C4**: `onTrimMemory` lascia i byte tenuti fra un giro e l'altro: il giro dopo rilegge il telefono. */
  @Test
  fun c4_suOnTrimMemoryLaMemoriaSiLascia() = runTest {
    val h = RealEngineKit(parallel = 1).withIndexing()
    val photo = bytes(30_000, 9)
    h.kit.addPhoneMedia("IMG_9.jpg", NasContent.of(photo))
    var calls = 0
    val oneStep = object : UploadControl {
      override suspend fun proceed(): Boolean = calls++ < 1
    }
    h.engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED, oneStep)
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.HASHED)
    h.engine.trimMemory()
    h.engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED)
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.DONE)
    assertThat(h.kit.phone.bytesRead).isAtLeast(2L * photo.size)
  }

  /** **C4**: una memoria che non basta per tenere il file non fa morire il processo: niente array, si rilegge dal telefono. */
  @Test
  fun c4_unaMemoriaCheNonBastaFaRileggereIlTelefono() {
    assertThat(PhoneReading.allocateOrNull(Int.MAX_VALUE)).isNull()
    assertThat(PhoneReading.allocateOrNull(16)).hasLength(16)
  }

  /** **C4**: il tetto dipende dalla RAM: 0 fino a 4 GiB (e sui telefoni "low RAM"), 8 MiB fino a 6 GiB, 16 MiB oltre. */
  @Test
  fun c4_ilTettoDipendeDallaRam() {
    val gib = 1L shl 30
    assertThat(MemoryBudget.inMemoryMaxBytes(0, lowRamDevice = false)).isEqualTo(0L)
    assertThat(MemoryBudget.inMemoryMaxBytes((3.7 * gib).toLong(), lowRamDevice = false)).isEqualTo(0L)
    assertThat(MemoryBudget.inMemoryMaxBytes(4 * gib, lowRamDevice = false)).isEqualTo(0L)
    assertThat(MemoryBudget.inMemoryMaxBytes(8 * gib, lowRamDevice = true)).isEqualTo(0L)
    assertThat(MemoryBudget.inMemoryMaxBytes((5.5 * gib).toLong(), lowRamDevice = false)).isEqualTo(8L shl 20)
    assertThat(MemoryBudget.inMemoryMaxBytes((7.4 * gib).toLong(), lowRamDevice = false)).isEqualTo(16L shl 20)
  }

  /**
   * **A1-A3**: la connessione cade alla prima scrittura (scadenza SMB): con i tentativi accesi l'elemento si riprova nello stesso giro dopo una breve
   * attesa e il giro finisce completo, senza "NAS irraggiungibile".
   */
  @Test
  fun a1_unGuastoPassaggeroSiRiprovaNelloStessoGiro() = runTest {
    val h = RealEngineKit(
      config = UploadConfig(chunkBytes = 16 * 1024, checkpointBytes = 32L * 1024, lockedFirstWaitMs = 10, lockedRetries = 3, transientRetries = 2, transientFirstWaitMs = 10),
    )
    h.kit.addPhoneMedia("IMG_5.jpg", NasContent.of(bytes(40_000, 5)))
    h.kit.nas.opsFaults = FaultPlan().at(1, FaultPhase.BEFORE, SimFault.DropConnection, op = SimOp.WRITE)
    val photos = h.runAll().first()
    assertThat(photos.stoppedBy).isEqualTo(RunStop.COMPLETE)
    assertThat(photos.done).isEqualTo(1)
    assertThat(photos.problem).isNull()
    assertThat(h.sleeps).contains(10L)
  }

  /** **A1-A3**: un guasto che non passa non si riprova all'infinito: dopo i tentativi il giro si ferma con il problema del NAS, come sempre. */
  @Test
  fun a1_unGuastoCheNonPassaFermaIlGiroDopoITentativi() = runTest {
    val h = RealEngineKit(
      config = UploadConfig(chunkBytes = 16 * 1024, checkpointBytes = 32L * 1024, lockedFirstWaitMs = 10, lockedRetries = 3, transientRetries = 2, transientFirstWaitMs = 10),
    )
    h.kit.addPhoneMedia("IMG_6.jpg", NasContent.of(bytes(40_000, 6)))
    h.kit.nas.opsFaults = FaultPlan()
      .at(1, FaultPhase.BEFORE, SimFault.DropConnection, op = SimOp.WRITE)
      .at(2, FaultPhase.BEFORE, SimFault.DropConnection, op = SimOp.WRITE)
      .at(3, FaultPhase.BEFORE, SimFault.DropConnection, op = SimOp.WRITE)
    val photos = h.runAll().first()
    assertThat(photos.stoppedBy).isEqualTo(RunStop.NAS)
    assertThat(h.sleeps.filter { it >= 10L }).containsAtLeast(10L, 20L).inOrder()
    h.kit.nas.opsFaults = null
    h.resumeUntilQuiet()
    assertThat(h.kit.store.all().single().state).isEqualTo(UploadState.DONE)
  }

  /**
   * **C2**: la verifica riprendibile (qui per ogni file: soglia a 0) porta i file al sicuro come quella di sempre, e i punti salvati si tolgono
   * appena la verifica ha deciso.
   */
  @Test
  fun c2_laVerificaRiprendibileNelMotore() = runTest {
    val dir = Files.createTempDirectory("backup-verify").toFile()
    try {
      val checkpoints = FileVerifyCheckpoints(dir)
      val config = UploadConfig(chunkBytes = 16 * 1024, checkpointBytes = 32L * 1024, resumableVerifyBytes = 0)
      val h = RealEngineKit(config = config)
      val engine = SafeUploadEngine(
        deviceId = h.kit.deviceId, share = h.kit.share, ops = h.ops, reader = h.reader, store = h.kit.store, catalog = h.kit.catalog,
        phone = h.kit.phone.port, gate = h.kit.gate, clock = h.kit.clock, planner = h.planner, folder = { h.kit.folder },
        existing = RereadingCopyFinder(h.kit.catalog, h.kit.nas.reader, h.kit.clock), facts = KitFacts(h.kit.catalog), config = config,
        verifyCheckpoints = checkpoints,
      )
      val photo = h.kit.addPhoneMedia("IMG_7.jpg", NasContent.of(bytes(200_000, 7)))
      val video = h.kit.addPhoneMedia("VID_8.mp4", NasContent.of(bytes(300_000, 8)), kind = MediaKind.VIDEO)
      repeat(4) {
        engine.run(BackupKind.PHOTOS, 1.hours, BackupTrigger.SCHEDULED)
        engine.run(BackupKind.VIDEOS, 1.hours, BackupTrigger.SCHEDULED)
      }
      assertThat(h.kit.store.all().map { it.state }.toSet()).containsExactly(UploadState.DONE)
      assertThat(h.kit.catalog.isSafe(photo)).isTrue()
      assertThat(h.kit.catalog.isSafe(video)).isTrue()
      assertThat(checkpoints.itemIds()).isEmpty()
    } finally {
      dir.deleteRecursively()
    }
  }
}
