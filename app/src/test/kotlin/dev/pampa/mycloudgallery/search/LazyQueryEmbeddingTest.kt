package dev.pampa.mycloudgallery.search

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.ai.testing.FakeTextEmbedder
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.asSearchProbe
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * CE-9 (E-Q11): la prima ricerca a freddo **non aspetta** il motore delle query. Con il motore ancora da caricare (alcuni secondi sull'S25) la ricerca esce
 * subito con filtri e testo, il motore si carica in un lavoro a parte, e quando e' pronto `readiness` torna `Ready` (Cerca rifa' la ricerca e aggiunge il
 * contenuto). Prima ogni ricerca aspettava il caricamento prima ancora di applicare i filtri. Tempo virtuale.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LazyQueryEmbeddingTest {

  @Test
  fun aFreddoLaRicercaNonAspettaIlMotoreEQuestoSiCaricaInUnLavoroAParte() = runTest {
    val embedder = FakeTextEmbedder(coldStartMs = 5_000)
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })
    // Wave A4: a freddo non e' "pronto" (nessuno deve usarlo credendolo caldo).
    assertThat(lazy.readiness.value).isNotEqualTo(SearchReadiness.Ready)

    // Il motore e' freddo: risposta immediata (nessun vettore), e il tempo non e' passato.
    val before = testScheduler.currentTime
    assertThat(lazy.vectorIfLoaded("cane")).isNull()
    assertThat(testScheduler.currentTime).isEqualTo(before)
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.PreparingContent)

    // In un lavoro a parte il motore si carica e si scalda...
    runCurrent()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.PreparingContent)
    advanceTimeBy(5_001)
    runCurrent()
    assertThat(embedder.warmUps).isEqualTo(1)
    assertThat(lazy.loaded).isTrue()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.Ready)

    // ...e da quel momento le ricerche hanno il vettore.
    assertThat(lazy.vectorIfLoaded("cane")).isNotNull()
    assertThat(embedder.warmUps).isEqualTo(1)
  }

  @Test
  fun caricareDueVolteDiSeguitoNonRiapreIlMotore() = runTest {
    val embedder = FakeTextEmbedder(coldStartMs = 1_000)
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })

    lazy.preload()
    lazy.preload()
    lazy.vectorIfLoaded("a")
    advanceTimeBy(1_001)
    runCurrent()
    lazy.preload()
    runCurrent()

    assertThat(embedder.warmUps).isEqualTo(1)
  }

  @Test
  fun senzaIlModelloNienteMotoreESiDiceModelloAssente() = runTest {
    var built = 0
    val lazy = LazyQueryEmbedding(backgroundScope, { false }, { built++; FakeTextEmbedder() })

    assertThat(lazy.vectorIfLoaded("cane")).isNull()
    lazy.preload()
    runCurrent()

    assertThat(built).isEqualTo(0)
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.FiltersAndTextOnly(modelMissing = true))
  }

  @Test
  fun inattivoTreMinutiSiRilasciaEIlProssimoUsoLoRiapre() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder }, idle = 3.minutes)
    lazy.preload()
    runCurrent()
    assertThat(lazy.loaded).isTrue()

    advanceTimeBy(3.minutes.inWholeMilliseconds + 1)
    runCurrent()
    assertThat(lazy.loaded).isFalse()

    // Freddo di nuovo: una ricerca non aspetta, e il motore riparte.
    assertThat(lazy.vectorIfLoaded("cane")).isNull()
    runCurrent()
    assertThat(lazy.loaded).isTrue()
    assertThat(embedder.warmUps).isEqualTo(2)
  }

  /** Wave 2C: riscrivere o ritoccare la stessa domanda non rifa' il calcolo del motore (memoria delle ultime 16 domande). */
  @Test
  fun laStessaDomandaNonSiRicalcola_LaMemoriaTieneLeUltimeSedici() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })
    val first = lazy.vector("cane al mare")!!
    assertThat(embedder.embeds).isEqualTo(1)

    // La stessa domanda (una lettera tolta e rimessa, la ricerca rifatta da sola): nessun calcolo nuovo, lo stesso vettore.
    val again = lazy.vector("cane al mare")!!
    assertThat(embedder.embeds).isEqualTo(1)
    assertThat(again.toList()).isEqualTo(first.toList())
    // Chi lo usa ha una copia: toccarla non sporca la memoria.
    again[0] = 42f
    assertThat(lazy.vectorIfLoaded("cane al mare")!![0]).isEqualTo(first[0])
    assertThat(embedder.embeds).isEqualTo(1)

    // Sedici domande diverse: la piu' vecchia esce, la piu' usata resta.
    repeat(LazyQueryEmbedding.CACHE_SIZE - 1) { lazy.vector("domanda $it") }
    lazy.vector("cane al mare")
    lazy.vector("ultima")
    assertThat(lazy.cachedQueries).isEqualTo(LazyQueryEmbedding.CACHE_SIZE)
    val before = embedder.embeds
    lazy.vector("cane al mare")
    assertThat(embedder.embeds).isEqualTo(before)
    lazy.vector("domanda 0")
    assertThat(embedder.embeds).isEqualTo(before + 1)
  }

  /** Wave 2C: chiuso il motore (rilascio, memoria bassa, guasto) i vettori tenuti si buttano: il prossimo motore puo' essere un modello nuovo. */
  @Test
  fun rilasciatoIlMotoreLaMemoriaDelleDomandeSiSvuota() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })
    lazy.vector("tramonto")
    assertThat(lazy.cachedQueries).isEqualTo(1)
    lazy.release()
    assertThat(lazy.cachedQueries).isEqualTo(0)
    lazy.vector("tramonto")
    assertThat(embedder.embeds).isEqualTo(2)
  }

  @Test
  fun dopoLAzzeramentoNonSiCaricaPiuNiente() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })
    lazy.stop()

    lazy.preload()
    runCurrent()

    assertThat(lazy.vectorIfLoaded("cane")).isNull()
    assertThat(embedder.warmUps).isEqualTo(0)
  }

  /** Wave A4 (Audit P4 1.1): appena creato il motore non e' "pronto" e niente lo carica: ne' la creazione ne' il tempo che passa. */
  @Test
  fun aFreddoNonEProntoENessunoLoCarica() = runTest {
    var built = 0
    val embedder = FakeTextEmbedder(coldStartMs = 5_000)
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { built++; embedder })

    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.PreparingContent)
    advanceTimeBy(60_000)
    runCurrent()

    assertThat(built).isEqualTo(0)
    assertThat(lazy.loaded).isFalse()
    assertThat(embedder.warmUps).isEqualTo(0)
    assertThat(lazy.readiness.value).isNotEqualTo(SearchReadiness.Ready)
  }

  /** Wave A4 (Audit P4 1.2): le 22 prove degli esempi di Cerca non caricano mai il 270M: a motore freddo rispondono null e basta. */
  @Test
  fun unaProvaAMotoreFreddoNonLoCaricaENonCambiaLoStato() = runTest {
    var built = 0
    val embedder = FakeTextEmbedder(coldStartMs = 5_000)
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { built++; embedder })
    val before = lazy.readiness.value

    repeat(22) { i ->
      assertThat(asSearchProbe { lazy.vectorIfLoaded("prova $i") }).isNull()
      assertThat(asSearchProbe { lazy.vector("prova $i") }).isNull()
    }
    advanceTimeBy(10_000)
    runCurrent()

    assertThat(built).isEqualTo(0)
    assertThat(embedder.warmUps).isEqualTo(0)
    assertThat(embedder.embeds).isEqualTo(0)
    assertThat(lazy.loaded).isFalse()
    assertThat(lazy.readiness.value).isEqualTo(before)
  }

  /** Wave A4: a motore gia' caldo (Cerca aperta) una prova ha il suo vettore come una ricerca vera. */
  @Test
  fun unaProvaAMotoreCaldoHaIlVettore() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder })
    lazy.preload()
    runCurrent()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.Ready)

    assertThat(asSearchProbe { lazy.vectorIfLoaded("mare") }).isNotNull()
    assertThat(embedder.warmUps).isEqualTo(1)
  }

  /** Wave A4: dopo il rilascio per inattivita' una prova non lo ricarica; una ricerca vera si'. */
  @Test
  fun rilasciatoUnaProvaNonLoRicaricaUnaRicercaVeraSi() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder }, idle = 3.minutes)
    lazy.preload()
    runCurrent()
    advanceTimeBy(3.minutes.inWholeMilliseconds + 1)
    runCurrent()
    assertThat(lazy.loaded).isFalse()

    assertThat(asSearchProbe { lazy.vectorIfLoaded("cane") }).isNull()
    runCurrent()
    assertThat(lazy.loaded).isFalse()
    assertThat(embedder.warmUps).isEqualTo(1)

    assertThat(lazy.vectorIfLoaded("cane")).isNull()
    runCurrent()
    assertThat(lazy.loaded).isTrue()
    assertThat(embedder.warmUps).isEqualTo(2)
  }

  /**
   * WA-Fix-1 (P1): una ricerca vede il motore freddo, poi (mentre controlla il modello) il caricamento finisce e pubblica `Ready`. Prima la ricerca rimetteva
   * `PreparingContent` sopra il `Ready` e nessuno lo toglieva piu' (il motore era caldo: niente nuovo caricamento, niente nuovo `Ready`). Ora il `Ready`
   * resta e la ricerca usa subito il motore caldo.
   */
  @Test
  fun unaRicercaCheHaVistoIlMotoreFreddoNonRimetteStoPreparandoSopraUnReadyAppenaArrivato() = runTest {
    val embedder = FakeTextEmbedder(coldStartMs = 1_000)
    val gate = CompletableDeferred<Unit>()
    var checks = 0
    // Il primo controllo del modello e' quello del caricamento; il secondo (della ricerca) si ferma finche' il caricamento non e' finito.
    val lazy = LazyQueryEmbedding(backgroundScope, { if (++checks == 2) gate.await(); true }, { embedder })
    lazy.preload()
    runCurrent()
    assertThat(checks).isEqualTo(1)

    val search = async { lazy.vectorIfLoaded("cane") }
    runCurrent()
    assertThat(checks).isEqualTo(2)
    assertThat(search.isCompleted).isFalse()

    advanceTimeBy(1_001)
    runCurrent()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.Ready)

    gate.complete(Unit)
    runCurrent()
    assertThat(search.await()).isNotNull()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.Ready)
    assertThat(embedder.warmUps).isEqualTo(1)
  }

  /** Search P1: rilasciato il motore (inattivita' o memoria bassa), `readiness` non resta `Ready` su un motore freddo. */
  @Test
  fun rilasciatoIlMotoreReadinessTornaPreparingContent() = runTest {
    val embedder = FakeTextEmbedder()
    val lazy = LazyQueryEmbedding(backgroundScope, { true }, { embedder }, idle = 3.minutes)
    lazy.preload()
    runCurrent()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.Ready)

    lazy.release()
    assertThat(lazy.loaded).isFalse()
    assertThat(lazy.readiness.value).isEqualTo(SearchReadiness.PreparingContent)
  }
}
