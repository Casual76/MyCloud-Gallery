package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryCellCustomAction
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Lavoro della griglia reale per gesto, indipendente dal tempo impiegato dall'host. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
class GridSemanticsWorkTest {
  private val compose = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  /** Conta le ricerche per id dalle due porte: il posto nella vista e il posto nell'istantanea (`MediaGridState.indexOf`). */
  private class CountingView(private val base: TimelineView) : TimelineView by base {
    var lookups = 0
    var snapshotLookups = 0

    override val snapshot: TimelineSnapshot = object : TimelineSnapshot by base.snapshot {
      override fun indexOf(id: MediaId): Int {
        snapshotLookups++
        return base.snapshot.indexOf(id)
      }
    }

    override fun viewIndexOf(id: MediaId): Int {
      lookups++
      return base.viewIndexOf(id)
    }
  }

  @Test
  fun scorrimentoESaltiRestanoNelBudgetDiRicerchePerId() {
    val loader = ControlledThumbnailLoader()
    // Layout e piano finiscono nello stesso turno. Fra due passi basta la sincronizzazione di Compose.
    val (state, library) = syntheticGrid(
      count = 100_000, loader = loader, layoutDispatcher = Dispatchers.Unconfined, planDispatcher = Dispatchers.Unconfined,
    )
    val view = CountingView(FilteredTimelineView(library.index(), LibraryFilter.ALL))
    state.view = view
    val probe = CountingProbe()
    state.probe = probe
    // Con le azioni, come nella Libreria: lo stato «preferito» arriva dalla posizione già trovata e non costa un'altra ricerca.
    compose.showThemed {
      MediaGrid(state, contentPadding = PaddingValues(vertical = 80.dp), cellActions = { _, favorite ->
        listOf(GalleryCellCustomAction(if (favorite) "Togli" else "Preferito") { true })
      })
    }
    val layout = checkNotNull(state.layout)
    assertThat(layout.rowCount).isEqualTo(18_315)
    assertThat(state.viewport.width).isEqualTo(1_280)
    assertThat(state.viewport.height).isEqualTo(736)
    val middle = layout.rowCount / 2
    compose.runOnIdle {
      state.userScrolled = true
      state.listState.requestScrollToItem(middle, 10)
    }
    compose.waitForIdle()

    // Stesso avvio della sonda del 16/12. La prima bitmap invalida la semantica, la seconda cambia solo il disegno.
    val id = state.idAt(layout.firstItemIn(middle))!!
    val key = loader.states.keys.single { it.mediaId == id }
    view.lookups = 0
    compose.runOnIdle { loader.deliver(key, ImageBitmap(8, 8)) }
    compose.waitForIdle()
    val first = view.lookups
    view.lookups = 0
    compose.runOnIdle { loader.deliver(key, ImageBitmap(8, 8)) }
    compose.waitForIdle()
    val replacement = view.lookups

    fun scroll(px: Float) {
      compose.runOnIdle { state.listState.dispatchRawDelta(px) }
      compose.waitForIdle()
    }
    repeat(16) { scroll(4f) }

    probe.cells.clear()
    view.lookups = 0
    repeat(32) { scroll(32f) }
    val steps = view.lookups
    val stepCells = probe.cells.values.sum()

    probe.cells.clear()
    view.lookups = 0
    for (jump in 1..10) {
      compose.runOnIdle { state.listState.requestScrollToItem(middle + 80 * jump) }
      compose.waitForIdle()
    }
    val jumps = view.lookups
    val jumpCells = probe.cells.values.sum()
    println("MediaGrid: prima=$first cambio=$replacement passi=$steps ($stepCells celle) salti=$jumps ($jumpCells celle)")
    // Fissiamo il ricambio delle celle per non premiare un gesto saltato. Wave A misurava 86 e 843 ricerche.
    // Il 5% in più (arrotondato per eccesso) assorbe piccole variazioni del riuso dei nodi in Compose.
    assertThat(stepCells).isEqualTo(46)
    assertThat(jumpCells).isEqualTo(454)
    assertThat(steps).isAtMost(91)
    assertThat(jumps).isAtMost(886)
    // Con la vista mostrata in pari la posizione nell'istantanea si ricava da quella già trovata: nessuna ricerca, senza margine.
    assertThat(view.snapshotLookups).isEqualTo(0)
    assertThat(first).isEqualTo(1)
    assertThat(replacement).isEqualTo(0)
  }

