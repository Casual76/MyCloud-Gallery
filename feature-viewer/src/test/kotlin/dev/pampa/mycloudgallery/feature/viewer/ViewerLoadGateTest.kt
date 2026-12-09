package dev.pampa.mycloudgallery.feature.viewer

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Cantiere 5A (Wave 2A): il cancello delle decodifiche del viewer con **la pagina corrente davanti a tutte**. Al piu' tre caricamenti insieme (E-V5);
 * le vicine ne usano al piu' due (il terzo posto e' della corrente); chi aspetta ed e' la corrente passa davanti; una vicina che diventa la corrente
 * mentre aspetta prende il posto riservato; un'attesa annullata non perde posti.
 */
class ViewerLoadGateTest {

  @Test
  fun leVicineNonPrendonoIlPostoDellaCorrente() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)
    val release = CompletableDeferred<Unit>()
    val started = mutableListOf<String>()

    repeat(3) { n -> launch { gate.withPermit(urgent = { false }) { started += "vicina$n"; release.await() } } }
    runCurrent()
    assertThat(started).containsExactly("vicina0", "vicina1")
    assertThat(gate.waiting).isEqualTo(1)

    // La corrente entra subito, nel posto riservato.
    launch { gate.withPermit(urgent = { true }) { started += "corrente"; release.await() } }
    runCurrent()
    assertThat(started).contains("corrente")
    assertThat(gate.inFlight).isEqualTo(3)

    release.complete(Unit)
    runCurrent()
    assertThat(started).containsExactly("vicina0", "vicina1", "corrente", "vicina2")
    assertThat(gate.maxInFlight).isEqualTo(3)
    assertThat(gate.inFlight).isEqualTo(0)
  }

  @Test
  fun aRegimeLaCorrenteELeDueVicineCaricanoInsieme() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)
    val hold = CompletableDeferred<Unit>()
    val started = mutableListOf<String>()

    // La corrente ha il suo posto: il riservato non toglie un posto alle vicine.
    launch { gate.withPermit(urgent = { true }) { started += "corrente"; hold.await() } }
    launch { gate.withPermit(urgent = { false }) { started += "prima"; hold.await() } }
    launch { gate.withPermit(urgent = { false }) { started += "dopo"; hold.await() } }
    runCurrent()

    assertThat(started).containsExactly("corrente", "prima", "dopo")
    assertThat(gate.inFlight).isEqualTo(3)
    // Una quarta (una pagina lasciata dal fling che non ha ancora finito) aspetta: mai piu' di tre (E-V5).
    launch { gate.withPermit(urgent = { false }) { started += "quarta" } }
    runCurrent()
    assertThat(gate.waiting).isEqualTo(1)

    hold.complete(Unit)
    runCurrent()
    assertThat(started.last()).isEqualTo("quarta")
    assertThat(gate.maxInFlight).isEqualTo(3)
  }

  @Test
  fun chiAspettaEdELaCorrentePassaDavantiAlleVicineInCoda() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)
    val first = CompletableDeferred<Unit>()
    val order = mutableListOf<String>()

    // Tre caricamenti occupano tutto (due vicine e una corrente di prima).
    launch { gate.withPermit(urgent = { false }) { first.await() } }
    launch { gate.withPermit(urgent = { false }) { first.await() } }
    launch { gate.withPermit(urgent = { true }) { first.await() } }
    runCurrent()
    // In coda: due vicine, poi la corrente nuova.
    launch { gate.withPermit(urgent = { false }) { order += "vicinaA" } }
    launch { gate.withPermit(urgent = { false }) { order += "vicinaB" } }
    launch { gate.withPermit(urgent = { true }) { order += "corrente" } }
    runCurrent()
    assertThat(order).isEmpty()

    first.complete(Unit)
    runCurrent()

    assertThat(order.first()).isEqualTo("corrente")
    assertThat(order).containsExactly("corrente", "vicinaA", "vicinaB")
  }

  @Test
  fun unaVicinaCheDiventaLaCorrenteMentreAspettaPrendeIlPostoRiservato() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)
    val hold = CompletableDeferred<Unit>()
    var current = false
    var promotedStarted = false

    launch { gate.withPermit(urgent = { false }) { hold.await() } }
    launch { gate.withPermit(urgent = { false }) { hold.await() } }
    launch { gate.withPermit(urgent = { current }) { promotedStarted = true } }
    runCurrent()
    assertThat(promotedStarted).isFalse()

    // Il pager si ferma su di lei: senza ricominciare il caricamento, prende il terzo posto.
    current = true
    gate.poke()
    runCurrent()

    assertThat(promotedStarted).isTrue()
    hold.complete(Unit)
    runCurrent()
    assertThat(gate.inFlight).isEqualTo(0)
  }

  @Test
  fun unAttesaAnnullataNonPerdePosti() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)
    val hold = CompletableDeferred<Unit>()

    launch { gate.withPermit(urgent = { true }) { hold.await() } }
    launch { gate.withPermit(urgent = { true }) { hold.await() } }
    launch { gate.withPermit(urgent = { true }) { hold.await() } }
    val waiting = launch { gate.withPermit(urgent = { false }) { error("non deve partire") } }
    runCurrent()
    assertThat(gate.waiting).isEqualTo(1)

    waiting.cancel()
    runCurrent()
    assertThat(gate.waiting).isEqualTo(0)

    hold.complete(Unit)
    runCurrent()
    assertThat(gate.inFlight).isEqualTo(0)
    // Tutti i posti sono tornati: tre caricamenti nuovi partono insieme.
    val again = CompletableDeferred<Unit>()
    repeat(3) { launch { gate.withPermit(urgent = { true }) { again.await() } } }
    runCurrent()
    assertThat(gate.inFlight).isEqualTo(3)
    again.complete(Unit)
    runCurrent()
  }

  @Test
  fun unaDecodificaCheFallisceRestituisceIlPosto() = runTest {
    val gate = ViewerLoadGate(permits = 3, reservedForCurrent = 1)

    val failed = runCatching { gate.withPermit(urgent = { true }) { error("decodifica rotta") } }

    assertThat(failed.isFailure).isTrue()
    assertThat(gate.inFlight).isEqualTo(0)
  }

  @Test(expected = IllegalArgumentException::class)
  fun ilPostoRiservatoNonPuoEssereTuttoIlCancello() {
    ViewerLoadGate(permits = 2, reservedForCurrent = 2)
  }
}
