package dev.pampa.mycloudgallery.core.security.lock

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L'aspetto della porta chiusa (Fase 6D, D-R35-6): il titolo intero di chi chiama (senza il «è bloccato» dell'engine), la frase o, al suo posto, quella
 * di un problema, il tasto con le parole di chi chiama; con [GalleryLockedContent] `actionEnabled = false` il tocco non arriva (come il tasto spento di
 * prima, mentre la schermata di sistema e' aperta).
 */
@RunWith(RobolectricTestRunner::class)
class LockedLookTest {

  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun titoloFraseETasto_sonoQuelliDiChiChiama() {
    var taps = 0
    var enabled by mutableStateOf(true)
    var message by mutableStateOf<String?>(null)
    rule.setContent {
      GalleryLockedContent(
        title = "MyCloud Gallery è bloccata",
        subtitle = "Sblocca con il telefono",
        actionLabel = "Sblocca",
        onAction = { taps++ },
        message = message,
        actionEnabled = enabled,
      )
    }
    rule.onNodeWithText("MyCloud Gallery è bloccata").assertIsDisplayed()
    rule.onNodeWithText("Sblocca con il telefono").assertIsDisplayed()
    rule.onNodeWithText("Sblocca").performClick()
    assertThat(taps).isEqualTo(1)

    // Revisione della Wave 3 (M9): mentre la schermata di sistema e' aperta il tasto e' spento anche per TalkBack («In attesa dello sblocco», nessuna
    // azione); un tocco dove sta il tasto non arriva.
    val button = rule.onNodeWithText("Sblocca").fetchSemanticsNode().boundsInRoot.center
    enabled = false
    rule.waitForIdle()
    val waiting = rule.onNode(hasStateDescription("In attesa dello sblocco"))
    waiting.assertIsNotEnabled()
    assertThat(waiting.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
      .isEqualTo("MyCloud Gallery è bloccata. Sblocca con il telefono. Sblocca")
    assertThat(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()).isEmpty()
    rule.onRoot().performTouchInput { click(button) }
    assertThat(taps).isEqualTo(1)

    enabled = true
    rule.waitForIdle()
    rule.onNodeWithText("Sblocca").assertIsEnabled().assertHasClickAction()
    assertThat(rule.onAllNodes(hasStateDescription("In attesa dello sblocco")).fetchSemanticsNodes()).isEmpty()

    message = "Troppi tentativi"
    rule.waitForIdle()
    rule.onNodeWithText("Troppi tentativi").assertIsDisplayed()
    assertThat(rule.onAllNodesWithText("Sblocca con il telefono").fetchSemanticsNodes()).isEmpty()
  }
}
