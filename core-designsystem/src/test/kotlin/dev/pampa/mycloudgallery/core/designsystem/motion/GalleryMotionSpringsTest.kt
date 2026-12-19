package dev.pampa.mycloudgallery.core.designsystem.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.page.FluidPageMotion
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test

/**
 * Wave B (R38, «il vetro ma soprattutto le funzioni»): in `GalleryMotion` quello che viaggia e' una **molla fisica**, non una
 * `tween`. Le prove guardano la fisica (nessun rimbalzo sulle superfici grandi, un passaggio del riflesso lungo quanto un giro
 * del luccichio, la chiusura piu' rapida dell'apertura) e il movimento ridotto (scala dei tempi a zero: si arriva senza
 * viaggiare, in un fotogramma).
 */
class GalleryMotionSpringsTest {

  // --- le molle ----------------------------------------------------------------------------

  @Test
  fun lEspansioneEUnaMollaCriticaDelloZoomDallaSorgente() {
    val open = GalleryMotion.expandOpenSpec<Float>()
    assertThat(open).isInstanceOf(SpringSpec::class.java)
    open as SpringSpec<Float>
    assertThat(open.dampingRatio).isEqualTo(FluidMotion.DampingChrome)
    assertThat(open.stiffness).isEqualTo(FluidPageMotion.ResponseZoom)
    assertThat(GalleryMotion.isCriticalSpring(open)).isTrue()
  }

  @Test
  fun laChiusuraEUnaMollaCriticaPiuRapidaDellApertura() {
    val close = GalleryMotion.expandCloseSpec<Float>()
    assertThat(GalleryMotion.isCriticalSpring(close)).isTrue()
    close as SpringSpec<Float>
    assertThat(close.stiffness).isEqualTo(FluidPageMotion.ResponsePage)
    assertThat(durationMillis(close)).isLessThan(durationMillis(GalleryMotion.expandOpenSpec()))
  }

  @Test
  fun leMolleDellEspansioneValgonoAncheInPixelPerLoSpostamentoDelDito() {
    // La stessa specifica generica muove l'Offset del dito: nessuna soglia di Float imposta a un altro tipo.
    val drag = GalleryMotion.expandCloseSpec<Offset>()
    assertThat(drag).isInstanceOf(SpringSpec::class.java)
    assertThat((drag as SpringSpec<Offset>).visibilityThreshold).isNull()
  }

  @Test
  fun nessunaMollaDelleSuperficiGrandiRimbalza() {
    listOf(
      GalleryMotion.expandOpenSpec<Float>(),
      GalleryMotion.expandCloseSpec<Float>(),
      GalleryMotion.sweepSpec(),
    ).forEach { spec ->
      val samples = sample(spec)
      assertThat(samples.max()).isAtMost(1f + 1e-4f)
      // Monotona: parte e arriva ferma, senza tornare indietro.
      samples.zipWithNext().forEach { (a, b) -> assertThat(b).isAtLeast(a - 1e-5f) }
    }
  }

  @Test
  fun unPassaggioDelRiflessoDuraQuantoUnGiroDelLuccichio() {
    val sweep = GalleryMotion.sweepSpec()
    assertThat(GalleryMotion.isCriticalSpring(sweep)).isTrue()
    val millis = durationMillis(sweep)
    assertThat(millis).isAtLeast((GalleryMotion.ShimmerMillis * 0.9f).toLong())
    assertThat(millis).isAtMost((GalleryMotion.ShimmerMillis * 1.25f).toLong())
  }

  @Test
  fun ilLuccichioEIlGiroDellEngineConLoStessoPeriodo() {
    val shimmer = GalleryMotion.shimmerSpec()
    assertThat(shimmer.repeatMode).isEqualTo(RepeatMode.Restart)
    val tween = shimmer.animation as TweenSpec<Float>
    assertThat(tween.durationMillis).isEqualTo(GalleryMotion.ShimmerMillis)
    assertThat(tween.easing).isEqualTo(FluidMotion.EaseInOut)
  }

