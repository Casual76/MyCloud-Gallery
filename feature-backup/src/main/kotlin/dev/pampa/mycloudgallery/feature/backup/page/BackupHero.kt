package dev.pampa.mycloudgallery.feature.backup.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassSize
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.action.FluidActionState
import dev.antigravity.fluidengine.ui.fluid.action.FluidDropletActionButton
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.antigravity.fluidengine.ui.fluid.icons.Checklist
import dev.antigravity.fluidengine.ui.fluid.icons.CloudUpload
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.Lock
import dev.antigravity.fluidengine.ui.fluid.icons.LockOpen
import dev.antigravity.fluidengine.ui.fluid.icons.Pause
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.pampa.mycloudgallery.core.backup.contract.BackupAction
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupSummary
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.SourceStatus
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryLiveAnnouncement
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconStatus
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTile
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryStatusMark
import dev.pampa.mycloudgallery.core.designsystem.icons.FolderShared
import dev.pampa.mycloudgallery.core.designsystem.state.LocalWritesHeldByRelease
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.feature.backup.first.LargeFirstBackup
import dev.pampa.mycloudgallery.feature.backup.first.heroResumeRes
import dev.pampa.mycloudgallery.feature.backup.first.searchText
import dev.pampa.mycloudgallery.feature.backup.first.waitTitleRes
import dev.pampa.mycloudgallery.feature.backup.first.waitTitleText
import dev.pampa.mycloudgallery.feature.backup.BackupDimens
import dev.pampa.mycloudgallery.feature.backup.R
import dev.pampa.mycloudgallery.feature.backup.contract.BackupScreen
import dev.pampa.mycloudgallery.feature.backup.ui.BackupActionTexts
import dev.pampa.mycloudgallery.feature.backup.ui.BackupProblemTexts
import dev.pampa.mycloudgallery.feature.backup.ui.BackupText
import dev.pampa.mycloudgallery.feature.backup.ui.atText
import dev.pampa.mycloudgallery.feature.backup.ui.etaText
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoButton
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoDetail
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoGlyph
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryProgressRing
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryProgressRingDefaults
import dev.pampa.mycloudgallery.core.designsystem.media.galleryRingColor

// LA TESTATA DELLA PAGINA BACKUP (I3, fase I, 11/11). Prima: una scheda con un titolo, una frase lunga e i tasti, e sotto sei righe che ripetevano la
// stessa frase. L'utente: «se non sapessi leggere, potrei usare l'app?». Ora lo stato si vede **in un colpo d'occhio**:
//
//  - un **anello** con quanto e' al sicuro sul totale delle sorgenti attive (il percento grande, i numeri piccoli sotto);
//  - un **segno di stato** sull'anello (spunta, frecce che girano, pausa, trattino, punto esclamativo), con il suo colore e la sua forma;
//  - **un'etichetta** corta («Al sicuro», «In corso», «In pausa») e **al piu' una riga** corta; il perche' lungo sta dietro la «i»;
//  - l'azione principale come **un tasto con l'icona**.
//
// Lo stato «in prova» (recinzione D12) si dice qui, **una volta**: «In pausa · Il backup vero non e' ancora acceso». La recinzione non si tocca: si
// cambia solo come si mostra. Il movimento: l'anello avanza con una molla di `FluidMotion` (scatta con «Rimuovi animazioni»), letta nel disegno.
//
// Giro 1 della fase I (CS-5): l'anello e' quello della galleria (`GalleryProgressRing`, traccia dello stesso colore dell'arco) e la «i» quella di
// core-designsystem (`GalleryInfoButton`, `GalleryInfoGlyph`, `GalleryInfoDetail`): prima ne erano copie fatte qui.

/** Un tasto della testata: l'etichetta, il glifo e il tocco. Il primo e' pieno (la cosa da fare), gli altri tonali. */
@Immutable
internal class HeroAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Un passo che manca prima di cominciare: il glifo, la famiglia e l'etichetta corta. */
@Immutable
internal class HeroStep(val icon: ImageVector, val family: GalleryIconFamily, val label: String)

