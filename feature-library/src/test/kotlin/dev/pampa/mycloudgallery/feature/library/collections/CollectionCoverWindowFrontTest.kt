package dev.pampa.mycloudgallery.feature.library.collections

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.testing.FakeThumbnailLoader
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.collections.testing.FakeCollectionsWorld
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * B7 (revisione Wave B): la scheda Raccolte resta viva in `FluidTabPages` e il caricatore delle miniature ha **una** finestra per tutti. La finestra delle
 * copertine ([CollectionCoverWindow]) e le richieste tenute accanto a una griglia ([CollectionCovers.keep]) sono solo della scheda davanti
 * (`LocalFluidRouteFront`):
 *  - nascosta, schede che si spostano o un catalogo che cambia non chiamano piu' la finestra (non sostituiscono quella della scheda in vista);
 *  - finita dietro, le richieste tenute si lasciano subito;
 *  - tornata davanti, finestra o richieste tenute ripartono **subito**, anche con le stesse copertine.
 */
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
class CollectionCoverWindowFrontTest : ComposeScreenTest() {

  /** Il caricatore finto che in piu' registra le richieste tenute accanto alla finestra. */
  private class Recording(private val inner: FakeThumbnailLoader = FakeThumbnailLoader()) : ThumbnailLoader by inner {
    val windows get() = inner.windows
    val keeps = mutableListOf<Pair<String, List<ThumbRequest>>>()
    override fun keep(owner: String, requests: List<ThumbRequest>) {
      keeps += owner to requests
    }
  }

  private val world = FakeCollectionsWorld()
  private val photos = world.visibleIds.toList()
  private val loader = Recording()
  private val covers = CollectionCovers(loader, world.source.items(LibraryFilter.ALL), null, Dispatchers.Unconfined)
  private val viewport = CoverViewport()
  private val front = mutableStateOf(true)
  private val entries = (0 until 8).map { n ->
    CollectionEntry(code = "voce-$n", title = "Voce $n", subtitle = "", icon = FluidIcons.Schedule, tone = FluidTone.Primary, cover = photos[n])
  }

  private fun near(visible: IntRange, ahead: IntRange) {
    viewport.report(CAROUSEL, entries.slice(visible), entries.slice(ahead))
  }

  private fun showWindow(beside: Boolean) {
    near(visible = 0..1, ahead = 2..3)
    show {
      CompositionLocalProvider(LocalFluidRouteFront provides front) {
        CollectionCoverWindow(covers, entries, viewport, beside = beside)
      }
    }
  }

  private fun media(requests: List<ThumbRequest>): List<MediaId> = requests.map { it.key.mediaId }

  @Test
  fun nascosta_nienteFinestraPerSchedeNuoveOCatalogoCambiato_eTornataDavantiLaRimandaSubito() {
    showWindow(beside = false)
    assertThat(loader.windows).isNotEmpty()
    assertThat(media(loader.windows.last().first)).containsExactly(photos[0], photos[1])

    composeRule.runOnIdle { front.value = false }
    composeRule.waitForIdle()
    val hiddenAt = loader.windows.size

    // Nascosta: le schede vicine allo schermo cambiano...
    composeRule.runOnIdle { near(visible = 4..5, ahead = 6..7) }
    composeRule.waitForIdle()
    // ...e il catalogo si rilegge (una sincronizzazione): anche dopo la dose di un secondo, niente finestra.
    composeRule.runOnIdle { world.systemRestored() }
    composeRule.mainClock.advanceTimeBy(DOSE_MS)
    composeRule.waitForIdle()
    assertWithMessage("nascosta, la scheda Raccolte non sostituisce la finestra di chi e' davanti").that(loader.windows.size).isEqualTo(hiddenAt)
    assertThat(loader.keeps.filter { it.second.isNotEmpty() }).isEmpty()

    // Davanti di nuovo: la finestra delle schede vicine allo schermo di adesso riparte subito.
    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    assertThat(loader.windows.size).isEqualTo(hiddenAt + 1)
    assertThat(media(loader.windows.last().first)).containsExactly(photos[4], photos[5])
    assertThat(media(loader.windows.last().second)).containsExactly(photos[6], photos[7])
  }

  @Test
  fun tornataDavantiConLeStesseCopertine_laFinestraSiRipubblicaSubito() {
    showWindow(beside = false)
    val first = loader.windows.last()

    composeRule.runOnIdle { front.value = false }
    composeRule.waitForIdle()
    // Intanto la Libreria ha mandato la sua finestra al caricatore comune.
    composeRule.runOnIdle { loader.window(emptyList(), emptyList()) }
    val replacedAt = loader.windows.size

    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    assertThat(loader.windows.size).isEqualTo(replacedAt + 1)
    assertThat(loader.windows.last().first.map { it.key }).containsExactlyElementsIn(first.first.map { it.key }).inOrder()
    assertThat(loader.windows.last().second.map { it.key }).containsExactlyElementsIn(first.second.map { it.key }).inOrder()
  }

  @Test
  fun conUnaPaginaAccanto_finitaDietroLasciaLeRichiesteTenute_eTornataDavantiLeRitiene() {
    showWindow(beside = true)
    // Accanto a una griglia: le schede tengono le loro foto, la finestra non la toccano.
    assertThat(loader.windows).isEmpty()
    assertThat(loader.keeps.last().first).isEqualTo(CollectionCovers.KEEP_OWNER)
    assertThat(media(loader.keeps.last().second)).containsExactly(photos[0], photos[1], photos[2], photos[3])

    // Finita dietro: le richieste tenute si lasciano subito (niente memoria ne' posti per una scheda che nessuno guarda).
    composeRule.runOnIdle { front.value = false }
    composeRule.waitForIdle()
    assertThat(loader.keeps.last()).isEqualTo(CollectionCovers.KEEP_OWNER to emptyList<ThumbRequest>())
    val releasedAt = loader.keeps.size

    // Nascosta, le schede cambiano: niente si tiene di nuovo, niente finestra.
    composeRule.runOnIdle { near(visible = 4..5, ahead = 6..7) }
    composeRule.waitForIdle()
    assertThat(loader.keeps.size).isEqualTo(releasedAt)
    assertThat(loader.windows).isEmpty()

    // Davanti di nuovo: le richieste delle schede di adesso tornate tenute subito.
    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    assertThat(loader.keeps.last().first).isEqualTo(CollectionCovers.KEEP_OWNER)
    assertThat(media(loader.keeps.last().second)).containsExactly(photos[4], photos[5], photos[6], photos[7])
    assertThat(loader.windows).isEmpty()
  }

  private companion object {
    const val CAROUSEL = "carosello"

    /** Oltre la dose dei passaggi ([PassDose.PERIOD_MS]): un aggiornamento del catalogo trattenuto dalla dose sarebbe gia' arrivato. */
    const val DOSE_MS = 2_500L
  }
}
