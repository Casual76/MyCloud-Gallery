package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.haptics.FluidHapticEvent
import dev.antigravity.fluidengine.ui.haptics.rememberFluidHaptics
import dev.pampa.mycloudgallery.feature.library.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fase H (D10) e audit 7 (cantiere 1): **tira per aggiornare**, dai due bordi della pagina. Aggiorna la Libreria (rilettura del telefono, del NAS e
 * un giro di backup con le regole di sempre: lo decide chi ospita la griglia).
 *  - **Dal bordo alto**, il gesto naturale (stile Google Foto): il dito scende quando la lista e' gia' in cima (per una lista pigra: primo elemento,
 *    scostamento zero). Lo spostamento e' negativo: la lista scende e lo spazio si apre sotto la chrome in alto.
 *  - **Oltre il fondo** (fase H): la Libreria ha i piu' recenti in fondo, quindi continuare a tirare verso l'alto quando si e' gia' sul fondo
 *    aggiorna. Lo spostamento e' positivo: la lista sale e lo spazio si apre sopra il posto della pillola.
 *  - **Anche senza lista** (la Libreria vuota, un filtro senza foto): [GridPullRefreshBox] rende il contenuto fermo trascinabile, e i due gesti valgono.
 *  - **Accessibile**: un comando esplicito "Aggiorna la libreria" per TalkBack e Switch Access, e un annuncio a inizio e fine (regione viva).
 *
 * Il bordo e' quello del bordo elastico dell'engine (`FluidEdgeOverscrollState`): **uno spostamento solo**, la gomma di UIKit
 * `f(x) = x·d·c / (d + c·x)` con `c = 0,55` e l'asintoto al 24% dell'altezza della vista, la soglia a [GridPullDefaults.Trigger] (76 dp,
 * `FluidScreenDefaults.RefreshTrigger`) di spostamento visivo e, oltre la soglia, [GridPullDefaults.Hold] (56 dp) aperti finche' dura il lavoro.
 *
 *  - Segue il dito **senza molla nel mezzo** (lezione di P2): lo spostamento del fotogramma e' quello del dito; la molla parte al rilascio, con i
 *    token di `FluidMotion` (`DampingChrome`, `ResponseStandard`), in uno scope suo: un tocco che arriva non la lascia a meta'.
 *  - Solo il dito (`NestedScrollSource.UserInput`); i resti di un lancio arrivano al bordo come prima (lo stiramento della piattaforma).
 *  - Prima di scorrere la lista, un dito che torna indietro richiude lo spostamento (dai due bordi).
 *  - Superare la soglia da' un colpo d'aptica (una volta; si riarma se si torna sotto).
 *  - Mentre un aggiornamento e' in corso lo spazio resta aperto **finche' il lavoro finisce davvero** (al piu' [GridPullDefaults.MaxHoldMillis], un
 *    tetto di sicurezza, non un'attesa fissa) e il gesto non ne fa partire un altro.
 *  - Non costa niente quando non si tira: lo stato si legge nel blocco del layer, e l'indicatore si compone solo mentre c'e' qualcosa da mostrare.
 */
@Stable
internal class GridPullState(private val scope: CoroutineScope, private val reducedMotion: Boolean) : NestedScrollConnection {

  /** Da quale bordo si tira adesso. */
  enum class Edge { TOP, BOTTOM }

  /** Com'e' finito l'ultimo aggiornamento (per l'annuncio). */
  enum class Outcome { DONE, STILL_RUNNING }

  /**
   * Lo spostamento visivo della lista, in pixel, con il segno: positivo = verso l'alto (tiro oltre il fondo), negativo = verso il basso (tiro dal
   * bordo alto). Si legge nel blocco del layer, mai in composizione: chi lo applica fa `translationY = -offsetPx`.
   */
  var offsetPx by mutableFloatStateOf(0f)
    private set

  /** Vero mentre l'aggiornamento chiesto dal gesto (o dal comando) lavora: lo spazio resta aperto e l'indicatore gira. */
  var refreshing by mutableStateOf(false)
    private set

  /** L'esito dell'ultimo aggiornamento finito, finche' l'annuncio non e' stato letto; null a riposo. */
  var outcome by mutableStateOf<Outcome?>(null)
    internal set

  internal var triggerPx: Float = 0f
  internal var holdPx: Float = 0f
  private var dimensionPx: Float = 0f
  private var rawPx: Float = 0f
  private var armed = false
  private var settle: Job? = null

  /** Il gesto vale adesso (non in selezione, non durante un pinch). */
  internal var enabled: () -> Boolean = { true }

  /** I bordi da cui si puo' tirare: di serie tutti e due. */
  internal var fromTop: Boolean = true
  internal var fromBottom: Boolean = true

  /** Il lavoro dell'aggiornamento: lo spazio resta aperto finche' finisce (al piu' [GridPullDefaults.MaxHoldMillis]). */
  internal var onRefresh: (suspend () -> Unit)? = null

  /** La soglia e' stata superata (l'aptica). */
  internal var onArmed: () -> Unit = {}

  /** Il bordo del tiro in corso (o dell'aggiornamento aperto), null a riposo. */
  val edge: Edge? get() = when {
    offsetPx < 0f -> Edge.TOP
    offsetPx > 0f -> Edge.BOTTOM
    else -> null
  }

  /** Quanto manca alla soglia, da 0 a 1: guida l'indicatore. */
  val progress: Float get() = if (triggerPx <= 0f) 0f else (abs(offsetPx) / triggerPx).coerceIn(0f, 1f)

  fun updateViewport(heightPx: Int) {
    dimensionPx = (heightPx * MaximumBounceFraction).coerceAtLeast(0f)
  }

  override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    if (source != NestedScrollSource.UserInput || refreshing) return Offset.Zero
    val offset = offsetPx
    val consumed = when {
      // Tiro oltre il fondo aperto e il dito torna verso i piu' vecchi (in giu'): prima si richiude lo spostamento, poi scorre la lista.
      offset > 0f && available.y > 0f -> min(available.y, offset)
      // Tiro dal bordo alto aperto e il dito torna su: idem, dall'altra parte.
      offset < 0f && available.y < 0f -> max(available.y, offset)
      else -> return Offset.Zero
    }
    settle?.cancel()
    applyOffset(offset - consumed)
    return Offset(0f, consumed)
  }

  override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if (source != NestedScrollSource.UserInput || refreshing || dimensionPx <= 0f || onRefresh == null) return Offset.Zero
    // Il resto quando la lista non ha piu' strada: verso l'alto sul fondo (il dito sale), verso il basso in cima (il dito scende).
    val leftover = available.y
    if (leftover == 0f || !enabled()) return Offset.Zero
    val fromTopEdge = leftover > 0f
    if ((fromTopEdge && !fromTop) || (!fromTopEdge && !fromBottom)) return Offset.Zero
    // Un tiro aperto dall'altro bordo non cambia verso qui: lo richiude [onPreScroll].
    if ((fromTopEdge && offsetPx > 0f) || (!fromTopEdge && offsetPx < 0f)) return Offset.Zero
    settle?.cancel()
    rawPx += abs(leftover)
    val visual = rubberBand(rawPx, dimensionPx)
    offsetPx = if (fromTopEdge) -visual else visual
    noteThreshold()
    return Offset(0f, leftover)
  }

  override suspend fun onPreFling(available: Velocity): Velocity {
    if (offsetPx == 0f || refreshing) return Velocity.Zero
    release()
    // Il rilascio di un tiro non lancia la lista: la velocita' e' del bordo.
    return available
  }

  /** Il dito si alza (anche fermo: il lancio parte comunque, a velocita' zero). Oltre la soglia l'aggiornamento parte. */
  internal fun release() {
    val work = onRefresh
    if (armed && abs(offsetPx) >= triggerPx && work != null) {
      armed = false
      start(work, if (offsetPx < 0f) -holdPx else holdPx)
    } else {
      armed = false
      settle?.cancel()
      settle = scope.launch { settleTo(0f) }
    }
  }

  /**
   * Audit 7: l'aggiornamento chiesto **senza gesto** (il comando per TalkBack e Switch Access, una scorciatoia): lo spazio si apre dal bordo alto e
   * l'indicatore gira come per un tiro. Falso se non si puo' (gia' in corso, nessun lavoro, gesto non valido adesso).
   */
  internal fun refreshNow(): Boolean {
    val work = onRefresh ?: return false
    if (refreshing || !enabled()) return false
    armed = false
    start(work, -holdPx)
    return true
  }

  private fun start(work: suspend () -> Unit, hold: Float) {
    refreshing = true
    outcome = null
    settle?.cancel()
    settle = scope.launch {
      val begin = System.nanoTime()
      settleTo(hold)
      // L'esito vero: lo spazio resta aperto finche' il lavoro finisce. Il tetto e' solo una sicura (un lavoro che non torna piu').
      val finished = withTimeoutOrNull(GridPullDefaults.MaxHoldMillis) { runCatching { work() } } != null
      // Lo spazio resta aperto almeno un attimo: un aggiornamento istantaneo non sembra un gesto andato a vuoto.
      val elapsed = (System.nanoTime() - begin) / NanosPerMilli
      if (elapsed < GridPullDefaults.MinHoldMillis) delay(GridPullDefaults.MinHoldMillis - elapsed)
      refreshing = false
      outcome = if (finished) Outcome.DONE else Outcome.STILL_RUNNING
      settleTo(0f)
    }
  }

  /** Solo per i test e gli screenshot: lo spostamento come se il dito avesse tirato fin li' (positivo dal fondo, negativo dal bordo alto). */
  internal fun pullTo(visualPx: Float) {
    applyOffset(visualPx)
    noteThreshold()
  }

  private fun noteThreshold() {
    if (triggerPx <= 0f) return
    val reached = abs(offsetPx) >= triggerPx
    if (!armed && reached) {
      armed = true
      onArmed()
    } else if (armed && !reached) {
      armed = false
    }
  }

  private fun applyOffset(value: Float) {
    val limit = max(0f, dimensionPx)
    val clamped = value.coerceIn(-limit, limit)
    offsetPx = clamped
    rawPx = inverseRubberBand(abs(clamped), dimensionPx)
  }

  private suspend fun settleTo(target: Float) {
    if (offsetPx == target) return
    if (reducedMotion || dimensionPx <= 0f) {
      applyOffset(target)
      return
    }
    animate(
      initialValue = offsetPx,
      targetValue = target,
      animationSpec = FluidMotion.pixels(FluidMotion.DampingChrome, FluidMotion.ResponseStandard),
    ) { value, _ -> offsetPx = value.coerceIn(-dimensionPx, dimensionPx) }
    applyOffset(target)
  }

  internal companion object {
    /** La resistenza iniziale della gomma (quella dell'engine, `OverscrollResistance`). */
    const val Resistance = 0.55f

    /** L'asintoto della gomma: il 24% dell'altezza della vista (`MaximumBounceFraction` dell'engine). */
    const val MaximumBounceFraction = 0.24f

    private const val NanosPerMilli = 1_000_000L

    /** La gomma di UIKit: [raw] pixel di dito danno questo spostamento, mai oltre [dimension]. */
    fun rubberBand(raw: Float, dimension: Float): Float {
      if (dimension <= 0f || raw <= 0f) return 0f
      return raw * dimension * Resistance / (dimension + Resistance * raw)
    }

    /** L'inversa: quanti pixel di dito servono per lo spostamento [visual]. */
    fun inverseRubberBand(visual: Float, dimension: Float): Float {
      if (dimension <= 0f || visual <= 0f) return 0f
      val v = visual.coerceAtMost(dimension * 0.999f)
      return v * dimension / (Resistance * (dimension - v))
    }
  }
}