  /** La posizione è nella vista autorizzata: durante il ritardo del layout i segni non si leggono alla stessa posizione della vista mostrata. */
  @Test
  fun leAzioniRicevonoIlPreferitoDelMediaAncheSeLaVistaMostrataERimastaIndietro() {
    val (state, _) = syntheticGrid(count = 400, level = GridLevel.ALL)
    val original = state.view
    fun favorite(index: Int) = CellFlags.has(original.snapshot.flagsAt(index), CellFlags.FAVORITE)
    val plain = (2 until 60).first { !favorite(it) }
    val starred = (plain + 1 until 100).first { favorite(it) }
    // Nella vista nuova il preferito è al posto 1. Nella vista mostrata al posto 1 c'è un'altra foto, non preferita.
    assertThat(favorite(1)).isFalse()
    val received = mutableMapOf<MediaId, Boolean>()
    compose.showThemed { MediaGrid(state, cellActions = { id, favorite -> received[id] = favorite; emptyList() }) }
    compose.runOnIdle {
      received.clear()
      state.fastScrolling = true
      state.view = InMemoryTimelineView(original.snapshot.subsetOf(listOf(plain, starred), original.snapshot.seq + 1), LibraryFilter.ALL)
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(original)
    assertThat(compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()).hasSize(2)
    assertThat(received).containsExactly(original.snapshot.idAt(plain), false, original.snapshot.idAt(starred), true)
  }

  @Test
  fun ilPostoCambiaMaDescrizioneEAzioniRestanoDelMediaFincheAutorizzato() {
    val (state, _) = syntheticGrid(count = 400, level = GridLevel.ALL)
    val original = state.view
    val id = original.snapshot.idAt(5)
    val opened = mutableListOf<MediaId>()
    val shared = mutableListOf<MediaId>()
    lateinit var strings: GridStrings
    compose.showThemed {
      strings = rememberGridStrings()
      MediaGrid(state, onOpen = { opened += it }, cellActions = { media, _ ->
        listOf(GalleryCellCustomAction("Condividi") { shared += media; true })
      })
    }
    val remaining = original.snapshot.subsetOf(listOf(3, 5), original.snapshot.seq + 1)
    compose.runOnIdle {
      state.fastScrolling = true
      state.view = InMemoryTimelineView(remaining, LibraryFilter.ALL)
    }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(original)
    val collection = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo))
      .fetchSemanticsNodes().single().config[SemanticsProperties.CollectionInfo]
    assertThat(collection.rowCount).isEqualTo(2)
    val cells = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
    assertThat(cells.map { it.config[SemanticsProperties.CollectionItemInfo].rowIndex }).containsExactly(0, 1)
    val cell = cells.single { it.config[SemanticsProperties.CollectionItemInfo].rowIndex == 1 }.config
    val item = cell[SemanticsProperties.CollectionItemInfo]
    assertThat(item.rowSpan).isEqualTo(1)
    assertThat(item.columnIndex).isEqualTo(0)
    assertThat(item.columnSpan).isEqualTo(1)
    val description = GridText.describe(original.snapshot, 5, strings, state.placeNames, ZoneId.systemDefault())
    assertThat(cell[SemanticsProperties.ContentDescription]).containsExactly(description)
    val click = cell[SemanticsActions.OnClick].action!!
    val longClick = cell[SemanticsActions.OnLongClick].action!!
    val share = cell[SemanticsActions.CustomActions].single()
    assertThat(share.label).isEqualTo("Condividi")
    compose.runOnIdle {
      assertThat(click()).isTrue()
      assertThat(share.action()).isTrue()
      // Callback già consegnati al servizio, prima ancora che Compose aggiorni il nodo.
      state.view = InMemoryTimelineView(original.snapshot.subsetOf(listOf(3), remaining.seq + 1), LibraryFilter.ALL)
      assertThat(click()).isFalse()
      assertThat(longClick()).isFalse()
      assertThat(share.action()).isFalse()
      assertThat(state.selecting).isFalse()
      assertThat(opened).containsExactly(id)
      assertThat(shared).containsExactly(id)
    }
  }
}
