package dev.pampa.mycloudgallery.feature.integrations.provider

import android.graphics.Bitmap
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Cantiere 7 (Wave 2D): le miniature del provider dei documenti (`openDocumentThumbnail`). DocumentsUI le chiede mentre sfoglia (Gmail "Allega file",
// "Documento" di WhatsApp e Telegram) e le mostra nella griglia: senza, ogni foto era un'icona grigia.
//
// Le regole:
//  - **solo la cache locale**: la miniatura viene da una porta ([DocumentThumbnailSource]) che `:app` lega alla pipeline delle miniature **senza** il
//    gradino che legge l'originale dal NAS (`ThumbContext` non visibile): mai un originale scaricato per una miniatura;
//  - **mai metadati**: la miniatura e' un JPEG nuovo, ricompresso dai pixel (`Bitmap.compress` non scrive EXIF), e poi ripulito ancora per costruzione
//    ([JpegMetadata.strip]): niente EXIF, niente GPS, niente XMP, niente commenti. Se il file non si capisce, nessuna miniatura (si fallisce chiusi);
//  - **mai un nascosto**: chi la chiede passa dalla vista di adesso e dal filtro finale dei nascosti prima e dopo la lettura (`LibraryMediaDocuments`).

/** Un'anteprima **locale** di un media (lato lungo vicino a `sizePx`), o null se non c'e' in cache. Mai l'originale letto dal NAS. */
fun interface DocumentThumbnailSource {
  suspend fun bitmap(ref: MediaRef, sizePx: Int): Bitmap?
}

/** Il JPEG di una miniatura: ridotta a [maxSide] se serve, qualita' [QUALITY], senza metadati. */
object ThumbnailJpeg {
  const val QUALITY: Int = 85
  const val MIN_SIDE: Int = 64
  const val MAX_SIDE: Int = 1_024

  suspend fun encode(bitmap: Bitmap, maxSide: Int): ByteArray? = withContext(Dispatchers.Default) {
    val side = maxSide.coerceIn(MIN_SIDE, MAX_SIDE)
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= 0) return@withContext null
    val scaled = if (longest > side) {
      val ratio = side.toFloat() / longest
      Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).roundToInt().coerceAtLeast(1), (bitmap.height * ratio).roundToInt().coerceAtLeast(1), true)
    } else {
      bitmap
    }
    try {
      val out = ByteArrayOutputStream(32 * 1024)
      if (!scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) return@withContext null
      JpegMetadata.strip(out.toByteArray())
    } finally {
      if (scaled !== bitmap) scaled.recycle()
    }
  }
}

/**
 * Toglie da un JPEG ogni segmento che puo' portare dati dell'utente: APP1 (EXIF, GPS, XMP), APP3..APP13 e APP15, i commenti (COM) e le APP2 che non
 * sono un profilo colore. Tiene APP0 (JFIF), APP14 (Adobe: la trasformazione dei colori) e il profilo ICC (nessun dato dell'utente, i colori giusti).
 * Dal primo `SOS` in poi copia i byte come sono (sono i pixel). Un file che non e' un JPEG ben formato da' null: chi chiama non consegna niente.
 */
object JpegMetadata {

  private const val MARKER = 0xFF
  private const val SOI = 0xD8
  private const val EOI = 0xD9
  private const val SOS = 0xDA
  private const val APP0 = 0xE0
  private const val APP1 = 0xE1
  private const val APP2 = 0xE2
  private const val APP14 = 0xEE
  private const val APP15 = 0xEF
  private const val COM = 0xFE
  private val ICC = "ICC_PROFILE".toByteArray(Charsets.US_ASCII)

  fun strip(jpeg: ByteArray): ByteArray? {
    if (jpeg.size < 4 || u(jpeg, 0) != MARKER || u(jpeg, 1) != SOI) return null
    val out = ByteArrayOutputStream(jpeg.size)
    out.write(MARKER)
    out.write(SOI)
    var at = 2
    while (at < jpeg.size) {
      if (u(jpeg, at) != MARKER) return null
      // Riempimento: piu' 0xFF di fila prima del marcatore.
      var m = at + 1
      while (m < jpeg.size && u(jpeg, m) == MARKER) m++
      if (m >= jpeg.size) return null
      val marker = u(jpeg, m)
      at = m + 1
      when {
        marker == EOI -> {
          out.write(MARKER)
          out.write(EOI)
          return out.toByteArray()
        }
        marker in 0xD0..0xD7 || marker == 0x01 -> {
          out.write(MARKER)
          out.write(marker)
        }
        else -> {
          if (at + 2 > jpeg.size) return null
          val length = (u(jpeg, at) shl 8) or u(jpeg, at + 1)
          if (length < 2 || at + length > jpeg.size) return null
          val keep = when {
            marker == APP0 || marker == APP14 -> true
            marker == APP2 -> startsWith(jpeg, at + 2, length - 2, ICC)
            marker == APP1 || marker in 0xE3..APP15 || marker == COM -> false
            else -> true
          }
          if (keep) {
            out.write(MARKER)
            out.write(marker)
            out.write(jpeg, at, length)
          }
          at += length
          if (marker == SOS) {
            // I dati compressi fino alla fine: sono i pixel (nessun segmento di metadati dopo SOS in un JPEG di base).
            out.write(jpeg, at, jpeg.size - at)
            return out.toByteArray()
          }
        }
      }
    }
    return null
  }

  /** Vero se [jpeg] contiene ancora un segmento con dati dell'utente (EXIF/XMP, commenti): per i test e per un controllo finale. */
  fun hasMetadata(jpeg: ByteArray): Boolean {
    if (jpeg.size < 4 || u(jpeg, 0) != MARKER || u(jpeg, 1) != SOI) return false
    var at = 2
    while (at + 4 <= jpeg.size) {
      if (u(jpeg, at) != MARKER) return false
      val marker = u(jpeg, at + 1)
      if (marker == SOS || marker == EOI) return false
      if (marker in 0xD0..0xD7 || marker == 0x01 || marker == MARKER) {
        at += if (marker == MARKER) 1 else 2
        continue
      }
      if (marker == APP1 || marker == COM || marker in 0xE3..APP15 && marker != APP14) return true
      if (marker == APP2 && !startsWith(jpeg, at + 4, ((u(jpeg, at + 2) shl 8) or u(jpeg, at + 3)) - 2, ICC)) return true
      at += 2 + ((u(jpeg, at + 2) shl 8) or u(jpeg, at + 3))
    }
    return false
  }

  private fun u(bytes: ByteArray, i: Int): Int = bytes[i].toInt() and 0xFF

  private fun startsWith(bytes: ByteArray, from: Int, length: Int, prefix: ByteArray): Boolean {
    if (length < prefix.size || from + prefix.size > bytes.size) return false
    for (k in prefix.indices) if (bytes[from + k] != prefix[k]) return false
    return true
  }
}
