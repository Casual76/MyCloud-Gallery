package dev.pampa.mycloudgallery.feature.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.albums.contract.AddOutcome
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.CreateOutcome
import dev.pampa.mycloudgallery.core.albums.contract.HiddenChoice
import dev.pampa.mycloudgallery.core.albums.contract.SharePlanOutcome
import dev.pampa.mycloudgallery.core.albums.contract.SharedAlbums
import dev.pampa.mycloudgallery.core.albums.contract.SmartRules
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.library.contract.VisibleMedia
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.ShareLevel
import dev.pampa.mycloudgallery.feature.albums.choose.AddResult
import dev.pampa.mycloudgallery.feature.albums.choose.AddToAlbumController
import dev.pampa.mycloudgallery.feature.albums.choose.AddToAlbumViewModel
import dev.pampa.mycloudgallery.feature.albums.contract.AddToAlbumRequest
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumMessage
import dev.pampa.mycloudgallery.feature.albums.nav.AlbumDependencies
import java.io.IOException
import java.util.Optional
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test

/**
 * Wave 2C, "Aggiungi ad album" a prova di doppio tocco: una scrittura alla volta, **un album solo** per foglio anche ritentando dopo un errore, la scelta
 * dei media che resta com'era dopo un errore recuperabile, e nessun ascolto dimenticato quando il foglio passa a un'altra richiesta.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddToAlbumRockSolidTest {

  private val all = listOf(AlbumsTestWorld.media(1), AlbumsTestWorld.media(2), AlbumsTestWorld.media(3))

  /** Tre foto della Libreria, la seconda nascosta: se ne offrono due. */
  private fun world(): AlbumsTestWorld = AlbumsTestWorld().also { it.library.put(it.photo(1), it.photo(2, hidden = true), it.photo(3)) }

  private fun TestScope.chooser(world: AlbumsTestWorld, albums: Albums = world.albums, request: AddToAlbumRequest = AddToAlbumRequest(all)) =
    AddToAlbumController(request, albums, world.sharedAlbums, world.library, world.runner, world.screens, backgroundScope).also { it.start() }

  /** Un `Albums` che conta le creazioni e le aggiunte, e che si puo' fermare a meta' (il NAS lento) o far fallire (memoria piena). */
  private class Watched(private val inner: Albums) : Albums by inner {
    var creates = 0
    var adds = 0
    var createGate: CompletableDeferred<Unit>? = null
    var addGate: CompletableDeferred<Unit>? = null
    var addFails = 0

    override suspend fun create(title: String, kind: AlbumKind, rules: SmartRules?): CreateOutcome {
      creates++
      createGate?.await()
      return inner.create(title, kind, rules)
    }

    override suspend fun add(id: AlbumId, media: List<MediaId>): AddOutcome {
      adds++
      addGate?.await()
      if (addFails > 0) {
        addFails--
        throw IOException("No space left on device")
      }
      return inner.add(id, media)
    }
  }

  private fun AlbumsTestWorld.manualTitles(): List<String> = albums.all.value.albums.map { it.title }

  @Test
  fun unDoppioToccoSuNuovoAlbumCreaUnAlbumSolo() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val albums = Watched(world.albums).apply { createGate = CompletableDeferred() }
    val c = chooser(world, albums)

    c.addToNewAlbum("Mare")
    c.addToNewAlbum("Mare")
    // Anche un tocco su un album dell'elenco, mentre il primo lavora, non fa niente.
    c.addToNewSharedAlbum("Mare")
    assertThat(c.ui.value.busy).isTrue()
    assertThat(albums.creates).isEqualTo(1)

    albums.createGate!!.complete(Unit)

    assertThat(albums.creates).isEqualTo(1)
    assertThat(world.manualTitles()).containsExactly("Mare")
    val result = c.ui.value.result as AddResult.Added
    assertThat(result.added).isEqualTo(2)
    assertThat(c.ui.value.busy).isFalse()
  }

  @Test
  fun unDoppioToccoSuUnAlbumAggiungeUnaVoltaSola() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val album = (world.albums.create("Mio", AlbumKind.MANUAL) as CreateOutcome.Created).id
    val albums = Watched(world.albums).apply { addGate = CompletableDeferred() }
    val c = chooser(world, albums)
    val target = world.albums.all.value.byId(album)!!

    c.add(target)
    c.add(target)
    c.addToNewAlbum("Altro")
    assertThat(albums.adds).isEqualTo(1)
    assertThat(albums.creates).isEqualTo(0)

    albums.addGate!!.complete(Unit)

    assertThat(albums.adds).isEqualTo(1)
    assertThat((c.ui.value.result as AddResult.Added).added).isEqualTo(2)
    // Finita la scrittura, un tocco vale di nuovo.
    c.add(target)
    assertThat(albums.adds).isEqualTo(2)
    assertThat((c.ui.value.result as AddResult.Added).alreadyThere).isEqualTo(2)
  }

  @Test
  fun seLeFotoNonEntranoRiprovareRiusaLAlbumAppenaNatoELaSceltaRestaComEra() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val albums = Watched(world.albums).apply { addFails = 1 }
    val c = chooser(world, albums)

    c.addToNewAlbum("Mare")

    // Errore recuperabile: il messaggio, niente "occupato", nessun risultato, e i media scelti sono ancora quelli.
    assertThat(c.ui.value.message).isEqualTo(AlbumMessage.NotSaved)
    assertThat(c.ui.value.busy).isFalse()
    assertThat(c.ui.value.result).isNull()
    assertThat(c.ui.value.count).isEqualTo(2)
    assertThat(world.manualTitles()).containsExactly("Mare")

    c.dismissMessage()
    c.addToNewAlbum("Mare")

    assertThat(albums.creates).isEqualTo(1)
    assertThat(world.manualTitles()).containsExactly("Mare")
    val result = c.ui.value.result as AddResult.Added
    assertThat(result.added).isEqualTo(2)
    assertThat(world.albums.all.value.byId(result.album)?.count).isEqualTo(2)
  }

  @Test
  fun riprovandoConUnAltroTitoloLAlbumAppenaNatoSiRinominaInveceDiRaddoppiare() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val albums = Watched(world.albums).apply { addFails = 1 }
    val c = chooser(world, albums)

    c.addToNewAlbum("Mare")
    c.dismissMessage()
    c.addToNewAlbum("Mare d'estate")

    assertThat(albums.creates).isEqualTo(1)
    assertThat(world.manualTitles()).containsExactly("Mare d'estate")
    assertThat((c.ui.value.result as AddResult.Added).added).isEqualTo(2)
  }

  @Test
  fun seLAlbumAppenaNatoESparitoIlNuovoTentativoNeCreaUnAltroNelloStessoTocco() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val albums = Watched(world.albums).apply { addFails = 1 }
    val c = chooser(world, albums)

    c.addToNewAlbum("Mare")
    val first = world.albums.all.value.albums.single().id
    // Eliminato altrove (un altro telefono, la pagina dell'album).
    world.albums.delete(first)
    c.dismissMessage()
    c.addToNewAlbum("Mare")

    assertThat(albums.creates).isEqualTo(2)
    val result = c.ui.value.result as AddResult.Added
    assertThat(result.album).isNotEqualTo(first)
    assertThat(result.added).isEqualTo(2)
    assertThat(world.manualTitles()).containsExactly("Mare")
    assertThat(c.ui.value.message).isNull()
  }

  @Test
  fun conLaMemoriaPienaIlNuovoAlbumCondivisoDiceCheNonEStatoFattoESiPuoRiprovare() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    var full = true
    val failing = object : SharedAlbums by world.sharedAlbums {
      override suspend fun create(title: String, level: ShareLevel, media: List<MediaId>, hidden: HiddenChoice): SharePlanOutcome =
        if (full) throw IOException("No space left on device") else world.sharedAlbums.create(title, level, media, hidden)
    }
    val c = AddToAlbumController(AddToAlbumRequest(all), world.albums, failing, world.library, world.runner, world.screens, backgroundScope)
      .also { it.start() }

    c.addToNewSharedAlbum("Famiglia")

    assertThat(c.ui.value.message).isEqualTo(AlbumMessage.NotSaved)
    assertThat(c.ui.value.busy).isFalse()
    assertThat(c.ui.value.count).isEqualTo(2)

    full = false
    c.dismissMessage()
    c.addToNewSharedAlbum("Famiglia")
    assertThat(c.ui.value.busy).isFalse()
    assertThat(c.ui.value.message).isNull()
  }

  @Test
  fun startDueVolteLeggeIMediaUnaVoltaSola() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    var reads = 0
    val visible = object : VisibleMedia by world.library {
      override suspend fun visible(ids: Collection<MediaId>): Set<MediaId> {
        reads++
        return world.library.visible(ids)
      }
    }
    val c = AddToAlbumController(AddToAlbumRequest(all), world.albums, world.sharedAlbums, visible, world.runner, world.screens, backgroundScope)
    c.start()
    c.start()
    assertThat(reads).isEqualTo(1)
    assertThat(c.ui.value.count).isEqualTo(2)
  }

  @Test
  fun chiusoIlFoglioLElencoSmetteDiAscoltareMaLaScritturaGiaPartitaFinisce() = runTest(UnconfinedTestDispatcher()) {
    val world = world()
    val album = (world.albums.create("Mio", AlbumKind.MANUAL) as CreateOutcome.Created).id
    val before = world.albums.all.subscriptionCount.value
    val albums = Watched(world.albums).apply { addGate = CompletableDeferred() }
    val c = chooser(world, albums)
    assertThat(world.albums.all.subscriptionCount.value).isEqualTo(before + 1)

    c.add(world.albums.all.value.byId(album)!!)
    c.close()
    testScheduler.runCurrent()

    // L'elenco non ascolta piu' (prima restava vivo fino alla fine del ViewModel)...
    assertThat(world.albums.all.subscriptionCount.value).isEqualTo(before)
    // ...ma la scrittura vive nell'ambito di chi ospita: non si interrompe a meta'.
    albums.addGate!!.complete(Unit)
    assertThat(world.albums.all.value.byId(album)?.count).isEqualTo(2)
  }

  @Test
  fun unaRichiestaNuovaChiudeIlFoglioDiPrimaEIlViewModelFinitoChiudeLUltimo() = runTest(UnconfinedTestDispatcher()) {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
      val world = world()
      val ports = AlbumDependencies(
        albums = Optional.of(world.albums),
        shared = Optional.of(world.sharedAlbums),
        choices = Optional.empty(),
        runner = Optional.of(world.runner),
        interpreter = Optional.empty(),
        engine = Optional.empty(),
        trips = Optional.empty(),
        people = Optional.empty(),
        members = Optional.empty(),
        pending = Optional.empty(),
        clock = Optional.of(world.screens),
        visible = Optional.of(world.library),
        peopleChoices = Optional.empty(),
      )
      val vm = AddToAlbumViewModel(ports)
      val store = ViewModelStore()
      val provider = ViewModelProvider(
        store,
        object : ViewModelProvider.Factory {
          @Suppress("UNCHECKED_CAST")
          override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
        },
      )
      assertThat(provider[AddToAlbumViewModel::class.java]).isSameInstanceAs(vm)
      val before = world.albums.all.subscriptionCount.value

      val first = AddToAlbumRequest(all)
      val c1 = vm.controllerFor(first).also { it.start() }
      // La stessa richiesta (la rotazione) ritrova lo stesso foglio.
      assertThat(vm.controllerFor(first)).isSameInstanceAs(c1)
      assertThat(world.albums.all.subscriptionCount.value).isEqualTo(before + 1)

      val c2 = vm.controllerFor(AddToAlbumRequest(all.take(1))).also { it.start() }
      testScheduler.runCurrent()
      assertThat(c2).isNotSameInstanceAs(c1)
      // Il foglio di prima ha smesso di ascoltare: ne ascolta uno solo, non due.
      assertThat(world.albums.all.subscriptionCount.value).isEqualTo(before + 1)

      store.clear()
      testScheduler.runCurrent()
      assertThat(world.albums.all.subscriptionCount.value).isEqualTo(before)
    } finally {
      Dispatchers.resetMain()
    }
  }
}
