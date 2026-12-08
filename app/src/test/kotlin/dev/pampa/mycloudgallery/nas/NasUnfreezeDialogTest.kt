package dev.pampa.mycloudgallery.nas

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yConfig
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.model.FreezeReason
import dev.pampa.mycloudgallery.main.GalleryRoot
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
 * Lo sblocco di un'area congelata (D10; `GalleryFluidAlert` dentro [GalleryRoot], in-host, sicuro su C439), **semplificato il 08/12/2026 sul
 * feedback di Alessio**: niente piu' campo dove riscrivere a mano il numero dei file. Il dialogo dice quanti file e perche', e il tasto
 * «Si', tutto a posto — riprendi» manda da solo il conteggio mostrato (`UserGesture(headlineCount)`); se lo sblocco non riesce resta aperto e lo dice.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "it-w412dp-h915dp-xhdpi")
class NasUnfreezeDialogTest {

  private val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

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

  private fun show(count: Int?, reason: FreezeReason? = FreezeReason.VANISHED, onRelease: (Int, (Boolean) -> Unit) -> Unit, onDismiss: () -> Unit) {
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          NasUnfreezePrompt(count = count, reason = reason, onRelease = onRelease, onDismiss = onDismiss)
        }
      }
    }
  }

  private fun waitForDialog() {
    compose.waitUntil(5_000L) {
      compose.onAllNodesWithText("Riprendere il lavoro sul NAS?").fetchSemanticsNodes().isNotEmpty()
    }
    compose.mainClock.advanceTimeBy(600)
    compose.waitForIdle()
  }

  @Test
  fun unSoloToccoSbloccaConIlNumeroMostratoSenzaScrivereNiente() {
    val attempts = mutableListOf<Int>()
    var dismissed = 0
    show(count = 42, onRelease = { number, done ->
      attempts += number
      done(true)
    }, onDismiss = { dismissed++ })
    waitForDialog()

    // Verifica accessibilita' sul dialogo montato in-host.
    A11yAssertions.assertClean(compose.onRoot().fetchSemanticsNode(), A11yConfig(density = compose.density))
    // Il dialogo dice il numero e il perche', in italiano; nessun campo di testo da riempire.
    compose.onNodeWithText("Sul NAS sono spariti in una volta 42 file.", substring = true).assertExists()
    compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).assertCountEquals(0)

    compose.onNodeWithText("Sì, tutto a posto — riprendi").performClick()
    compose.waitForIdle()
    assertThat(attempts).containsExactly(42)
    assertThat(dismissed).isEqualTo(1)
  }

  @Test
  fun ogniRagioneHaLaSuaFrase() {
    show(count = 7, reason = FreezeReason.NOT_MEDIA, onRelease = { _, done -> done(true) }, onDismiss = {})
    waitForDialog()
    compose.onNodeWithText("Sul NAS 7 file non sono più foto o video.", substring = true).assertExists()
    compose.onNodeWithText("la verifica e il backup ripartono subito", substring = true).assertExists()
  }

  @Test
  fun annullaChiudeSenzaSbloccare() {
    var released = 0
    var dismissed = 0
    show(count = 7, onRelease = { _, done ->
      released++
      done(true)
    }, onDismiss = { dismissed++ })
    compose.waitUntil(5_000L) {
      compose.onAllNodesWithText("Annulla").fetchSemanticsNodes().isNotEmpty()
    }
    compose.mainClock.advanceTimeBy(600)
    compose.onNodeWithText("Annulla").performClick()
    compose.waitForIdle()
    assertThat(released).isEqualTo(0)
    assertThat(dismissed).isEqualTo(1)
  }

  @Test
  fun seLoSbloccoFallisceMostraErroreERestaAperto() {
    val attempts = mutableListOf<Int>()
    var dismissed = 0
    show(count = 15, reason = FreezeReason.CHANGED, onRelease = { number, done ->
      attempts += number
      done(false)
    }, onDismiss = { dismissed++ })
    waitForDialog()

    compose.onNodeWithText("Sì, tutto a posto — riprendi").performClick()
    compose.waitForIdle()

    assertThat(attempts).containsExactly(15)
    assertThat(dismissed).isEqualTo(0)
    compose.onNodeWithText("Non è stato possibile sbloccare adesso", substring = true).assertExists()
    compose.onNodeWithText("Riprendere il lavoro sul NAS?").assertExists()
  }

  @Test
  fun conCountNulloChiudeInModoDifferitoSenzaMostrareIlDialogo() {
    var dismissed = 0
    show(count = null, reason = null, onRelease = { _, done -> done(true) }, onDismiss = { dismissed++ })
    compose.waitForIdle()
    assertThat(dismissed).isEqualTo(1)
    assertThat(compose.onAllNodesWithText("Riprendere il lavoro sul NAS?").fetchSemanticsNodes()).isEmpty()
  }
}
