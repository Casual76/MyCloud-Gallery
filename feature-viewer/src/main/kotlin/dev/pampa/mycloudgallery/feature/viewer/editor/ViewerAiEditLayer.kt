package dev.pampa.mycloudgallery.feature.viewer.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.antigravity.fluidengine.editor.FluidEditorMode
import dev.antigravity.fluidengine.editor.FluidImageEditorState
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButton
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.antigravity.fluidengine.ui.fluid.icons.AutoAwesome
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryFluidAlert
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.viewer.R
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tag stabili per i test di «Modifica con Aria» (R38 · P-32). */
internal object ViewerAiEditTags {
  const val Action = "viewer_aria_edit_action"
  const val Prompt = "viewer_aria_edit_prompt"
  const val PromptField = "viewer_aria_edit_prompt_field"
  const val Working = "viewer_aria_edit_working"
  const val Stop = "viewer_aria_edit_stop"
  const val Draft = "viewer_aria_edit_draft"
  const val Apply = "viewer_aria_edit_apply"
  const val Discard = "viewer_aria_edit_discard"
  const val Failed = "viewer_aria_edit_failed"
}

/** L'istruzione al piu' (`AiAssistImageEdit.MaxInstructionChars` del ponte, che `feature-viewer` non vede). */
internal const val ARIA_EDIT_MAX_INSTRUCTION_CHARS: Int = 1_000

/** L'istruzione come la vuole PampAI: senza caratteri di controllo, senza spazi in testa e in coda, al piu' 1.000 caratteri. */
internal fun cleanAriaInstruction(raw: String): String =
  raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(ARIA_EDIT_MAX_INSTRUCTION_CHARS).trim()

/**
 * R38 · P-32 · Il lavoro di «Modifica con Aria» di un editor aperto: la disponibilita' ([available]), la modifica in corso ([progress]), la bozza
 * ([draft]), il sì di PampAI da chiedere ([consent], Wave B · B5) e l'errore ([failure]). Vive quanto l'editor completo; [dispose] ferma la modifica
 * e cancella la bozza non applicata.
 */
