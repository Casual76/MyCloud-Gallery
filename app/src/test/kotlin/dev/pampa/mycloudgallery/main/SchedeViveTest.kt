package dev.pampa.mycloudgallery.main

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.SHOT_PHONE
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.CoverRef
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTab
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.testing.FakePlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.testing.FakeThumbnailLoader
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumSort
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumRefs
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumThumbnails
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabEntry
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabScreen
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabState
import dev.pampa.mycloudgallery.feature.albums.tab.NoAlbumsTabHandlers
import dev.pampa.mycloudgallery.feature.library.collections.CollectionsLayoutViewModel
import dev.pampa.mycloudgallery.feature.library.collections.CollectionsSectionProvider
import dev.pampa.mycloudgallery.feature.library.collections.CollectionsTab
import dev.pampa.mycloudgallery.feature.library.collections.testing.CollectionsSectionSamples
import dev.pampa.mycloudgallery.feature.library.collections.testing.FakeCollectionsWorld
import dev.pampa.mycloudgallery.status.GlobalStatus
import java.util.Optional
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Wave B1 (Fluid Engine R38): le schede principali stanno in `FluidTabPages`. Cambiare scheda non smonta niente (la pagina resta composta, con il
 * suo stato: niente `SaveableStateProvider` che ricostruisce da zero), ma **una sola scheda e' davanti**: la nascosta non e' "davanti" per
 * `LocalFluidRouteFront` (la griglia ferma la finestra delle miniature, le sonde si fermano) e il suo fondale non arriva al vetro della pillola ne'
 * a quello delle notifiche della radice ([TabBackdrops], [GalleryChromeBackdrop]).
 *
 * B7 (revisione Wave B): con le schede **vere** (Album e Raccolte) sullo **stesso** caricatore delle miniature, come in produzione: un aggiornamento della
 * scheda nascosta (voci nuove, il catalogo che si rilegge) non sostituisce mai la finestra della scheda in vista, e il cambio di scheda la ripubblica subito.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = SHOT_PHONE)
class SchedeViveTest {

  private val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  /** La vita di una pagina di prova: quante volte e' entrata e uscita dalla composizione, chi e', se e' davanti, il suo fondale. */
  private class PageLife {
    var entered = 0
    var left = 0
    val identities = mutableListOf<Any>()
    var front: Boolean? = null
    var backdrop: GlassBackdropState? = null
  }

  private var tab by mutableStateOf(GalleryTab.Albums)
  private val chrome = GalleryChromeBackdrop()
  private val albums = PageLife()
  private val collections = PageLife()

