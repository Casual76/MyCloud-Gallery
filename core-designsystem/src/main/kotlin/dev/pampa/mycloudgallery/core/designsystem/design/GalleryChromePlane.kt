package dev.pampa.mycloudgallery.core.designsystem.design

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidGlassAppearance
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainer
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContentAnchor
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.FluidGlassNamespace
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassRole
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassAppearance
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.LocalFluidSurfaceSide
import dev.antigravity.fluidengine.ui.fluid.fluidGlassContentAnchor
import dev.antigravity.fluidengine.ui.fluid.fluidGlassId
import dev.antigravity.fluidengine.ui.fluid.fluidGlassPanel
import dev.antigravity.fluidengine.ui.fluid.fluidGlassTouchShield
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassNamespace
import dev.pampa.mycloudgallery.core.designsystem.a11y.LocalGalleryAccessibility

// I COMANDI SUL PIANO DI VETRO DELL'ENGINE (richiesta di Alessio del 17/12/2026: un tasto nuovo nasce da quello accanto, mai dal niente).
// La capsula dei comandi e il tasto che le sta accanto sono due pezzi dello stesso `FluidGlassContainer`: quando il tasto arriva esce dalla
// capsula col collo di vetro, quando se ne va ci rientra, e la capsula che guadagna o perde un'icona si allarga e si stringe nello stesso vetro.
// Le buone pratiche vengono prima dell'effetto: i comandi che servono sempre restano uniti in una capsula, si stacca solo quello che va e viene.

/** Il tasto che va e viene accanto alla capsula dei comandi: nasce da lei ([visible] diventa vero) e vi confluisce. */
@Immutable
class GalleryChromeDetachedCommand(
  val visible: Boolean,
  val content: @Composable () -> Unit,
)

/**
 * Vero dentro una capsula il cui vetro lo muove il piano dell'engine: li' una misura che cambia a ogni fotogramma farebbe ripartire il viaggio a
 * ogni passo, quindi [GalleryChromeSlot] e [GalleryChromeSwap] prendono subito la misura d'arrivo e animano solo l'opacita'.
 */
internal val LocalGalleryChromeOnPlane = staticCompositionLocalOf { false }

/**
 * Se qui il piano dell'engine disegna e anima i vetri: il materiale nuovo (Android 13, nessuno ha chiesto quello di prima), un fondale da
 * rifrangere, niente superfici piene chieste dal sistema. Altrove la chrome resta quella di sempre, con le sue molle.
 */
@Composable
@ReadOnlyComposable
internal fun galleryChromePlaneAvailable(backdrop: GlassBackdropState?): Boolean =
  galleryChromePlaneAvailable(
    sdk = Build.VERSION.SDK_INT,
    hasBackdrop = backdrop != null,
    model = LocalFluidGlassModel.current,
    solidSurfaces = LocalGalleryAccessibility.current.solidSurfaces,
    reducedMotion = LocalFluidMotionPolicy.current.reducedMotion,
  )

/** [galleryChromePlaneAvailable] fuori dalla composizione. Pura. */
internal fun galleryChromePlaneAvailable(
  sdk: Int,
  hasBackdrop: Boolean,
  model: FluidGlassModel,
  solidSurfaces: Boolean,
  reducedMotion: Boolean,
): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU && hasBackdrop && model == FluidGlassModel.Liquid && !solidSurfaces && !reducedMotion

/**
 * I comandi di una riga di chrome: la capsula con [commands] e, a sinistra, il tasto [detached] che va e viene. Lo stile e' uno solo per i due pezzi
 * (sono accanto, sopra lo stesso contenuto): una pellicola diversa fra un tasto e la capsula da cui esce si vedrebbe nel collo.
 *
 * Senza il piano ([galleryChromePlaneAvailable] falso) il tasto torna dentro la capsula, in testa, e la capsula si allarga con la molla di prima.
 */
