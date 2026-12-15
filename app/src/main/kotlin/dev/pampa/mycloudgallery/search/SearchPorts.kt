package dev.pampa.mycloudgallery.search

import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.database.CellContent
import dev.pampa.mycloudgallery.core.database.CellContentPage
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.database.SearchHistoryRecord
import dev.pampa.mycloudgallery.core.database.TextMatchCounts
import dev.pampa.mycloudgallery.core.database.VocabularyWord
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.EmbeddingSpace
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.PersonId
import dev.pampa.mycloudgallery.core.places.contract.PlaceId
import dev.pampa.mycloudgallery.core.places.contract.ReverseGeocoder
import dev.pampa.mycloudgallery.core.search.contract.PlaceLookup
import dev.pampa.mycloudgallery.core.search.contract.PlaceName
import dev.pampa.mycloudgallery.core.search.contract.SearchData
import dev.pampa.mycloudgallery.core.search.history.HistoryStore
import dev.pampa.mycloudgallery.core.search.index.CellKeySource
import dev.pampa.mycloudgallery.core.search.index.IndexRepair
import dev.pampa.mycloudgallery.core.search.index.TextRowStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.io.IOException

// Le PORTE del motore di ricerca (P6, `core-search/.../index/IndexPorts.kt`, `history/`) sopra il catalogo (P1: `MediaCatalog` e
// `MediaCatalog.aiIndex`), una riga ciascuna (Fase 6, P11). Il catalogo nasce con la famiglia pronta (`GalleryGraph.core`): finche' non
// c'e' le porte rispondono "niente" (nessuna parola, nessuna cella, nessuna cronologia) invece di aspettare.

/** Il testo letto in `ai_text` con l'FTS4 e il vocabolario (P1, `AiIndexCatalog`). */
class CatalogTextRowStore(private val catalog: suspend () -> MediaCatalog?) : TextRowStore {
  override suspend fun put(record: AiTextRecord): Boolean = catalog()?.aiIndex?.putText(record) ?: false

  override suspend fun replace(records: List<AiTextRecord>) {
    val index = catalog()?.aiIndex ?: throw IOException("Catalogo del testo non disponibile.")
    index.replaceTexts(records)
  }

  override suspend fun remove(keys: Collection<ContentKey>) {
    val index = catalog()?.aiIndex ?: throw IOException("Catalogo del testo non disponibile.")
    index.removeTexts(keys)
  }

  override suspend fun matches(terms: List<List<String>>): TextMatchCounts =
    catalog()?.aiIndex?.textMatches(terms) ?: TextMatchCounts(terms.size, emptyMap())

  override suspend fun wordCounts(words: Collection<String>): Map<String, Int> = catalog()?.aiIndex?.wordCounts(words).orEmpty()

  override suspend fun vocabularyPage(after: String, limit: Int): List<VocabularyWord> =
    catalog()?.aiIndex?.vocabularyPage(after, limit).orEmpty()

  /** Revisione A (R1) + B6: l'indice locale si ricostruisce da capo (testo e vocabolario via). Senza catalogo fallisce chiuso (mai togliere `reset-pending`). */
  override suspend fun clear() {
    val index = catalog()?.aiIndex ?: throw IOException("Catalogo del testo non disponibile.")
    index.clearTexts()
  }

  /** Wave A4: le parole del vocabolario che cominciano con [prefix] (l'FTS4 non si interroga: il vocabolario ha l'indice per prefisso). */
  override suspend fun completeWords(prefix: String, limit: Int): List<String> =
    catalog()?.aiIndex?.completeWords(prefix, limit)?.map { it.word }.orEmpty()

  /** Wave A4: quante righe di testo letto (tutte le ricette); null senza catalogo (l'indice allora riallinea tutto, per prudenza). */
  override suspend fun count(): Int? = catalog()?.aiIndex?.countTexts(minRecipe = 0)
}

/** Le chiavi di contenuto delle celle, a pagine (P1: `cellContentKeys`, `cellContentKeysOf`). */
class CatalogCellKeySource(private val catalog: suspend () -> MediaCatalog?) : CellKeySource {
  override suspend fun page(afterSeq: Long, limit: Int): CellContentPage =
    catalog()?.cellContentKeys(afterSeq, limit) ?: CellContentPage(emptyList(), null)

