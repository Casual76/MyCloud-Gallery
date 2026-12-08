package dev.pampa.mycloudgallery.core.nasmedia.contract

import dev.pampa.mycloudgallery.core.model.FreezeReason
import kotlinx.coroutines.flow.StateFlow

// Il CONGELAMENTO per cambiamenti di massa (docs/fase4-progetto.md D10 con la risposta Q6 dell'utente, §2.3; C11 di
// docs/sicurezza.md; E-S11, prova F9). Tipi e soglie di P0; `MassChangeGuard.judge` e la persistenza di P5.

/**
 * Le soglie di D10, **riviste il 08/12/2026 sul feedback reale di Alessio** (docs/decisioni.md, "Freeze anti-disastro, mai anti-famiglia"). Due
 * famiglie di segnali, con soglie distinte:
 *
 * - **distruttivi** ("non piu' media", es. rinominati in `.locked`, e "cambiati": ransomware o corruzione di massa): guardia robusta,
 *   `max(50, 10% dei file presenti)` ([threshold]); sulle share piccole (da [SMALL_MIN_PRESENT] a [SMALL_SHARE] file presenti) basta il
 *   [SMALL_PERCENT]% ([effectiveThreshold]). Sono gli **unici** che possono fermare anche il backup;
 * - **spariti** (foto eliminate dal NAS): soglia **anti-disastro** ([vanishedThreshold]), cioe' un mount SMB vuoto o rotto o una
 *   cancellazione catastrofica, **mai** le pulizie normali della famiglia: sulle share piccole solo se sparisce almeno il
 *   [VANISHED_SMALL_PERCENT]% (con almeno [VANISHED_SMALL_MIN_PRESENT] file presenti); sulle altre solo se spariscono almeno
 *   `max(200, 25% dei file presenti)` in **un solo giro** (e comunque mai piu' del 90%: una share svuotata congela sempre).
 */
object MassChangeRule {
  /** Distruttivi: il minimo assoluto della soglia. */
  const val MIN_COUNT: Int = 50

  /** Distruttivi: la percentuale dei file presenti (arrotondata per eccesso). */
  const val MIN_PERCENT: Int = 10

  /**
   * R9 della revisione 4A: le share **piccole** (meno di [SMALL_SHARE] file presenti) congelano anche con la sola regola
   * percentuale, [SMALL_PERCENT] dei file, purche' abbiano almeno [SMALL_MIN_PRESENT] file presenti (sotto i 10 file non si congela
   * per due foto ritoccate).
   */
  const val SMALL_SHARE: Int = 100
  const val SMALL_PERCENT: Int = 50
  const val SMALL_MIN_PRESENT: Int = 10

  /** Spariti, share medie e grandi: il minimo assoluto in un solo giro. */
  const val VANISHED_MIN_COUNT: Int = 200

  /** Spariti, share medie e grandi: la percentuale dei file presenti in un solo giro. */
  const val VANISHED_PERCENT: Int = 25

  /** Spariti, share piccole: la parte della share che deve sparire (un mount vuoto o rotto), e il tetto della soglia per tutte. */
  const val VANISHED_SMALL_PERCENT: Int = 90

  /** Spariti: sotto questi file presenti una sparizione non congela mai. */
  const val VANISHED_SMALL_MIN_PRESENT: Int = 10

  /** "Mai": la soglia che nessun conteggio raggiunge. */
  const val NEVER: Int = Int.MAX_VALUE

  /**
   * R9: la finestra di piu' giri in cui i conteggi **distruttivi** si sommano (ora del NAS): 7 giorni. Gli spariti **non** si sommano
   * (08/12/2026): le pulizie di una settimana fatte da piu' familiari non fanno un disastro.
   */
  const val WINDOW_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

  private fun percentOf(knownPresent: Int, percent: Int): Long = (knownPresent.toLong() * percent + 99) / 100

  /** La soglia distruttiva di base per una share con [knownPresent] file presenti: `max(50, 10%)`, arrotondata per eccesso. */
  fun threshold(knownPresent: Int): Int {
    require(knownPresent >= 0) { "Conteggio negativo." }
    return maxOf(MIN_COUNT.toLong(), percentOf(knownPresent, MIN_PERCENT)).toInt()
  }

  /** La soglia distruttiva che vale davvero ("non piu' media", "cambiati"): [threshold], o il 50% delle share piccole se e' piu' basso (R9). */
  fun effectiveThreshold(knownPresent: Int): Int {
    val base = threshold(knownPresent)
    if (knownPresent < SMALL_MIN_PRESENT || knownPresent >= SMALL_SHARE) return base
    return minOf(base.toLong(), percentOf(knownPresent, SMALL_PERCENT)).toInt()
  }

  /** Il nome esplicito di [effectiveThreshold]: la soglia di "non piu' media" e "cambiati". */
  fun destructiveThreshold(knownPresent: Int): Int = effectiveThreshold(knownPresent)

