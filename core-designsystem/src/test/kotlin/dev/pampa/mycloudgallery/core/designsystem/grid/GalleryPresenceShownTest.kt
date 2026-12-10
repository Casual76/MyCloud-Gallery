package dev.pampa.mycloudgallery.core.designsystem.grid

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Wave 3 (Cantiere 8, la griglia senza «cruscotto tecnico»): quando un disco di presenza si vede ([GalleryPresence.shownIn]). La tabella
 * intera, una riga per stato: niente dischi per lo stato di tutti i giorni, «solo sul telefono» e «solo sul NAS» quando servono (selezione,
 * filtro), «da verificare» e «problema» sempre. Pura.
 */
class GalleryPresenceShownTest {

  private val contexts = listOf(false to false, true to false, false to true, true to true)

  @Test
  fun sulTelefonoESulNasEAlSicuroNonSiVedonoMai() {
    for (presence in listOf(GalleryPresence.Both, GalleryPresence.Safe)) {
      for ((selecting, filtered) in contexts) {
        assertWithMessage("$presence, selezione $selecting, filtro $filtered").that(presence.shownIn(selecting, filtered)).isFalse()
      }
      assertThat(presence.everShown).isFalse()
    }
  }

  @Test
  fun soloSulTelefonoESoloSulNasSoloInSelezioneOConUnFiltro() {
    for (presence in listOf(GalleryPresence.PhoneOnly, GalleryPresence.NasOnly)) {
      assertWithMessage("$presence a riposo").that(presence.shownIn(selecting = false, filtered = false)).isFalse()
      assertWithMessage("$presence in selezione").that(presence.shownIn(selecting = true, filtered = false)).isTrue()
      assertWithMessage("$presence con un filtro").that(presence.shownIn(selecting = false, filtered = true)).isTrue()
      assertWithMessage("$presence in selezione e con un filtro").that(presence.shownIn(selecting = true, filtered = true)).isTrue()
      assertThat(presence.contextual).isTrue()
      assertThat(presence.everShown).isTrue()
    }
  }

  @Test
  fun daVerificareEProblemaSiVedonoSempre() {
    for (presence in listOf(GalleryPresence.ToVerify, GalleryPresence.Problem)) {
      for ((selecting, filtered) in contexts) {
        assertWithMessage("$presence, selezione $selecting, filtro $filtered").that(presence.shownIn(selecting, filtered)).isTrue()
      }
      assertThat(presence.contextual).isFalse()
    }
  }

  @Test
  fun ogniStatoHaLaSuaRegola() {
    // Uno stato nuovo dell'enumerazione deve dire quando si vede: questa prova si aggiorna con lui.
    assertThat(GalleryPresence.entries).hasSize(6)
    val none: GalleryPresence? = null
    assertThat(none.shownOrNull(selecting = true, filtered = true)).isNull()
    assertThat(GalleryPresence.NasOnly.shownOrNull(selecting = false, filtered = false)).isNull()
    assertThat(GalleryPresence.NasOnly.shownOrNull(selecting = true, filtered = false)).isEqualTo(GalleryPresence.NasOnly)
  }

  @Test
  fun laGrigliaNonEFiltrataDiSerie() {
    assertThat(GalleryGridInteractionState().filterActive).isFalse()
  }
}
