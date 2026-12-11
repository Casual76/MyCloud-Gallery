package dev.pampa.mycloudgallery.debugtools

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncStatus
import dev.pampa.mycloudgallery.core.nasmedia.contract.NasScanStatus
import dev.pampa.mycloudgallery.core.nasmedia.contract.ScanMode
import org.junit.Test

class SyntheticNasProgressTest {
  @Test
  fun avanzaPerFotoRilevateAncheSeLaCartellaEStataElencataTutta() {
    val camera = NasScanStatus.Scanning(ScanMode.Full, foldersDone = 2, filesSeen = 14_500, detected = 5_500, filesTotal = null)
    val progress = listOf(5_500, 5_600, 9_000, 14_500).map { detected ->
      SyntheticNasContent.progress(0, camera.copy(detected = detected)).done
    }
    assertThat(progress).containsExactly(5_500, 5_600, 9_000, 14_500).inOrder()
  }

  @Test
  fun sommaLeDueAreeSenzaContareTracceECopertine() {
    assertThat(SyntheticNasKit.FILES).isEqualTo(20_000)
    assertThat(SyntheticNasContent.progress()).isEqualTo(SyncStatus.Scanning(0, 19_000, full = true))
    val common = NasScanStatus.Scanning(ScanMode.Full, foldersDone = 50, filesSeen = 3_000, detected = 3_000, filesTotal = null)
    assertThat(SyntheticNasContent.progress(16_000, common)).isEqualTo(SyncStatus.Scanning(19_000, 19_000, full = true))
  }
}
