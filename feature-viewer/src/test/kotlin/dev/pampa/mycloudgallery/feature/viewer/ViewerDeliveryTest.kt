package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.onAllNodesWithTag
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.imaging.contract.ImageFailure
import dev.pampa.mycloudgallery.core.imaging.contract.UnavailableReason
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.viewer.page.ViewerDelivery
import dev.pampa.mycloudgallery.feature.viewer.page.ViewerDeliveryTag
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test

/**
 * MG-07 (Wave 3, Cantiere 8): la **consegna animata** dell'engine (`FluidDeliveryThumbnailEffect`) sopra la foto di un media del NAS mentre la
 * nitida arriva dalla rete. Compare per una lettura vera (avanzamento noto, o una lettura che dura piu' dell'attesa delle note); non compare per
 * il telefono ne' per un HQ che si apre subito; se ne va quando la nitida arriva o quando non arrivera'. R36 ha corretto l'orologio della consegna
 * per le prove Compose: una consegna in corso non tiene occupata l'attesa (`waitForIdle`).
 */
class ViewerDeliveryTest : ViewerTestBase() {

  private val photoIndex: Int get() = (0 until fixture.library.count).first { fixture.library.snapshot.kindAt(it) == MediaKind.PHOTO }

  private fun nasRequest(index: Int): ViewerRequest {
    fixture.placeCell(index)
    return ViewerRequest(items = NasItems(fixture.library.view(), fixture), start = fixture.idAt(index), anchor = fixture.anchor, secure = false)
  }

  private fun scripted(vararg steps: (MediaRef) -> Step) = ScriptedImages { ref -> steps.map { it(ref) } }

  private val preview: (MediaRef) -> Step = { ScriptedImages.preview(it) }
  private val sharp: (MediaRef) -> Step = { ScriptedImages.sharp(it) }
  private fun emit(state: ViewerImageState): (MediaRef) -> Step = { Step.Emit(state) }
  private fun wait(ms: Long): (MediaRef) -> Step = { Step.Wait(ms) }
  private fun gate(gate: CompletableDeferred<Unit>): (MediaRef) -> Step = { Step.Await(gate) }

  /** Apre [gate] sul thread della UI e applica subito le scritture che ne seguono (col tempo guidato dal test, come in `LoadingNoticeDelayTest`). */
  private fun open(gate: CompletableDeferred<Unit>) {
    composeRule.runOnUiThread {
      gate.complete(Unit)
      Snapshot.sendApplyNotifications()
    }
  }

