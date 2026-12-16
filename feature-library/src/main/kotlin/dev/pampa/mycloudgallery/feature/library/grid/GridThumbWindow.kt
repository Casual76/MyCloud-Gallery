package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.runtime.Immutable
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.library.contract.GridLayout
import dev.pampa.mycloudgallery.core.library.contract.RowKind
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlin.math.max
import kotlin.math.min

/**
 * Le righe che contano per le miniature, in un istante: quelle sullo schermo e quelle che stanno per entrarci. [direction] e' +1 verso il
 * fondo (i piu' recenti), -1 verso l'alto: dice da quale capo si chiedono le righe fuori dallo schermo (dal bordo verso fuori).
 * [excluded] (Wave B, B8): i media revocati che [view] contiene ancora ([GalleryGridInteractionState.excluded], null di serie): non si chiedono.
 */
@Immutable
internal data class ThumbWindowRows(
  val layout: GridLayout,
  val view: TimelineView,
  val visible: IntRange,
  val ahead: IntRange,
  val behind: IntRange,
  val direction: Int = 1,
  val excluded: ((Any) -> Boolean)? = null,
  val authorized: TimelineView = view,
)

/** Le richieste per il caricatore (`ThumbnailLoader.window`): prima le visibili, poi quelle in arrivo. */
internal class ThumbWindowPlan(val visible: List<ThumbRequest>, val ahead: List<ThumbRequest>, val visibleIds: List<MediaId>)

/**
 * Le richieste di miniature **guidate dalla finestra** (D5, §7): la griglia le fa una volta per cambio di riga, non a ogni
 * fotogramma, e le celle osservano soltanto. Prima le celle sullo schermo, poi quelle che stanno per entrare nella
 * direzione dello scorrimento (una schermata), poi un quarto di schermata alle spalle: tutto il resto in volo il
 * caricatore lo annulla.
 *
 * Le richieste si ricordano per posizione finche' layout e vista non cambiano: scorrendo di una riga se ne creano solo
 * quelle della riga nuova (un `MediaId` e una chiave per cella), non quelle di tutta la finestra.
 *
 * Wave A1: le righe fuori dallo schermo si chiedono **dalla piu' vicina al bordo**: scorrendo verso l'alto le righe in arrivo sono sopra lo
 * schermo e si chiedono dal basso verso l'alto (prima si chiedevano dall'alto, cioe' dalla piu' lontana: il caricatore, che serve in ordine,
 * decodificava per ultima la riga che stava per entrare). Lo stesso per le righe alle spalle scorrendo verso il fondo.
 *
 * [plan] puo' girare fuori dal thread principale (la griglia lo fa su `Dispatchers.Default`): legge solo la vista e il layout (immutabili) e
 * la memoria delle posizioni dello stato, che e' sincronizzata; una sola chiamata alla volta per finestra.
 */
internal class GridThumbWindow(private val state: MediaGridState) {

  private var cachedLayout: GridLayout? = null
  private var cachedView: TimelineView? = null
  private var cachedExcluded: ((Any) -> Boolean)? = null
  private val cache = HashMap<Int, ThumbRequest>()

  fun plan(rows: ThumbWindowRows): ThumbWindowPlan {
    // Wave B (B8): un'esclusione che comincia, cambia o finisce rifa' le richieste (succede solo all'inizio e alla fine di un ritardo).
    if (rows.layout !== cachedLayout || rows.view !== cachedView || rows.excluded !== cachedExcluded) {
      cache.clear()
      cachedLayout = rows.layout
      cachedView = rows.view
      cachedExcluded = rows.excluded
    }
    val keep = HashSet<Int>()
    val visible = requests(rows, rows.visible, keep, descending = false)
    // Dal bordo verso fuori: verso l'alto le righe in arrivo sono sopra lo schermo (dalla piu' bassa), verso il fondo lo sono quelle alle spalle.
    val ahead = requests(rows, rows.ahead, keep, descending = rows.direction < 0) + requests(rows, rows.behind, keep, descending = rows.direction >= 0)
    cache.keys.retainAll(keep)
    return ThumbWindowPlan(visible, ahead, visible.map { it.key.mediaId })
  }

