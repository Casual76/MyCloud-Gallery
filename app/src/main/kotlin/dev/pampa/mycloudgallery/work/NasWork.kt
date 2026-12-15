package dev.pampa.mycloudgallery.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.index.contract.QualityLevel
import dev.pampa.mycloudgallery.core.index.contract.UnitPriority
import dev.pampa.mycloudgallery.core.nasmedia.contract.ScanMode
import dev.pampa.mycloudgallery.core.nasops.contract.PurgeStop
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStop
import dev.pampa.mycloudgallery.core.prepare.contract.PrepControl
import dev.pampa.mycloudgallery.core.prepare.contract.PrepVerdict
import dev.pampa.mycloudgallery.feature.diagnostics.recording.DiagJob
import dev.pampa.mycloudgallery.core.rules.BackgroundActivity
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.WorkRequest
import dev.pampa.mycloudgallery.release.ReleaseWiring
import dev.pampa.mycloudgallery.core.rules.run.BatchResult
import dev.pampa.mycloudgallery.core.rules.run.CheckpointStore
import dev.pampa.mycloudgallery.core.rules.run.DetectionCap
import dev.pampa.mycloudgallery.core.rules.run.StageOutcome
import dev.pampa.mycloudgallery.core.rules.run.StagedRun
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.graph.AppGraph
import dev.pampa.mycloudgallery.graph.HeartbeatStore
import dev.pampa.mycloudgallery.nas.NasGraph
import dev.pampa.mycloudgallery.nas.NoUnitPriority
import dev.pampa.mycloudgallery.notify.NasDailySummaryWorker
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * I lavori del NAS nella Libreria (Fase 4A, P11; docs/fase4-progetto.md §1.4, §2.8, D22). Tutti **a tappe** (`StagedRun`
 * di P9: regole prima di partire, regole a meta' lotto, traffico registrato subito, 8 minuti al massimo) e dentro
 * `GalleryGraph.runIfActive` (l'azzeramento li ferma e li aspetta, R7):
 *
 * - [NasScanWorker] (`INDEX_SYNC`): verifica delle aree, rilevamento dei file nuovi (fuori casa al massimo 50 MB per giro,
 *   `DetectionCap`); ogni 6 ore e a ogni apertura dell'app se l'ultima verifica ha piu' di 15 minuti;
 * - [IndexSyncWorker] (`INDEX_SYNC`): teste e segmenti secondo la qualita' (meta, S, M); dopo ogni scansione e ogni 6 ore;
 * - [PreparationWorker] (`PREPARATION`, scrive sul NAS: `writesToNas`): solo i Preparatori, le regole decidono quando;
 * - [HqPreviewsWorker] (`HQ_PREVIEWS`): l'HQ della replica, solo con la qualita' "Alta";
 * - [NasDailySummaryWorker]: il **riepilogo giornaliero** dei problemi (proposta 12; congelamento compreso, risposta Q6).
 *
 * Fase 4B (P16, §1.4, §2.7–§2.9):
 * - [NasTrashPurgeWorker] (`INDEX_SYNC`, scrive sul NAS): la pulizia del cestino scaduto, solo dal diario locale, una volta al giorno;
 * - [IndexMaintenanceWorker] (`INDEX_SYNC`, scrive sul NAS): compattazione dell'indice e pulizia dei propri file, una volta al giorno;
 * - [PersonalSyncWorker] (`INDEX_SYNC`): i dati personali fra i dispositivi dello stesso account, ogni 6 ore e dopo ogni verifica
 *   (oltre all'accorpamento di 30 s dopo una modifica con l'app aperta, `NasOrganizer.personalChanged`);
 * - le operazioni sui file non sono lavori di WorkManager: le riprende `NasOpsJobService` (UIDT per quelle lunghe avviate dall'utente).
 *
 * I punti di ripresa stanno nel database (cursore della scansione, `HeadMark` e stati dei segmenti, unita' prenotate):
 * le tappe non hanno un punto proprio ([NoCheckpoints]).
 */
object NasWorkScheduling {

  const val SCAN_WORK = "nas-scan"
  const val SCAN_NOW_WORK = "nas-scan-now"
  const val SYNC_WORK = "nas-index-sync"
  const val SYNC_NOW_WORK = "nas-index-sync-now"
  const val PREP_WORK = "nas-preparation"
  const val PREP_NOW_WORK = "nas-preparation-now"
  const val HQ_WORK = "nas-hq-previews"
  const val HQ_NOW_WORK = "nas-hq-previews-now"
  const val SUMMARY_WORK = "nas-daily-summary"

  // Fase 4B (P16): cestino, manutenzione dell'indice, dati personali.
  const val TRASH_PURGE_WORK = "nas-trash-purge"
  const val TRASH_PURGE_NOW_WORK = "nas-trash-purge-now"
  const val MAINTENANCE_WORK = "nas-index-maintenance"
  const val MAINTENANCE_NOW_WORK = "nas-index-maintenance-now"
  const val PERSONAL_WORK = "nas-personal-sync"
  const val PERSONAL_NOW_WORK = "nas-personal-sync-now"
  const val TAG = "nas"

  // Audit 8 (Cantiere 2): la catena Head-First, la sincronizzazione personale durevole dopo una modifica e i nuovi tentativi dopo M3.
  /** Le teste prima di tutto: indice e dati personali (1–3 s), poi la scansione SMB in [SCAN_NOW_WORK]. */
  const val HEAD_NOW_WORK = "nas-head-now"

  /** Il giro dei dati personali chiesto da una modifica (preferito, nascosto): scritto subito, parte fra 30 s (accorpato). */
  const val PERSONAL_SOON_WORK = "nas-personal-sync-soon"

  /** Il giro dei dati personali rimandato da M3 (una testa ogni 5 minuti): parte quando la finestra scade. */
  const val PERSONAL_RETRY_WORK = "nas-personal-sync-retry"

  /** La pubblicazione dell'outbox rimandata da M3: una sincronizzazione dell'indice (che a fine tappa pubblica) quando la finestra scade. */
  const val OUTBOX_RETRY_WORK = "nas-outbox-retry"

  /** Negli input del giro dei dati personali della catena Head-First: a fine giro parte la scansione. */
  const val KEY_SCAN_AFTER = "nas_scan_after_head"

  // Fase I (12/11, punto 7): la ripresa dopo un'attesa delle regole, **una per lavoro** e con un nome suo: mai sulla coda del periodico ne' su quella
  // della tappa dopo (`*_NOW_WORK`), cosi' non sposta niente e si sostituisce solo con se stessa.
  const val SCAN_WAIT_WORK = "nas-scan-wait"
  const val SYNC_WAIT_WORK = "nas-index-sync-wait"
  const val PREP_WAIT_WORK = "nas-preparation-wait"
  const val HQ_WAIT_WORK = "nas-hq-previews-wait"
  const val TRASH_PURGE_WAIT_WORK = "nas-trash-purge-wait"
  const val MAINTENANCE_WAIT_WORK = "nas-index-maintenance-wait"
  const val PERSONAL_WAIT_WORK = "nas-personal-sync-wait"

  /**
   * Negli input della ripresa: **il nome unico** della ripresa che questo lavoro e' (BS2-1: la classe e' nel nome, [waitName]). Se aspetta ancora nella
   * stessa classe si mette in coda dopo di se', non al posto di se'; in un'altra classe e' un produttore come gli altri.
   */
  const val KEY_WAIT_RESUME = "nas_wait_resume"

  val PERIOD: Duration = 6.hours
  val SUMMARY_PERIOD: Duration = 24.hours

  /** Pulizia del cestino e manutenzione dell'indice: al massimo una volta al giorno (§2.8). */
  val DAILY_PERIOD: Duration = 24.hours

  /** A ogni apertura dell'app si verifica di nuovo solo se l'ultima verifica ha piu' di tanto (§1.4). */
  val VERIFY_ON_OPEN_AFTER: Duration = 15.minutes

  /** RE-11: una rete qualunque, anche senza internet (il NAS e' in LAN): vedi [LanConstraints]. */
  private fun connected(): Constraints = LanConstraints.anyNetwork()

  /** I lavori periodici: idempotente (non sposta quelli gia' pianificati). Le regole decidono comunque se si parte. */
  fun ensure(context: Context) {
    val wm = WorkManager.getInstance(context.applicationContext)
    fun periodic(name: String, request: androidx.work.PeriodicWorkRequest) = wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
    periodic(SCAN_WORK, PeriodicWorkRequestBuilder<NasScanWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(SYNC_WORK, PeriodicWorkRequestBuilder<IndexSyncWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(PREP_WORK, PeriodicWorkRequestBuilder<PreparationWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(HQ_WORK, PeriodicWorkRequestBuilder<HqPreviewsWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(SUMMARY_WORK, PeriodicWorkRequestBuilder<NasDailySummaryWorker>(SUMMARY_PERIOD.inWholeHours, TimeUnit.HOURS).addTag(TAG).build())
    // Fase 4B: le regole decidono quando (INDEX_SYNC, §2.8); i lavori non partono senza le condizioni del §2.7 (cancello, ora del NAS).
    periodic(TRASH_PURGE_WORK, PeriodicWorkRequestBuilder<NasTrashPurgeWorker>(DAILY_PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(MAINTENANCE_WORK, PeriodicWorkRequestBuilder<IndexMaintenanceWorker>(DAILY_PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
    periodic(PERSONAL_WORK, PeriodicWorkRequestBuilder<PersonalSyncWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build())
  }

  /**
   * Una verifica adesso (apertura dell'app, "aggiorna", un'operazione sui file finita): senza spostare un giro gia' in coda.
   *
   * **Audit 8 (Cantiere 2): Head-First.** Prima le **teste** (sincronizzazione dell'indice, poi dati personali: 1–3 s, le novita' degli
   * altri dispositivi compaiono subito), poi la scansione SMB lenta in sottofondo ([scanAfterHead], con il suo nome: una scansione gia' in
   * corso non tiene ferme le teste). Prima era il contrario: la scansione (minuti, su un NAS grande) teneva in coda la sincronizzazione e le
   * eliminazioni, i nascosti e le foto nuove degli altri dispositivi arrivavano solo dopo. Finita la scansione, una sincronizzazione di coda
   * ([syncAfterScan]) porta la preparazione dei file appena trovati, come faceva la catena di prima.
   */
  fun scanNow(context: Context) {
    val wm = WorkManager.getInstance(context.applicationContext)
    wm.beginUniqueWork(HEAD_NOW_WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<IndexSyncWorker>().setConstraints(connected()).addTag(TAG).build())
      .then(
        OneTimeWorkRequestBuilder<PersonalSyncWorker>()
          .setConstraints(connected())
          .setInputData(workDataOf(KEY_SCAN_AFTER to true))
          .addTag(TAG)
          .build(),
      )
      .enqueue()
  }

  /** Audit 8: la scansione SMB dopo le teste della catena Head-First (`KEEP`: una gia' in coda o in corso resta quella). */
  fun scanAfterHead(context: Context) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
      SCAN_NOW_WORK,
      ExistingWorkPolicy.KEEP,
      OneTimeWorkRequestBuilder<NasScanWorker>().setConstraints(connected()).addTag(TAG).build(),
    )
  }

  /**
   * Audit 8: finita una scansione, una sincronizzazione dell'indice (`KEEP`): i file appena trovati vanno preparati ([prepareAfterSync]) e
   * le identita' adottate. E' la coda della catena di prima (verifica, poi indice), ora dopo la scansione.
   */
  fun syncAfterScan(context: Context, outcome: StageOutcome?) {
    if (outcome !is StageOutcome.Finished) return
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
      SYNC_NOW_WORK,
      ExistingWorkPolicy.KEEP,
      OneTimeWorkRequestBuilder<IndexSyncWorker>().setConstraints(connected()).addTag(TAG).build(),
    )
  }

  /**
   * Audit 8: un preferito o un nascosto appena cambiato arriva agli altri dispositivi **anche se l'app si chiude subito**. Il lavoro e' scritto
   * adesso e parte fra [delay] (l'accorpamento di 30 s, §2.9): `REPLACE` = vale l'ultima modifica (il timer riparte, come l'accorpamento nel
   * processo). Stesse regole e stessa rete degli altri lavori del NAS.
   */
  fun personalSoon(context: Context, delay: Duration) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(PERSONAL_SOON_WORK, ExistingWorkPolicy.REPLACE, delayed<PersonalSyncWorker>(delay))
  }

  /**
   * Audit 8: il giro dei dati personali che M3 ha rimandato ([delay] = quando scade la finestra). `APPEND_OR_REPLACE`: chiesto da un giro che
   * sta girando, va in coda dopo di lui (con `KEEP` sarebbe scartato proprio da chi lo chiede).
   */
  fun personalRetry(context: Context, delay: Duration) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(PERSONAL_RETRY_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, delayed<PersonalSyncWorker>(delay))
  }

  /**
   * Audit 8: la pubblicazione dell'outbox che M3 ha rimandato ([delay] = quando scade la finestra), se il processo muore prima del tentativo
   * nel processo (`NasGraph`): una sincronizzazione dell'indice, che a fine tappa pubblica l'outbox ([NasStages.sync]).
   */
  fun outboxRetry(context: Context, delay: Duration) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(OUTBOX_RETRY_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, delayed<IndexSyncWorker>(delay))
  }

  private inline fun <reified W : ListenableWorker> delayed(delay: Duration): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<W>()
      .setConstraints(connected())
      .setInitialDelay(delay.inWholeMilliseconds.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
      .addTag(TAG)
      .build()

  /** Le novita' dell'indice possono aver bisogno delle anteprime prima dell'AI; il vecchio cooldown resta intatto. */
  internal fun prepareAfterSync(context: Context, job: DiagJob, outcome: StageOutcome?) {
    if (job != DiagJob.INDEX_SYNC || outcome !is StageOutcome.Finished) return
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
      PREP_NOW_WORK,
      ExistingWorkPolicy.KEEP,
      OneTimeWorkRequestBuilder<PreparationWorker>().setConstraints(connected()).addTag(TAG).build(),
    )
  }

  /**
   * F12, O-B16 (prove sul campo): dopo un cambio di qualita' delle anteprime la pagina dice "sto adattando lo spazio" ma la convergenza la fanno
   * i giri di sincronizzazione dell'indice (scaricano le classi nuove e, scendendo, rilasciano le vecchie), che prima aspettavano le 6 ore del giro
   * periodico. Ora il cambio ne accoda subito uno (e, salendo ad "Alta", anche lo scaricamento dell'HQ): lo stesso lavoro del periodico, quindi
   * **con le stesse regole delle attivita'** (rete, carica, fascia, traffico, `StagedRun`), che decidono se parte adesso o aspetta. Non scavalca
   * niente: se le regole dicono "aspetta", il lavoro aspetta. Accodato dopo uno gia' in corso (`APPEND_OR_REPLACE`): un giro iniziato con le
   * classi di prima non vale per il livello nuovo.
   */
  fun convergeNow(context: Context, level: QualityLevel) {
    val wm = WorkManager.getInstance(context.applicationContext)
    wm.enqueueUniqueWork(SYNC_NOW_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<IndexSyncWorker>().setConstraints(connected()).addTag(TAG).build())
    if (level == QualityLevel.HIGH) {
      wm.enqueueUniqueWork(HQ_NOW_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<HqPreviewsWorker>().setConstraints(connected()).addTag(TAG).build())
    }
  }

  /** La tappa dopo, per un lavoro che ha lasciato altro da fare ([StageOutcome.Yielded]). */
  fun continueLater(context: Context, name: String, request: androidx.work.OneTimeWorkRequest) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(name, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
  }

  /**
   * **Fase I (12/11, punto 7): un'attesa delle regole riprogramma anche i lavori del NAS.** Prima un lavoro fermato dal caldo (o dalla carica, dalla
   * fascia, dal risparmio energetico) aspettava il giro periodico: sul telefono dell'utente Preparazione e scansione sono rimaste a +3 h 40 mentre
   * l'app diceva «riprende da solo». Adesso la regola unica di [RuleWaits.followUpOf], la stessa del backup, del calcolo AI e dei volti:
   * - **cosa**: il ritardo esatto dove c'e' (l'inizio della fascia), il vincolo della carica dove la regola la chiede, altrimenti un ritardo che
   *   **cresce** (caldo 5, 10, 20, 40, 60 minuti; risparmio energetico 15, 30, 60) **fino al tetto** di un'ora: mai un ciclo stretto che tiene sveglio
   *   un telefono caldo. La ripresa rilegge le regole (anche l'headroom termico, che nessun ascoltatore vede);
   * - **cosa no**: le attese che non sono una regola da aspettare (NAS spento, rete, congelamento, tetto dei dati, profilo, limiti di Android) non
   *   programmano niente, come oggi (`followUpOf` da' null): riprendono il periodico, l'apertura dell'app, la rete;
   * - **una sola** ripresa per lavoro **e per classe di attesa** ([waitName], BS2-1), e **nessuno la cancella**: chi non e' quella ripresa (il periodico,
   *   la tappa dopo, «verifica adesso», una ripresa di un'altra classe) usa `KEEP` e lascia alla ripresa gia' registrata, in coda o in corso, la sua scadenza
   *   e il suo successore (BS-2 della critica: con `REPLACE` e una lettura dello stato prima, una ripresa diventata RUNNING fra la lettura e l'accodamento
   *   veniva cancellata a meta' tappa; la transizione di WorkManager non si puo' rendere atomica da qui). Solo la ripresa che aspetta ancora nella sua
   *   classe si mette in coda dopo di se' (`APPEND_OR_REPLACE`);
   * - **le classi** (BS2-1): `KEEP` conserva anche il vincolo della ripresa che c'e'. In un nome solo, una ripresa «corrente» (vincolata alla carica)
   *   faceva scartare quella «caldo» chiesta dopo, e con il telefono mai collegato la ripresa restava in coda per sempre; una ripresa per la fascia di
   *   prima teneva il suo ritardo lungo dopo un cambio di fascia. Ora la carica, ogni inizio di fascia e le scale (caldo, risparmio energetico) hanno
   *   nomi diversi: si scarta solo una richiesta della stessa classe, che ha lo stesso vincolo e un ritardo dello stesso genere (nella scala al piu'
   *   un'ora: si rinuncia all'azzeramento immediato quando una ripresa c'e' gia'). Due riprese di classi diverse dello stesso lavoro possono stare in
   *   coda insieme: rileggono le regole, e i corpi delle tappe sono serializzati dai loro lucchetti. I vincoli restano quelli esatti. Limiti noti
   *   (BS3-3 del critico, giro 3): una ripresa «carica» di una regola poi tolta resta in coda finche' non arriva la carica (non blocca: il lavoro
   *   riparte dalle altre classi), e dopo piu' cambi di fascia possono scadere riprese vecchie che fanno un giro a vuoto (qualche risveglio in piu');
   * - **vincoli**: la rete dei lavori del NAS ([LanConstraints], la stessa del periodico), piu' la carica se la regola la chiede. Mai piu' larghi.
   *
   * [input] sono gli input del lavoro che aspetta: il tentativo ([RuleWaits.KEY_ATTEMPT]) e quale ripresa e' ([KEY_WAIT_RESUME]).
   * @return vero se ha chiesto una ripresa (con `KEEP` WorkManager la scarta se ce n'e' gia' una della stessa classe).
   */
  fun afterWait(
    context: Context,
    name: String,
    worker: Class<out ListenableWorker>,
    wait: WaitReason,
    input: Data,
    now: LocalDateTime = LocalDateTime.now(),
  ): Boolean {
    val follow = RuleWaits.followUpOf(wait, now, input.getInt(RuleWaits.KEY_ATTEMPT, 0)) ?: return false
    val target = waitName(name, wait)
    val fromResume = input.getString(KEY_WAIT_RESUME) == target
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(target, waitPolicy(fromResume), waitRequest(worker, follow, target))
    return true
  }

  /**
   * Il nome unico della ripresa di [base] per [wait] (BS2-1): la **classe** dell'attesa e' nel nome. La carica (corrente, batteria: il vincolo della carica)
   * `-power`; la fascia `-window-HHmm` con l'ora d'inizio (un cambio di fascia e' un'altra ripresa); le scale (caldo, risparmio energetico, solo ritardo) il
   * nome di base. Pura, provata su JVM.
   */
  fun waitName(base: String, wait: WaitReason): String = when (wait) {
    WaitReason.NeedsPower, is WaitReason.BatteryLow -> "$base$POWER_SUFFIX"
    is WaitReason.OutsideWindow -> base + WINDOW_SUFFIX + wait.nextStart.hour.toString().padStart(2, '0') + wait.nextStart.minute.toString().padStart(2, '0')
    else -> base
  }

  private const val POWER_SUFFIX = "-power"
  private const val WINDOW_SUFFIX = "-window-"

  /**
   * Come mettere in coda la ripresa (punto 7, BS-2): la ripresa stessa, nella sua classe, dopo di se'; chiunque altro senza toccare quella che c'e'. Pura,
   * provata su JVM.
   */
  fun waitPolicy(fromResume: Boolean): ExistingWorkPolicy = if (fromResume) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP

  /** La richiesta della ripresa [name]: la rete dei lavori del NAS piu' i vincoli della regola, il ritardo e il tentativo della regola unica. */
  fun waitRequest(worker: Class<out ListenableWorker>, follow: RuleWaits.FollowUp, name: String): OneTimeWorkRequest =
    OneTimeWorkRequest.Builder(worker)
      .setConstraints(follow.constraints(LanConstraints.builder()))
      .setInitialDelay(follow.delay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
      .setInputData(workDataOf(RuleWaits.KEY_ATTEMPT to follow.attempt, KEY_WAIT_RESUME to name))
      .addTag(TAG)
      .build()
}

/**
 * **Il lotto di preparazione ha lasciato altro da fare?** (pacchetto B, BS-3). Il tempo del lotto ([PrepStop.BUDGET]) **e lo stop delle regole** ([PrepStop.RULES]: la batteria sotto il livello, la
 * fascia che si chiude...) lasciano lavoro: `StagedRun` li rivaluta e dice `Stopped` con il motivo, e da li' si riprende (`RuleWaits`, in carica per la batteria). Prima lo stop delle regole
 * contava come lavoro finito: la tappa diventava `Finished` e nessuna ripresa partiva. Gli altri esiti ([PrepStop.NO_WORK], [PrepStop.UNAVAILABLE], ...) restano come prima. Pura, provata su JVM.
 */
internal fun preparationHasMore(stopped: dev.pampa.mycloudgallery.core.prepare.contract.PrepStop?): Boolean =
  stopped == dev.pampa.mycloudgallery.core.prepare.contract.PrepStop.BUDGET || stopped == dev.pampa.mycloudgallery.core.prepare.contract.PrepStop.RULES

/**
 * **Audit 8 (Cantiere 2):** quando riprovare dopo un `TooSoon` di M3 (una testa ogni 5 minuti per share: indice, dati personali). Pura, provata su
 * JVM: la scadenza in ora del NAS diventa un'attesa, con un piccolo margine (l'ora del NAS letta adesso e quella del pubblicatore non sono lo
 * stesso istante) e un tetto (un'ora del NAS strana non rimanda di giorni). Senza ora del NAS nota si aspetta una finestra intera.
 */
object NasRetryDelays {
  /** Il margine dopo la scadenza. */
  val MARGIN: Duration = 2.seconds

  /** La finestra di M3 (`TrustLimits.HEAD_MIN_INTERVAL_MILLIS`): l'attesa quando l'ora del NAS non e' nota. */
  val WINDOW: Duration = 5.minutes

  /** Mai piu' di tanto: una scadenza lontana e' un'ora del NAS sbagliata, non una regola. */
  val MAX: Duration = 15.minutes

  /** L'attesa fino a [retryAtNas] (ora del NAS), vista adesso [nowNas]: almeno [MARGIN], al piu' [MAX]. */
  fun delayUntil(retryAtNas: Long, nowNas: Long?): Duration {
    if (nowNas == null) return WINDOW + MARGIN
    val left = (retryAtNas - nowNas).coerceAtLeast(0L)
    return (left.milliseconds + MARGIN).coerceAtMost(MAX)
  }

  /** La scadenza di un esito di pubblicazione dell'indice, se e' un `TooSoon`. */
  fun retryAtOf(outcome: dev.pampa.mycloudgallery.core.index.contract.PublishOutcome?): Long? =
    (outcome as? dev.pampa.mycloudgallery.core.index.contract.PublishOutcome.TooSoon)?.retryAtNasMillis
}

/** Fase I (punto 7): che cosa fa un lavoro del NAS dopo una tappa. Pura, provata su JVM. */
sealed interface NasFollowUp {
  /** Finito, niente da fare, o una conferma che chiede la pagina: niente. */
  data object None : NasFollowUp

  /** Altro da fare ([StageOutcome.Yielded]): la tappa dopo, come prima. */
  data object Continue : NasFollowUp

  /** Le regole non lasciano partire o hanno fermato la tappa: la ripresa, se la regola ne chiede una ([NasWorkScheduling.afterWait]). */
  data class Wait(val reason: WaitReason) : NasFollowUp

  companion object {
    fun of(outcome: StageOutcome?): NasFollowUp = when (outcome) {
      is StageOutcome.Yielded -> Continue
      is StageOutcome.Waiting -> Wait(outcome.reason)
      is StageOutcome.Stopped -> Wait(outcome.reason)
      is StageOutcome.Finished, is StageOutcome.NeedsConfirmation, null -> None
    }
  }
}

/** Nessun punto di ripresa proprio: la scansione, l'indice e la preparazione salvano il loro nel database. */
object NoCheckpoints : CheckpointStore<Unit> {
  override suspend fun load(): Unit? = null

  override suspend fun save(checkpoint: Unit) = Unit

  override suspend fun clear() = Unit
}

/**
 * Il protocollo delle tappe applicato al NAS: lotti brevi ([SLICE]) fra un controllo delle regole e l'altro, il traffico
 * registrato dopo ogni lotto (i lettori del NAS non lo dicono a meta' lotto), la fine quando il lavoro e' finito o la tappa
 * si ferma. Testabile senza WorkManager (`NasStagesTest`).
 */
class NasStages(private val graph: AppGraph, private val nas: NasGraph, private val noBackup: File) {

  val scanBeat = HeartbeatStore(File(noBackup, HEARTBEAT_SCAN))
  val syncBeat = HeartbeatStore(File(noBackup, HEARTBEAT_SYNC))
  val prepBeat = HeartbeatStore(File(noBackup, HEARTBEAT_PREP))

  private fun stage(request: WorkRequest, capped: Boolean = false) = StagedRun(
    request = request,
    // RE-3: il motore delle regole preceduto dall'attesa della rete (un solo punto per tutti i lavori a tappe).
    rules = graph.stageRules(),
    ledger = graph.trafficLedger,
    checkpoints = NoCheckpoints,
    roundCap = if (capped) DetectionCap::forNetwork else null,
  )

  /** Una tappa di scansione (`INDEX_SYNC`): verifica di tutte le aree, rilevamento con il tetto fuori casa (D22). */
  suspend fun scan(mode: ScanMode = ScanMode.Verify): StageOutcome {
    nas.start()
    var read = false
    val outcome = stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC), capped = true).run({ scope, _ ->
      val cap = DetectionCap.byteCap(scope.request, scope.run)
      val reports = graph.quietly { nas.scan(mode, SLICE, detectionByteCap = cap) } ?: return@run BatchResult(hasMore = false)
      scope.record(reports.sumOf { it.bytesRead })
      if (readSomething(reports)) read = true
      BatchResult(hasMore = reports.isEmpty() || reports.any { !it.complete && it.stoppedBy != null && it.stoppedBy !in FINAL_STOPS })
    })
    // NA-8: il battito dice "ho guardato il NAS"; una tappa che non ha letto niente (share negata, NAS spento) non lo e'. Prima batteva
    // lo stesso, e "fermo da N giorni" del riepilogo giornaliero non compariva mai.
    if (outcome is StageOutcome.Finished && read) scanBeat.beat(graph.platform.deviceNow())
    return outcome
  }

  /** Una tappa di sincronizzazione dell'indice (`INDEX_SYNC`): meta, miniature S e M secondo la qualita' (D16). */
  suspend fun sync(): StageOutcome {
    nas.start()
    val outcome = stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC)).run({ scope, _ ->
      // D23 (Q7): sui dati mobili solo metadati e cio' che e' sullo schermo; le miniature aspettano il Wi-Fi.
      val mobile = scope.network == NetworkClass.MOBILE || scope.network == NetworkClass.ROAMING
      val report = graph.quietly { nas.syncIndex(SLICE, visibleOnly = mobile) } ?: return@run BatchResult(hasMore = false)
      scope.record(report.bytesDownloaded)
      // Audit 8 (Cantiere 2): a sincronizzazione finita si pubblica anche cio' che aspetta nell'outbox (lapidi, file nuovi rimandati da M3):
      // e' cosi' che il tentativo durevole dopo un `TooSoon` (`OUTBOX_RETRY_WORK`) pubblica. Mai sui dati mobili (le miniature pesano).
      if (report.complete && !mobile) nas.flushOutbox()
      BatchResult(hasMore = !report.complete)
    })
    if (outcome is StageOutcome.Finished) syncBeat.beat(graph.platform.deviceNow())
    // Fase 10 (P13, §2.8 "Lettura", Q8 (a)): il manifest firmato, con la sessione di questo giro, al piu' una volta ogni 24 ore (un file, 64 KiB al piu'). R2: anche
    // dopo una tappa lasciata a meta' (`Yielded`), non solo finita: una sincronizzazione che non finisce mai non deve tenere lontano il blocco.
    ReleaseWiring.reads(graph).afterIndexSync(outcome)
    return outcome
  }

  /**
   * Una tappa di preparazione (`PREPARATION`, scrive sul NAS: con una share congelata non parte, D10). [priority] = le unita' da preparare
   * per prime (Fase 5A, D36: le copie del NAS che aspettano la miniatura per il confronto delle copie simili).
   */
  suspend fun prepare(priority: UnitPriority = NoUnitPriority): StageOutcome {
    nas.start()
    val outcome = stage(WorkRequest.Background(BackgroundActivity.PREPARATION, writesToNas = true)).run({ scope, _ ->
      val control = PrepControl {
        when {
          !scope.proceed() -> PrepVerdict.Stop()
          // Piano col telefono caldo e (OB-3) con l'app in uso: un media per volta e una pausa fra l'uno e l'altro.
          scope.pace.slow -> PrepVerdict.Slow
          else -> PrepVerdict.Continue
        }
      }
      // OB-3: con l'app in uso i thread della preparazione (decodifica, riduzione, impronte) scendono di priorita'.
      val result = graph.quietly { nas.prepare(SLICE, control, priority) } ?: return@run BatchResult(hasMore = false)
      scope.record(result.bytesRead)
      nas.flushOutbox()
      BatchResult(hasMore = preparationHasMore(result.stoppedBy))
    })
    if (outcome is StageOutcome.Finished) prepBeat.beat(graph.platform.deviceNow())
    return outcome
  }

  // --- Fase 4B (P16, §2.7, §2.8, §2.9) ---------------------------------------------------------------------------------------

  /**
   * Una tappa di pulizia del cestino scaduto (`INDEX_SYNC` + condizioni del §2.7, scrive sul NAS: con una share congelata non parte):
   * **solo dal diario locale** di questo dispositivo, 30 giorni di ora del NAS, tetti per giro, mai con un salto dell'ora (E-D4).
   */
  suspend fun purgeTrash(): StageOutcome? {
    nas.start()
    if (nas.organizer.parts == null) return null
    return stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC, writesToNas = true)).run({ scope, _ ->
      val report = nas.organizer.purgeTrash(SLICE) ?: return@run BatchResult(hasMore = false)
      scope.record(0)
      BatchResult(hasMore = report.stoppedBy == PurgeStop.BUDGET)
    })
  }

  /** Una tappa di manutenzione dell'indice: compattazione e pulizia dei propri file (M6), una volta al giorno per share. */
  suspend fun maintainIndex(): StageOutcome? {
    nas.start()
    if (nas.organizer.parts == null) return null
    return stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC, writesToNas = true)).run({ scope, _ ->
      val report = nas.organizer.maintainIndex(SLICE) ?: return@run BatchResult(hasMore = false)
      scope.record(0)
      BatchResult(hasMore = report.clean.stoppedBy == PurgeStop.BUDGET)
    })
  }

  /**
   * Una tappa di sincronizzazione dei dati personali (`INDEX_SYNC`, §2.9). Non e' `writesToNas`: anche con una share congelata si
   * leggono i dati degli altri dispositivi; se pubblicare lo decide la sincronizzazione (D31, D10, D32).
   */
  suspend fun syncPersonal(): StageOutcome? {
    nas.start()
    if (nas.organizer.parts?.personalSync == null) return null
    return stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC)).run({ scope, _ ->
      val report = nas.organizer.syncPersonal(SLICE) ?: return@run BatchResult(hasMore = false)
      scope.record(0)
      BatchResult(hasMore = report.stoppedBy == PersonalStop.BUDGET)
    })
  }

  /**
   * Fase 7 (P13, §1.4): il giro degli album condivisi nel giro dell'indice, dopo indice e dati personali (`INDEX_SYNC`, D30: solo le share che la
   * recinzione permette). [round] e' `AlbumsGraph.syncRound`: replica, pubblicazione del mio contributo, copie degli album chiusi, un passo della
   * condivisione; vero se e' finito. Non e' `writesToNas`: la replica legge anche con una share congelata, il pubblicatore ha il suo cancello.
   */
  suspend fun albums(round: suspend (Duration) -> Boolean, bytes: () -> Long = { 0L }): StageOutcome {
    nas.start()
    return stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC)).run({ scope, _ ->
      val done = round(SLICE)
      // R2 (revisione di sicurezza della Fase 7): i byte che il giro degli album ha letto dal NAS contano nel traffico del lavoro.
      scope.record(bytes())
      BatchResult(hasMore = !done)
    })
  }

  /**
   * Fase 8 (P13, §1.4): il giro dei volti nel giro dell'indice, **dopo** i dati personali (`INDEX_SYNC`): prima un giro dei dati personali (D30: la
   * generazione e' fresca solo dopo un giro completo di questo processo, e gli altri dispositivi ci dicono se Persone e' ancora accesa), poi [round]
   * (`FacesGraph.syncRound`: replica, pubblicazione, pulizia del NAS). Non e' `writesToNas`: la replica legge anche con una share congelata, il
   * pubblicatore ha il suo cancello. Vero se il giro e' finito.
   */
  suspend fun faces(round: suspend (Duration) -> Boolean, bytes: () -> Long = { 0L }): StageOutcome {
    nas.start()
    return stage(WorkRequest.Background(BackgroundActivity.INDEX_SYNC)).run({ scope, _ ->
      nas.organizer.syncPersonal(SLICE)
      val done = round(SLICE)
      scope.record(bytes())
      BatchResult(hasMore = !done)
    })
  }

  /** Una tappa di scaricamento dell'HQ (`HQ_PREVIEWS`), solo con la qualita' "Alta" (D16). */
  suspend fun hqPreviews(): StageOutcome? {
    nas.start()
    if (nas.quality.value?.level != QualityLevel.HIGH) return null
    return stage(WorkRequest.Background(BackgroundActivity.HQ_PREVIEWS)).run({ scope, _ ->
      val report = nas.syncIndex(SLICE) ?: return@run BatchResult(hasMore = false)
      scope.record(report.bytesDownloaded)
      BatchResult(hasMore = !report.complete)
    })
  }

  companion object {
    /** Un lotto: abbastanza lungo per lavorare, abbastanza breve per fermarsi presto se le regole cambiano. */
    val SLICE: Duration = 60.seconds

    /** NA-8: almeno un'area e' stata elencata davvero in questi giri (una cartella letta): solo allora c'e' un battito da registrare. */
    internal fun readSomething(reports: List<dev.pampa.mycloudgallery.core.nasmedia.contract.ScanReport>): Boolean = reports.any { it.folders > 0 }

    const val HEARTBEAT_SCAN = "heartbeat-nas-scan"
    const val HEARTBEAT_SYNC = "heartbeat-nas-sync"
    const val HEARTBEAT_PREP = "heartbeat-nas-prep"

    /** Fermate che non si riprendono subito (congelata, non raggiungibile, tetto di giro): la tappa finisce qui. */
    private val FINAL_STOPS = setOf(
      dev.pampa.mycloudgallery.core.nasmedia.contract.ScanStop.FROZEN,
      dev.pampa.mycloudgallery.core.nasmedia.contract.ScanStop.UNAVAILABLE,
      dev.pampa.mycloudgallery.core.nasmedia.contract.ScanStop.BYTE_CAP,
    )
  }
}

