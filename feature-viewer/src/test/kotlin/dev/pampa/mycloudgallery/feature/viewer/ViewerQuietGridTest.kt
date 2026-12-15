package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.testing.FakeThumbnailLoader
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.viewer.menu.AlbumMenuResult
import dev.pampa.mycloudgallery.feature.viewer.menu.ViewerAlbumActions
import dev.pampa.mycloudgallery.feature.viewer.menu.ViewerAlbumMenu
import org.junit.Test

/**
 * Wave A2 (P0-2, P1-3): il viewer non fa lavorare la Libreria nascosta sotto di lui.
 *  - a viewer aperto e fermo il caricatore delle miniature e' in pausa; la pausa si toglie quando comincia la chiusura e quando il viewer esce;
 *  - la cella della foto si porta in vista dopo una sosta, non a ogni pagina sfogliata;
 *  - le voci del menu ⋮ si costruiscono solo all'apertura del menu, per la foto che si vede.
 */
class ViewerQuietGridTest : ViewerTestBase() {

  private fun pager() = composeRule.onNodeWithTag(ViewerTags.Pager)

  private fun settle(millis: Long = 1_000) {
    composeRule.mainClock.advanceTimeBy(millis)
    composeRule.waitForIdle()
  }

  /** Gli album di prova: contano le letture del menu (una per costruzione delle voci) e per quale foto. */
  private class CountingAlbums : ViewerAlbumActions {
    val menuReads = ArrayList<MediaId>()

    override fun menu(id: MediaId): ViewerAlbumMenu {
      menuReads += id
      return ViewerAlbumMenu(addToAlbum = true, removeFromAlbum = false, setAsCover = false)
    }

    override fun addToAlbum(id: MediaId) = Unit

    override suspend fun removeFromAlbum(id: MediaId): AlbumMenuResult = AlbumMenuResult.FAILED

    override suspend fun setAsCover(id: MediaId): AlbumMenuResult = AlbumMenuResult.FAILED
  }

  @Test
  fun aViewerFermoLeMiniatureSonoInPausa_EAllaChiusuraRipartono() {
    val loader = FakeThumbnailLoader()
    show(services = services(thumbnails = loader))
    settle()
    assertThat(loader.paused).isTrue()
    // WA-Fix-1 (P2): il proprietario della pausa e' di questo viewer (`viewer-<uuid>`), non un nome condiviso da tutti i viewer.
    val (owner, paused) = loader.pauses.last()
    assertThat(owner).startsWith("$ViewerThumbnailPauseOwner-")
    assertThat(paused).isTrue()

    // La chiusura scopre la griglia: la pausa si toglie subito, prima che la foto arrivi nella cella.
    fixture.placeCell(4)
    composeRule.onNodeWithContentDescription("Chiudi").performClick()
    composeRule.waitUntil(10_000L) { closed == 1 }
    assertThat(loader.paused).isFalse()
    assertThat(loader.pauses.map { it.first }.toSet()).containsExactly(owner)
  }

  /**
   * WA-Fix-1 (P2): due viewer sullo stesso caricatore (multi-finestra). Quello che esce toglie solo la sua pausa: l'altro, ancora aperto e fermo, resta in
   * pausa (prima il proprietario era lo stesso nome per tutti e il primo viewer che usciva sbloccava anche l'altro).
   */
  @Test
  fun dueViewerUnoEsceLAltroRestaInPausa() {
    val loader = FakeThumbnailLoader()
    val services = services(thumbnails = loader)
    val first = fixture.request()
    val second = fixture.request()
    var firstVisible by mutableStateOf(true)
    composeRule.setContent {
      ViewerTestHost {
        if (firstVisible) ViewerOverlay(request = first, onClosed = { closed++ }, services = services)
        ViewerOverlay(request = second, onClosed = { closed++ }, services = services)
      }
    }
    composeRule.waitForIdle()
    settle()
    val owners = loader.pauses.filter { it.second }.map { it.first }.toSet()
    assertThat(owners).hasSize(2)
    assertThat(owners.all { it.startsWith("$ViewerThumbnailPauseOwner-") }).isTrue()

    firstVisible = false
    composeRule.waitForIdle()
    assertThat(loader.paused).isTrue()
    // L'ultima parola di ciascun proprietario: quello del viewer uscito ha tolto la sua pausa, quello rimasto e' ancora in pausa.
    val last = loader.pauses.associate { it }
    assertThat(last.keys).containsExactlyElementsIn(owners)
    assertThat(last.values.count { it }).isEqualTo(1)
    assertThat(last.values.count { !it }).isEqualTo(1)
  }

  @Test
  fun ilViewerCheEsceTogliePerSempreLaPausa() {
    val loader = FakeThumbnailLoader()
    val services = services(thumbnails = loader)
    val request = fixture.request()
    var visible by mutableStateOf(true)
    composeRule.setContent {
      ViewerTestHost { if (visible) ViewerOverlay(request = request, onClosed = { closed++ }, services = services) }
    }
    composeRule.waitForIdle()
    settle()
    assertThat(loader.paused).isTrue()

    // Tolto dalla composizione senza una chiusura (la schermata che lo ospita se ne va): nessuna pausa resta appesa.
    visible = false
    composeRule.waitForIdle()
    assertThat(loader.paused).isFalse()
  }

  @Test
  fun laCellaSiPortaInVistaDopoUnaSosta_NonAOgniPagina() {
    show()
    settle()
    pager().performTouchInput { swipeToNext() }
    composeRule.waitForIdle()
    composeRule.onNodeWithContentDescription("6 di 50").assertExists()
    // Appena arrivati sulla foto la griglia nascosta non si muove ancora.
    assertThat(fixture.anchor.revealed).doesNotContain(fixture.idAt(5))
    pager().performTouchInput { swipeToNext() }
    composeRule.waitForIdle()
    composeRule.onNodeWithContentDescription("7 di 50").assertExists()
    settleReveal()
    // Solo la foto su cui ci si e' fermati: quella di passaggio non ha fatto scorrere la Libreria.
    assertThat(fixture.anchor.revealed).doesNotContain(fixture.idAt(5))
    assertThat(fixture.anchor.revealed.last()).isEqualTo(fixture.idAt(6))
  }

  @Test
  fun leVociDelMenuSiCostruisconoSoloAllApertura() {
    val albums = CountingAlbums()
    show(services = services(albums = albums))
    settle()
    pager().performTouchInput { swipeToNext() }
    composeRule.waitForIdle()
    composeRule.onNodeWithContentDescription("6 di 50").assertExists()
    settle()
    // Sfogliare e restare sulla foto non costruisce il menu (prima: 250 ms dopo ogni pagina).
    assertThat(albums.menuReads).isEmpty()

    composeRule.onNodeWithContentDescription("Altre azioni").performClick()
    composeRule.waitUntil(10_000L) { composeRule.onAllNodesWithText("Informazioni").fetchSemanticsNodes().isNotEmpty() }
    // Costruite all'apertura, per la foto che si vede.
    assertThat(albums.menuReads).isNotEmpty()
    assertThat(albums.menuReads.toSet()).containsExactly(fixture.idAt(5))
  }
}
