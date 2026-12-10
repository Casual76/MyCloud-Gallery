package dev.pampa.mycloudgallery.feature.backup.free

import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.CloudOff
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PhoneAndroid
import dev.antigravity.fluidengine.ui.fluid.icons.Shield
import dev.antigravity.fluidengine.ui.fluid.icons.Warning
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconStatus
import dev.pampa.mycloudgallery.core.designsystem.icon.glyph
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.backup.contract.BackupClock
import dev.pampa.mycloudgallery.core.backup.contract.Corrections
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpace
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpacePlan
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhoneConfirmation
import dev.pampa.mycloudgallery.core.backup.contract.SafeguardStart
import dev.pampa.mycloudgallery.core.backup.free.PhoneOnlyAdvice
import dev.pampa.mycloudgallery.core.backup.free.PhoneOnlyAssessment
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetScaffold
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetTone
import dev.pampa.mycloudgallery.core.designsystem.state.LocalPhoneTrash
import dev.pampa.mycloudgallery.core.designsystem.state.PhoneTrash
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.backup.BackupDimens
import dev.pampa.mycloudgallery.feature.backup.R
import dev.pampa.mycloudgallery.feature.backup.contract.BackupActions
import dev.pampa.mycloudgallery.feature.backup.ui.BackupButton
import dev.pampa.mycloudgallery.feature.backup.ui.BackupText
import java.util.Optional
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Fase 5B (P12, docs/fase5-progetto.md §2.3 "Elimina solo dal telefono", §2.5, D22, E-D1, E-D14, E-B14): il foglio di "Elimina solo dal telefono".
// Il NAS non si tocca; la copia del telefono se ne va **solo** come in "Libera spazio" (guardiano, verifica sul momento, controllo del timbro,
// dialogo del sistema): niente resta senza una copia sotto il controllo del proprietario. Il foglio usa `PhoneOnlyAssessment` (P9): per ogni
// media dice se si puo' liberare, se prima serve il guardiano (la sola copia e' nell'area comune), se non e' al sicuro ("Prima mettilo al sicuro",
// **preselezionata**, E-D14), o perche' aspetta. Non toglie niente da solo: "Continua" apre la pagina "Libera spazio" con la scelta dell'utente
// (`FreeSpaceFilter` senza giorni esclusi: li ha scelti lui), dove stanno la verifica, il timbro e il dialogo.
//
// Correzioni 5B (20/10). LS-1, decisione dell'utente "Elimina con avviso": dal viewer, un media che **non risulta al sicuro sul NAS** (backup non
// attivo, come in release con D12 fino a Q3; nessuna copia privata verificata) va nel cestino di Android come nella 4B (30 giorni), ma prima il
// foglio lo dice chiaro ("Questa foto non e' sul NAS") e vuole una conferma in piu'. Un media al sicuro segue il flusso della 5B, con il
// guardiano prima del cestino. LS-4: "Metti al sicuro" fa partire davvero cio' che serve a **quel** media e il foglio si aggiorna da solo.
//
// Cantiere 4 (decisioni A2 e A3 di Alessio): **"Solo dal telefono" in un passo**. Quando tutto cio' che l'utente ha scelto si puo' togliere adesso
// (nessun media da mettere prima al sicuro), il foglio non rimbalza piu' sulla pagina "Libera spazio": mostra l'avviso forte (C13) e "Togli dal
// telefono"; quel tocco e' la conferma (`ConfirmTaps`) del piano che il foglio mostra, e il giro va dall'inizio alla fine ([QuickFree]): verifica del
// giro (A2, istantanea), controllo finale, dialogo di sistema del cestino di Android (nessuno, con "Gestione dei contenuti multimediali" concessa).
// Senza il servizio o senza il dialogo di sistema resta "Continua" verso la pagina, come prima.

/** Cosa mostra il foglio. */
@Immutable
internal sealed interface PhoneOnlyUi {
  data object Loading : PhoneOnlyUi