/** La parte comune dei lavori del NAS: niente senza NAS, niente nella variante di misura, tutto dentro `runIfActive`. */
abstract class NasWorker(
  appContext: Context,
  params: WorkerParameters,
  protected val gallery: GalleryGraph,
  protected val graph: AppGraph,
) : CoroutineWorker(appContext, params) {

  protected abstract val tag: String

  /** Il lavoro, per l'anello della Diagnostica (solo il nome fisso, RE-4). */
  protected abstract val diagJob: DiagJob

  protected abstract suspend fun stage(stages: NasStages): StageOutcome?

  /**
   * Dopo la tappa si chiede un giro del confronto delle copie simili (Fase 5A, D36, §2.12): per la sincronizzazione dell'indice e quella dei
   * dati personali, che portano miniature e scelte nuove. A tappe, su `Dispatchers.Default`, dentro `runIfActive`; chi lo chiede non aspetta.
   */
  protected open val triggersSimilarCopies: Boolean = false

  /** Il lavoro della tappa dopo, se questa ha lasciato altro da fare. */
  protected abstract fun continuation(): Pair<String, androidx.work.OneTimeWorkRequest>?

  /** Fase I (punto 7): il nome della ripresa dopo un'attesa delle regole ([NasWorkScheduling.afterWait]); ogni lavoro del NAS ha la sua. */
  protected abstract val waitWork: String

  // Wave A3 (P1-5): come `BackupWorker` (A5), tutto su `Dispatchers.IO` (catalogo, MediaStore, NAS), mai sui thread di calcolo di `CoroutineWorker`.
  final override suspend fun doWork(): Result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { work() }

  private suspend fun work(): Result {
    val nas = gallery.nas ?: return Result.success()
    if (!gallery.backgroundWorkAllowed) return Result.success()
    // D-7 (prove sul campo): in un processo appena nato (il giro periodico parte di solito a processo morto) lo stato del dispositivo puo' passare
    // un attimo per "non configurato" e `runIfActive` rispondeva "niente da fare": il lavoro finiva consumato. Si aspetta, poco, la famiglia pronta.
    gallery.awaitReady(COLD_START_WAIT)
    val outcome = try {
      gallery.runIfActive { NasStages(graph, nas, applicationContext.noBackupFilesDir).let { stage(it) } }
    } catch (e: kotlinx.coroutines.CancellationException) {
      // Android ha fermato il lavoro: il motivo si salva (prima non si leggeva) e, se e' un limite, arriva alle regole (RE-4, RE-7).
      StopReports.report(graph, diagJob, StopReports.reasonOf(this))
      throw e
    } catch (e: Exception) {
      GalleryLog.e(tag, e) { "tappa non riuscita" }
      graph.events.jobFailed(diagJob)
      return Result.success()
    }
    GalleryLog.d(tag) { "tappa: ${outcome?.javaClass?.simpleName}" }
    outcome?.let { graph.events.stage(diagJob, it) }
    if (triggersSimilarCopies && outcome != null) gallery.similarCopies?.requestRun()
    // La scansione/sincronizzazione appena conclusa non deve lasciare la preparazione al giro periodico o a un vecchio ritardo.
    NasWorkScheduling.prepareAfterSync(applicationContext, diagJob, outcome)
    // Fase 6 (P11, §1.4): dopo la sincronizzazione e la preparazione un giro del calcolo AI (lavoro unico, KEEP; senza il ruolo finisce subito).
    if (outcome is StageOutcome.Finished && (diagJob == DiagJob.INDEX_SYNC || diagJob == DiagJob.PREPARATION)) {
      AiWorkScheduling.afterNews(applicationContext)
      // Fase 8 (CA-4, correzioni C): anche un giro del calcolo dei volti, con le regole di sottofondo, **se Persone e' accesa per l'account** (P13-7: «un giro del
      // calcolo dei volti dopo un giro con novita'»). Prima `FacesWorkScheduling.afterNews` non aveva chiamanti e le foto nuove aspettavano il periodico da 6 ore.
      FacesWorkScheduling.afterNewsIfOn(applicationContext, FacesWorkScheduling.settingOf(gallery))
    }
    when (val next = NasFollowUp.of(outcome)) {
      NasFollowUp.Continue -> continuation()?.let { (name, request) -> NasWorkScheduling.continueLater(applicationContext, name, request) }
      // Fase I (punto 7): un'attesa delle regole riprogramma con la regola unica (prima: il giro periodico, fino a 6 ore).
      is NasFollowUp.Wait -> try {
        NasWorkScheduling.afterWait(applicationContext, waitWork, javaClass, next.reason, inputData)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        GalleryLog.w(tag) { "ripresa dopo l'attesa non programmata: ${e.javaClass.simpleName}" }
      }
      NasFollowUp.None -> Unit
    }
    return Result.success()
  }
}

