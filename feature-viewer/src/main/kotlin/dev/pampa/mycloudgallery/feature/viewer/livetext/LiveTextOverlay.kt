package dev.pampa.mycloudgallery.feature.viewer.livetext

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarAction
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.viewer.R
import dev.pampa.mycloudgallery.feature.viewer.page.ZoomableMediaState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import dev.antigravity.fluidengine.ui.fluid.icons.ContentCopy
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.pampa.mycloudgallery.core.designsystem.icons.SelectAll

/**
 * Il testo dal vivo disegnato sopra la foto della pagina corrente (D43): il velo sulle righe ("Testo"), la selezione con le maniglie e la
 * barra "Copia · Seleziona tutto · Condividi testo". Sta **fuori** dalla trasformazione dello zoom e ne rifa i conti a ogni
 * fotogramma ([ZoomableMediaState.contentMapping]): le maniglie restano da 48 dp a ogni livello di zoom e seguono lo spostamento (E-V13).
 *
 * Non fa niente se lo stato non e' di questa pagina: il testo di un media non compare mai su un altro (E-H1).
 */
@Composable
internal fun LiveTextOverlay(
  controller: LiveTextController,
  id: MediaId,
  zoom: ZoomableMediaState,
  aspect: Float,
  modifier: Modifier = Modifier,
) {
  if (controller.owner != id) return
  val state = controller.state
  if (state !is LiveTextState.Highlighted && state !is LiveTextState.Selecting && state !is LiveTextState.Actions) return
  val geometry = controller.geometry(id, aspect) ?: return
  BoxWithConstraints(modifier.fillMaxSize()) {
    val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val mapping = zoom.contentMapping(size, aspect)
    val scheme = MaterialTheme.colorScheme
    val scrim = scheme.scrim.copy(alpha = VEIL_SCRIM_ALPHA)
    val lineWash = scheme.primary.copy(alpha = LINE_WASH_ALPHA)
    val lineBorder = scheme.primary.copy(alpha = LINE_BORDER_ALPHA)
    val selected = scheme.primary.copy(alpha = SELECTED_ALPHA)
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val pad = mapping.pxToImageHeights(PAD_DP * density)
    val holes = remember { Path() }
    if (state is LiveTextState.Highlighted) {
      Canvas(Modifier.fillMaxSize()) {
        // Migrazione R35 Fase 5A-2 (D-R35-1, modello FluidLiveTextOverlay): il velo scuro oscura le aree senza testo
        // ritagliando le righe in senso orario così le righe contigue si sommano; il testo resta nitido con un bordo fine.
        holes.rewind()
        val lineQuads = ArrayList<List<Offset>>(state.layout.lines.size)
        for (line in state.layout.lines.indices) {
          val q = geometry.lineQuad(line, pad)
          if (q.size >= 3) {
            lineQuads += q
            addClockwiseQuad(holes, q, mapping)
          }
        }
        clipPath(holes, ClipOp.Difference) { drawRect(scrim) }
        val border = Stroke(LINE_BORDER_WIDTH.toPx())
        for (q in lineQuads) {
          fillQuad(q, mapping, lineWash)
          strokeQuad(q, mapping, lineBorder, border)
        }
      }
    }
    // Un solo punto di chiamata per "maniglie in movimento" e "barra": se cambiasse il punto di chiamata, la maniglia che si sta
    // trascinando verrebbe ricreata a meta' gesto e il trascinamento si perderebbe.
    val selection = controller.selection
    if (selection != null) {
      SelectionLayer(controller, geometry, selection, mapping, aspect, selected, showBar = state is LiveTextState.Actions)
    }
  }
}

