package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryCellCustomAction
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La stessa geometria resta in uso finché il layout nuovo aspetta lo scorrimento. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridRevocationTest {
  private val compose = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private val state = syntheticGrid(count = 400).first
  private val original = state.view

  private fun retain(indices: List<Int>): TimelineView =
    InMemoryTimelineView(original.snapshot.subsetOf(indices, original.snapshot.seq + 1), LibraryFilter.ALL)

  private fun without(id: MediaId) = retain((0 until original.size).filter { original.snapshot.idAt(it) != id })

  @Test
  fun b8r5_p2_unArrivoNonInterrompeIlTrascinamentoEIlLayoutEntraAlRilascio() {
    compose.showThemed { MediaGrid(state) }
    val a = state.idAt(0)!!
    val b = state.idAt(1)!!
    val c = state.idAt(2)!!
    val next = without(b)
    compose.runOnIdle {
      state.startSelecting()
      state.selection.beginDrag(0, state.positionIds)
      state.selection.dragTo(1)
      state.view = next
    }
    compose.waitForIdle()
    assertThat(state.selection.isDragging).isTrue()
    assertThat(state.shownView).isSameInstanceAs(original)
    compose.runOnIdle {
      state.selection.dragTo(2)
      assertThat(state.selection.selected.value.ids).containsExactly(a, c)
      state.selection.endDrag()
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(next)
    assertThat(state.selection.selected.value.ids).containsExactly(a, c)
  }

  @Test
  fun b8r5_p2_ctrlAERipristinoDiTuttiNonCercanoOgniIdNellaVistaDaCuiProviene() {
    var lookups = 0
    state.view = object : TimelineView by original {
      override fun viewIndexOf(id: MediaId): Int {
        lookups++
        return original.viewIndexOf(id)
      }
    }
    state.selection.toggle(original.snapshot.idAt(1))
    lookups = 0
    state.selectAllInView()
    assertThat(state.selection.selected.value.size).isEqualTo(original.size)
    assertThat(lookups).isEqualTo(0)
    state.stopSelecting()
    state.restoreSelection(SavedSelection(emptyList(), all = true))
    assertThat(state.selection.selected.value.size).isEqualTo(original.size)
    assertThat(lookups).isEqualTo(0)
    state.stopSelecting()
    state.restoreSelection(SavedSelection(listOf(original.snapshot.idAt(0).value), all = false))
    assertThat(lookups).isEqualTo(1)
  }

  @Test
  fun b8r5_p2_laChiaveDelViewerNonRitrovaLaMiniaturaDellaCellaRevocata() {
    compose.showThemed { MediaGrid(state) }
    val id = original.snapshot.idAt(0)
    val key = state.viewerAnchor.thumbKey(id)
    assertThat(key.mediaId).isEqualTo(id)
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = without(id)
      assertThat(state.viewerAnchor.thumbKey(id).mediaId).isNotEqualTo(id)
      assertThat(state.viewerAnchor.thumbKey(id)).isNotEqualTo(key)
    }
  }

  @Test
  fun b8r5_p2_ilSalvataggioInFondoRipiegaSulPiuRecenteRimasto() {
    compose.showThemed { MediaGrid(state) }
    val newest = original.snapshot.idAt(0)
    assertThat(state.savePosition()!!.mediaId).isEqualTo(newest.value)
    compose.runOnIdle {
      state.view = without(newest)
      val saved = state.savePosition()
      assertThat(saved).isNotNull()
      assertThat(saved!!.atNewest).isTrue()
      assertThat(saved.mediaId).isEqualTo(original.snapshot.idAt(1).value)
      state.view = retain(emptyList())
      assertThat(state.savePosition()).isNull()
    }
  }

  @Test
  fun b8r5_p2_ilSalvataggioAlCentroRipiegaSuUnVicinoConLoStessoScostamento() {
    compose.showThemed { MediaGrid(state) }
    compose.runOnIdle {
      state.userScrolled = true
      state.listState.requestScrollToItem(state.layout!!.rowCount / 2)
    }
    compose.waitForIdle()
    val before = state.savePosition()!!
    assertThat(before.atNewest).isFalse()
    val index = original.viewIndexOf(MediaId(before.mediaId))
    compose.runOnIdle {
      state.view = without(MediaId(before.mediaId))
      val saved = state.savePosition()
      assertThat(saved).isNotNull()
      assertThat(saved!!.mediaId).isAnyOf(original.snapshot.idAt(index - 1).value, original.snapshot.idAt(index + 1).value)
      assertThat(saved.fy).isEqualTo(before.fy)
      assertThat(saved.screenFraction).isEqualTo(before.screenFraction)
    }
  }

  @Test
  fun b8r5_p2_talkBackRicontrollaIlComandoAncheSeIlNodoNonHaEsclusioni() {
    val gate = CommandGate(original)
    state.view = gate
    val opened = mutableListOf<MediaId>()
    val shared = mutableListOf<MediaId>()
    compose.showThemed {
      MediaGrid(state, onOpen = { opened += it }, cellActions = { id, _ ->
        listOf(GalleryCellCustomAction("Condividi") { shared += id; true })
      })
    }
    val node = compose.onAllNodes(hasClickAction()).onFirst().fetchSemanticsNode()
    val id = original.snapshot.idAt(node.config[SemanticsProperties.CollectionItemInfo].rowIndex)
    val click = node.config[SemanticsActions.OnClick].action!!
    val longClick = node.config[SemanticsActions.OnLongClick].action!!
    val share = node.config[SemanticsActions.CustomActions].single().action
    compose.runOnIdle {
      gate.denied = id
      assertThat(state.interaction.excluded).isNull()
      assertThat(click()).isTrue()
      assertThat(longClick()).isTrue()
      assertThat(share()).isFalse()
      assertThat(opened).isEmpty()
      assertThat(shared).isEmpty()
      assertThat(state.selecting).isFalse()
    }
  }

  @Test
  fun b8r5_ancheLeAggiunteDiretteRifiutanoGliIdRevocati() {
    val a = original.snapshot.idAt(0)
    val b = original.snapshot.idAt(1)
    state.view = without(b)
    state.selection.toggle(b)
    assertThat(state.selection.isActive).isFalse()
    state.selection.selectAll(listOf(a, b))
    assertThat(state.selection.selected.value.ids).containsExactly(a)
  }

  @Test
  fun b8r5_unaCellaRevocataNonForniscePiuAlViewerRiferimentoOAncora() {
    compose.showThemed { MediaGrid(state) }
    val id = original.snapshot.idAt(0)
    assertThat(state.viewerItems.refOrNull(id)).isNotNull()
    assertThat(state.viewerAnchor.boundsOf(id)).isNotNull()
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = without(id)
      assertThat(state.viewerItems.refOrNull(id)).isNull()
      assertThat(state.viewerAnchor.boundsOf(id)).isNull()
    }
  }

  @Test
  fun b8r5_intervalloESezioneSaltanoLaCellaRevocataAncheAlRitorno() {
    compose.showThemed { MediaGrid(state) }
    compose.runOnIdle {
      val a = state.idAt(0)!!
      val b = state.idAt(1)!!
      val c = state.idAt(2)!!
      state.fastScrolling = true
      state.view = without(b)
      state.selection.beginDrag(0, state.positionIds)
      state.selection.dragTo(2)
      assertThat(state.selection.selected.value.ids).containsExactly(a, c)
      state.selection.dragTo(1)
      assertThat(state.selection.selected.value.ids).containsExactly(a)
      state.selection.endDrag()
      state.toggleSection(0, 3)
      assertThat(state.selection.selected.value.ids).containsExactly(a, c)
      assertThat(state.sectionFullySelected(0, 3)).isTrue()
      state.toggleSection(0, 3)
      assertThat(state.selection.isActive).isFalse()
    }
  }

  @Test
  fun b8r5_selezionaGiornoETuttoRipulisconoAncheUnaSelezioneGiaContaminata() {
    compose.showThemed { MediaGrid(state) }
    compose.runOnIdle {
      val b = state.idAt(1)!!
      state.fastScrolling = true
      state.view = without(b)
      state.selection.selectAll(listOf(b))
      state.toggleSection(0, 3)
      assertThat(state.selection.selected.value.ids).containsExactly(state.idAt(0), state.idAt(2))
      state.selection.selectAll(listOf(b))
      state.selectAllInView()
      assertThat(state.selection.selected.value.ids).doesNotContain(b)
      assertThat(state.selection.selected.value.size).isEqualTo(original.size - 1)
    }
  }

  @Test
  fun b8r5_talkBackNonEsegueAzioniCheAvevaGiaLettoPrimaDellaRevoca() {
    val opened = mutableListOf<MediaId>()
    val shared = mutableListOf<MediaId>()
    compose.showThemed {
      MediaGrid(state, onOpen = { opened += it }, cellActions = { id, _ ->
        listOf(GalleryCellCustomAction("Condividi") { shared += id; true })
      })
    }
    val node = compose.onAllNodes(hasClickAction()).onFirst().fetchSemanticsNode()
    val click = node.config[SemanticsActions.OnClick].action!!
    val longClick = node.config[SemanticsActions.OnLongClick].action!!
    val share = node.config[SemanticsActions.CustomActions].single().action
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = retain(emptyList())
      click()
      longClick()
      share()
      assertThat(opened).isEmpty()
      assertThat(shared).isEmpty()
      assertThat(state.selecting).isFalse()
      assertThat(state.selection.isActive).isFalse()
    }
  }

  @Test
  fun b8r5_talkBackContaEPosizionaNellaStessaVistaAncheColLayoutTrattenuto() {
    state.level = GridLevel.ALL
    compose.showThemed { MediaGrid(state) }
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = retain(listOf(3, 5))
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(original)
    val collection = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo))
      .onFirst().fetchSemanticsNode().config[SemanticsProperties.CollectionInfo]
    assertThat(collection.rowCount).isEqualTo(2)
    val positions = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
      .map { it.config[SemanticsProperties.CollectionItemInfo].rowIndex }
    assertThat(positions).containsExactly(0, 1)
  }

  @Test
  fun b8r5_unGiornoSenzaCelleNonHaIntestazioneNeDataAgganciata() {
    compose.showThemed { MediaGrid(state) }
    val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    assertThat(headings.fetchSemanticsNodes()).isNotEmpty()
    val line = state.viewport.height / 2
    assertThat(state.shownDateUnder(line)).isNotNull()
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = retain(emptyList())
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(original)
    assertThat(headings.fetchSemanticsNodes()).isEmpty()
    assertThat(state.shownDateUnder(line)).isNull()
  }

  @Test
  fun b8r5_leRigheCheEntranoDopoLaRevocaNonChiedonoImmaginiAlCaricatore() {
    val loader = state.loader as ControlledThumbnailLoader
    compose.showThemed { MediaGrid(state) }
    val before = loader.states.keys.toSet()
    assertThat(before).isNotEmpty()
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = retain(emptyList())
      state.listState.requestScrollToItem(0)
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(original)
    assertThat(state.listState.firstVisibleItemIndex).isEqualTo(0)
    assertThat(loader.states.keys - before).isEmpty()
  }

  @Test
  fun b8r5_unPianoVecchioNonSpostaLIndiceDiUnaCellaNelNuovoSnapshot() {
    compose.showThemed { MediaGrid(state) }
    val b = original.snapshot.idAt(2)
    val layout = state.layout!!
    val rows = ThumbWindowRows(layout, original, 0 until layout.rowCount, IntRange.EMPTY, IntRange.EMPTY)
    compose.runOnIdle { state.view = without(original.snapshot.idAt(0)) }
    compose.waitForIdle()
    assertThat(state.shownView.snapshot.indexOf(b)).isEqualTo(1)
    // Termina in ritardo il piano della vista precedente, dove B era alla posizione 2.
    GridThumbWindow(state).plan(rows)
    assertThat(state.indexOf(b)).isEqualTo(1)
  }
}
