package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Wave A1 (120 Hz, GS-5): mentre il contenuto si muove la chrome adattiva tiene la scelta di adesso finche' regge la soglia, se no fa piu'
 * densa la pellicola nella stessa polarita', e solo se nemmeno il tetto basta sceglie da capo. Mai una coppia sotto 4,5:1.
 */
class GalleryAdaptiveHoldTest {

  private val palette = GalleryChromeStyles.adaptivePaletteFor(Color.Black)

  private fun range(c1: Color, c2: Color? = null) = ContentRange(listOfNotNull(c1, c2))

  @Test
  fun unaSceltaCheReggeAncoraResta_laStessa() {
    val current = GalleryLegibility.adapt(range(Color(0xFF101010)), palette, previousDark = false)
    // Un'altra riga scura sotto: la stessa scelta, la stessa istanza (nessuna ricomposizione).
    assertThat(adaptiveHoldOrRaise(current, range(Color(0xFF181818), Color(0xFF0A0A0A)), palette)).isSameInstanceAs(current)
  }

  @Test
  fun quandoNonReggePiuLaPellicolaSiFaPiuDensaNellaStessaPolarita() {
    val current = GalleryLegibility.adapt(range(Color(0xFF000000)), palette, previousDark = false)
    assertThat(current.darkInk).isFalse()
    val brighter = range(Color(0xFF000000), Color(0xFFFFFFFF))
    assertThat(GalleryLegibility.worstContrast(current.ink, current.film, brighter)).isLessThan(GalleryLegibility.TextContrast)

    val held = adaptiveHoldOrRaise(current, brighter, palette)!!
    assertThat(held.darkInk).isEqualTo(current.darkInk)
    assertThat(held.ink).isEqualTo(current.ink)
    assertThat(held.film.alpha).isGreaterThan(current.film.alpha)
    assertThat(GalleryLegibility.worstContrast(held.ink, held.film, brighter)).isAtLeast(GalleryLegibility.TextContrast)
    assertThat(held.contrast).isAtLeast(GalleryLegibility.TextContrast)
  }

  @Test
  fun seNemmenoIlTettoBastaSiSceglieDaCapo() {
    // Una tavolozza senza margine (pavimento = tetto): se la scelta di adesso non regge, non c'e' pellicola da aggiungere.
    val tight = palette.copy(ceiling = palette.floor)
    val current = GalleryLegibility.adapt(range(Color(0xFF000000)), tight, previousDark = false)
    val white = range(Color(0xFFFFFFFF))
    assertThat(GalleryLegibility.worstContrast(current.ink, current.film, white)).isLessThan(GalleryLegibility.TextContrast)
    assertThat(adaptiveHoldOrRaise(current, white, tight)).isNull()
  }
}
