package dev.pampa.mycloudgallery.albums

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.antigravity.fluidengine.editor.FluidCropAspect
import dev.antigravity.fluidengine.editor.FluidEditorSource
import dev.antigravity.fluidengine.editor.FluidImageEditor
import dev.antigravity.fluidengine.editor.FluidImageEditorStrings
import dev.antigravity.fluidengine.editor.rememberFluidImageCropperState
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryDialog
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.editor.AppViewerEditor
import dev.pampa.mycloudgallery.feature.viewer.editor.PrepareEditResult
import dev.pampa.mycloudgallery.feature.viewer.editor.PreparedEditTarget
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerEditorPort
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** Richiesta di ritaglio copertina album (`cropOnly = true`, Fase 4 R35). */
class CoverCropRequest(
  val albumId: AlbumId,
  val mediaId: MediaId,
  val onConfirm: () -> Unit,
)

/**
 * Sovrapposizione modale a schermo intero (`Dialog`) che apre `:engine-editor` in modalita' `cropOnly = true`
 * (`rememberFluidImageCropperState`) per inquadrare la copertina di un album prima di salvarla.
 *
 * Il `Dialog` a schermo intero:
 * - sta sempre sopra `FluidNavHost`;
 * - isola automaticamente TalkBack dal contenuto sottostante;
 * - intercetta Indietro durante la preparazione (chiude solo il ritaglio) e lo blocca durante il salvataggio;
 * - impedisce ai tocchi di passare sotto durante spinner e salvataggio.
 */
@Composable
internal fun AlbumCoverCropOverlay(
  request: CoverCropRequest,
  editorPort: ViewerEditorPort,
  store: AlbumCoverCropStore,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scope = rememberCoroutineScope()
  var prepared by remember(request) { mutableStateOf<PreparedEditTarget?>(null) }
  var saving by remember(request) { mutableStateOf(false) }

  LaunchedEffect(request) {
    val res = if (editorPort is AppViewerEditor) {
      editorPort.prepareForCoverCrop(request.mediaId)
    } else {
      editorPort.prepare(request.mediaId, preferOriginalForRecipe = false, hintUltraHdr = false)
    }
    when (res) {
      is PrepareEditResult.Ready -> prepared = res.target
      PrepareEditResult.Unavailable -> {
        // Se il file non e' localmente apribile (es. video o solo-NAS RAW non scaricato), imposta comunque la copertina senza bloccare.
        request.onConfirm()
        onDismiss()
      }
    }
  }

  DisposableEffect(prepared) {
    val owned = prepared
    onDispose { owned?.cleanup() }
  }

  GalleryDialog(
    onDismissRequest = { if (!saving) onDismiss() },
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      decorFitsSystemWindows = false,
      dismissOnClickOutside = false,
      dismissOnBackPress = !saving,
    ),
  ) {
    Box(
      modifier = modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background),
    ) {
      val target = prepared
      if (target == null) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
              awaitPointerEventScope {
                while (true) {
                  awaitPointerEvent().changes.forEach { it.consume() }
                }
              }
            }
            .semantics(mergeDescendants = true) {},
          contentAlignment = Alignment.Center,
        ) {
          FluidSpinner(size = 32.dp)
        }
        return@GalleryDialog
      }

      val source = remember(target) {
        target.sourceUri?.let(FluidEditorSource::uri)
          ?: target.fallbackBitmap?.let(FluidEditorSource::bitmap)
      }
      if (source == null) {
        LaunchedEffect(target) {
          request.onConfirm()
          onDismiss()
        }
        return@GalleryDialog
      }

      val cropState = rememberFluidImageCropperState(source = source)
      val aspects = remember {
        listOf(FluidCropAspect.Square) + FluidCropAspect.Presets.filter { it != FluidCropAspect.Square }
      }

      FluidImageEditor(
        state = cropState,
        onCancel = { if (!saving) onDismiss() },
        onDone = {
          if (saving) return@FluidImageEditor
          saving = true
          scope.launch {
            var rendered: android.graphics.Bitmap? = null
            try {
              rendered = cropState.render(maxSide = COVER_CROP_MAX_SIDE)
              store.save(request.albumId, request.mediaId, rendered)
              request.onConfirm()
              onDismiss()
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              request.onConfirm()
              onDismiss()
            } finally {
              rendered?.recycle()
              saving = false
            }
          }
        },
        strings = FluidImageEditorStrings.of(FluidLanguage.Italian),
        aspects = aspects,
        modifier = Modifier.fillMaxSize(),
      )

      if (saving) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
            .pointerInput(Unit) {
              awaitPointerEventScope {
                while (true) {
                  awaitPointerEvent().changes.forEach { it.consume() }
                }
              }
            }
            .semantics(mergeDescendants = true) {},
          contentAlignment = Alignment.Center,
        ) {
          FluidSpinner(size = 32.dp)
        }
      }
    }
  }
}

private const val COVER_CROP_MAX_SIDE = 512
