package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryPresence
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.model.PresenceBadge
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 3 (Cantiere 8, la griglia senza «cruscotto tecnico»): la griglia della Libreria e delle Raccolte dice alle sue celle se la vista e'
 * filtrata (`GalleryGridInteractionState.filterActive`): con un filtro, come in selezione, «solo sul telefono» e «solo sul NAS» si vedono; a
 * riposo e su «Tutto» no; «sul telefono e sul NAS» e «al sicuro» mai.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GridPresenceFilterTest {

  @Test
  fun suTuttoLaGrigliaNonEFiltrata() {
    val (state, _) = syntheticGrid(count = 50)
    assertThat(state.interaction.filterActive).isFalse()
  }

  @Test
  fun unaVistaFiltrataAccendeIDischiSoloSulTelefonoESoloSulNas() {
    val (state, library) = syntheticGrid(count = 50, filter = LibraryFilter.VIDEOS)
    assertThat(state.interaction.filterActive).isTrue()
    // Tornando a «Tutto» si spengono, e un altro filtro li riaccende.
    state.view = library.view(LibraryFilter.ALL)
    assertThat(state.interaction.filterActive).isFalse()
    state.view = library.view(LibraryFilter.FAVORITES)
    assertThat(state.interaction.filterActive).isTrue()
  }

  @Test
  fun laPresenzaDellIndiceSegueLaRegolaDelDesignSystem() {
    // I due stati di tutti i giorni non si vedono mai, nemmeno con un filtro e in selezione.
    assertThat(PresenceBadge.BOTH.toGallery().shownIn(selecting = true, filtered = true)).isFalse()
    assertThat(PresenceBadge.SAFE.toGallery().shownIn(selecting = true, filtered = true)).isFalse()
    // Solo sul telefono / solo sul NAS: col filtro o in selezione.
    for (badge in listOf(PresenceBadge.PHONE_ONLY, PresenceBadge.NAS_ONLY)) {
      assertThat(badge.toGallery().shownIn(selecting = false, filtered = false)).isFalse()
      assertThat(badge.toGallery().shownIn(selecting = false, filtered = true)).isTrue()
      assertThat(badge.toGallery().shownIn(selecting = true, filtered = false)).isTrue()
    }
    // Da verificare e il problema del backup chiedono attenzione: sempre.
    assertThat(PresenceBadge.TO_VERIFY.toGallery()).isEqualTo(GalleryPresence.ToVerify)
    assertThat(PresenceBadge.TO_VERIFY.toGallery().shownIn(selecting = false, filtered = false)).isTrue()
    assertThat(PresenceBadge.PROBLEM.toGallery().shownIn(selecting = false, filtered = false)).isTrue()
  }
}
