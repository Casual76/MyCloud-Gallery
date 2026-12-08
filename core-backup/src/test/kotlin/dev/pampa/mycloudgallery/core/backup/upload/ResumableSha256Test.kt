package dev.pampa.mycloudgallery.core.backup.upload

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.security.MessageDigest
import kotlin.random.Random
import org.junit.Test

/**
 * C2 (audit 1, cantiere 3): lo SHA-256 riprendibile (FIPS 180-4) da' **bit per bit** il digest di `MessageDigest("SHA-256")`, comunque si spezzi
 * l'input e comunque si salvi e si riprenda lo stato a meta' (anche ai confini di 55, 56, 64 byte e di 64 MiB).
 */
class ResumableSha256Test {

  private fun reference(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

  @Test
  fun ilDigestEQuelloDiMessageDigestAiConfiniDeiBlocchi() {
    val random = Random(180_4)
    for (size in listOf(0, 1, 3, 55, 56, 57, 63, 64, 65, 119, 120, 127, 128, 129, 1_000, 1 shl 20)) {
      val data = random.nextBytes(size)
      val sha = ResumableSha256()
      sha.update(data)
      assertWithMessage("$size byte").that(sha.digest()).isEqualTo(reference(data))
      assertThat(sha.totalBytes).isEqualTo(size.toLong())
    }
  }

  @Test
  fun ilVettoreNotoDiFips() {
    val sha = ResumableSha256()
    sha.update("abc".toByteArray(Charsets.US_ASCII))
    assertThat(ResumableSha256.hex(sha.digest())).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    assertThat(ResumableSha256.hex(ResumableSha256().digest())).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
  }

  /** Lo stato salvato e ripreso a meta' flusso, a ogni pezzo (anche dentro un blocco da 64 byte), da' lo stesso digest. */
  @Test
  fun salvatoERipresoAMetaFlussoIlDigestNonCambia() {
    val random = Random(42)
    for (size in listOf(0, 55, 56, 64, 65, 1_000, (1 shl 20) + 37)) {
      val data = random.nextBytes(size)
      var sha = ResumableSha256()
      var offset = 0
      while (offset < size) {
        val length = minOf(size - offset, random.nextInt(1, 70_000))
        sha.update(data, offset, length)
        offset += length
        val state = sha.snapshot()
        assertThat(state.size).isAtMost(ResumableSha256.MAX_SNAPSHOT_BYTES)
        sha = checkNotNull(ResumableSha256.restore(state))
      }
      assertWithMessage("$size byte").that(sha.digest()).isEqualTo(reference(data))
    }
  }

  /** Il punto di ripresa vero: ogni 64 MiB a blocchi da 1 MiB, stato ripreso dal punto esatto dei 64 MiB. */
  @Test
  fun ilConfineDei64MiB() {
    val chunk = ByteArray(1 shl 20)
    val digest = MessageDigest.getInstance("SHA-256")
    var sha = ResumableSha256()
    val total = (64 shl 20) + (1 shl 20) + 7
    var offset = 0
    var restored = false
    while (offset < total) {
      val length = minOf(chunk.size, total - offset)
      for (i in 0 until length) chunk[i] = ((offset + i) * 31 + (offset + i ushr 9)).toByte()
      digest.update(chunk, 0, length)
      sha.update(chunk, 0, length)
      offset += length
      if (offset == 64 shl 20) {
        sha = checkNotNull(ResumableSha256.restore(sha.snapshot()))
        restored = true
      }
    }
    assertThat(restored).isTrue()
    assertThat(sha.digest()).isEqualTo(digest.digest())
  }

  @Test
  fun ilDigestNonCambiaLoStatoESiPuoContinuare() {
    val data = Random(7).nextBytes(300)
    val sha = ResumableSha256()
    sha.update(data, 0, 100)
    assertThat(sha.digest()).isEqualTo(reference(data.copyOf(100)))
    sha.update(data, 100, 200)
    assertThat(sha.digest()).isEqualTo(reference(data))
  }

  /** Uno stato rovinato non si riprende mai: si ricomincia da capo, mai da uno stato inventato. */
  @Test
  fun unoStatoNonValidoNonSiRiprende() {
    assertThat(ResumableSha256.restore(ByteArray(0))).isNull()
    assertThat(ResumableSha256.restore(ByteArray(3))).isNull()
    val sha = ResumableSha256().apply { update(ByteArray(100)) }
    val state = sha.snapshot()
    // Un byte in meno del blocco incompleto.
    assertThat(ResumableSha256.restore(state.copyOf(state.size - 1))).isNull()
    // I byte passati che non tornano con il blocco incompleto (100 % 64 = 36).
    val wrongTotal = state.copyOf().also { it[39] = (it[39] + 1).toByte() }
    assertThat(ResumableSha256.restore(wrongTotal)).isNull()
    assertThat(ResumableSha256.restore(state)).isNotNull()
  }
}