@Stable
internal class ViewerAiEditController(
  private val mediaId: MediaId,
  private val port: ViewerAiEditPort,
  private val dir: File,
  private val scope: CoroutineScope,
  /** Wave B (B5) · Il messaggio quando il sì di PampAI non arriva (vuoto = quello di serie). */
  private val consentDeclined: () -> String = { "" },
  /** Wave B (B6) · Il messaggio quando il secondo piano ferma la modifica o cancella la bozza (vuoto = quello di serie). */
  private val stoppedInBackground: () -> String = { "" },
) {
  var available: Boolean by mutableStateOf(false)
    private set

  var prompting: Boolean by mutableStateOf(false)

  var progress: ViewerAiEditProgress.Working? by mutableStateOf(null)
    private set

  var draft: ViewerAiEditProgress.Ready? by mutableStateOf(null)
    private set

  /** Il messaggio d'errore; vuoto = quello di serie. */
  var failure: String? by mutableStateOf(null)

  /**
   * Wave B (B5) · Il foglio del sì di PampAI da aprire: il layer lo apre una volta ([consentLaunched]) e ne riporta l'esito ([onConsentResult]).
   * Null quando non serve.
   */
  var consent: Intent? by mutableStateOf(null)
    private set

  /** Wave B (B5 / B6) · Vero mentre il foglio del sì aperto da qui sta sopra l'editor: il secondo piano che porta e' nostro e non ferma niente. */
  var consentOpen: Boolean by mutableStateOf(false)
    private set

  private var job: Job? = null

  /** Wave B (B6) · Chi segue la revoca della foto mentre una bozza aspetta «Applica» / «Scarta». */
  private var draftGuard: Job? = null

  /** Wave B (B5) · La modifica da ripetere dopo il sì (lo stato dell'editor e l'istruzione gia' pulita). */
  private var pending: Pair<FluidImageEditorState, String>? = null

  /** Wave B (B5) · Vero dopo il primo riprova: un secondo «serve il sì» non riapre il foglio (al piu' un giro). */
  private var retried = false

  val busy: Boolean get() = progress != null || consent != null || consentOpen

  /** Richiede a `:app` se il tasto si puo' mostrare (solo nella scheda «Seleziona»). Nel dubbio no. */
  suspend fun refresh(inSelect: Boolean) {
    available = inSelect && askAvailable()
  }

  /**
   * Manda la modifica: ricontrolla la disponibilita' (zero pixel resi se no), rende la foto senza EXIF e la maschera, ricontrolla (zero byte
   * mandati se intanto la foto e' diventata nascosta o l'app si e' bloccata) e segue gli stati fino alla bozza, al sì da chiedere o all'errore.
   */
  fun start(state: FluidImageEditorState, instruction: String) {
    if (busy || job?.isActive == true || draft != null) return
    val text = cleanAriaInstruction(instruction)
    prompting = false
    if (text.isEmpty()) return
    retried = false
    launchEdit(state, text)
  }

  private fun launchEdit(state: FluidImageEditorState, text: String) {
    failure = null
    progress = ViewerAiEditProgress.Working(ViewerAiEditPhase.Preparing)
    job = scope.launch {
      var output: File? = null
      var delivered: File? = null
      try {
        if (!askAvailable()) {
          available = false
          failure = ""
          return@launch
        }
        // Wave B (B6): foto e maschera in memoria, nessun file.
        val payload = withContext(Dispatchers.IO) { ViewerAiEditPayload.build(state) }
        if (!askAvailable()) {
          available = false
          failure = ""
          return@launch
        }
        val out = withContext(Dispatchers.IO) { File.createTempFile(ARIA_EDIT_OUTPUT_PREFIX, ".img", dir.apply { mkdirs() }) }
        ActiveAriaEditFiles.track(out)
        output = out
        val request = ViewerAiEditRequest(
          mediaId = mediaId,
          instruction = text,
          image = payload.jpeg,
          width = payload.width,
          height = payload.height,
          mask = payload.mask,
          maskOrigin = payload.maskOrigin,
          output = out,
        )
        // La porta termina dopo lo stato finale. Lasciare tornare emit(Ready) conferma
        // la presa in carico: interromperlo sembrerebbe un annullamento della consegna.
        port.edit(request)
          .collect { p ->
            when (p) {
              is ViewerAiEditProgress.Working -> progress = p
              is ViewerAiEditProgress.Ready -> {
                // Wave B (B2) · Il controllo sincrono alla ricezione, **prima** di assegnare la bozza: una revoca arrivata fra l'accodamento in
                // `:app` e qui la scarta, ne cancella il file e lo dice con l'avviso di chiusura.
                if (draftAllowedNow(p)) {
                  delivered = p.file
                  draft = p
                  guardDraft(p)
                } else {
                  port.releaseDraft(p)
                  runCatching { p.file.delete() }
                  failure = ""
                }
              }
              is ViewerAiEditProgress.Failed -> failure = p.message
              is ViewerAiEditProgress.NeedsConsent -> askConsent(state, text, p.intent)
            }
          }
        if (delivered == null && failure == null && consent == null) failure = ""
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        failure = ""
      } finally {
        progress = null
        val kept = delivered
        output?.takeIf { it != kept }?.let { stale ->
          runCatching { stale.delete() }
          ActiveAriaEditFiles.untrack(stale)
        }
        if (job === currentCoroutineContext()[Job]) job = null
      }
    }
  }

  /** Wave B (B5) · PampAI chiede il sì: il foglio si apre una volta; se lo richiede anche dopo il sì, la modifica resta ferma con un messaggio. */
  private fun askConsent(state: FluidImageEditorState, text: String, intent: Intent) {
    if (retried) {
      failure = consentDeclined()
      return
    }
    pending = state to text
    consent = intent
  }

  /** Wave B (B5) · Il layer apre il foglio del sì: da qui al suo esito il secondo piano e' nostro. */
  fun consentLaunched() {
    if (consent == null) return
    consent = null
    consentOpen = true
  }

  /**
   * Wave B (B5) · L'esito del foglio del sì. Con il sì si riprova **una volta sola**, da capo: ogni controllo si ripete (nascosta o app bloccata
   * intanto → zero pixel resi, zero richieste). Senza il sì (annullato, non apribile) la modifica resta ferma con un messaggio chiaro. Se intanto
   * la modifica e' stata fermata (Indietro, chiusura) non riparte niente.
   */
  fun onConsentResult(granted: Boolean) {
    val retry = pending
    pending = null
    consent = null
    consentOpen = false
    if (retry == null) return
    if (!granted || draft != null || job?.isActive == true) {
      failure = consentDeclined()
      return
    }
    retried = true
    launchEdit(retry.first, retry.second)
  }

  /** «Ferma», Indietro, il secondo piano: la modifica si ferma in PampAI (`:app` chiama `cancelImageEdit` quando si smette di raccogliere). */
  fun stop() {
    job?.cancel()
    job = null
    progress = null
    pending = null
    consent = null
    consentOpen = false
  }

  /**
   * Wave B (B6) · Una bozza da guardare si cancella se intanto la foto non si puo' piu' modificare con Aria anche con l'app davanti (nascosta, app
   * bloccata, ponte revocato: [ViewerAiEditPort.revocations]). Un avviso che si rompe vale una revoca.
   */
  private fun guardDraft(ready: ViewerAiEditProgress.Ready) {
    draftGuard?.cancel()
    draftGuard = scope.launch {
      val revoked = try {
        port.revocations(mediaId).firstOrNull() != null
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        true
      }
      if (revoked && draft === ready) {
        discardDraft()
        failure = ""
      }
    }
  }

  /** «Scarta»: la bozza si cancella. */
  fun discardDraft() {
    draftGuard?.cancel()
    draftGuard = null
    draft?.let { ready ->
      port.releaseDraft(ready)
      val file = ready.file
      runCatching { file.delete() }
      ActiveAriaEditFiles.untrack(file)
    }
    draft = null
  }

  fun applyDraft(onApply: (File) -> Unit) {
    val ready = draft ?: return
    scope.launch { takeDraft(ready)?.let(onApply) }
  }

  /** «Applica»: la bozza passa all'editor (che ora la possiede, la cancella alla chiusura e ne segue la revoca). */
  private suspend fun takeDraft(ready: ViewerAiEditProgress.Ready): File? {
    val allowed = draftAllowedNow(ready)
    if (draft !== ready) return null
    if (!allowed) {
      discardDraft()
      failure = ""
      return null
    }
    draftGuard?.cancel()
    draftGuard = null
    draft = null
    port.releaseDraft(ready)
    return ready.file
  }

  /**
   * Wave B (B6) · L'app va in secondo piano (con o senza il blocco dell'app): la modifica si ferma in ogni fase, **anche mentre PampAI chiede il
   * sì**, e la bozza si cancella. L'unica eccezione e' il foglio del sì aperto da qui ([consentOpen]): il secondo piano e' nostro. Vero se si e'
   * fermato o cancellato qualcosa (allora un messaggio lo dice al ritorno).
   */
  fun onBackground(): Boolean {
    if (consentOpen) return false
    val stopped = job?.isActive == true || progress != null || draft != null || consent != null || pending != null
    stop()
    discardDraft()
    if (stopped) failure = stoppedInBackground()
    return stopped
  }

  /** L'editor si chiude: niente resta in corso o sul disco. */
  fun dispose() {
    stop()
    discardDraft()
  }

  private suspend fun askAvailable(): Boolean = try {
    port.available(mediaId)
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    false
  }

  /** Wave B (B2) · [ViewerAiEditPort.draftAllowedNow], senza sospensioni; un errore vale no. */
  private suspend fun draftAllowedNow(ready: ViewerAiEditProgress.Ready): Boolean = try {
    port.draftAllowedNow(mediaId, ready)
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    false
  }
}

