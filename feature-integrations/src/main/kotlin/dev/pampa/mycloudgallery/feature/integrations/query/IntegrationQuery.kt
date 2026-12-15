package dev.pampa.mycloudgallery.feature.integrations.query

import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounter
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.withContext

// Cantiere 7 (Wave 2D): il NUCLEO UNICO delle integrazioni. Il selettore (`PickerActivity`), il provider dei documenti (`MediaDocumentsProvider`, SAF) e la
// sorgente media dell'ecosistema Pampa (`AppFluidMediaSource`) rispondevano ognuno con la sua copia delle stesse domande (che cosa c'e' in "Preferiti", in un
// album, in un mese; una pagina senza nascosti; una ricerca). Adesso le fanno tutti qui, con le stesse regole:
//
//  - **la vista di adesso e' l'unico elenco** (E-H1): ogni id (anche quelli che restituiscono le porte degli album e della ricerca) passa dalla vista della
//    Libreria, che non ha i nascosti ne' cio' che il telefono non concede (IN-9);
//  - **il filtro finale dei nascosti fallisce chiuso** (I4 della revisione di sicurezza della Fase 10): la vista si aggiorna dopo la calma, quindi un media
//    nascosto un attimo fa si chiede anche a [HiddenMask]; un errore di lettura vale "tutti nascosti";
//  - **il cancello d'ingresso** ([gate], E-X7): con l'app bloccata, non pronta o fermata nessun elenco, nessuna pagina, nessuna ricerca (vuoto). Chi sta
//    sopra (il provider, il selettore) ha il suo cancello: questo e' il secondo, per costruzione;
//  - **niente in memoria in proporzione alla Libreria oltre agli indici** (un `IntArray`), e il filtro dei nascosti a lotti ([MASK_BATCH]): una Libreria da
//    centomila elementi si sfoglia a pagine senza OOM. Le funzioni sospese non bloccano mai il thread principale (le letture del catalogo sono delle porte).
//
// Nessun log: i contatori sono quelli di sempre (`HIDDEN_STOPPED`), solo numeri.

/** Le schede rapide comuni al selettore e alle cartelle del provider: Recenti · Album · Preferiti · Video · Solo sul NAS. */
enum class IntegrationCategory {
  RECENT,
  ALBUMS,
  FAVORITES,
  VIDEOS,
  NAS_ONLY,
}

/** Che cosa si sfoglia: tutta la vista, un sottoinsieme per flag o tipo, un album. */
sealed interface QueryScope {
  data object All : QueryScope

  data object Favorites : QueryScope

  data object Videos : QueryScope

  data object NasOnly : QueryScope

  data object Screenshots : QueryScope

  data class Album(val key: IntegrationAlbumKey) : QueryScope {
    override fun toString(): String = "Album"
  }

  companion object {
    /** L'ambito di una scheda (gli album sono una scelta in piu': la scheda da sola e' l'elenco degli album). */
    fun of(category: IntegrationCategory): QueryScope = when (category) {
      IntegrationCategory.RECENT, IntegrationCategory.ALBUMS -> All
      IntegrationCategory.FAVORITES -> Favorites
      IntegrationCategory.VIDEOS -> Videos
      IntegrationCategory.NAS_ONLY -> NasOnly
    }
  }
}

/** Una fetta di date dell'ora del posto dello scatto (`localDayAt`): [year] 0 = ogni anno, [month] 0 = ogni mese. [UNDATED_YEAR] = senza data. */
data class DateSlice(val year: Int = ANY, val month: Int = ANY) {
  fun accepts(localDay: Int): Boolean {
    val y = yearOf(localDay)
    if (year != ANY && y != year) return false
    if (month != ANY && monthOf(localDay) != month) return false
    return true
  }

  companion object {
    const val ANY: Int = 0

    /** Gli scatti senza una data valida stanno in un anno a parte, l'ultimo. */
    const val UNDATED_YEAR: Int = -1

    val All: DateSlice = DateSlice()

    /** L'anno di un giorno `aaaammgg`, o [UNDATED_YEAR] se non e' una data plausibile. */
    fun yearOf(localDay: Int): Int {
      val y = localDay / 10_000
      val m = (localDay / 100) % 100
      return if (y in 1800..9999 && m in 1..12) y else UNDATED_YEAR
    }

    /** Il mese (1..12) di un giorno `aaaammgg`, 0 se non e' una data plausibile. */
    fun monthOf(localDay: Int): Int = if (yearOf(localDay) == UNDATED_YEAR) 0 else (localDay / 100) % 100
  }
}

