package dev.pampa.mycloudgallery.feature.search

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.testing.FakeSearchData
import dev.pampa.mycloudgallery.core.search.testing.InMemorySearchHistory
import dev.pampa.mycloudgallery.feature.search.contract.SearchScreenState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave 2C nella ricerca dentro la Libreria:
 *  - **risultati vivi fra i dispositivi**: con i risultati in vista, il testo letto e i vettori arrivati (dal NAS o dal calcolo di qui) e i media nuovi della
 *    Libreria rifanno da soli la stessa ricerca, senza ridigitare; una risposta uguale non ricompone la griglia; chiusa la ricerca non si rifa' piu' niente;
 *  - **gli esempi si fermano mentre si scrive**: le 16 prove di [SearchExamples] non rubano processore e database alla ricerca vera (quella in volo si annulla
 *    e si rifa' a campo vuoto).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchLiveResultsTest {

  private val lib: SyntheticLibrary = library()
  private var shown: IntRange = 0..4
  private val engine = ScriptedEngine { lib.results(confident = shown) }
  private val data = FakeSearchData(lib.snapshot)

  private fun TestScope.controller(examples: SearchExamples? = null, engine: SearchEngine = this@SearchLiveResultsTest.engine): SearchController =
    SearchController(
      engine, FakeSuggestions(), InMemorySearchHistory(), data, null, backgroundScope, completionDebounceMillis = COMPLETION, searchDebounceMillis = SEARCH,
      examples = examples, liveQuietMillis = LIVE, liveMaxWaitMillis = LIVE * 4,
    ).also {
      // Wave A4: gli esempi si preparano dalla prima apertura vera di Cerca (mai all'avvio).
      if (examples != null) it.onOpened()
      runCurrent()
    }

  private val SearchController.results get() = state.value as SearchScreenState.Results

  private fun TestScope.type(c: SearchController, text: String) {
    c.onQueryChange(text)
    advanceTimeBy(SEARCH + 10)
    runCurrent()
  }

  private fun TestScope.settle() {
    advanceTimeBy(LIVE + 10)
    runCurrent()
  }

  @Test
  fun ilTestoLettoArrivatoDalNasSiAggiungeAiRisultatiSenzaRiscrivere() = runTest {
    val c = controller()
    type(c, "scontrino")
    assertThat(c.results.confident.size).isEqualTo(5)
    assertThat(engine.requests).hasSize(1)

    // Il NAS consegna il testo letto di altre due foto: la stessa domanda adesso le trova.
    shown = 0..6
    data.contentVersion.value = 1
    runCurrent()
    // Non a ogni arrivo: dopo la calma.
    assertThat(engine.requests).hasSize(1)
    settle()

    assertThat(engine.requests).hasSize(2)
    assertThat(engine.requests.last().text).isEqualTo("scontrino")
    assertThat(c.results.confident.size).isEqualTo(7)
    // Il campo non e' cambiato: l'utente non ha riscritto niente.
    assertThat(c.query.value).isEqualTo("scontrino")
  }

  @Test
  fun contenutoNuovoCheNonCambiaIRisultati_LaGrigliaNonSiRicompone() = runTest {
    val c = controller()
    type(c, "mare")
    val before = c.state.value
    data.contentVersion.value = 1
    settle()
    assertThat(engine.requests).hasSize(2)
    assertThat(c.state.value).isSameInstanceAs(before)
    // Senza altri arrivi non si rifa' niente (nessun giro che si alimenta da solo).
    advanceTimeBy(60_000)
    runCurrent()
    assertThat(engine.requests).hasSize(2)
  }

  @Test
  fun mediaNuoviDaUnAltroDispositivoEntranoNeiRisultatiInVista() = runTest {
    val c = controller()
    type(c, "video")
    assertThat(c.results.confident.size).isEqualTo(5)
    // Un lotto arrivato dal NAS: l'istantanea ha una sequenza nuova e la ricerca ora trova un media in piu'.
    val arrived = object : TimelineSnapshot by lib.snapshot {
      override val seq: Long = lib.snapshot.seq + 1
    }
    shown = 0..5
    data.snapshot.value = arrived
    settle()
    assertThat(engine.requests).hasSize(2)
    assertThat(c.results.confident.size).isEqualTo(6)
  }

  @Test
  fun unaRafficaDiArriviRifaLaRicercaUnaVoltaSola() = runTest {
    val c = controller()
    type(c, "cane")
    shown = 0..8
    repeat(8) {
      data.contentVersion.value = it + 1L
      advanceTimeBy(LIVE / 8)
      runCurrent()
    }
    settle()
    assertThat(engine.requests).hasSize(2)
    assertThat(c.results.confident.size).isEqualTo(9)
  }

  @Test
  fun chiusaLaRicercaGliArriviNonRifannoPiuNiente() = runTest {
    val c = controller()
    type(c, "mare")
    c.clear()
    runCurrent()
    data.contentVersion.value = 1
    settle()
    assertThat(engine.requests).hasSize(1)
    assertThat(c.state.value).isEqualTo(SearchScreenState.Idle)
  }

  @Test
  fun nascostiMaiNeiRisultatiRifatti_D29() = runTest {
    val c = controller()
    type(c, "mare")
    // Il motore di prova risponde con un media appena nascosto altrove: il filtro finale lo toglie anche dalla risposta rifatta.
    data.hiddenIds += lib.id(6)
    shown = 0..6
    data.contentVersion.value = 1
    settle()
    val ids = (0 until c.results.confident.size).map { c.results.confident.snapshot.idAt(c.results.confident.snapshotIndex(it)) }
    assertThat(ids).doesNotContain(lib.id(6))
    assertThat(ids).contains(lib.id(5))
  }

  /** Un motore con le prove degli esempi (le parole di [SearchExamples.THINGS]) ferme a un cancello: cosi' si vede se una prova e' in volo o annullata. */
  private class GatedExamplesEngine(private val inner: ScriptedEngine) : SearchEngine by inner {
    val gate = CompletableDeferred<Unit>()
    val probes = ArrayList<String>()
    var inFlight = 0
    var cancelled = 0
    override val readiness = MutableStateFlow<SearchReadiness>(SearchReadiness.Ready)

    override suspend fun search(request: SearchRequest): SearchResults {
      if (request.text !in SearchExamples.THINGS) return inner.search(request)
      probes += request.text
      inFlight++
      try {
        gate.await()
      } catch (e: CancellationException) {
        cancelled++
        throw e
      } finally {
        inFlight--
      }
      return inner.search(request)
    }
  }

  @Test
  fun leSediciProveDegliEsempiSiFermanoAppenaSiScrive_ERipartonoACampoVuoto() = runTest {
    shown = 0..20
    val gated = GatedExamplesEngine(engine)
    val examples = SearchExamples(gated, data, null, backgroundScope, compute = StandardTestDispatcher(testScheduler), prepareDelayMillis = 10)
    val c = controller(examples, gated)
    advanceTimeBy(SearchExamples.THINGS_DELAY_MILLIS + 100)
    runCurrent()
    // Gli esempi provano il motore (in volo, fermi al cancello).
    assertThat(gated.inFlight).isAtLeast(1)
    assertThat(examples.paused.value).isFalse()

    // L'utente comincia a scrivere: la prova in volo si annulla subito.
    c.onQueryChange("ca")
    runCurrent()
    assertThat(examples.paused.value).isTrue()
    assertThat(gated.inFlight).isEqualTo(0)
    assertThat(gated.cancelled).isAtLeast(1)
    assertThat(examples.interruptedProbes).isAtLeast(1)

    // Mentre il campo e' pieno (anche a ricerca finita) nessuna prova nuova: il motore e' tutto per la ricerca vera.
    val probesBefore = gated.probes.size
    advanceTimeBy(10_000)
    runCurrent()
    assertThat(gated.probes).hasSize(probesBefore)
    assertThat(engine.requests.map { it.text }).contains("ca")

    // Chiusa la ricerca le prove riprendono da dove erano e arrivano in fondo.
    c.clear()
    runCurrent()
    assertThat(examples.paused.value).isFalse()
    assertThat(gated.probes.size).isGreaterThan(probesBefore)
    gated.gate.complete(Unit)
    advanceTimeBy(1_000)
    runCurrent()
    assertThat(gated.probes.toSet()).containsExactlyElementsIn(SearchExamples.THINGS)
    assertThat(gated.inFlight).isEqualTo(0)
  }

  private companion object {
    const val COMPLETION = 100L
    const val SEARCH = 200L
    const val LIVE = 400L
  }
}
