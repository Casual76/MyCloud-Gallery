package dev.pampa.mycloudgallery.core.designsystem.state

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Wave 3 (Cantiere 8): come lo stato della connessione al NAS diventa gli ingressi della `FluidConnectionCapsule` dell'engine. «In linea» e' il
 * NAS collegato (la capsula sparisce); senza il NAS ma con la rete la fase «senza internet» con la frase della galleria; senza rete «Offline».
 * Pura.
 */
class GalleryConnectionInputsTest {

  @Test
  fun tuttoCollegatoELaFaseNascosta() {
    val inputs = GalleryConnection.Connected.capsuleInputs()
    assertThat(inputs.online).isTrue()
    assertThat(inputs.network).isTrue()
    assertThat(inputs.status.pending).isEqualTo(0)
  }

  @Test
  fun senzaReteEOffline() {
    val inputs = GalleryConnection.Offline.capsuleInputs()
    assertThat(inputs.online).isFalse()
    assertThat(inputs.network).isFalse()
  }

  @Test
  fun conLaReteMaSenzaIlNasELaFaseSenzaInternet() {
    val inputs = GalleryConnection(connected = false, label = "VPN spenta").capsuleInputs()
    assertThat(inputs.online).isFalse()
    assertThat(inputs.network).isTrue()
  }

  @Test
  fun collegatoVinceSuOffline() {
    // Uno stato contraddittorio non fa comparire la capsula: il NAS collegato dice tutto.
    val inputs = GalleryConnection(connected = true, offline = true).capsuleInputs()
    assertThat(inputs.online).isTrue()
    assertThat(inputs.network).isTrue()
  }

  @Test
  fun inAttesaEUltimoCollegamentoArrivanoAlPannello() {
    val inputs = GalleryConnection(connected = false, offline = true, pending = 12, lastConnectedEpochMillis = 1_700_000_000_000L).capsuleInputs()
    assertThat(inputs.status.pending).isEqualTo(12)
    assertThat(inputs.status.lastSuccessfulSyncEpochMillis).isEqualTo(1_700_000_000_000L)
    // Un conteggio negativo (un errore di chi lo calcola) non diventa «-1 in attesa».
    assertThat(GalleryConnection(connected = false, pending = -1).capsuleInputs().status.pending).isEqualTo(0)
  }
}
