package dev.pampa.mycloudgallery.ai.bridge

import android.graphics.Bitmap
import dev.antigravity.fluidengine.ai.bridge.RemoteCall
import dev.pampa.mycloudgallery.ai.VisibilitySignal
import dev.pampa.mycloudgallery.core.describe.contract.DescribePeople
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.testing.FakeVisibility
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineSnapshot
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.PlaceRef
import dev.pampa.mycloudgallery.core.places.contract.PlaceNames
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchEngine
import dev.pampa.mycloudgallery.core.search.contract.SearchHitSource
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.engine.QueryEmbedding
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import dev.pampa.mycloudgallery.gallery.AnalysisVisibilityBoundary
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Le prove del ponte AI (Fase 5B R35): una Libreria piccola e scelta a mano, e fake di ogni porta di `GalleryAiSources`, che contano le chiamate.

/** Un media della Libreria di prova. */
internal data class Cell(
  val id: MediaId,
  val kind: MediaKind = MediaKind.PHOTO,
  val taken: LocalDateTime = LocalDateTime.of(2024, 3, 12, 14, 5),
  val place: Int = 0,
  val durationMs: Long = 0L,
  val flags: Int = CellFlags.ON_PHONE,
)

internal object Ids {
  val PHOTO: MediaId = MediaId("11111111-1111-4111-8111-111111111111")
  val VIDEO: MediaId = MediaId("22222222-2222-4222-8222-222222222222")
  val HIDDEN: MediaId = MediaId("33333333-3333-4333-8333-333333333333")
  val NAS_ONLY: MediaId = MediaId("44444444-4444-4444-8444-444444444444")
  val UNKNOWN: MediaId = MediaId("55555555-5555-4555-8555-555555555555")

  /** Il luogo «Firenze» (id GeoNames di prova). */
  const val FLORENCE: Int = 3_176_959
}

/** L'istantanea con [cells], nell'ordine (0 = il piu' recente). Tempi in UTC. */
internal fun snapshotOf(vararg cells: Cell): InMemoryTimelineSnapshot {
  val n = cells.size
  val uuids = cells.map { UUID.fromString(it.id.value) }
  return InMemoryTimelineSnapshot(
    seq = 1L,
    idMsb = LongArray(n) { uuids[it].mostSignificantBits },
    idLsb = LongArray(n) { uuids[it].leastSignificantBits },
    sortTime = LongArray(n) { cells[it].taken.toInstant(ZoneOffset.UTC).toEpochMilli() },
    localDay = IntArray(n) { cells[it].taken.let { t -> t.year * 10_000 + t.monthValue * 100 + t.dayOfMonth } },
    kinds = ByteArray(n) { cells[it].kind.ordinal.toByte() },
    sources = ByteArray(n) { MediaSource.CAMERA.ordinal.toByte() },
    flags = IntArray(n) { cells[it].flags },
    aspectMilli = IntArray(n) { 1_333 },
    durationMs = LongArray(n) { cells[it].durationMs },
    place = IntArray(n) { cells[it].place },
    groupSize = IntArray(n) { 1 },
  )
}

/** Il cancello d'ingresso di prova: [decision] adesso, oppure una sequenza ([script]) che ripete l'ultima. Conta le chiamate. */
internal class FakeGate(var decision: EntryDecision = EntryDecision.ALLOWED) : EntryGate {
  var script: ArrayDeque<EntryDecision>? = null
  var calls: Int = 0
    private set

  override fun decide(): EntryDecision {
    calls++
    val queue = script ?: return decision
    if (queue.size > 1) return queue.removeFirst()
    return queue.first()
  }
}

/** Il filtro dei nascosti che si rompe: deve valere «tutti nascosti». */
internal object BrokenMask : HiddenMask {
  override suspend fun hiddenAmong(ids: Collection<MediaId>): Set<MediaId> = throw IllegalStateException("database chiuso")
}

/** Il motore di ricerca di prova: restituisce [hits] (che stiano o no nell'istantanea) e ricorda come e' stato chiamato. */
internal class FakeSearchEngine(private val snapshot: () -> TimelineSnapshot, var hits: List<MediaId>) : SearchEngine {
  var plainCalls: Int = 0
  var vectorCalls: Int = 0
  var lastVector: FloatArray? = null
  var onSearch: () -> Unit = {}
  var usedMeaningOverride: Boolean? = null
  var hitSources: Map<MediaId, SearchHitSource> = emptyMap()

