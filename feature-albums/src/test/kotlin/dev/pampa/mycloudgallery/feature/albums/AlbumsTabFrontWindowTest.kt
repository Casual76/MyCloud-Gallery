package dev.pampa.mycloudgallery.feature.albums

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.CoverRef
import dev.pampa.mycloudgallery.core.albums.testing.FakeAlbumLibrary
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumSort
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabEntry
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabScreen
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabState
import dev.pampa.mycloudgallery.feature.albums.tab.NoAlbumsTabHandlers
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumHost
import java.util.UUID
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * B7 (revisione Wave B): le schede principali restano vive in `FluidTabPages` e il caricatore delle miniature ha **una** finestra per tutti (la Libreria,
 * Album, Raccolte). La scheda Album manda la sua finestra solo mentre e' davanti (`LocalFluidRouteFront`): nascosta, voci nuove non sostituiscono la finestra
 * della scheda in vista; tornata davanti la rimanda **subito**, anche con le righe identiche (un'altra scheda, intanto, l'ha sostituita).
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_360_QUALIFIERS)
class AlbumsTabFrontWindowTest : AlbumsComposeTest() {

  /** [count] album con la copertina di un media proprio; [shift] sposta le copertine (un catalogo cambiato: le stesse righe, altre foto). */
  private fun albums(count: Int, shift: Int = 0): AlbumsTabState.Ready {
    val items = (0 until count).map { n ->
      AlbumsTabEntry.Item(
        Album.Manual(
          id = AlbumId(UUID(0x7_0000_0000L, n.toLong()).toString()),
          title = "Album $n",
          cover = CoverRef.Auto(FakeAlbumLibrary.id(n + shift)),
          count = 3,
          sort = AlbumSort.NEWEST_FIRST,
          updatedAtNas = 1_000L + n,
          newestDay = null,
        ),
      )
    }
    return AlbumsTabState.Ready(items, pinned = 0)
  }

  private fun cover(state: AlbumsTabState.Ready, index: Int): MediaId? = state.entries[index].cover

  private val thumbs = TestAlbumThumbnails()
  private val front = mutableStateOf(true)
  private var state by mutableStateOf(albums(30))

  private fun showTab() {
    show {
      CompositionLocalProvider(LocalFluidRouteFront provides front) {
        AlbumHost { AlbumsTabScreen(state, thumbs.thumbnails, NoAlbumsTabHandlers) }
      }
    }
  }

  private fun visibleOfLastWindow(): List<MediaId> = thumbs.loader.windows.last().first.map { it.key.mediaId }

  @Test
  fun nascosta_unAggiornamentoDelleVociNonMandaLaFinestra_eTornataDavantiLaRimandaSubito() {
    showTab()
    assertThat(thumbs.loader.windows).isNotEmpty()
    assertThat(visibleOfLastWindow()).contains(cover(state, 0))

    composeRule.runOnIdle { front.value = false }
    composeRule.waitForIdle()
    val hiddenAt = thumbs.loader.windows.size

    // Il catalogo cambia mentre la scheda e' nascosta: copertine nuove nelle stesse righe.
    val updated = albums(30, shift = 500)
    composeRule.runOnIdle { state = updated }
    composeRule.waitForIdle()
    assertWithMessage("nascosta, la scheda Album non sostituisce la finestra di chi e' davanti")
      .that(thumbs.loader.windows.size).isEqualTo(hiddenAt)

    // Torna davanti: la finestra delle righe in vista riparte subito, con le copertine nuove.
    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    assertThat(thumbs.loader.windows.size).isEqualTo(hiddenAt + 1)
    assertThat(visibleOfLastWindow()).contains(cover(updated, 0))
    assertThat(visibleOfLastWindow()).doesNotContain(cover(albums(30), 0))
  }

  @Test
  fun tornataDavantiConLeRigheIdentiche_laFinestraSiRipubblicaSubito() {
    showTab()
    val first = thumbs.loader.windows.last()

    composeRule.runOnIdle { front.value = false }
    composeRule.waitForIdle()
    val hiddenAt = thumbs.loader.windows.size
    // Intanto un'altra scheda (la Libreria) ha mandato la sua finestra al caricatore comune.
    composeRule.runOnIdle { thumbs.loader.window(emptyList(), emptyList()) }

    // Niente e' cambiato nelle righe: tornata davanti la scheda rimanda comunque la sua finestra, la stessa di prima.
    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    assertThat(thumbs.loader.windows.size).isEqualTo(hiddenAt + 2)
    val republished = thumbs.loader.windows.last()
    assertThat(republished.first.map { it.key }).containsExactlyElementsIn(first.first.map { it.key }).inOrder()
    assertThat(republished.second.map { it.key }).containsExactlyElementsIn(first.second.map { it.key }).inOrder()
  }
}