@HiltWorker
class NasScanWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "NasScanWorker"
  override val diagJob: DiagJob = DiagJob.NAS_SCAN
  override val waitWork: String = NasWorkScheduling.SCAN_WAIT_WORK

  override suspend fun stage(stages: NasStages): StageOutcome = stages.scan().also { outcome ->
    // Audit 8 (Head-First): la scansione e' l'ultima della catena; la sincronizzazione di coda porta la preparazione dei file appena trovati.
    try {
      NasWorkScheduling.syncAfterScan(applicationContext, outcome)
    } catch (e: Exception) {
      GalleryLog.w(tag) { "sincronizzazione dopo la scansione non programmata: ${e.javaClass.simpleName}" }
    }
    // VE-10 (Fase 5B): a scansione finita le versioni ferme perche' il PC aveva cambiato il file ripartono con il lavoro del loro tipo (la
    // scansione ha registrato il file del PC). Prima aspettavano il giro periodico, fino a 12 ore. Solo il diario: nessun polling.
    if (outcome is StageOutcome.Finished) {
      try {
        gallery.backup?.afterNasScan()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        GalleryLog.w(tag) { "versioni ferme non richieste dopo la scansione: ${e.javaClass.simpleName}" }
      }
    }
  }

  override fun continuation() = NasWorkScheduling.SCAN_NOW_WORK to OneTimeWorkRequestBuilder<NasScanWorker>().addTag(NasWorkScheduling.TAG).build()
}

