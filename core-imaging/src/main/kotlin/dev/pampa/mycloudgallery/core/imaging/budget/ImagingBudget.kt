package dev.pampa.mycloudgallery.core.imaging.budget

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable

/**
 * Il budget di memoria e di concorrenza della pipeline delle immagini, derivato da `memoryClass` (D5, rischio
 * "memoria" del §7 di `docs/fase3-progetto.md`). Un solo posto per i numeri: la cache delle miniature, il segnaposto,
 * la bitmap piu' grande che il viewer decodifica e i tetti di concorrenza escono da qui, cosi' il report del pacchetto
 * e i test dicono le stesse cifre.
 *
 * Le formule sono proporzioni di `memoryClass` con un pavimento (il telefono piu' modesto funziona ancora) e un
 * soffitto (un tablet con `largeHeap` non deve far crescere la cache all'infinito: a 120 Hz conta il lavoro, non la
 * quantita' di bitmap tenute). Le bitmap vivono nella memoria nativa (API 26+), ma il limitatore di memoria di
 * Android 17 (T-23) conta tutto il processo: per questo il budget segue `memoryClass` e non la sola heap Java.
 *
 * | memoryClass | cache miniature | bitmap del viewer (tetto) |
 * |---|---|---|
 * | 128 MB | 32 MB | 25 MB |
 * | 192 MB | 48 MB | 38 MB |
 * | 256 MB (S25) | 64 MB | 51 MB |
 * | 512 MB | 96 MB (soffitto) | 64 MB (soffitto) |
 *
 * **Cantiere 5B (fascia bassa).** Su un telefono con poca memoria (`isLowRamDevice`, o al piu' 4 GiB di RAM: un "4 GB" riporta 3,6-3,8 GiB)
 * [compactOpaqueThumbnails] e' vero: le miniature **opache** (JPEG, HEIC, un PNG senza alfa) si tengono in `RGB_565`, 2 byte per pixel invece di
 * 4, e nello stesso budget della cache ne stanno il doppio. Le miniature con trasparenza e le bitmap del viewer restano `ARGB_8888`.
 */
