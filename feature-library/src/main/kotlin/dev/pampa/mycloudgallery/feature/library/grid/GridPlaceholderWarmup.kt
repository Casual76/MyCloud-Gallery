package dev.pampa.mycloudgallery.feature.library.grid

import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.library.contract.GridLayout
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * I segnaposto sfocati (ThumbHash) delle celle **attorno a dove si e'**, decodificati in anticipo su un thread di lavoro.
 *
 * Sull'S25 (15/10, `docs/bench/misure-s25-2026-10-15.md`) il primo cambio di livello di ogni prova di pinch ricomponeva le righe del livello
 * nuovo, piu' fitto, con decine di segnaposto da decodificare in un fotogramma solo. Dalla Wave A1 la composizione non decodifica mai (le celle
 * leggono la RAM, `PlaceholderCache.peek`, e se manca chiedono la decodifica fuori dal thread principale): scaldare la cache attorno a dove si
 * e' resta il modo perche' un pinch o una riga che entra trovino il segnaposto **gia' pronto**, e perche' le celle composte durante uno
 * scorrimento rapido (che non chiedono niente) lo ricevano appena la maniglia si ferma. Tutti i livelli mostrano gli stessi elementi nello stesso
 * ordine, quindi le celle che un pinch scoprira' sono quelle **vicine nella vista** alla prima sullo schermo.
 *
 * La finestra va da [before] posizioni prima di [anchor] a [after] dopo (piu' in avanti: [anchor] e' la prima cella sullo schermo, e lo
 * schermo sta dopo di lei); in fondo o in cima alla vista la parte che uscirebbe passa dall'altro lato (la Libreria si apre in fondo, sui piu'
 * recenti: li' conta cio' che sta sopra). Non cambia niente di cio' che si vede: e' la stessa cache, riempita prima e altrove.
 */
internal data class PlaceholderWarmup(
  val view: TimelineView,
  val anchor: Int,
  val before: Int = Before,
  val after: Int = After,
  val excluded: ((Any) -> Boolean)? = null,
) {

  /** Le posizioni della vista che la finestra scalda: [before] + [after] posizioni attorno all'ancora, spostate dentro la vista. */
  val window: IntRange
    get() {
      val last = view.size - 1
      if (last < 0) return IntRange.EMPTY
      var from = anchor - before
      var to = anchor + after
      if (to > last) {
        from -= to - last
        to = last
      }
      if (from < 0) {
        to = (to - from).coerceAtMost(last)
        from = 0
      }
      return from..to
    }

  /** Decodifica (se non ci sono gia') i segnaposto delle celle della finestra, dall'ancora verso i bordi. */
  suspend fun warm(cache: PlaceholderCache) {
    if (view.size == 0) return
    val snapshot = view.snapshot
    val range = window
    if (range.isEmpty()) return
    val start = anchor.coerceIn(range.first, range.last)
    fun warmAt(viewIndex: Int) {
      if (viewIndex !in range) return
      val index = view.snapshotIndex(viewIndex)
      if (excluded?.invoke(snapshot.idAt(index)) == true) return
      snapshot.thumbHashAt(index)?.let { cache.image(it) }
    }
    // Dall'ancora verso i bordi: se l'ancora si sposta prima della fine, il lavoro fatto e' quello che serve di piu'.
    warmAt(start)
    for (step in 1..maxOf(start - range.first, range.last - start)) {
      if (step % CheckEvery == 0) coroutineContext.ensureActive()
      warmAt(start + step)
      warmAt(start - step)
    }
  }

  companion object {
    /**
     * La prima cella sullo schermo, come posizione nella vista, arrotondata a [Quantum]: la decodifica riparte solo quando ci si sposta davvero.
     * Wave A1: si legge dalla prima riga visibile della lista (cambia a ogni riga), non dalla posizione al pixel (cambiava a ogni fotogramma di
     * uno scorrimento e ricalcolava la finestra per niente). [capacity] e' quante voci tiene la cache (`ThumbHashPlaceholderCache.capacity`, null
     * se non lo dice): la finestra le resta sotto ([windowFor]). Null se la griglia e' vuota.
     */
    fun around(state: MediaGridState, layout: GridLayout, capacity: Int? = null): PlaceholderWarmup? {
      if (layout.itemCount == 0 || layout.rowCount == 0) return null
      var row = state.listState.firstVisibleItemIndex.coerceIn(0, layout.rowCount - 1)
      while (row < layout.rowCount - 1 && layout.itemCountIn(row) == 0) row++
      val position = if (layout.itemCountIn(row) > 0) layout.firstItemIn(row) else layout.itemCount - 1
      val anchor = layout.viewIndexAt(position.coerceIn(0, layout.itemCount - 1))
      val total = windowFor(capacity)
      val before = total * Before / (Before + After)
      return PlaceholderWarmup(state.shownView, anchor / Quantum * Quantum, before, total - before, state.interaction.excluded)
    }

    /**
     * Quante celle scaldare con una cache di [capacity] voci: i cinque ottavi (il resto resta a cio' che si vede adesso e a cio' che le celle
     * chiedono), fra [MinWindow] e [MaxWindow]; senza capacita' nota, [Before] + [After] come prima (la cache di serie di `ImagingBudget`, 512).
     */
    fun windowFor(capacity: Int?): Int {
      if (capacity == null) return Before + After
      return (capacity * 5 / 8).coerceIn(MinWindow, MaxWindow)
    }

    /** La finestra di serie (cache di capacita' ignota), e la sua proporzione: un po' meno di meta' prima dell'ancora, il resto dopo. */
    const val Before: Int = 128
    const val After: Int = 192

    /** I limiti della finestra misurata sulla cache: un livello "Anni" ne mostra un paio di centinaia. */
    const val MinWindow: Int = 64
    const val MaxWindow: Int = 640

    /** Di quante posizioni deve spostarsi l'ancora perche' la decodifica riparta. */
    const val Quantum: Int = 32

    private const val CheckEvery = 16
  }
}
