package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentWithReceiverOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.constrainWidth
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
import dev.antigravity.fluidengine.ui.glass.backdrop.isRuntimeShaderSupported
import dev.pampa.mycloudgallery.core.designsystem.a11y.LocalGalleryAccessibility
import dev.pampa.mycloudgallery.core.designsystem.adaptive.rememberGalleryWindow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// I COMANDI SUL PIANO DI VETRO DELL'ENGINE (richiesta di Alessio del 17/12/2026: un tasto nuovo nasce da quello accanto, mai dal niente).
// La capsula dei comandi e il tasto che le sta accanto sono due pezzi dello stesso `FluidGlassContainer`: quando il tasto arriva esce dalla
// capsula col collo di vetro, quando se ne va ci rientra, e la capsula che guadagna o perde un'icona si allarga e si stringe nello stesso vetro.
// Le buone pratiche vengono prima dell'effetto: i comandi che servono sempre restano uniti in una capsula, si stacca solo quello che va e viene.

/**
 * Il tasto che va e viene accanto alla capsula dei comandi: nasce da lei ([visible] diventa vero) e vi confluisce. Con [selecting] vero la pagina e'
 * in selezione: la capsula e' diventata «Fine» e il tasto non c'e'. [crowded]: la capsula ha tutti i suoi tasti, e su un telefono stretto non resta
 * posto per staccarne un altro ([galleryChromeDetachedFits]). [moving]: la pagina scorre, e il tasto non nasce finche' non si ferma
 * ([awaitGalleryChromeRest]). [capsule]: cio' che cambia da solo la larghezza della capsula (un'attivita', la nuvola); quando cambia, il tasto
 * staccato aspetta che la capsula sia arrivata, a pagina ferma, prima di nascere o rientrare (dentro la capsula cambia con lei). Deve cambiare **nello stesso fotogramma** di [visible], o prima: un fotogramma dopo il
 * tasto e' gia' partito.
 */
@Immutable
class GalleryChromeDetachedCommand(
  val visible: Boolean,
  val selecting: Boolean = false,
  val crowded: Boolean = false,
  val moving: () -> Boolean = { false },
  val capsule: Any? = null,
  val content: @Composable () -> Unit,
) {
  internal val shown: Boolean get() = visible && !selecting
}

/**
 * Vero dentro una capsula il cui vetro lo muove il piano dell'engine: li' una misura che cambia a ogni fotogramma farebbe ripartire il viaggio a
 * ogni passo, quindi [GalleryChromeSlot] e [GalleryChromeSwap] prendono subito la misura d'arrivo e animano solo l'opacita'.
 */
internal val LocalGalleryChromeOnPlane = staticCompositionLocalOf { false }

/**
 * Sospende finche' la pagina e' ferma da [ChromeRestMillis] (le pause fra una strisciata e l'altra sono piu' brevi). La capsula dei comandi cambia forma
 * **solo a pagina ferma**: ogni cambio e' un viaggio del vetro, e misurato sul Tab S9 il 17/12/2026 mentre la griglia scorreva costava 5,6 punti di
 * fotogrammi in ritardo. Fa eccezione cio' che risponde a un tocco: «Seleziona» e «Fine» non aspettano.
 */
suspend fun awaitGalleryChromeRest(moving: () -> Boolean) {
  do {
    snapshotFlow(moving).first { !it }
  } while (withTimeoutOrNull(ChromeRestMillis) { snapshotFlow(moving).first { it } } != null)
}

/**
 * Se qui il piano dell'engine disegna e anima i vetri: il materiale nuovo (Android 13, nessuno ha chiesto quello di prima), un fondale da
 * rifrangere, niente superfici piene chieste dal sistema. Altrove la chrome resta quella di sempre, con le sue molle.
 */
@Composable
@ReadOnlyComposable
internal fun galleryChromePlaneAvailable(backdrop: GlassBackdropState?): Boolean =
  galleryChromePlaneAvailable(
    shaders = isRuntimeShaderSupported(),
    hasBackdrop = backdrop != null,
    model = LocalFluidGlassModel.current,
    solidSurfaces = LocalGalleryAccessibility.current.solidSurfaces,
    reducedMotion = LocalFluidMotionPolicy.current.reducedMotion,
  )