  /** La funzione non e' ancora legata (nessuna valutazione): il foglio lo dice. */
  data object Unavailable : PhoneOnlyUi

  /**
   * La valutazione dei media scelti. [safeFirst] e' la scelta preselezionata quando c'e' almeno un media non al sicuro (E-D14); l'utente puo'
   * cambiarla in "togli solo quelli gia' al sicuro" se ce ne sono. [note] e' l'esito di "Metti al sicuro" quando non e' partito (LS-4).
   */
  data class Advice(
    val assessment: PhoneOnlyAssessment,
    val safeFirst: Boolean,
    val note: SafeguardNote? = null,
    /** Cantiere 4: il piano di "Togli dal telefono" in un passo (la conferma lo firma), o null se si passa dalla pagina "Libera spazio". */
    val quickPlan: FreePlanRef? = null,
  ) : PhoneOnlyUi

  /** LS-4: "Metti al sicuro" e' partito per questi media; il foglio aspetta e si aggiorna da solo quando sono al sicuro. */
  data class Safeguarding(val assessment: PhoneOnlyAssessment) : PhoneOnlyUi

  /** Cantiere 4: "Togli dal telefono" in un passo e' partito (verifica del giro, controllo finale, dialogo di sistema). */
  data object Freeing : PhoneOnlyUi

  /**
   * Cantiere 4: fatto. [freed] elementi tolti dal telefono ([bytes]) e ora nel cestino del telefono; [kept] rimasti (dialogo rifiutato, copia
   * cambiata, ancora da decidere); [stopped] il giro si e' fermato prima (NAS, area congelata, non disponibile): si riprova da "Libera spazio".
   */
  data class Freed(val freed: Int, val bytes: Long, val kept: Int, val stopped: Boolean) : PhoneOnlyUi
}

/** LS-4: perche' "Metti al sicuro" non e' partito, o non e' ancora finito. */
internal enum class SafeguardNote {
  /** Il media sta in una cartella che il backup non guarda: va aggiunta nelle impostazioni del backup. */
  OUTSIDE_SOURCES,

  /** Adesso non si puo' far partire niente (backup non pronto, cartella del dispositivo non scelta). */
  NOT_NOW,

  /** E' partito, ma non e' ancora al sicuro: ci vuole piu' tempo (il foglio si puo' riaprire dopo). */
  STILL_WAITING,
}

/** Cantiere 4: il piano di "Togli dal telefono" in un passo, avvolto perche' il foglio lo confronti per impronta (i tocchi ripartono se cambia). */
@Immutable
internal class FreePlanRef(val plan: FreeSpacePlan) {
  override fun equals(other: Any?): Boolean = other is FreePlanRef && other.plan.hash == plan.hash

  override fun hashCode(): Int = plan.hash.hashCode()

  override fun toString(): String = "FreePlanRef(${plan.itemCount})"
}

