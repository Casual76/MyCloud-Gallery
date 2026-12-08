package dev.pampa.mycloudgallery.core.search.engine

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.ai.testing.FakeTextEmbedder
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchNotice
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.engine.EngineFixture.Companion.ids
import dev.pampa.mycloudgallery.core.search.noop.NoSearchEngine
import kotlin.math.sqrt
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * D-R35-3 (Fase 5B R35): `SearchEngine.searchWithVector`, la ricerca con il vettore della query gia' calcolato da chi chiama (il ponte
 * `cerca_in_pampa`). Un vettore valido si normalizza su una copia e sostituisce il motore delle query (che non si chiama); un vettore non
 * valido (dimensione, NaN/infiniti, nullo) e un vettore assente danno esattamente la ricerca di sempre, senza errori.
 */
class SearchWithVectorTest {
  @get:Rule val tmp = TemporaryFolder()

  /** Il motore delle query che conta le domande: con un vettore valido non deve riceverne nessuna. */
  private class CountingEmbedding(private val inner: QueryEmbedding) : QueryEmbedding {
    var calls = 0
      private set

    override val readiness: StateFlow<SearchReadiness> get() = inner.readiness

    override suspend fun vector(text: String): FloatArray? {
      calls++
      return inner.vector(text)
    }

    override suspend fun vectorIfLoaded(text: String): FloatArray? {
      calls++
      return inner.vectorIfLoaded(text)
    }

    override fun preload() = inner.preload()
  }

  private suspend fun fixture(): EngineFixture {
    val f = EngineFixture(tmp.newFolder(), SyntheticLibrary(seed = 4, count = COUNT, placeIds = EngineFixture.PLACE_IDS))
    f.open()
    val fillers = listOf("albero", "auto", "pizza", "neve", "fiore", "bambino", "torta", "bicicletta")
    f.putAll((0 until COUNT).associate { it.toLong() to listOf(f.image(fillers[it % fillers.size], it.toLong())) })
    DOGS.forEach { f.putImage(it.toLong(), "cane") }
    CATS.forEach { f.putImage(it.toLong(), "gatto") }
    return f
  }

  private fun engineOf(f: EngineFixture, embedder: FakeTextEmbedder? = FakeTextEmbedder()): Pair<LocalSearchEngine, CountingEmbedding> {
    val counting = CountingEmbedding(EmbedderQueryEmbedding(embedder))
    return LocalSearchEngine(f.data, f.index, f.keys, f.texts, counting, f.today, f.places) to counting
  }

  /** Il vettore che il motore delle query finto darebbe per [text], moltiplicato per [scale] (non unitario: il motore lo normalizza). */
  private suspend fun vectorOf(text: String, scale: Float = 1f): FloatArray = FakeTextEmbedder().embed(text).values.let { v -> FloatArray(v.size) { v[it] * scale } }

  private fun assertSameResults(actual: SearchResults, expected: SearchResults) {
    assertThat(ids(actual.confident)).containsExactlyElementsIn(ids(expected.confident)).inOrder()
    assertThat(ids(actual.likely)).containsExactlyElementsIn(ids(expected.likely)).inOrder()
    assertThat(actual.notices).isEqualTo(expected.notices)
    assertThat(actual.chips).isEqualTo(expected.chips)
    assertThat(actual.freeText).isEqualTo(expected.freeText)
    assertThat(actual.order).isEqualTo(expected.order)
  }

  private fun norm(v: FloatArray): Double = sqrt(v.sumOf { it.toDouble() * it.toDouble() })

  // --- Il vettore: validazione e normalizzazione ----------------------------------------------------------------------------