@Composable
fun GalleryChromeCommands(
  style: GalleryChromeStyle,
  backdrop: GlassBackdropState?,
  detached: GalleryChromeDetachedCommand,
  modifier: Modifier = Modifier,
  commands: @Composable RowScope.() -> Unit,
) {
  if (backdrop == null || !galleryChromePlaneAvailable(backdrop)) {
    GalleryChromeCapsule(style = style, backdrop = backdrop, modifier = modifier) {
      GalleryChromeSlot(visible = detached.visible) { detached.content() }
      commands()
    }
    return
  }
  val namespace = rememberFluidGlassNamespace()
  val side = chromeThemeSide()
  // Lo scudo: mentre il vetro viaggia il contenuto e' gia' al posto d'arrivo, e un tocco sul vetro che si vede ancora non deve aprire la foto sotto.
  FluidGlassContainer(modifier = modifier.fluidGlassTouchShield()) {
    side.Provide(style) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(GalleryChromeDefaults.Gap),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (detached.visible) {
          ChromePiece(DetachedPiece, namespace, style, backdrop) { detached.content() }
        }
        ChromePiece(CommandsPiece, namespace, style, backdrop, content = commands)
      }
    }
  }
}

/**
 * Il lato del tema **fuori** dal contenitore. L'engine misura cio' che passa sotto e da' al contenuto i colori del lato che ha scelto; qui l'inchiostro
 * lo sceglie gia' la galleria insieme alla sua pellicola ([GalleryLegibility.adapt]), e i colori dei segni della nuvola e del suo pannello sono
 * calcolati su quelli: un lato diverso deciso da un altro li porterebbe fuori dalla soglia di lettura.
 */
private class ChromeThemeSide(
  private val scheme: ColorScheme,
  private val contentColor: Color,
  private val surfaceSide: Boolean?,
  private val appearance: FluidGlassAppearance?,
) {
  @Composable
  fun Provide(style: GalleryChromeStyle, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, motionScheme = MaterialTheme.motionScheme, shapes = MaterialTheme.shapes, typography = MaterialTheme.typography) {
      CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalFluidSurfaceSide provides surfaceSide,
        LocalFluidGlassAppearance provides appearance,
        LocalGalleryChromeInk provides style.ink,
        LocalGalleryChromeStyle provides style,
        LocalGalleryChromeOnPlane provides true,
        content = content,
      )
    }
  }
}

@Composable
private fun chromeThemeSide(): ChromeThemeSide =
  ChromeThemeSide(MaterialTheme.colorScheme, LocalContentColor.current, LocalFluidSurfaceSide.current, LocalFluidGlassAppearance.current)

/** Un pezzo del piano: la stessa capsula di [GalleryChromeCapsule] (altezza, margini, pellicola), col vetro disegnato dal contenitore. */
@Composable
private fun ChromePiece(
  id: String,
  namespace: FluidGlassNamespace,
  style: GalleryChromeStyle,
  backdrop: GlassBackdropState,
  content: @Composable RowScope.() -> Unit,
) {
  Row(
    modifier = Modifier
      .height(chromePieceHeight())
      .holdsTouches()
      .fluidGlassId(id, namespace)
      // Il bordo destro sta fermo contro il margine dello schermo: le icone che restano non si muovono mentre il vetro cambia larghezza.
      .fluidGlassContentAnchor(FluidGlassContentAnchor.End)
      // `large = false`: una capsula alta una riga e' un pezzo piccolo, gira chiaro o scuro tutta insieme.
      .fluidGlassPanel(backdrop = backdrop, tint = style.shownTint(), shape = FluidCapsuleShape, role = GlassRole.Floating, large = false)
      .padding(horizontal = GalleryChromeDefaults.CapsulePadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(GalleryChromeDefaults.CapsuleGap),
    content = content,
  )
}

private const val CommandsPiece = "comandi"
private const val DetachedPiece = "staccato"