/**
 * Cio' che la testata dice: il [mark] di stato, l'[label] corta, al piu' una [line], il perche' lungo dietro la «i» ([detail]), l'arco che gira senza
 * misura ([busy]), i passi che mancano ([steps]) e i tasti ([actions]). [calmAction] = il primo tasto e' tonale (lo stato di tutti i giorni non chiede
 * niente: «Fai ora» e' una possibilita', non la cosa da fare). L'attesa (la carica, il Wi-Fi) ha il segno [GalleryIconStatus.Waiting], la
 * clessidra del componente comune (giro 2; nel giro 1 era un disco fatto qui): la pausa ha le due barre.
 */
@Immutable
internal class HeroModel(
  /** Null = nessun segno (giro 2, BF2-2: appena aperta l'app, finche' il riepilogo non c'e'). */
  val mark: GalleryIconStatus?,
  val label: String,
  val line: String? = null,
  val detail: String? = null,
  val busy: Boolean = false,
  val steps: List<HeroStep> = emptyList(),
  val actions: List<HeroAction> = emptyList(),
  val calmAction: Boolean = false,
)

/** Quanto e' al sicuro: [safe] su [total] media delle sorgenti attive. */
@Immutable
internal class SafeShare(val safe: Int, val total: Int) {

  /** La parte dell'anello piena. */
  val fraction: Float get() = if (total <= 0) 0f else (safe.toFloat() / total).coerceIn(0f, 1f)

  /** Il percento che si scrive: 100 solo quando e' tutto al sicuro (mai «100%» con una foto che manca). */
  val percent: Int get() = when {
    total <= 0 -> 0
    safe >= total -> FullPercent
    else -> (safe.toLong() * FullPercent / total).toInt().coerceAtMost(FullPercent - 1)
  }

  companion object {
    private const val FullPercent = 100

    /** Le sorgenti attive; senza sorgenti, «Tutto al sicuro» vale il suo conteggio. */
    fun of(status: BackupStatus, sources: List<SourceStatus>): SafeShare {
      val active = sources.filter { it.active }
      val total = active.sumOf { it.media }
      if (total == 0 && status is BackupStatus.UpToDate) return SafeShare(status.safeCount, status.safeCount + status.onlyCommonCopy)
      return SafeShare(active.sumOf { it.safe.coerceAtMost(it.media) }, total)
    }
  }
}

/**
 * Il modello della testata per [status], con le aree del NAS congelate adesso ([frozenAreas]). 08/12/2026 (feedback di Alessio): con un'area congelata
 * il primo tasto, in primo piano, e' sempre **«Sblocca e riavvia backup»** (lo sblocco semplice si apre subito, mai la Diagnostica da cercare), anche
 * quando il congelamento, per file spariti, non ferma il backup.
 */
@Composable
internal fun heroModel(status: BackupStatus, actions: BackupPageActions, share: SafeShare? = null, frozenAreas: Int = 0): HeroModel {
  val base = statusHero(status, actions, share)
  if (frozenAreas <= 0) return base
  val unfreeze = unfreezeAction(actions)
  if (base.actions.any { it.label == unfreeze.label }) return base
  return HeroModel(
    mark = base.mark,
    label = base.label,
    line = base.line,
    detail = base.detail,
    busy = base.busy,
    steps = base.steps,
    actions = listOf(unfreeze) + base.actions,
    calmAction = false,
  )
}

/** 08/12/2026: «Sblocca e riavvia backup». */
@Composable
private fun unfreezeAction(actions: BackupPageActions): HeroAction =
  HeroAction(stringResource(R.string.backup_hero_unfreeze), FluidIcons.LockOpen, actions.unfreeze)

/** 08/12/2026: «Avvia backup ora», sempre in primo piano quando il backup aspetta o e' fermo (un tocco, mai cercarlo altrove). */
@Composable
private fun startNowAction(actions: BackupPageActions): HeroAction =
  HeroAction(stringResource(R.string.backup_hero_start_now), FluidIcons.CloudUpload, actions.backupNow)