@HiltViewModel
class PhoneOnlyViewModel @Inject constructor(
  assessor: Optional<PhoneOnlyAssessor>,
  actions: Optional<BackupActions>,
  corrections: Optional<Corrections>,
  service: Optional<FreeSpace> = Optional.empty(),
  dialogs: Optional<PhoneSystemDialogs> = Optional.empty(),
  clock: Optional<BackupClock> = Optional.empty(),
) : ViewModel() {

  private val port: PhoneOnlyAssessor? = assessor.orElse(null)
  private val outside: BackupActions? = actions.orElse(null)

  /** Cantiere 4: il giro di "Libera spazio" per "Togli dal telefono" in un passo; senza, il foglio porta alla pagina come prima. */
  private val freeSpace: FreeSpace? = service.orElse(null)
  private val systemDialogs: PhoneSystemDialogs = dialogs.orElse(NoPhoneSystemDialogs)
  private val monotonic: BackupClock? = clock.orElse(null)

  /** Il ponte verso il dialogo di sistema del cestino: il foglio lo collega (`BindDialogBridge`). */
  internal val bridge = DialogBridge()

  /** L'orologio **monotono** dei tocchi di conferma (lo stesso con cui il servizio li controlla). */
  fun monotonicMs(): Long = monotonic?.monotonicMs() ?: 0L

  /** LS-4: "Metti al sicuro" per un media (`Corrections.safeguard`, in `:app` `BackupGraph.safeguard`: verifica sul momento o "Fai ora"). */
  private val safeguards: Corrections? = corrections.orElse(null)
  private var job: Job? = null
  private val flow = MutableStateFlow<PhoneOnlyUi>(if (port == null) PhoneOnlyUi.Unavailable else PhoneOnlyUi.Loading)
  private var bound: Set<MediaId>? = null

  internal val state: StateFlow<PhoneOnlyUi> = flow

  /** Valuta [ids]. Una seconda chiamata per gli stessi media non rifa' niente. */
  fun bind(ids: Set<MediaId>) {
    val service = port ?: return
    if (bound == ids) return
    bound = ids
    flow.value = PhoneOnlyUi.Loading
    viewModelScope.launch {
      val assessment = service.assess(ids)
      flow.value = PhoneOnlyUi.Advice(assessment, safeFirst = assessment.preselectSafeFirst, quickPlan = quickPlanFor(assessment))
    }
  }

  /**
   * Cantiere 4: il piano di "Togli dal telefono" in un passo, se si puo': servizio, orologio e dialogo di sistema legati, e **niente** da mettere
   * prima al sicuro (un caso chiaro). Il piano nasce dal catalogo locale (istantaneo, A2) ed e' quello che la conferma firma.
   */
  private suspend fun quickPlanFor(assessment: PhoneOnlyAssessment): FreePlanRef? {
    val service = freeSpace ?: return null
    if (monotonic == null || !systemDialogs.available || assessment.preselectSafeFirst) return null
    val filter = assessment.freeFilter ?: return null
    return service.plan(filter, permanent = false).takeIf { it.itemCount > 0 }?.let(::FreePlanRef)
  }

  /**
   * Cantiere 4: "Togli dal telefono", in un passo. [confirmation] e' nata dal tocco sul foglio per il piano che mostrava: il giro va dall'inizio alla
   * fine ([QuickFree]) e ogni lotto passa dal dialogo di sistema del cestino di Android.
   */
  fun quickFree(confirmation: PhoneConfirmation) {
    val plan = (flow.value as? PhoneOnlyUi.Advice)?.quickPlan?.plan ?: return
    val service = freeSpace ?: return
    job?.cancel()
    job = viewModelScope.launch {
      flow.value = PhoneOnlyUi.Freeing
      val run = QuickFree(service).run(
        plan,
        confirmation,
        RemoveDialog { batch ->
          val sender = systemDialogs.removeRequest(batch) ?: return@RemoveDialog DialogAnswer.NOT_AVAILABLE
          bridge.ask(sender)
        },
      )
      flow.value = PhoneOnlyUi.Freed(
        freed = run.freedItems,
        bytes = run.freedBytes,
        kept = run.kept + run.readyItems + run.inDoubt + run.dropped.values.sum(),
        stopped = run.state == FreeSpaceRunState.BLOCKED || run.state == FreeSpaceRunState.EXPIRED,
      )
    }
  }

  fun reset() {
    job?.cancel()
    bound = null
    flow.value = if (port == null) PhoneOnlyUi.Unavailable else PhoneOnlyUi.Loading
  }

  /** L'utente cambia scelta: "prima mettilo al sicuro" o "togli solo quelli gia' al sicuro". */
  fun chooseSafeFirst(safeFirst: Boolean) {
    flow.value = (flow.value as? PhoneOnlyUi.Advice)?.copy(safeFirst = safeFirst) ?: return
  }

  /**
   * "Metti al sicuro" (LS-4). Prima chiedeva solo "Fai ora" e chiudeva il foglio: niente lo riapriva, e un media fuori dalle sorgenti non si
   * caricava mai. Adesso parte cio' che serve a **ognuno** dei media non al sicuro (la verifica sul momento della sua copia sul NAS, o "Fai
   * ora" se sta in una sorgente) e il foglio aspetta: appena la valutazione cambia si aggiorna da solo (quelli ora al sicuro si possono
   * togliere). Se un media sta fuori dalle sorgenti, o non parte niente, il foglio lo dice.
   */
  fun safeguard() {
    val advice = flow.value as? PhoneOnlyUi.Advice ?: return
    val ids = advice.assessment.toSafeguard
    val service = port ?: return
    val corrections = safeguards
    if (corrections == null) {
      // Senza la porta delle correzioni (varianti senza backup): il backup generale, come prima.
      outside?.backupNow()
      return
    }
    job?.cancel()
    job = viewModelScope.launch {
      flow.value = PhoneOnlyUi.Safeguarding(advice.assessment)
      val starts = ids.map { corrections.safeguard(it) }
      if (SafeguardStart.STARTED !in starts) {
        val note = if (SafeguardStart.NOT_IN_SOURCES in starts) SafeguardNote.OUTSIDE_SOURCES else SafeguardNote.NOT_NOW
        flow.value = advice.copy(note = note)
        return@launch
      }
      repeat(MAX_POLLS) {
        delay(POLL_MS)
        val now = service.assess(bound ?: advice.assessment.advice.keys)
        if (now.toSafeguard != ids) {
          flow.value = PhoneOnlyUi.Advice(now, safeFirst = now.preselectSafeFirst, quickPlan = quickPlanFor(now))
          return@launch
        }
      }
      flow.value = advice.copy(note = SafeguardNote.STILL_WAITING)
    }
  }

  private companion object {
    /** Ogni quanto il foglio riguarda se i media sono al sicuro, e per quanto (come "Metti al sicuro adesso" delle correzioni). */
    const val POLL_MS = 3_000L
    const val MAX_POLLS = 100
  }
}

