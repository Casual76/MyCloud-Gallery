package dev.pampa.mycloudgallery.feature.viewer.video

import dev.pampa.mycloudgallery.core.imaging.viewer.NasMediaLocation
import dev.pampa.mycloudgallery.core.nas.contract.NasRandomFile
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * Un'apertura del NAS per un video (Cantiere 5A, Wave 2A): l'handle SMB, la posizione risolta dal catalogo e, se si parcheggia, la piccola cache
 * della testa e della coda del file ([NasVideoRangeCache]). Si chiude una volta sola, e con lei si libera la cache.
 */
internal class NasVideoHandle(
  val locationId: Long,
  val location: NasMediaLocation,
  val file: NasRandomFile,
  /** La cache della testa e della coda; null per un'apertura che non si riusa (senza parcheggio non servirebbe a niente). */
  val cache: NasVideoRangeCache?,
) {

  @Volatile
  var closed: Boolean = false
    private set

  fun close() {
    if (closed) return
    closed = true
    cache?.clear()
    try {
      file.close()
    } catch (_: IOException) {
      // Un handle che non si chiude bene non e' un problema del lettore: il NAS lo dimentica da solo.
    } catch (_: RuntimeException) {
      // Come sopra.
    }
  }
}

/**
 * Le aperture del NAS che i `DataSource` dei video lasciano **parcheggiate** fra una lettura e l'altra (Cantiere 5A). ExoPlayer chiude e riapre il
 * suo `DataSource` a ogni salto: per un MP4 con l'indice (`moov`) in fondo sono tre aperture di fila (la testa, l'indice, i fotogrammi), e ogni salto
 * dello scorrimento ne aggiunge una. Con il parcheggio la `CREATE` SMB (e la risoluzione della posizione dal catalogo) si fa una volta per video.
 *
 * Al piu' [maxIdle] aperture aspettano, per qualunque video: la piu' vecchia si chiude quando ne arriva un'altra. [releaseAll] le chiude tutte: lo
 * chiama il lettore quando il video cambia, si ferma o il lettore si libera. Un'apertura presa ([take]) e' di chi l'ha presa: nessuno la usa in due.
 */
internal class NasVideoHandles(private val maxIdle: Int = MAX_IDLE) {

  private val idle = ArrayDeque<NasVideoHandle>()

  /**
   * Review Wave 2 (M5): la generazione delle aperture. [releaseAll] la fa avanzare: un `DataSource` che si chiude **dopo** (il lettore fermato o
   * liberato chiude il suo caricamento piu' tardi, sul suo thread) non parcheggia un'apertura nata prima, la chiude. Senza, l'handle SMB e la cache
   * di testa e coda restavano aperti fino al video dopo o alla fine del processo.
   */
  private var generation = 0L

  /** La generazione di adesso: chi apre la ricorda e la passa a [park]. */
  val currentGeneration: Long get() = synchronized(idle) { generation }

  /** Quante aperture aspettano adesso. */
  val idleCount: Int get() = synchronized(idle) { idle.size }

  /** Prende l'apertura parcheggiata del video [locationId], se c'e'. */
  fun take(locationId: Long): NasVideoHandle? {
    synchronized(idle) {
      val found = idle.firstOrNull { it.locationId == locationId && !it.closed } ?: return null
      idle.remove(found)
      return found
    }
  }

  /**
   * Parcheggia [handle] per la prossima apertura dello stesso video; oltre [maxIdle] la piu' vecchia si chiude. Un'apertura di una generazione passata
   * ([openedIn] diversa da quella di adesso: c'e' stato un [releaseAll] nel frattempo) si chiude invece di aspettare.
   */
  fun park(handle: NasVideoHandle, openedIn: Long = currentGeneration) {
    if (handle.closed) return
    val toClose = synchronized(idle) {
      if (openedIn != generation) {
        handle
      } else {
        idle.addLast(handle)
        if (idle.size > maxIdle) idle.removeFirst() else null
      }
    }
    toClose?.close()
  }

  /** Chiude tutte le aperture parcheggiate (e libera le loro cache); quelle ancora in uso si chiuderanno al loro `close` (vedi [park]). */
  fun releaseAll() {
    detachAll().forEach { it.close() }
  }

  /**
   * Wave A2 (P1-4): la parte immediata di [releaseAll], senza chiudere niente. La generazione avanza **subito** (un `DataSource` che si chiude dopo
   * non parcheggia piu', come con [releaseAll]) e le aperture parcheggiate escono dal parcheggio (nessuno le riprende); chiuderle (una `CLOSE` SMB
   * ciascuna, sulla rete) tocca a chi chiama, fuori dal thread principale.
   */
  fun detachAll(): List<NasVideoHandle> = synchronized(idle) {
    generation++
    idle.toList().also { idle.clear() }
  }

  companion object {
    /** Due: il video che si guarda e quello appena lasciato (lo scorrimento avanti e indietro fra due pagine). */
    const val MAX_IDLE: Int = 2
  }
}

