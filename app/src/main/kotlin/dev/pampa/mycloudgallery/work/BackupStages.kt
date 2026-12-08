package dev.pampa.mycloudgallery.work

import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.core.backup.contract.BackupGateState
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupRunResult
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.GuardScope
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.contract.SafetyVerifier
import dev.pampa.mycloudgallery.core.backup.contract.VerifyReport
import dev.pampa.mycloudgallery.core.backup.contract.VerifyScope
import dev.pampa.mycloudgallery.core.backup.upload.BackupStageOutcome
import dev.pampa.mycloudgallery.core.backup.upload.UploadStages
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.rules.BackgroundActivity
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.NetworkClassifier
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.RuleEvaluator
import dev.pampa.mycloudgallery.core.rules.SystemState
import dev.pampa.mycloudgallery.core.rules.SystemStateProvider
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.WorkRequest
import dev.pampa.mycloudgallery.core.rules.run.BatchResult
import dev.pampa.mycloudgallery.core.rules.run.StageConfig
import dev.pampa.mycloudgallery.core.rules.run.StageOutcome
import dev.pampa.mycloudgallery.core.rules.run.StageRules
import dev.pampa.mycloudgallery.core.rules.run.StageStats
import dev.pampa.mycloudgallery.core.rules.run.StagedRun
import dev.pampa.mycloudgallery.core.rules.settings.QuickPhotoProtection
import dev.pampa.mycloudgallery.core.rules.settings.RuleSettingsStore
import dev.pampa.mycloudgallery.core.rules.traffic.TrafficLedger
import dev.pampa.mycloudgallery.feature.diagnostics.recording.DiagJob
import dev.pampa.mycloudgallery.graph.AppGraph
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException

/**
 * Le regole di una corsa "Proteggi subito le foto nuove" (D34, Q7 (a)): le impostazioni dell'utente con la sola `PHOTO_BACKUP` sostituita
 * da [QuickPhotoProtection.RULE] (nessuna fascia, anche a batteria sopra la soglia, solo il Wi-Fi di casa). Il valutatore e' lo stesso
 * di tutti i lavori; qui cambia solo l'insieme di regole. Spenta la regola, la corsa non parte.
 */
class QuickPhotoStageRules(
  private val settings: RuleSettingsStore,
  private val evaluator: RuleEvaluator,
  private val state: SystemStateProvider,
  private val ledger: TrafficLedger,
) : StageRules {
  override suspend fun decide(request: WorkRequest, running: Boolean): RuleDecision =
    QuickPhotoProtection.evaluate(evaluator, settings.current(), state.current(), ledger.currentUsage(), running)

  override suspend fun isPluggedIn(): Boolean = state.current().power.pluggedIn
}

/**
 * **A4 (audit 1, regola approvata da Alessio)**: il risparmio energetico ferma il backup **solo a batteria**. In carica e sul Wi-Fi di casa il
 * telefono non consuma la batteria e la rete e' quella giusta: il risparmio energetico non ferma il backup (ne' le verifiche). A batteria con il
 * risparmio energetico acceso il backup resta in pausa, come sempre (E-P10). Pura, provata su JVM.
 */
object SmartPowerSaver {

  /** In carica e sul Wi-Fi di casa: il risparmio energetico non conta per il backup. */
  fun ignoresPowerSaver(state: SystemState): Boolean =
    state.power.pluggedIn && NetworkClassifier.classify(state.network) == NetworkClass.HOME_WIFI

  /** Il verdetto aspetta (o ferma) **anche** per il risparmio energetico. */
  fun blockedByPowerSaver(decision: RuleDecision): Boolean = when (decision) {
    is RuleDecision.Wait -> decision.reason == WaitReason.PowerSaver || WaitReason.PowerSaver in decision.alsoBlockedBy
    is RuleDecision.Stop -> decision.reason == WaitReason.PowerSaver || WaitReason.PowerSaver in decision.alsoBlockedBy
    else -> false
  }

  /** Lo stato con il risparmio energetico spento: le regole rivalutate senza (le altre ragioni restano tutte). */
  fun withoutPowerSaver(state: SystemState): SystemState = state.copy(power = state.power.copy(powerSaveMode = false))
}

