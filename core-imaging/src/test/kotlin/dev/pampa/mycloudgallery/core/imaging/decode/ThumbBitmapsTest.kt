package dev.pampa.mycloudgallery.core.imaging.decode

import android.graphics.Bitmap
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 5B (fascia bassa): sui telefoni da 3-4 GB una miniatura opaca entra in cache in `RGB_565` (meta' dei byte); una con trasparenza,
 * un formato diverso da `ARGB_8888` e i telefoni con piu' memoria restano come sono.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbBitmapsTest {

  /** Come la decodifica di un JPEG: `ARGB_8888` senza alfa. */
  private fun opaque(width: Int = 240, height: Int = 180): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
      eraseColor(Color.rgb(200, 120, 40))
      setHasAlpha(false)
    }

  /** Come un PNG con trasparenza. */
  private fun translucent(width: Int = 240, height: Int = 180): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
      eraseColor(Color.argb(128, 200, 120, 40))
      setHasAlpha(true)
    }

  @Test
  fun unaMiniaturaOpacaSuUnTelefonoDiFasciaBassaDiventaRgb565EOccupaLaMeta() {
    val source = opaque()
    val kept = ThumbBitmaps.forCache(source, compact = true)
    assertThat(kept).isNotSameInstanceAs(source)
    assertThat(kept.config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(kept.width).isEqualTo(240)
    assertThat(kept.height).isEqualTo(180)
    assertThat(kept.isMutable).isFalse()
    // La cache conta `allocationByteCount`: 2 byte per pixel invece di 4.
    assertThat(kept.allocationByteCount).isEqualTo(240 * 180 * 2)
    assertThat(kept.allocationByteCount * 2).isEqualTo(source.allocationByteCount)
    // Il colore resta (a meno della quantizzazione a 5-6-5 bit) e la miniatura e' opaca.
    val pixel = kept.getPixel(10, 10)
    assertThat(Color.alpha(pixel)).isEqualTo(255)
    assertThat(Color.red(pixel)).isWithin(8).of(200)
    assertThat(Color.green(pixel)).isWithin(4).of(120)
    assertThat(Color.blue(pixel)).isWithin(8).of(40)
    // L'originale non si ricicla: la sorgente potrebbe tenerlo.
    assertThat(source.isRecycled).isFalse()
  }

  @Test
  fun unaMiniaturaConLaTrasparenzaRestaArgb8888() {
    val source = translucent()
    val kept = ThumbBitmaps.forCache(source, compact = true)
    assertThat(kept).isSameInstanceAs(source)
    assertThat(kept.config).isEqualTo(Bitmap.Config.ARGB_8888)
  }

  @Test
  fun suUnTelefonoConPiuMemoriaNienteCambia() {
    val source = opaque()
    val kept = ThumbBitmaps.forCache(source, compact = false)
    assertThat(kept).isSameInstanceAs(source)
    assertThat(kept.config).isEqualTo(Bitmap.Config.ARGB_8888)
    assertThat(kept.allocationByteCount).isEqualTo(240 * 180 * 4)
  }

  @Test
  fun soloUnaArgb8888SiConverte() {
    val already = Bitmap.createBitmap(10, 10, Bitmap.Config.RGB_565)
    assertThat(ThumbBitmaps.forCache(already, compact = true)).isSameInstanceAs(already)
    val mask = Bitmap.createBitmap(10, 10, Bitmap.Config.ALPHA_8)
    assertThat(ThumbBitmaps.forCache(mask, compact = true)).isSameInstanceAs(mask)
  }

  @Test
  fun laDecisioneEPura() {
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.ARGB_8888, hasAlpha = false, hasGainmap = false, compact = true)).isTrue()
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.ARGB_8888, hasAlpha = true, hasGainmap = false, compact = true)).isFalse()
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.ARGB_8888, hasAlpha = false, hasGainmap = true, compact = true)).isFalse()
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.ARGB_8888, hasAlpha = false, hasGainmap = false, compact = false)).isFalse()
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.HARDWARE, hasAlpha = false, hasGainmap = false, compact = true)).isFalse()
    assertThat(ThumbBitmaps.wantsCompact(Bitmap.Config.RGBA_F16, hasAlpha = false, hasGainmap = false, compact = true)).isFalse()
    assertThat(ThumbBitmaps.wantsCompact(null, hasAlpha = false, hasGainmap = false, compact = true)).isFalse()
  }
}
