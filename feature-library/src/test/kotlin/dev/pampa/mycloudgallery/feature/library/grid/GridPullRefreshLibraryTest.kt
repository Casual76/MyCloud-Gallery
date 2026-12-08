package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.library.library.LibraryCommands
import dev.pampa.mycloudgallery.feature.library.library.LibraryTab
import dev.pampa.mycloudgallery.feature.library.library.LibraryTabState
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Audit 7 (cantiere 1): il tira-per-aggiornare **vero** della Libreria, composta. Dal bordo alto con la lista in cima (il gesto naturale), oltre il
 * fondo (i piu' recenti, fase H), con la Libreria vuota (niente lista: il contenuto fermo si trascina lo stesso) e con il comando esplicito per
 * TalkBack. Ogni volta un aggiornamento solo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class GridPullRefreshLibraryTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private class RefreshCommands : LibraryCommands {
    var refreshes = 0
    override val canRefresh: Boolean get() = true
    override suspend fun refresh() {
      refreshes++
    }
  }

  private fun show(commands: RefreshCommands, count: Int = 600): LibraryTabState {
    val state = syntheticLibraryState(count = count, commands = commands)
    composeRule.showThemed {
      LibraryTab(contentPadding = PaddingValues(bottom = 96.dp), backdropOut = {}, onOpenViewer = {}, onOpenSettings = {}, state = state)
    }
    composeRule.waitForIdle()
    return state
  }

  /** Un dito che si muove piano per [distance] della schermata (positivo = scende) e si alza fermo: un tiro, non un lancio. */
  private fun drag(distance: Float) {
    composeRule.onRoot().performTouchInput {
      val start = Offset(width * 0.5f, if (distance > 0f) height * 0.3f else height * 0.75f)
      down(start)
      val steps = 40
      for (i in 1..steps) {
        moveTo(start + Offset(0f, height * distance * i / steps))
        advanceEventTime(16)
      }
      repeat(6) { move(); advanceEventTime(16) }
      up()
    }
    composeRule.waitForIdle()
    composeRule.mainClock.advanceTimeBy(3_000)
    composeRule.waitForIdle()
  }

  @Test
  fun conLaListaInCimaTirandoDalBordoAltoLaLibreriaSiAggiorna() {
    val commands = RefreshCommands()
    val state = show(commands)
    composeRule.runOnIdle {
      state.grid.userScrolled = true
      state.grid.listState.requestScrollToItem(0, 0)
    }
    composeRule.waitForIdle()
    assertThat(state.grid.listState.firstVisibleItemIndex).isEqualTo(0)
    assertThat(state.grid.listState.firstVisibleItemScrollOffset).isEqualTo(0)

    drag(0.4f)

    assertThat(commands.refreshes).isEqualTo(1)
    // La lista non si e' mossa: il tiro e' del bordo.
    assertThat(state.grid.listState.firstVisibleItemIndex).isEqualTo(0)
  }

  @Test
  fun aMetaLibreriaIlDitoCheScendeScorreENonAggiorna() {
    val commands = RefreshCommands()
    val state = show(commands)
    composeRule.runOnIdle {
      state.grid.userScrolled = true
      state.grid.listState.requestScrollToItem(state.grid.layout!!.rowCount / 2, 0)
    }
    composeRule.waitForIdle()
    val before = state.grid.listState.firstVisibleItemIndex

    drag(0.2f)

    assertThat(commands.refreshes).isEqualTo(0)
    assertThat(state.grid.listState.firstVisibleItemIndex).isLessThan(before)
  }

  @Test
  fun oltreIlFondoTirandoLaLibreriaSiAggiornaAncora() {
    val commands = RefreshCommands()
    show(commands)
    drag(-0.6f)
    assertThat(commands.refreshes).isEqualTo(1)
  }

  @Test
  fun laLibreriaVuotaSiAggiornaTirandoDaiDueBordi() {
    val commands = RefreshCommands()
    show(commands, count = 0)

    drag(0.4f)
    assertThat(commands.refreshes).isEqualTo(1)

    drag(-0.4f)
    assertThat(commands.refreshes).isEqualTo(2)
  }

  @Test
  fun ilComandoPerTalkBackAggiornaLaLibreria() {
    val commands = RefreshCommands()
    show(commands)

    composeRule.onNodeWithTag(GridPullCommandTag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
    composeRule.mainClock.advanceTimeBy(3_000)
    composeRule.waitForIdle()

    assertThat(commands.refreshes).isEqualTo(1)
  }

  @Test
  fun ilComandoCeAncheConLaLibreriaVuota() {
    val commands = RefreshCommands()
    show(commands, count = 0)

    composeRule.onNodeWithTag(GridPullCommandTag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
    composeRule.mainClock.advanceTimeBy(3_000)
    composeRule.waitForIdle()

    assertThat(commands.refreshes).isEqualTo(1)
  }
}