/**
 * A4: le regole di una tappa del backup con [SmartPowerSaver]. Se il verdetto di [inner] aspetta anche per il risparmio energetico e il telefono e'
 * in carica sul Wi-Fi di casa, le regole si rivalutano ([reevaluate]) con lo stesso stato e il risparmio energetico spento: ogni altra ragione
 * (fascia, batteria, rete, caldo, tetti, congelamento, versione fermata) vale come prima. Altrimenti il verdetto e' quello di [inner].
 */
class SmartPowerSaverStageRules(
  private val inner: StageRules,
  private val state: SystemStateProvider,
  private val reevaluate: suspend (request: WorkRequest, state: SystemState, running: Boolean) -> RuleDecision,
) : StageRules {
  override suspend fun decide(request: WorkRequest, running: Boolean): RuleDecision {
    val decision = inner.decide(request, running)
    if (!SmartPowerSaver.blockedByPowerSaver(decision)) return decision
    val now = state.current()
    if (!SmartPowerSaver.ignoresPowerSaver(now)) return decision
    return reevaluate(request, SmartPowerSaver.withoutPowerSaver(now), running)
  }

  override suspend fun isPluggedIn(): Boolean = inner.isPluggedIn()
}

/** Che cosa ha fatto una tappa delle verifiche e del guardiano, solo numeri. */
class SafetyStageOutcome(
  val stages: List<StageOutcome>,
  val verified: Int,
  val mismatched: Int,
  val guardCreated: Int,
  val problem: BackupProblemCode?,
) {
  /** Almeno una tappa ha lasciato altro da fare: il lavoro dopo riprende. */
  val yielded: Boolean get() = stages.any { it is StageOutcome.Yielded }

  /** Il motivo per cui la prima tappa che non e' partita aspetta, se c'e'. */
  val waiting: StageOutcome.Waiting? get() = stages.filterIsInstance<StageOutcome.Waiting>().firstOrNull()

  override fun toString(): String = "SafetyStageOutcome(${stages.size} tappe, verificate=$verified, non integre=$mismatched, copie=$guardCreated)"
}

/**
 * Il backup nei **lavori a tappe** (Fase 5A, P7; docs/fase5-progetto.md §2.8, D11, D34, F4-D22): ogni tappa e' un `StagedRun` di core-rules
 * (regole prima di partire e a ogni lotto, traffico registrato subito, otto minuti al massimo) dentro [BackupGraph.exclusive] (motore,
 * verifiche e guardiano uno alla volta). Testabile senza WorkManager.
 *
 * - [photos] e [videos]: `PHOTO_BACKUP` (leggera) e `VIDEO_BACKUP` (pesante, solo Wi-Fi di casa); [quick]: D34 con le sue regole;
 * - [user]: il primo backup e "Fai ora", `UserInitiated` (scavalca fascia e carica; sui dati mobili chiede conferma, mai a caso);
 * - [safety]: il guardiano (D9), poi le verifiche, `FULL_HASH` e la rotazione (D14) con la regola dell'attivita' del tipo di media: le
 *   copie leggere sotto `PHOTO_BACKUP`, quelle pesanti sotto `VIDEO_BACKUP`. Le verifiche leggono soltanto: non vedono il congelamento
 *   ne' la pausa dell'utente (R4); girano anche se il guardiano fallisce (R1, [guardThenVerify]).
 */
class BackupStages(private val graph: AppGraph, private val backup: BackupGraph) {

  /**
   * RE-3: il motore delle regole preceduto dall'attesa della rete (un solo punto per tutti i lavori a tappe). A4: in carica sul Wi-Fi di casa il
   * risparmio energetico non ferma il backup ([SmartPowerSaverStageRules]).
   */
  private fun rules(): StageRules = SmartPowerSaverStageRules(graph.stageRules(), graph.stateProvider) { request, state, running ->
    RuleEvaluator().evaluate(request, backup.ruleSettings.current().toRuleSet(), state, graph.trafficLedger.currentUsage(), running)
  }

