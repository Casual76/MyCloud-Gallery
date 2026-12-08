package dev.pampa.mycloudgallery.feature.widget

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.widget.FluidWidgetShowcaseTags
import dev.antigravity.fluidengine.widget.FluidWidgetSize
import dev.antigravity.fluidengine.widget.engineWidgetPalette
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yConfig
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAccent
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.widget.contract.WidgetSize
import dev.pampa.mycloudgallery.feature.widget.frame.WidgetSizing
import dev.pampa.mycloudgallery.feature.widget.ui.GalleryWidgetShowcase
import dev.pampa.mycloudgallery.feature.widget.ui.WidgetGridPlan
import dev.pampa.mycloudgallery.feature.widget.ui.showcaseFrameFor
import kotlin.math.roundToInt
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 2 (Blocco 2E): la vetrina in-app del widget (`FluidWidgetShowcase`) mostra nome, descrizione,
 * le tre taglie italiane (Piccolo/Medio/Grande), il tasto «Aggiungi alla Home» senza foto personali,
 * e rispetta `A11yAssertions`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "it-w412dp-h915dp-xhdpi")
class GalleryWidgetShowcaseTest {

  private val composeRule: AndroidComposeTestRule<*, ComponentActivity> = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterActivity()).around(composeRule)

  private class RegisterActivity : TestWatcher() {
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
  fun vetrinaMostraTaglieItalianeTastoAggiungiEAccessibilitaPulita() {
    composeRule.setContent {
      MyCloudGalleryTheme {
        GalleryWidgetShowcase()
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.card("MyCloud Gallery")).assertIsDisplayed()
    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.Pager).assertIsDisplayed()
    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.preview("Piccolo")).assertExists()
    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.preview("Medio")).assertExists()
    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.preview("Grande")).assertExists()
    composeRule.onNodeWithTag(FluidWidgetShowcaseTags.Add).assertIsDisplayed()
    composeRule.onNodeWithText("Aggiungi alla Home").assertIsDisplayed()

    val findings = A11yAssertions.check(composeRule.onRoot().fetchSemanticsNode(), A11yConfig(density = composeRule.density))
    assertWithMessage("A11y vetrina widget: ${findings.joinToString(" | ")}").that(findings).isEmpty()
  }

  @Test
  fun ogniTagliaCostruisceIlProprioLayoutDistintoConDatiSintetici() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val palette = engineWidgetPalette(context, EngineSettings(), GalleryAccent.Amethyst)

    val smallSize = WidgetSizing.classify(FluidWidgetSize.Small.width.value.roundToInt(), FluidWidgetSize.Small.height.value.roundToInt())
    val wideSize = WidgetSizing.classify(FluidWidgetSize.Medium.width.value.roundToInt(), FluidWidgetSize.Medium.height.value.roundToInt())
    val largeSize = WidgetSizing.classify(FluidWidgetSize.Large.width.value.roundToInt(), FluidWidgetSize.Large.height.value.roundToInt())
    assertThat(smallSize).isEqualTo(WidgetSize.SMALL)
    assertThat(wideSize).isEqualTo(WidgetSize.WIDE)
    assertThat(largeSize).isEqualTo(WidgetSize.LARGE)

    val smallFrame = showcaseFrameFor(context, smallSize, palette)
    val wideFrame = showcaseFrameFor(context, wideSize, palette)
    val largeFrame = showcaseFrameFor(context, largeSize, palette)

    // Piccolo 2x2: 1 cella; Medio 4x2: 1 fila da 4; Grande 4x4: copertina + 2 file da 3 (7 celle totali).
    assertThat(smallFrame.cells).hasSize(1)
    assertThat(wideFrame.cells).hasSize(4)
    assertThat(largeFrame.cells).hasSize(7)
    assertThat(WidgetGridPlan.groups(smallSize, smallFrame.cells.size)).isEqualTo(listOf(listOf(listOf(0))))
    assertThat(WidgetGridPlan.groups(wideSize, wideFrame.cells.size)).isEqualTo(listOf(listOf(listOf(0, 1, 2, 3))))
    assertThat(WidgetGridPlan.groups(largeSize, largeFrame.cells.size)).isEqualTo(
      listOf(listOf(listOf(0)), listOf(listOf(1, 2, 3), listOf(4, 5, 6))),
    )
    // Nessun titolo o dato personale nel fotogramma sintetico.
    assertThat(smallFrame.title).isNull()
    assertThat(wideFrame.title).isNull()
    assertThat(largeFrame.title).isNull()
  }
}
