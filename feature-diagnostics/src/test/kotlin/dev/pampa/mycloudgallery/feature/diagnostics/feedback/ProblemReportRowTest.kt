package dev.pampa.mycloudgallery.feature.diagnostics.feedback

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.feedback.FluidFeedbackLabels
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.feature.diagnostics.DiagnosticsScreen
import dev.pampa.mycloudgallery.feature.diagnostics.DiagnosticsUiState
import org.junit.After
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
 * La riga «Segnala un problema» in Impostazioni › Diagnostica (Fase 6C): c'e' con l'ospite di `engine-feedback` attorno (in italiano, D-R35-7), accanto a
 * «Esporta la diagnostica»; senza ospite la pagina e' quella di prima. L'ospite registra la sezione della galleria con l'ultima esportazione vista.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h2400dp-xhdpi")
class ProblemReportRowTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  /** L'activity vuota della regola di Compose non e' nel manifest di un modulo libreria: la si registra a mano. */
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

  private val words = FluidFeedbackLabels.of(FluidLanguage.Italian)

  private val state = DiagnosticsUiState(loading = false, sections = emptyMap(), recentEvents = 0)

  @After
  fun tearDown() {
    dev.antigravity.fluidengine.diagnostics.FluidReportSections.remove(ProblemReport.SECTION_KEY)
    ProblemReport.latest = null
  }

  private fun has(text: String): Boolean {
    composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
    composeRule.waitForIdle()
    return composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
  }

  @Test
  fun conLOspiteLaRigaCe_inItaliano_eLaSezioneDellaGalleriaERegistrata() {
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        ProblemReportHost(document = null) {
          DiagnosticsScreen(state = state, onBack = {}, onRefresh = {})
        }
      }
    }
    composeRule.waitForIdle()
    assertThat(has(words.title)).isTrue()
    assertThat(words.title).isEqualTo("Segnala un problema")
    assertThat(dev.antigravity.fluidengine.diagnostics.FluidReportSections.sections().map { it.key }).contains(ProblemReport.SECTION_KEY)
  }

  @Test
  fun senzaOspiteLaPaginaEQuellaDiPrima() {
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        DiagnosticsScreen(state = state, onBack = {}, onRefresh = {})
      }
    }
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText(words.title).fetchSemanticsNodes()).isEmpty()
  }
}
