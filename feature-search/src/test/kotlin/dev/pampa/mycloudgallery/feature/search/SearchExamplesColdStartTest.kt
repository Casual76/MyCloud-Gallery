package dev.pampa.mycloudgallery.feature.search

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.PeopleMode
import dev.pampa.mycloudgallery.core.model.PersonId
import dev.pampa.mycloudgallery.core.search.contract.HistoryEntry
import dev.pampa.mycloudgallery.core.search.contract.IdleSuggestions
import dev.pampa.mycloudgallery.core.search.contract.PersonOption
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchProbe
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.testing.FakeSearchData
import dev.pampa.mycloudgallery.core.search.testing.InMemorySearchHistory
import dev.pampa.mycloudgallery.feature.search.contract.SearchFace
import dev.pampa.mycloudgallery.feature.search.contract.SearchFaces
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave A4 (Audit P4 1.1-1.3): gli esempi della barra di Cerca **non** lavorano all'avvio dell'app a Cerca chiusa (prima: 4 s dopo la prima istantanea, 22
 * ricerche di prova che caricavano il motore delle query da 270M). Partono alla prima apertura vera; ogni loro prova e' una **ricerca di prova**
 * ([SearchProbe]: il motore delle query non si carica per lei); si fermano mentre l'utente scorre o tocca. Tempo virtuale.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchExamplesColdStartTest {

  private val lib: SyntheticLibrary = library()

  /** Registra ogni ricerca e se arrivava come prova. */
  private class RecordingEngine(private val inner: ScriptedEngine) : SearchEngine by inner {
    val calls = ArrayList<Pair<String, Boolean>>()

    override suspend fun search(request: SearchRequest): SearchResults {
      calls += request.text to SearchProbe.active()
      return inner.search(request)
    }
  }

  private fun TestScope.rig(): Triple<RecordingEngine, SearchExamples, SearchController> {
    val engine = RecordingEngine(ScriptedEngine { lib.results(confident = 0..20) })
    val data = FakeSearchData(lib.snapshot)
    val examples = SearchExamples(engine, data, null, backgroundScope, compute = StandardTestDispatcher(testScheduler), prepareDelayMillis = 10)
    val controller = SearchController(engine, FakeSuggestions(), InMemorySearchHistory(), data, null, backgroundScope, 100, 200, examples)
    runCurrent()
    return Triple(engine, examples, controller)
  }

  @Test
  fun aCercaChiusaGliEsempiNonInterroganoIlMotore_AllAperturaSoloRicercheDiProva() = runTest {
    val (engine, examples, controller) = rig()

    // Un minuto dall'avvio con Cerca chiusa: nessuna prova, nessun riassunto.
    advanceTimeBy(60_000)
    runCurrent()
    assertThat(engine.calls).isEmpty()
    assertThat(examples.started).isFalse()
    assertThat(examples.ready).isFalse()

    // La prima apertura vera: gli esempi si preparano e provano il motore, ma solo come prove.
    controller.onOpened()
    advanceTimeBy(SearchExamples.THINGS_DELAY_MILLIS + 1_000)
    runCurrent()
    assertThat(examples.started).isTrue()
    assertThat(engine.calls).isNotEmpty()
    assertThat(engine.calls.map { it.first }.toSet()).containsExactlyElementsIn(SearchExamples.THINGS)
    assertThat(engine.calls.all { (_, probe) -> probe }).isTrue()
  }

  @Test
  fun mentreLUtenteScorreLeProveAspettanoEPoiRiprendono() = runTest {
    val (engine, _, controller) = rig()
    controller.onInteraction(true)
    controller.onOpened()
    advanceTimeBy(30_000)
    runCurrent()
    assertThat(engine.calls).isEmpty()

    controller.onInteraction(false)
    advanceTimeBy(SearchExamples.THINGS_DELAY_MILLIS + 1_000)
    runCurrent()
    assertThat(engine.calls.map { it.first }.toSet()).containsExactlyElementsIn(SearchExamples.THINGS)
  }

  /** La porta dei volti finta: conta le domande (e non da' volti). */
  private class CountingFaces : SearchFaces {
    var asked = 0

    override suspend fun face(person: PersonId, sizePx: Int): SearchFace? {
      asked++
      return null
    }
  }

  /**
   * WA-Fix-1 (P2): con la cronologia piena (una recente senza foto, una con una persona) e Cerca mai aperta, la barra a riposo non si prepara: nessuna
   * prova sul motore per la foto della recente, nessun volto chiesto al cancello, nemmeno quando la cronologia cambia. Alla prima apertura vera si'.
   */
  @Test
  fun conLaCronologiaPienaACercaChiusaNessunaProvaENessunVolto_AllAperturaSi() = runTest {
    val anna = PersonId("00000000-0000-4000-8000-000000000007")
    val engine = RecordingEngine(ScriptedEngine { lib.results(confident = 0..20) })
    val data = FakeSearchData(lib.snapshot)
    val faces = CountingFaces()
    val history = InMemorySearchHistory()
    val recents = listOf(recent(1, "tramonto al mare"), HistoryEntry(2, "Anna", listOf("Anna"), listOf(anna)))
    val suggestions = FakeSuggestions(IdleSuggestions(recents, emptyList(), emptyList(), listOf(PersonOption(listOf(anna), PeopleMode.ANY, "Anna"))))
    val examples = SearchExamples(engine, data, faces, backgroundScope, compute = StandardTestDispatcher(testScheduler), prepareDelayMillis = 10)
    val controller = SearchController(engine, suggestions, history, data, null, backgroundScope, 100, 200, examples)
    runCurrent()

    // L'app e' avviata, Cerca e' chiusa e la cronologia cambia (una ricerca registrata altrove): niente lavoro per la barra.
    history.record("cane", emptyList())
    advanceTimeBy(60_000)
    runCurrent()
    assertThat(engine.calls).isEmpty()
    assertThat(faces.asked).isEqualTo(0)
    assertThat(controller.strip.value).isEmpty()

    // La prima apertura vera: la barra si prepara, con le sue anteprime (prove e volti).
    controller.onOpened()
    runCurrent()
    assertThat(controller.strip.value.map { it.suggestion.label }).contains("tramonto al mare")
    assertThat(faces.asked).isAtLeast(1)
    assertThat(engine.calls).contains("tramonto al mare" to true)
  }

  @Test
  fun unaRicercaDellUtenteNonEUnaProva() = runTest {
    val (engine, _, controller) = rig()
    controller.onOpened()
    controller.onQueryChange("tramonto rosso")
    controller.onSubmit()
    runCurrent()
    assertThat(engine.calls).contains("tramonto rosso" to false)
  }
}
