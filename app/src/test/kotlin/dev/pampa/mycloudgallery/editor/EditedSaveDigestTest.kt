package dev.pampa.mycloudgallery.editor

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.QuickHashAlgorithm
import java.io.File
import kotlin.random.Random
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditedSaveDigestTest {

  @get:Rule val tmp = TemporaryFolder()

  private fun stream(tap: QuickHashTap, content: ByteArray, chunk: Int) {
    var at = 0
    while (at < content.size) {
      val n = minOf(chunk, content.size - at)
      val buf = content.copyOfRange(at, at + n)
      tap.update(buf, n)
      at += n
    }
  }

  @Test
  fun ilQuickHashRaccoltoInStreamingCoincideConQuelloDelContenuto() {
    val rnd = Random(7)
    // Piccolo (tutto in testa), al limite dei 128 KiB, grande con la coda a cavallo di piu' pezzi, pezzi dispari.
    for (size in listOf(1, 1_000, 2 * QuickHashAlgorithm.CHUNK_BYTES, 2 * QuickHashAlgorithm.CHUNK_BYTES + 1, 777_777)) {
      val content = rnd.nextBytes(size)
      for (chunk in listOf(1_000, 4_093, 64 * 1024, 300_000)) {
        val tap = QuickHashTap(size.toLong())
        stream(tap, content, chunk)
        assertThat(tap.result()).isEqualTo(QuickHashAlgorithm.ofContent(content))
      }
    }
  }

  @Test
  fun unaSorgenteRilettaRipartedaCapo_UnaCortaNonDaImpronta() {
    val content = Random(3).nextBytes(300_000)
    val tap = QuickHashTap(content.size.toLong())
    stream(tap, content.copyOf(200_000), 65_536)
    assertThat(tap.result()).isNull()
    tap.reset()
    stream(tap, content, 65_536)
    assertThat(tap.result()).isEqualTo(QuickHashAlgorithm.ofContent(content))
  }

  @Test
  fun ilRipiegoSuFileLeggeTestaECodaConLaStessaImpronta() {
    for (size in listOf(10, 131_072, 500_001)) {
      val content = Random(size).nextBytes(size)
      val file = File(tmp.root, "x$size").apply { writeBytes(content) }
      assertThat(quickHashOfFile(file, size.toLong())).isEqualTo(QuickHashAlgorithm.ofContent(content))
    }
  }

  @Test
  fun laGainmapSiCercaSoloNeiFormatiCheLaPortano() {
    for (mime in listOf("image/jpeg", "IMAGE/JPEG", "image/heic", "image/heif", "image/avif", "image/jpeg; charset=x", null, "", "application/octet-stream")) {
      assertThat(mayCarryGainmap(mime)).isTrue()
    }
    for (mime in listOf("image/png", "image/webp", "image/gif", "image/x-adobe-dng", "image/dng", "image/bmp", "image/svg+xml")) {
      assertThat(mayCarryGainmap(mime)).isFalse()
    }
  }
}
