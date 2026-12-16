package dev.pampa.mycloudgallery.feature.viewer.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.antigravity.fluidengine.editor.FluidEditorSource
import dev.antigravity.fluidengine.editor.FluidImageEdit
import dev.antigravity.fluidengine.editor.FluidImageEditor
import dev.antigravity.fluidengine.editor.FluidImageEditorStrings
import dev.antigravity.fluidengine.editor.FluidImageExport
import dev.antigravity.fluidengine.editor.rememberFluidImageCropperState
import dev.antigravity.fluidengine.editor.rememberFluidImageEditorState
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ink.FluidInkEditor
import dev.antigravity.fluidengine.ink.FluidInkExport
import dev.antigravity.fluidengine.ink.FluidInkLabels
import dev.antigravity.fluidengine.ink.FluidInkSheet
import dev.antigravity.fluidengine.ink.FluidInkSheetLoad
import dev.antigravity.fluidengine.ink.ready
import dev.antigravity.fluidengine.ink.rememberFluidInkImageSheet
import dev.antigravity.fluidengine.ink.rememberFluidInkState
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryFluidAlert
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.viewer.R
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tag stabili per i test dell'editor foto e annotazioni del viewer. */
internal object ViewerEditorTags {
  const val Overlay = "viewer_native_editor_overlay"
  const val Preparing = "viewer_native_editor_preparing"
  const val Saving = "viewer_native_editor_saving"

  /** Wave B (B6): l'avviso che la bozza di Aria applicata e' stata scartata per il secondo piano. */
  const val AriaDraftDropped = "viewer_native_editor_aria_draft_dropped"
}

/**
 * Sovrapposizione a schermo intero sopra il viewer che ospita:
 * - `:engine-editor` (`FluidImageEditor`, completo o `cropOnly` per la rotazione HEIC/RAW di VE-4);
 * - `:engine-ink` (`FluidInkEditor`, diretto da menu o dal tasto «Annota» dentro l'editor via file PNG in `cacheDir/edit/`);
 * - conferma esplicita prima dell'export SDR se la foto sorgente e' in Ultra HDR (gainmap attiva);
 * - R38 · P-32 / P-34: «Modifica con Aria» nella scheda «Seleziona» dell'editor completo ([ViewerAiEditLayer], solo se
 *   [ViewerEditorPort.aiEdit] c'e'). La bozza applicata diventa la base dell'editor (un file in `cacheDir/editor-tmp/`, cancellato alla
 *   chiusura): si salva solo con «Fine», come ogni modifica, e senza ricetta (la base non e' piu' l'originale). Chiudere con una bozza
 *   applicata e non salvata chiede conferma. Wave B (B6): la bozza applicata non resta sul telefono quando l'app va in secondo piano (anche
 *   senza il blocco dell'app; solo il foglio del sì di PampAI aperto da qui non conta) e all'apertura si spazzano gli orfani di un editor
 *   precedente ([sweepAriaEditOrphans]).
 */