  @Test
  fun unVettoreValidoSiNormalizzaSuUnaCopia_eQuelloDiChiChiamaNonCambia() {
    val raw = FloatArray(DIM) { ((it * 37) % 101 - 50).toFloat() * 0.25f }
    val before = raw.copyOf()
    val unit = QueryVectors.unit(raw, DIM)!!
    assertThat(raw.contentEquals(before)).isTrue()
    assertThat(unit).isNotSameInstanceAs(raw)
    assertThat(norm(unit)).isWithin(1e-5).of(1.0)
    // Stessa direzione: ogni componente e' quella di partenza divisa per la norma.
    val n = norm(raw)
    for (i in 0 until DIM) assertThat(unit[i].toDouble()).isWithin(1e-6).of(raw[i] / n)
    // Componenti enormi ma finite: la norma si calcola in doppia precisione, niente infiniti.
    val huge = QueryVectors.unit(FloatArray(DIM) { if (it % 2 == 0) Float.MAX_VALUE / 2 else -Float.MAX_VALUE / 3 }, DIM)!!
    assertThat(huge.all { it.isFinite() }).isTrue()
    assertThat(norm(huge)).isWithin(1e-5).of(1.0)
  }

  @Test
  fun unVettoreNonValidoNonSiUsa() {
    val good = FloatArray(DIM) { 0.01f * (it % 7 + 1) }
    assertThat(QueryVectors.unit(good, DIM)).isNotNull()
    val cases = mapOf(
      "dimensione 767" to FloatArray(DIM - 1) { 0.1f },
      "dimensione 769" to FloatArray(DIM + 1) { 0.1f },
      "vuoto" to FloatArray(0),
      "NaN" to good.copyOf().also { it[100] = Float.NaN },
      "+infinito" to good.copyOf().also { it[0] = Float.POSITIVE_INFINITY },
      "-infinito" to good.copyOf().also { it[DIM - 1] = Float.NEGATIVE_INFINITY },
      "tutto zero" to FloatArray(DIM),
      "norma sotto 1e-6" to FloatArray(DIM) { 1e-9f },
    )
    for ((name, vector) in cases) {
      val before = vector.copyOf()
      assertWithMessage(name).that(QueryVectors.unit(vector, DIM)).isNull()
      // contentEquals confronta i bit: anche un NaN e' uguale a se stesso.
      assertWithMessage("$name: intatto").that(vector.contentEquals(before)).isTrue()
    }
  }

  // --- Il motore ---------------------------------------------------------------------------------------------------------

  @Test
  fun conUnVettoreValidoIlMotoreDelleQueryNonSiChiama_eIRisultatiSonoQuelliDellaRicerca() = runTest {
    val f = fixture()
    val (engine, counting) = engineOf(f)
    val expected = engine.search(SearchRequest("cane"))
    assertThat(counting.calls).isGreaterThan(0)
    val before = counting.calls
    // Il vettore di "cane" fuori scala (x7,5): il motore lo normalizza; i punteggi standardizzati non cambiano.
    val scaled = vectorOf("cane", scale = 7.5f)
    val copy = scaled.copyOf()
    val results = engine.searchWithVector(SearchRequest("cane"), scaled)
    assertThat(counting.calls).isEqualTo(before)
    assertThat(scaled.contentEquals(copy)).isTrue()
    assertThat(ids(results.confident)).containsAtLeastElementsIn(DOGS.map { f.id(it) })
    assertThat(ids(results.confident)).containsExactlyElementsIn(ids(expected.confident))
    assertThat(results.freeText).isTrue()
    assertThat(results.usedMeaning).isTrue()
    assertThat(results.hitSources[f.id(DOGS.first())]?.byMeaning).isTrue()
    assertThat(results.hitSources[f.id(DOGS.first())]?.byWords).isFalse()
  }

  @Test
  fun ilVettoreDiChiChiamaDecideIlContenuto_nonIlTesto() = runTest {
    val f = fixture()
    val (engine, counting) = engineOf(f)
    // Testo "cane", vettore di "gatto": il contenuto lo decide il vettore (il ponte lo ha calcolato lui), il motore delle query tace.
    val results = engine.searchWithVector(SearchRequest("cane"), vectorOf("gatto", scale = 0.3f))
    assertThat(counting.calls).isEqualTo(0)
    val found = ids(results.confident)
    assertThat(found).containsAtLeastElementsIn(CATS.map { f.id(it) })
    assertThat(found).containsNoneIn(DOGS.map { f.id(it) })
  }

