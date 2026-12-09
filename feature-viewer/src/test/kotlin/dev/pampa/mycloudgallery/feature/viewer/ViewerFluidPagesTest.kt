package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.AnimatedSpec
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageSource
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.imaging.contract.ZoomSpec
import dev.pampa.mycloudgallery.core.imaging.viewer.ViewerPageImages
import dev.pampa.mycloudgallery.core.imaging.viewer.ViewerPageRole
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Test

/**
 * Cantiere 5A (Wave 2A), le pagine del viewer nel pager vero:
 *  - una pagina che torna vicina e ha gia' la nitida di questo caricamento **non la ridecodifica** (la LRU l'ha tenuta);
 *  - per un media del NAS la pagina vicina chiede le immagini come [ViewerPageRole.NEIGHBOR] (mai l'originale dalla rete) e, quando diventa quella che si
 *    guarda, come [ViewerPageRole.CURRENT];
 *  - la pagina corrente e' nella LRU e protetta.
 */
class ViewerFluidPagesTest : ViewerTestBase() {

  override val fixture: ViewerFixture = ViewerFixture(count = 60)

  private fun pager() = composeRule.onNodeWithTag(ViewerTags.Pager)

  /** Una sorgente che conosce il ruolo della pagina: la vicina riceve solo l'anteprima (come la pipeline vera senza niente sul telefono). */
  private class RoleAwareImages : ViewerImageSource, ViewerPageImages {
    val requests = mutableListOf<Pair<MediaRef, ViewerPageRole>>()

    override fun state(ref: MediaRef, screen: IntSize): Flow<ViewerImageState> = state(ref, screen, ViewerPageRole.CURRENT)

    override fun state(ref: MediaRef, screen: IntSize, role: ViewerPageRole): Flow<ViewerImageState> = flow {
      requests += ref to role
      emit(ViewerImageState.Preview(ScriptedImages.bitmap(ref, 48)))
      if (role == ViewerPageRole.CURRENT) emit(ViewerImageState.Sharp(ScriptedImages.bitmap(ref), hdr = false, colorSpace = null))
    }

    override fun zoomSpec(ref: MediaRef): ZoomSpec? = ZoomSpec(1600, 900, tiled = false)

    override fun animated(ref: MediaRef): AnimatedSpec? = null

    fun rolesOf(ref: MediaRef): List<ViewerPageRole> = requests.filter { it.first == ref }.map { it.second }
  }

  @Test
  fun unaPaginaCheTornaVicinaNonRidecodificaLaSuaNitida() {
    val source = ScriptedImages { ref -> listOf(ScriptedImages.preview(ref), ScriptedImages.sharp(ref)) }
    val start = 4
    show(request = fixture.request(startIndex = start), services = services(imageSource = source))
    val ref = fixture.items.ref(fixture.idAt(start))
    assertThat(source.requested.count { it == ref }).isEqualTo(1)

    // Due pagine avanti (la 4 esce dalla finestra delle vicine e il suo caricamento si chiude), poi di nuovo indietro.
    repeat(2) {
      pager().performTouchInput { swipeToNext() }
      composeRule.waitForIdle()
    }
    repeat(2) {
      pager().performTouchInput { swipeToPrevious() }
      composeRule.waitForIdle()
    }

    // La nitida di prima c'era ancora: nessuna nuova richiesta per la pagina, nessuna nuova decodifica.
    assertThat(source.requested.count { it == ref }).isEqualTo(1)
  }

  @Test
  fun unaPaginaVicinaDelNasNonChiedeLaReteFinoAQuandoNonDiventaLaCorrente() {
    val index = (1 until fixture.library.count - 2).first {
      fixture.library.snapshot.kindAt(it) == MediaKind.PHOTO && fixture.library.snapshot.kindAt(it + 1) == MediaKind.PHOTO
    }
    fixture.placeCell(index)
    val items = NasItems(fixture.library.view(), fixture)
    val request = ViewerRequest(items = items, start = fixture.idAt(index), anchor = fixture.anchor, secure = false)
    val source = RoleAwareImages()
    show(request = request, services = services(imageSource = source))

    val current = items.ref(fixture.idAt(index))
    val next = items.ref(fixture.idAt(index + 1))
    assertThat(source.rolesOf(current)).containsExactly(ViewerPageRole.CURRENT)
    assertThat(source.rolesOf(next)).containsExactly(ViewerPageRole.NEIGHBOR)

    // Il pager va sulla vicina: ora e' lei a chiedere tutto (l'originale, se serve, si scarica per lei sola).
    pager().performTouchInput { swipeToNext() }
    composeRule.waitForIdle()

    assertThat(source.rolesOf(next)).containsExactly(ViewerPageRole.NEIGHBOR, ViewerPageRole.CURRENT).inOrder()
    // La pagina di prima ha gia' la sua nitida: da vicina non la richiede.
    assertThat(source.rolesOf(current)).containsExactly(ViewerPageRole.CURRENT)
  }

  @Test
  fun unaFotoDelTelefonoNonCambiaRuoloQuandoDiventaLaCorrente() {
    val source = RoleAwareImages()
    val start = 4
    show(request = fixture.request(startIndex = start), services = services(imageSource = source))
    val next = fixture.items.ref(fixture.idAt(start + 1))

    pager().performTouchInput { swipeToNext() }
    composeRule.waitForIdle()

    // Il telefono non ha rete da risparmiare: una richiesta sola, come pagina che si guarda, anche da vicina.
    assertThat(source.rolesOf(next)).containsExactly(ViewerPageRole.CURRENT)
  }
}