/**
 * R38 · P-32 / P-34 · Il tasto di vetro «Modifica con Aria» nella scheda «Seleziona» dell'editor completo, la domanda dell'istruzione, il velo
 * mentre Aria lavora e l'anteprima della bozza (Applica / Scarta). Disegnato sopra [FluidImageEditor][dev.antigravity.fluidengine.editor.FluidImageEditor]:
 * i suoi Indietro vincono su quello dell'editor.
 */
@Composable
internal fun ViewerAiEditLayer(
  mediaId: MediaId,
  port: ViewerAiEditPort,
  editorState: FluidImageEditorState,
  enabled: Boolean,
  onApply: (File) -> Unit,
  modifier: Modifier = Modifier,
  /**
   * Wave B (B6) · Vero mentre il foglio del sì di PampAI aperto da qui sta sopra l'editor: il secondo piano che porta e' nostro, e l'overlay non
   * scarta per lui la bozza gia' applicata.
   */
  onConsentSheet: (Boolean) -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val controller = remember(mediaId, port) {
    ViewerAiEditController(
      mediaId = mediaId,
      port = port,
      dir = File(context.cacheDir, ARIA_EDIT_TMP_DIR),
      scope = scope,
      consentDeclined = { context.getString(R.string.viewer_aria_edit_consent_declined) },
      stoppedInBackground = { context.getString(R.string.viewer_aria_edit_stopped_background) },
    )
  }
  val consentSheet by rememberUpdatedState(onConsentSheet)
  DisposableEffect(controller) {
    onDispose {
      if (controller.consentOpen) consentSheet(false)
      controller.dispose()
    }
  }
  // Wave B (B6): il secondo piano ferma la modifica in ogni fase (anche mentre PampAI chiede il sì) e cancella la bozza; non il foglio del sì
  // aperto da qui.
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.onBackground() }

  // Wave B (B5): il foglio del sì di PampAI si apre da qui; con il sì (verificato via `AiAssistConsent.resultOf`, mai dal solo `RESULT_OK`)
  // il controller riprova una volta sola, da capo (ogni controllo ripetuto).
  val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    consentSheet(false)
    controller.onConsentResult(runCatching { port.consentGranted(result.resultCode, result.data) }.getOrDefault(false))
  }
  val consentIntent = controller.consent
  LaunchedEffect(controller, consentIntent) {
    val intent = consentIntent ?: return@LaunchedEffect
    controller.consentLaunched()
    consentSheet(true)
    try {
      consentLauncher.launch(intent)
    } catch (_: ActivityNotFoundException) {
      consentSheet(false)
      controller.onConsentResult(false)
    } catch (_: RuntimeException) {
      // Un foglio che non si apre (permessi, PampAI aggiornata a meta'): niente sì, messaggio chiaro.
      consentSheet(false)
      controller.onConsentResult(false)
    }
  }

  val inSelect = !editorState.cropOnly && editorState.mode == FluidEditorMode.Select
  LaunchedEffect(controller, inSelect, editorState) { controller.refresh(inSelect) }

  Box(modifier = modifier.fillMaxSize()) {
    if (inSelect && controller.available && enabled && !controller.busy && controller.draft == null) {
      FluidGlassButton(
        text = stringResource(R.string.viewer_aria_edit_action),
        onClick = { controller.prompting = true },
        leading = { Icon(FluidIcons.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
        maxLines = 1,
        modifier = Modifier
          .align(Alignment.TopCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
          .padding(top = ARIA_ACTION_TOP_OFFSET)
          .testTag(ViewerAiEditTags.Action),
      )
    }

    if (controller.prompting) {
      AriaInstructionPrompt(
        withSelection = editorState.hasSelection,
        onDismiss = { controller.prompting = false },
        onConfirm = { text -> controller.start(editorState, text) },
      )
    }

    controller.progress?.let { working ->
      AriaWorkingVeil(working = working, onStop = controller::stop)
    }

    controller.draft?.let { ready ->
      AriaDraftPreview(
        draft = ready,
        onDiscard = controller::discardDraft,
        onApply = { controller.applyDraft(onApply) },
      )
    }

    controller.failure?.let { message ->
      GalleryFluidAlert(
        onDismissRequest = { controller.failure = null },
        title = stringResource(R.string.viewer_aria_edit_failed),
        message = message.ifBlank { null },
        modifier = Modifier.testTag(ViewerAiEditTags.Failed),
        actions = listOf(
          FluidAlertAction(
            label = stringResource(R.string.viewer_aria_edit_ok),
            emphasis = FluidAlertAction.Emphasis.Preferred,
            onClick = { controller.failure = null },
          ),
        ),
      )
    }
  }
}

@Composable
private fun AriaInstructionPrompt(withSelection: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
  // Il testo si salva dove la domanda e' dichiarata (una rotazione non lo perde), come `FluidPromptAlert` dell'engine, che qui non si usa
  // (C439: le finestre a se' solo da `GalleryFluidAlert`).
  var text by rememberSaveable { mutableStateOf("") }
  val clean = cleanAriaInstruction(text)
  val canConfirm = clean.isNotEmpty()
  GalleryFluidAlert(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.viewer_aria_edit_title),
    message = stringResource(if (withSelection) R.string.viewer_aria_edit_message_selection else R.string.viewer_aria_edit_message_whole),
    modifier = Modifier.testTag(ViewerAiEditTags.Prompt),
    actions = listOf(
      FluidAlertAction(label = stringResource(R.string.viewer_edit_hdr_cancel), onClick = onDismiss),
      FluidAlertAction(
        label = stringResource(R.string.viewer_aria_edit_confirm),
        emphasis = FluidAlertAction.Emphasis.Preferred,
        enabled = canConfirm,
        onClick = { if (canConfirm) onConfirm(clean) },
      ),
    ),
  ) {
    FluidTextField(
      value = text,
      onValueChange = { text = it.take(ARIA_EDIT_MAX_INSTRUCTION_CHARS) },
      placeholder = stringResource(R.string.viewer_aria_edit_placeholder),
      singleLine = false,
      maxLines = 4,
      modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(ViewerAiEditTags.PromptField),
    )
  }
}

@Composable
private fun AriaWorkingVeil(working: ViewerAiEditProgress.Working, onStop: () -> Unit) {
  // Registrato dopo l'editor: Indietro ferma la modifica invece di chiudere l'editor.
  BackHandler(enabled = true) { onStop() }
  val label = when (working.phase) {
    ViewerAiEditPhase.Preparing -> stringResource(R.string.viewer_aria_edit_preparing)
    ViewerAiEditPhase.Sending -> stringResource(R.string.viewer_aria_edit_sending)
    ViewerAiEditPhase.Queued -> stringResource(R.string.viewer_aria_edit_queued)
    ViewerAiEditPhase.AwaitingConfirmation -> stringResource(R.string.viewer_aria_edit_confirming)
    ViewerAiEditPhase.Editing -> stringResource(R.string.viewer_aria_edit_editing)
    ViewerAiEditPhase.Delivering -> stringResource(R.string.viewer_aria_edit_delivering)
  }
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
          }
        }
      }
      .testTag(ViewerAiEditTags.Working),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
      modifier = Modifier.padding(24.dp),
    ) {
      FluidSpinner(size = 32.dp)
      Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
      )
      FluidGlassButton(
        text = stringResource(R.string.viewer_aria_edit_stop),
        onClick = onStop,
        maxLines = 1,
        modifier = Modifier.testTag(ViewerAiEditTags.Stop),
      )
    }
  }
}

