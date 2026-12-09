package dev.pampa.mycloudgallery.feature.viewer

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.unit.IntSize
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.MediaId

/**
 * Cantiere 5A (Wave 2A): per quale caricamento e' arrivata la nitida di una pagina. Lo stesso schermo e lo stesso numero di "Riprova" vogliono la
 * stessa nitida: una pagina che torna vicina (o diventa la corrente) e ha gia' la sua non la ridecodifica.
 */
@Immutable
internal data class PageLoadKey(val screen: IntSize, val retry: Int)

/**
 * Cantiere 5A: lo stato **osservabile di una pagina sola**. Il viewer tiene un holder per pagina e la pagina legge [value]: l'avanzamento di un originale
 * del NAS (1%, 2%, ... 100%) cambia solo questo valore e ricompone solo chi lo legge (la pagina, la nota della pagina corrente), mai il pager intero o il
 * resto dell'overlay. La mappa degli holder cambia solo quando una pagina entra o esce dalla cache.
 */
@Stable
internal class PageImageHolder {
  var value: PageImage by mutableStateOf(PageImage())
    internal set
}

/**
 * Cantiere 5A: le immagini delle pagine del viewer, in una **LRU a budget di memoria** ([budgetBytes], vedi [ViewerImageBudget]) al posto della mappa
 * senza limite di prima: sfogliando cento foto la memoria non cresce con loro. Le pagine protette ([protect]: la corrente e le due vicine) non
 * escono mai, nemmeno oltre il budget ("dove possibile": se loro sole lo superano, restano tutte e tre); le altre escono dalla meno usata di recente.
 * Una pagina uscita torna vuota (la sua bitmap si libera) e, se ci si ritorna, si ricarica dalla sua sorgente.
 *
 * Si usa dal thread principale (gli effetti della pagina e del pager). La lettura ([get]) e' osservabile: dice a Compose la struttura della mappa e lo
 * stato di **quella** pagina.
 */
@Stable
internal class ViewerImageCache(
  budgetBytes: Long = ViewerImageBudget.STANDARD_MIN_BYTES,
  private val maxPages: Int = ViewerImageBudget.MAX_PAGES,
) {

  private val holders = mutableStateMapOf<MediaId, PageImageHolder>()

  /** L'ordine d'uso, dalla meno recente: non e' stato di Compose (nessuno lo disegna). */
  private val recency = LinkedHashMap<MediaId, Unit>(INITIAL_CAPACITY, LOAD_FACTOR, true)
  private var protectedIds: Set<MediaId> = emptySet()

  /** Il tetto in byte delle bitmap tenute. Cambiarlo rifa subito il conto (uno schermo che ruota, un budget calcolato dopo). */
  var budgetBytes: Long = budgetBytes
    set(value) {
      field = value.coerceAtLeast(0L)
      trim()
    }

  /** Quante pagine sono uscite per fare posto: un contatore per i test e la Diagnostica, mai un id. */
  var evictions: Int = 0
    private set

  /** Cio' che la pagina [id] ha caricato finora, o null se non ha ancora niente (o e' uscita). Osservabile. */
  operator fun get(id: MediaId): PageImage? = holders[id]?.value

  /** L'holder della pagina [id], se c'e'. Osservabile come [get]. */
  fun holder(id: MediaId): PageImageHolder? = holders[id]

  /** Sostituisce cio' che la pagina [id] ha caricato (compatibilita' con chi scriveva nella mappa). */
  operator fun set(id: MediaId, image: PageImage) = update(id) { image }

  /** Aggiorna la pagina [id] con [change]: se non c'era, entra. Poi, se serve, escono le pagine meno usate non protette. */
  fun update(id: MediaId, change: (PageImage) -> PageImage) {
    val holder = holders[id] ?: PageImageHolder().also { holders[id] = it }
    holder.value = change(holder.value)
    recency[id] = Unit
    trim()
  }

  /** Toglie la pagina [id] (e libera le sue bitmap). */
  fun remove(id: MediaId) {
    recency.remove(id)
    holders.remove(id)?.let { it.value = PageImage() }
  }

  /**
   * Le pagine che non devono uscire: la corrente e le due vicine (anche quelle verso cui il pager sta andando). Sono anche le piu' recenti
   * nell'ordine d'uso.
   */
  fun protect(ids: Collection<MediaId>) {
    protectedIds = ids.toSet()
    for (id in ids) if (id in holders) recency[id] = Unit
    trim()
  }

  /** Le pagine e cio' che hanno, adesso (una copia: si puo' scorrere mentre la cache cambia). */
  fun entries(): List<Pair<MediaId, PageImage>> = holders.entries.map { it.key to it.value.value }

  val size: Int get() = holders.size

  /** I byte delle bitmap tenute adesso (stima: larghezza x altezza x byte per pixel). */
  val totalBytes: Long get() = holders.values.sumOf { it.value.bytes }

  operator fun contains(id: MediaId): Boolean = id in holders

  private fun trim() {
    var total = totalBytes
    while (total > budgetBytes || holders.size > maxPages) {
      val victim = recency.keys.firstOrNull { it !in protectedIds } ?: return
      val freed = holders[victim]?.value?.bytes ?: 0L
      remove(victim)
      evictions++
      total -= freed
    }
  }

  private companion object {
    const val INITIAL_CAPACITY = 16
    const val LOAD_FACTOR = 0.75f
  }
}

