package dev.pampa.mycloudgallery.core.metadata.format

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import org.junit.Test

/**
 * Wave A1 (prestazioni 120 Hz): la decodifica con le basi del coseno precalcolate da' **gli stessi pixel, bit per bit**, della decodifica di
 * prima (qui ricopiata com'era, [referenceDecode]); il colore medio dall'intestazione ([ThumbHashAlgorithm.averageArgb]) e' la componente
 * continua, senza decodificare niente.
 */
class ThumbHashAlgorithmTest {

  @Test
  fun leTabelleDelCosenoDannoGliStessiPixelDiPrima_bitPerBit() {
    val random = Random(42)
    val hashes = buildList {
      // Hash veri, codificati da immagini a caso (con e senza trasparenza, orizzontali e verticali).
      repeat(40) { k ->
        val w = 1 + random.nextInt(60)
        val h = 1 + random.nextInt(60)
        val rgba = ByteArray(w * h * 4).also(random::nextBytes)
        if (k % 2 == 0) for (i in 3 until rgba.size step 4) rgba[i] = 0xFF.toByte()
        add(ThumbHashAlgorithm.encode(w, h, rgba))
      }
      // Hash arbitrari, anche troppo corti o troppo lunghi.
      repeat(60) { add(ByteArray(random.nextInt(40)).also(random::nextBytes)) }
    }
    val sizes = listOf(1 to 1, 32 to 32, 32 to 24, 18 to 32, 7 to 3, 200 to 5)
    for ((index, hash) in hashes.withIndex()) {
      for ((w, h) in sizes) {
        assertWithMessage("hash $index a ${w}x$h").that(ThumbHashAlgorithm.decode(hash, w, h)).isEqualTo(referenceDecode(hash, w, h))
      }
    }
  }

  @Test
  fun ilColoreMedioELaComponenteContinua() {
    val random = Random(3)
    repeat(200) {
      // Scale di L, P e Q a zero: ogni pixel decodificato e' la sola componente continua.
      val l = random.nextInt(64)
      val p = random.nextInt(64)
      val q = random.nextInt(64)
      val header24 = l or (p shl 6) or (q shl 12)
      val header16 = 7
      val hash = byteArrayOf(header24.toByte(), (header24 shr 8).toByte(), (header24 shr 16).toByte(), header16.toByte(), (header16 shr 8).toByte(), 0x5A, 0x3C)
      val average = ThumbHashAlgorithm.averageArgb(hash)
      assertThat(ThumbHashAlgorithm.decode(hash, 4, 4).toSet()).containsExactly(average)
    }
  }

  @Test
  fun ilColoreMedioDiUnColorePienoEQuelColore() {
    for ((r, g, b) in listOf(Triple(220, 40, 40), Triple(40, 200, 60), Triple(30, 60, 220), Triple(250, 250, 250), Triple(5, 5, 5))) {
      val rgba = ByteArray(16 * 16 * 4)
      for (i in 0 until 16 * 16) {
        rgba[i * 4] = r.toByte()
        rgba[i * 4 + 1] = g.toByte()
        rgba[i * 4 + 2] = b.toByte()
        rgba[i * 4 + 3] = 0xFF.toByte()
      }
      val average = ThumbHashAlgorithm.averageArgb(ThumbHashAlgorithm.encode(16, 16, rgba))
      assertThat(average ushr 24).isEqualTo(0xFF)
      assertThat(abs(((average shr 16) and 0xFF) - r)).isAtMost(8)
      assertThat(abs(((average shr 8) and 0xFF) - g)).isAtMost(8)
      assertThat(abs((average and 0xFF) - b)).isAtMost(8)
    }
  }

  @Test
  fun unHashCortoDaIlGrigioNeutroEUnoTrasparenteLaSuaAlfa() {
    assertThat(ThumbHashAlgorithm.averageArgb(ByteArray(0))).isEqualTo(0xFF808080.toInt())
    assertThat(ThumbHashAlgorithm.averageArgb(byteArrayOf(1, 2))).isEqualTo(0xFF808080.toInt())
    // Con la trasparenza (bit 23) l'alfa media sta nel nibble basso del sesto byte: 5/15 -> 85.
    val header24 = 32 or (32 shl 6) or (32 shl 12) or (1 shl 23)
    val hash = byteArrayOf(header24.toByte(), (header24 shr 8).toByte(), (header24 shr 16).toByte(), 0x05, 0x00, 0x05)
    assertThat(ThumbHashAlgorithm.averageArgb(hash) ushr 24).isEqualTo(85)
  }

