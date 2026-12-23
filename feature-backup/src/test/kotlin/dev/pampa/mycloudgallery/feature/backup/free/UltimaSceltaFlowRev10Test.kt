package dev.pampa.mycloudgallery.feature.backup.free

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpace
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpacePlan
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmation
import dev.pampa.mycloudgallery.core.backup.contract.TrashBatch
import dev.pampa.mycloudgallery.core.backup.testing.FakeBackupClock
import dev.pampa.mycloudgallery.core.backup.testing.InMemoryFreeSpace
import dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

/**
 * Revisione del 23/12 sulla 1.1.1: **una richiesta ad Android contiene solo i file dell'ultima scelta**. Prima un giro annullato durante la prima lettura, o
 * lasciato pronto, si ripresentava al posto di quello scelto dopo, anche per "Libera subito".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UltimaSceltaFlowRev10Test {

  private val clock = FakeBackupClock()
  private val dispatcher = StandardTestDispatcher()
  private val process: CoroutineScope = CoroutineScope(dispatcher + Job())
  private val space = FreeSpaceSamples.space(count = 3, clock = clock)
  private val a = FreeSpaceSamples.mediaId(1)
  private val b = FreeSpaceSamples.mediaId(2)

  private fun TestScope.page(): CoroutineScope = CoroutineScope(dispatcher + Job())

  /** La prima tappa ha gia' scritto il giro nel diario ma non risponde ancora, e non sente l'annullamento (sta leggendo un file grande). */
  private class SlowFirstStep(private val real: InMemoryFreeSpace) : FreeSpace by real {
    val started = CompletableDeferred<Unit>()
    val finish = CompletableDeferred<Unit>()
    private var first = true

    override suspend fun verify(plan: FreeSpacePlan, confirmation: PhoneConfirmation, budget: Duration): FreeSpaceRun {
      val run = real.verify(plan, confirmation, budget)
      if (first) {
        first = false
        started.complete(Unit)
        withContext(NonCancellable) { finish.await() }
      }
      return run
    }
  }

  private fun driver(service: FreeSpace) = FreeSpaceDriver(
    service, process, activeRun = { space.active() }, abandonRun = { space.abandon() }, closeOthers = { space.closeOthers(it) },
  )

  private fun TestScope.open(service: FreeSpace, driver: FreeSpaceDriver, selection: Set<MediaId>, scope: CoroutineScope = page()): FreeSpaceFlow =
    FreeSpaceFlow(service, scope, systemDialogs = true, runs = driver, selection = selection, excludeRecentDays = 0).also { it.load() }

  private suspend fun FreeSpaceFlow.confirmNow() {
    val plan = planNow(permanent = true)
    start(plan, TestConfirmations.confirm(plan, clock.monotonicMs()))
  }

  /** Il lotto che la pagina manderebbe ad Android con il prossimo tocco. */
  private fun TestScope.asked(flow: FreeSpaceFlow): TrashBatch? {
    var batch: TrashBatch? = null
    flow.free(RemoveDialog { batch = it; DialogAnswer.REFUSED })
    advanceUntilIdle()
    return batch
  }

  private fun assertOnlyB(flow: FreeSpaceFlow, scope: TestScope) {
    val batch = scope.asked(flow)
    assertWithMessage("la richiesta ad Android").that(batch?.items?.map { it.mediaId }).containsExactly(b)
  }

  @Test
  fun annullaDuranteLaPrimaLettura_ePoiUnAltraFoto() = runTest(dispatcher) {
    val slow = SlowFirstStep(space)
    val driver = driver(slow)
    val first = open(slow, driver, setOf(a))
    runCurrent()
    first.confirmNow()
    runCurrent()
    assertThat(slow.started.isCompleted).isTrue()

    first.cancel()
    runCurrent()
    // Chiuso adesso, con la lettura ancora in corso; la pagina e' tornata al riepilogo.
    assertThat(space.active()).isNull()
    assertThat(first.state.value).isInstanceOf(FreeSpaceUi.Summary::class.java)

    first.stop()
    val second = open(slow, driver, setOf(b))
    runCurrent()
    assertThat((second.state.value as FreeSpaceUi.Summary).plan.items.map { it.mediaId }).containsExactly(b)
    second.confirmNow()
    runCurrent()
    // La lettura di A finisce solo adesso: il suo racconto non entra nella pagina di B.
    slow.finish.complete(Unit)
    advanceUntilIdle()
    assertThat((second.state.value as FreeSpaceUi.Ready).items).isEqualTo(1)
    assertOnlyB(second, this)
  }

  /** "Annulla" e via dalla pagina nello stesso istante: il giro resta chiuso. */
  @Test
  fun annullaEChiudeSubitoLaPagina() = runTest(dispatcher) {
    val slow = SlowFirstStep(space)
    val driver = driver(slow)
    val scope = page()
    val first = open(slow, driver, setOf(a), scope)
    runCurrent()
    first.confirmNow()
    runCurrent()
    first.cancel()
    // Un passo solo: la chiusura e' cominciata, poi la pagina sparisce.
    dispatcher.scheduler.runCurrent()
    scope.cancel()
    advanceUntilIdle()
    assertThat(space.active()).isNull()
  }

  @Test
  fun unGiroLasciatoProntoNonSiRipresentaAlPostoDellaSceltaNuova() = runTest(dispatcher) {
    val driver = driver(space)
    val first = open(space, driver, setOf(a))
    runCurrent()
    first.confirmNow()
    advanceUntilIdle()
    assertThat(first.state.value).isInstanceOf(FreeSpaceUi.Ready::class.java)
    first.stop()

    // La stessa scelta lo ritrova.
    val again = open(space, driver, setOf(a))
    advanceUntilIdle()
    assertThat(again.state.value).isInstanceOf(FreeSpaceUi.Ready::class.java)
    again.stop()

    val second = open(space, driver, setOf(b))
    advanceUntilIdle()
    assertThat((second.state.value as FreeSpaceUi.Summary).plan.items.map { it.mediaId }).containsExactly(b)
    assertThat(driver.current.value!!.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    second.confirmNow()
    advanceUntilIdle()
    assertOnlyB(second, this)
  }

  /** La scelta di A sta ancora nascendo (nemmeno nel diario) quando la persona sceglie B: A non compare dopo. */
  @Test
  fun unGiroCheStaNascendoSiFermaConLaSceltaNuova() = runTest(dispatcher) {
    val gate = CompletableDeferred<Unit>()
    val waiting = object : FreeSpace by space {
      override suspend fun verify(plan: FreeSpacePlan, confirmation: PhoneConfirmation, budget: Duration): FreeSpaceRun {
        if (a in plan.filter.selection.orEmpty()) gate.await()
        return space.verify(plan, confirmation, budget)
      }
    }
    val driver = driver(waiting)
    val first = open(waiting, driver, setOf(a))
    runCurrent()
    first.confirmNow()
    runCurrent()
    first.stop()
    val second = open(waiting, driver, setOf(b))
    runCurrent()
    gate.complete(Unit)
    advanceUntilIdle()
    assertThat(second.state.value).isInstanceOf(FreeSpaceUi.Summary::class.java)
    assertThat(space.active()).isNull()
  }

  /** Dopo la morte del processo il giro sta solo nel diario: una scelta diversa lo chiude lo stesso. */
  @Test
  fun dopoLaMorteDelProcessoValeLaSceltaNuova() = runTest(dispatcher) {
    val before = driver(space)
    val first = open(space, before, setOf(a))
    runCurrent()
    first.confirmNow()
    advanceUntilIdle()

    val after = driver(space)
    val second = open(space, after, setOf(b))
    advanceUntilIdle()
    assertThat((second.state.value as FreeSpaceUi.Summary).plan.items.map { it.mediaId }).containsExactly(b)
    second.confirmNow()
    advanceUntilIdle()
    assertOnlyB(second, this)
  }
}
