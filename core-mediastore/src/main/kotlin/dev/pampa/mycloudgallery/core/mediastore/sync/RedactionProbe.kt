package dev.pampa.mycloudgallery.core.mediastore.sync

import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import java.io.IOException

/**
 * Audit 7 (cantiere 1): i byte di una foto **come li vede l'app adesso**, anche senza `ACCESS_MEDIA_LOCATION` (il sistema vi oscura allora la
 * posizione). Servono solo a [RedactionProbe]: un'impronta nasce da questi byte **solo** se l'oscuramento non ha toccato niente, cioe' se i byte
 * sono gli originali (D9 resta: mai un'impronta su byte oscurati). Lo chiude il chiamante dopo l'uso.
 */
interface PhotoBytesAsSeen {
  suspend fun openAsSeen(row: MediaStoreRow): MediaBytes
}

/**
 * Audit 7 (cantiere 1): se l'oscuramento della posizione di Android **non puo' aver toccato** questi byte. Il MediaProvider oscura (riempie di
 * zeri, a dimensione invariata) solo i valori dei tag GPS dell'EXIF principale e le proprieta' di luogo dell'XMP: una foto senza GPS nell'EXIF e
 * senza luogo nell'XMP (uno screenshot, un download, una foto di WhatsApp, uno scatto con la posizione spenta) arriva intatta, e la sua impronta e'
 * quella vera. Allora la foto entra subito in Libreria anche senza il permesso della posizione; le altre (uno scatto con il GPS) aspettano il
 * permesso, perche' solo i byte originali danno l'identita' giusta.
 *
 * **Nel dubbio falso** (si aspetta, come prima): formato non riconosciuto (HEIF, AVIF, RAW...), struttura non leggibile, segmenti oltre i tetti,
 * un XMP che nomina un luogo o contiene zeri (tracce di oscuramento), un APP1 sconosciuto. Si guardano JPEG (segmenti fino all'inizio
 * dell'immagine), PNG (pezzi fino alla fine) e WebP (pezzi RIFF). Funzione pura sui byte: nessun nome, nessun percorso.
 */
internal object RedactionProbe {

  private const val MAX_SEGMENTS = 256
  private const val MAX_CHUNKS = 4_096
  private const val MAX_METADATA_BYTES = 1L shl 20
  private const val MAX_IFD_ENTRIES = 1_000

  /** Il tag `GPSInfo` (puntatore all'IFD del GPS), `XMP` (`0x02BC`, oscurato da `MediaProvider`) e `SubIFDs` (`0x014A`, fail-closed) in IFD0/IFD1. */
  private const val TAG_GPS_IFD = 0x8825
  private const val TAG_XMP = 0x02BC
  private const val TAG_SUB_IFD = 0x014A