@Composable
private fun AriaDraftPreview(draft: ViewerAiEditProgress.Ready, onDiscard: () -> Unit, onApply: () -> Unit) {
  BackHandler(enabled = true) { onDiscard() }
  val image by produceState<ImageBitmap?>(null, draft.file) {
    value = withContext(Dispatchers.IO) { decodePreview(draft.file, PREVIEW_MAX_SIDE) }
  }
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
          }
        }
      }
      .testTag(ViewerAiEditTags.Draft),
  ) {
    image?.let {
      Image(
        bitmap = it,
        contentDescription = stringResource(R.string.viewer_aria_edit_preview),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 96.dp),
      )
    } ?: FluidSpinner(size = 32.dp, modifier = Modifier.align(Alignment.Center))
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
      draft.note?.takeIf { it.isNotBlank() }?.let { note ->
        Text(
          text = note,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
          maxLines = 3,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FluidGlassButton(
          text = stringResource(R.string.viewer_aria_edit_discard),
          onClick = onDiscard,
          maxLines = 1,
          modifier = Modifier.testTag(ViewerAiEditTags.Discard),
        )
        FluidGlassButton(
          text = stringResource(R.string.viewer_aria_edit_apply),
          onClick = onApply,
          maxLines = 1,
          modifier = Modifier.testTag(ViewerAiEditTags.Apply),
        )
      }
    }
  }
}

