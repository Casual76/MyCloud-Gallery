package dev.pampa.mycloudgallery.core.search.index

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.database.VocabularyWord
import dev.pampa.mycloudgallery.core.model.OcrEngineCode
import dev.pampa.mycloudgallery.core.model.OcrSource
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave A4 (Audit P4 1.6): i refusi senza costi a ogni tasto.
 *  - Una parola ancora a meta' («spiagg») si trova con il **prefisso** del vocabolario, senza costruire in memoria l'indice dei refusi (50.000 parole lette a
 *    pagine dal database): il vocabolario non si legge affatto.
 *  - L'indice dei refusi cresce per raddoppio (prima `old + id` copiava l'elenco di ogni impronta a ogni parola): le correzioni restano quelle di prima.
 */
class TextSearchPrefixTest {

  /** Le righe in memoria con il completamento per prefisso, e quante pagine del vocabolario si leggono. */
  private class PrefixRows(val inner: InMemoryTextRows = InMemoryTextRows()) : TextRowStore by inner {
    var vocabularyPages = 0

    override suspend fun vocabularyPage(after: String, limit: Int): List<VocabularyWord> {
      vocabularyPages++
      return inner.vocabularyPage(after, limit)
    }

    override suspend fun completeWords(prefix: String, limit: Int): List<String> =
      inner.rows.values.flatMap { it.text.split(' ') }.filter { it.startsWith(prefix) }.distinct().sorted().take(limit)
  }

  private fun record(i: Int, text: String) = AiTextRecord(key(i), 1, OcrEngineCode.entries.first(), OcrSource.entries.first(), text, 1, text.length, layout = null, createdAt = 0L)

  @Test
  fun unaParolaAMetaSiTrovaColPrefissoSenzaLeggereIlVocabolario() = runTest {
    val rows = PrefixRows()
    rows.replace(listOf(record(1, "spiaggia di sabbia"), record(2, "montagna innevata")))
    val search = TextSearch(rows)

    val hits = search.hits(listOf("spiagg"), emptyList())!!

    assertThat(hits.score(key(1))).isGreaterThan(0f)
    assertThat(hits.score(key(2))).isEqualTo(0f)
    // Nessuna "correzione" da dire: e' la parola che si sta scrivendo.
    assertThat(hits.corrected).isEmpty()
    assertThat(rows.vocabularyPages).isEqualTo(0)
  }

  @Test
  fun senzaPrefissoUtileSiProvanoIRefusiComePrima() = runTest {
    val rows = PrefixRows()
    rows.replace(listOf(record(1, "tramonto rosso"), record(2, "montagna innevata")))
    val search = TextSearch(rows)

    // «tramnto»: nessuna parola comincia cosi', il refuso (una lettera mancante) si corregge con l'indice dei refusi.
    val hits = search.hits(listOf("tramnto"), emptyList())!!

    assertThat(hits.corrected).contains("tramnto" to "tramonto")
    assertThat(hits.score(key(1))).isGreaterThan(0f)
    assertThat(rows.vocabularyPages).isAtLeast(1)
  }

  @Test
  fun lIndiceDeiRefusiCrescePerRaddoppioEDaLeStesseCorrezioni() {
    val typos = TypoIndex()
    // Molte parole con le stesse cancellazioni (stessa impronta): l'elenco di quell'impronta cresce oltre la capacita' iniziale.
    val words = (0 until 300).map { "parola" + ('a' + it % 26) + ('a' + it / 26) }
    words.forEach { typos.add(it) }
    typos.add(words.first(), count = 5)

    assertThat(typos.size).isEqualTo(words.toSet().size)
    assertThat(typos.knows("parolaaa")).isTrue()
    // Una lettera in meno: la correzione e' la parola piu' frequente fra quelle a distanza 1.
    assertThat(typos.corrections("parolaa")).isNotEmpty()
    assertThat(typos.corrections("paroaaa", limit = 1)).containsExactly("parolaaa")
  }
}
