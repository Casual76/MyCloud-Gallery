package dev.pampa.mycloudgallery.notify

import android.app.Notification
import android.content.Context
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.live.FluidLiveAction
import dev.antigravity.fluidengine.foundation.live.FluidLiveOutcome
import dev.antigravity.fluidengine.foundation.live.FluidLiveUpdate
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferControls
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferDirection
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferItem
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOperationLabels
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOverview
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferState
import dev.antigravity.fluidengine.foundation.transfer.live.FluidTransferCancelKey
import dev.antigravity.fluidengine.foundation.transfer.live.FluidTransferPauseKey
import dev.antigravity.fluidengine.foundation.transfer.live.TransferNotificationPhrases
import dev.antigravity.fluidengine.foundation.transfer.live.toLiveUpdate
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidengine.notify.FluidNotifyConfig
import dev.antigravity.fluidengine.notify.FluidNotifyLabels
import dev.pampa.mycloudgallery.MainActivity
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.feature.nas.operations.NasOperationsTransferAdapter
import dev.pampa.mycloudgallery.transfers.TransfersHubAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext

// Wave 3 · Fase 6B (D-R35-5): i lavori avviati dall'utente (UIDT) come **Live Update** di Android 16 (`engine-notify`): il backup («Inizia ora», «Fai
// ora»), i file ricevuti («Salva sul NAS»), le operazioni lunghe sul NAS e la verifica di «Libera spazio». Su Android 16 la notifica e' promossa (il
// gettone con la percentuale nella barra di stato, la barra in cima alla tendina, la schermata di blocco); prima e' la notifica con l'avanzamento di
// sempre. Una descrizione sola, fatta con `toLiveUpdate` di engine-foundation (F8.46) sulla coda di un elemento.
//
// **Solo numeri** (D11, docs/sicurezza.md §4.3): i titoli sono frasi fisse o conteggi («Backup di foto e video», «Sposto 12 elementi»), i testi sono
// quelli gia' provati delle notifiche classiche (`BackupNotification.text`, `NasOpsNotification.text`, `FreeSpaceNotification.progressText`): mai il nome
// di un file, di una cartella, di una share o di un account. A telefono bloccato, per chi nasconde i contenuti sensibili, Android mostra la versione
// pubblica dell'engine: «Attività in corso» con la barra, senza titolo, testo e tasti.
//
// **C17**: il tocco apre solo l'app (un `PendingIntent` immutabile verso `MainActivity`, senza extra: l'engine distingue le notifiche con
// `Intent.identifier`); «Ferma» e «Annulla il resto» sono `PendingIntent` immutabili espliciti verso il ricevitore **non esportato** dell'engine
// (`FluidNotifyReceiver`), con dentro solo l'id fisso del lavoro (`gallery.backup`...), la chiave del tasto e i numeri di processo e di attivita'. Il tasto
// chiama la funzione del lavoro vivo; un tasto di un processo morto toglie solo la notifica vecchia.

/** I lavori avviati dall'utente che si vedono fuori dall'app: l'id dell'attivita' viva (fisso, mai un dato dell'utente) e la notifica del `JobService`. */
enum class LiveJob(val liveId: String, val notificationId: Int) {
  BACKUP("gallery.backup", AppNotifications.ID_BACKUP),
  INCOMING("gallery.incoming", AppNotifications.ID_INCOMING),
  NAS_OPS("gallery.nas-ops", AppNotifications.ID_NAS_OPS),
  FREE_SPACE("gallery.free-space", AppNotifications.ID_FREE_SPACE),
}

/** Le descrizioni dei Live Update dei lavori: pure (dati e parole dell'app), le provano i test. */
object LiveJobUpdates {

  /** Il verso della verifica di «Libera spazio» per le parole della coda (un'operazione dell'app). */
  val DirectionFreeSpace: FluidTransferDirection = FluidTransferDirection.custom("gallery.libera_spazio")

  /**
   * La configurazione di engine-notify dell'app: l'icona della barra di stato della galleria, le parole in italiano (l'app e' solo in italiano) e il
   * tocco che apre la `MainActivity`. Nessun canale dell'app: i lavori usano «Attività in corso» dell'engine (in silenzio, senza pallino).
   */
  fun config(): FluidNotifyConfig = FluidNotifyConfig(
    channels = emptyList(),
    smallIcon = R.drawable.ic_stat_gallery,
    labels = FluidNotifyLabels.of(FluidLanguage.Italian),
    launchActivity = MainActivity::class.java,
    liveOnly = true,
  )

