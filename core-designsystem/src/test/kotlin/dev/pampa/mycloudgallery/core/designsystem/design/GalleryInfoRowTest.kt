package dev.pampa.mycloudgallery.core.designsystem.design

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryAccessibilityPrefs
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
 * CS-21 (fase I) e WCAG 1.4.1 (review Fase 1 R35): la riga della «i». Un tocco sulla riga apre la frase sotto
 * e un altro la richiude; TalkBack sente le due parole e il perche' come un tasto solo, senza tocco, e la frase
 * aperta non si rilegge; il segno chiuso (al tratto) e aperto (disco pieno invertito) si distinguono per forma
 * anche in alto contrasto e con una tinta esplicita.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryInfoRowTest {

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

  @Test
  fun unToccoApreLaFraseEUnAltroLaRichiude() {
    composeRule.setContent { MyCloudGalleryTheme(settings = EngineSettings()) { GalleryInfoRow(label = "Restano 30 giorni", detail = "Poi il telefono li cancella.") } }
    val row = composeRule.onNodeWithTag(GalleryInfoRowTag)
    row.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Restano 30 giorni. Poi il telefono li cancella.")))
    assertThat(composeRule.onNodeWithText("Poi il telefono li cancella.", useUnmergedTree = true).isDisplayedSafely()).isFalse()

    row.performClick()
    composeRule.onNodeWithText("Poi il telefono li cancella.", useUnmergedTree = true)
      .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))

    row.performClick()
    assertThat(composeRule.onNodeWithText("Poi il telefono li cancella.", useUnmergedTree = true).isDisplayedSafely()).isFalse()
  }

  @Test
  fun ilSegnoApertoEChiusoSiDistinguonoPerFormaAncheInAltoContrastoEConTintEsplicito() {
    var host: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme(
        settings = EngineSettings(themeMode = ThemeMode.LIGHT),
        accessibility = GalleryAccessibilityPrefs(highContrast = true),
      ) {
        host = LocalView.current
        Row(
          modifier = Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Box(Modifier.testTag("hc-closed")) { GalleryInfoGlyph(open = false) }
          Box(Modifier.testTag("hc-open")) { GalleryInfoGlyph(open = true) }
          Box(Modifier.background(MaterialTheme.colorScheme.scrim).padding(4.dp).testTag("tint-closed")) {
            GalleryInfoGlyph(open = false, tint = GalleryOnPhoto.Content)
          }
          Box(Modifier.background(MaterialTheme.colorScheme.scrim).padding(4.dp).testTag("tint-open")) {
            GalleryInfoGlyph(open = true, tint = GalleryOnPhoto.Content)
          }
        }
      }
    }
    composeRule.waitForIdle()
    val view = host!!
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))

    fun foregroundPixels(tag: String, bgLuminance: Float): Int {
      val b = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
      var count = 0
      for (y in b.top.toInt() until b.bottom.toInt()) {
        for (x in b.left.toInt() until b.right.toInt()) {
          if (abs(Color(bitmap.getPixel(x, y)).luminance() - bgLuminance) > 0.35f) count++
        }
      }
      return count
    }

    // In alto contrasto (sfondo bianco): il disco pieno aperto copre nettamente piu' pixel scuri del solo tratto chiuso.
    val hcClosed = foregroundPixels("hc-closed", bgLuminance = 1f)
    val hcOpen = foregroundPixels("hc-open", bgLuminance = 1f)
    assertThat(hcClosed).isGreaterThan(0)
    assertThat(hcOpen).isGreaterThan((hcClosed * 1.4f).toInt())

    // Con tint esplicito bianco su fondo nero: il disco pieno aperto copre nettamente piu' pixel chiari del tratto chiuso.
    val tintClosed = foregroundPixels("tint-closed", bgLuminance = 0f)
    val tintOpen = foregroundPixels("tint-open", bgLuminance = 0f)
    assertThat(tintClosed).isGreaterThan(0)
    assertThat(tintOpen).isGreaterThan((tintClosed * 1.4f).toInt())
  }

  private fun androidx.compose.ui.test.SemanticsNodeInteraction.isDisplayedSafely(): Boolean =
    try {
      fetchSemanticsNode()
      true
    } catch (_: AssertionError) {
      false
    }
}
