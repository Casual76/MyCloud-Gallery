package dev.pampa.mycloudgallery.transfers

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.FluidConditionReason
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferControls
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferDirection
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferFailure
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOverview
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferState
import dev.pampa.mycloudgallery.core.backup.contract.BackupAction
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.PendingTask
import dev.pampa.mycloudgallery.core.backup.contract.PendingTaskId
import dev.pampa.mycloudgallery.core.backup.contract.PendingTaskKind
import dev.pampa.mycloudgallery.core.backup.contract.PendingTaskState
import dev.pampa.mycloudgallery.core.backup.contract.PendingTasks
import dev.pampa.mycloudgallery.core.backup.contract.SourceStatus
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.VersionId
import java.util.UUID
import dev.pampa.mycloudgallery.core.nasops.contract.DoneSummary
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperations
import dev.pampa.mycloudgallery.core.nasops.contract.OpErrorCode
import dev.pampa.mycloudgallery.core.nasops.contract.OpId
import dev.pampa.mycloudgallery.core.nasops.contract.OpKind
import dev.pampa.mycloudgallery.core.nasops.contract.OpPlan
import dev.pampa.mycloudgallery.core.nasops.contract.OpRequest
import dev.pampa.mycloudgallery.core.nasops.contract.PauseReason
import dev.pampa.mycloudgallery.core.nasops.contract.PlanOutcome
import dev.pampa.mycloudgallery.core.nasops.contract.RunResult
import dev.pampa.mycloudgallery.core.nasops.contract.StartOutcome
import dev.pampa.mycloudgallery.core.nasops.contract.UserConfirmation
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import dev.pampa.mycloudgallery.feature.backup.contract.BackupActions
import dev.pampa.mycloudgallery.feature.backup.contract.BackupOverview
import dev.pampa.mycloudgallery.feature.backup.contract.BackupScreen
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedDiscard
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedId
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedItem
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedQueue
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedRetry
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedStatus
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TDD per il Centro Trasferimenti unificato ([TransfersHubAdapter] + [TransfersScreen] su `FluidTransfersPage`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "it-w412dp-h915dp-xhdpi")
class TransfersHubAdapterTest {

  private val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  private val resources get() = ApplicationProvider.getApplicationContext<Application>().resources

  private val opA = OpId(TrustIds.random())
  private val opB = OpId(TrustIds.random())
  private val opC = OpId(TrustIds.random())

  @Test
  fun aRiposoNonProduceNessunElemento() {
    for (idle in listOf(
      BackupStatus.NotConfigured(setOf(BackupSetupStep.NAS)),
      BackupStatus.TestOnly,
      BackupStatus.UpToDate(safeCount = 120, atNasMillis = 1_000L),
      BackupStatus.Waiting(items = 0, bytes = 0L, reason = WaitReason.WIFI),
      BackupStatus.Stopped(StopBy.RESET),
    )) {
      val overview = TransfersHubAdapter.aggregate(
        nasOps = emptyList(),
        backupStatus = idle,
        received = emptyList(),
        pending = emptyList(),
        resources = resources,
      )
      assertThat(overview.items).isEmpty()
    }
  }