/** Le misure del tiro: quelle del tira-per-aggiornare dell'engine (`FluidScreenDefaults`). */
internal object GridPullDefaults {
  /** La soglia: spostamento visivo oltre il quale il rilascio aggiorna (`FluidScreenDefaults.RefreshTrigger`). */
  val Trigger: Dp = 76.dp

  /** Lo spazio che resta aperto mentre l'aggiornamento lavora (`FluidScreenDefaults.RefreshHold`). */
  val Hold: Dp = 56.dp

  /** Il diametro dell'indicatore (`RefreshIndicatorSize` di `FluidScreen`). */
  val IndicatorSize: Dp = 24.dp

  /**
   * Lo spazio resta aperto almeno tanto; e al piu' tanto, ma **solo come sicura** (audit 7): di norma si chiude quando il lavoro finisce davvero
   * (`LibraryRefresh` torna con l'esito vero entro i suoi tetti). Prima si chiudeva a vuoto dopo 2,5 s qualunque fosse l'esito.
   */
  const val MinHoldMillis: Long = 600L
  const val MaxHoldMillis: Long = 20_000L

  /** Per quanto l'annuncio dell'esito resta nella regione viva prima di tornare al comando. */
  const val AnnounceMillis: Long = 4_000L
}

/**
 * L'indicatore del tiro: lo spinner dell'engine (`FluidSpinner`, i raggi che si rivelano col dito, come nel tira-per-aggiornare di `FluidScreen`)
 * a meta' dello spazio aperto: sopra [bottomPadding] (il posto della pillola) per il tiro oltre il fondo, sotto [topPadding] (la chrome in alto)
 * per il tiro dal bordo alto. Si compone solo mentre il bordo e' spostato o l'aggiornamento lavora; lo spostamento si legge nel blocco del layer.
 */
