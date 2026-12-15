package dev.pampa.mycloudgallery.core.imaging.placeholder

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.model.ThumbHash
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import org.junit.Test

/** La tinta istantanea (Wave A1): il colore medio dai caratteri del Base64 e' quello dai byte dell'intestazione, senza decodificare. */
class ThumbHashTintTest {

  /** Il colore medio dai byte, com'e' in `ThumbHashAlgorithm.averageArgb` di core-metadata (che questo modulo non vede). */
  private fun fromBytes(hash: ByteArray): Int {
    fun u8(i: Int) = hash[i].toInt() and 0xFF
    fun channel(value: Double): Int = Math.round(255.0 * min(1.0, max(0.0, value))).toInt()
    if (hash.size < 3) return 0xFF808080.toInt()
    val header24 = u8(0) or (u8(1) shl 8) or (u8(2) shl 16)
    val l = (header24 and 63) / 63.0
    val p = ((header24 shr 6) and 63) / 31.5 - 1
    val q = ((header24 shr 12) and 63) / 31.5 - 1
    val hasAlpha = (header24 shr 23) != 0
    val a = if (hasAlpha && hash.size > 5) (u8(5) and 15) / 15.0 else 1.0
    val b = l - 2.0 / 3.0 * p
    val r = (3.0 * l - b + q) / 2.0
    val g = r - q
    return (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
  }

  @Test
  fun dalBase64EDaiByteEsceLoStessoColore() {
    val random = Random(11)
    repeat(2_000) {
      val bytes = ByteArray(1 + random.nextInt(36)).also(random::nextBytes)
      val hash = ThumbHash.of(bytes)
      assertWithMessage(hash.base64).that(ThumbHashTint.averageArgb(hash)).isEqualTo(fromBytes(bytes))
    }
  }

  @Test
  fun conLaTrasparenzaContaLAlfaMedia() {
    val header24 = 40 or (20 shl 6) or (50 shl 12) or (1 shl 23)
    val withAlpha = byteArrayOf(header24.toByte(), (header24 shr 8).toByte(), (header24 shr 16).toByte(), 0x05, 0x00, 0x3A, 0x11, 0x22)
    val tint = ThumbHashTint.averageArgb(ThumbHash.of(withAlpha))
    assertThat(tint ushr 24).isEqualTo(Math.round(255.0 * 10 / 15).toInt())
    assertThat(tint).isEqualTo(fromBytes(withAlpha))
    // Senza il sesto byte l'alfa media e' piena.
    assertThat(ThumbHashTint.averageArgb(ThumbHash.of(withAlpha.copyOf(5))) ushr 24).isEqualTo(0xFF)
  }

  @Test
  fun unHashDiMenoDiTreByteEGrigio() {
    assertThat(ThumbHashTint.averageArgb(ThumbHash.of(byteArrayOf(1)))).isEqualTo(ThumbHashTint.NEUTRAL)
    assertThat(ThumbHashTint.averageArgb(ThumbHash.of(byteArrayOf(1, 2)))).isEqualTo(ThumbHashTint.NEUTRAL)
  }
}
