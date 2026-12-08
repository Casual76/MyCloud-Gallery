package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Fase H (D10) e audit 7 (cantiere 1): il tira-per-aggiornare della griglia ([GridPullState]) **dai due bordi**. Le regole senza comporre: la gomma,
 * la soglia con l'aptica una volta, il ritorno del dito prima dello scorrimento, i resti di un lancio ignorati, l'aggiornamento che parte una sola
 * volta e tiene aperto lo spazio **finche' il lavoro finisce davvero** (il tetto e' solo una sicura), il tiro dal bordo alto (il gesto naturale, la
 * lista in cima) e il comando esplicito per TalkBack. Il movimento ridotto rende i ritorni istantanei (niente orologio dei fotogrammi).
 */
class GridPullRefreshTest {

  private val height = 2_000
  private val trigger = 200f
  private val hold = 150f

  private fun TestScope.pullState(work: suspend () -> Unit = {}): Pair<GridPullState, MutableList<String>> {
    val events = mutableListOf<String>()
    val state = GridPullState(this, reducedMotion = true).apply {
      updateViewport(height)
      triggerPx = trigger
      holdPx = hold
      onArmed = { events += "aptica" }
      onRefresh = {
        events += "aggiorna"
        work()
      }
    }
    return state to events
  }

  /**
   * Un passo del dito che la lista non puo' piu' seguire, tutto resto: negativo = il dito sale oltre il fondo, positivo = il dito scende con la
   * lista gia' in cima (per una lista pigra: primo elemento, scostamento zero; solo allora arriva un resto verso il basso).
   */
  private fun GridPullState.finger(dy: Float, source: NestedScrollSource = NestedScrollSource.UserInput): Offset =
    onPostScroll(consumed = Offset.Zero, available = Offset(0f, dy), source = source)

  @Test
  fun laGommaCresceSempreMenoENonSuperaLAsintoto() {
    val d = 480f
    var previous = 0f
    var previousStep = Float.MAX_VALUE
    for (raw in 50..5_000 step 50) {
      val v = GridPullState.rubberBand(raw.toFloat(), d)
      assertThat(v).isGreaterThan(previous)
      assertThat(v - previous).isAtMost(previousStep + 0.001f)
      assertThat(v).isLessThan(d)
      previousStep = v - previous
      previous = v
      assertThat(GridPullState.inverseRubberBand(v, d)).isWithin(0.5f).of(raw.toFloat())
    }
  }

  @Test
  fun ilDitoCheSaleOltreIlFondoSpostaLaListaESuperataLaSogliaVibraUnaVolta() = runTest(StandardTestDispatcher()) {
    val (state, events) = pullState()
    repeat(60) { state.finger(-20f) }
    assertThat(state.offsetPx).isGreaterThan(trigger)
    assertThat(state.edge).isEqualTo(GridPullState.Edge.BOTTOM)
    assertThat(events).containsExactly("aptica")
    // Il dito torna in giu': prima si richiude lo spostamento, poi scorrerebbe la lista.
    val back = state.onPreScroll(Offset(0f, 30f), NestedScrollSource.UserInput)
    assertThat(back.y).isEqualTo(30f)
    // Sotto la soglia e di nuovo sopra: si riarma, un secondo colpo.
    state.onPreScroll(Offset(0f, state.offsetPx - trigger + 20f), NestedScrollSource.UserInput)
    assertThat(state.offsetPx).isLessThan(trigger)
    repeat(20) { state.finger(-20f) }
    assertThat(events).containsExactly("aptica", "aptica")
  }

  @Test
  fun ilDitoCheScendeConLaListaInCimaTiraDalBordoAlto() = runTest(StandardTestDispatcher()) {
    val (state, events) = pullState()
    repeat(60) { state.finger(20f) }
    // Spostamento negativo: la lista scende e lo spazio si apre in alto.
    assertThat(state.offsetPx).isLessThan(-trigger)
    assertThat(state.edge).isEqualTo(GridPullState.Edge.TOP)
    assertThat(state.progress).isEqualTo(1f)
    assertThat(events).containsExactly("aptica")
    // Il dito torna su: prima si richiude lo spostamento (consumato tutto, con il segno del dito), poi scorrerebbe la lista.
    val back = state.onPreScroll(Offset(0f, -30f), NestedScrollSource.UserInput)
    assertThat(back.y).isEqualTo(-30f)
    // Un tiro aperto in alto non diventa un tiro dal fondo: il resto verso l'alto non si prende qui.
    assertThat(state.finger(-20f)).isEqualTo(Offset.Zero)
  }

  @Test
  fun rilasciatoOltreLaSogliaInAltoAggiornaETieneApertoLoSpazioInAlto() = runTest(StandardTestDispatcher()) {
    val done = CompletableDeferred<Unit>()
    val (state, events) = pullState { done.await() }
    repeat(60) { state.finger(20f) }
    state.onPreFling(Velocity.Zero)
    runCurrent()
    assertThat(state.refreshing).isTrue()
    assertThat(state.offsetPx).isEqualTo(-hold)
    // Mentre aggiorna, un altro tiro (da qualunque bordo) non fa partire niente.
    repeat(60) { state.finger(20f) }
    repeat(60) { state.finger(-20f) }
    assertThat(state.offsetPx).isEqualTo(-hold)
    done.complete(Unit)
    advanceUntilIdle()
    assertThat(state.refreshing).isFalse()
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(state.outcome).isEqualTo(GridPullState.Outcome.DONE)
    assertThat(events).containsExactly("aptica", "aggiorna").inOrder()
  }

