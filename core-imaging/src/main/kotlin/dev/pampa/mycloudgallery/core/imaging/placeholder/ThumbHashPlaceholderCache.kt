package dev.pampa.mycloudgallery.core.imaging.placeholder

import android.graphics.Bitmap
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.model.ThumbHash
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Il decodificatore di un [ThumbHash] in pixel ARGB (come `Bitmap.setPixels`) con il lato lungo di `maxSide`. Lo
 * fornisce `:app` con `ThumbHashCodec::decode` di `core-metadata`: questo modulo non dipende da `core-metadata` (grafo
 * del §1.1 di `docs/fase3-progetto.md`: `core-imaging` vede solo model e common).
 */
fun interface ThumbHashDecoder {
  fun decode(hash: ThumbHash, maxSide: Int): IntArray
}

/**
 * I segnaposto sfocati (D5): ogni cella disegna questa bitmap prima di qualunque miniatura, quindi il primo
 * fotogramma della Libreria non ha buchi.
 *
 * - **Piccola e a voci limitate.** La bitmap ha il lato lungo di 32 px (circa 4 KB): [maxEntries] voci, LRU (di serie
 *   [DEFAULT_ENTRIES], circa 8 MB: un paio di schermate al livello piu' fitto e la finestra di riscaldamento attorno).
 * - **Proporzione.** Un ThumbHash porta con se' la proporzione dell'immagine: la bitmap la rispetta (32x24, 24x32...),
 *   e la cella la riempie con lo stesso ritaglio della miniatura vera, quindi la sostituzione non sposta niente.
 * - **Mai un'eccezione.** Se il decodificatore sbaglia o restituisce un numero di pixel che non torna, la cella riceve
 *   un grigio neutro: un segnaposto rotto non deve fermare la griglia.
 * - **Thread (Wave A1, 120 Hz).** La composizione non decodifica mai: legge la RAM con [peek] e, se manca, osserva
 *   [state] e chiede la decodifica con [request]. Le richieste vanno a un lavoratore fuori dal thread principale
 *   (al piu' [WORKERS] decodifiche insieme su [workDispatcher]), **deduplicate** (un hash in coda o in decodifica non si
 *   riaccoda) e in una coda limitata a [maxQueued] voci, l'ultima chiesta per prima (e' quella sullo schermo): oltre il
 *   limite si scarta la piu' vecchia, che la griglia ha gia' superato. [image] resta sincrona per chi scalda la cache da
 *   un proprio worker (il riscaldamento della griglia a riposo) e pubblica anche agli stati in attesa.
 */
