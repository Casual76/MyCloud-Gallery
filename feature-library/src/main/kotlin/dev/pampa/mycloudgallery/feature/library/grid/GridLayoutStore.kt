package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pampa.mycloudgallery.core.library.contract.GridLayout
import dev.pampa.mycloudgallery.core.library.contract.GridLayoutEngine
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.GridSpec
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.data.TimelineFlagsOnly
import dev.pampa.mycloudgallery.core.common.perf.AvvioTrace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Tutto cio' da cui dipendono i quattro layout: la vista, lo stile e lo schermo. Quando uno di questi cambia (un
 * filtro, un'istantanea nuova, una rotazione, una finestra ridimensionata) i layout si ricalcolano tutti.
 *
 * @property columns le colonne dei quattro livelli alla larghezza data, da Anni a Tutte (`GalleryGridLevels.forWidth`).
 * @property densityDp la densita' **per le intestazioni**: la densita' dello schermo per la scala del testo (mai sotto
 *   1), cosi' con il testo grande le righe di intestazione crescono e i titoli non si tagliano.
 */
@Immutable
data class GridLayoutInputs(
  val view: TimelineView,
  val style: GridStyle,
  val widthPx: Int,
  val gapPx: Int,
  val densityDp: Float,
  val columns: List<Int>,
) {
  fun spec(level: GridLevel): GridSpec = GridSpec(
    level = level,
    style = style,
    columns = columns[level.ordinal],
    widthPx = widthPx,
    gapPx = gapPx,
    densityDp = densityDp,
  )
}

/**
 * I layout dei quattro livelli per i [GridLayoutInputs] correnti (§2.4: "si precalcolano fuori dal thread principale a
 * ogni nuova istantanea"). Il livello che si sta guardando si calcola per primo; gli altri tre subito dopo, cosi' un
 * pinch trova gia' pronto il layout del livello in cui entra e lo cambia **nello stesso fotogramma**.
 *
 * Una vista piccola (fino a [syncLimit] elementi: gli screenshot, una Raccolta, i primi secondi della prima lettura) si
 * impagina sul posto **solo per il livello visibile** (Cantiere 5B, `SyncLimit` adattivo): costa meno di un fotogramma e la
 * griglia non mostra mai un fotogramma vuoto. Gli altri tre livelli, e tutti quelli di una vista grande, si impaginano su
 * [dispatcher]: prima si facevano tutti e quattro sul thread principale, uno dopo l'altro, e sui telefoni lenti il
 * fotogramma saltava. Un pinch verso un livello non ancora pronto di una vista piccola lo impagina sul posto
 * ([layoutNowIfSmall]), come prima.
 *
 * **Solo flag** (Cantiere 5B): un'istantanea nuova che cambia solo i flag delle celle (il segno "al sicuro" durante il
 * backup, un preferito, la presenza sul NAS) lascia validi i layout ([TimelineFlagsOnly.sameLayout]): si tengono, e la vista
 * nuova entra senza ricalcolare i quattro livelli.
 */
