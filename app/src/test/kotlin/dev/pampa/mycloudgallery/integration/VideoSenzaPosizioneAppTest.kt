package dev.pampa.mycloudgallery.integration

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.backup.FiveBInputs
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaRewriter
import dev.pampa.mycloudgallery.core.metadata.write.WrittenCheck
import dev.pampa.mycloudgallery.core.metadata.write.WrittenFileCheck
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.SafetyStatus
import java.io.File
import kotlin.time.Duration.Companion.minutes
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
 * 1.1.1, sul grafo vero dell'app: senza `ACCESS_MEDIA_LOCATION` Android consegna i video senza il luogo. Un video non si salva mai cosi': aspetta, la pagina
 * lo dice, e con il permesso si salva intero. Senza il permesso "Libera spazio" non propone niente.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class VideoSenzaPosizioneAppTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val time = TestTime()
  private val backend = TestNas.backend(time)
  private val devices = mutableListOf<TestDevice>()
  private val rigs = mutableListOf<BackupRig>()

  @After
  fun tearDown() {
    rigs.forEach { runBlocking { it.gallery.shutdown() } }
    devices.forEach { it.close() }
  }

  /** Un telefono con una foto vecchia gia' al sicuro sul NAS: la coda e' vuota e la pagina dice «Al sicuro». */
  private suspend fun safeRig(): BackupRig {
    val device = TestDevice(app, File(temp.root, "telefono-${devices.size}"), TestPlatform(time, backend)).also { devices += it }
    device.graph.start()
    device.graph.foundFamily()
    val rig = BackupRig(
      app = app,
      device = device,
      account = TestNas.ADMIN_USER,
      fiveB = { store ->
        FiveBInputs(
          intents = FakePhoneMediaIntents(canTrash = true),
          rewriter = { FakePhoneMediaRewriter(store) },
          fileCheck = { WrittenFileCheck { _, _, _ -> WrittenCheck.VALID } },
          bootCounter = { 1L },
          rowFolders = null,
        )
      },
    ).also { rigs += it }
    BackupRig.photo(rig.store, id = 1, bytes = BackupRig.jpeg(tone = 31), takenAt = time.now() - 60 * 24 * HOUR)
    rig.open()
    rig.chooseFolder("Pixel di prova")
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
    return rig
  }

  private fun video(rig: BackupRig, id: Long, bytes: ByteArray = FakeMediaContent.mp4(9_000, seed = id)): MediaStoreRow {
    val taken = time.now() - HOUR
    return rig.store.put(
      MediaStoreRow(
        volume = BackupRig.PRIMARY, id = id, type = RowType.VIDEO, displayName = "VID_$id.mp4", relativePath = "DCIM/Camera/", mime = "video/mp4",
        size = bytes.size.toLong(), dateModifiedMs = taken + 1_000, dateTakenMs = taken, durationMs = 3_000,
      ),
      bytes,
    )
  }

  private fun location(rig: BackupRig, granted: Boolean) {
    rig.store.mediaLocationGranted = granted
    rig.access.set(PhoneAccess(MediaAccess.FULL, granted, setOf(BackupRig.PRIMARY)))
  }

  private suspend fun BackupGraph.await(predicate: (BackupStatus) -> Boolean): BackupStatus = withTimeout(Attese.TETTO) { status.first(predicate) }

  /** Un video gia' nel catalogo e ancora da salvare: non si carica, e la pagina dice perche'. Con il permesso si salva. */
  @Test
  fun unVideoInCodaAspettaIlPermessoELaPaginaDicePerche() = runBlocking<Unit> {
    val rig = safeRig()
    video(rig, id = 2)
    rig.readPhone()
    location(rig, granted = false)

    val stopped = checkNotNull(rig.round(BackupKind.VIDEOS)) { "il giro non e' partito" }
    assertThat(stopped.last?.done).isEqualTo(0)
    assertThat(stopped.last?.stoppedBy).isEqualTo(RunStop.PHONE)
    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.MEDIA_LOCATION, 0) }

    location(rig, granted = true)
    assertThat(checkNotNull(rig.round(BackupKind.VIDEOS)).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
  }

  /** Un video nuovo non entra nel catalogo: la pagina non dice «Al sicuro» e dice quanti ne aspettano. Con il permesso si salva. */
  @Test
  fun unVideoNuovoSiDiceInAttesaEPoiSiSalva() = runBlocking<Unit> {
    val rig = safeRig()
    location(rig, granted = false)
    video(rig, id = 2)
    rig.readPhone()

    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.MEDIA_LOCATION, 1) }
    assertThat(rig.store.redactedOpenAttempts).isEqualTo(0)

    // Il permesso c'e', la lettura del telefono non ancora: non e' «Al sicuro».
    location(rig, granted = true)
    rig.backup.await { it is BackupStatus.Waiting && it.items == 1 }
    rig.readPhone()
    assertThat(checkNotNull(rig.round(BackupKind.VIDEOS)).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
  }

  /** Senza il permesso il file del telefono non si puo' rileggere: resta dov'e', anche con la copia sul NAS in ordine. */
  @Test
  fun senzaIlPermessoLiberaSpazioNonProponeNiente() = runBlocking<Unit> {
    val rig = safeRig()
    location(rig, granted = false)
    val free = rig.backup.fiveB.freeSpace
    val plan = free.plan(FreeSpaceFilter(excludeRecentDays = 0), false)
    assertThat(plan.itemCount).isEqualTo(1)

    val run = free.verify(plan, TestConfirmations.confirm(plan, rig.backup.clock.monotonicMs()), 5.minutes)

    assertThat(run.dropped.mapKeys { it.key.code }).containsExactly("phone_not_read", 1)
    assertThat(free.nextBatch(run)).isNull()
  }

  // --- Revisione del 23/12: il segno "al sicuro" e l'ultima scelta, sull'app intera ----------------------------------------------------

  /** Un video gia' "al sicuro" di cui il NAS ha un'altra copia: lo stato della 1.1.0 dopo un salvataggio senza il permesso. */
  private suspend fun rigWithDifferentVideo(): Pair<BackupRig, MediaId> {
    val rig = safeRig()
    val saved = FakeMediaContent.mp4(300_000, seed = 2)
    val row = video(rig, id = 2, bytes = saved)
    rig.readPhone()
    assertThat(checkNotNull(rig.round(BackupKind.VIDEOS)).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
    val id = mediaOfRow(rig, 2)
    // I byte veri sono altri, ma solo nel mezzo: testa, coda, dimensione e data sono quelle di prima, e il catalogo non se ne accorge.
    rig.store.put(row, saved.copyOf().also { b -> for (i in 150_000 until 150_018) b[i] = (b[i] + 1).toByte() })
    rig.readPhone()
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.SAFE)
    return rig to id
  }

  private suspend fun mediaOfRow(rig: BackupRig, rowId: Long): MediaId {
    val catalog = rig.gallery.core().catalog
    return catalog.phoneMedia(null, 100).map { it.mediaId }.single { id ->
      catalog.media(id)!!.locations.any { (it.location as? Location.Phone)?.mediaStoreId == rowId && it.isPresent }
    }
  }

  private suspend fun status(rig: BackupRig, id: MediaId): SafetyStatus = rig.gallery.core().catalog.mediaSafety(id)!!.status

  private suspend fun BackupRig.verify(ids: Set<MediaId>): FreeSpaceRun {
    val free = backup.fiveB.freeSpace
    val plan = free.plan(FreeSpaceFilter(selection = ids, excludeRecentDays = 0), true)
    return free.verify(plan, TestConfirmations.confirm(plan, backup.clock.monotonicMs()), 5.minutes)
  }

  @Test
  fun unVideoDiversoDallaCopiaSulNasPerdeIlSegno_eNessunGiroGlieloRida() = runBlocking<Unit> {
    val (rig, id) = rigWithDifferentVideo()
    assertThat(rig.verify(setOf(id)).dropped.mapKeys { it.key.code }).containsExactly("phone_different", 1)
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    // La pagina Backup non dice piu' «Al sicuro»: dice che una copia non coincide.
    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.VERIFY_FAILED, 1) }

    // Il backup e la lettura del telefono non lo rimettono al sicuro; neanche "Riprova", che rilegge il file e lo ritrova diverso.
    rig.readPhone()
    rig.round(BackupKind.VIDEOS)
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    assertThat(rig.backup.retryProblems()).isTrue()
    rig.round(BackupKind.VIDEOS)
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.VERIFY_FAILED, 1) }
  }

  /** Un file che il telefono non lascia leggere: il segno se ne va, e quando si legge di nuovo il backup lo ricontrolla da solo e glielo ridà. */
  @Test
  fun unFileNonLettoPerdeIlSegno_eIlBackupGlieloRidaQuandoLoRilegge() = runBlocking<Unit> {
    val rig = safeRig()
    val id = mediaOfRow(rig, 1)
    rig.store.failingOpens += 1L
    assertThat(rig.verify(setOf(id)).dropped.mapKeys { it.key.code }).containsExactly("phone_not_read", 1)
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)

    rig.store.failingOpens.clear()
    val round = checkNotNull(rig.round()) { "il giro non e' partito" }
    assertThat(round.last?.linked).isEqualTo(1)
    assertThat(status(rig, id)).isEqualTo(SafetyStatus.SAFE)
    rig.backup.await { it is BackupStatus.UpToDate }
  }

  /** [count] foto vecchie gia' "al sicuro": quella di [safeRig] e le altre. */
  private suspend fun rigWithSafePhotos(count: Int): Pair<BackupRig, List<MediaId>> {
    val rig = safeRig()
    (2L..count).forEach { BackupRig.photo(rig.store, it, BackupRig.jpeg(tone = 31 + it.toInt() * 5), takenAt = time.now() - 60 * 24 * HOUR + it * 60_000) }
    rig.readPhone()
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(count - 1)
    rig.backup.await { it is BackupStatus.UpToDate && it.safeCount == count }
    val all = (1L..count).map { mediaOfRow(rig, it) }
    assertThat(all.map { status(rig, it) }.toSet()).containsExactly(SafetyStatus.SAFE)
    return rig to all
  }

  /** Revisione 17: un permesso che manca non dice niente della copia a casa. Prima un tocco su "Libera spazio" toglieva il segno a tutte. */
  @Test
  fun senzaIlPermessoIlSegnoResta_quarantaSuQuaranta() = runBlocking<Unit> {
    val (rig, all) = rigWithSafePhotos(40)
    location(rig, granted = false)
    val run = rig.verify(all.toSet())
    assertThat(run.dropped.mapKeys { it.key.code }).containsExactly("phone_not_read", 40)
    assertThat(rig.backup.fiveB.freeSpace.nextBatch(run)).isNull()
    assertThat(all.count { status(rig, it) == SafetyStatus.SAFE }).isEqualTo(40)

    // Il permesso torna: non c'e' niente da rifare, e "Libera spazio" le propone tutte.
    location(rig, granted = true)
    rig.backup.await { it is BackupStatus.UpToDate && it.safeCount == 40 }
    assertThat(rig.verify(all.toSet()).readyItems).isEqualTo(40)
  }

  /** Lo stesso con l'accesso solo ad alcune foto: quelle non scelte restano sul telefono, e restano "al sicuro". */
  @Test
  fun conLAccessoAdAlcuneFotoIlSegnoResta_dieciSuDieci() = runBlocking<Unit> {
    val (rig, all) = rigWithSafePhotos(10)
    rig.store.setSelection(BackupRig.PRIMARY, (1L..5L).toSet())
    rig.access.set(PhoneAccess(MediaAccess.PARTIAL, true, setOf(BackupRig.PRIMARY)))
    rig.readPhone()
    val run = rig.verify(all.toSet())
    assertThat(run.readyItems).isEqualTo(5)
    assertThat(run.dropped.mapKeys { it.key.code }).containsExactly("phone_not_read", 5)
    assertThat(all.count { status(rig, it) == SafetyStatus.SAFE }).isEqualTo(10)
  }

  /** Un giro pronto per un file, e poi la scelta di un altro: con il diario vero, la pagina di quello nuovo non ritrova il vecchio. */
  @Test
  fun unaSceltaNuovaChiudeIlGiroProntoDiUnAltra() = runBlocking<Unit> {
    val rig = safeRig()
    video(rig, id = 2)
    rig.readPhone()
    rig.round(BackupKind.VIDEOS)
    val photo = mediaOfRow(rig, 1)
    val video = mediaOfRow(rig, 2)
    val free = rig.backup.fiveB.freeSpace
    val runs = rig.backup.fiveB.freeRuns
    val ready = rig.verify(setOf(video))
    assertThat(ready.state).isEqualTo(FreeSpaceRunState.READY)

    assertThat(runs.resumeActive(setOf(photo))).isNull()
    assertThat(free.nextBatch(ready)).isNull()
    val batch = checkNotNull(free.nextBatch(rig.verify(setOf(photo))))
    assertThat(batch.items.map { it.mediaId }).containsExactly(photo)
    // "Annulla" senza sapere quale giro: si chiude quello aperto.
    runs.cancel()
    assertThat(runs.resumeActive()).isNull()
  }

  // --- Revisione 8, punto 2: ogni file diverso del telefono ha la sua copia -------------------------------------------------------------

  /** Tre copie della stessa foto, modificate una per una fra un backup e l'altro: sul NAS vanno tutte, e solo allora la foto e' "al sicuro". */
  @Test
  fun treCopieModificateVannoTutteSulNas() = runBlocking<Unit> {
    val rig = safeRig()
    val taken = time.now() - 50 * 24 * HOUR
    val files = (2L..4L).associateWith { BackupRig.jpeg(tone = 60) }
    files.forEach { (id, bytes) -> BackupRig.photo(rig.store, id, bytes, taken, name = "IMG_7 ($id).jpg") }
    rig.readPhone()
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
    val media = mediaOfRow(rig, 2)
    assertThat(mediaOfRow(rig, 4)).isEqualTo(media)

    val edits = files.keys.associateWith { BackupRig.jpeg(tone = 70 + 20 * it.toInt()) }
    edits.forEach { (id, bytes) ->
      BackupRig.photo(rig.store, id, bytes, taken + id * HOUR, name = "IMG_7 ($id).jpg")
      rig.readPhone()
    }
    assertThat(status(rig, media)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    var rounds = 0
    while (status(rig, media) != SafetyStatus.SAFE && rounds++ < 6) rig.round()

    val saved = filesUnder(backend, TestNas.ADMIN_USER, "Backup").plus(filesUnder(backend, TestNas.ADMIN_USER, "Versioni"))
      .map { backend.bytes(TestNas.ADMIN_USER, it)!!.toList() }
    edits.values.forEach { assertThat(saved).contains(it.toList()) }
    assertThat(saved).contains(files.getValue(2).toList())
    assertThat(status(rig, media)).isEqualTo(SafetyStatus.SAFE)
    // Adesso, e solo adesso, i tre file si possono togliere dal telefono.
    val batch = checkNotNull(rig.backup.fiveB.freeSpace.nextBatch(rig.verify(setOf(media))))
    assertThat(batch.items.map { it.phone.mediaStoreId }).containsExactly(2L, 3L, 4L)
  }

  private companion object {
    const val HOUR = 3_600_000L
  }
}
