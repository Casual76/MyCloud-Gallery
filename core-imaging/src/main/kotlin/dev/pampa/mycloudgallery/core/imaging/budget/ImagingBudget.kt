package dev.pampa.mycloudgallery.core.imaging.budget

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket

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
 * | 256 MB | 64 MB | 51 MB |
 * | 512 MB | 96 MB (soffitto) | 64 MB (soffitto) |
 *
 * **Wave A2 (P0-1, fascia alta).** Con la RAM totale nota e almeno [HIGH_MEMORY_TIER_BYTES] (un "8 GB" riporta 7,3-7,7 GiB; il Galaxy S25
 * da 12 GB circa 11 GiB) la cache delle miniature segue la RAM: `totalRam / 64` fra 64 e 192 MB, mai oltre i 3/4 di
 * `max(memoryClass, largeMemoryClass)`, mai sotto la tabella qui sopra. Su un S25 sono 192 MB: con le miniature opache in `RGB_565` ci stanno
 * migliaia di celle della griglia, e scorrere avanti e indietro non ricarica dal MediaProvider.
 *
 * **Cantiere 5B (fascia bassa).** Su un telefono con poca memoria (`isLowRamDevice`, o al piu' 4 GiB di RAM: un "4 GB" riporta 3,6-3,8 GiB,
 * [lowMemoryTier]) la cache si dimezza (pavimento 16 MB), i segnaposto scendono a 512, le miniature in volo a 2-3 e i video a uno.
 *
 * **Miniature compatte ([compactOpaqueThumbnails], ovunque da Wave A2).** Le miniature **opache** (JPEG, HEIC, un PNG senza alfa) dei bucket
 * S, SM e M si tengono in `RGB_565`, 2 byte per pixel invece di 4: nello stesso budget ne stanno il doppio. Il bucket L (la griglia larga e
 * l'anteprima del viewer) resta `ARGB_8888` dove la memoria c'e' ([compactsBucket]); sulla fascia bassa si compatta anche L. Le miniature con
 * trasparenza e le bitmap del viewer restano sempre `ARGB_8888`.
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
   * Le miniature opache entrano in cache in `RGB_565` (meta' dei byte; vedi [compactsBucket]). Vero per i budget calcolati
   * ([forMemoryClass]); falso di serie per chi costruisce un budget a mano (i test): le miniature restano come le da' la sorgente.
   */
  val compactOpaqueThumbnails: Boolean = false,
  /**
   * Wave A2 (P0-2): quanti di quei [thumbnailConcurrency] posti possono andare insieme a miniature di **video** del telefono (il
   * MediaProvider estrae un fotogramma col decoder video: costa molto piu' di una foto). Sempre almeno un posto resta alle foto.
   */
  val videoThumbnailConcurrency: Int = 2,
  /** Il telefono e' di fascia bassa ([Companion.lowMemoryTier])? Decide anche se il bucket L si compatta e la cache su disco. */
  val lowMemoryTier: Boolean = false,
  /** Wave A2 (P0-1): il tetto della cache su disco delle miniature del telefono (`PhoneThumbDiskCache`): 150 MB, 40 MB in fascia bassa. */
  val phoneThumbDiskBytes: Long = DISK_CACHE_BYTES,
) {

  init {
    require(thumbnailCacheBytes > 0 && viewerBitmapBytes > 0 && phoneThumbDiskBytes > 0) { "Budget non valido." }
    require(thumbnailConcurrency >= 1 && viewerConcurrency >= 1 && placeholderEntries >= 1 && rawMaxSide >= 1) {
      "Budget non valido."
    }
    require(videoThumbnailConcurrency >= 1) { "Budget non valido." }
  }

  /** I pixel (ARGB_8888) che stanno nel tetto di una bitmap del viewer. */
  val viewerMaxPixels: Long get() = viewerBitmapBytes / BYTES_PER_PIXEL

  /**
   * Wave A2: una miniatura opaca di [bucket] si tiene in `RGB_565`? Si' per S, SM e M ([compactOpaqueThumbnails]); il bucket L resta
   * `ARGB_8888` (qualita' piena dell'anteprima grande), tranne in fascia bassa dove conta ogni byte. Pura.
   */
  fun compactsBucket(bucket: ThumbBucket): Boolean =
    compactOpaqueThumbnails && (bucket != ThumbBucket.L || lowMemoryTier)

  companion object {
    const val MB: Long = 1024L * 1024L

    /** Byte per pixel di una bitmap ARGB_8888 (le decodifiche del viewer e le miniature). */
    const val BYTES_PER_PIXEL: Long = 4L

    /** Il tetto di decodifiche del viewer in volo (E-V5). */
    const val VIEWER_CONCURRENCY: Int = 3

    /** Il lato lungo massimo di un RAW decodificato campionato. */
    const val RAW_MAX_SIDE: Int = 4096

    /** I segnaposto ThumbHash tenuti (circa 4 KB l'uno: 2048 = 8 MB), 512 in fascia bassa. */
    private const val PLACEHOLDER_ENTRIES = 2048
    private const val PLACEHOLDER_ENTRIES_LOW = 512

    /** Il tetto della cache su disco delle miniature del telefono, e quello della fascia bassa. */
    const val DISK_CACHE_BYTES: Long = 150L * MB
    const val DISK_CACHE_BYTES_LOW: Long = 40L * MB

    /**
     * Fino a qui (compreso) il telefono e' di fascia bassa: la stessa soglia del backup (`MemoryBudget.LOW_RAM_LIMIT_BYTES`, core-backup, che
     * questo modulo non vede): un "4 GB" riporta di solito 3,6-3,8 GiB.
     */
    const val LOW_MEMORY_TIER_BYTES: Long = 4L shl 30

    /**
     * Wave A2: da qui in su (compreso) il telefono e' di fascia alta e la cache delle miniature segue la RAM. 7 GiB e non 8: un "8 GB"
     * riporta in `MemoryInfo.totalMem` 7,3-7,7 GiB (la memoria riservata al modem e al kernel non si conta).
     */
    const val HIGH_MEMORY_TIER_BYTES: Long = 7L shl 30

    /**
     * Cantiere 5B: il telefono e' di fascia bassa? `isLowRamDevice`, oppure al piu' [LOW_MEMORY_TIER_BYTES] di RAM totale
     * (`ActivityManager.MemoryInfo.totalMem`). Una RAM non nota (0 o negativa) non basta da sola: si resta sulla qualita' piena. Pura.
     */
    fun lowMemoryTier(totalRamBytes: Long, lowRamDevice: Boolean): Boolean =
      lowRamDevice || totalRamBytes in 1..LOW_MEMORY_TIER_BYTES

    /**
     * Il budget per un dispositivo con [memoryClassMb] e, se [lowRam] (`isLowRamDevice`), con la memoria dimezzata. [cores] e' il numero di
     * processori: il tetto delle miniature in volo sta fra 2 e 4, e sale a 6 da 8 processori in su fuori dalla fascia bassa (il collo di
     * bottiglia e' il MediaProvider, che su un SoC a 8 core regge sei richieste insieme). [totalRamBytes] e' la RAM del telefono
     * (`MemoryInfo.totalMem`; 0 = non nota): decide la fascia bassa ([lowMemoryTier]) e quella alta ([HIGH_MEMORY_TIER_BYTES]), dove la
     * cache cresce col telefono entro i 3/4 di `max(memoryClass, largeMemoryClass)` ([largeMemoryClassMb], 0 = non noto).
     */
    fun forMemoryClass(
      memoryClassMb: Int,
      lowRam: Boolean = false,
      cores: Int = 4,
      totalRamBytes: Long = 0L,
      largeMemoryClassMb: Int = 0,
    ): ImagingBudget {
      val mc = memoryClassMb.coerceIn(MIN_MEMORY_CLASS_MB, MAX_MEMORY_CLASS_MB)
      val low = lowMemoryTier(totalRamBytes, lowRam)
      val baseCache = (mc * MB / 4).coerceIn(24 * MB, 96 * MB)
      val cache = when {
        low -> maxOf(baseCache / 2, 16 * MB)
        totalRamBytes >= HIGH_MEMORY_TIER_BYTES -> {
          val heapCap = maxOf(mc, largeMemoryClassMb.coerceIn(0, MAX_MEMORY_CLASS_MB)) * MB * 3 / 4
          maxOf(baseCache, (totalRamBytes / 64).coerceIn(64 * MB, 192 * MB).coerceAtMost(heapCap))
        }
        else -> baseCache
      }
      val viewer = (mc * MB / 5).coerceIn(24 * MB, 64 * MB)
      val concurrency = when {
        lowRam -> 2
        low -> cores.coerceIn(2, 3)
        cores >= 8 -> 6
        else -> cores.coerceIn(2, 4)
      }
      return ImagingBudget(
        memoryClassMb = mc,
        thumbnailCacheBytes = cache,
        placeholderEntries = if (low) PLACEHOLDER_ENTRIES_LOW else PLACEHOLDER_ENTRIES,
        thumbnailConcurrency = concurrency,
        viewerBitmapBytes = if (lowRam) maxOf(viewer / 2, 16 * MB) else viewer,
        viewerConcurrency = VIEWER_CONCURRENCY,
        rawMaxSide = RAW_MAX_SIDE,
        compactOpaqueThumbnails = true,
        videoThumbnailConcurrency = (if (low) 1 else 2).coerceAtMost(maxOf(1, concurrency - 1)),
        lowMemoryTier = low,
        phoneThumbDiskBytes = if (low) DISK_CACHE_BYTES_LOW else DISK_CACHE_BYTES,
      )
    }

    /**
     * Il budget di un telefono dai suoi numeri, letti da chi ha un `Context` ([of]): `memoryClass`, `largeMemoryClass`, la RAM totale
     * (`MemoryInfo.totalMem`) e `isLowRamDevice`. Pura (per i test e per chi ha gia' letto la RAM).
     */
    fun forDevice(
      memoryClassMb: Int,
      totalRamBytes: Long,
      lowRamDevice: Boolean,
      cores: Int = 4,
      largeMemoryClassMb: Int = 0,
    ): ImagingBudget = forMemoryClass(
      memoryClassMb,
      lowRam = lowRamDevice,
      cores = cores,
      totalRamBytes = totalRamBytes,
      largeMemoryClassMb = largeMemoryClassMb,
    )

    /**
     * Il budget di questo dispositivo: `ActivityManager.getMemoryClass()`, `getLargeMemoryClass()`, `isLowRamDevice()` e la RAM totale
     * (`MemoryInfo.totalMem`, per le fasce). Una RAM che non si legge vale "non nota": mai un errore.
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
        largeMemoryClassMb = manager.largeMemoryClass,
      )
    }

    private const val MIN_MEMORY_CLASS_MB = 48
    private const val MAX_MEMORY_CLASS_MB = 1024
  }
}
