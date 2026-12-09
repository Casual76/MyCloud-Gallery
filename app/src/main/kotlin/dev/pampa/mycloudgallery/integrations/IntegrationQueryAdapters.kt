package dev.pampa.mycloudgallery.integrations

import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchChip
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbumKey
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChip
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChipKind
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// Cantiere 7 (Wave 2D): le TRADUZIONI fra il motore di ricerca e gli album di `:app` e le porte del nucleo condiviso delle integrazioni
// (`IntegrationQuery`, in feature-integrations, che non vede core-search ne' core-albums). Solo forma dei dati: le decisioni (la vista di adesso, il filtro
// finale dei nascosti, il cancello) restano nel nucleo, che ricontrolla ogni id che arriva da qui. Nessun log: le parole cercate, i titoli degli album e i
// nomi delle persone nei chip sono dati dell'utente.

/**
 * La ricerca della Libreria per il selettore, il provider dei documenti e la sorgente media: `SearchEngine.search` con l'ordine "Pertinenti" e senza "Mostra
 * anche…" (i soli risultati sicuri). [engine] e' letto a ogni chiamata (il motore nasce dopo l'avvio, zero I/O all'avvio).
 */
class AppIntegrationSearch(private val engine: () -> SearchEngine?) : IntegrationSearch {

  override val available: Boolean get() = engine() != null

  override suspend fun search(text: String): IntegrationSearchResult {
    val search = engine() ?: return IntegrationSearchResult.Empty
    val results = search.search(SearchRequest(text = text, showLikely = false, order = ResultOrder.RELEVANT))
    val confident = results.confident
    val snapshot = confident.snapshot
    val ids = ArrayList<MediaId>(confident.size)
    for (v in 0 until confident.size) ids += snapshot.idAt(confident.snapshotIndex(v))
    val chips = results.chips.filter { it.label.isNotBlank() }.map { IntegrationChip(it.label, kindOf(it)) }
    return IntegrationSearchResult(ids, chips)
  }

  internal companion object {
    fun kindOf(chip: SearchChip): IntegrationChipKind = when (chip) {
      is SearchChip.DateRange, is SearchChip.DateSet -> IntegrationChipKind.DATE
      is SearchChip.Place -> IntegrationChipKind.PLACE
      is SearchChip.MediaType, is SearchChip.Source, is SearchChip.Flag, is SearchChip.Presence -> IntegrationChipKind.TYPE
      is SearchChip.Person -> IntegrationChipKind.PERSON
      is SearchChip.Word -> IntegrationChipKind.WORD
      else -> IntegrationChipKind.OTHER
    }
  }
}

/**
 * Gli album dell'account per le integrazioni: l'elenco (`Albums.all`, gia' senza i lasciati) e i membri di un album (`Albums.content`, il primo valore, con
 * una scadenza: un album che non risponde e' "nessun membro"). [source] e' letto a ogni chiamata (gli album nascono dopo l'avvio).
 */
class AppIntegrationAlbums(
  private val contentTimeoutMs: Long = CONTENT_TIMEOUT_MS,
  private val source: () -> Albums?,
) : IntegrationAlbums {

  override suspend fun albums(): List<IntegrationAlbum> =
    source()?.all?.value?.albums.orEmpty().map { IntegrationAlbum(IntegrationAlbumKey(it.id.value), it.title, it.count, it.cover.media) }

  override suspend fun members(key: IntegrationAlbumKey): List<MediaId>? {
    val live = source() ?: return null
    val id = runCatching { AlbumId(key.value) }.getOrNull() ?: return null
    val content = try {
      withTimeoutOrNull(contentTimeoutMs) { live.content(id).first() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    } ?: return null
    val items = content.items
    val snapshot = items.snapshot
    return (0 until items.size).map { snapshot.idAt(items.snapshotIndex(it)) }
  }

  companion object {
    /** Quanto si aspetta il contenuto di un album prima di dire "nessun membro". */
    const val CONTENT_TIMEOUT_MS: Long = 5_000L
  }
}
