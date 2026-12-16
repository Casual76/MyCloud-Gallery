package dev.pampa.mycloudgallery.feature.viewer.livetext

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.viewer.testing.FakeViewerTextReader
import org.junit.Test

/**
 * Wave B (WB-2): il testo dal vivo nel viewer dei **Nascosti** resta solo in memoria. La lettura al volo che salva e pubblica
 * ([ViewerTextReader.readNow]) li' non si chiama mai: passa da [ViewerTextReader.readInMemory], e se la porta non la offre non c'e' lettura
 * al volo (fail-closed: resta il testo gia' nell'indice, che `ViewerLiveTextReadTest.e_H1_daiNascostiLaCopiaEAncoraSensibile` copre).
 * Fuori dai Nascosti tutto come prima.
 */
class ViewerLiveTextHiddenTest : LiveTextViewerBase() {

  private val centro = ViewerTextLayout(listOf(LiveTextTestLines.line("Centro", 0.5f, 0.5f, 0.20f, 0.04f, 0, aspect)))

  private fun talkBackAction(): SemanticsMatcher =
    SemanticsMatcher("ha l'azione \"Testo nella foto\"") { node ->
      node.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Testo nella foto" } == true
    }

  private fun hasTalkBackAction(): Boolean = composeRule.onAllNodes(talkBackAction()).fetchSemanticsNodes().isNotEmpty()

  private fun runTalkBackAction() {
    val action = composeRule.onAllNodes(talkBackAction()).fetchSemanticsNodes().first()
      .config[SemanticsActions.CustomActions].first { it.label == "Testo nella foto" }
    composeRule.runOnIdle { action.action() }
    composeRule.waitForIdle()
  }

  @Test
  fun nascosti_portaSenzaLetturaInMemoria_maiReadNow_eLaPressioneVaAlRitaglio() {
    val reader = FakeViewerTextReader(available = true, result = centro, inMemory = false)
    val pressed = mutableListOf<Offset>()
    showText(textServices(layout = null, reader = reader, subject = { _, x, y -> pressed += Offset(x, y) }), secure = true)
    // Niente testo nell'indice e nessuna lettura possibile senza salvare: l'azione "Testo nella foto" non c'e'.
    assertThat(hasTalkBackAction()).isFalse()
    longPress(pageCenter())
    assertThat(reader.reads).isEqualTo(0)
    assertThat(reader.memoryReads).isEqualTo(0)
    assertThat(hasNode(START)).isFalse()
    assertThat(pressed).hasSize(1)
  }

  @Test
  fun nascosti_laPressioneLeggeSoloInMemoria_eLaCopiaESensibile() {
    val reader = FakeViewerTextReader(available = true, result = centro, inMemory = true)
    showText(textServices(layout = null, reader = reader), secure = true)
    longPress(pageCenter())
    assertThat(reader.reads).isEqualTo(0)
    assertThat(reader.memoryReads).isEqualTo(1)
    assertThat(hasNode(START)).isTrue()
    composeRule.onNodeWithContentDescription("Copia").performClick()
    assertThat(clipText()).isEqualTo("Centro")
    assertThat(clipSensitive()).isTrue()
    // Il testo letto resta nella memoria del viewer: un'altra pressione non rilegge.
    longPress(pageCenter())
    assertThat(reader.memoryReads).isEqualTo(1)
    assertThat(reader.reads).isEqualTo(0)
  }

  @Test
  fun nascosti_ilFoglioLeggeSoloInMemoria() {
    val reader = FakeViewerTextReader(available = true, result = centro, inMemory = true)
    showText(textServices(layout = null, reader = reader), secure = true)
    assertThat(hasTalkBackAction()).isTrue()
    runTalkBackAction()
    assertThat(reader.reads).isEqualTo(0)
    assertThat(reader.memoryReads).isEqualTo(1)
  }

  @Test
  fun fuoriDaiNascosti_laLetturaAlVoloERestaQuellaNormale() {
    val reader = FakeViewerTextReader(available = true, result = centro, inMemory = true)
    showText(textServices(layout = null, reader = reader), secure = false)
    longPress(pageCenter())
    assertThat(reader.reads).isEqualTo(1)
    assertThat(reader.memoryReads).isEqualTo(0)
    assertThat(hasNode(START)).isTrue()
  }

  @Test
  fun nascosti_conLaLetturaSpenta_nessunaChiamata() {
    val reader = FakeViewerTextReader(available = false, result = centro, inMemory = true)
    showText(textServices(layout = null, reader = reader), secure = true)
    longPress(pageCenter())
    assertThat(reader.reads).isEqualTo(0)
    assertThat(reader.memoryReads).isEqualTo(0)
    assertThat(hasNode(START)).isFalse()
  }
}