/** Il modello della testata per [status]: un ramo per ogni caso del contratto (un caso nuovo non compila finche' non ha il suo). */
@Composable
private fun statusHero(status: BackupStatus, actions: BackupPageActions, share: SafeShare?): HeroModel = when (status) {
  is BackupStatus.NotConfigured -> {
    val missing = BackupSetupStep.entries.filter { it in status.missing }
    HeroModel(
      mark = GalleryIconStatus.Attention,
      label = stringResource(R.string.backup_hero_setup),
      // BK-9: l'area privata non si sistema da una pagina dell'app: lo si dice dietro la «i», con chi puo' farlo.
      detail = if (BackupSetupStep.PRIVATE_AREA in missing) stringResource(R.string.backup_action_ask_admin) else null,
      steps = missing.map { step -> heroStep(step) },
      actions = buildList {
        if (BackupSetupStep.MEDIA_PERMISSION in missing) {
          add(HeroAction(stringResource(R.string.backup_action_grant_media), FluidIcons.PhotoLibrary) { actions.perform(BackupAction.GRANT_MEDIA) })
        }
        if (BackupSetupStep.SOURCES in missing || BackupSetupStep.DEVICE_FOLDER in missing) {
          add(HeroAction(stringResource(R.string.backup_status_open_settings), FluidIcons.Tune) { actions.open(BackupScreen.SETTINGS) })
        }
      },
    )
  }
  BackupStatus.TestOnly -> HeroModel(
    mark = GalleryIconStatus.Paused,
    label = stringResource(R.string.backup_hero_paused),
    line = stringResource(R.string.backup_hero_test_only_line),
    detail = stringResource(R.string.backup_problem_test_only_detail),
  )
  is BackupStatus.FirstBackupReady -> {
    val summary = status.summary
    // Fase I (12/11): «Preparo» solo finche' la ricerca sul NAS non e' finita (lo stesso cancello del piano); il confronto delle copie simili non
    // ferma niente e la testata non lo dice. Giro 2 (BF2-2): appena aperta l'app, finche' il riepilogo non c'e', lo stesso silenzio del piede e delle
    // Impostazioni: il nome, nessun segno, nessuna riga, nessun tasto (niente da vedere ancora).
    when {
      !summary.counted -> HeroModel(mark = null, label = stringResource(R.string.backup_first_title))
      !summary.canStart -> searchHero(summary, actions)
      else -> readyHero(summary, share, actions)
    }
  }
  is BackupStatus.UpToDate -> HeroModel(
    mark = if (status.onlyCommonCopy > 0) GalleryIconStatus.Attention else GalleryIconStatus.Done,
    label = stringResource(if (status.onlyCommonCopy > 0) R.string.backup_hero_completed else R.string.backup_hero_safe),
    line = if (status.onlyCommonCopy > 0) stringResource(R.string.backup_source_common_count, BackupText.count(status.onlyCommonCopy))
      else status.atNasMillis?.let { stringResource(R.string.backup_status_last_run, atText(it)) },
    detail = if (status.onlyCommonCopy > 0) stringResource(R.string.backup_common_detail) else null,
    actions = listOf(HeroAction(stringResource(R.string.backup_do_now), FluidIcons.CloudUpload, actions.backupNow)),
    calmAction = true,
  )
  // 08/12/2026 (feedback di Alessio): con qualcosa in coda «Avvia backup ora» e' in primo piano, a un tocco.
  is BackupStatus.Waiting -> HeroModel(
    mark = GalleryIconStatus.Waiting,
    label = stringResource(R.string.backup_hero_waiting),
    line = stringResource(R.string.backup_hero_waiting_line, BackupText.count(status.items), waitText(status.reason)),
    actions = listOf(startNowAction(actions)),
  )
  // Fase I (BF-1): dopo «Inizia ora» o «Fai ora», finche' Android non avvia il lavoro: «Sto partendo», non «In attesa · al prossimo giro».
  is BackupStatus.Running -> if (status.starting) {
    HeroModel(
      mark = GalleryIconStatus.Running,
      label = stringResource(R.string.backup_hero_starting),
      actions = listOf(HeroAction(stringResource(R.string.backup_stop), FluidIcons.Filled.Pause, actions.stop)),
      calmAction = true,
    )
  } else {
    val kind = stringResource(if (status.kind == BackupKind.VIDEOS) R.string.backup_kind_videos else R.string.backup_kind_photos)
    // Giro 1 (CU-11): quanto e' fatto lo dice l'anello (sulle sorgenti); la riga dice solo che cosa carica e quanto manca di tempo. Prima c'era una
    // seconda frazione con un altro totale («Foto: 2.052 di 6.968» sotto «2.052 / 5.314»).
    val first = status.trigger == BackupTrigger.FIRST_BACKUP
    // Giro 2 (BF2-5): il primo backup grande, finche' la durata misurata non c'e' (i primi 15 minuti), dice la stessa frase del foglio.
    val long = first && status.etaMillis == null && LargeFirstBackup.isLarge(status.total, status.bytesTotal)
    HeroModel(
      mark = GalleryIconStatus.Running,
      label = stringResource(if (first) R.string.backup_hero_running_first else R.string.backup_hero_running),
      line = if (long) stringResource(R.string.backup_first_long) else listOfNotNull(kind, status.etaMillis?.let { etaText(it) }).joinToString(LineSeparator),
      actions = listOf(HeroAction(stringResource(R.string.backup_stop), FluidIcons.Filled.Pause, actions.stop)),
      calmAction = true,
    )
  }
  is BackupStatus.Stopped -> when (status.by) {
    // R4: "Ferma" dell'utente e' una pausa che dura finche' non tocca «Riprendi».
    StopBy.USER -> HeroModel(
      mark = GalleryIconStatus.Paused,
      label = stringResource(R.string.backup_hero_paused),
      detail = stringResource(R.string.backup_status_stopped_user),
      actions = listOf(HeroAction(stringResource(R.string.backup_hero_resume_backup), FluidIcons.Filled.PlayArrow, actions.backupNow)),
    )
    // 08/12/2026: fermo (Android ha fermato il lavoro): riprende da solo, ma «Avvia backup ora» e' in primo piano.
    StopBy.SYSTEM -> HeroModel(
      mark = GalleryIconStatus.Paused,
      label = stringResource(R.string.backup_hero_stopped),
      line = stringResource(R.string.backup_hero_resumes_alone),
      actions = listOf(startNowAction(actions)),
    )
    // Un reset riparte dalla configurazione, non da «Riprendi».
    StopBy.RESET -> HeroModel(
      mark = GalleryIconStatus.Stopped,
      label = stringResource(R.string.backup_hero_stopped),
      line = stringResource(R.string.backup_hero_reset_line),
    )
  }
  is BackupStatus.Problem -> problemHero(status, actions)
}

