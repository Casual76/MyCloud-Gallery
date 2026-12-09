package dev.pampa.mycloudgallery.ai

import android.app.ActivityManager
import android.content.Context
import dev.pampa.mycloudgallery.core.ai.compute.AiMemory
import dev.pampa.mycloudgallery.core.ai.compute.AiMemoryState
import dev.pampa.mycloudgallery.core.backup.upload.MemoryBudget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * **Cantiere 5B (audit 4)**: la memoria del telefono vista dall'AI, sui telefoni da 3-4 GB. Una sola regola della fascia per tutta l'app: la
 * stessa soglia del backup ([MemoryBudget.LOW_RAM_LIMIT_BYTES], letta da `backup/DeviceMemory`), cioe' `ActivityManager.isLowRamDevice` o al
 * piu' 4 GiB di RAM (`MemoryInfo.totalMem`; un "4 GB" riporta di solito 3,6-3,8 GiB). Qui:
 * - [lowMemoryTier]: la fascia, letta una volta per processo;
 * - [gpuAllowed]: sulla fascia bassa il 440M **non** gira su GPU con l'app in primo piano (circa 800 MB di PSS sommati all'interfaccia: Android
 *   chiude il processo); in secondo piano si';
 * - [memory]: lo stato della memoria per il calcolo ([AiMemory]: `lowMemory`, `availMem` contro `threshold` e il margine), letto fra un lotto
 *   e l'altro e prima di ogni media.
 *
 * Mai un errore: una lettura che non riesce vale "c'e' memoria" (come prima del cantiere).
 */
object AiDeviceMemory {

  /** La fascia dai numeri (pura): `isLowRamDevice` o RAM nota al piu' 4 GiB. Una RAM non nota (0) non basta per dirlo. */
  fun lowMemoryTier(totalRamBytes: Long, lowRamDevice: Boolean): Boolean =
    lowRamDevice || (totalRamBytes in 1..MemoryBudget.LOW_RAM_LIMIT_BYTES)

  /** La fascia di questo telefono, da `ActivityManager` (falso se non si legge). */
  fun lowMemoryTier(context: Context): Boolean = try {
    val manager = context.getSystemService(ActivityManager::class.java)
    if (manager == null) {
      false
    } else {
      val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
      lowMemoryTier(info.totalMem, manager.isLowRamDevice)
    }
  } catch (_: RuntimeException) {
    false
  }

  /** Il 440M puo' usare la GPU adesso? No solo sulla fascia bassa con l'app in primo piano. */
  fun gpuAllowed(lowMemoryTier: Boolean, appInForeground: Boolean): Boolean = !(lowMemoryTier && appInForeground)

  /**
   * Lo stato della memoria per il calcolo, da `ActivityManager.getMemoryInfo` a ogni chiamata (una chiamata al sistema: una volta per lotto e
   * una per media). [margin] e' lo spazio sopra la soglia del sistema sotto cui un media aspetta: piu' largo sulla fascia bassa, dove il sistema
   * chiude i processi in cache prima e un picco del 440M (immagine, tensori) pesa di piu'.
   */
  fun memory(context: Context, lowMemoryTier: Boolean = lowMemoryTier(context)): AiMemory {
    val manager = try {
      context.getSystemService(ActivityManager::class.java)
    } catch (_: RuntimeException) {
      null
    } ?: return AiMemory.NONE
    val margin = if (lowMemoryTier) LOW_TIER_MARGIN_BYTES else AiMemoryState.DEFAULT_MARGIN_BYTES
    return AiMemory {
      try {
        val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        AiMemoryState.of(info.availMem, info.threshold, info.lowMemory, margin)
      } catch (_: RuntimeException) {
        AiMemoryState.OK
      }
    }
  }

  /** Il margine sopra la soglia del sistema sulla fascia bassa (vedi [memory]). */
  const val LOW_TIER_MARGIN_BYTES: Long = 512L shl 20

  /** Dopo uno stop per memoria scarsa la tappa dopo riparte fra questo tempo (la memoria intanto si libera; mai un ciclo di ripartenze). */
  val MEMORY_RETRY: Duration = 5.minutes
}

