package dev.pampa.mycloudgallery.transfers

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.antigravity.fluidengine.foundation.FluidConditionReason
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferControls
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferDirection
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferFailure
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferItem
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOperationLabels
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOverview
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferState
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.activity.LocalFluidActivityHostState
import dev.antigravity.fluidengine.ui.fluid.icons.CloudUpload
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Inbox
import dev.antigravity.fluidengine.ui.fluid.icons.VideoFile
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransferActivity
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransferFailureAction
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransferLabels
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransferOperation
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransfersPage
import dev.antigravity.fluidengine.ui.fluid.transfer.LocalFluidTransferLabels
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.backup.contract.BackupAction
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.PendingTask
import dev.pampa.mycloudgallery.core.backup.contract.PendingTaskKind
import dev.pampa.mycloudgallery.core.backup.contract.PendingTaskState
import dev.pampa.mycloudgallery.core.backup.contract.PendingTasks
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperations
import dev.pampa.mycloudgallery.core.nasops.contract.OpId
import dev.pampa.mycloudgallery.feature.backup.contract.BackupActions
import dev.pampa.mycloudgallery.feature.backup.contract.BackupOverview
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedId
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedItem
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedPhase
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedQueue
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedRetry
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedStatus
import dev.pampa.mycloudgallery.feature.nas.operations.NasOperationsTransferAdapter
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Aggregatore puro del Centro Trasferimenti di MyCloud Gallery (`F8.20` / `F8.36` / `F8.111` / `F8.121`).
 *
 * Unisce le quattro code esistenti dell'app in un unico [FluidTransferOverview]:
 * 1. [NasOperations] (spostamento, cestino, ripristino, svuotamento, rinomina, nuova cartella);
 * 2. [BackupOverview] (backup in corso, in attesa, in pausa dell'utente, problemi attivi);
 * 3. [ReceivedQueue] (file condivisi da altre app in coda verso il NAS);
 * 4. [PendingTasks] (attività "Da decidere" esposte come [FluidTransferState.Review], mai `Paused`).
 *
 * Nessun nome di file, cartella o share entra nei titoli o nelle frasi: solo categorie e conteggi.
 */
object TransfersHubAdapter {

  const val PREFIX_NAS: String = NasOperationsTransferAdapter.DEFAULT_ID_PREFIX
  const val ID_BACKUP: String = "backup:main"
  const val PREFIX_RECEIVED: String = "received:"
  const val PREFIX_PENDING: String = "pending:"

  /** Operazioni custom F8.36 dell'app oltre a quelle del NAS. */
  val DirectionBackup: FluidTransferDirection = FluidTransferDirection.custom("gallery.backup")
  val DirectionReceived: FluidTransferDirection = FluidTransferDirection.custom("gallery.ricevuto")
  val DirectionPending: FluidTransferDirection = FluidTransferDirection.custom("gallery.da_decidere")

  /** Tutte le operazioni custom F8.36 (NAS + backup + ricevuti + da decidere) per [FluidTransferLabels]. */
  fun customOperations(): List<FluidTransferOperation> = NasOperationsTransferAdapter.customOperations() + listOf(
    FluidTransferOperation(
      direction = DirectionBackup,
      icon = FluidIcons.CloudUpload,
      labels = FluidTransferOperationLabels(
        name = "Backup",
        running = "Backup in corso",
        completed = "Backup completato",
        failed = "Backup fermo",
        cancelled = "Backup fermato",
        spoken = "Backup sul NAS",
      ),
    ),
    FluidTransferOperation(
      direction = DirectionReceived,
      icon = FluidIcons.Inbox,
      labels = FluidTransferOperationLabels(
        name = "Salvataggio",
        running = "Salvataggio sul NAS",
        completed = "Salvato sul NAS",
        failed = "Salvataggio non riuscito",
        cancelled = "Salvataggio scartato",
        spoken = "Salvataggio elemento ricevuto",
      ),
    ),
    FluidTransferOperation(
      direction = DirectionPending,
      icon = FluidIcons.VideoFile,
      labels = FluidTransferOperationLabels(
        name = "Da decidere",
        running = "Da decidere",
        completed = "Deciso",
        failed = "Da decidere",
        cancelled = "Ignorato",
        spoken = "Attività da decidere",
      ),
    ),
  )

  /** Le parole italiane del Centro Trasferimenti con tutte le operazioni F8.36 di MyCloud Gallery. */
  fun labels(resources: Resources): FluidTransferLabels = FluidTransferLabels(
    title = resources.getString(R.string.transfers_title),
    operations = customOperations(),
  )

  /**
   * Gli ID prefissati delle operazioni NAS arrivate a un esito terminale da controllare (`Done(failed > 0)` o `Failed`).
   * Mai `Paused(CLOCK_JUMP)` e mai le attività «Da decidere» (`PendingTasks`), che restano in evidenza fino alla risoluzione.
   */
  fun terminalNasOutcomeIds(nasOps: List<NasOperationState>): Set<String> = nasOps
    .asSequence()
    .filter { (it is NasOperationState.Done && it.summary.failed > 0) || it is NasOperationState.Failed }
    .map { "$PREFIX_NAS${it.id.value}" }
    .toSet()

  /**
   * Compone l'elenco unificato di [FluidTransferItem] dalle quattro code, escludendo:
   * - gli elementi terminati rimossi dall'utente con «Togli i completati» ([dismissedFinishedIds]);
   * - gli esiti NAS terminali (`Done(failed > 0)` / `Failed`) già controllati dall'utente ([acknowledgedTerminalNasIds]).
   * `CLOCK_JUMP` e le attività «Da decidere» non vengono mai filtrati finché restano aperti.
   */
  fun aggregate(
    nasOps: List<NasOperationState>,
    backupStatus: BackupStatus,
    received: List<ReceivedItem>,
    pending: List<PendingTask>,
    resources: Resources,
    dismissedFinishedIds: Set<String> = emptySet(),
    acknowledgedTerminalNasIds: Set<String> = emptySet(),
  ): FluidTransferOverview {
    val terminalNasIds = terminalNasOutcomeIds(nasOps)
    val items = buildList {
      backupToItem(backupStatus, resources)?.let(::add)
      for (op in nasOps) {
        add(NasOperationsTransferAdapter.toTransferItem(op, resources, idPrefix = PREFIX_NAS))
      }
      for (item in received) {
        add(receivedToItem(item, resources))
      }
      for (task in pending) {
        if (task.state == PendingTaskState.OPEN) {
          add(pendingToItem(task, resources))
        }
      }
    }.filterNot { item ->
      (item.state.finished && item.id in dismissedFinishedIds) ||
        (item.id in terminalNasIds && item.id in acknowledgedTerminalNasIds)
    }
    return FluidTransferOverview(items)
  }

  internal fun backupToItem(status: BackupStatus, resources: Resources): FluidTransferItem? = when (status) {
    is BackupStatus.Running -> FluidTransferItem(
      id = ID_BACKUP,
      title = resources.getString(
        if (status.trigger == BackupTrigger.FIRST_BACKUP) R.string.transfers_backup_first_title else R.string.transfers_backup_title,
      ),
      direction = DirectionBackup,
      state = FluidTransferState.Running,
      bytesDone = if (status.starting) 0L else status.bytesDone.coerceAtLeast(0L),
      bytesTotal = if (status.starting) -1L else status.bytesTotal.takeIf { it > 0L } ?: -1L,
      remainingMillis = status.etaMillis?.takeIf { it > 0L },
      waitingPhrase = if (status.starting) resources.getString(R.string.transfers_backup_starting) else null,
      filesDone = if (status.starting) 0 else status.done,
      filesTotal = if (status.starting) -1 else status.total.takeIf { it > 0 } ?: -1,
      canPause = true,
      canCancel = false,
    )
    is BackupStatus.Waiting -> if (status.items > 0) {
      FluidTransferItem(
        id = ID_BACKUP,
        title = resources.getString(R.string.transfers_backup_title),
        direction = DirectionBackup,
        state = FluidTransferState.Waiting,
        bytesDone = 0L,
        bytesTotal = status.bytes.takeIf { it > 0L } ?: -1L,
        filesDone = 0,
        filesTotal = status.items,
        waitingFor = waitConditions(status.reason),
        waitingPhrase = if (waitConditions(status.reason).isEmpty()) resources.getString(R.string.transfers_backup_waiting) else null,
        canForce = status.reason in ForceableWaitReasons,
        canPause = false,
        canCancel = false,
      )
    } else {
      null
    }
    is BackupStatus.Stopped -> when (status.by) {
      StopBy.USER -> FluidTransferItem(
        id = ID_BACKUP,
        title = resources.getString(R.string.transfers_backup_title),
        direction = DirectionBackup,
        state = FluidTransferState.Paused,
        subtitle = resources.getString(R.string.transfers_backup_paused_user),
        canPause = false,
        canCancel = false,
      )
      StopBy.SYSTEM -> FluidTransferItem(
        id = ID_BACKUP,
        title = resources.getString(R.string.transfers_backup_title),
        direction = DirectionBackup,
        state = FluidTransferState.Waiting,
        waitingPhrase = resources.getString(R.string.transfers_backup_paused_system),
        canForce = true,
        canPause = false,
        canCancel = false,
      )
      StopBy.RESET -> null
    }
    is BackupStatus.Problem -> {
      val retryable = BackupAction.RETRY in status.code.actions
      FluidTransferItem(
        id = ID_BACKUP,
        title = resources.getString(R.string.transfers_backup_title),
        direction = DirectionBackup,
        // Solo i problemi il cui contratto prevede `BackupAction.RETRY` espongono `Failed` («Riprova»);
        // gli altri (permessi, area assente, congelamento, spazio telefono...) vanno in `Review` («Controlla» -> Backup).
        state = if (retryable) FluidTransferState.Failed else FluidTransferState.Review,
        failure = backupFailureOf(status.code, resources),
        canPause = false,
        canCancel = false,
      )
    }
    // Stati di riposo o non configurati: non mostrano nessuna pillola nè riga di trasferimento.
    is BackupStatus.NotConfigured, BackupStatus.TestOnly, is BackupStatus.FirstBackupReady, is BackupStatus.UpToDate -> null
  }

  internal fun receivedToItem(item: ReceivedItem, resources: Resources): FluidTransferItem {
    // Privacy: mai esporre `item.folder` nella pillola o nel centro trasferimenti globale.
    val title = resources.getString(if (item.isVideo) R.string.transfers_received_video else R.string.transfers_received_photo)
    val bytesTotal = item.size.takeIf { it > 0L } ?: -1L
    val state = when (item.phase) {
      ReceivedPhase.UPLOADING -> FluidTransferState.Running
      ReceivedPhase.WAITING -> FluidTransferState.Waiting
      // Solo se `canRetry` è vero esponiamo `Failed` («Riprova»); altrimenti `Review` («Controlla» -> Ricevuti).
      ReceivedPhase.PROBLEM -> if (item.canRetry) FluidTransferState.Failed else FluidTransferState.Review
    }
    val waitingPhrase = when (item.status) {
      ReceivedStatus.VERIFYING -> resources.getString(R.string.transfers_received_verifying)
      ReceivedStatus.QUEUED, ReceivedStatus.NETWORK, ReceivedStatus.TRIAL, ReceivedStatus.FOLDER_LOCKED,
      ReceivedStatus.NAS_FULL, ReceivedStatus.QUOTA, ReceivedStatus.PASSWORD, ReceivedStatus.FROZEN,
      ReceivedStatus.PAUSED, ReceivedStatus.UNAVAILABLE -> resources.getString(R.string.transfers_received_waiting)
      else -> null
    }
    val failure = if (item.phase == ReceivedPhase.PROBLEM) {
      val phrase = resources.getString(R.string.transfers_received_problem)
      when (item.status) {
        ReceivedStatus.COPY_CHANGED -> FluidTransferFailure.changed(phrase = phrase)
        ReceivedStatus.NOT_INTACT -> FluidTransferFailure.integrity().withPhrase(phrase)
        ReceivedStatus.COPY_MISSING -> FluidTransferFailure.notFound().withPhrase(phrase)
        ReceivedStatus.FOLDER_REFUSED -> FluidTransferFailure.unauthorized().withPhrase(phrase)
        else -> FluidTransferFailure.unknown().withPhrase(phrase)
      }
    } else {
      null
    }
    return FluidTransferItem(
      id = "$PREFIX_RECEIVED${item.id.value}",
      title = title,
      direction = DirectionReceived,
      state = state,
      bytesDone = 0L,
      bytesTotal = bytesTotal,
      waitingPhrase = waitingPhrase,
      failure = failure,
      canPause = false,
      // Sicurezza dati locali: mai scartare la copia di staging con un solo tocco dal Centro Trasferimenti o dalla pillola;
      // lo scarto passa solo dalla schermata Ricevuti con conferma esplicita.
      canCancel = false,
    )
  }

  internal fun pendingToItem(task: PendingTask, resources: Resources): FluidTransferItem {
    val title = when (task.kind) {
      PendingTaskKind.EDITED_VIDEO_ORIGINAL -> resources.getString(R.string.transfers_pending_video_title)
    }
    val detail = when (task.kind) {
      PendingTaskKind.EDITED_VIDEO_ORIGINAL -> resources.getString(R.string.transfers_pending_video_detail)
    }
    return FluidTransferItem(
      id = "$PREFIX_PENDING${task.id.value}",
      title = title,
      direction = DirectionPending,
      state = FluidTransferState.Review,
      bytesDone = 0L,
      bytesTotal = task.bytes.takeIf { it > 0L } ?: -1L,
      failure = FluidTransferFailure.unknown().withPhrase(detail),
      canPause = false,
      canCancel = false,
    )
  }

  private fun waitConditions(reason: WaitReason): List<FluidConditionReason> = when (reason) {
    WaitReason.WIFI, WaitReason.HOME_WIFI -> listOf(FluidConditionReason.NotWifi)
    WaitReason.CHARGING -> listOf(FluidConditionReason.NotCharging)
    WaitReason.BATTERY, WaitReason.POWER_SAVER -> listOf(FluidConditionReason.PowerSave)
    WaitReason.THERMAL -> listOf(FluidConditionReason.Hot)
    WaitReason.DATA_CAP -> listOf(FluidConditionReason.Metered)
    else -> emptyList()
  }

  private fun backupFailureOf(code: BackupProblemCode, resources: Resources): FluidTransferFailure {
    val fallback = resources.getString(R.string.transfers_backup_problem)
    return when (code) {
      BackupProblemCode.NAS_UNREACHABLE -> FluidTransferFailure.network().withPhrase(fallback)
      BackupProblemCode.NAS_FULL, BackupProblemCode.QUOTA, BackupProblemCode.PHONE_STORAGE_LOW,
      BackupProblemCode.READ_ONLY_AREA -> FluidTransferFailure.storage().withPhrase(fallback)
      BackupProblemCode.AUTH -> FluidTransferFailure.unauthorized().withPhrase(fallback)
      BackupProblemCode.VERIFY_FAILED -> FluidTransferFailure.integrity().withPhrase(fallback)
      BackupProblemCode.SOURCE_CHANGED -> FluidTransferFailure.changed(phrase = fallback)
      else -> FluidTransferFailure.unknown().withPhrase(fallback)
    }
  }

  private val ForceableWaitReasons = setOf(
    WaitReason.CHARGING,
    WaitReason.WIFI,
    WaitReason.HOME_WIFI,
    WaitReason.NIGHT_WINDOW,
    WaitReason.BATTERY,
    WaitReason.DATA_CAP,
    WaitReason.NEXT_RUN,
  )
}

/** Destinazione da aprire quando l'utente tocca una riga o un'azione di fallimento (`F8.121`) del Centro Trasferimenti. */
enum class TransferOpenTarget { NAS_OPERATIONS, BACKUP, RECEIVED, PENDING_TASKS }

/** Determina quale schermata aprire per un [FluidTransferItem]. */
fun transferOpenTargetOf(item: FluidTransferItem): TransferOpenTarget? = when {
  item.id.startsWith(TransfersHubAdapter.PREFIX_NAS) -> TransferOpenTarget.NAS_OPERATIONS
  item.id == TransfersHubAdapter.ID_BACKUP -> TransferOpenTarget.BACKUP
  item.id.startsWith(TransfersHubAdapter.PREFIX_RECEIVED) -> TransferOpenTarget.RECEIVED
  item.id.startsWith(TransfersHubAdapter.PREFIX_PENDING) -> TransferOpenTarget.PENDING_TASKS
  else -> null
}

/** Esito dell'azione «Riprova» su un elemento ricevuto, mostrato nel banner di notifica. */
data class TransfersRetryNotice(val message: String, val tone: FluidNotificationTone)

/**
 * Stato condiviso tra la pillola alla radice ([TransfersActivityEffect]) e la pagina Trasferimenti ([TransfersRoute]):
 * - ID di elementi terminati rimossi con «Togli i completati»;
 * - ID di esiti terminali NAS (`Done(failed > 0)` / `Failed`) già controllati dall'utente, così la pillola si spegne;
 * - coda degli esiti «Riprova» sui ricevuti da mostrare nel `FluidNotificationHost`.
 */
@Singleton
class TransfersAcknowledgementStore @Inject constructor() {
  private val _dismissedFinished = MutableStateFlow<Set<String>>(emptySet())
  val dismissedFinished: StateFlow<Set<String>> = _dismissedFinished.asStateFlow()

  private val _acknowledgedTerminalNas = MutableStateFlow<Set<String>>(emptySet())
  val acknowledgedTerminalNas: StateFlow<Set<String>> = _acknowledgedTerminalNas.asStateFlow()

  private val noticeChannel = Channel<TransfersRetryNotice>(capacity = Channel.BUFFERED)
  val notices: Flow<TransfersRetryNotice> = noticeChannel.receiveAsFlow()

  fun dismissFinished(ids: Set<String>) {
    if (ids.isNotEmpty()) _dismissedFinished.update { it + ids }
  }

  fun acknowledgeTerminalNas(ids: Set<String>) {
    if (ids.isNotEmpty()) _acknowledgedTerminalNas.update { it + ids }
  }

  fun postNotice(notice: TransfersRetryNotice) {
    noticeChannel.trySend(notice)
  }
}

/**
 * ViewModel del Centro Trasferimenti unificato: osserva le 4 code (`NasOperations`, `BackupOverview`,
 * `ReceivedQueue`, `PendingTasks`) e implementa [FluidTransferControls].
 */
@HiltViewModel
class TransfersHubViewModel @Inject constructor(
  @param:ApplicationContext private val context: Context,
  private val nasOperations: NasOperations,
  private val backupOverview: BackupOverview,
  private val backupActions: BackupActions,
  private val receivedQueue: ReceivedQueue,
  private val pendingTasks: PendingTasks,
  private val store: TransfersAcknowledgementStore,
) : ViewModel(), FluidTransferControls {

  val notices: Flow<TransfersRetryNotice> get() = store.notices

  private val dismissalState = combine(store.dismissedFinished, store.acknowledgedTerminalNas) { dismissed, acked ->
    dismissed to acked
  }

  val overview: StateFlow<FluidTransferOverview> = combine(
    nasOperations.operations,
    backupOverview.status,
    receivedQueue.items,
    pendingTasks.tasks,
    dismissalState,
  ) { ops, backup, received, pending, (dismissed, ackedNas) ->
    TransfersHubAdapter.aggregate(
      nasOps = ops,
      backupStatus = backup,
      received = received,
      pending = pending,
      resources = context.resources,
      dismissedFinishedIds = dismissed,
      acknowledgedTerminalNasIds = ackedNas,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
    initialValue = FluidTransferOverview(),
  )

  override fun pause(id: String) {
    if (id == TransfersHubAdapter.ID_BACKUP) backupActions.stop()
  }

  override fun resume(id: String) {
    if (id == TransfersHubAdapter.ID_BACKUP) backupActions.backupNow()
  }

  override fun retry(id: String) {
    when {
      id == TransfersHubAdapter.ID_BACKUP -> {
        val problem = backupOverview.status.value as? BackupStatus.Problem ?: return
        if (BackupAction.RETRY in problem.code.actions) {
          backupActions.perform(BackupAction.RETRY)
        }
      }
      id.startsWith(TransfersHubAdapter.PREFIX_RECEIVED) -> {
        val raw = id.removePrefix(TransfersHubAdapter.PREFIX_RECEIVED).toLongOrNull() ?: return
        val item = receivedQueue.items.value.firstOrNull { it.id.value == raw } ?: return
        if (!item.canRetry) return
        viewModelScope.launch {
          val notice = when (receivedQueue.retry(ReceivedId(raw))) {
            ReceivedRetry.Queued -> TransfersRetryNotice(
              context.resources.getString(R.string.transfers_received_retry_queued),
              FluidNotificationTone.Success,
            )
            is ReceivedRetry.Blocked -> TransfersRetryNotice(
              context.resources.getString(R.string.transfers_received_retry_blocked),
              FluidNotificationTone.Warning,
            )
            ReceivedRetry.NoCopy -> TransfersRetryNotice(
              context.resources.getString(R.string.transfers_received_retry_no_copy),
              FluidNotificationTone.Warning,
            )
            ReceivedRetry.AlreadySaved -> TransfersRetryNotice(
              context.resources.getString(R.string.transfers_received_retry_already_saved),
              FluidNotificationTone.Info,
            )
            ReceivedRetry.Unknown -> TransfersRetryNotice(
              context.resources.getString(R.string.transfers_received_retry_unknown),
              FluidNotificationTone.Warning,
            )
          }
          store.postNotice(notice)
        }
      }
    }
  }

  override fun force(id: String) {
    if (id == TransfersHubAdapter.ID_BACKUP) backupActions.backupNow()
  }

  override fun cancel(id: String) {
    when {
      id.startsWith(TransfersHubAdapter.PREFIX_NAS) -> {
        val raw = id.removePrefix(TransfersHubAdapter.PREFIX_NAS)
        if (raw.isNotEmpty()) viewModelScope.launch { nasOperations.cancel(OpId(raw)) }
      }
      id == TransfersHubAdapter.ID_BACKUP -> backupActions.stop()
      // Mai `receivedQueue.discard(...)` da qui: eliminare la copia locale di staging richiede la conferma esplicita in Ricevuti.
    }
  }

  /** Registra la presa visione se [id] corrisponde a un esito NAS terminale (`Done(failed > 0)` o `Failed`). */
  fun acknowledgeIfTerminalNas(id: String) {
    if (id in TransfersHubAdapter.terminalNasOutcomeIds(nasOperations.operations.value)) {
      store.acknowledgeTerminalNas(setOf(id))
    }
  }

  override fun clearFinished() {
    val finishedIds = overview.value.items.filter { it.state.finished }.map { it.id }.toSet()
    store.dismissFinished(finishedIds)
    // Anche gli esiti NAS terminali (`Done(failed > 0)` / `Failed`) si archiviano; `CLOCK_JUMP` e `PendingTasks` restano attivi.
    store.acknowledgeTerminalNas(TransfersHubAdapter.terminalNasOutcomeIds(nasOperations.operations.value))
  }

  private companion object {
    const val STOP_TIMEOUT_MS = 5_000L
  }
}

/**
 * Pubblica la pillola viva dei trasferimenti ([FluidTransferActivity]) nel [LocalFluidActivityHostState] alla radice
 * e mostra gli esiti dei tentativi «Riprova» sui ricevuti nel [LocalFluidNotificationHostState].
 * Con nessuna coda attiva o in attenzione non pubblica nulla (zero pillola a riposo).
 */
@Composable
fun TransfersActivityEffect(
  onOpenTransfers: () -> Unit,
  viewModel: TransfersHubViewModel = hiltViewModel(),
) {
  val activities = LocalFluidActivityHostState.current ?: return
  val notifications = LocalFluidNotificationHostState.current
  val resources = LocalContext.current.resources
  val labels = remember(resources) { TransfersHubAdapter.labels(resources) }
  val title = remember(resources) { resources.getString(R.string.transfers_title) }
  val overview by viewModel.overview.collectAsState()
  LaunchedEffect(viewModel, notifications, title) {
    val host = notifications ?: return@LaunchedEffect
    viewModel.notices.collect { notice ->
      host.show(
        FluidNotification(
          id = "transfers-retry-${UUID.randomUUID()}",
          title = title,
          message = notice.message,
          tone = notice.tone,
          replaceGroup = "transfers-retry",
        ),
      )
    }
  }
  CompositionLocalProvider(LocalFluidTransferLabels provides labels) {
    FluidTransferActivity(
      activities = activities,
      overview = overview,
      controls = viewModel,
      onOpen = onOpenTransfers,
    )
  }
}

/** La pagina «Trasferimenti» unificata di MyCloud Gallery, costruita su [FluidTransfersPage] (`F8.20` / `F8.121`). */
@Composable
fun TransfersRoute(
  onBack: () -> Unit,
  onOpenTarget: (TransferOpenTarget) -> Unit,
  modifier: Modifier = Modifier,
  viewModel: TransfersHubViewModel = hiltViewModel(),
) {
  val overview by viewModel.overview.collectAsState()
  TransfersScreen(
    overview = overview,
    controls = viewModel,
    onBack = onBack,
    onOpenTarget = onOpenTarget,
    onAcknowledgeItem = viewModel::acknowledgeIfTerminalNas,
    modifier = modifier,
  )
}

@Composable
internal fun TransfersScreen(
  overview: FluidTransferOverview,
  controls: FluidTransferControls,
  onBack: () -> Unit,
  onOpenTarget: (TransferOpenTarget) -> Unit,
  modifier: Modifier = Modifier,
  onAcknowledgeItem: (String) -> Unit = {},
) {
  val resources = LocalContext.current.resources
  val labels = remember(resources) { TransfersHubAdapter.labels(resources) }
  val openBackupLabel = resources.getString(R.string.transfers_open_backup)
  val openNasOpsLabel = resources.getString(R.string.transfers_open_nas_ops)
  val openReceivedLabel = resources.getString(R.string.transfers_open_received)
  CompositionLocalProvider(LocalFluidTransferLabels provides labels) {
    FluidTransfersPage(
      items = overview.items,
      controls = controls,
      failureAction = { item ->
        when (transferOpenTargetOf(item)) {
          TransferOpenTarget.BACKUP -> FluidTransferFailureAction(openBackupLabel) {
            onOpenTarget(TransferOpenTarget.BACKUP)
          }
          TransferOpenTarget.NAS_OPERATIONS -> FluidTransferFailureAction(openNasOpsLabel) {
            onAcknowledgeItem(item.id)
            onOpenTarget(TransferOpenTarget.NAS_OPERATIONS)
          }
          TransferOpenTarget.RECEIVED -> FluidTransferFailureAction(openReceivedLabel) {
            onOpenTarget(TransferOpenTarget.RECEIVED)
          }
          else -> null
        }
      },
      openFailed = true,
      modifier = modifier,
      onBack = onBack,
      onOpen = { item ->
        onAcknowledgeItem(item.id)
        transferOpenTargetOf(item)?.let(onOpenTarget)
      },
    )
  }
}
