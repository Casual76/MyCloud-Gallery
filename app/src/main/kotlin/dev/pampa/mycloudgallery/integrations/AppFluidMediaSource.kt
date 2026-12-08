package dev.pampa.mycloudgallery.integrations

import android.content.Context
import android.graphics.Bitmap
import android.os.CancellationSignal
import android.provider.DocumentsContract
import dev.antigravity.fluidengine.media.FluidMediaAccess
import dev.antigravity.fluidengine.media.FluidMediaAlbum
import dev.antigravity.fluidengine.media.FluidMediaAlbumRole
import dev.antigravity.fluidengine.media.FluidMediaDelivery
import dev.antigravity.fluidengine.media.FluidMediaItem
import dev.antigravity.fluidengine.media.FluidMediaKind
import dev.antigravity.fluidengine.media.FluidMediaPage
import dev.antigravity.fluidengine.media.FluidMediaProgress
import dev.antigravity.fluidengine.media.FluidMediaQuery
import dev.antigravity.fluidengine.media.FluidMediaRefusal
import dev.antigravity.fluidengine.media.FluidMediaRequest
import dev.antigravity.fluidengine.media.FluidMediaSource
import dev.antigravity.fluidengine.media.FluidMediaSourceCapabilities
import dev.antigravity.fluidengine.media.FluidMediaSourceContract
import dev.antigravity.fluidengine.media.FluidPickedMedia
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidFileInfo
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import dev.pampa.mycloudgallery.feature.integrations.provider.DeliveryPreparer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentIssuer
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentsAuthority
import dev.pampa.mycloudgallery.feature.integrations.provider.FluidMediaSourceLabels
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounter
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.LibraryMediaDocuments
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.PreparedBatch
import dev.pampa.mycloudgallery.feature.integrations.provider.unlockPendingIntent
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLimits
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * La sorgente media dell'app dietro `GalleryMediaSourceProvider` (Fase 3, F12, decisione D-R35-3).
 *
 * Garanzie di sicurezza e privacy:
 * - **Cancello d'ingresso live (`EntryGate`)**: ogni lettura (`albums`, `page`, `thumbnail`, `deliver`) controlla il
 *   blocco adesso; con l'app bloccata espone solo `FluidMediaAccess.Locked(unlockPendingIntent)` verso
 *   `PickerActivity.ACTION_UNLOCK` (`PendingIntent` immutabile ed esplicito).
 * - **Zero Nascosti (D22, E-H1)**: ogni operazione parte dalla vista della Libreria e applica il filtro finale live
 *   `HiddenMask.hiddenAmong` (fallisce chiuso su errore: mai un nascosto né un membro di un gruppo nascosto, nemmeno
 *   uno nascosto un attimo fa prima che l'istantanea si aggiorni).
 * - **Zero nomi o percorsi in navigazione**: `FluidMediaItem.id` è l'UUID opaco `MediaId.value`, `name = null` e
 *   `description = null` nelle pagine e negli album.
 * - **Consegna tramite URI opachi con TTL di `MediaDocumentsProvider`**: ogni elemento consegnato (telefono e solo-NAS)
 *   ottiene un token opaco `DocumentIssuer.issue(id)`, così `FluidMediaSourceProvider` concede `FLAG_GRANT_READ_URI_PERMISSION`
 *   sul nostro provider, `MediaDocumentsProvider.openDocument` applica `HiddenMask` live / revoca su «Nascondi» e
 *   «Rimuovi la posizione» (`DeliveryPreparer`), e la lista rispetta **l'ordine esatto scelto dal chiamante**.
 */
class AppFluidMediaSource(
  private val context: Context,
  private val entryGate: EntryGate,
  private val library: IntegrationLibrary,
  private val documents: DocumentIssuer,
  private val preparer: DeliveryPreparer,
  private val hiddenMask: HiddenMask,
  private val thumbnailSource: ThumbnailSource,
  private val labels: FluidMediaSourceLabels = FluidMediaSourceLabels.from(context),
  private val albumsProvider: () -> Albums? = { null },
  private val searchProvider: () -> SearchEngine? = { null },
  private val authority: String = DocumentsAuthority.of(context),
  private val nasProbeDeadlineMs: Long = DocumentPolicy.NAS_PROBE_DEADLINE_MS,
) : FluidMediaSource {

  override val id: String = context.packageName

  override val label: String = labels.appName

  override val capabilities: FluidMediaSourceCapabilities
    get() {
      val searchEngine = searchProvider()
      val semantic = searchEngine?.readiness?.value is SearchReadiness.Ready
      val max = maxDeliveryCap()
      return FluidMediaSourceCapabilities(
        search = searchEngine != null,
        semanticSearch = semantic,
        albums = true,
        backupOnly = true,
        maxDelivery = max,
      )
    }

  override val access: FluidMediaAccess
    get() = mapAccess(entryGate.decide())

  override suspend fun refresh() {
    if (entryGate.decide() == EntryDecision.LOADING) {
      entryGate.decideAfterLoading(DocumentPolicy.LOAD_WAIT_MS)
    }
  }

  override suspend fun albums(): List<FluidMediaAlbum> {
    if (decideAfterLoading() != EntryDecision.ALLOWED) return emptyList()
    val view = library.items.view.value
    val snapshot = view.snapshot
    val out = ArrayList<FluidMediaAlbum>()

    if (view.size <= SMALL_EXACT_TOTAL_THRESHOLD) {
      val visiblePositions = visibleSnapshotIndices(view)
      val visibleById = HashMap<MediaId, Int>(visiblePositions.size)
      for (idx in visiblePositions) visibleById[snapshot.idAt(idx)] = idx

      fun addVirtual(albumId: String, title: String, role: FluidMediaAlbumRole, alwaysInclude: Boolean = false, match: (Int) -> Boolean) {
        var count = 0
        var firstIdx = -1
        for (idx in visiblePositions) {
          if (match(idx)) {
            if (firstIdx < 0) firstIdx = idx
            count++
          }
        }
        if (count > 0 || alwaysInclude) {
          out += FluidMediaAlbum(
            source = id,
            id = albumId,
            title = title,
            count = count,
            cover = if (firstIdx >= 0) itemAt(snapshot, firstIdx) else null,
            role = role,
          )
        }
      }

      addVirtual(ALBUM_ALL, labels.recent, FluidMediaAlbumRole.All, alwaysInclude = true) { true }
      addVirtual(ALBUM_FAVORITES, labels.favorites, FluidMediaAlbumRole.Favorites) { idx -> snapshot.hasFlag(idx, CellFlags.FAVORITE) }
      addVirtual(ALBUM_VIDEOS, labels.videos, FluidMediaAlbumRole.Videos) { idx -> snapshot.kindAt(idx) == MediaKind.VIDEO }
      addVirtual(ALBUM_SCREENSHOTS, labels.screenshots, FluidMediaAlbumRole.Screenshots) { idx -> snapshot.sourceAt(idx) == MediaSource.SCREENSHOT }
      addVirtual(ALBUM_BACKUP_ONLY, labels.backupOnly, FluidMediaAlbumRole.BackupOnly) { idx -> isNasOnly(snapshot, idx) }

      val liveAlbums = albumsProvider()?.all?.value?.albums.orEmpty()
      for (album in liveAlbums) {
        if (album.count <= 0) continue
        val coverId = album.cover.media
        val coverIdx = if (coverId != null) visibleById[coverId] else null
        out += FluidMediaAlbum(
          source = id,
          id = "$USER_ALBUM_PREFIX${album.id.value}",
          title = album.title,
          count = album.count,
          cover = if (coverIdx != null) itemAt(snapshot, coverIdx) else null,
          role = FluidMediaAlbumRole.User,
        )
      }
      return out
    }

    // Libreria grande (> SMALL_EXACT_TOTAL_THRESHOLD): scansione in memoria per i conteggi della vista corrente
    // (che esclude già i nascosti) + filtro finale `hiddenNow` mirato a piccoli lotti sulle sole copertine candidate
    // (O(1) query invece di O(N) sull'intero catalogo).
    suspend fun addVirtualLarge(
      albumId: String,
      title: String,
      role: FluidMediaAlbumRole,
      alwaysInclude: Boolean = false,
      match: (Int) -> Boolean,
    ) {
      var count = 0
      var coverIdx = -1
      val probe = ArrayList<Int>(COVER_PROBE_BATCH)
      for (v in 0 until view.size) {
        val idx = view.snapshotIndex(v)
        if (!match(idx)) continue
        count++
        if (coverIdx < 0) {
          probe += idx
          if (probe.size >= COVER_PROBE_BATCH) {
            coverIdx = firstVisibleInBatch(snapshot, probe)
            probe.clear()
          }
        }
      }
      if (coverIdx < 0 && probe.isNotEmpty()) {
        coverIdx = firstVisibleInBatch(snapshot, probe)
      }
      if ((count > 0 && coverIdx >= 0) || alwaysInclude) {
        out += FluidMediaAlbum(
          source = id,
          id = albumId,
          title = title,
          count = if (coverIdx >= 0) count else 0,
          cover = if (coverIdx >= 0) itemAt(snapshot, coverIdx) else null,
          role = role,
        )
      }
    }

    addVirtualLarge(ALBUM_ALL, labels.recent, FluidMediaAlbumRole.All, alwaysInclude = true) { true }
    addVirtualLarge(ALBUM_FAVORITES, labels.favorites, FluidMediaAlbumRole.Favorites) { idx -> snapshot.hasFlag(idx, CellFlags.FAVORITE) }
    addVirtualLarge(ALBUM_VIDEOS, labels.videos, FluidMediaAlbumRole.Videos) { idx -> snapshot.kindAt(idx) == MediaKind.VIDEO }
    addVirtualLarge(ALBUM_SCREENSHOTS, labels.screenshots, FluidMediaAlbumRole.Screenshots) { idx -> snapshot.sourceAt(idx) == MediaSource.SCREENSHOT }
    addVirtualLarge(ALBUM_BACKUP_ONLY, labels.backupOnly, FluidMediaAlbumRole.BackupOnly) { idx -> isNasOnly(snapshot, idx) }

    val liveAlbums = albumsProvider()?.all?.value?.albums.orEmpty()
    val coverIds = liveAlbums.mapNotNull { it.cover.media }.distinct()
    val hiddenCovers = if (coverIds.isNotEmpty()) hiddenNow(coverIds) else emptySet()
    if (hiddenCovers.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hiddenCovers.size.toLong())
    for (album in liveAlbums) {
      if (album.count <= 0) continue
      val coverId = album.cover.media?.takeIf { it !in hiddenCovers }
      val coverVIdx = if (coverId != null) view.viewIndexOf(coverId) else -1
      val coverIdx = if (coverVIdx >= 0) view.snapshotIndex(coverVIdx) else -1
      out += FluidMediaAlbum(
        source = id,
        id = "$USER_ALBUM_PREFIX${album.id.value}",
        title = album.title,
        count = album.count,
        cover = if (coverIdx >= 0) itemAt(snapshot, coverIdx) else null,
        role = FluidMediaAlbumRole.User,
      )
    }
    return out
  }

  override suspend fun page(query: FluidMediaQuery, cursor: String?, limit: Int): FluidMediaPage {
    if (decideAfterLoading() != EntryDecision.ALLOWED) return FluidMediaPage(emptyList())
    val cap = limit.coerceIn(1, FluidMediaSourceContract.MAX_PAGE)
    val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    val view = library.items.view.value
    val snapshot = view.snapshot
    val albumIndices: List<Int>? = resolveAlbumIndices(view, query.album)
    val text = query.text?.trim()?.takeIf { it.isNotEmpty() }

    val candidateIndices: List<Int>
    val interpretation: List<String>
    if (text != null) {
      val engine = searchProvider()
      if (engine == null) {
        return FluidMediaPage(emptyList())
      }
      val results = engine.search(SearchRequest(text = text, showLikely = false, order = ResultOrder.RELEVANT))
      val allowedInAlbum = albumIndices?.toHashSet()
      val matched = ArrayList<Int>(results.confident.size)
      val searchSnapshot = results.confident.snapshot
      for (v in 0 until results.confident.size) {
        val mediaId = searchSnapshot.idAt(results.confident.snapshotIndex(v))
        val inView = view.viewIndexOf(mediaId)
        if (inView < 0) continue
        val idx = view.snapshotIndex(inView)
        if (allowedInAlbum != null && idx !in allowedInAlbum) continue
        matched += idx
      }
      candidateIndices = matched
      interpretation = results.chips.map { it.label }.filter { it.isNotBlank() }
    } else {
      candidateIndices = albumIndices ?: (0 until view.size).map { view.snapshotIndex(it) }
      interpretation = emptyList()
    }

    val filteredByQuery = candidateIndices.filter { idx ->
      val kind = toMediaKind(snapshot.kindAt(idx))
      if (kind !in query.kinds) return@filter false
      if (query.localOnly && !snapshot.hasFlag(idx, CellFlags.ON_PHONE)) return@filter false
      true
    }
    if (filteredByQuery.isEmpty()) {
      return FluidMediaPage(emptyList(), next = null, total = 0, interpretation = interpretation)
    }

    // Sotto la soglia piccola (ricerche, album piccoli, test): una sola query `hiddenNow` e `total` esatto.
    if (filteredByQuery.size <= SMALL_EXACT_TOTAL_THRESHOLD) {
      val candidateIds = filteredByQuery.map { snapshot.idAt(it) }
      val hidden = hiddenNow(candidateIds)
      if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
      val visible = filteredByQuery.filter { snapshot.idAt(it) !in hidden }
      val slice = if (offset >= visible.size) emptyList() else visible.subList(offset, minOf(offset + cap, visible.size))
      val next = if (offset + slice.size < visible.size) (offset + slice.size).toString() else null
      return FluidMediaPage(
        items = slice.map { idx -> itemAt(snapshot, idx) },
        next = next,
        total = visible.size,
        interpretation = interpretation,
      )
    }

    // Libreria grande: applica `hiddenNow` solo alla fetta della pagina richiesta (O(cap) invece di O(N)),
    // raccogliendo `cap + 1` visibili per sapere con esattezza se esiste una pagina successiva.
    if (offset >= filteredByQuery.size) {
      return FluidMediaPage(emptyList(), next = null, total = null, interpretation = interpretation)
    }
    val collected = ArrayList<Int>(cap)
    var nextCursor: Int? = null
    var scan = offset
    val batchSize = maxOf(cap + 16, 64)
    while (scan < filteredByQuery.size && nextCursor == null) {
      val end = minOf(scan + batchSize, filteredByQuery.size)
      val batchIndices = filteredByQuery.subList(scan, end)
      val hidden = hiddenNow(batchIndices.map { snapshot.idAt(it) })
      if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
      for (pos in scan until end) {
        val idx = filteredByQuery[pos]
        if (snapshot.idAt(idx) in hidden) continue
        if (collected.size < cap) {
          collected += idx
        } else {
          nextCursor = pos
          break
        }
      }
      scan = end
    }
    return FluidMediaPage(
      items = collected.map { idx -> itemAt(snapshot, idx) },
      next = nextCursor?.toString(),
      total = if (offset == 0 && nextCursor == null) collected.size else null,
      interpretation = interpretation,
    )
  }

  override suspend fun thumbnail(item: FluidMediaItem, sizePx: Int): Bitmap? {
    if (decideAfterLoading() != EntryDecision.ALLOWED) return null
    val mediaId = parseMediaId(item.id) ?: return null
    val view = library.items.view.value
    if (view.viewIndexOf(mediaId) < 0) return null
    if (hiddenNow(listOf(mediaId)).isNotEmpty()) {
      IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED)
      return null
    }
    val ref = library.items.refOrNull(mediaId) ?: return null
    val signal = CancellationSignal()
    val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
    return try {
      thumbnailSource.load(ref, sizePx.coerceIn(MIN_THUMB_SIDE, MAX_THUMB_SIDE), signal)
    } catch (e: CancellationException) {
      signal.cancel()
      throw e
    } finally {
      handle?.dispose()
    }
  }

  override suspend fun deliver(
    items: List<FluidMediaItem>,
    request: FluidMediaRequest,
    onProgress: (FluidMediaProgress) -> Unit,
  ): FluidMediaDelivery {
    when (decideAfterLoading()) {
      EntryDecision.ALLOWED -> Unit
      EntryDecision.NEEDS_UNLOCK -> return FluidMediaDelivery.NeedsUnlock(unlockPendingIntent(context))
      EntryDecision.NOT_READY, EntryDecision.LOADING, EntryDecision.STOPPED ->
        return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
    }

    if (items.isEmpty()) return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
    val withoutLocation = preparer.removeLocation()
    val cap = minOf(maxDeliveryCap(), request.limit)
    if (items.size > cap) {
      IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
      return FluidMediaDelivery.Refused(FluidMediaRefusal.tooMany(cap))
    }

    // 1. Deduplica preservando ESATTAMENTE l'ordine scelto dal chiamante.
    val requestedOrdered = LinkedHashMap<MediaId, FluidMediaItem>(items.size)
    var skipped = 0
    for (item in items) {
      val mediaId = parseMediaId(item.id)
      if (mediaId == null) {
        skipped++
        continue
      }
      if (requestedOrdered.putIfAbsent(mediaId, item) != null) skipped++
    }
    if (requestedOrdered.isEmpty()) return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)

    // 2. Filtro vista corrente + filtro finale live dei nascosti + filtro richiesta (tipo, localOnly).
    val view = library.items.view.value
    val snapshot = view.snapshot
    val inViewIds = ArrayList<MediaId>(requestedOrdered.size)
    for (mediaId in requestedOrdered.keys) {
      val vIdx = view.viewIndexOf(mediaId)
      if (vIdx < 0) {
        IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED)
        skipped++
        continue
      }
      val sIdx = view.snapshotIndex(vIdx)
      val kind = toMediaKind(snapshot.kindAt(sIdx))
      if (kind !in request.kinds) {
        skipped++
        continue
      }
      if (request.localOnly && !snapshot.hasFlag(sIdx, CellFlags.ON_PHONE)) {
        skipped++
        continue
      }
      inViewIds += mediaId
    }
    if (inViewIds.isEmpty()) return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)

    val hiddenBefore = hiddenNow(inViewIds)
    if (hiddenBefore.isNotEmpty()) {
      IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hiddenBefore.size.toLong())
      skipped += hiddenBefore.size
    }
    val visibleIds = inViewIds.filter { it !in hiddenBefore }
    if (visibleIds.isEmpty()) return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)

    // 3. Metadati di file, controllo MIME richiesto e distinzione telefono / solo-NAS.
    val infos = library.fileInfos(visibleIds)
    val eligible = ArrayList<MediaId>(visibleIds.size)
    val nasOnlyIds = ArrayList<MediaId>()
    for (mediaId in visibleIds) {
      val ref = library.items.refOrNull(mediaId)
      if (ref == null || ref is MediaRef.Synthetic) {
        skipped++
        continue
      }
      val sIdx = snapshot.indexOf(mediaId)
      if (sIdx < 0) {
        skipped++
        continue
      }
      val info = infos[mediaId]
      val candidateItem = itemAt(snapshot, sIdx).copy(mimeType = info?.mime ?: mimeOf(ref))
      if (!request.accepts(candidateItem)) {
        skipped++
        continue
      }
      if (ref is MediaRef.Nas && info == null) {
        skipped++
        continue
      }
      eligible += mediaId
      if (ref is MediaRef.Nas) nasOnlyIds += mediaId
    }
    if (eligible.isEmpty()) return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)

    // 4. Tetti e raggiungibilita' NAS prima di preparare copie o creare token (E-X1, E-X6).
    if (nasOnlyIds.isNotEmpty()) {
      val nasBytes = nasOnlyIds.sumOf { infos[it]?.size ?: 0L }
      if (nasOnlyIds.size > DocumentPolicy.MAX_NAS_ONLY_ITEMS || nasBytes > DocumentPolicy.MAX_NAS_ONLY_BYTES) {
        IntegrationCounters.add(IntegrationCounter.PICKER_TOO_MANY)
        return FluidMediaDelivery.Refused(FluidMediaRefusal.tooMany(DocumentPolicy.MAX_NAS_ONLY_ITEMS))
      }
      val reach = withTimeoutOrNull(nasProbeDeadlineMs) { library.nasReach() }
      if (reach !is NasReach.Reachable) {
        IntegrationCounters.add(IntegrationCounter.PICKER_NAS_UNREACHABLE)
        return FluidMediaDelivery.Refused(FluidMediaRefusal.Unreachable)
      }
    }

    // 5. Se «Rimuovi la posizione» e' attivo, prepara le copie senza posizione prima di emettere token.
    var preparedCopies = false
    if (withoutLocation) {
      var doneItems = 0
      var totalItems = eligible.size
      var bytesDone = 0L
      var bytesTotal = 0L
      fun report() = onProgress(FluidMediaProgress(doneItems, totalItems, bytesDone, bytesTotal))
      report()
      val batch = preparer.prepare(
        ids = eligible,
        delivered = true,
        onItem = { done, total ->
          doneItems = done
          totalItems = total
          bytesDone = 0L
          bytesTotal = 0L
          report()
        },
        onBytes = { done, total ->
          bytesDone = done
          bytesTotal = total
          report()
        },
      )
      if (batch is PreparedBatch.Refused) {
        IntegrationCounters.add(IntegrationCounter.PICKER_SKIPPED, skipped.toLong())
        return mapRefusal(batch)
      }
      preparedCopies = true
    }

    // 6. Ultimo cancello + ultimo filtro nascosti live prima dell'emissione atomica dei token opachi (ordine del chiamante).
    val gateAfter = entryGate.decide()
    if (gateAfter != EntryDecision.ALLOWED) {
      if (preparedCopies) preparer.release(eligible)
      return if (gateAfter == EntryDecision.NEEDS_UNLOCK) {
        FluidMediaDelivery.NeedsUnlock(unlockPendingIntent(context))
      } else {
        FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
      }
    }

    val minted = ArrayList<DocumentId>(eligible.size)
    val unissued = ArrayList<MediaId>()
    var committed = false
    try {
      val hiddenFinal = hiddenNow(eligible)
      val freshView = library.items.view.value
      val freshSnapshot = freshView.snapshot
      val picked = ArrayList<FluidPickedMedia>(eligible.size)
      var nasDelivered = 0
      for (mediaId in eligible) {
        val vIdx = freshView.viewIndexOf(mediaId)
        val hiddenNowFlag = mediaId in hiddenFinal
        val token = if (vIdx >= 0 && !hiddenNowFlag) documents.issue(mediaId) else null
        if (token == null) {
          if (vIdx < 0 || hiddenNowFlag) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED)
          skipped++
          unissued += mediaId
          continue
        }
        minted += token
        if (mediaId in nasOnlyIds) nasDelivered++
        val sIdx = freshView.snapshotIndex(vIdx)
        val baseItem = itemAt(freshSnapshot, sIdx)
        val info = infos[mediaId]
        val copyInfo = if (withoutLocation) preparer.infoOf(mediaId) else null
        val displayName = LibraryMediaDocuments.safeName(copyInfo?.displayName ?: info?.displayName ?: FALLBACK_NAME, FALLBACK_NAME)
        val mime = LibraryMediaDocuments.safeMime(copyInfo?.mime ?: info?.mime ?: baseItem.mimeType ?: DEFAULT_MIME)
        val sizeBytes = copyInfo?.size ?: info?.size?.takeIf { it >= 0L }
        val uri = DocumentsContract.buildDocumentUri(authority, token.value)
        picked += FluidPickedMedia(
          uri = uri,
          info = FluidFileInfo(
            name = displayName,
            mimeType = mime,
            sizeBytes = sizeBytes,
            modifiedAtMillis = baseItem.takenAtMillis,
          ),
          kind = baseItem.kind,
          width = baseItem.width,
          height = baseItem.height,
          durationMillis = baseItem.durationMillis,
          source = id,
          item = baseItem.copy(mimeType = mime, sizeBytes = sizeBytes),
        )
      }
      if (picked.isEmpty()) {
        IntegrationCounters.add(IntegrationCounter.PICKER_SKIPPED, skipped.toLong())
        return FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
      }
      val finalGate = entryGate.decide()
      if (finalGate != EntryDecision.ALLOWED) {
        return if (finalGate == EntryDecision.NEEDS_UNLOCK) {
          FluidMediaDelivery.NeedsUnlock(unlockPendingIntent(context))
        } else {
          FluidMediaDelivery.Refused(FluidMediaRefusal.NothingAvailable)
        }
      }
      committed = true
      IntegrationCounters.add(IntegrationCounter.PICKER_DELIVERED, picked.size.toLong())
      IntegrationCounters.add(IntegrationCounter.PICKER_DELIVERED_NAS_ONLY, nasDelivered.toLong())
      IntegrationCounters.add(IntegrationCounter.PICKER_SKIPPED, skipped.toLong())
      return FluidMediaDelivery.Ready(picked, skipped = skipped)
    } finally {
      if (!committed) {
        if (minted.isNotEmpty()) documents.revoke(minted)
        if (preparedCopies) preparer.release(eligible)
      } else if (preparedCopies && unissued.isNotEmpty()) {
        preparer.release(unissued)
      }
    }
  }

  // --- Dentro ----------------------------------------------------------------------------------------------------------

  private fun maxDeliveryCap(): Int {
    val pickerCap = if (preparer.removeLocation()) minOf(DocumentPolicy.MAX_PICKED_ITEMS, ShareLimits.MAX_ITEMS) else DocumentPolicy.MAX_PICKED_ITEMS
    return minOf(pickerCap, FluidMediaSourceContract.MAX_DELIVERY)
  }

  private fun mapAccess(decision: EntryDecision): FluidMediaAccess = when (decision) {
    EntryDecision.ALLOWED -> FluidMediaAccess.Full
    EntryDecision.NEEDS_UNLOCK -> FluidMediaAccess.Locked(unlockPendingIntent(context))
    EntryDecision.STOPPED -> FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_STOPPED)
    EntryDecision.NOT_READY, EntryDecision.LOADING -> FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY)
  }

  private suspend fun decideAfterLoading(): EntryDecision {
    val now = entryGate.decide()
    if (now != EntryDecision.LOADING) return now
    val settled = entryGate.decideAfterLoading(DocumentPolicy.LOAD_WAIT_MS)
    return if (settled == EntryDecision.LOADING) EntryDecision.NOT_READY else settled
  }

  private suspend fun visibleSnapshotIndices(view: TimelineView): List<Int> {
    if (view.size == 0) return emptyList()
    val snapshot = view.snapshot
    val allIndices = IntArray(view.size) { view.snapshotIndex(it) }
    val allIds = ArrayList<MediaId>(allIndices.size)
    for (idx in allIndices) allIds += snapshot.idAt(idx)
    val hidden = hiddenNow(allIds)
    if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
    return allIndices.filter { snapshot.idAt(it) !in hidden }
  }

  private suspend fun firstVisibleInBatch(snapshot: TimelineSnapshot, indices: List<Int>): Int {
    val hidden = hiddenNow(indices.map { snapshot.idAt(it) })
    if (hidden.isNotEmpty()) IntegrationCounters.add(IntegrationCounter.HIDDEN_STOPPED, hidden.size.toLong())
    return indices.firstOrNull { snapshot.idAt(it) !in hidden } ?: -1
  }

  private suspend fun resolveAlbumIndices(view: TimelineView, album: String?): List<Int>? {
    if (album == null || album == ALBUM_ALL) return null
    val snapshot = view.snapshot
    return when {
      album == ALBUM_FAVORITES -> (0 until view.size).map { view.snapshotIndex(it) }.filter { snapshot.hasFlag(it, CellFlags.FAVORITE) }
      album == ALBUM_VIDEOS -> (0 until view.size).map { view.snapshotIndex(it) }.filter { snapshot.kindAt(it) == MediaKind.VIDEO }
      album == ALBUM_SCREENSHOTS -> (0 until view.size).map { view.snapshotIndex(it) }.filter { snapshot.sourceAt(it) == MediaSource.SCREENSHOT }
      album == ALBUM_BACKUP_ONLY -> (0 until view.size).map { view.snapshotIndex(it) }.filter { isNasOnly(snapshot, it) }
      album.startsWith(USER_ALBUM_PREFIX) -> {
        val rawId = album.removePrefix(USER_ALBUM_PREFIX)
        val albumId = runCatching { AlbumId(rawId) }.getOrNull() ?: return emptyList()
        val live = albumsProvider() ?: return emptyList()
        val content = live.content(albumId).first() ?: return emptyList()
        val items = content.items
        val out = ArrayList<Int>(items.size)
        for (v in 0 until items.size) {
          val mediaId = items.snapshot.idAt(items.snapshotIndex(v))
          val inView = view.viewIndexOf(mediaId)
          if (inView >= 0) out += view.snapshotIndex(inView)
        }
        out
      }
      else -> emptyList()
    }
  }

  private fun itemAt(snapshot: TimelineSnapshot, idx: Int): FluidMediaItem {
    val mediaId = snapshot.idAt(idx)
    val kind = toMediaKind(snapshot.kindAt(idx))
    val aspect = snapshot.aspectMilliAt(idx)
    val width = if (aspect > 0) aspect else null
    val height = if (aspect > 0) ASPECT_BASE else null
    val duration = snapshot.durationMsAt(idx).takeIf { kind == FluidMediaKind.Video && it > 0L }
    val taken = snapshot.sortTimeAt(idx).takeIf { it > 0L }
    val ref = library.items.refOrNull(mediaId)
    return FluidMediaItem(
      source = id,
      id = mediaId.value,
      kind = kind,
      mimeType = mimeOf(ref),
      width = width,
      height = height,
      durationMillis = duration,
      takenAtMillis = taken,
      sizeBytes = null,
      name = null,
      backupOnly = isNasOnly(snapshot, idx),
      favorite = snapshot.hasFlag(idx, CellFlags.FAVORITE),
      description = null,
    )
  }

  /** Quali di [ids] sono nascosti adesso per il filtro finale. Un errore vale "tutti nascosti" (fail-closed). */
  private suspend fun hiddenNow(ids: Collection<MediaId>): Set<MediaId> {
    if (ids.isEmpty()) return emptySet()
    return try {
      hiddenMask.hiddenAmong(ids)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      ids.toSet()
    }
  }

  private fun mapRefusal(batch: PreparedBatch.Refused): FluidMediaDelivery.Refused = when (batch.stop) {
    ShareStop.NAS_UNREACHABLE -> {
      IntegrationCounters.add(IntegrationCounter.PICKER_NAS_UNREACHABLE)
      FluidMediaDelivery.Refused(FluidMediaRefusal.Unreachable)
    }
    ShareStop.TOO_MANY -> FluidMediaDelivery.Refused(FluidMediaRefusal.tooMany(ShareLimits.MAX_ITEMS))
    ShareStop.CANNOT_REMOVE_LOCATION, ShareStop.LOCATION_REMAINS ->
      FluidMediaDelivery.Refused(FluidMediaRefusal.LocationNotRemoved, batch.id?.value)
    else -> FluidMediaDelivery.Refused(FluidMediaRefusal.Failed, batch.id?.value)
  }

  private fun isNasOnly(snapshot: TimelineSnapshot, idx: Int): Boolean =
    !snapshot.hasFlag(idx, CellFlags.ON_PHONE) && snapshot.hasFlag(idx, CellFlags.ON_NAS)

  private fun toMediaKind(kind: MediaKind): FluidMediaKind =
    if (kind == MediaKind.VIDEO) FluidMediaKind.Video else FluidMediaKind.Photo

  private fun mimeOf(ref: MediaRef?): String? = when (ref) {
    is MediaRef.Phone -> ref.mime
    is MediaRef.Nas -> ref.mime
    is MediaRef.Synthetic, null -> null
  }

  private fun parseMediaId(raw: String): MediaId? = runCatching { MediaId(raw) }.getOrNull()

  companion object {
    const val ALBUM_ALL: String = "virtual:all"
    const val ALBUM_FAVORITES: String = "virtual:favorites"
    const val ALBUM_VIDEOS: String = "virtual:videos"
    const val ALBUM_SCREENSHOTS: String = "virtual:screenshots"
    const val ALBUM_BACKUP_ONLY: String = "virtual:backup-only"
    const val USER_ALBUM_PREFIX: String = "album:"

    private const val ASPECT_BASE = 1000
    private const val MIN_THUMB_SIDE = 64
    private const val MAX_THUMB_SIDE = 1024
    private const val SMALL_EXACT_TOTAL_THRESHOLD = 500
    private const val COVER_PROBE_BATCH = 8
    private const val FALLBACK_NAME = "media"
    private const val DEFAULT_MIME = "application/octet-stream"
  }
}
