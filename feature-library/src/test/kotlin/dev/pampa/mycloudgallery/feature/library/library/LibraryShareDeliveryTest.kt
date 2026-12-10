package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.grid.showThemed
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * MG-07 (Wave 3): mentre si preparano le copie da condividere (anche quelle dei solo-NAS) l'avviso ha la consegna animata dell'engine
 * (`FluidDeliveryThumbnailEffect`) sulla sua piastrella. Dalla R36 l'orologio dell'effetto non tiene occupate le prove: `waitForIdle` torna
 * anche con una consegna in corso, e l'avviso resta usabile (avanzamento, «Annulla»).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class LibraryShareDeliveryTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  @Test
  fun laConsegnaAnimataNonBloccaLeProveELAvvisoResta() {
    var share by mutableStateOf(LibraryShare.Preparing(done = 0, total = 4))
    var cancels = 0
    composeRule.showThemed {
      LibraryShareNotice(share = share, backdrop = rememberGlassBackdrop(), onCancel = { cancels++ })
    }
    // Una consegna in corso (indeterminata): l'attesa torna, non resta appesa all'orologio dell'effetto (MG-07, R36).
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Tolgo la posizione e controllo i file").assertExists()
    composeRule.onNodeWithText("0 di 4").assertExists()
    // Con l'avanzamento noto la barretta segue le copie pronte.
    composeRule.runOnIdle { share = LibraryShare.Preparing(done = 3, total = 4) }
    composeRule.mainClock.advanceTimeBy(1_000)
    composeRule.waitForIdle()
    composeRule.onNodeWithText("3 di 4").assertExists()
    composeRule.onNodeWithText("Annulla").performClick()
    assertThat(cancels).isEqualTo(1)
  }

  @Test
  fun alBuioEColTestoGrandeLAvvisoSiLeggeAncora() {
    composeRule.showThemed(dark = true) {
      CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
        LibraryShareNotice(share = LibraryShare.Preparing(done = 2, total = 9), backdrop = rememberGlassBackdrop(), onCancel = {})
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("2 di 9").assertExists()
    composeRule.onNodeWithText("Annulla").assertExists()
  }

  @Test
  fun lAvanzamentoDellaConsegnaSonoLeCopiePronte() {
    // Prima della prima copia (o senza un totale) non si sa: la barretta va da sola.
    assertThat(libraryShareDeliveryFraction(LibraryShare.Preparing(done = 0, total = 4)).isNaN()).isTrue()
    assertThat(libraryShareDeliveryFraction(LibraryShare.Preparing(done = 3, total = 0)).isNaN()).isTrue()
    assertThat(libraryShareDeliveryFraction(LibraryShare.Preparing(done = 1, total = 4))).isEqualTo(0.25f)
    assertThat(libraryShareDeliveryFraction(LibraryShare.Preparing(done = 4, total = 4))).isEqualTo(1f)
    // Un conteggio oltre il totale (una copia contata due volte) non va oltre la fine.
    assertThat(libraryShareDeliveryFraction(LibraryShare.Preparing(done = 5, total = 4))).isEqualTo(1f)
  }
}
