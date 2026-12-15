package dev.pampa.mycloudgallery.core.imaging.loader

import android.graphics.Bitmap
import android.graphics.Color
import android.os.CancellationSignal
import androidx.compose.ui.graphics.asAndroidBitmap
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 5B (fascia bassa): con `ImagingBudget.compactOpaqueThumbnails` il caricatore mette in cache le miniature opache in `RGB_565`, le
 * prepara per la GPU in quella forma e conta nel budget i loro byte veri (`allocationByteCount`); le miniature con trasparenza restano in
 * `ARGB_8888`. Wave A2: si compatta su ogni telefono, ma il bucket L solo in fascia bassa.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipelineThumbnailLoaderCompactTest {

  private val gib = 1L shl 30

  /** Pari = opaca (come un JPEG), dispari = con trasparenza (come un PNG). */
  private class Source : ThumbnailSource {
    override suspend fun load(ref: MediaRef, px: Int, cancel: CancellationSignal): Bitmap {
      val seed = (ref as MediaRef.Synthetic).seed
      return Bitmap.createBitmap(px, px * 3 / 4, Bitmap.Config.ARGB_8888).apply {
        if (seed % 2 == 0L) {
          eraseColor(Color.rgb(30, 90, 150))
          setHasAlpha(false)
        } else {
          eraseColor(Color.argb(100, 30, 90, 150))
          setHasAlpha(true)
        }
      }
    }
  }

  private fun request(index: Int, bucket: ThumbBucket = ThumbBucket.SM): ThumbRequest = ThumbRequest(
    ThumbKey(MediaId("00000000-0000-4000-8000-%012d".format(index)), versionKey = 1, bucket = bucket),
    MediaRef.Synthetic(seed = index.toLong(), width = 400, height = 300),
  )

  private fun TestScope.loader(budget: ImagingBudget, prepared: MutableList<Bitmap>): PipelineThumbnailLoader {
    val dispatcher: CoroutineDispatcher = StandardTestDispatcher(testScheduler)
    val dispatchers = object : DispatcherProvider {
      override val main = dispatcher
      override val io = dispatcher
      override val default = dispatcher
    }
    return PipelineThumbnailLoader(
      source = Source(),
      budget = budget,
      dispatchers = dispatchers,
      scope = CoroutineScope(SupervisorJob() + dispatcher),
      preparer = BitmapPreparer { prepared += it },
      clockMs = { currentTime },
    )
  }

  @Test
  fun suUnTelefonoDaQuattroGbLaMiniaturaOpacaEntraInRgb565EContaMetaDeiByte() = runTest {
    val prepared = CopyOnWriteArrayList<Bitmap>()
    val budget = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 4 * gib, lowRamDevice = false)
    val loader = loader(budget, prepared)
    val opaque = request(2)
    val alpha = request(3)
    loader.window(visible = listOf(opaque, alpha), ahead = emptyList())
    advanceUntilIdle()

    val keptOpaque = loader.peek(opaque.key)!!.asAndroidBitmap()
    val keptAlpha = loader.peek(alpha.key)!!.asAndroidBitmap()
    assertThat(keptOpaque.config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(keptAlpha.config).isEqualTo(Bitmap.Config.ARGB_8888)
    // Il bucket da 240 px: 240x180. La cache conta i byte veri delle due forme.
    assertThat(keptOpaque.width).isEqualTo(240)
    assertThat(keptOpaque.allocationByteCount).isEqualTo(240 * 180 * 2)
    assertThat(loader.stats.value.cachedBytes).isEqualTo(240L * 180 * 2 + 240L * 180 * 4)
    // Si prepara per la GPU la bitmap che va in cache, non quella di partenza.
    assertThat(prepared.map { it.config }).containsExactly(Bitmap.Config.RGB_565, Bitmap.Config.ARGB_8888)
    loader.close()
  }

  @Test
  fun suUnTelefonoConPiuMemoriaLeOpacheMediSiCompattanoEIlBucketGrandeRestaArgb8888() = runTest {
    // Wave A2: le miniature opache S/SM/M si compattano anche con 12 GB; la L (anteprima grande) resta ARGB_8888.
    val prepared = CopyOnWriteArrayList<Bitmap>()
    val budget = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 12 * gib, lowRamDevice = false)
    val loader = loader(budget, prepared)
    val medium = request(4, bucket = ThumbBucket.M)
    val large = request(6, bucket = ThumbBucket.L)
    loader.window(visible = listOf(medium, large), ahead = emptyList())
    advanceUntilIdle()
    assertThat(loader.peek(medium.key)!!.asAndroidBitmap().config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(loader.peek(large.key)!!.asAndroidBitmap().config).isEqualTo(Bitmap.Config.ARGB_8888)
    assertThat(loader.stats.value.cachedBytes).isEqualTo(320L * 240 * 2 + 400L * 300 * 4)
    loader.close()
  }

  @Test
  fun inFasciaBassaSiCompattaAncheIlBucketGrande() = runTest {
    val prepared = CopyOnWriteArrayList<Bitmap>()
    val budget = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 4 * gib, lowRamDevice = false)
    val loader = loader(budget, prepared)
    val large = request(8, bucket = ThumbBucket.L)
    loader.window(visible = listOf(large), ahead = emptyList())
    advanceUntilIdle()
    assertThat(loader.peek(large.key)!!.asAndroidBitmap().config).isEqualTo(Bitmap.Config.RGB_565)
    loader.close()
  }
}
