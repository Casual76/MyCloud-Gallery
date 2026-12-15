package dev.pampa.mycloudgallery.work

import android.content.Context
import android.os.Build
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pampa.mycloudgallery.ai.AiDeviceMemory
import dev.pampa.mycloudgallery.ai.AiGraph
import dev.pampa.mycloudgallery.ai.CpuIntensive
import dev.pampa.mycloudgallery.ai.CpuTurns
import dev.pampa.mycloudgallery.ai.Turn
import dev.pampa.mycloudgallery.ai.AiKilledByMemory
import dev.pampa.mycloudgallery.ai.AiStack
import dev.pampa.mycloudgallery.ai.AiStageMark
import dev.pampa.mycloudgallery.core.ai.compute.AiCheckpoint
import dev.pampa.mycloudgallery.core.ai.compute.StageScopeControl
import dev.pampa.mycloudgallery.core.ai.contract.AiDiag
import dev.pampa.mycloudgallery.core.ai.contract.AiStop
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.models.contract.EnsureResult
import dev.pampa.mycloudgallery.core.models.contract.ModelCatalog
import dev.pampa.mycloudgallery.core.models.contract.ModelDiag
import dev.pampa.mycloudgallery.core.models.contract.ModelFailCode
import dev.pampa.mycloudgallery.core.models.contract.ModelId
import dev.pampa.mycloudgallery.core.models.contract.ModelState
import dev.pampa.mycloudgallery.core.models.contract.ModelTrigger
import dev.pampa.mycloudgallery.core.rules.BackgroundActivity
import dev.pampa.mycloudgallery.core.rules.ConfirmationKind
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.RunScope
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.WorkRequest
import dev.pampa.mycloudgallery.core.rules.run.BatchResult
import dev.pampa.mycloudgallery.core.rules.run.CheckpointStore
import dev.pampa.mycloudgallery.core.rules.run.StageOutcome
import dev.pampa.mycloudgallery.core.rules.run.StagedRun
import dev.pampa.mycloudgallery.feature.diagnostics.recording.DiagJob
import dev.pampa.mycloudgallery.feature.diagnostics.recording.DiagJobResult
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.graph.AppGraph
import dev.pampa.mycloudgallery.graph.HeartbeatStore
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * I lavori della Fase 6 (docs/fase6-progetto.md §1.4, §2.7, D17, D22), tutti dentro `GalleryGraph.runIfActive` (l'azzeramento li ferma e
 * li aspetta) e mai nella variante di misura:
 *
 * - [ModelFetchWorker]: i modelli che servono qui (il 270M per tutti, il 440M sugli indicizzatori). Periodico sulle regole di `AI_COMPUTE` e
 *   su una rete non a consumo (MO-9); **accelerato** per "Scarica ora" (il modello chiesto, anche se la pagina si chiude: MO-1) e per il cambio
 *   di ruolo (lavoro di WorkManager, D17: nessun servizio nuovo);
 * - [AiComputeWorker]: `AI_COMPUTE` a tappe da 8 minuti (`StagedRun`, `writesToNas`: prenotazioni e teste `ai`); dopo la sincronizzazione e la
 *   preparazione (lavoro unico) e periodico; "Indicizza ora" e' una richiesta dell'utente. **Le tappe si concatenano** (IX-1): la tappa dopo
 *   ha un nome suo e si accoda a quella in corso, un'attesa delle regole riprogramma il lavoro con la regola unica di [RuleWaits] (FAB-5: col
 *   risparmio energetico acceso il ritardo cresce fino a un'ora, non un risveglio al minuto).
 */
object AiWorkScheduling {
  const val FETCH_WORK = "ai-model-fetch"
  const val FETCH_NOW_WORK = "ai-model-fetch-now"
  const val COMPUTE_WORK = "ai-compute"

  /** "Indicizza ora" e le sue tappe dopo (IX-1): una richiesta dell'utente alla volta; i giri "dopo una novita'" hanno il loro nome. */
  const val COMPUTE_NOW_WORK = "ai-compute-now"

  /** Il giro dopo una sincronizzazione o una preparazione con novita': lavoro unico, assorbe le novita' arrivate mentre gira. */
  const val COMPUTE_NEWS_WORK = "ai-compute-news"

