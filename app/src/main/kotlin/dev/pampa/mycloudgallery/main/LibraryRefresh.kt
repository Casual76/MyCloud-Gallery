package dev.pampa.mycloudgallery.main

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneLibrarySync
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReport
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.work.NasWorkScheduling
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * L'esito di un «aggiorna» della Libreria (audit 7, cantiere 1): che cosa e' **davvero** finito quando l'indicatore si chiude. Solo stati, mai dati.
 *
 * @property phone la rilettura del MediaStore (il delta per generazione, con le cancellazioni).
 * @property nas il giro rapido del NAS (indice e dati personali, Head-First).
 */
data class LibraryRefreshOutcome(val phone: Part, val nas: Part) {

  enum class Part {
    /** Finito bene. */
    DONE,

    /** Finito, ma il giro si e' fermato da solo (permessi, telefono bloccato, disco pieno): lo dice la nuvola. */
    INCOMPLETE,

    /** Ancora al lavoro oltre l'attesa: **non** e' scartato, continua in sottofondo e finisce da solo. */
    STILL_RUNNING,

    /** Non riuscito (MediaStore, WorkManager): lo dice la nuvola. */
    FAILED,

    /** Non c'e' (nessun NAS, nessuna lettura del telefono). */
    SKIPPED,
  }

  /** Tutto cio' che si e' chiesto e' finito (bene o con una pausa) entro l'attesa. */
  val finished: Boolean get() = phone != Part.STILL_RUNNING && nas != Part.STILL_RUNNING

  companion object {
    /** Nella variante di misura (dataset sintetico) l'aggiornamento non c'e'. */
    val UNAVAILABLE: LibraryRefreshOutcome = LibraryRefreshOutcome(Part.SKIPPED, Part.SKIPPED)
  }
}

/** Le porte di [LibraryRefresh] verso il resto dell'app: la galleria vera in produzione, finte nei test. */
internal interface LibraryRefreshPorts {
  /** Se l'aggiornamento si puo' chiedere: mai nella variante di misura (il dataset e' sintetico), come i lavori in background. */
  val available: Boolean

  /** La lettura del telefono, o null se non c'e' (ancora). */
  val phone: PhoneLibrarySync?

  /** Chiede il giro rapido del NAS (indice, poi dati personali) e ne aspetta l'esito al piu' [wait]; [LibraryRefreshOutcome.Part.SKIPPED] senza NAS. */
  suspend fun nasFastSync(wait: Duration): LibraryRefreshOutcome.Part

  /** I lavori del backup che la lettura di primo piano chiede alla fine di ogni giro (unici, con le regole di sempre). */
  suspend fun afterPhoneRead()
}

/**
 * Fase H (D10, richiesta dell'utente del 31/10) e audit 7 (cantiere 1): **«aggiorna»** della Libreria (il tiro dai due bordi, il comando per TalkBack,
 * la scheda Album). Non e' un percorso nuovo: usa gli stessi comandi che l'app usa gia', con le stesse regole, ma **torna con l'esito vero**.
 *  - **Telefono**: subito un giro della lettura del MediaStore (`PhoneLibrarySync.syncNow(MANUAL)`: il delta per generazione, con il confronto degli
 *    `_ID`). **Mai scartato**: se un giro e' gia' in corso (`Scanning`, anche una prima lettura) il giro manuale si mette in fila dietro di lui
 *    (i giri sono in fila) e parte appena finisce, cosi' la rilettura e' garantita. Gira nello scope della galleria: se l'attesa scade, arriva in
 *    fondo lo stesso e poi chiede i lavori del backup.
 *  - **NAS**: il giro **rapido** Head-First (`NasWorkScheduling.scanNow`, catena `HEAD_NOW_WORK` del cantiere 2): prima le teste, cioe'
 *    `IndexSyncWorker` e `PersonalSyncWorker` (l'indice e i dati personali degli altri dispositivi, 1–3 s), e solo dopo, in sottofondo e con il suo
 *    nome, la scansione SMB lenta. Si aspetta l'esito delle **teste**, non della scansione: prima la scansione (`KEEP`) teneva in coda tutto il
 *    resto e "aggiorna" non aspettava niente.
 *  - **Backup**: `BackupGraph.afterPhoneRead`, quello che la lettura di primo piano chiede gia' alla fine di ogni giro.
 *
 * Telefono e NAS lavorano insieme; [refresh] torna quando sono finiti **davvero**, o quando un'attesa ragionevole ([Limits]) scade: allora l'esito dice
 * [LibraryRefreshOutcome.Part.STILL_RUNNING] e il lavoro continua in sottofondo (l'indicatore non si spegne a vuoto ignorando l'esito, ne' resta
 * aperto per sempre). Un aggiornamento alla volta: se ne arriva un altro mentre uno lavora, **non si perde**: chi chiede aspetta quello in corso e
 * poi un secondo giro (uno solo, per quante richieste arrivino nel frattempo), cosi' anche cio' che e' cambiato dopo l'inizio del primo si vede.
 */
