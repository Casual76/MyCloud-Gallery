package dev.pampa.mycloudgallery.feature.viewer

import android.app.Application
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.viewer.NasMediaLocation
import dev.pampa.mycloudgallery.core.imaging.viewer.NasMediaLocator
import dev.pampa.mycloudgallery.core.imaging.viewer.testing.ScriptedNasReader
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.nas.testing.InMemoryNasMedia
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import dev.pampa.mycloudgallery.feature.viewer.video.NasVideoDataSource
import dev.pampa.mycloudgallery.feature.viewer.video.NasVideoHandles
import dev.pampa.mycloudgallery.feature.viewer.video.NasVideoRangeCache
import dev.pampa.mycloudgallery.feature.viewer.video.NasVideoSource
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 5A (Wave 2A): i video del NAS senza riaperture inutili. ExoPlayer chiude e riapre il suo `DataSource` a ogni salto: per un MP4 con l'indice
 * (`moov`) in fondo sono tre aperture di fila (la testa, l'indice, i fotogrammi). Con il parcheggio di [NasVideoSource]:
 *  - l'handle SMB si apre **una volta** per video, e si chiude quando il lettore cambia video o si ferma ([NasVideoSource.releaseIdle]);
 *  - la testa e la coda del file gia' lette tornano dalla memoria (nessuna lettura dal NAS), con un budget piccolo;
 *  - un'apertura parcheggiata che non risponde piu' si sostituisce con una nuova, una volta;
 *  - i byte che il lettore riceve sono sempre quelli del file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(UnstableApi::class)
class NasVideoHandlesTest {

  private val nas = InMemoryNasMedia()
  private lateinit var reader: ScriptedNasReader
  private val ref = MediaRef.Nas(locationId = 7, contentKey = 77, mime = "video/mp4")
  private val size = 3_000_000L
  private val path = SharePath.of("Video", "clip.mp4")
  private lateinit var video: NasVideoSource

  @Before
  fun setUp() {
    nas.addShare("test")
    reader = ScriptedNasReader(nas.reader)
    nas.putFile("test", path.value, NasContent.virtual(size, seed = 9))
    video = NasVideoSource(reader, { if (it.locationId == 7L) NasMediaLocation("test", path, size) else null }, link = { false })
  }

  private val file: ByteArray get() = nas.bytes("test", "Video/clip.mp4")!!

  private fun source(): NasVideoDataSource = video.newDataSource(video.playbackSource(ref))

  private fun spec(position: Long, length: Long = C.LENGTH_UNSET.toLong()): DataSpec =
    DataSpec.Builder().setUri(video.playbackSource(ref).uri).setPosition(position).setLength(length).build()

  /** Legge [count] byte dalla posizione aperta. */
  private fun NasVideoDataSource.take(count: Int): ByteArray {
    val out = ByteArray(count)
    var done = 0
    while (done < count) {
      val n = read(out, done, count - done)
      if (n == C.RESULT_END_OF_INPUT) break
      done += n
    }
    return out.copyOf(done)
  }

  private fun slice(from: Long, count: Int) = file.copyOfRange(from.toInt(), from.toInt() + count)

  // --- Un'apertura per video ------------------------------------------------------------------------------------------

  @Test
  fun laTestaLIndiceInFondoEIFotogrammiUsanoUnaSolaApertura() {
    val ds = source()

    // 1. La testa (`ftyp`, l'intestazione di `mdat`): l'estrattore scopre che l'indice e' in fondo e chiede un salto.
    ds.open(spec(0))
    assertThat(ds.take(40)).isEqualTo(slice(0, 40))
    ds.close()
    // 2. L'indice in fondo.
    val moovAt = size - 200_000
    ds.open(spec(moovAt))
    assertThat(ds.take(200_000)).isEqualTo(slice(moovAt, 200_000))
    ds.close()
    // 3. I fotogrammi, dall'inizio di `mdat`.
    ds.open(spec(40))
    assertThat(ds.take(100_000)).isEqualTo(slice(40, 100_000))
    ds.close()

    assertThat(reader.opens.get()).isEqualTo(1)
    assertThat(ds.handlesOpened).isEqualTo(1)
    // L'apertura aspetta parcheggiata per il prossimo salto, finche' il lettore non la libera.
    assertThat(reader.openFiles.get()).isEqualTo(1)
    assertThat(video.idleHandles).isEqualTo(1)
    video.releaseIdle()
    assertThat(reader.openFiles.get()).isEqualTo(0)
    assertThat(video.idleHandles).isEqualTo(0)
  }

  @Test
  fun laTestaGiaLettaTornaDallaMemoriaSenzaLeggereDalNas() {
    val ds = source()
    ds.open(spec(0))
    ds.take(1_000)
    ds.close()
    val readsAfterHead = reader.reads.get()
    val requestedAfterHead = ds.bytesRequested

    // Riaperta all'inizio dei fotogrammi (o per "Rivedi"): il primo blocco e' gia' in memoria.
    ds.open(spec(40))
    val bytes = ds.take(100_000)
    ds.close()

    assertThat(bytes).isEqualTo(slice(40, 100_000))
    assertThat(reader.reads.get()).isEqualTo(readsAfterHead)
    assertThat(ds.bytesRequested).isEqualTo(requestedAfterHead)
    assertThat(ds.cacheHits).isAtLeast(1)
    video.releaseIdle()
  }

  @Test
  fun lIndiceInFondoGiaLettoTornaDallaMemoria() {
    val ds = source()
    val moovAt = size - 300_000
    ds.open(spec(moovAt))
    val first = ds.take(300_000)
    ds.close()
    val readsAfterMoov = reader.reads.get()

    // ExoPlayer rilegge l'indice (una nuova preparazione, un salto in fondo): dalla memoria.
    ds.open(spec(moovAt))
    val again = ds.take(300_000)
    ds.close()

    assertThat(first).isEqualTo(slice(moovAt, 300_000))
    assertThat(again).isEqualTo(first)
    assertThat(reader.reads.get()).isEqualTo(readsAfterMoov)
    video.releaseIdle()
  }

  @Test
  fun unaltroVideoNonPrendeLApertura_EIlParcheggioHaUnLimite() {
    val handles = NasVideoHandles(maxIdle = 2)
    val other = MediaRef.Nas(locationId = 8, contentKey = 88, mime = "video/mp4")
    nas.putFile("test", "Video/altro.mp4", NasContent.virtual(500_000, seed = 3))
    val locator = NasMediaLocator { r ->
      when (r.locationId) {
        7L -> NasMediaLocation("test", path, size)
        8L -> NasMediaLocation("test", SharePath.of("Video", "altro.mp4"), 500_000)
        else -> null
      }
    }
    fun ds(r: MediaRef.Nas) = NasVideoDataSource(r, Uri.parse("nasmedia://v/${r.locationId}.mp4"), reader, locator, handles = handles)
    fun specOf(r: MediaRef.Nas) = DataSpec.Builder().setUri(Uri.parse("nasmedia://v/${r.locationId}.mp4")).setPosition(0).build()

    val first = ds(ref)
    first.open(specOf(ref))
    first.take(10)
    first.close()
    // Un video diverso apre il suo file: l'apertura del primo non si condivide.
    val second = ds(other)
    second.open(specOf(other))
    second.take(10)
    second.close()
    assertThat(reader.opens.get()).isEqualTo(2)
    assertThat(handles.idleCount).isEqualTo(2)

    // Un terzo parcheggio (un'altra apertura dello stesso video) fa chiudere la piu' vecchia.
    val third = ds(ref)
    val fourth = ds(ref)
    third.open(specOf(ref))
    fourth.open(specOf(ref))
    third.close()
    fourth.close()
    assertThat(handles.idleCount).isEqualTo(2)
    assertThat(reader.openFiles.get()).isEqualTo(2)

    handles.releaseAll()
    assertThat(reader.openFiles.get()).isEqualTo(0)
  }

  @Test
  fun unAperturaParcheggiataCheNonRispondePiuSiSostituisceUnaVolta() {
    val ds = source()
    ds.open(spec(0))
    ds.take(1_000)
    ds.close()

    // La sessione SMB e' caduta mentre l'apertura era parcheggiata: la prima lettura fallisce. Il file nuovo risponde.
    reader.failReadsAfterBytes = 1_000
    ds.open(spec(1_000_000))
    val bytes = ds.take(50_000)
    ds.close()

    assertThat(bytes).isEqualTo(slice(1_000_000, 50_000))
    assertThat(reader.opens.get()).isEqualTo(2)
    // La vecchia si e' chiusa, la nuova e' parcheggiata.
    assertThat(reader.openFiles.get()).isEqualTo(1)
    video.releaseIdle()
    assertThat(reader.openFiles.get()).isEqualTo(0)
  }

  /**
   * Review Wave 2 (M5): il lettore si chiude (o cambia video) mentre un caricamento e' ancora aperto. `releaseIdle` arriva prima del `close` del
   * `DataSource`, che Media3 fa piu' tardi sul suo thread: l'apertura non deve restare parcheggiata (handle SMB e cache vivi fino al video dopo).
   */
  @Test
  fun unCaricamentoChiusoDopoIlRilascioDelLettoreNonRestaParcheggiato() {
    val ds = source()
    ds.open(spec(0))
    ds.take(1_000)
    // Il lettore si libera: `releaseIdle` subito, il `close` del caricamento dopo.
    video.releaseIdle()
    ds.close()

    assertThat(video.idleHandles).isEqualTo(0)
    assertThat(reader.openFiles.get()).isEqualTo(0)

    // Un caricamento aperto dopo il rilascio torna a parcheggiare come sempre.
    ds.open(spec(0))
    ds.take(10)
    ds.close()
    assertThat(video.idleHandles).isEqualTo(1)
    video.releaseIdle()
    assertThat(reader.openFiles.get()).isEqualTo(0)
  }

  @Test
  fun senzaParcheggioIlDataSourceSiComportaComePrima() {
    val ds = NasVideoDataSource(ref, Uri.parse("nasmedia://v/7.mp4"), reader, { NasMediaLocation("test", path, size) })
    ds.open(DataSpec.Builder().setUri(Uri.parse("nasmedia://v/7.mp4")).setPosition(0).build())
    ds.take(10)
    ds.close()
    ds.open(DataSpec.Builder().setUri(Uri.parse("nasmedia://v/7.mp4")).setPosition(0).build())
    ds.take(10)
    ds.close()

    assertThat(reader.opens.get()).isEqualTo(2)
    assertThat(reader.openFiles.get()).isEqualTo(0)
    assertThat(ds.cacheHits).isEqualTo(0)
  }

  // --- La cache della testa e della coda -------------------------------------------------------------------------------

  @Test
  fun laCacheTieneSoloTestaECodaNelSuoBudget() {
    val cache = NasVideoRangeCache(headBudget = 100, tailBudget = 50)
    val fileSize = 1_000L
    val data = ByteArray(fileSize.toInt()) { (it % 251).toByte() }
    fun offer(offset: Long, length: Int) = cache.offer(offset, data, offset.toInt(), length, fileSize)
    fun cached(offset: Long, length: Int): ByteArray? {
      val out = ByteArray(length)
      val n = cache.read(offset, out, 0, length)
      return if (n == 0) null else out.copyOf(n)
    }

    // La testa: si tiene fino al budget, anche da un blocco piu' grande.
    offer(0, 300)
    assertThat(cached(10, 20)).isEqualTo(data.copyOfRange(10, 30))
    assertThat(cached(90, 50)).isEqualTo(data.copyOfRange(90, 100))
    assertThat(cached(100, 10)).isNull()
    // Il mezzo del file non si tiene.
    offer(400, 100)
    assertThat(cached(400, 10)).isNull()
    // La coda: due blocchi contigui negli ultimi 50 byte.
    offer(950, 20)
    offer(970, 30)
    assertThat(cached(955, 40)).isEqualTo(data.copyOfRange(955, 995))
    assertThat(cached(990, 100)).isEqualTo(data.copyOfRange(990, 1000))
    assertThat(cache.bytes).isEqualTo(100 + 50)

    cache.clear()
    assertThat(cache.bytes).isEqualTo(0)
    assertThat(cached(0, 10)).isNull()
    assertThat(cached(960, 10)).isNull()
  }

  @Test
  fun unFilePiccoloStaTuttoNellaTestaSenzaDoppioni() {
    val cache = NasVideoRangeCache(headBudget = 100, tailBudget = 50)
    val data = ByteArray(80) { it.toByte() }

    cache.offer(0, data, 0, 80, fileSize = 80)

    assertThat(cache.bytes).isEqualTo(80)
    val out = ByteArray(80)
    assertThat(cache.read(0, out, 0, 80)).isEqualTo(80)
    assertThat(out).isEqualTo(data)
  }

  @Test
  fun ilBudgetDellaCacheEPiccolo() {
    assertThat(NasVideoRangeCache.HEAD_BYTES + NasVideoRangeCache.TAIL_BYTES).isAtMost(1024 * 1024)
    assertThat(NasVideoHandles.MAX_IDLE).isAtMost(2)
  }
}
