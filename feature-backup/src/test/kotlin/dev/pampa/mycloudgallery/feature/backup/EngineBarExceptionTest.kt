package dev.pampa.mycloudgallery.feature.backup

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Revisione della Wave 3 (M10): l'eccezione delle prove per la barra di `FluidScreen` (TODO(R38, MG-12)) e' la piu' stretta possibile. Vale solo per un
 * controllo che sta dentro la riga della barra (mai per nome: un «Indietro» in mezzo alla pagina deve essere da 48 dp), solo per l'altezza, e con la soglia
 * fissa di 46 dp: se l'engine stringe ancora la riga, le prove lo vedono.
 */
class EngineBarExceptionTest {

  private val density = Density(2f)
  private val row = Rect(0f, 0f, 824f, 94f)

  @Test
  fun soloDentroLaRigaDellaBarra() {
    // L'indietro e un'azione della barra, e la riga stessa.
    assertThat(isEngineBarControl(Rect(8f, 1f, 104f, 93f), listOf(row))).isTrue()
    assertThat(isEngineBarControl(Rect(712f, 1f, 808f, 93f), listOf(row))).isTrue()
    assertThat(isEngineBarControl(row, listOf(row))).isTrue()
    // Un controllo con lo stesso nome fuori dalla riga, o una riga che non c'e': nessuna eccezione.
    assertThat(isEngineBarControl(Rect(8f, 600f, 104f, 692f), listOf(row))).isFalse()
    assertThat(isEngineBarControl(Rect(8f, 1f, 104f, 93f), emptyList())).isFalse()
    // Mezzo dentro e mezzo fuori: no.
    assertThat(isEngineBarControl(Rect(8f, 60f, 104f, 152f), listOf(row))).isFalse()
  }

  @Test
  fun soloLAltezzaEConUnaSogliaFissa() {
    with(density) {
      assertThat(minHeightPx(engineBar = true)).isEqualTo(92f)
      assertThat(minHeightPx(engineBar = false)).isEqualTo(96f)
      assertThat(minWidthPx()).isEqualTo(96f)
    }
    assertThat(ENGINE_BAR_ROW_MIN_HEIGHT.value).isEqualTo(46f)
  }
}