/**
 * Il foglio di "Elimina solo dal telefono" per [ids] (`null` = chiuso). [onFree] riceve il filtro con cui aprire "Libera spazio" per i media che si
 * possono liberare adesso: lo apre `:app` (la pagina `FreeSpaceRoute` con la selezione).
 *
 * LS-1: [onTrash] (dal viewer) mette nel cestino di Android i media che **non risultano al sicuro sul NAS**, dopo l'avviso del foglio e il tocco
 * su "Elimina dal telefono"; il dialogo del sistema chiede poi il suo permesso. Null = non offerto. [isVideo] sceglie le parole ("questo video").
 */
@Composable
fun PhoneOnlySheetHost(
  ids: Set<MediaId>?,
  onDismiss: () -> Unit,
  onFree: (FreeSpaceFilter) -> Unit,
  onTrash: ((Set<MediaId>) -> Unit)? = null,
  isVideo: Boolean = false,
) {
  var shown by remember { mutableStateOf<Set<MediaId>?>(null) }
  if (ids != null) shown = ids
  val showing = shown ?: return
  PhoneOnlySheetRoute(ids = showing, visible = ids != null, onDismiss = onDismiss, onFree = onFree, onTrash = onTrash, isVideo = isVideo)
}

@Composable
private fun PhoneOnlySheetRoute(
  ids: Set<MediaId>,
  visible: Boolean,
  onDismiss: () -> Unit,
  onFree: (FreeSpaceFilter) -> Unit,
  onTrash: ((Set<MediaId>) -> Unit)?,
  isVideo: Boolean,
  viewModel: PhoneOnlyViewModel = hiltViewModel(key = "solo-telefono"),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  BindDialogBridge(viewModel.bridge)
  LaunchedEffect(ids, visible) {
    if (visible) {
      viewModel.reset()
      viewModel.bind(ids)
    }
  }
  // Cantiere 4: i tocchi di conferma del piano di "Togli dal telefono" in un passo (ripartono se il piano cambia).
  val taps = rememberConfirmTaps((state as? PhoneOnlyUi.Advice)?.quickPlan?.plan, viewModel::monotonicMs)
  PhoneOnlySheet(
    visible = visible,
    state = state,
    onChoose = viewModel::chooseSafeFirst,
    // LS-4: il foglio resta aperto e si aggiorna da solo quando il media e' al sicuro ("Poi ti riporto qui").
    onSafeguard = viewModel::safeguard,
    onContinue = { filter ->
      onDismiss()
      onFree(filter)
    },
    onDismiss = onDismiss,
    onTrash = onTrash?.let { trash ->
      { notOnNas: Set<MediaId> ->
        onDismiss()
        trash(notOnNas)
      }
    },
    isVideo = isVideo,
    taps = taps,
    onQuick = viewModel::quickFree,
  )
}