  /** A4: le regole di "Proteggi subito le foto nuove" (D34), con la stessa regola del risparmio energetico. */
  private fun quickRules(): StageRules = SmartPowerSaverStageRules(
    graph.settled(QuickPhotoStageRules(backup.ruleSettings, RuleEvaluator(), graph.stateProvider, graph.trafficLedger)),
    graph.stateProvider,
  ) { _, state, running ->
    QuickPhotoProtection.evaluate(RuleEvaluator(), backup.ruleSettings.current(), state, graph.trafficLedger.currentUsage(), running)
  }

  /**
   * Una tappa (`StagedRun`). C1 (audit 1): con [maxDuration] la tappa dura al piu' tanto (mai oltre gli otto minuti di sempre): un lavoro di
   * WorkManager sta sotto i 9 minuti in tutto, con un margine sui 10 che Android concede, e si ferma pulito (punto di ripresa nel diario).
   */
  private fun staged(request: WorkRequest, rules: StageRules = rules(), maxDuration: Duration? = null) = StagedRun(
    request = request,
    rules = rules,
    ledger = graph.trafficLedger,
    checkpoints = NoCheckpoints,
    config = StageConfig(stageDuration = stageDurationFor(maxDuration)),
  )

  /** Una tappa di backup di [kind] (lavoro normale, o `trigger` dell'utente con [confirmed]). Null: niente da fare / il backup non parte. */
  suspend fun round(
    kind: BackupKind,
    trigger: BackupTrigger,
    userEstimate: Long? = null,
    confirmed: Boolean = false,
    maxDuration: Duration? = null,
  ): BackupStageOutcome? {
    if (!backup.start()) return null
    val parts = backup.parts ?: return null
    val activity = if (kind == BackupKind.PHOTOS) BackgroundActivity.PHOTO_BACKUP else BackgroundActivity.VIDEO_BACKUP
    val userInitiated = trigger == BackupTrigger.FIRST_BACKUP || trigger == BackupTrigger.USER_NOW
    val request = if (userInitiated) {
      WorkRequest.UserInitiated(activity, userEstimate, confirmed, writesToNas = true)
    } else {
      WorkRequest.Background(activity, writesToNas = true)
    }
    val stageRules = if (trigger == BackupTrigger.QUICK_NEW_PHOTOS) quickRules() else rules()
    // Il primo backup lo avvia l'utente (cartella del dispositivo, D7); la scansione dell'area privata deve essere finita (§2.11 punto 1).
    if (backup.settings.deviceFolder.value == null || !backup.privateAreaScanned()) return null
    // BK-7: un'area segnata "in sola lettura" si rimette alla prova prima di guardare il cancello. Prima la prova veniva dopo, e il cancello
    // chiuso dalla sola lettura la saltava: dopo che l'admin aveva corretto i permessi il backup restava fermo fino alle verifiche giornaliere.
    var gate = backup.gate.stateOf(parts.share)
    if (gate.open || gate == BackupGateState.READ_ONLY_AREA) {
      backup.refreshArea()
      gate = backup.gate.stateOf(parts.share)
    }
    // Il cancello chiuso (D12, emergenza, congelamento, sola lettura) non e' "tutto al sicuro": non si tocca la memoria. La pausa dell'utente
    // (R4) e' un "Ferma": il giro dice `STOPPED`, e nemmeno una corsa del lavoro a tappe la scavalca.
    if (!gate.open) {
      val stop = if (gate == BackupGateState.PAUSED) RunStop.STOPPED else RunStop.GATE
      return BackupStageOutcome(StageOutcome.Finished(StageStats(0, 0L, 0L, Duration.ZERO, resumed = false)), BackupRunResult.nothing(stop, gate.problem))
    }
    // BK-6: un tocco dell'utente non si perde mai. Aspetta il suo turno (fino a quanto dura la tappa piu' lunga, non 90 secondi) e intanto dice
    // agli altri lavori di cedere il passo; se anche cosi' il turno e' occupato il lavoro dice "occupato" e si fa riprogrammare, non "niente da
    // fare". Gli altri lavori non cedono il passo a nessuno e, occupati, riprovano con l'attesa di WorkManager.
    val outcome = backup.exclusive(
      waitFor = waitWithin(if (userInitiated) BackupGraph.USER_EXCLUSIVE_WAIT else BackupGraph.EXCLUSIVE_WAIT, maxDuration),
      forUser = userInitiated,
    ) {
      // Niente da fare (nessun media nuovo in una sorgente, niente a meta' nel diario): il backup e' al passo. D-11: se non c'e' niente nemmeno
      // per l'altro tipo, lo si dice all'avanzamento, che puo' chiudere la campagna anche senza un giro del motore in questo processo.
      if (!backup.hasWork(kind, trigger)) {
        val other = if (kind == BackupKind.PHOTOS) BackupKind.VIDEOS else BackupKind.PHOTOS
        if (!backup.hasWork(other, BackupTrigger.SCHEDULED)) backup.noteNothingToDo()
        return@exclusive idle()
      }
      // BK-5: la coda di adesso sul catalogo e' il punto da cui l'avanzamento conta i media messi al sicuro da questo giro.
      backup.roundStarting()
      try {
        UploadStages.stage(
          staged(request, stageRules, maxDuration), parts.engine, kind, trigger, yieldTo = if (userInitiated) NEVER else backup::userIsWaiting,
        )
      } finally {
        // C4 (audit 1): a fine tappa il motore lascia i byte dei file tenuti in memoria (mai fino al lavoro dopo).
        backup.releaseEngineMemory()
      }
    } ?: return busy()
    afterRound(kind, outcome)
    // RE-4: l'esito della tappa nell'anello della Diagnostica (solo il lavoro e numeri; un giro a vuoto non scrive niente).
    graph.events.stage(diagJob(kind, trigger), outcome.stage)
    return outcome
  }

