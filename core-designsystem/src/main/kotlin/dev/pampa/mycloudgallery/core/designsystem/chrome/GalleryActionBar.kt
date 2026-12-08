package dev.pampa.mycloudgallery.core.designsystem.chrome

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroup
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroupItem
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassSize
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.pampa.mycloudgallery.core.designsystem.a11y.LocalGalleryAccessibility
import dev.pampa.mycloudgallery.core.designsystem.a11y.solidFill
import dev.pampa.mycloudgallery.core.designsystem.design.ContentRange
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeStyles
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryLegibility

/** Un'azione della barra azioni: un'icona con la sua descrizione. */
@Immutable
data class GalleryBarAction(
  val icon: ImageVector,
  val contentDescription: String,
  val onClick: () -> Unit,
  val destructive: Boolean = false,
  val enabled: Boolean = true,
)

/**
 * La barra azioni in vetro (Fluid Engine 4.0 R35, `F8.137` `FluidGlassButtonGroup`): una sola capsula di
 * vetro condiviso con risposta elastica coesa al tocco e illuminazione in fase di disegno per la voce toccata,
 * zero vetro-su-vetro, per il viewer (condividi, preferito, informazioni, elimina).
 *
 * Usa taglia [FluidGlassSize.Large] (voci da 52 x 52 dp, sopra il minimo di 48 dp di accessibilita'). Con le
 * superfici piene chieste dal sistema (`solidSurfaces`), passa a [FluidGlassButtonStyle.Filled] opaco sul fondo
 * di ripiego del tema con contrasto garantito (anche per la voce distruttiva, portata verso `onSurface` fino a
 * reggere 4,5:1 sul riempimento).
 *
 * [onPhoto] lascia l'inchiostro adattivo del vetro sopra le foto (`GlassInkContent`) per tutte le icone, inclusa
 * quella distruttiva: un rosso fisso `scheme.error` su vetro traslucido non capovolge polarita' e cadrebbe sotto
 * 3:1 su foto bianche in tema scuro o nere in tema chiaro (il rosso distruttivo resta nel foglio di conferma opaco).
 * Fuori da una foto tinge le icone non distruttive con l'accento primario.
 */
@Composable
fun GalleryActionBar(
  actions: List<GalleryBarAction>,
  backdrop: GlassBackdropState,
  modifier: Modifier = Modifier,
  onPhoto: Boolean = false,
) {
  val scheme = MaterialTheme.colorScheme
  val solid = LocalGalleryAccessibility.current.solidSurfaces
  val tint = if (onPhoto) galleryTintOnPhoto(floating = true) else GlassDefaults.floatingTint()
  val fill = if (solid) solidFill(tint, scheme) else Color.Unspecified
  val style = if (solid) {
    FluidGlassButtonStyle.Filled(fill = fill, ink = scheme.onSurface)
  } else {
    FluidGlassButtonStyle.Glass
  }
  val solidDestructiveTint = if (solid) galleryActionBarSolidDestructiveInk(scheme, fill) else Color.Unspecified
  FluidGlassButtonGroup(
    modifier = modifier,
    backdrop = backdrop,
    size = FluidGlassSize.Large,
    style = style,
  ) {
    actions.forEach { action ->
      val spec = galleryActionBarItemSpec(
        destructive = action.destructive,
        onPhoto = onPhoto,
        solid = solid,
        scheme = scheme,
        solidDestructiveTint = solidDestructiveTint,
      )
      FluidGlassButtonGroupItem(
        icon = action.icon,
        contentDescription = action.contentDescription,
        onClick = action.onClick,
        enabled = action.enabled,
        destructive = spec.destructive,
        tint = spec.tint,
      )
    }
  }
}

/** Risoluzione di `destructive` e `tint` per una voce di [GalleryActionBar] (verificata nei test di contrasto). */
internal data class GalleryActionBarItemSpec(
  val destructive: Boolean,
  val tint: Color,
)

internal fun galleryActionBarItemSpec(
  destructive: Boolean,
  onPhoto: Boolean,
  solid: Boolean,
  scheme: ColorScheme,
  solidDestructiveTint: Color,
): GalleryActionBarItemSpec = when {
  solid -> GalleryActionBarItemSpec(
    destructive = false,
    tint = if (destructive) solidDestructiveTint else Color.Unspecified,
  )
  onPhoto -> GalleryActionBarItemSpec(
    destructive = false,
    tint = Color.Unspecified,
  )
  destructive -> GalleryActionBarItemSpec(
    destructive = true,
    tint = Color.Unspecified,
  )
  else -> GalleryActionBarItemSpec(
    destructive = false,
    tint = scheme.primary,
  )
}

/**
 * Il rosso distruttivo della barra azioni sulle superfici piene (`solidSurfaces`): `scheme.error` portato verso
 * `onSurface` del minimo che serve per reggere almeno 4,5:1 sopra [fill].
 */
internal fun galleryActionBarSolidDestructiveInk(scheme: ColorScheme, fill: Color): Color =
  GalleryChromeStyles.legibleTowards(
    color = scheme.error,
    pole = scheme.onSurface,
    film = fill,
    range = ContentRange(listOf(fill)),
    target = GalleryLegibility.TextContrast,
  )
