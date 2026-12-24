package dev.pampa.mycloudgallery.integration

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupSource
import dev.pampa.mycloudgallery.core.backup.contract.BackupSources
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.MediaBackupState
import dev.pampa.mycloudgallery.core.backup.contract.NotOnNasReason
import dev.pampa.mycloudgallery.core.backup.contract.SafeguardStart
import dev.pampa.mycloudgallery.core.backup.contract.SourceStatus
import dev.pampa.mycloudgallery.core.library.contract.LibraryBackupStatus
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.duplicates.CatalogIdenticalDuplicates
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.nas.testing.InMemorySmbBackend
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La stessa foto nella Fotocamera, scelta per il backup, e in una cartella non scelta. Il tipo di un media e' quello della prima copia letta, e di solito la
 * prima e' quella fatta dopo: la foto restava «altro», nessun giro la prendeva e la pagina diceva «Al sicuro» senza niente sul NAS. Adesso conta dove stanno
 * i file, e giro, pagina, piede, pannello e Doppioni dicono la stessa cosa. Sul grafo vero, con il NAS e il MediaStore finti.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class DueCopieAppTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val time = TestTime()
  private val backend: InMemorySmbBackend = TestNas.backend(time)
  private var device: TestDevice? = null
  private var rig: BackupRig? = null
  private val taken = time.now() - 60 * DAY
  private val photo = BackupRig.jpeg(tone = 40)
  private val video = ByteArray(300_000) { (it * 31 + it / 256).toByte() }.also { byteArrayOf(0, 0, 0, 24, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6F, 0x6D).copyInto(it) }

  @After
  fun tearDown() {
    rig?.let { runBlocking { it.gallery.shutdown() } }
    device?.close()
  }

  /** Il telefono con le righe [rows] alla prima lettura e [sources] scelte. */
  private suspend fun open(sources: Set<BackupSource> = setOf(BackupSource.Camera), rows: BackupRig.() -> Unit): BackupRig {
    val phone = TestDevice(app, File(temp.root, "telefono"), TestPlatform(time, backend)).also { device = it }
    phone.graph.start()
    phone.graph.foundFamily()
    val opened = BackupRig(app, phone, TestNas.ADMIN_USER).also { rig = it }
    opened.rows()
    opened.open()
    opened.chooseFolder("Pixel di prova")
    choose(opened, sources)
    return opened
  }

  private suspend fun choose(rig: BackupRig, sources: Set<BackupSource>) {
    rig.backup.settings.awaitLoaded()
    rig.backup.settings.setSources(BackupSources(sources))
  }

  private fun BackupRig.photo(id: Long, folder: String, name: String = "IMG_1.jpg") = BackupRig.photo(store, id, photo, taken, folder, name)

  private fun BackupRig.video(id: Long, folder: String) = store.put(
    MediaStoreRow(
      volume = BackupRig.PRIMARY, id = id, type = RowType.VIDEO, displayName = "VID_1.mp4", relativePath = folder, mime = "video/mp4",
      size = video.size.toLong(), dateModifiedMs = taken + 1_000, dateTakenMs = taken, durationMs = 3_000,
    ),
    video,
  )

  private fun atHome(): List<String> = filesUnder(backend, TestNas.ADMIN_USER, "Backup").filter { "/." !in it }

  /** L'unico media del catalogo: due copie degli stessi byte sono una foto sola. */
  private fun only(rig: BackupRig): MediaId = rig.gallery.database.openHelper.readableDatabase.query("SELECT media_id FROM media").use { c ->
    check(c.count == 1 && c.moveToFirst()) { "media: ${c.count}" }
    MediaId(c.getString(0))
  }

  private suspend fun panel(rig: BackupRig): MediaBackupState = withTimeout(Attese.TETTO) { checkNotNull(rig.gallery.backupUi).mediaStates.observe(only(rig)).first() }

  private suspend fun row(rig: BackupRig, source: BackupSource): SourceStatus = rig.backup.sourceSnapshot().first { it.source == source }

  /** Un giro come lo fa un lavoro, poi a casa c'e' la foto, una volta sola, e tutti lo dicono. */
  private suspend fun saved(rig: BackupRig, bytes: ByteArray = photo, source: BackupSource = BackupSource.Camera, path: String = "Backup/Pixel di prova/2") {
    rig.round(BackupKind.PHOTOS)
    rig.round(BackupKind.VIDEOS)
    val files = atHome()
    assertWithMessage("sul NAS: $files").that(files).hasSize(1)
    assertThat(backend.bytes(TestNas.ADMIN_USER, files.single())).isEqualTo(bytes)
    assertThat(files.single()).startsWith(path)
    assertThat(panel(rig)).isInstanceOf(MediaBackupState.Safe::class.java)
    val row = row(rig, source)
    assertWithMessage("$row").that(listOf(row.media, row.safe, row.queued)).isEqualTo(listOf(1, 1, 0))
    val status = withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.UpToDate } }
    assertThat((status as BackupStatus.UpToDate).safeCount).isEqualTo(1)
  }

  // --- I due ordini -----------------------------------------------------------------------------------------------------------------------

  @Test
  fun laCopiaLettaPrimaNonToglieLaFotoDalBackup() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    saved(rig)
  }

  @Test
  fun laFotocameraLettaPrimaSiSalvaComeSempre() = runBlocking<Unit> {
    val rig = open { photo(2, CAMERA); photo(1, COPY) }
    saved(rig)
  }

  @Test
  fun laFotocameraCheArrivaDopoUnaCopiaGiaLettaSiSalva() = runBlocking<Unit> {
    val rig = open { photo(1, COPY) }
    rig.round()
    assertThat(atHome()).isEmpty()
    rig.photo(2, CAMERA)
    rig.readPhone()
    saved(rig)
  }

  @Test
  fun ancheUnVideo() = runBlocking<Unit> {
    val rig = open { video(1, CAMERA); video(2, COPY) }
    saved(rig, video)
  }

  // --- Prima del giro nessuno dice «al sicuro» ----------------------------------------------------------------------------------------------

  @Test
  fun finchENonEACasaTuttiDiconoCheAspetta() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    val row = row(rig, BackupSource.Camera)
    assertWithMessage("$row").that(listOf(row.media, row.safe, row.queued)).isEqualTo(listOf(1, 0, 1))
    assertThat(panel(rig)).isNotEqualTo(MediaBackupState.NotOnNas(NotOnNasReason.SOURCE_OFF))
    val status = withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.Waiting || it is BackupStatus.UpToDate } }
    assertThat(status).isInstanceOf(BackupStatus.Waiting::class.java)
    assertThat((status as BackupStatus.Waiting).items).isEqualTo(1)
    val footer = withTimeout(Attese.TETTO) { rig.backup.libraryStatus.first { it is LibraryBackupStatus.Queued || it is LibraryBackupStatus.AllSafe } }
    assertThat(footer).isInstanceOf(LibraryBackupStatus.Queued::class.java)
    // «Mettila al sicuro adesso» dal foglio di una correzione: la foto e' fra quelle da salvare (senza lavori veri: basta che non la dica fuori).
    assertThat(rig.backup.safeguard(only(rig))).isEqualTo(SafeguardStart.STARTED)
  }

  // --- Lo stesso per le altre strade: conta dove sta il file adesso -------------------------------------------------------------------------

  @Test
  fun unaFotoRicevutaOSpostataNellaFotocameraSiSalva() = runBlocking<Unit> {
    // Ricevuta con Quick Share e copiata nella Fotocamera.
    val rig = open { photo(2, "Download/Quick Share/"); photo(1, CAMERA) }
    saved(rig)
  }

  @Test
  fun unaFotoLettaAltroveEPoiSpostataNellaFotocameraSiSalva() = runBlocking<Unit> {
    val rig = open { photo(1, "Download/") }
    rig.photo(1, CAMERA)
    rig.readPhone()
    saved(rig)
  }

  @Test
  fun unaFotoConIlNomeDiWhatsAppNellaFotocameraSiSalva() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA, "IMG-20261001-WA0001.jpg") }
    saved(rig)
  }

  @Test
  fun toltaLaCopiaLOriginaleSiSalva() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    rig.store.remove(BackupRig.PRIMARY, 2)
    rig.readPhone()
    saved(rig)
  }

  @Test
  fun loScreenshotCopiatoConUnAltroNomeSiSalvaFraGliScreenshot() = runBlocking<Unit> {
    val both = setOf(BackupSource.Camera, BackupSource.Screenshots)
    val rig = open(both) { photo(1, "Pictures/Screenshots/", "Screenshot_20261001_101010.jpg"); photo(2, COPY, "ricevuta.jpg") }
    saved(rig, source = BackupSource.Screenshots, path = "Backup/Pixel di prova/Screenshot/")
  }

  @Test
  fun unoScreenshotNellaFotocameraStaInUnaRigaSola() = runBlocking<Unit> {
    val rig = open(setOf(BackupSource.Camera, BackupSource.Screenshots)) { photo(1, CAMERA, "Screenshot_20261001_101010.jpg") }
    assertThat(rig.backup.sourceSnapshot().sumOf { it.media }).isEqualTo(1)
    // Con gli screenshot spenti e' un file della fotocamera come gli altri.
    choose(rig, setOf(BackupSource.Camera))
    saved(rig)
  }

  // --- Il contrario ---------------------------------------------------------------------------------------------------------------------------

  @Test
  fun unaFotoSoloInCartelleNonSceltePerIlBackupNonParte() = runBlocking<Unit> {
    val rig = open { photo(1, COPY); photo(2, "Download/"); photo(3, "DCIM/Camera2/") }
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(0)
    assertThat(atHome()).isEmpty()
    assertThat(rig.backup.sourceSnapshot().sumOf { it.media }).isEqualTo(0)
    withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.UpToDate } }
    assertThat(panel(rig)).isEqualTo(MediaBackupState.NotOnNas(NotOnNasReason.SOURCE_OFF))
  }

  @Test
  fun conLaFotocameraSpentaLaFotoNonParte() = runBlocking<Unit> {
    val rig = open(setOf(BackupSource.Screenshots)) { photo(1, CAMERA); photo(2, COPY) }
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(0)
    assertThat(atHome()).isEmpty()
  }

  @Test
  fun unaFotoGiaACasaNonSiCaricaDueVolte() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA) }
    saved(rig)
    // Una copia nuova, poi si sceglie anche la sua cartella, poi anche l'album «Camera» come cartella.
    rig.photo(2, COPY)
    rig.readPhone()
    for (sources in listOf(setOf(BackupSource.Camera), setOf(BackupSource.Camera, folder(COPY)), setOf(BackupSource.Camera, folder(COPY), folder(CAMERA)))) {
      choose(rig, sources)
      assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(0)
      assertThat(atHome()).hasSize(1)
    }
  }

  // --- «Libera spazio» e Doppioni --------------------------------------------------------------------------------------------------------------

  @Test
  fun iDoppioniTengonoLaCopiaCheIlBackupSalva() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    withTimeout(Attese.TETTO) { rig.gallery.repository.view(LibraryFilter.ALL).first { it.size >= 1 } }
    assertThat(rig.backup.fiveB.freeSpace.plan(FreeSpaceFilter(excludeRecentDays = 0), false).itemCount).isEqualTo(0)

    val catalog = checkNotNull(rig.gallery.coreIfReady()).catalog
    val scan = CatalogIdenticalDuplicates(catalog, rig.gallery.visibleMedia, backedUp = { rig.backup.chosenFolder(null, it.substringBeforeLast('/') + "/") }).scan()

    val proposal = scan.cleanable.single()
    assertThat(proposal.keep?.path).isEqualTo(CAMERA + "IMG_1.jpg")
    assertThat(proposal.remove.map { it.path }).containsExactly(COPY + "IMG_1.jpg")
  }

  private fun folder(path: String) = BackupSource.Folder(BackupRig.PRIMARY, path)

  private companion object {
    const val DAY = 24L * 3_600_000L
    const val CAMERA = "DCIM/Camera/"
    const val COPY = "Pictures/Copie/"
  }
}
