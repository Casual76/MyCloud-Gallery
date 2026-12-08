package dev.pampa.mycloudgallery.work

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.index.contract.PublishOutcome
import dev.pampa.mycloudgallery.core.rules.ThermalStatus
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.run.StageOutcome
import dev.pampa.mycloudgallery.core.rules.run.StageStats
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **Audit 8, Cantiere 2:** la catena Head-First dei lavori del NAS (prima le teste: indice e dati personali; poi la scansione SMB, col suo nome;
 * a scansione finita la sincronizzazione di coda), il giro dei dati personali **scritto subito** dopo una modifica (non si perde se l'app si
 * chiude entro i 30 s) e i nuovi tentativi dopo un `TooSoon` di M3 (mai scartato in silenzio).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HeadFirstSchedulingTest {

  private val context: Application = ApplicationProvider.getApplicationContext()
  private val manager: WorkManager get() = WorkManager.getInstance(context)
  private val stats = StageStats(batches = 0, bytes = 0, roundBytes = 0, elapsed = Duration.ZERO, resumed = false)

  @Before
  fun setUp() {
    WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
  }

  private fun pending(name: String): List<WorkInfo> = manager.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }

  private fun WorkInfo.isOf(worker: Class<*>): Boolean = worker.name in tags

  // --- Head-First --------------------------------------------------------------------------------------------------------------

  @Test
  fun verificaAdessoAccodaPrimaLeTesteELaScansioneDopo() {
    NasWorkScheduling.scanNow(context)

    val head = pending(NasWorkScheduling.HEAD_NOW_WORK)
    assertThat(head).hasSize(2)
    val first = head.single { it.state == WorkInfo.State.ENQUEUED }
    val second = head.single { it.state == WorkInfo.State.BLOCKED }
    // Prima l'indice (le novita' degli altri dispositivi), poi i dati personali (nascosti, preferiti).
    assertThat(first.isOf(IndexSyncWorker::class.java)).isTrue()
    assertThat(second.isOf(PersonalSyncWorker::class.java)).isTrue()
    // La scansione SMB lenta non e' davanti alle teste: la accoda la fine del giro dei dati personali.
    assertThat(pending(NasWorkScheduling.SCAN_NOW_WORK)).isEmpty()
  }

  @Test
  fun laScansioneDopoLeTesteEUnicaENonSpostaQuellaInCorso() {
    NasWorkScheduling.scanAfterHead(context)
    val first = pending(NasWorkScheduling.SCAN_NOW_WORK).single()
    assertThat(first.isOf(NasScanWorker::class.java)).isTrue()

    NasWorkScheduling.scanAfterHead(context)
    assertThat(pending(NasWorkScheduling.SCAN_NOW_WORK).single().id).isEqualTo(first.id)
  }

  @Test
  fun unaScansioneFinitaChiedeLaSincronizzazioneDiCoda() {
    NasWorkScheduling.syncAfterScan(context, StageOutcome.Waiting(WaitReason.Thermal(ThermalStatus.SEVERE), emptyList(), stats))
    NasWorkScheduling.syncAfterScan(context, null)
    assertThat(pending(NasWorkScheduling.SYNC_NOW_WORK)).isEmpty()

    NasWorkScheduling.syncAfterScan(context, StageOutcome.Finished(stats))
    val tail = pending(NasWorkScheduling.SYNC_NOW_WORK).single()
    assertThat(tail.isOf(IndexSyncWorker::class.java)).isTrue()
    NasWorkScheduling.syncAfterScan(context, StageOutcome.Finished(stats))
    assertThat(pending(NasWorkScheduling.SYNC_NOW_WORK).single().id).isEqualTo(tail.id)
  }

  // --- Dati personali: subito, durevole, accorpato ------------------------------------------------------------------------------

  @Test
  fun unaModificaPersonaleScriveSubitoIlGiroDurevoleEValeLUltima() {
    NasWorkScheduling.personalSoon(context, 30.seconds)
    val first = pending(NasWorkScheduling.PERSONAL_SOON_WORK).single()
    assertThat(first.isOf(PersonalSyncWorker::class.java)).isTrue()
    assertThat(first.initialDelayMillis).isEqualTo(30_000L)

    // Una seconda modifica: il timer riparte (REPLACE), mai due giri in coda.
    NasWorkScheduling.personalSoon(context, 30.seconds)
    val second = pending(NasWorkScheduling.PERSONAL_SOON_WORK).single()
    assertThat(second.id).isNotEqualTo(first.id)
    assertThat(second.initialDelayMillis).isEqualTo(30_000L)
  }

  @Test
  fun iRinviiDiM3SiAccodanoConLaLoroScadenza() {
    NasWorkScheduling.personalRetry(context, 302.seconds)
    val personal = pending(NasWorkScheduling.PERSONAL_RETRY_WORK).single()
    assertThat(personal.isOf(PersonalSyncWorker::class.java)).isTrue()
    assertThat(personal.initialDelayMillis).isEqualTo(302_000L)

    NasWorkScheduling.outboxRetry(context, 90.seconds)
    val outbox = pending(NasWorkScheduling.OUTBOX_RETRY_WORK).single()
    assertThat(outbox.isOf(IndexSyncWorker::class.java)).isTrue()
    assertThat(outbox.initialDelayMillis).isEqualTo(90_000L)
  }

  @Test
  fun iNomiNuoviNonSiConfondonoConGliAltri() {
    val names = listOf(
      NasWorkScheduling.HEAD_NOW_WORK, NasWorkScheduling.PERSONAL_SOON_WORK, NasWorkScheduling.PERSONAL_RETRY_WORK, NasWorkScheduling.OUTBOX_RETRY_WORK,
      NasWorkScheduling.SCAN_WORK, NasWorkScheduling.SCAN_NOW_WORK, NasWorkScheduling.SYNC_WORK, NasWorkScheduling.SYNC_NOW_WORK,
      NasWorkScheduling.PREP_WORK, NasWorkScheduling.PREP_NOW_WORK, NasWorkScheduling.HQ_WORK, NasWorkScheduling.HQ_NOW_WORK,
      NasWorkScheduling.TRASH_PURGE_WORK, NasWorkScheduling.TRASH_PURGE_NOW_WORK, NasWorkScheduling.MAINTENANCE_WORK,
      NasWorkScheduling.MAINTENANCE_NOW_WORK, NasWorkScheduling.PERSONAL_WORK, NasWorkScheduling.PERSONAL_NOW_WORK, NasWorkScheduling.SUMMARY_WORK,
      NasWorkScheduling.SCAN_WAIT_WORK, NasWorkScheduling.SYNC_WAIT_WORK, NasWorkScheduling.PREP_WAIT_WORK, NasWorkScheduling.HQ_WAIT_WORK,
      NasWorkScheduling.TRASH_PURGE_WAIT_WORK, NasWorkScheduling.MAINTENANCE_WAIT_WORK, NasWorkScheduling.PERSONAL_WAIT_WORK,
    )
    assertThat(names.toSet()).hasSize(names.size)
  }

  // --- TooSoon: l'attesa fino alla scadenza (puro) -------------------------------------------------------------------------------

  @Test
  fun lAttesaDopoTooSoonEQuellaFinoAllaScadenzaConMargineETetto() {
    val now = 1_800_000_000_000L
    assertThat(NasRetryDelays.delayUntil(now + 60_000L, now)).isEqualTo(60.seconds + NasRetryDelays.MARGIN)
    // Gia' scaduta: subito, con il margine.
    assertThat(NasRetryDelays.delayUntil(now - 5_000L, now)).isEqualTo(NasRetryDelays.MARGIN)
    // Un'ora del NAS strana non rimanda di giorni.
    assertThat(NasRetryDelays.delayUntil(now + 3 * 86_400_000L, now)).isEqualTo(NasRetryDelays.MAX)
    // Senza ora del NAS: una finestra intera di M3.
    assertThat(NasRetryDelays.delayUntil(now, null)).isEqualTo(5.minutes + NasRetryDelays.MARGIN)
    assertThat(NasRetryDelays.delayUntil(now + 1L, now)).isEqualTo(1.milliseconds + NasRetryDelays.MARGIN)
  }

  @Test
  fun soloTooSoonDaUnaScadenza() {
    assertThat(NasRetryDelays.retryAtOf(PublishOutcome.TooSoon(1_234L))).isEqualTo(1_234L)
    assertThat(NasRetryDelays.retryAtOf(PublishOutcome.NothingPending)).isNull()
    assertThat(NasRetryDelays.retryAtOf(PublishOutcome.Published(headVersion = 3, segments = 1, bytes = 10))).isNull()
    assertThat(NasRetryDelays.retryAtOf(null)).isNull()
  }
}