  /**
   * XS-3 (Pacchetto XF): "Analizza adesso" dal visore. Una richiesta dell'utente **non confermata** (dati mobili, roaming e tetto superato
   * chiedono conferma e qui nessun foglio la da': la richiesta aspetta il Wi-Fi) e **solo per i media chiesti**: il resto resta al lavoro in
   * background con le sue regole. Ha il suo nome: non si confonde con "Indicizza ora".
   */
  const val COMPUTE_ASKED_WORK = "ai-compute-asked"
  const val KEY_ONLY_ASKED = "only-asked"

  /** La tappa dopo di un giro non richiesto dall'utente (periodico o novita'): si accoda a quella in corso, mai buttata. */
  const val COMPUTE_NEXT_WORK = "ai-compute-next"
  const val TAG = "ai"
  const val KEY_TRIGGER = "trigger"
  const val KEY_USER = "user"
  const val KEY_MODEL = "model"

  val PERIOD: Duration = 6.hours


  fun ensure(context: Context) {
    val wm = WorkManager.getInstance(context.applicationContext)
    wm.enqueueUniquePeriodicWork(
      FETCH_WORK,
      ExistingPeriodicWorkPolicy.KEEP,
      PeriodicWorkRequestBuilder<ModelFetchWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).setConstraints(LanConstraints.unmetered()).addTag(TAG).build(),
    )
    wm.enqueueUniquePeriodicWork(
      COMPUTE_WORK,
      ExistingPeriodicWorkPolicy.KEEP,
      PeriodicWorkRequestBuilder<AiComputeWorker>(PERIOD.inWholeHours, TimeUnit.HOURS).addTag(TAG).build(),
    )
  }

  /**
   * "Scarica ora" e il cambio di ruolo: un lavoro accelerato (D17) **per il modello chiesto** ([model]; senza, tutti quelli voluti). Un nome per
   * modello: due richieste di modelli diversi non si buttano a vicenda. Il vincolo di rete e' una rete qualunque per "Scarica ora" (la rete la
   * giudica il cancello di rete dentro il lavoro: dati mobili con la conferma, mai roaming) e una rete non a consumo per il cambio di ruolo
   * (R11). Accelerato solo da Android 12 (MO-9): prima WorkManager lo vuole in primo piano e lancia.
   */
  fun fetchNow(context: Context, trigger: ModelTrigger, model: ModelId? = null, automatic: Boolean = false): androidx.work.Operation {
    val builder = OneTimeWorkRequestBuilder<ModelFetchWorker>()
      .setInputData(workDataOf(KEY_TRIGGER to trigger.name, KEY_MODEL to model?.value))
      .setConstraints(if (trigger == ModelTrigger.ROLE_CHANGED) LanConstraints.unmetered() else LanConstraints.anyNetwork())
      .addTag(TAG)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
    val name = if (model != null) "$FETCH_NOW_WORK-${model.value}" else FETCH_NOW_WORK
    return WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(name, if (automatic || trigger == ModelTrigger.RULES) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, builder.build())
  }

  /** "Indicizza ora" (D22): una richiesta dell'utente; una sola alla volta (un secondo tocco mentre gira o aspetta non ne mette un altro). */
  fun indexNow(context: Context, scope: CoroutineScope) = scope.launch {
    val manager = WorkManager.getInstance(context.applicationContext)
    val running = manager.getWorkInfosForUniqueWorkFlow(COMPUTE_NOW_WORK).first()
      .any { it.state == androidx.work.WorkInfo.State.RUNNING }
    // Una tappa attiva continua; una richiesta ferma per un vecchio ritardo riparte subito.
    manager.enqueueUniqueWork(COMPUTE_NOW_WORK, if (running) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, computeRequest(user = true))
  }

  /**
   * Dopo la sincronizzazione o la preparazione con novita': un giro del calcolo. Ha un nome suo, **diverso da "Indicizza ora"**: prima i due
   * dividevano `COMPUTE_NOW_WORK` e un giro delle novita' in coda assorbiva il tocco dell'utente (o il contrario). Lavoro unico (`KEEP`): le
   * novita' arrivate mentre gira le raccoglie la tappa dopo.
   */
  fun analyzeAsked(context: Context) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(COMPUTE_ASKED_WORK, ExistingWorkPolicy.KEEP, computeRequest(user = true, onlyAsked = true))
  }

  fun afterNews(context: Context) {
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(COMPUTE_NEWS_WORK, ExistingWorkPolicy.KEEP, computeRequest(user = false))
  }

  /**
   * **La tappa dopo** (IX-1). Un lavoro che ha lasciato altro da fare (la tappa e' finita per tempo) la chiede dal proprio interno: il nome e' quello
   * della sua catena (la richiesta dell'utente continua come richiesta dell'utente) e la politica e' `APPEND_OR_REPLACE`, che si accoda a chi sta
   * girando. Con `KEEP` WorkManager la buttava, perche' il lavoro in corso e' "non finito": "Indicizza ora" analizzava circa 1.300 foto e si fermava.
   */
  fun continueCompute(
    context: Context,
    user: Boolean,
    delayMs: Long = 0,
    constraints: Constraints = Constraints.NONE,
    attempt: Int = 0,
    onlyAsked: Boolean = false,
  ) {
    val name = if (onlyAsked) COMPUTE_ASKED_WORK else if (user) COMPUTE_NOW_WORK else COMPUTE_NEXT_WORK
    WorkManager.getInstance(context.applicationContext)
      .enqueueUniqueWork(name, ExistingWorkPolicy.APPEND_OR_REPLACE, computeRequest(user, delayMs, constraints, attempt, onlyAsked))
  }

  /**
   * **Un'attesa delle regole riprogramma** (IX-1), come il backup e con la stessa regola ([RuleWaits.followUpOf], una sola per tutti i lavori): il
   * lavoro dopo con il vincolo o il ritardo esatti dove ci sono (l'inizio della fascia, la carica), altrimenti con un ritardo che cresce. Niente
   * polling per il NAS spento, il profilo inattivo, il congelamento, i limiti di Android: aspettano il giro periodico o una novita'.
   *
   * FAB-5: prima il risparmio energetico e la batteria fra il 16% e il 19% chiedevano il vincolo "batteria non scarica", che Android da' subito per
   * soddisfatto: il lavoro si svegliava ogni minuto per ore. [attempt] e' il numero del tentativo dagli input del lavoro ([RuleWaits.KEY_ATTEMPT]).
   */
  fun afterWait(context: Context, user: Boolean, wait: WaitReason, attempt: Int = 0, now: LocalDateTime = LocalDateTime.now(), onlyAsked: Boolean = false) {
    val follow = RuleWaits.followUpOf(wait, now, attempt) ?: return
    continueCompute(context, user, follow.delay.inWholeMilliseconds, follow.constraints(), follow.attempt, onlyAsked)
  }

  /** La richiesta di un giro del calcolo **senza vincoli di carica** (pacchetto B, BS-2): la ripresa dopo che una scelta dell'utente ha tolto il blocco della batteria. Stesso lavoro delle novita'. */
  fun resumeRequest(): OneTimeWorkRequest = computeRequest(user = false)

  private fun computeRequest(
    user: Boolean,
    delayMs: Long = 0,
    constraints: Constraints = Constraints.NONE,
    attempt: Int = 0,
    onlyAsked: Boolean = false,
  ): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<AiComputeWorker>()
      .setInputData(workDataOf(KEY_USER to user, KEY_ONLY_ASKED to onlyAsked, RuleWaits.KEY_ATTEMPT to attempt))
      .setConstraints(constraints)
      .apply { if (delayMs > 0) setInitialDelay(delayMs, TimeUnit.MILLISECONDS) }
      .addTag(TAG)
      .build()
}

