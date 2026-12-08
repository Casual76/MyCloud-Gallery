package dev.pampa.mycloudgallery.feature.map.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidGlassSheet
import dev.antigravity.fluidengine.ui.fluid.FluidSheetDetent
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.fluidGlassModalObscured
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop

// IL FOGLIO DI VETRO DELLA ZONA SU SCHERMO COMPATTO (Fase 2, Blocco 2E): tre detent (sbirciata, meta', schermo intero),
// con la mappa viva e interattiva sotto fino al detent medio (`undimmedUpTo = Medium`) e lo stato del detent salvato con
// `FluidSheetDetent.Saver` (R6-C3). Su finestra estesa (>= 840 dp) la zona resta nel pannello affiancato `MapPanesLayout`.

/** I tre detent del foglio di vetro della zona su schermo compatto. */
internal object MapZoneSheetDetents {
  /** Frazione sempre inferiore a `FluidSheetDetent.Medium` (52%) anche su finestre orizzontali basse (es. 360 dp). */
  const val PEEK_FRACTION: Float = 0.28f
  val Peek: FluidSheetDetent = FluidSheetDetent.Fraction(PEEK_FRACTION)
  val All: Set<FluidSheetDetent> = setOf(Peek, FluidSheetDetent.Medium, FluidSheetDetent.Large)
}

/** Garantisce un `FluidGlassModalHost` per i fogli della mappa anche in test o anteprime senza `GalleryRoot`. */
@Composable
internal fun MapHost(content: @Composable () -> Unit) {
  if (LocalFluidGlassModalHostState.current != null) {
    content()
    return
  }
  val host = rememberFluidGlassModalHostState()
  val backdrop = rememberGlassBackdrop()
  CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
    Box(modifier = Modifier.fillMaxSize()) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .glassBackdropSource(backdrop)
          .fluidGlassModalObscured(),
      ) {
        content()
      }
      FluidGlassModalHost(state = host, backdrop = backdrop)
    }
  }
}

/** Foglio di vetro 3-detent per la griglia di una zona su schermo compatto (`< 840 dp`). */
@Composable
internal fun MapZoneGlassSheet(
  visible: Boolean,
  selectedDetent: FluidSheetDetent,
  onSelectedDetentChange: (FluidSheetDetent) -> Unit,
  onDismiss: () -> Unit,
  paneTitle: String,
  content: @Composable ColumnScope.() -> Unit,
) {
  FluidGlassSheet(
    visible = visible,
    onDismissRequest = onDismiss,
    detents = MapZoneSheetDetents.All,
    selectedDetent = selectedDetent,
    onSelectedDetentChange = onSelectedDetentChange,
    dragIndicator = true,
    paneTitle = paneTitle,
    undimmedUpTo = FluidSheetDetent.Medium,
    content = content,
  )
}
