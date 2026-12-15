package dev.pampa.mycloudgallery.core.imaging.placeholder

import dev.pampa.mycloudgallery.core.model.ThumbHash
import kotlin.math.max
import kotlin.math.min

/**
 * La tinta istantanea di una cella (Wave A1, 120 Hz): il colore medio di un [ThumbHash] letto **dai primi caratteri del suo Base64**,
 * senza decodificare il segnaposto, senza decodificare il Base64 in un array e senza allocare. E' la componente continua di L, P e Q
 * (e dell'alfa, se l'hash ne ha) dell'algoritmo pubblico: lo stesso conto di `ThumbHashAlgorithm.averageArgb` di `core-metadata`, che
 * questo modulo non vede (grafo del §1.1 di `docs/fase3-progetto.md`). La cella la dipinge nello stesso fotogramma in cui compare,
 * mentre il segnaposto sfocato si decodifica fuori dal thread principale.
 */
object ThumbHashTint {

  /** Il grigio neutro di un hash troppo corto per avere un colore medio (meno di 3 byte). */
  const val NEUTRAL: Int = 0xFF808080.toInt()

  /** Il colore medio di [hash], ARGB non premoltiplicato. */
  fun averageArgb(hash: ThumbHash): Int {
    val text = hash.base64
    // I primi 4 caratteri sono i byte 0-2 (l'intestazione a 24 bit); un '=' fra loro vuol dire meno di 3 byte.
    if (text.length < 4 || text[2] == '=' || text[3] == '=') return NEUTRAL
    val c0 = sextet(text[0])
    val c1 = sextet(text[1])
    val c2 = sextet(text[2])
    val c3 = sextet(text[3])
    if ((c0 or c1 or c2 or c3) < 0) return NEUTRAL
    val byte0 = (c0 shl 2) or (c1 shr 4)
    val byte1 = ((c1 and 15) shl 4) or (c2 shr 2)
    val byte2 = ((c2 and 3) shl 6) or c3
    val header24 = byte0 or (byte1 shl 8) or (byte2 shl 16)
    val l = (header24 and 63) / 63.0
    val p = ((header24 shr 6) and 63) / 31.5 - 1
    val q = ((header24 shr 12) and 63) / 31.5 - 1
    val hasAlpha = (header24 shr 23) != 0
    // L'alfa media sta nel nibble basso del sesto byte (byte 5 = caratteri 6 e 7), se c'e'.
    val a = if (hasAlpha) alphaDc(text) ?: 1.0 else 1.0
    val b = l - 2.0 / 3.0 * p
    val r = (3.0 * l - b + q) / 2.0
    val g = r - q
    return (channel(a) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
  }

  private fun alphaDc(text: String): Double? {
    if (text.length < 8 || text[6] == '=' || text[7] == '=') return null
    val c6 = sextet(text[6])
    val c7 = sextet(text[7])
    if ((c6 or c7) < 0) return null
    val byte5 = ((c6 and 3) shl 6) or c7
    return (byte5 and 15) / 15.0
  }

  /** Il valore a 6 bit di un carattere del Base64 standard; -1 se non lo e'. */
  private fun sextet(c: Char): Int = when (c) {
    in 'A'..'Z' -> c - 'A'
    in 'a'..'z' -> c - 'a' + 26
    in '0'..'9' -> c - '0' + 52
    '+' -> 62
    '/' -> 63
    else -> -1
  }

  private fun channel(value: Double): Int = Math.round(255.0 * min(1.0, max(0.0, value))).toInt()
}
