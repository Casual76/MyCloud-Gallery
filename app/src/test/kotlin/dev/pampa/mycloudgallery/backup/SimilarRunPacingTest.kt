package dev.pampa.mycloudgallery.backup

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlin.time.Duration
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SimilarRunPacingTest {
  @Test fun attendeIlDisegnoEPoiDieciSecondiESiFermaDelTuttoMentreLAppEInUso() = runTest {
    val draw = CompletableDeferred<Unit>()
    val budgets = mutableListOf<Duration>()
    var inUse = true
    val start = SimilarRunStart { draw.await() }
    backgroundScope.launch { runSimilarSlices({ inUse }, start::await) { budgets += it; budgets.size < 3 } }
    advanceTimeBy(20_000); runCurrent()
    assertThat(budgets).isEmpty()
    draw.complete(Unit); runCurrent()
    advanceTimeBy(9_999); runCurrent(); assertThat(budgets).isEmpty()
    // Wave A3 (P1-4): passati i dieci secondi, con l'app in uso nessuna fetta, nemmeno corta.
    advanceTimeBy(1); runCurrent(); assertThat(budgets).isEmpty()
    advanceTimeBy(60_000); runCurrent(); assertThat(budgets).isEmpty()
    inUse = false
    advanceTimeBy(250); runCurrent()
    assertThat(budgets.map { it.inWholeSeconds }).containsExactly(30L, 30L, 30L).inOrder()
  }

  @Test fun unUsoFraDueFetteFermaIlConfrontoFinoAllaManoFerma() = runTest {
    val start = SimilarRunStart {}
    var inUse = false
    var calls = 0
    backgroundScope.launch {
      runSimilarSlices({ inUse }, start::await) {
        calls++
        inUse = true
        calls < 2
      }
    }
    advanceTimeBy(10_000); runCurrent()
    assertThat(calls).isEqualTo(1)
    advanceTimeBy(120_000); runCurrent()
    assertThat(calls).isEqualTo(1)
    inUse = false
    advanceTimeBy(250); runCurrent()
    assertThat(calls).isEqualTo(2)
  }

  @Test fun ilConfrontoSuccessivoNonAspettaAltriDieciSecondi() = runTest {
    val start = SimilarRunStart {}
    var calls = 0
    backgroundScope.launch { runSimilarSlices({ false }, start::await) { calls++; false } }
    advanceTimeBy(10_000); runCurrent()
    assertThat(calls).isEqualTo(1)
    val before = testScheduler.currentTime
    backgroundScope.launch { runSimilarSlices({ false }, start::await) { calls++; false } }
    runCurrent()
    assertThat(calls).isEqualTo(2)
    assertThat(testScheduler.currentTime).isEqualTo(before)
  }

}
