package dev.pampa.mycloudgallery.core.search.engine

import dev.pampa.mycloudgallery.core.library.contract.OrderedTimelineView
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.search.contract.SearchData
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * LA VISTA ORDINATA VIVA (E-Q13, D28): i risultati seguono l'istantanea della Libreria. A ogni istantanea nuova le due viste si
 * rifanno con gli stessi media **nello stesso ordine**, saltando quelli che l'istantanea non ha piu' (nascosti o eliminati altrove)
 * e, per sicurezza, quelli che il catalogo dice nascosti adesso (D29). Il viewer aperto su un risultato continua a scorrere la vista
 * nuova; la cella sparita non c'e' piu'.
 *
 * Wave 2C ([live]): in piu' la ricerca in vista **si rifa' da sola** quando arriva contenuto nuovo (media arrivati da un altro dispositivo o dal NAS,
 * testo letto e vettori nuovi nell'indice), senza che l'utente riscriva la domanda.
 */
object LiveResults {

  /** Quanta calma dopo l'ultimo arrivo prima di rifare la ricerca: una raffica (un lotto del backup, un giro della replica) ne fa una sola. */
  const val QUIET_MILLIS: Long = 900

  /** Al piu' tanto dopo il primo arrivo la ricerca si rifa' comunque, anche se gli arrivi non smettono (una sincronizzazione lunga). */
  const val MAX_WAIT_MILLIS: Long = 4_000

  fun follow(results: SearchResults, data: SearchData): Flow<SearchResults> {
    val confident = ids(results.confident)
    val likely = ids(results.likely)
    return data.snapshot.filterNotNull().distinctUntilChanged { a, b -> a === b }.map { snapshot ->
      if (snapshot === results.confident.snapshot) return@map results
      val hidden = data.hidden(confident + likely)
      results.copy(confident = rebuild(snapshot, confident, hidden), likely = rebuild(snapshot, likely, hidden))
    }
  }

  /**
   * Come [follow], per **una** vista ordinata: la lista che il viewer scorre quando si apre un risultato di Cerca (CE-4, E-Q13). A ogni istantanea nuova
   * la vista si rifa' con gli stessi media nello stesso ordine, senza quelli usciti dall'istantanea o nascosti adesso: il viewer aperto non li mostra piu'.
   */
  fun followView(view: OrderedTimelineView, data: SearchData): Flow<OrderedTimelineView> {
    val ids = ids(view)
    return data.snapshot.filterNotNull().distinctUntilChanged { a, b -> a === b }.map { snapshot ->
      if (snapshot === view.snapshot) return@map view
      rebuild(snapshot, ids, data.hidden(ids))
    }
  }

  /**
   * Wave 2C — LA RICERCA VIVA FRA I DISPOSITIVI. Tutto cio' che fa [follow] (nascosti ed eliminati escono subito a ogni istantanea) e in piu', quando
   * arriva contenuto nuovo, la ricerca **si rifa' da sola** con [rerun]:
   *  - un'istantanea della Libreria con una sequenza nuova (media arrivati dal backup, dal NAS, da un altro dispositivo; luoghi e tipi appena calcolati);
   *  - [SearchData.contentVersion] cresciuta (vettori e testo letto arrivati dalla replica o dal calcolo di qui, la riconciliazione del testo finita).
   *
   * Gli arrivi si **accorpano** ([coalesced]): una raffica fa una ricerca sola, [quietMillis] dopo l'ultimo arrivo e mai oltre [maxWaitMillis] dopo il primo;
   * una ricerca rifatta ancora in corso si annulla se ne serve una piu' nuova. Una risposta con gli stessi media nello stesso ordine, gli stessi chip, le
   * stesse note e la stessa copertura **non si emette** ([sameContent]): niente ricomposizioni quando non e' cambiato niente, e nessun giro a vuoto (la
   * ricerca non scrive niente che la faccia ripartire). Un [rerun] che fallisce (null o un errore) lascia in vista cio' che c'era.
   *
   * **Nascosti mai** (D29): anche la risposta rifatta passa dal filtro finale e dall'istantanea di adesso prima di uscire ([vet]).
   *
   * [since] e' la [SearchData.contentVersion] letta **prima** della ricerca da cui vengono [results]: un arrivo durante quella ricerca non va perso (null:
   * quella di adesso).
   */
  fun live(
    results: SearchResults,
    data: SearchData,
    since: Long? = null,
    quietMillis: Long = QUIET_MILLIS,
    maxWaitMillis: Long = MAX_WAIT_MILLIS,
    rerun: suspend () -> SearchResults?,
  ): Flow<SearchResults> = channelFlow {
    val lock = Mutex()
    var current = results
    // 1) La vista segue l'istantanea: un nascosto o un eliminato altrove esce subito (E-Q13), senza aspettare la calma.
    launch {
      data.snapshot.filterNotNull().distinctUntilChanged { a, b -> a === b }.collect { snapshot ->
        lock.withLock {
          if (snapshot === current.confident.snapshot) return@withLock
          val next = vet(current, snapshot, data)
          current = next
          send(next)
        }
      }
    }
    // 2) Il contenuto nuovo rifa' la ricerca, accorpato; l'ultima arrivata vince.
    launch {
      arrivals(data, results.confident.snapshot, since).coalesced(quietMillis, maxWaitMillis).collectLatest {
        val fresh = try {
          rerun()
        } catch (e: CancellationException) {
          // Annullata davvero (un arrivo piu' nuovo, la ricerca chiusa): si esce. Una cancellazione del motore mentre siamo vivi e' un guasto.
          currentCoroutineContext().ensureActive()
          null
        } catch (e: Exception) {
          null
        } ?: return@collectLatest
        lock.withLock {
          val vetted = vet(fresh, data.snapshot.value ?: fresh.confident.snapshot, data)
          if (sameContent(current, vetted)) return@withLock
          current = vetted
          send(vetted)
        }
      }
    }
  }

  /**
   * Lo stesso contenuto in vista: gli stessi media nello stesso ordine (anche su due istantanee diverse), gli stessi chip, note, copertura e ordine.
   * Due risposte cosi' disegnano la stessa griglia: la seconda non si pubblica.
   */
  fun sameContent(a: SearchResults, b: SearchResults): Boolean {
    if (a === b) return true
    return a.chips == b.chips && a.notices == b.notices && a.coverage == b.coverage && a.order == b.order && a.freeText == b.freeText &&
      sameIds(a.confident, b.confident) && sameIds(a.likely, b.likely)
  }

  private fun sameIds(a: OrderedTimelineView, b: OrderedTimelineView): Boolean {
    if (a === b) return true
    if (a.size != b.size) return false
    if (a.snapshot === b.snapshot) {
      for (i in 0 until a.size) if (a.snapshotIndex(i) != b.snapshotIndex(i)) return false
      return true
    }
    for (i in 0 until a.size) if (a.snapshot.idAt(a.snapshotIndex(i)) != b.snapshot.idAt(b.snapshotIndex(i))) return false
    return true
  }

  /**
   * Il filtro finale (D29) di una risposta prima di mostrarla: i suoi media sull'istantanea [snapshot], senza quelli nascosti adesso. Se l'istantanea e'
   * la stessa e non c'e' niente di nascosto, la risposta resta quella (stesso oggetto).
   */
  private suspend fun vet(results: SearchResults, snapshot: TimelineSnapshot, data: SearchData): SearchResults {
    val confident = ids(results.confident)
    val likely = ids(results.likely)
    val all = confident + likely
    val hidden = if (all.isEmpty()) emptySet() else data.hidden(all)
    if (snapshot === results.confident.snapshot && snapshot === results.likely.snapshot && hidden.isEmpty()) return results
    return results.copy(confident = rebuild(snapshot, confident, hidden), likely = rebuild(snapshot, likely, hidden))
  }

  /**
   * Gli arrivi che possono cambiare i risultati: un'istantanea con una sequenza diversa da quella di [base] (i risultati), o il contenuto cercabile
   * cresciuto oltre [since]. Solo segnali: nessun dato.
   */
  private fun arrivals(data: SearchData, base: TimelineSnapshot, since: Long?): Flow<Unit> {
    val start = since ?: data.contentVersion.value
    val snapshots = data.snapshot.filterNotNull()
      .filter { it !== base && it.seq != base.seq }
      .distinctUntilChanged { a, b -> a.seq == b.seq }
      .map { }
    val content = data.contentVersion.filter { it != start }.distinctUntilChanged().map { }
    return merge(snapshots, content)
  }

  /**
   * Accorpa gli arrivi: al primo si aspetta [quietMillis] di calma; ogni arrivo nel frattempo fa aspettare di nuovo, ma mai oltre [maxWaitMillis] dal
   * primo (un tetto vero, misurato da un'attesa a parte). Poi un segnale solo. Il tempo e' quello delle coroutine (virtuale nei test): nessun orologio.
   */
  internal fun <T> Flow<T>.coalesced(quietMillis: Long, maxWaitMillis: Long): Flow<Unit> {
    val upstream = this
    return channelFlow {
      val ticks = Channel<Unit>(Channel.CONFLATED)
      launch {
        upstream.collect { ticks.send(Unit) }
        ticks.close()
      }
      // Un arrivo (il primo di una raffica): da qui si contano la calma e il tetto.
      while (ticks.receiveCatching().isSuccess) {
        coroutineScope {
          val deadline = launch { delay(maxOf(maxWaitMillis, quietMillis)) }
          while (true) {
            // Vero: un altro arrivo (si aspetta di nuovo la calma); falso: il tetto o la fine; null: calma per tutto il passo.
            val more = withTimeoutOrNull(quietMillis) {
              select<Boolean> {
                ticks.onReceiveCatching { it.isSuccess }
                deadline.onJoin { false }
              }
            }
            if (more != true || !deadline.isActive) break
          }
          deadline.cancel()
        }
        send(Unit)
      }
    }
  }

  private fun ids(view: OrderedTimelineView): List<MediaId> = (0 until view.size).map { view.snapshot.idAt(view.snapshotIndex(it)) }

  private fun rebuild(snapshot: TimelineSnapshot, ids: List<MediaId>, hidden: Set<MediaId>): OrderedTimelineView =
    IndexOrderedTimelineView.of(snapshot, ids.filter { it !in hidden })
}