  /** Una pagina come quelle vere: un fondale suo, consegnato alla pillola con `backdropOut` (come `AlbumsTabScreen`). */
  @Composable
  private fun Page(life: PageLife, slot: CollectionsSlot, label: String) {
    val identity = remember { Any() }
    // Letto in composizione (non solo nel SideEffect): la pagina si ricompone quando cambia, come fa chi lo usa davvero.
    val front = LocalFluidRouteFront.current.value
    val backdrop = rememberGlassBackdrop()
    DisposableEffect(Unit) {
      life.entered++
      onDispose { life.left++ }
    }
    SideEffect {
      if (life.identities.lastOrNull() !== identity) life.identities += identity
      life.front = front
      life.backdrop = backdrop
      slot.backdropOut(backdrop)
    }
    Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) { Text(label) }
  }

  private fun show() {
    compose.setContent {
      MyCloudGalleryTheme {
        CompositionLocalProvider(LocalGalleryChromeBackdrop provides chrome) {
          MainScaffold(
            status = GlobalStatus.HOME_CONNECTED,
            selectedTab = tab,
            onSelectTab = { tab = it },
            onStatusClick = {},
            onOpenSettings = {},
            albums = { slot -> Page(albums, slot, ALBUMS) },
            collections = { slot -> Page(collections, slot, COLLECTIONS) },
          )
        }
      }
    }
    compose.waitForIdle()
  }

  private fun select(next: GalleryTab) {
    tab = next
    compose.waitForIdle()
  }

  /** B7: il caricatore comune delle schede vere (uno solo, come `PipelineThumbnailLoader`): registra le finestre e le richieste tenute accanto. */
  private class SharedLoader(private val inner: FakeThumbnailLoader = FakeThumbnailLoader()) : ThumbnailLoader by inner {
    val windows get() = inner.windows
    val keeps = mutableListOf<Pair<String, List<ThumbRequest>>>()
    override fun keep(owner: String, requests: List<ThumbRequest>) {
      keeps += owner to requests
    }
  }

  /** Le copertine della scheda Album: media di uno spazio loro, cosi' una finestra si riconosce dalle sue foto. */
  private object AlbumCovers : AlbumRefs {
    override fun refAt(snapshot: TimelineSnapshot, index: Int): MediaRef = refOf(snapshot.idAt(index))

    override fun request(media: MediaId): ThumbRequest = ThumbRequest(ThumbKey(media, 0L, ThumbBucket.M), refOf(media))

    private fun refOf(media: MediaId): MediaRef = MediaRef.Synthetic(media.value.hashCode().toLong(), 1_200, 900)

    fun media(n: Int): MediaId = MediaId(UUID(0xA1B0_0000_0000L + n, n.toLong()).toString())
  }

  private fun albumsTab(count: Int, shift: Int = 0): AlbumsTabState.Ready = AlbumsTabState.Ready(
    (0 until count).map { n ->
      AlbumsTabEntry.Item(
        Album.Manual(
          id = AlbumId(UUID(0xA1B0_0000_0000L, n.toLong()).toString()),
          title = "Album $n",
          cover = CoverRef.Auto(AlbumCovers.media(n + shift)),
          count = 3,
          sort = AlbumSort.NEWEST_FIRST,
          updatedAtNas = 1_000L + n,
          newestDay = null,
        ),
      )
    },
    pinned = 0,
  )

  private fun mediaOf(window: Pair<List<ThumbRequest>, List<ThumbRequest>>): List<MediaId> = (window.first + window.second).map { it.key.mediaId }

  @Test
  fun cambiandoSchedaLePagineRestanoComposteENonRipartonoDaCapo() {
    show()
    compose.onNodeWithText(ALBUMS).assertIsDisplayed()

    select(GalleryTab.Collections)
    compose.onNodeWithText(COLLECTIONS).assertIsDisplayed()
    // Nascosta: niente semantica (TalkBack e le prove non la trovano), ma e' ancora composta.
    compose.onNodeWithText(ALBUMS).assertDoesNotExist()
    select(GalleryTab.Library)
    select(GalleryTab.Albums)
    compose.onNodeWithText(ALBUMS).assertIsDisplayed()

    assertThat(albums.entered).isEqualTo(1)
    assertThat(albums.left).isEqualTo(0)
    assertThat(albums.identities).hasSize(1)
    assertThat(collections.entered).isEqualTo(1)
    assertThat(collections.left).isEqualTo(0)
    assertThat(collections.identities).hasSize(1)
  }

  @Test
  fun soloLaSchedaInVistaEDavanti() {
    show()
    assertThat(albums.front).isTrue()

    select(GalleryTab.Collections)
    assertThat(albums.front).isFalse()
    assertThat(collections.front).isTrue()

    select(GalleryTab.Library)
    assertThat(albums.front).isFalse()
    assertThat(collections.front).isFalse()

    select(GalleryTab.Albums)
    assertThat(albums.front).isTrue()
    assertThat(collections.front).isFalse()
  }

  @Test
  fun ilVetroDellaRadiceRifrangeSoloIlFondaleDellaSchedaInVista() {
    show()
    assertThat(albums.backdrop).isNotNull()
    assertThat(chrome.current).isSameInstanceAs(albums.backdrop)

    select(GalleryTab.Collections)
    assertThat(collections.backdrop).isNotNull()
    assertThat(chrome.current).isSameInstanceAs(collections.backdrop)

    select(GalleryTab.Library)
    // La Libreria consegna il suo: mai quello di una scheda nascosta, anche se si ricompone.
    assertThat(chrome.current).isNotNull()
    assertThat(chrome.current).isNotSameInstanceAs(albums.backdrop)
    assertThat(chrome.current).isNotSameInstanceAs(collections.backdrop)

    select(GalleryTab.Albums)
    assertThat(chrome.current).isSameInstanceAs(albums.backdrop)
  }

  @Test
  fun uscendoLoScaffoldRitiraIlFondaleDellaChrome() {
    var shown by mutableStateOf(true)
    compose.setContent {
      MyCloudGalleryTheme {
        CompositionLocalProvider(LocalGalleryChromeBackdrop provides chrome) {
          if (shown) {
            MainScaffold(
              status = GlobalStatus.HOME_CONNECTED,
              selectedTab = tab,
              onSelectTab = { tab = it },
              onStatusClick = {},
              onOpenSettings = {},
              albums = { slot -> Page(albums, slot, ALBUMS) },
            )
          }
        }
      }
    }
    compose.waitForIdle()
    assertThat(chrome.current).isNotNull()

    shown = false
    compose.waitForIdle()
    assertThat(chrome.current).isNull()
  }

  @Test
  fun leConsegneDeiFondaliSonoStabiliEScrivonoSoloSeCambia() {
    val backdrops = TabBackdrops()
    assertThat(backdrops.out(GalleryTab.Albums)).isSameInstanceAs(backdrops.out(GalleryTab.Albums))
    assertThat(backdrops.out(GalleryTab.Albums)).isNotSameInstanceAs(backdrops.out(GalleryTab.Collections))
    assertThat(backdrops[GalleryTab.Albums]).isNull()
    val offered = mutableListOf<GlassBackdropState?>()
    val owner = GalleryChromeBackdrop()
    compose.setContent {
      val a = rememberGlassBackdrop()
      val b = rememberGlassBackdrop()
      SideEffect {
        backdrops.out(GalleryTab.Albums)(a)
        backdrops.out(GalleryTab.Collections)(b)
        owner.offer(a)
        offered += owner.current
        owner.offer(a)
        offered += owner.current
      }
    }
    compose.waitForIdle()
    assertThat(backdrops[GalleryTab.Albums]).isNotNull()
    assertThat(backdrops[GalleryTab.Collections]).isNotNull()
    assertThat(backdrops[GalleryTab.Albums]).isNotSameInstanceAs(backdrops[GalleryTab.Collections])
    assertThat(backdrops[GalleryTab.Library]).isNull()
    assertThat(offered.distinct()).hasSize(1)
    owner.offer(null)
    assertThat(owner.current).isNull()
  }

  @Test
  fun b7_conDueSchedeVereSulloStessoCaricatore_laNascostaNonTogliMaiLaFinestraAQuellaInVista() {
    val loader = SharedLoader()
    val world = FakeCollectionsWorld()
    val collectionMedia = world.visibleIds
    val resources = ApplicationProvider.getApplicationContext<Application>().resources
    val providers: Set<CollectionsSectionProvider> = CollectionsSectionSamples.production(resources, world.visibleIds.toList(), emptyList()).toSet()
    val collectionsModel = CollectionsLayoutViewModel(world.source, FakePhoneMediaIntents(), providers, Optional.empty(), loader, Optional.empty())
    val albumThumbnails = AlbumThumbnails(loader, FakePlaceholderCache(), AlbumCovers)
    var albumsState by mutableStateOf(albumsTab(24))
    val albumMedia = (0 until 1_000).map { AlbumCovers.media(it) }.toSet()

    fun isAlbums(window: Pair<List<ThumbRequest>, List<ThumbRequest>>): Boolean = mediaOf(window).let { it.isNotEmpty() && albumMedia.containsAll(it) }
    fun isCollections(window: Pair<List<ThumbRequest>, List<ThumbRequest>>): Boolean = mediaOf(window).let { it.isNotEmpty() && collectionMedia.containsAll(it) }

    compose.setContent {
      MyCloudGalleryTheme {
        CompositionLocalProvider(LocalGalleryChromeBackdrop provides chrome) {
          MainScaffold(
            status = GlobalStatus.HOME_CONNECTED,
            selectedTab = tab,
            onSelectTab = { tab = it },
            onStatusClick = {},
            onOpenSettings = {},
            albums = { slot ->
              AlbumsTabScreen(albumsState, albumThumbnails, NoAlbumsTabHandlers, contentPadding = slot.contentPadding, backdropOut = slot.backdropOut)
            },
            collections = { slot ->
              CollectionsTab(
                contentPadding = slot.contentPadding,
                backdropOut = slot.backdropOut,
                onOpenViewer = {},
                onOpenCollection = {},
                onOpenSettings = {},
                statusHeader = slot.statusHeader,
                viewModel = collectionsModel,
              )
            },
          )
        }
      }
    }
    compose.waitForIdle()

    // Album davanti: la finestra e' sua.
    assertThat(isAlbums(loader.windows.last())).isTrue()

    // Raccolte davanti (prima visita): la finestra passa alle Raccolte; Album resta composta, nascosta.
    select(GalleryTab.Collections)
    assertThat(isCollections(loader.windows.last())).isTrue()

    // La scheda Album nascosta riceve voci nuove: nessuna finestra con le sue copertine, quella in vista resta delle Raccolte.
    var at = loader.windows.size
    compose.runOnIdle { albumsState = albumsTab(24, shift = 500) }
    compose.waitForIdle()
    assertThat(loader.windows.drop(at).filter { mediaOf(it).any { m -> m in albumMedia } }).isEmpty()
    assertThat(isCollections(loader.windows.last())).isTrue()

    // Di nuovo Album: la sua finestra riparte subito, con le copertine nuove.
    select(GalleryTab.Albums)
    assertThat(isAlbums(loader.windows.last())).isTrue()
    assertThat(mediaOf(loader.windows.last())).contains(AlbumCovers.media(500))

    // Ora sono le Raccolte, nascoste, a vedere il catalogo che si rilegge (anche oltre la dose di un secondo): niente finestra, niente tenute.
    at = loader.windows.size
    val keepsAt = loader.keeps.size
    compose.runOnIdle { world.systemRestored() }
    compose.mainClock.advanceTimeBy(2_500L)
    compose.waitForIdle()
    assertThat(loader.windows.drop(at).filter { mediaOf(it).any { m -> m in collectionMedia } }).isEmpty()
    assertThat(loader.keeps.drop(keepsAt).filter { it.second.isNotEmpty() }).isEmpty()
    assertThat(isAlbums(loader.windows.last())).isTrue()

    // E tornando alle Raccolte la loro finestra si ripubblica subito.
    select(GalleryTab.Collections)
    assertThat(isCollections(loader.windows.last())).isTrue()
  }

  private companion object {
    const val ALBUMS = "Pagina degli album"
    const val COLLECTIONS = "Pagina delle raccolte"
  }
}
