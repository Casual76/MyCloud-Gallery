package dev.pampa.mycloudgallery.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ForegroundInfo
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.upload.BackupStageOutcome
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.run.StageOutcome
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.feature.diagnostics.recording.DiagJob
import dev.pampa.mycloudgallery.graph.AppGraph
import dev.pampa.mycloudgallery.notify.BackupProgress
import dev.pampa.mycloudgallery.core.network.contract.NasRoute
import dev.pampa.mycloudgallery.core.network.contract.ProbeResult
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * I lavori del **backup** (Fase 5A, P7; docs/fase5-progetto.md §1.4, §2.8, D11, D34). Tutti **a tappe** (`StagedRun`: regole prima di
 * partire e a meta' lotto, traffico registrato subito, otto minuti al massimo) e dentro `GalleryGraph.runIfActive` (l'azzeramento li ferma
 * e li aspetta); le regole decidono quando si parte, i vincoli di WorkManager solo se vale la pena provarci:
 *
 * - [PhotoBackupWorker] (`PHOTO_BACKUP`) e [VideoBackupWorker] (`VIDEO_BACKUP`, pesante: solo sul Wi-Fi di casa);
 * - [QuickPhotoWorker] (`PHOTO_BACKUP` con le regole di D34): le foto appena scattate, anche fuori fascia;
 * - [SafetyVerifyWorker]: il guardiano, le copie non verificate, `FULL_HASH` e la rotazione annuale (Q10), con la regola dell'attivita'
 *   del tipo di media;
 * - [IncomingUploadWorker] (P14, D24): i file ricevuti da un'altra app e messi in coda con "Salva sul NAS" (`PHOTO_BACKUP`);
 * - il primo backup e "Fai ora" li avvia l'utente: su Android 14+ come UIDT ([BackupJobService]); su Android 10-13 (o con l'UIDT rifiutato) come
 *   lavoro accelerato di WorkManager promosso in primo piano ([UserBackupWorker], C1 dell'audit 1), a lavori da 9 minuti che si passano il testimone.
 *
 * **Trigger, nessun polling**: a fine giro di `PhoneSyncWorker`, [QuickPhotoWorker] o [PhotoBackupWorker] ([BackupWorkScheduling.afterPhoneRead])
 * si chiede il lavoro del tipo giusto (lavoro unico, `KEEP`) se ci sono media nuovi in una sorgente; il guardiano dopo la lettura del
 * telefono (E-B13) e di notte. Come per i lavori del NAS, un'attesa per la rete non ne programma un'altra: il giro periodico, la lettura
 * del telefono e l'apertura dell'app bastano; la carica, la batteria, la fascia notturna, il risparmio energetico e il caldo seguono la regola
 * unica di [RuleWaits] (un vincolo o un ritardo esatti dove ci sono, altrimenti un ritardo che cresce: mai una coda senza ritardo, FAB-3).
 * I punti di ripresa stanno nel diario (`backup_item`): le tappe non ne hanno uno proprio.
 */
object BackupWorkScheduling {

  const val PHOTOS_WORK = "backup-photos"
  const val VIDEOS_WORK = "backup-videos"
  const val QUICK_WORK = "backup-quick-photos"
  const val SAFETY_WORK = "backup-safety"
  const val INCOMING_WORK = "backup-incoming"

  /**
   * Campo, gruppo A (D5, O-B19): la ripresa dei file ricevuti che aspettano la rete o il NAS. Un nome suo: un "Salva sul NAS" nuovo ([incoming],
   * `KEEP` su [INCOMING_WORK]) non resta mai dietro un tentativo programmato (prima i file nuovi aspettavano il quarto d'ora di quello vecchio).
   */
  const val INCOMING_RETRY_WORK = "backup-incoming-retry"
  const val USER_RESUME_WORK = "backup-user-resume"

  /**
   * C1 (audit 1): "Inizia ora" e "Fai ora" senza UIDT (Android 10-13, o UIDT rifiutato): il lavoro dell'utente su WorkManager, accelerato e promosso
   * in primo piano ([UserBackupWorker]), a lavori da 9 minuti che si passano il testimone.
   */
  const val USER_NOW_WORK = "backup-user-now"
  const val PHOTOS_PERIODIC_WORK = "backup-photos-periodic"
  const val VIDEOS_PERIODIC_WORK = "backup-videos-periodic"
  const val SAFETY_PERIODIC_WORK = "backup-safety-periodic"
  const val TAG = "backup"

  /** D-6: il trigger del lavoro dell'utente ripreso con il Wi-Fi ([userResume]), negli input del lavoro. */
  const val INPUT_TRIGGER = "trigger"

  /** Campo, gruppo A (D5): la ripresa dei file ricevuti dopo un'attesa della rete ([incomingAfterWait]), negli input del lavoro. */
  const val INPUT_RESUMED = "resumed"

  /** C1: l'utente ha accettato i dati mobili (proposta 10), negli input del lavoro dell'utente ([userNow]). */
  const val INPUT_CONFIRMED = "confirmed"

  /** A2-A3: quante volte di fila il NAS non ha risposto (il ritardo del lavoro dopo cresce, [nasRetryDelay]), negli input del lavoro. */
  const val KEY_NAS_ATTEMPT = "nas_attempt"

  /** Il giro periodico di chi non e' sveglio: ogni sei ore, le regole decidono se si parte. */
  val PERIOD: kotlin.time.Duration = NasWorkScheduling.PERIOD

  /** Le verifiche e il guardiano: una volta al giorno (la rotazione e' calibrata su 365 giri l'anno, Q10). */
  val SAFETY_PERIOD: kotlin.time.Duration = NasWorkScheduling.DAILY_PERIOD

  private const val BACKOFF_MS = 60_000L

  /**
   * BK-2: fra due prove di "Proteggi subito" che aspettano il Wi-Fi di casa. Il vincolo di rete e' soddisfatto da qualunque Wi-Fi non a
   * consumo: su uno che non e' casa (un bar) le regole dicono di nuovo "non e' casa" e la prova si ripete al massimo ogni quarto d'ora, senza
   * un ciclo. Con i dati mobili il vincolo non e' soddisfatto e non gira niente.
   */
  private const val HOME_RETRY_MS = 15 * 60_000L

  /** Che cosa chiedere: il tipo di lavoro. */
  enum class Kind(val workName: String) {
    PHOTOS(PHOTOS_WORK),
    VIDEOS(VIDEOS_WORK),
    QUICK(QUICK_WORK),
    SAFETY(SAFETY_WORK),
    INCOMING(INCOMING_WORK),
    INCOMING_RETRY(INCOMING_RETRY_WORK),
    USER_RESUME(USER_RESUME_WORK),
    USER_NOW(USER_NOW_WORK),
  }

  /** RE-11: una rete qualunque, anche senza internet (il NAS e' in LAN): vedi [LanConstraints]. */
  private fun connected(): Constraints = LanConstraints.anyNetwork()

  /**
   * I lavori periodici. **C1 (audit 1)**: `UPDATE` e non `KEEP`: un aggiornamento dell'app che cambia la classe, i vincoli o il periodo di un lavoro
   * periodico arriva davvero ai telefoni (con `KEEP` restava la richiesta della prima installazione per sempre). `UPDATE` non sposta il prossimo giro
   * e non ferma quello in corso. Le regole decidono comunque se si parte.
   */
  fun ensure(context: Context) {
    val wm = WorkManager.getInstance(context.applicationContext)
    wm.enqueueUniquePeriodicWork(
      PHOTOS_PERIODIC_WORK,
      ExistingPeriodicWorkPolicy.UPDATE,
      PeriodicWorkRequestBuilder<PhotoBackupWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build(),
    )
    wm.enqueueUniquePeriodicWork(
      VIDEOS_PERIODIC_WORK,
      ExistingPeriodicWorkPolicy.UPDATE,
      PeriodicWorkRequestBuilder<VideoBackupWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build(),
    )
    wm.enqueueUniquePeriodicWork(
      SAFETY_PERIODIC_WORK,
      ExistingPeriodicWorkPolicy.UPDATE,
      PeriodicWorkRequestBuilder<SafetyVerifyWorker>(SAFETY_PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(connected()).addTag(TAG).build(),
    )
  }

  /**
   * **A2-A3 (audit 1)**: il lavoro dopo quando il NAS non risponde (spento, irraggiungibile, pieno): fra 15 minuti, poi 30, poi ogni ora. Prima
   * c'era l'attesa crescente di WorkManager (1, 2, 4, 8... minuti fino a 5 ore): troppi risvegli all'inizio, troppo poco dopo. Il conto
   * ([KEY_NAS_ATTEMPT]) riparte quando un giro va bene. Pura, provata su JVM.
   */
  fun nasRetryDelay(attempt: Int): kotlin.time.Duration {
    val step = NAS_RETRY_FIRST * (1 shl attempt.coerceIn(0, 4))
    return if (step > NAS_RETRY_CAP) NAS_RETRY_CAP else step
  }

  /** A2-A3: il primo ritardo dopo un NAS che non risponde. */
  val NAS_RETRY_FIRST: kotlin.time.Duration = 15.minutes

  /** A2-A3: il ritardo piu' lungo (niente tempesta di risvegli, niente attese di ore). */
  val NAS_RETRY_CAP: kotlin.time.Duration = 60.minutes

  /**
   * A2-A3: il NAS non ha risposto (il motore ha gia' riprovato i guasti passeggeri nello stesso giro): lo stesso lavoro fra [nasRetryDelay], con il
   * numero del tentativo negli input. Nessun ciclo: un lavoro unico che sostituisce quello in coda.
   */
  fun afterNasDown(context: Context, kind: Kind, attempt: Int, extra: Map<String, Any?> = emptyMap()) {
    val delay = nasRetryDelay(attempt).inWholeMilliseconds
    // Il numero del tentativo dopo negli input del lavoro (come le attese delle regole); [extra]: gli input che il lavoro deve conservare.
    enqueue(context, request(kind, delayMs = delay, extra = extra + (KEY_NAS_ATTEMPT to attempt + 1)), kind, ExistingWorkPolicy.APPEND_OR_REPLACE)
  }

  /**
   * I vincoli di un lavoro del backup: sempre la rete (RE-11), piu' quelli che la regola unica delle attese chiede per [follow]
   * ([RuleWaits.followUpOf]: la carica, per `NeedsPower` e `BatteryLow`). Senza attesa: solo la rete.
   */
  fun constraintsFor(follow: RuleWaits.FollowUp?): Constraints =
    follow?.constraints(LanConstraints.builder()) ?: LanConstraints.builder().build()

  /**
   * Il tetto dei ritardi che crescono per [kind] (risparmio energetico, caldo): un quarto d'ora per cio' che l'utente aspetta presto (le foto
   * appena scattate, i file di "Salva sul NAS"), un'ora per gli altri. FAB-3: spento il risparmio energetico il backup rapido non aspetta ore.
   */
  fun waitCapFor(kind: Kind): kotlin.time.Duration = when (kind) {
    Kind.QUICK, Kind.INCOMING, Kind.INCOMING_RETRY -> RuleWaits.PROMPT_CAP
    else -> RuleWaits.MAX_RETRY
  }

  /**
   * BK-2: la ragione dell'attesa e' "non sono sul Wi-Fi di casa" (nessuna rete, dati mobili, un altro Wi-Fi, roaming). Il NAS irraggiungibile, il
   * congelamento e le altre no: a casa con il NAS spento riprovare ogni quarto d'ora sarebbe polling.
   */
  fun waitsForHomeNetwork(wait: WaitReason): Boolean =
    wait == WaitReason.Offline || wait is WaitReason.NetworkNotAllowed || wait == WaitReason.NetworkNotTrusted || wait == WaitReason.Roaming

  /**
   * La richiesta di un lavoro. [follow] e' cio' che la regola delle attese chiede (vincoli, ritardo, numero del tentativo negli input); [delayMs] e
   * [onWifi] sono delle riprese per la rete (BK-2, IN-5), che non passano dalla regola delle attese.
   */
  fun request(
    kind: Kind,
    follow: RuleWaits.FollowUp? = null,
    delayMs: Long = follow?.delay?.inWholeMilliseconds ?: 0L,
    onWifi: Boolean = false,
    resumed: Boolean = false,
    extra: Map<String, Any?> = emptyMap(),
    expedited: Boolean = false,
  ): OneTimeWorkRequest {
    val builder = when (kind) {
      Kind.PHOTOS -> OneTimeWorkRequestBuilder<PhotoBackupWorker>()
      Kind.VIDEOS -> OneTimeWorkRequestBuilder<VideoBackupWorker>()
      Kind.QUICK -> OneTimeWorkRequestBuilder<QuickPhotoWorker>()
      Kind.SAFETY -> OneTimeWorkRequestBuilder<SafetyVerifyWorker>()
      Kind.INCOMING, Kind.INCOMING_RETRY -> OneTimeWorkRequestBuilder<IncomingUploadWorker>()
      Kind.USER_RESUME -> OneTimeWorkRequestBuilder<UserResumeWorker>()
      Kind.USER_NOW -> OneTimeWorkRequestBuilder<UserBackupWorker>()
    }
    val attempt = follow?.attempt ?: 0
    return builder
      .setConstraints(if (onWifi) LanConstraints.unmetered() else constraintsFor(follow))
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MS, TimeUnit.MILLISECONDS)
      .apply { if (delayMs > 0L) setInitialDelay(delayMs, TimeUnit.MILLISECONDS) }
      // C1: un lavoro accelerato parte subito (WorkManager lo chiede ad Android come lavoro accelerato; senza quota diventa un lavoro normale). Un
      // lavoro accelerato non puo' avere un ritardo.
      .apply { if (expedited && delayMs <= 0L) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
      .apply {
        if (resumed || attempt > 0 || extra.isNotEmpty()) {
          val data = Data.Builder()
          data.putAll(extra)
          if (resumed) data.putBoolean(INPUT_RESUMED, true)
          if (attempt > 0) data.putInt(RuleWaits.KEY_ATTEMPT, attempt)
          setInputData(data.build())
        }
      }
      .addTag(TAG)
      .build()
  }

  /**
   * **C1 (audit 1)**: "Inizia ora" o "Fai ora" sul lavoro dell'utente di WorkManager ([UserBackupWorker]): senza UIDT (Android 10-13) o quando Android
   * rifiuta l'UIDT. Accelerato (parte subito) quando non c'e' un ritardo, su una rete qualunque (RE-11; i dati mobili solo con la conferma
   * dell'utente, [confirmed]: altrimenti le regole aspettano il Wi-Fi). Un tocco nuovo non ferma quello in corso ([ExistingWorkPolicy.KEEP]); il
   * lavoro dopo di un lavoro che continua si mette in coda dietro ([ExistingWorkPolicy.APPEND_OR_REPLACE]).
   */
  fun userNow(
    context: Context,
    trigger: BackupTrigger,
    confirmed: Boolean,
    delayMs: Long = 0L,
    policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
    nasAttempt: Int = 0,
  ): Boolean = try {
    val extra = buildMap<String, Any?> {
      put(INPUT_TRIGGER, trigger.code)
      put(INPUT_CONFIRMED, confirmed)
      if (nasAttempt > 0) put(KEY_NAS_ATTEMPT, nasAttempt)
    }
    enqueue(context, request(Kind.USER_NOW, delayMs = delayMs, extra = extra, expedited = true), Kind.USER_NOW, policy)
    true
  } catch (e: IllegalStateException) {
    GalleryLog.w(TAG) { "lavoro dell'utente non messo in coda: ${e.javaClass.simpleName}" }
    false
  }

  /**
   * Il lavoro dopo un'attesa delle regole, se la regola unica ne chiede uno ([RuleWaits.followUpOf]); chiamato dal lavoro stesso, quindi in coda
   * dopo di lui. **Mai senza ritardo** (FAB-3): prima la carica, la batteria e il risparmio energetico rimettevano il lavoro in coda subito, con un
   * vincolo ("batteria non scarica") che Android da' per soddisfatto anche col risparmio energetico acceso e fra il 16% e il 19%: il lavoro
   * ripartiva, le regole dicevano di nuovo "aspetta", a ciclo continuo. [attempt] e' il numero del tentativo dagli input del lavoro
   * ([RuleWaits.KEY_ATTEMPT]): il ritardo del risparmio energetico e del caldo cresce.
   */
  fun afterWait(context: Context, kind: Kind, wait: WaitReason, attempt: Int = 0, now: LocalDateTime = LocalDateTime.now()) {
    val follow = RuleWaits.followUpOf(wait, now, attempt, waitCapFor(kind))
    if (follow != null) {
      enqueue(context, request(kind, follow), kind, ExistingWorkPolicy.APPEND_OR_REPLACE)
      return
    }
    // BK-2: la foto scattata fuori casa. "Proteggi subito" aspetta il Wi-Fi di casa e nessun altro evento lo avrebbe fatto ripartire al rientro
    // (la lettura del telefono non ha niente di nuovo, il giro periodico e' fra ore e con Notte parte di notte): il lavoro si rimette in coda su
    // una rete non a consumo, e WorkManager lo avvia quando il Wi-Fi c'e'. Per gli altri lavori le attese per la rete restano senza lavoro dopo.
    // IN-5: lo stesso per i file ricevuti ("Salva sul NAS" e' un gesto dell'utente): fuori casa, o col NAS spento, il file aspetta e riparte da solo.
    if (kind == Kind.QUICK && waitsForHomeNetwork(wait)) {
      enqueue(context, request(kind, delayMs = HOME_RETRY_MS, onWifi = true), kind, ExistingWorkPolicy.APPEND_OR_REPLACE)
    } else if (kind == Kind.INCOMING || kind == Kind.INCOMING_RETRY) {
      incomingAfterWait(context, wait, resumed = kind == Kind.INCOMING_RETRY, attempt = attempt, now = now)
    }
  }

  /**
   * Campo, gruppo A (D5, O-B19): i file ricevuti ("Salva sul NAS") che aspettano la rete (fuori casa, Wi-Fi spento, dati mobili) o il NAS. Prima si
   * riprovavano dopo un quarto d'ora fisso, anche se il Wi-Fi tornava subito: sul campo il file e' salito 13 minuti dopo il ritorno della rete. Adesso
   * come la ripresa del lavoro dell'utente (D-6, D-12): la prima attesa mette in coda una ripresa **senza ritardo** su una rete non a consumo, che
   * WorkManager avvia appena il Wi-Fi c'e', e la ripresa aspetta al piu' 30 s il percorso, il NAS e la sessione ([awaitNasReady]); solo se anche la
   * ripresa trova il NAS che non risponde (a casa col NAS spento, o un Wi-Fi che non e' casa) si riprova dopo un quarto d'ora (niente polling). Un nome
   * suo ([INCOMING_RETRY_WORK]): i file salvati dopo partono subito con il loro lavoro. Le altre attese seguono la regola unica ([RuleWaits]: fascia e
   * carica con il loro vincolo esatto, risparmio energetico e caldo con un ritardo che cresce; congelamento e il resto: niente). Mai i dati mobili
   * senza la conferma.
   */
  fun incomingAfterWait(context: Context, wait: WaitReason, resumed: Boolean, attempt: Int = 0, now: LocalDateTime = LocalDateTime.now()) {
    if (waitsForHomeNetwork(wait) || wait == WaitReason.NasUnreachable || wait == WaitReason.PoorNetwork) {
      if (resumed) {
        enqueue(context, request(Kind.INCOMING_RETRY, delayMs = HOME_RETRY_MS, onWifi = true, resumed = true), Kind.INCOMING_RETRY, ExistingWorkPolicy.APPEND_OR_REPLACE)
      } else {
        enqueue(context, request(Kind.INCOMING_RETRY, onWifi = true, resumed = true), Kind.INCOMING_RETRY, ExistingWorkPolicy.REPLACE)
      }
      return
    }
    val follow = RuleWaits.followUpOf(wait, now, attempt, waitCapFor(Kind.INCOMING)) ?: return
    enqueue(context, request(Kind.INCOMING, follow), Kind.INCOMING, ExistingWorkPolicy.APPEND_OR_REPLACE)
  }

  /**
   * **D-6** (prove sul campo): il lavoro dell'utente ("Inizia ora", "Fai ora") ha perso la rete e non l'ha ritrovata in tempo. Riparte da solo
   * quando c'e' un Wi-Fi: una rete non a consumo, come BK-2 (WorkManager avvisa quando arriva, nessun polling), con le regole di un lavoro
   * dell'utente: vale la sua scelta (nessuna fascia, nessuna carica), mai i dati mobili senza la sua conferma. Prima il lavoro finiva e il backup
   * restava fermo fino al giro periodico (6 ore). Unico: con [ExistingWorkPolicy.KEEP] una ripresa gia' in attesa basta. "Ferma" lo chiude (il
   * giro trova la pausa), l'azzeramento lo toglie con tutti i lavori.
   */
  fun userResume(
    context: Context,
    trigger: BackupTrigger,
    delayMs: Long = 0L,
    policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
    nasAttempt: Int = 0,
  ) {
    enqueue(context, userResumeRequest(trigger, delayMs, nasAttempt), Kind.USER_RESUME, policy)
  }

  /** D-6: la richiesta della ripresa del lavoro dell'utente: solo su un Wi-Fi, con il suo trigger. */
  fun userResumeRequest(trigger: BackupTrigger, delayMs: Long = 0L, nasAttempt: Int = 0): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<UserResumeWorker>()
      .setConstraints(LanConstraints.unmetered())
      .setInputData(
        Data.Builder()
          .putString(INPUT_TRIGGER, trigger.code)
          .apply { if (nasAttempt > 0) putInt(KEY_NAS_ATTEMPT, nasAttempt) }
          .build(),
      )
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MS, TimeUnit.MILLISECONDS)
      .apply { if (delayMs > 0L) setInitialDelay(delayMs, TimeUnit.MILLISECONDS) }
      .addTag(TAG)
      .build()

  /**
   * D-6: la ripresa del lavoro dell'utente ha trovato un'attesa delle regole. Per la rete (un Wi-Fi che non e' casa, il NAS che non risponde, la
   * conferma dei dati mobili) si riprova su un Wi-Fi dopo un quarto d'ora, come BK-2 e IN-5; per il resto (il caldo, il congelamento) niente: lo
   * dice la pagina, e il giro periodico o un tocco riprendono.
   */
  fun afterUserWait(context: Context, trigger: BackupTrigger, wait: WaitReason) {
    if (waitsForHomeNetwork(wait) || wait == WaitReason.NasUnreachable || wait == WaitReason.PoorNetwork || wait is WaitReason.ConfirmationRequired) {
      userResume(context, trigger, HOME_RETRY_MS, ExistingWorkPolicy.APPEND_OR_REPLACE)
    }
  }

  /** Il lavoro dopo, per un lavoro che ha lasciato altro da fare ([StageOutcome.Yielded]): in coda dopo quello in corso. */
  fun continueLater(context: Context, kind: Kind) {
    enqueue(context, request(kind), kind, ExistingWorkPolicy.APPEND_OR_REPLACE)
  }

  /**
   * Dopo la lettura del telefono (o un lavoro del backup): il lavoro del tipo giusto, se ci sono media nuovi in una sorgente, e il
   * guardiano se c'e' una copia da fare (E-B13). Lavoro unico, `KEEP`: se un lavoro dello stesso tipo e' gia' in coda o in corso non se ne
   * aggiunge un altro. Nessun polling: solo dal catalogo e dal diario, mai dal NAS.
   *
   * @return che cosa e' stato chiesto (per i test).
   */
  suspend fun afterPhoneRead(context: Context, backup: BackupGraph): Set<Kind> {
    if (!backup.start()) return emptySet()
    val asked = LinkedHashSet<Kind>()
    // BK-2, BK-10: tutti i giri che servono, non il primo soltanto (la foto nuova non toglie il lavoro delle foto, ne' quello dei video).
    for (next in backup.nextAll()) {
      when (next) {
        BackupGraph.Next.Quick -> asked += Kind.QUICK
        BackupGraph.Next.Photos -> asked += Kind.PHOTOS
        BackupGraph.Next.Videos -> asked += Kind.VIDEOS
        BackupGraph.Next.Nothing -> Unit
      }
    }
    if (backup.guardianHasWork()) asked += Kind.SAFETY
    // D24 (P14): file ricevuti rimasti in coda (processo morto, NAS spento, regole): il lavoro degli arrivi, dal diario.
    if (backup.hasOpenIncoming()) asked += Kind.INCOMING
    asked.forEach { kind -> enqueue(context, request(kind), kind, ExistingWorkPolicy.KEEP) }
    return asked
  }

  /**
   * D24 (P14): "Salva sul NAS" ha messo dei file in coda: il lavoro degli arrivi (unico, `KEEP`: uno in coda li prende tutti). C1: [expedited] per
   * una condivisione grande senza UIDT (Android 10-13) o per il seguito di un lavoro dell'utente: parte subito, promosso in primo piano dove si puo'.
   */
  fun incoming(context: Context, expedited: Boolean = false) {
    enqueue(
      context,
      request(Kind.INCOMING, expedited = expedited),
      Kind.INCOMING,
      if (expedited) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
    )
  }

  /**
   * VE-10, MC-3: un lavoro delle versioni nato adesso (uno scambio, la modifica di un solo-NAS, le versioni ferme per il PC dopo una scansione):
   * il lavoro del tipo del media (unico, `KEEP`), che le regole del suo tipo fanno partire. Nessun polling: lo chiede chi ha creato il lavoro.
   */
  fun versionWork(context: Context, kind: BackupKind) {
    val work = if (kind == BackupKind.VIDEOS) Kind.VIDEOS else Kind.PHOTOS
    enqueue(context, request(work), work, ExistingWorkPolicy.KEEP)
  }

  /** Fase 7 (D28, P13): il guardiano chiesto subito dopo una condivisione: il lavoro della tappa `safety` (unico, `KEEP`). */
  fun safety(context: Context) {
    enqueue(context, request(Kind.SAFETY), Kind.SAFETY, ExistingWorkPolicy.KEEP)
  }

  /** Campo, gruppo A (D6): le foto appena scattate trovate dalla lettura del telefono con l'app aperta: il lavoro rapido (unico, `KEEP`). */
  fun quickWork(context: Context) {
    enqueue(context, request(Kind.QUICK), Kind.QUICK, ExistingWorkPolicy.KEEP)
  }

  private fun enqueue(context: Context, request: OneTimeWorkRequest, kind: Kind, policy: ExistingWorkPolicy) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(kind.workName, policy, request)
  }
}