  @Volatile private var installed: FluidNotify? = null

  /**
   * engine-notify dell'app, installato alla prima richiesta (da un lavoro, mai all'avvio del processo: niente letture in piu' nell'avvio freddo) con
   * [config]; poi sempre lo stesso. Chi installa engine-notify altrove (l'`Application`) parta da [config].
   */
  fun notify(context: Context): FluidNotify {
    val app = context.applicationContext ?: context
    installed?.let { mine -> if (mine.context === app && FluidNotify.get(app) === mine) return mine }
    return synchronized(this) {
      installed?.takeIf { it.context === app && FluidNotify.get(app) === it }
        ?: FluidNotify.install(app, config()).also { installed = it }
    }
  }

  /** Le parole della coda per [title]: italiano, le operazioni della galleria (Backup, Salvataggio, quelle del NAS), i tasti dell'app. */
  fun phrases(title: String, pause: String, cancel: String): TransferNotificationPhrases {
    val operations = TransfersHubAdapter.customOperations().associate { it.direction to it.labels }
    return TransferNotificationPhrases.of(FluidLanguage.Italian).copy(
      title = title,
      pause = pause,
      cancel = cancel,
      operation = { direction -> operations[direction] ?: FluidTransferOperationLabels.italian(direction) },
    )
  }

  /**
   * Il backup (o, con [BackupProgress.incoming], i file ricevuti): «Backup di foto e video», «120 di 3.400», la barra, «Ferma» (la pausa R4, o lo stop
   * dei soli file ricevuti, IN-7). [onStop] e' la funzione del lavoro vivo.
   */
  fun backup(context: Context, progress: BackupProgress, stopping: Boolean, onStop: () -> Unit): FluidLiveUpdate {
    val res = context.resources
    val job = if (progress.incoming) LiveJob.INCOMING else LiveJob.BACKUP
    val title = res.getString(if (progress.incoming) R.string.notify_incoming_title else R.string.notify_backup_title)
    val stop = res.getString(R.string.notify_backup_stop)
    val running = progress.running && !stopping
    val item = FluidTransferItem(
      id = job.liveId,
      title = title,
      direction = if (progress.incoming) TransfersHubAdapter.DirectionReceived else TransfersHubAdapter.DirectionBackup,
      state = when {
        stopping || running -> FluidTransferState.Running
        progress.paused -> FluidTransferState.Paused
        else -> FluidTransferState.Queued
      },
      filesDone = progress.done.coerceAtLeast(0),
      filesTotal = progress.total.takeIf { it > 0 } ?: -1,
      canPause = !stopping,
      canCancel = false,
    )
    val base = FluidTransferOverview(listOf(item)).toLiveUpdate(StopControls(onStop), phrases(title, pause = stop, cancel = stop))
    return shape(
      base = base,
      job = job,
      text = BackupNotification.text(context, progress, stopping, live = true),
      fraction = if (running && progress.total > 0) progress.done.toFloat() / progress.total else null,
      paused = progress.paused && !stopping,
      stop = if (stopping) null else FluidLiveAction(stop, onStop, key = FluidTransferPauseKey),
    )
  }

  /**
   * Le operazioni lunghe sul NAS: il titolo dell'operazione in corso («Sposto 12 elementi», «… e altri 2»: solo conteggi), «3 di 12», la barra,
   * «Annulla il resto» (si ferma prima dell'elemento dopo, non distrugge niente).
   */
  fun nasOps(context: Context, states: List<NasOperationState>, stopping: Boolean, onStop: () -> Unit): FluidLiveUpdate {
    val res = context.resources
    val progress = NasOpsProgress.of(states)
    val title = res.getString(R.string.notify_nas_ops_title)
    val stop = res.getString(R.string.notify_nas_ops_stop)
    val items = states.filter { it.active }.map { NasOperationsTransferAdapter.toTransferItem(it, res, idPrefix = NAS_PREFIX) }
      .map { if (stopping) it.copy(canPause = false, canCancel = false) else it }
    val base = FluidTransferOverview(items).toLiveUpdate(StopControls(onStop), phrases(title, pause = stop, cancel = stop))
    return shape(
      base = base,
      job = LiveJob.NAS_OPS,
      text = NasOpsNotification.text(context, progress, stopping, live = true),
      fraction = if (!stopping && progress.total > 0) progress.done.coerceIn(0, progress.total).toFloat() / progress.total else null,
      paused = progress.paused && !stopping,
      stop = if (stopping || progress.active == 0) null else FluidLiveAction(stop, onStop, destructive = true, key = FluidTransferCancelKey),
    )
  }