@Composable
private fun SelectionLayer(
  controller: LiveTextController,
  geometry: LiveTextGeometry,
  selection: TextSelection,
  mapping: ContentMapping,
  aspect: Float,
  color: androidx.compose.ui.graphics.Color,
  showBar: Boolean,
) {
  val density = androidx.compose.ui.platform.LocalDensity.current.density
  val pad = mapping.pxToImageHeights(PAD_DP * density)
  val quads = TextSelections.spans(geometry, selection).map { (line, first, last) -> geometry.quad(line, first, last, pad) }
  Canvas(Modifier.fillMaxSize()) { quads.forEach { fillQuad(it, mapping, color) } }
  LiveTextHandle(HandleSide.Start, geometry.handle(selection.from, atEnd = false), mapping, aspect, controller)
  LiveTextHandle(HandleSide.End, geometry.handle(selection.to, atEnd = true), mapping, aspect, controller)
  if (showBar) {
    val screen = quads.flatten().map(mapping::imageToScreen)
    if (screen.isNotEmpty()) {
      val bounds = androidx.compose.ui.geometry.Rect(
        screen.minOf { it.x }, screen.minOf { it.y }, screen.maxOf { it.x }, screen.maxOf { it.y },
      )
      LiveTextBar(controller, aspect, bounds, mapping.size)
    }
  }
}

private fun DrawScope.fillQuad(quad: List<Offset>, mapping: ContentMapping, color: androidx.compose.ui.graphics.Color) {
  if (quad.size < 3) return
  val path = Path()
  quad.map(mapping::imageToScreen).forEachIndexed { index, p -> if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
  path.close()
  drawPath(path, color)
}

private fun DrawScope.strokeQuad(
  quad: List<Offset>,
  mapping: ContentMapping,
  color: androidx.compose.ui.graphics.Color,
  stroke: Stroke,
) {
  if (quad.size < 3) return
  val path = Path()
  quad.map(mapping::imageToScreen).forEachIndexed { index, p -> if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
  path.close()
  drawPath(path, color, style = stroke)
}

/** Aggiunge il quadrilatero in senso orario sullo schermo così le righe adiacenti si uniscono senza annullarsi nel ritaglio. */
private fun addClockwiseQuad(target: Path, quad: List<Offset>, mapping: ContentMapping) {
  val pts = quad.map(mapping::imageToScreen)
  if (pts.size < 3) return
  var signedArea = 0f
  for (i in pts.indices) {
    val a = pts[i]
    val b = pts[(i + 1) % pts.size]
    signedArea += a.x * b.y - b.x * a.y
  }
  val ordered = if (signedArea >= 0f) pts else pts.asReversed()
  ordered.forEachIndexed { index, p -> if (index == 0) target.moveTo(p.x, p.y) else target.lineTo(p.x, p.y) }
  target.close()
}

/**
 * Una maniglia: il bersaglio e' da 48 dp (D43, D46), la parte che si vede e' una goccia sotto il bordo del testo. Il dito la tira
 * dal punto della riga che ha toccato: la selezione si aggancia alla parola piu' vicina, anche su un'altra riga, nell'ordine di lettura.
 */
@Composable
private fun LiveTextHandle(side: HandleSide, handle: LiveTextGeometry.Handle, mapping: ContentMapping, aspect: Float, controller: LiveTextController) {
  val currentMapping by rememberUpdatedState(mapping)
  val currentHandle by rememberUpdatedState(handle)
  val tip = mapping.imageToScreen(handle.tip)
  val label = stringResource(if (side == HandleSide.Start) R.string.livetext_handle_start else R.string.livetext_handle_end)
  val color = MaterialTheme.colorScheme.primary
  Box(
    modifier = Modifier
      .offset { IntOffset((tip.x - HANDLE_TARGET.toPx() / 2f).roundToInt(), (tip.y + HANDLE_GAP.toPx()).roundToInt()) }
      .size(HANDLE_TARGET)
      .semantics { contentDescription = label }
      .pointerInput(side) {
        var anchor = Offset.Zero
        var total = Offset.Zero
        detectDragGestures(
          onDragStart = {
            anchor = currentMapping.imageToScreen(currentHandle.anchor)
            total = Offset.Zero
            controller.beginDrag(side)
          },
          onDrag = { change, amount ->
            change.consume()
            total += amount
            controller.dragTo(currentMapping.screenToImage(anchor + total), aspect)
          },
          onDragEnd = { controller.endDrag() },
          onDragCancel = { controller.endDrag() },
        )
      },
  ) {
    Canvas(Modifier.fillMaxSize()) {
      // La goccia sta in cima al bersaglio, subito sotto il bordo del testo: il resto del quadrato da 48 dp e' per il dito.
      val center = Offset(size.width / 2f, HANDLE_RADIUS.toPx() + HANDLE_GAP.toPx())
      drawCircle(color, radius = HANDLE_RADIUS.toPx(), center = center)
    }
  }
}

/** La barra sopra la selezione (sotto, se non c'e' posto): tre azioni da 48 dp con la loro etichetta per TalkBack. */
@Composable
private fun LiveTextBar(
  controller: LiveTextController,
  aspect: Float,
  bounds: androidx.compose.ui.geometry.Rect,
  page: Size,
) {
  val clipLabel = stringResource(R.string.livetext_clip_label)
  val copy = stringResource(R.string.livetext_bar_copy)
  val selectAll = stringResource(R.string.livetext_bar_select_all)
  val share = stringResource(R.string.livetext_bar_share)
  val actions = remember(copy, selectAll, share, clipLabel, controller, aspect) {
    listOf(
      GalleryBarAction(FluidIcons.ContentCopy, copy, { controller.copySelection(clipLabel) }),
      GalleryBarAction(FluidIcons.SelectAll, selectAll, { controller.selectAll(aspect) }),
      GalleryBarAction(FluidIcons.IosShare, share, controller::shareSelection),
    )
  }
  val density = androidx.compose.ui.platform.LocalDensity.current.density
  val gap = BAR_GAP.value * density
  val margin = BAR_MARGIN.value * density
  val handleRoom = (HANDLE_GAP + HANDLE_TARGET).value * density
  // La barra e' un figlio normale: a decidere dove va e' il contenitore, che misura la barra e la mette sopra la selezione (o sotto, se
  // sopra non c'e' posto). Un `layout` sulla barra stessa la farebbe grande quanto la pagina per il vetro.
  Layout(
    content = { LiveTextBarContent(actions) },
    modifier = Modifier.fillMaxSize(),
  ) { measurables, constraints ->
    val placeable = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
    val x = (bounds.center.x - placeable.width / 2f).coerceIn(margin, max(margin, page.width - placeable.width - margin))
    val above = bounds.top - placeable.height - gap
    val y = if (above >= margin) above else min(bounds.bottom + handleRoom, page.height - placeable.height - margin)
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x.roundToInt(), y.roundToInt()) }
  }
}

