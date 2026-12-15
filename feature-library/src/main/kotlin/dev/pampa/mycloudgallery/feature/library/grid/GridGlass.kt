package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import dev.antigravity.fluidengine.ui.fluid.FluidGlassQuality
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassQuality
import dev.antigravity.fluidengine.ui.fluid.fluidGlassQualityScrollConnection
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassQuality
import dev.antigravity.fluidengine.ui.theme.LocalRouteMotionSignals

/**
 * Wave A1 (120 Hz): il vetro delle pagine a griglia (Libreria, Raccolte, Nascosti, Eliminati di recente, Duplicati) segue la
 * velocita' della pagina e smette di registrare il corpo quando nessuno lo guarda muoversi.
 *
 *  - [quality] e' il livello di qualita' dell'engine (R38): quello in scope se la pagina ne ha uno, altrimenti uno suo, col tetto
 *    del movimento fra pagine come in `FluidScreen`. [ProvideGridGlass] lo mette in scope per tutto il vetro della pagina;
 *  - [scroll] va sul corpo scorrevole (`Modifier.nestedScroll`): trascinamento, inerzia e overscroll abbassano la lente durante
 *    il movimento, la tinta (la leggibilita') resta intera;
 *  - [frozen] va a `glassBackdropSource(backdrop, frozen = glass.frozen)`: durante lo scorrimento rapido con lo scrubber, il pinch
 *    fra i livelli o un pannello davanti (anche mentre esce) il corpo non si ri-registra a ogni fotogramma e il vetro tiene la
 *    cattura che ha. La lambda e' una sola per pagina (l'elemento dell'engine la confronta per identita') e legge lo stato nel
 *    disegno, dove l'engine la chiama.
 */
@Stable
internal class GridGlass(
  val quality: FluidGlassQuality,
  val frozen: () -> Boolean,
) {
  val scroll = fluidGlassQualityScrollConnection(quality)

  /** Il collegamento del corpo scorrevole al livello di qualita', da mettere sul contenitore della griglia. */
  val scrollModifier: Modifier = Modifier.nestedScroll(scroll)
}

/** Se il corpo di una pagina a griglia deve restare fermo per il vetro adesso. Pura: la legge [GridGlass.frozen] nel disegno. */
internal fun gridGlassFrozen(fastScrolling: Boolean, pinching: Boolean, modalOnScreen: Boolean): Boolean =
  fastScrolling || pinching || modalOnScreen

/**
 * Il vetro di una pagina a griglia: [content] riceve il [GridGlass] e gira con il livello di qualita' in scope
 * (`LocalFluidGlassQuality`), cosi' i pannelli, la chrome e lo scrubber della pagina lo leggono senza riceverlo.
 * [grid] e' la griglia del corpo, se c'e' (i Duplicati non ne hanno una).
 */
@Composable
internal fun ProvideGridGlass(grid: MediaGridState?, content: @Composable (GridGlass) -> Unit) {
  val inherited = LocalFluidGlassQuality.current
  val signals by rememberUpdatedState(LocalRouteMotionSignals.current)
  // Sempre ricordato (anche con un livello ereditato): la struttura della composizione non cambia se il genitore cambia idea.
  val own = rememberFluidGlassQuality { signals.glassQuality }
  val quality = inherited ?: own
  val modal by rememberUpdatedState(LocalFluidGlassModalHostState.current)
  val latestGrid by rememberUpdatedState(grid)
  val glass = remember(quality) {
    GridGlass(quality) {
      val shown = latestGrid
      gridGlassFrozen(
        fastScrolling = shown?.fastScrolling == true,
        pinching = shown?.pinching == true,
        modalOnScreen = modal?.isOnScreen == true,
      )
    }
  }
  CompositionLocalProvider(LocalFluidGlassQuality provides quality) { content(glass) }
}
