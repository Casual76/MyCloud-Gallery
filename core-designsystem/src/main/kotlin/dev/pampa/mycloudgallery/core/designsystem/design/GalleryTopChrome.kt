package dev.pampa.mycloudgallery.core.designsystem.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.icons.ArrowBackIos
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.pampa.mycloudgallery.core.designsystem.R
import kotlin.math.abs

// La chrome in alto delle pagine della galleria (G2, docs/grafica-progetto.md §12): la direzione C, "vetro adattivo". Nata per la
// Libreria e le griglie delle Raccolte (`GridTopChrome` di feature-library), sta qui dalla Fase 4B (P16) perche' la usano anche le
// pagine della 4B (feature-nas) senza una copia. Una struttura sola:
//
//  - UNA riga sotto la barra di stato, senza barra: (indietro) | etichetta | capsula dei comandi. Dietro, la sfumatura del colore
//    della pagina (lo "scroll edge effect"), dentro il fondale: il vetro la vede;
//  - ogni pezzo sceglie da se' pellicola e inchiostro dal contenuto che gli passa sotto ([GalleryChromeContent]: i ThumbHash delle
//    celle di una griglia, mai i pixel), con l'opacita' minima che tiene 4,5:1 sul caso peggiore; senza contenuto noto vale il caso
//    peggiore assoluto (nero e bianco pieni).

/**
 * Il contenuto che passa sotto la chrome adattiva (una griglia di miniature). Tutto in pixel del contenuto, che parte da
 * [chromeOriginInWindow] nella finestra.
 */
interface GalleryChromeContent {
  /** Una chiave delle righe sotto [bounds]: cambia solo quando sotto entra o esce una riga (lo stile si ricalcola solo allora). */
  fun chromeRowsUnder(bounds: Rect): Long

  /** I colori del contenuto sotto [bounds] (per una griglia: i ThumbHash delle celle sulla pagina [page], col testo [text]). */
  fun chromeContentUnder(bounds: Rect, page: Color, text: Color): ContentRange

  /** Dove sta l'origine del contenuto nella finestra. */
  val chromeOriginInWindow: Offset

  /** Cambia quando cambia cio' che il contenuto mostra (la vista della griglia): la scelta si rifa'. Letto in composizione. */
  val chromeContentVersion: Any?

  /**
   * Wave A1: vero mentre il contenuto si muove (scorrimento, lancio, barra di scorrimento, pizzico). Finche' e' vero la chrome adattiva non
   * rifa' la scelta da capo a ogni riga che entra sotto: tiene quella di adesso finche' regge la soglia ([rememberAdaptiveChromeStyle]).
   * Falso di serie (un contenuto che non lo dice si ricalcola come prima).
   */
  fun chromeContentMoving(): Boolean = false
}

/**
 * Lo stile adattivo di un pezzo di chrome che sta su [bounds] (pixel del contenuto): si ricalcola solo quando sotto entra o esce una
 * riga, dai colori del [content] composti con il velo [veil] (la sfumatura di bordo alla quota del bordo basso del pezzo). Senza
 * contenuto ([content] nullo: una pagina senza miniature con ThumbHash) vale il caso peggiore.
 *
 * **Nessuna coppia mostrata per strada scende sotto la soglia** (GS-5, review della beta): la scelta nuova vale dalla composizione
 * che la calcola. L'inchiostro e la polarita' cambiano in un fotogramma, e una pellicola che deve farsi piu' densa lo fa subito; solo
 * una pellicola che puo' **alleggerirsi** lo fa con la molla standard ([adaptiveFilmAlpha]). Prima inchiostro e pellicola si animavano
 * separatamente: fra le due polarita', a meta' strada, il testo stava a 2,56:1.
 *
 * **Mentre il contenuto si muove** ([contentMoving]: scorrimento, lancio, barra di scorrimento, pizzico; Wave A1, 120 Hz) la scelta non si
 * rifa' da capo: a ogni riga che entra sotto il pezzo si controlla soltanto che la scelta di adesso tenga ancora la soglia sul contenuto
 * nuovo ([holdOrRaise]); se non la tiene, la pellicola si fa piu' densa (stessa polarita', subito), e solo se nemmeno il tetto basta si
 * sceglie da capo. Niente alleggerimenti e niente cambi di polarita' per strada, quindi niente ricomposizioni della chrome a ogni riga: la
 * scelta piena (che puo' alleggerire, con la molla) torna a gesto finito. La soglia vale sempre, fermi o in movimento.
 *
 * Il conto (le righe sotto, i colori, la scelta) sta dentro uno stato derivato: chi posa la chrome si ricompone solo quando la scelta
 * cambia davvero. L'opacita' della molla non si legge qui ([GalleryChromeStyle.filmAlpha]): la legge il vetro del pezzo.
 */
