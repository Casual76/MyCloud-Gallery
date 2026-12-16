package dev.pampa.mycloudgallery.feature.map.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassRole
import dev.antigravity.fluidengine.ui.fluid.GlassTint
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import androidx.compose.foundation.layout.fillMaxWidth
import dev.pampa.mycloudgallery.core.designsystem.a11y.galleryGlass
import dev.pampa.mycloudgallery.core.designsystem.design.ContentRange
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeDefaults
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryLegibility
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryOnPhoto

// Le PARTI COMUNI delle schermate della mappa (Fase 9, P4): i controlli sopra la carta e le righe discrete. Mai due controlli uno sopra l'altro; il testo non sta mai sopra
// una foto o sopra la carta senza una superficie sotto.
//
// Wave B1 (Fluid Engine 4.0 R38): sopra la carta ([LocalMapGlassBackdrop], che pubblica `MapScreen`) le superfici sono **vetro dell'engine** (`galleryGlass`, il ruolo
// dei pezzi flottanti) che rifrange la carta e le bolle. Prima erano superfici piene perche' un vetro sopra una carta che cambia a ogni gesto e' poco leggibile: per questo
// la pellicola del vetro non e' quella di serie ma quella calcolata per il caso peggiore ([mapGlassFilm]: il bianco e il nero pieni sotto), e la leggibilita' non dipende
// da cio' che il vetro vede. Conta sul telefono: la carta di MapLibre e' una SurfaceView (D21) e un fondale Compose non ne cattura i pixel. Fuori dalla carta (le anteprime,
// le pagine senza `MapScreen`) e con le superfici piene dell'accessibilita' resta la superficie piena di sempre.

/** Il fondale della carta, per il vetro dei controlli che le stanno sopra: lo pubblica `MapScreen`. Null altrove (superfici piene). */
internal val LocalMapGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }

/**
 * Se `MapScreen` puo' fare della carta il fondale del vetro: da Android 12. Il fondale si compone fuori schermo (un layer), e prima di Android 12 il
 * "buco" che la SurfaceView di MapLibre apre nella finestra resta dentro quel layer invece di attraversarlo: la carta sparirebbe sotto il fondo. Li'
 * i controlli restano sulle superfici piene di prima.
 */
internal fun mapGlassAllowed(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.S

/**
 * La pellicola del vetro sopra la carta: il colore delle superfici dei controlli, coprente quanto basta sul caso peggiore (il bianco e il nero pieni sotto il
 * vetro) perche' il testo `onSurface` arrivi al contrasto misurato della chrome ([GalleryChromeDefaults.MeasuredTarget]) e l'inchiostro secondario alla soglia di
 * cio' che porta: le icone dei controlli (`onSurfaceVariant`) 3:1 ([GalleryLegibility.LargeContrast], un glifo non e' testo); con [secondaryText] (il perche' dei
 * pannelli di stato) M4 (revisione Wave B): lo stesso contrasto misurato del testo principale, 5,5:1 e non 4,5:1, per l'inchiostro che quei pannelli usano davvero
 * ([mapSecondaryInk], [MapSecondaryInk]). La pellicola che l'engine disegna davvero non e' solo la sua tinta (lente, riflesso, vibrancy): a 4,5 calcolato il testo
 * secondario si fermava sotto la soglia, come i veli della chrome. Se nemmeno la pellicola piena basta e' piena: la superficie di sempre.
 */
internal fun mapGlassFilm(scheme: ColorScheme, secondaryText: Boolean = false): Color {
  val range = ContentRange(listOf(GalleryOnPhoto.Content, scheme.scrim.copy(alpha = 1f)))
  val film = scheme.surfaceContainerHigh.copy(alpha = 1f)
  val (ink, secondary) = if (secondaryText) mapSecondaryInk(scheme) to GalleryChromeDefaults.MeasuredTarget else scheme.onSurfaceVariant to GalleryLegibility.LargeContrast
  val text = GalleryLegibility.minimalFilmAlpha(scheme.onSurface, film, range, GalleryChromeDefaults.MeasuredTarget, 0f, 1f)
  // La seconda ricerca parte dall'opacita' del testo, non da zero: un inchiostro grigio medio regge sul bianco e sul nero senza pellicola, crolla quando la
  // pellicola porta il fondo verso il suo grigio e torna a reggere oltre. Il massimo delle due minime da zero cadrebbe proprio nel crollo.
  return film.copy(alpha = GalleryLegibility.minimalFilmAlpha(ink, film, range, secondary, text, 1f))
}

/**
 * M4 (revisione Wave B): l'inchiostro del testo secondario dei pannelli di stato sopra la carta. `onSurfaceVariant` se sulla superficie piena dei controlli regge
 * gia' il contrasto misurato della chrome (5,5:1, [GalleryChromeDefaults.MeasuredTarget]); altrimenti `onSurfaceVariant` spostato verso `onSurface` quanto basta
 * per arrivarci, e non oltre: resta l'inchiostro secondario, piu' tenue del testo principale. Serve perche' in chiaro `onSurfaceVariant` sulla superficie piena si
 * ferma a ~4,7:1: nessuna pellicola, nemmeno piena, lo porterebbe a 5,5.
 */
internal fun mapSecondaryInk(scheme: ColorScheme): Color {
  val surface = scheme.surfaceContainerHigh.copy(alpha = 1f)
  val target = GalleryChromeDefaults.MeasuredTarget
  val base = scheme.onSurfaceVariant
  fun holds(ink: Color) = GalleryLegibility.contrast(ink, surface) >= target
  if (holds(base)) return base
  var weak = 0f
  var strong = 1f
  repeat(InkSearchSteps) {
    val mid = (weak + strong) / 2f
    if (holds(lerp(base, scheme.onSurface, mid))) strong = mid else weak = mid
  }
  return lerp(base, scheme.onSurface, strong).takeIf(::holds) ?: scheme.onSurface
}

private const val InkSearchSteps = 20

/**
 * M4: il contenuto di un pannello di stato sopra la carta, con l'inchiostro secondario del tema (`onSurfaceVariant`, quello che il perche' di
 * [GalleryFigureState] usa) portato a [mapSecondaryInk]. Il resto del tema, lo stile del testo e l'indicazione restano quelli di fuori.
 */
@Composable
internal fun MapSecondaryInk(content: @Composable () -> Unit) {
  val scheme = MaterialTheme.colorScheme
  val ink = remember(scheme) { mapSecondaryInk(scheme) }
  if (ink == scheme.onSurfaceVariant) return content()
  val style = LocalTextStyle.current
  val indication = LocalIndication.current
  MaterialTheme(colorScheme = scheme.copy(onSurfaceVariant = ink), shapes = MaterialTheme.shapes, typography = MaterialTheme.typography) {
    CompositionLocalProvider(LocalTextStyle provides style, LocalIndication provides indication, content = content)
  }
}

/**
 * La superficie di un controllo della mappa nella sagoma [shape]: sopra la carta il vetro con la pellicola di [mapGlassFilm] ([secondaryText] se porta testo
 * `onSurfaceVariant`), altrove (o senza fondale) la superficie piena di sempre. Ritaglia il contenuto alla sagoma.
 */
@Composable
internal fun Modifier.mapSurface(shape: Shape, secondaryText: Boolean = false): Modifier {
  val scheme = MaterialTheme.colorScheme
  val backdrop = LocalMapGlassBackdrop.current ?: return clip(shape).background(scheme.surfaceContainerHigh)
  val tint = remember(scheme, secondaryText) {
    GlassTint(overlay = mapGlassFilm(scheme, secondaryText), fallback = scheme.surfaceContainerHigh, hairline = scheme.onSurface.copy(alpha = MapGlassHairline))
  }
  return galleryGlass(state = backdrop, tint = tint, shape = shape, role = GlassRole.Floating).clip(shape)
}

private const val MapGlassHairline = 0.16f

/** Un tasto tondo sopra la mappa: l'icona sulla superficie dei controlli ([mapSurface]: vetro sopra la carta), il bersaglio da 48 dp tutto cliccabile, il nome per TalkBack. */
@Composable
internal fun MapControlButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .size(MapDimens.Touch)
      .semantics { this.contentDescription = contentDescription }
      .fluidPressable(onClick = onClick, role = Role.Button, focusShape = FluidCapsuleShape)
      .mapSurface(FluidCapsuleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(MapDimens.Glyph), tint = MaterialTheme.colorScheme.onSurface)
  }
}

