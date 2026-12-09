package dev.pampa.mycloudgallery.feature.integrations.picker

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIdTable
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.LibraryMediaDocuments
import dev.pampa.mycloudgallery.feature.integrations.provider.NoPreparation
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.query.FakeIntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.FakeIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbumKey
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationCategory
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChip
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChipKind
import dev.pampa.mycloudgallery.feature.integrations.query.NoIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.testing.FakeEntryGate
import java.util.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cantiere 7 (Wave 2D): il selettore con le schede rapide (Recenti · Album · Preferiti · Video · Solo sul NAS), la barra di ricerca con i chip interpretati
 * e il filtro finale dei nascosti. La scelta attraversa le schede; un nascosto dell'ultimo momento esce dalla griglia, dalla scelta e non si consegna; con
 * l'app bloccata il testo cercato non resta nello stato.
 */
@RunWith(AndroidJUnit4::class)
class PickerSearchTabsTest {

  private val labels = DocumentLabels("MyCloud Gallery", "Recenti", "Cartelle NAS")
  private val authority = "test.pkg.integrations.documents"
  private val scopes = mutableListOf<CoroutineScope>()
  private val hidden = LinkedHashSet<MediaId>()
  private val mask = HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }

  @Before
  fun reset() = IntegrationCounters.reset()

  @After
  fun cleanup() {
    scopes.forEach { it.cancel() }
    IntegrationCounters.reset()
  }

  private fun TestScope.vmScope(): CoroutineScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()).also { scopes += it }

  private class Rig(val library: FakeIntegrationLibrary, val gate: FakeEntryGate, val vm: PickerViewModel) {
    val ui: PickerUi get() = vm.ui.value
    val snapshot get() = library.items.view.value.snapshot

    fun shown(): List<MediaId> = (0 until ui.items.size).map { ui.items.idAt(it) }
  }

  private fun request(multiple: Boolean = true) = PickerRequest(PickerAction.GET_CONTENT, images = true, videos = true, allowMultiple = multiple, localOnly = false, mimeFilters = listOf("*/*"))

  private fun TestScope.rig(
    library: FakeIntegrationLibrary = FakeIntegrationLibrary(),
    search: dev.pampa.mycloudgallery.feature.integrations.query.IntegrationSearch = FakeIntegrationSearch(),
    albums: FakeIntegrationAlbums = FakeIntegrationAlbums(),
  ): Rig {
    val gate = FakeEntryGate(EntryDecision.ALLOWED)
    val documents = LibraryMediaDocuments(library, labels, DocumentIdTable(random = Random(31)), hiddenMask = mask)
    val vm = PickerViewModel(
      request(), gate, library, documents, authority, vmScope(), 5_000, NoPreparation,
      hiddenMask = mask, search = search, albums = albums, searchDebounceMs = 250,
    )
    vm.refreshGate()
    advanceUntilIdle()
    return Rig(library, gate, vm)
  }

  @Test
  fun leSchedeCambianoLaGriglia_ELaSceltaLeAttraversa() = runTest {
    val r = rig()
    assertThat(r.ui.screen).isEqualTo(PickerScreenState.GRID)
    assertThat(r.ui.category).isEqualTo(IntegrationCategory.RECENT)
    assertThat(r.ui.items.size).isEqualTo(r.library.items.view.value.size)
    assertThat(r.ui.searchAvailable).isTrue()

    r.vm.selectCategory(IntegrationCategory.FAVORITES)
    advanceUntilIdle()
    val favorites = r.shown()
    assertThat(favorites).isNotEmpty()
    assertThat(favorites.all { r.snapshot.hasFlag(r.snapshot.indexOf(it), CellFlags.FAVORITE) }).isTrue()
    r.vm.onTap(favorites.first())

    r.vm.selectCategory(IntegrationCategory.VIDEOS)
    advanceUntilIdle()
    val videos = r.shown()
    assertThat(videos).isNotEmpty()
    assertThat(videos.all { r.snapshot.kindAt(r.snapshot.indexOf(it)) == MediaKind.VIDEO }).isTrue()
    // La scelta fatta in "Preferiti" resta.
    assertThat(r.ui.selected).containsExactly(favorites.first())
    r.vm.onTap(videos.first())
    assertThat(r.ui.selected).containsExactly(favorites.first(), videos.first()).inOrder()

    r.vm.selectCategory(IntegrationCategory.NAS_ONLY)
    advanceUntilIdle()
    assertThat(r.shown().all { r.library.isNasOnly(r.snapshot.indexOf(it)) }).isTrue()
    assertThat(r.ui.selected).hasSize(2)
  }

  @Test
  fun laRicercaMostraIRisultatiNellOrdineDelMotore_ConIChip_EDopoUnaPausa() = runTest {
    val library = FakeIntegrationLibrary()
    val visible = library.visibleIds
    hidden += visible[7]
    val chips = listOf(IntegrationChip("marzo 2024", IntegrationChipKind.DATE), IntegrationChip("Anna", IntegrationChipKind.PERSON))
    val search = FakeIntegrationSearch(ids = listOf(visible[5], visible[2], visible[7], library.hiddenIds.first()), chips = chips)
    val r = rig(library = library, search = search)

    r.vm.updateQuery("m")
    r.vm.updateQuery("ma")
    r.vm.updateQuery("mare")
    runCurrent()
    assertThat(r.ui.query).isEqualTo("mare")
    assertThat(r.ui.searching).isTrue()
    // Nessuna ricerca a ogni tasto: dopo la pausa, una sola.
    assertThat(search.asked).isEmpty()
    advanceTimeBy(300)
    runCurrent()
    assertThat(search.asked).containsExactly("mare")
    assertThat(r.ui.searching).isFalse()
    assertThat(r.shown()).containsExactly(visible[5], visible[2]).inOrder()
    assertThat(r.ui.chips).containsExactlyElementsIn(chips).inOrder()
    // Il toString dello stato non dice cosa si cerca.
    assertThat(r.ui.toString()).doesNotContain("mare")

    r.vm.clearQuery()
    advanceUntilIdle()
    assertThat(r.ui.query).isEmpty()
    assertThat(r.ui.chips).isEmpty()
    assertThat(r.ui.items.size).isEqualTo(library.items.view.value.size - 1)
  }

  @Test
  fun unNascostoDellUltimoMomentoEsceDallaGrigliaDallaScelta_ENonSiConsegna() = runTest {
    val r = rig()
    val visible = r.library.visibleIds
    r.vm.onTap(visible[0])
    r.vm.onTap(visible[1])
    assertThat(r.ui.selected).hasSize(2)
    hidden += visible[0]
    // La griglia si rifinisce a ogni cambio (qui: si torna alla scheda): il nascosto esce dalla griglia e dalla scelta.
    r.vm.selectCategory(IntegrationCategory.FAVORITES)
    r.vm.selectCategory(IntegrationCategory.RECENT)
    advanceUntilIdle()
    assertThat(r.shown()).doesNotContain(visible[0])
    assertThat(r.ui.selected).containsExactly(visible[1])

    // Nascosto fra la scelta e "Scegli": la consegna lo ferma (filtro finale prima degli id).
    hidden += visible[1]
    r.vm.confirm()
    advanceUntilIdle()
    assertThat(r.vm.outcome.value).isNull()
    assertThat(r.ui.notice).isEqualTo(PickerNotice.NothingAvailable)
  }

  @Test
  fun unErroreDelFiltroFinaleNonMostraNiente_SiFallisceChiusi() = runTest {
    val library = FakeIntegrationLibrary()
    val gate = FakeEntryGate(EntryDecision.ALLOWED)
    val broken = HiddenMask { throw IllegalStateException("catalogo") }
    val documents = LibraryMediaDocuments(library, labels, DocumentIdTable(random = Random(32)), hiddenMask = broken)
    val vm = PickerViewModel(request(), gate, library, documents, authority, vmScope(), 5_000, NoPreparation, hiddenMask = broken)
    vm.refreshGate()
    advanceUntilIdle()
    vm.selectCategory(IntegrationCategory.FAVORITES)
    advanceUntilIdle()
    assertThat(vm.ui.value.items.size).isEqualTo(0)
  }

  @Test
  fun gliAlbumSiElencanoSiAprono_ESiChiudono() = runTest {
    val library = FakeIntegrationLibrary()
    val visible = library.visibleIds
    hidden += visible[4]
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000f6")
    val albums = FakeIntegrationAlbums(
      list = listOf(IntegrationAlbum(key, "Mare", 4, visible[4])),
      members = mutableMapOf(key to listOf(visible[3], visible[4], library.hiddenIds.first(), visible[8])),
    )
    val r = rig(library = library, albums = albums)
    r.vm.selectCategory(IntegrationCategory.ALBUMS)
    advanceUntilIdle()
    assertThat(r.ui.showsAlbumList).isTrue()
    assertThat(r.ui.items.size).isEqualTo(0)
    val album = r.ui.albums!!.single()
    assertThat(album.title).isEqualTo("Mare")
    // La copertina nascosta non si mostra.
    assertThat(album.cover).isNull()

    r.vm.openAlbum(album)
    advanceUntilIdle()
    assertThat(r.ui.showsAlbumList).isFalse()
    assertThat(r.shown()).containsExactly(visible[3], visible[8]).inOrder()

    r.vm.closeAlbum()
    advanceUntilIdle()
    assertThat(r.ui.showsAlbumList).isTrue()
    assertThat(r.ui.albums).hasSize(1)
  }

  @Test
  fun conLAppBloccataIlTestoCercatoNonRestaNelloStato() = runTest {
    val r = rig(search = FakeIntegrationSearch(ids = FakeIntegrationLibrary().visibleIds.take(2)))
    r.vm.updateQuery("vacanze")
    advanceUntilIdle()
    r.gate.decision = EntryDecision.NEEDS_UNLOCK
    r.vm.refreshGate()
    advanceUntilIdle()
    assertThat(r.ui.screen).isEqualTo(PickerScreenState.LOCKED)
    assertThat(r.ui.query).isEmpty()
    assertThat(r.ui.items.size).isEqualTo(0)
    r.gate.decision = EntryDecision.ALLOWED
    r.vm.refreshGate()
    advanceUntilIdle()
    assertThat(r.ui.screen).isEqualTo(PickerScreenState.GRID)
    assertThat(r.ui.query).isEmpty()
  }

  @Test
  fun senzaMotoreLaBarraNonCompare_EIlTestoSiIgnora() = runTest {
    val r = rig(search = NoIntegrationSearch)
    assertThat(r.ui.searchAvailable).isFalse()
    r.vm.updateQuery("mare")
    advanceUntilIdle()
    assertThat(r.ui.query).isEmpty()
    assertThat(r.ui.items.size).isEqualTo(r.library.items.view.value.size)
  }
}