  private fun results(usedMeaning: Boolean): SearchResults {
    onSearch()
    val snap = snapshot()
    return SearchResults(
      chips = emptyList(),
      confident = IndexOrderedTimelineView.of(snap, hits),
      likely = IndexOrderedTimelineView.of(snap, emptyList()),
      coverage = SearchCoverage.Complete,
      notices = emptyList(),
      order = ResultOrder.RELEVANT,
      usedMeaning = usedMeaningOverride ?: usedMeaning,
      hitSources = hitSources,
    )
  }

  override suspend fun search(request: SearchRequest): SearchResults {
    plainCalls++
    return results(usedMeaning = false)
  }

  override suspend fun searchWithVector(request: SearchRequest, queryVector: FloatArray?): SearchResults {
    vectorCalls++
    lastVector = queryVector
    return results(usedMeaning = queryVector != null)
  }

  override suspend fun similar(media: MediaId, order: ResultOrder): SearchResults = results(usedMeaning = true)

  override suspend fun similarToAll(media: List<MediaId>, order: ResultOrder): SearchResults = results(usedMeaning = true)

  override val coverage: StateFlow<SearchCoverage> = MutableStateFlow(SearchCoverage.Complete)

  override val readiness: StateFlow<SearchReadiness> = MutableStateFlow(SearchReadiness.Ready)

  val calls: Int get() = plainCalls + vectorCalls
}

/** Il motore delle query di prova: un vettore deterministico (non a norma 1) per ogni testo; ricorda le lunghezze dei testi ricevuti. */
internal class FakeQueryEmbedding(var available: Boolean = true) : QueryEmbedding {
  val lengths: MutableList<Int> = mutableListOf()
  var onVector: (String) -> Unit = {}
  override val readiness: StateFlow<SearchReadiness> = MutableStateFlow(SearchReadiness.Ready)

  override suspend fun vector(text: String): FloatArray? {
    lengths += text.length
    onVector(text)
    if (!available) return null
    return FloatArray(GalleryAiSpace.Dimensions) { i -> ((text.length % 7) + 1).toFloat() * (if (i % 2 == 0) 2f else 1f) }
  }
}

/** I nomi dei luoghi di prova: solo Firenze. */
internal object FakePlaces : PlaceNames {
  override fun label(ref: PlaceRef): String? = labelOfId(ref.geonameId)

  override fun labelOfId(geonameId: Int): String? = if (geonameId == Ids.FLORENCE) "Firenze" else null

  override fun summary(top: IntArray, distinct: Int): String = ""
}

/** Le persone di prova: «Anna» nella foto. */
internal class FakePeople(private val names: Map<MediaId, List<String>> = mapOf(Ids.PHOTO to listOf("Anna"))) : DescribePeople {
  var calls: Int = 0
    private set
  var onNames: () -> Unit = {}

  override suspend fun names(ids: Collection<MediaId>): Map<MediaId, List<String>> {
    calls++
    onNames()
    return names.filterKeys { it in ids }
  }
}

/** Il testo letto di prova (con un carattere di controllo da togliere). */
internal class FakeTexts(private val texts: Map<MediaId, String> = mapOf(Ids.PHOTO to "Scontrino\u0007  TOTALE 12,50")) : MediaTexts {
  var calls: Int = 0
    private set
  var onTexts: () -> Unit = {}

  override suspend fun texts(ids: Collection<MediaId>): Map<MediaId, String> {
    calls++
    onTexts()
    return texts.filterKeys { it in ids }
  }
}

/** I pixel di prova: una bitmap 2000 x 1500 per tutti, salvo [missing] (un solo-NAS fuori casa). Conta le letture. */
internal class FakeFrames(private val missing: Set<MediaId> = setOf(Ids.NAS_ONLY)) : MediaFrames {
  val asked: MutableList<MediaId> = mutableListOf()
  var onFrame: (MediaId) -> Unit = {}

  override suspend fun frame(id: MediaId, px: Int): Bitmap? {
    asked += id
    onFrame(id)
    if (id in missing) return null
    return Bitmap.createBitmap(2_000, 1_500, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366AA.toInt()) }
  }
}

/**
 * Wave B (B2): il confine della visibilita' di prova, come `AnalysisVisibilityBoundary`: [fire] avvisa **subito**, sul filo di chi chiama, e
 * [resolvable] e' `canResolve` (falso durante un «Nascondi»).
 */