/** Che cosa la richiesta ammette: foto, video, e (con `EXTRA_LOCAL_ONLY`) solo cio' che sta sul telefono. */
data class QueryFilter(val images: Boolean = true, val videos: Boolean = true, val localOnly: Boolean = false) {
  fun accepts(snapshot: TimelineSnapshot, index: Int): Boolean {
    val video = snapshot.kindAt(index).isVideo
    if (video && !videos || !video && !images) return false
    if (localOnly && !snapshot.hasFlag(index, CellFlags.ON_PHONE)) return false
    return true
  }

  companion object {
    val Everything: QueryFilter = QueryFilter()
  }
}

/**
 * Una scelta di elementi della vista: le posizioni nell'indice ([indices], nell'ordine in cui si mostrano) di [view]. Le posizioni valgono solo per lo
 * `snapshot` di quella vista: chi la usa non la mescola con un'altra.
 */
class QuerySelection(val view: TimelineView, val indices: IntArray) {
  val snapshot: TimelineSnapshot get() = view.snapshot
  val size: Int get() = indices.size

  fun idAt(position: Int): MediaId = view.snapshot.idAt(indices[position])

  override fun toString(): String = "QuerySelection(${indices.size})"

  companion object {
    fun empty(view: TimelineView): QuerySelection = QuerySelection(view, IntArray(0))
  }
}

/** Una pagina: le posizioni visibili, il cursore della successiva (null = finita) e il totale quando e' esatto senza contare tutto. */
class QueryPage(val indices: IntArray, val next: Int?, val total: Int?) {
  override fun toString(): String = "QueryPage(${indices.size}, next=${next != null})"
}

/** Un anno o un mese con quanti elementi ha (per le cartelle "Per anno › mese"). */
data class DateBucket(val year: Int, val month: Int, val count: Int)

/** L'esito di una ricerca, gia' ristretto alla vista e all'ambito: le posizioni nell'ordine del motore e i chip interpretati. */
class QuerySearch(val selection: QuerySelection, val chips: List<IntegrationChip>, val available: Boolean) {
  override fun toString(): String = "QuerySearch(${selection.size}, ${chips.size} chip)"
}