  private fun diagJob(kind: BackupKind, trigger: BackupTrigger): DiagJob = when {
    trigger == BackupTrigger.QUICK_NEW_PHOTOS -> DiagJob.QUICK_PHOTOS
    trigger == BackupTrigger.FIRST_BACKUP || trigger == BackupTrigger.USER_NOW -> DiagJob.BACKUP_USER
    kind == BackupKind.PHOTOS -> DiagJob.PHOTO_BACKUP
    else -> DiagJob.VIDEO_BACKUP
  }

  /** BK-6: il turno era occupato e non si e' liberato in tempo. Non e' "niente da fare": chi aspetta (un tocco dell'utente) si fa riprogrammare. */
  private fun busy(): BackupStageOutcome =
    BackupStageOutcome(StageOutcome.Finished(StageStats(0, 0L, 0L, Duration.ZERO, resumed = false)), null, busy = true)

  /** La tappa di quando non c'e' niente da caricare. */
  private fun idle(): BackupStageOutcome =
    BackupStageOutcome(StageOutcome.Finished(StageStats(0, 0L, 0L, Duration.ZERO, resumed = false)), BackupRunResult.nothing(RunStop.COMPLETE))

  /**
   * D24 (P14): i **file in arrivo** ("Salva sul NAS"): una tappa del motore con il trigger `INCOMING`. Non servono la cartella del dispositivo
   * ne' la scansione dell'area privata (la cartella l'ha scelta l'utente); il cancello lo guarda il motore a ogni elemento, quello della share
   * di **destinazione** (D12, R2, D13, congelamento, sola lettura, pausa). Null: il backup non parte.
   *
   * **IN-5 della verifica funzionale 5B: un salvataggio chiesto dall'utente e' un lavoro dell'utente**, qualunque sia la sua grandezza
   * (`UserInitiated`, e il turno esclusivo dell'utente). Prima una foto piccola partiva come `Background(PHOTO_BACKUP)` e con il preset Notte (il
   * predefinito) aspettava la notte, la carica e il Wi-Fi di casa, mentre un video da 1 GB partiva subito: il file "in coda" arrivava sul NAS la
   * notte dopo. Restano le regole di un lavoro dell'utente: niente rete, niente NAS, congelamento, caldo estremo e i dati mobili (che chiedono
   * conferma: il file aspetta il Wi-Fi, vedi [BackupWorkScheduling.afterWait]). [userInitiated] dice solo se e' il lavoro UIDT (attesa del turno piu'
   * lunga); [stop] e' il "Ferma" dei file ricevuti (IN-7): il giro finisce al passo dopo, i file restano in coda.
   */
  suspend fun incoming(userInitiated: Boolean = false, stop: () -> Boolean = { false }, maxDuration: Duration? = null): BackupStageOutcome? {
    if (!backup.start()) return null
    val parts = backup.parts ?: return null
    val request = WorkRequest.UserInitiated(BackgroundActivity.PHOTO_BACKUP, null, false, writesToNas = true)
    val outcome = backup.exclusive(
      waitFor = waitWithin(if (userInitiated) BackupGraph.USER_EXCLUSIVE_WAIT else BackupGraph.EXCLUSIVE_WAIT, maxDuration),
      forUser = true,
    ) {
      if (!backup.hasOpenIncoming()) return@exclusive idle()
      try {
        UploadStages.stage(staged(request, maxDuration = maxDuration), parts.engine, BackupKind.PHOTOS, BackupTrigger.INCOMING, yieldTo = stop)
      } finally {
        backup.releaseEngineMemory()
      }
    } ?: return busy()
    outcome.last?.let { last ->
      GalleryLog.d(TAG) { "arrivi: fatti=${last.done} collegati=${last.linked} persi=${last.gone} falliti=${last.failed} aperti=${last.waiting} stop=${last.stoppedBy.code}" }
      // IN-7: un NAS pieno, la quota o la password per un arrivo arrivano alla memoria e alla pagina come per ogni altro giro (prima il giro degli
      // arrivi non le diceva a nessuno). Un giro riuscito non toglie un problema che non e' suo: lo toglie un giro delle foto o "Riprova".
      val problem = last.problem
      if ((last.stoppedBy == RunStop.NAS || last.stoppedBy == RunStop.PHONE) && problem != null) {
        backup.memory.setProblem(problem)
        graph.events.backupProblem(problem.name)
      }
    }
    backup.kick()
    graph.events.stage(DiagJob.BACKUP_INCOMING, outcome.stage)
    return outcome
  }

