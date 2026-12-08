package dev.pampa.mycloudgallery.feature.library.utility

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabsSize
import dev.pampa.mycloudgallery.feature.library.R

// Fase 7, P8 -> Fluid Engine 4.0 R35 (`F8.135`): le due schede dei Doppioni ("Identici" e "Simili") usano
// `FluidGlassTabs` in taglia `Large`: larghezza naturale sul contenuto, pillola/lente in vetro liquido con
// scorrimento sicuro al 200% di scala testo e in RTL, e bersaglio di tocco >= 48 dp.

@Composable
internal fun DuplicatesTabs(selected: DuplicatesTab, onSelect: (DuplicatesTab) -> Unit, modifier: Modifier = Modifier) {
  val labels = DuplicatesTab.entries.associateWith { stringResource(it.labelRes) }
  Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    FluidGlassTabs(
      options = DuplicatesTab.entries,
      selected = selected,
      onSelect = onSelect,
      size = FluidGlassTabsSize.Large,
      label = { labels.getValue(it) },
    )
  }
}

internal val DuplicatesTab.labelRes: Int
  get() = when (this) {
    DuplicatesTab.IDENTICAL -> R.string.duplicates_tab_identical
    DuplicatesTab.SIMILAR -> R.string.duplicates_tab_similar
  }