@Composable
internal fun BoxScope.GridPullIndicator(state: GridPullState, bottomPadding: Dp, topPadding: Dp = 0.dp) {
  val shown by remember(state) { derivedStateOf { state.offsetPx != 0f || state.refreshing } }
  if (!shown) return
  val fromTop by remember(state) { derivedStateOf { state.offsetPx < 0f } }
  val refreshing = state.refreshing
  Box(
    modifier = Modifier
      .align(if (fromTop) Alignment.TopCenter else Alignment.BottomCenter)
      .padding(top = if (fromTop) topPadding else 0.dp, bottom = if (fromTop) 0.dp else bottomPadding)
      .graphicsLayer {
        val opened = abs(state.offsetPx)
        alpha = if (state.refreshing) 1f else smoothStep((state.progress / RevealFraction).coerceIn(0f, 1f))
        val half = opened / 2f - GridPullDefaults.IndicatorSize.toPx() / 2f
        translationY = if (state.offsetPx < 0f) half else -half
      }
      .testTag(GridPullIndicatorTag),
  ) {
    FluidSpinner(size = GridPullDefaults.IndicatorSize, progress = if (refreshing) null else { { state.progress } })
  }
}

internal const val GridPullIndicatorTag = "griglia-aggiorna"

/** Il comando "Aggiorna" per TalkBack e Switch Access (e la regione viva che annuncia l'esito). */
internal const val GridPullCommandTag = "griglia-aggiorna-comando"