  private fun requests(rows: ThumbWindowRows, range: IntRange, keep: MutableSet<Int>, descending: Boolean): List<ThumbRequest> {
    if (range.isEmpty()) return emptyList()
    val l = rows.layout
    val out = ArrayList<ThumbRequest>()
    val from = max(0, range.first)
    val to = min(l.rowCount - 1, range.last)
    for (row in if (descending) to downTo from else from..to) {
      if (l.rowKind(row) != RowKind.CELLS) continue
      val first = l.firstItemIn(row)
      for (position in first until first + l.itemCountIn(row)) {
        if (!keep.add(position)) continue
        val request = cache[position] ?: request(rows, position)?.also { cache[position] = it } ?: continue
        out += request
      }
    }
    return out
  }

  /** La richiesta della cella [position], o null se adesso non c'e' una copia leggibile (la cella resta sul segnaposto). */
  private fun request(rows: ThumbWindowRows, position: Int): ThumbRequest? {
    val l = rows.layout
    val snapshot = rows.view.snapshot
    val index = rows.view.snapshotIndex(l.viewIndexAt(position))
    val id = snapshot.idAt(index)
    // Wave B (B8): un media revocato che la vista disegnata contiene ancora non si chiede (la sua cella resta vuota fino al layout nuovo).
    if (rows.excluded?.invoke(id) == true) return null
    val ref = state.refAt(snapshot, index) ?: return null
    state.noteIndex(id, index)
    val bucket = GridGeometry.bucketFor(l.itemWidth(position), l.rowHeight(l.rowOfItem(position)))
    return ThumbRequest(state.thumbKeyAt(snapshot, index, id, bucket), ref)
  }

  companion object {
    /** Quanto della parte appena passata si tiene in finestra: chi inverte lo scorrimento ritrova le miniature. */
    private const val BehindShare = 0.25f

    /**
     * Le righe della finestra per la posizione corrente: [visible] sullo schermo (trasformazione del pinch inclusa: una
     * griglia rimpicciolita mostra piu' righe), [ahead] una schermata oltre il bordo verso cui si scorre, [behind] la
     * quarto di schermata appena passato (chi torna indietro ritrova le miniature). [direction] e' +1 verso il fondo (i piu' recenti), -1 verso l'alto.
     * [excluded] (Wave B, B8): i media revocati da non chiedere, null senza ritardo.
     */
    fun rows(
      state: MediaGridState,
      layout: GridLayout,
      view: TimelineView,
      direction: Int,
      excluded: ((Any) -> Boolean)? = state.interaction.excluded,
      authorized: TimelineView = state.authorizedView,
    ): ThumbWindowRows {
      val v = state.viewport
      val contentTop = state.contentTop(layout)
      val t = state.transform(layout)
      val top = t.toGrid(0f, 0f).y
      val bottom = t.toGrid(0f, v.height.toFloat()).y
      val visible = GridGeometry.rowsBetween(layout, top, bottom, contentTop, v)
      val screen = (bottom - top).coerceAtLeast(1f)
      val over = screen * BehindShare
      val ahead = if (direction >= 0) {
        GridGeometry.rowsBetween(layout, bottom, bottom + screen, contentTop, v)
      } else {
        GridGeometry.rowsBetween(layout, top - screen, top, contentTop, v)
      }
      val behind = if (direction >= 0) {
        GridGeometry.rowsBetween(layout, top - over, top, contentTop, v)
      } else {
        GridGeometry.rowsBetween(layout, bottom, bottom + over, contentTop, v)
      }
      return ThumbWindowRows(layout, view, visible, ahead, behind, if (direction >= 0) 1 else -1, excluded, authorized)
    }
  }
}