/** Il foglio nel suo pop-up (con lo scudo contro le sovrapposizioni di `GalleryConfirmSheet`). */
@Composable
internal fun PhoneOnlySheet(
  visible: Boolean,
  state: PhoneOnlyUi,
  onChoose: (Boolean) -> Unit,
  onSafeguard: () -> Unit,
  onContinue: (FreeSpaceFilter) -> Unit,
  onDismiss: () -> Unit,
  onTrash: ((Set<MediaId>) -> Unit)? = null,
  isVideo: Boolean = false,
  taps: ConfirmTaps? = null,
  onQuick: ((PhoneConfirmation) -> Unit)? = null,
) {
  GalleryConfirmSheet(visible = visible, onDismissRequest = onDismiss, paneTitle = stringResource(R.string.backup_free_phone_title)) {
    PhoneOnlyContent(
      state = state,
      onChoose = onChoose,
      onSafeguard = onSafeguard,
      onContinue = onContinue,
      onClose = onDismiss,
      onTrash = onTrash,
      isVideo = isVideo,
      taps = taps,
      onQuick = onQuick,
    )
  }
}

/** Il contenuto del foglio (anche per gli screenshot e i test, senza il pop-up). */
@Composable
internal fun PhoneOnlyContent(
  state: PhoneOnlyUi,
  onChoose: (Boolean) -> Unit,
  onSafeguard: () -> Unit,
  onContinue: (FreeSpaceFilter) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  onTrash: ((Set<MediaId>) -> Unit)? = null,
  isVideo: Boolean = false,
  taps: ConfirmTaps? = null,
  onQuick: ((PhoneConfirmation) -> Unit)? = null,
) {
  // LS-1: niente di questi media risulta al sicuro sul NAS e il viewer offre il cestino di Android: prima l'avviso, chiaro.
  val notOnNas = (state as? PhoneOnlyUi.Advice)?.assessment?.takeIf { onTrash != null && it.freeFilter == null }?.notOnNas.orEmpty()
  if (state is PhoneOnlyUi.Advice && notOnNas.isNotEmpty() && onTrash != null) {
    NotOnNasContent(state, notOnNas, isVideo, onSafeguard, onTrash, onClose, modifier)
    return
  }
  GallerySheetScaffold(
    icon = FluidIcons.PhoneAndroid,
    tone = GallerySheetTone.Caution,
    title = stringResource(R.string.backup_free_phone_title),
    message = stringResource(R.string.backup_free_phone_message),
    modifier = modifier,
    body = {
      when (state) {
        PhoneOnlyUi.Loading -> FluidListGroup {
          FluidListRow(
            title = stringResource(R.string.backup_free_phone_loading),
            subtitle = "",
            tone = FluidTone.Info,
            leading = { FluidSpinner(size = BackupDimens.RowGlyph) },
            disclosure = false,
          )
        }
        PhoneOnlyUi.Unavailable -> FluidListGroup {
          FluidListRow(
            title = stringResource(R.string.backup_free_phone_unavailable_title),
            subtitle = stringResource(R.string.backup_free_phone_unavailable_detail),
            tone = FluidTone.Neutral,
            // I6 (CU-33): si accende quando il backup e' pronto: un'attesa, la clessidra comune.
            leading = { Icon(imageVector = GalleryIconStatus.Waiting.glyph(), contentDescription = null) },
            disclosure = false,
          )
        }
        is PhoneOnlyUi.Advice -> {
          // Cantiere 4: in un passo il foglio e' la conferma, quindi porta l'avviso forte (C13) come ogni foglio di conferma di "Libera spazio".
          if (state.quickPlan != null && onQuick != null) StrongWarning(permanent = false)
          AdviceBody(state, onChoose)
          state.note?.let { SafeguardNoteRow(it) }
        }
        is PhoneOnlyUi.Safeguarding -> SafeguardingRow()
        PhoneOnlyUi.Freeing -> QuickFreeingRow()
        is PhoneOnlyUi.Freed -> QuickFreedRow(state)
      }
    },
    actions = {
      if (state is PhoneOnlyUi.Advice) {
        val filter = state.assessment.freeFilter
        when {
          // E-D14: con un media non al sicuro la scelta di partenza e' "Prima mettilo al sicuro" (LS-4: non dopo che si e' visto che non parte).
          state.assessment.preselectSafeFirst && state.safeFirst && state.note == null ->
            BackupButton(label = stringResource(R.string.backup_free_phone_action_safe), onClick = onSafeguard)
          // Cantiere 4: un passo solo. La conferma nasce da questo tocco, per il piano che il foglio mostra.
          filter != null && state.quickPlan != null && onQuick != null && taps != null ->
            BackupButton(label = stringResource(R.string.backup_free_phone_action_quick), onClick = { taps.tap()?.let(onQuick) })
          filter != null ->
            BackupButton(label = stringResource(R.string.backup_free_phone_action_free), onClick = { onContinue(filter) })
        }
      }
      BackupButton(label = stringResource(R.string.backup_free_phone_close), onClick = onClose, style = FluidButtonStyle.Tinted)
    },
  )
}

