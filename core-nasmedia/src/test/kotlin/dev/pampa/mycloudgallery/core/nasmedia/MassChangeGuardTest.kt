package dev.pampa.mycloudgallery.core.nasmedia

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.FreezeReason
import dev.pampa.mycloudgallery.core.nasmedia.contract.FreezeVerdict
import dev.pampa.mycloudgallery.core.nasmedia.contract.MassChangeRule
import dev.pampa.mycloudgallery.core.nasmedia.contract.ScanDiff
import dev.pampa.mycloudgallery.core.nasmedia.contract.stopsBackup
import dev.pampa.mycloudgallery.core.nasmedia.freeze.MassChangeGuard
import org.junit.Test

/**
 * D10 con le soglie del 08/12/2026 (feedback di Alessio): i segnali **distruttivi** ("non piu' media", "cambiati") congelano da
 * `max(50, 10%)` (50% sulle share piccole con almeno 10 file); gli **spariti** solo da una soglia anti-disastro (90% sulle share piccole,
 * `max(200, 25%)` sulle altre, mai oltre il 90%). Alla soglia si congela, sotto no.
 */
class MassChangeGuardTest {

  private fun judge(known: Int, vanished: Int = 0, changed: Int = 0, notMedia: Int = 0) =
    MassChangeGuard.judge(ScanDiff(known, vanished, changed, notMedia))

  @Test
  fun laSogliaDistruttivaEIlMassimoFra50EIlDieciPerCento() {
    assertThat(MassChangeRule.threshold(0)).isEqualTo(50)
    assertThat(MassChangeRule.threshold(500)).isEqualTo(50)
    assertThat(MassChangeRule.threshold(501)).isEqualTo(51)
    assertThat(MassChangeRule.threshold(12_244)).isEqualTo(1_225)
    assertThat(MassChangeRule.threshold(20_000)).isEqualTo(2_000)
  }

  @Test
  fun leSharePiccoleHannoLaMetaMaSoloConAlmenoDieciFile() {
    // Sotto i 10 file presenti nessuna regola percentuale: 50 (mai raggiungibile).
    assertThat(MassChangeRule.effectiveThreshold(9)).isEqualTo(50)
    assertThat(MassChangeRule.effectiveThreshold(10)).isEqualTo(5)
    assertThat(MassChangeRule.effectiveThreshold(41)).isEqualTo(21)
    assertThat(MassChangeRule.effectiveThreshold(99)).isEqualTo(50)
    assertThat(MassChangeRule.effectiveThreshold(100)).isEqualTo(50)
    assertThat(MassChangeRule.destructiveThreshold(41)).isEqualTo(MassChangeRule.effectiveThreshold(41))
  }

  @Test
  fun laSogliaDegliSparitiEAntiDisastro() {
    // Share minuscole: mai.
    assertThat(MassChangeRule.vanishedThreshold(0)).isEqualTo(MassChangeRule.NEVER)
    assertThat(MassChangeRule.vanishedThreshold(9)).isEqualTo(MassChangeRule.NEVER)
    // Share piccole: il 90% (un mount vuoto o rotto).
    assertThat(MassChangeRule.vanishedThreshold(10)).isEqualTo(9)
    assertThat(MassChangeRule.vanishedThreshold(40)).isEqualTo(36)
    assertThat(MassChangeRule.vanishedThreshold(99)).isEqualTo(90)
    // Share medie e grandi: max(200, 25%) in un giro, mai oltre il 90%.
    assertThat(MassChangeRule.vanishedThreshold(100)).isEqualTo(90)
    assertThat(MassChangeRule.vanishedThreshold(150)).isEqualTo(135)
    assertThat(MassChangeRule.vanishedThreshold(300)).isEqualTo(200)
    assertThat(MassChangeRule.vanishedThreshold(1_000)).isEqualTo(250)
    assertThat(MassChangeRule.vanishedThreshold(12_244)).isEqualTo(3_061)
  }

