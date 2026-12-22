package dev.pampa.mycloudgallery.core.backup.free

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneDenied
import dev.pampa.mycloudgallery.core.backup.contract.PhoneFile
import dev.pampa.mycloudgallery.core.backup.contract.PhoneOpen
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import java.io.IOException
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Revisione del 21/12, P1: **il file del telefono si rilegge prima di proporlo ad Android**. Senza il permesso della posizione Android consegna un video con
 * il luogo cancellato, alla stessa dimensione e alla stessa data: fino alla 1.1.0 il catalogo ne ha tenuto l'impronta e sul NAS e' finita quella copia,
 * "verificata". Nel dubbio il file resta sul telefono, e il NAS non si tocca mai.
 */
class VideoSenzaLuogoRev2112Test {

  private val bench = FreeSpaceBench()

  /** I byte veri: come quelli salvati, tranne il luogo. Dimensione, data e generazione della riga non cambiano. */
  private fun withPlace(made: FreeSpaceBench.Made): ByteArray =
    made.data.getValue(made.current).copyOf().also { b -> for (i in PLACE) b[i] = (b[i] + 1).toByte() }

  /** Un media salvato quando il permesso mancava: catalogo e NAS hanno i byte senza luogo, sul telefono c'e' il file completo. */
  private fun savedWithoutPlace(kind: MediaKind = MediaKind.VIDEO): FreeSpaceBench.Made =
    bench.safe(size = 9_000, kind = kind).also { bench.phone.growSilently(it.phoneId!!, NasContent.of(withPlace(it))) }

  private fun onPhone(made: FreeSpaceBench.Made): Boolean = bench.phone.ref(made.phoneId!!) != null

  // --- Le prove del revisore (rev1) ----------------------------------------------------------------------------------------------

  @Test
  fun liberaSpazioNonOffreUnVideoCheSulNasESenzaLuogo() = runTest {
    val video = savedWithoutPlace()
    val run = bench.start()
    assertWithMessage("il cestino riceve l'unico originale completo").that(bench.space.nextBatch(run)?.items.orEmpty()).isEmpty()
    assertThat(run.dropped).containsExactly(FreeSpaceExclusion.PHONE_DIFFERENT, 1)
    assertThat(onPhone(video)).isTrue()
  }

  @Test
  fun liberaSubitoNonOffreUnVideoCheSulNasESenzaLuogo() = runTest {
    savedWithoutPlace()
    assertThat(bench.space.nextBatch(bench.start(permanent = true))?.items.orEmpty()).isEmpty()
  }

  // --- Le altre strade e gli altri media -----------------------------------------------------------------------------------------

  @Test
  fun eliminaSoloDalTelefonoNonToglieUnVideoCheSulNasESenzaLuogo() = runTest {
    val video = savedWithoutPlace()
    val filter = bench.space.assessPhoneOnly(setOf(video.id)).freeFilter!!
    assertThat(bench.space.nextBatch(bench.start(filter))?.items.orEmpty()).isEmpty()
  }

  @Test
  fun unaFotoDiversaDallaCopiaSulNasRestaSulTelefono() = runTest {
    savedWithoutPlace(MediaKind.PHOTO)
    assertThat(bench.space.nextBatch(bench.start())?.items.orEmpty()).isEmpty()
  }

  @Test
  fun ilRestoDelGiroSiLibera() = runTest {
    val broken = savedWithoutPlace()
    val good = bench.safe(size = 9_000, kind = MediaKind.VIDEO)
    val done = bench.freeAll(bench.start())
    assertThat(bench.removed.map { it.mediaStoreId }).containsExactly(good.phoneId)
    assertThat(done.dropped).containsExactly(FreeSpaceExclusion.PHONE_DIFFERENT, 1)
    assertThat(onPhone(broken)).isTrue()
  }

  // --- Permesso, lettura, interruzione -------------------------------------------------------------------------------------------