/** [galleryChromePlaneAvailable] fuori dalla composizione. Pura. */
internal fun galleryChromePlaneAvailable(
  shaders: Boolean,
  hasBackdrop: Boolean,
  model: FluidGlassModel,
  solidSurfaces: Boolean,
  reducedMotion: Boolean,
): Boolean = shaders && hasBackdrop && model == FluidGlassModel.Liquid && !solidSurfaces && !reducedMotion

/**
 * Se c'e' posto per il tasto staccato: fuori dalla capsula occupa 12 dp in piu' (il varco e i suoi margini), e li toglie all'etichetta. Su un telefono
 * stretto con il testo oltre [RoomyFontScale], o con la capsula gia' piena ([crowded]), sarebbero proprio quelli che fanno stare la data: li' il
 * tasto resta in testa alla capsula. Pura.
 */
internal fun galleryChromeDetachedFits(fontScale: Float, windowWidthDp: Int, crowded: Boolean = false): Boolean = when {
  windowWidthDp >= RoomyWidthDp -> true
  fontScale > RoomyFontScale -> false
  else -> !crowded || windowWidthDp >= CrowdedWidthDp
}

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
  // Gli stessi comandi nei due rami: se il piano va via a caldo (le animazioni ridotte accese dai comandi rapidi) non rinascono, e un pannello aperto
  // da uno di loro resta aperto.
  val latest = rememberUpdatedState(commands)
  val kept = remember { movableContentWithReceiverOf<RowScope> { latest.value(this) } }
  if (backdrop == null || !galleryChromePlaneAvailable(backdrop)) {
    GalleryChromeCapsule(style = style, backdrop = backdrop, modifier = modifier) {
      GalleryChromeSlot(visible = detached.shown) { detached.content() }
      kept()
    }
    return
  }
  val namespace = rememberFluidGlassNamespace()
  val side = chromeThemeSide()
  val plane = remember { ChromePlane() }
  val widening = remember { GalleryChromeWidening() }
  val shown = plane.steady(style)
  val apart = galleryChromeDetachedFits(LocalDensity.current.fontScale, rememberGalleryWindow().widthDp, detached.beforeSelecting().crowded)
  // Vero mentre la capsula fa il suo viaggio perche' e' cambiata da sola ([GalleryChromeDetachedCommand.capsule]): il tasto staccato aspetta lei.
  val capsuleTurn = remember { mutableStateOf(false) }
  val wasApart = remember { booleanArrayOf(apart) }
  val wasSelecting = remember { booleanArrayOf(detached.selecting) }
  val leaving = wasSelecting[0] && !detached.selecting
  // Aspetta solo un tasto staccato prima e dopo: quello che entra nella capsula, o che ne esce, cambia con lei (se non e' gia' in corso un'attesa).
  val wanted = detached.visibleAfterTheCapsule(capsuleTurn, apart = wasApart[0] && apart, exits = !wasApart[0] && apart, leaving = leaving)
  SideEffect {
    wasApart[0] = apart
    wasSelecting[0] = detached.selecting
  }
  val inside = !apart && wanted && !detached.selecting
  val insideAfterDone = remember(inside) { inside && leaving }
  val shownApart = detached.shownInTurn(wanted) { capsuleTurn.value }
  ChromePlaneBox(plane, modifier) {
    // Lo scudo: mentre il vetro viaggia il contenuto e' gia' al posto d'arrivo, e un tocco sul vetro che si vede ancora non deve aprire la foto sotto.
    // Vale sulle sagome di vetro e basta: il resto del contenitore, che passa sopra l'etichetta, lascia passare i tocchi.
    FluidGlassContainer(modifier = Modifier.fluidGlassTouchShield()) {
      side.Provide(inkAfterTheGlass(shown)) {
        Row(
          modifier = Modifier.againstTheEnd(plane),
          horizontalArrangement = Arrangement.spacedBy(GalleryChromeDefaults.Gap),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (apart && shownApart) {
            ChromePiece(DetachedPiece, namespace, shown, backdrop) {
              // In selezione sta solo rientrando: il suo posto e' gia' quello accanto a «Fine», dove un attimo prima c'era «Seleziona».
              Box(if (detached.selecting) Modifier.spentChrome() else Modifier) { detached.content() }
            }
          }
          ChromePiece(CommandsPiece, namespace, shown, backdrop, Modifier.tracksWidening(widening)) {
            // Quando il tasto entra nella capsula (un'attivita' su un telefono stretto) arriva come gli altri, dopo il vetro, e non gia' pieno.
            if (!apart) GalleryChromeSlot(visible = inside, arrives = wasApart[0], waitForTurn = insideAfterDone) { detached.content() }
            CompositionLocalProvider(LocalGalleryChromeWidening provides widening) { kept() }
          }
        }
      }
    }
  }
}

