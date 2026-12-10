package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifica [MediaGridFastScrollTarget] (`F7.25`, MG-04): espone le righe reali della griglia, resta sicuro su
 * griglia vuota senza layout, e porta la lista all'indice richiesto marcando `userScrolled = true` e contando il salto.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class MediaGridFastScrollTargetTest {

  private val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  @Test
  fun senzaLayoutRestituisceZeroENonCrasha() {
    val (state, _) = syntheticGrid(count = 0)
    val target = MediaGridFastScrollTarget(state)
    assertThat(target.totalItems).isEqualTo(0)
    assertThat(target.visibleItems).isEqualTo(0)
    assertThat(target.firstIndex).isEqualTo(0)
    assertThat(target.fractionalFirstIndex).isEqualTo(0f)
    assertThat(target.isScrollInProgress).isFalse()
  }

  @Test
  fun sullaGrigliaMontataEsponeLeRigheEScorreAllIndiceRichiesto() {
    val (state, _) = syntheticGrid(count = 300)
    var scope: CoroutineScope? = null
    var target: MediaGridFastScrollTarget? = null
    composeRule.showThemed {
      scope = rememberCoroutineScope()
      target = MediaGridFastScrollTarget(state)
      Box(Modifier.fillMaxSize()) {
        MediaGrid(state = state, onOpen = {})
      }
    }
    composeRule.waitUntil(5_000L) { (target?.totalItems ?: 0) > 10 && (target?.visibleItems ?: 0) > 0 }
    val fast = target!!
    assertThat(fast.totalItems).isGreaterThan(10)
    assertThat(fast.visibleItems).isGreaterThan(0)
    assertThat(fast.firstIndex).isAtLeast(0)

    assertThat(state.fastScrollRequests).isEqualTo(0)
    composeRule.runOnIdle { scope!!.launch { fast.scrollToIndex(0) } }
    composeRule.waitForIdle()
    assertThat(state.userScrolled).isTrue()
    assertThat(fast.firstIndex).isEqualTo(0)
    // MG-04: ogni salto dello scorrimento rapido si conta, cosi' la griglia sa di muoversi per lui (`inMotion`).
    assertThat(state.fastScrollRequests).isEqualTo(1)
  }

  @Test
  fun ilPiedeInFondoNonVieneContatoNelleRigheVisibili() {
    val (state, _) = syntheticGrid(count = 12)
    var target: MediaGridFastScrollTarget? = null
    composeRule.showThemed {
      target = MediaGridFastScrollTarget(state)
      Box(Modifier.fillMaxSize()) {
        MediaGrid(
          state = state,
          onOpen = {},
          footer = { Box(Modifier.fillMaxWidth().height(60.dp)) },
        )
      }
    }
    composeRule.waitUntil(5_000L) {
      state.listState.layoutInfo.visibleItemsInfo.any { it.key == FooterKey }
    }
    val fast = target!!
    val rawVisible = state.listState.layoutInfo.visibleItemsInfo.size
    assertThat(fast.totalItems).isGreaterThan(0)
    assertThat(fast.visibleItems).isEqualTo(rawVisible - 1)
    assertThat(fast.visibleItems).isAtMost(fast.totalItems)
  }
}