/**
 * LS-1, "Elimina con avviso": il media non risulta al sicuro sul NAS. Il foglio lo dice (perche', e che dal cestino di Android si recupera per 30
 * giorni, poi non c'e' piu' da nessuna parte) e offre: "Metti al sicuro" quando si puo' (preselezionata, E-D14), "Elimina dal telefono" (il
 * cestino di Android, con il dialogo del sistema) e "Chiudi". Il tocco su "Elimina dal telefono" e' la conferma in piu' rispetto alla 4B.
 */
@Composable
private fun NotOnNasContent(
  state: PhoneOnlyUi.Advice,
  notOnNas: Set<MediaId>,
  isVideo: Boolean,
  onSafeguard: () -> Unit,
  onTrash: (Set<MediaId>) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier,
) {
  val single = notOnNas.size == 1
  val title = stringResource(
    when {
      !single -> R.string.backup_free_phone_not_on_nas_title_many
      isVideo -> R.string.backup_free_phone_not_on_nas_title_video
      else -> R.string.backup_free_phone_not_on_nas_title_photo
    },
  )
  val why = state.assessment.advice.filterKeys { it in notOnNas }.values.maxOrNull()
  // FAB-22: la frase dell'attesa conta i file del foglio («il file» se e' uno, «i file» se sono di piu').
  val reason = when (why) {
    PhoneOnlyAdvice.UNAVAILABLE -> stringResource(R.string.backup_free_phone_not_on_nas_inactive)
    PhoneOnlyAdvice.WAIT -> pluralStringResource(R.plurals.backup_free_phone_not_on_nas_wait, notOnNas.size)
    PhoneOnlyAdvice.FROZEN -> stringResource(R.string.backup_free_phone_not_on_nas_frozen)
    PhoneOnlyAdvice.OUTSIDE_TEST_FENCE -> stringResource(R.string.backup_free_phone_not_on_nas_fence)
    else -> stringResource(R.string.backup_free_phone_not_on_nas_not_verified)
  }
  val canSafeguard = state.assessment.preselectSafeFirst && state.note == null
  GallerySheetScaffold(
    icon = FluidIcons.CloudOff,
    tone = GallerySheetTone.Destructive,
    title = title,
    message = reason + " " + pluralStringResource(if (LocalPhoneTrash.current == PhoneTrash.GALLERY) R.plurals.backup_free_phone_not_on_nas_trash_gallery else R.plurals.backup_free_phone_not_on_nas_trash, notOnNas.size),
    modifier = modifier,
    body = { state.note?.let { SafeguardNoteRow(it) } },
    actions = {
      if (canSafeguard) BackupButton(label = stringResource(R.string.backup_free_phone_action_safe), onClick = onSafeguard)
      BackupButton(
        label = stringResource(R.string.backup_free_phone_action_trash),
        onClick = { onTrash(notOnNas) },
        style = if (canSafeguard) FluidButtonStyle.Tinted else FluidButtonStyle.Destructive,
      )
      BackupButton(label = stringResource(R.string.backup_free_phone_close), onClick = onClose, style = FluidButtonStyle.Tinted)
    },
  )
}