internal class FakeVisibilitySignal : VisibilitySignal {
  private val listeners = CopyOnWriteArrayList<() -> Unit>()

  @Volatile
  var resolvable: Boolean = true

  val listenerCount: Int get() = listeners.size

  override fun register(onChange: () -> Unit): AutoCloseable {
    listeners += onChange
    return AutoCloseable { listeners -= onChange }
  }

  var onResolve: () -> Unit = {}

  override fun canResolve(): Boolean {
    onResolve()
    return resolvable
  }

  fun fire() {
    listeners.forEach { it() }
  }
}

/** Tutto il ponte di prova, con le sue porte a portata di mano. */
internal class BridgeRig(
  private val cells: List<Cell> = listOf(
    Cell(Ids.PHOTO, place = Ids.FLORENCE),
    Cell(Ids.VIDEO, kind = MediaKind.VIDEO, durationMs = 32_000L),
    Cell(Ids.HIDDEN),
    Cell(Ids.NAS_ONLY, flags = CellFlags.ON_NAS),
  ),
  hidden: Set<MediaId> = setOf(Ids.HIDDEN),
  boundary: AnalysisVisibilityBoundary? = null,
) {
  val snapshot: InMemoryTimelineSnapshot = snapshotOf(*cells.toTypedArray())
  val timeline: MutableStateFlow<TimelineSnapshot?> = MutableStateFlow(snapshot)

  /** Wave B (B2): l'istantanea viva del repository (quella che «Nascondi» aggiorna per prima). */
  val live: MutableStateFlow<TimelineSnapshot?> = MutableStateFlow(snapshot)

  /** Wave B (B2): il confine della visibilita'. */
  val signal: FakeVisibilitySignal = FakeVisibilitySignal()
  val gate: FakeGate = FakeGate()
  val visibility: FakeVisibility = FakeVisibility(snapshot = snapshot, present = cells.map { it.id }.toSet(), hidden = hidden)
  var mask: HiddenMask = visibility
  val engine: FakeSearchEngine = FakeSearchEngine({ snapshot }, cells.map { it.id })
  val embedding: FakeQueryEmbedding = FakeQueryEmbedding()
  val people: FakePeople = FakePeople()
  val texts: FakeTexts = FakeTexts()
  val frames: FakeFrames = FakeFrames()
  var onFreshness: () -> Unit = {}

  /** Il ponte sopra queste porte ([mask] si legge a ogni chiamata, cosi' una prova lo puo' rompere). */
  val host: AppGalleryAiHost = AppGalleryAiHost(
    GalleryAiSources(
      gate = gate,
      timeline = timeline,
      hiddenMask = HiddenMask { ids -> mask.hiddenAmong(ids) },
      search = { engine },
      embedding = { embedding },
      places = FakePlaces,
      people = people,
      texts = texts,
      frames = frames,
      zone = { ZoneOffset.UTC },
      clock = { onFreshness(); 1_700_000_000_000L },
      snapshotWaitMs = 0L,
      loadWaitMs = 0L,
      liveTimeline = live,
      visibility = boundary ?: signal,
      publications = boundary ?: AnalysisVisibilityBoundary({ true }, { timeline.value }) { signal.resolvable },
    ),
  )

  /**
   * Wave B (B2) · «Nascondi» [id] come lo fa `GalleryGraph`: il confine chiude e avvisa (inizio della transizione), l'istantanea viva perde la foto
   * (`forget`), il catalogo la segna nascosta, il confine riapre e avvisa (fine), e la Libreria visibile segue. [between] gira dopo il primo avviso.
   */
  fun hide(id: MediaId, between: () -> Unit = {}) {
    signal.resolvable = false
    signal.fire()
    between()
    forgetLive(id)
    visibility.hidden += id
    signal.resolvable = true
    signal.fire()
    timeline.value = live.value
  }

  /** Wave B (B2) · Solo il primo passo di «Nascondi» (`repository.forget`): l'istantanea viva perde [id], **senza** avvisi. */
  fun forgetLive(id: MediaId) {
    live.value = snapshotOf(*cells.filter { it.id != id }.toTypedArray())
  }
}

/** Il contesto con cui girano i tool nelle prove. */
internal val TestContext: GalleryAiContext = GalleryAiContext(RemoteCall("dev.pampa.pampai", "it", confirmed = false, requestId = "prova"))
