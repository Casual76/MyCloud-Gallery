package dev.pampa.mycloudgallery.main

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneLibrarySync
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReport
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncStatus
import dev.pampa.mycloudgallery.main.LibraryRefreshOutcome.Part
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Audit 7 (cantiere 1): «aggiorna» con l'esito vero. Un aggiornamento chiesto mentre la lettura del telefono e' gia' in corso (`Scanning`) **non si
 * scarta**: si mette in fila e la rilettura avviene; il NAS fa il giro rapido (indice e dati personali); [LibraryRefresh.refresh] torna quando il
 * lavoro e' finito davvero, non dopo un tempo fisso, e oltre l'attesa dice che continua (e continua). Una richiesta durante un aggiornamento ne fa
 * un secondo, uno solo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRefreshTest {

  /** La lettura del telefono finta: i giri sono in fila come quelli veri (un `Mutex`), ognuno dura [runMillis]. */
  private class FakeSync(var runMillis: Long = 0L) : PhoneLibrarySync {
    val runLock = Mutex()
    val reasons = ArrayList<SyncReason>()
    var fail: Exception? = null
    val statusFlow = MutableStateFlow<SyncStatus>(SyncStatus.Idle(0L))
    override val status: StateFlow<SyncStatus> = statusFlow

    override suspend fun syncNow(reason: SyncReason): SyncReport = runLock.withLock {
      reasons += reason
      delay(runMillis)
      fail?.let { throw it }
      SyncReport(completed = true)
    }

    /** Una prima lettura lunga che tiene la fila finche' [gate] non si apre. */
    suspend fun scanUntil(gate: CompletableDeferred<Unit>) = runLock.withLock {
      statusFlow.value = SyncStatus.Scanning(done = 10, total = 1_000, full = true)
      gate.await()
      statusFlow.value = SyncStatus.Idle(1L)
    }

    override fun attach(scope: CoroutineScope) = Unit

    override fun detach() = Unit
  }

  private class FakePorts(
    override val phone: PhoneLibrarySync?,
    var nasMillis: Long = 0L,
    var nas: Part = Part.DONE,
    override val available: Boolean = true,
  ) : LibraryRefreshPorts {
    var nasCalls = 0
    var backupCalls = 0
    var nasFailure: Exception? = null

    override suspend fun nasFastSync(wait: Duration): Part {
      nasCalls++
      nasFailure?.let { throw it }
      if (nasMillis > wait.inWholeMilliseconds) {
        delay(wait.inWholeMilliseconds)
        return Part.STILL_RUNNING
      }
      delay(nasMillis)
      return nas
    }

    override suspend fun afterPhoneRead() {
      backupCalls++
    }
  }

  @Test
  fun unAggiornamentoDuranteLaScansioneNonSiScartaESiMetteInFila() = runTest {
    val sync = FakeSync()
    val ports = FakePorts(sync)
    val refresh = LibraryRefresh(ports, backgroundScope)
    val gate = CompletableDeferred<Unit>()
    backgroundScope.launch { sync.scanUntil(gate) }
    runCurrent()
    assertThat(sync.status.value).isInstanceOf(SyncStatus.Scanning::class.java)

    val pending = async { refresh.refresh() }
    runCurrent()
    // La scansione tiene la fila: l'aggiornamento aspetta il suo turno, non e' stato buttato.
    assertThat(pending.isCompleted).isFalse()

    gate.complete(Unit)
    val outcome = pending.await()

    assertThat(sync.reasons).containsExactly(SyncReason.MANUAL)
    assertThat(outcome.phone).isEqualTo(Part.DONE)
    assertThat(outcome.nas).isEqualTo(Part.DONE)
    assertThat(outcome.finished).isTrue()
    assertThat(ports.backupCalls).isEqualTo(1)
    assertThat(ports.nasCalls).isEqualTo(1)
  }

  @Test
  fun tornaQuandoIlLavoroEFinitoDavveroNonDopoUnTempoFisso() = runTest {
    val sync = FakeSync(runMillis = 5_000)
    val ports = FakePorts(sync, nasMillis = 8_000)
    val refresh = LibraryRefresh(ports, backgroundScope)

    val outcome = refresh.refresh()

    // Telefono e NAS in parallelo: si torna con l'ultimo dei due, ben oltre i 2,5 s di una volta.
    assertThat(currentTime).isEqualTo(8_000L)
    assertThat(outcome).isEqualTo(LibraryRefreshOutcome(Part.DONE, Part.DONE))
  }

  @Test
  fun oltreLAttesaDiceCheContinuaEIlGiroArrivaInFondoLoStesso() = runTest {
    val sync = FakeSync(runMillis = 60_000)
    val ports = FakePorts(sync, nasMillis = 90_000)
    // Le attese di serie: 15 s per il telefono e per il NAS.
    val refresh = LibraryRefresh(ports, backgroundScope, LibraryRefresh.Limits())

    val outcome = refresh.refresh()

    assertThat(currentTime).isEqualTo(15_000L)
    assertThat(outcome.phone).isEqualTo(Part.STILL_RUNNING)
    assertThat(outcome.nas).isEqualTo(Part.STILL_RUNNING)
    assertThat(outcome.finished).isFalse()
    // Non scartato: il giro del telefono continua su `backgroundScope` e alla fine chiede i lavori del backup.
    assertThat(ports.backupCalls).isEqualTo(0)
    advanceTimeBy(60_000L)
    runCurrent()
    assertThat(sync.reasons).containsExactly(SyncReason.MANUAL)
    assertThat(ports.backupCalls).isEqualTo(1)
  }

  @Test
  fun unaRichiestaDuranteUnAggiornamentoNeFaUnSecondoUnoSolo() = runTest {
    val sync = FakeSync(runMillis = 1_000)
    val ports = FakePorts(sync)
    val refresh = LibraryRefresh(ports, backgroundScope)

    val first = async { refresh.refresh() }
    runCurrent()
    // Due altre richieste mentre il primo lavora: si agganciano, e dopo il primo parte un secondo giro (uno solo).
    val second = async { refresh.refresh() }
    val third = async { refresh.refresh() }
    runCurrent()

    val outcomes = listOf(first.await(), second.await(), third.await())

    assertThat(sync.reasons).containsExactly(SyncReason.MANUAL, SyncReason.MANUAL)
    assertThat(ports.nasCalls).isEqualTo(2)
    assertThat(outcomes.toSet()).containsExactly(LibraryRefreshOutcome(Part.DONE, Part.DONE))
    // Finito tutto, una richiesta nuova fa un giro nuovo.
    refresh.refresh()
    assertThat(sync.reasons).hasSize(3)
  }

  @Test
  fun unPezzoCheNonRiesceNonFermaGliAltriEDiceComEAndata() = runTest {
    val sync = FakeSync().apply { fail = IllegalStateException("guasto finto") }
    val ports = FakePorts(sync).apply { nasFailure = IllegalStateException("guasto finto") }
    val refresh = LibraryRefresh(ports, backgroundScope)

    val outcome = refresh.refresh()

    assertThat(outcome).isEqualTo(LibraryRefreshOutcome(Part.FAILED, Part.FAILED))
    assertThat(outcome.finished).isTrue()
    // Il backup si chiede lo stesso (come dopo ogni giro).
    assertThat(ports.backupCalls).isEqualTo(1)
  }

  @Test
  fun senzaNasESenzaTelefonoNonCeNienteDaAspettare() = runTest {
    val ports = FakePorts(phone = null, nas = Part.SKIPPED)
    val outcome = LibraryRefresh(ports, backgroundScope).refresh()
    assertThat(outcome).isEqualTo(LibraryRefreshOutcome(Part.SKIPPED, Part.SKIPPED))
    assertThat(currentTime).isEqualTo(0L)
  }

  @Test
  fun nellaVarianteDiMisuraNonFaNiente() = runTest {
    val sync = FakeSync()
    val ports = FakePorts(sync, available = false)
    val refresh = LibraryRefresh(ports, backgroundScope)

    assertThat(refresh.available).isFalse()
    assertThat(refresh.refresh()).isEqualTo(LibraryRefreshOutcome.UNAVAILABLE)
    assertThat(sync.reasons).isEmpty()
    assertThat(ports.nasCalls).isEqualTo(0)
  }
}