  @Test
  fun aggregaLeQuattroCodeConPrivacyEF8111() {
    val nasRunning = NasOperationState.Running(opA, OpKind.MOVE, done = 2, total = 10, bytesDone = 500L, bytesTotal = 2_000L)
    val nasDone = NasOperationState.Done(opB, OpKind.TRASH, DoneSummary(done = 4, failed = 0, skipped = 0, bytes = 1_000L))
    val backup = BackupStatus.Running(BackupKind.PHOTOS, done = 5, total = 20, bytesDone = 10_000L, bytesTotal = 40_000L, etaMillis = 12_000L, trigger = BackupTrigger.USER_NOW)
    val received = ReceivedItem(ReceivedId(7L), ReceivedStatus.QUEUED, folder = "CartellaSegreta/Estate2026", isVideo = true, size = 15_000L)
    val pendingOpen = PendingTask(PendingTaskId(9L), PendingTaskKind.EDITED_VIDEO_ORIGINAL, PendingTaskState.OPEN, MediaId(UUID.randomUUID().toString()), VersionId(UUID.randomUUID().toString()), bytes = 25_000L, createdAtNasMillis = 1L)
    val pendingDone = PendingTask(PendingTaskId(10L), PendingTaskKind.EDITED_VIDEO_ORIGINAL, PendingTaskState.DONE, MediaId(UUID.randomUUID().toString()), VersionId(UUID.randomUUID().toString()), bytes = 12_000L, createdAtNasMillis = 2L)

    val overview = TransfersHubAdapter.aggregate(
      nasOps = listOf(nasRunning, nasDone),
      backupStatus = backup,
      received = listOf(received),
      pending = listOf(pendingOpen, pendingDone),
      resources = resources,
    )

    assertThat(overview.items).hasSize(5)
    // Privacy: il percorso della cartella di destinazione di ReceivedItem non entra mai nel centro trasferimenti globale.
    for (item in overview.items) {
      assertThat(item.title).doesNotContain("CartellaSegreta")
      assertThat(item.title).doesNotContain("Estate2026")
      assertThat(item.subtitle.orEmpty()).doesNotContain("CartellaSegreta")
    }

    val backupItem = overview.items.first { it.id == TransfersHubAdapter.ID_BACKUP }
    assertThat(backupItem.state).isEqualTo(FluidTransferState.Running)
    assertThat(backupItem.direction).isEqualTo(TransfersHubAdapter.DirectionBackup)
    assertThat(backupItem.canPause).isTrue()

    val pendingItem = overview.items.first { it.id == "${TransfersHubAdapter.PREFIX_PENDING}9" }
    // F8.111: una scelta dell'utente è Review (attention), mai Paused.
    assertThat(pendingItem.state).isEqualTo(FluidTransferState.Review)
    assertThat(pendingItem.state.attention).isTrue()
    assertThat(transferOpenTargetOf(pendingItem)).isEqualTo(TransferOpenTarget.PENDING_TASKS)

    // clearFinished filtra solo i terminati rimossi
    val cleared = TransfersHubAdapter.aggregate(
      nasOps = listOf(nasRunning, nasDone),
      backupStatus = backup,
      received = listOf(received),
      pending = listOf(pendingOpen, pendingDone),
      resources = resources,
      dismissedFinishedIds = setOf("${TransfersHubAdapter.PREFIX_NAS}${opB.value}"),
    )
    assertThat(cleared.items.map { it.id }).doesNotContain("${TransfersHubAdapter.PREFIX_NAS}${opB.value}")
    assertThat(cleared.items.map { it.id }).contains("${TransfersHubAdapter.PREFIX_NAS}${opA.value}")
  }

  @Test
  fun attesaWiFiEProblemaBackupMappanoCondizioniEFallimento() {
    val waiting = TransfersHubAdapter.backupToItem(BackupStatus.Waiting(items = 8, bytes = 2_000L, reason = WaitReason.WIFI), resources)
    assertThat(waiting).isNotNull()
    assertThat(waiting!!.state).isEqualTo(FluidTransferState.Waiting)
    assertThat(waiting.waitingFor).containsExactly(FluidConditionReason.NotWifi)
    assertThat(waiting.canForce).isTrue()

    val failed = TransfersHubAdapter.backupToItem(BackupStatus.Problem(BackupProblemCode.NAS_FULL, count = 3), resources)
    assertThat(failed).isNotNull()
    assertThat(failed!!.state).isEqualTo(FluidTransferState.Failed)
    assertThat(failed.failure?.kind).isEqualTo(FluidTransferFailure.Storage)
  }

  @Test
  fun transfersScreenMostraFailureActionF8121EApreDestinazione() {
    val opened = mutableListOf<TransferOpenTarget>()
    val overview = TransfersHubAdapter.aggregate(
      nasOps = listOf(NasOperationState.Paused(opC, OpKind.TRASH, PauseReason.CLOCK_JUMP, done = 1, total = 3)),
      backupStatus = BackupStatus.Problem(BackupProblemCode.NAS_UNREACHABLE, count = 1),
      received = emptyList(),
      pending = emptyList(),
      resources = resources,
    )
    val noopControls = object : FluidTransferControls {
      override fun pause(id: String) = Unit
      override fun resume(id: String) = Unit
      override fun retry(id: String) = Unit
      override fun force(id: String) = Unit
      override fun cancel(id: String) = Unit
      override fun clearFinished() = Unit
    }

    compose.setContent {
      MyCloudGalleryTheme {
        TransfersScreen(
          overview = overview,
          controls = noopControls,
          onBack = {},
          onOpenTarget = { opened += it },
        )
      }
    }
    compose.waitForIdle()
    compose.onAllNodesWithText("Trasferimenti").onFirst().assertExists()
    compose.onNodeWithText("Apri Backup", useUnmergedTree = true).performClick()
    compose.waitForIdle()
    assertThat(opened).containsExactly(TransferOpenTarget.BACKUP)
  }

