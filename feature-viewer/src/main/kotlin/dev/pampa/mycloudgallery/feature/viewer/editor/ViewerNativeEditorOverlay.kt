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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tag stabili per i test dell'editor foto e annotazioni del viewer. */
internal object ViewerEditorTags {
  const val Overlay = "viewer_native_editor_overlay"
  const val Preparing = "viewer_native_editor_preparing"
  const val Saving = "viewer_native_editor_saving"
}

/**
 * Sovrapposizione a schermo intero sopra il viewer che ospita:
 * - `:engine-editor` (`FluidImageEditor`, completo o `cropOnly` per la rotazione HEIC/RAW di VE-4);
 * - `:engine-ink` (`FluidInkEditor`, diretto da menu o dal tasto «Annota» dentro l'editor via file PNG in `cacheDir/edit/`);
 * - conferma esplicita prima dell'export SDR se la foto sorgente e' in Ultra HDR (gainmap attiva).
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
    var saving by remember(target) { mutableStateOf(false) }
    var pendingHdrAction by remember(target) { mutableStateOf<(() -> Unit)?>(null) }

    DisposableEffect(handoffPng) {
      val owned = handoffPng
      onDispose { owned?.delete() }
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
        val source = remember(target) {
          target.sourceUri?.let(FluidEditorSource::uri)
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
        val resumeEdit = remember(target) { target.savedRecipe?.let(FluidImageEdit::decode) }
        val editorState = if (activeMode == ViewerEditLaunchMode.CROP_ONLY) {
          rememberFluidImageCropperState(source = source, initial = FluidImageEdit.Original, resume = resumeEdit)
        } else {
          rememberFluidImageEditorState(source = source, initial = FluidImageEdit.Original, resume = resumeEdit)
        }

        val onMarkupAction: (() -> Unit)? = if (activeMode == ViewerEditLaunchMode.FULL) {
          {
            if (!saving) {
              saving = true
              scope.launch {
                val editDir = File(context.cacheDir, EDITOR_TMP_DIR).apply { mkdirs() }
                val tempPng = File.createTempFile("markup-handoff-", ".png", editDir)
                try {
                  withContext(Dispatchers.IO) {
                    editorState.export(
                      target = tempPng,
                      format = FluidImageExport.Format.Png,
                      keepLocation = true,
                    )
                  }
                  handoffPng?.delete()
                  handoffPng = tempPng
                  activeMode = ViewerEditLaunchMode.MARKUP
                } catch (e: CancellationException) {
                  tempPng.delete()
                  throw e
                } catch (_: Exception) {
                  tempPng.delete()
                  onFailed(false)
                } finally {
                  saving = false
                }
              }
            }
          }
        } else {
          null
        }

        FluidImageEditor(
          state = editorState,
          onCancel = { if (!saving) onCancel() },
          onDone = { edit ->
            if (saving) return@FluidImageEditor
            if (edit == FluidImageEdit.Original && target.savedRecipe == null) {
              onCancel()
              return@FluidImageEditor
            }
            confirmIfUltraHdr {
              saving = true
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
                    // A1: persiste la ricetta SOLO quando la base aperta e' davvero l'`ORIGINAL`.
                    editRecipe = if (target.baseIsOriginal) edit.encode() else null,
                    widthPx = exported.width,
                    heightPx = exported.height,
                  )
                  when (saved) {
                    is SaveEditResult.Saved -> onSaved(false)
                    SaveEditResult.Failed -> onFailed(false)
                  }
                } catch (e: CancellationException) {
                  outFile.delete()
                  throw e
                } catch (_: Exception) {
                  outFile.delete()
                  onFailed(false)
                } finally {
                  saving = false
                }
              }
            }
          },
          strings = FluidImageEditorStrings.of(FluidLanguage.Italian),
          onMarkup = onMarkupAction,
          modifier = Modifier.fillMaxSize(),
        )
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
            if (saving) return@FluidInkEditor
            if (handoffPng != null) {
              // Ritorno pulito all'editor se si era passati dal tasto «Annota».
              handoffPng?.delete()
              handoffPng = null
              activeMode = ViewerEditLaunchMode.FULL
            } else {
              onCancel()
            }
          },
          onDone = {
            if (saving) return@FluidInkEditor
            val ready = (sheetLoad as? FluidInkSheetLoad.Ready)?.sheet ?: return@FluidInkEditor
            if (inkState.isEmpty && handoffPng == null) {
              onCancel()
              return@FluidInkEditor
            }
            confirmIfUltraHdr {
              saving = true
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
                    SaveEditResult.Failed -> onFailed(false)
                  }
                } catch (e: CancellationException) {
                  outFile.delete()
                  throw e
                } catch (_: Exception) {
                  outFile.delete()
                  onFailed(false)
                } finally {
                  saving = false
                }
              }
            }
          },
          title = stringResource(R.string.viewer_markup_title),
          labels = FluidInkLabels.of(FluidLanguage.Italian),
          busy = saving,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }

    if (saving) {
      EditorBusyOverlay(
        label = stringResource(R.string.viewer_edit_saving),
        tag = ViewerEditorTags.Saving,
        blockBack = true,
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