/** Cosa fare dopo una tappa del backup. */
sealed interface BackupFollowUp {
  data object None : BackupFollowUp

  /** Altro lavoro da fare: la tappa dopo (WorkManager decide quando, secondo il bucket dell'app). */
  data object Continue : BackupFollowUp

  /** Le regole non lasciano partire: il motivo, per programmare il lavoro dopo se la regola delle attese ne chiede uno ([RuleWaits]). */
  data class Wait(val reason: WaitReason) : BackupFollowUp

  /** Il turno del backup era occupato (BK-6): si riprova con l'attesa crescente di WorkManager. */
  data object Retry : BackupFollowUp

  /**
   * **A2-A3 (audit 1)**: il NAS non ha risposto (irraggiungibile, pieno, la password), dopo i tentativi nello stesso giro del motore: il lavoro dopo
   * fra 15 minuti, 30, poi ogni ora ([BackupWorkScheduling.nasRetryDelay]), mai a ciclo continuo e mai dopo ore.
   */
  data object NasDown : BackupFollowUp

  /** C1: il lavoro dell'utente va ripreso fra poco (il turno occupato, un file occupato): lo decide chi guida il lavoro ([BackupWorker.later]). */
  data object Later : BackupFollowUp

  /**
   * **D-13** (prove sul campo): un file del backup e' ancora occupato sul NAS (`RunStop.BUSY`: di solito l'handle di una nostra connessione morta).
   * Non e' "niente da fare": si riprova presto, con l'attesa crescente di chi guida il lavoro; intanto gli altri tipi di media vanno avanti (il
   * giro delle foto occupato non ferma quello dei video) e i lavori dopo si chiedono come a fine giro.
   */
  data object Busy : BackupFollowUp