  @Test
  fun ricevutoNonEsponeAnnullaDirettoENonScartaMaiConUnSoloTocco() {
    val discardable = ReceivedItem(
      id = ReceivedId(42L),
      status = ReceivedStatus.FAILED,
      folder = "Privata/Test",
      isVideo = false,
      size = 12_000L,
      canRetry = true,
      canDiscard = true,
    )
    val item = TransfersHubAdapter.receivedToItem(discardable, resources)
    // BLOCCANTE 2C: mai scartare la copia di staging con un solo tocco.
    assertThat(item.canCancel).isFalse()

    val fakeReceived = FakeReceivedQueue(listOf(discardable))
    val vm = buildViewModel(receivedQueue = fakeReceived)
    vm.cancel("${TransfersHubAdapter.PREFIX_RECEIVED}42")
    compose.waitForIdle()
    assertThat(fakeReceived.discarded).isEmpty()
  }

  @Test
  fun erroriNonRitentabiliVannoInReviewERetryRicevutoPubblicaEsito() {
    // Backup senza BackupAction.RETRY (es. MEDIA_PERMISSION) -> Review (mai Failed con «Riprova»).
    val permissionProblem = TransfersHubAdapter.backupToItem(
      BackupStatus.Problem(BackupProblemCode.MEDIA_PERMISSION, count = 0),
      resources,
    )!!
    assertThat(permissionProblem.state).isEqualTo(FluidTransferState.Review)

    // Backup con BackupAction.RETRY (es. NAS_UNREACHABLE) -> Failed («Riprova»).
    val retryableProblem = TransfersHubAdapter.backupToItem(
      BackupStatus.Problem(BackupProblemCode.NAS_UNREACHABLE, count = 0),
      resources,
    )!!
    assertThat(retryableProblem.state).isEqualTo(FluidTransferState.Failed)

    // Ricevuto con canRetry = false (COPY_MISSING) -> Review (mai Failed).
    val missingCopy = ReceivedItem(
      id = ReceivedId(55L),
      status = ReceivedStatus.COPY_MISSING,
      folder = "",
      isVideo = false,
      size = 5_000L,
    )
    assertThat(missingCopy.canRetry).isFalse()
    assertThat(TransfersHubAdapter.receivedToItem(missingCopy, resources).state).isEqualTo(FluidTransferState.Review)

    // ViewModel: retry su problema backup non ritentabile non chiama BackupAction.RETRY.
    val backupActions = RecordingBackupActions()
    val retryableReceived = ReceivedItem(ReceivedId(77L), ReceivedStatus.FAILED, "", isVideo = false, size = 1_000L, canRetry = true)
    val fakeReceived = FakeReceivedQueue(listOf(missingCopy, retryableReceived), retryResult = ReceivedRetry.Blocked(ReceivedStatus.NETWORK))
    val vm = buildViewModel(
      backupStatus = BackupStatus.Problem(BackupProblemCode.MEDIA_PERMISSION, count = 0),
      backupActions = backupActions,
      receivedQueue = fakeReceived,
    )
    vm.retry(TransfersHubAdapter.ID_BACKUP)
    assertThat(backupActions.performed).isEmpty()

    // Retry su ricevuto non ritentabile viene ignorato; su ricevuto ritentabile pubblica l'esito.
    vm.retry("${TransfersHubAdapter.PREFIX_RECEIVED}55")
    assertThat(fakeReceived.retried).isEmpty()
    vm.retry("${TransfersHubAdapter.PREFIX_RECEIVED}77")
    val notice = runBlocking { vm.notices.first() }
    assertThat(fakeReceived.retried).containsExactly(ReceivedId(77L))
    assertThat(notice.message).isNotEmpty()
  }