  @Test
  fun senzaModelloDelleQueryIlVettoreBastaPerIlContenuto() = runTest {
    val f = fixture()
    val (engine, counting) = engineOf(f, embedder = null)
    assertThat(engine.search(SearchRequest("cane")).notices).contains(SearchNotice.OnlyFiltersAndText)
    val results = engine.searchWithVector(SearchRequest("cane"), vectorOf("cane"))
    assertThat(results.notices).doesNotContain(SearchNotice.OnlyFiltersAndText)
    assertThat(ids(results.confident)).containsAtLeastElementsIn(DOGS.map { f.id(it) })
    assertThat(counting.calls).isEqualTo(1) // solo la ricerca senza vettore di prima
  }

  @Test
  fun unVettoreNonValidoRipiegaSullaRicercaDiSempre_senzaErrori() = runTest {
    val f = fixture()
    val (engine, counting) = engineOf(f)
    val request = SearchRequest("cane", order = ResultOrder.RELEVANT)
    val expected = engine.search(request)
    val dog = vectorOf("cane")
    val invalid = mapOf(
      "dimensione sbagliata" to dog.copyOf(DIM - 1),
      "NaN" to dog.copyOf().also { it[5] = Float.NaN },
      "infinito" to dog.copyOf().also { it[9] = Float.POSITIVE_INFINITY },
      "tutto zero" to FloatArray(DIM),
    )
    for ((name, vector) in invalid) {
      val calls = counting.calls
      val results = engine.searchWithVector(request, vector)
      assertWithMessage("$name: la ricerca di sempre chiede il vettore al motore delle query").that(counting.calls).isGreaterThan(calls)
      assertSameResults(results, expected)
    }
  }

  @Test
  fun senzaVettoreEInUnaQueryDiSoliFiltriESoloLaRicerca() = runTest {
    val f = fixture()
    val (engine, _) = engineOf(f)
    for (request in listOf(SearchRequest("cane"), SearchRequest("video"), SearchRequest("cane", showLikely = true, order = ResultOrder.RELEVANT))) {
      assertSameResults(engine.searchWithVector(request, null), engine.search(request))
    }
    // Solo filtri: un vettore non trasforma "video" in una ricerca per contenuto.
    val onlyFilter = engine.searchWithVector(SearchRequest("video"), vectorOf("cane"))
    assertSameResults(onlyFilter, engine.search(SearchRequest("video")))
    assertThat(onlyFilter.usedMeaning).isFalse()
    if (onlyFilter.confident.size > 0) {
      val firstId = onlyFilter.confident.snapshot.idAt(onlyFilter.confident.snapshotIndex(0))
      assertThat(onlyFilter.hitSources[firstId]?.byWords).isTrue()
      assertThat(onlyFilter.hitSources[firstId]?.byMeaning).isFalse()
    }
  }

  @Test
  fun diSerieUnMotoreCheNonLoSaUsareFaLaRicercaDiSempre() = runTest {
    val seen = ArrayList<SearchRequest>()
    // Un motore che implementa solo i metodi obbligatori: vale il corpo di serie dell'interfaccia.
    val plain = object : SearchEngine {
      override suspend fun search(request: SearchRequest): SearchResults {
        seen += request
        return NoSearchEngine.search(request)
      }

      override suspend fun similar(media: MediaId, order: ResultOrder): SearchResults = NoSearchEngine.similar(media, order)

      override suspend fun similarToAll(media: List<MediaId>, order: ResultOrder): SearchResults = NoSearchEngine.similarToAll(media, order)

      override val coverage: StateFlow<SearchCoverage> get() = NoSearchEngine.coverage

      override val readiness: StateFlow<SearchReadiness> get() = NoSearchEngine.readiness
    }
    val request = SearchRequest("cane")
    plain.searchWithVector(request, FloatArray(DIM) { 1f })
    assertThat(seen).containsExactly(request)
  }

  private companion object {
    const val COUNT = 300
    const val DIM = 768
    val DOGS = listOf(11, 23, 37, 41, 59, 83)
    val CATS = listOf(13, 29, 43, 61, 77, 97)
  }
}
