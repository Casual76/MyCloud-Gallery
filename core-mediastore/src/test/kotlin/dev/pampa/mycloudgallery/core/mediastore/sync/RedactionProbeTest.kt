package dev.pampa.mycloudgallery.core.mediastore.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaStore
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audit 7 (cantiere 1): la sonda dell'oscuramento. Senza `ACCESS_MEDIA_LOCATION` Android azzera solo i valori dei tag GPS dell'EXIF e le
 * proprieta' di luogo dell'XMP: dove non ce ne sono i byte sono gli originali e l'impronta e' quella vera. Nel dubbio la sonda dice "toccato" e la
 * foto aspetta il permesso (D9).
 */
@RunWith(AndroidJUnit4::class)
class RedactionProbeTest {

  private val store = FakeMediaStore().apply { addVolume(VOLUME) }
  private var nextId = 1L

  private fun untouched(bytes: ByteArray, mime: String = "image/jpeg"): Boolean = runBlocking {
    val row = store.put(
      MediaStoreRow(
        volume = VOLUME, id = nextId++, type = RowType.IMAGE, displayName = "f$nextId", relativePath = "Pictures/", mime = mime,
        size = bytes.size.toLong(), dateModifiedMs = 1_000,
      ),
      bytes,
    )
    RedactionProbe.untouched(store.openAsSeen(row))
  }

  @Test
  fun unJpegSenzaGpsEIntattoUnoConIlGpsNo() {
    assertThat(untouched(FakeMediaContent.jpegWithExif(4_000, seed = 1, gps = false))).isTrue()
    assertThat(untouched(FakeMediaContent.jpegWithExif(4_000, seed = 1, gps = true))).isFalse()
  }

  @Test
  fun unExifIllegibileONessunFormatoNotoVuolDireAspettare() {
    // L'EXIF finto dei test di sempre: l'intestazione TIFF non si legge.
    assertThat(untouched(FakeMediaContent.jpeg(4_000, seed = 2))).isFalse()
    assertThat(untouched(FakeMediaContent.mp4(4_000, seed = 2), mime = "image/heif")).isFalse()
    assertThat(untouched(jpeg(app1("Qualcos'altro\u0000".latin1() + ByteArray(20))))).isFalse()
  }

  @Test
  fun lXmpConUnLuogoOMotionPhotoOConTracceDiOscuramentoVuolDireAspettare() {
    val clean = xmp("<x:xmpmeta><rdf:Description xmp:CreatorTool=\"Camera\"/></x:xmpmeta>")
    assertThat(untouched(jpeg(clean))).isTrue()
    // Motion Photo / MicroVideo: il video MP4 accodato puo' avere GPS oscurato da MediaProvider (D9 fail-closed).
    assertThat(untouched(jpeg(xmp("<x:xmpmeta><rdf:Description GCamera:MotionPhoto=\"1\"/></x:xmpmeta>")))).isFalse()
    assertThat(untouched(jpeg(xmp("<x:xmpmeta><rdf:Description GCamera:MicroVideo=\"1\"/></x:xmpmeta>")))).isFalse()
    // JPEG con dati accodati dopo EOI (`FF D9`): possibile container MP4 Motion Photo -> fail-closed.
    assertThat(untouched(jpeg(clean) + "ftypmp42".latin1())).isFalse()
    assertThat(untouched(jpeg(xmp("<x:xmpmeta><exif:GPSLatitude>43,46.5N</exif:GPSLatitude></x:xmpmeta>")))).isFalse()
    assertThat(untouched(jpeg(xmp("<x:xmpmeta><photoshop:City>Firenze</photoshop:City></x:xmpmeta>")))).isFalse()
    // Gli zeri lasciati dove c'era una proprieta' oscurata.
    val zeroed = xmp("<x:xmpmeta>") + ByteArray(16) + "</x:xmpmeta>".latin1()
    assertThat(untouched(jpeg(app1(zeroed)))).isFalse()
  }

