package dev.pampa.mycloudgallery.feature.viewer

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Quante decodifiche di immagini del viewer vanno insieme (E-V5), con **la pagina corrente davanti a tutte** (Cantiere 5A, Wave 2A).
 *
 * Come il semaforo di prima: al piu' [permits] caricamenti insieme, e una pagina nuova aspetta che quella annullata abbia finito davvero (un limite
 * per costruzione, non per fortuna). In piu':
 *  - **un posto e' della pagina corrente** ([reservedForCurrent]): finche' la corrente non sta caricando, le vicine precaricate (±1) ne usano al piu'
 *    `permits - reservedForCurrent`, cosi' la pagina su cui il dito si e' fermato non aspetta mai dietro due vicine lente; quando la corrente ha gia'
 *    il suo posto, le vicine usano gli altri (a regime: la corrente e le due vicine insieme);
 *  - **chi aspetta ed e' la corrente passa avanti** a chi aspetta ed e' una vicina. Se una vicina diventa la corrente mentre aspetta (il pager si
 *    ferma su di lei), [poke] le da' il posto riservato senza ricominciare il caricamento.
 *
 * Si usa dal thread principale (gli effetti delle pagine); il lucchetto c'e' per sicurezza, non per un uso da piu' thread.
 */
internal class ViewerLoadGate(
  val permits: Int = ViewerState.MAX_DECODES,
  private val reservedForCurrent: Int = 1,
) {

  init {
    require(permits > 0 && reservedForCurrent in 0 until permits) { "Posti non validi." }
  }

  private class Waiter(val urgent: () -> Boolean) {
    /** Completato con "preso come pagina corrente?" quando il posto arriva. */
    val ready = CompletableDeferred<Boolean>()

    /** Come e' stato dato il posto (col lucchetto, prima di completare [ready]). */
    var tookUrgent = false
  }

  private val lock = Any()
  private var inUse = 0

  /** Quanti dei posti in uso sono stati presi da una pagina corrente. */
  private var urgentInUse = 0
  private val waiters = ArrayList<Waiter>()

  /** I caricamenti in corso adesso. */
  val inFlight: Int get() = synchronized(lock) { inUse }

  /** Il massimo di caricamenti insieme osservato: non supera mai [permits]. */
  var maxInFlight: Int = 0
    private set

  /** Quanti aspettano un posto adesso. */
  val waiting: Int get() = synchronized(lock) { waiters.size }

  /**
   * Esegue [block] con un posto. [urgent] dice se chi chiede e' la pagina corrente; si rilegge a ogni posto che si libera (e a [poke]), quindi una
   * vicina che diventa la corrente mentre aspetta passa davanti.
   */
  suspend fun <T> withPermit(urgent: () -> Boolean = { false }, block: suspend () -> T): T {
    val tookUrgent = acquire(urgent)
    try {
      return block()
    } finally {
      release(tookUrgent)
    }
  }

  /** Il pager ha cambiato pagina: chi aspetta ed e' diventato la corrente puo' prendere il posto riservato. */
  fun poke() {
    val woken = synchronized(lock) { dispatchLocked() }
    woken.forEach { it.ready.complete(it.tookUrgent) }
  }

  /** Prende un posto; dice se l'ha preso come pagina corrente (per restituirlo allo stesso modo). */
  private suspend fun acquire(urgent: () -> Boolean): Boolean {
    val waiter: Waiter
    synchronized(lock) {
      val isUrgent = urgent()
      if (waiters.none { it.urgent() } && fits(isUrgent)) {
        take(isUrgent)
        return isUrgent
      }
      waiter = Waiter(urgent)
      waiters += waiter
    }
    try {
      return waiter.ready.await()
    } catch (cancelled: CancellationException) {
      // Se il posto e' gia' stato dato a questo caricamento (annullato proprio adesso), si restituisce: nessun posto si perde.
      val handedOver = synchronized(lock) { !waiters.remove(waiter) }
      if (handedOver) release(waiter.tookUrgent)
      throw cancelled
    }
  }

  private fun release(urgent: Boolean) {
    val woken = synchronized(lock) {
      inUse--
      if (urgent) urgentInUse--
      dispatchLocked()
    }
    woken.forEach { it.ready.complete(it.tookUrgent) }
  }

  /** Da' i posti liberi a chi aspetta: prima la corrente, poi le vicine nell'ordine di arrivo. Col lucchetto. */
  private fun dispatchLocked(): List<Waiter> {
    var woken: MutableList<Waiter>? = null
    while (true) {
      val next = waiters.firstOrNull { it.urgent() && fits(urgent = true) }
        ?: waiters.firstOrNull { !it.urgent() && fits(urgent = false) }
        ?: break
      waiters.remove(next)
      next.tookUrgent = next.urgent()
      take(next.tookUrgent)
      (woken ?: ArrayList<Waiter>().also { woken = it }).add(next)
    }
    return woken ?: emptyList()
  }

  /**
   * C'e' un posto? Per la corrente, uno qualunque. Per una vicina, uno che non sia quello riservato: il riservato e' libero finche' nessuna corrente
   * sta caricando, e torna disponibile alle vicine quando la corrente ha il suo.
   */
  private fun fits(urgent: Boolean): Boolean =
    if (urgent) inUse < permits else inUse < permits - (reservedForCurrent - urgentInUse).coerceAtLeast(0)

  private fun take(urgent: Boolean) {
    inUse++
    if (urgent) urgentInUse++
    if (inUse > maxInFlight) maxInFlight = inUse
  }
}
