package dev.pampa.mycloudgallery.core.imaging.budget

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Il budget di memoria da `memoryClass` (D5, rischio memoria del §7): le cifre che finiscono nel report. */
@RunWith(RobolectricTestRunner::class)
class ImagingBudgetTest {

  private val mb = ImagingBudget.MB

  @Test
  fun latabellaDelBudgetPerMemoryClass() {
    val table = mapOf(
      128 to (32 * mb to (128 * mb / 5)),
      192 to (48 * mb to (192 * mb / 5)),
      256 to (64 * mb to (256 * mb / 5)),
      512 to (96 * mb to (64 * mb)),
    )
    for ((memoryClass, expected) in table) {
      val budget = ImagingBudget.forMemoryClass(memoryClass)
      assertThat(budget.thumbnailCacheBytes).isEqualTo(expected.first)
      assertThat(budget.viewerBitmapBytes).isEqualTo(expected.second)
      assertThat(budget.viewerConcurrency).isEqualTo(3)
      assertThat(budget.rawMaxSide).isEqualTo(4096)
      assertThat(budget.thumbnailConcurrency).isIn(2..4)
    }
  }

  @Test
  fun pavimentoESoffittoTengonoIlBudgetInUnaFasciaUtile() {
    val tiny = ImagingBudget.forMemoryClass(8)
    assertThat(tiny.thumbnailCacheBytes).isAtLeast(24 * mb)
    assertThat(tiny.viewerBitmapBytes).isAtLeast(24 * mb)
    val huge = ImagingBudget.forMemoryClass(100_000)
    assertThat(huge.thumbnailCacheBytes).isAtMost(96 * mb)
    assertThat(huge.viewerBitmapBytes).isAtMost(64 * mb)
  }

  @Test
  fun unTelefonoConPocaRamDimezzaLaMemoriaEIlLavoro() {
    val normal = ImagingBudget.forMemoryClass(256)
    val low = ImagingBudget.forMemoryClass(256, lowRam = true)
    assertThat(low.thumbnailCacheBytes).isEqualTo(normal.thumbnailCacheBytes / 2)
    assertThat(low.viewerBitmapBytes).isEqualTo(normal.viewerBitmapBytes / 2)
    assertThat(low.thumbnailConcurrency).isEqualTo(2)
    assertThat(low.placeholderEntries).isLessThan(normal.placeholderEntries)
    assertThat(ImagingBudget.forMemoryClass(48, lowRam = true).thumbnailCacheBytes).isAtLeast(16 * mb)
  }

  @Test
  fun ilTettoDiConcorrenzaSegueIProcessoriFraDueEQuattro() {
    assertThat(ImagingBudget.forMemoryClass(256, cores = 1).thumbnailConcurrency).isEqualTo(2)
    assertThat(ImagingBudget.forMemoryClass(256, cores = 3).thumbnailConcurrency).isEqualTo(3)
    assertThat(ImagingBudget.forMemoryClass(256, cores = 16).thumbnailConcurrency).isEqualTo(4)
  }

  @Test
  fun unDngDa4096pxEntraNelTettoDaSoloDa256MbInSu() {
    val dng4096x3072 = 4096L * 3072 * 4
    assertThat(ImagingBudget.forMemoryClass(256).viewerBitmapBytes).isAtLeast(dng4096x3072)
    // Con meno memoria il DNG si campiona di piu' (lo fa il piano di decodifica), non si rifiuta.
    assertThat(ImagingBudget.forMemoryClass(128).viewerBitmapBytes).isLessThan(dng4096x3072)
  }

  @Test
  fun ilBudgetDelDispositivoStaNelleFasce() {
    val budget = ImagingBudget.of(ApplicationProvider.getApplicationContext())
    assertThat(budget.thumbnailCacheBytes).isAtLeast(16 * mb)
    assertThat(budget.thumbnailCacheBytes).isAtMost(96 * mb)
    assertThat(budget.viewerMaxPixels).isEqualTo(budget.viewerBitmapBytes / 4)
  }

  // --- Cantiere 5B: la fascia bassa (3-4 GB) -----------------------------------------------------------------------------------------

  @Test
  fun laFasciaBassaEIsLowRamDeviceOAlPiuQuattroGiB() {
    val gib = 1L shl 30
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 3 * gib, lowRamDevice = false)).isTrue()
    // Un "4 GB" riporta 3,6-3,8 GiB; anche 4 GiB esatti sono fascia bassa.
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 3_800L * (1L shl 20), lowRamDevice = false)).isTrue()
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 4 * gib, lowRamDevice = false)).isTrue()
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 4 * gib + 1, lowRamDevice = false)).isFalse()
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 12 * gib, lowRamDevice = false)).isFalse()
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 12 * gib, lowRamDevice = true)).isTrue()
    // Una RAM non nota non basta da sola: qualita' piena.
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = 0, lowRamDevice = false)).isFalse()
    assertThat(ImagingBudget.lowMemoryTier(totalRamBytes = -1, lowRamDevice = false)).isFalse()
  }

  @Test
  fun suUnTelefonoDaQuattroGbLeMiniatureOpacheSiCompattanoEIlRestoDelBudgetNonCambia() {
    val gib = 1L shl 30
    val low = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 4 * gib, lowRamDevice = false)
    val high = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 12 * gib, lowRamDevice = false)
    assertThat(low.compactOpaqueThumbnails).isTrue()
    assertThat(high.compactOpaqueThumbnails).isFalse()
    assertThat(low.copy(compactOpaqueThumbnails = false)).isEqualTo(high)
    // Chi non passa la RAM (il preparatore, i test di prima) non cambia niente.
    assertThat(ImagingBudget.forMemoryClass(256).compactOpaqueThumbnails).isFalse()
    assertThat(ImagingBudget.forMemoryClass(256, lowRam = true).compactOpaqueThumbnails).isTrue()
  }

  @Test
  fun ilBudgetDelDispositivoLeggeLaRamTotale() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = context.getSystemService(android.app.ActivityManager::class.java)
    val shadow = org.robolectric.Shadows.shadowOf(manager)
    shadow.setIsLowRamDevice(false)
    shadow.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 3_700L * (1L shl 20) })
    assertThat(ImagingBudget.of(context).compactOpaqueThumbnails).isTrue()
    shadow.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 8L shl 30 })
    assertThat(ImagingBudget.of(context).compactOpaqueThumbnails).isFalse()
  }

  @Test(expected = IllegalArgumentException::class)
  fun unBudgetSenzaMemoriaNonSiCostruisce() {
    ImagingBudget(256, 0, 1, 1, 1, 1, 1)
  }
}
