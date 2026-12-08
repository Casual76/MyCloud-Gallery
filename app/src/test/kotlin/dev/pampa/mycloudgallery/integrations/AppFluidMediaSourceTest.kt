package dev.pampa.mycloudgallery.integrations

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.CancellationSignal
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.media.FluidMediaAccess
import dev.antigravity.fluidengine.media.FluidMediaAlbumRole
import dev.antigravity.fluidengine.media.FluidMediaDelivery
import dev.antigravity.fluidengine.media.FluidMediaItem
import dev.antigravity.fluidengine.media.FluidMediaKind
import dev.antigravity.fluidengine.media.FluidMediaProgress
import dev.antigravity.fluidengine.media.FluidMediaQuery
import dev.antigravity.fluidengine.media.FluidMediaRefusal
import dev.antigravity.fluidengine.media.FluidMediaRequest
import dev.antigravity.fluidengine.media.FluidMediaSourceContract
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.AlbumContent
import dev.pampa.mycloudgallery.core.albums.contract.AlbumList
import dev.pampa.mycloudgallery.core.albums.contract.AlbumListSort
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.CoverRef
import dev.pampa.mycloudgallery.core.albums.noop.NoAlbums
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.testing.NasMix
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.AlbumSort
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchChip
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import dev.pampa.mycloudgallery.feature.integrations.picker.PickerActivity
import dev.pampa.mycloudgallery.feature.integrations.provider.DeliveryPreparer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIdTable
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIssuer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentResolution
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentTarget
import dev.pampa.mycloudgallery.feature.integrations.provider.FluidMediaSourceLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.LibraryMediaDocuments
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.NasUnreachableReason
import dev.pampa.mycloudgallery.feature.integrations.provider.NoPreparation
import dev.pampa.mycloudgallery.feature.integrations.provider.PreparedBatch
import dev.pampa.mycloudgallery.feature.integrations.provider.PreparedInfo
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 3 (F12, D-R35-3): test di contratto, sicurezza e scalabilità per `AppFluidMediaSource`:
 * - cancello `EntryGate` (`LOCKED` -> `PendingIntent` immutabile su `PickerActivity.ACTION_UNLOCK`, `STOPPED`, `NOT_READY`, `LOADING`);
 * - album virtuali e utente, paginazione a cursore, `localOnly`, zero nomi/percorsi in navigazione;
 * - ricerca semantica con `interpretation`, ricerca ristretta a un album, filtro finale live `HiddenMask`;
 * - consegna nell'ordine esatto scelto dal chiamante con URI opachi `MediaDocumentsProvider` (mai MediaStore né `MediaId`);
 * - rollback post-emissione (`documents.revoke(minted)` + `preparer.release`) su chiusura blocco al controllo finale,
 *   nascosto prima del commit ed eccezione a metà consegna (inclusa `hiddenNow` dentro `try/finally`);
 * - scalabilità O(pageSize) su librerie grandi (> 500 elementi) senza interrogare l'intero catalogo in `hiddenNow`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class AppFluidMediaSourceTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private val labels = FluidMediaSourceLabels("MyCloud Gallery", "Recenti", "Preferiti", "Video", "Screenshot", "Solo sul NAS")
  private val authority = "dev.pampa.mycloudgallery.integrations.documents"

  private class MutableEntryGate(var decision: EntryDecision = EntryDecision.ALLOWED) : EntryGate {
    var onDecide: (() -> Unit)? = null
    override fun decide(): EntryDecision {
      onDecide?.invoke()
      return decision
    }
  }

  private fun buildSource(
    library: FakeIntegrationLibrary = FakeIntegrationLibrary(SyntheticLibrary(seed = 11, count = 24, mix = NasMix(nasOnlyPercent = 35, bothPercentOfPhone = 25))),
    gate: MutableEntryGate = MutableEntryGate(EntryDecision.ALLOWED),
    hidden: MutableSet<MediaId> = LinkedHashSet(),
    hiddenMaskOverride: HiddenMask? = null,
    preparer: DeliveryPreparer = NoPreparation,
    albums: Albums? = null,
    search: SearchEngine? = null,
    table: DocumentIdTable = DocumentIdTable(random = Random(7)),
    issuerDecorator: ((DocumentIssuer) -> DocumentIssuer)? = null,
  ): Fixture {
    val mask = hiddenMaskOverride ?: HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }
    val documents = LibraryMediaDocuments(library, DocumentLabels("MyCloud Gallery", "Recenti", "Cartelle NAS"), table, preparer = preparer, hiddenMask = mask)
    val effectiveIssuer = issuerDecorator?.invoke(documents) ?: documents
    val thumbs = object : ThumbnailSource {
      override suspend fun load(ref: MediaRef, px: Int, cancel: CancellationSignal): Bitmap =
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    }
    val source = AppFluidMediaSource(
      context = context,
      entryGate = gate,
      library = library,
      documents = effectiveIssuer,
      preparer = preparer,
      hiddenMask = mask,
      thumbnailSource = thumbs,
      labels = labels,
      albumsProvider = { albums },
      searchProvider = { search },
      authority = authority,
    )
    return Fixture(source, library, gate, hidden, documents, table)
  }

  private class Fixture(
    val source: AppFluidMediaSource,
    val library: FakeIntegrationLibrary,
    val gate: MutableEntryGate,
    val hidden: MutableSet<MediaId>,
    val documents: LibraryMediaDocuments,
    val table: DocumentIdTable,
  )

  @Test
  fun bloccoAppEsponeLockedConPendingIntentImmutabileSuPickerUnlockENessunDato() = runBlocking<Unit> {
    val f = buildSource(gate = MutableEntryGate(EntryDecision.NEEDS_UNLOCK))

    val access = f.source.access
    assertThat(access).isInstanceOf(FluidMediaAccess.Locked::class.java)
    val unlock = (access as FluidMediaAccess.Locked).unlock
    assertThat(unlock).isNotNull()
    val savedIntent = shadowOf(unlock).savedIntent
    assertThat(savedIntent.action).isEqualTo(PickerActivity.ACTION_UNLOCK)
    assertThat(savedIntent.component?.className).isEqualTo(PickerActivity::class.java.name)
    assertThat(shadowOf(unlock).flags and android.app.PendingIntent.FLAG_IMMUTABLE).isNotEqualTo(0)

    assertThat(f.source.albums()).isEmpty()
    assertThat(f.source.page(FluidMediaQuery(), null, 50).items).isEmpty()
    val firstId = f.library.visibleIds.first()
    assertThat(f.source.thumbnail(FluidMediaItem(f.source.id, firstId.value, FluidMediaKind.Photo), 256)).isNull()

    val delivery = f.source.deliver(listOf(FluidMediaItem(f.source.id, firstId.value, FluidMediaKind.Photo)), FluidMediaRequest(limit = 5))
    assertThat(delivery).isInstanceOf(FluidMediaDelivery.NeedsUnlock::class.java)
    assertThat(f.table.size).isEqualTo(0)

    f.gate.decision = EntryDecision.STOPPED
    assertThat(f.source.access).isEqualTo(FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_STOPPED))

    f.gate.decision = EntryDecision.NOT_READY
    assertThat(f.source.access).isEqualTo(FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY))
  }

  @Test
  fun localOnlyAlbumUtenteERicercaSemanticaDentroAlbumFiltranoNascostiLive() = runBlocking<Unit> {
    val library = FakeIntegrationLibrary(SyntheticLibrary(seed = 19, count = 20, mix = NasMix(nasOnlyPercent = 40, bothPercentOfPhone = 25)))
    val snapshot = library.items.view.value.snapshot
    val matchedPositions = intArrayOf(3, 1, 5, 7)
    val hiddenTarget = snapshot.idAt(1)
    val albumMemberPositions = intArrayOf(1, 5, 8) // 1 è nascosto, 5 è sia nella ricerca sia nell'album, 8 è solo nell'album
    val userAlbumId = AlbumId("00000000-0000-0000-0000-000000000042")
    val userAlbum = Album.Manual(
      id = userAlbumId,
      title = "Vacanze",
      cover = CoverRef.Chosen(hiddenTarget), // copertina nascosta -> non deve apparire in `albums()`!
      count = albumMemberPositions.size,
      sort = AlbumSort.entries.first(),
      updatedAtNas = 1_000L,
      newestDay = null,
    )
    val fakeAlbums = object : Albums by NoAlbums {
      override val all: StateFlow<AlbumList> = MutableStateFlow(AlbumList(listOf(userAlbum), AlbumListSort.RECENT))
      override fun content(id: AlbumId): Flow<AlbumContent?> = flowOf(
        if (id == userAlbumId) AlbumContent(userAlbum, IndexOrderedTimelineView(snapshot, albumMemberPositions)) else null,
      )
    }
    val fakeSearch = object : SearchEngine {
      override suspend fun search(request: SearchRequest): SearchResults = SearchResults(
        chips = listOf(SearchChip.Word("mare", exact = false), SearchChip.Word("estate", exact = false)),
        confident = IndexOrderedTimelineView(snapshot, matchedPositions),
        likely = IndexOrderedTimelineView(snapshot, IntArray(0)),
        coverage = SearchCoverage.Complete,
        notices = emptyList(),
        order = request.order,
      )
      override suspend fun similar(media: MediaId, order: ResultOrder): SearchResults = error("unused")
      override suspend fun similarToAll(media: List<MediaId>, order: ResultOrder): SearchResults = error("unused")
      override val coverage: StateFlow<SearchCoverage> = MutableStateFlow(SearchCoverage.Complete)
      override val readiness: StateFlow<SearchReadiness> = MutableStateFlow(SearchReadiness.Ready)
    }

    val f = buildSource(library = library, hidden = linkedSetOf(hiddenTarget), albums = fakeAlbums, search = fakeSearch)
    assertThat(f.source.capabilities.search).isTrue()
    assertThat(f.source.capabilities.semanticSearch).isTrue()

    // 1) Ricerca semantica globale: interpretation + filtro live nascosti + thumbnail visibile vs nascosta.
    val page = f.source.page(FluidMediaQuery(text = "mare estate"), cursor = null, limit = 20)
    assertThat(page.interpretation).containsExactly("mare", "estate").inOrder()
    assertThat(page.items.map { it.id }).containsExactly(snapshot.idAt(3).value, snapshot.idAt(5).value, snapshot.idAt(7).value).inOrder()
    assertThat(page.items.map { it.id }).doesNotContain(hiddenTarget.value)
    assertThat(f.source.thumbnail(FluidMediaItem(f.source.id, snapshot.idAt(3).value, FluidMediaKind.Photo), 256)).isNotNull()
    assertThat(f.source.thumbnail(FluidMediaItem(f.source.id, hiddenTarget.value, FluidMediaKind.Photo), 256)).isNull()

    // 2) Album utente: esposto con ruolo User e copertina nascosta rimossa (`cover == null`).
    val listedAlbums = f.source.albums()
    val exposedUserAlbum = listedAlbums.first { it.id == "${AppFluidMediaSource.USER_ALBUM_PREFIX}${userAlbumId.value}" }
    assertThat(exposedUserAlbum.role).isEqualTo(FluidMediaAlbumRole.User)
    assertThat(exposedUserAlbum.title).isEqualTo("Vacanze")
    assertThat(exposedUserAlbum.cover).isNull()

    // 3) Navigazione dell'album utente (esclude il nascosto `1`, lascia `5` e `8`).
    val albumPage = f.source.page(FluidMediaQuery(album = exposedUserAlbum.id), cursor = null, limit = 20)
    assertThat(albumPage.items.map { it.id }).containsExactly(snapshot.idAt(5).value, snapshot.idAt(8).value).inOrder()

    // 4) Ricerca semantica ristretta all'album utente: intersezione = solo `5`!
    val scopedSearch = f.source.page(FluidMediaQuery(album = exposedUserAlbum.id, text = "mare"), cursor = null, limit = 20)
    assertThat(scopedSearch.items.map { it.id }).containsExactly(snapshot.idAt(5).value)
    assertThat(scopedSearch.interpretation).containsExactly("mare", "estate").inOrder()

    // 5) `localOnly = true`: nessuno degli elementi restituiti è solo-NAS (`backupOnly == false` e `ON_PHONE`).
    val localPage = f.source.page(FluidMediaQuery(localOnly = true), cursor = null, limit = 50)
    assertThat(localPage.items).isNotEmpty()
    assertThat(localPage.items.all { !it.backupOnly }).isTrue()
    for (item in localPage.items) {
      val idx = snapshot.indexOf(MediaId(item.id))
      assertThat(snapshot.hasFlag(idx, CellFlags.ON_PHONE)).isTrue()
    }
  }

  @Test
  fun consegnaRispettaOrdineSceltoUsaUriOpachiDocumentsERifiutaNasIrraggiungibile() = runBlocking<Unit> {
    val f = buildSource()
    val snapshot = f.library.items.view.value.snapshot
    val phoneIds = (0 until snapshot.size).filter { snapshot.hasFlag(it, CellFlags.ON_PHONE) }.map { snapshot.idAt(it) }
    val nasOnlyId = (0 until snapshot.size).first { !snapshot.hasFlag(it, CellFlags.ON_PHONE) && snapshot.hasFlag(it, CellFlags.ON_NAS) }.let { snapshot.idAt(it) }
    assertThat(phoneIds.size).isAtLeast(3)

    val chosenOrder = listOf(phoneIds[2], nasOnlyId, phoneIds[0])
    val delivery = f.source.deliver(
      items = chosenOrder.map { FluidMediaItem(f.source.id, it.value, FluidMediaKind.Photo) },
      request = FluidMediaRequest(limit = 10),
    )
    assertThat(delivery).isInstanceOf(FluidMediaDelivery.Ready::class.java)
    val ready = delivery as FluidMediaDelivery.Ready
    assertThat(ready.skipped).isEqualTo(0)
    assertThat(ready.media).hasSize(3)
    val resolvedOrder = ready.media.map { picked ->
      assertThat(picked.uri.authority).isEqualTo(authority)
      assertThat(picked.uri.pathSegments.first()).isEqualTo("document")
      for (id in chosenOrder) assertThat(picked.uri.toString()).doesNotContain(id.value)
      val token = DocumentId(picked.uri.lastPathSegment!!)
      val found = f.table.resolve(token) as DocumentResolution.Found
      (found.target as DocumentTarget.Media).id
    }
    assertThat(resolvedOrder).containsExactlyElementsIn(chosenOrder).inOrder()

    f.documents.revokeMedia(listOf(nasOnlyId))
    val nasToken = DocumentId(ready.media[1].uri.lastPathSegment!!)
    assertThat(f.table.resolve(nasToken)).isEqualTo(DocumentResolution.Unknown)

    val beforeSize = f.table.size
    f.library.reach = NasReach.Unreachable(NasUnreachableReason.OFFLINE)
    val refused = f.source.deliver(
      items = listOf(FluidMediaItem(f.source.id, nasOnlyId.value, FluidMediaKind.Photo)),
      request = FluidMediaRequest(limit = 5),
    )
    assertThat(refused).isInstanceOf(FluidMediaDelivery.Refused::class.java)
    assertThat((refused as FluidMediaDelivery.Refused).reason).isEqualTo(FluidMediaRefusal.Unreachable)
    assertThat(f.table.size).isEqualTo(beforeSize)
  }

  @Test
  fun rimuoviPosizioneFallisceChiusoERollbackPostEmissioneRevocaTokenERilasciaCopie() = runBlocking<Unit> {
    val library = FakeIntegrationLibrary(SyntheticLibrary(seed = 23, count = 10, mix = NasMix(nasOnlyPercent = 30, bothPercentOfPhone = 25)))
    val snapshot = library.items.view.value.snapshot
    val ids = (0 until 2).map { snapshot.idAt(it) }
    val progressSeen = ArrayList<FluidMediaProgress>()

    // 1) Stripper rifiuta la rimozione GPS sul secondo file -> LocationNotRemoved con culprit e zero token.
    val failingPreparer = object : DeliveryPreparer {
      override fun removeLocation(): Boolean = true
      override suspend fun prepare(
        ids: List<MediaId>,
        delivered: Boolean,
        onItem: (Int, Int) -> Unit,
        onBytes: (Long, Long) -> Unit,
      ): PreparedBatch {
        onItem(0, ids.size)
        onBytes(50L, 100L)
        return PreparedBatch.Refused(ShareStop.CANNOT_REMOVE_LOCATION, id = ids.last())
      }
      override fun infoOf(id: MediaId): PreparedInfo? = null
      override fun open(id: MediaId) = null
      override fun release(ids: Collection<MediaId>) = Unit
      override fun releaseAll() = Unit
    }
    val fFail = buildSource(library = library, preparer = failingPreparer)
    val refused = fFail.source.deliver(
      items = ids.map { FluidMediaItem(fFail.source.id, it.value, FluidMediaKind.Photo) },
      request = FluidMediaRequest(limit = 5),
      onProgress = { progressSeen += it },
    )
    assertThat(refused).isInstanceOf(FluidMediaDelivery.Refused::class.java)
    val ref = refused as FluidMediaDelivery.Refused
    assertThat(ref.reason).isEqualTo(FluidMediaRefusal.LocationNotRemoved)
    assertThat(ref.culprit).isEqualTo(ids.last().value)
    assertThat(progressSeen).isNotEmpty()
    assertThat(fFail.table.size).isEqualTo(0)

    // 2) Chiusura del blocco DOPO l'emissione dei token (al controllo finale prima del commit):
    //    verifica che i token siano stati davvero emessi e poi REVOCATI (`table.size == 0`) e le copie rilasciate.
    val releasedAfterMint = ArrayList<MediaId>()
    val issuedBeforeLock = AtomicInteger(0)
    val postMintGate = MutableEntryGate(EntryDecision.ALLOWED)
    val okPreparer = object : DeliveryPreparer {
      override fun removeLocation(): Boolean = true
      override suspend fun prepare(ids: List<MediaId>, delivered: Boolean, onItem: (Int, Int) -> Unit, onBytes: (Long, Long) -> Unit) =
        PreparedBatch.Ready(ids)
      override fun infoOf(id: MediaId): PreparedInfo = PreparedInfo("safe.jpg", "image/jpeg", 1_024L)
      override fun open(id: MediaId) = null
      override fun release(ids: Collection<MediaId>) { releasedAfterMint += ids }
      override fun releaseAll() = Unit
    }
    val fPostMintLock = buildSource(
      library = library,
      gate = postMintGate,
      preparer = okPreparer,
      issuerDecorator = { real ->
        object : DocumentIssuer by real {
          override fun issue(id: MediaId): DocumentId? {
            val tok = real.issue(id)
            if (tok != null && issuedBeforeLock.incrementAndGet() == ids.size) {
              // Tutti i token sono già nella tabella: ora chiudiamo il blocco prima del finalGate!
              postMintGate.decision = EntryDecision.NEEDS_UNLOCK
            }
            return tok
          }
        }
      },
    )
    val lockedAfterMint = fPostMintLock.source.deliver(
      items = ids.map { FluidMediaItem(fPostMintLock.source.id, it.value, FluidMediaKind.Photo) },
      request = FluidMediaRequest(limit = 5),
    )
    assertThat(issuedBeforeLock.get()).isEqualTo(ids.size) // i token erano davvero stati coniati!
    assertThat(lockedAfterMint).isInstanceOf(FluidMediaDelivery.NeedsUnlock::class.java)
    assertThat(fPostMintLock.table.size).isEqualTo(0) // revocati tutti in `finally`!
    assertThat(releasedAfterMint.toSet()).containsExactlyElementsIn(ids)

    // 3) Un elemento viene nascosto subito dopo `prepare` e prima del commit: resta fuori dalla consegna e la sua copia è rilasciata.
    val releasedUnissued = ArrayList<MediaId>()
    val dynamicHidden = LinkedHashSet<MediaId>()
    val hideMidFlightPreparer = object : DeliveryPreparer {
      override fun removeLocation(): Boolean = true
      override suspend fun prepare(ids: List<MediaId>, delivered: Boolean, onItem: (Int, Int) -> Unit, onBytes: (Long, Long) -> Unit): PreparedBatch {
        dynamicHidden += ids.last() // nascosto mentre si preparavano le copie
        return PreparedBatch.Ready(ids)
      }
      override fun infoOf(id: MediaId): PreparedInfo = PreparedInfo("safe.jpg", "image/jpeg", 1_024L)
      override fun open(id: MediaId) = null
      override fun release(ids: Collection<MediaId>) { releasedUnissued += ids }
      override fun releaseAll() = Unit
    }
    val fHideMid = buildSource(library = library, hidden = dynamicHidden, preparer = hideMidFlightPreparer)
    val partial = fHideMid.source.deliver(
      items = ids.map { FluidMediaItem(fHideMid.source.id, it.value, FluidMediaKind.Photo) },
      request = FluidMediaRequest(limit = 5),
    ) as FluidMediaDelivery.Ready
    assertThat(partial.media).hasSize(1)
    assertThat(partial.skipped).isEqualTo(1)
    assertThat(fHideMid.table.size).isEqualTo(1)
    assertThat(releasedUnissued).containsExactly(ids.last())

    // 4) Eccezione dopo il primo token coniato -> rollback atomico (token revocato + copie rilasciate).
    val releasedOnCrash = ArrayList<MediaId>()
    val crashPreparer = object : DeliveryPreparer {
      override fun removeLocation(): Boolean = true
      override suspend fun prepare(ids: List<MediaId>, delivered: Boolean, onItem: (Int, Int) -> Unit, onBytes: (Long, Long) -> Unit) =
        PreparedBatch.Ready(ids)
      override fun infoOf(id: MediaId): PreparedInfo = PreparedInfo("safe.jpg", "image/jpeg", 1_024L)
      override fun open(id: MediaId) = null
      override fun release(ids: Collection<MediaId>) { releasedOnCrash += ids }
      override fun releaseAll() = Unit
    }
    val mintedCount = AtomicInteger(0)
    val fCrash = buildSource(
      library = library,
      preparer = crashPreparer,
      issuerDecorator = { real ->
        object : DocumentIssuer by real {
          override fun issue(id: MediaId): DocumentId? {
            if (mintedCount.incrementAndGet() == 2) throw IllegalStateException("guasto simulato")
            return real.issue(id)
          }
        }
      },
    )
    var caught: Throwable? = null
    try {
      fCrash.source.deliver(
        items = ids.map { FluidMediaItem(fCrash.source.id, it.value, FluidMediaKind.Photo) },
        request = FluidMediaRequest(limit = 5),
      )
    } catch (t: IllegalStateException) {
      caught = t
    }
    assertThat(caught).isNotNull()
    assertThat(fCrash.table.size).isEqualTo(0)
    assertThat(releasedOnCrash.toSet()).containsExactlyElementsIn(ids)
  }

  @Test
  fun libreriaGrandeUsaFiltroNascostiLimitatoAllaPaginaSenzaScansionareTuttoIlCatalogo() = runBlocking<Unit> {
    val big = FakeIntegrationLibrary(SyntheticLibrary(seed = 37, count = 650, mix = NasMix(nasOnlyPercent = 30, bothPercentOfPhone = 25)))
    val snapshot = big.items.view.value.snapshot
    val hiddenCover = snapshot.idAt(0)
    val hiddenInPage = snapshot.idAt(2)
    val queriedTotal = AtomicInteger(0)
    val countingMask = HiddenMask { ids ->
      queriedTotal.addAndGet(ids.size)
      ids.filterTo(HashSet()) { it == hiddenCover || it == hiddenInPage }
    }
    val f = buildSource(library = big, hiddenMaskOverride = countingMask)

    // 1) `albums()` su 650 elementi interroga solo i piccoli lotti di copertine (molto meno di 650!) e nasconde `hiddenCover`.
    val albums = f.source.albums()
    assertThat(queriedTotal.get()).isLessThan(120)
    val allAlbum = albums.first { it.id == AppFluidMediaSource.ALBUM_ALL }
    assertThat(allAlbum.cover?.id).isNotEqualTo(hiddenCover.value)
    assertThat(allAlbum.cover?.id).isEqualTo(snapshot.idAt(1).value)

    // 2) `page(limit = 30)` interroga solo la fetta della pagina (molto meno di 650!) e salta entrambi i nascosti.
    queriedTotal.set(0)
    val p1 = f.source.page(FluidMediaQuery(), cursor = null, limit = 30)
    assertThat(queriedTotal.get()).isLessThan(120)
    assertThat(p1.items).hasSize(30)
    assertThat(p1.next).isNotNull()
    assertThat(p1.items.map { it.id }).doesNotContain(hiddenCover.value)
    assertThat(p1.items.map { it.id }).doesNotContain(hiddenInPage.value)
    assertThat(p1.items.first().id).isEqualTo(snapshot.idAt(1).value)
    assertThat(p1.items[1].id).isEqualTo(snapshot.idAt(3).value)

    // 3) Seconda pagina tramite cursore: zero duplicati e ancora O(pageSize).
    queriedTotal.set(0)
    val p2 = f.source.page(FluidMediaQuery(), cursor = p1.next, limit = 30)
    assertThat(queriedTotal.get()).isLessThan(120)
    assertThat(p2.items).hasSize(30)
    assertThat(p2.items.map { it.id }.intersect(p1.items.map { it.id }.toSet())).isEmpty()
  }
}
