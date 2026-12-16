package dev.pampa.mycloudgallery.feature.integrations.receive

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.sharein.FluidShareInTags
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave B (Fluid Engine 4.0 R38): la ricezione e' un foglio dal basso come quello dell'engine (`FluidShareInSheet`): il velo, il foglio di vetro con la
 * maniglia, «Salva sul NAS» e «Annulla» con le etichette di prova dell'engine. Trascinato giu' dalla testata fa quello che fa il tasto in alto
 * (annulla; a copia finita chiude); mentre salva non si trascina via; un trascinamento corto e lento lo lascia dov'e'.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = RECEIVE_PHONE)
class ReceiveSheetTest : ReceiveComposeBase() {

  private var cancelled = 0
  private var closed = 0
  private var saved = 0

  private val actions = ReceiveActions(onCancel = { cancelled++ }, onClose = { closed++ }, onSave = { saved++ })

  /** Trascina dalla maniglia (i primi dp del foglio) verso il basso di [distanceDp], in [millis]. */
  private fun dragSheet(distanceDp: Int, millis: Long) {
    composeRule.onNodeWithTag(FluidShareInTags.Sheet).performTouchInput {
      val start = Offset(centerX, top + 8.dp.toPx())
      swipe(start = start, end = start + Offset(0f, distanceDp.dp.toPx()), durationMillis = millis)
    }
    composeRule.waitForIdle()
  }

  @Test
  fun ilFoglioHaLeEtichetteDellEngineEITastiFannoQuelloCheFacevano() {
    show { ReceiveScreen(ui = ReceiveUiSamples.ready(), actions = actions) }
    composeRule.onNodeWithTag(FluidShareInTags.Scrim).assertExists()
    composeRule.onNodeWithTag(FluidShareInTags.Sheet).assertIsDisplayed()
    composeRule.onNodeWithTag(FluidShareInTags.Save).assertIsDisplayed().performClick()
    composeRule.onNodeWithTag(FluidShareInTags.Cancel).assertIsDisplayed().performClick()
    assertThat(saved).isEqualTo(1)
    assertThat(cancelled).isEqualTo(1)
    assertThat(closed).isEqualTo(0)
  }

  @Test
  fun trascinatoGiuDallaTestataAnnulla() {
    show { ReceiveScreen(ui = ReceiveUiSamples.ready(), actions = actions) }
    dragSheet(distanceDp = 300, millis = 300)
    assertThat(cancelled).isEqualTo(1)
    assertThat(closed).isEqualTo(0)
    assertThat(saved).isEqualTo(0)
  }

  @Test
  fun aCopiaFinitaTrascinatoGiuChiudeENonAnnulla() {
    show { ReceiveScreen(ui = ReceiveUiSamples.done(), actions = actions) }
    dragSheet(distanceDp = 300, millis = 300)
    assertThat(closed).isEqualTo(1)
    assertThat(cancelled).isEqualTo(0)
  }

  @Test
  fun mentreSalvaNonSiTrascinaVia() {
    show { ReceiveScreen(ui = ReceiveUi(screen = ReceiveScreenState.SAVING), actions = actions) }
    dragSheet(distanceDp = 300, millis = 300)
    assertThat(cancelled).isEqualTo(0)
    assertThat(closed).isEqualTo(0)
  }

  @Test
  fun unTrascinamentoCortoELentoLoLasciaDovE() {
    show { ReceiveScreen(ui = ReceiveUiSamples.ready(), actions = actions) }
    dragSheet(distanceDp = 40, millis = 1500)
    assertThat(cancelled).isEqualTo(0)
    composeRule.onNodeWithTag(FluidShareInTags.Save).assertIsDisplayed()
  }
}