  private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
  private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
  private val XMP_EXTENSION_HEADER = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.ISO_8859_1)
  private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

  /**
   * Le parole che in un XMP dicono un luogo o un video/container incorporato (Motion Photo / MicroVideo, dove MediaProvider oscura i metadati GPS
   * nel container MP4 accodato dopo EOI): nel dubbio si aspetta (D9).
   */
  private val PLACE_WORDS = listOf("GPS", "Location", "City", "Country", "State", "Sublocation", "MotionPhoto", "MicroVideo", "video/")

  /** Vero solo se l'oscuramento non puo' aver toccato [bytes]: allora sono gli originali. Ogni errore di lettura vale "non so" (falso). */
  suspend fun untouched(bytes: MediaBytes): Boolean = try {
    val size = bytes.size
    val head = bytes.readFully(0L, minOf(size, 12L).toInt()) ?: return false
    when {
      head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> jpegUntouched(bytes, size)
      head.size >= 8 && head.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE) -> pngUntouched(bytes, size)
      head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 4) == "WEBP" -> webpUntouched(bytes, size)
      else -> false
    }
  } catch (e: IOException) {
    false
  }

  // --- JPEG -----------------------------------------------------------------------------------------------

  private suspend fun jpegUntouched(bytes: MediaBytes, size: Long): Boolean {
    var pos = 2L
    repeat(MAX_SEGMENTS) {
      val header = bytes.readFully(pos, 4) ?: return false
      if (header[0] != 0xFF.toByte()) return false
      val marker = header[1].toInt() and 0xFF
      when {
        // Riempitivo: un altro 0xFF prima del marcatore.
        marker == 0xFF -> {
          pos += 1
          return@repeat
        }
        // Marcatori senza lunghezza.
        marker == 0x01 || marker in 0xD0..0xD8 -> {
          pos += 2
          return@repeat
        }
        // Inizio dell'immagine o fine: i metadati JPEG stanno prima, ma una Motion Photo/MicroVideo accoda un container MP4 dopo EOI (`FF D9`),
        // dove `MediaProvider` oscura `©xyz`/`loci` (e `QuickHashAlgorithm` legge gli ultimi 64 KiB). Se il file non termina con `FF D9`, fail-closed.
        marker == 0xDA || marker == 0xD9 -> {
          if (size < 4) return false
          val end = bytes.readFully(size - 2, 2) ?: return false
          return end[0] == 0xFF.toByte() && end[1] == 0xD9.toByte()
        }
      }
      val length = ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
      if (length < 2 || pos + 2 + length > size) return false
      if (marker == 0xE1) {
        val payload = bytes.readFully(pos + 4, length - 2) ?: return false
        when {
          payload.startsWith(EXIF_HEADER) -> if (tiffHasGps(payload, EXIF_HEADER.size) != false) return false
          payload.startsWith(XMP_HEADER) -> if (xmpMentionsPlace(payload, XMP_HEADER.size)) return false
          payload.startsWith(XMP_EXTENSION_HEADER) -> if (xmpMentionsPlace(payload, XMP_EXTENSION_HEADER.size)) return false
          // Un APP1 che non si conosce: nel dubbio si aspetta.
          else -> return false
        }
      }
      pos += 2 + length
    }
    return false
  }

  // --- PNG ------------------------------------------------------------------------------------------------

  private suspend fun pngUntouched(bytes: MediaBytes, size: Long): Boolean {
    var pos = 8L
    repeat(MAX_CHUNKS) {
      val header = bytes.readFully(pos, 8) ?: return false
      val length = header.int32BigEndian(0)
      val type = header.ascii(4, 4)
      if (length < 0 || pos + 12 + length > size) return false
      when (type) {
        "IEND" -> return true
        "eXIf" -> {
          if (length > MAX_METADATA_BYTES) return false
          val data = bytes.readFully(pos + 8, length.toInt()) ?: return false
          // Alcuni scrittori lasciano l'intestazione "Exif\0\0" anche qui.
          val start = if (data.startsWith(EXIF_HEADER)) EXIF_HEADER.size else 0
          if (tiffHasGps(data, start) != false) return false
        }
        "iTXt", "tEXt", "zTXt" -> {
          if (length > MAX_METADATA_BYTES) return false
          val data = bytes.readFully(pos + 8, length.toInt()) ?: return false
          val keywordEnd = data.firstZero() ?: return false
          val keyword = data.ascii(0, keywordEnd)
          if (keyword.contains("xmp", ignoreCase = true)) {
            // Compresso: non si legge, nel dubbio si aspetta. Altrimenti il testo dopo l'intestazione del pezzo.
            if (type == "zTXt" || (type == "iTXt" && data.getOrNull(keywordEnd + 1) != 0.toByte())) return false
            val textStart = if (type == "iTXt") data.nthZeroAfter(keywordEnd + 3, 2)?.plus(1) ?: return false else keywordEnd + 1
            if (xmpMentionsPlace(data, textStart)) return false
          }
        }
      }
      pos += 12 + length
    }
    return false
  }

  // --- WebP -----------------------------------------------------------------------------------------------

  private suspend fun webpUntouched(bytes: MediaBytes, size: Long): Boolean {
    var pos = 12L
    repeat(MAX_SEGMENTS) {
      if (pos >= size) return true
      val header = bytes.readFully(pos, 8) ?: return false
      val type = header.ascii(0, 4)
      val length = header.int32LittleEndian(4)
      if (length < 0 || pos + 8 + length > size) return false
      when (type) {
        "EXIF" -> {
          if (length > MAX_METADATA_BYTES) return false
          val data = bytes.readFully(pos + 8, length.toInt()) ?: return false
          val start = if (data.startsWith(EXIF_HEADER)) EXIF_HEADER.size else 0
          if (tiffHasGps(data, start) != false) return false
        }
        "XMP " -> {
          if (length > MAX_METADATA_BYTES) return false
          val data = bytes.readFully(pos + 8, length.toInt()) ?: return false
          if (xmpMentionsPlace(data, 0)) return false
        }
      }
      pos += 8 + length + (length and 1)
    }
    return false
  }

  // --- EXIF (TIFF) e XMP ----------------------------------------------------------------------------------

  /**
   * Se l'EXIF (TIFF che parte a [start]) ha l'IFD del GPS (in IFD0 o IFD1): vero, falso, o null se la struttura non si legge. I tag del GPS
   * oscurati restano al loro posto (con i valori a zero): la loro presenza basta a dire "toccato".
   */
  internal fun tiffHasGps(data: ByteArray, start: Int): Boolean? {
    if (data.size < start + 8) return null
    val little = when (data.ascii(start, 2)) {
      "II" -> true
      "MM" -> false
      else -> return null
    }
    fun u16(at: Int): Int? = if (at < 0 || at + 2 > data.size) null else if (little) {
      (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
    } else {
      ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
    }
    fun u32(at: Int): Long? {
      val a = u16(at) ?: return null
      val b = u16(at + 2) ?: return null
      return if (little) (a.toLong() or (b.toLong() shl 16)) else ((a.toLong() shl 16) or b.toLong())
    }
    if (u16(start + 2) != 42) return null
    var ifd = u32(start + 4) ?: return null
    repeat(2) {
      if (ifd == 0L) return false
      val at = start + ifd
      if (at > Int.MAX_VALUE || at < start + 8) return null
      val count = u16(at.toInt()) ?: return null
      if (count > MAX_IFD_ENTRIES) return null
      for (i in 0 until count) {
        val tag = u16(at.toInt() + 2 + i * 12) ?: return null
        if (tag == TAG_GPS_IFD || tag == TAG_XMP || tag == TAG_SUB_IFD) return true
      }
      ifd = u32(at.toInt() + 2 + count * 12) ?: return null
    }
    return if (ifd == 0L) false else null
  }

  /** Se un XMP (da [start]) nomina un luogo, o porta zeri nel testo (le tracce di un oscuramento): nel dubbio vero. */
  internal fun xmpMentionsPlace(data: ByteArray, start: Int): Boolean {
    if (start > data.size) return true
    for (i in start until data.size) if (data[i] == 0.toByte()) return true
    val text = String(data, start, data.size - start, Charsets.ISO_8859_1)
    return PLACE_WORDS.any { text.contains(it, ignoreCase = true) }
  }

  // --- Lettura ----------------------------------------------------------------------------------------------

  /** [length] byte da [position], o null se il file finisce prima. */
  private suspend fun MediaBytes.readFully(position: Long, length: Int): ByteArray? {
    if (length < 0) return null
    if (length == 0) return ByteArray(0)
    val out = read(position until position + length)
    return if (out.size == length) out else null
  }

  private fun ByteArray.startsWith(prefix: ByteArray): Boolean = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

  private fun ByteArray.ascii(from: Int, count: Int): String =
    if (from < 0 || from + count > size) "" else String(this, from, count, Charsets.ISO_8859_1)

  /** L'indice del primo zero, o null. */
  private fun ByteArray.firstZero(): Int? = indices.firstOrNull { this[it] == 0.toByte() }

  /** L'indice del [n]-esimo zero a partire da [from], o null. */
  private fun ByteArray.nthZeroAfter(from: Int, n: Int): Int? {
    var seen = 0
    for (i in from until size) {
      if (this[i] == 0.toByte() && ++seen == n) return i
    }
    return null
  }

  private fun ByteArray.int32BigEndian(at: Int): Long =
    ((this[at].toLong() and 0xFF) shl 24) or ((this[at + 1].toLong() and 0xFF) shl 16) or
      ((this[at + 2].toLong() and 0xFF) shl 8) or (this[at + 3].toLong() and 0xFF)

  private fun ByteArray.int32LittleEndian(at: Int): Long =
    (this[at].toLong() and 0xFF) or ((this[at + 1].toLong() and 0xFF) shl 8) or
      ((this[at + 2].toLong() and 0xFF) shl 16) or ((this[at + 3].toLong() and 0xFF) shl 24)
}
