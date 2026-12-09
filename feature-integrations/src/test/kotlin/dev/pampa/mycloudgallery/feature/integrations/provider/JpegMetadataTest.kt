package dev.pampa.mycloudgallery.feature.integrations.provider

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 7 (Wave 2D): le miniature del provider dei documenti non portano mai metadati. Da un JPEG si tolgono EXIF (con il GPS), XMP, commenti e le APP che
 * non sono il profilo colore; si tengono JFIF, Adobe e ICC; i pixel restano quelli. Un file rovinato non diventa una miniatura (si fallisce chiusi).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegMetadataTest {

  private fun segment(marker: Int, payload: ByteArray): ByteArray {
    val length = payload.size + 2
    return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + payload
  }

  private fun plainJpeg(): ByteArray {
    val out = ByteArrayOutputStream()
    Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0x336699) }.compress(Bitmap.CompressFormat.JPEG, 90, out)
    return out.toByteArray()
  }

  /** [jpeg] con dei segmenti in piu' subito dopo SOI: EXIF con il GPS, XMP, un commento, un profilo ICC, una APP13. */
  private fun withMetadata(jpeg: ByteArray): ByteArray {
    val exif = segment(0xE1, "Exif\u0000\u0000GPSLatitude=43.77;GPSLongitude=11.25".toByteArray(Charsets.ISO_8859_1))
    val xmp = segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta>exif:GPSLatitude</x:xmpmeta>".toByteArray(Charsets.ISO_8859_1))
    val comment = segment(0xFE, "Casa di Mario, via Roma 1".toByteArray(Charsets.ISO_8859_1))
    val icc = segment(0xE2, "ICC_PROFILE\u0000\u0001\u0001profilo".toByteArray(Charsets.ISO_8859_1))
    val iptc = segment(0xED, "Photoshop 3.0\u0000luogo".toByteArray(Charsets.ISO_8859_1))
    return jpeg.copyOfRange(0, 2) + exif + xmp + comment + icc + iptc + jpeg.copyOfRange(2, jpeg.size)
  }

  private fun contains(bytes: ByteArray, text: String): Boolean = String(bytes, Charsets.ISO_8859_1).contains(text)

  @Test
  fun siTolgonoExifGpsXmpCommentiEIptc_SiTieneIlProfiloColore() {
    val dirty = withMetadata(plainJpeg())
    assertThat(JpegMetadata.hasMetadata(dirty)).isTrue()
    val clean = JpegMetadata.strip(dirty)!!
    assertThat(JpegMetadata.hasMetadata(clean)).isFalse()
    assertThat(contains(clean, "GPS")).isFalse()
    assertThat(contains(clean, "Exif")).isFalse()
    assertThat(contains(clean, "xmpmeta")).isFalse()
    assertThat(contains(clean, "Mario")).isFalse()
    assertThat(contains(clean, "Photoshop")).isFalse()
    assertThat(contains(clean, "ICC_PROFILE")).isTrue()
    // I pixel restano: si decodifica come prima.
    val decoded = BitmapFactory.decodeByteArray(clean, 0, clean.size)
    assertThat(decoded.width).isEqualTo(64)
    assertThat(decoded.height).isEqualTo(48)
  }

  @Test
  fun unFileRovinatoNonDiventaUnaMiniatura() {
    assertThat(JpegMetadata.strip(ByteArray(0))).isNull()
    assertThat(JpegMetadata.strip("GIF89a".toByteArray())).isNull()
    val truncated = withMetadata(plainJpeg()).copyOfRange(0, 30)
    assertThat(JpegMetadata.strip(truncated)).isNull()
  }

  @Test
  fun laMiniaturaRicompressaENuovaPiccolaESenzaMetadati() = runBlocking {
    val jpeg = ThumbnailJpeg.encode(Bitmap.createBitmap(1_200, 900, Bitmap.Config.ARGB_8888), 256)!!
    assertThat(JpegMetadata.hasMetadata(jpeg)).isFalse()
    val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
    assertThat(maxOf(decoded.width, decoded.height)).isEqualTo(256)
  }
}
