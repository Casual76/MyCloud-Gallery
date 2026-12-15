package dev.pampa.mycloudgallery.core.albums.trips

import dev.pampa.mycloudgallery.core.albums.contract.AlbumCandidate
import dev.pampa.mycloudgallery.core.albums.contract.AlbumCandidates
import dev.pampa.mycloudgallery.core.albums.contract.AlbumClocks
import dev.pampa.mycloudgallery.core.albums.contract.Albums
import dev.pampa.mycloudgallery.core.albums.contract.CreateOutcome
import dev.pampa.mycloudgallery.core.albums.contract.HomeClearance
import dev.pampa.mycloudgallery.core.albums.contract.LocalDayRange
import dev.pampa.mycloudgallery.core.albums.contract.PlaceRule
import dev.pampa.mycloudgallery.core.albums.contract.PlaceScope
import dev.pampa.mycloudgallery.core.albums.contract.SmartPeriod
import dev.pampa.mycloudgallery.core.albums.contract.SmartRules
import dev.pampa.mycloudgallery.core.albums.contract.TripAcceptOutcome
import dev.pampa.mycloudgallery.core.albums.contract.TripDigest
import dev.pampa.mycloudgallery.core.albums.contract.TripId
import dev.pampa.mycloudgallery.core.albums.contract.TripMemories
import dev.pampa.mycloudgallery.core.albums.contract.TripProposal
import dev.pampa.mycloudgallery.core.albums.contract.TripProposals
import dev.pampa.mycloudgallery.core.albums.contract.TripReport
import dev.pampa.mycloudgallery.core.albums.contract.Trips
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.VisibleMedia
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.core.model.GeoPoint
import dev.pampa.mycloudgallery.core.model.TripKind
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStore
import dev.pampa.mycloudgallery.core.places.contract.PlaceNames
import dev.pampa.mycloudgallery.core.search.contract.Today
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// VIAGGI ED EVENTI RILEVATI (docs/fase7-progetto.md §2.3, D18-D20; P7). Il `Trips` vero: dalle foto **proprie** e **visibili** deduce la casa
// (solo in locale, `home_estimate`), i viaggi (giorni lontani da casa) e gli eventi (molte foto in poche ore), li propone nella sezione Viaggi
// e con un tocco ("Crea album") ne fa un album smart; "Non mi interessa" e' un dato personale sincronizzato (`trip_dismissed`).
//
// **Cosa NON fa e cosa NON espone**:
//  - nessuna coordinata fuori da trips/: le API pubbliche sono solo `Trips` e `AwayFromHome` ("questo giorno e' lontano da casa si'/no" e la
//    distanza arrotondata a 10 km); i log hanno solo numeri e codici (`TripLog`); la casa non entra mai in un titolo, in un luogo, in un album;
//  - nessun nascosto (D22, E-H7): la rilevazione parte da `VisibleMedia`, conteggi e copertine ripassano dal filtro finale (`TripVisibility`);
//  - nessuna azione sui file: non sposta, non copia, non cancella e non scrive sul NAS (`core-albums` non vede `core-nasops` ne' `core-nas`).

/**
 * L'unica cosa che di "casa" esce da trips/ (D18, §1.1): per un giorno, se e' lontano da casa e a che distanza (arrotondata a 10 km). Mai le
 * coordinate della casa, mai quelle delle foto. Si risponde con la casa **di oggi** (gli ultimi 12 mesi): per i giorni di una casa lasciata da
 * tempo la risposta puo' non essere quella di allora (la rilevazione dei viaggi, invece, usa la casa di ogni epoca).
 */
interface AwayFromHome {
  /** Il giorno locale [day] e' lontano da casa? Null se non si sa: nessuna casa stimata o nessuna foto propria geolocalizzata quel giorno. */
  suspend fun isAway(day: LocalDate): Boolean?

  /** La distanza mediana da casa (o dal luogo abituale piu' vicino) delle foto di quel giorno, arrotondata a 10 km; null come sopra. */
  suspend fun distanceKm(day: LocalDate): Int?
}

