package dev.pampa.mycloudgallery.feature.backup.free

import dev.pampa.mycloudgallery.core.backup.contract.FreeSpace
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceBlock
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpacePlan
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmation
import dev.pampa.mycloudgallery.core.backup.contract.TrashOutcome
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

// Cantiere 4 (decisioni A2 e A3 di Alessio): "SOLO DAL TELEFONO" IN UN PASSO. Dal viewer o dalla selezione, per media gia' al sicuro sul NAS, il
// foglio di "Elimina solo dal telefono" toglie la copia del telefono **direttamente**: un tocco sul foglio (la conferma, con l'avviso forte C13) e
// poi il dialogo di sistema del cestino di Android (nessuno, con "Gestione dei contenuti multimediali" concessa). Prima si rimbalzava sulla pagina
// intera "Libera spazio": riepilogo, foglio, verifica, "Libera ora", dialogo (6 tocchi).
//
// **Niente cambia nella sicurezza**: e' lo stesso giro del servizio (`FreeSpace`), nello stesso ordine del §2.5: la conferma legata al piano, il
// guardiano, la verifica del giro (A2: timbri in blocco per cartella, rilettura solo dove serve), il controllo finale di ogni lotto e il dialogo
// di sistema. Qui si fa solo girare il giro dall'inizio alla fine, come `FreeSpaceFlow` (che resta per la pagina).

/**
 * Il giro di "Libera spazio" per un piano gia' confermato, dall'inizio alla fine: verifica a tappe di [stepBudget], poi ogni lotto al dialogo
 * di sistema ([RemoveDialog]) e la sua risposta al servizio. Restituisce il giro com'e' alla fine (finito, rifiutato, fermo con il motivo).
 */
internal class QuickFree(
  private val service: FreeSpace,
  private val stepBudget: Duration = 20.seconds,
  private val stillPause: Duration = 1.seconds,
) {

  suspend fun run(plan: FreeSpacePlan, confirmation: PhoneConfirmation, dialog: RemoveDialog): FreeSpaceRun {
    var run = service.verify(plan, confirmation, stepBudget)
    while (run.isWorking) {
      val next = service.resume(run, stepBudget)
      // LS-5: il servizio che restituisce il giro identico non fa niente (null-object): fermo, "non disponibile".
      if (next === run) return run.copy(state = FreeSpaceRunState.BLOCKED, blocked = FreeSpaceBlock.NOT_AVAILABLE)
      // Uguale ma nuovo: il guardiano aspetta il turno del backup (LS-8). Si riprova dopo una pausa, mai a vuoto.
      if (next == run) delay(stillPause)
      run = next
    }
    while (run.state == FreeSpaceRunState.READY) {
      // Il servizio ricontrolla il timbro di ogni copia e la riga del telefono subito prima del dialogo (L39).
      val batch = service.nextBatch(run) ?: return service.resume(run, Duration.ZERO)
      val answer = dialog.ask(batch)
      val outcome = when (answer) {
        DialogAnswer.ALLOWED -> TrashOutcome.Confirmed(batch.items.mapTo(LinkedHashSet()) { it.phone })
        DialogAnswer.REFUSED -> TrashOutcome.Refused
        // Nessun dialogo e' comparso: il lotto era gia' consegnato, quindi decide la prova del telefono, mai un'ipotesi.
        DialogAnswer.NOT_AVAILABLE -> TrashOutcome.Unknown
      }
      run = service.recordOutcome(batch, outcome)
      if (answer == DialogAnswer.NOT_AVAILABLE) return run
    }
    return run
  }

  private val FreeSpaceRun.isWorking: Boolean get() = state == FreeSpaceRunState.GUARDING || state == FreeSpaceRunState.VERIFYING
}
