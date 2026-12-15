package dev.pampa.mycloudgallery.core.faces.people

import dev.pampa.mycloudgallery.core.faces.contract.EditOutcome
import dev.pampa.mycloudgallery.core.faces.contract.FaceChip
import dev.pampa.mycloudgallery.core.faces.contract.FaceCropGate
import dev.pampa.mycloudgallery.core.faces.contract.FacesClock
import dev.pampa.mycloudgallery.core.faces.contract.FacesPublisher
import dev.pampa.mycloudgallery.core.faces.contract.GroupingInput
import dev.pampa.mycloudgallery.core.faces.contract.HiddenPeople
import dev.pampa.mycloudgallery.core.faces.contract.MatchLevel
import dev.pampa.mycloudgallery.core.faces.contract.MediaFaces
import dev.pampa.mycloudgallery.core.faces.contract.MergeProposal
import dev.pampa.mycloudgallery.core.faces.contract.OthersView
import dev.pampa.mycloudgallery.core.faces.contract.People
import dev.pampa.mycloudgallery.core.faces.contract.PeopleArchiveSource
import dev.pampa.mycloudgallery.core.faces.contract.PeopleCells
import dev.pampa.mycloudgallery.core.faces.contract.PeopleIndex
import dev.pampa.mycloudgallery.core.faces.contract.PeopleList
import dev.pampa.mycloudgallery.core.faces.contract.PeopleVariant
import dev.pampa.mycloudgallery.core.faces.contract.PersonCard
import dev.pampa.mycloudgallery.core.faces.contract.PersonFace
import dev.pampa.mycloudgallery.core.faces.contract.PersonFaces
import dev.pampa.mycloudgallery.core.faces.contract.PersonIdSource
import dev.pampa.mycloudgallery.core.faces.contract.PersonName
import dev.pampa.mycloudgallery.core.faces.contract.PersonPair
import dev.pampa.mycloudgallery.core.faces.contract.PersonTarget
import dev.pampa.mycloudgallery.core.faces.contract.PersonView
import dev.pampa.mycloudgallery.core.faces.contract.SearchHistoryPurge
import dev.pampa.mycloudgallery.core.faces.contract.SplitOutcome
import dev.pampa.mycloudgallery.core.faces.grouping.GroupingProposals
import dev.pampa.mycloudgallery.core.faces.noop.NoSearchHistoryPurge
import dev.pampa.mycloudgallery.core.faces.people.PeopleCore.Loaded
import dev.pampa.mycloudgallery.core.faces.people.PeopleCore.Shown
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.FaceLocator
import dev.pampa.mycloudgallery.core.model.FaceTier
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.PeopleMode
import dev.pampa.mycloudgallery.core.model.PersonId
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * LE PERSONE VERE (docs/fase8-progetto.md §1.2 "Persone" e "Indice", §2.6, §2.9, D22-D28, Q2 (b) del 27/10; riga P9 del §4.4): [People] e
 * [PeopleIndex] sopra l'**archivio** della generazione corrente ([PeopleArchiveSource]: l'istantanea del raggruppamento e le voci `people`
 * unite), con la Libreria per cio' che si puo' mostrare ([PeopleVisibility]) e le celle per i contenuti ([PeopleCells]). Passa la stessa
 * suite di contratto dell'esecutore di riferimento (`PeopleContract`).
 *
 * - **Viste** ([list], [person], [others], [hidden], [faces], [dictionary]): nascosti mai (D28) e copertine solo da un media mostrabile
 *   (D25); si rifanno da sole quando cambia la Libreria, l'opzione di Q2, la disponibilita' o arriva un dato nuovo ([triggers]: la
 *   sincronizzazione, il custode), e **subito** dopo ogni azione.
 * - **Azioni** ([PeopleEditor]): voci `people` nell'archivio (valgono subito, E-F5) e in coda alla pubblicazione.
 * - Q2 e' un'**opzione** ([variant]): (b) predefinita, (a) dietro l'opzione.
 * - Persone non attiva qui ([availability] falso) o nessun archivio: elenchi vuoti, ogni azione `NotActive`.
 *
 * Mai nomi, id o conteggi per persona nei log (D37): questa classe non logga.
 *
 * Wave 2C, **fuori dal thread principale**: le viste ([person], [others], [hidden], [faces]) si calcolano su [compute] (`flowOn` + `mapLatest`: un
 * giro vecchio si annulla appena ne arriva uno nuovo) e cosi' l'elenco ([refresh], anche quello dopo un'azione chiamata dalla schermata). Chi le
 * raccoglie sul thread principale riceve solo il risultato. Di serie [compute] e' il dispatcher di `scope` (in produzione quello del grafo, fuori dal
 * thread principale; nei test quello di prova, deterministico), o `Dispatchers.Default` se lo scope non ne ha uno.
 *
 * Wave A4 (Audit P4 3.1-3.3):
 *  - le proposte ([proposals]: archivio cifrato, raggruppamento O(P^2)) si calcolano su [compute] anche quando le chiede la schermata;
 *  - il dizionario per la ricerca ([dictionary], chiesto a ogni tasto in Cerca) viene dall'elenco gia' calcolato ([list]), senza rileggere le celle, se archivio e
 *    Libreria sono ancora quelli dell'elenco (WA-Fix-1: altrimenti si rifa'; il filtro finale dei Nascosti si chiede sempre);
 *  - un cambio della sola Libreria (una foto nuova, un preferito, un nascosto) rifa' le viste **senza rileggere l'archivio** cifrato; lo rileggono solo
 *    l'opzione di Q2, la disponibilita' e i [triggers] (un dato nuovo davvero);
 *  - la pagina di una persona arriva subito ([person]); "Forse e' anche…" si aggiunge appena le proposte sono pronte.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ArchivePeople(
  archives: PeopleArchiveSource,
  private val cells: PeopleCells,
  private val visibility: PeopleVisibility,
  publisher: FacesPublisher,
  clock: FacesClock,
  author: String,
  scope: CoroutineScope,
  ids: PersonIdSource = PersonIdSource.RANDOM,
  private val variant: StateFlow<PeopleVariant> = constant(PeopleVariant.DEFAULT),
  private val availability: StateFlow<Boolean> = constant(true),
  private val progress: StateFlow<Int?> = constant(null),
  triggers: Flow<Unit> = emptyFlow(),
  /** R2 (correzioni D): le ricerche recenti di questo dispositivo, da ripulire a ogni "Rinomina", "Dimentica" e "Nascondi persona". Di serie nessuna. */
  history: SearchHistoryPurge = NoSearchHistoryPurge,
  /** Wave 2C: dove si calcolano elenco e viste (mai il thread principale). Di serie il dispatcher di [scope]. */
  private val compute: CoroutineContext = scope.coroutineContext[ContinuationInterceptor] ?: Dispatchers.Default,
) : People, PeopleIndex, HiddenPeople, MediaFaces, PersonFaces, FaceCropGate {

  private val core = PeopleCore(archives, cells, visibility)
  private val viewLock = Mutex()
  private val tick = MutableStateFlow(0L)
  private val listState = MutableStateFlow(PeopleList.EMPTY)
  private val editor = PeopleEditor(core, publisher, clock, author, ids, changed = { refresh(reload = false) }, forgetInHistory = { names, persons -> history.purge(names, persons) })
  private val proposalLock = Mutex()

  /**
   * B4: le proposte in memoria valgono solo per lo stesso archivio ([loaded]), la stessa istantanea ([basis]), la stessa versione del catalogo
   * ([catalogVersion]) e finche' tutte le celle citate ([cells]) passano ancora il filtro finale dei Nascosti.
   */
  private class ProposalMemo(
    val loaded: Loaded,
    val basis: TimelineSnapshot?,
    val catalogVersion: Long,
    val cells: Set<MediaId>,
    val proposals: List<MergeProposal>,
  )

  @Volatile private var proposalMemo: ProposalMemo? = null

  /**
   * WA-Fix-1 + B4: le persone del dizionario come le ha calcolate l'ultimo elenco, con l'archivio ([loaded]), l'istantanea della Libreria
   * ([basis]) e la versione del catalogo ([catalogVersion]) lette **prima** del calcolo. Il dizionario le riusa solo se archivio, istantanea
   * e versione del catalogo coincidono (uno split + «Nascondi» in Room prima del nuovo snapshot invalida subito la cache).
   */
  private class DictionaryMemo(
    val loaded: Loaded,
    val basis: TimelineSnapshot?,
    val catalogVersion: Long,
    val entries: List<Shown>,
  )

  @Volatile private var dictionaryMemo: DictionaryMemo? = null

  /**
   * Dal piu' fotografato; a pari foto, per id. **Prima del blocco `init`**: il primo `refresh` parte sul dispositivo di `scope` (un altro thread) e usa questo ordine; una proprieta'
   * dichiarata dopo `init` puo' essere ancora nulla in quel momento.
   */
  private val byPhotos = compareByDescending<Shown> { it.cells.size }.thenBy { it.id }

  override val list: StateFlow<PeopleList> = listState.asStateFlow()

  override val available: StateFlow<Boolean> = availability

  init {
    // La prima volta subito; poi, quando la Libreria cambia (un nascosto, una foto nuova), l'opzione di Q2 o la disponibilita', poco alla volta.
    scope.launch { refresh(reload = true) }
    // Wave A4 (Audit P4 3.1): la sola Libreria cambiata (una foto nuova, un preferito, un nascosto) non cambia l'archivio dei volti: le viste si rifanno con
    // l'archivio gia' letto (il filtro dei nascosti e' quello di adesso), senza rileggere e decifrare tutto il database dei volti.
    scope.launch {
      visibility.snapshot.map { it?.seq }
        .distinctUntilChanged()
        .drop(1)
        .debounce(REFRESH_DEBOUNCE_MS)
        .collectLatest { refresh(reload = false) }
    }
    // L'opzione di Q2 o la disponibilita': si rilegge l'archivio (spenta e riaccesa, la memoria era stata svuotata).
    scope.launch {
      combine(variant, availability) { v, a -> v to a }
        .drop(1)
        .debounce(REFRESH_DEBOUNCE_MS)
        .collectLatest { refresh(reload = true) }
    }
    // Un dato nuovo da fuori (la replica ha portato voci o un'istantanea, il custode ha pubblicato): si rilegge l'archivio.
    scope.launch { triggers.collectLatest { refresh(reload = true) } }
    // L'avanzamento del primo calcolo cambia spesso: non rifa' le viste, aggiorna solo il numero.
    scope.launch { progress.collect { percent -> listState.update { it.copy(progressPercent = percent) } } }
  }

  /**
   * Rilegge l'archivio (se [reload]) e rifa' le viste. Lo chiamano le azioni, i [triggers] e chi lega (dopo un giro di replica). Wave 2C: il lavoro (archivio,
   * filtro dei nascosti, ordinamento) gira su [compute], anche quando lo chiama la schermata dal thread principale.
   */
  suspend fun refresh(reload: Boolean = true) = withContext(compute) {
    viewLock.withLock {
      listState.value = if (availability.value) {
        if (reload) core.reload()
        computeList()
      } else {
        // R11: spenta (cancellata, esclusa, avviso da rivedere) non resta in memoria niente di cio' che si era letto.
        forget()
        PeopleList.EMPTY
      }
      tick.update { it + 1 }
    }
  }

  /**
   * R11 (correzioni A): dopo una cancellazione locale (o un cambio di generazione) nomi, raggruppamento e proposte non restano nella memoria del processo, e
   * la lista torna vuota. Non prende il lucchetto delle viste: la cancellazione lo chiama sotto il recinto, e un `refresh` che aspetta il recinto tiene il suo.
   * Le viste si rifanno alla prossima lettura (la sincronizzazione, l'attivazione, un'azione).
   */
  fun release() {
    forget()
    listState.value = PeopleList.EMPTY
    tick.update { it + 1 }
  }

  private fun forget() {
    core.release()
    proposalMemo = null
    dictionaryMemo = null
  }

  /** Per le prove (R11): nella memoria di queste persone c'e' ancora qualcosa letto dall'archivio (voci con i nomi, raggruppamento, proposte, dizionario). */
  internal val holdsArchiveData: Boolean get() = core.peek() != null || proposalMemo != null || dictionaryMemo != null

  // --- Viste ------------------------------------------------------------------------------------------------------------------------

  /** D25, E-F38: con un nome si compare con almeno una foto mostrabile (o con "0 foto" se non ha piu' volti), senza con almeno 3. */
  private fun showable(s: Shown): Boolean = if (s.name != null) s.cells.isNotEmpty() || !s.anyFace else s.cells.size >= MIN_UNNAMED_PHOTOS


  private suspend fun computeList(): PeopleList {
    val l = core.current() ?: return PeopleList.EMPTY.also { dictionaryMemo = null }
    // WA-Fix-1 + B4: istantanea e versione del catalogo si leggono **prima** di calcolare e si ricontrollano **dopo**: uno split o «Nascondi»
    // avvenuto nel frattempo non lascia mai una voce stantia in `dictionaryMemo`.
    val basis = visibility.snapshot.value
    val versionBefore = cells.catalogVersion()
    val all = core.shownFor(l, l.lens.persons).values.filter { showable(it) }
    val versionAfter = cells.catalogVersion()
    dictionaryMemo = if (versionBefore != null && versionBefore == versionAfter && visibility.snapshot.value === basis) {
      DictionaryMemo(l, basis, versionBefore, all.filter { !it.hidden && it.name != null && it.cells.isNotEmpty() }.sortedWith(byPhotos))
    } else {
      null
    }
    val (hiddenPeople, rest) = all.partition { it.hidden }
    val named = rest.filter { it.name != null }.sortedWith(byPhotos).map { it.card() }
    val unnamed = rest.filter { it.name == null }.sortedWith(byPhotos).map { it.card() }
    return if (variant.value.namedOnly) {
      PeopleList(named, emptyList(), unnamed.size, hiddenPeople.size, progress.value)
    } else {
      PeopleList(named, unnamed, 0, hiddenPeople.size, progress.value)
    }
  }

  /**
   * La pagina di una persona. Wave A4 (Audit P4 3.3): la pagina **non aspetta** le proposte (il raggruppamento costa secondi su un archivio grande): se le
   * proposte di adesso sono gia' in memoria la pagina le ha subito; altrimenti esce senza "Forse e' anche…" e una seconda versione le aggiunge appena pronte.
   */
  override fun person(id: PersonId): Flow<PersonView?> = tick.transformLatest {
    val quick = personNow(id, proposals = ProposalMode.MEMO_ONLY)
    emit(quick?.first)
    if (quick != null && !quick.second) emit(personNow(id, proposals = ProposalMode.COMPUTE)?.first)
  }.flowOn(compute)

  private enum class ProposalMode { MEMO_ONLY, COMPUTE }

  /** La pagina di [id] e se ha gia' le proposte di adesso. Con [ProposalMode.MEMO_ONLY] le proposte vengono solo dalla memoria (nessun calcolo). */
  private suspend fun personNow(id: PersonId, proposals: ProposalMode): Pair<PersonView, Boolean>? {
    if (!availability.value) return null
    val l = core.current() ?: return null
    val root = l.lens.resolve(id) ?: return null
    val s = core.shownFor(l, listOf(root)).getValue(root)
    // Una persona senza nessuna foto mostrabile non ha pagina (D28), salvo un nome che non si ritrova piu' ("0 foto · ricontrolla").
    if (s.cells.isEmpty() && !(s.name != null && !s.anyFace)) return null
    val snapshot = visibility.snapshot.value ?: return null
    val positions = s.cells.map { snapshot.indexOf(it) }.filter { it >= 0 }.sorted().toIntArray()
    val all = if (proposals == ProposalMode.COMPUTE) proposalsFor(l) else freshProposals(l)
    val maybe = all.orEmpty().filter { root == it.first.id || root == it.second.id }.map { if (it.first.id == root) it.second else it.first }
    return PersonView(s.card(), IndexOrderedTimelineView(snapshot, positions), s.hidden, maybe) to (all != null)
  }

  /** Le proposte in memoria se archivio, istantanea, versione del catalogo e filtro finale dei Nascosti coincidono; altrimenti null (da calcolare). */
  private suspend fun freshProposals(l: Loaded): List<MergeProposal>? {
    val memo = proposalMemo ?: return null
    val basis = visibility.snapshot.value
    val versionNow = cells.catalogVersion() ?: return null
    if (memo.loaded !== l || memo.basis !== basis || memo.catalogVersion != versionNow) return null
    if (memo.cells.isNotEmpty() && visibility.stillShown(memo.cells).size != memo.cells.size) return null
    return memo.proposals
  }

  override fun others(): Flow<OthersView> = tick.mapLatest {
    if (!variant.value.namedOnly || !availability.value) return@mapLatest OthersView(emptyList())
    val l = core.current() ?: return@mapLatest OthersView(emptyList())
    val unnamed = l.lens.persons.filter { l.lens.people.names[it] == null && it !in l.lens.people.hidden }
    OthersView(core.shownFor(l, unnamed).values.filter { showable(it) }.sortedWith(byPhotos).map { it.card() })
  }.flowOn(compute)

  override fun hidden(): Flow<List<PersonCard>> = tick.mapLatest {
    if (!availability.value) return@mapLatest emptyList()
    val l = core.current() ?: return@mapLatest emptyList()
    val hiddenRoots = l.lens.persons.filter { it in l.lens.people.hidden }
    core.shownFor(l, hiddenRoots).values.filter { showable(it) }.sortedWith(byPhotos).map { it.card() }
  }.flowOn(compute)

  // --- I volti di un media (riga "Persone" del viewer) -----------------------------------------------------------------------------

  override suspend fun facesOf(media: MediaId): List<FaceChip> {
    if (!availability.value) return emptyList()
    val l = core.current() ?: return emptyList()
    val lens = l.lens
    val keys = cells.keysOf(media)
    if (keys.isEmpty()) return emptyList()
    val bodies = l.archive.winners(keys)
    val chips = ArrayList<FaceChip>()
    for (key in keys.sortedBy { it.hex }) {
      val body = bodies[key] ?: continue
      for (entry in body.faces) {
        val place = FaceLocator(key, entry.frame, entry.box)
        // Ignorato, o di una persona che l'utente ha dimenticato: non compare (E-F27, "Ignora questo volto").
        if (lens.isIgnored(place) || lens.belongsToForgotten(place)) continue
        if (entry.tier == FaceTier.NONE) {
          chips += FaceChip(place, null, null, FaceTier.NONE)
          continue
        }
        val owner = lens.ownerOf(place)
        // Una persona nascosta non compare nella riga (D28).
        if (owner != null && owner in lens.people.hidden) continue
        chips += FaceChip(place, owner, owner?.let { lens.people.names[it] }, entry.tier)
      }
    }
    return chips
  }

  override fun faces(media: MediaId): Flow<List<FaceChip>> = tick.mapLatest { facesOf(media) }.flowOn(compute)

  override suspend fun choices(): List<PersonCard> = listState.value.named

  override suspend fun belongsTo(media: MediaId, face: FaceLocator): Boolean = face.contentKey in cells.keysOf(media)

  override suspend fun reviewFaces(person: PersonId): List<PersonFace> {
    if (!availability.value) return emptyList()
    val l = core.current() ?: return emptyList()
    val root = l.lens.resolve(person) ?: return emptyList()
    val shown = core.shownFor(l, listOf(root)).getValue(root)
    val score = l.grouping.assignments.values.associate { it.locator to it.score }
    return shown.shownFaces.map { (face, media) -> PersonFace(face, media, l.lens.isConfirmed(face)) }
      .sortedWith(compareBy<PersonFace> { it.confirmed }.thenBy { score[it.face] ?: 1f }.thenBy { it.face.encode() })
  }

  override suspend fun coverMedia(persons: Collection<PersonId>): Map<PersonId, MediaId> {
    if (persons.isEmpty()) return emptyMap()
    // R10 (correzioni D): "i volti non si leggono adesso" (Persone non attiva, l'archivio che non si apre: un Keystore che non risponde) e' "non so", non "nessuna foto":
    // lancia, e chi classifica (gli album smart) non scrive niente. Un vuoto vero e' una persona dimenticata o senza volti.
    check(availability.value) { "Persone non attiva qui." }
    val l = core.current() ?: return emptyMap()
    val roots = persons.mapNotNull { l.lens.resolve(it) }.distinct()
    val shown = core.shownFor(l, roots)
    return roots.mapNotNull { id ->
      val s = shown[id] ?: return@mapNotNull null
      val cover = s.cover ?: return@mapNotNull null
      s.shownFaces.firstOrNull { it.first == cover }?.second?.let { id to it }
    }.toMap()
  }

  override suspend fun mayShow(face: FaceLocator): Boolean = shownCellsOf(face).isNotEmpty()

  override suspend fun shownCells(face: FaceLocator): Set<MediaId> = shownCellsOf(face)

  /**
   * Wave A4 (Audit P4 2.4) + B4: un ritaglio gia' in memoria verifica dal vivo ([PeopleCells.cellsOwning], mai una cache scaduta dopo uno
   * split/nascosto) che almeno una di [cells] contenga ancora [face], poi applica l'istantanea e il filtro finale dei Nascosti
   * ([PeopleVisibility.stillShown], mai saltato). Con Persone non attiva qui: vuoto.
   */
  override suspend fun stillShown(face: FaceLocator, cells: Set<MediaId>): Set<MediaId> {
    if (!availability.value || cells.isEmpty()) return emptySet()
    val claimed = this.cells.cellsOwning(face.contentKey, cells)
    if (claimed.isEmpty()) return emptySet()
    return visibility.stillShown(claimed)
  }

  /**
   * CU-19 (fase H, giro 3) + B4: le celle della Libreria visibile che contengono [face] e che si possono mostrare adesso (vuoto = il cancello
   * rifiuta, come [mayShow]). Le celle candidate vengono ricontrollate dal vivo con [PeopleCells.cellsOwning], cosi' uno split seguito da
   * «Nascondi» non passa mai dalla mappa in cache di 30 s.
   */
  suspend fun shownCellsOf(face: FaceLocator): Set<MediaId> {
    if (!availability.value) return emptySet()
    val candidates = cells.cellsWith(listOf(face.contentKey))[face.contentKey].orEmpty()
    if (candidates.isEmpty()) return emptySet()
    val owned = cells.cellsOwning(face.contentKey, candidates)
    if (owned.isEmpty()) return emptySet()
    return visibility.shown(owned)
  }

  // --- Proposte "E' la stessa persona?" ---------------------------------------------------------------------------------------------

  /** Wave A4 (Audit P4 3.1): sempre su [compute] (archivio cifrato e raggruppamento O(P^2)), anche quando le chiede la schermata dal thread principale. */
  override suspend fun proposals(): List<MergeProposal> = withContext(compute) {
    if (!availability.value) return@withContext emptyList()
    val l = core.current() ?: return@withContext emptyList()
    proposalsFor(l)
  }

  private suspend fun proposalsFor(l: Loaded): List<MergeProposal> = withContext(compute) { proposalsLocked(l) }

  private suspend fun proposalsLocked(l: Loaded): List<MergeProposal> = proposalLock.withLock {
    freshProposals(l)?.let { return@withLock it }
    val basis = visibility.snapshot.value
    val versionBefore = cells.catalogVersion()
    val lens = l.lens
    val suggestions = GroupingProposals.of(GroupingInput(l.grouping, l.archive.groupFaces(), lens.people.corrections()))
    val pairs = LinkedHashMap<PersonPair, Float>()
    for (s in suggestions.sortedByDescending { it.link }) {
      val a = lens.resolve(s.pair.first) ?: continue
      val b = lens.resolve(s.pair.second) ?: continue
      if (a == b || a in lens.people.hidden || b in lens.people.hidden) continue
      val pair = PersonPair.of(a, b)
      if (pair !in lens.people.apart) pairs.putIfAbsent(pair, s.link)
    }
    val shown = core.shownFor(l, pairs.keys.flatMap { listOf(it.first, it.second) }.distinct())
    val keptCells = HashSet<MediaId>()
    val result = pairs.keys.mapNotNull { pair ->
      val first = shown[pair.first]
      val second = shown[pair.second]
      if (first == null || second == null || first.cells.isEmpty() || second.cells.isEmpty()) {
        null
      } else {
        keptCells += first.cells
        keptCells += second.cells
        MergeProposal(first.card(), second.card())
      }
    }.take(MAX_PROPOSALS)
    val versionAfter = cells.catalogVersion()
    proposalMemo = if (versionBefore != null && versionBefore == versionAfter && visibility.snapshot.value === basis) {
      ProposalMemo(l, basis, versionBefore, keptCells, result)
    } else {
      null
    }
    result
  }

  // --- Azioni (voci `people`) ---------------------------------------------------------------------------------------------------------

  /** Persone non attiva su questo dispositivo (spenta, in attesa dell'avviso, esclusa, in cancellazione): ogni azione e' `NotActive`, niente si scrive. */
  private suspend fun act(body: suspend () -> EditOutcome): EditOutcome = if (availability.value) body() else EditOutcome.NotActive

  override suspend fun rename(id: PersonId, name: String?): EditOutcome = act { editor.rename(id, name) }

  override suspend fun merge(ids: List<PersonId>, keepNameOf: PersonId?): EditOutcome = act { editor.merge(ids, keepNameOf) }

  override suspend fun split(id: PersonId, faces: List<FaceLocator>): SplitOutcome =
    if (availability.value) editor.split(id, faces) else SplitOutcome.Failed(EditOutcome.NotActive)

  override suspend fun assign(face: FaceLocator, to: PersonTarget): EditOutcome = act { editor.assign(face, to) }

  override suspend fun reject(face: FaceLocator, from: PersonId): EditOutcome = act { editor.reject(face, from) }

  override suspend fun ignore(face: FaceLocator): EditOutcome = act { editor.ignore(face) }

  override suspend fun setHidden(id: PersonId, hidden: Boolean): EditOutcome = act { editor.setHidden(id, hidden) }

  override suspend fun forget(id: PersonId): EditOutcome = act { editor.forget(id) }

  override suspend fun setCover(id: PersonId, face: FaceLocator?): EditOutcome = act { editor.setCover(id, face) }

  override suspend fun answer(proposal: MergeProposal, same: Boolean): EditOutcome =
    act { editor.answer(proposal.first.id, proposal.second.id, same) }

  /** NV-1: la persona c'e' ancora (anche unita a un'altra); dimenticata o sconosciuta no. Nessun conto, nessuna foto: solo se l'archivio la conosce. */
  override suspend fun knows(id: PersonId): Boolean {
    if (!availability.value) return false
    val l = core.current() ?: return false
    return l.lens.resolve(id) != null
  }

  // --- Indice per la ricerca e gli album ---------------------------------------------------------------------------------------------

  /**
   * Wave A4 (Audit P4 3.2): il dizionario viene dall'elenco gia' calcolato (con un nome, non nascoste, dal piu' fotografato, conteggi delle sole foto
   * mostrabili), senza rileggere le celle a ogni tasto scritto in Cerca. Le regole sono le stesse (D28: una persona con sole foto nascoste ha zero foto
   * mostrabili e non c'e').
   *
   * WA-Fix-1 (B4): l'elenco si usa **solo** se e' stato calcolato sull'archivio e sull'istantanea della Libreria di adesso; altrimenti (un «Nascondi»
   * nei 250 ms prima che l'elenco si rifaccia, un'azione, un dato nuovo) il dizionario si rifa' sulla visibilita' di adesso. E anche dall'elenco il filtro
   * finale dei Nascosti si chiede sempre (una domanda sola per tutte le celle): una persona la cui ultima foto e' stata nascosta un attimo fa non c'e'.
   */
  override suspend fun dictionary(): List<PersonName> {
    if (!availability.value) return emptyList()
    val l = core.current() ?: return emptyList()
    val memo = dictionaryMemo
    val basisNow = visibility.snapshot.value
    val versionNow = cells.catalogVersion()
    if (memo == null || memo.loaded !== l || memo.basis !== basisNow || versionNow == null || memo.catalogVersion != versionNow) {
      val named = l.lens.persons.filter { it !in l.lens.people.hidden && l.lens.people.names[it] != null }
      return core.shownFor(l, named).values
        .filter { it.cells.isNotEmpty() }
        .sortedWith(byPhotos)
        .map { PersonName(it.id, checkNotNull(it.name), it.cells.size) }
    }
    val union = memo.entries.flatMapTo(HashSet()) { it.cells }
    val still = visibility.stillShown(union)
    val out = ArrayList<PersonName>(memo.entries.size)
    for (entry in memo.entries) {
      val count = if (still.size == union.size) entry.cells.size else entry.cells.count { it in still }
      if (count > 0) out += PersonName(entry.id, checkNotNull(entry.name), count)
    }
    return out.sortedWith(compareByDescending<PersonName> { it.visibleMedia }.thenBy { it.id })
  }

  override suspend fun contentWith(persons: Set<PersonId>, mode: PeopleMode, level: MatchLevel): Map<ContentKey, MatchLevel> {
    if (persons.isEmpty()) return emptyMap()
    // R10 (correzioni D): "i volti non si leggono adesso" (Persone non attiva, l'archivio che non si apre: un Keystore che non risponde) e' "non so", non "nessuna foto":
    // lancia, e chi classifica (gli album smart) non scrive niente. Un vuoto vero e' una persona dimenticata o senza volti.
    check(availability.value) { "Persone non attiva qui." }
    val l = checkNotNull(core.current()) { "L'archivio dei volti non si apre adesso." }
    val resolved = persons.map { l.lens.resolve(it) }
    // "Tutte": una persona che non c'e' piu' (dimenticata) non puo' esserci in nessuna foto; "una qualunque": le altre contano.
    if (mode == PeopleMode.ALL && resolved.any { it == null }) return emptyMap()
    val roots = resolved.filterNotNull().distinct()
    if (roots.isEmpty()) return emptyMap()
    val sure = roots.associateWith { r -> l.lens.facesOf(r).map { it.contentKey }.toSet() }
    val maybe = if (level == MatchLevel.LIKELY) PeopleLikely.contentFor(l, roots) else emptyMap()
    val keys = (sure.values.flatten() + maybe.values.flatten()).toSortedSet(compareBy { it.hex })
    val out = LinkedHashMap<ContentKey, MatchLevel>()
    for (key in keys) {
      val levels = roots.map { r -> if (key in sure.getValue(r)) MatchLevel.SURE else if (key in maybe[r].orEmpty()) MatchLevel.LIKELY else null }
      val result = when (mode) {
        PeopleMode.ALL -> if (levels.any { it == null }) null else if (levels.all { it == MatchLevel.SURE }) MatchLevel.SURE else MatchLevel.LIKELY
        PeopleMode.ANY -> if (levels.any { it == MatchLevel.SURE }) MatchLevel.SURE else if (levels.any { it != null }) MatchLevel.LIKELY else null
      }
      if (result != null) out[key] = result
    }
    return out
  }

  /** Segue gli alias con quello che l'archivio ha **adesso**; null = dimenticata, sconosciuta o nessun archivio. Sincrona: non rilegge. */
  override fun resolve(id: PersonId): PersonId? = core.peek()?.lens?.resolve(id)

  private companion object {
    /** D25: una persona senza nome compare con almeno 3 foto mostrabili. */
    const val MIN_UNNAMED_PHOTOS = 3

    /** Le proposte "E' la stessa persona?" mostrate al piu' tante alla volta. */
    const val MAX_PROPOSALS = 30

    /** La Libreria cambia spesso durante una scansione: le viste si rifanno al massimo ogni tanto. */
    const val REFRESH_DEBOUNCE_MS = 250L

    fun <T> constant(value: T): StateFlow<T> = MutableStateFlow(value).asStateFlow()
  }
}