  /**
   * La soglia **anti-disastro** degli spariti in un solo giro, o [NEVER]:
   * - meno di [VANISHED_SMALL_MIN_PRESENT] file presenti: mai;
   * - share piccola (meno di [SMALL_SHARE]): il [VANISHED_SMALL_PERCENT]% dei file (mount vuoto o rotto);
   * - altrimenti `max(200, 25%)`, ma mai oltre il [VANISHED_SMALL_PERCENT]% (una share da 150 file svuotata congela comunque).
   */
  fun vanishedThreshold(knownPresent: Int): Int {
    require(knownPresent >= 0) { "Conteggio negativo." }
    if (knownPresent < VANISHED_SMALL_MIN_PRESENT) return NEVER
    val emptied = percentOf(knownPresent, VANISHED_SMALL_PERCENT)
    if (knownPresent < SMALL_SHARE) return emptied.toInt()
    val disaster = maxOf(VANISHED_MIN_COUNT.toLong(), percentOf(knownPresent, VANISHED_PERCENT))
    return minOf(disaster, emptied).toInt()
  }
}

/**
 * La finestra di piu' giri del congelamento (R9 della revisione 4A): da [startNasMillis] (ora del NAS, inizio del primo giro
 * contato) si sommano cambiati e "non piu' media" dei giri completi accettati, e si giudicano contro la soglia di
 * [knownPresent] (i file presenti all'inizio). Dura [MassChangeRule.WINDOW_MILLIS]: 49 file cifrati a giro non restano piu' sotto la
 * soglia per sempre. [vanished] resta nel formato salvato ma **non si somma piu'** (08/12/2026): gli spariti si giudicano giro per giro
 * (la scansione lo scrive a zero).
 */
data class ScanWindow(
  val startNasMillis: Long,
  val knownPresent: Int,
  val vanished: Int,
  val changed: Int,
  val notMedia: Int,
) {
  init {
    require(knownPresent >= 0 && vanished >= 0 && changed >= 0 && notMedia >= 0) { "Conteggi negativi." }
  }
}

/** I conteggi di un giro, confrontati con cio' che il catalogo sapeva prima. */
data class ScanDiff(val knownPresent: Int, val vanished: Int, val changed: Int, val notMedia: Int) {
  init {
    require(knownPresent >= 0 && vanished >= 0 && changed >= 0 && notMedia >= 0) { "Conteggi negativi." }
  }
}

/** Una share congelata: perche' (il conteggio piu' grave), da quando (ora del NAS) e i numeri visti. */
data class Freeze(
  val reason: FreezeReason,
  val sinceNasMillis: Long,
  val diff: ScanDiff,
)

/**
 * Il numero che l'utente vede nel dialogo di sblocco e che il tasto "Si', tutto a posto — riprendi" rimanda indietro (la conferma di D10):
 * il conteggio della ragione del congelamento.
 */
val Freeze.headlineCount: Int
  get() = when (reason) {
    FreezeReason.VANISHED -> diff.vanished
    FreezeReason.CHANGED -> diff.changed
    FreezeReason.NOT_MEDIA -> diff.notMedia
  }

/**
 * Il congelamento ferma anche il **backup**? Solo per un segnale distruttivo (08/12/2026): il backup aggiunge copie nuove nella cartella
 * privata e non cancella niente sul NAS, quindi file spariti (foto eliminate da un familiare, un mount vuoto) non sono un motivo per non
 * salvare le foto nuove. "Non piu' media" e "cambiati" (ransomware) lo fermano.
 */
val FreezeReason.stopsBackup: Boolean
  get() = this != FreezeReason.VANISHED

/** Il giudizio su un giro. */
sealed interface FreezeVerdict {
  data object Proceed : FreezeVerdict

  data class Freeze(val reason: FreezeReason, val diff: ScanDiff) : FreezeVerdict
}

/**
 * Il gesto dell'utente che scongela (D10): "Si', tutto a posto — riprendi" (prima "Ho controllato, continua"). Porta il conteggio
 * **mostrato** nel dialogo (08/12/2026: l'utente non lo riscrive piu' a mano; lo passa il tasto del dialogo che lo ha mostrato), cosi' un
 * congelamento cambiato nel frattempo non si scongela con il numero di quello vecchio. Si costruisce solo dalla UI (P11); un dato letto
 * dal NAS non scongela mai.
 */
data class UserGesture(val confirmedCount: Int)

/**
 * Lo stato di congelamento di una share (salvato nel catalogo, P2 e P5). Lo leggono: il pubblicatore dell'indice
 * (`IndexWriteGate` composto da :app, D10: nessuna scrittura automatica sul NAS), i lavori (`WaitReason.Frozen`, P9),
 * la Libreria (`LibraryNasStatus.Frozen`, P7) e la Diagnostica, che lo mette in evidenza; l'avviso va nel **riepilogo
 * giornaliero** (Q6, non una notifica a se').
 *
 * Si scongela solo con [release] e un [UserGesture] il cui conteggio coincide con quello del congelamento, oppure da
 * solo quando una scansione completa torna sotto le soglie.
 */