/**
 * Fase I (BF-4, BF-5): la testata mentre si cerca sul NAS. L'arco gira **solo se la scansione gira davvero**; ferma per una regola, quale (con la clessidra, e
 * come riprende solo dove e' vero); ferma per un motivo che il backup non nomina, la pausa e un tasto «Vedi perche'» che apre la Diagnostica (giro 2); non
 * ancora partita, «inizia fra poco», ferma.
 */
@Composable
private fun searchHero(summary: BackupSummary, actions: BackupPageActions): HeroModel {
  val existing = summary.existing
  val held = existing.heldBy
  val see = listOf(HeroAction(stringResource(R.string.backup_status_first_see), FluidIcons.Checklist, actions.openSheet))
  val label = stringResource(R.string.backup_status_first_comparing_title)
  return when {
    held == WaitReason.NEXT_RUN -> HeroModel(
      mark = GalleryIconStatus.Paused,
      label = label,
      line = stringResource(R.string.backup_first_search_paused),
      actions = see + HeroAction(stringResource(R.string.backup_hero_see_why), FluidIcons.Info) { actions.perform(BackupAction.DIAGNOSTICS) },
      calmAction = true,
    )
    held != null -> HeroModel(
      mark = GalleryIconStatus.Waiting,
      label = label,
      line = heroResumeRes(held)?.let { stringResource(it, waitTitleText(held)) } ?: waitTitleText(held),
      actions = see,
      calmAction = true,
    )
    existing.scanSeen != null ->
      HeroModel(mark = GalleryIconStatus.Running, label = label, line = searchText(existing), busy = true, actions = see, calmAction = true)
    else -> HeroModel(mark = GalleryIconStatus.Waiting, label = label, line = stringResource(R.string.backup_hero_search_soon), actions = see, calmAction = true)
  }
}