/**
 * XS-3: che cosa fa **dopo** di se' una tappa di "Analizza adesso" (richiesta dell'utente non confermata, solo per i media chiesti). Funzione pura
 * (provata in `AskedStageTest` senza WorkManager): una tappa finita per tempo si riaccoda; un'attesa delle regole riprogramma come ogni lavoro; una
 * conferma richiesta **non apre nessun foglio** (mai una conferma implicita):
 * - per i **dati mobili o il roaming** (anche con il tetto mobile raggiunto) riparte da sola sulla rete non a consumo ([AskedFollowUp.OnUnmetered]);
 * - per il **tetto superato su una rete gia' buona** (XS2-3: il Wi-Fi non cambia niente) NON si riaccoda senza ritardo: ritenta con un ritardo che cresce
 *   da 30 minuti a un'ora ([AskedFollowUp.AfterCap], [RuleWaits.overCap]), cosi' vede il reset del ciclo o un'impostazione cambiata in un'ora al piu';
 * - **la catena finisce se non restano richieste valide** ([hasRequests] falso: scadute da 24 ore, finite, cancellate), qualunque sia l'esito, anche quando
 *   il cancello delle regole ha fermato la tappa prima di partire;
 * - una tappa finita non lascia niente, salvo una richiesta arrivata dopo l'ultima lettura (un giro in piu', per i soli chiesti).
 */
