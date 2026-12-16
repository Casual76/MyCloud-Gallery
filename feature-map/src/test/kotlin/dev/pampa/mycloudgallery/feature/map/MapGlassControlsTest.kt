package dev.pampa.mycloudgallery.feature.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.design.ContentRange
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeDefaults
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryLegibility
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.feature.map.ui.LocalMapGlassBackdrop
import dev.pampa.mycloudgallery.feature.map.ui.MapControlButton
import dev.pampa.mycloudgallery.feature.map.ui.MapSecondaryInk
import dev.pampa.mycloudgallery.feature.map.ui.mapGlassAllowed
import dev.pampa.mycloudgallery.feature.map.ui.mapGlassFilm
import dev.pampa.mycloudgallery.feature.map.ui.mapSecondaryInk
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Wave B1 (Fluid Engine 4.0 R38): i controlli sopra la carta sono vetro dell'engine. Il vetro non deve costare la leggibilita': la pellicola e'
 * calcolata per il caso peggiore (il bianco e il nero pieni sotto), in chiaro e in scuro, e sui pixel veri un tasto sopra una carta bianca o nera
 * tiene il contrasto del testo. Senza fondale (le anteprime, prima di Android 12) la superficie resta quella piena di sempre. M4 (revisione Wave B): il perche'
 * dei pannelli di stato (testo secondario) sta a 5,5:1 come il testo principale: con l'inchiostro secondario dei pannelli
 * ([mapSecondaryInk]), perche' in chiaro `onSurfaceVariant` sulla superficie piena non ci arriva.
 */
internal class MapGlassControlsTest : MapComposeTest() {

  @Test
  fun laPellicolaReggeIlCasoPeggioreInChiaroEInScuro() {
    val scene = Scene()
    scene.show()
    val range = ContentRange(listOf(Color.White, Color.Black))
    for (dark in listOf(false, true)) {
      val scheme = scene.schemeAt(dark = dark, under = Color.Black, glass = true)
      // I controlli: testo onSurface al contrasto misurato della chrome, icone onSurfaceVariant a 3:1. E il vetro si vede.
      val controls = mapGlassFilm(scheme)
      assertWithMessage("testo dei controlli sul vetro, scuro=$dark")
        .that(GalleryLegibility.worstContrast(scheme.onSurface, controls, range)).isAtLeast(GalleryChromeDefaults.MeasuredTarget - Tolerance)
      assertWithMessage("icone dei controlli sul vetro, scuro=$dark")
        .that(GalleryLegibility.worstContrast(scheme.onSurfaceVariant, controls, range)).isAtLeast(GalleryLegibility.LargeContrast - Tolerance)
      assertWithMessage("il vetro dei controlli resta vetro (la pellicola non e' piena), scuro=$dark").that(controls.alpha).isLessThan(1f)
      assertWithMessage("la pellicola e' il colore delle superfici dei controlli, scuro=$dark")
        .that(controls.copy(alpha = 1f)).isEqualTo(scheme.surfaceContainerHigh.copy(alpha = 1f))
      // I pannelli di stato portano anche il perche', in inchiostro secondario. M4 (revisione Wave B): 5,5:1, il contrasto misurato della chrome (non piu'
      // 4,5:1), sul caso peggiore. In chiaro `onSurfaceVariant` sulla superficie piena si ferma sotto (~4,7:1): nessuna pellicola ce lo porterebbe, quindi i
      // pannelli usano `mapSecondaryInk`, che sulla superficie piena regge 5,5 e quindi la pellicola ci arriva sempre.
      val panels = mapGlassFilm(scheme, secondaryText = true)
      val ink = mapSecondaryInk(scheme)
      val solid = scheme.surfaceContainerHigh.copy(alpha = 1f)
      assertWithMessage("l'inchiostro secondario dei pannelli regge 5,5:1 sulla superficie piena, scuro=$dark")
        .that(GalleryLegibility.contrast(ink, solid)).isAtLeast(GalleryChromeDefaults.MeasuredTarget)
      assertWithMessage("e resta secondario: piu' tenue del testo principale, scuro=$dark")
        .that(GalleryLegibility.contrast(ink, solid)).isLessThan(GalleryLegibility.contrast(scheme.onSurface, solid))
      if (GalleryLegibility.contrast(scheme.onSurfaceVariant, solid) >= GalleryChromeDefaults.MeasuredTarget) {
        assertWithMessage("dove onSurfaceVariant regge gia', resta lui, scuro=$dark").that(ink).isEqualTo(scheme.onSurfaceVariant)
      }
      assertWithMessage("testo dei pannelli sul vetro, scuro=$dark")
        .that(GalleryLegibility.worstContrast(scheme.onSurface, panels, range)).isAtLeast(GalleryChromeDefaults.MeasuredTarget - Tolerance)
      assertWithMessage("perche' dei pannelli sul vetro a 5,5:1, scuro=$dark")
        .that(GalleryLegibility.worstContrast(ink, panels, range)).isAtLeast(GalleryChromeDefaults.MeasuredTarget - Tolerance)
      assertWithMessage("perche' dei pannelli oltre la vecchia soglia di 4,5:1, scuro=$dark")
        .that(GalleryLegibility.worstContrast(ink, panels, range)).isGreaterThan(GalleryLegibility.TextContrast)
      assertWithMessage("i pannelli coprono almeno quanto i controlli, scuro=$dark").that(panels.alpha).isAtLeast(controls.alpha)
    }
  }