/**
 * Cantiere 5A: quanta memoria tengono le immagini del viewer. **Circa quattro schermate** di bitmap (la corrente e le due vicine alla taglia dello
 * schermo, piu' le anteprime e una pagina di margine per tornare indietro senza ricaricare), entro 48-64 MiB su un telefono normale e 16-32 MiB su
 * uno di fascia bassa (`isLowRamDevice`, o al piu' 4 GiB di RAM: un "4 GB" riporta 3,6-3,8 GiB).
 */
internal object ViewerImageBudget {

  private const val MIB: Long = 1024L * 1024L

  /** Le schermate di bitmap da tenere. */
  const val SCREENS: Int = 4

  const val STANDARD_MIN_BYTES: Long = 48L * MIB
  const val STANDARD_MAX_BYTES: Long = 64L * MIB
  const val LOW_MEMORY_MIN_BYTES: Long = 16L * MIB
  const val LOW_MEMORY_MAX_BYTES: Long = 32L * MIB

  /** Il numero massimo di pagine tenute, anche se piccole (le voci vuote costano poco, ma non devono crescere con la vista). */
  const val MAX_PAGES: Int = 24

  /** Byte per pixel di una schermata (ARGB_8888). */
  private const val SCREEN_BYTES_PER_PIXEL = 4L

  /** Il budget per uno schermo di [screen] pixel. Funzione pura. */
  fun bytesFor(screen: IntSize, lowMemory: Boolean): Long {
    val screenBytes = screen.width.coerceAtLeast(0).toLong() * screen.height.coerceAtLeast(0) * SCREEN_BYTES_PER_PIXEL
    val wanted = screenBytes * SCREENS
    return if (lowMemory) wanted.coerceIn(LOW_MEMORY_MIN_BYTES, LOW_MEMORY_MAX_BYTES) else wanted.coerceIn(STANDARD_MIN_BYTES, STANDARD_MAX_BYTES)
  }

  /** Oltre questa RAM totale un telefono non e' di fascia bassa (un "4 GB" ne riporta 3,6-3,8). */
  const val LOW_MEMORY_TOTAL_BYTES: Long = 4L * 1024L * MIB

  /** Fascia bassa dai numeri del telefono. Funzione pura. */
  fun lowMemory(totalRamBytes: Long, lowRamDevice: Boolean): Boolean = lowRamDevice || totalRamBytes in 1..LOW_MEMORY_TOTAL_BYTES

  /** Il telefono e' di fascia bassa? `isLowRamDevice`, o la RAM totale (`MemoryInfo.totalMem`) al piu' [LOW_MEMORY_TOTAL_BYTES]. */
  fun isLowMemory(context: Context): Boolean {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return false
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    return lowMemory(info.totalMem, manager.isLowRamDevice)
  }
}

/** I byte di una bitmap in memoria (stima), 0 se non c'e'. */
internal fun bitmapBytes(bitmap: ImageBitmap?): Long {
  if (bitmap == null) return 0L
  val perPixel = when (bitmap.config) {
    ImageBitmapConfig.Alpha8 -> 1L
    ImageBitmapConfig.Rgb565 -> 2L
    ImageBitmapConfig.F16 -> 8L
    else -> 4L
  }
  return bitmap.width.toLong() * bitmap.height * perPixel
}

/**
 * Cantiere 5A: le pagine che la LRU non deve far uscire: ognuna di [pages] (la corrente, quella verso cui il pager sta andando) e le sue vicine (±1),
 * dentro i bordi di [view].
 */
internal fun protectedPages(view: TimelineView, vararg pages: Int): Set<MediaId> {
  val ids = LinkedHashSet<MediaId>()
  for (page in pages) {
    for (neighbor in page - 1..page + 1) {
      if (neighbor in 0 until view.size) ids += view.snapshot.idAt(view.snapshotIndex(neighbor))
    }
  }
  return ids
}