/** Cantiere 4: "Togli dal telefono" in un passo sta lavorando (verifica del giro, poi il dialogo di sistema). */
@Composable
private fun QuickFreeingRow() {
  FluidListGroup {
    FluidListRow(
      title = stringResource(R.string.backup_free_phone_quick_working_title),
      subtitle = stringResource(R.string.backup_free_phone_quick_working_detail),
      tone = FluidTone.Info,
      leading = { FluidSpinner(size = BackupDimens.RowGlyph) },
      disclosure = false,
      titleMaxLines = 3,
    )
  }
}

/** Cantiere 4: com'e' andato "Togli dal telefono" in un passo. Solo numeri. */
@Composable
private fun QuickFreedRow(state: PhoneOnlyUi.Freed) {
  val nothing = state.freed == 0
  val detail = buildString {
    append(stringResource(if (nothing) R.string.backup_free_phone_quick_nothing_detail else R.string.backup_free_phone_quick_done_detail))
    if (!nothing && state.kept > 0) append(' ').append(pluralStringResource(R.plurals.backup_free_phone_quick_kept, state.kept, BackupText.count(state.kept)))
  }
  FluidListGroup {
    FluidListRow(
      title = if (nothing) {
        stringResource(R.string.backup_free_phone_quick_nothing_title)
      } else {
        pluralStringResource(R.plurals.backup_free_phone_quick_done_title, state.freed, BackupText.count(state.freed), BackupText.size(state.bytes))
      },
      subtitle = detail,
      tone = if (nothing) FluidTone.Neutral else FluidTone.Success,
      leading = { Icon(imageVector = if (nothing) FluidIcons.PhoneAndroid else FluidIcons.Filled.CheckCircle, contentDescription = null) },
      disclosure = false,
      titleMaxLines = 3,
    )
  }
}

/** LS-4: "Metti al sicuro" e' partito: il foglio aspetta. */
@Composable
private fun SafeguardingRow() {
  FluidListGroup {
    FluidListRow(
      title = stringResource(R.string.backup_free_phone_safeguarding_title),
      subtitle = stringResource(R.string.backup_free_phone_safeguarding_detail),
      tone = FluidTone.Info,
      leading = { FluidSpinner(size = BackupDimens.RowGlyph) },
      disclosure = false,
      titleMaxLines = 3,
    )
  }
}

/** LS-4: perche' "Metti al sicuro" non e' partito (o non ha ancora finito). */
@Composable
private fun SafeguardNoteRow(note: SafeguardNote) {
  val (title, detail) = when (note) {
    SafeguardNote.OUTSIDE_SOURCES -> R.string.backup_free_phone_note_sources_title to R.string.backup_free_phone_note_sources_detail
    SafeguardNote.NOT_NOW -> R.string.backup_free_phone_note_not_now_title to R.string.backup_free_phone_note_not_now_detail
    SafeguardNote.STILL_WAITING -> R.string.backup_free_phone_note_waiting_title to R.string.backup_free_phone_note_waiting_detail
  }
  FluidListGroup {
    FluidListRow(
      title = stringResource(title),
      subtitle = stringResource(detail),
      tone = FluidTone.Warning,
      leading = { Icon(imageVector = FluidIcons.Warning, contentDescription = null) },
      disclosure = false,
      titleMaxLines = 3,
    )
  }
}