/**
 * Audit 7 (cantiere 1): il tira-per-aggiornare di una pagina intera, **dai due bordi**: la griglia della Libreria, la Libreria vuota, un filtro senza
 * foto. Il [content] si sposta con il tiro (nel blocco del layer, niente ricomposizioni); l'indicatore vive nello spazio che si apre, fra
 * [topPadding] (la chrome in alto) e [bottomPadding] (il posto della pillola). Senza [onRefresh] il gesto e il comando non ci sono (la struttura
 * resta la stessa: il contenuto non si ricompone da capo quando il comando va e viene).
 *
 * Il [content] deve far arrivare qui i resti dello scorrimento: una lista lo fa da sola; un contenuto fermo (uno stato vuoto) con
 * [staticContent] vero, che lo rende trascinabile anche se non ha niente da scorrere.
 *
 * Per TalkBack e Switch Access c'e' un comando esplicito, "Aggiorna la libreria", che fa lo stesso lavoro del gesto e mostra lo stesso indicatore;
 * lo stesso nodo e' una regione viva che annuncia l'inizio e la fine (o che l'aggiornamento continua in sottofondo, se ha superato il tetto).
 *
 * @param enabled il gesto vale adesso (non in selezione, non durante un pinch).
 */
@Composable
internal fun GridPullRefreshBox(
  onRefresh: (suspend () -> Unit)?,
  modifier: Modifier = Modifier,
  topPadding: Dp = 0.dp,
  bottomPadding: Dp = 0.dp,
  staticContent: Boolean = false,
  enabled: () -> Boolean = { true },
  content: @Composable BoxScope.() -> Unit,
) {
  val scope = rememberCoroutineScope()
  val reducedMotion = LocalFluidMotionPolicy.current.reducedMotion
  val haptics = rememberFluidHaptics()
  val density = LocalDensity.current
  val currentOnRefresh by rememberUpdatedState(onRefresh)
  val currentEnabled by rememberUpdatedState(enabled)
  // La struttura non cambia quando il comando va e viene (la ricerca aperta): il contenuto (la griglia) non si ricompone da capo.
  val state = remember(scope, reducedMotion) {
    GridPullState(scope, reducedMotion).apply {
      this.enabled = { currentEnabled() }
      onArmed = { haptics.play(FluidHapticEvent.Threshold) }
    }
  }
  val refreshable = onRefresh != null
  SideEffect {
    state.triggerPx = with(density) { GridPullDefaults.Trigger.toPx() }
    state.holdPx = with(density) { GridPullDefaults.Hold.toPx() }
    state.onRefresh = if (refreshable) ({ currentOnRefresh?.invoke() }) else null
  }
  Box(
    modifier = modifier
      .fillMaxSize()
      .nestedScroll(state)
      .onSizeChanged { state.updateViewport(it.height) },
  ) {
    if (staticContent) {
      // Un contenuto fermo non scorre: lo si mette in uno scorrimento alto quanto la pagina (niente da scorrere, tutto resto), cosi' il dito
      // arriva al tiro dai due bordi e il contenuto tiene la sua misura (centrato come prima).
      BoxWithConstraints(modifier = Modifier.fillMaxSize().graphicsLayer { translationY = -state.offsetPx }) {
        val page = maxHeight
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          Box(modifier = Modifier.fillMaxWidth().height(page), content = content)
        }
      }
    } else {
      Box(modifier = Modifier.fillMaxSize().graphicsLayer { translationY = -state.offsetPx }, content = content)
    }
    GridPullIndicator(state, bottomPadding = bottomPadding, topPadding = topPadding)
    if (refreshable) GridPullCommand(state, Modifier.align(Alignment.TopCenter).padding(top = topPadding))
  }
}