sealed interface AskedFollowUp {
  data object Done : AskedFollowUp

  data object Again : AskedFollowUp

  data class AfterWait(val reason: WaitReason) : AskedFollowUp

  data object OnUnmetered : AskedFollowUp

  /** Tetto superato su una rete gia' buona: ritenta fra [delay] (sempre sulla rete non a consumo), con il numero di tentativo [attempt] negli input. */
  data class AfterCap(val delay: Duration, val attempt: Int) : AskedFollowUp
}

/**
 * XS2-3: una catena di "Analizza adesso" ([only]) **senza richieste valide** finisce subito, prima del cancello iniziale delle regole e di ogni attesa: la
 * scadenza a 24 ore (e il "fatto" o il "cancellato") vale anche per i seguiti gia' in coda. Un lavoro che non e' di "Analizza adesso" non finisce mai qui.
 */
internal fun askedChainEnded(only: Boolean, hasRequests: Boolean): Boolean = only && !hasRequests

fun askedFollowUp(outcome: StageOutcome?, askedSinceStart: Boolean, hasRequests: Boolean = true, attempt: Int = 0): AskedFollowUp {
  if (!hasRequests) return AskedFollowUp.Done
  return when (outcome) {
    is StageOutcome.Yielded -> AskedFollowUp.Again
    is StageOutcome.Waiting -> AskedFollowUp.AfterWait(outcome.reason)
    is StageOutcome.Stopped -> AskedFollowUp.AfterWait(outcome.reason)
    is StageOutcome.NeedsConfirmation -> {
      val kinds = outcome.decision.kinds
      val capOnly = ConfirmationKind.OVER_CAP in kinds && ConfirmationKind.MOBILE_DATA !in kinds && ConfirmationKind.ROAMING !in kinds
      if (capOnly) RuleWaits.overCap(attempt).let { AskedFollowUp.AfterCap(it.delay, it.attempt) } else AskedFollowUp.OnUnmetered
    }
    is StageOutcome.Finished -> if (askedSinceStart) AskedFollowUp.Again else AskedFollowUp.Done
    null -> AskedFollowUp.Done
  }
}

/** Nessun punto di ripresa proprio: la ripresa vera e' `AiResults.saved` (ogni media si salva subito, D22). */
object NoAiCheckpoints : CheckpointStore<AiCheckpoint> {
  override suspend fun load(): AiCheckpoint? = null

  override suspend fun save(checkpoint: AiCheckpoint) = Unit

  override suspend fun clear() = Unit
}

/** Una tappa del calcolo AI (testabile senza WorkManager): regole di `AI_COMPUTE`, 8 minuti, battito a lavoro finito. */
class AiStages(private val graph: AppGraph, private val ai: AiGraph, noBackup: File) {
  val beat = HeartbeatStore(File(noBackup, HEARTBEAT_AI))
  private val mark = AiStageMark(File(noBackup, AiStageMark.FILE))

  /**
   * Cantiere 5B: l'ultima tappa si e' fermata pulita per memoria scarsa ([AiStop.MEMORY_LOW]: risultati salvati, motore rilasciato). Non e'
   * "altro lavoro subito" (niente tappa che riparte e si riferma in un ciclo): `AiComputeWorker` la riprogramma dopo una pausa.
   */
  @Volatile var memoryStopped: Boolean = false
    private set