/**
 * Fase I: il primo backup pronto. Il segno «tocca a te» (BF-5: non il «!» d'allarme); la riga dice **quanto viaggia**, come il titolo del foglio (BF-c: prima
 * «7.105 foto e video · 40 GB» contava anche i 5.559 gia' sul NAS, che si rileggono soltanto); dietro la «i» i conti delle cartelle scelte, se l'anello ne
 * conta di piu' (i media che non entrano in questo backup hanno un nome).
 */
@Composable
private fun readyHero(summary: BackupSummary, share: SafeShare?, actions: BackupPageActions): HeroModel {
  val upload = summary.toUpload
  val linked = summary.linked.items
  val rest = (share?.total ?: 0) - linked - upload.items
  return HeroModel(
    mark = GalleryIconStatus.YourTurn,
    label = stringResource(R.string.backup_hero_ready),
    // Fase I (punto 4): mai «0 foto e video · 0 B»: senza numeri la riga non c'e'.
    line = when {
      upload.items > 0 -> stringResource(R.string.backup_hero_to_upload, BackupText.count(upload.items), BackupText.size(upload.bytes))
      linked > 0 -> pluralStringResource(R.plurals.backup_hero_linked_only, linked, BackupText.count(linked))
      else -> null
    },
    detail = if (share != null && rest > 0) {
      stringResource(
        R.string.backup_hero_first_breakdown,
        BackupText.count(share.total),
        BackupText.count(linked),
        BackupText.count(upload.items),
        BackupText.count(rest),
      )
    } else {
      null
    },
    actions = listOf(HeroAction(stringResource(R.string.backup_status_first_see), FluidIcons.Checklist, actions.openSheet)),
  )
}

/** Un problema in testa: il segno del suo tono, il messaggio come etichetta, il perche' dietro la «i», le azioni come tasti con l'icona. */
@Composable
private fun problemHero(status: BackupStatus.Problem, actions: BackupPageActions): HeroModel {
  // CA-1 (Fase 10): le scritture ferme dal manifest firmato hanno la loro frase (la causa e cosa fare).
  val text = BackupProblemTexts.of(status.code, LocalWritesHeldByRelease.current)
  val countPlural = text.titleCount
  val label = if (countPlural != null && status.count > 0) {
    pluralStringResource(countPlural, status.count, GalleryNumbers.format(status.count))
  } else {
    stringResource(text.title)
  }
  val resolved = status.code.actions.map { it to BackupActionTexts.of(it) }
  // Un'azione che e' solo una frase («Chiedi all'admin del NAS») sta con il perche'.
  val hint = resolved.firstOrNull { !it.second.isButton }?.let { stringResource(it.second.label) }
  val detail = listOfNotNull(text.detail?.let { stringResource(it) }, hint).joinToString(ParagraphSeparator).ifEmpty { null }
  val own = resolved.filter { it.second.isButton }.map { (action, texts) ->
    HeroAction(stringResource(texts.label), texts.icon) { actions.perform(action) }
  }
  // 08/12/2026 (feedback di Alessio): un'area congelata si sblocca da qui, in un tocco: «Sblocca e riavvia backup» e' il primo tasto, in primo piano (la
  // Diagnostica resta dopo, per chi vuole i dettagli; non serve piu' cercarci la riga giusta).
  if (status.code == BackupProblemCode.FROZEN) {
    return HeroModel(mark = text.mark, label = label, detail = detail, actions = listOf(unfreezeAction(actions)) + own)
  }
  // 08/12/2026: fermo per un problema che un giro nuovo puo' superare: anche «Avvia backup ora», a un tocco.
  val restart = if (status.code in RestartableProblems) listOf(startNowAction(actions)) else emptyList()
  return HeroModel(mark = text.mark, label = label, detail = detail, actions = own + restart)
}

