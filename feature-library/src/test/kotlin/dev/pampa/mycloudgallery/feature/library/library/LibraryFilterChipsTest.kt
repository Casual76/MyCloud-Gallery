package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidFilterSelection
import dev.antigravity.fluidengine.ui.fluid.toolbar.FluidToolbarPriority
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeTagPrefix
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.text.GalleryDates
import dev.pampa.mycloudgallery.feature.library.grid.CountingProbe
import dev.pampa.mycloudgallery.feature.library.grid.GridText
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.grid.showThemed
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave B1 (F6B, Fluid Engine 4.0 R38): la barra dei filtri rapidi della Libreria e' la fila di pillole di vetro dell'engine
 * (`FluidFilterChips`), con gli stessi filtri, nomi e ordine del menu della vista.
 *  - a Libreria intera non c'e' (la griglia resta com'era, i filtri stanno nel menu della vista);
 *  - a filtro attivo compare sotto la riga in alto, con la pillola del filtro accesa, e la griglia comincia sotto di lei;
 *  - una pillola sceglie il filtro (ricordato come dal menu); «Tutto» torna alla Libreria intera e la richiude;
 *  - in selezione lascia il posto (la barra delle azioni e' quella della selezione).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class LibraryFilterChipsTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private val chipsTag = GalleryChromeTagPrefix + LibraryFilterChipsTag

  private fun show(state: LibraryTabState) {
    composeRule.showThemed {
      LibraryTab(
        contentPadding = PaddingValues(bottom = 96.dp),
        backdropOut = {},
        onOpenViewer = {},
        onOpenSettings = {},
        state = state,
      )
    }
    composeRule.waitForIdle()
  }

  private fun chipsShown(): Boolean = composeRule.onAllNodesWithTag(chipsTag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

  @Test
  fun leRegoleDellaBarra() {
    fun shown(
      filter: LibraryFilter = LibraryFilter.VIDEOS,
      timeline: Boolean = true,
      permission: Boolean = false,
      empty: Boolean = false,
      searching: Boolean = false,
      selecting: Boolean = false,
    ) = libraryFilterChipsShown(filter, timeline, permission, empty, searching, selecting)
    assertThat(shown()).isTrue()
    assertThat(shown(filter = LibraryFilter.ALL)).isFalse()
    assertThat(shown(timeline = false)).isFalse()
    assertThat(shown(permission = true)).isFalse()
    assertThat(shown(empty = true)).isFalse()
    assertThat(shown(searching = true)).isFalse()
    assertThat(shown(selecting = true)).isFalse()
  }

  @Test
  fun lePilloleSonoIFiltriRapidi_TuttoEIlFiltroAccesoNonEsconoMaiDallaFila() {
    val labels = QuickFilters.map { it.name }
    val pills = libraryFilterPills(LibraryFilter.FAVORITES, labels)
    assertThat(pills.map { it.id }).containsExactlyElementsIn(QuickFilters.map { it.code }).inOrder()
    assertThat(pills.map { it.label }).containsExactlyElementsIn(labels).inOrder()
    val high = pills.filter { it.priority == FluidToolbarPriority.High }.map { it.id }
    assertThat(high).containsExactly(LibraryFilter.ALL.code, LibraryFilter.FAVORITES.code)
    // La selezione nuova: un altro filtro si sceglie, quello acceso toccato di nuovo non cambia niente.
    assertThat(libraryFilterOf(FluidFilterSelection.of(LibraryFilter.ALL.code), LibraryFilter.FAVORITES)).isEqualTo(LibraryFilter.ALL)
    assertThat(libraryFilterOf(FluidFilterSelection.of(LibraryFilter.FAVORITES.code), LibraryFilter.FAVORITES)).isNull()
    assertThat(libraryFilterOf(FluidFilterSelection.None, LibraryFilter.FAVORITES)).isNull()
    // "Modificate" non e' un filtro rapido: non si sceglie dalla fila.
    assertThat(libraryFilterOf(FluidFilterSelection.of(LibraryFilter.EDITED.code), LibraryFilter.FAVORITES)).isNull()
  }

  @Test
  fun aLibreriaInteraLaBarraNonCe() {
    show(syntheticLibraryState(count = 400))
    assertThat(chipsShown()).isFalse()
  }

  @Test
  fun aFiltroAttivoLaBarraCompareConLaPillolaAccesa_ELaGrigliaCominciaSottoDiLei() {
    val state = syntheticLibraryState(count = 400, filter = LibraryFilter.VIDEOS)
    show(state)
    assertThat(chipsShown()).isTrue()
    val video = composeRule.onAllNodesWithText("Video").fetchSemanticsNodes()
      .first { it.config.getOrNull(SemanticsProperties.Selected) != null }
    assertThat(video.config.getOrNull(SemanticsProperties.Selected)).isTrue()
    val all = composeRule.onAllNodesWithText("Tutto").fetchSemanticsNodes().first()
    assertThat(all.config.getOrNull(SemanticsProperties.Selected)).isFalse()
    // Ogni pillola e' un bersaglio di almeno 48 dp di altezza.
    assertThat(video.boundsInRoot.height / composeRule.density.density).isAtLeast(47.5f)
    // La griglia comincia sotto la barra: il suo margine alto supera il bordo basso della barra.
    val bar = composeRule.onNodeWithTag(chipsTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    composeRule.runOnIdle {
      assertThat(state.grid.viewport.padTop.toFloat()).isAtLeast(bar.bottom)
    }
  }

  @Test
  @Config(qualifiers = "w800dp-h1280dp-xhdpi")
  fun neiPreferitiLaPrimaDataPassaAlTitoloQuandoRaggiungeIFiltri() {
    val state = syntheticLibraryState(count = 2_000, filter = LibraryFilter.FAVORITES)
    show(state)
    val bar = composeRule.onNodeWithTag(chipsTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val title = hasAnyAncestor(hasTestTag("${GalleryChromeTagPrefix}titolo")) and hasText("Libreria")
    composeRule.runOnIdle { state.grid.listState.requestScrollToItem(0) }
    composeRule.onNode(title, useUnmergedTree = true).assertExists()
    // La prima intestazione arriverebbe a meta' della fila. Deve gia' aver ceduto la data alla barra in alto.
    composeRule.runOnIdle { state.grid.listState.requestScrollToItem(0, state.grid.viewport.padTop - bar.center.y.toInt()) }
    composeRule.waitForIdle()
    composeRule.onNode(title, useUnmergedTree = true).assertDoesNotExist()
    val first = GridText.date(checkNotNull(state.grid.layout).sections.first().firstDay)
    val day = GalleryDates.weekdayTitle(first, withYear = first.year != state.grid.currentDay.year)
    composeRule.onNode(hasAnyAncestor(hasTestTag("${GalleryChromeTagPrefix}titolo")) and hasText(day), useUnmergedTree = true).assertExists()
  }

  /** Review critica di Wave C (16/12): il titolo cede la data, ma e' la griglia che deve smettere di disegnarla sotto le pillole. */
  @Test
  @Config(qualifiers = "w800dp-h1280dp-xhdpi")
  fun sottoIFiltriLIntestazioneDellaGrigliaNonSiDisegna() {
    val state = syntheticLibraryState(count = 2_000, filter = LibraryFilter.FAVORITES)
    val probe = CountingProbe()
    state.grid.probe = probe
    show(state)
    val bar = composeRule.onNodeWithTag(chipsTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    composeRule.runOnIdle { state.grid.listState.requestScrollToItem(0) }
    composeRule.waitForIdle()
    assertThat(probe.headers[0]).isEqualTo(1f)
    // La prima intestazione arriva al bordo basso della fila: non deve gia' piu' vedersi.
    composeRule.runOnIdle { state.grid.listState.requestScrollToItem(0, state.grid.viewport.padTop - bar.bottom.toInt()) }
    composeRule.waitForIdle()
    assertThat(probe.headers[0]).isEqualTo(0f)
  }

  /** La stessa linea guida il calendario: con i filtri si apre sul mese che il titolo dice, non su quello gia' passato sotto le pillole. */
  @Test
  @Config(qualifiers = "w800dp-h1280dp-xhdpi")
  fun conIFiltriIlCalendarioSiApreSulMeseDelTitolo() {
    val state = syntheticLibraryState(count = 2_000, filter = LibraryFilter.FAVORITES)
    show(state)
    val bar = composeRule.onNodeWithTag(chipsTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val layout = checkNotNull(state.grid.layout)
    // Il primo giorno di un mese nuovo, con la sua intestazione sotto la fila dei filtri e il mese prima ancora visibile sopra.
    val section = (1 until layout.sections.size).first { layout.sections[it].firstDay / 100 != layout.sections[it - 1].firstDay / 100 }
    val row = (0 until layout.rowCount).first { layout.sectionOfRow(it) == section }
    composeRule.runOnIdle { state.grid.listState.requestScrollToItem(row, state.grid.viewport.padTop - bar.center.y.toInt()) }
    composeRule.waitForIdle()
    val day = GridText.date(layout.sections[section].firstDay)
    composeRule.onNodeWithTag("${GalleryChromeTagPrefix}titolo").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag(CalendarTag).assertExists()
    composeRule.onNodeWithTag(dayTag(day)).assertExists()
  }

  @Test
  fun unaPillolaSceglieIlFiltro_ETuttoRichiudeLaBarra() {
    val state = syntheticLibraryState(count = 400, filter = LibraryFilter.VIDEOS)
    show(state)
    composeRule.onNodeWithText("Tutto").performClick()
    composeRule.waitForIdle()
    assertThat(state.filter).isEqualTo(LibraryFilter.ALL)
    assertThat(state.preferences.filter.value).isEqualTo(LibraryFilter.ALL)
    assertThat(chipsShown()).isFalse()
    // Riaperta dal menu della vista, la barra torna con il filtro scelto.
    composeRule.onNodeWithContentDescription("Vista").performClick()
    composeRule.onNodeWithText("Preferiti").performClick()
    composeRule.waitForIdle()
    assertThat(state.filter).isEqualTo(LibraryFilter.FAVORITES)
    assertThat(chipsShown()).isTrue()
  }

  @Test
  fun inSelezioneLaBarraLasciaIlPosto() {
    val state = syntheticLibraryState(count = 400, filter = LibraryFilter.VIDEOS)
    show(state)
    assertThat(chipsShown()).isTrue()
    composeRule.runOnIdle { state.grid.startSelecting() }
    composeRule.waitForIdle()
    assertThat(chipsShown()).isFalse()
  }
}