  /**
   * Una tappa. [only] (XS-3): "Analizza adesso" dal visore, una richiesta dell'utente **non confermata** e **solo per i media chiesti**; senza,
   * [user] distingue "Indicizza ora" (confermata, tutto) dal lavoro in background.
   */
  suspend fun compute(user: Boolean, only: Boolean = false): StageOutcome {
    // DG-3: la tappa di prima e' morta? E se Android l'ha chiusa per memoria (E-A16), `AI_KILLED_MEMORY` in Diagnostica.
    reportInterruptedStage()
    mark.begin(graph.platform.deviceNow())
    val request = Companion.requestOf(user, only)
    val outcome = try {
      // OB-3: con l'app in uso i thread del calcolo scendono di priorita' (anche per «Indicizza ora», che non riduce il ritmo).
      graph.quietly { stage(request, only) }
    } finally {
      mark.end()
    }
    // IX-2: cio' che la pagina Ricerca e modelli dira' dopo, anche in un altro processo (le attese delle regole non passavano dal motore).
    // XS-7: con la richiesta davvero eseguita (utente o background), che decide il motivo vero di una pausa.
    ai.noteStage(outcome, request)
    // DG-4: poco spazio e vettori non validi si perdevano con il processo della notte: ora arrivano anche dagli eventi.
    ai.computeCounters()?.let { c ->
      if (c.storageLow.get() > 0) graph.events.code(AiDiag.AI_STORAGE_LOW)
      if (c.vectorsInvalid.get() > 0) graph.events.code(AiDiag.AI_VECTOR_INVALID)
    }
    return outcome
  }

  private suspend fun reportInterruptedStage() {
    val markedAt = mark.interruptedAt() ?: return
    val exits = runCatching { graph.platform.healthReader.read().lastExitReasons }.getOrDefault(emptyList())
    if (AiKilledByMemory.wasKilled(markedAt, exits)) graph.events.code(AiDiag.AI_KILLED_MEMORY)
  }

  private suspend fun stage(request: WorkRequest, only: Boolean): StageOutcome {
    memoryStopped = false
    val outcome = StagedRun(request = request, rules = graph.stageRules(), ledger = graph.trafficLedger, checkpoints = NoAiCheckpoints)
      .run({ scope, _ ->
        val results = ai.runStage(Duration.INFINITE, StageScopeControl(scope), only) ?: return@run BatchResult(hasMore = false)
        // Cantiere 5B: memoria scarsa chiude la tappa (niente lotto dopo, che si fermerebbe subito di nuovo).
        if (results.any { it.second.stoppedBy == AiStop.MEMORY_LOW }) {
          memoryStopped = true
          return@run BatchResult(hasMore = false)
        }
        BatchResult(hasMore = results.any { it.second.stoppedBy == AiStop.BUDGET || it.second.stoppedBy == AiStop.RULES })
      })
    // Il battito dice "lavoro finito": non per una tappa fermata dalla memoria.
    if (outcome is StageOutcome.Finished && !memoryStopped) beat.beat(graph.platform.deviceNow())
    return outcome
  }

  companion object {
    const val HEARTBEAT_AI = "heartbeat-ai-compute"

    /**
     * La richiesta alle regole di una tappa. XS-3: "Analizza adesso" ([only]) e' una richiesta dell'utente **non confermata**: dati mobili, roaming
     * e tetto superato chiedono conferma, e nessun foglio la da': la richiesta resta prima in coda e aspetta il Wi-Fi (la capsula lo dice). "Indicizza
     * ora" ([user]) resta confermata (e' un tasto con il suo nome), il lavoro in background non e' mai una richiesta dell'utente.
     */
    fun requestOf(user: Boolean, only: Boolean): WorkRequest = when {
      only -> WorkRequest.UserInitiated(BackgroundActivity.AI_COMPUTE, confirmed = false, writesToNas = true)
      user -> WorkRequest.UserInitiated(BackgroundActivity.AI_COMPUTE, confirmed = true, writesToNas = true)
      else -> WorkRequest.Background(BackgroundActivity.AI_COMPUTE, writesToNas = true)
    }
  }
}

