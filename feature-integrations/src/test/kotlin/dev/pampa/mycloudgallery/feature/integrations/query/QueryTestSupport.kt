package dev.pampa.mycloudgallery.feature.integrations.query

import android.net.Uri
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.testing.FakePlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.testing.FakeThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.testing.SyntheticPixels
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.ThumbHash
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentReader
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.MediaFileInfo
import dev.pampa.mycloudgallery.feature.integrations.provider.NasFolder
import dev.pampa.mycloudgallery.feature.integrations.provider.NasFolderKey
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeDocumentReader
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Cantiere 7: il supporto dei test del nucleo condiviso, del provider e degli appunti. Una Libreria "tutta in un mese" (per provare le cartelle che superano
// le 500 voci e si dividono in parti), una ricerca e degli album finti. I nomi dei file iniziano con `IMG_` (nessun nascosto qui: i nascosti li dice il
// filtro finale del test).

/** Una Libreria di [count] elementi scattati tutti nello stesso mese (marzo 2024); i dispari solo sul NAS, uno su dieci video, uno su sette preferito. */
class OneMonthLibrary(val count: Int) : IntegrationLibrary {

  val snapshot: OneMonthSnapshot = OneMonthSnapshot(count)

  val ids: List<MediaId> = (0 until count).map { snapshot.idAt(it) }

  private val viewFlow = MutableStateFlow<TimelineView>(InMemoryTimelineView(snapshot, LibraryFilter.ALL))

  /** Quante letture dei byte del NAS (gli appunti e il salvataggio). */
  val nasOpens = AtomicInteger()

  @Volatile var reach: NasReach = NasReach.Reachable

  override val items: ViewerItems = object : ViewerItems {
    override val view: StateFlow<TimelineView> = viewFlow

    override fun ref(id: MediaId): MediaRef = refOrNull(id) ?: throw NoSuchElementException("Nessun riferimento.")

    override fun refOrNull(id: MediaId): MediaRef? {
      val i = snapshot.indexOf(id)
      if (i < 0 || viewFlow.value.viewIndexOf(id) < 0) return null
      return if (snapshot.nasOnly(i)) MediaRef.Nas(i + 1L, 7_000L + i, "image/jpeg") else MediaRef.Phone("external_primary", 100_000L + i, "image/jpeg")
    }
  }

  override val thumbnails: ThumbnailLoader = FakeThumbnailLoader { ref, px ->
    val seed = when (ref) {
      is MediaRef.Phone -> ref.mediaStoreId
      is MediaRef.Nas -> ref.contentKey
      is MediaRef.Synthetic -> ref.seed
    }
    SyntheticPixels.bitmap(seed, minOf(px, SyntheticPixels.MAX_SIDE), minOf(px, SyntheticPixels.MAX_SIDE))
  }

  override val placeholders: PlaceholderCache = FakePlaceholderCache()

  /** La vista senza [hidden] (come il catalogo dopo un "Nascondi", con la sua calma). */
  fun hideFromView(hidden: Set<MediaId>) {
    val allowed = (0 until count).filter { snapshot.idAt(it) !in hidden }.toIntArray()
    viewFlow.value = object : TimelineView {
      override val snapshot: TimelineSnapshot get() = this@OneMonthLibrary.snapshot
      override val filter: LibraryFilter get() = LibraryFilter.ALL
      override val size: Int get() = allowed.size

      override fun snapshotIndex(viewIndex: Int): Int = allowed[viewIndex]

      override fun viewIndexOf(id: MediaId): Int {
        val i = this@OneMonthLibrary.snapshot.indexOf(id)
        return if (i < 0) -1 else allowed.binarySearch(i).let { if (it >= 0) it else -1 }
      }
    }
  }

  override fun phoneUri(ref: MediaRef.Phone): Uri = Uri.parse("content://media/${ref.volume}/${ref.mediaStoreId}")

  override suspend fun fileInfos(ids: List<MediaId>): Map<MediaId, MediaFileInfo> = ids.mapNotNull { id ->
    val i = snapshot.indexOf(id)
    if (i < 0) null else id to MediaFileInfo("IMG_%05d.%s".format(i, if (snapshot.kindAt(i) == MediaKind.VIDEO) "mp4" else "jpg"), if (snapshot.kindAt(i) == MediaKind.VIDEO) "video/mp4" else "image/jpeg", 20_000L + i, 1_700_000_000_000L + i)
  }.toMap()

  override suspend fun openPhone(ref: MediaRef.Phone): DocumentReader = FakeDocumentReader(size = 20_000L + ref.mediaStoreId % 1000, seed = ref.mediaStoreId)

  override suspend fun openNas(ref: MediaRef.Nas): DocumentReader {
    nasOpens.incrementAndGet()
    return FakeDocumentReader(size = 20_000L + ref.locationId, seed = ref.locationId)
  }

  override suspend fun nasReach(): NasReach = reach

  override suspend fun nasFolders(parent: NasFolderKey?): List<NasFolder> = emptyList()

  override suspend fun mediaIn(folder: NasFolderKey, limit: Int): List<MediaId> = emptyList()
}

/** L'indice di [OneMonthLibrary]: 0 e' il piu' recente, tutti a marzo 2024 (un giorno per 40 elementi). */
class OneMonthSnapshot(override val size: Int) : TimelineSnapshot {
  private val ids = Array(size) { MediaId(String.format("00000000-0000-4000-8000-%012d", it + 1)) }
  private val index = HashMap<MediaId, Int>(size * 2).also { map -> ids.forEachIndexed { i, id -> map[id] = i } }

  override val seq: Long = 1L

  fun nasOnly(i: Int): Boolean = i % 2 == 1

  override fun idAt(i: Int): MediaId = ids[i]

  override fun sortTimeAt(i: Int): Long = 1_711_000_000_000L - i * 60_000L

  override fun localDayAt(i: Int): Int = 20240300 + (31 - (i / 40).coerceAtMost(30))

  override fun kindAt(i: Int): MediaKind = if (i % 10 == 3) MediaKind.VIDEO else MediaKind.PHOTO

  override fun sourceAt(i: Int): MediaSource = if (i % 50 == 7) MediaSource.SCREENSHOT else MediaSource.CAMERA

  override fun flagsAt(i: Int): Int {
    var f = if (nasOnly(i)) CellFlags.ON_NAS else CellFlags.ON_PHONE or CellFlags.ON_NAS
    if (i % 7 == 0) f = f or CellFlags.FAVORITE
    return f
  }

  override fun aspectMilliAt(i: Int): Int = 1_333

  override fun durationMsAt(i: Int): Long = if (kindAt(i) == MediaKind.VIDEO) 12_000L else 0L

  override fun placeAt(i: Int): Int = 0

  override fun thumbHashAt(i: Int): ThumbHash? = null

  override fun groupSizeAt(i: Int): Int = 1

  override fun indexOf(id: MediaId): Int = index[id] ?: -1

  override fun nasRefAt(i: Int): MediaRef.Nas? = if (nasOnly(i)) MediaRef.Nas(i + 1L, 7_000L + i, "image/jpeg") else null
}

/** Una ricerca finta: restituisce [ids] e [chips] per ogni testo (o lancia, con [fails]). */
class FakeIntegrationSearch(
  var ids: List<MediaId> = emptyList(),
  var chips: List<IntegrationChip> = emptyList(),
  override val available: Boolean = true,
) : IntegrationSearch {
  @Volatile var fails: Boolean = false
  val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

  override suspend fun search(text: String): IntegrationSearchResult {
    asked += text
    if (fails) throw IllegalStateException("motore guasto")
    return IntegrationSearchResult(ids, chips)
  }
}

/** Album finti: [list] e i loro membri (che possono "sbagliare": nascosti, id fuori dalla vista). */
class FakeIntegrationAlbums(
  var list: List<IntegrationAlbum> = emptyList(),
  val members: MutableMap<IntegrationAlbumKey, List<MediaId>> = HashMap(),
) : IntegrationAlbums {
  @Volatile var fails: Boolean = false

  override suspend fun albums(): List<IntegrationAlbum> {
    if (fails) throw IllegalStateException("album guasti")
    return list
  }

  override suspend fun members(key: IntegrationAlbumKey): List<MediaId>? {
    if (fails) throw IllegalStateException("album guasti")
    return members[key]
  }
}