@HiltWorker
class IndexSyncWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
  /** Fase 7 (P13): gli album condivisi girano qui, dopo l'indice (i dati personali li porta `PersonalSyncWorker`, e gli album li seguono da soli). */
  private val albums: dev.pampa.mycloudgallery.albums.AlbumsGraph,
  /** Fase 8 (P13, §1.4): la sincronizzazione dei volti gira qui, **dopo** i dati personali (cosi' la generazione e' fresca, D30). */
  private val faces: dev.pampa.mycloudgallery.faces.FacesGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "IndexSyncWorker"
  override val diagJob: DiagJob = DiagJob.INDEX_SYNC
  override val waitWork: String = NasWorkScheduling.SYNC_WAIT_WORK

  override val triggersSimilarCopies: Boolean = true

  override suspend fun stage(stages: NasStages): StageOutcome = stages.sync().also { outcome ->
    // L'esito del lavoro resta quello dell'indice: un giro degli album fermo dalle regole o incompleto riprende al giro dopo.
    if (outcome is StageOutcome.Finished) {
      try {
        stages.albums({ budget -> albums.syncRound(budget) }, { albums.lastRoundBytes })
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        dev.pampa.mycloudgallery.core.common.log.GalleryLog.w(tag) { "giro degli album non fatto: ${e.javaClass.simpleName}" }
      }
      // Fase 8 (P13): un giro dei dati personali (la generazione torna fresca) e poi quello dei volti; un errore non cambia l'esito del lavoro dell'indice.
      try {
        stages.faces({ budget -> faces.syncRound(budget) }, { faces.lastRoundBytes })
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        dev.pampa.mycloudgallery.core.common.log.GalleryLog.w(tag) { "giro dei volti non fatto: ${e.javaClass.simpleName}" }
      }
    }
  }

  override fun continuation() = NasWorkScheduling.SYNC_NOW_WORK to OneTimeWorkRequestBuilder<IndexSyncWorker>().addTag(NasWorkScheduling.TAG).build()
}