/**
 * I modelli che il lavoro dei modelli prepara (Fase 6 P11, Fase 8 P13): il 270M e il ritaglio sempre, il 440M sugli indicizzatori e, **solo dove Persone e'
 * attiva qui** ([facesActive]: accesa, non esclusa, avviso visto), YuNet e SFace (D8). `ModelCatalog.needed` e' l'unico elenco. Prima dell'attivazione i
 * due modelli dei volti non si estraggono dall'APK; alla disattivazione o all'esclusione li toglie la cancellazione locale.
 */
internal fun modelsWanted(indexer: Boolean, facesActive: Boolean): List<ModelId> {
  val roles = if (indexer) setOf(dev.pampa.mycloudgallery.core.trust.data.DeviceRole.INDEXER) else emptySet()
  val features = if (facesActive) setOf(dev.pampa.mycloudgallery.core.models.contract.ModelFeature.FACES) else emptySet()
  return ModelCatalog.needed(roles, features).map { it.id }
}

/** Il calcolo AI in background (§2.7, D22). */
@HiltWorker
class AiComputeWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  private val gallery: GalleryGraph,
  private val graph: AppGraph,
  private val stack: AiStack,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    if (!gallery.backgroundWorkAllowed) return Result.success()
    // XS-3: "Analizza adesso" e' una richiesta dell'utente, non confermata e solo per i media chiesti.
    val only = inputData.getBoolean(AiWorkScheduling.KEY_ONLY_ASKED, false)
    // XS2-3: una catena di "Analizza adesso" senza richieste valide (scadute da 24 ore, finite, cancellate) finisce **subito**, prima del cancello iniziale
    // delle regole e prima di aspettare la famiglia: la scadenza vale anche per i seguiti gia' in coda.
    if (askedChainEnded(only, hasRequests = stack.ai.urgent.urgent().isNotEmpty())) return Result.success()
    gallery.awaitReady(COLD_START_WAIT)
    val user = inputData.getBoolean(AiWorkScheduling.KEY_USER, false) || only
    // FAB-5: quante attese di fila senza un vincolo esatto ha gia' fatto questa catena: il ritardo della prossima cresce.
    val attempt = inputData.getInt(RuleWaits.KEY_ATTEMPT, 0)
    val startedAt = System.currentTimeMillis()
    val stages = AiStages(graph, stack.ai, applicationContext.noBackupFilesDir)
    // Cantiere 5B: il turno delle inferenze pesanti (`cpuIntensive`): mai insieme al calcolo dei volti. Occupato oltre l'attesa: si riprova piu' tardi.
    var busy = false
    val outcome = try {
      gallery.runIfActive {
        gallery.nas?.start()
        when (val turn = CpuIntensive.withTurn(CpuTurns.AI, CpuTurns.waitFor(user)) { stages.compute(user, only) }) {
          is Turn.Ran -> turn.value
          Turn.Busy -> {
            busy = true
            null
          }
        }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      StopReports.report(graph, DiagJob.AI_COMPUTE, StopReports.reasonOf(this))
      throw e
    } catch (e: Exception) {
      GalleryLog.e(TAG, e) { "tappa del calcolo non riuscita" }
      graph.events.jobFailed(DiagJob.AI_COMPUTE)
      return Result.success()
    }
    if (busy) {
      // Cantiere 5B: il calcolo dei volti tiene il turno: la stessa catena riparte fra poco (nessuna tappa e' partita, niente da segnare).
      AiWorkScheduling.continueCompute(applicationContext, user, delayMs = CpuTurns.RETRY_AFTER.inWholeMilliseconds, attempt = attempt, onlyAsked = only)
      return Result.success()
    }
    outcome?.let { graph.events.stage(DiagJob.AI_COMPUTE, it) }
    if (stages.memoryStopped) {
      // Cantiere 5B: la tappa si e' fermata pulita per memoria scarsa (il 440M e' gia' rilasciato): la stessa catena riparte dopo una pausa, mai subito.
      AiWorkScheduling.continueCompute(applicationContext, user, delayMs = AiDeviceMemory.MEMORY_RETRY.inWholeMilliseconds, attempt = attempt, onlyAsked = only)
      return Result.success()
    }
    // IX-1: la tappa dopo si accoda a questo lavoro (nome della sua catena, APPEND_OR_REPLACE), e un'attesa delle regole riprogramma.
    if (only) {
      val hasRequests = stack.ai.urgent.urgent().isNotEmpty()
      when (val next = askedFollowUp(outcome, stack.ai.urgent.askedSince(startedAt), hasRequests, attempt)) {
        AskedFollowUp.Again -> AiWorkScheduling.continueCompute(applicationContext, user, onlyAsked = true)
        is AskedFollowUp.AfterWait -> AiWorkScheduling.afterWait(applicationContext, user, next.reason, attempt, onlyAsked = true)
        AskedFollowUp.OnUnmetered ->
          AiWorkScheduling.continueCompute(applicationContext, user, constraints = LanConstraints.unmetered(), onlyAsked = true)
        is AskedFollowUp.AfterCap ->
          AiWorkScheduling.continueCompute(
            applicationContext, user, delayMs = next.delay.inWholeMilliseconds, constraints = LanConstraints.unmetered(), attempt = next.attempt, onlyAsked = true,
          )
        AskedFollowUp.Done -> Unit
      }
    } else {
      when (outcome) {
        is StageOutcome.Yielded -> AiWorkScheduling.continueCompute(applicationContext, user)
        is StageOutcome.Waiting -> AiWorkScheduling.afterWait(applicationContext, user, outcome.reason, attempt)
        is StageOutcome.Stopped -> AiWorkScheduling.afterWait(applicationContext, user, outcome.reason, attempt)
        else -> Unit
      }
    }
    return Result.success()
  }

  companion object {
    const val TAG = "AiComputeWorker"
    val COLD_START_WAIT: Duration = 20.seconds
  }
}

