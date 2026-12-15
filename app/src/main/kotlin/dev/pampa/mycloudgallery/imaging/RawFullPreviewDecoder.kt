package dev.pampa.mycloudgallery.imaging

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.CancellationSignal
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Estrattore a piena risoluzione dell'anteprima JPEG incorporata nei Camera RAW (CR2, CR3, NEF, ARW),
 * con lettura dell'orientamento e dei blocchi EXIF Canon CR3 (`CMT1`/`CMT2`/`CMT4`).
 *
 * Chiude B1 e M6 della Fase 4: a differenza di `FluidViewerRegistry.thumbnail` (limitato a 1024 px),
 * decodifica il JPEG di anteprima incorporato fino al lato lungo e al budget di pixel richiesti
 * (es. 4096 px / 16 MP per editor, rotazione VE-4 e visore a schermo intero).
 */
internal object RawFullPreviewDecoder {

  private data class Range(val start: Int, val length: Int)

  /** Decodifica l'anteprima JPEG a piena risoluzione dai byte RAW [bytes], entro [maxSidePx] e [maxPixels]. */
  suspend fun decode(
    bytes: ByteArray,
    isCr3: Boolean,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    checkCancelled(cancel)
    if (bytes.size < 16) return null
    val previews = ArrayList<Range>()
    val exifs = ArrayList<ExifInterface>()

    if (isCr3 || looksLikeCr3(bytes)) {
      scanCr3Boxes(bytes, 0, bytes.size, previews, exifs, depth = 0, cancel = cancel)
    } else {
      readExif(bytes)?.let(exifs::add)
      readTiffPreviews(bytes, previews, cancel)
    }

    val orientation = orientationOf(exifs)
    // 1. Anteprime dichiarate nelle IFD / box `PRVW`, dalla piu' grande alla piu' piccola.
    for (range in previews.distinct().sortedByDescending { it.length }) {
      checkCancelled(cancel)
      decodeRange(bytes, range.start, range.length, maxSidePx, maxPixels, orientation)?.let { return it }
    }
    // 2. Ripiego per NEF / ARW che salvano l'anteprima nei MakerNote: scansione marcatori JPEG 8-bit.
    for (range in scanEmbeddedJpegs(bytes, cancel).sortedByDescending { it.length }) {
      checkCancelled(cancel)
      decodeRange(bytes, range.start, range.length, maxSidePx, maxPixels, orientation)?.let { return it }
    }
    // 3. Ultimo ripiego: miniatura EXIF.
    for (exif in exifs) {
      checkCancelled(cancel)
      val thumb = exif.thumbnailBytes ?: continue
      decodeRange(thumb, 0, thumb.size, maxSidePx, maxPixels, orientation)?.let { return it }
    }
    return null
  }

  /**
   * Variante per un RAW **seekable** (file locale o `ParcelFileDescriptor` di un file vero): legge soltanto la struttura
   * (IFD TIFF di CR2/NEF/ARW, box ISO-BMFF di CR3, blocchi `CMT1..4`) e poi la sola anteprima scelta, invece di copiare
   * fino a 128 MiB in memoria. Stesso ordine del percorso a byte: anteprime dichiarate dalla piu' grande alla piu' piccola.
   *
   * Restituisce `null` se nessuna anteprima dichiarata si decodifica: il chiamante ripiega allora su [decode] con il file
   * intero (scansione dei marcatori JPEG nei MakerNote, miniatura EXIF), come prima.
   */
  suspend fun decodeSeekable(
    access: RawRandomAccess,
    isCr3: Boolean,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    checkCancelled(cancel)
    val size = access.size
    if (size < 16L) return null
    val head = access.readExactly(0L, 16) ?: return null
    val previews = ArrayList<LongRange>()
    val orientation: Int
    if (isCr3 || looksLikeCr3(head)) {
      val exifs = ArrayList<ExifInterface>()
      scanCr3BoxesSeekable(access, 0L, size, previews, exifs, depth = 0, cancel = cancel)
      orientation = orientationOf(exifs)
    } else {
      orientation = readTiffPreviewsSeekable(access, previews, cancel)
    }
    for (range in previews.distinct().sortedByDescending { it.last - it.first }) {
      checkCancelled(cancel)
      val length = range.last - range.first + 1L
      if (length > MAX_SEEKABLE_PREVIEW_BYTES) continue
      val jpeg = access.readExactly(range.first, length.toInt()) ?: continue
      decodeRange(jpeg, 0, jpeg.size, maxSidePx, maxPixels, orientation)?.let { return it }
    }
    return null
  }

