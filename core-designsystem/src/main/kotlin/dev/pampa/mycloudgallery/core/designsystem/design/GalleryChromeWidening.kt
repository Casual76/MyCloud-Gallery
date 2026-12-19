package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.pampa.mycloudgallery.core.designsystem.motion.GalleryMotion

// LE ICONE DI UNA CAPSULA CHE SI ALLARGA ARRIVANO COL VETRO (video del Tab S9 del 17, 18 e 19/12/2026). Le misure scattano e il vetro le raggiunge
// dopo, da destra a sinistra. Un'attesa uguale per tutte sbaglia sempre qualcuna: corta, la nuvola si vede tagliata dal bordo; lunga (400 ms), la
// capsula resta vuota coi soli tre puntini. Qui ogni icona compare quando il vetro ha coperto **il suo** posto.

/** Quanto e' larga la capsula e dove sta. Lo scrive il suo layout ([tracksWidening]), lo leggono i suoi tasti mentre si disegnano. */
@Stable
internal class GalleryChromeWidening {
  /** La larghezza d'arrivo: la misura scatta, il vetro la raggiunge dopo. Zero finche' la capsula non e' misurata. */
  var width = 0
    private set
  private var capsule: LayoutCoordinates? = null

  fun measured(width: Int) {
    this.width = width
  }

  fun placed(coordinates: LayoutCoordinates) {
    capsule = coordinates
  }

  /**
   * Dopo quanti millisecondi dell'orologio della riga, a velocita' normale, il vetro partito dalla larghezza [from] copre il tasto posato in
   * [button]. [inset] e' quanto del bordo esterno del tasto puo' restare scoperto. Null finche' la capsula non ha ancora preso la larghezza che lo
   * contiene (succede un fotogramma dopo).
   */
  fun coveredMillis(button: LayoutCoordinates, from: Int, inset: Float, rtl: Boolean): Float? {
    val glass = capsule?.takeIf { it.isAttached && button.isAttached } ?: return null
    val x = glass.localPositionOf(button, Offset.Zero).x
    // La distanza dal bordo fermo, quello contro il margine dello schermo.
    val reach = (if (rtl) x + button.size.width else glass.size.width - x) - inset
    return when {
      reach > width -> null
      reach <= from -> 0f
      else -> galleryChromeCoveredMillis((reach - from) / (width - from))
    }
  }
}

/**
 * Quando il bordo del vetro ha fatto la parte [share] (0..1) della sua strada, in millisecondi dell'orologio della riga ([rememberGalleryChromeUncovering],
 * che parte col primo fotogramma in cui «Fine» svanisce). E' il viaggio di un cambio di larghezza dell'engine (535 ms dopo 24 di attesa,
 * `FluidMotion.PlaneResizeMillis`) letto fotogramma per fotogramma con cinque icone, il caso piu' lento, piu' un fotogramma di margine: con meno icone
 * il vetro arriva fino a 25 ms prima. `GalleryChromeWideningTest` la confronta col bordo vero: se l'engine cambia viaggio, si vede li'.
 * Quando l'engine dara' il bordo in viaggio (MG-31 e MG-33, R40) questa tabella si toglie. Pura.
 */
internal fun galleryChromeCoveredMillis(share: Float): Float {
  val next = EdgeShares.indexOfFirst { share <= it }
  if (next < 0) return EdgeMillis.last()
  if (next == 0) return EdgeMillis.first()
  val step = (share - EdgeShares[next - 1]) / (EdgeShares[next] - EdgeShares[next - 1])
  return EdgeMillis[next - 1] + step * (EdgeMillis[next] - EdgeMillis[next - 1])
}

private val EdgeShares = floatArrayOf(0f, 0.134f, 0.414f, 0.666f, 0.844f, 0.942f, 0.985f)
private val EdgeMillis = floatArrayOf(56f, 112f, 176f, 240f, 304f, 368f, 448f)

/** L'orologio di una riga di comandi che entra in una capsula che si allarga, e la capsula: insieme dicono quando si vede ogni tasto. */
@Stable
internal class GalleryChromeUncovering(private val clock: State<Float>, private val widening: GalleryChromeWidening?) {
  /** Da dove parte il vetro: la capsula com'era quando la riga comincia a entrare, cioe' su «Fine». Le misure di dopo sono tutte dello stesso viaggio. */
  private var from = widening?.width ?: 0