class CatalogTrips internal constructor(
  candidates: AlbumCandidates,
  private val visibility: TripVisibility,
  private val store: TripStore,
  private val dismissals: DismissedTrips,
  private val albums: Albums,
  private val titles: TripTitles,
  private val today: Today,
  private val clocks: AlbumClocks,
  scope: CoroutineScope,
  private val refreshDelayMs: Long = REFRESH_DELAY_MS,
) : Trips, AwayFromHome, TripMemories {

  constructor(
    database: GalleryDatabase,
    candidates: AlbumCandidates,
    visible: VisibleMedia,
    mask: HiddenMask,
    personal: PersonalStore,
    albums: Albums,
    places: PlaceNames,
    today: Today,
    clocks: AlbumClocks,
    scope: CoroutineScope,
  ) : this(
    candidates, TripVisibility(visible, mask), RoomTripStore(database), PersonalDismissedTrips(personal, scope), albums, TripTitles(places),
    today, clocks, scope,
  )

  private val reader = TripReader(candidates, visibility)
  private val pastTrips = PastTrips(reader, store, dismissals, titles, clocks)
  private val lock = Mutex()

  /** Le proposte conservate (anche quelle gia' diventate album) e quelle ricontrollate con la visibilita' di adesso. */
  private var rows: List<StoredProposal> = emptyList()
  @Volatile private var checked: List<TripProposal> = emptyList()
  @Volatile private var homeKnown = false

  /** VG-1: la rilevazione ha girato almeno una volta (anche senza trovare una casa); si ricorda fra un processo e l'altro. */
  @Volatile private var searched = false

  private val state = MutableStateFlow(TripProposals(emptyList(), homeKnown = false, searched = false))

  override val proposals: StateFlow<TripProposals> = state.asStateFlow()

  init {
    scope.launch { loadQuietly() }
    scope.launch { dismissals.dismissed.collect { publish() } }
    scope.launch {
      // Si nasconde o si aggiunge qualcosa: conteggi e copertine si ricontrollano (D22). Un attimo di calma per i gesti a raffica.
      // Wave A4 (Audit P4 4.5): solo se l'istantanea e' cambiata nei giorni delle proposte attive, o se una copertina mostrata e' stata nascosta.
      visibility.snapshot.collectLatest {
        delay(refreshDelayMs)
        refreshQuietly(onlyIfTouched = true)
      }
    }
  }

  /** Rilegge le proposte conservate (all'avvio) e le ricontrolla con la visibilita' di adesso. */
  suspend fun load() {
    lock.withLock {
      rows = store.proposals()
      homeKnown = store.anchors() != null
      searched = store.searched()
      recheck()
    }
  }

  /** Ricontrolla conteggi e copertine con la visibilita' di adesso: un media nascosto un attimo fa non compare ne' si conta (D22). */
  suspend fun refresh() {
    lock.withLock { recheck() }
  }

  // --- Trips --------------------------------------------------------------------------------------------------------------------------

  override suspend fun detect(budget: Duration): TripReport = lock.withLock {
    val started = clocks.monotonicMs()
    val deadline = started + budget.inWholeMilliseconds
    try {
      val shots = reader.mine(expired = { clocks.monotonicMs() > deadline })
      if (shots == null) {
        TripLog.interrupted()
        return@withLock TripReport(rows.count { it.kind == TripKind.TRIP }, rows.count { it.kind == TripKind.EVENT }, homeKnown, incomplete = true)
      }
      // Il conto e' tutto CPU (qualche centinaio di millisecondi su una Libreria vera): fuori dal thread di chi chiama.
      // VG-1: una Libreria senza un solo scatto proprio (la prima scansione non e' ancora arrivata) non e' una ricerca: "nessuna casa" non vuol dire niente.
      if (shots.isEmpty() && !searched) return@withLock TripReport(0, 0, homeKnown = false, incomplete = true)
      val day = today.date()
      val detection = withContext(Dispatchers.Default) { TripDetector.detect(shots, day) }
      val now = clocks.nasNowMs() ?: 0L
      store.saveAnchors(detection.current, now)
      rows = merged(detection, rows, now)
      store.replaceProposals(rows)
      homeKnown = detection.current != null
      searched = true
      if (!homeKnown && shots.isNotEmpty()) TripLog.noGps()
      recheck()
      TripLog.detected(detection.trips, detection.events, homeKnown, clocks.monotonicMs() - started)
      TripReport(detection.trips, detection.events, homeKnown, incomplete = false)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      TripLog.failed(e)
      throw e
    }
  }

  /** Le proposte nuove al posto di quelle di prima; l'album nato da una proposta si conserva (stesso tipo e stessi giorni) e non si ripropone. */
  private fun merged(detection: Detection, before: List<StoredProposal>, now: Long): List<StoredProposal> {
    val accepted = before.filter { it.album != null }
    val fresh = detection.items.map { item ->
      val title = if (item.kind == TripKind.TRIP) titles.trip(item.range, item.places) else titles.event(item.range, item.places)
      val album = accepted.firstOrNull { it.kind == item.kind && it.days == item.range }?.album
      StoredProposal(item.id, item.kind, item.range, title, item.members.size, CoverPicker.pick(item.coverPool).media, item.places.ids, album, now)
    }
    val kept = accepted.filter { a -> fresh.none { it.kind == a.kind && it.days == a.days } }
    return fresh + kept
  }

  override suspend fun accept(id: TripId): TripAcceptOutcome = lock.withLock {
    val row = rows.firstOrNull { it.id == id } ?: return@withLock TripAcceptOutcome.NotFound
    row.album?.let { return@withLock TripAcceptOutcome.AlreadyAlbum(it) }
    if (isDismissed(row.id, row.kind, row.days)) return@withLock TripAcceptOutcome.NotFound
    // R17: un guasto di lettura non e' "nessun media": la proposta resta e il tocco dice "non riuscito".
    val outcome = try {
      accepting(row)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      TripLog.failed(e)
      null
    }
    outcome ?: TripAcceptOutcome.NotFound
  }

  /**
   * "Crea album" di una riga. **L'album e il segno "e' diventato un album" non si separano** (VG-2): se la pagina si chiude fra l'uno e l'altro
   * l'annullamento li lascerebbe a meta' (la proposta resta e un secondo tocco farebbe un doppione), quindi la parte che scrive non si annulla.
   * Titolo e luoghi sono quelli dei media visibili **adesso** (R16): un luogo di soli media nascosti dopo la rilevazione non entra ne' nel titolo ne' nel
   * cerchio dell'album, che finiscono nei dati personali.
   */
  private suspend fun accepting(row: StoredProposal): TripAcceptOutcome? {
    val pool = reader.mine(days = row.days, finalMask = true).orEmpty()
    if (pool.isEmpty()) return TripAcceptOutcome.NotFound
    val shown = viewOf(row, pool)
    val rules = SmartRules(SmartPeriod.Ranges(listOf(row.days)), placeRuleOf(row.kind, shown, pool, store.anchors()), text = null)
    return withContext(NonCancellable) {
      val created = albums.create(shown.label, AlbumKind.SMART, rules) as? CreateOutcome.Created ?: return@withContext null
      store.markAccepted(row.id, created.id)
      rows = rows.map { if (it.id == row.id) it.copy(album = created.id) else it }
      checked = checked.filter { it.id != row.id }
      publish()
      TripAcceptOutcome.Created(created.id)
    }
  }

  override suspend fun dismiss(id: TripId) {
    dismissals.dismiss(id)
    // VG-2: un viaggio scartato resta scartato anche se, essendo in corso, si allunga (l'impronta cambierebbe con la fine).
    val known = (checked + state.value.proposals).firstOrNull { it.id == id }
    if (known != null && known.kind == TripKind.TRIP) dismissals.dismiss(TripId.startKey(known.kind, known.days.from))
    publish()
  }

  private fun isDismissed(id: TripId, kind: TripKind, days: LocalDayRange): Boolean {
    val dismissed = dismissals.dismissed.value
    return id in dismissed || (kind == TripKind.TRIP && TripId.startKey(kind, days.from) in dismissed)
  }

  /** R16: il titolo e i luoghi di una proposta con i soli media visibili adesso (la regola e' in `ShownTrips`, la stessa dei ricordi). */
  private fun viewOf(row: StoredProposal, pool: List<AlbumCandidate>): ShownRow = ShownTrips.of(titles, row, pool)

  /** Le foto con il GPS lontane da casa e dai luoghi abituali: le sole che danno i luoghi di un viaggio (L86). Senza casa nota, nessuna. */
  private fun awayShots(pool: List<AlbumCandidate>, anchors: Anchors?): List<AlbumCandidate> {
    if (anchors == null) return emptyList()
    return pool.filter { c -> c.gps?.let { TripGeometry.usable(it.latitude, it.longitude) && !anchors.isNear(it.latitude, it.longitude) } == true }
  }

  /**
   * Il luogo dell'album di un viaggio: il cerchio che copre le foto lontane da casa, con i luoghi della proposta. Un **evento** non ha luogo:
   * potrebbe essere a casa, e le coordinate di casa non devono finire in un album (che viaggia nei dati personali). Un viaggio senza luoghi
   * noti al dataset, o senza foto geolocalizzate lontane da casa, ha solo il periodo. **R16**: anche un viaggio con due mete ai lati opposti di casa,
   * il cui cerchio comprende la casa o ha il centro a meno di [TripRules.CENTER_CLEARANCE_KM] da lei, ha solo il periodo: il centro di un cerchio
   * cosi' sarebbe, quasi alla lettera, la casa.
   */
  private fun placeRuleOf(kind: TripKind, shown: ShownRow, pool: List<AlbumCandidate>, anchors: Anchors?): PlaceRule? {
    if (kind != TripKind.TRIP || shown.placeIds.isEmpty()) return null
    anchors ?: return null
    val area = TripDetector.areaOf(pool, anchors) ?: return null
    if (anchors.hidesCenter(area.lat, area.lon) || anchors.nearestKm(area.lat, area.lon) <= area.radiusKm) return null
    val label = titles.placeLabel(PlaceStats.of(awayShots(pool, anchors).filter { it.placeId in shown.placeIds })).ifEmpty { VIAGGIO }
    return PlaceRule(shown.placeIds, GeoPoint(area.lat, area.lon), area.radiusKm, label, PlaceScope.AROUND)
  }

  /** R16: l'oracolo "troppo vicino a casa" per chi calcola un centro (le coordinate entrano, un si'/no esce). */
  fun homeClearance(): HomeClearance = StoreHomeClearance(store)

  // --- TripMemories -------------------------------------------------------------------------------------------------------------------

  /** Fase 9 (P8, D12): i viaggi e gli eventi passati per i ricordi, sopra [TripReader] e le proposte conservate (vedi [PastTrips]). */
  override suspend fun past(until: LocalDate, budget: Duration): List<TripDigest> = pastTrips.past(until, budget)

  // --- cio' che si mostra -------------------------------------------------------------------------------------------------------------

  /**
   * Wave A4 (Audit P4 4.5): l'impronta dell'istantanea nei giorni delle proposte attive (gli id, i gruppi e i segni delle celle di quei giorni, e i
   * giorni stessi), calcolata in memoria; null senza istantanea. Sotto [lock].
   */
  private fun printOf(snapshot: TimelineSnapshot?): Long? {
    snapshot ?: return null
    val active = rows.filter { it.album == null }
    var h = PRINT_SEED
    fun mix(x: Long) {
      h = (h xor x) * PRINT_PRIME
    }
    if (active.isEmpty()) return h
    val from = IntArray(active.size) { dayInt(active[it].days.from) }
    val to = IntArray(active.size) { dayInt(active[it].days.to) }
    for (i in from.indices) {
      mix(from[i].toLong())
      mix(to[i].toLong())
    }
    val low = from.min()
    val high = to.max()
    for (i in 0 until snapshot.size) {
      val day = snapshot.localDayAt(i)
      if (day < low || day > high) continue
      var inside = false
      for (r in from.indices) if (day >= from[r] && day <= to[r]) {
        inside = true
        break
      }
      if (!inside) continue
      mix(snapshot.idAt(i).value.hashCode().toLong())
      mix(day.toLong())
      mix(snapshot.groupSizeAt(i).toLong())
      mix(snapshot.flagsAt(i).toLong())
    }
    return h
  }

  /** L'impronta dell'ultimo [recheck] (null: rifarlo al prossimo cambio). */
  @Volatile private var lastPrint: Long? = null

  /** Le copertine mostrate adesso sono ancora fuori dai Nascosti (filtro finale: una sola lettura)? Un errore vale "no" (si ricontrolla tutto). */
  private suspend fun coversStillShown(): Boolean {
    val covers = checked.map { it.cover }
    if (covers.isEmpty()) return true
    return try {
      visibility.withoutHidden(covers).size == covers.distinct().size
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      false
    }
  }

  private suspend fun recheck() {
    val print = printOf(visibility.snapshot.value)
    val shown = ArrayList<TripProposal>()
    for (row in rows) {
      if (row.album != null) continue
      val pool = reader.mine(days = row.days, finalMask = true).orEmpty()
      if (pool.isEmpty()) continue
      val cover = pool.firstOrNull { it.media == row.cover } ?: CoverPicker.pick(pool)
      val view = viewOf(row, pool)
      shown += TripProposal(row.id, row.kind, row.days, view.label, pool.size, cover.media, view.placeIds)
    }
    checked = shown
    lastPrint = print
    publish()
    TripLog.shown(shown.size)
  }

  private fun publish() {
    state.value = TripProposals(checked.filter { !isDismissed(it.id, it.kind, it.days) }, homeKnown, searched)
  }

  private suspend fun loadQuietly() {
    try {
      load()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      TripLog.failed(e)
    }
  }

  private suspend fun refreshQuietly(onlyIfTouched: Boolean = false) {
    try {
      if (!onlyIfTouched) {
        refresh()
      } else {
        lock.withLock {
          val print = printOf(visibility.snapshot.value)
          // Niente di cambiato nei giorni delle proposte e nessuna copertina nascosta: nessuna lettura per proposta.
          if (print != null && print == lastPrint && coversStillShown()) return@withLock
          recheck()
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      TripLog.failed(e)
    }
  }

  // --- AwayFromHome ---------------------------------------------------------------------------------------------------------------------

  override suspend fun isAway(day: LocalDate): Boolean? = awayOn(day)?.let { (anchors, km) -> km > anchors.farKm }

  override suspend fun distanceKm(day: LocalDate): Int? = awayOn(day)?.let { (_, km) -> TripGeometry.roundedKm(km) }

  /** La casa di oggi e la distanza mediana delle foto proprie geolocalizzate del giorno; null se manca l'una o le altre. */
  private suspend fun awayOn(day: LocalDate): Pair<Anchors, Double>? {
    val anchors = store.anchors() ?: return null
    // R17: un guasto di lettura e' "non so", non una giornata senza foto.
    val shots = try {
      reader.mine(days = LocalDayRange(day, day), finalMask = true).orEmpty()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      TripLog.failed(e)
      return null
    }
    val km = shots.mapNotNull { c -> c.gps?.takeIf { TripGeometry.usable(it.latitude, it.longitude) } }
      .map { anchors.nearestKm(it.latitude, it.longitude) }.toDoubleArray().also { it.sort() }
    return if (km.isEmpty()) null else anchors to TripGeometry.median(km)
  }
}

/** Un attimo di calma prima di ricontrollare le proposte dopo un cambiamento della Libreria (i gesti a raffica), e il nome di un luogo che non c'e'. */
private const val REFRESH_DELAY_MS = 1_000L

/** Wave A4: FNV-1a a 64 bit per l'impronta dei giorni delle proposte. */
private const val PRINT_SEED: Long = -0x340d631b7bdddcdbL
private const val PRINT_PRIME: Long = 0x100000001b3L

/** Il giorno come `aaaammgg` (lo stesso di `TimelineSnapshot.localDayAt`). */
private fun dayInt(day: LocalDate): Int = day.year * 10_000 + day.monthValue * 100 + day.dayOfMonth
private const val VIAGGIO = "Viaggio"
