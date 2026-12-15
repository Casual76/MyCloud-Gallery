package dev.pampa.mycloudgallery.feature.memories.ui

import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.OrderedTimelineView
import dev.pampa.mycloudgallery.core.memories.contract.Memories
import dev.pampa.mycloudgallery.core.memories.contract.Memory
import dev.pampa.mycloudgallery.core.memories.contract.MemoryCard
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * **Il filtro finale dei Nascosti** delle superfici dei ricordi (docs/fase9-progetto.md D31, E-H8, §2.11): subito prima di mostrare, ogni
 * superficie chiede ancora ai nascosti ([HiddenMask]) quali dei suoi media non si possono vedere, anche se il servizio dei ricordi li ha gia'
 * tolti dallo scaffale e dalla vista: un media nascosto un attimo fa non deve comparire in sezione, pagina, "Tutti i ricordi", presentazione o
 * copertina. **Fallisce chiuso**: un guasto della lettura vale "tutti nascosti" (`HiddenMask.hiddenAmong`).
 *
 * **La maschera c'e' sempre** (R3, 31/10): [mask] non e' opzionale. Prima, senza il legame di `:app`, il filtro non faceva niente e nessuna prova lo vedeva; ora
 * `MemoriesDependencies` la chiede a Hilt senza `Optional` e la mancanza e' un errore di compilazione di `:app`. Chi prova una superficie senza nascosti passa una
 * maschera che non nasconde niente, in modo che si veda.
 *
 * E' **l'unico file** di questo modulo che nomina il contratto dei nascosti: le superfici passano tutte da qui (`HiddenSurfaces`, riga `MEMORIES`).
 */