  @Test
  fun presaVisioneEsitoTerminaleNasSpegneLaPillolaMaPreservaClockJumpEPendingTasks() {
    val nasPartial = NasOperationState.Done(opA, OpKind.MOVE, DoneSummary(done = 3, failed = 1, skipped = 0, bytes = 1_000L))
    val nasFailed = NasOperationState.Failed(opB, OpKind.TRASH, OpErrorCode.NO_SPACE, done = 0, total = 2)
    val nasClockJump = NasOperationState.Paused(opC, OpKind.MOVE, PauseReason.CLOCK_JUMP, done = 1, total = 4)
    val pendingOpen = PendingTask(
      PendingTaskId(91L),
      PendingTaskKind.EDITED_VIDEO_ORIGINAL,
      PendingTaskState.OPEN,
      MediaId(UUID.randomUUID().toString()),
      VersionId(UUID.randomUUID().toString()),
      bytes = 10_000L,
      createdAtNasMillis = 1L,
    )
    val store = TransfersAcknowledgementStore()
    val pageVm = buildViewModel(nasOps = listOf(nasPartial, nasFailed, nasClockJump), pending = listOf(pendingOpen), store = store)
    val pillVm = buildViewModel(nasOps = listOf(nasPartial, nasFailed, nasClockJump), pending = listOf(pendingOpen), store = store)

    val partialId = "${TransfersHubAdapter.PREFIX_NAS}${opA.value}"
    val failedId = "${TransfersHubAdapter.PREFIX_NAS}${opB.value}"
    val clockJumpId = "${TransfersHubAdapter.PREFIX_NAS}${opC.value}"
    val pendingId = "${TransfersHubAdapter.PREFIX_PENDING}91"

    // Controllare l'esito parziale dalla pagina lo toglie sia dalla pagina sia dalla pillola condivisa.
    pageVm.acknowledgeIfTerminalNas(partialId)
    val afterAck = TransfersHubAdapter.aggregate(
      nasOps = listOf(nasPartial, nasFailed, nasClockJump),
      backupStatus = BackupStatus.UpToDate(10, 1L),
      received = emptyList(),
      pending = listOf(pendingOpen),
      resources = resources,
      acknowledgedTerminalNasIds = store.acknowledgedTerminalNas.value,
    )
    assertThat(afterAck.items.map { it.id }).doesNotContain(partialId)
    assertThat(afterAck.items.map { it.id }).containsAtLeast(failedId, clockJumpId, pendingId)

    // clearFinished archivia anche il Failed terminale ma NON tocca CLOCK_JUMP né PendingTasks.
    pageVm.clearFinished()
    val afterClear = TransfersHubAdapter.aggregate(
      nasOps = listOf(nasPartial, nasFailed, nasClockJump),
      backupStatus = BackupStatus.UpToDate(10, 1L),
      received = emptyList(),
      pending = listOf(pendingOpen),
      resources = resources,
      dismissedFinishedIds = store.dismissedFinished.value,
      acknowledgedTerminalNasIds = store.acknowledgedTerminalNas.value,
    )
    assertThat(afterClear.items.map { it.id }).containsExactly(clockJumpId, pendingId)
    // Anche provando a marcare CLOCK_JUMP, non viene nascosto.
    pillVm.acknowledgeIfTerminalNas(clockJumpId)
    assertThat(store.acknowledgedTerminalNas.value).doesNotContain(clockJumpId)
  }

  private fun buildViewModel(
    nasOps: List<NasOperationState> = emptyList(),
    backupStatus: BackupStatus = BackupStatus.UpToDate(0, null),
    backupActions: BackupActions = RecordingBackupActions(),
    receivedQueue: ReceivedQueue = FakeReceivedQueue(emptyList()),
    pending: List<PendingTask> = emptyList(),
    store: TransfersAcknowledgementStore = TransfersAcknowledgementStore(),
  ): TransfersHubViewModel {
    val nas = object : NasOperations {
      override val operations: StateFlow<List<NasOperationState>> = MutableStateFlow(nasOps)
      override suspend fun plan(request: OpRequest): PlanOutcome = error("unused")
      override suspend fun start(plan: OpPlan, confirmation: UserConfirmation): StartOutcome = StartOutcome.WritesBlocked
      override suspend fun cancel(id: OpId) = Unit
      override suspend fun resumeAll(budget: Duration): RunResult = error("unused")
    }
    val overview = object : BackupOverview {
      override val status: StateFlow<BackupStatus> = MutableStateFlow(backupStatus)
      override val sources: StateFlow<List<SourceStatus>> = MutableStateFlow(emptyList())
    }
    val pendingTasks = object : PendingTasks {
      override val tasks: StateFlow<List<PendingTask>> = MutableStateFlow(pending)
      override suspend fun dismiss(id: PendingTaskId) = Unit
      override suspend fun complete(id: PendingTaskId) = Unit
    }
    return TransfersHubViewModel(
      context = ApplicationProvider.getApplicationContext(),
      nasOperations = nas,
      backupOverview = overview,
      backupActions = backupActions,
      receivedQueue = receivedQueue,
      pendingTasks = pendingTasks,
      store = store,
    )
  }

  private class RecordingBackupActions : BackupActions {
    val performed = mutableListOf<BackupAction>()
    override fun perform(action: BackupAction) {
      performed += action
    }
    override fun backupNow() = Unit
    override fun stop() = Unit
    override fun startFirstBackup(tonight: Boolean) = Unit
    override fun open(screen: BackupScreen) = Unit
  }

  private class FakeReceivedQueue(
    initial: List<ReceivedItem>,
    private val retryResult: ReceivedRetry = ReceivedRetry.Queued,
  ) : ReceivedQueue {
    override val items: StateFlow<List<ReceivedItem>> = MutableStateFlow(initial)
    val retried = mutableListOf<ReceivedId>()
    val discarded = mutableListOf<ReceivedId>()
    override suspend fun retry(id: ReceivedId): ReceivedRetry {
      retried += id
      return retryResult
    }
    override suspend fun discard(id: ReceivedId): ReceivedDiscard {
      discarded += id
      return ReceivedDiscard.Discarded
    }
    override suspend fun thumbnail(id: ReceivedId, sidePx: Int) = null
  }
}