class LibraryRefresh internal constructor(
  private val ports: LibraryRefreshPorts,
  private val scope: CoroutineScope,
  private val limits: Limits = Limits(),
) {

  constructor(context: Context, gallery: GalleryGraph) : this(GalleryRefreshPorts(context.applicationContext, gallery), gallery.scope)

  /**
   * Le attese massime dell'esito vero. Telefono e NAS in parallelo: [refresh] torna al piu' dopo la piu' lunga (sotto la sicura dell'indicatore della
   * griglia, `GridPullDefaults.MaxHoldMillis`, 20 s).
   */
  data class Limits(val phoneWait: Duration = 15.seconds, val nasWait: Duration = 15.seconds)

  private val lock = Any()
  private var running: Deferred<LibraryRefreshOutcome>? = null
  private var again = false

  /** Se l'aggiornamento si puo' chiedere: mai nella variante di misura (il dataset e' sintetico), come i lavori in background. */
  val available: Boolean get() = ports.available

  /**
   * Avvia l'aggiornamento (o si aggancia a quello in corso, chiedendo un secondo giro dopo di lui) e torna con l'esito vero: quando la lettura del
   * telefono e il giro rapido del NAS sono finiti, o quando le attese scadono (allora continuano in sottofondo).
   */
  suspend fun refresh(): LibraryRefreshOutcome {
    if (!available) return LibraryRefreshOutcome.UNAVAILABLE
    val job = synchronized(lock) {
      val current = running
      if (current != null && current.isActive) {
        again = true
        current
      } else {
        again = false
        scope.async { loop() }.also { running = it }
      }
    }
    return job.await()
  }

  /**
   * Un giro, e uno solo in piu' se nel frattempo qualcuno ha chiesto di nuovo: nessuna richiesta cade nel vuoto. Alla fine, sotto lo stesso lucchetto
   * di [refresh], il giro si toglie di mezzo: chi chiede dopo ne fa partire uno nuovo, chi ha chiesto prima ha avuto il suo secondo giro.
   */
  private suspend fun loop(): LibraryRefreshOutcome {
    while (true) {
      val outcome = once()
      synchronized(lock) {
        if (!again) {
          running = null
          return outcome
        }
        again = false
      }
    }
  }

  private suspend fun once(): LibraryRefreshOutcome = coroutineScope {
    val nas = async { nasPart() }
    val phone = phonePart()
    LibraryRefreshOutcome(phone = phone, nas = nas.await())
  }

  private suspend fun phonePart(): LibraryRefreshOutcome.Part {
    val sync = ports.phone
    if (sync == null) {
      attempt { ports.afterPhoneRead() }
      return LibraryRefreshOutcome.Part.SKIPPED
    }
    // In fila dietro a un giro in corso, mai scartato; nello scope della galleria, cosi' arriva in fondo anche se l'attesa scade.
    val run = scope.async {
      val report = runCatching { sync.syncNow(SyncReason.MANUAL) }
      attempt { ports.afterPhoneRead() }
      report
    }
    val result = withTimeoutOrNull(limits.phoneWait) { run.await() } ?: return LibraryRefreshOutcome.Part.STILL_RUNNING
    return result.fold(
      onSuccess = { report: SyncReport -> if (report.completed) LibraryRefreshOutcome.Part.DONE else LibraryRefreshOutcome.Part.INCOMPLETE },
      onFailure = { e ->
        if (e is CancellationException) throw e
        GalleryLog.w(TAG) { "rilettura del telefono non riuscita: ${e.javaClass.simpleName}" }
        LibraryRefreshOutcome.Part.FAILED
      },
    )
  }

  private suspend fun nasPart(): LibraryRefreshOutcome.Part = try {
    ports.nasFastSync(limits.nasWait)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    GalleryLog.w(TAG) { "giro rapido del NAS non chiesto: ${e.javaClass.simpleName}" }
    LibraryRefreshOutcome.Part.FAILED
  }

  private suspend fun attempt(block: suspend () -> Unit) {
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // Un pezzo che non riesce (WorkManager, il backup) non ferma gli altri: la nuvola dira' com'e' andata.
      GalleryLog.w(TAG) { "pezzo dell'aggiornamento non riuscito: ${e.javaClass.simpleName}" }
    }
  }

  private companion object {
    const val TAG = "LibraryRefresh"
  }
}

/**
 * Le porte vere: la galleria e WorkManager. Il giro rapido del NAS e' la catena Head-First di `NasWorkScheduling.scanNow` (`HEAD_NOW_WORK`: indice, poi
 * dati personali, poi la scansione in sottofondo con il suo nome): l'esito e' quello delle teste, letto dai lavori unici di quella catena.
 */
private class GalleryRefreshPorts(private val context: Context, private val gallery: GalleryGraph) : LibraryRefreshPorts {

  override val available: Boolean get() = gallery.backgroundWorkAllowed

  override val phone: PhoneLibrarySync? get() = gallery.coreOrNull?.phone?.sync

  override suspend fun nasFastSync(wait: Duration): LibraryRefreshOutcome.Part {
    if (gallery.nas == null) return LibraryRefreshOutcome.Part.SKIPPED
    NasWorkScheduling.scanNow(context)
    val heads = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NasWorkScheduling.HEAD_NOW_WORK)
    val last = withTimeoutOrNull(wait) {
      // La catena appena chiesta (o quella gia' in coda che `KEEP` ha tenuto): prima la si vede al lavoro, poi finita. Se e' gia' finita prima
      // che la si veda (le teste sono rapide), l'attesa breve scade e la si trova finita.
      withTimeoutOrNull(SEEN_WAIT) { heads.first { infos -> infos.any { !it.state.isFinished } } }
      heads.first { infos -> infos.isNotEmpty() && infos.all { it.state.isFinished } }
    } ?: return LibraryRefreshOutcome.Part.STILL_RUNNING
    return if (last.all { it.state == WorkInfo.State.SUCCEEDED }) LibraryRefreshOutcome.Part.DONE else LibraryRefreshOutcome.Part.FAILED
  }

  override suspend fun afterPhoneRead() {
    gallery.backup?.afterPhoneRead()
  }

  private companion object {
    /** Quanto si aspetta di vedere al lavoro la catena appena chiesta prima di guardare se e' gia' finita. */
    val SEEN_WAIT: Duration = 1.5.seconds
  }
}