  private fun deliveryShown(): Boolean = composeRule.onAllNodesWithTag(ViewerDeliveryTag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

  private fun advance(ms: Long) {
    composeRule.mainClock.advanceTimeBy(ms)
    composeRule.waitForIdle()
  }

  // --- Sul viewer vero ------------------------------------------------------------------------------------------------------

  @Test
  fun conIByteDelNasCheArrivanoLaFotoHaLaConsegnaAnimata_eAllArrivoSeNeVa() {
    val source = scripted(preview, emit(ViewerImageState.Loading(progress = 0.3f)), wait(2_000), sharp)
    show(request = nasRequest(photoIndex), services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    advance(FRAME_MS)
    assertWithMessage("la consegna copre la foto mentre i byte arrivano dal NAS").that(deliveryShown()).isTrue()
    // La nitida arriva: il rumore si scioglie e la consegna se ne va (uscita da 450 ms, barra da 180 ms).
    advance(2_500)
    advance(EXIT_MS)
    assertWithMessage("arrivata la nitida, la consegna non c'e' piu'").that(deliveryShown()).isFalse()
  }

  @Test
  fun unaLetturaSenzaAvanzamentoApreLaConsegnaSoloDopoLAttesaDelleNote() {
    // La lettura comincia quando lo decide il test, a orologio fermo: il tempo che passa mentre il viewer si monta (`show`, a orologio
    // libero) non si mangia l'attesa.
    val reading = CompletableDeferred<Unit>()
    val source = scripted(preview, gate(reading), emit(ViewerImageState.Loading(progress = null)), wait(60_000))
    show(request = nasRequest(photoIndex), services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    open(reading)
    advance(LoadingNoticeDelay.MILLIS - 100)
    assertWithMessage("prima dell'attesa (zero spinner inutili, Wave 2) niente").that(deliveryShown()).isFalse()
    advance(200)
    assertThat(deliveryShown()).isTrue()
  }

  @Test
  fun unHqCheSiApreSubitoNonMostraNiente() {
    // L'HQ della replica si apre dal telefono: `Loading(null)` e poco dopo la nitida, prima dell'attesa.
    val reading = CompletableDeferred<Unit>()
    val source = scripted(preview, gate(reading), emit(ViewerImageState.Loading(progress = null)), wait(200), sharp)
    show(request = nasRequest(photoIndex), services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    open(reading)
    repeat(12) {
      advance(50)
      assertWithMessage("nessun lampo di rumore per una nitida che arriva subito").that(deliveryShown()).isFalse()
    }
  }

  @Test
  fun unaFotoDelTelefonoNonHaMaiLaConsegna() {
    val source = scripted(preview, emit(ViewerImageState.Loading(progress = 0.4f)), wait(60_000))
    show(services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    advance(LoadingNoticeDelay.MILLIS + 100)
    assertThat(deliveryShown()).isFalse()
  }

  @Test
  fun seIlNasNonRispondeLaConsegnaSeNeVaENonRestaRumore() {
    val source = scripted(
      preview,
      emit(ViewerImageState.Loading(progress = 0.2f)),
      wait(1_000),
      emit(ViewerImageState.Unavailable(UnavailableReason.NAS_UNREACHABLE)),
    )
    show(request = nasRequest(photoIndex), services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    advance(FRAME_MS)
    assertThat(deliveryShown()).isTrue()
    advance(1_200)
    advance(EXIT_MS)
    assertThat(deliveryShown()).isFalse()
  }

  @Test
  fun laNotaDiCaricamentoRestaPerTalkBack() {
    // La consegna e' un disegno: «Carico l'originale» resta la frase della pagina (accessibilita').
    val source = scripted(preview, emit(ViewerImageState.Loading(progress = 0.4f)), wait(60_000))
    show(request = nasRequest(photoIndex), services = services(imageSource = source))
    composeRule.mainClock.autoAdvance = false
    advance(LoadingNoticeDelay.MILLIS + FRAME_MS)
    assertThat(deliveryShown()).isTrue()
    assertThat(
      composeRule.onAllNodes(androidx.compose.ui.test.hasText("Carico l’originale")).fetchSemanticsNodes().isNotEmpty(),
    ).isTrue()
  }

  // --- Le regole, pure ------------------------------------------------------------------------------------------------------

  @Test
  fun ilSegnaleDellaPagina() {
    val bitmap = ScriptedImages.bitmap(MediaRef.Synthetic(seed = 7L, width = 96, height = 54))
    assertThat(ViewerDelivery.signalOf(null)).isEqualTo(ViewerDelivery.Signal.Idle)
    assertThat(ViewerDelivery.signalOf(PageImage())).isEqualTo(ViewerDelivery.Signal.Idle)
    assertThat(ViewerDelivery.signalOf(PageImage().reduce(ViewerImageState.Loading(0.5f)))).isEqualTo(ViewerDelivery.Signal.Waiting(0.5f))
    assertThat(ViewerDelivery.signalOf(PageImage().reduce(ViewerImageState.Loading(null)))).isEqualTo(ViewerDelivery.Signal.Waiting(null))
    assertThat(ViewerDelivery.signalOf(PageImage().reduce(ViewerImageState.Sharp(bitmap, false, null)))).isEqualTo(ViewerDelivery.Signal.Delivered)
    assertThat(ViewerDelivery.signalOf(PageImage().reduce(ViewerImageState.Unavailable(UnavailableReason.OFFLINE))))
      .isEqualTo(ViewerDelivery.Signal.Failed)
    assertThat(ViewerDelivery.signalOf(PageImage().reduce(ViewerImageState.Failed(ImageFailure.DECODE_FAILED))))
      .isEqualTo(ViewerDelivery.Signal.Failed)
  }

  @Test
  fun lAttesaEIlValoreDellAvanzamento() {
    assertThat(ViewerDelivery.startDelayMillis(0.1f)).isEqualTo(0L)
    assertThat(ViewerDelivery.startDelayMillis(null)).isEqualTo(LoadingNoticeDelay.MILLIS)
    assertThat(ViewerDelivery.fraction(0.25f)).isEqualTo(0.25f)
    assertThat(ViewerDelivery.fraction(1.7f)).isEqualTo(1f)
    assertThat(ViewerDelivery.fraction(null).isNaN()).isTrue()
  }

  private companion object {
    const val FRAME_MS = 32L

    /** Piu' dell'uscita della consegna (450 ms) e del riempimento della barra (180 ms). */
    const val EXIT_MS = 1_000L
  }
}