/** I modelli della ricerca (D16, D17): verifica e scaricamento con ripresa, dalle sorgenti in ordine (NAS, HTTPS, cartella dal PC). */
@HiltWorker
class ModelFetchWorker @AssistedInject constructor(
  @Assisted appContext: Context,
  @Assisted params: WorkerParameters,
  private val gallery: GalleryGraph,
  private val graph: AppGraph,
  private val stack: AiStack,
  /** Fase 8 (P13, D8): i modelli dei volti servono solo dove Persone e' attiva qui (`ModelCatalog.needed` con la funzione `FACES`). */
  private val faces: dev.pampa.mycloudgallery.faces.FacesGraph,
) : CoroutineWorker(appContext, params) {

  // Wave A3 (P1-5): come `BackupWorker` (A5), tutto su `Dispatchers.IO` (catalogo, MediaStore, NAS), mai sui thread di calcolo di `CoroutineWorker`.
  override suspend fun doWork(): Result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { graph.quietly { fetchModels() } }

  private suspend fun fetchModels(): Result {
    if (!gallery.backgroundWorkAllowed) return Result.success()
    // MO-5: in un processo appena nato la famiglia non e' ancora pronta e `runIfActive` risponderebbe null, consumando il giro.
    gallery.awaitReady(AiComputeWorker.COLD_START_WAIT)
    val trigger = inputData.getString(AiWorkScheduling.KEY_TRIGGER)?.let { name -> ModelTrigger.entries.firstOrNull { it.name == name } }
      ?: ModelTrigger.RULES
    val asked: ModelId? = inputData.getString(AiWorkScheduling.KEY_MODEL)?.let { name -> ModelCatalog.ALL.firstOrNull { it.id.value == name }?.id }

    // MO-9: in background lo scaricamento segue le regole di AI_COMPUTE (pesante: fascia, carica, caldo, Wi-Fi di casa). Cio' che l'utente chiede
    // ("Scarica ora") o il cambio di ruolo che ha appena fatto non le aspetta; la rete la giudica sempre il cancello di rete dei modelli.
    if (trigger == ModelTrigger.RULES && !rulesAllow()) {
      graph.events.result(DiagJob.MODEL_FETCH, DiagJobResult.WAITING)
      return Result.success()
    }

    val results = gallery.runIfActive {
      // MO-7: una verifica per processo (ogni apertura verifica comunque), e nessun `ensure` per cio' che e' gia' pronto.
      runCatching { stack.localModels.refreshOnce() }
      val states = stack.localModels.manager.states.value
      val wanted = if (asked != null) {
        listOf(asked)
      } else {
        // Il 270M e il ritaglio del soggetto sempre (nell'APK, una copia locale fra i modelli verificati, senza rete), il 440M sugli indicizzatori e, solo dove
        // Persone e' attiva qui, YuNet e SFace (anch'essi nell'APK): `ModelCatalog.needed` e' l'unico elenco.
        modelsWanted(indexer = stack.ai.indexer.value, facesActive = faces.activeHere())
      }
      val out = ArrayList<Pair<ModelId, EnsureResult>>()
      // I4: gli 8 minuti sono del lavoro, non di ogni modello in fila (due modelli da 8 minuti superano i circa 10 di un lavoro e il secondo
      // verrebbe fermato a meta' dal sistema): il tempo che resta passa al modello dopo, e quello che non entra riprende al giro dopo.
      val started = System.nanoTime()
      for (id in wanted.filter { states[it] !is ModelState.Ready }) {
        val left = BUDGET - (System.nanoTime() - started).nanoseconds
        if (left <= Duration.ZERO) break
        // R10: ogni modello e' isolato: l'errore di uno non salta gli altri.
        val result = try {
          stack.localModels.manager.ensure(id, trigger, left)
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          EnsureResult.Failed(ModelFailCode.FETCH_FAILED)
        }
        out += id to result
      }
      // D18, MO-4: il primo dispositivo che ha il modello lo mette sul NAS per gli altri; mai un'eccezione.
      if (out.isNotEmpty()) runCatching { stack.localModels.shareOnNas() }
      out
    }
    GalleryLog.d(TAG) { "modelli: ${results?.map { it.second.javaClass.simpleName }}" }
    // DG-2: i guasti dei modelli arrivano in Diagnostica con il loro codice (solo il codice, D40) e il lavoro dice com'e' andato.
    if (results != null) report(results)
    if (results != null && results.isNotEmpty() && results.all { it.second is EnsureResult.Ready } && stack.ai.indexer.value) {
      AiWorkScheduling.afterNews(applicationContext)
      // CA-4: i modelli pronti sono la novita' che mancava anche ai volti (YuNet e SFace si preparano qui): se Persone e' attiva qui il suo calcolo segue.
      if (faces.activeHere()) FacesWorkScheduling.afterNews(applicationContext)
    }
    return Result.success()
  }

  /** Le regole di AI_COMPUTE lasciano partire un lavoro in background che usa la rete? (Il solo buffer locale non basta per scaricare.) */
  private suspend fun rulesAllow(): Boolean {
    val decision = graph.stageRules().decide(WorkRequest.Background(BackgroundActivity.AI_COMPUTE), running = false)
    return decision is RuleDecision.Run && decision.scope == RunScope.FULL
  }

  private fun report(results: List<Pair<ModelId, EnsureResult>>) {
    var failed = false
    for ((_, result) in results) {
      if (result !is EnsureResult.Failed) continue
      when (result.code) {
        ModelFailCode.FETCH_FAILED -> graph.events.code(ModelDiag.AI_MODEL_FETCH_FAILED)
        ModelFailCode.MISMATCH, ModelFailCode.VERIFY_FAILED -> graph.events.code(ModelDiag.AI_MODEL_MISMATCH)
        ModelFailCode.NO_SPACE -> graph.events.code(ModelDiag.AI_MODEL_NO_SPACE)
        // Serve la conferma sui dati mobili: la pagina la chiede, non e' un guasto.
        ModelFailCode.NETWORK_REFUSED -> Unit
      }
      if (result.code != ModelFailCode.NETWORK_REFUSED) failed = true
    }
    if (failed) graph.events.jobFailed(DiagJob.MODEL_FETCH)
    else if (results.any { it.second !is EnsureResult.Ready }) graph.events.result(DiagJob.MODEL_FETCH, DiagJobResult.WAITING)
    else if (results.isNotEmpty()) graph.events.result(DiagJob.MODEL_FETCH, DiagJobResult.FINISHED)
  }

  companion object {
    const val TAG = "ModelFetchWorker"
    val BUDGET: Duration = 8.minutes
  }
}