/**
 * La capsula con le tre azioni: come `GalleryActionBar` (bersagli da 48 dp, etichetta per TalkBack) ma **senza vetro**. Il vetro campiona lo
 * sfondo, e questa barra sta dentro la pagina, che e' essa stessa la sorgente dello sfondo: il vetro dentro la sua sorgente si ridisegna
 * all'infinito. Una tinta piena dello schema, leggibile su qualunque foto.
 */
@Composable
private fun LiveTextBarContent(actions: List<GalleryBarAction>) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .clip(FluidCapsuleShape)
      .background(scheme.surfaceContainerHigh)
      .padding(horizontal = BAR_PADDING),
    horizontalArrangement = Arrangement.spacedBy(BAR_SPACING),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    actions.forEach { action ->
      Box(
        modifier = Modifier
          .size(HANDLE_TARGET)
          .semantics { contentDescription = action.contentDescription }
          .fluidPressable(onClick = action.onClick, role = Role.Button, focusShape = FluidCapsuleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(imageVector = action.icon, contentDescription = null, modifier = Modifier.size(BAR_GLYPH), tint = scheme.onSurface)
      }
    }
  }
}

/** Il bersaglio di una maniglia e di un'azione della barra: 48 dp (D43, D46). */
internal val HANDLE_TARGET: Dp = 48.dp
private val HANDLE_GAP: Dp = 4.dp
private val HANDLE_RADIUS: Dp = 7.dp
private val BAR_GAP: Dp = 12.dp
private val BAR_PADDING: Dp = 6.dp
private val BAR_SPACING: Dp = 4.dp
private val BAR_GLYPH: Dp = 24.dp
private val BAR_MARGIN: Dp = 8.dp
private const val PAD_DP = 2f
private val LINE_BORDER_WIDTH: Dp = 1.dp
private const val VEIL_SCRIM_ALPHA = 0.45f
private const val LINE_WASH_ALPHA = 0.10f
private const val LINE_BORDER_ALPHA = 0.75f
private const val SELECTED_ALPHA = 0.34f