class IntegrationQuery(
  private val library: IntegrationLibrary,
  private val hiddenMask: HiddenMask,
  private val albums: IntegrationAlbums = NoIntegrationAlbums,
  private val search: IntegrationSearch = NoIntegrationSearch,
  /**
   * Wave A4: dove girano [select] e [visible] (un giro su tutta la vista e il filtro finale a lotti): `Dispatchers.Default` nel selettore vero, mai il thread
   * principale. Vuoto (di serie: provider, sorgente media, test): il dispatcher di chi chiama.
   */
  private val compute: CoroutineContext = EmptyCoroutineContext,
  /**
   * Il cancello d'ingresso di adesso. Di serie aperto: il provider e il selettore hanno gia' il loro e lo passano quando vogliono il secondo controllo
   * (`:app` lega sempre quello vero, `AppEntryGate`).
   */
  private val gate: () -> EntryDecision = { EntryDecision.ALLOWED },
) {

  /** La vista della Libreria di adesso. */
  val view: TimelineView get() = library.items.view.value

  /** Il cancello e' aperto adesso (pronta e sbloccata). */
  fun isOpen(): Boolean = gate() == EntryDecision.ALLOWED

  /** C'e' una ricerca da offrire. */
  val searchAvailable: Boolean get() = search.available

  // --- Ambiti -----------------------------------------------------------------------------------------------------------

  /**
   * Le posizioni di [scope] nella vista [view], ristrette a [slice] e a [filter], nell'ordine della timeline (album: nell'ordine dell'album). Senza il
   * filtro finale dei nascosti (lo applica [visible] o [page], a lotti). Vuota con il cancello chiuso.
   */
  suspend fun select(
    scope: QueryScope,
    view: TimelineView = this.view,
    slice: DateSlice = DateSlice.All,
    filter: QueryFilter = QueryFilter.Everything,
  ): QuerySelection = withContext(compute) { selectNow(scope, view, slice, filter) }

  private suspend fun selectNow(scope: QueryScope, view: TimelineView, slice: DateSlice, filter: QueryFilter): QuerySelection {
    if (!isOpen()) return QuerySelection.empty(view)
    val snapshot = view.snapshot
    if (scope is QueryScope.Album) {
      val members = try {
        albums.members(scope.key)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      } ?: return QuerySelection.empty(view)
      val out = IntArray(members.size)
      var n = 0
      val seen = HashSet<Int>(members.size * 2)
      for (id in members) {
        val v = view.viewIndexOf(id)
        if (v < 0) continue
        val i = view.snapshotIndex(v)
        if (!seen.add(i)) continue
        if (!slice.accepts(snapshot.localDayAt(i)) || !filter.accepts(snapshot, i)) continue
        out[n++] = i
      }
      return QuerySelection(view, out.copyOf(n))
    }
    val out = IntArray(view.size)
    var n = 0
    for (v in 0 until view.size) {
      val i = view.snapshotIndex(v)
      if (!inScope(scope, snapshot, i)) continue
      if (slice != DateSlice.All && !slice.accepts(snapshot.localDayAt(i))) continue
      if (!filter.accepts(snapshot, i)) continue
      out[n++] = i
    }
    return QuerySelection(view, out.copyOf(n))
  }

  /** Le posizioni della scheda [category] (per "Album" tutta la vista: l'album si sceglie a parte). */
  suspend fun select(category: IntegrationCategory, view: TimelineView = this.view, filter: QueryFilter = QueryFilter.Everything): QuerySelection =
    select(QueryScope.of(category), view, DateSlice.All, filter)

  // --- Date -------------------------------------------------------------------------------------------------------------

  /** Gli anni di [selection] dal piu' recente (gli scatti senza data per ultimi), con quanti elementi ciascuno. */
  fun years(selection: QuerySelection): List<DateBucket> {
    val counts = HashMap<Int, Int>()
    val snapshot = selection.snapshot
    for (i in selection.indices) {
      val y = DateSlice.yearOf(snapshot.localDayAt(i))
      counts[y] = (counts[y] ?: 0) + 1
    }
    return counts.entries.sortedWith(compareBy<Map.Entry<Int, Int>> { it.key == DateSlice.UNDATED_YEAR }.thenByDescending { it.key })
      .map { DateBucket(it.key, DateSlice.ANY, it.value) }
  }

  /** I mesi di [year] in [selection], dal piu' recente, con quanti elementi ciascuno. */
  fun months(selection: QuerySelection, year: Int): List<DateBucket> {
    val counts = IntArray(13)
    val snapshot = selection.snapshot
    for (i in selection.indices) {
      val day = snapshot.localDayAt(i)
      if (DateSlice.yearOf(day) != year) continue
      counts[DateSlice.monthOf(day)]++
    }
    return (12 downTo 0).filter { counts[it] > 0 }.map { DateBucket(year, it, counts[it]) }
  }

  /** [selection] ristretta a [slice] (stesso ordine). */
  fun restrict(selection: QuerySelection, slice: DateSlice): QuerySelection {
    if (slice == DateSlice.All) return selection
    val snapshot = selection.snapshot
    val out = IntArray(selection.size)
    var n = 0
    for (i in selection.indices) if (slice.accepts(snapshot.localDayAt(i))) out[n++] = i
    return QuerySelection(selection.view, out.copyOf(n))
  }

  // --- Nascosti (il filtro finale) --------------------------------------------------------------------------------------

  /** Quali di [ids] sono nascosti **adesso**. Un errore di lettura vale "tutti nascosti" (si fallisce chiusi). */
  suspend fun hiddenAmong(ids: Collection<MediaId>): Set<MediaId> {
    if (ids.isEmpty()) return emptySet()
    return try {
      hiddenMask.hiddenAmong(ids)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      ids.toSet()
    }
  }

  /** Vero se [id] e' nella vista di adesso **e** il filtro finale non lo dice nascosto (fallisce chiuso). Non guarda il cancello. */
  suspend fun isVisibleNow(id: MediaId): Boolean = view.viewIndexOf(id) >= 0 && hiddenAmong(listOf(id)).isEmpty()

  /** Gli id di [ids] nella vista di adesso e non nascosti, nell'ordine dato, senza doppioni. Non guarda il cancello (serve anche ai consegnati). */
  suspend fun visibleIds(ids: Collection<MediaId>): List<MediaId> {
    val current = view
    val inView = ids.distinct().filter { current.viewIndexOf(it) >= 0 }
    val dropped = ids.distinct().size - inView.size
    val hidden = hiddenAmong(inView)
    val stopped = dropped + hidden.size
    if (stopped > 0) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, stopped.toLong())
    return inView.filter { it !in hidden }
  }

  /** Tutta [selection] senza i nascosti di adesso, a lotti di [MASK_BATCH] (stesso ordine). Vuota con il cancello chiuso. */
  suspend fun visible(selection: QuerySelection): QuerySelection = withContext(compute) { visibleNow(selection) }

  private suspend fun visibleNow(selection: QuerySelection): QuerySelection {
    if (!isOpen()) return QuerySelection.empty(selection.view)
    val snapshot = selection.snapshot
    val out = IntArray(selection.size)
    var n = 0
    var at = 0
    while (at < selection.size) {
      val end = minOf(at + MASK_BATCH, selection.size)
      val batch = ArrayList<MediaId>(end - at)
      for (p in at until end) batch += snapshot.idAt(selection.indices[p])
      val hidden = hiddenAmong(batch)
      if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
      for (p in at until end) {
        val i = selection.indices[p]
        if (snapshot.idAt(i) !in hidden) out[n++] = i
      }
      at = end
    }
    return QuerySelection(selection.view, out.copyOf(n))
  }

  /**
   * Una pagina di [selection] da [offset] (posizione nella scelta) con al piu' [limit] elementi visibili: il filtro finale si chiede solo per i lotti
   * che servono (mai per tutta la Libreria), e si raccoglie un elemento in piu' per sapere con certezza se c'e' una pagina dopo. [QueryPage.next] e' la
   * posizione nella scelta da cui ripartire; [QueryPage.total] e' esatto quando la scelta sta in una pagina sola.
   */
  suspend fun page(selection: QuerySelection, offset: Int, limit: Int): QueryPage {
    if (!isOpen() || limit <= 0 || offset < 0 || offset >= selection.size) return QueryPage(IntArray(0), null, if (offset == 0) 0 else null)
    val snapshot = selection.snapshot
    val collected = IntArray(limit)
    var n = 0
    var next: Int? = null
    var scan = offset
    val batchSize = maxOf(limit + 16, MIN_PAGE_BATCH)
    while (scan < selection.size && next == null) {
      val end = minOf(scan + batchSize, selection.size)
      val batch = ArrayList<MediaId>(end - scan)
      for (p in scan until end) batch += snapshot.idAt(selection.indices[p])
      val hidden = hiddenAmong(batch)
      if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
      for (p in scan until end) {
        val i = selection.indices[p]
        if (snapshot.idAt(i) in hidden) continue
        if (n < limit) {
          collected[n++] = i
        } else {
          next = p
          break
        }
      }
      scan = end
    }
    val total = if (offset == 0 && next == null) n else null
    return QueryPage(collected.copyOf(n), next, total)
  }

  // --- Album ------------------------------------------------------------------------------------------------------------

  /**
   * Gli album che hanno almeno un elemento visibile adesso, ognuno con la sua copertina **solo se** e' visibile (nella vista e non nascosta: altrimenti
   * nessuna copertina). Vuoto con il cancello chiuso o senza la porta degli album.
   */
  suspend fun albums(): List<IntegrationAlbum> {
    if (!isOpen()) return emptyList()
    val all = try {
      albums.albums()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptyList()
    }
    if (all.isEmpty()) return emptyList()
    val current = view
    val covers = all.mapNotNull { it.cover }.filter { current.viewIndexOf(it) >= 0 }.distinct()
    val hiddenCovers = hiddenAmong(covers)
    if (hiddenCovers.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hiddenCovers.size.toLong())
    return all.filter { it.count > 0 }.map { album ->
      val cover = album.cover?.takeIf { current.viewIndexOf(it) >= 0 && it !in hiddenCovers }
      if (cover == album.cover) album else IntegrationAlbum(album.key, album.title, album.count, cover)
    }
  }

  // --- Ricerca ----------------------------------------------------------------------------------------------------------

  /**
   * Cerca [text] e restringe il risultato alla vista di adesso, a [scope] (un album, i preferiti...), a [filter] e senza i nascosti di adesso (tutti: il
   * risultato di una ricerca e' piccolo). L'ordine e' quello del motore. Testo vuoto, cancello chiuso o nessun motore: niente. Un errore del motore e'
   * "nessun risultato", mai un'eccezione per chi chiama.
   */
  suspend fun search(
    text: String,
    scope: QueryScope = QueryScope.All,
    filter: QueryFilter = QueryFilter.Everything,
    view: TimelineView = this.view,
  ): QuerySearch {
    val query = text.trim().take(MAX_QUERY_CHARS)
    if (query.isEmpty() || !isOpen() || !search.available) return QuerySearch(QuerySelection.empty(view), emptyList(), search.available)
    val result = try {
      search.search(query)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      IntegrationSearchResult.Empty
    }
    // Dentro l'ambito: per un album, i suoi membri (una sola lettura).
    val allowed: Set<Int>? = if (scope is QueryScope.Album) select(scope, view, DateSlice.All, filter).indices.toHashSet() else null
    val snapshot = view.snapshot
    val out = IntArray(result.ids.size)
    var n = 0
    val seen = HashSet<Int>(result.ids.size * 2)
    var outside = 0
    for (id in result.ids) {
      val v = view.viewIndexOf(id)
      if (v < 0) {
        outside++
        continue
      }
      val i = view.snapshotIndex(v)
      if (!seen.add(i)) continue
      if (allowed != null && i !in allowed) continue
      if (allowed == null && !inScope(scope, snapshot, i)) continue
      if (!filter.accepts(snapshot, i)) continue
      out[n++] = i
    }
    if (outside > 0) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, outside.toLong())
    val selection = visible(QuerySelection(view, out.copyOf(n)))
    // Il cancello puo' essersi chiuso durante l'attesa del motore: niente esce.
    if (!isOpen()) return QuerySearch(QuerySelection.empty(view), emptyList(), true)
    return QuerySearch(selection, result.chips, true)
  }

  // --- Dentro -----------------------------------------------------------------------------------------------------------

  private fun inScope(scope: QueryScope, snapshot: TimelineSnapshot, i: Int): Boolean = when (scope) {
    QueryScope.All -> true
    QueryScope.Favorites -> snapshot.hasFlag(i, CellFlags.FAVORITE)
    QueryScope.Videos -> snapshot.kindAt(i) == MediaKind.VIDEO
    QueryScope.NasOnly -> isNasOnly(snapshot, i)
    QueryScope.Screenshots -> snapshot.sourceAt(i) == MediaSource.SCREENSHOT
    is QueryScope.Album -> false
  }

  companion object {
    /** Quanti id per volta chiede il filtro finale dei nascosti (una lettura del catalogo per lotto). */
    const val MASK_BATCH: Int = 512

    /** Il lotto minimo di una pagina (un elemento in piu' del richiesto, piu' un margine per i nascosti dell'ultimo momento). */
    const val MIN_PAGE_BATCH: Int = 64

    /** La query piu' lunga che si passa al motore (come `QueryParser.MAX_QUERY_CHARS` di core-search). */
    const val MAX_QUERY_CHARS: Int = 200

    /** Solo sul NAS: sul NAS e non sul telefono. */
    fun isNasOnly(snapshot: TimelineSnapshot, i: Int): Boolean = !snapshot.hasFlag(i, CellFlags.ON_PHONE) && snapshot.hasFlag(i, CellFlags.ON_NAS)
  }
}