/** Una capsula di testo sulla superficie dei controlli ([mapSurface]): il titolo della mappa, l'avviso, lo stato. Se [onClick] c'e', tutta la capsula si tocca (almeno 48 dp). */
@Composable
internal fun MapChip(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: (() -> Unit)? = null, maxLines: Int = 2) {
  val tap = if (onClick != null) Modifier.defaultMinSize(minHeight = MapDimens.Touch).fluidPressable(onClick = onClick, role = Role.Button) else Modifier
  Row(
    modifier = modifier
      .then(tap)
      .mapSurface(FluidCapsuleShape)
      .padding(horizontal = MapDimens.Inset, vertical = MapDimens.TightGap),
    horizontalArrangement = Arrangement.spacedBy(MapDimens.TightGap),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (icon != null) Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(MapDimens.Glyph), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = maxLines,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** Il credito della carta (L430): una scritta piccola su una superficie piena, **mai un collegamento** (il pulsante di MapLibre apre il browser e si spegne). */
@Composable
internal fun MapCredit(text: String, modifier: Modifier = Modifier) {
  Text(
    text = text,
    modifier = modifier
      .clip(MaterialTheme.shapes.small)
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .padding(horizontal = MapDimens.TightGap, vertical = MapDimens.TightGap / 2),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
  )
}

/**
 * Fase I, giro di correzione 2 (CS-17): uno stato vuoto o di errore della Mappa nella forma unica della galleria ([GalleryFigureState]): la figura,
 * il titolo, al piu' i tasti ([action]). Il perche' ([why]), dove spiega una regola o rassicura (le foto non sono perse, nascoste o sparite, la carta
 * che resta sul telefono), e' il `why` della forma comune: la «i» sotto il titolo (giro 3: niente piu' copia della «i» qui).
 */
@Composable
internal fun MapFigureState(
  icon: ImageVector,
  title: String,
  modifier: Modifier = Modifier,
  why: String? = null,
  tone: GalleryIllustrationTone = GalleryIllustrationTone.Brand,
  action: (@Composable () -> Unit)? = null,
) {
  GalleryFigureState(
    icon = icon,
    title = title,
    tone = tone,
    fill = false,
    modifier = modifier.fillMaxWidth(),
    why = why,
    action = action,
  )
}
