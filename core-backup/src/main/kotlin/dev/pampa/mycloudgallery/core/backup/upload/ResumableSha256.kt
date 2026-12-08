package dev.pampa.mycloudgallery.core.backup.upload

/**
 * **C2 (audit 1, cantiere 3)**: uno SHA-256 (FIPS 180-4) il cui stato **si salva e si riprende**. `MessageDigest("SHA-256")` di Android non si
 * serializza: una rilettura di verifica di un video da 4 GB su un Wi-Fi lento supera i 10 minuti di un lavoro di Android, il lavoro viene fermato e
 * la rilettura ricomincia da zero, all'infinito. Con questo stato la rilettura riprende dall'ultimo punto salvato ([ResumableNasVerifier]).
 *
 * Lo stato e' piccolo e completo: le otto parole `H0..H7` (32 byte), i byte gia' passati (8 byte) e il blocco incompleto (meno di 64 byte). Lo
 * stesso input, comunque spezzato e comunque ripreso, da' esattamente il digest di `MessageDigest` (provato in `ResumableSha256Test`, anche ai
 * confini di 55, 56, 64 byte e di 64 MiB). Puro Kotlin, nessuna dipendenza, deterministico. Nessun dato dell'utente nel `toString`.
 */
class ResumableSha256 private constructor(
  private val h: IntArray,
  private var total: Long,
  private val pending: ByteArray,
  private var pendingLength: Int,
) {

  constructor() : this(INITIAL.copyOf(), 0L, ByteArray(BLOCK_BYTES), 0)

  /** La tabella dei messaggi di un blocco (riusata: nessuna allocazione per blocco). */
  private val w = IntArray(ROUNDS)

  /** I byte passati finora. */
  val totalBytes: Long get() = total

  /** Aggiunge [length] byte di [input] da [offset]. */
  fun update(input: ByteArray, offset: Int = 0, length: Int = input.size - offset) {
    require(offset >= 0 && length >= 0 && offset + length <= input.size) { "Intervallo non valido." }
    var off = offset
    var left = length
    total += left
    if (pendingLength > 0) {
      val take = minOf(BLOCK_BYTES - pendingLength, left)
      System.arraycopy(input, off, pending, pendingLength, take)
      pendingLength += take
      off += take
      left -= take
      if (pendingLength < BLOCK_BYTES) return
      compress(pending, 0)
      pendingLength = 0
    }
    while (left >= BLOCK_BYTES) {
      compress(input, off)
      off += BLOCK_BYTES
      left -= BLOCK_BYTES
    }
    if (left > 0) {
      System.arraycopy(input, off, pending, 0, left)
      pendingLength = left
    }
  }

  /** Il digest dei byte passati finora (32 byte). Non cambia lo stato: si puo' continuare ad aggiungere. */
  fun digest(): ByteArray = copy().finish()

  /** Una copia indipendente dello stato. */
  fun copy(): ResumableSha256 = ResumableSha256(h.copyOf(), total, pending.copyOf(), pendingLength)

  /**
   * Lo stato da salvare: `H0..H7` (32 byte, big-endian), i byte passati (8 byte, big-endian), la lunghezza del blocco incompleto (1 byte) e i suoi
   * byte. Al piu' 32 + 8 + 1 + 63 = 104 byte.
   */
  fun snapshot(): ByteArray {
    val out = ByteArray(HEADER_BYTES + pendingLength)
    for (i in 0 until WORDS) putInt(out, i * 4, h[i])
    putLong(out, WORDS * 4, total)
    out[WORDS * 4 + 8] = pendingLength.toByte()
    System.arraycopy(pending, 0, out, HEADER_BYTES, pendingLength)
    return out
  }

  private fun finish(): ByteArray {
    val bits = total * 8
    val padLength = if (pendingLength < LENGTH_AT) LENGTH_AT - pendingLength else BLOCK_BYTES + LENGTH_AT - pendingLength
    val pad = ByteArray(padLength + 8)
    pad[0] = 0x80.toByte()
    putLong(pad, padLength, bits)
    update(pad, 0, pad.size)
    check(pendingLength == 0) { "Riempimento sbagliato." }
    val out = ByteArray(DIGEST_BYTES)
    for (i in 0 until WORDS) putInt(out, i * 4, h[i])
    return out
  }

  private fun compress(block: ByteArray, off: Int) {
    val w = w
    for (t in 0 until 16) {
      val i = off + t * 4
      w[t] = ((block[i].toInt() and 0xff) shl 24) or
        ((block[i + 1].toInt() and 0xff) shl 16) or
        ((block[i + 2].toInt() and 0xff) shl 8) or
        (block[i + 3].toInt() and 0xff)
    }
    for (t in 16 until ROUNDS) {
      val x = w[t - 15]
      val y = w[t - 2]
      val s0 = Integer.rotateRight(x, 7) xor Integer.rotateRight(x, 18) xor (x ushr 3)
      val s1 = Integer.rotateRight(y, 17) xor Integer.rotateRight(y, 19) xor (y ushr 10)
      w[t] = w[t - 16] + s0 + w[t - 7] + s1
    }
    var a = h[0]
    var b = h[1]
    var c = h[2]
    var d = h[3]
    var e = h[4]
    var f = h[5]
    var g = h[6]
    var hh = h[7]
    for (t in 0 until ROUNDS) {
      val bigS1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
      val ch = (e and f) xor (e.inv() and g)
      val t1 = hh + bigS1 + ch + K[t] + w[t]
      val bigS0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
      val maj = (a and b) xor (a and c) xor (b and c)
      val t2 = bigS0 + maj
      hh = g
      g = f
      f = e
      e = d + t1
      d = c
      c = b
      b = a
      a = t1 + t2
    }
    h[0] += a
    h[1] += b
    h[2] += c
    h[3] += d
    h[4] += e
    h[5] += f
    h[6] += g
    h[7] += hh
  }

  override fun toString(): String = "ResumableSha256($total B)"

  companion object {
    const val DIGEST_BYTES: Int = 32
    private const val BLOCK_BYTES = 64
    private const val LENGTH_AT = 56
    private const val WORDS = 8
    private const val ROUNDS = 64

    /** `H0..H7` (32), byte passati (8), lunghezza del blocco incompleto (1). */
    private const val HEADER_BYTES = WORDS * 4 + 8 + 1

    /** Il piu' lungo stato possibile ([snapshot]). */
    const val MAX_SNAPSHOT_BYTES: Int = HEADER_BYTES + BLOCK_BYTES - 1

    /**
     * Lo stato salvato da [snapshot], o null se non e' uno stato valido (lunghezza sbagliata, blocco incompleto che non torna con i byte passati):
     * chi riprende ricomincia allora da capo, mai da uno stato inventato.
     */
    fun restore(state: ByteArray): ResumableSha256? {
      if (state.size < HEADER_BYTES || state.size > MAX_SNAPSHOT_BYTES) return null
      val pendingLength = state[WORDS * 4 + 8].toInt() and 0xff
      if (pendingLength >= BLOCK_BYTES || state.size != HEADER_BYTES + pendingLength) return null
      val total = getLong(state, WORDS * 4)
      if (total < 0 || total % BLOCK_BYTES != pendingLength.toLong()) return null
      val h = IntArray(WORDS) { getInt(state, it * 4) }
      val pending = ByteArray(BLOCK_BYTES)
      System.arraycopy(state, HEADER_BYTES, pending, 0, pendingLength)
      return ResumableSha256(h, total, pending, pendingLength)
    }

    /** Il digest in esadecimale minuscolo (come `Sha256`). */
    fun hex(digest: ByteArray): String = PhoneReading.hex(digest)

    private fun putInt(out: ByteArray, at: Int, v: Int) {
      out[at] = (v ushr 24).toByte()
      out[at + 1] = (v ushr 16).toByte()
      out[at + 2] = (v ushr 8).toByte()
      out[at + 3] = v.toByte()
    }

    private fun putLong(out: ByteArray, at: Int, v: Long) {
      for (i in 0 until 8) out[at + i] = (v ushr (56 - 8 * i)).toByte()
    }

    private fun getInt(src: ByteArray, at: Int): Int =
      ((src[at].toInt() and 0xff) shl 24) or ((src[at + 1].toInt() and 0xff) shl 16) or ((src[at + 2].toInt() and 0xff) shl 8) or
        (src[at + 3].toInt() and 0xff)

    private fun getLong(src: ByteArray, at: Int): Long {
      var v = 0L
      for (i in 0 until 8) v = (v shl 8) or (src[at + i].toLong() and 0xff)
      return v
    }

    /** FIPS 180-4 §5.3.3: le parole iniziali. */
    private val INITIAL: IntArray = longArrayOf(
      0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ).toIntArray()

    /** FIPS 180-4 §4.2.2: le costanti dei 64 giri. */
    private val K: IntArray = longArrayOf(
      0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
      0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
      0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
      0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
      0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
      0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
      0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
      0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ).toIntArray()

    private fun LongArray.toIntArray(): IntArray = IntArray(size) { this[it].toInt() }
  }
}