@Composable
fun rememberAdaptiveChromeStyle(
  content: GalleryChromeContent?,
  bounds: Rect?,
  veil: Color?,
  contentMoving: () -> Boolean = { content?.chromeContentMoving() == true },
): GalleryChromeStyle {
  val palette = GalleryChromeStyles.adaptivePalette()
  val scheme = MaterialTheme.colorScheme
  val page = scheme.background
  val text = scheme.onSurface
  val darkTheme = GlassDefaults.isDarkSurface()
  val version = content?.chromeContentVersion
  val chooser = remember(palette) { AdaptiveChooser(AdaptiveMemo(palette)) }
  val moving = rememberUpdatedState(contentMoving)
  val choice by remember(content, bounds, veil, version, page, text, darkTheme, chooser) {
    // Solo righe e movimento seguono lo scorrimento. Gli altri ingressi sono già chiavi di remember.
    val inputs = Inputs(content, bounds, veil, version, page, text)
    derivedStateOf {
      chooser.choose(
        inputs = inputs,
        // Inputs distingue già il caso senza contenuto o limiti. La chiave resta un Long primitivo anche qui.
        rows = if (content != null && bounds != null) content.chromeRowsUnder(bounds) else 0L,
        moving = moving.value(),
        defaultDark = !darkTheme,
      ) {
        val raw = if (content == null || bounds == null) palette.unknown else content.chromeContentUnder(bounds, page, text)
        if (veil == null) raw else ContentRange(raw.samples.map { veil.compositeOver(it) })
      }
    }
  }
  val reduced = LocalFluidMotionPolicy.current.reducedMotion
  val motion = remember { AdaptiveFilmMotion(choice) }
  LaunchedEffect(choice.darkInk, choice.film.alpha, reduced) { motion.follow(choice, reduced) }
  val shown = choice
  val filmAlpha = remember(motion, shown) { derivedStateOf { motion.shownAlpha(shown) } }
  return remember(shown, scheme, filmAlpha) { GalleryChromeStyles.adaptiveFor(shown, scheme).copy(filmAlpha = filmAlpha) }
}

/** Gli ingressi di una scelta oltre alle righe sotto: se cambiano (un'altra vista, il velo, il tema), la scelta si rifa'. */
private data class Inputs(val content: Any?, val bounds: Rect?, val veil: Color?, val version: Any?, val page: Color, val text: Color)

/**
 * La scelta del vetro adattivo di un pezzo, ricordata fra un fotogramma e l'altro (Wave A1): lo stato derivato la chiede a ogni fotogramma
 * di uno scorrimento (le righe sotto si leggono dalla posizione della lista), e qui si rifa' solo quando cambiano le righe sotto, gli
 * ingressi o il movimento. Non e' uno stato osservabile: e' la memoria del conto, che non cambia il risultato a parita' di ingressi.
 */
private class AdaptiveChooser(private val memo: AdaptiveMemo) {
  private var inputs: Inputs? = null
  private var rows: Long = 0L
  private var moving = false
  private var choice: AdaptiveInk? = null
  private var dark: Boolean? = null

