package dev.pampa.mycloudgallery.feature.integrations.query

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounter
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cantiere 7 (Wave 2D): il nucleo unico delle integrazioni. Le schede (Recenti, Preferiti, Video, Solo sul NAS) sono quelle dei flag della **vista** di
 * adesso; gli anni e i mesi vengono dal giorno dello scatto; il filtro finale dei nascosti toglie anche cio' che la vista ha ancora e **fallisce chiuso**; il
 * cancello chiuso non lascia uscire niente; le pagine chiedono il filtro solo per il lotto che serve; album e ricerca passano dalla vista e dal filtro anche se
 * la loro porta "sbaglia".
 */
@RunWith(AndroidJUnit4::class)
class IntegrationQueryTest {

  private val library = FakeIntegrationLibrary()
  private val snapshot get() = library.items.view.value.snapshot
  private val hidden = LinkedHashSet<MediaId>()
  private val mask = HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }
  private var decision = EntryDecision.ALLOWED

  private fun query(
    albums: IntegrationAlbums = NoIntegrationAlbums,
    search: IntegrationSearch = NoIntegrationSearch,
    hiddenMask: HiddenMask = mask,
  ) = IntegrationQuery(library, hiddenMask, albums, search) { decision }

  private fun run(block: suspend () -> Unit) = runBlocking { block() }

  @Before
  fun reset() = IntegrationCounters.reset()

  @After
  fun cleanup() = IntegrationCounters.reset()

  // --- Schede ------------------------------------------------------------------------------------------------------------

  @Test
  fun leSchedeSonoQuelleDeiFlagDellaVistaNellOrdineDellaTimeline() = run {
    val q = query()
    val all = q.select(QueryScope.All)
    assertThat(all.size).isEqualTo(library.items.view.value.size)
    assertThat(all.indices.toList()).isEqualTo(all.indices.sorted())
    assertThat(q.select(IntegrationCategory.RECENT).size).isEqualTo(all.size)
    // "Album" da sola e' tutta la vista: l'album si sceglie a parte.
    assertThat(q.select(IntegrationCategory.ALBUMS).size).isEqualTo(all.size)

    val favorites = q.select(IntegrationCategory.FAVORITES)
    assertThat(favorites.size).isEqualTo((0 until snapshot.size).count { snapshot.hasFlag(it, CellFlags.FAVORITE) })
    assertThat(favorites.indices.all { snapshot.hasFlag(it, CellFlags.FAVORITE) }).isTrue()

    val videos = q.select(IntegrationCategory.VIDEOS)
    assertThat(videos.size).isGreaterThan(0)
    assertThat(videos.size).isEqualTo((0 until snapshot.size).count { snapshot.kindAt(it) == MediaKind.VIDEO })
    assertThat(videos.indices.all { snapshot.kindAt(it) == MediaKind.VIDEO }).isTrue()

    val nasOnly = q.select(IntegrationCategory.NAS_ONLY)
    assertThat(nasOnly.size).isGreaterThan(0)
    assertThat(nasOnly.indices.toList()).isEqualTo((0 until snapshot.size).filter { library.isNasOnly(it) })
  }

  @Test
  fun ilFiltroDellaRichiestaTieneSoloITipiEIPostiAmmessi() = run {
    val q = query()
    val localPhotos = q.select(QueryScope.All, filter = QueryFilter(images = true, videos = false, localOnly = true))
    assertThat(localPhotos.size).isGreaterThan(0)
    for (i in localPhotos.indices) {
      assertThat(snapshot.kindAt(i)).isNotEqualTo(MediaKind.VIDEO)
      assertThat(snapshot.hasFlag(i, CellFlags.ON_PHONE)).isTrue()
    }
    val onlyVideos = q.select(QueryScope.All, filter = QueryFilter(images = false, videos = true))
    assertThat(onlyVideos.indices.all { snapshot.kindAt(it) == MediaKind.VIDEO }).isTrue()
  }

  @Test
  fun conLAccessoParzialeLeSchedeSonoLaVistaNonLIndice() = run {
    val allowed = library.visibleIds.take(40).toSet()
    library.restrictView(allowed)
    val q = query()
    assertThat(q.select(QueryScope.All).size).isEqualTo(40)
    assertThat((0 until q.select(QueryScope.NasOnly).size).map { q.select(QueryScope.NasOnly).idAt(it) }.all { it in allowed }).isTrue()
  }

  // --- Date --------------------------------------------------------------------------------------------------------------

  @Test
  fun anniEMesiVengonoDalGiornoDelloScattoESommanoATutto() = run {
    val q = query()
    val all = q.select(QueryScope.All)
    val years = q.years(all)
    assertThat(years.sumOf { it.count }).isEqualTo(all.size)
    val dated = years.map { it.year }.filter { it != DateSlice.UNDATED_YEAR }
    assertThat(dated).isEqualTo(dated.sortedDescending())
    for (year in years.filter { it.year != DateSlice.UNDATED_YEAR }) {
      val months = q.months(all, year.year)
      assertThat(months.sumOf { it.count }).isEqualTo(year.count)
      assertThat(months.map { it.month }).isEqualTo(months.map { it.month }.sortedDescending())
      for (month in months) {
        val slice = q.select(QueryScope.All, slice = DateSlice(year.year, month.month))
        assertThat(slice.size).isEqualTo(month.count)
        assertThat(slice.indices.all { DateSlice.yearOf(snapshot.localDayAt(it)) == year.year && DateSlice.monthOf(snapshot.localDayAt(it)) == month.month }).isTrue()
        assertThat(q.restrict(all, DateSlice(year.year, month.month)).indices.toList()).isEqualTo(slice.indices.toList())
      }
    }
  }

  @Test
  fun unaDataCheNonEUnaDataStaFraGliScattiSenzaData() {
    assertThat(DateSlice.yearOf(0)).isEqualTo(DateSlice.UNDATED_YEAR)
    assertThat(DateSlice.yearOf(20241399)).isEqualTo(DateSlice.UNDATED_YEAR)
    assertThat(DateSlice.yearOf(20240315)).isEqualTo(2024)
    assertThat(DateSlice.monthOf(20240315)).isEqualTo(3)
    assertThat(DateSlice(2024, 3).accepts(20240315)).isTrue()
    assertThat(DateSlice(2024, 3).accepts(20240415)).isFalse()
    assertThat(DateSlice(DateSlice.UNDATED_YEAR).accepts(0)).isTrue()
    assertThat(DateSlice.All.accepts(0)).isTrue()
  }

  // --- Nascosti -----------------------------------------------------------------------------------------------------------

  @Test
  fun ilFiltroFinaleToglieINascostiDiAdesso_AncheSeLaVistaLiHaAncora() = run {
    val q = query()
    val all = q.select(QueryScope.All)
    hidden += all.idAt(0)
    hidden += all.idAt(5)
    val visible = q.visible(all)
    assertThat(visible.size).isEqualTo(all.size - 2)
    assertThat((0 until visible.size).map { visible.idAt(it) }).containsNoneIn(hidden)
    assertThat(IntegrationCounters.get(IntegrationCounter.HIDDEN_STOPPED)).isEqualTo(2L)
    assertThat(q.isVisibleNow(all.idAt(0))).isFalse()
    assertThat(q.isVisibleNow(all.idAt(1))).isTrue()
    // Un nascosto del catalogo (mai nella vista) non e' visibile nemmeno se il filtro finale non lo conosce.
    assertThat(q.isVisibleNow(library.hiddenIds.first())).isFalse()
    assertThat(q.visibleIds(listOf(all.idAt(1), library.hiddenIds.first(), all.idAt(5), all.idAt(1)))).containsExactly(all.idAt(1))
  }

  @Test
  fun unErroreDelFiltroFinaleNonLasciaUscireNiente_SiFallisceChiusi() = run {
    val broken = query(hiddenMask = HiddenMask { throw IllegalStateException("catalogo che non risponde") })
    val all = broken.select(QueryScope.All)
    assertThat(all.size).isGreaterThan(0)
    assertThat(broken.visible(all).size).isEqualTo(0)
    assertThat(broken.page(all, 0, 30).indices.size).isEqualTo(0)
    val some = (0 until 3).map { all.idAt(it) }
    assertThat(broken.hiddenAmong(some)).containsExactlyElementsIn(some)
    assertThat(broken.isVisibleNow(some.first())).isFalse()
    assertThat(broken.visibleIds(some)).isEmpty()
  }

  @Test
  fun conIlCancelloChiusoNienteEsce() = run {
    val search = FakeIntegrationSearch(ids = library.visibleIds.take(5), chips = listOf(IntegrationChip("Roma", IntegrationChipKind.PLACE)))
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000a1")
    val albums = FakeIntegrationAlbums(listOf(IntegrationAlbum(key, "Mare", 3, library.visibleIds.first())), mutableMapOf(key to library.visibleIds.take(3)))
    val q = query(albums = albums, search = search)
    val openSelection = q.select(QueryScope.All)
    for (closed in listOf(EntryDecision.NEEDS_UNLOCK, EntryDecision.NOT_READY, EntryDecision.LOADING, EntryDecision.STOPPED)) {
      decision = closed
      assertThat(q.isOpen()).isFalse()
      assertThat(q.select(QueryScope.All).size).isEqualTo(0)
      assertThat(q.select(QueryScope.Album(key)).size).isEqualTo(0)
      assertThat(q.visible(openSelection).size).isEqualTo(0)
      assertThat(q.page(openSelection, 0, 20).indices.size).isEqualTo(0)
      assertThat(q.albums()).isEmpty()
      val found = q.search("mare")
      assertThat(found.selection.size).isEqualTo(0)
      assertThat(found.chips).isEmpty()
    }
    // Il motore non e' stato nemmeno interrogato.
    assertThat(search.asked).isEmpty()
  }

  // --- Pagine ------------------------------------------------------------------------------------------------------------

  @Test
  fun lePagineChiedonoIlFiltroSoloPerIlLottoCheServeESaltanoINascosti() = run {
    val queried = AtomicInteger()
    val counting = HiddenMask { ids ->
      queried.addAndGet(ids.size)
      ids.filterTo(HashSet()) { it in hidden }
    }
    val q = query(hiddenMask = counting)
    val all = q.select(QueryScope.All)
    hidden += all.idAt(0)
    hidden += all.idAt(2)
    val first = q.page(all, 0, 30)
    assertThat(first.indices.size).isEqualTo(30)
    assertThat(first.next).isNotNull()
    assertThat(first.total).isNull()
    assertThat(queried.get()).isLessThan(120)
    val firstIds = first.indices.map { snapshot.idAt(it) }
    assertThat(firstIds).containsNoneIn(hidden)
    assertThat(firstIds.first()).isEqualTo(all.idAt(1))

    queried.set(0)
    val second = q.page(all, first.next!!, 30)
    assertThat(queried.get()).isLessThan(120)
    assertThat(second.indices.map { snapshot.idAt(it) }.intersect(firstIds.toSet())).isEmpty()

    // Una scelta piccola: il totale e' esatto e non c'e' seguito.
    val small = QuerySelection(all.view, all.indices.copyOf(10))
    val whole = q.page(small, 0, 30)
    assertThat(whole.next).isNull()
    assertThat(whole.total).isEqualTo(8)
    // Fuori misura: niente.
    assertThat(q.page(small, 50, 30).indices.size).isEqualTo(0)
    assertThat(q.page(small, 0, 0).indices.size).isEqualTo(0)
  }

  // --- Album -------------------------------------------------------------------------------------------------------------

  @Test
  fun gliAlbumNonMostranoCopertineNascosteOFuoriDallaVista_NeAlbumVuoti() = run {
    val visible = library.visibleIds
    hidden += visible[3]
    val keys = (1..4).map { IntegrationAlbumKey("00000000-0000-0000-0000-00000000000$it") }
    val albums = FakeIntegrationAlbums(
      listOf(
        IntegrationAlbum(keys[0], "Mare", 3, visible[3]), // copertina nascosta adesso
        IntegrationAlbum(keys[1], "Montagna", 2, visible[4]), // copertina visibile
        IntegrationAlbum(keys[2], "Vuoto", 0, null), // niente da mostrare
        IntegrationAlbum(keys[3], "Segreto", 1, library.hiddenIds.first()), // copertina mai nella vista
      ),
    )
    val listed = query(albums = albums).albums()
    assertThat(listed.map { it.title }).containsExactly("Mare", "Montagna", "Segreto").inOrder()
    assertThat(listed.first { it.title == "Mare" }.cover).isNull()
    assertThat(listed.first { it.title == "Montagna" }.cover).isEqualTo(visible[4])
    assertThat(listed.first { it.title == "Segreto" }.cover).isNull()
    // Una porta guasta: nessun album, mai un'eccezione.
    albums.fails = true
    assertThat(query(albums = albums).albums()).isEmpty()
  }

  @Test
  fun iMembriDiUnAlbumPassanoDallaVistaEDalFiltroFinale() = run {
    val visible = library.visibleIds
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000b2")
    hidden += visible[7]
    val albums = FakeIntegrationAlbums(
      members = mutableMapOf(key to listOf(visible[9], library.hiddenIds.first(), visible[7], visible[2], visible[9])),
    )
    val q = query(albums = albums)
    val selection = q.select(QueryScope.Album(key))
    // L'ordine dell'album, senza il nascosto del catalogo e senza doppioni.
    assertThat((0 until selection.size).map { selection.idAt(it) }).containsExactly(visible[9], visible[7], visible[2]).inOrder()
    val shown = q.visible(selection)
    assertThat((0 until shown.size).map { shown.idAt(it) }).containsExactly(visible[9], visible[2]).inOrder()
    // Un album che non c'e' o una porta guasta: niente.
    assertThat(q.select(QueryScope.Album(IntegrationAlbumKey("00000000-0000-0000-0000-0000000000ff"))).size).isEqualTo(0)
    albums.fails = true
    assertThat(q.select(QueryScope.Album(key)).size).isEqualTo(0)
  }

  // --- Ricerca -----------------------------------------------------------------------------------------------------------

  @Test
  fun laRicercaRestaNellaVistaNellAmbitoESenzaNascosti_ConIChipDelMotore() = run {
    val visible = library.visibleIds.filter { snapshot.kindAt(snapshot.indexOf(it)) != MediaKind.VIDEO }
    hidden += visible[11]
    val video = library.visibleIds.first { snapshot.kindAt(snapshot.indexOf(it)) == MediaKind.VIDEO }
    val chips = listOf(IntegrationChip("marzo 2024", IntegrationChipKind.DATE), IntegrationChip("Roma", IntegrationChipKind.PLACE))
    val search = FakeIntegrationSearch(ids = listOf(visible[20], library.hiddenIds.first(), visible[1], visible[11], video, visible[1]), chips = chips)
    val q = query(search = search)
    assertThat(q.searchAvailable).isTrue()

    val found = q.search("  mare a Roma  ")
    assertThat(search.asked).containsExactly("mare a Roma")
    assertThat((0 until found.selection.size).map { found.selection.idAt(it) }).containsExactly(visible[20], visible[1], video).inOrder()
    assertThat(found.chips).containsExactlyElementsIn(chips).inOrder()
    // Il toString di un chip non dice l'etichetta (puo' essere il nome di una persona).
    assertThat(chips.first().toString()).doesNotContain("marzo")

    // Il filtro della richiesta (niente video) e l'ambito (i video).
    val noVideos = q.search("mare", filter = QueryFilter(images = true, videos = false))
    assertThat((0 until noVideos.selection.size).map { noVideos.selection.idAt(it) }).doesNotContain(video)
    val onlyVideos = q.search("mare", scope = QueryScope.Videos)
    assertThat((0 until onlyVideos.selection.size).map { onlyVideos.selection.idAt(it) }).containsExactly(video)

    // Dentro un album: l'intersezione.
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000c3")
    val albums = FakeIntegrationAlbums(members = mutableMapOf(key to listOf(visible[1], visible[30])))
    val inAlbum = query(albums = albums, search = search).search("mare", scope = QueryScope.Album(key))
    assertThat((0 until inAlbum.selection.size).map { inAlbum.selection.idAt(it) }).containsExactly(visible[1])
  }

  @Test
  fun unMotoreGuastoAssenteOUnTestoVuotoNonTrovanoNiente_MaiUnEccezione() = run {
    val search = FakeIntegrationSearch(ids = library.visibleIds.take(3))
    val q = query(search = search)
    assertThat(q.search("   ").selection.size).isEqualTo(0)
    assertThat(search.asked).isEmpty()
    search.fails = true
    assertThat(q.search("mare").selection.size).isEqualTo(0)
    val none = query().search("mare")
    assertThat(none.available).isFalse()
    assertThat(none.selection.size).isEqualTo(0)
    // Una query lunghissima si tronca prima del motore.
    search.fails = false
    q.search("x".repeat(1_000))
    assertThat(search.asked.last().length).isEqualTo(IntegrationQuery.MAX_QUERY_CHARS)
  }
}
