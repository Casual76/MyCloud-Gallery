package dev.pampa.mycloudgallery.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize
import com.caverock.androidsvg.SVG
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidViewerContent
import dev.antigravity.fluidengine.viewer.FluidViewerOptions
import dev.antigravity.fluidengine.viewer.FluidViewerRegistry
import dev.antigravity.fluidengine.viewer.FluidViewerSource
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.imaging.decode.GraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.ImageBytes
import dev.pampa.mycloudgallery.core.imaging.decode.ImageFormat
import dev.pampa.mycloudgallery.core.imaging.decode.ImageSniffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decodificatore di ripiego su `:engine-viewer` + `:engine-viewer-graphics` per i formati grafici estesi
 * (RAW CR2/CR3/NEF/ARW/DNG, TIFF, PSD/PSB, SVG/SVGZ).
 *
 * Chiude B1 e M6:
 * - per richieste sopra i 1024 px (editor, rotazione VE-4, visore a schermo intero):
 *   - TIFF passa da `FluidViewerRegistry.open` (`FluidViewerContent.Pages` → piena risoluzione);
 *   - Camera RAW (CR2/CR3/NEF/ARW) passa da [RawFullPreviewDecoder] (anteprima JPEG incorporata a piena risoluzione):
 *     da un file o PFD seekable si leggono solo IFD/box e l'anteprima ([RawFullPreviewDecoder.decodeSeekable]);
 *   - SVG/SVGZ viene rasterizzato con `AndroidSVG` (senza DTD/ENTITY) alla risoluzione richiesta;
 * - per le miniature della griglia (`<= 1024 px`) e per PSD/DNG passa da `FluidViewerRegistry.thumbnail`.
 */
class FluidGraphicFormatDecoder(context: Context) : GraphicFormatDecoder {

  private val appContext: Context = context.applicationContext

  override fun supports(mime: String?, format: ImageFormat?): Boolean =
    format?.isExtendedGraphic == true || ImageSniffer.isExtendedGraphicMime(mime)