  fun choose(inputs: Inputs, rows: Long, moving: Boolean, defaultDark: Boolean, range: () -> ContentRange): AdaptiveInk {
    val last = choice
    if (last != null && inputs == this.inputs && rows == this.rows && moving == this.moving) return last
    val under = range()
    val previousDark = dark ?: defaultDark
    val next = (if (moving && last != null) memo.holdOrRaise(last, under) else null) ?: memo.adapt(under, previousDark)
    this.inputs = inputs
    this.rows = rows
    this.moving = moving
    choice = next
    dark = next.darkInk
    return next
  }
}

/**
 * L'opacita' della pellicola da mostrare mentre il vetro adattivo va verso la scelta [to] (GS-5): [animated] e' l'opacita' che la molla
 * sta portando, valida per la polarita' [animatedDark].
 *  - se la polarita' e' cambiata, quella di [to]: la pellicola di prima e' dell'altro colore e sotto l'inchiostro nuovo non regge;
 *  - se no, **mai meno** di quella di [to], che e' il minimo che tiene la soglia sul contenuto nuovo: una pellicola che deve crescere
 *    arriva subito, una che puo' calare cala con la molla (e un rimbalzo della molla sotto il minimo non si mostra).
 * Funzione pura: il percorso si verifica campionato, senza comporre (`GalleryTopChromeTest`).
 */
internal fun adaptiveFilmAlpha(animated: Float, animatedDark: Boolean, to: AdaptiveInk): Float =
  if (animatedDark != to.darkInk) to.film.alpha else maxOf(animated, to.film.alpha)

/** La molla dell'opacita' della pellicola di un pezzo di chrome, con la polarita' per cui vale. */
private class AdaptiveFilmMotion(initial: AdaptiveInk) {
  private val alpha = Animatable(initial.film.alpha, visibilityThreshold = AlphaThreshold)
  private var dark by mutableStateOf(initial.darkInk)

  /** Cio' che si mostra adesso, gia' sopra la soglia per [choice]. Wave A1: la legge il vetro del pezzo, non la composizione di chi lo posa. */
  fun shownAlpha(choice: AdaptiveInk): Float = adaptiveFilmAlpha(alpha.value, dark, choice)

  /** Porta la molla verso [choice]: con la molla solo se la pellicola si alleggerisce nella stessa polarita'. */
  suspend fun follow(choice: AdaptiveInk, reduced: Boolean) {
    val target = choice.film.alpha
    if (reduced || dark != choice.darkInk || alpha.value <= target) {
      alpha.snapTo(target)
      dark = choice.darkInk
    } else {
      alpha.animateTo(target, FluidMotion.standard())
    }
  }
}

/** La molla dell'opacita' si ferma a un millesimo dal valore: un passo che non si vede. */
private const val AlphaThreshold = 0.001f

/**
 * Le ultime scelte di [GalleryLegibility.adapt] di un pezzo di chrome, per contenuto: lo stesso contenuto sotto (lo stesso
 * livello allo stesso punto, tornando indietro con un pinch o uno scorrimento) da' la stessa scelta senza rifare le due
 * ricerche. E' la stessa funzione pura, ricordata: il risultato non cambia.
 */
private class AdaptiveMemo(private val palette: AdaptivePalette) {
  private val choices = object : LinkedHashMap<Pair<ContentRange, Boolean>, AdaptiveInk>(MemoEntries, MemoLoadFactor, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<ContentRange, Boolean>, AdaptiveInk>?): Boolean = size > MemoEntries
  }

  fun adapt(range: ContentRange, previousDark: Boolean): AdaptiveInk =
    choices.getOrPut(range to previousDark) { GalleryLegibility.adapt(range, palette, previousDark = previousDark) }

  /** [adaptiveHoldOrRaise] con la tavolozza di questo pezzo. */
  fun holdOrRaise(current: AdaptiveInk, range: ContentRange): AdaptiveInk? = adaptiveHoldOrRaise(current, range, palette)
}

/**
 * La scelta da mostrare **mentre il contenuto si muove** (Wave A1, GS-5): [current] se tiene ancora [GalleryLegibility.TextContrast] sul
 * caso peggiore di [range]; se no la stessa polarita' con la pellicola piu' densa che serve (mai meno di quella di adesso, al piu' il tetto
 * della tavolozza); null se nemmeno il tetto basta (allora si sceglie da capo, anche cambiando polarita'). Mai una coppia sotto la soglia.
 * Pura: provata senza comporre (`GalleryAdaptiveHoldTest`).
 */
