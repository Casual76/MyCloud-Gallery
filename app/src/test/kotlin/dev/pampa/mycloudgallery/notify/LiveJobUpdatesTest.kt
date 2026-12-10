package dev.pampa.mycloudgallery.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.live.FluidLiveKind
import dev.antigravity.fluidengine.foundation.live.FluidLiveUpdate
import dev.antigravity.fluidengine.foundation.transfer.live.FluidTransferCancelKey
import dev.antigravity.fluidengine.foundation.transfer.live.FluidTransferPauseKey
import dev.antigravity.fluidengine.notify.testing.FluidNotifyTesting
import dev.pampa.mycloudgallery.MainActivity
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunId
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhonePlanHash
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.core.nasops.contract.OpId
import dev.pampa.mycloudgallery.core.nasops.contract.OpKind
import dev.pampa.mycloudgallery.core.nasops.contract.PauseReason
import dev.pampa.mycloudgallery.core.nasops.contract.PlanSummary
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Wave 3 · Fase 6B: i Live Update dei lavori avviati dall'utente (`LiveJobUpdates`, `engine-notify`). Per il backup, i file ricevuti, le operazioni sul
 * NAS e la verifica di «Libera spazio»:
 *  - **titoli e testi solo numerici**: frasi fisse e conteggi, mai il nome di una share o di una cartella (anche quando lo stato li porta, come la
 *    destinazione di uno spostamento pianificato);
 *  - **C17**: il tocco apre solo la `MainActivity` con un `PendingIntent` immutabile **senza extra**; «Ferma» e «Annulla il resto» sono `PendingIntent`
 *    immutabili ed espliciti verso il ricevitore non esportato dell'engine, con dentro solo l'id fisso del lavoro, la chiave del tasto e dei numeri;
 *  - la versione per la schermata di blocco non dice niente del lavoro;
 *  - il tasto chiama la funzione del lavoro; fermandosi non c'e' piu' nessun tasto;
 *  - la notifica del `JobService` (stesso numero) si aggiorna e se ne va alla fine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveJobUpdatesTest {

  private val app: Application = ApplicationProvider.getApplicationContext()

  @After
  fun reset() = FluidNotifyTesting.reset()

  private fun built(update: FluidLiveUpdate): Notification = checkNotNull(LiveJobUpdates.notify(app).liveUpdates.build(update))

  private fun title(n: Notification): String = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()

  private fun text(n: Notification): String = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

  /** C17: il tocco apre solo l'app, senza extra; ogni tasto va al ricevitore dell'engine con l'id del lavoro, la chiave e dei numeri. */
  private fun assertCleanIntents(n: Notification, job: LiveJob) {
    val open = shadowOf(n.contentIntent)
    assertThat(open.isActivityIntent).isTrue()
    assertThat(open.flags and PendingIntent.FLAG_IMMUTABLE).isEqualTo(PendingIntent.FLAG_IMMUTABLE)
    assertThat(open.savedIntent.component?.className).isEqualTo(MainActivity::class.java.name)
    assertWithMessage("il tocco non porta extra").that(open.savedIntent.extras?.keySet().orEmpty()).isEmpty()
    val tapIntents = n.actions.orEmpty().map { it.actionIntent } + listOfNotNull(n.deleteIntent)
    for (pending in tapIntents) {
      val shadow = shadowOf(pending)
      assertThat(shadow.isBroadcastIntent).isTrue()
      assertThat(shadow.flags and PendingIntent.FLAG_IMMUTABLE).isEqualTo(PendingIntent.FLAG_IMMUTABLE)
      val intent = shadow.savedIntent
      assertThat(intent.component?.packageName).isEqualTo(app.packageName)
      assertThat(intent.component?.className).isEqualTo("dev.antigravity.fluidengine.notify.FluidNotifyReceiver")
      val extras = intent.extras
      for (key in extras?.keySet().orEmpty()) {
        @Suppress("DEPRECATION")
        when (val value = extras?.get(key)) {
          null, is Long, is Int -> Unit
          is String -> assertWithMessage("extra $key").that(value).isIn(setOf(job.liveId, FluidTransferPauseKey, FluidTransferCancelKey))
          else -> throw AssertionError("extra $key di tipo ${value.javaClass.simpleName}")
        }
      }
      assertThat(intent.dataString.orEmpty()).doesNotContain("SEGRETO")
    }
  }

  /** La versione pubblica (schermata di blocco con i contenuti nascosti) non dice niente del lavoro. */
  private fun assertQuietPublic(n: Notification) {
    val public = checkNotNull(n.publicVersion)
    assertThat(title(public)).isEqualTo("Attività in corso")
    assertThat(public.actions.orEmpty()).isEmpty()
    assertThat(n.visibility).isEqualTo(Notification.VISIBILITY_PRIVATE)
  }

  @Test
  fun ilBackupDiceSoloNumeriEHaFerma() {
    var stops = 0
    val running = BackupProgress.of(
      BackupStatus.Running(BackupKind.PHOTOS, done = 1_240, total = 6_658, bytesDone = 1, bytesTotal = 2, etaMillis = null, trigger = BackupTrigger.FIRST_BACKUP),
    )
    val update = LiveJobUpdates.backup(app, running, stopping = false) { stops++ }
    assertThat(update.id).isEqualTo(LiveJob.BACKUP.liveId)
    assertThat(update.kind).isEqualTo(FluidLiveKind.Transfer)
    assertThat(update.wantsPromotion).isTrue()
    assertThat(update.title).isEqualTo("Backup di foto e video")
    assertThat(update.text).isEqualTo("1.240 di 6.658 elementi")
    assertThat(update.progress).isWithin(0.0001f).of(1_240f / 6_658f)
    assertThat(update.paused).isFalse()
    assertThat(update.actions.map { it.label }).containsExactly("Ferma")
    assertThat(update.actions.single().key).isEqualTo(FluidTransferPauseKey)
    update.actions.single().onClick()
    assertThat(stops).isEqualTo(1)

    val n = built(update)
    assertThat(title(n)).isEqualTo("Backup di foto e video")
    assertThat(text(n)).isEqualTo("1.240 di 6.658 elementi")
    assertCleanIntents(n, LiveJob.BACKUP)
    assertQuietPublic(n)
  }

  @Test
  fun inPausaLaPausaSiDiceUnaVoltaEFermandoNonCeNessunTasto() {
    val user = LiveJobUpdates.backup(app, BackupProgress.of(BackupStatus.Stopped(StopBy.USER)), stopping = false) {}
    assertThat(user.paused).isTrue()
    assertThat(text(built(user))).isEqualTo("In pausa · Riprende quando tocchi «Riprendi» nell’app")
    // In pausa «Ferma» resta, come nella notifica di sempre.
    assertThat(user.actions.map { it.label }).containsExactly("Ferma")

    val starting = LiveJobUpdates.backup(app, BackupProgress.NONE, stopping = false) {}
    assertThat(starting.paused).isFalse()
    assertThat(starting.text).isEqualTo("Sto riprendendo il backup…")
    assertThat(starting.progress).isNull()

    val stopping = LiveJobUpdates.backup(app, BackupProgress.NONE, stopping = true) {}
    assertThat(stopping.text).isEqualTo("Metto in pausa prima del prossimo elemento…")
    assertThat(stopping.actions).isEmpty()
    assertThat(built(stopping).actions.orEmpty()).isEmpty()
  }

  @Test
  fun iFileRicevutiHannoIlLoroLiveUpdate() {
    val progress = BackupProgress.incoming(done = 2, total = 5, problems = 1)
    val update = LiveJobUpdates.backup(app, progress, stopping = false) {}
    assertThat(update.id).isEqualTo(LiveJob.INCOMING.liveId)
    assertThat(update.title).isEqualTo("Salvataggio sul NAS")
    assertThat(update.text).isEqualTo(BackupNotification.text(app, progress))
    assertThat(update.text).doesNotContain("/")
    assertCleanIntents(built(update), LiveJob.INCOMING)
  }

  @Test
  fun leOperazioniSulNasNonDiconoMaiShareOCartelle() {
    var stops = 0
    val planned = NasOperationState.Planned(
      OpId(TrustIds.random()),
      OpKind.MOVE,
      PlanSummary(OpKind.MOVE, itemCount = 12, folderCount = 0, totalBytes = 4_000_000, destShare = "SEGRETO_share", destFolder = SharePath.of("SEGRETO_cartella")),
    )
    val running = NasOperationState.Running(OpId(TrustIds.random()), OpKind.TRASH, done = 3, total = 20, bytesDone = 0, bytesTotal = 0)
    val update = LiveJobUpdates.nasOps(app, listOf(running, planned), stopping = false) { stops++ }
    assertThat(update.id).isEqualTo(LiveJob.NAS_OPS.liveId)
    for (shown in listOf(update.title, update.text.orEmpty())) {
      assertThat(shown).doesNotContain("SEGRETO")
      assertThat(shown).doesNotContain("/")
    }
    assertThat(update.text).isEqualTo(NasOpsNotification.text(app, NasOpsProgress.of(listOf(running, planned)), live = true))
    assertThat(update.actions.map { it.label }).containsExactly("Annulla il resto")
    assertThat(update.actions.single().key).isEqualTo(FluidTransferCancelKey)
    update.actions.single().onClick()
    assertThat(stops).isEqualTo(1)
    val n = built(update)
    assertThat(title(n)).doesNotContain("SEGRETO")
    assertThat(text(n)).doesNotContain("SEGRETO")
    assertCleanIntents(n, LiveJob.NAS_OPS)
    assertQuietPublic(n)

    // Tutte in pausa: lo dice una volta sola, e «Annulla il resto» resta; fermandosi nessun tasto.
    val paused = NasOperationState.Paused(OpId(TrustIds.random()), OpKind.MOVE, PauseReason.NAS_UNREACHABLE, done = 1, total = 4)
    val pausedUpdate = LiveJobUpdates.nasOps(app, listOf(paused), stopping = false) {}
    assertThat(pausedUpdate.paused).isTrue()
    assertThat(text(built(pausedUpdate))).isEqualTo("In pausa · Il NAS non risponde o le scritture sono ferme")
    assertThat(pausedUpdate.actions.map { it.label }).containsExactly("Annulla il resto")
    assertThat(LiveJobUpdates.nasOps(app, listOf(running), stopping = true) {}.actions).isEmpty()
  }

  @Test
  fun laVerificaDiLiberaSpazioHaLaBarraENessunTasto() {
    val run = FreeSpaceRun(
      id = FreeSpaceRunId(7), planHash = PhonePlanHash("0".repeat(64)), state = FreeSpaceRunState.VERIFYING, permanent = false,
      guardedDone = 0, guardedTotal = 0, verifiedDone = 40, verifiedTotal = 120, verifiedBytes = 0, readyItems = 0, readyBytes = 0,
      batchesTotal = 0, batchesDone = 0, freedItems = 0, freedBytes = 0,
    )
    val update = LiveJobUpdates.freeSpace(app, run)
    assertThat(update.id).isEqualTo(LiveJob.FREE_SPACE.liveId)
    assertThat(update.title).isEqualTo("Libera spazio")
    assertThat(update.text).isEqualTo("Ricontrollo le copie sul NAS: 40 di 120")
    assertThat(update.progress).isWithin(0.0001f).of(40f / 120f)
    assertThat(update.actions).isEmpty()
    assertThat(LiveJobUpdates.freeSpace(app, null).progress).isNull()
    assertCleanIntents(built(update), LiveJob.FREE_SPACE)
  }

  @Test
  fun laNotificaDelLavoroSiAggiornaESeNeVaAllaFine() {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    val manager = app.getSystemService(NotificationManager::class.java)
    val notifier = LiveJobNotifier(app, LiveJob.BACKUP)
    val first = notifier.foreground(LiveJobUpdates.backup(app, BackupProgress.NONE, stopping = false) {})
    assertThat(text(first)).isEqualTo("Sto riprendendo il backup…")
    // Come fa `JobService.setNotification`: la notifica del lavoro con il suo numero.
    manager.notify(LiveJob.BACKUP.notificationId, first)

    val running = BackupProgress.of(BackupStatus.Running(BackupKind.PHOTOS, 3, 40, 1, 2, null, BackupTrigger.USER_NOW))
    notifier.publish(LiveJobUpdates.backup(app, running, stopping = false) {})
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    val shown = shadowOf(manager).allNotifications.filter { it.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Backup di foto e video" }
    assertThat(shown.map { text(it) }).contains("3 di 40 elementi")

    notifier.end()
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    assertThat(shadowOf(manager).allNotifications.map { text(it) }).doesNotContain("3 di 40 elementi")
  }

  /**
   * Revisione della Wave 3 (M2): chi segue l'avanzamento gira su un altro filo e puo' essere gia' dentro un `publish` quando il lavoro finisce. La fine
   * ([LiveJobNotifier.endAfter]) lo ferma **e lo aspetta** prima di chiudere il Live Update: un aggiornamento che arrivasse al thread principale dopo la
   * fine aprirebbe un'attivita' nuova, non legata al lavoro (un «Backup di foto e video» con «Ferma» che nessuno toglie piu').
   */
  @Test
  fun unAggiornamentoGiaPartitoNonRestaDopoLaFineDelLavoro() = runBlocking {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    val manager = app.getSystemService(NotificationManager::class.java)
    val notifier = LiveJobNotifier(app, LiveJob.BACKUP)
    val running = BackupProgress.of(BackupStatus.Running(BackupKind.PHOTOS, 3, 40, 1, 2, null, BackupTrigger.USER_NOW))
    val inside = CountDownLatch(1)
    val release = CountDownLatch(1)
    // Come `followProgress`: e' gia' dentro la raccolta (la cancellazione non la interrompe) e pubblica quando riparte.
    val follower = launch(Dispatchers.IO) {
      inside.countDown()
      release.await()
      notifier.publish(LiveJobUpdates.backup(app, running, stopping = false) {})
    }
    assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue()
    val ending = launch(Dispatchers.IO) { notifier.endAfter(follower) }
    delay(200)
    assertWithMessage("la fine aspetta chi segue l'avanzamento").that(ending.isCompleted).isFalse()
    release.countDown()
    ending.join()
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    assertWithMessage("nessuna attivita' resta dopo la fine").that(LiveJobUpdates.notify(app).liveUpdates.active.value).isEmpty()
    assertThat(shadowOf(manager).allNotifications.map { text(it) }).doesNotContain("3 di 40 elementi")
  }

  /** Revisione della Wave 3 (M2): i due servizi chiudono il Live Update con [LiveJobNotifier.endAfter], mai con `follower.cancel()` e `end()`. */
  @Test
  fun iServiziChiudonoIlLiveUpdateDopoChiSegueLAvanzamento() {
    for (name in listOf("BackupJobService", "NasOpsJobService")) {
      val source = File("src/main/kotlin/dev/pampa/mycloudgallery/work/$name.kt").readText()
      assertWithMessage("$name: la fine aspetta chi segue l'avanzamento").that(source).contains("notifier.endAfter(follower)")
      assertWithMessage("$name: niente follower.cancel() senza attesa").that(source).doesNotContain("follower.cancel()")
    }
  }
}