  suspend fun photos(maxDuration: Duration? = null): BackupStageOutcome? = round(BackupKind.PHOTOS, BackupTrigger.SCHEDULED, maxDuration = maxDuration)

  suspend fun videos(maxDuration: Duration? = null): BackupStageOutcome? = round(BackupKind.VIDEOS, BackupTrigger.SCHEDULED, maxDuration = maxDuration)

  /** "Proteggi subito le foto nuove" (D34, Q7 (a)): solo foto della fotocamera, Wi-Fi di casa, anche fuori fascia. */
  suspend fun quick(maxDuration: Duration? = null): BackupStageOutcome? =
    round(BackupKind.PHOTOS, BackupTrigger.QUICK_NEW_PHOTOS, maxDuration = maxDuration)

  /** Bilancio di un giro: memoria (ultimo problema, ultimo giro finito, battito), indice, cancelli e stato che le schermate leggono. */
  private suspend fun afterRound(kind: BackupKind, outcome: BackupStageOutcome) {
    val last = outcome.last
    if (last != null) {
      val memory = backup.memory
      when (last.stoppedBy) {
        RunStop.COMPLETE -> {
          memory.setProblem(null)
          memory.setBusy(kind, null)
          backup.clock.nasNowMs()?.let { memory.markComplete(it) }
          beat(kind)
        }
        RunStop.BUDGET -> {
          memory.setProblem(null)
          if (last.done + last.linked > 0) {
            memory.setBusy(kind, null)
            beat(kind)
          }
        }
        // D-13: un file del backup e' ancora occupato sul NAS: non e' "finito" (nessun "ultimo giro completo") e la pagina lo dice; il lavoro si
        // riprova presto ([BackupFollowUp.Retry]). Un giro che ha comunque messo al sicuro qualcosa batte.
        RunStop.BUSY -> {
          memory.setProblem(null)
          memory.setBusy(kind, backup.clock.nasNowMs() ?: 1L)
          if (last.done + last.linked > 0) beat(kind)
        }
        RunStop.NAS, RunStop.PHONE -> {
          // Il motivo che le schermate mostrano: pieno, quota, password, sola lettura, permessi del telefono.
          memory.setProblem(last.problem)
          last.problem?.let { graph.events.backupProblem(it.name) }
          if (last.problem == BackupProblemCode.READ_ONLY_AREA) backup.parts?.share?.let { backup.noteReadOnly(it) }
        }
        RunStop.GATE, RunStop.STOPPED -> Unit
      }
      backup.lastRound.value = BackupGraph.RoundNumbers(
        last.done, last.linked, last.gone, last.failed, last.waiting, last.bytesUploaded, last.bytesReread, last.stoppedBy.code,
      )
      GalleryLog.d(TAG) {
        "giro ${kind.code}: fatti=${last.done} collegati=${last.linked} persi=${last.gone} falliti=${last.failed} aperti=${last.waiting} stop=${last.stoppedBy.code}"
      }
    }
    // I record e le miniature dei media caricati vanno all'indice (D10): sulle share vere restano solo locali (D31), mai un errore del giro.
    runCatching { backup.flushIndex() }
    backup.kick()
  }

