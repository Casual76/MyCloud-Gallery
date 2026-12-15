package dev.pampa.mycloudgallery.feature.search

import dev.pampa.mycloudgallery.core.library.contract.OrderedTimelineView
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.search.contract.SearchScreenState

/** Le due sezioni dei risultati (D27, D28): i sicuri e i meno probabili, tutte e due per pertinenza. */
internal enum class ResultSection { CONFIDENT, LIKELY }

/** Una voce della griglia dei risultati, dal **piu' adatto** al meno adatto. [key] e' stabile (nessuna cella cambia posto fra due composizioni uguali). */
internal sealed interface GridEntry {
  val key: String

  /** Una cella: la posizione [viewIndex] nella vista della sezione. La chiave e' il media: lo stesso media non sta in due sezioni. */
  data class Cell(val section: ResultSection, val viewIndex: Int, val media: MediaId) : GridEntry {
    override val key: String get() = media.value
  }

  /** Il filo sottile fra i sicuri e i meno probabili, senza parole: l'intestazione sta in cima ai meno probabili ([LikelyHeader]). */
  data object LikelyBoundary : GridEntry {
    override val key: String get() = "likely-boundary"
  }

  /** L'intestazione dei meno probabili, «Meno probabili · N risultati»: **sopra** le loro celle, come si legge (CU-3). */
  data class LikelyHeader(val count: Int) : GridEntry {
    override val key: String get() = "likely-header"
  }
}

/**
 * Wave A4 (Audit P4 1.6): le voci della griglia dei risultati **senza materializzarle**. Con 11.800 risultati la griglia non costruisce piu' 11.800
 * [GridEntry.Cell] e una `HashMap` di tutte le chiavi sul thread principale: ogni voce (la sua chiave, il suo tipo, la cella) si ricava **dal suo indice**
 * in O(1), e solo per le voci che la griglia compone o guarda. L'ordine e' quello di [SearchGridEntries.build] (che resta per le prove).
 */
internal class SearchGridLayout(val results: SearchScreenState.Results) {
  private val confident = results.confident.size
  private val likely = results.likely.size
  private val boundary = if (likely > 0 && confident > 0) 1 else 0

  /** Quante voci ha la griglia. */
  val size: Int = confident + if (likely > 0) boundary + likely + 1 else 0

  /** La voce di posto [index] (0 = il risultato piu' adatto, in basso). */
  fun entryAt(index: Int): GridEntry {
    val likelyAt = likelyIndex(index)
    return when {
      index < confident -> GridEntry.Cell(ResultSection.CONFIDENT, index, idOf(results.confident, index))
      likelyAt >= 0 -> GridEntry.Cell(ResultSection.LIKELY, likelyAt, idOf(results.likely, likelyAt))
      index == size - 1 && likely > 0 -> GridEntry.LikelyHeader(likely)
      else -> GridEntry.LikelyBoundary
    }
  }

  /** La chiave della voce [index] (il media per una cella), senza costruire la voce. */
  fun keyAt(index: Int): String {
    val likelyAt = likelyIndex(index)
    return when {
      index < confident -> idOf(results.confident, index).value
      likelyAt >= 0 -> idOf(results.likely, likelyAt).value
      index == size - 1 && likely > 0 -> GridEntry.LikelyHeader(likely).key
      else -> GridEntry.LikelyBoundary.key
    }
  }

  /** Vero se la voce [index] e' una cella (larga una colonna). */
  fun isCell(index: Int): Boolean = index < confident || likelyIndex(index) >= 0

  /** Il tipo di contenuto della voce [index] (il riuso delle celle della griglia). */
  fun contentTypeAt(index: Int): String = when {
    isCell(index) -> "cell"
    index == size - 1 && likely > 0 -> "header"
    else -> "boundary"
  }

  /** La vista e la posizione nell'istantanea della cella [index], o null se non e' una cella. */
  fun cellAt(index: Int): Pair<OrderedTimelineView, Int>? {
    if (index in 0 until confident) return results.confident to results.confident.snapshotIndex(index)
    val likelyAt = likelyIndex(index)
    return if (likelyAt >= 0) results.likely to results.likely.snapshotIndex(likelyAt) else null
  }

  /** Il posto della cella di [id] nella griglia, o -1 (O(1) con le viste dell'indice). */
  fun indexOf(id: MediaId): Int {
    val inConfident = results.confident.viewIndexOf(id)
    if (inConfident >= 0) return inConfident
    val inLikely = results.likely.viewIndexOf(id)
    return if (inLikely >= 0) confident + boundary + inLikely else -1
  }

  private fun likelyIndex(index: Int): Int {
    if (likely == 0) return -1
    val at = index - confident - boundary
    return if (at in 0 until likely) at else -1
  }

  private fun idOf(view: OrderedTimelineView, viewIndex: Int): MediaId = view.snapshot.idAt(view.snapshotIndex(viewIndex))
}

/** Dalla vista dei risultati alle voci della griglia: pura e senza Compose, quindi si prova su JVM. */
internal object SearchGridEntries {

  /**
   * Le voci dei risultati, **solo per pertinenza** e **senza intestazioni di data** (H4), nell'ordine della griglia che cresce dal basso: prima i sicuri
   * (il primo e' il piu' adatto e sta subito sopra la barra di ricerca), poi il filo e i meno probabili, lontani dalla barra, e **per ultima** la loro
   * intestazione, che nella griglia rovesciata sta **sopra** di loro, dove si legge un titolo (CU-3 / CS-2 del giro 1: prima stava sotto, attaccata ai
   * sicuri, e sembrava il loro titolo).
   */
  fun build(results: SearchScreenState.Results): List<GridEntry> {
    val out = ArrayList<GridEntry>(results.confident.size + results.likely.size + 2)
    addCells(out, ResultSection.CONFIDENT, results.confident)
    if (results.likely.size > 0) {
      if (results.confident.size > 0) out += GridEntry.LikelyBoundary
      addCells(out, ResultSection.LIKELY, results.likely)
      out += GridEntry.LikelyHeader(results.likely.size)
    }
    return out
  }

  private fun addCells(out: MutableList<GridEntry>, section: ResultSection, view: OrderedTimelineView) {
    for (i in 0 until view.size) out += GridEntry.Cell(section, i, view.snapshot.idAt(view.snapshotIndex(i)))
  }

  /**
   * La vista con cui si apre il viewer: i sicuri e poi i meno probabili, **nell'ordine che si vede** (§2.6: "scorre i risultati nell'ordine mostrato").
   * Lo stesso istante dell'istantanea di partenza: la vista viva (E-Q13) la rifa' il motore.
   */
  fun openingView(results: SearchScreenState.Results): OrderedTimelineView {
    if (results.likely.size == 0) return results.confident
    val ids = ArrayList<MediaId>(results.confident.size + results.likely.size)
    for (view in listOf(results.confident, results.likely)) {
      for (i in 0 until view.size) ids += view.snapshot.idAt(view.snapshotIndex(i))
    }
    return IndexOrderedTimelineView.of(results.confident.snapshot, ids)
  }
}