@HiltWorker
class PreparationWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "PreparationWorker"
  override val triggersSimilarCopies: Boolean = true
  override val diagJob: DiagJob = DiagJob.PREPARATION
  override val waitWork: String = NasWorkScheduling.PREP_WAIT_WORK

  override suspend fun stage(stages: NasStages): StageOutcome = stages.prepare(gallery.similarCopies?.priority ?: NoUnitPriority)

  override fun continuation() = NasWorkScheduling.PREP_NOW_WORK to OneTimeWorkRequestBuilder<PreparationWorker>().addTag(NasWorkScheduling.TAG).build()
}

/** Fase 4B: la pulizia del cestino scaduto del NAS (§2.7, D25, E-D4), una volta al giorno. */
@HiltWorker
class NasTrashPurgeWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "NasTrashPurgeWorker"
  override val diagJob: DiagJob = DiagJob.TRASH_PURGE
  override val waitWork: String = NasWorkScheduling.TRASH_PURGE_WAIT_WORK

  override suspend fun stage(stages: NasStages): StageOutcome? = stages.purgeTrash()

  override fun continuation() =
    NasWorkScheduling.TRASH_PURGE_NOW_WORK to OneTimeWorkRequestBuilder<NasTrashPurgeWorker>().addTag(NasWorkScheduling.TAG).build()
}