/** L'anteprima della bozza, ridotta a [maxSide] (mai la bozza intera in memoria per guardarla). Null se non si legge. */
internal fun decodePreview(file: File, maxSide: Int): ImageBitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.path, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
  var sample = 1
  while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
  return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** I file di «Modifica con Aria» (il risultato fino ad «Applica» / «Scarta»; Wave B · B6: la maschera non piu'): la stessa cartella dell'editor. */
internal const val ARIA_EDIT_TMP_DIR = "editor-tmp"

/** Il prefisso del risultato di Aria in [ARIA_EDIT_TMP_DIR]. */
internal const val ARIA_EDIT_OUTPUT_PREFIX = "aria-edit-"

/** Il prefisso della maschera su disco delle versioni prima di Wave B (B6): ora mai scritta, solo da spazzare se rimasta. */
internal const val ARIA_EDIT_LEGACY_MASK_PREFIX = "aria-mask-"

/** Il prefisso del passaggio dall'editor ad «Annota» (puo' contenere la bozza di Aria applicata). */
internal const val MARKUP_HANDOFF_PREFIX = "markup-handoff-"

/**
 * Wave B (B6) · Registro dei file temporanei attualmente posseduti da almeno una finestra aperta dell'editor in questo processo (bozza in attesa,
 * bozza applicata, passaggio ad «Annota»). In multi-finestra [sweepAriaEditOrphans] salta sempre i file tracciati qui, cosi' aprire l'editor
 * nella seconda finestra non puo' mai cancellare la bozza attiva della prima.
 */
internal object ActiveAriaEditFiles {
  private val paths = java.util.Collections.synchronizedSet(HashSet<String>())

  private fun key(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

  fun track(file: File) {
    paths.add(key(file))
  }

  fun untrack(file: File) {
    paths.remove(key(file))
  }

  fun isActive(file: File): Boolean = key(file) in paths
}

/**
 * Wave B (B6) · All'apertura dell'editor si cancellano gli orfani di un editor precedente (processo ucciso, crash): i file di [dir] che solo
 * l'editor aperto possiede (il risultato di Aria, la vecchia maschera, il passaggio ad «Annota») piu' vecchi di [before] e **non** posseduti da
 * nessuna finestra attiva in questo processo ([ActiveAriaEditFiles]). Mai i file del salvataggio (`fluid-edit-out-` / `fluid-ink-out-`: li
 * possiede `saveEdited`). Ritorna quanti ne ha cancellati; mai un'eccezione.
 */
internal fun sweepAriaEditOrphans(dir: File, before: Long): Int {
  val files = runCatching { dir.listFiles() }.getOrNull() ?: return 0
  var deleted = 0
  // AiAssistResultReader usa .<file di destinazione>.<nanoTime>.part.
  val part = Regex("""[.](aria-edit-.+)[.]-?[0-9]+[.]part""")
  for (file in files) {
    val output = part.matchEntire(file.name)?.groupValues?.get(1)?.let { File(dir, it) }
    val owned = output != null || file.name.startsWith(ARIA_EDIT_OUTPUT_PREFIX) ||
      file.name.startsWith(ARIA_EDIT_LEGACY_MASK_PREFIX) ||
      file.name.startsWith(MARKUP_HANDOFF_PREFIX)
    if (!owned || !file.isFile) continue
    if (ActiveAriaEditFiles.isActive(file) || (output != null && ActiveAriaEditFiles.isActive(output))) continue
    if (runCatching { file.lastModified() < before && file.delete() }.getOrDefault(false)) deleted++
  }
  return deleted
}

// Sotto entrambe le barre in alto di `FluidImageEditor` (44 dp prima barra + 8 dp stacco + 44 dp seconda barra + 8 dp respiro = 104 dp):
// cosi' il tasto di vetro «Modifica con Aria» non copre mai «SELEZIONA» ne' la capsula «Inverti / Cancella / Annota».
private val ARIA_ACTION_TOP_OFFSET = 104.dp
private const val PREVIEW_MAX_SIDE = 2_048
