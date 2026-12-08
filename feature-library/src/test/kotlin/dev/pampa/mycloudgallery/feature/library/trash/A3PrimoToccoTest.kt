package dev.pampa.mycloudgallery.feature.library.trash

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.library.utility.SentOnce
import dev.pampa.mycloudgallery.feature.library.utility.cleanupSheetTap
import org.junit.Test

/**
 * Cantiere 4, decisione A3 di Alessio (stile Google Foto): **zero tocchi mangiati**. Il primo tocco intenzionale su un foglio appena aperto vale
 * subito (prima, per 600 ms, non succedeva niente e non si diceva niente). Resta solo la protezione contro il doppio tocco **dopo** un tocco contato.
 */
class A3PrimoToccoTest {

  @Test
  fun pulizia_ilPrimoToccoValeSubito_appenaApertoIlFoglio() {
    val now = 10_000L
    val tap = cleanupSheetTap(now)
    // A 0 ms dalla comparsa: prima era null (tocco mangiato), adesso e' la prova del tocco.
    assertThat(tap.confirm(now)).isNotNull()
    assertThat(tap.confirm(now)!!.taps).isEqualTo(1)
  }

  @Test
  fun pulizia_dopoLInvioUnDoppioToccoNonMandaUnaSecondaConferma() {
    val once = SentOnce()
    assertThat(once.first()).isTrue()
    assertThat(once.first()).isFalse()
    assertThat(once.first()).isFalse()
  }

  @Test
  fun eliminaSubito_ilPrimoGestoValeSubito_ilSecondoVuoleUnAltroGesto() {
    val now = 50_000L
    val confirm = purgeNowConfirm(now)
    // Il primo gesto, a 0 ms dall'apertura, conta subito (prima era ignorato in silenzio).
    assertThat(confirm.tap(now)).isFalse()
    assertThat(confirm.taps).isEqualTo(1)
    // Un doppio tocco subito dopo non e' il secondo gesto.
    assertThat(confirm.tap(now + 80)).isFalse()
    assertThat(confirm.taps).isEqualTo(1)
    // Il secondo gesto, dopo aver letto il pannello nuovo: la prova dei due tocchi.
    assertThat(confirm.tap(now + DoubleTapConfirm.MIN_GAP_MS)).isTrue()
    assertThat(confirm.proof()!!.taps).isEqualTo(2)
  }
}