/**
 * 08/12/2026: i problemi che fermano un giro e che un giro nuovo, chiesto dall'utente, puo' superare (il NAS che non rispondeva, il backup fermo da
 * giorni, un errore inatteso, le versioni che aspettavano il PC). Gli altri chiedono prima qualcosa all'utente (password, spazio, permessi, l'admin).
 */
internal val RestartableProblems: Set<BackupProblemCode> = setOf(
  BackupProblemCode.NAS_UNREACHABLE,
  BackupProblemCode.STALE,
  BackupProblemCode.UNEXPECTED,
  BackupProblemCode.SOURCE_CHANGED,
)

@Composable
private fun heroStep(step: BackupSetupStep): HeroStep = when (step) {
  BackupSetupStep.NAS -> HeroStep(FluidIcons.Dns, GalleryIconFamily.Backup, stringResource(R.string.backup_step_nas))
  BackupSetupStep.PRIVATE_AREA -> HeroStep(FluidIcons.Lock, GalleryIconFamily.Security, stringResource(R.string.backup_step_private_area))
  BackupSetupStep.SOURCES -> HeroStep(FluidIcons.PhotoLibrary, GalleryIconFamily.Photos, stringResource(R.string.backup_step_sources))
  BackupSetupStep.DEVICE_FOLDER -> HeroStep(FluidIcons.FolderShared, GalleryIconFamily.Backup, stringResource(R.string.backup_step_device_folder))
  BackupSetupStep.MEDIA_PERMISSION -> HeroStep(FluidIcons.PhotoLibrary, GalleryIconFamily.Photos, stringResource(R.string.backup_step_media_permission))
}

/** Il motivo per cui il backup aspetta, a parole: con la batteria, col livello scelto («Batteria sotto il 60%»), mai «scarica» con la batteria al 55%. */
@Composable
internal fun waitText(reason: WaitReason): String =
  if (reason == WaitReason.BATTERY) dev.pampa.mycloudgallery.core.designsystem.state.batteryWaitText() else stringResource(waitRes(reason))

internal fun waitRes(reason: WaitReason): Int = when (reason) {
  WaitReason.CHARGING -> R.string.backup_wait_charging
  WaitReason.WIFI -> R.string.backup_wait_wifi
  WaitReason.HOME_WIFI -> R.string.backup_wait_home_wifi
  WaitReason.NIGHT_WINDOW -> R.string.backup_wait_night_window
  WaitReason.BATTERY -> R.string.backup_wait_battery
  WaitReason.POWER_SAVER -> R.string.backup_wait_power_saver
  WaitReason.THERMAL -> R.string.backup_wait_thermal
  WaitReason.DATA_CAP -> R.string.backup_wait_data_cap
  WaitReason.NAS -> R.string.backup_wait_nas
  WaitReason.COMPARING -> R.string.backup_wait_comparing
  WaitReason.NEXT_RUN -> R.string.backup_wait_next_run
  WaitReason.NAS_BUSY -> R.string.backup_wait_nas_busy
  WaitReason.NOT_ON_PHONE -> R.string.backup_wait_not_on_phone
}

/**
 * La testata: l'anello con il segno, l'etichetta, la riga con la «i» (il perche' si apre sotto, nello stesso posto), i passi che mancano e i tasti. Sta
 * nel contenuto su una superficie piena (come un gruppo di righe), non e' vetro.
 */
