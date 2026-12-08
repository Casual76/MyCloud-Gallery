package dev.pampa.mycloudgallery.nas

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yConfig
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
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
 * Fluid Engine 4.0 R35 (`F8.136`): [NasUnfreezePrompt] usa `GalleryFluidAlert` + `FluidTextField` dentro
 * [GalleryRoot] (in-host, sicuro su C439), rifiuta il numero errato con messaggio d'errore e sblocca solo col
 * numero esatto.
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

  @Test
  fun rifiutaNumeroErratoESbloccaSoloColNumeroEsatto() {
    val attempts = mutableListOf<Int>()
    var dismissed = 0
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          NasUnfreezePrompt(
            count = 42,
            onRelease = { number, done ->
              attempts += number
              done(true)
            },
            onDismiss = { dismissed++ },
          )
        }
      }
    }
    compose.waitUntil(5_000L) {
      compose.onAllNodesWithText("Riprendere il lavoro sul NAS?").fetchSemanticsNodes().isNotEmpty()
    }
    compose.mainClock.advanceTimeBy(600)
    compose.waitForIdle()

    // Verifica accessibilita' sul dialogo montato in-host.
    A11yAssertions.assertClean(compose.onRoot().fetchSemanticsNode(), A11yConfig(density = compose.density))

    val field = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))

    // Numero errato: non chiama onRelease e mostra l'errore.
    field.performTextInput("12")
    compose.onNodeWithText("Ho controllato, continua").performClick()
    compose.waitForIdle()
    assertThat(attempts).isEmpty()
    assertThat(dismissed).isEqualTo(0)
    compose.onNodeWithText("Il numero non corrisponde.").assertExists()

    // Numero esatto: chiama onRelease e chiude il dialogo.
    field.performTextReplacement("42")
    compose.onNodeWithText("Ho controllato, continua").performClick()
    compose.waitForIdle()
    assertThat(attempts).containsExactly(42)
    assertThat(dismissed).isEqualTo(1)
  }

  @Test
  fun annullaChiudeSenzaSbloccare() {
    var released = 0
    var dismissed = 0
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          NasUnfreezePrompt(
            count = 7,
            onRelease = { _, done ->
              released++
              done(true)
            },
            onDismiss = { dismissed++ },
          )
        }
      }
    }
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
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          NasUnfreezePrompt(
            count = 15,
            onRelease = { number, done ->
              attempts += number
              done(false)
            },
            onDismiss = { dismissed++ },
          )
        }
      }
    }
    compose.waitUntil(5_000L) {
      compose.onAllNodesWithText("Riprendere il lavoro sul NAS?").fetchSemanticsNodes().isNotEmpty()
    }
    compose.mainClock.advanceTimeBy(600)
    compose.waitForIdle()

    val field = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
    field.performTextInput("15")
    compose.onNodeWithText("Ho controllato, continua").performClick()
    compose.waitForIdle()

    assertThat(attempts).containsExactly(15)
    assertThat(dismissed).isEqualTo(0)
    compose.onNodeWithText("Il numero non corrisponde.").assertExists()
    compose.onNodeWithText("Riprendere il lavoro sul NAS?").assertExists()
  }

  @Test
  fun conCountNulloChiudeInModoDifferitoSenzaMostrareIlDialogo() {
    var dismissed = 0
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          NasUnfreezePrompt(
            count = null,
            onRelease = { _, done -> done(true) },
            onDismiss = { dismissed++ },
          )
        }
      }
    }
    compose.waitForIdle()
    assertThat(dismissed).isEqualTo(1)
    assertThat(compose.onAllNodesWithText("Riprendere il lavoro sul NAS?").fetchSemanticsNodes()).isEmpty()
  }
}
