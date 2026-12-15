package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.RowKind
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P1 (revisione Wave A): la finestra delle miniature segue la prima **e** l'ultima riga in vista. Scendendo, una riga entra dal fondo mentre la
 * prima riga della lista resta la stessa: le sue celle devono entrare fra quelle visibili (`visibleIds`, la prima parte di `ThumbnailLoader.window`)
 * subito, non quando cambia la riga in cima. Con la sonda sulla sola prima riga quella finestra non si rifaceva.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridThumbWindowEdgesTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private val padding = PaddingValues(top = 100.dp, bottom = 120.dp)
  private var scope: CoroutineScope? = null

  @Test
  fun unaRigaCheEntraDalFondoEntraFraLeVisibiliAncheSeLaPrimaRigaResta() {
    val loader = ControlledThumbnailLoader()
    val (state, _) = syntheticGrid(count = 1_200, loader = loader)
    composeRule.showThemed {
      scope = rememberCoroutineScope()
      MediaGrid(state = state, contentPadding = padding)
    }
    composeRule.waitUntil(5_000L) { state.layout != null }
    // La griglia parte in fondo (i piu' recenti): si sale di qualche schermata per avere dove scendere.
    scrollBy(state, -3f * composeRule.runOnIdle { state.viewport.height })
    awaitWindowCoversView(state)

    var bottomOnly = 0
    repeat(Events) {
      // Quanto scendere perche' entri la voce dopo l'ultima in vista, e di un soffio oltre: la riga in cima, quasi sempre, resta la stessa.
      val before = composeRule.runOnIdle { edges(state) }
      scrollBy(state, (before.reveal + Nudge).toFloat())
      val after = composeRule.runOnIdle { edges(state) }
      assertThat(after.lastIndex).isGreaterThan(before.lastIndex)
      val entered = composeRule.runOnIdle {
        val l = state.layout!!
        (before.lastIndex + 1..after.lastIndex).any { it < l.rowCount && l.rowKind(it) == RowKind.CELLS }
      }
      if (entered && after.firstIndex == before.firstIndex) bottomOnly++
      awaitWindowCoversView(state)
    }
    // Il caso che conta (solo il fondo cambia, con celle) dipende dalla geometria; con la Libreria sintetica capita a ogni passo o quasi.
    assumeTrue("Nessun passo ha cambiato solo l'ultima riga: la geometria non mette alla prova la sonda.", bottomOnly > 0)
  }

  /** La prima riga per la posizione della lista, l'ultima voce in vista e quanto scendere perche' entri quella dopo. */
  private class Edges(val firstIndex: Int, val lastIndex: Int, val reveal: Int)

  private fun edges(state: MediaGridState): Edges {
    val info = state.listState.layoutInfo
    val last = info.visibleItemsInfo.last()
    val reveal = (last.offset + last.size + info.mainAxisItemSpacing - info.viewportEndOffset).coerceAtLeast(0)
    return Edges(state.listState.firstVisibleItemIndex, last.index, reveal)
  }

  private fun scrollBy(state: MediaGridState, px: Float) {
    composeRule.runOnIdle { scope!!.launch { state.listState.scrollBy(px) } }
    composeRule.waitForIdle()
  }

  /** Aspetta che fra le visibili della finestra ci siano tutte le celle delle righe che la lista ha in vista (il piano gira fuori dal thread principale). */
  private fun awaitWindowCoversView(state: MediaGridState) {
    var missing: Set<MediaId> = emptySet()
    try {
      composeRule.waitUntil(5_000L) {
        missing = inView(state) - state.visibleIds.value.toSet()
        missing.isEmpty()
      }
    } catch (e: ComposeTimeoutException) {
      throw AssertionError("Celle in vista fuori dalla finestra delle miniature: ${missing.size}", e)
    }
  }

  private fun inView(state: MediaGridState): Set<MediaId> {
    val l = state.layout ?: return emptySet()
    val info = state.listState.layoutInfo
    val out = HashSet<MediaId>()
    for (item in info.visibleItemsInfo) {
      val row = item.index
      if (row >= l.rowCount || l.rowKind(row) != RowKind.CELLS) continue
      if (item.offset >= info.viewportEndOffset || item.offset + item.size <= info.viewportStartOffset) continue
      val first = l.firstItemIn(row)
      for (position in first until first + l.itemCountIn(row)) state.idAt(position)?.let(out::add)
    }
    return out
  }

  private companion object {
    const val Events = 10
    const val Nudge = 6
  }
}