  /** M4: dentro un pannello di stato l'inchiostro secondario del tema e' quello a 5,5:1; il resto del tema e lo stile del testo restano quelli di fuori. */
  @Test
  fun neiPannelliDiStatoIlPercheUsaLInchiostroSecondarioA55() {
    var dark by mutableStateOf(false)
    var outer: ColorScheme? = null
    var inner: ColorScheme? = null
    var outerStyle: TextStyle? = null
    var innerStyle: TextStyle? = null
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
        ProvideTextStyle(MaterialTheme.typography.labelSmall) {
          outer = MaterialTheme.colorScheme
          outerStyle = LocalTextStyle.current
          MapSecondaryInk {
            inner = MaterialTheme.colorScheme
            innerStyle = LocalTextStyle.current
          }
        }
      }
    }
    for (mode in listOf(false, true)) {
      composeRule.runOnUiThread { dark = mode }
      composeRule.waitForIdle()
      val scheme = checkNotNull(outer)
      val panel = checkNotNull(inner)
      assertWithMessage("inchiostro secondario nel pannello, scuro=$mode").that(panel.onSurfaceVariant).isEqualTo(mapSecondaryInk(scheme))
      // `ColorScheme` non ha un `equals` per valore: il confronto passa dalla sua descrizione, che elenca ogni colore.
      assertWithMessage("il resto del tema non cambia, scuro=$mode")
        .that(panel.copy(onSurfaceVariant = scheme.onSurfaceVariant).toString()).isEqualTo(scheme.toString())
      assertWithMessage("lo stile del testo resta quello di fuori, scuro=$mode").that(innerStyle).isEqualTo(outerStyle)
    }
  }

  // SDK 31 come in `GalleryActionBarContrastTest`: dall'SDK 33 il vetro usa un RuntimeShader, che il disegno su `Bitmap` della vista non supporta.
  @Test
  @Config(sdk = [31])
  fun sopraUnaCartaBiancaONeraIlTastoSiLegge() {
    val scene = Scene()
    scene.show()
    for (dark in listOf(false, true)) {
      for (under in listOf(Color.White, Color.Black)) {
        val scheme = scene.schemeAt(dark = dark, under = under, glass = true)
        val pixel = scene.pixel()
        assertWithMessage("inchiostro del tasto sul vetro sopra $under, scuro=$dark (pixel $pixel)")
          .that(GalleryLegibility.contrast(scheme.onSurface, pixel))
          .isAtLeast(GalleryLegibility.TextContrast)
      }
    }
  }

  @Test
  @Config(sdk = [31])
  fun senzaFondaleLaSuperficieRestaPiena() {
    val scene = Scene()
    scene.show()
    for (dark in listOf(false, true)) {
      val scheme = scene.schemeAt(dark = dark, under = Color.Black, glass = false)
      val pixel = scene.pixel()
      val solid = scheme.surfaceContainerHigh
      assertWithMessage("superficie piena senza fondale, scuro=$dark (pixel $pixel, atteso $solid)").that(close(pixel, solid)).isTrue()
    }
  }

  @Test
  fun ilFondaleDellaCartaSoloDaAndroid12() {
    assertThat(mapGlassAllowed(29)).isFalse()
    assertThat(mapGlassAllowed(30)).isFalse()
    assertThat(mapGlassAllowed(31)).isTrue()
    assertThat(mapGlassAllowed(36)).isTrue()
  }

  /** Un tasto della mappa sopra una "carta" piena di [under], col fondale del vetro o senza: una sola composizione, che cambia tema e fondo. */
  private inner class Scene {
    private var dark by mutableStateOf(false)
    private var under by mutableStateOf(Color.Black)
    private var glass by mutableStateOf(true)
    private var scheme: ColorScheme? = null
    private var host: View? = null

    fun show() {
      composeRule.setContent {
        MyCloudGalleryTheme(settings = EngineSettings(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
          scheme = MaterialTheme.colorScheme
          host = LocalView.current
          val backdrop = rememberGlassBackdrop()
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (glass) Modifier.glassBackdropSource(backdrop) else Modifier).background(under))
            CompositionLocalProvider(LocalMapGlassBackdrop provides backdrop.takeIf { glass }) {
              MapControlButton(FluidIcons.Settings, "Impostazioni della mappa", onClick = {}, modifier = Modifier.align(Alignment.Center).testTag(Tag))
            }
          }
        }
      }
    }

    fun schemeAt(dark: Boolean, under: Color, glass: Boolean): ColorScheme {
      this.dark = dark
      this.under = under
      this.glass = glass
      composeRule.waitForIdle()
      return checkNotNull(scheme)
    }

    /** Il pixel dentro la capsula, sopra il glifo (che ne occupa il centro): la finestra si disegna su un `Bitmap`, come in `GalleryGlassTest`. */
    fun pixel(): Color {
      val bounds = composeRule.onNodeWithTag(Tag).fetchSemanticsNode().boundsInRoot
      val view = checkNotNull(host)
      val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
      composeRule.runOnUiThread { view.draw(Canvas(bitmap)) }
      val x = ((bounds.left + bounds.right) / 2).toInt()
      val y = (bounds.top + with(composeRule.density) { 7.dp.toPx() }).toInt()
      return Color(bitmap.getPixel(x, y))
    }
  }

  private fun close(a: Color, b: Color): Boolean =
    maxOf(kotlin.math.abs(a.red - b.red), kotlin.math.abs(a.green - b.green), kotlin.math.abs(a.blue - b.blue)) <= ChannelTolerance

  private companion object {
    const val Tag = "tasto-mappa"
    const val Tolerance = 0.02f
    const val ChannelTolerance = 3f / 255f
  }
}
