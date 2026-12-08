package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.UnavailableReason
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageSource
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.viewer.menu.FakeBackupMediaActions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/**
 * Fase 2 (Blocco 2E): «Vedi originale» dal menu ⋮ del viewer apre il confronto a tendina `FluidBeforeAfter`
 * con etichette italiane («Originale» / «Attuale»), maniglia accessibile per TalkBack e pulsante «Chiudi confronto».
 */
class ViewerBeforeAfterTest : ViewerTestBase() {

  private fun openMenu() {
    composeRule.onNodeWithContentDescription("Altre azioni").performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Informazioni").fetchSemanticsNodes().isNotEmpty() }
  }

  @Test
  fun vediOriginaleApreFluidBeforeAfterEChiudiTornaAlViewer() {
    val backup = FakeBackupMediaActions(
      originalMediaRef = MediaRef.Synthetic(seed = 909L, width = 800, height = 600),
    )
    show(services = services(backupActions = backup))
    openMenu()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Vedi originale").fetchSemanticsNodes().isNotEmpty() }

    composeRule.onNodeWithText("Vedi originale").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithText("ORIGINALE").fetchSemanticsNodes().isNotEmpty()
    }

    composeRule.onNodeWithTag(ViewerTags.BeforeAfter).assertIsDisplayed()
    composeRule.onNodeWithText("ORIGINALE").assertIsDisplayed()
    composeRule.onNodeWithText("ATTUALE").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Confronto tra originale e versione attuale").assertExists()

    composeRule.onNodeWithContentDescription("Chiudi confronto").performClick()
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("ORIGINALE").fetchSemanticsNodes()).isEmpty()
    composeRule.onNodeWithContentDescription("Altre azioni").assertExists()
  }

  @Test
  fun senzaOriginaleRaggiungibileMostraAvvisoChiaro() {
    val backup = FakeBackupMediaActions(originalMediaRef = null)
    show(services = services(backupActions = backup))
    openMenu()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Vedi originale").fetchSemanticsNodes().isNotEmpty() }

    composeRule.onNodeWithText("Vedi originale").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithText("Versione originale non disponibile adesso.").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("Versione originale non disponibile adesso.").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Chiudi confronto").performClick()
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("Versione originale non disponibile adesso.").fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun conConfrontoApertoTalkBackNonVedeAzioniDelPagerSottostante() {
    val backup = FakeBackupMediaActions(
      originalMediaRef = MediaRef.Synthetic(seed = 909L, width = 800, height = 600),
    )
    show(services = services(backupActions = backup))

    // Prima del confronto il pager espone le azioni TalkBack di cambio foto.
    assertThat(allCustomActionLabels()).contains("Foto successiva")

    openMenu()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Vedi originale").fetchSemanticsNodes().isNotEmpty() }
    composeRule.onNodeWithText("Vedi originale").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithText("ORIGINALE").fetchSemanticsNodes().isNotEmpty()
    }

    // Con il confronto aperto il pager sottostante e' escluso dall'accessibilita': nessuna azione di cambio foto.
    val labelsDuringCompare = allCustomActionLabels()
    assertThat(labelsDuringCompare).doesNotContain("Foto successiva")
    assertThat(labelsDuringCompare).doesNotContain("Foto precedente")

    composeRule.onNodeWithContentDescription("Chiudi confronto").performClick()
    composeRule.waitForIdle()
    assertThat(allCustomActionLabels()).contains("Foto successiva")
  }

  @Test
  fun seFallisceVersioneAttualeMostraAvvisoEMantieneChiudiConfronto() {
    val originalRef = MediaRef.Synthetic(seed = 909L, width = 800, height = 600)
    val backup = FakeBackupMediaActions(originalMediaRef = originalRef)
    val currentFailingImages = object : ViewerImageSource by images {
      override fun state(ref: MediaRef, maxSize: IntSize): Flow<ViewerImageState> =
        if (ref == originalRef) images.state(ref, maxSize) else flowOf(ViewerImageState.Unavailable(UnavailableReason.NAS_UNREACHABLE))
    }
    show(services = services(backupActions = backup, imageSource = currentFailingImages))
    openMenu()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Vedi originale").fetchSemanticsNodes().isNotEmpty() }

    composeRule.onNodeWithText("Vedi originale").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithText("Versione attuale non disponibile adesso.").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("Versione attuale non disponibile adesso.").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Chiudi confronto").performClick()
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("Versione attuale non disponibile adesso.").fetchSemanticsNodes()).isEmpty()
  }

  private fun allCustomActionLabels(): List<String> {
    val labels = mutableListOf<String>()
    fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
      node.config.getOrNull(SemanticsActions.CustomActions)?.forEach { labels += it.label }
      node.children.forEach(::walk)
    }
    walk(composeRule.onRoot().fetchSemanticsNode())
    return labels
  }

  private companion object {
    const val TIMEOUT = 5_000L
  }
}