  companion object {
    /** Il seguito di una tappa del motore (foto, video, foto nuove). Pura, provata su JVM. */
    fun of(outcome: BackupStageOutcome?): BackupFollowUp {
      // BK-6: il turno era occupato da un altro lavoro del backup: si riprova con l'attesa crescente di WorkManager.
      if (outcome?.busy == true) return Retry
      val stage = outcome?.stage ?: return None
      return when (stage) {
        is StageOutcome.Yielded -> Continue
        is StageOutcome.Waiting -> Wait(stage.reason)
        is StageOutcome.Stopped -> Wait(stage.reason)
        // Serve la conferma dell'utente (dati mobili): la chiede la pagina, non un lavoro.
        is StageOutcome.NeedsConfirmation -> None
        // D-13: un file occupato sul NAS (`BUSY`) non e' "niente da fare": si riprova presto, con l'attesa crescente di chi guida il lavoro.
        // A2-A3: il NAS che non risponde si riprova con il ritardo che cresce fino a un'ora (non l'attesa di WorkManager fino a 5 ore).
        is StageOutcome.Finished -> when (outcome.last?.stoppedBy) {
          RunStop.NAS -> NasDown
          RunStop.BUSY -> Busy
          else -> None
        }
      }
    }

    /** Il seguito di una tappa delle verifiche e del guardiano. Pura, provata su JVM. */
    fun ofSafety(outcome: SafetyStageOutcome?): BackupFollowUp {
      outcome ?: return None
      if (outcome.yielded) return Continue
      val waiting = outcome.waiting
      return if (waiting != null) Wait(waiting.reason) else None
    }
  }
}