  /** L'opacita' del tasto [place], letta mentre si disegna. [late] corregge la partenza del vetro, che non segue la durata delle animazioni. */
  fun alphaOf(place: Place, inset: Float, rtl: Boolean, late: Float): Float {
    val millis = clock.value
    if (millis >= GalleryMotion.ChromeClockMillis) return 1f
    if (millis <= 0f) {
      place.covered = null
      // Una riga gia' uscita che rientra (un «Fine» subito dopo «Seleziona») riparte anche lei dalla capsula stretta.
      if (widening != null && (from == 0 || widening.width < from)) from = widening.width
    }
    // Senza la capsula (non succede sul piano) vale il caso piu' lento.
    val covered = if (widening == null) EdgeMillis.last() else place.button?.let { widening.coveredMillis(it, from, inset, rtl) }
    // Solo in avanti: se la capsula cambia ancora durante il viaggio, un tasto che aspetta non anticipa il vetro.
    if (covered != null) place.covered = maxOf(place.covered ?: 0f, if (covered > 0f) covered + late else 0f)
    return maxOf(PresentAlpha, GalleryMotion.chromeUncoveredAlpha(millis, place.covered ?: return PresentAlpha))
  }

  class Place {
    var button: LayoutCoordinates? = null
    var covered: Float? = null
  }
}

internal val LocalGalleryChromeWidening = staticCompositionLocalOf<GalleryChromeWidening?> { null }
internal val LocalGalleryChromeUncovering = compositionLocalOf<GalleryChromeUncovering?> { null }

/** Sulla capsula: dice a [widening] quanto e' larga e dove sta. */
internal fun Modifier.tracksWidening(widening: GalleryChromeWidening): Modifier =
  onPlaced(widening::placed).layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    widening.measured(placeable.width)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
  }

/**
 * L'orologio della riga che [transition] fa entrare: parte con lei e conta i millisecondi. Se la riga esce resta fermo finche' non e' sparita, cosi' la
 * sua dissolvenza non riaccende i tasti che aspettavano, e poi torna a zero.
 */
@Composable
internal fun rememberGalleryChromeUncovering(transition: Transition<EnterExitState>): GalleryChromeUncovering {
  val widening = LocalGalleryChromeWidening.current
  val clock = transition.animateFloat(
    transitionSpec = { if (targetState == EnterExitState.Visible) GalleryMotion.chromeClockSpec() else snap(FluidMotion.ShapeFirstFadeOutMillis) },
    label = "il vetro della capsula",
  ) { if (it == EnterExitState.Visible) GalleryMotion.ChromeClockMillis.toFloat() else 0f }
  return remember(clock, widening) { GalleryChromeUncovering(clock, widening) }
}

/** Un tasto che compare quando il vetro lo copre. */
@Composable
internal fun Modifier.uncoveredByTheGlass(uncovering: GalleryChromeUncovering): Modifier {
  val place = remember(uncovering) { GalleryChromeUncovering.Place() }
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val inset = with(LocalDensity.current) { UncoveredInset.toPx() }
  val scale = LocalFluidMotionPolicy.current.durationScale
  val late = if (scale > 0f) JourneyStartMillis * (1f / scale - 1f) else 0f
  return onPlaced { place.button = it }.graphicsLayer { alpha = uncovering.alphaOf(place, inset, rtl, late) }
}

/** Un tasto che il vetro deve ancora coprire parte da qui e non da zero: per TalkBack un tasto del tutto trasparente non c'e'. */
internal const val PresentAlpha = 0.01f

/** Fra il bordo di un tasto di 48 dp e la sua icona di 22 ci sono 13 dp: ne restano 4 per la curva della capsula e un po' d'aria. */
private val UncoveredInset: Dp = 9.dp

/** Di quanto il vetro parte dopo l'orologio della riga (misura e palco, piu' il margine della tabella): dura uguale a ogni velocita' delle animazioni. */
internal const val JourneyStartMillis = 32f
