package dev.pampa.mycloudgallery.core.imaging.budget

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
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
    assertThat(ImagingBudget.forMemoryClass(256, cores = 6).thumbnailConcurrency).isEqualTo(4)
    // Wave A2: da 8 processori in su (S25) sei miniature insieme, fuori dalla fascia bassa.
    assertThat(ImagingBudget.forMemoryClass(256, cores = 8).thumbnailConcurrency).isEqualTo(6)
    assertThat(ImagingBudget.forMemoryClass(256, cores = 16).thumbnailConcurrency).isEqualTo(6)
    assertThat(ImagingBudget.forMemoryClass(256, lowRam = true, cores = 16).thumbnailConcurrency).isEqualTo(2)
    val gib = 1L shl 30
    assertThat(ImagingBudget.forDevice(256, totalRamBytes = 4 * gib, lowRamDevice = false, cores = 8).thumbnailConcurrency).isEqualTo(3)
  }

  @Test
  fun iVideoHannoPostiPropriMaLasciaLeFotoAlmenoUnPosto() {
    val gib = 1L shl 30
    val s25 = ImagingBudget.forDevice(256, totalRamBytes = 11 * gib, lowRamDevice = false, cores = 8)
    assertThat(s25.videoThumbnailConcurrency).isEqualTo(2)
    val low = ImagingBudget.forMemoryClass(256, lowRam = true)
    assertThat(low.videoThumbnailConcurrency).isEqualTo(1)
    // Con due soli posti uno resta alle foto.
    val twoCores = ImagingBudget.forMemoryClass(256, cores = 2)
    assertThat(twoCores.thumbnailConcurrency).isEqualTo(2)
    assertThat(twoCores.videoThumbnailConcurrency).isEqualTo(1)
  }

  @Test
  fun inFasciaAltaLaCacheSegueLaRamFraSessantaquattroECentonovantaduemb() {
    val gib = 1L shl 30
    // S25 (12 GB: circa 11 GiB) con memoryClass 256: 192 MB (11 GiB / 64 = 176 MB, poi il soffitto del calcolo e' 192).
    val s25 = ImagingBudget.forDevice(256, totalRamBytes = 11 * gib, lowRamDevice = false, cores = 8, largeMemoryClassMb = 512)
    assertThat(s25.thumbnailCacheBytes).isEqualTo(11 * gib / 64)
    val twelve = ImagingBudget.forDevice(256, totalRamBytes = 12 * gib, lowRamDevice = false, largeMemoryClassMb = 512)
    assertThat(twelve.thumbnailCacheBytes).isEqualTo(192 * mb)
    val sixteen = ImagingBudget.forDevice(512, totalRamBytes = 16 * gib, lowRamDevice = false)
    assertThat(sixteen.thumbnailCacheBytes).isEqualTo(192 * mb)
    // Un "8 GB" (7,5 GiB): 120 MB.
    val eight = ImagingBudget.forDevice(256, totalRamBytes = 7_680L * mb, lowRamDevice = false)
    assertThat(eight.thumbnailCacheBytes).isEqualTo(120 * mb)
    // Il tetto dei 3/4 di max(memoryClass, largeMemoryClass): con 128 MB di heap e nessun largeMemoryClass, 96 MB.
    val smallHeap = ImagingBudget.forDevice(128, totalRamBytes = 12 * gib, lowRamDevice = false)
    assertThat(smallHeap.thumbnailCacheBytes).isEqualTo(96 * mb)
    // Mai sotto la tabella di memoryClass.
    val tinyHeap = ImagingBudget.forDevice(48, totalRamBytes = 12 * gib, lowRamDevice = false)
    assertThat(tinyHeap.thumbnailCacheBytes).isAtLeast(ImagingBudget.forMemoryClass(48).thumbnailCacheBytes)
    // Sotto la fascia alta (6 GiB) la tabella resta quella di memoryClass.
    val mid = ImagingBudget.forDevice(256, totalRamBytes = 6 * gib, lowRamDevice = false)
    assertThat(mid.thumbnailCacheBytes).isEqualTo(64 * mb)
    assertThat(s25.placeholderEntries).isEqualTo(2048)
    assertThat(s25.phoneThumbDiskBytes).isEqualTo(150 * mb)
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
    assertThat(budget.thumbnailCacheBytes).isAtMost(192 * mb)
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
  fun suUnTelefonoDaQuattroGbLaCacheSiDimezzaECompattaAncheIlBucketGrande() {
    val gib = 1L shl 30
    val low = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 4 * gib, lowRamDevice = false)
    val mid = ImagingBudget.forDevice(memoryClassMb = 256, totalRamBytes = 6 * gib, lowRamDevice = false)
    assertThat(low.lowMemoryTier).isTrue()
    assertThat(mid.lowMemoryTier).isFalse()
    assertThat(low.thumbnailCacheBytes).isEqualTo(mid.thumbnailCacheBytes / 2)
    assertThat(low.placeholderEntries).isEqualTo(512)
    assertThat(low.videoThumbnailConcurrency).isEqualTo(1)
    assertThat(low.phoneThumbDiskBytes).isEqualTo(40 * mb)
    // La bitmap del viewer si dimezza solo con isLowRamDevice.
    assertThat(low.viewerBitmapBytes).isEqualTo(mid.viewerBitmapBytes)
    // Wave A2: le miniature opache si compattano ovunque; il bucket L solo in fascia bassa.
    assertThat(low.compactOpaqueThumbnails).isTrue()
    assertThat(mid.compactOpaqueThumbnails).isTrue()
    assertThat(ImagingBudget.forMemoryClass(256).compactOpaqueThumbnails).isTrue()
    for (bucket in listOf(ThumbBucket.S, ThumbBucket.SM, ThumbBucket.M)) {
      assertThat(mid.compactsBucket(bucket)).isTrue()
      assertThat(low.compactsBucket(bucket)).isTrue()
    }
    assertThat(mid.compactsBucket(ThumbBucket.L)).isFalse()
    assertThat(low.compactsBucket(ThumbBucket.L)).isTrue()
    // Un budget costruito a mano (i test) non compatta niente.
    assertThat(ImagingBudget(256, 1, 1, 1, 1, 1, 1).compactsBucket(ThumbBucket.S)).isFalse()
  }

  @Test
  fun ilBudgetDelDispositivoLeggeLaRamTotale() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val manager = context.getSystemService(android.app.ActivityManager::class.java)
    val shadow = org.robolectric.Shadows.shadowOf(manager)
    shadow.setIsLowRamDevice(false)
    shadow.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 3_700L * (1L shl 20) })
    assertThat(ImagingBudget.of(context).lowMemoryTier).isTrue()
    shadow.setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 8L shl 30 })
    assertThat(ImagingBudget.of(context).lowMemoryTier).isFalse()
    assertThat(ImagingBudget.of(context).compactOpaqueThumbnails).isTrue()
  }

  @Test(expected = IllegalArgumentException::class)
  fun unBudgetSenzaMemoriaNonSiCostruisce() {
    ImagingBudget(256, 0, 1, 1, 1, 1, 1)
  }
}
