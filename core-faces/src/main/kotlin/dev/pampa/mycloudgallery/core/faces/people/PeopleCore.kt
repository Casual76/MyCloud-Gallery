package dev.pampa.mycloudgallery.core.faces.people

import dev.pampa.mycloudgallery.core.faces.contract.FacesArchive
import dev.pampa.mycloudgallery.core.faces.contract.GroupingState
import dev.pampa.mycloudgallery.core.faces.contract.PeopleArchiveSource
import dev.pampa.mycloudgallery.core.faces.contract.PeopleCells
import dev.pampa.mycloudgallery.core.faces.contract.PeopleKey
import dev.pampa.mycloudgallery.core.faces.contract.PeopleRecord
import dev.pampa.mycloudgallery.core.faces.contract.PeopleState
import dev.pampa.mycloudgallery.core.faces.contract.PersonCard
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.FaceLocator
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.PersonId
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Quello che le letture e le azioni delle persone condividono (docs/fase8-progetto.md §2.6, D24, D25, D28): l'archivio della generazione
 * corrente letto **una volta** ([Loaded]: l'istantanea del raggruppamento e le voci `people` unite, con la lettura [PeopleLens] sopra) e
 * tenuto in memoria fino alla prossima [reload]; e il calcolo di cio' che si puo' **mostrare** di una persona ([shownFor]), che passa solo da
 * [PeopleVisibility]. Un archivio chiuso (chiave distrutta, generazione cambiata: `IllegalStateException`) non e' un errore: "Persone non e'
 * attiva qui" (null). Mai nomi o id nei log (D37).
 */
internal class PeopleCore(
  private val archives: PeopleArchiveSource,
  private val cells: PeopleCells,
  val visibility: PeopleVisibility,
) {

  /** L'archivio con quello che se ne e' letto: le voci cambiano a ogni azione ([withRecords]), l'istantanea quando il custode pubblica. */
  class Loaded(val archive: FacesArchive, val grouping: GroupingState, val records: Map<PeopleKey, PeopleRecord>) {
    val lens: PeopleLens by lazy { PeopleLens(grouping, PeopleState.of(records.values)) }

    fun withRecords(records: Map<PeopleKey, PeopleRecord>): Loaded = Loaded(archive, grouping, records)

    override fun toString(): String = "Loaded(${grouping.persons.size} persone, ${records.size} voci)"
  }

  private val loaded = AtomicReference<Loaded?>(null)

  /** Sale a ogni [release]: una lettura iniziata prima non rimette in memoria cio' che e' stato appena buttato (R11). */
  private val epoch = AtomicLong(0)

  /**
   * Sale a ogni [replace] (un'azione ha scritto le sue voci): una lettura iniziata prima ha le voci di prima, e non deve rimpiazzare quelle appena scritte
   * (un "No" a una proposta, un nome, "Nascondi" varrebbero ancora **subito**, ma la lettura dopo li vedrebbe spariti fino alla prossima [reload]).
   */
  private val writes = AtomicLong(0)

  /** Tiene insieme "controllo e metto" di [reload] con [release] e [replace]: fra il controllo e il `set` non puo' passare un'azione o una cancellazione. */
  private val swap = Any()

  /**
   * R11 (correzioni A): butta cio' che si e' letto (voci `people` con i nomi, raggruppamento). Non prende nessun lucchetto di coroutine (la cancellazione locale lo chiama
   * mentre tiene il recinto, e una lettura che aspetta il recinto tiene il suo): la lettura dopo, se c'e' ancora un archivio, rilegge da capo.
   */
  fun release() = synchronized(swap) {
    epoch.incrementAndGet()
    loaded.set(null)
  }

  /**
   * Rilegge l'archivio. Null se non c'e' un archivio della generazione corrente o si e' chiuso mentre lo leggevamo. Se mentre leggeva un'azione ha scritto le sue
   * voci ([replace]), la lettura ha le voci di prima: non si mette in memoria e si rilegge (l'archivio ha gia' le voci nuove), senza perdere un'istantanea
   * arrivata nel frattempo. Dopo [MAX_READS] letture sempre superate da un'azione resta in memoria quello che l'azione ha messo.
   */
  suspend fun reload(): Loaded? {
    var reads = 0
    while (true) {
      val start = epoch.get()
      val before = writes.get()
      val archive = archives.current()
      if (archive == null) {
        loaded.set(null)
        return null
      }
      val read = try {
        Loaded(archive, archive.grouping(), archive.people())
      } catch (_: IllegalStateException) {
        loaded.set(null)
        return null
      }
      val outcome = synchronized(swap) {
        when {
          epoch.get() != start -> read
          writes.get() == before -> read.also { loaded.set(it) }
          ++reads >= MAX_READS -> loaded.get() ?: read
          else -> null
        }
      }
      if (outcome != null) return outcome
    }
  }

  /** Cio' che si e' letto l'ultima volta, senza rileggere (per le risposte sincrone, come `PeopleIndex.resolve`). */
  fun peek(): Loaded? = loaded.get()

  /** Cio' che si e' letto, se e' ancora dell'archivio corrente (un cambio di generazione rilegge da capo). */
  suspend fun current(): Loaded? {
    val now = archives.current() ?: return null.also { loaded.set(null) }
    val have = loaded.get()
    return if (have != null && have.archive === now) have else reload()
  }

  fun replace(old: Loaded, records: Map<PeopleKey, PeopleRecord>): Loaded = synchronized(swap) {
    writes.incrementAndGet()
    old.withRecords(records).also { loaded.set(it) }
  }

  /** Una persona come si mostra: le sue celle mostrabili, la copertina, e per ogni volto la prima cella che lo mostra. */
  class Shown(
    val id: PersonId,
    val name: String?,
    val hidden: Boolean,
    val cells: List<MediaId>,
    val faceCount: Int,
    val cover: FaceLocator?,
    val shownFaces: List<Pair<FaceLocator, MediaId>>,
  ) {
    val anyFace: Boolean get() = faceCount > 0

    fun card(): PersonCard = PersonCard(id, name, cells.size, cover)

    override fun toString(): String = "Shown(${cells.size} celle, nascosta=$hidden)"
  }

  /**
   * Cio' che si mostra di [roots] (radici delle persone), in **una** passata: i contenuti dei loro volti -> le celle che li contengono
   * ([PeopleCells]) -> quelle mostrabili ([PeopleVisibility.shown], filtro finale compreso). La copertina viene solo da un volto con una cella
   * mostrabile: prima quella scelta dall'utente se ancora buona, poi un volto **confermato**, poi il riquadro piu' grande (piu' pixel),
   * a parita' il localizzatore minore.
   */
  suspend fun shownFor(l: Loaded, roots: Collection<PersonId>): Map<PersonId, Shown> {
    val lens = l.lens
    val locators = roots.associateWith { lens.facesOf(it) }
    val keys = locators.values.flatMapTo(HashSet<ContentKey>()) { list -> list.map { it.contentKey } }
    val raw = if (keys.isEmpty()) emptyMap() else cells.cellsWith(keys)
    // B4: riconferma dal vivo l'appartenenza contenuto -> cella (mai autorizzare un volto da una mappa in cache di 30 s dopo uno split).
    val allCandidates = raw.values.flatMapTo(HashSet()) { it }
    val liveByCell = if (allCandidates.isEmpty()) emptyMap() else cells.liveKeysOf(allCandidates)
    val cellsByKey = if (liveByCell.isEmpty()) {
      emptyMap()
    } else {
      val verified = HashMap<ContentKey, Set<MediaId>>(raw.size)
      for ((key, candidates) in raw) {
        val kept = candidates.filterTo(HashSet()) { cell -> liveByCell[cell]?.contains(key) == true }
        if (kept.isNotEmpty()) verified[key] = kept
      }
      verified
    }
    val show = visibility.shown(cellsByKey.values.flatten().toSet())
    return roots.associateWith { id ->
      val mine = locators.getValue(id)
      val faceCells = mine.mapNotNull { face ->
        val cell = cellsByKey[face.contentKey].orEmpty().filter { it in show }.minByOrNull { it.value }
        cell?.let { face to it }
      }
      val shownCells = mine.flatMap { cellsByKey[it.contentKey].orEmpty() }.filter { it in show }.distinct().sortedBy { it.value }
      Shown(
        id = id,
        name = lens.people.names[id],
        hidden = id in lens.people.hidden,
        cells = shownCells,
        faceCount = mine.size,
        cover = coverOf(lens, id, faceCells.map { it.first }),
        shownFaces = faceCells,
      )
    }
  }

  private fun coverOf(lens: PeopleLens, id: PersonId, eligible: List<FaceLocator>): FaceLocator? {
    if (eligible.isEmpty()) return null
    lens.people.covers[id]?.let { chosen -> eligible.firstOrNull { it.matches(chosen) }?.let { return it } }
    return eligible.maxWithOrNull(
      compareBy<FaceLocator> { lens.isConfirmed(it) }.thenBy { area(it) }.thenByDescending { it.encode() },
    )
  }

  private fun area(face: FaceLocator): Long = (face.box.x1 - face.box.x0).toLong() * (face.box.y1 - face.box.y0).toLong()

  private companion object {
    /** Quante volte [reload] rilegge se un'azione scrive mentre legge (le azioni sono una per volta: la seconda lettura e' quasi sempre quella buona). */
    const val MAX_READS = 3
  }
}
