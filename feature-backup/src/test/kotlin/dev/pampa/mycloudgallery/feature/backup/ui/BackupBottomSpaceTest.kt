package dev.pampa.mycloudgallery.feature.backup.ui

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Revisione della Wave 3 (N9): in fondo alle pagine del backup lo spazio e' il **maggiore** fra l'ingombro di chi ospita la pagina (la pillola delle schede
 * sul tablet) e cio' che `FluidScreen` conta gia' (la barra di sistema e la barra in basso dell'engine), non la somma: come prima della Wave 3.
 */
class BackupBottomSpaceTest {

  @Test
  fun loSpazioInFondoEIlMaggioreNonLaSomma() {
    // Tablet: la pillola (88 dp) sta sopra la barra di sistema (24 dp): in fondo 88, non 112.
    assertThat(24.dp + backupBottomExtra(host = 88.dp, counted = 24.dp)).isEqualTo(88.dp)
    // Schermo intero: nessun ospite, conta solo la barra di sistema.
    assertThat(24.dp + backupBottomExtra(host = 0.dp, counted = 24.dp)).isEqualTo(24.dp)
    // Un ospite piu' basso di cio' che la schermata conta gia': niente in piu'.
    assertThat(backupBottomExtra(host = 16.dp, counted = 48.dp)).isEqualTo(0.dp)
  }
}
