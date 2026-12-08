package dev.pampa.mycloudgallery.core.imaging.decode

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.imaging.nas.NasFileLocation
import dev.pampa.mycloudgallery.core.imaging.nas.NasLocationLookup
import dev.pampa.mycloudgallery.core.imaging.nas.NasMediaOriginalThumbnails
import dev.pampa.mycloudgallery.core.imaging.nas.NasTestSupport.ref
import dev.pampa.mycloudgallery.core.imaging.noop.NoThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.source.ContentThumbnails
import dev.pampa.mycloudgallery.core.imaging.source.PhoneThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.testing.FakeImageOrigin
import dev.pampa.mycloudgallery.core.imaging.viewer.PipelineViewerImageSource
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.nas.testing.InMemoryNasMedia
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GraphicFormatFallbackTest {

  private fun solidBitmap(w: Int = 64, h: Int = 48, color: Int = Color.BLUE): Bitmap =
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

  private class RecordingGraphicDecoder(
    private val bitmap: Bitmap,
  ) : GraphicFormatDecoder {
    val uriCalls = AtomicInteger()
    val bytesCalls = AtomicInteger()

    override fun supports(mime: String?, format: ImageFormat?): Boolean =
      format?.isExtendedGraphic == true || ImageSniffer.isExtendedGraphicMime(mime)

    override suspend fun decodeUri(uri: Uri, mime: String?, maxSidePx: Int, cancel: CancellationSignal): Bitmap {
      uriCalls.incrementAndGet()
      return bitmap
    }

    override suspend fun decodeBytes(
      bytes: ImageBytes,
      mime: String?,
      format: ImageFormat?,
      maxSidePx: Int,
      maxPixels: Long,
      cancel: CancellationSignal,
    ): Bitmap {
      bytesCalls.incrementAndGet()
      return bitmap
    }
  }

  @Test
  fun phoneThumbnailUsaIlRipiegoGraficoQuandoMediaProviderFallisceSuSvgOPr3() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val fallback = RecordingGraphicDecoder(solidBitmap(80, 60))
    val source = PhoneThumbnailSource(
      content = ContentThumbnails { _, _, _ -> throw IOException("formato non gestito") },
      dispatcher = dispatcher,
      graphicFallback = fallback,
    )
    val svgRef = MediaRef.Phone(mediaStoreId = 42L, volume = "external_primary", mime = "image/svg+xml")
    val bitmap = source.load(svgRef, px = 160, cancel = CancellationSignal())
    assertThat(bitmap).isNotNull()
    assertThat(fallback.uriCalls.get()).isEqualTo(1)

    // Un video non chiama mai il ripiego grafico.
    val videoRef = MediaRef.Phone(mediaStoreId = 43L, volume = "external_primary", mime = "video/mp4")
    assertThat(source.load(videoRef, px = 160, cancel = CancellationSignal())).isNull()
    assertThat(fallback.uriCalls.get()).isEqualTo(1)
  }

  @Test
  fun pipelineViewerUsaIlRipiegoGraficoPerSvgEPsdESalvaZoomSpec() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val fallback = RecordingGraphicDecoder(solidBitmap(320, 200))
    val svgBytes = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"320\" height=\"200\"></svg>".toByteArray()
    val ref = MediaRef.Phone(mediaStoreId = 7L, volume = "external_primary", mime = "image/svg+xml")
    val origin = FakeImageOrigin().apply { put(ref, svgBytes) }
    val viewer = PipelineViewerImageSource(
      origin = origin,
      previews = NoThumbnailSource,
      budget = ImagingBudget.forMemoryClass(256),
      dispatchers = object : dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider {
        override val main = dispatcher
        override val io = dispatcher
        override val default = dispatcher
      },
      graphicDecoder = fallback,
    )
    val states = viewer.state(ref, IntSize(1080, 1920)).toList()
    val sharp = states.filterIsInstance<ViewerImageState.Sharp>().single()
    assertThat(sharp.bitmap.width).isEqualTo(320)
    assertThat(sharp.bitmap.height).isEqualTo(200)
    assertThat(fallback.bytesCalls.get()).isEqualTo(1)
    val zoom = viewer.zoomSpec(ref)
    assertThat(zoom).isNotNull()
    assertThat(zoom!!.width).isEqualTo(320)
    assertThat(zoom.height).isEqualTo(200)
    assertThat(zoom.tiled).isFalse()
  }

  @Test
  fun nasOriginalThumbnailsDecodificaSvgConRipiegoMaMaiRaw() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val nas = InMemoryNasMedia().also { it.addShare("test") }
    nas.putFile("test", "logo.svg", NasContent.of("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".toByteArray()))
    nas.putFile("test", "scatto.cr3", NasContent.virtual(size = 5_000_000, seed = 9))
    val fallback = RecordingGraphicDecoder(solidBitmap(120, 120))
    val originals = NasMediaOriginalThumbnails(
      reader = nas.reader,
      locations = object : NasLocationLookup {
        override suspend fun locate(locationId: Long): NasFileLocation? = when (locationId) {
          101L -> NasFileLocation("test", SharePath.parse("logo.svg"))
          102L -> NasFileLocation("test", SharePath.parse("scatto.cr3"))
          else -> null
        }
      },
      dispatcher = dispatcher,
      graphicFallback = fallback,
    )
    val svg = originals.thumbnail(ref(1, mime = "image/svg+xml"), px = 160, cancel = CancellationSignal())
    assertThat(svg).isInstanceOf(ThumbResult.Loaded::class.java)
    assertThat(fallback.bytesCalls.get()).isEqualTo(1)
    // I RAW non vengono mai scaricati dal NAS per le miniature di griglia (D17).
    val cr3 = originals.thumbnail(ref(2, mime = "image/x-canon-cr3"), px = 160, cancel = CancellationSignal())
    assertThat(cr3).isNull()
    assertThat(nas.opens.get()).isEqualTo(1)

    // Anche con MIME assente (`null`), se la firma dei byte e' CR3 il ripiego grafico rifiuta di decodificarlo (D17).
    val cr3Header = byteArrayOf(
      0, 0, 0, 24,
      'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
      'c'.code.toByte(), 'r'.code.toByte(), 'x'.code.toByte(), ' '.code.toByte(),
      0, 0, 0, 0,
      'c'.code.toByte(), 'r'.code.toByte(), 'x'.code.toByte(), ' '.code.toByte(),
      'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
    )
    nas.putFile("test", "senza-mime.raw", NasContent.of(cr3Header))
    val rawNoMime = NasMediaOriginalThumbnails(
      reader = nas.reader,
      locations = object : NasLocationLookup {
        override suspend fun locate(locationId: Long): NasFileLocation = NasFileLocation("test", SharePath.parse("senza-mime.raw"))
      },
      decoder = { _, _, _ -> null },
      dispatcher = dispatcher,
      graphicFallback = fallback,
    )
    assertThat(rawNoMime.thumbnail(ref(3, mime = null), px = 160, cancel = CancellationSignal())).isNull()
    assertThat(fallback.bytesCalls.get()).isEqualTo(1)
  }
}