/** L'esito di una tappa lanciata con la difesa di R1 ([attemptStage]): il valore, oppure l'errore inatteso gia' registrato. */
internal sealed interface StageAttempt<out T> {
  class Done<T>(val value: T) : StageAttempt<T>

  data object Failed : StageAttempt<Nothing>
}

/**
 * R1 della revisione 5A: una tappa o un lavoro del backup che finisce con un'eccezione che nessuno prevedeva **non** diventa un successo
 * silenzioso (`Result.success()` senza traccia) ne' una ripianificazione all'infinito del lavoro dell'utente (`RESCHEDULE`): l'errore si
 * registra come problema visibile ([onError], di norma `BackupGraph.noteUnexpectedError`: la pagina dice `UNEXPECTED`, "Riprova" lo toglie) e
 * il chiamante chiude il lavoro. L'annullamento passa (il lavoro e' stato fermato) e `Error` non si cattura. Pura, provata su JVM.
 */
internal suspend fun <T> attemptStage(tag: String, onError: suspend () -> Unit, block: suspend () -> T): StageAttempt<T> = try {
  StageAttempt.Done(block())
} catch (e: kotlinx.coroutines.CancellationException) {
  throw e
} catch (e: Exception) {
  GalleryLog.e(tag, e) { "tappa non riuscita" }
  try {
    onError()
  } catch (c: kotlinx.coroutines.CancellationException) {
    throw c
  } catch (_: Exception) {
    GalleryLog.w(tag) { "problema non salvato" }
  }
  StageAttempt.Failed
}

