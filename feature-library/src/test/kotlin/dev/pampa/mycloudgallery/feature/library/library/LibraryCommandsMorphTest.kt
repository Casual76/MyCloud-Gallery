package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainerDiagnostics
import dev.antigravity.fluidengine.ui.glass.backdrop.FluidGlassDiagnostics
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeTagPrefix
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.LibraryNasStatus
import dev.pampa.mycloudgallery.feature.library.collections.CollectionGridScreen
import dev.pampa.mycloudgallery.feature.library.collections.CollectionKind
import dev.pampa.mycloudgallery.feature.library.collections.testing.FakeCollectionsWorld
import dev.pampa.mycloudgallery.feature.library.collections.testing.fakeGridEnvironment
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.grid.showThemed
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import java.time.Duration
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La Libreria vera col morph dell'engine (richiesta di Alessio del 17/12/2026): lontano dai piu' recenti il tasto per tornarci **esce dalla capsula
 * dei comandi**, e ci **rientra** tornando in fondo o entrando in selezione. I comandi di sempre non si spostano mai, e scorrendo non parte altro.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h780dp-xhdpi")
class LibraryCommandsMorphTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  @Before
  fun start() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
    FluidGlassDiagnostics.forceShaderVerdictsForTesting(accept = true)
  }

  @After
  fun stop() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
  }

  private fun show(): LibraryTabState {
    val state = syntheticLibraryState(level = GridLevel.DAYS, nas = LibraryNasStatus.UpToDate(atNasMillis = 1_000L))
    composeRule.showThemed {
      Box(modifier = Modifier.fillMaxSize()) {
        LibraryTab(
          contentPadding = PaddingValues(bottom = FluidFloatingTabBarDefaults.ContentInset),
          backdropOut = {},
          onOpenViewer = {},
          onOpenSettings = {},
          state = state,
        )
      }
    }
    advance(SettleMillis)
    return state
  }

  private fun advance(millis: Long) {
    var left = millis
    while (left > 0) {
      composeRule.mainClock.advanceTimeBy(Frame)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Frame))
      left -= Frame
    }
  }

  private fun scrollTo(state: LibraryTabState, index: Int) {
    composeRule.runOnIdle {
      state.grid.userScrolled = true
      state.grid.listState.requestScrollToItem(index, 0)
    }
    Snapshot.sendApplyNotifications()
    advance(StartMillis)
  }

  private fun tagged(name: String): List<SemanticsNode> =
    composeRule.onAllNodes(hasTestTag("$GalleryChromeTagPrefix$name"), useUnmergedTree = true).fetchSemanticsNodes()

  private val journey get() = FluidGlassContainerDiagnostics.lastJourney
  private val journeys get() = FluidGlassContainerDiagnostics.totalJourneys

  @Test
  fun ilTastoDeiRecentiEsceDallaCapsulaECiRientra() {
    val state = show()
    assertThat(tagged("oggi")).isEmpty()
    val select = tagged("seleziona").single().boundsInRoot
    val view = tagged("vista").single().boundsInRoot
    val still = journeys

    scrollTo(state, 0)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertWithMessage("un viaggio solo per tutto lo scorrimento").that(journeys - still).isEqualTo(1)
    assertThat(tagged("oggi")).hasSize(1)
    assertWithMessage("i comandi di sempre non si spostano").that(tagged("seleziona").single().boundsInRoot).isEqualTo(select)
    assertThat(tagged("vista").single().boundsInRoot).isEqualTo(view)

    composeRule.runOnIdle { state.grid.startSelecting() }
    Snapshot.sendApplyNotifications()
    // La capsula si stringe su «Fine» col tasto accanto, che ci rientra quando e' arrivata.
    advance(TurnMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "MergeIntoNeighbour" && it.mergesIntoId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(tagged("oggi")).isEmpty()
    assertThat(tagged("fine")).hasSize(1)

    composeRule.runOnIdle { state.grid.stopSelecting() }
    Snapshot.sendApplyNotifications()
    advance(TurnMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(tagged("oggi")).hasSize(1)
  }

  @Test
  fun ilTastoDeiRecentiPortaInFondoERientra() {
    val state = show()
    scrollTo(state, 0)
    advance(SettleMillis)
    composeRule.onNodeWithContentDescription("Torna ai più recenti").performClick()
    advance(JumpMillis)
    assertThat(tagged("oggi")).isEmpty()
    assertWithMessage("$journey").that(journey.any { it.change == "MergeIntoNeighbour" && it.mergesIntoId == "comandi" }).isTrue()
  }

  /** Un doppio tocco su «Seleziona»: il secondo cade sul tasto che sta rientrando, e la griglia deve restare dov'e'. */
  @Test
  fun ilDoppioToccoSuSelezionaNonPortaInFondo() {
    val state = show()
    scrollTo(state, 10)
    advance(SettleMillis)
    composeRule.mainClock.autoAdvance = false
    val at = tagged("seleziona").single().boundsInRoot.center
    for (tap in 1..2) {
      composeRule.onRoot().performTouchInput { click(at) }
      Snapshot.sendApplyNotifications()
      advance(DoubleTapMillis)
    }
    advance(JumpMillis)
    assertThat(state.grid.selecting).isTrue()
    assertThat(state.grid.listState.firstVisibleItemIndex).isEqualTo(10)
  }

  /** Alessio vuole vedere prima la Libreria: le altre pagine a griglia tengono la capsula di sempre. */
  @Test
  fun leAltrePagineTengonoLaCapsulaDiSempre() {
    val environment = fakeGridEnvironment()
    val items = FakeCollectionsWorld().source.items(CollectionKind.FAVORITES.filter!!)
    composeRule.showThemed {
      CollectionGridScreen(
        kind = CollectionKind.FAVORITES,
        items = items,
        environment = environment,
        onFavorite = { _, _ -> },
        onHide = {},
        onOpenViewer = {},
        onBack = {},
      )
    }
    advance(SettleMillis)
    assertThat(tagged("seleziona")).hasSize(1)
    assertThat(FluidGlassContainerDiagnostics.liveContainers).isEqualTo(0)
  }

  private companion object {
    const val Frame = 16L
    const val StartMillis = 160L
    const val SettleMillis = 1_500L

    /** Oltre il turno del tasto staccato (400 ms, `GalleryChromePlane.kt`), prima che il suo viaggio finisca. */
    const val TurnMillis = 560L
    const val DoubleTapMillis = 240L
    const val JumpMillis = 3_000L
  }
}