interface FreezeState {
  val frozen: StateFlow<Freeze?>

  /** Vero se ha scongelato (gesto valido e share congelata). */
  suspend fun release(gesture: UserGesture): Boolean
}

/**
 * I conteggi che l'utente ha controllato e confermato con "Ho controllato, continua" (la franchigia di R9 della revisione 4A), in attesa
 * del giro che li usa. [atNasMillis] e' l'ora del NAS del gesto: la franchigia vale [MassChangeRule.WINDOW_MILLIS] e non di piu'.
 */
data class FreezeAcceptance(val diff: ScanDiff, val atNasMillis: Long)

/**
 * Dove si ricorda la franchigia di un congelamento scongelato (NA-4). Il giro che la usa e' di solito in un **processo nuovo** (il lavoro
 * della notte): se restasse solo in memoria il giro rivedrebbe le stesse assenze e ricongelerebbe con lo stesso numero, e l'utente
 * dovrebbe confermare di nuovo cio' che ha gia' controllato. Vale **per quel congelamento soltanto**: la usa e la toglie il primo giro
 * completo dopo il gesto (qualunque ne sia l'esito) e scade dopo 7 giorni; i congelamenti successivi chiedono un gesto nuovo.
 * `:app` la salva su un file in `noBackupFilesDir` (tolto dall'azzeramento); senza, resta in memoria del processo (i test).
 */
interface FreezeAcceptances {
  suspend fun load(account: dev.pampa.mycloudgallery.core.model.AccountId, share: String): FreezeAcceptance?

  /** Ricorda [acceptance] per la share, o la toglie se null. */
  suspend fun save(account: dev.pampa.mycloudgallery.core.model.AccountId, share: String, acceptance: FreezeAcceptance?)
}

/**
 * 08/12/2026 (feedback di Alessio, "mai anti-famiglia"): i file che **gli altri dispositivi della famiglia** hanno gia' tolto dalla share, secondo
 * le **lapidi dell'indice firmato** (`MetaChange.Remove` di Cantiere 2: un dispositivo approvato ha visto sparire il file nella sua scansione e
 * l'ha pubblicato). Fra i [paths] dati (le posizioni della share che il giro non ha rivisto) dice quelle tolte cosi': la scansione non le conta
 * fra gli "spariti" del congelamento (D10), come le rimozioni di questo dispositivo ([OwnRemovals]). Sono dati firmati da un dispositivo della
 * famiglia, mai un elenco qualunque letto dal NAS; un guasto vale "nessuna" (si conta come prima).
 */
fun interface FamilyRemovals {
  suspend fun removed(share: String, paths: Collection<dev.pampa.mycloudgallery.core.model.NasPath>): Set<dev.pampa.mycloudgallery.core.model.NasPath>

  companion object {
    val NONE: FamilyRemovals = FamilyRemovals { _, _ -> emptySet() }
  }
}

/**
 * R8 della revisione 4B: i file che **questo dispositivo** ha tolto dalla parte visibile di una share con le sue operazioni (eliminati nel
 * cestino del NAS, spostati in un'altra share), per `fileId`, dal **diario locale** delle operazioni: azioni confermate dall'utente su
 * questo telefono, mai dati letti dal NAS. La scansione non li conta fra gli "spariti" del congelamento (D10): un riordino grande fatto
 * dall'app non e' un ransomware, e un allarme che scatta a ogni riordino insegna a confermare senza guardare. Un file che sparisce per
 * altra via (il PC, un altro dispositivo, un ransomware) conta come prima: serve lo stesso `fileId` che il diario ricorda.
 */
fun interface OwnRemovals {
  suspend fun fileIds(share: String): Set<Long>

  companion object {
    val NONE: OwnRemovals = OwnRemovals { emptySet() }
  }
}

/**
 * D32 (Fase 5B, P14; franchigia delle versioni di P8, `VersionFranchise`): i file che **le versioni di questo dispositivo** hanno messo o
 * riportato in una share (la versione nuova pubblicata al solito percorso, l'originale riportato da "Ripristina originale", l'attuale spostato
 * in `Versioni/`), per `fileId`, dal **diario locale**: mai dati letti dal NAS. La scansione non li conta fra i "cambiati" del congelamento
 * (D10): un file cambiato al suo posto con lo **stesso** `fileId` che il diario ricorda e' opera dell'app. Un file cambiato dal PC, da un altro
 * dispositivo o da un ransomware ha un altro `fileId` (o lo stesso file senza una voce del diario) e conta come prima.
 */
fun interface OwnChanges {
  suspend fun fileIds(share: String): Set<Long>

  companion object {
    val NONE: OwnChanges = OwnChanges { emptySet() }
  }
}