internal fun adaptiveHoldOrRaise(current: AdaptiveInk, range: ContentRange, palette: AdaptivePalette): AdaptiveInk? {
  val target = GalleryLegibility.TextContrast
  if (GalleryLegibility.worstContrast(current.ink, current.film, range) >= target) return current
  val floor = current.film.alpha
  if (floor >= palette.ceiling) return null
  val alpha = GalleryLegibility.minimalFilmAlpha(current.ink, current.film, range, target, floor, palette.ceiling)
  val film = current.film.copy(alpha = alpha)
  val worst = GalleryLegibility.worstContrast(current.ink, film, range)
  return if (worst >= target) current.copy(film = film, contrast = worst) else null
}

private const val MemoEntries = 16
private const val MemoLoadFactor = 0.75f

/**
 * Lo stile del vetro adattivo per un contenuto **qualunque** (nero e bianco pieni), nella polarita' del tema: per i pezzi che corrono
 * su tutta la griglia (lo scrubber) e per le pagine senza ThumbHash. E' la pellicola piu' densa che il vetro adattivo puo' chiedere:
 * regge 4,5:1 su tutto, per costruzione.
 */
@Composable
fun rememberAnyContentChromeStyle(): GalleryChromeStyle {
  val palette = GalleryChromeStyles.adaptivePalette()
  val darkTheme = GlassDefaults.isDarkSurface()
  val choice = remember(palette, darkTheme) { GalleryLegibility.adapt(palette.unknown, palette, previousDark = !darkTheme) }
  return GalleryChromeStyles.adaptive(choice)
}

/**
 * L'altezza della chrome in alto, barra di stato compresa: e' la linea sotto cui comincia il contenuto e su cui si legge la sezione.
 * Cresce con il testo grande, ma non dipende da cio' che l'etichetta dice ([chromeRowHeight]): non si misura, quindi non puo' fare
 * l'altalena con la sezione che legge.
 */
