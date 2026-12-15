package dev.pampa.mycloudgallery.editor

import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.QuickHashAlgorithm
import java.io.File
import java.io.RandomAccessFile

/**
 * Raccoglie testa e coda del [QuickHash] mentre i byte del file esportato passano verso il MediaStore: il salvataggio di una
 * modifica legge cosi' il file **una sola volta** (lo SHA-256 lo calcola gia' [dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaWriter]
 * sugli stessi byte che scrive). Testa, coda e SHA nascono dagli stessi byte trasmessi: nessuna finestra in cui il file
 * misurato e quello pubblicato possano divergere.
 *
 * Non e' thread-safe: il writer chiama la sorgente in sequenza, poi `beforePublish`.
 */
internal class QuickHashTap(private val size: Long) {
  private val regions = QuickHashAlgorithm.regions(size)
  private val head = ByteArray(regions.getOrNull(0)?.let { (it.last - it.first + 1L).toInt() } ?: 0)
  private val tail = ByteArray(regions.getOrNull(1)?.let { (it.last - it.first + 1L).toInt() } ?: 0)
  private val tailStart = regions.getOrNull(1)?.first ?: Long.MAX_VALUE
  private var offset = 0L

  /** Una nuova lettura della sorgente (un writer che ritenta) riparte da capo. */
  fun reset() {
    offset = 0L
  }

  fun update(buffer: ByteArray, length: Int) {
    if (length <= 0) return
    val start = offset
    val end = start + length
    if (start < head.size) {
      val n = minOf(length.toLong(), head.size - start).toInt()
      System.arraycopy(buffer, 0, head, start.toInt(), n)
    }
    if (tail.isNotEmpty() && end > tailStart) {
      val from = maxOf(start, tailStart)
      val to = minOf(end, tailStart + tail.size)
      if (to > from) {
        System.arraycopy(buffer, (from - start).toInt(), tail, (from - tailStart).toInt(), (to - from).toInt())
      }
    }
    offset = end
  }

  /** L'impronta rapida, oppure `null` se non sono passati esattamente [size] byte. */
  fun result(): QuickHash? = if (offset != size) null else QuickHashAlgorithm.compute(size, head, tail)
}

/** Ripiego (writer che non ha fatto passare i byte dalla sorgente): legge solo testa e coda, mai l'intero file. */
internal fun quickHashOfFile(file: File, size: Long): QuickHash {
  val regions = QuickHashAlgorithm.regions(size)
  RandomAccessFile(file, "r").use { raf ->
    fun read(range: LongRange): ByteArray = ByteArray((range.last - range.first + 1L).toInt()).also { out ->
      raf.seek(range.first)
      raf.readFully(out)
    }
    val head = regions.getOrNull(0)?.let(::read) ?: ByteArray(0)
    val tail = regions.getOrNull(1)?.let(::read) ?: ByteArray(0)
    return QuickHashAlgorithm.compute(size, head, tail)
  }
}

/**
 * Solo questi formati possono portare una gainmap Ultra HDR (JPEG/R, HEIF/AVIF ISO 21496-1): per PNG, WebP, GIF, DNG...
 * la decodifica di prova e la scansione XMP sono I/O sprecato (una DNG si decodificherebbe per intero). MIME ignoto:
 * si controlla comunque.
 */
internal fun mayCarryGainmap(mime: String?): Boolean {
  val norm = mime?.substringBefore(';')?.trim()?.lowercase()
  if (norm.isNullOrEmpty() || norm == "application/octet-stream") return true
  return norm in GAINMAP_MIMES
}

private val GAINMAP_MIMES = setOf(
  "image/jpeg",
  "image/jpg",
  "image/pjpeg",
  "image/heic",
  "image/heif",
  "image/heic-sequence",
  "image/heif-sequence",
  "image/avif",
)