  private suspend fun beat(kind: BackupKind) {
    val now = graph.platform.deviceNow()
    if (kind == BackupKind.PHOTOS) backup.memory.photoBeat.beat(now) else backup.memory.videoBeat.beat(now)
  }

  // --- Verifiche e guardiano ----------------------------------------------------------------------------------------------------

  /**
   * Il guardiano, poi le verifiche (non verificate, `FULL_HASH`, rotazione) leggere e pesanti. Le verifiche non vengono mai fermate dal
   * congelamento (leggono soltanto); il guardiano scrive nell'area privata, quindi si ferma con il cancello e con il congelamento (D10).
   */
  suspend fun safety(maxDuration: Duration? = null): SafetyStageOutcome? {
    if (!backup.start()) return null
    val parts = backup.parts ?: return null
    backup.refreshArea()
    // C1: il guardiano e le due verifiche dividono il tempo del lavoro (una tappa ciascuno, al piu' un terzo del tempo che resta).
    val each = maxDuration?.let { it / 3 }
    return backup.exclusive(waitFor = waitWithin(BackupGraph.EXCLUSIVE_WAIT, maxDuration)) {
      val stages = ArrayList<StageOutcome>()
      var created = 0
      var verified = 0
      var mismatched = 0
      var problem: BackupProblemCode? = null

      // 1. Il guardiano (D9): copie private dei media la cui sola copia e' nell'area comune. Solo dal catalogo, mai da dati del NAS.
      //    Scrive: con la pausa dell'utente (R4), il congelamento o il cancello chiuso non parte nemmeno. Se fallisce con un errore che
      //    nessuno prevedeva (R1) lo dice (problema visibile) e le verifiche girano lo stesso.
      guardThenVerify(
        guard = {
          if (backup.gate.stateOf(parts.share).open && backup.guardianHasWork()) {
            val run = staged(WorkRequest.Background(BackgroundActivity.PHOTO_BACKUP, writesToNas = true), maxDuration = each)
            stages += run.run({ scope, _ ->
              // Fase 7 (D28): con richieste dopo una condivisione il giro e' lo stesso, e a giro finito le richieste si tolgono.
              val report = backup.safeCopyRequests.runRequested(SLICE) ?: parts.guardian.ensure(GuardScope.All, SLICE)
              created += report.created
              problem = problem ?: report.problem
              // La copia lato server non passa dal telefono: nessun traffico da registrare (se ripiega, i byte sono nel conto del giro).
              scope.record(0)
              // BK-6: se un tocco dell'utente aspetta, il guardiano finisce il lotto e cede il turno (riprende alla tappa dopo).
              BatchResult(hasMore = report.stoppedBy == RunStop.BUDGET && !backup.userIsWaiting)
            })
          }
        },
        onGuardError = { error ->
          GalleryLog.e(TAG, error) { "guardiano non riuscito" }
          problem = problem ?: BackupProblemCode.UNEXPECTED
          backup.noteUnexpectedError()
        },
        // 2. Le verifiche: le copie leggere con la regola delle foto, quelle pesanti con quella dei video.
        verify = {
          for ((verifier, activity) in listOf(parts.lightVerifier to BackgroundActivity.PHOTO_BACKUP, parts.heavyVerifier to BackgroundActivity.VIDEO_BACKUP)) {
            val totals = VerifyTotals()
            stages += verifyStage(verifier, activity, totals, each)
            verified += totals.verified
            mismatched += totals.mismatched
            problem = problem ?: totals.problem
          }
        },
      )
      backup.kick()
      stages.forEach { graph.events.stage(DiagJob.BACKUP_SAFETY, it) }
      problem?.let { graph.events.backupProblem(it.name) }
      SafetyStageOutcome(stages, verified, mismatched, created, problem)
    }
  }

