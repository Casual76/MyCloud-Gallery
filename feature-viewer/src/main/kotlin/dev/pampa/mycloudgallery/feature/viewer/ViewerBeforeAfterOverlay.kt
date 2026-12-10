package dev.pampa.mycloudgallery.feature.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidBeforeAfter
import dev.antigravity.fluidengine.ui.fluid.FluidBeforeAfterLabels
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeIconButton
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons

// CONFRONTO ORIGINALE / ATTUALE (`FluidBeforeAfter`, F8.15; Fase 2 Blocco 2E): attivato da «Vedi originale»
// nel menu ⋮ quando il media ha almeno due versioni e l'originale non e' quella corrente. Blocca il pager sotto,
// carica la versione originale attraverso `services.images` e chiude con Indietro o con il tasto in alto a sinistra.

private sealed interface CompareImageLoad {
  data object Loading : CompareImageLoad
  data class Ready(val bitmap: ImageBitmap) : CompareImageLoad
  data object Unavailable : CompareImageLoad
}

@Composable
internal fun ViewerBeforeAfterOverlay(
  currentId: MediaId,
  currentBitmap: ImageBitmap?,
  currentRef: MediaRef?,
  originalRef: MediaRef?,
  lookedUp: Boolean,
  services: ViewerServices,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BackHandler(onBack = onClose)
  val resources = LocalResources.current
  val labels = remember(resources) {
    FluidBeforeAfterLabels(
      before = resources.getString(R.string.viewer_compare_original),
      after = resources.getString(R.string.viewer_compare_current),
      divider = resources.getString(R.string.viewer_compare_divider),
      state = { percent -> resources.getString(R.string.viewer_compare_state, percent) },
    )
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.scrim)
      // Assorbe i tocchi: sotto c'e' il viewer, che non deve reagire durante il confronto.
      .pointerInput(Unit) {}
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    // Il tasto di chiusura sta in una fascia dedicata sopra la tendina: nessuna sovrapposizione con la capsula «ORIGINALE».
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
      GalleryChromeIconButton(
        icon = FluidIcons.Close,
        contentDescription = stringResource(R.string.viewer_compare_close),
        onClick = onClose,
        modifier = Modifier.align(Alignment.CenterStart),
      )
    }

    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val screen = IntSize(constraints.maxWidth.coerceAtLeast(1), constraints.maxHeight.coerceAtLeast(1))
      val originalLoad by produceState<CompareImageLoad>(
        initialValue = CompareImageLoad.Loading,
        originalRef,
        lookedUp,
        screen,
        services.images,
      ) {
        if (!lookedUp) {
          value = CompareImageLoad.Loading
          return@produceState
        }
        val ref = originalRef
        if (ref == null) {
          value = CompareImageLoad.Unavailable
          return@produceState
        }
        services.images.state(ref, screen).collect { img ->
          when (img) {
            is ViewerImageState.Sharp -> value = CompareImageLoad.Ready(img.bitmap)
            is ViewerImageState.Preview -> if (value !is CompareImageLoad.Ready) value = CompareImageLoad.Ready(img.bitmap)
            is ViewerImageState.Loading -> Unit
            is ViewerImageState.Unavailable, is ViewerImageState.Failed ->
              if (value !is CompareImageLoad.Ready) value = CompareImageLoad.Unavailable
          }
        }
      }

      val currentLoad by produceState<CompareImageLoad>(
        initialValue = currentBitmap?.let(CompareImageLoad::Ready) ?: CompareImageLoad.Loading,
        currentId,
        currentBitmap,
        currentRef,
        screen,
        services.images,
      ) {
        if (currentBitmap != null) {
          value = CompareImageLoad.Ready(currentBitmap)
          return@produceState
        }
        val ref = currentRef
        if (ref == null) {
          value = CompareImageLoad.Unavailable
          return@produceState
        }
        services.images.state(ref, screen).collect { img ->
          when (img) {
            is ViewerImageState.Sharp -> value = CompareImageLoad.Ready(img.bitmap)
            is ViewerImageState.Preview -> if (value !is CompareImageLoad.Ready) value = CompareImageLoad.Ready(img.bitmap)
            is ViewerImageState.Loading -> Unit
            is ViewerImageState.Unavailable, is ViewerImageState.Failed ->
              if (value !is CompareImageLoad.Ready) value = CompareImageLoad.Unavailable
          }
        }
      }

      val beforeBitmap = (originalLoad as? CompareImageLoad.Ready)?.bitmap
      val afterBitmap = (currentLoad as? CompareImageLoad.Ready)?.bitmap ?: currentBitmap

      when {
        beforeBitmap != null && afterBitmap != null -> {
          FluidBeforeAfter(
            before = {
              Image(
                bitmap = beforeBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize(),
              )
            },
            after = {
              Image(
                bitmap = afterBitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize(),
              )
            },
            labels = labels,
            modifier = Modifier.fillMaxSize().testTag(ViewerTags.BeforeAfter),
          )
        }
        originalLoad is CompareImageLoad.Unavailable || (lookedUp && originalRef == null) -> {
          Text(
            text = stringResource(R.string.viewer_compare_unavailable),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center).padding(24.dp),
          )
        }
        currentLoad is CompareImageLoad.Unavailable -> {
          Text(
            text = stringResource(R.string.viewer_compare_current_unavailable),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center).padding(24.dp),
          )
        }
        else -> {
          Text(
            text = stringResource(R.string.viewer_compare_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center).padding(24.dp),
          )
        }
      }
    }
  }
}