@Immutable
data class ImagingBudget(
  /** Il `memoryClass` da cui deriva, in MB. */
  val memoryClassMb: Int,
  /** Quanto possono occupare insieme le miniature in cache (somma delle bitmap). */
  val thumbnailCacheBytes: Long,
  /** Quanti segnaposto ThumbHash 32x32 tenere (circa 4 KB l'uno). */
  val placeholderEntries: Int,
  /** Quante miniature si caricano insieme (il tetto di concorrenza del pianificatore). */
  val thumbnailConcurrency: Int,
  /** La bitmap piu' grande che il viewer decodifica per una pagina, in byte (ARGB_8888). */
  val viewerBitmapBytes: Long,
  /** Quante decodifiche del viewer in volo insieme (E-V5: al massimo tre). */
  val viewerConcurrency: Int,
  /** Il lato lungo massimo di una decodifica campionata di un RAW/DNG (E-M2): 4096. */
  val rawMaxSide: Int,
  /**
   * Cantiere 5B: telefono di fascia bassa ([lowMemoryTier]): le miniature opache entrano in cache in `RGB_565` (meta' dei byte). Falso di
   * serie: le miniature restano come le da' la sorgente.
   */
  val compactOpaqueThumbnails: Boolean = false,
) {

  init {
    require(thumbnailCacheBytes > 0 && viewerBitmapBytes > 0) { "Budget non valido." }
    require(thumbnailConcurrency >= 1 && viewerConcurrency >= 1 && placeholderEntries >= 1 && rawMaxSide >= 1) {
      "Budget non valido."
    }
  }

  /** I pixel (ARGB_8888) che stanno nel tetto di una bitmap del viewer. */
  val viewerMaxPixels: Long get() = viewerBitmapBytes / BYTES_PER_PIXEL

  companion object {
    const val MB: Long = 1024L * 1024L

    /** Byte per pixel di una bitmap ARGB_8888 (le decodifiche del viewer e le miniature). */
    const val BYTES_PER_PIXEL: Long = 4L

    /** Il tetto di decodifiche del viewer in volo (E-V5). */
    const val VIEWER_CONCURRENCY: Int = 3

    /** Il lato lungo massimo di un RAW decodificato campionato. */
    const val RAW_MAX_SIDE: Int = 4096

    private const val PLACEHOLDER_ENTRIES = 512

    /**
     * Fino a qui (compreso) il telefono e' di fascia bassa: la stessa soglia del backup (`MemoryBudget.LOW_RAM_LIMIT_BYTES`, core-backup, che
     * questo modulo non vede): un "4 GB" riporta di solito 3,6-3,8 GiB.
     */
    const val LOW_MEMORY_TIER_BYTES: Long = 4L shl 30

    /**
     * Cantiere 5B: il telefono e' di fascia bassa? `isLowRamDevice`, oppure al piu' [LOW_MEMORY_TIER_BYTES] di RAM totale
     * (`ActivityManager.MemoryInfo.totalMem`). Una RAM non nota (0 o negativa) non basta da sola: si resta sulla qualita' piena. Pura.
     */
    fun lowMemoryTier(totalRamBytes: Long, lowRamDevice: Boolean): Boolean =
      lowRamDevice || totalRamBytes in 1..LOW_MEMORY_TIER_BYTES

    /**
     * Il budget per un dispositivo con [memoryClassMb] e, se [lowRam], con la memoria dimezzata. [cores] e' il
     * numero di processori (il tetto delle miniature in volo sta fra 2 e 4: il collo di bottiglia e' il MediaProvider,
     * non la CPU). [totalRamBytes] e' la RAM del telefono (`MemoryInfo.totalMem`; 0 = non nota): con [lowRam] decide la fascia bassa
     * ([lowMemoryTier]) e quindi le miniature opache in `RGB_565`; il resto del budget non cambia.
     */
    fun forMemoryClass(memoryClassMb: Int, lowRam: Boolean = false, cores: Int = 4, totalRamBytes: Long = 0L): ImagingBudget {
      val mc = memoryClassMb.coerceIn(MIN_MEMORY_CLASS_MB, MAX_MEMORY_CLASS_MB)
      val cache = (mc * MB / 4).coerceIn(24 * MB, 96 * MB)
      val viewer = (mc * MB / 5).coerceIn(24 * MB, 64 * MB)
      return ImagingBudget(
        memoryClassMb = mc,
        thumbnailCacheBytes = if (lowRam) maxOf(cache / 2, 16 * MB) else cache,
        placeholderEntries = if (lowRam) PLACEHOLDER_ENTRIES / 2 else PLACEHOLDER_ENTRIES,
        thumbnailConcurrency = if (lowRam) 2 else cores.coerceIn(2, 4),
        viewerBitmapBytes = if (lowRam) maxOf(viewer / 2, 16 * MB) else viewer,
        viewerConcurrency = VIEWER_CONCURRENCY,
        rawMaxSide = RAW_MAX_SIDE,
        compactOpaqueThumbnails = lowMemoryTier(totalRamBytes, lowRam),
      )
    }

    /**
     * Cantiere 5B: il budget di un telefono dai suoi numeri, letti da chi ha un `Context` ([of]): `memoryClass`, la RAM totale
     * (`MemoryInfo.totalMem`) e `isLowRamDevice`. Pura (per i test e per chi ha gia' letto la RAM).
     */
    fun forDevice(memoryClassMb: Int, totalRamBytes: Long, lowRamDevice: Boolean, cores: Int = 4): ImagingBudget =
      forMemoryClass(memoryClassMb, lowRam = lowRamDevice, cores = cores, totalRamBytes = totalRamBytes)

    /**
     * Il budget di questo dispositivo: `ActivityManager.getMemoryClass()`, `isLowRamDevice()` e (Cantiere 5B) la RAM totale
     * (`MemoryInfo.totalMem`, per la fascia bassa). Una RAM che non si legge vale "non nota": mai un errore.
     */
    fun of(context: Context): ImagingBudget {
      val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
      val totalRam = try {
        ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }.totalMem
      } catch (_: RuntimeException) {
        0L
      }
      return forDevice(
        memoryClassMb = manager.memoryClass,
        totalRamBytes = totalRam,
        lowRamDevice = manager.isLowRamDevice,
        cores = Runtime.getRuntime().availableProcessors(),
      )
    }

    private const val MIN_MEMORY_CLASS_MB = 48
    private const val MAX_MEMORY_CLASS_MB = 1024
  }
}