/**
 * La parte comune dei lavori del backup: niente senza NAS, niente nella variante di misura, tutto dentro `runIfActive`.
 *
 * **Audit 1, cantiere 3:**
 * - **C1**: ogni lavoro sta sotto i **9 minuti** ([budget], [BackupJobRun.WORK_BUDGET]: un minuto di margine sui 10 che Android concede a un
 *   lavoro di WorkManager); ogni tappa sa quanto puo' durare (`WorkBudget.forStage`) e si ferma con il punto di ripresa nel diario; il lavoro dopo
 *   riprende da li'. Un lavoro puo' chiedere di diventare un servizio in primo piano ([promote], `FOREGROUND_SERVICE_TYPE_DATA_SYNC`), con la notifica
 *   dell'avanzamento (solo numeri, mai nomi di file);
 * - **A2-A3**: un NAS che non risponde fa ripartire il lavoro fra 15, 30, 60 minuti ([BackupFollowUp.NasDown]), non con l'attesa di WorkManager;
 * - **A5**: tutto gira su `Dispatchers.IO` (diario, catalogo, NAS, telefono), mai sui thread di calcolo di `CoroutineWorker`.
 */
abstract class BackupWorker(
  appContext: Context,
  params: WorkerParameters,
  protected val gallery: GalleryGraph,
  protected val graph: AppGraph,
) : CoroutineWorker(appContext, params) {

  protected abstract val tag: String

  protected abstract val kind: BackupWorkScheduling.Kind

  /** Il lavoro, per l'anello della Diagnostica (solo il nome fisso, RE-4). */
  protected abstract val diagJob: DiagJob

  /** C1: il tempo di questo lavoro (9 minuti dall'inizio di [doWork]). */
  protected val budget: WorkBudget = WorkBudget(BackupJobRun.WORK_BUDGET)

  /** La tappa del lavoro; null = non parte (niente da fare, NAS o backup non configurati). */
  protected abstract suspend fun stage(stages: BackupStages): BackupFollowUp?

  /** Il lavoro dopo, per una tappa che ha lasciato altro da fare. */
  protected open fun continueLater() = BackupWorkScheduling.continueLater(applicationContext, kind)

  /** FAB-3: quante attese di fila senza un vincolo esatto ha gia' fatto questa catena (dagli input del lavoro): il ritardo della prossima cresce. */
  protected val waitAttempt: Int get() = inputData.getInt(RuleWaits.KEY_ATTEMPT, 0)

  /** A2-A3: quante volte di fila il NAS non ha risposto a questa catena (dagli input del lavoro). */
  protected val nasAttempt: Int get() = inputData.getInt(BackupWorkScheduling.KEY_NAS_ATTEMPT, 0)

  /** Il lavoro dopo un'attesa delle regole, se serve ([BackupWorkScheduling.afterWait]). */
  protected open fun afterWait(reason: WaitReason) = BackupWorkScheduling.afterWait(applicationContext, kind, reason, waitAttempt)

  /** A2-A3: il NAS non risponde: lo stesso lavoro fra 15, 30, 60 minuti ([BackupWorkScheduling.afterNasDown]). */
  protected open fun afterNasDown() = BackupWorkScheduling.afterNasDown(applicationContext, kind, nasAttempt)

  /** C1: il lavoro va ripreso fra poco ([BackupFollowUp.Later]); di serie l'attesa crescente di WorkManager. */
  protected open fun later(): Result = Result.retry()

  /**
   * C1: la notifica di un lavoro accelerato prima di Android 12 (WorkManager lo fa girare come servizio in primo piano e la chiede qui) e di
   * [promote]. Solo numeri, mai nomi di file.
   */
  override suspend fun getForegroundInfo(): ForegroundInfo = BackupForeground.info(applicationContext, BackupProgress.NONE)

  /**
   * C1: chiede ad Android di tenere il lavoro come servizio in primo piano (`dataSync`), con la notifica dell'avanzamento: vero se e' andata. Dove
   * Android non lo concede (in background da Android 12, il servizio non dichiarato) il lavoro continua lo stesso, nei suoi 9 minuti.
   */
  protected suspend fun promote(): Boolean = BackupForeground.promote(this, applicationContext)

  final override suspend fun doWork(): Result = withContext(Dispatchers.IO) { work() }

  private suspend fun work(): Result {
    budget.start()
    val backup = gallery.backup ?: return Result.success()
    if (!gallery.backgroundWorkAllowed) return Result.success()
    // D-7: WorkManager riprende un lavoro interrotto dalla morte del processo in un processo appena nato. Prima di dire "niente da fare" si
    // aspetta che il backup sia pronto (stato del dispositivo, impostazioni, account): prima il lavoro finiva consumato e la catena delle tappe
    // si fermava fino al giro periodico. Se non diventa pronto in tempo, la tappa lo dice da sola, come prima.
    awaitBackupReady(gallery, backup)
    // R1: un errore inatteso si salva come problema visibile e il lavoro finisce `failure` (mai un successo silenzioso, mai un `retry` a oltranza:
    // il lavoro dopo lo chiede la lettura del telefono o il giro periodico, e "Riprova" toglie il segno).
    val followUp = try {
      when (
        val attempt = attemptStage(tag, onError = {
          backup.noteUnexpectedError()
          graph.events.jobFailed(diagJob)
        }) { gallery.runIfActive { stage(BackupStages(graph, backup)) } }
      ) {
        StageAttempt.Failed -> return Result.failure()
        is StageAttempt.Done -> attempt.value
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      // Android ha fermato il lavoro: il motivo si salva e, se e' un limite, arriva alle regole (RE-4, RE-7).
      StopReports.report(graph, diagJob, StopReports.reasonOf(this))
      throw e
    }
    GalleryLog.d(tag) { "tappa: ${followUp?.javaClass?.simpleName}" }
    when (followUp) {
      BackupFollowUp.Continue -> continueLater()
      is BackupFollowUp.Wait -> afterWait(followUp.reason)
      BackupFollowUp.Retry -> return Result.retry()
      BackupFollowUp.NasDown -> afterNasDown()
      BackupFollowUp.Later -> return later()
      // D-13: questo lavoro si riprova presto; i lavori degli altri tipi (i video dietro le foto) si chiedono come a fine giro (`KEEP`: questo resta).
      BackupFollowUp.Busy -> {
        askNext(backup)
        return Result.retry()
      }
      BackupFollowUp.None, null -> askNext(backup)
    }
    return Result.success()
  }

  /** Fine giro: se nel frattempo e' arrivato altro in una sorgente (o il giro delle foto ha lasciato i video), il lavoro del tipo giusto. */
  private suspend fun askNext(backup: BackupGraph) {
    try {
      BackupWorkScheduling.afterPhoneRead(applicationContext, backup)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.w(tag) { "lavoro dopo non chiesto: ${e.javaClass.simpleName}" }
    }
  }
}

@HiltWorker
class PhotoBackupWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "PhotoBackupWorker"
  override val kind = BackupWorkScheduling.Kind.PHOTOS
  override val diagJob: DiagJob = DiagJob.PHOTO_BACKUP

  override suspend fun stage(stages: BackupStages): BackupFollowUp? = stages.photos(budget.forStage())?.let { BackupFollowUp.of(it) }
}

