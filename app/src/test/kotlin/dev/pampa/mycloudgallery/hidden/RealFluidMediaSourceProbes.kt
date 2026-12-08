package dev.pampa.mycloudgallery.hidden

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.media.FluidMediaDelivery
import dev.antigravity.fluidengine.media.FluidMediaItem
import dev.antigravity.fluidengine.media.FluidMediaKind
import dev.antigravity.fluidengine.media.FluidMediaQuery
import dev.antigravity.fluidengine.media.FluidMediaRequest
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.visibility.CatalogHiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIdTable
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentResolution
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentTarget
import dev.pampa.mycloudgallery.feature.integrations.provider.FluidMediaSourceLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.LibraryMediaDocuments
import dev.pampa.mycloudgallery.feature.integrations.provider.MediaFileInfo
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.NoIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.NoPreparation
import dev.pampa.mycloudgallery.integrations.AppFluidMediaSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fase 3 (F12, D-R35-3, D22): la SONDA di `AppFluidMediaSource` sul mondo casuale (con nascosti, gruppi di copie
 * simili con un nascosto dentro e nascosti dell'ultimo momento `lateHidden`). La libreria finta e la sorgente miniature
 * sono generose apposta (restituiscono riferimenti e bitmap per TUTTI i media del mondo, nascosti compresi): sono la
 * vista della Libreria e il filtro finale live (`CatalogHiddenMask`) dentro `AppFluidMediaSource` a dover fermare
 * ogni nascosto in `albums()`, `page()`, `thumbnail()` e `deliver()`.
 */
private class WorldMediaSourceLibrary(private val world: BuiltWorld) : IntegrationLibrary by NoIntegrationLibrary {
  private val view = MutableStateFlow<TimelineView>(FilteredTimelineView(world.snapshot, LibraryFilter.ALL))

  override val items: ViewerItems = object : ViewerItems {
    override val view: StateFlow<TimelineView> = this@WorldMediaSourceLibrary.view
    override fun ref(id: MediaId): MediaRef = refOrNull(id) ?: throw NoSuchElementException("Nessun riferimento.")
    override fun refOrNull(id: MediaId): MediaRef? =
      world.ids.indexOf(id).takeIf { it >= 0 }?.let { MediaRef.Phone("external_primary", 2_000L + it, "image/jpeg") }
  }

  override val thumbnails: ThumbnailLoader get() = NoIntegrationLibrary.thumbnails
  override val placeholders: PlaceholderCache get() = NoIntegrationLibrary.placeholders
  override fun phoneUri(ref: MediaRef.Phone): Uri = Uri.parse("content://media/${ref.volume}/${ref.mediaStoreId}")
  override suspend fun fileInfos(ids: List<MediaId>): Map<MediaId, MediaFileInfo> =
    ids.associateWith { MediaFileInfo("IMG_${it.value.takeLast(6)}.jpg", "image/jpeg", 40_000L, null) }
  override suspend fun nasReach(): NasReach = NasReach.Reachable
}

internal object RealFluidMediaSourceProbes {

  val source = SurfaceProbe { w ->
    val context: Context = ApplicationProvider.getApplicationContext()
    val library = WorldMediaSourceLibrary(w)
    val table = DocumentIdTable()
    val mask = CatalogHiddenMask(w.db)
    val documents = LibraryMediaDocuments(library, DocumentLabels("MyCloud Gallery", "Recenti", "Cartelle NAS"), table, hiddenMask = mask)
    val generousThumbs = object : ThumbnailSource {
      override suspend fun load(ref: MediaRef, px: Int, cancel: CancellationSignal): Bitmap =
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    }
    val gate = object : EntryGate {
      override fun decide(): EntryDecision = EntryDecision.ALLOWED
    }
    val mediaSource = AppFluidMediaSource(
      context = context,
      entryGate = gate,
      library = library,
      documents = documents,
      preparer = NoPreparation,
      hiddenMask = mask,
      thumbnailSource = generousThumbs,
      labels = FluidMediaSourceLabels("MyCloud Gallery", "Recenti", "Preferiti", "Video", "Screenshot", "Solo sul NAS"),
      authority = AUTHORITY,
    )

    val cells = w.liveLibraryCells
    val shown = LinkedHashSet<MediaId>()
    val problems = ArrayList<String>()

    fun mediaOf(uri: Uri): MediaId? {
      if (uri.scheme != "content" || uri.authority != AUTHORITY) problems += "un URI consegnato da FluidMediaSource non e' del provider dei documenti"
      val resolved = table.resolve(DocumentId(uri.lastPathSegment ?: return null)) as? DocumentResolution.Found ?: return null
      return (resolved.target as? DocumentTarget.Media)?.id
    }

    // 1. Album: copertine e conteggio di "Recenti" senza nascosti (nemmeno gli ultimi nascosti).
    val albums = mediaSource.albums()
    val allAlbum = albums.firstOrNull { it.id == AppFluidMediaSource.ALBUM_ALL }
    if (allAlbum == null) {
      problems += "manca l'album virtuale Recenti"
    } else if (allAlbum.count != cells.size) {
      problems += "Recenti conta ${allAlbum.count}, attesi ${cells.size}"
    }
    for (album in albums) {
      album.cover?.let { shown += MediaId(it.id) }
    }

    // 2. Pagine paginate su Recenti + tutti gli album virtuali.
    var cursor: String? = null
    val paged = ArrayList<MediaId>()
    do {
      val page = mediaSource.page(FluidMediaQuery(album = AppFluidMediaSource.ALBUM_ALL), cursor, limit = 5)
      if (page.total != cells.size) problems += "page.total=${page.total}, attesi ${cells.size}"
      for (item in page.items) {
        if (item.name != null || item.description != null) problems += "un elemento in navigazione espone nome o descrizione"
        paged += MediaId(item.id)
      }
      cursor = page.next
    } while (cursor != null)
    if (paged.toSet() != cells || paged.size != cells.size) problems += "la paginazione non coincide con le celle visibili live"
    shown += paged

    for (albumId in listOf(
      AppFluidMediaSource.ALBUM_FAVORITES,
      AppFluidMediaSource.ALBUM_VIDEOS,
      AppFluidMediaSource.ALBUM_SCREENSHOTS,
      AppFluidMediaSource.ALBUM_BACKUP_ONLY,
    )) {
      val p = mediaSource.page(FluidMediaQuery(album = albumId), null, limit = 300)
      shown += p.items.map { MediaId(it.id) }
    }

    // 3. Miniature: non null SE E SOLO SE l'elemento e' una cella visibile live.
    for (id in w.ids) {
      val bmp = mediaSource.thumbnail(FluidMediaItem(mediaSource.id, id.value, FluidMediaKind.Photo), 128)
      val got = bmp != null
      if (got) shown += id
      if (got != (id in cells)) {
        problems += if (got) "thumbnail() restituisce una miniatura per un media nascosto o non visibile" else "thumbnail() manca per una cella visibile"
      }
    }

    // 4. Consegna: ogni media da solo + lotto misto in ordine inverso.
    val visibleList = cells.toList()
    val hiddenList = w.ids.filter { it !in cells }
    if (visibleList.isNotEmpty()) {
      val reversedVisible = visibleList.take(5).reversed()
      val mixed = (reversedVisible + hiddenList.take(3)).map { FluidMediaItem(mediaSource.id, it.value, FluidMediaKind.Photo) }
      val delivery = mediaSource.deliver(mixed, FluidMediaRequest(limit = 20))
      if (delivery !is FluidMediaDelivery.Ready) {
        problems += "la consegna di un lotto con celle visibili non e' riuscita"
      } else {
        val back = delivery.media.map { mediaOf(it.uri) }
        if (back != reversedVisible) problems += "la consegna non rispetta l'ordine scelto dal chiamante o lascia passare nascosti"
        if (delivery.skipped != hiddenList.take(3).size) problems += "skipped=${delivery.skipped}, attesi ${hiddenList.take(3).size}"
        shown += back.filterNotNull()
      }
    }
    for (hiddenId in hiddenList) {
      val delivery = mediaSource.deliver(listOf(FluidMediaItem(mediaSource.id, hiddenId.value, FluidMediaKind.Photo)), FluidMediaRequest(limit = 1))
      if (delivery is FluidMediaDelivery.Ready) {
        problems += "deliver() ha consegnato un media nascosto o fuori vista"
        shown += delivery.media.mapNotNull { mediaOf(it.uri) }
      }
    }

    documents.revokeAll()
    Probed(shown = shown, expected = cells, problems = problems.distinct())
  }

  private const val AUTHORITY = "dev.pampa.mycloudgallery.test.integrations.documents"
}
