package dev.pampa.mycloudgallery.feature.integrations.query

import dev.pampa.mycloudgallery.core.model.MediaId

// Cantiere 7 (Wave 2D, "Foto & Ricerca dentro le app terze"): le PORTE che il nucleo condiviso delle integrazioni ([IntegrationQuery]) legge e che
// `:app` lega. Stanno qui perche' `feature-integrations` non vede `core-search` ne' `core-albums` (§1.1, `Phase5BArchitectureTest`): la ricerca e gli
// album arrivano tradotti, con soli id di media ed etichette. Finche' nessuno le installa valgono i null-object ([NoIntegrationSearch],
// [NoIntegrationAlbums]), che non trovano niente: si fallisce chiusi.
//
// **Mai un nascosto** (E-H1, D22, D29): chi le implementa parte dalla vista della Libreria (che i nascosti non li ha); il nucleo, comunque, ricontrolla
// ogni id contro la vista di adesso **e** contro il filtro finale dei nascosti (`HiddenMask`, che fallisce chiuso). Una porta che "sbaglia" non fa uscire
// niente. Le etichette (titoli degli album, chip interpretati che possono contenere il nome di una persona) sono dati dell'utente: **mai nei log**, mai
// nei `toString`.

/** Il genere di un chip interpretato della ricerca (come l'ha capito il motore): serve all'icona e all'ordine, mai al significato. */
enum class IntegrationChipKind {
  DATE,
  PLACE,
  TYPE,
  PERSON,
  WORD,
  OTHER,
}

/** Un chip interpretato della ricerca ("marzo 2024", "Roma", "Video", il nome di una persona). [label] e' un dato dell'utente. */
class IntegrationChip(val label: String, val kind: IntegrationChipKind) {
  override fun equals(other: Any?): Boolean = other is IntegrationChip && other.label == label && other.kind == kind

  override fun hashCode(): Int = label.hashCode() * 31 + kind.hashCode()

  /** Mai l'etichetta (puo' essere il nome di una persona, D37). */
  override fun toString(): String = "IntegrationChip($kind)"
}

/** Il risultato di una ricerca come lo vede il nucleo: gli id nell'ordine del motore (piu' pertinenti prima) e i chip interpretati. */
class IntegrationSearchResult(val ids: List<MediaId>, val chips: List<IntegrationChip>) {
  override fun toString(): String = "IntegrationSearchResult(${ids.size} media, ${chips.size} chip)"

  companion object {
    val Empty: IntegrationSearchResult = IntegrationSearchResult(emptyList(), emptyList())
  }
}

/**
 * La ricerca della Libreria per le altre app (`:app` la lega a `SearchEngine.search` con l'ordine "Pertinenti" e senza "Mostra anche…"). Non lancia
 * per un indice incompleto: risponde con cio' che ha. [available] falso = nessun motore (l'app non e' pronta): la barra di ricerca non si offre.
 */
interface IntegrationSearch {
  val available: Boolean

  suspend fun search(text: String): IntegrationSearchResult
}

/** Nessun motore: niente si trova. */
object NoIntegrationSearch : IntegrationSearch {
  override val available: Boolean = false

  override suspend fun search(text: String): IntegrationSearchResult = IntegrationSearchResult.Empty
}

/** La chiave di un album, opaca per le integrazioni (l'id dell'album: mai in un id di documento, mai nei log). */
@JvmInline
value class IntegrationAlbumKey(val value: String) {
  override fun toString(): String = "IntegrationAlbumKey"
}

/** Un album come lo vedono le integrazioni: titolo (dato dell'utente), conteggio e copertina (gia' senza nascosti per chi la implementa). */
class IntegrationAlbum(val key: IntegrationAlbumKey, val title: String, val count: Int, val cover: MediaId?) {
  override fun toString(): String = "IntegrationAlbum($count)"
}

/** Gli album dell'account (`:app` li lega a `Albums.all` e `Albums.content`). Mai un nascosto fra i membri restituiti (il nucleo ricontrolla). */
interface IntegrationAlbums {
  suspend fun albums(): List<IntegrationAlbum>

  /** I membri di [key] nell'ordine dell'album, o null se l'album non c'e' (piu'). */
  suspend fun members(key: IntegrationAlbumKey): List<MediaId>?
}

/** Nessun album. */
object NoIntegrationAlbums : IntegrationAlbums {
  override suspend fun albums(): List<IntegrationAlbum> = emptyList()

  override suspend fun members(key: IntegrationAlbumKey): List<MediaId>? = null
}