/**
 * I video del lavoro a tappe. **C1 (audit 1)**: con un video grande da caricare ([LARGE_VIDEO_BYTES]) il lavoro chiede di diventare un servizio in
 * primo piano anche su Android 14+ (dove Android lo concede: l'app visibile, l'esenzione dalla batteria); in ogni caso la tappa sta nei 9 minuti e il
 * caricamento e la verifica riprendono dal loro punto (64 MiB) al lavoro dopo.
 */
@HiltWorker
class VideoBackupWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "VideoBackupWorker"
  override val kind = BackupWorkScheduling.Kind.VIDEOS
  override val diagJob: DiagJob = DiagJob.VIDEO_BACKUP

  override suspend fun stage(stages: BackupStages): BackupFollowUp? {
    val backup = gallery.backup
    if (backup != null && backup.largeVideoWaiting(LARGE_VIDEO_BYTES)) promote()
    return stages.videos(budget.forStage())?.let { BackupFollowUp.of(it) }
  }

  companion object {
    /** C1: da qui un video e' "grande": il lavoro prova a restare in primo piano (512 MiB). */
    const val LARGE_VIDEO_BYTES: Long = 512L shl 20
  }
}

/**
 * D34, "Proteggi subito le foto nuove": le foto appena scattate si caricano appena c'e' il Wi-Fi di casa, anche fuori dalla fascia notte.
 *
 * **C1 (audit 1)**: WorkManager avvia il lavoro appena c'e' un Wi-Fi, spesso prima che il percorso verso il NAS e la sessione siano pronti: le
 * regole dicevano "NAS irraggiungibile" e la foto aspettava un quarto d'ora. Prima di arrendersi il lavoro aspetta il NAS ([awaitNasReady], al
 * piu' 30 secondi) e riprova la tappa una volta.
 */
@HiltWorker
class QuickPhotoWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "QuickPhotoWorker"
  override val kind = BackupWorkScheduling.Kind.QUICK
  override val diagJob: DiagJob = DiagJob.QUICK_PHOTOS

  override suspend fun stage(stages: BackupStages): BackupFollowUp? {
    val first = stages.quick(budget.forStage())?.let { BackupFollowUp.of(it) }
    if (!quickWaitsForNas(first) || budget.exhausted()) return first
    if (!awaitNasReady(graph)) return first
    GalleryLog.d(tag) { "NAS pronto dopo l'attesa: la tappa si riprova" }
    return stages.quick(budget.forStage())?.let { BackupFollowUp.of(it) } ?: first
  }
}

/**
 * C1: la tappa delle foto nuove si e' fermata perche' il NAS (o il percorso verso casa) non era pronto: vale la pena aspettarlo ([awaitNasReady])
 * prima di arrendersi. Pura, provata su JVM.
 */
internal fun quickWaitsForNas(followUp: BackupFollowUp?): Boolean = when (followUp) {
  is BackupFollowUp.Wait -> followUp.reason == WaitReason.NasUnreachable || BackupWorkScheduling.waitsForHomeNetwork(followUp.reason)
  BackupFollowUp.NasDown -> true
  else -> false
}

/**
 * D24 (P14): i file ricevuti da un'altra app ("Salva sul NAS"), dal diario del backup: caricati con il caricamento sicuro, riletti, collegati;
 * solo dopo la copia locale si toglie. Il cancello e' quello della share di destinazione (D12, R2, D13).
 */