  override suspend fun cellsOf(ids: Collection<MediaId>): List<CellContent> = catalog()?.cellContentKeysOf(ids).orEmpty()
}

/**
 * La cronologia locale (D32): `search_history` del catalogo. Mai sincronizzata; l'azzeramento la toglie con il database.
 *
 * [ready] dice quando il catalogo c'e' (la ricerca si e' aperta con la famiglia pronta): l'elenco delle ricerche recenti aspetta quel momento invece di
 * finire subito con un elenco vuoto se il catalogo non c'era alla nascita del processo (CE-10: dopo l'onboarding la cronologia restava vuota fino al riavvio).
 */
class CatalogHistoryStore(
  private val catalog: suspend () -> MediaCatalog?,
  private val ready: suspend () -> Unit = {},
) : HistoryStore {
  override suspend fun record(text: String, chipLabels: List<String>, persons: List<PersonId>) {
    catalog()?.aiIndex?.recordSearch(text, chipLabels, persons)
  }

  override suspend fun delete(id: Long) {
    catalog()?.aiIndex?.deleteSearch(id)
  }

  override suspend fun clear() {
    catalog()?.aiIndex?.clearSearchHistory()
  }

  override fun changes(limit: Int): Flow<List<SearchHistoryRecord>> = flow {
    emit(emptyList())
    ready()
    val index = catalog()?.aiIndex
    if (index != null) emitAll(index.searchHistoryChanges(limit))
  }
}

/**
 * Cio' che il motore legge della Libreria (contratto `SearchData` di P0): l'istantanea della timeline (senza nascosti ne' membri di
 * gruppo) e i nascosti **adesso** (il filtro finale, D29). Vettori e testo li legge `IndexSearchData` dall'indice locale.
 */
class CatalogSearchData(
  override val snapshot: StateFlow<TimelineSnapshot?>,
  private val database: GalleryDatabase,
  private val catalog: suspend () -> MediaCatalog?,
) : SearchData {
  override suspend fun vectors(ids: Collection<MediaId>, space: EmbeddingSpace): Map<MediaId, List<FloatArray>> = emptyMap()

  override suspend fun texts(ids: Collection<MediaId>): Map<MediaId, String> = emptyMap()

  /**
   * Un media e' nascosto se lo e' lui o il media in cui e' stato unito; senza catalogo, per prudenza, tutti (fail closed). Revisione A
   * (CE-6): due letture per blocco di id ([MediaCatalog.hiddenAmong]), non tre per ogni risultato.
   */
  override suspend fun hidden(ids: Collection<MediaId>): Set<MediaId> {
    val cat = catalog() ?: return ids.toSet()
    if (ids.isEmpty()) return emptySet()
    return cat.hiddenAmong(ids)
  }
}

/**
 * I nomi dei luoghi per id GeoNames (core-places): solo per il dizionario dei luoghi visibili della Libreria. Wave 2C: la generazione e' la versione del
 * dataset del geocoder (`LazyPlaces` vale 0 finche' il dataset non si apre, poi la sua edizione): appena il dataset si apre o si aggiorna il dizionario
 * della ricerca si rifa' da solo e i luoghi diventano cercabili senza riavviare l'app.
 */
class GeocoderPlaceLookup(private val geocoder: ReverseGeocoder) : PlaceLookup {
  override fun place(id: Int): PlaceName? =
    geocoder.place(PlaceId(id))?.let { PlaceName(it.name, it.admin1, it.countryName) }

  override val generation: Int get() = geocoder.dataset
}

/**
 * Chi ripara l'indice (P6): la replica `ai` (rifonde e riconsegna le voci di quelle chiavi) e, per il calcolo, niente (rifa' da solo:
 * `AiResults.saved` non dice piu' salvato). Lo lega `AiGraph` quando la replica c'e'; prima, nessuno.
 */
class DelegatingIndexRepair : IndexRepair {
  @Volatile var target: IndexRepair = IndexRepair.NONE

  override suspend fun redeliver(keys: Collection<ContentKey>) = target.redeliver(keys)

  override suspend fun redeliverAll() = target.redeliverAll()
}