/**
 * La testa e la coda di un file video, tenute in memoria finche' vive la sua apertura (Cantiere 5A). Li' stanno l'intestazione (`ftyp`) e l'indice
 * (`moov`) di un MP4: ExoPlayer li rilegge a ogni riapertura (l'indice in fondo, poi di nuovo l'inizio dei fotogrammi, poi la testa per "Rivedi"), e
 * dalla memoria non costano una lettura dal NAS.
 *
 * Due tratti contigui, con un budget piccolo: la testa `[0, headBudget)` e un tratto negli ultimi [tailBudget] byte del file. Un blocco letto dal NAS
 * ([offer]) li allunga se li tocca; [read] da' i byte che ha da una posizione. [clear] (alla chiusura dell'apertura) libera tutto.
 */
internal class NasVideoRangeCache(
  private val headBudget: Int = HEAD_BYTES,
  private val tailBudget: Int = TAIL_BYTES,
) {

  private var head: ByteArray? = null
  private var headEnd = 0

  private var tail: ByteArray? = null

  /** Dove comincia, nel file, la zona della coda (`tail[0]`). */
  private var tailZoneStart = 0L
  private var tailStart = 0L
  private var tailEnd = 0L

  /** I byte tenuti adesso. */
  val bytes: Int get() = synchronized(this) { headEnd + (tailEnd - tailStart).toInt() }

  /** Copia in [target] i byte da [offset] che la cache ha, al piu' [length]; 0 se non li ha. */
  fun read(offset: Long, target: ByteArray, targetOffset: Int, length: Int): Int {
    synchronized(this) {
      if (length <= 0 || offset < 0) return 0
      val headBytes = head
      if (headBytes != null && offset < headEnd) {
        val n = min(length.toLong(), headEnd - offset).toInt()
        System.arraycopy(headBytes, offset.toInt(), target, targetOffset, n)
        return n
      }
      val tailBytes = tail
      if (tailBytes != null && offset >= tailStart && offset < tailEnd) {
        val n = min(length.toLong(), tailEnd - offset).toInt()
        System.arraycopy(tailBytes, (offset - tailZoneStart).toInt(), target, targetOffset, n)
        return n
      }
      return 0
    }
  }

  /** Un blocco appena letto dal NAS: [length] byte di [data] (da [from]) che stanno a [offset] in un file di [fileSize] byte. */
  fun offer(offset: Long, data: ByteArray, from: Int, length: Int, fileSize: Long) {
    if (length <= 0 || offset < 0 || fileSize <= 0) return
    synchronized(this) {
      val end = offset + length
      offerHead(offset, end, data, from, fileSize)
      offerTail(offset, end, data, from, fileSize)
    }
  }

  /** Libera tutto. */
  fun clear() {
    synchronized(this) {
      head = null
      headEnd = 0
      tail = null
      tailStart = 0L
      tailEnd = 0L
    }
  }

  private fun offerHead(offset: Long, end: Long, data: ByteArray, from: Int, fileSize: Long) {
    val zone = min(headBudget.toLong(), fileSize).toInt()
    // Solo un blocco che continua la testa (o la ricomincia da zero) e che la allunga.
    if (offset > headEnd || end <= headEnd || headEnd >= zone) return
    val bytes = head ?: ByteArray(zone).also { head = it }
    val copyEnd = min(end, zone.toLong()).toInt()
    val copyFrom = headEnd
    System.arraycopy(data, from + (copyFrom - offset).toInt(), bytes, copyFrom, copyEnd - copyFrom)
    headEnd = copyEnd
  }

  private fun offerTail(offset: Long, end: Long, data: ByteArray, from: Int, fileSize: Long) {
    // La zona della coda non si sovrappone alla testa: un file piccolo sta tutto nella testa.
    val zoneStart = max(headBudget.toLong(), fileSize - tailBudget)
    if (zoneStart >= fileSize) return
    val start = max(offset, zoneStart)
    if (end <= start) return
    val bytes = tail?.takeIf { tailZoneStart == zoneStart } ?: ByteArray((fileSize - zoneStart).toInt()).also {
      tail = it
      tailZoneStart = zoneStart
      tailStart = 0L
      tailEnd = 0L
    }
    System.arraycopy(data, from + (start - offset).toInt(), bytes, (start - zoneStart).toInt(), (end - start).toInt())
    val touches = tailEnd > tailStart && start <= tailEnd && end >= tailStart
    if (touches) {
      tailStart = min(tailStart, start)
      tailEnd = max(tailEnd, end)
    } else {
      // Un tratto staccato da quello che c'era: vale il piu' recente (e' quello che il lettore sta leggendo).
      tailStart = start
      tailEnd = end
    }
  }

  companion object {
    /** La testa: il primo blocco che il `DataSource` legge (l'intestazione e, spesso, l'indice). */
    const val HEAD_BYTES: Int = NasVideoDataSource.FIRST_CHUNK_BYTES

    /** La coda: dove sta l'indice dei video del telefono (che lo scrive in fondo, a registrazione finita). */
    const val TAIL_BYTES: Int = 512 * 1024
  }
}
