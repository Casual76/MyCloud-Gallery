package dev.pampa.mycloudgallery.feature.library.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import dev.antigravity.fluidengine.ui.fluid.FluidFilter
import dev.antigravity.fluidengine.ui.fluid.FluidFilterChips
import dev.antigravity.fluidengine.ui.fluid.FluidFilterMode
import dev.antigravity.fluidengine.ui.fluid.FluidFilterSelection
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.toolbar.FluidToolbarPriority
import dev.pampa.mycloudgallery.core.designsystem.design.galleryChromeTag
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter

/**
 * La barra dei filtri rapidi della Libreria (Wave B1, F6B del Fluid Engine 4.0 R38): la fila di pillole di vetro dell'engine
 * ([FluidFilterChips]) con gli stessi filtri, nello stesso ordine e con gli stessi nomi del menu della vista ([QuickFilters],
 * [filterLabel]), una sola scelta per volta ([FluidFilterMode.Single]: i filtri sono ambiti esclusivi).
 *
 * **Compare solo a filtro attivo** (chi la posa decide quando, vedi [libraryFilterChipsShown]): a Libreria intera la griglia resta
 * com'era (G2, «niente segmenti sopra la pillola»), e i filtri si scelgono dal menu della vista. Ristretta la griglia, la barra dice
 * quale filtro e' acceso e porta a un tocco gli altri e «Tutto», che la richiude. Se le pillole non stanno nella larghezza (testo
 * grande, telefono stretto) l'engine raccoglie le ultime in un tasto di vetro che apre il menu dal proprio vetro; «Tutto» e il filtro
 * acceso restano nella fila (priorita' alta).
 *
 * Il vetro delle pillole rifrange il fondale della pagina ([backdrop]): la griglia che ci scorre sotto. TalkBack: ogni pillola e' un
 * pulsante con lo stato «selezionato», la fila un gruppo di scelte, ogni bersaglio almeno 48 × 48 dp (tutto dell'engine).
 */
@Composable
internal fun LibraryFilterChips(
  active: LibraryFilter,
  onChoose: (LibraryFilter) -> Unit,
  backdrop: GlassBackdropState,
  modifier: Modifier = Modifier,
) {
  val labels = QuickFilters.map { filterLabel(it) }
  val filters = remember(active, labels) { libraryFilterPills(active, labels) }
  val selection = remember(active) { FluidFilterSelection.of(active.code) }
  val choose by rememberUpdatedState(onChoose)
  CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
    FluidFilterChips(
      filters = filters,
      selection = selection,
      onChange = { next -> libraryFilterOf(next, active)?.let { choose(it) } },
      mode = FluidFilterMode.Single,
      modifier = modifier.galleryChromeTag(LibraryFilterChipsTag),
    )
  }
}

/** La barra si mostra solo a filtro attivo, con la griglia piena (senza permesso, senza ricerca, fuori dalla selezione). */
internal fun libraryFilterChipsShown(
  filter: LibraryFilter,
  hasTimeline: Boolean,
  permission: Boolean,
  empty: Boolean,
  searching: Boolean,
  selecting: Boolean,
): Boolean = filter != LibraryFilter.ALL && hasTimeline && !permission && !empty && !searching && !selecting

/** Le pillole: i filtri rapidi in ordine, con «Tutto» e il filtro acceso che non lasciano mai la fila. */
internal fun libraryFilterPills(active: LibraryFilter, labels: List<String>): List<FluidFilter> =
  QuickFilters.mapIndexed { index, filter ->
    FluidFilter(
      id = filter.code,
      label = labels[index],
      priority = if (filter == LibraryFilter.ALL || filter == active) FluidToolbarPriority.High else FluidToolbarPriority.Automatic,
    )
  }

/** Il filtro della selezione nuova, o null se non cambia niente (la pillola gia' accesa toccata di nuovo). */
internal fun libraryFilterOf(selection: FluidFilterSelection, active: LibraryFilter): LibraryFilter? {
  val code = selection.selected.firstOrNull() ?: return null
  val filter = QuickFilters.firstOrNull { it.code == code } ?: return null
  return filter.takeIf { it != active }
}

/** Il nome della barra per i test e per gli strumenti di misura (`galleryChromeTag`). */
internal const val LibraryFilterChipsTag = "filtri"
