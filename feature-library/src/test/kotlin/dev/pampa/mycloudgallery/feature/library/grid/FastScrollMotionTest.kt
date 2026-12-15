package dev.pampa.mycloudgallery.feature.library.grid

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave A1, MG-04: «la griglia si muove per lo scorrimento rapido» non oscilla fra un salto e l'altro. Prima ogni salto annullava l'attesa del
 * precedente (`collectLatest`) e il suo `finally` rimetteva falso un istante prima che il salto nuovo rimettesse vero: a ogni evento del dito.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FastScrollMotionTest {

  @Test
  fun unaRaffica_diSaltiEUnSoloMovimento_chefinisceDopoLaQuiete() = runTest {
    val requests = MutableStateFlow(0)
    val calls = mutableListOf<Boolean>()
    val follow = launch { followFastScrollRequests(requests, setMoving = { calls += it }, quietMillis = 250L) }
    runCurrent()
    assertThat(calls).isEmpty()

    for (n in 1..6) {
      requests.value = n
      runCurrent()
      advanceTimeBy(100L)
      runCurrent()
    }
    // Sei salti a 100 ms l'uno dall'altro (meno della quiete): sempre in movimento, mai un falso in mezzo.
    assertThat(calls).isNotEmpty()
    assertThat(calls.all { it }).isTrue()

    advanceTimeBy(300L)
    runCurrent()
    assertThat(calls.last()).isFalse()
    assertThat(calls.dropLast(1).all { it }).isTrue()
    follow.cancel()
  }

  @Test
  fun chiSmetteDiSeguire_lasciaLaGrigliaFerma() = runTest {
    val requests = MutableStateFlow(0)
    var moving = false
    val follow = launch { followFastScrollRequests(requests, setMoving = { moving = it }, quietMillis = 250L) }
    requests.value = 1
    runCurrent()
    assertThat(moving).isTrue()
    // La maniglia esce dalla composizione a meta' gesto: niente resta «in movimento».
    follow.cancel()
    runCurrent()
    assertThat(moving).isFalse()
  }
}