/**
 * Il comando per TalkBack e Switch Access: un nodo minuscolo (nessun disegno) con il ruolo di pulsante, "Aggiorna la libreria". Mentre lavora dice
 * "Aggiornamento della libreria in corso"; alla fine annuncia l'esito per qualche secondo ("Libreria aggiornata", o che continua in sottofondo),
 * poi torna al comando. E' una regione viva: il cambio si legge anche senza spostare il fuoco.
 */
@Composable
private fun GridPullCommand(state: GridPullState, modifier: Modifier) {
  val command = stringResource(R.string.library_refresh_command)
  val running = stringResource(R.string.library_refresh_running)
  val done = stringResource(R.string.library_refresh_done)
  val stillRunning = stringResource(R.string.library_refresh_still_running)
  val outcome = state.outcome
  val label = when {
    state.refreshing -> running
    outcome == GridPullState.Outcome.DONE -> done
    outcome == GridPullState.Outcome.STILL_RUNNING -> stillRunning
    else -> command
  }
  if (outcome != null) {
    LaunchedEffect(outcome) {
      delay(GridPullDefaults.AnnounceMillis)
      state.outcome = null
    }
  }
  Box(
    modifier = modifier
      .size(1.dp)
      .clearAndSetSemantics {
        testTag = GridPullCommandTag
        contentDescription = label
        role = Role.Button
        liveRegion = LiveRegionMode.Polite
        onClick(label = command) { state.refreshNow() }
      },
  )
}

/** Quanto della soglia serve perche' l'indicatore sia del tutto visibile (come in `FluidScreen`). */
private const val RevealFraction = 0.55f

private fun smoothStep(t: Float): Float = t * t * (3f - 2f * t)
