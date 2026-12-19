package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Transition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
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

/**
 * Un ingresso di una riga di comandi nella capsula che si allarga: il suo orologio, e quando si vede ogni tasto. Vale per **un** ingresso solo: il
 * prossimo ne ha uno nuovo, che riparte da zero e dalla capsula com'e' allora ([rememberGalleryChromeUncovering]). Con [waits] falso i tasti ci sono gia'.
 */
@Stable
internal class GalleryChromeUncovering(private val widening: GalleryChromeWidening, waits: Boolean) {
  /** Da dove parte il vetro: la capsula com'e' quando la riga comincia a entrare, cioe' su «Fine». Le misure di dopo sono tutte dello stesso viaggio. */
  private val from = widening.width

  /** I millisecondi a velocita' normale da quando la riga e' entrata. In una capsula appena nata, che non e' ancora misurata, i tasti non aspettano. */
  private var millis by mutableFloatStateOf(if (waits && from > 0) 0f else GalleryMotion.ChromeClockMillis)
  private var steps = 0

  /** La capsula com'era quando la riga ha cominciato a uscire. */
  private var left = 0

  fun leave() {
    left = widening.width
  }

  /** Se la capsula non ha fatto in tempo a stringersi: il vetro continua il viaggio di prima, e questo ingresso con lui. */
  fun goesOn(): Boolean = widening.width >= left

  /**
   * Conta finche' tutti i tasti sono arrivati. E' l'orologio dei viaggi dell'engine e non quello di un'animazione di Compose: i primi passi valgono al
   * piu' [FluidMotion.PlaneFirstStepMillis], perche' dopo un buco di fotogrammi il vetro perde quel tempo, e le icone devono perderlo con lui.
   */
  suspend fun count(scale: Float) {
    if (millis >= GalleryMotion.ChromeClockMillis) return
    var last = withFrameNanos { it }
    while (millis < GalleryMotion.ChromeClockMillis) {
      withFrameNanos { now ->
        val step = (now - last) / NanosPerMilli
        last = now
        millis += (if (steps++ < CappedSteps) step.coerceAtMost(FluidMotion.PlaneFirstStepMillis.toFloat()) else step) / scale
      }
    }
  }

  /** L'opacita' del tasto [place], letta mentre si disegna. [late] corregge la partenza del vetro, che non segue la durata delle animazioni. */
  fun alphaOf(place: Place, inset: Float, rtl: Boolean, late: Float): Float {
    if (millis >= GalleryMotion.ChromeClockMillis) return 1f
    if (place.entry !== this) {
      place.entry = this
      place.covered = null
    }
    val covered = place.button?.let { widening.coveredMillis(it, from, inset, rtl) }
    // Solo in avanti: se la capsula cambia ancora durante il viaggio, un tasto che aspetta non anticipa il vetro.
    if (covered != null) place.covered = maxOf(place.covered ?: 0f, if (covered > 0f) covered + late else 0f)
    return maxOf(PresentAlpha, GalleryMotion.chromeUncoveredAlpha(millis, place.covered ?: return PresentAlpha))
  }

  /** Dove sta un tasto, e quando il vetro lo copre in questo ingresso ([entry]). */
  class Place {
    var button: LayoutCoordinates? = null
    var entry: GalleryChromeUncovering? = null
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
 * L'ingresso della riga che [transition] fa entrare, uno nuovo ogni volta che la capsula si riapre: «Fine» subito dopo «Seleziona» ritrova la riga che
 * stava uscendo, e il vetro deve riaprirsi lo stesso ([GalleryChromeUncovering.goesOn] e' l'eccezione). Mentre la riga esce il suo orologio resta fermo, cosi' la dissolvenza non riaccende i tasti che aspettavano. Null fuori dal
 * piano di vetro.
 */
@Composable
internal fun rememberGalleryChromeUncovering(transition: Transition<EnterExitState>): GalleryChromeUncovering? {
  val widening = LocalGalleryChromeWidening.current ?: return null
  val entering = transition.targetState == EnterExitState.Visible
  val last = remember { arrayOfNulls<GalleryChromeUncovering>(1) }
  val uncovering = remember(entering) {
    val before = last[0]
    when {
      // Una riga che c'e' gia' quando si comincia a guardarla (la pagina che si apre, il vetro tornato a caldo) non aspetta niente.
      before == null -> GalleryChromeUncovering(widening, waits = transition.currentState != EnterExitState.Visible)
      !entering -> before.apply { leave() }
      before.goesOn() -> before
      else -> GalleryChromeUncovering(widening, waits = true)
    }
  }
  SideEffect { last[0] = uncovering }
  val scale = LocalFluidMotionPolicy.current.durationScale
  LaunchedEffect(uncovering, entering, scale) { if (entering) uncovering.count(scale) }
  return uncovering
}

/** Un tasto che compare quando il vetro lo copre. */
@Composable
internal fun Modifier.uncoveredByTheGlass(uncovering: GalleryChromeUncovering): Modifier {
  val place = remember { GalleryChromeUncovering.Place() }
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

/**
 * Quanti passi dell'orologio della riga hanno il tetto: i primi [FluidMotion.PlaneFirstSteps] del vetro, che pero' parte dopo, quando la capsula ha preso
 * la larghezza nuova. Un passo in piu' del necessario fa solo tardare le icone, uno in meno le fa vedere tagliate.
 */
private const val CappedSteps = FluidMotion.PlaneFirstSteps + 2

private const val NanosPerMilli = 1_000_000f

/** Di quanto il vetro parte dopo l'orologio della riga (misura e palco, piu' il margine della tabella): dura uguale a ogni velocita' delle animazioni. */
internal const val JourneyStartMillis = 32f
