package dev.pampa.mycloudgallery.feature.backup

import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Wave A4: l'eccezione delle prove per la barra di `FluidScreen` (controlli alti 46 dp dentro la riga dei tasti dell'engine) non c'e' piu'. Fluid
 * Engine 4.0 R38 garantisce l'area di tocco da 48 dp anche li' (MG-10: «Indietro» e le azioni della barra non dichiarata; MG-12: la capsula della
 * rete). Questa prova impedisce che la soglia torni a dipendere dal posto: alto e largo, dentro o fuori dalla barra, sempre 48 dp.
 */
class EngineBarExceptionTest {

  private val density = Density(2f)

  @Test
  fun nessunaEccezionePerLaBarraDellEngine() {
    with(density) {
      assertThat(minHeightPx()).isEqualTo(96f)
      assertThat(minWidthPx()).isEqualTo(96f)
      assertThat(minHeightPx()).isEqualTo(minWidthPx())
    }
  }
}