@HiltWorker
class IncomingUploadWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "IncomingUploadWorker"
  override val kind = BackupWorkScheduling.Kind.INCOMING
  override val diagJob: DiagJob = DiagJob.BACKUP_INCOMING

  /** Campo, gruppo A (D5): questo lavoro e' la ripresa dopo un'attesa della rete ([BackupWorkScheduling.incomingAfterWait]). */
  private val resumed: Boolean get() = inputData.getBoolean(BackupWorkScheduling.INPUT_RESUMED, false)

  override fun afterWait(reason: WaitReason) = BackupWorkScheduling.incomingAfterWait(applicationContext, reason, resumed, waitAttempt)

  /** C1: il seguito di un giro degli arrivi che ha lasciato altro da fare parte subito (accelerato), come il primo. */
  override fun continueLater() = BackupWorkScheduling.incoming(applicationContext, expedited = true)

  override suspend fun stage(stages: BackupStages): BackupFollowUp? {
    // D5 (come D-12): la ripresa parte appena WorkManager vede un Wi-Fi, prima che il percorso verso il NAS e la sessione siano pronti: si aspettano.
    if (resumed) awaitNasReady(graph)
    return incomingStage(stages)
  }

  private suspend fun incomingStage(stages: BackupStages): BackupFollowUp? = stages.incoming(maxDuration = budget.forStage())?.let { outcome ->
    // IN-5: sui dati mobili o in roaming le regole chiedono la conferma dell'utente e il file ricevuto aspetta il Wi-Fi: lo si riprova su una rete non
    // a consumo (come "Proteggi subito", BK-2). Gli altri lavori lo lasciano alla pagina; qui l'utente aveva solo condiviso un file.
    if (outcome.stage is StageOutcome.NeedsConfirmation) BackupFollowUp.Wait(WaitReason.NetworkNotTrusted) else BackupFollowUp.of(outcome)
  }
}

/**
 * **D-6** (prove sul campo): il lavoro dell'utente ("Inizia ora", "Fai ora") ripreso quando torna il Wi-Fi ([BackupWorkScheduling.userResume]).
 * Fa quello che faceva il lavoro dell'utente, a tappe di WorkManager: le foto, poi i video, con le regole di un lavoro dell'utente e il suo
 * trigger. Mai i dati mobili: la conferma non si chiede a nessuno, si aspetta il Wi-Fi. Finisce quando non c'e' piu' niente da fare, con "Ferma"
 * o con il cancello chiuso; da li' il backup torna ai lavori delle regole. C1: le foto e i video si dividono i 9 minuti del lavoro.
 */
@HiltWorker
class UserResumeWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "UserResumeWorker"
  override val kind = BackupWorkScheduling.Kind.USER_RESUME
  override val diagJob: DiagJob = DiagJob.BACKUP_USER

  /** Il trigger del tocco dell'utente ("Inizia ora" o "Fai ora"); qualunque altro valore vale "Fai ora". */
  private val trigger: BackupTrigger
    get() = when (val t = JobSchedulerBackupJobs.triggerOf(inputData.getString(BackupWorkScheduling.INPUT_TRIGGER))) {
      BackupTrigger.FIRST_BACKUP -> t
      else -> BackupTrigger.USER_NOW
    }

  override suspend fun stage(stages: BackupStages): BackupFollowUp? {
    // D-12: WorkManager fa partire la ripresa appena c'e' un Wi-Fi, prima che il percorso verso il NAS e la sessione siano pronti: si aspettano
    // (con un tetto), e solo un NAS davvero irraggiungibile fa aspettare il quarto d'ora.
    awaitNasReady(graph)
    return userResumeStage(stage = { kind -> stages.round(kind, trigger, maxDuration = budget.forStage()) }, budget = budget)
  }

  override fun continueLater() = BackupWorkScheduling.userResume(applicationContext, trigger, policy = ExistingWorkPolicy.APPEND_OR_REPLACE)

  override fun afterWait(reason: WaitReason) = BackupWorkScheduling.afterUserWait(applicationContext, trigger, reason)

  /** A2-A3: il NAS non risponde: la ripresa con il Wi-Fi fra 15, 30, 60 minuti. */
  override fun afterNasDown() = BackupWorkScheduling.userResume(
    applicationContext,
    trigger,
    BackupWorkScheduling.nasRetryDelay(nasAttempt).inWholeMilliseconds,
    ExistingWorkPolicy.APPEND_OR_REPLACE,
    nasAttempt = nasAttempt + 1,
  )
}

/**
 * **C1 (audit 1)**: "Inizia ora" e "Fai ora" senza UIDT (Android 10-13, o un UIDT rifiutato da Android): il lavoro dell'utente su WorkManager.
 * Prima su Android 10-13 era un lavoro normale di `JobScheduler` che faceva **una** tappa delle foto e si faceva riprogrammare con l'attesa
 * crescente (fino a 5 ore): i video non partivano mai e la caduta della rete lo chiudeva per sempre. Adesso:
 * - parte subito (lavoro accelerato) e chiede di diventare un servizio in primo piano (`dataSync`) con la notifica dell'avanzamento (solo numeri) e
 *   "Ferma"; dove Android non lo concede continua lo stesso;
 * - fa le foto e poi i video ([userBackupRun]: i video hanno sempre il loro turno) in al piu' 9 minuti, poi passa il testimone al lavoro dopo
 *   ([BackupJobEnd.CONTINUE]), che riprende dal diario;
 * - una caduta della rete aspetta che torni (D-6) e, se non torna, passa alla ripresa con il Wi-Fi ([BackupWorkScheduling.userResume]).
 */
@HiltWorker
class UserBackupWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "UserBackupWorker"
  override val kind = BackupWorkScheduling.Kind.USER_NOW
  override val diagJob: DiagJob = DiagJob.BACKUP_USER

  private val trigger: BackupTrigger
    get() = when (val t = JobSchedulerBackupJobs.triggerOf(inputData.getString(BackupWorkScheduling.INPUT_TRIGGER))) {
      BackupTrigger.FIRST_BACKUP -> t
      else -> BackupTrigger.USER_NOW
    }

  private val confirmed: Boolean get() = inputData.getBoolean(BackupWorkScheduling.INPUT_CONFIRMED, false)

  override suspend fun stage(stages: BackupStages): BackupFollowUp? {
    val backup = gallery.backup ?: return null
    promote()
    return BackupForeground.whileRunning(applicationContext, backup) {
      val end = userBackupRun(gallery, graph, backup, trigger, confirmed, userInitiated = false, budget = budget).run()
      GalleryLog.d(tag) { "lavoro dell'utente finito: ${end.name}" }
      when (end) {
        BackupJobEnd.DONE -> BackupFollowUp.None
        BackupJobEnd.CONTINUE -> BackupFollowUp.Continue
        BackupJobEnd.RESCHEDULE -> BackupFollowUp.Later
        BackupJobEnd.NAS_DOWN -> BackupFollowUp.NasDown
        // D-6: la rete non e' tornata in tempo: la ripresa con il Wi-Fi (regole dell'utente, mai i dati mobili senza conferma).
        BackupJobEnd.AWAIT_NETWORK -> {
          BackupWorkScheduling.userResume(applicationContext, trigger)
          BackupFollowUp.None
        }
      }
    }
  }

  /** C1: il lavoro dopo parte subito, in coda dietro a questo (accelerato, promosso di nuovo dove Android lo concede). */
  override fun continueLater() {
    BackupWorkScheduling.userNow(applicationContext, trigger, confirmed)
  }

  /** C1: il turno occupato o un file occupato: il lavoro dopo fra un minuto (mai a ciclo continuo, mai l'attesa di ore). */
  override fun later(): Result {
    BackupWorkScheduling.userNow(applicationContext, trigger, confirmed, delayMs = LATER_MS)
    return Result.success()
  }

  override fun afterNasDown() {
    BackupWorkScheduling.userNow(
      applicationContext, trigger, confirmed, delayMs = BackupWorkScheduling.nasRetryDelay(nasAttempt).inWholeMilliseconds, nasAttempt = nasAttempt + 1,
    )
  }

  override fun afterWait(reason: WaitReason) = BackupWorkScheduling.afterUserWait(applicationContext, trigger, reason)

  private companion object {
    const val LATER_MS: Long = 60_000L
  }
}