/**
 * Il comando com'era quando e' cominciata la selezione, finche' dura. In selezione la capsula porta solo «Fine», e il tasto deve soltanto rientrarci:
 * un'attivita' che comincia o finisce li' ([GalleryChromeDetachedCommand.crowded]) lo farebbe svanire o uscire per 400 ms, e la griglia che si ferma in
 * fondo un attimo dopo il tocco ([GalleryChromeDetachedCommand.visible]) lo toglierebbe mentre la capsula e' lontana.
 */
@Composable
private fun GalleryChromeDetachedCommand.beforeSelecting(): GalleryChromeDetachedCommand {
  val before = remember { arrayOf(this) }
  SideEffect { if (!selecting) before[0] = this }
  return if (selecting) before[0] else this
}

/**
 * Se il tasto staccato si vede, **un passo dopo** la capsula quando e' la selezione a cambiarla. L'engine fa nascere e rientrare un vetro solo da un
 * vicino a 16 dp: nello stesso momento in cui la capsula si stringe su «Fine» il tasto resterebbe lontano e svanirebbe sul posto. Cosi' invece entrando
 * in selezione le scorre accanto e rientra quando lei e' arrivata; uscendo la capsula si riapre, e il tasto ne nasce. Se intanto la pagina ha ripreso a
 * scorrere, nasce quando si ferma.
 */
@Composable
private fun GalleryChromeDetachedCommand.shownInTurn(wanted: Boolean, capsuleTurn: () -> Boolean): Boolean {
  var settled by remember { mutableStateOf(selecting) }
  val scale = LocalFluidMotionPolicy.current.durationScale
  val latest = rememberUpdatedState(moving)
  LaunchedEffect(selecting, scale) {
    if (settled != selecting) {
      val turn = (TurnMillis * scale).toLong()
      if (selecting) {
        delay(turn)
      } else {
        // La pagina ferma da [ChromeRestMillis] e il turno finiscono insieme: da fermi il tasto nasce dopo il turno, non piu' tardi.
        delay(turn - ChromeRestMillis)
        awaitGalleryChromeRest { latest.value() }
        // Se intanto la capsula e' cambiata da sola (un'attivita', la nuvola), anche il suo turno: finisce anch'esso a pagina ferma.
        snapshotFlow(capsuleTurn).first { !it }
      }
      settled = selecting
    }
  }
  return wanted && !settled
}

/**
 * [GalleryChromeDetachedCommand.visible] (com'era al tocco, in selezione), ma **dopo la capsula** quando cambiano nello stesso fotogramma e il tasto e'
 * staccato ([apart]). L'engine fa nascere e rientrare un vetro solo da un vicino a 16 dp dal suo arrivo: se la capsula si stringe (la nuvola che va via
 * mentre si torna in fondo) il tasto svanirebbe sul posto. Cosi' aspetta il suo turno, come uscendo dalla selezione: la capsula arriva, la pagina e'
 * ferma, e poi lui nasce o rientra. Quando il tasto entra nella capsula o ci sta (un telefono stretto con un'attivita'), non aspetta, neanche se
 * un'attesa e' gia' cominciata: cambia con lei, in un viaggio solo. Quando ne esce ([exits]) cambia con lei anch'esso, ma se un'attesa e' in corso
 * (la capsula viaggia ancora per un cambio di prima) se ne va col vetro che si stringe e nasce da lei alla fine. In selezione resta com'era quando
 * e' cominciata: li' deve soltanto rientrare ([shownInTurn]). E uscendone la capsula torna da «Fine»: anche questo e' un suo cambio, e il tasto le
 * lascia il turno (una selezione piu' breve del turno lo farebbe nascere dal niente accanto a lei). Se esce proprio a «Fine»
 * ([leaving]) durante un'attesa, questa ricomincia dalla riapertura; se finisce solo un'attivita' resta la scadenza di prima.
 */