  override suspend fun decodeUri(
    uri: Uri,
    mime: String?,
    maxSidePx: Int,
    cancel: CancellationSignal,
  ): Bitmap? {
    checkCancelled(cancel)
    val side = max(maxSidePx, 1)
    val maxPixels = min(side.toLong() * side.toLong(), MAX_FULL_PIXELS)
    val name = syntheticNameFor(mime, null)
    return try {
      if (side > MAX_THUMB_SIDE) {
        when {
          isTiff(mime, null) -> decodeTiffUri(uri, mime, name, side, maxPixels, cancel)?.let { return it }
          isSvg(mime, null) -> {
            val rawBytes = readUriBounded(uri, MAX_SVG_BYTES, cancel) ?: return null
            return decodeSvgBytes(rawBytes, side, maxPixels, cancel)
          }
          isCameraRaw(mime, null) -> {
            // File locale o PFD di un file vero: solo IFD/box e l'anteprima scelta, nessuna copia del RAW intero.
            decodeRawSeekable(uri, isCr3(mime, null), side, maxPixels, cancel)?.let { return it }
            // Flusso non seekable, oppure nessuna anteprima dichiarata: lettura completa (MakerNote, miniatura EXIF).
            val rawBytes = readUriBounded(uri, MAX_GRAPHIC_COPY_BYTES, cancel) ?: return null
            val cr3 = isCr3(mime, null) || RawFullPreviewDecoder.looksLikeCr3(rawBytes)
            return RawFullPreviewDecoder.decode(rawBytes, cr3, side, maxPixels, cancel)
          }
        }
      }
      val thumbSide = side.coerceIn(1, MAX_THUMB_SIDE)
      FluidViewerSource.of(
        context = appContext,
        uri = uri,
        name = name,
        mimeType = mime,
        maxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
      ).use { source ->
        val img = FluidViewerRegistry.thumbnail(
          context = appContext,
          source = source,
          sizePx = thumbSide,
          options = FluidViewerOptions(sourceMaxCopyBytes = MAX_GRAPHIC_COPY_BYTES),
        )
        checkCancelled(cancel)
        img?.asAndroidBitmap()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: OutOfMemoryError) {
      GalleryLog.w(TAG) { "memoria esaurita nella decodifica grafica estesa" }
      null
    } catch (e: Exception) {
      GalleryLog.d(TAG) { "grafica estesa non decodificata: ${e.javaClass.simpleName}" }
      null
    }
  }

  override suspend fun decodeBytes(
    bytes: ImageBytes,
    mime: String?,
    format: ImageFormat?,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    checkCancelled(cancel)
    val cacheDir = File(appContext.cacheDir, "fluid-viewer")
    val name = syntheticNameFor(mime, format)
    val side = max(maxSidePx, 1)
    val effectiveMaxPixels = maxPixels.coerceIn(1L, MAX_FULL_PIXELS)
    val options = FluidViewerOptions(
      imageMaxPixels = effectiveMaxPixels,
      sourceMaxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
    )
    return try {
      if (side > MAX_THUMB_SIDE) {
        when {
          isTiff(mime, format) -> {
            val tiffSource = FluidViewerSource.of(
              name = name,
              cacheDir = cacheDir,
              mimeType = mime ?: "image/tiff",
              sizeBytes = bytes.sizeBytes,
              maxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
            ) { bytes.openStream() }
            val doc = try {
              FluidViewerRegistry.open(appContext, tiffSource, options)
            } catch (t: Throwable) {
              runCatching { tiffSource.close() }
              throw t
            }
            doc.use { opened ->
              val pages = (opened.content as? FluidViewerContent.Pages)?.source
              if (pages != null && pages.count > 0) {
                checkCancelled(cancel)
                val pageSize = pages.size(0)
                val target = fitTarget(pageSize.width, pageSize.height, side, effectiveMaxPixels)
                val rendered = pages.render(0, target).asAndroidBitmap()
                checkCancelled(cancel)
                return rendered
              }
            }
          }
          isSvg(mime, format) -> {
            val raw = bytes.openStream().use { readStreamBounded(it, MAX_SVG_BYTES, cancel, bytes.sizeBytes) } ?: return null
            return decodeSvgBytes(raw, side, effectiveMaxPixels, cancel)
          }
          isCameraRaw(mime, format) -> {
            // In caso di OOM o anteprima non trovata su un RAW enorme, il visore ripiega sulla miniatura a 1024 px invece di fallire.
            val fullRaw = try {
              val raw = bytes.openStream().use { readStreamBounded(it, MAX_GRAPHIC_COPY_BYTES, cancel, bytes.sizeBytes) }
              if (raw != null) {
                val cr3 = isCr3(mime, format) || RawFullPreviewDecoder.looksLikeCr3(raw)
                RawFullPreviewDecoder.decode(raw, cr3, side, effectiveMaxPixels, cancel)
              } else {
                null
              }
            } catch (e: CancellationException) {
              throw e
            } catch (_: OutOfMemoryError) {
              GalleryLog.w(TAG) { "memoria esaurita sulla decodifica RAW piena: ripiego su miniatura 1024 px" }
              null
            }
            if (fullRaw != null) return fullRaw
          }
        }
      }
      FluidViewerSource.of(
        name = name,
        cacheDir = cacheDir,
        mimeType = mime,
        sizeBytes = bytes.sizeBytes,
        maxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
      ) { bytes.openStream() }.use { source ->
        val img = FluidViewerRegistry.thumbnail(
          context = appContext,
          source = source,
          sizePx = side.coerceAtMost(MAX_THUMB_SIDE),
          options = options,
        )
        checkCancelled(cancel)
        img?.asAndroidBitmap()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: OutOfMemoryError) {
      GalleryLog.w(TAG) { "memoria esaurita nella decodifica grafica estesa" }
      null
    } catch (e: Exception) {
      GalleryLog.d(TAG) { "decodifica grafica estesa non riuscita: ${e.javaClass.simpleName}" }
      null
    }
  }

  private suspend fun decodeTiffUri(
    uri: Uri,
    mime: String?,
    name: String,
    side: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    val options = FluidViewerOptions(
      imageMaxPixels = maxPixels,
      sourceMaxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
    )
    val source = FluidViewerSource.of(
      context = appContext,
      uri = uri,
      name = name,
      mimeType = mime ?: "image/tiff",
      maxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
    )
    val doc = try {
      FluidViewerRegistry.open(appContext, source, options)
    } catch (t: Throwable) {
      runCatching { source.close() }
      throw t
    }
    return doc.use { opened ->
      val pages = (opened.content as? FluidViewerContent.Pages)?.source ?: return@use null
      if (pages.count <= 0) return@use null
      checkCancelled(cancel)
      val pageSize = pages.size(0)
      val target = fitTarget(pageSize.width, pageSize.height, side, maxPixels)
      val rendered = pages.render(0, target).asAndroidBitmap()
      checkCancelled(cancel)
      rendered
    }
  }

  private suspend fun decodeSvgBytes(
    input: ByteArray,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    checkCancelled(cancel)
    val compressed = input.size >= 2 && input[0] == 31.toByte() && input[1] == 139.toByte()
    val xml = if (compressed) {
      GZIPInputStream(ByteArrayInputStream(input)).use { gz ->
        readStreamBounded(gz, MAX_SVG_BYTES, cancel) ?: return null
      }
    } else {
      input
    }
    // Difesa XXE: rifiuta qualsiasi dichiarazione DTD o entita' esterna (come FluidGraphicsFamily).
    val header = String(xml, Charsets.ISO_8859_1).replace("\u0000", "")
    if (header.contains("<!DOCTYPE", ignoreCase = true) || header.contains("<!ENTITY", ignoreCase = true)) {
      return null
    }
    checkCancelled(cancel)
    val svg = SVG.getFromInputStream(ByteArrayInputStream(xml)) ?: return null
    val viewBox = svg.documentViewBox
    val width = svg.documentWidth.takeIf { it.isFinite() && it > 0f }
    val height = svg.documentHeight.takeIf { it.isFinite() && it > 0f }
    val ratio = svg.documentAspectRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val rawW = (width ?: height?.times(ratio) ?: viewBox?.width()?.takeIf { it.isFinite() && it > 0f } ?: 300f).coerceIn(1f, 100_000f)
    val rawH = (height ?: (rawW / ratio)).coerceIn(1f, 100_000f)
    // Scala verso `maxSidePx` preservando l'aspect ratio (un SVG piccolo si rasterizza nitido fino a `maxSidePx`).
    val target = fitVectorTarget(rawW.toDouble(), rawH.toDouble(), maxSidePx, maxPixels)
    val picture = svg.renderToPicture(ceil(rawW).toInt().coerceAtLeast(1), ceil(rawH).toInt().coerceAtLeast(1))
    val out = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawPicture(picture, Rect(0, 0, target.width, target.height))
    checkCancelled(cancel)
    return out
  }

  /**
   * Il percorso RAW per una sorgente seekable: un file locale o un `ParcelFileDescriptor` con dimensione nota (un file
   * vero del MediaStore, non una pipe). `null` se la sorgente non e' seekable o nessuna anteprima dichiarata si decodifica.
   */
  private suspend fun decodeRawSeekable(
    uri: Uri,
    isCr3: Boolean,
    side: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? {
    if (uri.scheme == "file") {
      val file = uri.path?.let(::File)?.takeIf { it.isFile } ?: return null
      return FileInputStream(file).use { input ->
        RawFullPreviewDecoder.decodeSeekable(ChannelRawAccess(input.channel), isCr3, side, maxPixels, cancel)
      }
    }
    val pfd = try {
      appContext.contentResolver.openFileDescriptor(uri, "r")
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    } ?: return null
    // `statSize` < 0: pipe o socket di un provider che genera i byte al volo, non seekable -> percorso a flusso.
    if (pfd.statSize <= 0L) {
      runCatching { pfd.close() }
      return null
    }
    return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
      RawFullPreviewDecoder.decodeSeekable(ChannelRawAccess(input.channel), isCr3, side, maxPixels, cancel)
    }
  }

  private suspend fun readUriBounded(uri: Uri, maxBytes: Long, cancel: CancellationSignal): ByteArray? {
    val stream = if (uri.scheme == "file") {
      uri.path?.let { File(it) }?.takeIf { it.isFile }?.inputStream()
    } else {
      appContext.contentResolver.openInputStream(uri)
    } ?: return null
    val knownSize = if (uri.scheme == "file") uri.path?.let { File(it).length() }?.takeIf { it > 0L } else null
    return stream.use { readStreamBounded(it, maxBytes, cancel, knownSize) }
  }

  /**
   * Legge al massimo [maxBytes]. Con [expectedSize] noto: rifiuta subito un file oltre il tetto (invece di leggerne 128 MiB
   * per poi scartarli) e legge in un solo array della misura giusta, senza i raddoppi di un `ByteArrayOutputStream` e la
   * copia finale. Un file cambiato nel frattempo (piu' corto o piu' lungo) resta corretto: si ripiega sul percorso generico.
   */
  private suspend fun readStreamBounded(
    stream: InputStream,
    maxBytes: Long,
    cancel: CancellationSignal,
    expectedSize: Long? = null,
  ): ByteArray? {
    val out: ByteArrayOutputStream
    var total: Long
    if (expectedSize != null && expectedSize > 0L) {
      if (expectedSize > maxBytes) throw IOException("File grafico oltre il limite di $maxBytes byte.")
      val exact = ByteArray(expectedSize.toInt())
      var filled = 0
      while (filled < exact.size) {
        checkCancelled(cancel)
        val n = stream.read(exact, filled, min(exact.size - filled, EXACT_READ_CHUNK))
        if (n < 0) return exact.copyOf(filled)
        filled += n
      }
      val extra = stream.read()
      if (extra < 0) return exact
      if (exact.size.toLong() + 1L > maxBytes) throw IOException("File grafico oltre il limite di $maxBytes byte.")
      out = ByteArrayOutputStream(exact.size + 64 * 1024)
      out.write(exact)
      out.write(extra)
      total = exact.size.toLong() + 1L
    } else {
      out = ByteArrayOutputStream()
      total = 0L
    }
    val buf = ByteArray(64 * 1024)
    while (true) {
      checkCancelled(cancel)
      val n = stream.read(buf)
      if (n < 0) break
      total += n
      if (total > maxBytes) throw IOException("File grafico oltre il limite di $maxBytes byte.")
      out.write(buf, 0, n)
    }
    return out.toByteArray()
  }

  private suspend fun checkCancelled(cancel: CancellationSignal) {
    currentCoroutineContext().ensureActive()
    if (cancel.isCanceled) throw CancellationException("Decodifica grafica annullata.")
  }

  private fun isTiff(mime: String?, format: ImageFormat?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase()
    return norm == "image/tiff" || norm == "image/x-tiff" || (norm == null && format == ImageFormat.TIFF_RAW)
  }

  private fun isSvg(mime: String?, format: ImageFormat?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase()
    return norm == "image/svg+xml" || norm == "image/svg+xml-compressed" || format == ImageFormat.SVG
  }

  private fun isCr3(mime: String?, format: ImageFormat?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase()
    return norm == "image/x-canon-cr3" || format == ImageFormat.CR3
  }

  private fun isCameraRaw(mime: String?, format: ImageFormat?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase()
    return norm in CAMERA_RAW_MIMES || format == ImageFormat.CR3
  }

  private fun fitTarget(width: Int, height: Int, maxSide: Int, maxPixels: Long): IntSize {
    if (width <= 0 || height <= 0) return IntSize(maxSide, maxSide)
    var scale = 1.0
    scale = min(scale, maxSide.toDouble() / max(width, height))
    scale = min(scale, sqrt(maxPixels.coerceAtLeast(1L).toDouble() / (width.toDouble() * height)))
    return IntSize(
      width = max(1, (width * scale).roundToInt()),
      height = max(1, (height * scale).roundToInt()),
    )
  }

  private fun fitVectorTarget(width: Double, height: Double, maxSide: Int, maxPixels: Long): IntSize {
    val longSide = max(width, height).coerceAtLeast(1.0)
    // Un SVG piccolo (es. 24x24 o 300x200) si rasterizza nitido almeno fino a min(2048, maxSide);
    // uno gia' ad alta risoluzione mantiene la propria misura fino a maxSide / maxPixels.
    val desiredLong = longSide.coerceIn(min(MIN_VECTOR_LONG_SIDE, maxSide).toDouble(), maxSide.toDouble())
    var scale = desiredLong / longSide
    scale = min(scale, sqrt(maxPixels.coerceAtLeast(1L).toDouble() / (width * height).coerceAtLeast(1.0)))
    return IntSize(
      width = max(1, (width * scale).roundToInt()),
      height = max(1, (height * scale).roundToInt()),
    )
  }

  companion object {
    private const val TAG = "FluidGraphicDecoder"
    private const val MAX_THUMB_SIDE = 1024
    private const val MIN_VECTOR_LONG_SIDE = 2048
    private const val MAX_SVG_BYTES = 8L * 1024 * 1024
    private const val MAX_GRAPHIC_COPY_BYTES = 128L * 1024 * 1024
    private const val MAX_FULL_PIXELS = 16L * 1024 * 1024
    private const val EXACT_READ_CHUNK = 1 shl 20
    private val CAMERA_RAW_MIMES = setOf(
      "image/x-canon-cr2",
      "image/x-canon-cr3",
      "image/x-nikon-nef",
      "image/x-sony-arw",
    )

    internal fun syntheticNameFor(mime: String?, format: ImageFormat?): String = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
      "image/x-canon-cr2" -> "media.cr2"
      "image/x-canon-cr3" -> "media.cr3"
      "image/x-nikon-nef" -> "media.nef"
      "image/x-sony-arw" -> "media.arw"
      "image/x-adobe-dng", "image/dng" -> "media.dng"
      "image/tiff", "image/x-tiff" -> "media.tiff"
      "image/vnd.adobe.photoshop", "image/x-photoshop", "image/psd" -> "media.psd"
      "image/svg+xml" -> "media.svg"
      "image/svg+xml-compressed" -> "media.svgz"
      else -> when (format) {
        ImageFormat.CR3 -> "media.cr3"
        ImageFormat.PSD -> "media.psd"
        ImageFormat.SVG -> "media.svg"
        ImageFormat.TIFF_RAW -> "media.tiff"
        else -> "media.bin"
      }
    }
  }
}
