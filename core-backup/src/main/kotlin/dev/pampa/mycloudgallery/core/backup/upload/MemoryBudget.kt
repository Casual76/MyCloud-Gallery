package dev.pampa.mycloudgallery.core.backup.upload

/**
 * **C4 (audit 1, cantiere 3)**: quanta memoria il motore puo' usare per tenere un file letto dal telefono fra l'hash e il caricamento (D10, E-B15).
 * Prima erano 64 MiB fissi, video 4K brevi compresi, mai svuotati a fine giro: due file in volo e le uscite della preparazione arrivavano a circa
 * 192 MiB bloccati, e sui telefoni da 3-4 GB il processo moriva per memoria a ogni giro (un ciclo di morti). Adesso:
 * - **0 byte** sui telefoni con poca memoria (`ActivityManager.isLowRamDevice`, o al piu' 4 GiB di RAM): ogni file si rilegge a pezzi;
 * - un tetto basso sugli altri ([MID_BYTES] fino a 6 GiB, [HIGH_BYTES] oltre);
 * - **mai un video** (lo decide [UploadConfig.videosInMemory]), e la memoria si svuota a fine giro e su `onTrimMemory` ([TrimmableMemory]).
 * Pura, provata su JVM. `:app` legge la RAM (`ActivityManager.MemoryInfo.totalMem`) e passa il risultato a [UploadConfig.inMemoryMaxBytes].
 */
object MemoryBudget {

  /** Fino a qui (compreso) il telefono e' "con poca memoria": un "4 GB" riporta di solito 3,6-3,8 GiB. */
  const val LOW_RAM_LIMIT_BYTES: Long = 4L shl 30

  /** Fino a qui un tetto di [MID_BYTES]; oltre, [HIGH_BYTES]. */
  const val MID_RAM_LIMIT_BYTES: Long = 6L shl 30

  const val MID_BYTES: Long = 8L shl 20
  const val HIGH_BYTES: Long = 16L shl 20

  /** I byte che un file puo' occupare in memoria su un telefono con [totalRamBytes] di RAM (0 o negativo = non noto: niente memoria). */
  fun inMemoryMaxBytes(totalRamBytes: Long, lowRamDevice: Boolean): Long = when {
    lowRamDevice || totalRamBytes <= LOW_RAM_LIMIT_BYTES -> 0L
    totalRamBytes <= MID_RAM_LIMIT_BYTES -> MID_BYTES
    else -> HIGH_BYTES
  }
}

/**
 * C4: chi tiene byte in memoria fra un passo e l'altro (il motore del caricamento) li lascia quando Android lo chiede (`onTrimMemory`, `onLowMemory`).
 * Un file in caricamento dalla memoria finisce con i suoi byte (il riferimento e' suo); i prossimi si rileggono dal telefono.
 */
fun interface TrimmableMemory {
  fun trimMemory()
}