  @Test
  fun alleSoglieSiCongelaESottoNo() {
    for (known in listOf(0, 10, 41, 99, 100, 150, 500, 1_000, 1_001, 12_244, 20_000, 100_000)) {
      val destructive = MassChangeRule.destructiveThreshold(known)
      listOf<(Int) -> FreezeVerdict>(
        { n -> judge(known, changed = n) },
        { n -> judge(known, notMedia = n) },
      ).forEach { verdict ->
        assertThat(verdict(destructive - 1)).isEqualTo(FreezeVerdict.Proceed)
        assertThat(verdict(destructive)).isInstanceOf(FreezeVerdict.Freeze::class.java)
        assertThat(verdict(destructive + 1)).isInstanceOf(FreezeVerdict.Freeze::class.java)
      }
      val vanished = MassChangeRule.vanishedThreshold(known)
      if (vanished == MassChangeRule.NEVER) {
        assertThat(judge(known, vanished = known)).isEqualTo(FreezeVerdict.Proceed)
      } else {
        assertThat(judge(known, vanished = vanished - 1)).isEqualTo(FreezeVerdict.Proceed)
        assertThat((judge(known, vanished = vanished) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
      }
    }
  }

  /** Il caso di Alessio: qualche foto venuta male eliminata dal NAS da un familiare non congela mai, su nessuna share. */
  @Test
  fun poche_foto_eliminate_dalla_famiglia_non_congelano_mai() {
    for (known in listOf(5, 10, 25, 40, 99, 100, 250, 1_000, 5_000, 20_000)) {
      for (deleted in listOf(2, 5, 20).filter { it < known && it * 10 < known * 9 }) {
        assertThat(judge(known, vanished = deleted)).isEqualTo(FreezeVerdict.Proceed)
      }
    }
    // Anche 249 su una share di 1.000 (un riordino grande) non e' un disastro.
    assertThat(judge(1_000, vanished = 249)).isEqualTo(FreezeVerdict.Proceed)
    // Un mount vuoto si': la share intera sparita.
    assertThat((judge(40, vanished = 40) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
    assertThat((judge(150, vanished = 150) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
    assertThat((judge(5_000, vanished = 5_000) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
  }

  @Test
  fun leGrandezzeNonSiSommano() {
    // 49 + 49 + 49 sotto una soglia di 50: nessuna delle tre arriva alla soglia da sola.
    assertThat(judge(500, vanished = 49, changed = 49, notMedia = 49)).isEqualTo(FreezeVerdict.Proceed)
  }

  @Test
  fun iSegnaliDistruttiviVinconoSugliSpariti() {
    assertThat((judge(1_000, vanished = 600, notMedia = 500) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.NOT_MEDIA)
    assertThat((judge(1_000, vanished = 900, changed = 100) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.CHANGED)
    assertThat((judge(1_000, vanished = 500, changed = 500, notMedia = 500) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.NOT_MEDIA)
    assertThat((judge(1_000, changed = 300, notMedia = 100) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.CHANGED)
    // Spariti oltre la soglia e distruttivi sotto: e' una sparizione.
    assertThat((judge(1_000, vanished = 300, changed = 99) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
  }

  @Test
  fun soloIDistruttiviFermanoIlBackup() {
    assertThat(FreezeReason.VANISHED.stopsBackup).isFalse()
    assertThat(FreezeReason.CHANGED.stopsBackup).isTrue()
    assertThat(FreezeReason.NOT_MEDIA.stopsBackup).isTrue()
  }

  @Test
  fun ilGiudizioPortaIConteggiVisti() {
    val diff = ScanDiff(1_000, vanished = 500, changed = 3, notMedia = 500)
    assertThat((MassChangeGuard.judge(diff) as FreezeVerdict.Freeze).diff).isEqualTo(diff)
    assertThat(MassChangeGuard.isNormal(ScanDiff(1_000, 249, 99, 99))).isTrue()
    assertThat(MassChangeGuard.isNormal(diff)).isFalse()
  }

  @Test
  fun laFranchigiaTogliePerOgniGrandezza() {
    val allowance = ScanDiff(1_000, vanished = 300, changed = 0, notMedia = 120)
    assertThat(MassChangeGuard.judge(ScanDiff(1_000, 400, 0, 150), allowance)).isEqualTo(FreezeVerdict.Proceed)
    assertThat((MassChangeGuard.judge(ScanDiff(1_000, 550, 0, 150), allowance) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.VANISHED)
    assertThat((MassChangeGuard.judge(ScanDiff(1_000, 0, 0, 220), allowance) as FreezeVerdict.Freeze).reason).isEqualTo(FreezeReason.NOT_MEDIA)
  }
}