class FinalFilter(
  private val mask: HiddenMask,
  /**
   * Wave A4: dove gira [refine] (le viste di tutte le voci e l'unione dei loro media): `Dispatchers.Default` nelle superfici vere, mai il thread principale.
   * Vuoto (di serie, i test): il dispatcher di chi chiama.
   */
  private val compute: CoroutineContext = EmptyCoroutineContext,
) {

  /** Quali di [ids] sono nascosti adesso. */
  suspend fun hiddenAmong(ids: Collection<MediaId>): Set<MediaId> {
    if (ids.isEmpty()) return emptySet()
    return mask.hiddenAmong(ids)
  }

  /** Gli id di [view] che si possono mostrare adesso, nell'ordine della vista. */
  suspend fun shown(view: OrderedTimelineView): List<MediaId> {
    val all = idsOf(view)
    val hidden = hiddenAmong(all)
    return if (hidden.isEmpty()) all else all.filter { it !in hidden }
  }

  private fun idsOf(view: OrderedTimelineView): List<MediaId> {
    val all = ArrayList<MediaId>(view.size)
    for (at in 0 until view.size) all += view.snapshot.idAt(view.snapshotIndex(at))
    return all
  }

  /**
   * Le [cards] com'erano nello scaffale, con la copertina e il conto rifatti sui media che si possono mostrare adesso: una voce che resta sotto
   * [Memory.MIN_MEMBERS] elementi, o che il servizio non conosce piu', non c'e'.
   *
   * **Senza l'istantanea della Libreria si aspetta** (RP-2, 31/10): `Memories.memory` non emette finche' la Libreria non e' stata letta, e `null` vuol dire solo
   * "non c'e' piu'". Prima l'attesa aveva un tetto di 2 secondi e, scaduto, buttava la voce: con la Libreria in ritardo ogni voce usciva e la sezione diceva "I ricordi
   * arrivano quando ci sono abbastanza foto" con lo scaffale pieno. Ora non si butta niente per un "non lo so": la superficie tiene lo scaffale com'e' nel file (solo
   * titoli e conti, nessuna miniatura) e il risultato arriva appena la Libreria e' pronta; chi chiama lo annulla se lo scaffale cambia.
   *
   * Wave 2C, **un filtro solo per tutto lo scaffale**: prima si leggono le viste di tutte le voci, poi **una** domanda ai nascosti con l'unione dei loro media
   * (un media che sta in tre ricordi si chiede una volta), invece di una domanda per voce. Le regole restano quelle di sempre (D31, E-H8): la domanda e'
   * fatta dopo aver letto tutte le viste (quindi non e' piu' vecchia di prima per nessuna voce), un media nascosto esce da ogni voce che lo contiene, e
   * il filtro **fallisce chiuso** come prima (un guasto della maschera vale "tutti nascosti": nessuna voce, mai una foto nascosta).
   *
   * WA-Fix-1 (B3): due superfici che filtrano lo stesso scaffale insieme condividono solo la lettura delle viste ([sharedViews]); la domanda ai nascosti la fa
   * ciascuna per se', dopo, e ciascuna costruisce le sue voci.
   */
  suspend fun refine(memories: Memories, cards: List<MemoryCard>): List<MemoryCard> {
    if (cards.isEmpty()) return emptyList()
    val views = sharedViews(memories, cards)
    if (views.entries.isEmpty()) return emptyList()
    // WA-Fix-1 (B3): la domanda ai nascosti e' **di ciascuno** e fatta adesso, dopo aver avuto le viste: mai un esito condiviso con un altro
    // chiamante, mai uno nato prima che questo chiamante arrivasse (un media nascosto mentre l'altro filtrava non passa da qui).
    return withContext(compute) { cardsOf(views) }
  }

  /**
   * Wave A4 + WA-Fix-1 (B3), **le viste condivise fra le superfici**: la sezione delle Raccolte e "Tutti i ricordi" rifiltrano lo stesso scaffale nello stesso
   * istante (la stessa emissione di `Memories.shelf`); chi arriva mentre l'altro sta gia' leggendo le viste delle stesse voci aspetta quella lettura invece di
   * rifarla. Si condividono **solo** le viste e l'unione dei loro media (mai la risposta dei nascosti, che ciascuno chiede per se' dopo) e solo una lettura **in
   * corso**: finita (bene, male o annullata) esce subito dall'elenco, cosi' chi arriva dopo rilegge tutto.
   */
  private suspend fun sharedViews(memories: Memories, cards: List<MemoryCard>): Views {
    val key = RefineKey(mask, memories, cards)
    val dispatcher = compute[ContinuationInterceptor] ?: currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
    val flight = synchronized(flights) {
      val running = flights[key]?.takeIf { !it.job.isCompleted && !it.job.isCancelled }
      val chosen = running ?: Flight(shared.async(dispatcher, start = CoroutineStart.LAZY) { readViews(memories, cards) }).also { created ->
        flights[key] = created
        // Finita, fallita o annullata: fuori subito (per identita': un volo nuovo con la stessa chiave non si tocca).
        created.job.invokeOnCompletion { synchronized(flights) { if (flights[key] === created) flights.remove(key) } }
      }
      chosen.waiters++
      chosen
    }
    try {
      return flight.job.await()
    } finally {
      synchronized(flights) {
        flight.waiters--
        if (flight.waiters == 0) {
          if (flights[key] === flight) flights.remove(key)
          // L'ultimo che aspettava se n'e' andato (lo scaffale e' cambiato di nuovo): la lettura a meta' non serve a nessuno.
          if (!flight.job.isCompleted) flight.job.cancel()
        }
      }
    }
  }

  private suspend fun readViews(memories: Memories, cards: List<MemoryCard>): Views {
    val entries = ArrayList<Pair<MemoryCard, List<MediaId>>>(cards.size)
    for (card in cards) {
      val view = memories.memory(card.id).firstOrNull()?.view ?: continue
      entries += card to idsOf(view)
    }
    val union = LinkedHashSet<MediaId>()
    for ((_, ids) in entries) union.addAll(ids)
    return Views(entries, union)
  }

  /** Le voci di questo chiamante: **una** domanda ai nascosti adesso, con l'unione dei media di tutte le viste. */
  private suspend fun cardsOf(views: Views): List<MemoryCard> {
    val hidden = hiddenAmong(views.union)
    val out = ArrayList<MemoryCard>(views.entries.size)
    for ((card, ids) in views.entries) {
      val shown = if (hidden.isEmpty()) ids else ids.filter { it !in hidden }
      if (shown.size < Memory.MIN_MEMBERS) continue
      out += card.copy(cover = if (card.cover in shown) card.cover else shown.first(), count = shown.size)
    }
    return out
  }

  /** Le viste lette delle voci (nell'ordine dello scaffale) e l'unione dei loro media: dati della Libreria, mai la risposta dei nascosti. */
  private class Views(val entries: List<Pair<MemoryCard, List<MediaId>>>, val union: Set<MediaId>)

  /** Lo stesso filtro: stessa maschera e stesso servizio (per identita'), stesse voci (per valore). */
  private class RefineKey(val mask: HiddenMask, val memories: Memories, val cards: List<MemoryCard>) {
    override fun equals(other: Any?): Boolean = other is RefineKey && other.mask === mask && other.memories === memories && other.cards == cards

    override fun hashCode(): Int = (System.identityHashCode(mask) * 31 + System.identityHashCode(memories)) * 31 + cards.hashCode()
  }

  /** Una lettura delle viste in corso e quanti la aspettano. */
  private class Flight(val job: Deferred<Views>) {
    var waiters: Int = 0
  }

  private companion object {
    /**
     * Le letture delle viste in corso, condivise fra le istanze (la sezione delle Raccolte ne ha una sua, le schermate dei ricordi un'altra). Mai una lettura
     * finita, mai una risposta dei nascosti.
     */
    val flights = HashMap<RefineKey, Flight>()

    /** Lo scope dei filtri condivisi: un guasto resta nel suo `Deferred` (lo rilancia a chi aspetta), non tocca gli altri. */
    val shared = CoroutineScope(SupervisorJob())
  }
}