@Composable
fun galleryTopChromeHeight(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + chromeRowHeight()

/**
 * La riga di chrome in alto: sotto la barra di stato, [onBack] (una capsula con la freccia, se c'e'), l'etichetta con [title] e
 * [subtitle] e la capsula dei comandi ([commands], se [showCommands]). Ogni pezzo e' vetro adattivo sul [content] che gli passa
 * sotto (null = caso peggiore). [topChrome] e' [galleryTopChromeHeight]. [shorterTitles]: le forme piu' corte di [title], per
 * quando la riga e' stretta ([GalleryChromeLabel]). [shorterSubtitles]: se [subtitle] e' un riepilogo da mostrare intero o niente (GF-22),
 * le sue forme piu' corte; null = il sottotitolo si tronca con i puntini (il luogo). [contentMoving]: il contenuto sotto si muove per un
 * gesto (pinch, scorrimento); mentre e' vero l'etichetta non anima la larghezza ([GalleryChromeLabel]). [detachedCommand]: il comando che va e viene
 * (il ritorno ai recenti della Libreria), un tasto a se' che nasce dalla capsula e ci rientra ([GalleryChromeCommands]). Chi lo passa mette i
 * comandi sul piano di vetro dell'engine; null = la capsula di sempre (le altre pagine, finche' Alessio non ha visto la Libreria).
 *
 * Le icone della barra di stato seguono il tema: la sfumatura di bordo ([GalleryTopEdgeScrim]) e' densa proprio li'.
 */
@Composable
fun GalleryTopChrome(
  content: GalleryChromeContent?,
  backdrop: GlassBackdropState,
  title: String,
  subtitle: String?,
  topChrome: Dp,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
  backDescription: String = stringResource(R.string.topbar_back),
  showCommands: Boolean = true,
  shorterTitles: List<String> = emptyList(),
  shorterSubtitles: List<String>? = null,
  contentMoving: () -> Boolean = { false },
  titleAction: GalleryChromeTitleAction? = null,
  detachedCommand: GalleryChromeDetachedCommand? = null,
  commands: @Composable RowScope.() -> Unit,
) {
  val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  val page = MaterialTheme.colorScheme.background
  val density = LocalDensity.current
  var backBounds by remember { mutableStateOf<Rect?>(null) }
  // L'etichetta e la capsula cambiano larghezza con una molla (B1 della beta): i loro limiti, che scelgono lo stile adattivo, si
  // aggiornano solo quando si spostano di almeno [BoundsSlack] (o cambiano quota), non a ogni fotogramma della molla. Lo stile si
  // ricalcola comunque solo quando sotto entra o esce una riga di celle, larghe piu' di quella tolleranza.
  val labelBounds = remember { mutableStateOf<Rect?>(null) }
  val capsuleBounds = remember { mutableStateOf<Rect?>(null) }
  val slack = with(density) { BoundsSlack.toPx() }
  val stops = galleryTopEdgeStops(statusBar, topChrome)
  // Il velo sotto un pezzo di chrome: la sfumatura della pagina alla sua opacita' piu' bassa (il bordo basso del pezzo).
  fun veilAt(bounds: Rect?): Color? = bounds?.let { page.copy(alpha = galleryEdgeAlphaAt(stops, with(density) { it.bottom.toDp() })) }
  // Wave A1: mentre il contenuto si muove (detto da chi posa la chrome o dal contenuto stesso) la scelta adattiva tiene finche' regge.
  val latestMoving = rememberUpdatedState(contentMoving)
  val moving = remember(content) { { latestMoving.value() || content?.chromeContentMoving() == true } }
  val labelStyle = rememberAdaptiveChromeStyle(content, labelBounds.value, veilAt(labelBounds.value), moving)
  val capsuleStyle = rememberAdaptiveChromeStyle(content, capsuleBounds.value, veilAt(capsuleBounds.value), moving)
  val backStyle = if (onBack != null) rememberAdaptiveChromeStyle(content, backBounds, veilAt(backBounds), moving) else null
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(top = statusBar)
      .height(chromeRowHeight())
      .padding(horizontal = GalleryChromeDefaults.EdgeMargin),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (onBack != null && backStyle != null) {
      GalleryChromeCapsule(
        style = backStyle,
        backdrop = backdrop,
        modifier = Modifier.onGloballyPositioned { backBounds = it.inChromeContent(content) }.galleryChromeTag("indietro"),
      ) {
        GalleryChromeIconButton(icon = FluidIcons.ArrowBackIos, contentDescription = backDescription, onClick = onBack)
      }
      Spacer(Modifier.width(GalleryChromeDefaults.Gap))
    }
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
      @Composable
      fun Label(onClick: (() -> Unit)?) = GalleryChromeLabel(
        title = title,
        subtitle = subtitle,
        style = labelStyle,
        backdrop = backdrop,
        modifier = Modifier.onGloballyPositioned { labelBounds.settle(it.inChromeContent(content), slack) }.galleryChromeTag("titolo"),
        shorterTitles = shorterTitles,
        shorterSubtitles = shorterSubtitles,
        contentMoving = contentMoving,
        onClick = onClick,
        onClickLabel = titleAction?.label,
      )
      // Fase H (R2): con [titleAction] l'etichetta apre il suo pannello, ancorato a lei (il pop-up della chrome, composto solo dalla prima
      // apertura: chiuso non costa niente). L'etichetta sta sempre nello stesso punto della composizione, con o senza azione: entrando in
      // selezione (l'azione sparisce) non perde il suo stato e la capsula cambia larghezza con la molla come prima (B1).
      GalleryChromePopoverAnchor(
        paneTitle = titleAction?.paneTitle.orEmpty(),
        trigger = { open -> Label(onClick = if (titleAction != null) open else null) },
        panel = { close -> titleAction?.panel?.invoke(close) },
      )
    }
    if (showCommands) {
      Spacer(Modifier.width(GalleryChromeDefaults.Gap))
      val bounds = Modifier.onGloballyPositioned { capsuleBounds.settle(it.inChromeContent(content), slack) }.galleryChromeTag("comandi")
      if (detachedCommand != null) {
        GalleryChromeCommands(style = capsuleStyle, backdrop = backdrop, modifier = bounds, detached = detachedCommand, commands = commands)
      } else {
        GalleryChromeCapsule(style = capsuleStyle, backdrop = backdrop, modifier = bounds, content = commands)
      }
    }
  }
}