/**
 * **Cantiere 5B: il turno delle inferenze pesanti** (`cpuIntensive`). Il calcolo AI (440M, `AiComputeWorker`) e il calcolo dei volti (YuNet e
 * SFace, `FacesComputeWorker`) girano nello stesso processo dell'interfaccia: insieme, su un telefono da 3-4 GB, sommano centinaia di MB di
 * motori e tensori e i core della CPU, e Android chiude il processo. Con questo turno non girano **mai** insieme: chi arriva secondo aspetta al
 * piu' [wait] e poi rinuncia ([Turn.Busy]): il suo lavoro si riprogramma fra [CpuTurns.RETRY_AFTER] (mai un'attesa che consuma la finestra di
 * Android). Un solo turno per processo ([CpuIntensive]); i test ne creano di propri.
 */
class CpuTurns {
  private val mutex = Mutex()

  /** Chi tiene il turno adesso (un'etichetta fissa del lavoro, mai un dato: per i test e la Diagnostica). */
  @Volatile var holder: String? = null
    private set

  /** Vero se qualcuno tiene il turno adesso. */
  val busy: Boolean get() = mutex.isLocked

  /**
   * Review Wave 2 (M8): il lavoro che ha rinunciato per ultimo ([Turn.Busy]) e aspetta di riprovare. Chi tiene il turno, alla sua tappa dopo, glielo
   * **cede una volta** (rinuncia anche lui e riprova fra [RETRY_AFTER]): senza, chi finiva una tappa ripartiva subito e l'altro, che riprova solo fra 2
   * minuti, trovava quasi sempre il turno occupato (con un grosso arretrato dei Volti l'AI passava una tappa su sette).
   */
  @Volatile private var yieldTo: String? = null

  /**
   * [block] col turno. Se lo tiene un altro lavoro aspetta al piu' [wait] (zero = nessuna attesa) e poi rinuncia con [Turn.Busy], senza
   * eseguire niente. Il turno si lascia sempre, anche con un'eccezione o un annullamento.
   */
  suspend fun <T> withTurn(owner: String, wait: Duration, block: suspend () -> T): Turn<T> {
    // M8: l'altro lavoro aspetta il suo turno: si cede una volta (il segno si toglie, cosi' se l'altro non torna si riparte al giro dopo).
    val waiting = yieldTo
    if (waiting != null && waiting != owner) {
      yieldTo = null
      return Turn.Busy
    }
    var acquired = mutex.tryLock()
    if (!acquired && wait > Duration.ZERO) {
      // Il segno, non il valore di `withTimeoutOrNull`: lo scadere del tempo e' asincrono e puo' arrivare dopo `lock()` (fra `lock()` e
      // l'assegnazione non c'e' nessun punto di sospensione, quindi il segno dice sempre se il turno e' nostro).
      withTimeoutOrNull(wait) {
        mutex.lock()
        acquired = true
      }
    }
    if (!acquired) {
      yieldTo = owner
      return Turn.Busy
    }
    if (yieldTo == owner) yieldTo = null
    holder = owner
    try {
      return Turn.Ran(block())
    } finally {
      holder = null
      mutex.unlock()
    }
  }

  companion object {
    /** Quanto aspetta un lavoro in background prima di rinunciare (la finestra di Android e' di circa 10 minuti, la tappa di 8). */
    val BACKGROUND_WAIT: Duration = 20.seconds

    /** Quanto aspetta una richiesta dell'utente ("Indicizza ora", "Analizza adesso"): di piu', ma sempre dentro la finestra di Android. */
    val USER_WAIT: Duration = 60.seconds

    /** Fra quanto riprova un lavoro che ha trovato il turno occupato (una tappa dell'altro dura al piu' 8 minuti). */
    val RETRY_AFTER: Duration = 2.minutes

    /** Le etichette dei lavori (mai nomi di file, share o media). */
    const val AI: String = "ai"
    const val FACES: String = "volti"

    fun waitFor(user: Boolean): Duration = if (user) USER_WAIT else BACKGROUND_WAIT
  }
}

/** Com'e' andata una richiesta del turno. */
sealed interface Turn<out T> {
  data class Ran<T>(val value: T) : Turn<T>

  /** Il turno era di un altro lavoro per tutta l'attesa: niente e' stato eseguito. */
  data object Busy : Turn<Nothing>
}

/** Il turno delle inferenze pesanti di questo processo: lo stesso per il calcolo AI e per quello dei volti. */
val CpuIntensive: CpuTurns = CpuTurns()