internal class GridLayoutStore(
  private val engine: GridLayoutEngine,
  private val dispatcher: CoroutineDispatcher,
  /** Fino a questa dimensione il livello visibile si impagina sul posto (di serie [SyncLimit]). */
  private val syncLimit: Int = SyncLimit,
) {

  private var inputs: GridLayoutInputs? by mutableStateOf(null)
  private val ready = mutableStateMapOf<GridLevel, GridLayout>()

  /** L'ultimo confronto "solo flag" (per identita' delle due viste): [get] gira in composizione e deve restare O(1). */
  private var lastPrevious: TimelineView? = null
  private var lastNext: TimelineView? = null
  private var lastSame = false

  private val computedCount = java.util.concurrent.atomic.AtomicInteger()

  /** Quanti layout il motore ha calcolato (per i test e la Diagnostica). */
  val computed: Int get() = computedCount.get()

  /**
   * Il layout di [level] per [current], se e' pronto. E' stato osservabile: l'arrivo di un layout ricompone chi lo legge. Vale anche
   * il layout di input che differiscono da [current] solo per una vista con altri flag ([reusable]): e' lo stesso layout. Non cambia lo
   * stato (gira in composizione): gli input nuovi li adottano [offer] e [compute].
   */
  fun get(current: GridLayoutInputs, level: GridLevel): GridLayout? {
    val layout = ready[level]
    val known = inputs
    return if (known == current || (known != null && reusable(known, current))) layout else null
  }

  /** Impagina subito, sul posto, se la vista e' piccola; altrimenti null. Non tocca lo stato: lo si consegna con [offer]. */
  fun layoutNowIfSmall(current: GridLayoutInputs, level: GridLevel): GridLayout? =
    if (current.view.size <= syncLimit) layout(current, level) else null

  /** Consegna un layout calcolato altrove (sul posto). */
  fun offer(current: GridLayoutInputs, level: GridLevel, layout: GridLayout) {
    reset(current)
    if (ready[level] == null) ready[level] = layout
  }

  /**
   * Calcola i layout che mancano per [current], [first] per primo: sul posto se la vista e' piccola, gli altri livelli sempre su
   * [dispatcher]. Si interrompe se gli input cambiano nel frattempo.
   *
   * Wave A1 (120 Hz): fra il livello visibile e gli altri tre si aspetta [awaitRest]: la griglia ci passa "fino a quando non e' ferma (o
   * comincia un pinch)", cosi' mentre si scorre o si trascina la barra di scorrimento si impagina solo cio' che si vede, e i tre livelli che
   * servono a un pinch si fanno a riposo (un pinch che comincia prima li sveglia subito). Di serie non si aspetta.
   */
  suspend fun compute(current: GridLayoutInputs, first: GridLevel, awaitRest: suspend () -> Unit = {}) {
    reset(current)
    val small = current.view.size <= syncLimit
    if (ready[first] == null) {
      val layout = if (small) layout(current, first) else withContext(dispatcher) { traced { layout(current, first) } }
      if (inputs != current) return
      if (ready[first] == null) ready[first] = layout
    }
    val rest = GridLevel.entries.filter { it != first }
    if (rest.all { ready[it] != null }) return
    awaitRest()
    if (inputs != current) return
    if (small) {
      // Vista piccola: gli altri tre livelli in un passaggio solo sul dispatcher, consegnati insieme (una ricomposizione, non tre).
      val missing = rest.filter { ready[it] == null }
      if (missing.isEmpty()) return
      val layouts = withContext(dispatcher) { missing.map { it to layout(current, it) } }
      if (inputs != current) return
      for ((level, layout) in layouts) if (ready[level] == null) ready[level] = layout
      return
    }
    for (level in rest) {
      if (inputs != current) return
      if (ready[level] != null) continue
      val layout = withContext(dispatcher) { traced { layout(current, level) } }
      if (inputs != current) return
      // Un livello consegnato nel frattempo (un pinch che l'ha impaginato sul posto) resta quello mostrato.
      if (ready[level] == null) ready[level] = layout
    }
  }

  private inline fun <T> traced(block: () -> T): T = AvvioTrace.section("MCG:griglia:layout") { block() }

  private fun layout(current: GridLayoutInputs, level: GridLevel): GridLayout {
    computedCount.incrementAndGet()
    return engine.layout(current.view, current.spec(level))
  }

  /** Gli input nuovi: i layout pronti si tengono solo se restano validi (stessi input, o solo i flag della vista cambiati). */
  private fun reset(current: GridLayoutInputs) {
    val known = inputs
    if (known == current) return
    val keep = known != null && reusable(known, current)
    inputs = current
    if (!keep) ready.clear()
  }

  /** [next] differisce da [previous] solo per una vista con altri flag (stesse celle, stesso ordine): i layout di [previous] valgono. */
  private fun reusable(previous: GridLayoutInputs, next: GridLayoutInputs): Boolean {
    if (previous.view === next.view) return false
    if (previous.copy(view = next.view) != next) return false
    if (lastPrevious === previous.view && lastNext === next.view) return lastSame
    val same = TimelineFlagsOnly.sameLayout(previous.view, next.view)
    lastPrevious = previous.view
    lastNext = next.view
    lastSame = same
    return same
  }

  companion object {
    /** Fino a questa dimensione il livello visibile si impagina sul thread principale (pochi millisecondi anche col motore di riferimento). */
    const val SyncLimit: Int = 6_000
  }
}
