package dev.pampa.mycloudgallery.core.imaging.decode

import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal

/**
 * Porta di ripiego verso `:engine-viewer-graphics` per i formati grafici non gestiti nativamente da `ImageDecoder`
 * (RAW CR2/CR3/NEF/ARW/DNG, TIFF, PSD/PSB, SVG/SVGZ).
 *
 * Resta un'interfaccia Android pura in `core-imaging` (nessuna dipendenza da `:engine-ui`, Compose o `:engine-viewer`):
 * `:app` la lega a `FluidViewerRegistry` (`FluidGraphicFormatDecoder`), mentre i test e i moduli core usano
 * [NoGraphicFormatDecoder]. I formati standard (JPEG, PNG, HEIC, AVIF, WebP, GIF, video) restano sul percorso nativo.
 */
interface GraphicFormatDecoder {

  /** Vero se questo decodificatore gestisce in ripiego il formato o MIME indicato. */
  fun supports(mime: String?, format: ImageFormat? = null): Boolean

  /** Decodifica una miniatura da un URI locale (MediaStore), lato lungo al massimo [maxSidePx]. */
  suspend fun decodeUri(uri: Uri, mime: String?, maxSidePx: Int, cancel: CancellationSignal): Bitmap?

  /** Decodifica un'immagine da [bytes] (locale o NAS) rispettando [maxSidePx] e [maxPixels]. */
  suspend fun decodeBytes(
    bytes: ImageBytes,
    mime: String?,
    format: ImageFormat?,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap?
}

/** Nessun decodificatore esteso: il comportamento resta quello di `ImageDecoder` di piattaforma. */
object NoGraphicFormatDecoder : GraphicFormatDecoder {
  override fun supports(mime: String?, format: ImageFormat?): Boolean = false

  override suspend fun decodeUri(uri: Uri, mime: String?, maxSidePx: Int, cancel: CancellationSignal): Bitmap? = null

  override suspend fun decodeBytes(
    bytes: ImageBytes,
    mime: String?,
    format: ImageFormat?,
    maxSidePx: Int,
    maxPixels: Long,
    cancel: CancellationSignal,
  ): Bitmap? = null
}
