package dev.pampa.mycloudgallery.feature.backup.contract

import dev.pampa.mycloudgallery.core.backup.contract.BackupAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Fase 5A (docs/fase5-progetto.md §1.1, §1.5, §2.6; righe P5 e P12 del §4.4): le schermate di feature-backup e le loro rotte. Il
// contratto fra questo modulo e `:app` (che le inserisce nella navigazione, P7): `:app` conosce le rotte, non le composable. I feature
// non si conoscono fra loro: Impostazioni apre la voce "Backup" con una callback scritta da `:app`.

/**
 * Le schermate del backup. [route] e' stabile (nessun dato dell'utente dentro: mai un percorso o un nome di cartella); [phase5B] le
 * schermate della seconda meta' (P12), dichiarate perche' le rotte non cambino dopo.
 */
enum class BackupScreen(val route: String, val phase5B: Boolean = false) {
  /** La pagina Backup (§2.6): una riga per sorgente, il problema piu' grave con la sua azione, "Fai ora", "Ferma". */
  PAGE("backup/page"),

  /** Impostazioni → Backup: sorgenti, cartella del dispositivo (D7), "Proteggi subito le foto nuove" (D34). */
  SETTINGS("backup/settings"),

  /** Il riepilogo del primo backup (§2.11): i tre numeri, la stima, "Stanotte" / "Inizia ora". */
  FIRST_BACKUP("backup/first"),

  /** La scelta della cartella del dispositivo (E-B6, E-B16: "Continua li'" o "Nuova cartella"). */
  DEVICE_FOLDER("backup/device-folder"),

  /** 5B: "Libera spazio" (D21). */
  FREE_SPACE("backup/free-space", phase5B = true),

  /** 5B: le attivita' in sospeso, "Da decidere" (D20). */
  PENDING_TASKS("backup/pending", phase5B = true),

  /** 5B (IN-7): i file ricevuti da un'altra app che non sono ancora sul NAS, "Ricevuti in coda" (D24, E-X8). */
  RECEIVED("backup/received", phase5B = true),
}

/**
 * Le azioni dei problemi del backup (§2.6, colonna "Azione") e dei comandi della pagina, eseguite da `:app` (P7): navigazione verso la
 * Diagnostica e Spazio NAS, richiesta dei permessi, password del NAS, "Fai ora" (UIDT) e "Ferma". Le schermate non le eseguono da
 * sole: chiamano questa porta dopo un tocco.
 */
interface BackupActions {
  /** Esegue [action] (un'azione senza tasto, come [BackupAction.ASK_ADMIN], non arriva mai qui). */
  fun perform(action: BackupAction)

  /** "Fai ora" (proposta 10): sui dati mobili `:app` chiede prima la conferma con la stima. */
  fun backupNow()

  /** "Ferma": prima del file successivo, ogni temporaneo resta con il suo punto di ripresa. */
  fun stop()

  /**
   * La scelta del foglio del primo backup (§2.11, P5): [tonight] = "Stanotte" (la predefinita: il lavoro segue il preset, di notte),
   * altrimenti "Inizia ora" (un lavoro avviato dall'utente, UIDT, con l'avviso "meglio in carica e sul Wi-Fi di casa"; sui dati
   * mobili `:app` chiede prima la conferma con la stima). Aggiunta di P5 al contratto di P0: `backupNow` e' "Fai ora" (`USER_NOW`), questo
   * e' il primo backup (`FIRST_BACKUP`).
   */
  fun startFirstBackup(tonight: Boolean)

  /** Apre una schermata del backup. */
  fun open(screen: BackupScreen)

  /**
   * Conferma esplicita di accettazione del primo backup in attesa di visualizzazione: `true` se pianificato per stanotte
   * (`proceedFirst(true)`), `false` solo se avviato subito dopo eventuali scelte cartella e conferme dati mobili
   * (`userInitiated == true`), `null` se nessuna conferma è pendente.
   *
   * Esposto come `StateFlow` consumabile atomicamente tramite [consumeFirstBackupAccepted]: una sospensione del lifecycle
   * (`ON_PAUSE`) non può mai perdere l'evento (a differenza di un `Channel`) e solo la pagina Backup in primo piano
   * (`Lifecycle.State.RESUMED`) lo consuma.
   */
  val firstBackupAccepted: StateFlow<Boolean?> get() = NoFirstBackupAccepted

  /** Consuma atomicamente la conferma pendente del primo backup una sola volta (`null` se assente o già consumata). */
  fun consumeFirstBackupAccepted(): Boolean? = null

  /**
   * La pagina Backup e' di nuovo davanti all'utente (a ogni ritorno: dalla Diagnostica, dalla password, dal dialogo dei permessi, dallo
   * sfondo). `:app` ricalcola lo stato (BK-13) e, se l'utente era uscito per sistemare un problema, rifa' il giro (BK-3). Di serie niente.
   */
  fun onPageResumed() = Unit

  /**
   * 08/12/2026 (feedback di Alessio): «Ho capito» sulla riga «Foto cancellate prima del backup». Eliminare dal telefono una foto venuta male prima
   * del backup e' normale: `:app` ricorda quante sono (regge al riavvio) e la riga non torna finche' non ne spariscono altre. Di serie niente.
   */
  fun acknowledgeLostBeforeBackup() = Unit

  /**
   * 08/12/2026: «Sblocca e riavvia backup» in cima alla pagina, con un'area del NAS congelata: `:app` apre subito lo sblocco semplice («Si', tutto a
   * posto — riprendi»), che scongela e fa ripartire verifica e backup. Mai la Diagnostica da cercare. Di serie niente.
   */
  fun unfreezeAndRestart() = Unit
}

private val NoFirstBackupAccepted: StateFlow<Boolean?> = MutableStateFlow<Boolean?>(null).asStateFlow()
