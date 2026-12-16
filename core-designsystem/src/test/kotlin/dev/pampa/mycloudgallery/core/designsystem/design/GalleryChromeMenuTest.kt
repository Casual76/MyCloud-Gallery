package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.MoreHoriz
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuButton
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.designsystem.chrome.toContextActions
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryFilterMenu
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryFilterOption
import dev.pampa.mycloudgallery.core.designsystem.grid.galleryFilterMenuEntries
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave B1 (Fluid Engine 4.0 R38): i menu della chrome e della barra sono il **menu di vetro liquido dell'engine**, non piu' un
 * pop-up con una superficie piena sotto le voci.
 *  - [GalleryChromeMenuAnchor] apre il menu contestuale dell'engine dal tasto, con le voci convertite (bande, spunta), e la scelta
 *    fa l'azione e chiude;
 *  - le voci della variante pigra si compongono **solo alla richiesta**, non nella composizione di chi posa il menu;
 *  - senza un host dei pop-up il tocco non apre niente (degradazione, non crash);
 *  - [GalleryMenuButton] e [GalleryFilterMenu] sono l'azione di barra dell'engine che diventa il suo menu al tocco;
 *  - la voce scelta di un gruppo e' la spunta dell'engine (`FluidContextAction.selected`), non un'icona.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryChromeMenuTest {

  @get:Rule
  val composeRule = createComposeRule()

  private fun hosted(withHost: Boolean = true, content: @Composable () -> Unit) {
    composeRule.setContent {
      MyCloudGalleryTheme {
        if (withHost) {
          val host = rememberFluidGlassModalHostState()
          val backdrop = rememberGlassBackdrop()
          CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
            Box(Modifier.fillMaxSize()) {
              Box(Modifier.fillMaxSize().glassBackdropSource(backdrop), contentAlignment = Alignment.TopEnd) { content() }
              FluidGlassModalHost(state = host, backdrop = backdrop)
            }
          }
        } else {
          Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) { content() }
        }
      }
    }
    composeRule.waitForIdle()
  }

  private fun shows(text: String): Boolean = composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

  private fun settle() {
    composeRule.mainClock.advanceTimeBy(1_500)
    composeRule.waitForIdle()
  }

  @Test
  fun ilMenuDellaChromeEIlMenuDellEngine_ScegliereFaLAzioneEChiude() {
    var settings = 0
    var level = "Mesi"
    hosted {
      GalleryChromeMenuAnchor(
        paneTitle = "Vista",
        entries = {
          listOf("Anni", "Mesi", "Giorni").map { label ->
            GalleryMenuEntry.Item(label = label, onClick = { level = label }, selected = label == level)
          } + listOf(
            GalleryMenuEntry.GroupBreak,
            GalleryMenuEntry.Item(label = "Impostazioni", onClick = { settings++ }, icon = FluidIcons.Settings),
          )
        },
      ) { open ->
        GalleryChromeIconButton(icon = FluidIcons.MoreHoriz, contentDescription = "Vista", onClick = open)
      }
    }
    assertThat(shows("Anni")).isFalse()

    composeRule.onNodeWithContentDescription("Vista").performClick()
    composeRule.waitForIdle()
    for (label in listOf("Anni", "Mesi", "Giorni", "Impostazioni")) assertThat(shows(label)).isTrue()

    composeRule.onNodeWithText("Anni").performClick()
    settle()
    assertThat(level).isEqualTo("Anni")
    assertThat(shows("Impostazioni")).isFalse()

    // Si riapre, con le voci di adesso, e un'altra voce fa la sua azione.
    composeRule.onNodeWithContentDescription("Vista").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Impostazioni").performClick()
    settle()
    assertThat(settings).isEqualTo(1)
    assertThat(shows("Giorni")).isFalse()
  }

  @Test
  fun leVociPigreSiCompongonoSoloAllaRichiesta() {
    var built = 0
    hosted {
      GalleryChromeMenuAnchor(
        paneTitle = "Vista",
        entries = {
          built++
          listOf(GalleryMenuEntry.Item(label = "Video", onClick = {}))
        },
      ) { open ->
        GalleryChromeIconButton(icon = FluidIcons.MoreHoriz, contentDescription = "Vista", onClick = open)
      }
    }
    assertThat(built).isEqualTo(0)
    composeRule.onNodeWithContentDescription("Vista").performClick()
    composeRule.waitForIdle()
    assertThat(shows("Video")).isTrue()
    assertThat(built).isEqualTo(1)
    // A menu aperto le voci non restano composte: niente ricomposizioni di chi posa il menu per lo stato che mostrano.
    settle()
    assertThat(built).isEqualTo(1)
  }

  @Test
  fun senzaHostIlToccoNonApreNiente() {
    var picked = 0
    hosted(withHost = false) {
      GalleryChromeMenuAnchor(
        entries = listOf(GalleryMenuEntry.Item(label = "Video", onClick = { picked++ })),
        paneTitle = "Vista",
      ) { open ->
        GalleryChromeIconButton(icon = FluidIcons.MoreHoriz, contentDescription = "Vista", onClick = open)
      }
    }
    composeRule.onNodeWithContentDescription("Vista").performClick()
    settle()
    assertThat(shows("Video")).isFalse()
    assertThat(picked).isEqualTo(0)
    // Il tasto resta un tasto, e si puo' toccare ancora.
    composeRule.onNodeWithContentDescription("Vista").performClick()
    composeRule.waitForIdle()
  }

  @Test
  fun ilTastoAltroEUnAzioneDiBarraCheDiventaIlSuoMenu() {
    var shared = 0
    hosted {
      GalleryMenuButton(
        entries = listOf(
          GalleryMenuEntry.Item(label = "Condividi", onClick = { shared++ }),
          GalleryMenuEntry.GroupBreak,
          GalleryMenuEntry.Item(label = "Elimina…", onClick = {}, destructive = true),
        ),
        contentDescription = "Altre azioni",
      )
    }
    val button = composeRule.onNodeWithContentDescription("Altre azioni").fetchSemanticsNode()
    assertThat(button.config.getOrNull(SemanticsProperties.Role)).isEqualTo(Role.Button)
    // Il bersaglio resta di 48 dp.
    assertThat(button.boundsInRoot.width / composeRule.density.density).isAtLeast(47.5f)
    assertThat(button.boundsInRoot.height / composeRule.density.density).isAtLeast(47.5f)
    assertThat(shows("Condividi")).isFalse()

    composeRule.onNodeWithContentDescription("Altre azioni").performClick()
    composeRule.waitForIdle()
    assertThat(shows("Condividi")).isTrue()
    assertThat(shows("Elimina…")).isTrue()
    composeRule.onNodeWithText("Condividi").performClick()
    settle()
    assertThat(shared).isEqualTo(1)
    assertThat(shows("Elimina…")).isFalse()
  }

  @Test
  fun ilMenuDellaVistaSegnaLaSceltaConLaSpuntaDellEngine() {
    var filter = "Tutto"
    var settings = 0
    val groups = listOf(
      listOf("Tutto", "Video").map { label -> GalleryFilterOption(label, selected = label == filter, onSelect = { filter = label }) },
      listOf(GalleryFilterOption("Quadrata", selected = true, onSelect = {})),
    )
    val trailing = listOf(GalleryMenuEntry.Item(label = "Impostazioni", onClick = { settings++ }, icon = FluidIcons.Settings))

    val actions = galleryFilterMenuEntries(groups, trailing).toContextActions()
    assertThat(actions.map { it.label }).containsExactly("Tutto", "Video", "Quadrata", "Impostazioni").inOrder()
    assertThat(actions.map { it.selected }).containsExactly(true, false, true, false).inOrder()
    // La spunta e' dell'engine: le scelte non portano piu' un'icona (che finirebbe accanto alla spunta).
    assertThat(actions.take(3).map { it.icon }).containsExactly(null, null, null)
    assertThat(actions.last().icon).isNotNull()
    assertThat(actions.map { it.startsSection }).containsExactly(false, false, true, true).inOrder()

    hosted {
      GalleryFilterMenu(groups = groups, contentDescription = "Filtri", active = true, trailing = trailing)
    }
    composeRule.onNodeWithContentDescription("Filtri").performClick()
    composeRule.waitForIdle()
    assertThat(shows("Quadrata")).isTrue()
    composeRule.onNodeWithText("Video").performClick()
    settle()
    assertThat(filter).isEqualTo("Video")
    assertThat(shows("Impostazioni")).isFalse()
  }
}
