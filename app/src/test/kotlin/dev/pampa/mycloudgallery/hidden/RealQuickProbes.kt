package dev.pampa.mycloudgallery.hidden

import android.net.Uri
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.visibility.CatalogHiddenMask
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaWriter
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentReader
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.MediaFileInfo
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.NoIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.quick.ClipboardOutcome
import dev.pampa.mycloudgallery.feature.integrations.quick.ClipboardPreparer
import dev.pampa.mycloudgallery.feature.integrations.quick.ClipboardSink
import dev.pampa.mycloudgallery.feature.integrations.quick.LocalAvailabilitySaver
import dev.pampa.mycloudgallery.feature.integrations.quick.LocalCopyLinker
import dev.pampa.mycloudgallery.feature.integrations.quick.MediaClipboard
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.SharedFile
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Review della Wave 2 (M4): le SONDE delle due uscite nuove del Cantiere 7 verso le altre app, sul mondo casuale dei Nascosti (nascosti, gruppi di copie
 * con un nascosto dentro, nascosti dell'ultimo momento). Le porte attorno sono **generose** apposta: la Libreria da' un riferimento per ogni media del
 * mondo (nascosti compresi), la preparazione della copia e la lettura dal NAS riescono sempre. A fermare i nascosti devono essere la vista e il filtro
 * finale live (`CatalogHiddenMask`) dentro `IntegrationQuery`, come in produzione.
 *  - **Appunti** (`MediaClipboard`): cosa finisce negli appunti di sistema, che qualunque app legge.
 *  - **"Rendi disponibile sul telefono"** (`LocalAvailabilitySaver`): cosa finisce nella galleria pubblica del telefono (`Pictures/MyCloud Gallery`).
 */
private class WorldQuickLibrary(private val world: BuiltWorld, private val nas: Boolean) : IntegrationLibrary by NoIntegrationLibrary {
  private val view = MutableStateFlow<TimelineView>(FilteredTimelineView(world.snapshot, LibraryFilter.ALL))

  override val items: ViewerItems = object : ViewerItems {
    override val view: StateFlow<TimelineView> = this@WorldQuickLibrary.view
    override fun ref(id: MediaId): MediaRef = refOrNull(id) ?: throw NoSuchElementException("Nessun riferimento.")
    override fun refOrNull(id: MediaId): MediaRef? = world.ids.indexOf(id).takeIf { it >= 0 }?.let {
      if (nas) MediaRef.Nas(locationId = 1L + it, contentKey = 9_000L + it, mime = "image/jpeg") else MediaRef.Phone("external_primary", 2_000L + it, "image/jpeg")
    }
  }

  override val thumbnails: ThumbnailLoader get() = NoIntegrationLibrary.thumbnails
  override val placeholders: PlaceholderCache get() = NoIntegrationLibrary.placeholders
  override fun phoneUri(ref: MediaRef.Phone): Uri = Uri.parse("content://media/${ref.volume}/${ref.mediaStoreId}")
  override suspend fun fileInfos(ids: List<MediaId>): Map<MediaId, MediaFileInfo> =
    ids.associateWith { MediaFileInfo("IMG_${it.value.takeLast(6)}.jpg", "image/jpeg", BYTES.size.toLong(), null) }
  override suspend fun nasReach(): NasReach = NasReach.Reachable

  override suspend fun openNas(ref: MediaRef.Nas): DocumentReader = object : DocumentReader {
    override val size: Long = BYTES.size.toLong()
    override suspend fun read(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
      if (offset >= BYTES.size) return 0
      val n = minOf(len, BYTES.size - offset.toInt())
      System.arraycopy(BYTES, offset.toInt(), buf, off, n)
      return n
    }
    override fun close() = Unit
  }

  companion object {
    private val BYTES = ByteArray(64) { it.toByte() }
  }
}

internal object RealQuickProbes {

  /** Gli appunti: si prova a copiare **ogni** media del mondo; negli appunti finiscono solo le foto che si possono mostrare adesso. */
  val clipboard = SurfaceProbe { w ->
    val library = WorldQuickLibrary(w, nas = false)
    val query = IntegrationQuery(library, CatalogHiddenMask(w.db))
    val dir = Files.createTempDirectory("appunti-sonda").toFile()
    val scope = CoroutineScope(SupervisorJob())
    val put = Collections.synchronizedList(ArrayList<Uri>())
    val problems = ArrayList<String>()
    try {
      val preparer = ClipboardPreparer { id, _, _ ->
        val file = File(dir, "copia-${id.value.takeLast(8)}.jpg").apply { writeBytes(ByteArray(8)) }
        val uri = Uri.parse("content://test.share/${file.name}")
        SharePreparation.Ready(listOf(SharedFile(uri, "image/jpeg", file.length(), file)), ShareLease(listOf(uri), listOf(file), { }, null), stripped = 1)
      }
      val sink = object : ClipboardSink {
        override fun put(uri: Uri, mime: String, label: String) {
          put += uri
        }

        override fun clearIf(uri: Uri) = Unit
      }
      val clipboard = MediaClipboard({ EntryDecision.ALLOWED }, query, library, preparer, { true }, sink, "Foto da MyCloud Gallery", scope)
      val shown = LinkedHashSet<MediaId>()
      val kinds = kindsOf(w)
      val photos = w.liveLibraryCells.filterTo(HashSet()) { id -> kinds[id] != MediaKind.VIDEO }
      for (id in w.ids) {
        val before = put.size
        val outcome = clipboard.copy(id)
        if (outcome is ClipboardOutcome.Copied) shown += id
        if ((outcome is ClipboardOutcome.Copied) != (put.size > before)) problems += "esito e appunti non coincidono"
      }
      clipboard.release()
      Probed(shown = shown, expected = photos, problems = problems.distinct())
    } finally {
      scope.cancel()
      dir.deleteRecursively()
    }
  }

  /** "Rendi disponibile sul telefono": si chiede di salvare **ogni** media del mondo; nella galleria del telefono arrivano solo quelli che si mostrano. */
  val localAvailability = SurfaceProbe { w ->
    val library = WorldQuickLibrary(w, nas = true)
    val query = IntegrationQuery(library, CatalogHiddenMask(w.db))
    val linked = Collections.synchronizedSet(LinkedHashSet<MediaId>())
    val writer = FakePhoneMediaWriter()
    val saver = LocalAvailabilitySaver(
      gate = { EntryDecision.ALLOWED },
      query = query,
      library = library,
      writer = writer,
      linker = LocalCopyLinker { id, _ -> { _, commit -> linked += id; commit() } },
    )
    val problems = ArrayList<String>()
    for (chunk in w.ids.chunked(LocalAvailabilitySaver.MAX_ITEMS)) saver.save(chunk)
    if (writer.visible.size != linked.size) problems += "file pubblicati ${writer.visible.size}, collegati ${linked.size}"
    if (writer.pendingLeft != 0) problems += "righe in attesa rimaste: ${writer.pendingLeft}"
    // Le celle gia' sul telefono (`ON_PHONE`) non si salvano di nuovo: il resto delle celle visibili si'.
    Probed(shown = linked.toSet(), within = w.liveLibraryCells, problems = problems).let { probed ->
      if (probed.shown.isEmpty() && w.liveLibraryCells.isNotEmpty()) Probed(probed.shown, within = w.liveLibraryCells, problems = problems + "nessun media salvato: la sonda gira a vuoto") else probed
    }
  }

  /** Il tipo di ogni media dell'istantanea (quello che guarda anche `MediaClipboard`). */
  private fun kindsOf(w: BuiltWorld): Map<MediaId, MediaKind> = (0 until w.snapshot.size).associate { w.snapshot.idAt(it) to w.snapshot.kindAt(it) }
}
