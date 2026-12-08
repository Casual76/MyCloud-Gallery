package dev.pampa.mycloudgallery.core.designsystem.chrome

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.AccentMode
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Share
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryAccessibilityPrefs
import dev.pampa.mycloudgallery.core.designsystem.a11y.solidFill
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryLegibility
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAccent
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryOnPhoto
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Contrasto di [GalleryActionBar] sopra le foto e con `solidSurfaces` (Fase 1 R35, review accessibilita'):
 * - in vetro vivo sopra una foto (`onPhoto = true`), l'azione distruttiva ("Elimina") usa lo stesso inchiostro
 *   adattivo (`GlassInkContent`) delle altre voci, mai il rosso fisso `scheme.error` che cadrebbe sotto 3:1
 *   su foto bianche in tema scuro o foto nere in tema chiaro;
 * - con `solidSurfaces` (`highContrast` o `reduceTransparency`), la barra e' opaca su `solidFill` e sia le
 *   voci normali sia "Elimina" ([galleryActionBarSolidDestructiveInk]) reggono almeno 4,5:1 su ogni tema/accento.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryActionBarContrastTest {

  private val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  private data class SolidCase(
    val name: String,
    val scheme: ColorScheme,
    val onPhotoFill: Color,
    val pageFill: Color,
  )

  private fun solidCases(): List<SolidCase> {
    val modes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.AMOLED)
    val prefsList = listOf(
      "reduce" to GalleryAccessibilityPrefs(reduceTransparency = true),
      "high" to GalleryAccessibilityPrefs(highContrast = true),
    )
    val specs = GalleryAccent.presets.flatMap { preset ->
      modes.flatMap { mode ->
        prefsList.map { (prefsName, prefs) ->
          Triple(
            "${preset.name} $mode $prefsName",
            EngineSettings(themeMode = mode, accentMode = AccentMode.CUSTOM_PRESET, customAccentName = preset.name),
            prefs,
          )
        }
      }
    }
    val found = ArrayList<SolidCase>()
    composeRule.setContent {
      Column {
        for ((name, setting, prefs) in specs) {
          MyCloudGalleryTheme(settings = setting, accessibility = prefs) {
            val scheme = MaterialTheme.colorScheme
            val onPhotoFill = solidFill(galleryTintOnPhoto(floating = true), scheme)
            val pageFill = solidFill(GlassDefaults.floatingTint(), scheme)
            SideEffect {
              if (found.none { it.name == name }) found += SolidCase(name, scheme, onPhotoFill, pageFill)
            }
          }
        }
      }
    }
    composeRule.waitForIdle()
    assertThat(found).hasSize(specs.size)
    return found
  }

  @Test
  fun suSuperficiPieneEliminaELeAltreVociReggonoAlmeno4e5SuTuttiTemiEAccenti() {
    for (case in solidCases()) {
      for ((label, fill) in listOf("onPhoto" to case.onPhotoFill, "page" to case.pageFill)) {
        val destructive = galleryActionBarSolidDestructiveInk(case.scheme, fill)
        val destructiveRatio = GalleryLegibility.contrast(destructive, fill)
        val normalRatio = GalleryLegibility.contrast(case.scheme.onSurface, fill)
        assertWithMessage("${case.name} ($label) distruttivo $destructive su $fill").that(destructiveRatio).isAtLeast(GalleryLegibility.TextContrast)
        assertWithMessage("${case.name} ($label) normale su $fill").that(normalRatio).isAtLeast(GalleryLegibility.TextContrast)
      }
    }
  }

  private enum class PhotoBackdrop { WHITE, BLACK, CHECKER }

  private val backdropState = mutableStateOf(PhotoBackdrop.WHITE)
  private val themeState = mutableStateOf(ThemeMode.DARK)
  private val prefsState = mutableStateOf(GalleryAccessibilityPrefs.Standard)
  private var hostView: View? = null
  private var mounted = false

  private fun mount(backdrop: PhotoBackdrop, theme: ThemeMode, prefs: GalleryAccessibilityPrefs) {
    backdropState.value = backdrop
    themeState.value = theme
    prefsState.value = prefs
    if (!mounted) {
      mounted = true
      composeRule.setContent { Stage() }
    }
    composeRule.waitForIdle()
  }

  @Composable
  private fun Stage() {
    MyCloudGalleryTheme(settings = EngineSettings(themeMode = themeState.value), accessibility = prefsState.value) {
      hostView = LocalView.current
      val backdrop = rememberGlassBackdrop()
      Box(Modifier.fillMaxSize()) {
        Box(
          Modifier
            .fillMaxSize()
            .glassBackdropSource(backdrop),
        ) {
          when (backdropState.value) {
            PhotoBackdrop.WHITE -> Box(Modifier.fillMaxSize().background(GalleryOnPhoto.Content))
            PhotoBackdrop.BLACK -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim))
            PhotoBackdrop.CHECKER -> Row(Modifier.fillMaxSize()) {
              repeat(40) { i ->
                Box(
                  Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(if (i % 2 == 0) MaterialTheme.colorScheme.scrim else GalleryOnPhoto.Content),
                )
              }
            }
          }
        }
        GalleryActionBar(
          actions = listOf(
            // Stessa icona per confrontare direttamente il colore dell'inchiostro sui pixel.
            GalleryBarAction(icon = FluidIcons.Share, contentDescription = "Condividi", onClick = {}, destructive = false),
            GalleryBarAction(icon = FluidIcons.Share, contentDescription = "Elimina", onClick = {}, destructive = true),
          ),
          backdrop = backdrop,
          onPhoto = true,
          modifier = Modifier.align(Alignment.Center).testTag("action-bar"),
        )
      }
    }
  }

  private fun capturePixelsOf(contentDescription: String): List<Color> {
    val view = hostView!!
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    val b = composeRule.onNodeWithContentDescription(contentDescription).fetchSemanticsNode().boundsInRoot
    val out = ArrayList<Color>()
    val x0 = (b.left + b.width * 0.15f).toInt().coerceAtLeast(0)
    val x1 = (b.right - b.width * 0.15f).toInt().coerceAtMost(bitmap.width)
    val y0 = (b.top + b.height * 0.15f).toInt().coerceAtLeast(0)
    val y1 = (b.bottom - b.height * 0.15f).toInt().coerceAtMost(bitmap.height)
    for (y in y0 until y1) for (x in x0 until x1) out += Color(bitmap.getPixel(x, y))
    return out
  }

  private fun contrastIn(pixels: List<Color>): Float {
    var darkest = Color.White
    var lightest = Color.Black
    for (c in pixels) {
      if (c.alpha < 1f) continue
      if (c.luminance() < darkest.luminance()) darkest = c
      if (c.luminance() > lightest.luminance()) lightest = c
    }
    return GalleryLegibility.contrast(darkest, lightest)
  }

  @Test
  fun laSpecificaDegliItemSopraFotoNonForzaMaiRossoFisso() {
    val case = solidCases().first()
    val solidRed = galleryActionBarSolidDestructiveInk(case.scheme, case.onPhotoFill)

    // Vetro vivo sopra foto: sia normale sia distruttiva lasciano l'inchiostro adattivo `GlassInkContent`.
    assertThat(galleryActionBarItemSpec(destructive = true, onPhoto = true, solid = false, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = false, tint = Color.Unspecified))
    assertThat(galleryActionBarItemSpec(destructive = false, onPhoto = true, solid = false, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = false, tint = Color.Unspecified))

    // Superfici piene: distruttiva usa il rosso calcolato >= 4,5:1 sul fill; normale usa `onSurface` del Filled.
    assertThat(galleryActionBarItemSpec(destructive = true, onPhoto = true, solid = true, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = false, tint = solidRed))
    assertThat(galleryActionBarItemSpec(destructive = false, onPhoto = true, solid = true, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = false, tint = Color.Unspecified))

    // Fuori dalla foto su vetro: distruttiva usa `scheme.error`, normale usa `scheme.primary`.
    assertThat(galleryActionBarItemSpec(destructive = true, onPhoto = false, solid = false, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = true, tint = Color.Unspecified))
    assertThat(galleryActionBarItemSpec(destructive = false, onPhoto = false, solid = false, scheme = case.scheme, solidDestructiveTint = solidRed))
      .isEqualTo(GalleryActionBarItemSpec(destructive = false, tint = case.scheme.primary))
  }

  @Test
  @Config(sdk = [31], qualifiers = "w412dp-h915dp-xhdpi")
  fun sopraFotoInVetroEliminaUsaLoStessoInchiostroAdattivoDiCondividi() {
    val cases = listOf(
      "foto bianca in tema scuro" to (PhotoBackdrop.WHITE to ThemeMode.DARK),
      "foto nera in tema chiaro" to (PhotoBackdrop.BLACK to ThemeMode.LIGHT),
      "foto bianca in tema chiaro" to (PhotoBackdrop.WHITE to ThemeMode.LIGHT),
      "foto nera in tema scuro" to (PhotoBackdrop.BLACK to ThemeMode.DARK),
    )
    for ((label, spec) in cases) {
      mount(spec.first, spec.second, GalleryAccessibilityPrefs.Standard)
      val share = capturePixelsOf("Condividi")
      val delete = capturePixelsOf("Elimina")
      assertThat(share).isNotEmpty()
      assertThat(delete).isNotEmpty()
      // Senza rosso fisso `scheme.error`: lo scarto cromatico e la luminanza del glifo "Elimina"
      // coincidono con "Condividi" (entrambi seguono il patto dell'inchiostro `GlassInkContent` F2.3,
      // che sul dispositivo reale capovolge lato sopra la foto bianca o nera).
      val shareRedExcess = share.maxOf { it.red - maxOf(it.green, it.blue) }
      val deleteRedExcess = delete.maxOf { it.red - maxOf(it.green, it.blue) }
      val shareMeanLum = share.map { it.luminance() }.average().toFloat()
      val deleteMeanLum = delete.map { it.luminance() }.average().toFloat()
      assertWithMessage("$label: Elimina non deve forzare il rosso fisso (share=$shareRedExcess, delete=$deleteRedExcess)")
        .that(abs(deleteRedExcess - shareRedExcess))
        .isLessThan(0.05f)
      assertWithMessage("$label: Elimina deve condividere l'inchiostro adattivo di Condividi (lum $deleteMeanLum vs $shareMeanLum)")
        .that(abs(deleteMeanLum - shareMeanLum))
        .isLessThan(0.02f)
    }
  }

  @Test
  fun conSuperficiPieneSulloScacchiereEliminaECondividiHannoContrastoAlmeno4e5() {
    for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
      for (prefs in listOf(GalleryAccessibilityPrefs(highContrast = true), GalleryAccessibilityPrefs(reduceTransparency = true))) {
        mount(PhotoBackdrop.CHECKER, theme, prefs)
        val shareRatio = contrastIn(capturePixelsOf("Condividi"))
        val deleteRatio = contrastIn(capturePixelsOf("Elimina"))
        assertWithMessage("$theme $prefs Condividi: $shareRatio").that(shareRatio).isAtLeast(GalleryLegibility.TextContrast)
        assertWithMessage("$theme $prefs Elimina: $deleteRatio").that(deleteRatio).isAtLeast(GalleryLegibility.TextContrast)
      }
    }
  }
}