  /**
   * Estrae gli eventuali blocchi EXIF Canon CR3 (`CMT1` IFD0, `CMT2` ExifIFD, `CMT4` GPSIFD) incapsulati
   * come mini-TIFF leggibili da `ExifInterface`, cosi' [ShotExifPreserver] preserva marca, modello,
   * data di scatto, esposizione e GPS anche dai file CR3.
   */
  fun extractCr3ExifStreams(bytes: ByteArray): List<InputStream> {
    if (!looksLikeCr3(bytes)) return emptyList()
    val blobs = ArrayList<ByteArray>(3)
    scanCr3ExifOnly(bytes, 0, bytes.size, blobs, depth = 0)
    return blobs.map { ByteArrayInputStream(it) }
  }

  fun looksLikeCr3(bytes: ByteArray): Boolean =
    bytes.size >= 12 &&
      bytes[4] == 'f'.code.toByte() &&
      bytes[5] == 't'.code.toByte() &&
      bytes[6] == 'y'.code.toByte() &&
      bytes[7] == 'p'.code.toByte() &&
      bytes[8] == 'c'.code.toByte() &&
      bytes[9] == 'r'.code.toByte() &&
      bytes[10] == 'x'.code.toByte() &&
      bytes[11] == ' '.code.toByte()

  private fun decodeRange(
    input: ByteArray,
    start: Int,
    length: Int,
    maxSidePx: Int,
    maxPixels: Long,
    orientation: Int,
  ): Bitmap? {
    if (start < 0 || length <= 4 || start.toLong() + length > input.size) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(input, start, length, bounds)
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW < 1 || rawH < 1) return null