  /** La decodifica com'era prima delle tabelle (una chiamata a `cos` per termine e per pixel): il riferimento dei pixel. */
  private fun referenceDecode(hash: ByteArray, w: Int, h: Int): IntArray {
    fun u8(i: Int) = hash[i].toInt() and 0xFF
    fun channel(value: Double): Int = Math.round(255.0 * min(1.0, max(0.0, value))).toInt()
    val width = max(1, w)
    val height = max(1, h)
    if (hash.size < 5) return IntArray(width * height) { 0xFF808080.toInt() }
    val header24 = u8(0) or (u8(1) shl 8) or (u8(2) shl 16)
    val header16 = u8(3) or (u8(4) shl 8)
    val lDc = (header24 and 63) / 63.0
    val pDc = ((header24 shr 6) and 63) / 31.5 - 1
    val qDc = ((header24 shr 12) and 63) / 31.5 - 1
    val lScale = ((header24 shr 18) and 31) / 31.0
    val hasAlpha = (header24 shr 23) != 0
    val pScale = ((header16 shr 3) and 63) / 63.0
    val qScale = ((header16 shr 9) and 63) / 63.0
    val landscape = (header16 shr 15) != 0
    val lx = max(3, if (landscape) (if (hasAlpha) 5 else 7) else header16 and 7)
    val ly = max(3, if (landscape) header16 and 7 else (if (hasAlpha) 5 else 7))
    val aDc = if (hasAlpha && hash.size > 5) (u8(5) and 15) / 15.0 else 1.0
    val aScale = if (hasAlpha && hash.size > 5) (u8(5) shr 4) / 15.0 else 0.0
    var nibbleIndex = 0
    val acStart = if (hasAlpha) 6 else 5
    fun readAc(nx: Int, ny: Int, scale: Double): DoubleArray {
      val list = ArrayList<Double>()
      for (cy in 0 until ny) {
        var cx = if (cy > 0) 0 else 1
        while (cx * ny < nx * (ny - cy)) {
          val byteAt = acStart + (nibbleIndex shr 1)
          val value = if (byteAt < hash.size) {
            val nibble = (u8(byteAt) shr ((nibbleIndex and 1) shl 2)) and 15
            (nibble / 7.5 - 1) * scale
          } else {
            0.0
          }
          nibbleIndex++
          list += value
          cx++
        }
      }
      return list.toDoubleArray()
    }
    val lAc = readAc(lx, ly, lScale)
    val pAc = readAc(3, 3, pScale * 1.25)
    val qAc = readAc(3, 3, qScale * 1.25)
    val aAc = if (hasAlpha) readAc(5, 5, aScale) else DoubleArray(0)
    val out = IntArray(width * height)
    val fx = DoubleArray(max(lx, 5))
    val fy = DoubleArray(max(ly, 5))
    for (y in 0 until height) {
      for (cy in fy.indices) fy[cy] = cos(PI / height * (y + 0.5) * cy)
      for (x in 0 until width) {
        for (cx in fx.indices) fx[cx] = cos(PI / width * (x + 0.5) * cx)
        var l = lDc
        var p = pDc
        var q = qDc
        var a = aDc
        var j = 0
        for (cy in 0 until ly) {
          val fy2 = fy[cy] * 2
          var cx = if (cy > 0) 0 else 1
          while (cx * ly < lx * (ly - cy)) {
            l += lAc[j] * fx[cx] * fy2
            cx++
            j++
          }
        }
        j = 0
        for (cy in 0 until 3) {
          val fy2 = fy[cy] * 2
          var cx = if (cy > 0) 0 else 1
          while (cx < 3 - cy) {
            val f = fx[cx] * fy2
            p += pAc[j] * f
            q += qAc[j] * f
            cx++
            j++
          }
        }
        if (hasAlpha) {
          j = 0
          for (cy in 0 until 5) {
            val fy2 = fy[cy] * 2
            var cx = if (cy > 0) 0 else 1
            while (cx < 5 - cy) {
              a += aAc[j] * fx[cx] * fy2
              cx++
              j++
            }
          }
        }
        val b = l - 2.0 / 3.0 * p
        val r = (3.0 * l - b + q) / 2.0
        val g = r - q
        out[y * width + x] = (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
      }
    }
    return out
  }
}