@Composable
private fun AdviceBody(state: PhoneOnlyUi.Advice, onChoose: (Boolean) -> Unit) {
  val counts = state.assessment.advice.values.groupingBy { it }.eachCount()
  FluidListGroup {
    // Nell'ordine del contratto (dal meno al piu' grave): il foglio non cambia da una volta all'altra.
    PhoneOnlyAdvice.entries.filter { it in counts }.forEachIndexed { index, advice ->
      if (index > 0) FluidListDivider()
      val (plural, tone, icon) = adviceLook(advice)
      val count = counts.getValue(advice)
      FluidListRow(
        title = pluralStringResource(plural, count, BackupText.count(count)),
        subtitle = "",
        tone = tone,
        leading = { Icon(imageVector = icon, contentDescription = null) },
        disclosure = false,
        titleMaxLines = 4,
      )
    }
  }
  val canFree = state.assessment.freeFilter != null
  if (state.assessment.preselectSafeFirst && canFree) {
    // FAB-22: le due scelte contano gli elementi non ancora al sicuro (quelli del «N non sono ancora al sicuro sul NAS» sopra).
    val notSafe = counts[PhoneOnlyAdvice.SAFE_FIRST] ?: 0
    FluidListGroup {
      BackupChoiceRow(
        title = pluralStringResource(R.plurals.backup_free_phone_choice_safe_first, notSafe),
        detail = pluralStringResource(R.plurals.backup_free_phone_choice_safe_first_detail, notSafe),
        selected = state.safeFirst,
        onSelect = { onChoose(true) },
      )
      FluidListDivider()
      BackupChoiceRow(
        title = stringResource(R.string.backup_free_phone_choice_free_ready),
        detail = stringResource(R.string.backup_free_phone_choice_free_ready_detail),
        selected = !state.safeFirst,
        onSelect = { onChoose(false) },
      )
    }
  }
}

private data class AdviceLook(val plural: Int, val tone: FluidTone, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private fun adviceLook(advice: PhoneOnlyAdvice): AdviceLook = when (advice) {
  PhoneOnlyAdvice.FREE -> AdviceLook(R.plurals.backup_free_phone_free, FluidTone.Success, FluidIcons.Filled.CheckCircle)
  PhoneOnlyAdvice.GUARD_FIRST -> AdviceLook(R.plurals.backup_free_phone_guard, FluidTone.Info, FluidIcons.Shield)
  PhoneOnlyAdvice.SAFE_FIRST -> AdviceLook(R.plurals.backup_free_phone_safe_first, FluidTone.Warning, FluidIcons.Warning)
  PhoneOnlyAdvice.WAIT -> AdviceLook(R.plurals.backup_free_phone_wait, FluidTone.Info, GalleryIconStatus.Waiting.glyph())
  PhoneOnlyAdvice.FROZEN -> AdviceLook(R.plurals.backup_free_phone_frozen, FluidTone.Danger, FluidIcons.Warning)
  PhoneOnlyAdvice.UNAVAILABLE -> AdviceLook(R.plurals.backup_free_phone_unavailable, FluidTone.Neutral, FluidIcons.CloudOff)
  PhoneOnlyAdvice.OUTSIDE_TEST_FENCE -> AdviceLook(R.plurals.backup_free_phone_fence, FluidTone.Neutral, FluidIcons.Warning)
  PhoneOnlyAdvice.NOT_ON_PHONE -> AdviceLook(R.plurals.backup_free_phone_not_on_phone, FluidTone.Neutral, FluidIcons.PhoneAndroid)
}