@Composable
internal fun ViewerNativeEditorOverlay(
  mediaId: MediaId,
  initialMode: ViewerEditLaunchMode,
  hintUltraHdr: Boolean,
  port: ViewerEditorPort,
  onSaved: (markup: Boolean) -> Unit,
  onFailed: (opening: Boolean) -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  // Wave B (B6): gli orfani di un editor precedente (il risultato di Aria, il passaggio ad «Annota») si cancellano all'apertura; solo i file
  // nati prima di adesso, cosi' quelli di questo editor non si toccano mai.
  val openedAt = remember { System.currentTimeMillis() }
  LaunchedEffect(Unit) {
    withContext(Dispatchers.IO) { sweepAriaEditOrphans(File(context.cacheDir, EDITOR_TMP_DIR), before = openedAt) }
  }

  var prepared by remember(mediaId, initialMode) { mutableStateOf<PreparedEditTarget?>(null) }
  var prepareDone by remember(mediaId, initialMode) { mutableStateOf(false) }

  LaunchedEffect(mediaId, initialMode) {
    val preferOriginal = initialMode != ViewerEditLaunchMode.MARKUP
    when (val result = port.prepare(mediaId, preferOriginalForRecipe = preferOriginal, hintUltraHdr = hintUltraHdr)) {
      is PrepareEditResult.Ready -> {
        prepared = result.target
        prepareDone = true
      }
      PrepareEditResult.Unavailable -> {
        prepareDone = true
        onFailed(true)
      }
    }
  }

  DisposableEffect(prepared) {
    val owned = prepared
    onDispose { owned?.cleanup() }
  }

  val target = prepared
  BackHandler(enabled = target == null && !prepareDone) {
    onCancel()
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .testTag(ViewerEditorTags.Overlay),
  ) {
    if (target == null) {
      if (!prepareDone) {
        EditorBusyOverlay(
          label = stringResource(R.string.viewer_edit_preparing),
          tag = ViewerEditorTags.Preparing,
        )
      }
      return@Box
    }

    var activeMode by remember(target, initialMode) { mutableStateOf(initialMode) }
    // File PNG temporaneo in `cacheDir/editor-tmp/` (cartella dedicata, separata da `ShareCache` `edit/`).
    var handoffPng by remember(target) { mutableStateOf<File?>(null) }
    // Wave B (B6): distinti il salvataggio definitivo (`savingFinal`) dall'esportazione temporanea verso «Annota» (`exportingMarkup`):
    // una revoca o `ON_STOP` durante il passaggio ad «Annota» deve fermare subito l'esportazione e cancellare sia bozza sia PNG.
    var withdrawn by remember(target) { mutableStateOf(false) }
    var savingFinal by remember(target) { mutableStateOf(false) }
    var exportingMarkup by remember(target) { mutableStateOf(false) }
    var markupJob by remember(target) { mutableStateOf<Job?>(null) }
    var aiDropSeq by remember(target) { mutableStateOf(0) }
    val busy = savingFinal || exportingMarkup
    var pendingHdrAction by remember(target) { mutableStateOf<(() -> Unit)?>(null) }
    // R38 · P-32: la bozza di Aria applicata, base dell'editor finche' non si salva (JPEG senza EXIF in `cacheDir/editor-tmp/`). Fuori dal
    // `when`: il passaggio da «Annota» e ritorno la conserva.
    var aiBase by remember(target) { mutableStateOf<File?>(null) }
    var confirmDiscardAi by remember(target) { mutableStateOf(false) }
    val aiPort = remember(port) { runCatching { port.aiEdit() }.getOrNull() }
    // Wave B (B6): il foglio del sì di PampAI aperto dal layer di Aria (il suo secondo piano e' nostro) e l'avviso della bozza scartata.
    var aiConsentOpen by remember(target) { mutableStateOf(false) }
    var aiDraftDropped by remember(target) { mutableStateOf(false) }

    DisposableEffect(handoffPng) {
      val owned = handoffPng
      if (owned != null) ActiveAriaEditFiles.track(owned)
      onDispose {
        owned?.let {
          runCatching { it.delete() }
          ActiveAriaEditFiles.untrack(it)
        }
      }
    }

    DisposableEffect(aiBase) {
      val owned = aiBase
      if (owned != null) ActiveAriaEditFiles.track(owned)
      onDispose {
        owned?.let {
          runCatching { it.delete() }
          ActiveAriaEditFiles.untrack(it)
        }
      }
    }

    // Wave B (B6): la bozza di Aria applicata si cancella, con il passaggio ad «Annota» che la contiene (anche se l'esportazione temporanea e'
    // in corso), e l'editor torna alla foto di partenza. Subito, non al prossimo disegno: con l'app ferma la composizione non riparte finche' non
    // si torna. Dopo «Fine» anche il writer deve sapere che la base e' stata ritirata.
    fun dropAppliedAiDraft() {
      val applied = aiBase ?: return
      if (savingFinal) target.revokePublication()
      pendingHdrAction = null
      aiDropSeq++
      markupJob?.cancel()
      markupJob = null
      exportingMarkup = false
      handoffPng?.let { handoff ->
        runCatching { handoff.delete() }
        ActiveAriaEditFiles.untrack(handoff)
        handoffPng = null
        if (activeMode == ViewerEditLaunchMode.MARKUP) activeMode = ViewerEditLaunchMode.FULL
      }
      runCatching { applied.delete() }
      ActiveAriaEditFiles.untrack(applied)
      aiBase = null
      confirmDiscardAi = false
      aiDraftDropped = true
    }

    // Wave B (B6): con l'app in secondo piano (anche senza il blocco dell'app) la bozza applicata non resta sul telefono; non per il foglio del sì
    // aperto da qui.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
      if (!aiConsentOpen) dropAppliedAiDraft()
    }

    // Wave B (B6): ne' quando la foto non si puo' piu' modificare con Aria con l'app davanti (nascosta, app bloccata, ponte revocato). Un avviso
    // che si rompe vale una revoca.
    LaunchedEffect(aiBase, aiPort) {
      val applied = aiBase ?: return@LaunchedEffect
      val revocations = aiPort ?: return@LaunchedEffect
      val revoked = try {
        revocations.appliedRevocations(mediaId).firstOrNull() != null
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        true
      }
      if (revoked && aiBase === applied) dropAppliedAiDraft()
    }

    fun confirmIfUltraHdr(runSave: () -> Unit) {
      if (target.isUltraHdr) {
        pendingHdrAction = runSave
      } else {
        runSave()
      }
    }

    when (activeMode) {
      ViewerEditLaunchMode.FULL, ViewerEditLaunchMode.CROP_ONLY -> {
        val source = remember(target, aiBase) {
          aiBase?.let { FluidEditorSource.uri(Uri.fromFile(it)) }
            ?: target.sourceUri?.let(FluidEditorSource::uri)
            ?: target.fallbackBitmap?.let(FluidEditorSource::bitmap)
        }
        if (source == null) {
          LaunchedEffect(target) { onFailed(true) }
          return@Box
        }
        // Wave A2 (R37, E-109): una foto gia' modificata si riapre **dalla ricetta salvata** (`resume`), ma la partenza resta la foto com'e'
        // (`initial = Original`): `hasChanges` e' vero (la ricetta non e' l'originale), «Ripristina originale» riporta davvero all'originale e
        // «Annulla» chiede conferma prima di buttare la ricetta ripresa. Prima la ricetta faceva da partenza: «Ripristina originale» tornava alla
        // ricetta stessa e l'editor diceva "nessuna modifica".
        // La ricetta salvata vale per l'originale: sulla bozza di Aria (che la contiene gia', resa) si riparte da zero.
        val resumeEdit = remember(target, aiBase) { if (aiBase != null) null else target.savedRecipe?.let(FluidImageEdit::decode) }
        val editorState = if (activeMode == ViewerEditLaunchMode.CROP_ONLY) {
          rememberFluidImageCropperState(source = source, initial = FluidImageEdit.Original, resume = resumeEdit)
        } else {
          rememberFluidImageEditorState(source = source, initial = FluidImageEdit.Original, resume = resumeEdit)
        }

        val onMarkupAction: (() -> Unit)? = if (activeMode == ViewerEditLaunchMode.FULL) {
          {
            if (!busy) {
              exportingMarkup = true
              val dropAtStart = aiDropSeq
              val baseAtStart = aiBase
              val launched = scope.launch {
                val editDir = File(context.cacheDir, EDITOR_TMP_DIR).apply { mkdirs() }
                val tempPng = File.createTempFile(MARKUP_HANDOFF_PREFIX, ".png", editDir)
                ActiveAriaEditFiles.track(tempPng)
                try {
                  withContext(Dispatchers.IO) {
                    editorState.export(
                      target = tempPng,
                      format = FluidImageExport.Format.Png,
                      keepLocation = true,
                    )
                  }
                  // Wave B (B6): se la bozza e' stata revocata o scartata durante l'esportazione verso «Annota», il PNG derivato si elimina
                  // subito e non si entra in «Annota».
                  if (aiDropSeq != dropAtStart || aiBase !== baseAtStart) {
                    runCatching { tempPng.delete() }
                    ActiveAriaEditFiles.untrack(tempPng)
                    return@launch
                  }
                  handoffPng?.let { old ->
                    runCatching { old.delete() }
                    ActiveAriaEditFiles.untrack(old)
                  }
                  handoffPng = tempPng
                  activeMode = ViewerEditLaunchMode.MARKUP
                } catch (e: CancellationException) {
                  runCatching { tempPng.delete() }
                  ActiveAriaEditFiles.untrack(tempPng)
                  throw e
                } catch (_: Exception) {
                  runCatching { tempPng.delete() }
                  ActiveAriaEditFiles.untrack(tempPng)
                  // Wave B (B6): se `aiBase` e' stata cancellata da `dropAppliedAiDraft()` mentre `export` la leggeva su IO,
                  // non chiudiamo l'editor con errore: l'editor resta sulla foto di partenza con l'avviso `AriaDraftDropped`.
                  if (aiDropSeq == dropAtStart && aiBase === baseAtStart) onFailed(false)
                } finally {
                  exportingMarkup = false
                  markupJob = null
                }
              }
              markupJob = launched
            }
          }
        } else {
          null
        }

        FluidImageEditor(
          state = editorState,
          onCancel = {
            if (!busy) {
              // Con modifiche in piu' l'editor ha gia' chiesto «Annulla modifiche»; senza, la bozza di Aria si perderebbe in silenzio.
              if (aiBase != null && !editorState.hasChanges) confirmDiscardAi = true else onCancel()
            }
          },
          onDone = { edit ->
            if (busy) return@FluidImageEditor
            if (edit == FluidImageEdit.Original && target.savedRecipe == null && aiBase == null) {
              onCancel()
              return@FluidImageEditor
            }
            confirmIfUltraHdr {
              savingFinal = true
              scope.launch {
                val editDir = File(context.cacheDir, EDITOR_TMP_DIR).apply { mkdirs() }
                val ext = if (target.preferPng) ".png" else ".jpg"
                val outFile = File.createTempFile("fluid-edit-out-", ext, editDir)
                try {
                  val fmt = if (target.preferPng) FluidImageExport.Format.Png else FluidImageExport.Format.jpeg()
                  val exported = withContext(Dispatchers.IO) {
                    editorState.export(target = outFile, format = fmt, keepLocation = true)
                  }
                  val saved = port.saveEdited(
                    target = target,
                    exportedFile = outFile,
                    mimeType = exported.mimeType,
                    // A1: persiste la ricetta SOLO quando la base aperta e' davvero l'`ORIGINAL` (mai sulla bozza di Aria: P-32).
                    editRecipe = if (target.baseIsOriginal && aiBase == null) edit.encode() else null,
                    widthPx = exported.width,
                    heightPx = exported.height,
                  )
                  when (saved) {
                    is SaveEditResult.Saved -> onSaved(false)
                    SaveEditResult.Withdrawn -> withdrawn = true
                    SaveEditResult.Failed -> onFailed(false)
                  }
                } catch (e: CancellationException) {
                  outFile.delete()
                  throw e
                } catch (_: Exception) {
                  outFile.delete()
                  onFailed(false)
                } finally {
                  savingFinal = false
                }
              }
            }
          },
          strings = FluidImageEditorStrings.of(FluidLanguage.Italian),
          onMarkup = onMarkupAction,
          modifier = Modifier.fillMaxSize(),
        )

        if (activeMode == ViewerEditLaunchMode.FULL && aiPort != null) {
          ViewerAiEditLayer(
            mediaId = mediaId,
            port = aiPort,
            editorState = editorState,
            enabled = !busy,
            onApply = { file ->
              ActiveAriaEditFiles.track(file)
              aiBase = file
            },
            onConsentSheet = { open -> aiConsentOpen = open },
          )
        }
      }

      ViewerEditLaunchMode.MARKUP -> {
        val inkState = rememberFluidInkState()
        val markupUri: Uri? = remember(handoffPng, target) {
          handoffPng?.let(Uri::fromFile) ?: target.sourceUri
        }
        val sheetLoad: FluidInkSheetLoad = when {
          markupUri != null -> rememberFluidInkImageSheet(uri = markupUri)
          target.fallbackBitmap != null -> remember(target.fallbackBitmap) {
            FluidInkSheet.image(target.fallbackBitmap.asImageBitmap()).ready()
          }
          else -> remember { FluidInkSheetLoad.Failed(IllegalStateException("Sorgente non disponibile")) }
        }

        FluidInkEditor(
          state = inkState,
          sheet = sheetLoad,
          onCancel = {
            if (busy) return@FluidInkEditor
            if (handoffPng != null) {
              // Ritorno pulito all'editor se si era passati dal tasto «Annota».
              handoffPng?.let { old ->
                runCatching { old.delete() }
                ActiveAriaEditFiles.untrack(old)
              }
              handoffPng = null
              activeMode = ViewerEditLaunchMode.FULL
            } else {
              onCancel()
            }
          },
          onDone = {
            if (busy) return@FluidInkEditor
            val ready = (sheetLoad as? FluidInkSheetLoad.Ready)?.sheet ?: return@FluidInkEditor
            if (inkState.isEmpty && handoffPng == null) {
              onCancel()
              return@FluidInkEditor
            }
            confirmIfUltraHdr {
              savingFinal = true
              scope.launch {
                val editDir = File(context.cacheDir, EDITOR_TMP_DIR).apply { mkdirs() }
                val usePng = target.preferPng
                val outFile = File.createTempFile("fluid-ink-out-", if (usePng) ".png" else ".jpg", editDir)
                try {
                  val compress = if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                  // Passiamo il tetto di memoria del dispositivo (12/24/50 MP) per evitare picchi di 200 MB su dispositivi con poca RAM.
                  val maxPixels = FluidImageExport.defaultMaxPixels(context)
                    .coerceAtMost(FluidInkExport.MaxPixels.toLong())
                    .toInt()
                  val exported = withContext(Dispatchers.IO) {
                    FileOutputStream(outFile).use { stream ->
                      FluidInkExport.image(
                        context = context,
                        sheet = ready,
                        strokes = inkState.strokes,
                        output = stream,
                        format = compress,
                        quality = 95,
                        maxPixels = maxPixels,
                      )
                    }
                  }
                  val saved = port.saveEdited(
                    target = target,
                    exportedFile = outFile,
                    mimeType = exported.mimeType,
                    editRecipe = null,
                    widthPx = exported.width,
                    heightPx = exported.height,
                  )
                  when (saved) {
                    is SaveEditResult.Saved -> onSaved(true)
                    SaveEditResult.Withdrawn -> withdrawn = true
                    SaveEditResult.Failed -> onFailed(false)
                  }
                } catch (e: CancellationException) {
                  outFile.delete()
                  throw e
                } catch (_: Exception) {
                  outFile.delete()
                  onFailed(false)
                } finally {
                  savingFinal = false
                }
              }
            }
          },
          title = stringResource(R.string.viewer_markup_title),
          labels = FluidInkLabels.of(FluidLanguage.Italian),
          busy = busy,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }

    if (busy) {
      EditorBusyOverlay(
        label = stringResource(R.string.viewer_edit_saving),
        tag = ViewerEditorTags.Saving,
        blockBack = true,
      )
    }

    if (confirmDiscardAi) {
      GalleryFluidAlert(
        onDismissRequest = { confirmDiscardAi = false },
        title = stringResource(R.string.viewer_aria_edit_discard_title),
        message = stringResource(R.string.viewer_aria_edit_discard_body),
        actions = listOf(
          FluidAlertAction(
            label = stringResource(R.string.viewer_aria_edit_keep),
            onClick = { confirmDiscardAi = false },
          ),
          FluidAlertAction(
            label = stringResource(R.string.viewer_aria_edit_discard_confirm),
            emphasis = FluidAlertAction.Emphasis.Destructive,
            onClick = {
              confirmDiscardAi = false
              onCancel()
            },
          ),
        ),
      )
    }

    if (withdrawn) {
      GalleryFluidAlert(
        onDismissRequest = { withdrawn = false },
        title = stringResource(R.string.viewer_edit_withdrawn_title),
        message = stringResource(R.string.viewer_edit_withdrawn_message),
        actions = listOf(
          FluidAlertAction(
            label = stringResource(R.string.viewer_aria_edit_ok),
            emphasis = FluidAlertAction.Emphasis.Preferred,
            onClick = { withdrawn = false },
          ),
        ),
      )
    }

    if (aiDraftDropped) {
      GalleryFluidAlert(
        onDismissRequest = { aiDraftDropped = false },
        title = stringResource(R.string.viewer_aria_edit_draft_dropped_title),
        message = stringResource(R.string.viewer_aria_edit_draft_dropped_body),
        modifier = Modifier.testTag(ViewerEditorTags.AriaDraftDropped),
        actions = listOf(
          FluidAlertAction(
            label = stringResource(R.string.viewer_aria_edit_ok),
            emphasis = FluidAlertAction.Emphasis.Preferred,
            onClick = { aiDraftDropped = false },
          ),
        ),
      )
    }

    if (pendingHdrAction != null) {
      // C439: l'involucro marca la vista del dialogo per l'accessibilita' quando apre una finestra a se'.
      GalleryFluidAlert(
        onDismissRequest = { pendingHdrAction = null },
        title = stringResource(R.string.viewer_edit_hdr_title),
        message = stringResource(R.string.viewer_edit_hdr_body),
        actions = listOf(
          FluidAlertAction(
            label = stringResource(R.string.viewer_edit_hdr_cancel),
            onClick = { pendingHdrAction = null },
          ),
          FluidAlertAction(
            label = stringResource(R.string.viewer_edit_hdr_confirm),
            emphasis = FluidAlertAction.Emphasis.Preferred,
            onClick = {
              val action = pendingHdrAction
              pendingHdrAction = null
              action?.invoke()
            },
          ),
        ),
      )
    }
  }
}

@Composable
private fun EditorBusyOverlay(label: String, tag: String, blockBack: Boolean = false) {
  // Registrato qui (dopo `FluidImageEditor`/`FluidInkEditor`) cosi' vince sul `FluidBackHandler` interno durante il salvataggio.
  if (blockBack) {
    BackHandler(enabled = true) { /* salvataggio in corso: ignora Indietro */ }
  }
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
      // A2: consuma tutti i tocchi per impedire di premere «Scarta» o altri comandi durante preparazione/salvataggio.
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
          }
        }
      }
      .semantics(mergeDescendants = true) {}
      .testTag(tag),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.padding(24.dp),
    ) {
      FluidSpinner(size = 32.dp)
      Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

private const val EDITOR_TMP_DIR = "editor-tmp"
