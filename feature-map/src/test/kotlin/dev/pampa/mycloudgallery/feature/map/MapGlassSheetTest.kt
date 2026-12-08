package dev.pampa.mycloudgallery.feature.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.FluidSheetDetent
import dev.pampa.mycloudgallery.core.designsystem.sheet.LocalViewerActive
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yConfig
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.feature.map.contract.ZoneGridState
import dev.pampa.mycloudgallery.feature.map.grid.NoZoneGridHandlers
import dev.pampa.mycloudgallery.feature.map.grid.ZoneGridHandlers
import dev.pampa.mycloudgallery.feature.map.grid.ZoneGridScreen
import dev.pampa.mycloudgallery.feature.map.map.MapHost
import dev.pampa.mycloudgallery.feature.map.map.MapZoneGlassSheet
import dev.pampa.mycloudgallery.feature.map.map.MapZoneSheetDetents
import dev.pampa.mycloudgallery.feature.map.support.MapRig
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Fase 2 (Blocco 2E): il foglio di vetro 3-detent (`FluidGlassSheet`) per la griglia della zona su schermo compatto:
 * persistenza dei 3 detent tramite `FluidSheetDetent.Saver`, apertura in `MapHost` (`FluidGlassModalHost`),
 * accessibilita' pulita e chiusura tramite Indietro.
 */
internal class MapGlassSheetTest : MapComposeTest() {

  private val rig = MapRig(count = 12)
  private val thumbs = TestMapThumbnails()

  @Test
  fun saverSalvaERipristinaTuttiETreIDetent() {
    val scope = SaverScope { true }
    val detents = listOf(MapZoneSheetDetents.Peek, FluidSheetDetent.Medium, FluidSheetDetent.Large)
    for (detent in detents) {
      val saved = with(FluidSheetDetent.Saver) { scope.save(detent) }
      assertThat(saved).isNotNull()
      val restored = FluidSheetDetent.Saver.restore(checkNotNull(saved))
      assertThat(restored).isEqualTo(detent)
    }
    assertThat(MapZoneSheetDetents.Peek).isEqualTo(FluidSheetDetent.Fraction(MapZoneSheetDetents.PEEK_FRACTION))
    assertThat(MapZoneSheetDetents.PEEK_FRACTION).isLessThan(0.52f)
    assertThat(MapZoneSheetDetents.All).containsExactly(MapZoneSheetDetents.Peek, FluidSheetDetent.Medium, FluidSheetDetent.Large)
  }

  @Test
  fun viewerAttivoSospendeIlFoglioConservandoDetentEZonaAlRitorno() {
    var viewerActive by mutableStateOf(false)
    var detent by mutableStateOf<FluidSheetDetent>(FluidSheetDetent.Large)
    val view = IndexOrderedTimelineView(rig.snapshot, IntArray(6) { it })
    val state = ZoneGridState.Ready(label = "Citta' di prova", view = view)

    show {
      CompositionLocalProvider(LocalViewerActive provides viewerActive) {
        MapHost {
          Box(Modifier.fillMaxSize()) {
            val active = LocalViewerActive.current
            MapZoneGlassSheet(
              visible = !active,
              selectedDetent = detent,
              onSelectedDetentChange = { detent = it },
              onDismiss = {},
              paneTitle = "Questa zona",
            ) {
              ZoneGridScreen(state, thumbs.thumbnails, NoZoneGridHandlers, Modifier.fillMaxWidth().weight(1f))
            }
          }
        }
      }
    }

    assertThat(composeRule.onAllNodesWithText("Citta' di prova", substring = true).fetchSemanticsNodes()).isNotEmpty()

    // Apertura del viewer: il foglio si nasconde così non copre il viewer, ma conserva il detent Large.
    viewerActive = true
    composeRule.waitForIdle()
    composeRule.mainClock.advanceTimeBy(600L)
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("Citta' di prova", substring = true).fetchSemanticsNodes()).isEmpty()
    assertThat(detent).isEqualTo(FluidSheetDetent.Large)

    // Chiusura del viewer: il foglio riappare sullo stesso detent Large.
    viewerActive = false
    composeRule.waitForIdle()
    composeRule.mainClock.advanceTimeBy(600L)
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("Citta' di prova", substring = true).fetchSemanticsNodes()).isNotEmpty()
    assertThat(detent).isEqualTo(FluidSheetDetent.Large)
  }

  @Test
  @Config(qualifiers = "it-w640dp-h360dp-xhdpi")
  fun detentPeekRestaSottoMediumAncheInFinestraOrizzontaleBassa360dp() {
    var mapTapped = 0
    var detent by mutableStateOf<FluidSheetDetent>(MapZoneSheetDetents.Peek)
    val view = IndexOrderedTimelineView(rig.snapshot, IntArray(6) { it })
    val state = ZoneGridState.Ready(label = "Citta' di prova", view = view)

    show {
      MapHost {
        Box(Modifier.fillMaxSize()) {
          dev.antigravity.fluidengine.ui.fluid.FluidButton(
            text = "Mappa viva",
            onClick = { mapTapped++ },
          )
          MapZoneGlassSheet(
            visible = true,
            selectedDetent = detent,
            onSelectedDetentChange = { detent = it },
            onDismiss = {},
            paneTitle = "Questa zona",
          ) {
            ZoneGridScreen(state, thumbs.thumbnails, NoZoneGridHandlers, Modifier.fillMaxWidth().weight(1f))
          }
        }
      }
    }

    // A 360 dp di altezza, Peek (28% = ~101 dp) resta strettamente sotto Medium (52% = ~187 dp),
    // quindi la mappa sottostante resta non oscurata e cliccabile.
    composeRule.onAllNodesWithText("Mappa viva")[0].performClick()
    composeRule.waitForIdle()
    assertThat(mapTapped).isEqualTo(1)
  }

  @Test
  fun foglioDiVetroApreGrigliaDellaZonaEChiudeConIndietro() {
    var open by mutableStateOf(true)
    var detent by mutableStateOf<FluidSheetDetent>(FluidSheetDetent.Medium)
    var dismissCalls = 0
    val view = IndexOrderedTimelineView(rig.snapshot, IntArray(6) { it })
    val state = ZoneGridState.Ready(label = "Citta' di prova", view = view)
    val handlers = object : ZoneGridHandlers by NoZoneGridHandlers {
      override fun onBack() {
        dismissCalls++
        open = false
      }
    }

    show {
      MapHost {
        Box(Modifier.fillMaxSize()) {
          MapZoneGlassSheet(
            visible = open,
            selectedDetent = detent,
            onSelectedDetentChange = { detent = it },
            onDismiss = {
              dismissCalls++
              open = false
            },
            paneTitle = "Questa zona",
          ) {
            ZoneGridScreen(state, thumbs.thumbnails, handlers, Modifier.fillMaxWidth().weight(1f))
          }
        }
      }
    }

    assertThat(composeRule.onAllNodesWithText("Citta' di prova", substring = true).fetchSemanticsNodes()).isNotEmpty()
    assertThat(composeRule.onAllNodesWithText("6 foto", substring = true).fetchSemanticsNodes()).isNotEmpty()

    val findings = A11yAssertions.check(composeRule.onRoot().fetchSemanticsNode(), A11yConfig(density = composeRule.density))
    assertWithMessage("A11y foglio zona mappa: ${findings.joinToString(" | ")}").that(findings).isEmpty()

    composeRule.onNodeWithContentDescription("Indietro").performClick()
    composeRule.waitForIdle()
    assertThat(dismissCalls).isEqualTo(1)
    assertThat(open).isFalse()
  }
}
