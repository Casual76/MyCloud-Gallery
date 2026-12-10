package dev.pampa.mycloudgallery.feature.memories.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButton
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassSize
import dev.antigravity.fluidengine.ui.fluid.FluidScreenDefaults
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.memories.R
import dev.pampa.mycloudgallery.feature.memories.contract.MemoriesThumbnails
import kotlin.math.roundToInt

/** I segni delle prove sull'apertura della pagina del ricordo (Wave 3, Cantiere 8). */
internal object MemoryPageTags {
  const val Cover = "ricordo_copertina"
  const val Play = "ricordo_riproduci"
}

/**
 * L'apertura della pagina di un ricordo (Wave 3, Cantiere 8, «aperture fotografiche»): **la copertina a tutto schermo**, da bordo a bordo (oltre i
 * margini della pagina), alta piu' che larga ([MemoriesDimens.HeroRatio], al piu' [MemoriesDimens.HeroMaxHeight]), e sopra, in basso al centro,
 * **il tasto Riproduci di vetro** (`FluidGlassButton` limpido, il vetro delle foto, che campiona la copertina). Prima: una copertina 16:10 nei
 * margini e sotto un bottone pieno.
 *
 * **Nascosti mai** (D31, E-H8): la copertina e' quella del ricordo ([MemoryCover] sull'istantanea della pagina, che i nascosti non li ha); se non
 * c'e' piu', resta il fondo liscio. Il tasto dice «Riproduci» anche a TalkBack, cresce col testo (al 200% resta su una riga, la copertina e' larga
 * quanto lo schermo) e sta al centro anche da destra a sinistra.
 */
@Composable
internal fun MemoryHero(
  thumbnails: MemoriesThumbnails,
  snapshot: TimelineSnapshot,
  cover: MediaId,
  onPlay: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val backdrop = rememberGlassBackdrop()
  Box(modifier = modifier.pageBleed().heroHeight(MemoriesDimens.HeroRatio, MemoriesDimens.HeroMaxHeight).testTag(MemoryPageTags.Cover)) {
    MemoryCover(
      thumbnails = thumbnails,
      snapshot = snapshot,
      media = cover,
      modifier = Modifier.matchParentSize().glassBackdropSource(backdrop),
      bucket = ThumbBucket.L,
      shape = RectangleShape,
    )
    FluidGlassButton(
      text = stringResource(R.string.memorie_play),
      onClick = onPlay,
      modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = MemoriesDimens.HeroInset).testTag(MemoryPageTags.Play),
      backdrop = backdrop,
      size = FluidGlassSize.Large,
      leading = { Icon(imageVector = FluidIcons.Filled.PlayArrow, contentDescription = null) },
      maxLines = 1,
      style = FluidGlassButtonStyle.Clear,
    )
  }
}

/**
 * Un elemento della pagina largo **da bordo a bordo**: si allarga dei margini della pagina ([FluidScreenDefaults.HorizontalPadding], quelli di
 * `FluidScreen` sul telefono) da tutte e due le parti, simmetrico (vale anche da destra a sinistra). Sul tablet, dove la colonna e' centrata, sporge
 * dei soli margini.
 */
internal fun Modifier.pageBleed(): Modifier = layout { measurable, constraints ->
  if (!constraints.hasBoundedWidth) {
    val placeable = measurable.measure(constraints)
    return@layout layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
  }
  val bleed = FluidScreenDefaults.HorizontalPadding.roundToPx()
  val width = constraints.maxWidth + 2 * bleed
  val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
  layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(-bleed, 0) }
}

/** Alta la larghezza diviso [ratio] (larghezza/altezza), al piu' [max]: la copertina resta larga quanto lo schermo e si taglia in altezza. */
internal fun Modifier.heroHeight(ratio: Float, max: Dp): Modifier = layout { measurable, constraints ->
  if (!constraints.hasBoundedWidth) {
    val placeable = measurable.measure(constraints)
    return@layout layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
  }
  val width = constraints.maxWidth
  val natural = if (ratio > 0f) (width / ratio).roundToInt() else max.roundToPx()
  val height = minOf(natural, max.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
  val placeable = measurable.measure(Constraints.fixed(width, height))
  layout(width, height) { placeable.placeRelative(0, 0) }
}
