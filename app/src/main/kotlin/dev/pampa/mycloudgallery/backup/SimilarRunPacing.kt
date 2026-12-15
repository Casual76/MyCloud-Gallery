package dev.pampa.mycloudgallery.backup

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Le fette del confronto delle copie simili. Wave A3 (P1-4): mentre l'app e' in uso ([inUse]: tocco, scorrimento, lease della UI) il confronto
 * si **ferma del tutto** (niente decodifiche ne' query sotto il dito) e riparte appena la mano si ferma, con fette da 30 s che la fetta stessa
 * interrompe al primo uso. Prima, fette da 1 s anche durante lo scorrimento, ognuna con il suo conteggio sulla libreria intera. Al piu' 600 s
 * di lavoro per giro (il resto al prossimo motivo); niente decodifiche nei primi secondi utili ([SimilarRunStart]).
 */
internal suspend fun runSimilarSlices(
  inUse: () -> Boolean,
  awaitStart: suspend () -> Unit,
  slice: suspend (Duration) -> Boolean,
) {
  awaitStart()
  var used = Duration.ZERO
  while (used < 600.seconds) {
    while (inUse()) delay(IN_USE_POLL_MS)
    val budget = minOf(30.seconds, 600.seconds - used)
    val started = TimeSource.Monotonic.markNow()
    if (!slice(budget)) return
    // Una fetta interrotta dall'uso costa il tempo che ha lavorato (almeno 1 s), non il budget intero: le interruzioni non chiudono il giro.
    used += maxOf(started.elapsedNow(), 1.seconds).coerceAtMost(budget)
  }
}

/** Ogni quanto si riguarda se la mano si e' fermata (il segnale della UI vale 800 ms dopo l'ultimo tocco). */
private const val IN_USE_POLL_MS = 250L

/** Il ritardo protegge soltanto il primo uso del processo, non le normali sincronizzazioni successive. */
internal class SimilarRunStart(private val firstDraw: suspend () -> Unit) {
  private val lock = Mutex()
  private var ready = false
  suspend fun await() = lock.withLock {
    if (!ready) {
      firstDraw()
      delay(10_000)
      ready = true
    }
  }
}
