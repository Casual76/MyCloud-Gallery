package dev.pampa.mycloudgallery.core.imaging.viewer

import android.graphics.Bitmap
import android.os.CancellationSignal
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.imaging.TestImages
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.imaging.decode.ByteArrayImageBytes
import dev.pampa.mycloudgallery.core.imaging.loader.BitmapPreparer
import dev.pampa.mycloudgallery.core.imaging.viewer.testing.ScriptedNasReader
import dev.pampa.mycloudgallery.core.index.testing.InMemoryReplica
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.nas.testing.InMemoryNasMedia
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.trust.data.SegmentClass
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 5A (Wave 2A), il NAS nel viewer senza doppi download:
 *  - **le pagine vicine (±1) non scaricano mai l'originale** ([ViewerPageRole.NEIGHBOR]): anteprima, e la nitida solo se e' gia' sul telefono
 *    (HQ della replica, originale letto prima);
 *  - **l'anteprima di un media del NAS non legge l'originale** (`ThumbContext.Ahead`): l'originale lo scarica una volta sola la nitida;
 *  - **anteprima e nitida partono insieme**: una nitida lenta non aspetta un'anteprima lenta, e la sequenza resta `Preview → Loading → Sharp`.
 *
 * NAS finto, tempo virtuale, decodifica vera (Robolectric nativo), come `NasViewerImagesTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerNasPagesTest {

  @get:Rule
  val folder = TemporaryFolder()

  private val budget = ImagingBudget.forMemoryClass(256)
  private val screen = IntSize(1080, 2400)

  private val nas = InMemoryNasMedia()
  private lateinit var reader: ScriptedNasReader
  private lateinit var store: NasOriginalStore
  private val locations = HashMap<Long, NasMediaLocation?>()
  private val replica = InMemoryReplica()

  private val original = TestImages.jpeg(TestImages.quadrants(64, 32))
  private val hq = TestImages.jpeg(TestImages.quadrants(48, 24))

  /** Le richieste di anteprima, per contesto: "visibile" vorrebbe dire che la catena potrebbe leggere l'originale dal NAS. */
  private val visiblePreviews = AtomicInteger(0)
  private val aheadPreviews = AtomicInteger(0)
  private var previewDelayMs = 0L

  @Before
  fun setUp() {
    nas.addShare("test")
    reader = ScriptedNasReader(nas.reader)
    store = NasOriginalStore(folder.newFolder("viewer-nas"), maxBytes = 64L shl 20) { Long.MAX_VALUE }
  }

  /** Come `NasThumbnailSource`: con una richiesta "in arrivo" (`Ahead`) dice solo cio' che ha senza rete; qui ha sempre la miniatura. */
  private val previews = object : ThumbnailSource {
    override suspend fun load(ref: MediaRef, px: Int, cancel: CancellationSignal): Bitmap? {
      visiblePreviews.incrementAndGet()
      if (previewDelayMs > 0) delay(previewDelayMs)
      return TestImages.quadrants(16, 8)
    }

    override suspend fun loadResult(ref: MediaRef, px: Int, cancel: CancellationSignal, context: ThumbContext): ThumbResult? {
      if (context.isVisible()) return super.loadResult(ref, px, cancel, context)
      aheadPreviews.incrementAndGet()
      if (previewDelayMs > 0) delay(previewDelayMs)
      return ThumbResult.Loaded(TestImages.quadrants(16, 8), provisional = true)
    }
  }

  private fun TestScope.dispatchers(): DispatcherProvider {
    val dispatcher: CoroutineDispatcher = StandardTestDispatcher(testScheduler)
    return object : DispatcherProvider {
      override val main = dispatcher
      override val io = dispatcher
      override val default = dispatcher
    }
  }

  private fun TestScope.origin() = NasImageOrigin(
    reader = reader,
    locator = { locations[it.locationId] },
    store = store,
    replica = replica,
    link = { false },
    dispatchers = dispatchers(),
    bytesOf = { ByteArrayImageBytes(it.readBytes()) },
  )

  private fun TestScope.viewer(origin: ImageOrigin = origin()) =
    PipelineViewerImageSource(origin, previews, budget, dispatchers(), BitmapPreparer { })

  private fun contentKeyOf(id: Long) = ContentKey("%064x".format(id))

  private suspend fun add(id: Long, withHq: Boolean = false): MediaRef.Nas {
    val path = SharePath.of("Foto", "p$id.jpg")
    nas.putFile("test", path.value, NasContent.of(original))
    val stat = (nas.reader.stat("test", path, Purpose.INTERACTIVE) as NasResult.Ok).value!!
    locations[id] = NasMediaLocation("test", path, original.size.toLong(), stat.stamp, width = 4000, height = 3000)
    if (withHq) replica.putBlob(contentKeyOf(id), SegmentClass.HQ, hq)
    return MediaRef.Nas(locationId = id, contentKey = contentKeyOf(id).short, mime = "image/jpeg")
  }

  private fun kinds(states: List<ViewerImageState>) = states.map { it::class.java.simpleName }

  // --- Le pagine vicine ------------------------------------------------------------------------------------------------

  @Test
  fun unaPaginaVicinaSenzaNienteSulTelefonoNonToccaIlNasESiFermaAllAnteprima() = runTest {
    val ref = add(1)
    val viewer = viewer()

    val states = viewer.state(ref, screen, ViewerPageRole.NEIGHBOR).toList()

    assertThat(kinds(states)).containsExactly("Preview")
    assertThat(reader.opens.get()).isEqualTo(0)
    assertThat(store.count).isEqualTo(0)
    assertThat(viewer.stats.value.deferred).isEqualTo(1)
    assertThat(viewer.stats.value.cancelled).isEqualTo(0)
  }

  @Test
  fun unaPaginaVicinaConLHqDellaReplicaHaLaNitidaSenzaRete() = runTest {
    val ref = add(2, withHq = true)
    val viewer = viewer()

    val states = viewer.state(ref, screen, ViewerPageRole.NEIGHBOR).toList()

    // Niente "Carico l'originale" per una pagina che non lo carica.
    assertThat(kinds(states)).containsExactly("Preview", "Sharp").inOrder()
    assertThat(reader.opens.get()).isEqualTo(0)
  }

  @Test
  fun laPaginaCorrenteScaricaLOriginaleUnaVoltaELaVicinaPoiLoRiusa() = runTest {
    val ref = add(3)
    val viewer = viewer()

    val current = viewer.state(ref, screen, ViewerPageRole.CURRENT).toList()
    assertThat(current.last()).isInstanceOf(ViewerImageState.Sharp::class.java)
    assertThat(reader.opens.get()).isEqualTo(1)

    // La stessa foto torna vicina (si e' andati avanti di una): l'originale e' sul telefono, nessuna nuova lettura.
    val neighbor = viewer.state(ref, screen, ViewerPageRole.NEIGHBOR).toList()
    assertThat(kinds(neighbor)).containsExactly("Preview", "Sharp").inOrder()
    assertThat(reader.opens.get()).isEqualTo(1)
  }

  @Test
  fun laSorgenteSenzaRuoloELaPaginaCorrente() = runTest {
    val ref = add(4)
    val viewer = viewer()

    val states = viewer.state(ref, screen).toList()

    assertThat(kinds(states).first()).isEqualTo("Preview")
    assertThat(states.last()).isInstanceOf(ViewerImageState.Sharp::class.java)
    assertThat(reader.opens.get()).isEqualTo(1)
  }

  // --- Un solo download per media --------------------------------------------------------------------------------------

  @Test
  fun lAnteprimaDiUnMediaDelNasNonChiedeMaiLOriginaleAllaCatenaDelleMiniature() = runTest {
    val ref = add(5)
    val viewer = viewer()

    viewer.state(ref, screen, ViewerPageRole.CURRENT).toList()
    viewer.state(ref, screen, ViewerPageRole.NEIGHBOR).toList()

    // Solo richieste "in arrivo": la catena del NAS non legge l'originale per farne la miniatura (lo fa gia' la nitida).
    assertThat(visiblePreviews.get()).isEqualTo(0)
    assertThat(aheadPreviews.get()).isEqualTo(2)
    assertThat(reader.opens.get()).isEqualTo(1)
  }

  @Test
  fun unaFotoDelTelefonoChiedeLAnteprimaComeSempre() = runTest {
    val phoneOrigin = object : ImageOrigin {
      override suspend fun open(ref: MediaRef): OriginResult = OriginResult.Opened(ByteArrayImageBytes(original))
    }
    val viewer = viewer(phoneOrigin)

    val states = viewer.state(MediaRef.Phone(mediaStoreId = 9, volume = "external_primary", mime = "image/jpeg"), screen).toList()

    assertThat(kinds(states)).containsExactly("Preview", "Loading", "Sharp").inOrder()
    assertThat(visiblePreviews.get()).isEqualTo(1)
    assertThat(aheadPreviews.get()).isEqualTo(0)
  }

  // --- Anteprima e nitida insieme ---------------------------------------------------------------------------------------

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun laNitidaDelNasNonAspettaLAnteprima() = runTest {
    val ref = add(6)
    previewDelayMs = 1_000
    reader.openDelayMs = 2_000
    val viewer = viewer()

    val states = viewer.state(ref, screen, ViewerPageRole.CURRENT).toList()

    assertThat(kinds(states).first()).isEqualTo("Preview")
    assertThat(kinds(states)[1]).isEqualTo("Loading")
    assertThat(states.last()).isInstanceOf(ViewerImageState.Sharp::class.java)
    // In fila sarebbero 1 s di anteprima piu' 2 s di apertura del NAS: insieme, il tempo e' quello della piu' lenta.
    assertThat(testScheduler.currentTime).isLessThan(2_500L)
    assertThat(testScheduler.currentTime).isAtLeast(2_000L)
  }
}
