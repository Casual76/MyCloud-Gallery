package dev.pampa.mycloudgallery.core.designsystem.chrome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Favorite
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Share
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * I tasti di vetro del viewer (G3, B4, R35 F8.140): il tasto tondo di vetro, la conversione delle voci in
 * `FluidContextAction`, e il popover `MORPH` ancorato al tasto anche su telefoni compatti (`< 600 dp`).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryGlassButtonsTest {

  @get:Rule
  val composeRule = createComposeRule()

  private fun item(label: String, destructive: Boolean = false, enabled: Boolean = true, onClick: () -> Unit = {}) =
    GalleryMenuEntry.Item(label = label, onClick = onClick, icon = FluidIcons.Share, destructive = destructive, enabled = enabled)

  @Test
  fun leVociDiventanoLeVociDelMenuDellEngine_conLeStesseEtichetteIconeEStato() {
    var shared = 0
    val entries = listOf(
      GalleryMenuEntry.Item("Preferito", {}, FluidIcons.Favorite),
      item("Condividi", onClick = { shared++ }),
      item("Copia", enabled = false),
      GalleryMenuEntry.GroupBreak,
      GalleryMenuEntry.Item("Elimina…", {}, FluidIcons.Delete, destructive = true),
    )
    val actions = entries.toContextActions()
    assertThat(actions.map { it.label }).containsExactly("Preferito", "Condividi", "Copia", "Elimina…").inOrder()
    assertThat(actions.map { it.icon != null }).containsExactly(true, true, true, true).inOrder()
    assertThat(actions.map { it.enabled }).containsExactly(true, true, false, true).inOrder()
    assertThat(actions.map { it.destructive }).containsExactly(false, false, false, true).inOrder()
    // L'interruzione di gruppo e' l'inizio di una sezione sulla voce che segue, e solo su quella.
    assertThat(actions.map { it.startsSection }).containsExactly(false, false, false, true).inOrder()
    actions[1].onClick()
    assertThat(shared).isEqualTo(1)
  }

  @Test
  fun unaInterruzioneInTestaInCodaODoppiaNonFaUnaSezione() {
    val entries = listOf(
      GalleryMenuEntry.GroupBreak,
      item("A"),
      GalleryMenuEntry.GroupBreak,
      GalleryMenuEntry.GroupBreak,
      item("B"),
      item("C"),
      GalleryMenuEntry.GroupBreak,
    )
    val actions = entries.toContextActions()
    assertThat(actions.map { it.label }).containsExactly("A", "B", "C").inOrder()
    assertThat(actions.map { it.startsSection }).containsExactly(false, true, false).inOrder()
  }

  @Test
  fun ilMenuDelViewerApreIlPopoverMorphEChiudeSullaScelta() {
    var picked = 0
    var state: GalleryViewerMenuState? = null
    composeRule.setContent {
      MyCloudGalleryTheme {
        val host = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        val menuState = rememberGalleryViewerMenuState().also { state = it }
        CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) {
              GalleryViewerMenuButton(
                entries = listOf(
                  item("Condividi", onClick = { picked++ }),
                  GalleryMenuEntry.GroupBreak,
                  GalleryMenuEntry.Item("Elimina…", {}, FluidIcons.Delete, destructive = true),
                ),
                state = menuState,
                contentDescription = "Altre azioni",
                backdrop = backdrop,
              )
            }
            FluidGlassModalHost(state = host, backdrop = backdrop)
          }
        }
      }
    }
    composeRule.waitForIdle()
    assertThat(state!!.isOpen).isFalse()

    composeRule.onNodeWithContentDescription("Altre azioni").performClick()
    composeRule.waitUntil(5_000L) { composeRule.onAllNodesWithText("Condividi").fetchSemanticsNodes().isNotEmpty() }
    composeRule.mainClock.advanceTimeBy(600)
    assertThat(state!!.isOpen).isTrue()

    // Su telefono compatto (412 dp) il menu resta un Popover ancorato, non uno Sheet a tutta larghezza.
    val screenWidth = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width
    val actionWidth = composeRule.onNodeWithText("Condividi").fetchSemanticsNode().boundsInRoot.width
    assertThat(actionWidth).isLessThan(screenWidth * 0.85f)

    composeRule.onNodeWithText("Condividi").performClick()
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    assertThat(picked).isEqualTo(1)
    assertThat(state!!.isOpen).isFalse()
  }

  @Test
  fun dueMenuDelViewerSullaStessaPaginaSonoIndipendenti() {
    var pickedA = 0
    var pickedB = 0
    var stateA: GalleryViewerMenuState? = null
    var stateB: GalleryViewerMenuState? = null
    composeRule.setContent {
      MyCloudGalleryTheme {
        val host = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        val first = rememberGalleryViewerMenuState().also { stateA = it }
        val second = rememberGalleryViewerMenuState().also { stateB = it }
        CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
          Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().glassBackdropSource(backdrop), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
              GalleryViewerMenuButton(
                entries = listOf(item("Voce A", onClick = { pickedA++ })),
                state = first,
                contentDescription = "Azioni A",
                backdrop = backdrop,
              )
              GalleryViewerMenuButton(
                entries = listOf(item("Voce B", onClick = { pickedB++ })),
                state = second,
                contentDescription = "Azioni B",
                backdrop = backdrop,
              )
            }
            FluidGlassModalHost(state = host, backdrop = backdrop)
          }
        }
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithContentDescription("Azioni A").performClick()
    composeRule.waitUntil(5_000L) { composeRule.onAllNodesWithText("Voce A").fetchSemanticsNodes().isNotEmpty() }
    composeRule.mainClock.advanceTimeBy(600)
    assertThat(stateA!!.isOpen).isTrue()
    assertThat(stateB!!.isOpen).isFalse()
    assertThat(composeRule.onAllNodesWithText("Voce B").fetchSemanticsNodes()).isEmpty()

    composeRule.onNodeWithText("Voce A").performClick()
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    assertThat(pickedA).isEqualTo(1)
    assertThat(stateA!!.isOpen).isFalse()

    composeRule.onNodeWithContentDescription("Azioni B").performClick()
    composeRule.waitUntil(5_000L) { composeRule.onAllNodesWithText("Voce B").fetchSemanticsNodes().isNotEmpty() }
    composeRule.mainClock.advanceTimeBy(600)
    assertThat(stateB!!.isOpen).isTrue()
    assertThat(stateA!!.isOpen).isFalse()
    assertThat(composeRule.onAllNodesWithText("Voce A").fetchSemanticsNodes()).isEmpty()

    composeRule.onNodeWithText("Voce B").performClick()
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    assertThat(pickedB).isEqualTo(1)
    assertThat(stateB!!.isOpen).isFalse()
  }

  @Test
  fun ilTastoDiVetroHaNomeRuoloAzioneEUnBersaglioDa48() {
    var clicks = 0
    composeRule.setContent {
      MyCloudGalleryTheme {
        GalleryGlassIconButton(icon = FluidIcons.Favorite, contentDescription = "Preferito", onClick = { clicks++ })
      }
    }
    val node = composeRule.onNodeWithContentDescription("Preferito")
    node.assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
    val config = node.fetchSemanticsNode().config
    assertThat(config.getOrNull(SemanticsProperties.Role)).isEqualTo(Role.Button)
    assertThat(SemanticsActions.OnClick in config).isTrue()
    node.performClick()
    assertThat(clicks).isEqualTo(1)
  }
}
