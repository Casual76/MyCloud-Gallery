package dev.pampa.mycloudgallery.core.search.index

import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.database.CellContent
import dev.pampa.mycloudgallery.core.database.CellContentPage
import dev.pampa.mycloudgallery.core.database.TextMatchCounts
import dev.pampa.mycloudgallery.core.database.VocabularyWord
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.MediaId
import java.util.concurrent.atomic.AtomicInteger

// Le PORTE dell'indice locale verso il catalogo (P1), legate da :app (P11) con una riga ciascuna sopra `MediaCatalog` e
// `MediaCatalog.aiIndex`. Il motore non apre il database da se': cosi' i test girano sulla JVM senza Robolectric e il confine resta
// quello del §1.1 (core-search vede core-database solo per i tipi).

/**
 * Il testo letto in `ai_text`, con l'FTS4 e il vocabolario (P1, `AiIndexCatalog`): [put] = `putText`, [remove] = `removeTexts`,
 * [replace] = `replaceTexts` per l'origine scelta dal registro, [matches] = `textMatches`, [wordCounts], [vocabularyPage]. Il vocabolario contiene **anche le parole dei nascosti**: il motore lo
 * usa solo per correggere i refusi, mai per proporre parole (D29).
 */
interface TextRowStore {
  suspend fun put(record: AiTextRecord): Boolean

  /**
   * Sostituisce atomicamente le righe con quelle scelte dal registro (anche con ricetta inferiore).
   * Riga, FTS e vocabolario cambiano insieme; una riga identica non si riscrive. Il catalogo assente e' un errore.
   */
  suspend fun replace(records: List<AiTextRecord>)

  suspend fun remove(keys: Collection<ContentKey>)

  suspend fun matches(terms: List<List<String>>): TextMatchCounts

  suspend fun wordCounts(words: Collection<String>): Map<String, Int>

  suspend fun vocabularyPage(after: String, limit: Int): List<VocabularyWord>

  /** Svuota il testo e il vocabolario (`AiIndexCatalog.clearTexts`): l'indice si ricostruisce da capo (revisione A, R1). */
  suspend fun clear() = Unit

  /**
   * Wave A4 (Audit P4 1.6): le parole del vocabolario che cominciano con [prefix] (`AiIndexCatalog.completeWords`, dalla piu' frequente), al piu' [limit].
   * Servono ai refusi: una parola ancora a meta' («spiagg») si trova cosi', senza costruire in memoria l'indice dei refusi su 50.000 parole. Di serie niente.
   */
  suspend fun completeWords(prefix: String, limit: Int): List<String> = emptyList()

  /**
   * Wave A4 (Audit P4 1.5): quante righe di testo letto ha il catalogo adesso (tutte le ricette), o null se non si sa. L'indice lo confronta con il suo
   * registro all'apertura: se coincidono (e il registro non e' cambiato dall'ultimo allineamento completo) non riscrive le decine di migliaia di righe.
   */
  suspend fun count(): Int? = null
}

/**
 * Le chiavi di contenuto delle celle (P1): [page] = `MediaCatalog.cellContentKeys(afterSeq, limit)` (**a pagine**: la lettura intera
 * supera i 300 ms; `afterSeq` e' il `rowid` di `media`), [cellsOf] = `cellContentKeysOf(ids)` per gli id di un `CatalogChange`.
 * Le celle non hanno mai nascosti ne' membri nascosti (P1, D29).
 */
interface CellKeySource {
  suspend fun page(afterSeq: Long, limit: Int): CellContentPage

  suspend fun cellsOf(ids: Collection<MediaId>): List<CellContent>
}

/**
 * Riavere cio' che l'indice ha perso (file rovinato, registro rotto): :app lo lega alla replica `ai` (che rifonde e riconsegna le voci
 * di quelle chiavi) e al calcolo (che rifa' cio' che era di questo dispositivo: `AiResults.saved` non lo dice piu' salvato).
 */
interface IndexRepair {
  suspend fun redeliver(keys: Collection<ContentKey>)

  suspend fun redeliverAll()

  companion object {
    val NONE: IndexRepair = object : IndexRepair {
      override suspend fun redeliver(keys: Collection<ContentKey>) = Unit

      override suspend fun redeliverAll() = Unit
    }
  }
}

/** I contatori dell'indice per la Diagnostica (solo numeri, D40): ricostruzioni (`SEARCH_INDEX_REBUILT`) e record rovinati. */
class SearchIndexCounters {
  val rebuilt: AtomicInteger = AtomicInteger()
  val corruptRecords: AtomicInteger = AtomicInteger()
  val compactions: AtomicInteger = AtomicInteger()

  /** Revisione A (R1, R3): voci d'altri scartate perche' la loro origine (dispositivo e share) avrebbe superato i tetti. */
  val overCap: AtomicInteger = AtomicInteger()

  /** R1: compattazioni fatte subito (record morti oltre i vivi), non dalla manutenzione notturna. */
  val earlyCompactions: AtomicInteger = AtomicInteger()

  /** R1: aperture fallite, con l'indice ricostruito da capo. */
  val resets: AtomicInteger = AtomicInteger()
}