/**
 * **D-12** (prove sul campo): la ripresa del lavoro dell'utente partiva 3 secondi dopo il ritorno del Wi-Fi (il vincolo di WorkManager e' "un Wi-Fi"),
 * **un secondo prima** della sessione del NAS: le regole vedevano il NAS non ancora raggiungibile, la tappa diceva "aspetta" e la ripresa si
 * riprogrammava fra un quarto d'ora, mentre la pagina prometteva "Riprende da solo". Qui, prima della tappa e al piu' [cap]: il percorso verso il NAS
 * consentito ([routeAllowed]: casa riconosciuta, VPN), il NAS che risponde ([reachable]: la sonda TCP alla 445, ripetuta ogni [retryEvery]) e la
 * sessione aperta ([openSession], come D-2 con `ensureFreshClock`: un solo tentativo, l'interruttore dell'autenticazione vale come sempre). Vero se
 * tutto e' pronto; falso dopo [cap]: allora la tappa parte comunque e le regole dicono "NAS irraggiungibile" solo se lo e' davvero. Pura, provata
 * su JVM.
 */
internal suspend fun awaitNasReachable(
  routeAllowed: suspend () -> Unit,
  reachable: suspend () -> Boolean,
  openSession: suspend () -> Unit,
  cap: kotlin.time.Duration = NAS_READY_WAIT,
  retryEvery: kotlin.time.Duration = NAS_PROBE_GAP,
): Boolean = withTimeoutOrNull(cap) {
  routeAllowed()
  while (!reachable()) delay(retryEvery)
  openSession()
  true
} ?: false

/** D-12: [awaitNasReachable] con il percorso, la sonda e la sessione dell'app. */
internal suspend fun awaitNasReady(graph: AppGraph, cap: kotlin.time.Duration = NAS_READY_WAIT): Boolean {
  if (graph.account.value == null) return false
  val ready = awaitNasReachable(
    routeAllowed = { graph.routeGate.routes.first { it is NasRoute.Allowed } },
    reachable = { graph.statusMonitor.isReachable.value || graph.statusMonitor.probeNow() is ProbeResult.Open },
    openSession = { graph.session.ensureFreshClock() },
    cap = cap,
  )
  if (!ready) GalleryLog.d("UserResumeWorker") { "NAS non pronto entro ${cap.inWholeSeconds} s: decidono le regole" }
  return ready
}

/** D-12: quanto la ripresa aspetta, al massimo, il percorso, il NAS e la sessione dopo il ritorno del Wi-Fi. */
internal val NAS_READY_WAIT: kotlin.time.Duration = 30.seconds

/** D-12: ogni quanto si riprova la sonda TCP mentre si aspetta il NAS (solo una connessione, non sveglia i dischi). */
internal val NAS_PROBE_GAP: kotlin.time.Duration = 2.seconds

/**
 * D-6: una tappa della ripresa del lavoro dell'utente: le foto, poi i video (D11). Un tipo senza niente da fare passa all'altro; il primo che
 * aspetta o trova un errore decide il seguito. "Ferma", il cancello chiuso e i permessi del telefono chiudono la ripresa. Un'attesa della
 * rete (anche la conferma dei dati mobili o del roaming, che qui non si chiede) e' un'attesa del Wi-Fi. D-13: un tipo fermo su un file occupato
 * passa all'altro, e alla fine la ripresa si riprova presto ([BackupFollowUp.Busy]).
 *
 * **C1 (audit 1)**: le foto con altro da fare non tolgono il turno ai video (prima un giro delle foto che lasciava altro da fare chiudeva la tappa
 * e i video non partivano finche' c'erano foto): con [budget] le foto hanno al piu' una parte del tempo (`BackupJobRun.PHOTO_SHARE`), poi tocca ai
 * video, e alla fine il lavoro dopo continua ([BackupFollowUp.Continue]). Senza tempo per una tappa il lavoro dopo continua. Pura, provata su JVM.
 */
internal suspend fun userResumeStage(stage: suspend (BackupKind) -> BackupStageOutcome?, budget: WorkBudget? = null): BackupFollowUp? {
  var busy = false
  var more = false
  val total = budget?.total
  for ((index, kind) in BackupJobRun.KINDS.withIndex()) {
    if (budget != null) {
      budget.limitTo(if (index < BackupJobRun.KINDS.lastIndex) total?.let { it * BackupJobRun.PHOTO_SHARE } else null)
      if (budget.exhausted()) return BackupFollowUp.Continue
    }
    val outcome = stage(kind) ?: return null
    when (outcome.last?.stoppedBy) {
      RunStop.STOPPED, RunStop.GATE, RunStop.PHONE -> return BackupFollowUp.None
      else -> Unit
    }
    if (BackupJobRun.waitsForNetwork(outcome)) {
      return BackupFollowUp.Wait(
        when (val waiting = outcome.stage) {
          is StageOutcome.Waiting -> waiting.reason
          is StageOutcome.Stopped -> waiting.reason
          is StageOutcome.NeedsConfirmation -> WaitReason.ConfirmationRequired(waiting.decision.kinds)
          else -> WaitReason.NetworkNotTrusted
        },
      )
    }
    when (val followUp = BackupFollowUp.of(outcome)) {
      BackupFollowUp.None -> Unit
      BackupFollowUp.Busy -> busy = true
      // C1: altro da fare per questo tipo: si passa comunque all'altro, il lavoro dopo continua.
      BackupFollowUp.Continue -> more = true
      else -> return followUp
    }
  }
  return when {
    more -> BackupFollowUp.Continue
    busy -> BackupFollowUp.Busy
    else -> BackupFollowUp.None
  }
}

/** Le verifiche (non verificate, `FULL_HASH`, rotazione) e il guardiano delle copie private (D9, D14). */
@HiltWorker
class SafetyVerifyWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  gallery: GalleryGraph,
  graph: AppGraph,
) : BackupWorker(appContext, params, gallery, graph) {
  override val tag: String = "SafetyVerifyWorker"
  override val kind = BackupWorkScheduling.Kind.SAFETY
  override val diagJob: DiagJob = DiagJob.BACKUP_SAFETY

  override suspend fun stage(stages: BackupStages): BackupFollowUp? = stages.safety(budget.forStage())?.let { BackupFollowUp.ofSafety(it) }
}
