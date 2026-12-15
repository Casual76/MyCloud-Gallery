package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave A1 (120 Hz): i fogli "Elimina dal telefono" e "Nascondi" (gruppi) stanno sempre alla radice della Libreria, e ogni tocco in selezione
 * cambia la selezione. Chiusi non la leggono e non la scorrono (`onPhone`, i flag e i gruppi dell'indice): mai aperti non compongono niente,
 * chiusi dopo un'apertura tengono i fatti di allora; riaperti rileggono la selezione di adesso.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class LibrarySheetsClosedTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  /** Conta le domande "quali hanno una copia sul telefono": il foglio "Elimina" la fa a ogni selezione che legge. */
  private class CountingCommands : LibraryCommands {
    var onPhoneCalls = 0

    override val canDeleteFromPhone: Boolean get() = true

    override fun onPhone(ids: Set<MediaId>): Set<MediaId> {
      onPhoneCalls++
      return ids
    }
  }

  private val commands = CountingCommands()
  private val state by lazy { syntheticLibraryState(count = 60, commands = commands) }
  private var deleting by mutableStateOf(false)
  private var hiding by mutableStateOf(false)

  private fun show() {
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
        val modalHost = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
          Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) {
            LibraryDeleteSheet(visible = deleting, state = state, onDismiss = { deleting = false })
            LibraryHideGroupSheet(visible = hiding, state = state, onDismiss = { hiding = false })
          }
          FluidGlassModalHost(state = modalHost, backdrop = backdrop)
        }
      }
    }
    composeRule.waitForIdle()
  }

  /** Sceglie i primi [howMany] elementi della vista, come farebbero dei tocchi in selezione. */
  private fun select(howMany: Int): Set<MediaId> {
    var ids: Set<MediaId> = emptySet()
    composeRule.runOnIdle {
      if (!state.grid.selecting) state.grid.startSelecting()
      val view = state.grid.view
      val snapshot = view.snapshot
      ids = (0 until howMany).map { snapshot.idAt(view.snapshotIndex(it)) }.toSet()
      state.grid.selection.selectAll(ids.toList())
    }
    composeRule.waitForIdle()
    return ids
  }

  private fun showDeleting(on: Boolean) {
    composeRule.runOnIdle { deleting = on }
    composeRule.waitForIdle()
  }

  private fun showHiding(on: Boolean) {
    composeRule.runOnIdle { hiding = on }
    composeRule.waitForIdle()
  }

  private fun assertShown(text: String) = composeRule.onAllNodesWithText(text, substring = true).onFirst().assertExists()

  private fun assertNotShown(text: String) = composeRule.onAllNodesWithText(text, substring = true).assertCountEquals(0)

  @Test
  fun maiApertiNonLeggonoLaSelezioneENonCompongonoNiente() {
    show()
    select(3)
    select(5)
    select(7)

    assertThat(commands.onPhoneCalls).isEqualTo(0)
    assertNotShown("Eliminare")
    assertNotShown("Nascondere")
  }

  @Test
  fun eliminaApertoLeggeLaSelezioneEChiusoSmetteDiLeggerla() {
    show()
    select(3)
    showDeleting(true)
    assertThat(commands.onPhoneCalls).isGreaterThan(0)
    assertShown("Eliminare 3")

    showDeleting(false)
    val afterClose = commands.onPhoneCalls
    select(5)
    select(9)
    // Chiuso, i tocchi in selezione non arrivano al foglio.
    assertThat(commands.onPhoneCalls).isEqualTo(afterClose)

    // Riaperto, dice la selezione di adesso.
    showDeleting(true)
    assertThat(commands.onPhoneCalls).isGreaterThan(afterClose)
    assertShown("Eliminare 9")
  }

  @Test
  fun nascondiRiapertoContaLaSelezioneDiAdesso() {
    show()
    val first = select(2)
    showHiding(true)
    var total = 0
    composeRule.runOnIdle { total = state.grid.hiddenWithGroups(first) }
    assertShown("Nascondere $total ")

    showHiding(false)
    val later = select(6)
    composeRule.runOnIdle { total = state.grid.hiddenWithGroups(later) }
    showHiding(true)
    assertShown("Nascondere $total ")
  }
}
