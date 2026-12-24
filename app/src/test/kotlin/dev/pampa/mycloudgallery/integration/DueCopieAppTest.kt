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
import dev.pampa.mycloudgallery.core.backup.contract.SafetyCounts
import dev.pampa.mycloudgallery.core.backup.contract.SourceStatus
import dev.pampa.mycloudgallery.core.library.contract.LibraryBackupStatus
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.duplicates.CatalogIdenticalDuplicates
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccess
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

  /** Una copia sulla microSD, modificata per ultima dopo [delta] ms: stesse cartelle della memoria interna, un altro volume. */
  private fun BackupRig.onCard(id: Long, folder: String, name: String = "IMG_1.jpg", delta: Long) {
    store.addVolume(CARD)
    access.set(PhoneAccess(MediaAccess.FULL, mediaLocation = true, volumes = setOf(BackupRig.PRIMARY, CARD)))
    store.put(
      MediaStoreRow(
        volume = CARD, id = id, type = RowType.IMAGE, displayName = name, relativePath = folder, mime = "image/jpeg",
        size = photo.size.toLong(), dateModifiedMs = taken + delta, dateTakenMs = taken,
      ),
      photo,
    )
  }

  /** I Doppioni come li lega l'app (`UtilityModule`). */
  private suspend fun duplicates(rig: BackupRig): CatalogIdenticalDuplicates {
    withTimeout(Attese.TETTO) { rig.gallery.repository.view(LibraryFilter.ALL).first { it.size >= 1 } }
    val catalog = checkNotNull(rig.gallery.coreIfReady()).catalog
    return CatalogIdenticalDuplicates(catalog, rig.gallery.visibleMedia, backedUp = { volume, path -> rig.backup.chosenFolder(volume, path.substringBeforeLast('/') + "/") })
  }

  /** Quante foto aspettano e quanti byte, come li dice la pagina. */
  private suspend fun waiting(rig: BackupRig): Pair<Int, Long?> {
    val catalog = checkNotNull(rig.backup.catalogOrNull())
    val sources = rig.backup.settings.sources.value
    return catalog.safetyCounts(sources).noNasCopy to catalog.queuedBytes(sources)
  }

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
    assertThat(rig.backup.fiveB.freeSpace.plan(FreeSpaceFilter(excludeRecentDays = 0), false).itemCount).isEqualTo(0)

    val scan = duplicates(rig).scan()

    val proposal = scan.cleanable.single()
    assertThat(proposal.keep?.path).isEqualTo(CAMERA + "IMG_1.jpg")
    assertThat(proposal.remove.map { it.path }).containsExactly(COPY + "IMG_1.jpg")
  }

  /** Controllo 24, P1: la stessa cartella esiste anche sulla microSD, e quella non e' scelta. Contava solo il percorso. */
  @Test
  fun iDoppioniNonScambianoLaMicroSdPerLaMemoriaInterna() = runBlocking<Unit> {
    // Nessuna delle due e' scelta: resta la piu' vecchia, come sempre.
    val rig = open(setOf(folder(COPY))) { photo(1, "Pictures/Originali/", "originale.jpg"); onCard(4, COPY, "duplicato.jpg", delta = 88_000) }
    val proposal = duplicates(rig).scan().cleanable.single()
    assertThat(proposal.group.copies.any { it.inBackupSource }).isFalse()
    assertThat(proposal.keep?.path).isEqualTo("Pictures/Originali/originale.jpg")
  }

  @Test
  fun iDoppioniTengonoLaCopiaSceltaAncheSeQuellaSullaMicroSdHaLoStessoPercorso() = runBlocking<Unit> {
    val rig = open(setOf(folder(COPY))) { photo(1, COPY); onCard(4, COPY, delta = -60_000) }
    val duplicates = duplicates(rig)
    val plan = duplicates.plan(duplicates.scan().cleanable)
    assertThat(plan.phone.map { it.ref.volume }).containsExactly(CARD)
  }

  // --- L'anello conta le foto, non le righe (controllo 24) -----------------------------------------------------------------------------------------

  @Test
  fun unaFotoInDueRigheContaUnaVoltaNellAnello() = runBlocking<Unit> {
    val rig = open(setOf(BackupSource.Camera, BackupSource.Screenshots)) { photo(1, CAMERA); photo(2, "Pictures/Screenshots/"); photo(3, COPY) }
    withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.Waiting } }
    assertThat(checkNotNull(rig.backup.total.value).noNasCopy).isEqualTo(1)
    rig.round()
    withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.UpToDate } }
    assertThat(checkNotNull(rig.backup.total.value)).isEqualTo(SafetyCounts.ZERO.copy(safe = 1))
  }

  @Test
  fun unaFotoInCodaCheNessunaRigaContaRestaNellAnello() = runBlocking<Unit> {
    val rig = open(setOf(BackupSource.Camera, folder(COPY))) { photo(1, CAMERA) }
    saved(rig)
    // Un'altra foto, letta prima nell'album scelto; poi la copia dell'album se ne va e resta quella della Fotocamera.
    val second = BackupRig.jpeg(tone = 70)
    BackupRig.photo(rig.store, 22, second, taken, COPY, "ultima.jpg")
    BackupRig.photo(rig.store, 11, second, taken, CAMERA, "ultima.jpg")
    rig.readPhone()
    rig.store.remove(BackupRig.PRIMARY, 22)
    rig.readPhone()
    // Non «Al sicuro»; quale altro stato dipende dall'orologio della prova, fermo a mesi fa.
    withTimeout(Attese.TETTO) { rig.backup.status.first { it !is BackupStatus.UpToDate } }
    assertThat(checkNotNull(rig.backup.total.value)).isEqualTo(SafetyCounts.ZERO.copy(safe = 1, noNasCopy = 1))
  }

  @Test
  fun iDoppioniGuardanoIlPercorsoComeLaDomandaDelBackup() = runBlocking<Unit> {
    // Sulla scheda la cartella comincia con uno spazio: il backup non la salva, e resta la copia della Fotocamera anche se e' la piu' recente (controllo 26).
    val name = "IMG-20251010-WA0001.jpg"
    val rig = open { photo(1, CAMERA, name); onCard(4, " $CAMERA", name, delta = -88_000) }
    val duplicates = duplicates(rig)
    val plan = duplicates.plan(duplicates.scan().cleanable)
    assertThat(plan.phone.map { it.ref.volume }).containsExactly(CARD)
  }

  // --- La coda e' cio' che un giro prenderebbe (controllo 24) ------------------------------------------------------------------------------------

  @Test
  fun modificataNellaFotocameraESalvataNonLasciaNienteInCoda() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    val edited = BackupRig.jpeg(tone = 115, width = 660)
    rig.store.rewrite(BackupRig.PRIMARY, 1, edited, taken + 80_000)
    rig.readPhone()
    assertThat(waiting(rig)).isEqualTo(1 to edited.size.toLong())

    repeat(2) { rig.round() }

    assertThat(atHome().map { backend.bytes(TestNas.ADMIN_USER, it)!!.toList() }).containsExactly(edited.toList())
    // Fuori resta la foto di prima della modifica, in una cartella non scelta: un giro non la prende, e la coda non la promette.
    assertThat(waiting(rig)).isEqualTo(0 to 0L)
    withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.UpToDate } }
    assertThat(panel(rig)).isEqualTo(MediaBackupState.NotOnNas(NotOnNasReason.SOURCE_OFF))
  }

  @Test
  fun modificataFuoriDallaFotocameraContaSoloLOriginale() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    rig.store.rewrite(BackupRig.PRIMARY, 2, BackupRig.jpeg(tone = 95, width = 690), taken + 80_000)
    rig.readPhone()
    assertThat(waiting(rig)).isEqualTo(1 to photo.size.toLong())
    withTimeout(Attese.TETTO) { rig.backup.status.first { it is BackupStatus.Waiting } }
    // Il pannello e il tasto dicono la stessa cosa: c'e' ancora un file da mandare.
    assertThat(panel(rig)).isInstanceOf(MediaBackupState.Queued::class.java)
    assertThat(rig.backup.safeguard(only(rig))).isEqualTo(SafeguardStart.STARTED)

    repeat(2) { rig.round() }

    assertThat(atHome().map { backend.bytes(TestNas.ADMIN_USER, it)!!.toList() }).containsExactly(photo.toList())
    assertThat(waiting(rig)).isEqualTo(0 to 0L)
    assertThat(rig.backup.safeguard(only(rig))).isEqualTo(SafeguardStart.NOT_IN_SOURCES)
  }

  @Test
  fun ilTastoSalvaLOriginaleAncheSeLaModificaNonCEPiu() = runBlocking<Unit> {
    val rig = open { photo(1, CAMERA); photo(2, COPY) }
    rig.store.rewrite(BackupRig.PRIMARY, 2, BackupRig.jpeg(tone = 94, width = 721), taken + 97_000)
    rig.readPhone()
    rig.store.remove(BackupRig.PRIMARY, 2)
    rig.readPhone()
    // La versione corrente e' quella modificata, che non c'e' piu'; l'originale nella Fotocamera e' ancora da salvare (controllo 26).
    assertThat(waiting(rig)).isEqualTo(1 to photo.size.toLong())
    assertThat(rig.backup.safeguard(only(rig))).isEqualTo(SafeguardStart.STARTED)
    rig.round()
    assertThat(atHome().map { backend.bytes(TestNas.ADMIN_USER, it)!!.toList() }).containsExactly(photo.toList())
  }

  private fun folder(path: String) = BackupSource.Folder(BackupRig.PRIMARY, path)

  private companion object {
    const val DAY = 24L * 3_600_000L
    const val CAMERA = "DCIM/Camera/"
    const val COPY = "Pictures/Copie/"
    const val CARD = "1a2b-3c4d"
  }
}