  /** Il telefono com'e' senza `ACCESS_MEDIA_LOCATION`: la riga si vede, i byte veri no. */
  private fun withoutLocationPermission() {
    bench.phoneBytes = { real ->
      object : PhoneBytes by real {
        override suspend fun open(ref: PhoneRef): PhoneOpen = PhoneOpen.Denied(PhoneDenied.MEDIA_LOCATION)
      }
    }
    bench.restart()
  }

  @Test
  fun senzaIlPermessoDellaPosizioneNienteEsceDalTelefono() = runTest {
    val video = bench.safe(kind = MediaKind.VIDEO)
    val photo = bench.safe()
    withoutLocationPermission()
    val run = bench.start()
    assertThat(bench.space.nextBatch(run)?.items.orEmpty()).isEmpty()
    assertThat(run.dropped).containsExactly(FreeSpaceExclusion.PHONE_NOT_READ, 2)
    assertThat(onPhone(video) && onPhone(photo)).isTrue()
  }

  @Test
  fun unFileCheNonSiLeggeRestaSulTelefono() = runTest {
    bench.safe(kind = MediaKind.VIDEO)
    bench.phoneBytes = { real ->
      object : PhoneBytes by real {
        override suspend fun open(ref: PhoneRef): PhoneOpen = when (val opened = real.open(ref)) {
          is PhoneOpen.Opened -> PhoneOpen.Opened(PhoneFile(Broken(opened.file.bytes), opened.file.stamp))
          else -> opened
        }
      }
    }
    bench.restart()
    val run = bench.start()
    assertThat(bench.space.nextBatch(run)?.items.orEmpty()).isEmpty()
    assertThat(run.dropped).containsExactly(FreeSpaceExclusion.PHONE_NOT_READ, 1)
  }

  private class Broken(private val real: MediaBytes) : MediaBytes by real {
    override suspend fun read(range: LongRange): ByteArray = throw IOException("memoria rovinata")
  }

  @Test
  fun laRiletturaSiInterrompe_eIlGiroRiprendeDaDovEra() = runTest {
    val made = List(3) { bench.safe(kind = MediaKind.VIDEO) }
    val reading = CompletableDeferred<Unit>()
    var opened = 0
    bench.phoneBytes = { real ->
      object : PhoneBytes by real {
        override suspend fun open(ref: PhoneRef): PhoneOpen {
          if (++opened == 2) {
            reading.complete(Unit)
            awaitCancellation()
          }
          return real.open(ref)
        }
      }
    }
    bench.restart()
    val (plan, confirmation) = bench.confirmed()
    val work = launch { bench.space.verify(plan, confirmation, 1.hours) }
    reading.await()
    work.cancelAndJoin()
    val states = bench.diary.everything().map { it.second }
    assertThat(states.count { it.state == FreeItemState.VERIFIED && it.phoneRead }).isEqualTo(1)
    assertThat(states.count { it.state == FreeItemState.PLANNED }).isEqualTo(2)

    val run = bench.space.resume(bench.handle(bench.diary.runs().single()), 1.hours)
    assertThat(run.state).isEqualTo(FreeSpaceRunState.READY)
    // Il file gia' riletto non si rilegge: due aperture prima, le due che mancavano dopo.
    assertThat(opened).isEqualTo(4)
    assertThat(bench.freeAll(run).freedItems).isEqualTo(made.size)
  }

  /** Un giro lasciato pronto dalla 1.1.0, che non rileggeva il telefono: non arriva al dialogo, si rifa' dal piano. */
  @Test
  fun unGiroProntoDiPrimaNonSiConsegna() = runTest {
    val video = bench.safe(size = 9_000, kind = MediaKind.VIDEO)
    val run = bench.start()
    val record = bench.diary.run(run.id)!!
    bench.diary.update(record, bench.diary.items(run.id).map { it.copy(phoneRead = false) })
    bench.phone.growSilently(video.phoneId!!, NasContent.of(withPlace(video)))
    bench.restart()
    assertThat(bench.space.nextBatch(run)).isNull()
    assertThat(bench.refresh(run).dropped).containsExactly(FreeSpaceExclusion.NOT_VERIFIED, 1)
    assertThat(onPhone(video)).isTrue()
  }

  private companion object {
    val PLACE = 4_000 until 4_018
  }
}
