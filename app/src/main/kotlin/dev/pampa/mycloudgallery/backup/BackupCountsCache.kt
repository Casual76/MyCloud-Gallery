package dev.pampa.mycloudgallery.backup

/**
 * Wave A3 (P0-2, P4 §5.1): i conteggi del backup sul catalogo (`safetyCounts`, `queuedBytes`, le righe delle sorgenti) leggono tutta la
 * libreria (13.500 media): due o tre scansioni complete a ogni ricalcolo dello stato. Gli eventi che **non** cambiano il catalogo (rete,
 * batteria, caldo, l'avanzamento di un file in corso) li ripetevano identici a ogni secondo.
 *
 * Qui un conteggio vale finche' non cambia la sua chiave: **lo stesso catalogo con la stessa sequenza dei cambiamenti** (`changeSeq`), lo stesso
 * account e le stesse sorgenti (con le cartelle escluse). Al piu' [maxAgeMs] (ora monotona): cio' che non passa dalla sequenza del catalogo (il
 * diario del backup, i problemi segnati) si rilegge comunque. Senza sequenza (catalogo non pronto) niente cache.
 *
 * Come [SummaryCache]: [clear] cambia la generazione e un calcolo partito prima non entra. Pura: l'ora la da' chi la usa.
 */
internal class BackupCountsCache(private val maxAgeMs: Long, private val maxEntries: Int = 64) {

  private class Entry(val at: Long, val value: Any?)

  private val entries = HashMap<List<Any?>, Entry>()
  private var generation = 0L

  /**
   * Il valore per [key] (gia' comprensivo di catalogo, sequenza, account e sorgenti) se c'e' e non e' piu' vecchio di [maxAgeMs], altrimenti
   * calcolato con [compute] e ricordato. [seq] null = non si sa se il catalogo e' cambiato: si calcola e basta.
   */
  suspend fun <T> cached(key: List<Any?>, seq: Long?, now: Long, compute: suspend () -> T): T {
    if (seq == null) return compute()
    val full = key + seq
    val gen: Long
    synchronized(this) {
      gen = generation
      val hit = entries[full]
      if (hit != null && now - hit.at in 0 until maxAgeMs) {
        @Suppress("UNCHECKED_CAST")
        return hit.value as T
      }
    }
    val value = compute()
    synchronized(this) {
      if (generation == gen) {
        if (entries.size >= maxEntries) entries.clear()
        entries[full] = Entry(now, value)
      }
    }
    return value
  }

  /** Niente di prima vale (un giro finito, le parti ricostruite, un problema tolto): anche un calcolo in corso non entra. */
  @Synchronized
  fun clear() {
    entries.clear()
    generation++
  }

  /** Quanti valori ricordati (per le prove). */
  @Synchronized
  fun size(): Int = entries.size
}