  /** La verifica di «Libera spazio»: «Ricontrollo le copie sul NAS: 40 di 120», la barra. Nessun tasto: si libera solo dalla pagina, con un tocco. */
  fun freeSpace(context: Context, run: FreeSpaceRun?): FluidLiveUpdate {
    val title = context.resources.getString(R.string.notify_free_space_title)
    val item = FluidTransferItem(
      id = LiveJob.FREE_SPACE.liveId,
      title = title,
      direction = DirectionFreeSpace,
      state = FluidTransferState.Running,
      canPause = false,
      canCancel = false,
    )
    val base = FluidTransferOverview(listOf(item)).toLiveUpdate(StopControls {}, phrases(title, pause = title, cancel = title))
    return shape(
      base = base,
      job = LiveJob.FREE_SPACE,
      text = FreeSpaceNotification.progressText(context, run),
      fraction = FreeSpaceNotification.progressFraction(run),
      paused = false,
      stop = null,
    )
  }

  /**
   * La descrizione dell'app sopra quella della coda: l'id fisso del lavoro, il testo numerico gia' provato, la barra dai conteggi (la coda la vuole dai byte,
   * che qui non ci sono), la pausa che si dice una volta sola, e il tasto anche quando il lavoro aspetta (come la notifica di sempre). Niente indirizzo:
   * il tocco apre l'app.
   */
  private fun shape(base: FluidLiveUpdate, job: LiveJob, text: String, fraction: Float?, paused: Boolean, stop: FluidLiveAction?): FluidLiveUpdate =
    base.copy(
      id = job.liveId,
      text = text,
      progress = fraction?.coerceIn(0f, 1f),
      paused = paused,
      actions = if (stop == null) emptyList() else base.actions.ifEmpty { listOf(stop) },
      open = null,
    )

  private const val NAS_PREFIX = "nas:"
}

/** I comandi della coda di un lavoro: «Pausa» e «Annulla» sono lo stesso «Ferma» del lavoro ([onStop]); il resto non c'e' fuori dall'app. */
private class StopControls(private val onStop: () -> Unit) : FluidTransferControls {
  override fun pause(id: String) = onStop()

  override fun cancel(id: String) = onStop()

  override fun resume(id: String) = Unit

  override fun retry(id: String) = Unit

  override fun force(id: String) = Unit

  override fun clearFinished() = Unit
}

/**
 * Il Live Update di un lavoro ([job]): la notifica per `JobService.setNotification` (UIDT, da `onStartJob`, sul thread principale), gli aggiornamenti
 * (l'engine ne fa passare al piu' quattro al secondo per l'app, l'avanzamento al piu' uno al secondo, sempre l'ultimo) e la fine, senza esito (come prima:
 * la notifica se ne va, lo stato lo dice l'app).
 */
class LiveJobNotifier(context: Context, val job: LiveJob) {
  private val live = LiveJobUpdates.notify(context).liveUpdates

  /** La notifica del lavoro dell'utente, legata a [LiveJob.notificationId]: da qui in poi [publish] aggiorna quella. */
  fun foreground(update: FluidLiveUpdate): Notification = live.foreground(update.copy(id = job.liveId), job.notificationId)

  fun publish(update: FluidLiveUpdate) = live.publish(update.copy(id = job.liveId))

  /** Il lavoro e' finito: la notifica se ne va (anche un aggiornamento che aspettava il suo turno). */
  fun end() = live.finish(job.liveId, FluidLiveOutcome.Silent)

  /**
   * Revisione della Wave 3 (M2): il lavoro e' finito e [follower] seguiva l'avanzamento su un altro filo. Prima lo ferma **e aspetta** che abbia finito
   * (anche se il lavoro e' stato annullato: `NonCancellable`), poi [end]. Un `publish` gia' partito arriverebbe al thread principale dopo la fine e
   * l'engine aprirebbe un'attivita' nuova, non legata al lavoro, che nessuno toglie piu' (Android toglie solo la notifica del `JobService`).
   */
  suspend fun endAfter(follower: Job) {
    withContext(NonCancellable) { follower.cancelAndJoin() }
    end()
  }
}
