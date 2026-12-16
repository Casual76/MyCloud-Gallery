package dev.pampa.mycloudgallery.core.designsystem.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidBarAction
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidMenuOpensOn
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.currentGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.icons.FilterList
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.designsystem.chrome.toContextActions

/** Una scelta del menu della vista: un'etichetta, se e' quella attiva, cosa fa. */
@Immutable
data class GalleryFilterOption(
  val label: String,
  val selected: Boolean,
  val onSelect: () -> Unit,
)

/**
 * Il menu della **vista** della griglia (D4, D16): il filtro rapido ("Tutto", "Video", "Preferiti"...) e lo stile
 * delle celle ("Quadrata", "Proporzioni originali"), un gruppo per scelta, con la spunta sulla voce attiva. In fondo,
 * [trailing] per le voci che non sono scelte (le Impostazioni).
 *
 * Wave B1 (Fluid Engine 4.0 R38): e' l'azione di barra dell'engine che **diventa il suo menu** al tocco
 * (`FluidBarAction(actions = …, opensOn = Tap)`), lo stesso vetro liquido del tasto ⋮ (`GalleryMenuButton`): le bande fra
 * i gruppi, la spunta dell'engine sulla scelta attiva, lo scorrimento se il menu non ci sta. Prima era un pop-up con una
 * superficie piena sotto le voci. Quando un filtro e' attivo ([active]) il tasto porta un punto dell'accento: la griglia
 * sta mostrando meno di tutto, e lo deve dire anche a menu chiuso.
 *
 * Il menu vive nel `FluidGlassModalHost` dello scope: senza, il tocco non apre niente (degradazione, non crash).
 */
@Composable
fun GalleryFilterMenu(
  groups: List<List<GalleryFilterOption>>,
  contentDescription: String,
  modifier: Modifier = Modifier,
  active: Boolean = false,
  trailing: List<GalleryMenuEntry.Item> = emptyList(),
  backdrop: GlassBackdropState = currentGlassBackdrop(),
) {
  Box(modifier = modifier) {
    // L'azione di barra rifrange il fondale d'ambiente: quello scelto da chi posa il tasto passa di qui.
    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
      FluidBarAction(
        icon = FluidIcons.FilterList,
        contentDescription = contentDescription,
        onClick = {},
        // Le voci si leggono all'apertura: la spunta e' sempre quella di adesso.
        actions = { galleryFilterMenuEntries(groups, trailing).toContextActions() },
        opensOn = FluidMenuOpensOn.Tap,
      )
    }
    if (active) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(top = DotInset, end = DotInset)
          .size(DotSize)
          .background(MaterialTheme.colorScheme.primary, FluidCapsuleShape)
          .clearAndSetSemantics { },
      )
    }
  }
}

/**
 * Le voci del menu: i gruppi separati da una banda, la voce scelta segnata come tale ([GalleryMenuEntry.Item.selected]: la
 * spunta dell'engine nel suo menu, una spunta a destra nel `GalleryMenuPanel`), poi le voci in coda.
 */
fun galleryFilterMenuEntries(
  groups: List<List<GalleryFilterOption>>,
  trailing: List<GalleryMenuEntry.Item> = emptyList(),
): List<GalleryMenuEntry> = buildList {
  groups.filter { it.isNotEmpty() }.forEach { group ->
    if (isNotEmpty()) add(GalleryMenuEntry.GroupBreak)
    group.forEach { option ->
      add(GalleryMenuEntry.Item(label = option.label, onClick = option.onSelect, selected = option.selected))
    }
  }
  if (trailing.isNotEmpty()) {
    if (isNotEmpty()) add(GalleryMenuEntry.GroupBreak)
    addAll(trailing)
  }
}

private val DotSize = 8.dp
private val DotInset = 6.dp
