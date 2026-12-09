package dev.pampa.mycloudgallery.core.search.index

import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/**
 * Wave 2C: la **cancellazione cooperativa** dei cicli lunghi della ricerca (mappa delle celle, candidati, punteggi, testo riportato alle celle, copertura:
 * centomila celle). Ogni [EVERY] giri si guarda se la ricerca e' stata annullata (una lettera nuova, la ricerca chiusa, un esempio messo in pausa): il
 * lavoro vecchio si ferma subito e lascia il processore e il database a quello nuovo. Sotto il lucchetto dell'indice in lettura non si sospende: si guarda
 * solo il [Job] (l'eccezione esce dal blocco e il lucchetto si libera nel suo `finally`). Senza [Job] (chi chiama fuori dalle coroutine) non fa niente.
 */
internal object CancelCheck {
  /** Ogni quanti giri: abbastanza raro da non pesare, abbastanza fitto da fermarsi in pochi decimi di millisecondo. */
  const val EVERY: Int = 1_024

  /** Al giro [i] (ogni [EVERY]) lancia `CancellationException` se [job] e' stato annullato. */
  fun every(job: Job?, i: Int) {
    if (job != null && (i and (EVERY - 1)) == 0) job.ensureActive()
  }

  /** Subito: fra una fase e l'altra. */
  fun now(job: Job?) {
    job?.ensureActive()
  }
}
