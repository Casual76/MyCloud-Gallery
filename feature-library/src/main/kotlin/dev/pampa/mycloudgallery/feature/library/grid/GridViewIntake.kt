package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.runtime.snapshotFlow
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.keepsSelectionOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fase H (D3): **come la griglia riceve le viste nuove** del catalogo. Al primo avvio la lettura del telefono e del NAS ne produce a raffica, e
 * ognuna costa alla griglia i quattro layout (100 mila righe ciascuno, fuori dal thread principale) e, prima di H3, un `requestScrollToItem` che
 * fermava lo slancio (vedi [MediaGridState.holdsDataChange]).
 *
 * Solo gli input dei layout si **dosano**. Le autorizzazioni seguono ogni arrivo. Per il layout, a griglia ferma entrano subito, come prima; mentre la griglia si muove (dito, slancio, scorrimento rapido, pinch) ne entra al piu' una ogni
 * [doseMillis], sempre l'ultima arrivata (le intermedie non servono a nessuno). Appena la griglia si ferma entra l'ultima. Chi produce i dati non
 * cambia (e' di HR): cambia solo quanto spesso la griglia li prende.
 *
 * @param now l'orologio in millisecondi (monotono): i test passano quello del loro orologio virtuale.
 */
suspend fun MediaGridState.followViews(
  views: Flow<TimelineView>,
  doseMillis: Long = ViewDoseWhileScrollingMillis,
  now: () -> Long = { System.nanoTime() / NanosPerMilli },
) {
  // La vista che la griglia ha gia' conta come appena entrata: una raffica che comincia mentre si scorre aspetta la sua dose.
  var lastApplied = now()
  views.map { next ->
    val shown = shownView
    // Prima della consegna e della dose: size inizializza la mappa del filtro, viewIndexOf anche la tabella degli id.
    // La preparazione precede collectLatest: una raffica non annulla di continuo una revoca in preparazione.
    val keepsShown = next !== authorizedView && withContext(intakeDispatcher) {
      if (next.size > 0) next.viewIndexOf(next.snapshot.idAt(next.snapshotIndex(0)))
      else if (next.snapshot.size > 0) next.snapshot.indexOf(next.snapshot.idAt(0))
      next.keepsSelectionOf(shown)
    }
    next to shown.takeIf { keepsShown }
  }.collectLatest { (next, covered) ->
    // Anche un ritorno alla stessa vista può annullare una revoca arrivata durante la dose.
    authorize(next, covered)
    if (next === view) return@collectLatest
    // Wave A1: "si muove" e' [MediaGridState.inMotion] (dito, slancio, scorrimento rapido, pinch), non solo lo scorrimento della lista: anche
    // la maniglia dello scorrimento rapido e il pinch dosano le viste.
    if (inMotion) {
      // La scadenza e' fissa (dall'ultima vista entrata), non ricomincia a ogni vista nuova: durante una raffica ne entra comunque una ogni tanto.
      val wait = doseMillis - (now() - lastApplied)
      if (wait > 0) withTimeoutOrNull(wait) { snapshotFlow { inMotion }.first { !it } }
    }
    view = next
    lastApplied = now()
  }
}

/** Mentre si scorre entra al piu' una vista nuova ogni tanto (il layout si prepara; lo scambio sullo schermo aspetta comunque la griglia ferma). */
const val ViewDoseWhileScrollingMillis: Long = 1_000L

private const val NanosPerMilli = 1_000_000L