    val (targetW, targetH) = fitDimensions(rawW, rawH, maxSidePx.coerceAtLeast(1), maxPixels.coerceAtLeast(1L))
    var sample = 1
    while ((rawW / (sample * 2)) >= targetW && (rawH / (sample * 2)) >= targetH) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeByteArray(input, start, length, opts) ?: return null
    val scaled = if (decoded.width > targetW || decoded.height > targetH) {
      val (sw, sh) = fitDimensions(decoded.width, decoded.height, maxSidePx.coerceAtLeast(1), maxPixels.coerceAtLeast(1L))
      if (sw < decoded.width || sh < decoded.height) {
        Bitmap.createScaledBitmap(decoded, sw, sh, true).also {
          if (it !== decoded) decoded.recycle()
        }
      } else {
        decoded
      }
    } else {
      decoded
    }
    return applyOrientation(scaled, orientation)
  }

  private fun orientationOf(exifs: List<ExifInterface>): Int = exifs.firstNotNullOfOrNull { exif ->
    val raw = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
    raw.takeIf { it != ExifInterface.ORIENTATION_UNDEFINED }
  } ?: ExifInterface.ORIENTATION_UNDEFINED

  private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val (rotationDegrees, flipped) = when (orientation) {
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
      ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
      ExifInterface.ORIENTATION_TRANSPOSE -> 270 to true
      ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
      ExifInterface.ORIENTATION_TRANSVERSE -> 90 to true
      ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
      else -> return bitmap
    }
    val matrix = Matrix().apply {
      if (flipped) postScale(-1f, 1f)
      postRotate(rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
      if (it !== bitmap) bitmap.recycle()
    }
  }

  private fun fitDimensions(w: Int, h: Int, maxSide: Int, maxPixels: Long): Pair<Int, Int> {
    var scale = 1.0
    scale = min(scale, maxSide.toDouble() / max(w, h))
    scale = min(scale, sqrt(maxPixels.toDouble() / (w.toDouble() * h)))
    return max(1, (w * scale).roundToInt()) to max(1, (h * scale).roundToInt())
  }

  private fun readExif(input: ByteArray): ExifInterface? = try {
    ExifInterface(ByteArrayInputStream(input))
  } catch (_: IOException) {
    null
  } catch (_: RuntimeException) {
    null
  }

  private suspend fun readTiffPreviews(
    bytes: ByteArray,
    previews: MutableList<Range>,
    cancel: CancellationSignal,
  ) {
    if (bytes.size < 8) return
    val le = when {
      bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> true
      bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> false
      else -> return
    }
    if (u16(bytes, 2, le) != 42) return
    val first = u32(bytes, 4, le)
    val pending = ArrayDeque<Long>().apply { add(first) }
    val seen = HashSet<Long>()
    while (pending.isNotEmpty() && seen.size < MAX_IFDS) {
      checkCancelled(cancel)
      val offset = pending.removeFirst()
      if (offset <= 0L || offset + 2L > bytes.size || !seen.add(offset)) continue
      val ifdPos = offset.toInt()
      val count = u16(bytes, ifdPos, le)
      val entriesStart = ifdPos + 2
      val entriesEnd = entriesStart.toLong() + count.toLong() * 12L
      if (entriesEnd + 4L > bytes.size) continue

      var jpegStart = LongArray(0)
      var jpegLen = LongArray(0)
      var stripStarts = LongArray(0)
      var stripLens = LongArray(0)

      for (i in 0 until count) {
        val pos = entriesStart + i * 12
        val tag = u16(bytes, pos, le)
        val type = u16(bytes, pos + 2, le)
        val num = u32(bytes, pos + 4, le)
        when (tag) {
          330 -> readTiffValues(bytes, pos, type, num, le, 64).forEach(pending::addLast)
          513 -> jpegStart = readTiffValues(bytes, pos, type, num, le, 16)
          514 -> jpegLen = readTiffValues(bytes, pos, type, num, le, 16)
          273 -> stripStarts = readTiffValues(bytes, pos, type, num, le, 256)
          279 -> stripLens = readTiffValues(bytes, pos, type, num, le, 256)
        }
      }
      for (i in 0 until min(jpegStart.size, jpegLen.size)) {
        addJpegIfValid(bytes, jpegStart[i], jpegLen[i], previews)
      }
      for (i in 0 until min(stripStarts.size, stripLens.size)) {
        addJpegIfValid(bytes, stripStarts[i], stripLens[i], previews)
      }
      val nextOffset = u32(bytes, entriesEnd.toInt(), le)
      if (nextOffset > 0L) pending.addLast(nextOffset)
    }
  }

  private fun readTiffValues(
    bytes: ByteArray,
    entryPos: Int,
    type: Int,
    count: Long,
    le: Boolean,
    limit: Int,
  ): LongArray {
    val elemSize = when (type) {
      1, 2, 6, 7 -> 1
      3, 8 -> 2
      4, 9, 13 -> 4
      else -> return LongArray(0)
    }
    if (count <= 0L || count > limit) return LongArray(0)
    val n = count.toInt()
    val total = n.toLong() * elemSize
    val valuePos = if (total <= 4L) {
      entryPos + 8
    } else {
      val off = u32(bytes, entryPos + 8, le)
      if (off < 0L || off + total > bytes.size) return LongArray(0)
      off.toInt()
    }
    if (valuePos < 0 || valuePos.toLong() + total > bytes.size) return LongArray(0)
    return LongArray(n) { idx ->
      val p = valuePos + idx * elemSize
      when (elemSize) {
        1 -> (bytes[p].toInt() and 0xFF).toLong()
        2 -> u16(bytes, p, le).toLong()
        else -> u32(bytes, p, le)
      }
    }
  }

  private suspend fun scanCr3Boxes(
    bytes: ByteArray,
    start: Int,
    end: Int,
    previews: MutableList<Range>,
    exifs: MutableList<ExifInterface>,
    depth: Int,
    cancel: CancellationSignal,
  ) {
    if (depth > 8) return
    var offset = start
    var count = 0
    while (offset + 8 <= end && count++ < 4096) {
      checkCancelled(cancel)
      val size = u32(bytes, offset, le = false)
      val type = ascii(bytes, offset + 4, 4)
      val header = if (size == 1L) 16 else 8
      val length = when {
        size == 0L -> (end - offset).toLong()
        size == 1L && offset + 16 <= end -> i64be(bytes, offset + 8)
        else -> size
      }
      if (length < header || length > (end - offset).toLong()) return
      val body = offset + header
      val next = (offset + length).toInt()
      when (type) {
        "moov", "trak", "mdia", "minf", "stbl" ->
          scanCr3Boxes(bytes, body, next, previews, exifs, depth + 1, cancel)
        "uuid" -> if (next - body >= 16) {
          val high = i64be(bytes, body)
          val low = i64be(bytes, body + 8)
          when {
            high == CANON_PREVIEW_UUID_HIGH && low == CANON_PREVIEW_UUID_LOW && body + 24 <= next ->
              scanCr3Boxes(bytes, body + 24, next, previews, exifs, depth + 1, cancel)
            high == CANON_META_UUID_HIGH && low == CANON_META_UUID_LOW ->
              scanCr3Boxes(bytes, body + 16, next, previews, exifs, depth + 1, cancel)
          }
        }
        "CMT1", "CMT2", "CMT4" -> if (next - body in 8..MAX_CR3_META_BYTES) {
          val content = bytes.copyOfRange(body, next)
          val wrapped = when (type) {
            "CMT1" -> content
            "CMT2" -> wrapSubIfdAsTiff(content, 34665)
            else -> wrapSubIfdAsTiff(content, 34853)
          }
          wrapped?.let(::readExif)?.let(exifs::add)
        }
        "PRVW" -> if (next - body >= 16) {
          val n = u32(bytes, body + 12, le = false)
          if (n <= (next - body - 16).toLong()) addJpegIfValid(bytes, body + 16L, n, previews)
        }
      }
      offset = next
    }
  }

  /** Come [readTiffPreviews] ma a letture posizionali; restituisce l'orientamento EXIF dell'IFD0 (tag 274). */
  private suspend fun readTiffPreviewsSeekable(
    access: RawRandomAccess,
    previews: MutableList<LongRange>,
    cancel: CancellationSignal,
  ): Int {
    val size = access.size
    val header = access.readExactly(0L, 8) ?: return ExifInterface.ORIENTATION_UNDEFINED
    val le = when {
      header[0] == 'I'.code.toByte() && header[1] == 'I'.code.toByte() -> true
      header[0] == 'M'.code.toByte() && header[1] == 'M'.code.toByte() -> false
      else -> return ExifInterface.ORIENTATION_UNDEFINED
    }
    if (u16(header, 2, le) != 42) return ExifInterface.ORIENTATION_UNDEFINED
    val first = u32(header, 4, le)
    var orientation = ExifInterface.ORIENTATION_UNDEFINED
    val pending = ArrayDeque<Long>().apply { add(first) }
    val seen = HashSet<Long>()
    while (pending.isNotEmpty() && seen.size < MAX_IFDS) {
      checkCancelled(cancel)
      val offset = pending.removeFirst()
      if (offset <= 0L || offset + 2L > size || !seen.add(offset)) continue
      val countBytes = access.readExactly(offset, 2) ?: continue
      val count = u16(countBytes, 0, le)
      val tableLength = count.toLong() * 12L + 4L
      if (offset + 2L + tableLength > size) continue
      // La tabella dell'IFD (voci da 12 byte + offset dell'IFD seguente): pochi KiB al massimo.
      val table = access.readExactly(offset + 2L, tableLength.toInt()) ?: continue

      var jpegStart = LongArray(0)
      var jpegLen = LongArray(0)
      var stripStarts = LongArray(0)
      var stripLens = LongArray(0)
      for (i in 0 until count) {
        val pos = i * 12
        val tag = u16(table, pos, le)
        val type = u16(table, pos + 2, le)
        val num = u32(table, pos + 4, le)
        when (tag) {
          330 -> readTiffValuesSeekable(access, table, pos, type, num, le, 64).forEach(pending::addLast)
          513 -> jpegStart = readTiffValuesSeekable(access, table, pos, type, num, le, 16)
          514 -> jpegLen = readTiffValuesSeekable(access, table, pos, type, num, le, 16)
          273 -> stripStarts = readTiffValuesSeekable(access, table, pos, type, num, le, 256)
          279 -> stripLens = readTiffValuesSeekable(access, table, pos, type, num, le, 256)
          274 -> if (seen.size == 1 && type == 3 && num == 1L) orientation = u16(table, pos + 8, le)
        }
      }
      for (i in 0 until min(jpegStart.size, jpegLen.size)) {
        addJpegIfValidSeekable(access, jpegStart[i], jpegLen[i], previews)
      }
      for (i in 0 until min(stripStarts.size, stripLens.size)) {
        addJpegIfValidSeekable(access, stripStarts[i], stripLens[i], previews)
      }
      val nextOffset = u32(table, count * 12, le)
      if (nextOffset > 0L) pending.addLast(nextOffset)
    }
    return orientation
  }

  private fun readTiffValuesSeekable(
    access: RawRandomAccess,
    table: ByteArray,
    entryPos: Int,
    type: Int,
    count: Long,
    le: Boolean,
    limit: Int,
  ): LongArray {
    val elemSize = when (type) {
      1, 2, 6, 7 -> 1
      3, 8 -> 2
      4, 9, 13 -> 4
      else -> return LongArray(0)
    }
    if (count <= 0L || count > limit) return LongArray(0)
    val n = count.toInt()
    val total = n * elemSize
    val (values, base) = if (total <= 4) {
      table to entryPos + 8
    } else {
      val off = u32(table, entryPos + 8, le)
      if (off < 0L || off + total > access.size) return LongArray(0)
      (access.readExactly(off, total) ?: return LongArray(0)) to 0
    }
    return LongArray(n) { idx ->
      val p = base + idx * elemSize
      when (elemSize) {
        1 -> (values[p].toInt() and 0xFF).toLong()
        2 -> u16(values, p, le).toLong()
        else -> u32(values, p, le)
      }
    }
  }

  /** Come [scanCr3Boxes] ma a letture posizionali: si leggono solo intestazioni dei box, `CMT1..4` e `PRVW`. */
  private suspend fun scanCr3BoxesSeekable(
    access: RawRandomAccess,
    start: Long,
    end: Long,
    previews: MutableList<LongRange>,
    exifs: MutableList<ExifInterface>,
    depth: Int,
    cancel: CancellationSignal,
  ) {
    if (depth > 8) return
    var offset = start
    var count = 0
    while (offset + 8L <= end && count++ < 4096) {
      checkCancelled(cancel)
      val headerBytes = access.readExactly(offset, if (offset + 16L <= end) 16 else 8) ?: return
      val size = u32(headerBytes, 0, le = false)
      val type = ascii(headerBytes, 4, 4)
      val header = if (size == 1L) 16 else 8
      val length = when {
        size == 0L -> end - offset
        size == 1L && headerBytes.size >= 16 -> i64be(headerBytes, 8)
        else -> size
      }
      if (length < header || length > end - offset) return
      val body = offset + header
      val next = offset + length
      when (type) {
        "moov", "trak", "mdia", "minf", "stbl" ->
          scanCr3BoxesSeekable(access, body, next, previews, exifs, depth + 1, cancel)
        "uuid" -> if (next - body >= 16L) {
          val id = access.readExactly(body, 16) ?: return
          val high = i64be(id, 0)
          val low = i64be(id, 8)
          when {
            high == CANON_PREVIEW_UUID_HIGH && low == CANON_PREVIEW_UUID_LOW && body + 24L <= next ->
              scanCr3BoxesSeekable(access, body + 24L, next, previews, exifs, depth + 1, cancel)
            high == CANON_META_UUID_HIGH && low == CANON_META_UUID_LOW ->
              scanCr3BoxesSeekable(access, body + 16L, next, previews, exifs, depth + 1, cancel)
          }
        }
        "CMT1", "CMT2", "CMT4" -> if (next - body in 8L..MAX_CR3_META_BYTES.toLong()) {
          val content = access.readExactly(body, (next - body).toInt())
          val wrapped = when {
            content == null -> null
            type == "CMT1" -> content
            type == "CMT2" -> wrapSubIfdAsTiff(content, 34665)
            else -> wrapSubIfdAsTiff(content, 34853)
          }
          wrapped?.let(::readExif)?.let(exifs::add)
        }
        "PRVW" -> if (next - body >= 16L) {
          val prvw = access.readExactly(body, 16) ?: return
          val n = u32(prvw, 12, le = false)
          if (n <= next - body - 16L) addJpegIfValidSeekable(access, body + 16L, n, previews)
        }
      }
      offset = next
    }
  }

  private fun addJpegIfValidSeekable(access: RawRandomAccess, at: Long, length: Long, previews: MutableList<LongRange>) {
    if (previews.size >= MAX_PREVIEWS) return
    if (at < 0L || length < 4L || at + length > access.size) return
    val soi = access.readExactly(at, 2) ?: return
    if ((soi[0].toInt() and 0xFF) == 0xFF && (soi[1].toInt() and 0xFF) == 0xD8) {
      previews += at until at + length
    }
  }

  private fun scanCr3ExifOnly(
    bytes: ByteArray,
    start: Int,
    end: Int,
    out: MutableList<ByteArray>,
    depth: Int,
  ) {
    if (depth > 8) return
    var offset = start
    var count = 0
    while (offset + 8 <= end && count++ < 4096) {
      val size = u32(bytes, offset, le = false)
      val type = ascii(bytes, offset + 4, 4)
      val header = if (size == 1L) 16 else 8
      val length = when {
        size == 0L -> (end - offset).toLong()
        size == 1L && offset + 16 <= end -> i64be(bytes, offset + 8)
        else -> size
      }
      if (length < header || length > (end - offset).toLong()) return
      val body = offset + header
      val next = (offset + length).toInt()
      when (type) {
        "moov", "trak", "mdia", "minf", "stbl" -> scanCr3ExifOnly(bytes, body, next, out, depth + 1)
        "uuid" -> if (next - body >= 16) {
          val high = i64be(bytes, body)
          val low = i64be(bytes, body + 8)
          if (high == CANON_META_UUID_HIGH && low == CANON_META_UUID_LOW) {
            scanCr3ExifOnly(bytes, body + 16, next, out, depth + 1)
          }
        }
        "CMT1", "CMT2", "CMT4" -> if (next - body in 8..MAX_CR3_META_BYTES) {
          val content = bytes.copyOfRange(body, next)
          val wrapped = when (type) {
            "CMT1" -> content
            "CMT2" -> wrapSubIfdAsTiff(content, 34665)
            else -> wrapSubIfdAsTiff(content, 34853)
          }
          if (wrapped != null) out += wrapped
        }
      }
      offset = next
    }
  }

  private fun wrapSubIfdAsTiff(input: ByteArray, tag: Int): ByteArray? {
    if (input.size < 8) return null
    val order = when (ascii(input, 0, 2)) {
      "II" -> ByteOrder.LITTLE_ENDIAN
      "MM" -> ByteOrder.BIG_ENDIAN
      else -> return null
    }
    val root = input.size + (input.size % 2)
    val output = ByteBuffer.wrap(input.copyOf(root + 18)).order(order)
    val original = output.getInt(4)
    if (original !in 8 until input.size) return null
    output.putInt(4, root)
    output.position(root)
    output.putShort(1).putShort(tag.toShort()).putShort(4).putInt(1).putInt(original).putInt(0)
    return output.array()
  }

  private fun addJpegIfValid(bytes: ByteArray, at: Long, length: Long, previews: MutableList<Range>) {
    if (previews.size >= MAX_PREVIEWS) return
    if (at < 0L || length < 4L || at + length > bytes.size) return
    val pos = at.toInt()
    if ((bytes[pos].toInt() and 0xFF) == 0xFF && (bytes[pos + 1].toInt() and 0xFF) == 0xD8) {
      previews += Range(pos, length.toInt())
    }
  }

  private suspend fun scanEmbeddedJpegs(bytes: ByteArray, cancel: CancellationSignal): List<Range> = buildList {
    var i = 0
    while (i <= bytes.size - 4 && size < 64) {
      if (i and 65535 == 0) checkCancelled(cancel)
      if (bytes[i] != 0xFF.toByte() || bytes[i + 1] != 0xD8.toByte() || bytes[i + 2] != 0xFF.toByte()) {
        i++
        continue
      }
      val end = findJpegEnd(bytes, i)
      if (end > i) {
        add(Range(i, end - i))
        i = end
      } else {
        i++
      }
    }
  }

  private fun findJpegEnd(bytes: ByteArray, start: Int): Int {
    var i = start + 2
    var display = false
    var scan = false
    while (i < bytes.size - 1) {
      if (bytes[i++] != 0xFF.toByte()) {
        if (!scan) return -1
        continue
      }
      while (i < bytes.size && bytes[i] == 0xFF.toByte()) i++
      if (i == bytes.size) return -1
      val marker = bytes[i++].toInt() and 0xFF
      if (marker == 0xD9) return if (display && scan) i else -1
      if (marker == 0xD8) return -1
      if (scan && (marker == 0 || marker in 0xD0..0xD7)) continue
      if (i > bytes.size - 2) return -1
      val length = u16(bytes, i, le = false)
      if (length < 2 || length > bytes.size - i) return -1
      if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
        display = length >= 8 && (bytes[i + 2].toInt() and 0xFF) == 8
      }
      if (marker == 0xC3 || marker in 0xC5..0xC7 || marker in 0xC9..0xCB || marker in 0xCD..0xCF) {
        return -1
      }
      if (marker == 0xDA) {
        if (!display) return -1
        scan = true
      }
      i += length
    }
    return -1
  }

  private fun u16(bytes: ByteArray, pos: Int, le: Boolean): Int {
    val a = bytes[pos].toInt() and 0xFF
    val b = bytes[pos + 1].toInt() and 0xFF
    return if (le) a or (b shl 8) else (a shl 8) or b
  }

  private fun u32(bytes: ByteArray, pos: Int, le: Boolean): Long {
    val a = (bytes[pos].toInt() and 0xFF).toLong()
    val b = (bytes[pos + 1].toInt() and 0xFF).toLong()
    val c = (bytes[pos + 2].toInt() and 0xFF).toLong()
    val d = (bytes[pos + 3].toInt() and 0xFF).toLong()
    return if (le) a or (b shl 8) or (c shl 16) or (d shl 24)
    else (a shl 24) or (b shl 16) or (c shl 8) or d
  }

  private fun i64be(bytes: ByteArray, pos: Int): Long =
    (u32(bytes, pos, le = false) shl 32) or u32(bytes, pos + 4, le = false)

  private fun ascii(bytes: ByteArray, pos: Int, len: Int): String =
    String(bytes, pos, len, Charsets.ISO_8859_1)

  private suspend fun checkCancelled(cancel: CancellationSignal) {
    currentCoroutineContext().ensureActive()
    if (cancel.isCanceled) throw CancellationException("Decodifica RAW annullata.")
  }

  private const val MAX_IFDS = 96
  private const val MAX_PREVIEWS = 96
  private const val MAX_CR3_META_BYTES = 1_048_576

  /** Un'anteprima incorporata piu' grande di cosi' non e' un'anteprima: si lascia al percorso completo (che ha il suo tetto). */
  private const val MAX_SEEKABLE_PREVIEW_BYTES = 64L * 1024 * 1024
  private val CANON_PREVIEW_UUID_HIGH = 0xeaf42b5e1c984b88UL.toLong()
  private val CANON_PREVIEW_UUID_LOW = 0xb9fbb7dc406e4d16UL.toLong()
  private val CANON_META_UUID_HIGH = 0x85c0b687820f11e0UL.toLong()
  private val CANON_META_UUID_LOW = 0x8111f4ce462b6a48UL.toLong()
}
