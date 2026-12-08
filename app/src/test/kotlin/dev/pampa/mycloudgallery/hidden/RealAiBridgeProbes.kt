package dev.pampa.mycloudgallery.hidden

import android.graphics.Bitmap
import dev.antigravity.fluidengine.ai.tools.ToolOutcome
import dev.pampa.mycloudgallery.ai.bridge.AppGalleryAiHost
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiSources
import dev.pampa.mycloudgallery.ai.bridge.LinkedMedia
import dev.pampa.mycloudgallery.ai.bridge.MediaFrames
import dev.pampa.mycloudgallery.ai.bridge.MediaTexts
import dev.pampa.mycloudgallery.ai.bridge.resolveMediaLink
import dev.pampa.mycloudgallery.core.describe.contract.DescribePeople
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.visibility.CatalogHiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.PlaceRef
import dev.pampa.mycloudgallery.core.places.contract.PlaceNames
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Fase 5B (D-R35-3, D22): le SONDE del ponte AI (`AppGalleryAiHost`: `cerca_in_pampa`, `dettagli_media`, `guarda_foto`,
 * `describe`) e del deep link (`resolveMediaLink`) sul mondo casuale (con nascosti, gruppi con un nascosto dentro e
 * nascosti dell'ultimo momento `lateHidden`). Le sorgenti finte (motore di ricerca, testi OCR, persone e frame) sono
 * generose apposta e restituiscono TUTTI i media del mondo, nascosti compresi: sono `visibleTimeline` e il filtro
 * finale live (`CatalogHiddenMask`) a dover fermare ogni nascosto.
 */
internal object RealAiBridgeProbes {

  val host = SurfaceProbe { w ->
    val mask = CatalogHiddenMask(w.db)
    val timeline = MutableStateFlow<TimelineSnapshot?>(w.snapshot)
    val generousSearch = object : SearchEngine {
      private fun allResults(order: ResultOrder): SearchResults = SearchResults(
        chips = emptyList(),
        confident = IndexOrderedTimelineView.of(w.snapshot, w.ids),
        likely = IndexOrderedTimelineView.of(w.snapshot, emptyList()),
        coverage = SearchCoverage.Complete,
        notices = emptyList(),
        order = order,
      )

      override suspend fun search(request: SearchRequest): SearchResults = allResults(request.order)
      override suspend fun similar(media: MediaId, order: ResultOrder): SearchResults = allResults(order)
      override suspend fun similarToAll(media: List<MediaId>, order: ResultOrder): SearchResults = allResults(order)
      override val coverage: StateFlow<SearchCoverage> = MutableStateFlow(SearchCoverage.Complete)
      override val readiness: StateFlow<SearchReadiness> = MutableStateFlow(SearchReadiness.Ready)
    }
    val generousPlaces = object : PlaceNames {
      override fun label(ref: PlaceRef): String = "Torino"
      override fun labelOfId(geonameId: Int): String = "Torino"
      override fun summary(top: IntArray, distinct: Int): String = "Torino"
    }
    val sources = GalleryAiSources(
      gate = EntryGate { EntryDecision.ALLOWED },
      timeline = timeline,
      hiddenMask = mask,
      search = { generousSearch },
      embedding = { null },
      places = generousPlaces,
      people = DescribePeople { ids -> ids.associateWith { listOf("Marco") } },
      texts = MediaTexts { ids -> ids.associateWith { "ricevuta ${it.value.takeLast(4)}" } },
      frames = MediaFrames { _, _ -> Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888) },
    )
    val aiHost = AppGalleryAiHost(sources)
    val cells = w.liveLibraryCells
    val shown = LinkedHashSet<MediaId>()
    val problems = ArrayList<String>()

    // 1. cerca_in_pampa su motore generoso: deve filtrare ogni nascosto e restituire solo celle visibili live.
    val searchOut = aiHost.search(buildJsonObject {
      put("query", "foto")
      put("limit", AppGalleryAiHost.MAX_HITS)
    })
    val searchIds: List<MediaId> = searchOut.result?.entities?.mapNotNull { ref ->
      runCatching { MediaId(ref.id) }.getOrNull()
    }.orEmpty()
    shown.addAll(searchIds)
    for (id in searchIds) {
      if (id !in cells) problems += "cerca_in_pampa ha esposto un media non visibile o nascosto: $id"
    }

    // 2. describe (usato anche da «Chiedi ad Aria»): mai nascosti.
    val described = aiHost.describe(w.ids)
    if (described == null) {
      problems += "describe() ha restituito null con cancello aperto"
    } else {
      val describedIds = described.map { it.id }
      shown.addAll(describedIds)
      if (describedIds.toSet() != cells) {
        problems += "describe() non coincide con le celle visibili live (attesi ${cells.size}, avuti ${describedIds.size})"
      }
    }

    // 3. dettagli_media e guarda_foto su ogni media (visibili + nascosti/lateHidden).
    for (id in w.ids) {
      val isVisible = id in cells
      val detailOut = aiHost.details(buildJsonObject { put("mediaId", id.value) })
      val detailOk = detailOut.result?.outcome == ToolOutcome.COMPLETED
      if (detailOk) shown.add(id)
      if (detailOk != isVisible) {
        problems += if (detailOk) "dettagli_media ha risposto su un media nascosto: $id" else "dettagli_media fallito su una cella visibile: $id"
      }

      val lookOut = aiHost.look(buildJsonObject {
        putJsonArray("mediaIds") { add(JsonPrimitive(id.value)) }
      })
      val hasImage = lookOut.parts.isNotEmpty()
      if (hasImage) shown.add(id)
      if (hasImage != isVisible) {
        problems += if (hasImage) "guarda_foto ha restituito pixel per un media nascosto: $id" else "guarda_foto manca per una cella visibile: $id"
      }
    }

    Probed(shown = shown, expected = cells, problems = problems.distinct())
  }

  val deepLink = SurfaceProbe { w ->
    val mask = CatalogHiddenMask(w.db)
    val timeline = MutableStateFlow<TimelineSnapshot?>(w.snapshot)
    val cells = w.liveLibraryCells
    val shown = LinkedHashSet<MediaId>()
    val problems = ArrayList<String>()

    for (id in w.ids) {
      val outcome = resolveMediaLink(timeline, mask, id, waitMs = 100L)
      val opened = outcome is LinkedMedia.Found
      if (opened) shown.add(id)
      if (opened != (id in cells)) {
        problems += if (opened) "resolveMediaLink ha aperto un media nascosto: $id" else "resolveMediaLink ha rifiutato una cella visibile: $id"
      }
    }

    Probed(shown = shown, expected = cells, problems = problems.distinct())
  }
}
