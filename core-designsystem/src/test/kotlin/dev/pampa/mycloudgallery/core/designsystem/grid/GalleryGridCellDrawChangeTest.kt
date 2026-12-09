package dev.pampa.mycloudgallery.core.designsystem.grid

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Cantiere 5B: una cella della griglia rifa' la cache del disegno solo quando cambia davvero cio' che mostra (la foto, il segnaposto, i segni,
 * lo stile) e ridisegna soltanto quando cambia l'interazione; un `update` che porta gli stessi valori non invalida niente.
 */
class GalleryGridCellDrawChangeTest {

  private val style = Any()
  private val interaction = Any()
  private val placeholder = Any()
  private val fallback = Any()
  private val badges = GalleryGridCellBadges(favorite = true, duration = "0:42")

  private fun change(
    newItem: Boolean = false,
    showsBitmap: Boolean = false,
    newFallback: Any? = fallback,
    newPlaceholder: Any? = placeholder,
    newBadges: GalleryGridCellBadges = badges,
    newStyle: Any = style,
    newInteraction: Any = interaction,
  ): GridCellDrawChange = gridCellDrawChange(
    newItem = newItem,
    showsBitmap = showsBitmap,
    oldFallback = fallback, newFallback = newFallback,
    oldPlaceholder = placeholder, newPlaceholder = newPlaceholder,
    oldBadges = badges, newBadges = newBadges,
    oldStyle = style, newStyle = newStyle,
    oldInteraction = interaction, newInteraction = newInteraction,
  )

  @Test
  fun gliStessiValoriNonInvalidanoNiente() {
    assertThat(change()).isEqualTo(GridCellDrawChange.NONE)
    assertThat(change(showsBitmap = true)).isEqualTo(GridCellDrawChange.NONE)
    // I segni si confrontano per valore: una copia uguale (una riga ricomposta per il flag di un'altra cella) non conta.
    assertThat(change(newBadges = badges.copy())).isEqualTo(GridCellDrawChange.NONE)
  }

  @Test
  fun ilRipiegoCheSeNeVaDopoLArrivoDellaMiniaturaNonRifaLaCache() {
    // La miniatura c'e' gia': il ripiego non si vede, che resti o se ne vada.
    assertThat(change(showsBitmap = true, newFallback = null)).isEqualTo(GridCellDrawChange.NONE)
    assertThat(change(showsBitmap = true, newFallback = Any())).isEqualTo(GridCellDrawChange.NONE)
    // Senza la miniatura il ripiego e' la foto mostrata: cambia il disegno.
    assertThat(change(showsBitmap = false, newFallback = null)).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(showsBitmap = false, newFallback = Any())).isEqualTo(GridCellDrawChange.REBUILD)
  }

  @Test
  fun unCampoMostratoCheCambiaRifaLaCache() {
    assertThat(change(newItem = true)).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(newPlaceholder = Any())).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(newPlaceholder = null)).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(newBadges = badges.copy(favorite = false))).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(newBadges = badges.copy(copies = 3))).isEqualTo(GridCellDrawChange.REBUILD)
    assertThat(change(newStyle = Any())).isEqualTo(GridCellDrawChange.REBUILD)
    // Un'altra cella rifa' tutto anche con la miniatura gia' presente.
    assertThat(change(newItem = true, showsBitmap = true)).isEqualTo(GridCellDrawChange.REBUILD)
  }

  @Test
  fun unaltraInterazioneChiedeSoloDiRidisegnare() {
    assertThat(change(newInteraction = Any())).isEqualTo(GridCellDrawChange.REDRAW)
    // Se cambia anche cio' che sta nella cache, si rifa' la cache (che ridisegna comunque).
    assertThat(change(newInteraction = Any(), newStyle = Any())).isEqualTo(GridCellDrawChange.REBUILD)
  }
}