@Composable
internal fun BackupHero(model: HeroModel, share: SafeShare, modifier: Modifier = Modifier, still: Boolean = false) {
  val container = MaterialTheme.colorScheme.surfaceContainerLow
  // Fase 10 P8 (D23 (6)): uno stato che cambia da solo si annuncia una volta (regione viva educata); quello di tutti i giorni non e' una notizia, e
  // nemmeno il nome senza stato dell'avvio a freddo (giro 2).
  if (model.mark != null && model.mark != GalleryIconStatus.Done) GalleryLiveAnnouncement(model.label)
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(ContinuousCornerShape(FluidRadius.Group))
      .background(container)
      .padding(BackupDimens.HeroPadding),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(BackupDimens.CardGap),
  ) {
    SafeRing(share = share, mark = model.mark, busy = model.busy, ringBackground = container, still = still)
    HeroTexts(label = model.label, line = model.line, detail = model.detail)
    if (model.steps.isNotEmpty()) HeroSteps(model.steps, container)
    if (model.actions.isNotEmpty()) {
      Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(BackupDimens.LineGap)) {
        model.actions.forEachIndexed { index, action ->
          if (index == 0 && !model.calmAction) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              FluidDropletActionButton(
                label = action.label,
                state = if (model.busy) FluidActionState.Working() else FluidActionState.Idle,
                onClick = action.onClick,
                icon = action.icon,
                style = FluidGlassButtonStyle.Prominent,
                size = FluidGlassSize.Large,
              )
            }
          } else {
            FluidButton(
              text = action.label,
              onClick = action.onClick,
              style = FluidButtonStyle.Tinted,
              size = FluidButtonSize.Large,
              fillWidth = true,
              leading = { Icon(imageVector = action.icon, contentDescription = null) },
            )
          }
        }
      }
    }
  }
}

/**
 * L'anello: quello della galleria ([GalleryProgressRing], del colore della famiglia del backup) con quanto e' al sicuro; al centro il percento grande e
 * i numeri piccoli (o il glifo del backup quando non c'e' ancora niente da contare, o mentre l'arco gira senza misura), e il segno di stato appoggiato
 * sull'arco in basso a destra. L'arco avanza con la molla dell'anello; il valore si legge nel disegno, non in composizione.
 */
@Composable
private fun SafeRing(share: SafeShare, mark: GalleryIconStatus?, busy: Boolean, ringBackground: androidx.compose.ui.graphics.Color, still: Boolean) {
  val ring = GalleryProgressRingDefaults.Hero
  val description = if (share.total > 0 && !busy) {
    stringResource(R.string.backup_hero_ring_description, share.percent, BackupText.count(share.safe), BackupText.count(share.total))
  } else {
    null
  }
  Box(modifier = Modifier.size(ring), contentAlignment = Alignment.Center) {
    // Fase I (12/11, punto 3): con un foglio aperto sopra la pagina l'arco senza misura **non gira**. Il velo e il vetro del foglio sfocano la
    // pagina: un arco che gira dietro li faceva ridisegnare a ogni fotogramma (RenderThread al 50-60% a foglio fermo, il telefono che si scalda
    // e mette in pausa proprio la ricerca che il foglio aspetta). Fermo come con «riduci animazioni»: l'arco resta disegnato, non si muove.
    CompositionLocalProvider(LocalFluidMotionPolicy provides if (still) StillMotion else LocalFluidMotionPolicy.current) {
      GalleryProgressRing(
        // Mentre confronta, l'arco gira senza misura (prima: un cerchio che girava al centro di un anello fermo).
        progress = if (busy) null else share.fraction,
        modifier = Modifier
          .matchParentSize()
          .semantics { if (description != null) contentDescription = description },
        color = galleryRingColor(GalleryIconFamily.Backup),
        strokeWidth = GalleryProgressRingDefaults.stroke(ring),
        animate = true,
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clearAndSetSemantics {}) {
          RingCenter(share = share, busy = busy)
        }
      }
    }
    val place = Modifier.align(Alignment.BottomEnd).offset(x = -BackupDimens.HeroMarkInset, y = -BackupDimens.HeroMarkInset)
    if (mark != null) {
      GalleryStatusMark(
        status = mark,
        size = BackupDimens.HeroMark,
        ring = ringBackground,
        // L'etichetta sotto l'anello dice gia' lo stato a voce: il segno non lo ripete.
        contentDescription = null,
        modifier = place,
      )
    }
  }
}