@Composable
private fun GalleryChromeDetachedCommand.visibleAfterTheCapsule(capsuleTurn: MutableState<Boolean>, apart: Boolean, exits: Boolean, leaving: Boolean): Boolean {
  val asked = beforeSelecting().visible
  // Il valore della capsula, e del tasto all'ultimo fotogramma in cui ha seguito la richiesta.
  val last = remember { arrayOf(capsule, asked) }
  val atSelection = remember { booleanArrayOf(asked) }
  var waiting by capsuleTurn
  val capsuleMoved = capsule != last[0]
  // Letto sempre, anche quando la capsula si e' appena mossa: se no la fine dell'attesa non ricompone, e il tasto resta dov'era finche' qualcos'altro
  // non ridisegna i comandi (trovato da una sequenza casuale del ricontrollo del 17/12/2026).
  val held = waiting
  val waits = ((capsuleMoved || leaving) && apart) || (leaving && exits && held)
  val now = when {
    leaving && apart -> atSelection[0]
    held && exits -> false
    // Dentro la capsula non aspetta mai, neanche un'attesa cominciata quand'era staccato (un'attivita' che comincia nel turno dell'uscita dalla
    // selezione, o nell'attesa della nuvola): entra con lei, in un viaggio solo, e non vi lascia un posto vuoto (ricontrollo del 18/12/2026).
    waits || (held && apart) -> last[1] as Boolean
    else -> asked
  }
  // Ogni turno ha il suo numero: un cambio nuovo durante l'attesa la fa ricominciare, e ogni attesa cominciata finisce.
  val turns = remember { intArrayOf(0) }
  val turn = if (waits) turns[0] + 1 else turns[0]
  SideEffect {
    last[0] = capsule
    turns[0] = turn
    if (!selecting) atSelection[0] = now
    if (waits) {
      last[1] = now
      waiting = true
    } else if (held && exits) {
      last[1] = false
    } else if (!held) {
      last[1] = asked
    }
  }
  val scale = LocalFluidMotionPolicy.current.durationScale
  val latest = rememberUpdatedState(moving)
  LaunchedEffect(turn) {
    if (turn == 0) return@LaunchedEffect
    // Lo scrivono tutti e due, l'effetto qui e quello sopra: chi arriva prima non conta.
    waiting = true
    // Il turno della capsula, e alla fine la pagina ferma da [ChromeRestMillis]: un dito che intanto riprende a scorrere lo allunga.
    delay((TurnMillis * scale).toLong() - ChromeRestMillis)
    awaitGalleryChromeRest { latest.value() }
    waiting = false
  }
  return if (selecting) atSelection[0] else now
}

/** Cio' che il layout dei comandi sa e la composizione no: quanto sono larghi adesso, e quante volte sono cambiati (ogni cambio e' un viaggio). */
@Stable
private class ChromePlane {
  var width by mutableIntStateOf(0)
    private set
  private var trips by mutableIntStateOf(0)
  private var arrived by mutableIntStateOf(0)

  /** La larghezza di [width] senza osservarla: la scrive la misura, che non deve dipendere da se stessa. */
  private var last = 0
  private var count = 0

  fun measured(width: Int) {
    if (width == last) return
    if (last != 0) trips = ++count
    last = width
    this.width = width
  }

  /**
   * Lo stile da mostrare: [style] **due fotogrammi dopo**, e mentre il vetro viaggia quello con cui e' partito. L'engine tiene la pellicola della
   * partenza fino all'arrivo, e un inchiostro nuovo sopra la pellicola vecchia potrebbe essere scuro su scuro: cosi' i due restano la coppia scelta
   * insieme. I due fotogrammi servono quando il tono cambia proprio mentre i comandi cambiano: il viaggio si scopre solo misurando, e «Fine» prende
   * la sua misura un fotogramma dopo la selezione. In viaggio una coppia tiene almeno 3:1 su qualunque foto (il minimo della pellicola), la soglia delle icone.
   */
  @Composable
  fun steady(style: GalleryChromeStyle): GalleryChromeStyle {
    var shown by remember { mutableStateOf(style) }
    val trip = trips
    // Le animazioni rallentate dal sistema rallentano anche il viaggio dell'engine.
    val scale = LocalFluidMotionPolicy.current.durationScale
    LaunchedEffect(trip, scale) {
      if (trip != arrived) {
        delay((JourneyMillis * scale).toLong())
        arrived = trip
      }
    }
    LaunchedEffect(style, trip == arrived) {
      withFrameNanos { }
      withFrameNanos { if (trips == arrived) shown = style }
    }
    return shown
  }
}