  @Test
  fun iRestiDiUnLancioNonTiranoEARiposoUnLancioPassaIntatto() = runTest(StandardTestDispatcher()) {
    val (state, _) = pullState()
    assertThat(state.finger(-200f, NestedScrollSource.SideEffect)).isEqualTo(Offset.Zero)
    assertThat(state.finger(200f, NestedScrollSource.SideEffect)).isEqualTo(Offset.Zero)
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(state.onPreFling(Velocity(0f, -3_000f))).isEqualTo(Velocity.Zero)
  }

  @Test
  fun unBordoSpentoNonTira() = runTest(StandardTestDispatcher()) {
    val (state, _) = pullState()
    state.fromTop = false
    assertThat(state.finger(200f)).isEqualTo(Offset.Zero)
    assertThat(state.offsetPx).isEqualTo(0f)
    state.fromTop = true
    state.fromBottom = false
    assertThat(state.finger(-200f)).isEqualTo(Offset.Zero)
    assertThat(state.offsetPx).isEqualTo(0f)
  }

  @Test
  fun rilasciatoSottoLaSogliaTornaAPostoSenzaAggiornare() = runTest(StandardTestDispatcher()) {
    val (state, events) = pullState()
    repeat(3) { state.finger(-20f) }
    assertThat(state.offsetPx).isGreaterThan(0f)
    assertThat(state.offsetPx).isLessThan(trigger)
    // Il rilascio consuma la velocita' (la lista non si lancia) e il bordo torna a zero.
    assertThat(state.onPreFling(Velocity(0f, -800f))).isEqualTo(Velocity(0f, -800f))
    advanceUntilIdle()
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(events).isEmpty()
  }

  @Test
  fun rilasciatoOltreLaSogliaAggiornaUnaVoltaETieneApertoLoSpazio() = runTest(StandardTestDispatcher()) {
    val done = CompletableDeferred<Unit>()
    val (state, events) = pullState { done.await() }
    repeat(60) { state.finger(-20f) }
    state.onPreFling(Velocity.Zero)
    runCurrent()
    assertThat(state.refreshing).isTrue()
    assertThat(state.offsetPx).isEqualTo(hold)
    // Mentre aggiorna, un altro tiro non fa partire niente e lo spazio non si muove.
    repeat(60) { state.finger(-20f) }
    assertThat(state.offsetPx).isEqualTo(hold)
    assertThat(state.onPreFling(Velocity.Zero)).isEqualTo(Velocity.Zero)
    done.complete(Unit)
    advanceUntilIdle()
    assertThat(state.refreshing).isFalse()
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(events).containsExactly("aptica", "aggiorna").inOrder()
  }

  @Test
  fun loSpazioRestaApertoFinoAllEsitoVeroNonDopoUnTempoFisso() = runTest(StandardTestDispatcher()) {
    val done = CompletableDeferred<Unit>()
    val (state, _) = pullState { done.await() }
    repeat(60) { state.finger(-20f) }
    state.onPreFling(Velocity.Zero)
    // Ben oltre i 2,5 s di prima: un aggiornamento che lavora ancora tiene aperto lo spazio.
    advanceTimeBy(8_000)
    runCurrent()
    assertThat(state.refreshing).isTrue()
    assertThat(state.offsetPx).isEqualTo(hold)
    done.complete(Unit)
    advanceUntilIdle()
    assertThat(state.refreshing).isFalse()
    assertThat(state.outcome).isEqualTo(GridPullState.Outcome.DONE)
  }

  @Test
  fun unAggiornamentoCheNonFiniscePiuChiudeLoSpazioDopoIlTettoEDiceCheContinua() = runTest(StandardTestDispatcher()) {
    val (state, _) = pullState { CompletableDeferred<Unit>().await() }
    repeat(60) { state.finger(-20f) }
    state.onPreFling(Velocity.Zero)
    advanceUntilIdle()
    assertThat(state.refreshing).isFalse()
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(state.outcome).isEqualTo(GridPullState.Outcome.STILL_RUNNING)
  }

  @Test
  fun ilComandoEsplicitoAggiornaSenzaGestoUnaVolta() = runTest(StandardTestDispatcher()) {
    val done = CompletableDeferred<Unit>()
    val (state, events) = pullState { done.await() }
    assertThat(state.refreshNow()).isTrue()
    runCurrent()
    assertThat(state.refreshing).isTrue()
    // Lo stesso indicatore del tiro dal bordo alto.
    assertThat(state.offsetPx).isEqualTo(-hold)
    // Un secondo comando mentre lavora non ne fa partire un altro.
    assertThat(state.refreshNow()).isFalse()
    done.complete(Unit)
    advanceUntilIdle()
    assertThat(state.refreshing).isFalse()
    assertThat(events).containsExactly("aggiorna")
  }

  @Test
  fun senzaIlGestoAttivoNienteSiSposta() = runTest(StandardTestDispatcher()) {
    val (state, events) = pullState()
    state.enabled = { false }
    repeat(60) { state.finger(-20f) }
    repeat(60) { state.finger(20f) }
    assertThat(state.offsetPx).isEqualTo(0f)
    assertThat(state.refreshNow()).isFalse()
    assertThat(events).isEmpty()
  }
}