/** Il movimento fermo della testata dietro un foglio (punto 3): come «riduci animazioni», solo per l'anello. */
private val StillMotion = FluidMotionPolicy(durationScale = 0f)

/** Il centro dell'anello: il percento e i numeri, o il glifo del backup (niente da contare, o l'arco che gira senza misura). */
@Composable
private fun RingCenter(share: SafeShare, busy: Boolean) {
  when {
    !busy && share.total > 0 -> {
      Text(
        text = stringResource(R.string.backup_hero_percent, share.percent),
        style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = stringResource(R.string.backup_hero_ring_count, BackupText.count(share.safe), BackupText.count(share.total)),
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
    else -> Icon(
      imageVector = FluidIcons.CloudUpload,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(BackupDimens.HeroCenterGlyph),
    )
  }
}

/**
 * L'etichetta, la riga corta sotto e la «i» della galleria quando c'e' un perche': un tocco apre il perche' sotto, nello stesso posto (e lo richiude).
 * Con la riga, si tocca la riga (con il segno «i» accanto); senza riga, il tasto «i» sta accanto all'etichetta. TalkBack sente il perche' nella
 * descrizione di chi lo apre, senza tocco (la frase aperta non si rilegge).
 */
@Composable
private fun HeroTexts(label: String, line: String?, detail: String?) {
  var open by rememberSaveable(detail) { mutableStateOf(false) }
  val showLabel = stringResource(R.string.backup_hero_detail_show)
  val openState = stringResource(R.string.backup_hero_detail_open)
  val closedState = stringResource(R.string.backup_hero_detail_closed)
  val toggle: Modifier = Modifier
    .fluidPressable(onClick = { open = !open }, role = Role.Button)
    .semantics(mergeDescendants = true) {
      role = Role.Button
      if (line != null && detail != null) contentDescription = "$line. $detail"
      stateDescription = if (open) openState else closedState
    }
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(BackupDimens.LineGap)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
      Text(
        text = label,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
      )
      if (line == null && detail != null) {
        GalleryInfoButton(
          label = "$showLabel. $detail",
          open = open,
          onToggle = { open = !open },
          openState = openState,
          closedState = closedState,

        )
      }
    }
    if (line != null) {
      Row(
        modifier = Modifier
          .defaultMinSize(minWidth = GalleryDimens.MinTouchTarget, minHeight = GalleryDimens.MinTouchTarget)
          .then(if (detail != null) toggle else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BackupDimens.LineGap, Alignment.CenterHorizontally),
      ) {
        Text(
          text = line,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (detail != null) GalleryInfoGlyph(open = open)
      }
    }
    if (detail != null) {
      GalleryInfoDetail(
        text = detail,
        visible = open,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** I passi che mancano prima di cominciare: una piastrella con il segno «attenzione» e un'etichetta, uno per riga. */
@Composable
private fun HeroSteps(steps: List<HeroStep>, background: androidx.compose.ui.graphics.Color) {
  Column(verticalArrangement = Arrangement.spacedBy(BackupDimens.CardGap)) {
    steps.forEach { step ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(BackupDimens.BlockGap)) {
        GalleryIconTile(icon = step.icon, family = step.family, size = BackupDimens.StepTile, status = GalleryIconStatus.Attention, ring = background)
        Text(text = step.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
      }
    }
  }
}

private const val LineSeparator = " · "
private const val ParagraphSeparator = "\n"
