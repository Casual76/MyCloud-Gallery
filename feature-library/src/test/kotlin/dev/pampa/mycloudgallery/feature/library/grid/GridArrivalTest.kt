package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.places.testing.FakePlaceData
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Due giorni in fondo hanno posti diversi. Il layout resta quello iniziale anche dopo l'arrivo dei dati. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridArrivalTest {
  private val compose = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private val state = syntheticGrid(count = GridLayoutStore.SyncLimit + 20, layoutDispatcher = Dispatchers.Unconfined).first
  private val source = state.view.snapshot
  private val days = object : TimelineSnapshot by source {
    override fun localDayAt(i: Int) = when {
      i < 3 -> 20251009
      i < 6 -> 20251008
      else -> 20251007
    }
    override fun placeAt(i: Int) = when {
      i < 3 -> FakePlaceData.ROMA.place.id.value
      i < 6 -> FakePlaceData.MILANO.place.id.value
      else -> 0
    }
  }
  private val first = InMemoryTimelineView(days.subsetOf((1 until days.size).toList(), 2), LibraryFilter.ALL)
  private var label: MediaGridSection? = null
  private var line by mutableStateOf(0.dp)

  private fun show() {
    state.view = first
    compose.showThemed {
      val density = LocalDensity.current
      label = rememberMediaGridSection(state, with(density) { state.viewport.height.toDp() } - line)
      MediaGrid(state)
    }
    compose.runOnIdle { state.pinching = true }
    compose.onNodeWithText("Roma").assertExists()
    compose.onNodeWithText("Milano").assertExists()
    assertThat(label?.place).isEqualTo("Roma")
  }

  private fun arrive(next: TimelineView) {
    compose.runOnIdle { runBlocking { state.followViews(flowOf(next), doseMillis = 0) } }
    compose.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(first)
    assertThat(state.authorizedView).isSameInstanceAs(next)
  }

  @Test
  fun b8r5_p2_soloAggiunteNonSpengonoLuoghiNePreriscaldamentoNelLayoutGrandeTrattenuto() {
    show()
    arrive(InMemoryTimelineView(days, LibraryFilter.ALL))
    assertThat(label?.place).isEqualTo("Roma")
    compose.onNodeWithText("Roma").assertExists()
    compose.onNodeWithText("Milano").assertExists()
    assertThat(state.interaction.excluded).isNull()
  }

  @Test
  fun b8r5_p2_laRevocaSpegneSoloIlLuogoDelGiornoInteressatoAncheNellaBarra() {
    show()
    // Stesso numero di foto: entra la 0, esce la 1. La 2 resta a Roma.
    arrive(InMemoryTimelineView(days.subsetOf((0 until days.size).filter { it != 1 }, 3), LibraryFilter.ALL))
    assertThat(label).isNotNull()
    assertThat(label?.place).isNull()
    compose.onNodeWithText("Roma").assertDoesNotExist()
    compose.onNodeWithText("Milano").assertExists()
    compose.runOnIdle { line = 180.dp }
    compose.waitForIdle()
    assertThat(label?.place).isEqualTo("Milano")
  }

  @Test
  fun b8r5_p2_indiceEFiltroSonoGiaProntiSulThreadDellaUiAncheDuranteLaDose() = runBlocking {
    val ui = Thread.currentThread()
    val base = InMemoryTimelineView(days, LibraryFilter.VIDEOS)
    var indexThread: Thread? = null
    var mapThread: Thread? = null
    val next = object : TimelineView by base {
      private val index by lazy { indexThread = Thread.currentThread(); base.snapshot }
      private val filtered by lazy { mapThread = Thread.currentThread(); base }
      override val size: Int get() = filtered.size
      override fun viewIndexOf(id: MediaId): Int =
        if (index.indexOf(id) < 0) -1 else filtered.viewIndexOf(id)
    }
    state.fastScrolling = true
    state.updateVisibleIds(listOf(days.idAt(1)))
    val job = launch { state.followViews(flowOf(next), now = { 0L }) }
    try {
      state.viewerItems.view.first { it === next }
      assertThat(state.view).isNotSameInstanceAs(next)
      assertThat(indexThread).isNotNull()
      assertThat(mapThread).isNotNull()
      assertThat(indexThread).isNotSameInstanceAs(ui)
      assertThat(mapThread).isNotSameInstanceAs(ui)
    } finally {
      job.cancelAndJoin()
    }
  }
}
