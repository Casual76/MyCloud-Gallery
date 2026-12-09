package dev.pampa.mycloudgallery.ai

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.upload.MemoryBudget
import org.junit.Test

/**
 * Cantiere 5B: la fascia di memoria del telefono per l'AI (la stessa regola del backup, [MemoryBudget.LOW_RAM_LIMIT_BYTES]) e la regola del 440M:
 * sui telefoni da 3-4 GB niente GPU con l'app in primo piano.
 */
class AiDeviceMemoryTest {

  private val gib = 1L shl 30

  @Test
  fun laFasciaBassaEFinoA4GiBOUnTelefonoConPocaMemoria() {
    // Un "4 GB" riporta 3,6-3,8 GiB; un "3 GB" circa 2,7.
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = (3.7 * gib).toLong(), lowRamDevice = false)).isTrue()
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = (2.7 * gib).toLong(), lowRamDevice = false)).isTrue()
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = 4 * gib, lowRamDevice = false)).isTrue()
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = 4 * gib + 1, lowRamDevice = false)).isFalse()
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = 8 * gib, lowRamDevice = false)).isFalse()
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = 8 * gib, lowRamDevice = true)).isTrue()
    // Una RAM non nota non basta per dirlo.
    assertThat(AiDeviceMemory.lowMemoryTier(totalRamBytes = 0, lowRamDevice = false)).isFalse()
  }

  @Test
  fun laFasciaEQuellaDelBackup() {
    val limit = MemoryBudget.LOW_RAM_LIMIT_BYTES
    for (total in listOf(limit - 1, limit, limit + 1, 6 * gib)) {
      val backupLow = MemoryBudget.inMemoryMaxBytes(total, lowRamDevice = false) == 0L
      assertThat(AiDeviceMemory.lowMemoryTier(total, lowRamDevice = false)).isEqualTo(backupLow)
    }
  }

  @Test
  fun il440MNonUsaLaGpuInPrimoPianoSullaFasciaBassa() {
    assertThat(AiDeviceMemory.gpuAllowed(lowMemoryTier = true, appInForeground = true)).isFalse()
    assertThat(AiDeviceMemory.gpuAllowed(lowMemoryTier = true, appInForeground = false)).isTrue()
    assertThat(AiDeviceMemory.gpuAllowed(lowMemoryTier = false, appInForeground = true)).isTrue()
    assertThat(AiDeviceMemory.gpuAllowed(lowMemoryTier = false, appInForeground = false)).isTrue()
  }

  @Test
  fun dopoUnoStopPerMemoriaSiRipartePiuTardi_maiSubito() {
    assertThat(AiDeviceMemory.MEMORY_RETRY.isPositive()).isTrue()
    assertThat(AiDeviceMemory.LOW_TIER_MARGIN_BYTES).isGreaterThan(dev.pampa.mycloudgallery.core.ai.compute.AiMemoryState.DEFAULT_MARGIN_BYTES)
  }
}