  /**
   * Tre eccezioni, dichiarate, tutte dei tasti che arrivano col vetro della capsula: l'attesa del vetro, il passaggio fra «Fine» e i tre puntini e
   * l'orologio della riapertura. L'engine ha una dissolvenza simile (`FluidMotion.shapeFirstFadeIn`) ma con l'attesa fissa a 90 ms e la sua durata:
   * quando dara' l'attesa regolabile e il bordo del vetro in viaggio (MG-31 e MG-33, R40) si tolgono.
   */
  @Test
  fun nessunaTweenScrittaAManoInGalleryMotion() {
    val source = File("src/main/kotlin/dev/pampa/mycloudgallery/core/designsystem/motion/GalleryMotion.kt")
    val code = source.readLines()
      .map { it.substringBefore("//") }
      .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/**") }
      .joinToString("\n")
    val tweens = Regex("""\btween\s*[<(].*""").findAll(code).map { it.value }.toList()
    assertThat(tweens).containsExactly(
      "tween(ChromeUncoveredFadeMillis, delayMillis = delayMillis, easing = FluidMotion.EaseIn)",
      "tween(ChromeHandOverMillis, delayMillis = ChromeHandOverDelayMillis, easing = FluidMotion.EaseOut)",
      "tween(ChromeClockMillis, easing = LinearEasing)",
    )
    assertThat(Regex("""\binfiniteRepeatable\s*\(""").containsMatchIn(code)).isFalse()
  }

  // --- il movimento ridotto ----------------------------------------------------------------

  @Test
  fun colMovimentoRidottoLeSpecificheSonoAssenti() {
    assertThat(GalleryMotion.expandOpenSpecFor<Float>(reducedMotion = true)).isNull()
    assertThat(GalleryMotion.settleSpecFor<Float>(reducedMotion = true)).isNull()
    assertThat(GalleryMotion.expandOpenSpecFor<Float>(reducedMotion = false)).isInstanceOf(SpringSpec::class.java)
    assertThat(GalleryMotion.settleSpecFor<Float>(reducedMotion = false)).isInstanceOf(SpringSpec::class.java)
  }

  @Test
  fun conLaScalaDeiTempiAZeroLaMollaArrivaInUnFotogramma() = runBlocking {
    val clock = StepClock()
    val state = GalleryViewerTransitionState(initialProgress = 0f)
    withContext(clock + ZeroDurationScale) { state.open(reducedMotion = false) }
    assertThat(state.progress.value).isEqualTo(1f)
    assertThat(clock.frames).isAtMost(2)
  }

  @Test
  fun aScalaPienaLaMollaViaggiaEArrivaEsattaSenzaScatto() = runBlocking {
    val clock = StepClock()
    val state = GalleryViewerTransitionState(initialProgress = 0f)
    withContext(clock) { state.open(reducedMotion = false) }
    assertThat(state.progress.value).isEqualTo(1f)
    // Una molla di 0,355 s a 60 Hz: una ventina di fotogrammi, non uno scatto e non una tenda.
    assertThat(clock.frames).isIn(10..60)
    // La soglia fine: la molla si ferma a meno di mezzo pixel su mille, non a un centesimo dalla meta.
    assertThat(GalleryMotion.ProgressVisibilityThreshold).isLessThan(0.001f)
  }

  @Test
  fun ilMovimentoRidottoDelloStatoSaltaSenzaFotogrammi() = runBlocking {
    val clock = StepClock()
    val state = GalleryViewerTransitionState(initialProgress = 0f)
    withContext(clock) { state.open(reducedMotion = true) }
    assertThat(state.progress.value).isEqualTo(1f)
    assertThat(clock.frames).isEqualTo(0)

    withContext(clock) { state.close(reducedMotion = true) }
    assertThat(state.progress.value).isEqualTo(0f)
    assertThat(clock.frames).isEqualTo(0)
  }

  @Test
  fun ilPinchSiAssestaConLaMollaEColMovimentoRidottoSalta() = runBlocking {
    val clock = StepClock()
    val pinch = GalleryGridPinchState(initialLevel = 1)
    pinch.onPinch(zoom = 1.3f, focalFraction = Offset(0.5f, 0.5f))
    withContext(clock) { pinch.onRelease(reducedMotion = false) }
    assertThat(pinch.scale.value).isWithin(0.01f).of(1f)
    assertThat(clock.frames).isGreaterThan(1)

    val reduced = StepClock()
    pinch.onPinch(zoom = 1.3f, focalFraction = Offset(0.5f, 0.5f))
    withContext(reduced) { pinch.onRelease(reducedMotion = true) }
    assertThat(pinch.scale.value).isEqualTo(1f)
    assertThat(reduced.frames).isEqualTo(0)
  }

  // --- strumenti ---------------------------------------------------------------------------

  private fun animation(spec: FiniteAnimationSpec<Float>) =
    TargetBasedAnimation(spec, Float.VectorConverter, initialValue = 0f, targetValue = 1f)

  private fun durationMillis(spec: FiniteAnimationSpec<Float>): Long = animation(spec).durationNanos / 1_000_000L

  private fun sample(spec: FiniteAnimationSpec<Float>): List<Float> {
    val anim = animation(spec)
    val step = 4_000_000L
    return (0L..anim.durationNanos step step).map { anim.getValueFromNanos(it) } + anim.getValueFromNanos(anim.durationNanos)
  }

  /** Un orologio di prova a 60 Hz che conta i fotogrammi chiesti. */
  private class StepClock : MonotonicFrameClock {
    var frames = 0
      private set
    private var now = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
      frames++
      now += 16_666_667L
      return onFrame(now)
    }
  }

  /** «Rimuovi animazioni»: la scala dei tempi del sistema a zero. */
  private object ZeroDurationScale : MotionDurationScale {
    override val scaleFactor: Float = 0f
  }
}