/** Fase 4B: la compattazione dell'indice e la pulizia dei propri file (M6), una volta al giorno. */
@HiltWorker
class IndexMaintenanceWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
  /** Fase 8 (P13): la pulizia dei propri file dei volti sul NAS accanto alla pulizia degli altri propri file (M6). */
  private val faces: dev.pampa.mycloudgallery.faces.FacesGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "IndexMaintenanceWorker"
  override val diagJob: DiagJob = DiagJob.INDEX_MAINTENANCE
  override val waitWork: String = NasWorkScheduling.MAINTENANCE_WAIT_WORK

  override suspend fun stage(stages: NasStages): StageOutcome? = stages.maintainIndex().also {
    try {
      faces.maintain(NasStages.SLICE)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.w(tag) { "pulizia dei file dei volti non fatta: ${e.javaClass.simpleName}" }
    }
  }

  override fun continuation() =
    NasWorkScheduling.MAINTENANCE_NOW_WORK to OneTimeWorkRequestBuilder<IndexMaintenanceWorker>().addTag(NasWorkScheduling.TAG).build()
}

/** Fase 4B: i dati personali fra i dispositivi dello stesso account (§2.9, `INDEX_SYNC`). */
@HiltWorker
class PersonalSyncWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "PersonalSyncWorker"
  override val diagJob: DiagJob = DiagJob.PERSONAL_SYNC
  override val waitWork: String = NasWorkScheduling.PERSONAL_WAIT_WORK

  override val triggersSimilarCopies: Boolean = true

  /**
   * Audit 8 (Head-First): nella catena di `scanNow` questo giro e' l'ultima testa; finito (o fallito: la scansione non si perde), parte la
   * scansione SMB ([NasWorkScheduling.scanAfterHead]).
   */
  override suspend fun stage(stages: NasStages): StageOutcome? = try {
    stages.syncPersonal()
  } finally {
    if (inputData.getBoolean(NasWorkScheduling.KEY_SCAN_AFTER, false)) {
      try {
        NasWorkScheduling.scanAfterHead(applicationContext)
      } catch (e: Exception) {
        GalleryLog.w(tag) { "scansione dopo le teste non programmata: ${e.javaClass.simpleName}" }
      }
    }
  }

  override fun continuation() =
    NasWorkScheduling.PERSONAL_NOW_WORK to OneTimeWorkRequestBuilder<PersonalSyncWorker>().addTag(NasWorkScheduling.TAG).build()
}

@HiltWorker
class HqPreviewsWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : NasWorker(appContext, params, gallery, graph) {
  override val tag: String = "HqPreviewsWorker"
  override val diagJob: DiagJob = DiagJob.HQ_PREVIEWS
  override val waitWork: String = NasWorkScheduling.HQ_WAIT_WORK

  override suspend fun stage(stages: NasStages): StageOutcome? = stages.hqPreviews()

  override fun continuation(): Pair<String, androidx.work.OneTimeWorkRequest>? = null
}
