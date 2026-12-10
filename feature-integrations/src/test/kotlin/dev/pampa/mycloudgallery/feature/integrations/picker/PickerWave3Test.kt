package dev.pampa.mycloudgallery.feature.integrations.picker

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.MediaId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave 3 nel selettore delle altre app:
 *  - **MG-04**: la griglia e' una `FluidPreviewGrid` dell'engine, con lo scorrimento rapido la cui striscia di TalkBack e' larga 48 dp (R36) e le azioni
 *    del pizzico per TalkBack («Meno colonne», «Più colonne»); le scelte restano del ViewModel (un tocco gli arriva, un rifiuto non resta segnato), la
 *    scelta numerata e' quella dell'engine, a un tocco il segno lo disegna la cella; nessun nascosto arriva alla griglia;
 *  - **MG-07**: la consegna animata dell'engine sulla miniatura dell'elemento in corso, senza bloccare le prove Compose (R36 ha corretto il suo orologio).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
class PickerWave3Test : PickerComposeBase() {

  private val library = PickerSamples.library(count = 60)
  private val env = PickerSamples.env(library)
  private val multi = PickerSamples.request(multiple = true)
  private val single = PickerSamples.request(multiple = false)

  private val firstPhoto = hasContentDescription("Foto", substring = true) and hasClickAction()

  @Test
  fun mg04_loScorrimentoRapidoHaLaStrisciaDa48DpEIlPizzicoHaLeSueAzioni() {
    show { PickerScreen(ui = PickerSamples.grid(library, multi), request = multi, env = env, actions = PickerActions()) }
    val strips = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNodes()
    assertThat(strips).isNotEmpty()
    val min = with(composeRule.density) { 48.dp.toPx() }
    assertThat(strips.first().boundsInRoot.width).isAtLeast(min - 1f)
    val custom = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
      .flatMap { node -> node.config[SemanticsActions.CustomActions].map { it.label } }
    assertThat(custom).containsAtLeast("Meno colonne", "Più colonne")
  }

  @Test
  fun mg04_unToccoArrivaAlViewModel_EUnRifiutoNonRestaSegnato() {
    val taps = mutableListOf<MediaId>()
    // Il ViewModel di questa prova rifiuta tutto (come a tetto pieno): la scelta non cambia.
    show { PickerScreen(ui = PickerSamples.grid(library, multi), request = multi, env = env, actions = PickerActions(onTap = { taps += it })) }
    composeRule.onAllNodes(firstPhoto)[0].performClick()
    composeRule.waitForIdle()
    assertThat(taps).hasSize(1)
    assertThat(composeRule.onAllNodes(hasContentDescription("Selezionato, numero 1")).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun mg04_unToccoAccettatoSiNumera() {
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    val ui = mutableStateOf(PickerUi(PickerScreenState.GRID, items))
    show {
      PickerScreen(
        ui = ui.value,
        request = multi,
        env = env,
        actions = PickerActions(onTap = { id -> ui.value = ui.value.copy(selected = ui.value.selected + id) }),
      )
    }
    composeRule.onAllNodes(firstPhoto)[0].performClick()
    composeRule.waitForIdle()
    assertThat(ui.value.selected).hasSize(1)
    val chosen = composeRule.onAllNodes(
      hasContentDescription("Selezionato, numero 1") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
    ).fetchSemanticsNodes()
    assertThat(chosen).hasSize(1)
  }

  @Test
  fun mg04_aUnToccoIlSegnoLoDisegnaLaCellaEIlToccoVaAlViewModel() {
    val ui = mutableStateOf(PickerSamples.grid(library, single))
    show {
      PickerScreen(ui = ui.value, request = single, env = env, actions = PickerActions(onTap = { id -> ui.value = ui.value.copy(selected = setOf(id)) }))
    }
    composeRule.onAllNodes(firstPhoto)[0].performClick()
    composeRule.waitForIdle()
    assertThat(ui.value.selected).hasSize(1)
    val chosen = composeRule.onAllNodes(
      hasContentDescription("Selezionato") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true),
    ).fetchSemanticsNodes()
    assertThat(chosen).hasSize(1)
    // A un tocco niente numero.
    assertThat(composeRule.onAllNodes(hasContentDescription("Selezionato, numero 1")).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun mg04_nessunNascostoArrivaAllaGriglia() {
    val hidden = library.visibleIds.take(6).toSet()
    library.hide(hidden)
    val asked = mutableSetOf<MediaId>()
    val spying = PickerEnv(library.thumbnails, library.placeholders) { id ->
      asked += id
      library.items.refOrNull(id)
    }
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    show { PickerScreen(ui = PickerUi(PickerScreenState.GRID, items), request = multi, env = spying, actions = PickerActions()) }
    composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(items.size - 1)
    composeRule.waitForIdle()
    assertThat(asked).isNotEmpty()
    assertThat(asked.intersect(hidden)).isEmpty()
    library.showAll()
  }

  @Test
  fun mg07_laConsegnaAnimataNonFermaLeProveEDiceLAvanzamento() {
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    val chosen = linkedSetOf(items.idAt(0), items.idAt(1))
    val ui = mutableStateOf(
      PickerUi(PickerScreenState.DELIVERING, items, selected = chosen, progress = PickerProgress(done = 0, total = 2, bytesDone = 10, bytesTotal = 100)),
    )
    show { PickerScreen(ui = ui.value, request = multi, env = env, actions = PickerActions()) }
    composeRule.onNodeWithText("1 di 2").assertExists()
    // L'avanzamento cresce, poi si passa al secondo elemento (un tentativo nuovo): waitForIdle torna sempre.
    composeRule.runOnIdle { ui.value = ui.value.copy(progress = PickerProgress(done = 0, total = 2, bytesDone = 80, bytesTotal = 100)) }
    composeRule.waitForIdle()
    composeRule.runOnIdle { ui.value = ui.value.copy(progress = PickerProgress(done = 1, total = 2, bytesDone = 0, bytesTotal = 0)) }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("2 di 2").assertExists()
    // Senza avanzamento ("Rimuovi la posizione" spento) l'effetto e' indeterminato.
    composeRule.runOnIdle { ui.value = ui.value.copy(progress = null) }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("2 di 2").assertDoesNotExist()
  }
}