/**
 * Fase H (R2): che cosa fa un tocco sull'etichetta della chrome in alto. [panel] e' il contenuto del pop-up che si apre ancorato all'etichetta
 * (riceve l'azione che lo chiude); [label] e' cio' che TalkBack dice che il tocco fa; [paneTitle] il titolo del pannello aperto.
 */
@Immutable
class GalleryChromeTitleAction(
  val label: String,
  val paneTitle: String,
  val panel: @Composable (close: () -> Unit) -> Unit,
)

/**
 * La sfumatura del colore della pagina in alto (lo "scroll edge effect", scelta 2 dell'utente: la cima segue il tema), da posare
 * **dentro** il fondale della pagina perche' il vetro sopra la veda.
 */
@Composable
fun GalleryTopEdgeScrim(topChrome: Dp, modifier: Modifier = Modifier) {
  val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  val stops = galleryTopEdgeStops(statusBar, topChrome)
  GalleryEdgeScrim(color = MaterialTheme.colorScheme.background, stops = stops, modifier = modifier.fillMaxWidth().height(stops.last().first))
}

/** Le opacita' della sfumatura della pagina in alto: piena sotto la barra di stato, leggera sotto i pezzi di chrome. */
fun galleryTopEdgeStops(statusBar: Dp, topChrome: Dp): List<Pair<Dp, Float>> =
  listOf(0.dp to EdgeTop, statusBar to EdgeStatus, topChrome to EdgeRow, topChrome + EdgeFade to 0f)

/** L'opacita' di una sfumatura a [y], interpolando fra le tappe. */
fun galleryEdgeAlphaAt(stops: List<Pair<Dp, Float>>, y: Dp): Float {
  if (y <= stops.first().first) return stops.first().second
  for (i in 1 until stops.size) {
    val (y1, a1) = stops[i]
    if (y <= y1) {
      val (y0, a0) = stops[i - 1]
      val t = if (y1 > y0) (y - y0) / (y1 - y0) else 1f
      return a0 + (a1 - a0) * t
    }
  }
  return stops.last().second
}

/**
 * Aggiorna i limiti di un pezzo di chrome solo se sono cambiati davvero: un bordo laterale spostato di piu' di [slackPx] (la larghezza
 * che anima), o la quota. Il primo valore passa sempre.
 */
internal fun MutableState<Rect?>.settle(next: Rect, slackPx: Float) {
  val now = value
  if (now == null || abs(now.left - next.left) > slackPx || abs(now.right - next.right) > slackPx || now.top != next.top || now.bottom != next.bottom) {
    value = next
  }
}

/** I limiti di un nodo nei pixel del contenuto (che parte da [GalleryChromeContent.chromeOriginInWindow]); senza, della finestra. */
fun LayoutCoordinates.inChromeContent(content: GalleryChromeContent?): Rect =
  boundsInWindow().let { b -> if (content == null) b else b.translate(-content.chromeOriginInWindow) }

// La sfumatura della pagina in alto. Densa solo sotto la barra di stato (le icone di sistema seguono il tema e non si adattano),
// leggera sotto i pezzi di chrome: il loro fondo lo garantisce la loro pellicola adattiva, e un velo forte farebbe seguire sempre il
// tema alla polarita' (misurato in G1 con il velo a 0,82-0,50: non cambiava mai).
private const val EdgeTop = 0.85f
private const val EdgeStatus = 0.55f
private const val EdgeRow = 0.15f
private val EdgeFade = 44.dp

/** La tolleranza dei limiti di un pezzo che cambia larghezza: meno di un settimo della cella piu' piccola della griglia (58 dp). */
private val BoundsSlack = 8.dp
