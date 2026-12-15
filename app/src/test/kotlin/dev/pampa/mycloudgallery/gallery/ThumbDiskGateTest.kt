package dev.pampa.mycloudgallery.gallery

import android.app.Application
import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.cache.DiskThumbFormat
import dev.pampa.mycloudgallery.core.imaging.cache.PhoneThumbDiskCache
import dev.pampa.mycloudgallery.core.imaging.cache.ThumbDiskCodec
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineSnapshot
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-Fix-1 (B1): la cache su disco delle miniature apre solo sulla prima istantanea **viva** della Libreria visibile, dopo aver tolto dal
 * disco i media che non vi compaiono (nascosti o tolti mentre l'app era chiusa); prima non legge, non scrive e non cancella. Poi segue le
 * istantanee (i media usciti perdono i file, una Libreria visibile vuota svuota tutto) e chiude durante ogni «Nascondi» finche' i file non
 * sono spariti. In fondo, che `GalleryGraph` la monti cosi'.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ThumbDiskGateTest {

  /** Codifica finta: solo le misure (i pixel non servono qui). */
  private class SizeOnlyCodec : ThumbDiskCodec {
    override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat {
      DataOutputStream(out).apply {
        writeInt(bitmap.width)
        writeInt(bitmap.height)
        flush()
      }
      return DiskThumbFormat.WEBP
    }

    override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? =
      DataInputStream(file.inputStream()).use { input -> Bitmap.createBitmap(input.readInt(), input.readInt(), Bitmap.Config.ARGB_8888) }
  }

  private val direct = Executor { it.run() }

  private fun id(i: Int) = MediaId(UUID(0L, i.toLong()).toString())

  private fun key(i: Int) = ThumbKey(id(i), 1L, ThumbBucket.M)

  private fun ref(i: Int) = MediaRef.Phone("external_primary", mediaStoreId = 1_000L + i, mime = "image/jpeg")

  private fun bitmap(): Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }

  private fun snap(seq: Long, vararg members: Int): TimelineSnapshot {
    val n = members.size
    return InMemoryTimelineSnapshot(
      seq = seq,
      idMsb = LongArray(n) { 0L },
      idLsb = LongArray(n) { members[it].toLong() },
      sortTime = LongArray(n) { 1_000L * (n - it) },
      localDay = IntArray(n) { 20260101 },
      kinds = ByteArray(n),
      sources = ByteArray(n),
      flags = IntArray(n),
      aspectMilli = IntArray(n) { 1000 },
      durationMs = LongArray(n),
      place = IntArray(n),
      groupSize = IntArray(n) { 1 },
    )
  }

  private fun thumbFiles(directory: File): List<File> =
    directory.listFiles().orEmpty().filter { it.name != PhoneThumbDiskCache.SALT_FILE }

  /** Miniature lasciate su disco da un avvio precedente (quando tutti questi media erano visibili). */
  private fun previousRun(directory: File, vararg members: Int) {
    val writer = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = SizeOnlyCodec(), writer = direct)
    for (i in members) writer.put(key(i), ref(i), bitmap())
    assertThat(thumbFiles(directory)).hasSize(members.size)
  }

  /** Il montaggio di `GalleryGraph`: permesso = cancello aperto e media nella Libreria visibile; fa fede = cancello aperto. */
  private class Rig(directory: File, direct: Executor) {
    val gate = ThumbDiskGate()
    val reconciled = MutableStateFlow(false)
    val visible = MutableStateFlow<TimelineSnapshot?>(null)
    var live: TimelineSnapshot? = null
    var stopped = false
    val disk = PhoneThumbDiskCache(
      directory,
      allowDiskCache = { gate.open && (visible.value?.indexOf(it) ?: -1) >= 0 },
      codec = SizeOnlyCodec(),
      writer = direct,
      authoritative = { gate.open },
    )
  }

  @Test
  fun primaDellIstantaneaVivaNonLeggeNonScriveENonCancella_poiTogliIMediaNonPiuVisibili() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    previousRun(directory, 1, 2, 3)
    val rig = Rig(directory, direct)
    // All'avvio: l'istantanea ricaricata dal disco ha ancora la 1 (nascosta mentre l'app era chiusa) e la 3 (tolta).
    val preloaded = snap(seq = 10, 1, 2, 3)
    rig.visible.value = preloaded
    rig.live = preloaded
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    assertThat(rig.gate.open).isFalse()
    // Chiusa: niente esce, niente si scrive, ma niente si cancella (un "no" detto prima di sapere non e' un "Nascosto").
    assertThat(rig.disk.get(key(2), ref(2))).isNull()
    rig.disk.put(key(4), ref(4), bitmap())
    assertThat(thumbFiles(directory)).hasSize(3)

    // Il repository si riconcilia col catalogo: l'istantanea viva ha solo la 2. La vista visibile e' ancora indietro di un giro.
    val liveSnapshot = snap(seq = 12, 2)
    rig.live = liveSnapshot
    rig.reconciled.value = true
    assertThat(rig.gate.open).isFalse()
    assertThat(thumbFiles(directory)).hasSize(3)

    // La vista visibile la raggiunge: si tolgono i media non piu' visibili e solo allora si apre.
    rig.visible.value = liveSnapshot
    assertThat(rig.gate.open).isTrue()
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(rig.disk.get(key(1), ref(1))).isNull()
    assertThat(rig.disk.get(key(3), ref(3))).isNull()
    assertThat(rig.disk.get(key(2), ref(2))).isNotNull()
  }

  @Test
  fun unaLibreriaVisibileVuotaSvuotaTutto() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    previousRun(directory, 1, 2)
    val rig = Rig(directory, direct)
    // Accesso parziale o revocato: la Libreria visibile e' "niente" anche se il repository ha un'istantanea.
    rig.live = snap(seq = 3, 1, 2)
    rig.visible.value = null
    rig.reconciled.value = true
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    assertThat(thumbFiles(directory)).isEmpty()
    rig.disk.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).isEmpty()
  }

  @Test
  fun aOgniIstantaneaIMediaUscitiPerdonoIFile_eIlVuotoSvuota() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    val rig = Rig(directory, direct)
    val first = snap(seq = 1, 1, 2, 3)
    rig.live = first
    rig.visible.value = first
    rig.reconciled.value = true
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    assertThat(rig.gate.open).isTrue()
    for (i in 1..3) rig.disk.put(key(i), ref(i), bitmap())
    assertThat(thumbFiles(directory)).hasSize(3)

    // La 1 esce dalla Libreria visibile (nascosta altrove, cestinata, fuori selezione): via i suoi file.
    rig.visible.value = snap(seq = 2, 2, 3)
    assertThat(thumbFiles(directory)).hasSize(2)
    assertThat(rig.disk.get(key(1), ref(1))).isNull()
    assertThat(rig.disk.get(key(2), ref(2))).isNotNull()

    // Poi la Libreria visibile diventa "niente": via tutto.
    rig.visible.value = null
    assertThat(thumbFiles(directory)).isEmpty()
  }

  @Test
  fun duranteUnNascondiIlCancelloEChiusoFinoAiFileTolti_ancheSeLaScritturaFallisce() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    val rig = Rig(directory, direct)
    val first = snap(seq = 1, 1, 2)
    rig.live = first
    rig.visible.value = first
    rig.reconciled.value = true
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    rig.disk.put(key(1), ref(1), bitmap())
    rig.disk.put(key(2), ref(2), bitmap())

    rig.gate.hiding(evict = { rig.disk.evict(id(1)) }) {
      // La foto esce dalla Libreria qui dentro: chiuso, niente si legge (nemmeno la 2) e niente si scrive.
      assertThat(rig.gate.open).isFalse()
      assertThat(rig.disk.get(key(2), ref(2))).isNull()
      rig.disk.put(key(1), ref(1), bitmap())
    }
    assertThat(rig.gate.open).isTrue()
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(rig.disk.get(key(2), ref(2))).isNotNull()

    // Una scrittura fallita: i file si tolgono lo stesso e il cancello riapre.
    val failure = runCatching { rig.gate.hiding(evict = { rig.disk.evict(id(2)) }) { error("catalogo non scritto") } }
    assertThat(failure.isFailure).isTrue()
    assertThat(rig.gate.open).isTrue()
    assertThat(thumbFiles(directory)).isEmpty()
  }

  @Test
  fun galleryGraphMontaIlCancelloSullaLibreriaVisibile() {
    val gallery = File("../app/src/main/kotlin/dev/pampa/mycloudgallery/gallery/GalleryGraph.kt").readText()
    assertThat(gallery).contains("allowDiskCache = ::isPublicMedia, authoritative = ::thumbDiskAuthoritative")
    assertThat(gallery).contains("thumbDiskGate.follow(phoneThumbDisk, repository.reconciled, visibleTimeline.snapshot, live = { repository.snapshot.value }")
    assertThat(gallery).contains("!retired && thumbDiskGate.open && analysisVisibility.canResolve()")
    // Il permesso legge la Libreria visibile (accesso parziale e selezione compresi), non solo il repository.
    val isPublic = gallery.substringAfter("private fun isPublicMedia(").substringBefore("\n  }\n")
    assertThat(isPublic).contains("visibleTimeline.snapshot.value")
    assertThat(isPublic).contains("thumbDiskAuthoritative()")
    // «Nascondi» locale chiude il cancello prima della scrittura, espande i compagni di gruppo, toglie dall'istantanea e svuota i file
    // (o tutta la cache se fallisce); lo stesso per il «Nascondi» remoto da `CatalogPersonalProjection`. Lo spegnimento chiude la cache per sempre.
    assertThat(gallery).contains("core.timelineSource.withGroupMates(ids)")
    assertThat(gallery).contains("if (toEvict != null) toEvict.forEach(phoneThumbDisk::evict) else phoneThumbDisk.clear()")
    assertThat(gallery).contains("thumbDiskGate.rearm(phoneThumbDisk)")
    assertThat(gallery).contains("if (postExpandFailed) albumCoverCrops.clearAll() else affected.forEach(albumCoverCrops::clearMedia)")
    assertThat(gallery).contains("onRemoteHiding = { targets, write -> guardRemoteHide(targets, write) }")
    assertThat(gallery).contains("internal suspend fun guardRemoteHide(")
    assertThat(gallery).contains("phoneThumbDisk.close()")
    val nasGraph = File("../app/src/main/kotlin/dev/pampa/mycloudgallery/nas/NasGraph.kt").readText()
    assertThat(nasGraph).contains("onRemoteHiding = onRemoteHiding")
    val nasOrganizer = File("../app/src/main/kotlin/dev/pampa/mycloudgallery/nas/NasOrganizer.kt").readText()
    assertThat(nasOrganizer).contains("CatalogPersonalProjection(catalog, database, onHiding = onRemoteHiding)")
  }

  /** B1: `rearm` chiude il cancello, svuota il disco e resta chiuso finche' non arriva una nuova istantanea viva riconciliata. */
  @Test
  fun rearmChiudeIlCancelloSvuotaIlDiscoERiapreSoloSulProssimoSnapshotVivo() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    val rig = Rig(directory, direct)
    val first = snap(seq = 1, 1, 2)
    rig.live = first
    rig.visible.value = first
    rig.reconciled.value = true
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    assertThat(rig.gate.open).isTrue()
    rig.disk.put(key(1), ref(1), bitmap())
    rig.disk.put(key(2), ref(2), bitmap())
    assertThat(thumbFiles(directory)).hasSize(2)

    rig.gate.rearm(rig.disk)
    assertThat(rig.gate.open).isFalse()
    assertThat(thumbFiles(directory)).isEmpty()
    rig.disk.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).isEmpty()

    // Un nuovo snapshot vivo senza il media 1 riapre il cancello solo dopo la riconciliazione.
    val second = snap(seq = 2, 2)
    rig.live = second
    rig.visible.value = second
    assertThat(rig.gate.open).isTrue()
    rig.disk.put(key(2), ref(2), bitmap())
    assertThat(rig.disk.get(key(2), ref(2))).isNotNull()
  }

  /**
   * B1: se `rearm(disk)` interviene **mentre** `follow()` sta riconciliando uno snapshot vecchio, quella riconciliazione viene invalidata
   * atomicamente (`rearmEpoch`) e NON imposta `ready = true` sul vecchio snapshot; il cancello riapre solo sul successivo snapshot vivo.
   */
  @Test
  fun rearmDuranteReconcileAllowedImpedisceLaRiaperturaSulVecchioSnapshot() = runTest {
    val directory = createTempDirectory("phone-thumbs").toFile()
    previousRun(directory, 1, 2)
    val rig = Rig(directory, direct)
    val base = snap(seq = 1, 1, 2)
    var rearmed = false
    val racingSnapshot = object : TimelineSnapshot by base {
      override fun idAt(index: Int): MediaId {
        if (!rearmed) {
          rearmed = true
          // Simula `rearm()` chiamato concorrentemente durante `disk.reconcileAllowed(...)`.
          rig.gate.rearm(rig.disk)
        }
        return base.idAt(index)
      }
    }
    rig.live = racingSnapshot
    rig.visible.value = racingSnapshot
    rig.reconciled.value = true
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      rig.gate.follow(rig.disk, rig.reconciled, rig.visible, live = { rig.live }, stopped = { rig.stopped })
    }
    assertThat(rearmed).isTrue()
    // Il cancello resta chiuso sullo snapshot vecchio e il disco e' vuoto.
    assertThat(rig.gate.open).isFalse()
    assertThat(thumbFiles(directory)).isEmpty()

    // Solo uno snapshot successivo apre davvero il cancello.
    val fresh = snap(seq = 2, 2)
    rig.live = fresh
    rig.visible.value = fresh
    assertThat(rig.gate.open).isTrue()
    rig.disk.put(key(2), ref(2), bitmap())
    assertThat(rig.disk.get(key(2), ref(2))).isNotNull()
  }
}