  private class VerifyTotals {
    var verified = 0
    var mismatched = 0
    var problem: BackupProblemCode? = null

    fun add(report: VerifyReport) {
      verified += report.verified
      mismatched += report.mismatched
      problem = problem ?: report.problem
    }
  }

  private suspend fun verifyStage(
    verifier: SafetyVerifier,
    activity: BackgroundActivity,
    totals: VerifyTotals,
    maxDuration: Duration? = null,
  ): StageOutcome {
    val order = listOf(VerifyScope.Unverified, VerifyScope.FullHash, VerifyScope.Rotation)
    var index = 0
    // Una rilettura non scrive sul NAS: nessuna richiesta `writesToNas`, il congelamento non la ferma (leggere durante un incidente serve).
    val run = staged(WorkRequest.Background(activity), maxDuration = maxDuration)
    return run.run({ scope, _ ->
      while (index < order.size) {
        val report = verifier.verify(order[index], SLICE)
        totals.add(report)
        scope.record(report.bytesRead)
        when (report.stoppedBy) {
          // BK-6: con un tocco dell'utente in attesa il lotto e' l'ultimo; il lavoro dopo riprende da dove era.
          RunStop.BUDGET -> return@run BatchResult(hasMore = !backup.userIsWaiting)
          RunStop.COMPLETE -> index++
          // Cancello chiuso, NAS o telefono non disponibili: le altre verifiche non andrebbero meglio.
          else -> index = order.size
        }
        if (index < order.size && (backup.userIsWaiting || !scope.proceed())) return@run BatchResult(hasMore = !backup.userIsWaiting)
      }
      BatchResult(hasMore = false)
    })
  }

  companion object {
    private const val TAG = "BackupStages"

    /**
     * R1: il guardiano e poi le verifiche. Un guardiano che fallisce con un'eccezione inattesa (non l'annullamento, non un `Error`) non
     * toglie le verifiche, che leggono soltanto e servono proprio quando qualcosa non va: [onGuardError] dice l'errore (e lo rende
     * visibile) e [verify] gira comunque. Pura, provata su JVM.
     */
    internal suspend fun guardThenVerify(
      guard: suspend () -> Unit,
      onGuardError: suspend (Exception) -> Unit,
      verify: suspend () -> Unit,
    ) {
      try {
        guard()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        onGuardError(e)
      }
      verify()
    }

    /** Un lotto: abbastanza lungo per lavorare, abbastanza breve per fermarsi presto se le regole cambiano (come i lavori del NAS). */
    val SLICE: Duration = 60.seconds

    /** C1: la tappa piu' corta che valga la pena di cominciare. */
    val MIN_STAGE: Duration = 20.seconds

    /** C1: quanto dura una tappa con un tempo a disposizione: mai oltre gli otto minuti di sempre, mai sotto [MIN_STAGE]. Pura. */
    fun stageDurationFor(maxDuration: Duration?): Duration =
      maxDuration?.coerceIn(MIN_STAGE, StageConfig.DEFAULT_STAGE_DURATION) ?: StageConfig.DEFAULT_STAGE_DURATION

    /** C1: l'attesa del turno non supera il tempo del lavoro (un lavoro di WorkManager non aspetta 15 minuti un turno). Pura. */
    fun waitWithin(wait: Duration, maxDuration: Duration?): Duration =
      if (maxDuration == null) wait else minOf(wait, maxDuration.coerceAtLeast(Duration.ZERO))

    /** Nessuno cede il passo: i lavori dell'utente non lo fanno fra loro. */
    private val NEVER: () -> Boolean = { false }
  }
}