class ThumbHashPlaceholderCache(
  private val decoder: ThumbHashDecoder,
  private val maxEntries: Int = DEFAULT_ENTRIES,
  workDispatcher: CoroutineDispatcher = Dispatchers.Default,
  private val maxQueued: Int = DEFAULT_QUEUE,
) : PlaceholderCache {

  init {
    require(maxEntries >= 1) { "Serve almeno una voce." }
    require(maxQueued >= 1) { "Serve almeno una richiesta in coda." }
  }

  /** Un lucchetto solo per cache, coda, insieme delle richieste aperte e stati in attesa: le sezioni sono di pochi accessi a mappa. */
  private val lock = Any()

  private val cache = object : LinkedHashMap<ThumbHash, ImageBitmap>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThumbHash, ImageBitmap>?): Boolean = size > maxEntries
  }

  /**
   * Gli stati che una cella osserva in attesa della decodifica ([state]). Limitati (LRU per accesso): una cella che li
   * chiede a ogni composizione resta in cima, una uscita dallo schermo da tempo scivola fuori senza trattenere niente.
   */
  private val pending = object : LinkedHashMap<ThumbHash, MutableState<ImageBitmap?>>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThumbHash, MutableState<ImageBitmap?>>?): Boolean =
      size > PENDING_STATES
  }

  /** Le richieste in coda, la piu' recente in fondo (si serve da li'). */
  private val queue = ArrayDeque<ThumbHash>()

  /** In coda o in decodifica adesso: la deduplicazione di [request]. */
  private val inFlight = HashSet<ThumbHash>()

  /** Quanti lavoratori stanno svuotando la coda (al piu' [WORKERS]). */
  private var draining = 0

  private val scope = CoroutineScope(SupervisorJob() + workDispatcher.limitedParallelism(WORKERS))

  /** Quante voci ci sono adesso (per i test e la Diagnostica). */
  val size: Int get() = synchronized(lock) { cache.size }

  /** Quante voci puo' tenere: la griglia ci misura la finestra di riscaldamento, cosi' non scaccia le voci che le servono. */
  val capacity: Int get() = maxEntries

  /** Sincronizzata: la griglia la scalda da un thread di lavoro ([PlaceholderCache.threadSafe]). */
  override val threadSafe: Boolean get() = true

  override fun image(h: ThumbHash): ImageBitmap {
    synchronized(lock) { cache[h] }?.let { return it }
    return publish(h, decode(h))
  }

  /** Solo la RAM: mai una decodifica sul chiamante (la composizione). */
  override fun peek(h: ThumbHash): ImageBitmap? = synchronized(lock) { cache[h] }

  /**
   * Lo stato del segnaposto di [h]: gia' pieno se la bitmap e' in RAM, altrimenti `null` fino a quando una decodifica
   * (da [request] o da [image]) lo riempie. Non chiede niente da solo: la griglia chiede con [request] solo quando non
   * scorre veloce.
   */
  override fun state(h: ThumbHash): State<ImageBitmap?> = synchronized(lock) {
    cache[h]?.let { Ready(it) } ?: pending.getOrPut(h) { mutableStateOf(null) }
  }

  override fun request(h: ThumbHash) {
    val launch = synchronized(lock) {
      if (cache.containsKey(h) || !inFlight.add(h)) return
      queue.addLast(h)
      while (queue.size > maxQueued) inFlight.remove(queue.removeFirst())
      (draining < WORKERS).also { if (it) draining++ }
    }
    if (launch) scope.launch { drain() }
  }

  private fun drain() {
    var current: ThumbHash? = null
    try {
      while (true) {
        current = nextToDecode() ?: return
        publish(current, decode(current))
        current = null
      }
    } catch (failure: Throwable) {
      synchronized(lock) {
        draining--
        current?.let(inFlight::remove)
      }
      throw failure
    }
  }

  /** La prossima richiesta da decodificare (l'ultima arrivata); quelle gia' in RAM (scaldate da [image]) si chiudono senza rifarle. */
  private fun nextToDecode(): ThumbHash? {
    var ready: Pair<MutableState<ImageBitmap?>, ImageBitmap>? = null
    val next = synchronized(lock) {
      var found: ThumbHash? = null
      while (found == null) {
        val h = queue.removeLastOrNull() ?: break
        val cached = cache[h]
        if (cached == null) {
          found = h
        } else {
          inFlight.remove(h)
          pending.remove(h)?.let { ready = it to cached }
        }
      }
      if (found == null) draining--
      found
    }
    ready?.let { (state, bitmap) -> state.value = bitmap }
    return next
  }

  /** Mette la bitmap in RAM (se un'altra decodifica dello stesso hash e' arrivata prima, vince quella) e riempie lo stato in attesa. */
  private fun publish(h: ThumbHash, bitmap: ImageBitmap): ImageBitmap {
    var waiting: MutableState<ImageBitmap?>? = null
    val stored = synchronized(lock) {
      inFlight.remove(h)
      waiting = pending.remove(h)
      cache.getOrPut(h) { bitmap }
    }
    waiting?.value = stored
    return stored
  }

  /** Una sola bitmap per segnaposto (prima se ne allocava una e la si buttava quando il decodificatore dava un quadrato). */
  private fun decode(h: ThumbHash): ImageBitmap {
    val (w, hgt) = ThumbHashGeometry.sizeOf(h, SIDE)
    val pixels = try {
      decoder.decode(h, SIDE)
    } catch (_: RuntimeException) {
      null
    }
    val bitmap = when {
      pixels != null && pixels.size == w * hgt -> Bitmap.createBitmap(pixels, w, hgt, Bitmap.Config.ARGB_8888)
      // Un decodificatore che restituisce sempre un quadrato: si usa cosi' com'e'.
      pixels != null && pixels.size == SIDE * SIDE -> Bitmap.createBitmap(pixels, SIDE, SIDE, Bitmap.Config.ARGB_8888)
      else -> createBitmap(w, hgt).apply { eraseColor(NEUTRAL) }
    }
    // Il caricamento verso il thread di rendering parte qui, sul lavoratore, e non al primo disegno della cella.
    bitmap.prepareToDraw()
    return bitmap.asImageBitmap()
  }

  /** Lo stato di una bitmap gia' in RAM: non cambia piu', quindi non serve uno stato osservabile. */
  private class Ready(override val value: ImageBitmap) : State<ImageBitmap?>

  companion object {
    /** Le voci di serie (circa 8 MB di segnaposto da 32 px). */
    const val DEFAULT_ENTRIES: Int = 2048

    /** Le richieste in coda di serie: piu' di qualunque schermata, meno di quanto valga la pena decodificare dopo averla superata. */
    const val DEFAULT_QUEUE: Int = 256

    /** Decodifiche insieme, al piu'. */
    const val WORKERS: Int = 2

    private const val PENDING_STATES = 1024
    private const val SIDE = 32
    private const val NEUTRAL = 0xFF808080.toInt()
  }
}

/**
 * La geometria di un ThumbHash: la proporzione sta nei primi 5 byte (numero di componenti di luminanza per lato,
 * come nell'algoritmo pubblico). Serve a sapere larghezza e altezza della bitmap decodificata senza decodificarla.
 */
internal object ThumbHashGeometry {

  /** Larghezza e altezza di un ThumbHash decodificato con il lato lungo [maxSide]. Un hash troppo corto da' un quadrato. */
  fun sizeOf(hash: ThumbHash, maxSide: Int): Pair<Int, Int> {
    val ratio = aspectRatio(hash.bytes())
    return if (ratio > 1f) {
      maxSide to max(1, (maxSide / ratio).roundToInt())
    } else {
      max(1, (maxSide * ratio).roundToInt()) to maxSide
    }
  }

  /** `lx / ly` dell'algoritmo ThumbHash; 1 se i byte non bastano. */
  fun aspectRatio(bytes: ByteArray): Float {
    if (bytes.size < 5) return 1f
    val header24 = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8) or ((bytes[2].toInt() and 0xFF) shl 16)
    val header16 = (bytes[3].toInt() and 0xFF) or ((bytes[4].toInt() and 0xFF) shl 8)
    val hasAlpha = (header24 shr 23) != 0
    val isLandscape = (header16 shr 15) != 0
    val lx = max(3, if (isLandscape) (if (hasAlpha) 5 else 7) else header16 and 7)
    val ly = max(3, if (isLandscape) header16 and 7 else (if (hasAlpha) 5 else 7))
    return lx.toFloat() / ly
  }
}