/**
 * Lo stile per l'inchiostro: quello della pellicola [shown] un fotogramma dopo, perche' l'engine mette una pellicola nuova al fotogramma seguente e il
 * contenuto subito. Senza, a ogni giro del tono un fotogramma mostra l'inchiostro nuovo sulla pellicola vecchia (fino a 1,1:1).
 */
@Composable
private fun inkAfterTheGlass(shown: GalleryChromeStyle): GalleryChromeStyle {
  var ink by remember { mutableStateOf(shown) }
  // Dentro il fotogramma e non dopo: scritto alla ripresa arriverebbe in quello ancora seguente, dopo la pellicola.
  LaunchedEffect(shown) { withFrameNanos { ink = shown } }
  return ink
}

/**
 * Il posto del contenitore: **largo sempre uguale e fermo contro il bordo finale**, mentre per la riga che lo ospita e' largo quanto i comandi. L'engine
 * muove i vetri nelle coordinate del contenitore: se l'origine si spostasse quando un tasto entra o esce (un contenitore stretto sui comandi, allineato
 * a destra), lui animerebbe uno spostamento che sullo schermo non c'e', e la capsula scivolerebbe via di 60 dp e piu' a ogni cambio.
 */
@Composable
private fun ChromePlaneBox(plane: ChromePlane, modifier: Modifier, content: @Composable () -> Unit) {
  Layout(content = content, modifier = modifier) { measurables, constraints ->
    val bounded = constraints.hasBoundedWidth
    val container = measurables.single().measure(constraints.copy(minWidth = if (bounded) constraints.maxWidth else 0, minHeight = 0))
    // Letta dopo la misura dei comandi, che l'ha appena scritta.
    val width = if (bounded) plane.width else container.width
    layout(constraints.constrainWidth(width), container.height) { container.placeRelative(width - container.width, 0) }
  }
}

/** Un tasto che si vede ancora ma non c'e' piu': non prende tocchi (un doppio tocco su «Seleziona» gli finirebbe sopra) e TalkBack non lo trova. */
internal fun Modifier.spentChrome(): Modifier = clearAndSetSemantics { }.pointerInput(Unit) {
  awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

/** I comandi contro il bordo finale del contenitore, e la loro larghezza a chi lo posa ([ChromePlaneBox]). */
private fun Modifier.againstTheEnd(plane: ChromePlane): Modifier = layout { measurable, constraints ->
  val row = measurable.measure(constraints.copy(minWidth = 0))
  plane.measured(row.width)
  val room = if (constraints.hasBoundedWidth) constraints.maxWidth else row.width
  layout(room, row.height) { row.placeRelative(room - row.width, 0) }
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
  modifier: Modifier = Modifier,
  content: @Composable RowScope.() -> Unit,
) {
  Row(
    modifier = modifier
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

/** Quanto dura un viaggio del vetro fino all'arrivo vero, coda compresa (a vista ~540 ms, l'arrivo entro 1.010): fin li' l'engine non cambia pellicola. */
internal const val JourneyMillis = 1_100L

/**
 * Il turno del tasto staccato: dopo quanto la capsula che cambia per la selezione e' a meno di 8 dp dall'arrivo, la distanza a cui l'engine unisce i
 * due vetri. Misurato fotogramma per fotogramma: 300 ms bastano con due icone, 360 con tre; quattro, il massimo della Libreria, stanno nei 400.
 */
internal const val TurnMillis = 400L

/** Da quanto la pagina dev'essere ferma perche' la capsula cambi forma ([awaitGalleryChromeRest]): piu' di una pausa fra due strisciate. */
const val ChromeRestMillis = 120L

/** Fin dove il testo lascia posto al tasto staccato anche a 360 dp: la data ha forme corte che entrano (`LibraryChromeDateFitTest`). */
private const val RoomyFontScale = 1.3f
private const val RoomyWidthDp = 480

/**
 * Sotto questa larghezza la capsula piena e il tasto staccato toglierebbero alla data il posto che le serve: a 360 dp le resterebbero 36 dp e ne
 * vuole 48, a 400 dp col testo a 1,3x «20 ott 11» finiva coi puntini. A 411 dp le date provate stanno intere a 1x e a 1,3x.
 */
private const val CrowdedWidthDp = 411

private const val CommandsPiece = "comandi"
private const val DetachedPiece = "staccato"