  @Test
  fun unPngSenzaMetadatiEIntattoConGpsOLuogoNo() {
    val ihdr = chunk("IHDR", ByteArray(13))
    val idat = chunk("IDAT", ByteArray(64) { it.toByte() })
    val iend = chunk("IEND", ByteArray(0))
    assertThat(untouched(png(ihdr, idat, iend), mime = "image/png")).isTrue()
    val gpsExif = FakeMediaContent.exifJpegHeader(gps = true).let { it.copyOfRange(12, it.size - 4) }
    assertThat(untouched(png(ihdr, chunk("eXIf", gpsExif), idat, iend), mime = "image/png")).isFalse()
    val placeXmp = "XML:com.adobe.xmp\u0000<x:xmpmeta><photoshop:Country>Italia</photoshop:Country></x:xmpmeta>".latin1()
    assertThat(untouched(png(ihdr, chunk("tEXt", placeXmp), idat, iend), mime = "image/png")).isFalse()
    // Senza IEND (troncato): nel dubbio si aspetta.
    assertThat(untouched(png(ihdr, idat), mime = "image/png")).isFalse()
  }

  @Test
  fun ilGpsSiTrovaAncheInBigEndian_eTagXmpSubIfdTroncatiSonoFailClosed() {
    // "MM", 42, IFD0 a 8 con un tag GPSInfo (0x8825).
    val tiff = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01, 0x88.toByte(), 0x25, 0x00, 0x04, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x1A, 0x00, 0x00, 0x00, 0x00)
    assertThat(RedactionProbe.tiffHasGps(tiff, 0)).isTrue()
    assertThat(RedactionProbe.tiffHasGps(byteArrayOf(0x4D, 0x4D, 0x00, 0x2B), 0)).isNull()
    // TAG_XMP (0x02BC) in TIFF -> fail-closed (true).
    val withXmp = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01, 0x02, 0xBC.toByte(), 0x00, 0x01, 0x00, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x1A, 0x00, 0x00, 0x00, 0x00)
    assertThat(RedactionProbe.tiffHasGps(withXmp, 0)).isTrue()
    // TAG_SUB_IFD (0x014A) in TIFF -> fail-closed (true).
    val withSubIfd = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01, 0x01, 0x4A, 0x00, 0x04, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x1A, 0x00, 0x00, 0x00, 0x00)
    assertThat(RedactionProbe.tiffHasGps(withSubIfd, 0)).isTrue()
    // IFD0 troncato sul puntatore next-IFD -> fail-closed (null).
    val truncatedNext = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01, 0x01, 0x0F, 0x00, 0x02, 0x00, 0x00, 0x00, 0x04, 0x46, 0x61, 0x6B, 0x00)
    assertThat(RedactionProbe.tiffHasGps(truncatedNext, 0)).isNull()
    // Catena > 2 IFD (IFD0 -> IFD1 -> IFD2 != 0): non ispezionato -> fail-closed (null).
    val threeIfds = byteArrayOf(
      0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
      // IFD0 a 8: 0 entry, next = 14
      0x00, 0x00, 0x00, 0x00, 0x00, 0x0E,
      // IFD1 a 14: 0 entry, next = 20 (IFD2 presente)
      0x00, 0x00, 0x00, 0x00, 0x00, 0x14,
    )
    assertThat(RedactionProbe.tiffHasGps(threeIfds, 0)).isNull()
  }

  // --- Costruzione dei file --------------------------------------------------------------------------------

  private fun String.latin1(): ByteArray = toByteArray(Charsets.ISO_8859_1)

  private fun app1(payload: ByteArray): ByteArray {
    val length = payload.size + 2
    return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length ushr 8).toByte(), (length and 0xFF).toByte()) + payload
  }

  private fun xmp(text: String): ByteArray = app1("http://ns.adobe.com/xap/1.0/\u0000".latin1() + text.latin1())

  private fun jpeg(vararg segments: ByteArray): ByteArray {
    var out = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
    segments.forEach { out += it }
    out += byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x08)
    return out + ByteArray(256) { (it * 31).toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
  }

  private fun chunk(type: String, data: ByteArray): ByteArray {
    val n = data.size
    val length = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    return length + type.latin1() + data + ByteArray(4)
  }

  private fun png(vararg chunks: ByteArray): ByteArray {
    var out = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    chunks.forEach { out += it }
    return out
  }

  private companion object {
    const val VOLUME = "external_primary"
  }
}
