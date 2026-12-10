package dev.pampa.mycloudgallery.integrations

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.AlbumContent
import dev.pampa.mycloudgallery.core.albums.contract.AlbumList
import dev.pampa.mycloudgallery.core.albums.contract.AlbumListSort
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.CoverRef
import dev.pampa.mycloudgallery.core.albums.noop.NoAlbums
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.testing.NasMix
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumSort
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchChip
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchMediaType
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbumKey
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChipKind
import dev.pampa.mycloudgallery.feature.integrations.quick.InMemoryShareTargetStore
import dev.pampa.mycloudgallery.feature.integrations.quick.RecentShareTargets
import dev.pampa.mycloudgallery.feature.integrations.quick.ShareTarget
import dev.pampa.mycloudgallery.feature.integrations.share.ShareHolder
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.SharedFile
import dev.pampa.mycloudgallery.feature.integrations.share.testing.RecordingUriRevoker
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 7 (Wave 2D) in `:app`: la scorciatoia dinamica «Cerca foto» (intento esplicito sulla `MainActivity`, sola azione, evento servito una volta),
 * le traduzioni della ricerca e degli album per il nucleo condiviso, e l'invio rapido di [AppShares] (intento esplicito all'app scelta, la scelta dell'app con
 * il ritorno, un'app che non parte piu' si dimentica).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class Cantiere7AppIntegrationsTest {

  @get:Rule val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()

  // --- «Cerca foto» -----------------------------------------------------------------------------------------------------

  @Test
  fun laScorciatoiaCercaFotoApreLaMainActivityConLaSolaAzione() {
    val intent = SearchShortcut.intent(app)
    assertThat(intent.action).isEqualTo(SearchShortcut.ACTION_SEARCH_PHOTOS)
    assertThat(intent.component).isEqualTo(ComponentName(app.packageName, "dev.pampa.mycloudgallery.MainActivity"))
    assertThat(intent.extras).isNull()
    assertThat(intent.data).isNull()
    val info = SearchShortcut.info(app)
    assertThat(info.id).isEqualTo(SearchShortcut.ID)
    assertThat(info.shortLabel.toString()).isEqualTo("Cerca foto")
    assertThat(info.longLabel.toString()).isEqualTo("Cerca nelle tue foto")
    assertThat(SearchShortcut.isSearchRequest(intent)).isTrue()
    assertThat(SearchShortcut.isSearchRequest(Intent(Intent.ACTION_VIEW))).isFalse()
    assertThat(SearchShortcut.isSearchRequest(null)).isFalse()

    assertThat(SearchShortcut.publish(app)).isTrue()
    assertThat(ShortcutManagerCompat.getDynamicShortcuts(app).map { it.id }).contains(SearchShortcut.ID)
    SearchShortcut.remove(app)
    assertThat(ShortcutManagerCompat.getDynamicShortcuts(app).map { it.id }).doesNotContain(SearchShortcut.ID)
  }

  @Test
  fun laRichiestaDiCercaSiServeUnaVoltaSola() {
    val requests = SearchShortcutRequests()
    assertThat(requests.take()).isFalse()
    requests.request()
    requests.request()
    assertThat(requests.pending.value).isTrue()
    assertThat(requests.take()).isTrue()
    assertThat(requests.take()).isFalse()
  }

  // --- Ricerca e album per il nucleo ------------------------------------------------------------------------------------

  private val library = SyntheticLibrary(seed = 13, count = 20, mix = NasMix(nasOnlyPercent = 40, bothPercentOfPhone = 25))

  @Test
  fun laRicercaDelMotoreDiventaIdNellOrdineDelMotoreEChipConIlLoroGenere() = runBlocking {
    val snapshot = library.snapshot
    val asked = ArrayList<SearchRequest>()
    val engine = object : SearchEngine {
      override suspend fun search(request: SearchRequest): SearchResults {
        asked += request
        return SearchResults(
          chips = listOf(SearchChip.Word("mare", exact = false), SearchChip.MediaType(SearchMediaType.VIDEO, "Video"), SearchChip.Word(" ", exact = false)),
          confident = IndexOrderedTimelineView(snapshot, intArrayOf(4, 1, 9)),
          likely = IndexOrderedTimelineView(snapshot, intArrayOf(2)),
          coverage = SearchCoverage.Complete,
          notices = emptyList(),
          order = request.order,
        )
      }

      override suspend fun similar(media: MediaId, order: ResultOrder): SearchResults = error("non serve")

      override suspend fun similarToAll(media: List<MediaId>, order: ResultOrder): SearchResults = error("non serve")

      override val coverage: StateFlow<SearchCoverage> = MutableStateFlow(SearchCoverage.Complete)
      override val readiness: StateFlow<SearchReadiness> = MutableStateFlow(SearchReadiness.Ready)
    }
    val search = AppIntegrationSearch { engine }
    assertThat(search.available).isTrue()
    val result = search.search("mare video")
    // I soli sicuri, nell'ordine del motore; "Pertinenti", senza "Mostra anche…".
    assertThat(result.ids).containsExactly(snapshot.idAt(4), snapshot.idAt(1), snapshot.idAt(9)).inOrder()
    assertThat(asked.single().order).isEqualTo(ResultOrder.RELEVANT)
    assertThat(asked.single().showLikely).isFalse()
    assertThat(result.chips.map { it.label }).containsExactly("mare", "Video").inOrder()
    assertThat(result.chips.map { it.kind }).containsExactly(IntegrationChipKind.WORD, IntegrationChipKind.TYPE).inOrder()
    assertThat(AppIntegrationSearch { null }.available).isFalse()
  }

  @Test
  fun gliAlbumDiventanoChiaviOpacheConIMembriNellOrdineDellAlbum() = runBlocking {
    val snapshot = library.snapshot
    val id = AlbumId("00000000-0000-0000-0000-000000000099")
    val album = Album.Manual(id = id, title = "Mare", cover = CoverRef.Chosen(snapshot.idAt(3)), count = 2, sort = AlbumSort.entries.first(), updatedAtNas = 1L, newestDay = null)
    val albums = object : Albums by NoAlbums {
      override val all: StateFlow<AlbumList> = MutableStateFlow(AlbumList(listOf(album), AlbumListSort.RECENT))

      override fun content(id: AlbumId): Flow<AlbumContent?> =
        flowOf(if (id == album.id) AlbumContent(album, IndexOrderedTimelineView(snapshot, intArrayOf(7, 3))) else null)
    }
    val adapter = AppIntegrationAlbums { albums }
    val listed = adapter.albums().single()
    assertThat(listed.key).isEqualTo(IntegrationAlbumKey(id.value))
    assertThat(listed.title).isEqualTo("Mare")
    assertThat(listed.cover).isEqualTo(snapshot.idAt(3))
    assertThat(adapter.members(listed.key)).containsExactly(snapshot.idAt(7), snapshot.idAt(3)).inOrder()
    assertThat(adapter.members(IntegrationAlbumKey("non-un-uuid"))).isNull()
    assertThat(adapter.members(IntegrationAlbumKey("00000000-0000-0000-0000-000000000098"))).isNull()
    assertThat(AppIntegrationAlbums { null }.albums()).isEmpty()
  }

  // --- Invio rapido ------------------------------------------------------------------------------------------------------

  private fun prepared(dir: File): SharePreparation.Ready {
    dir.mkdirs()
    val file = File(dir, "foto.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val uri = Uri.parse("content://prova/${dir.name}")
    return SharePreparation.Ready(listOf(SharedFile(uri, "image/jpeg", 3, file)), ShareLease(listOf(uri), listOf(dir), RecordingUriRevoker(), null), 1)
  }

  @Test
  fun lInvioRapidoVaEsplicitoAllAppScelta_EUnAppCheNonParteSiDimentica() = runTest {
    val targets = RecentShareTargets(InMemoryShareTargetStore(), app.packageName)
    val whatsapp = ShareTarget("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker")
    targets.record(whatsapp)
    var n = 0
    val shares = AppShares(
      app,
      { _, _, _ -> prepared(File(temp.root, "share/${++n}")) },
      MutableStateFlow(true),
      ShareHolder(backgroundScope, StandardTestDispatcher(testScheduler)),
      backgroundScope,
      chooser = { Intent.createChooser(it, "scegli") },
      recentTargets = targets,
      // Wave 3: senza la maschera dei nascosti l'invio rapido fallisce chiuso (scelta di sistema senza ritorno): qui nessun nascosto.
      hidden = HiddenMask { emptySet() },
    )
    shares.viewer.startTo(listOf(MediaId.random()), whatsapp)
    runCurrent()
    val launch = checkNotNull(shares.launches.value)
    assertThat(launch.intent.action).isEqualTo(Intent.ACTION_SEND)
    assertThat(launch.intent.component).isEqualTo(whatsapp.component)
    assertThat(launch.intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
    assertThat(launch.intent.clipData).isNotNull()
    // L'app non c'e' piu': la copia si toglie e l'app si dimentica.
    shares.launched(launch, ok = false)
    // Revisione della Wave 3 (M4): si dimentica dopo aver guardato che l'app non c'e' piu' (di serie: si').
    runCurrent()
    assertThat(File(temp.root, "share/1").exists()).isFalse()
    assertThat(targets.recent()).isEmpty()

    // "Condividi" normale: la scelta dell'app (con il ritorno legato da `:app`).
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    val chooser = checkNotNull(shares.launches.value)
    assertThat(chooser.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    shares.launched(chooser, ok = true)
    shares.releaseAll()
  }
}
