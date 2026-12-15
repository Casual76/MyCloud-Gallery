package dev.pampa.mycloudgallery.feature.viewer.page

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidPageSource
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidViewerContent
import dev.antigravity.fluidengine.viewer.FluidViewerDocument
import dev.antigravity.fluidengine.viewer.FluidViewerOptions
import dev.antigravity.fluidengine.viewer.FluidViewerRegistry
import dev.antigravity.fluidengine.viewer.FluidViewerSource
import dev.pampa.mycloudgallery.core.designsystem.motion.GalleryGlassGrowth
import dev.pampa.mycloudgallery.core.designsystem.motion.GalleryGlassMotion
import dev.pampa.mycloudgallery.core.designsystem.viewer.GalleryViewerChromeDefaults
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.feature.viewer.R
import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import dev.antigravity.fluidengine.ui.fluid.icons.ChevronLeft
import dev.antigravity.fluidengine.ui.fluid.icons.ChevronRight
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons

/**
 * Classificazione dei formati grafici speciali gestiti da `:engine-viewer-graphics` nel viewer:
 * - TIFF multipagina (navigazione «Pagina X di N»);
 * - SVG/SVGZ vettoriale (rendering vettoriale + scacchiera trasparenza);
 * - Photoshop PSD/PSB (composito completo + scacchiera trasparenza).
 *
 * M6: i Camera RAW (CR2/CR3/NEF/ARW) vengono gia' decodificati a piena risoluzione anteprima una sola volta
 * dalla pipeline (`PipelineViewerImageSource` + `RawFullPreviewDecoder`), evitando una doppia decodifica da 64+ MB.
 * I formati standard (JPEG, PNG, HEIC, AVIF, WebP, GIF, BMP, DNG gestiti da piattaforma, video)
 * restituiscono `false` e restano integralmente su Telephoto / `ImageDecoder` / Media3.
 */
internal object SpecialGraphicFormats {

  private val SPECIAL_MIMES = setOf(
    "image/tiff",
    "image/x-tiff",
    "image/svg+xml",
    "image/svg+xml-compressed",
    "image/vnd.adobe.photoshop",
    "image/x-photoshop",
    "image/psd",
  )

  fun isSpecialGraphic(mime: String?): Boolean =
    mime?.substringBefore(';')?.trim()?.lowercase() in SPECIAL_MIMES

  fun syntheticNameFor(mime: String?): String = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
    "image/tiff", "image/x-tiff" -> "document.tiff"
    "image/svg+xml" -> "vector.svg"
    "image/svg+xml-compressed" -> "vector.svgz"
    "image/vnd.adobe.photoshop", "image/x-photoshop", "image/psd" -> "image.psd"
    else -> "graphic.bin"
  }
}

/**
 * Apre un documento grafico esteso via [FluidViewerRegistry.open] solo quando la pagina e' attiva e ha un [uri] locale.
 * Chiude sempre la risorsa sottostante (`FluidViewerDocument.close()`) al cambio di URI, alla disattivazione, all'uscita
 * e in caso di cancellazione durante `withContext(Dispatchers.IO)` (M2: nessun leak di fd o copia temporanea).
 *
 * Wave A2 (P2-3): [onFailed] dice che il documento non si apre (errore o contenuto `Unknown`): la pagina, che per questi formati non
 * chiede la nitida alla pipeline (sarebbe una seconda decodifica dello stesso file), torna allora alla pipeline.
 */
@Composable
internal fun rememberGraphicsDocument(
  uri: Uri?,
  mime: String?,
  active: Boolean,
  maxPixels: Long = DEFAULT_GRAPHIC_MAX_PIXELS,
  onFailed: () -> Unit = {},
): FluidViewerDocument? {
  val context = LocalContext.current
  val failed by rememberUpdatedState(onFailed)
  val special = active && uri != null && SpecialGraphicFormats.isSpecialGraphic(mime)
  var document by remember(uri, mime, special) { mutableStateOf<FluidViewerDocument?>(null) }

  LaunchedEffect(uri, mime, special, maxPixels) {
    val targetUri = if (special) uri else null
    if (targetUri == null) {
      document?.closeQuietly()
      document = null
      return@LaunchedEffect
    }
    val openedRef = AtomicReference<FluidViewerDocument?>(null)
    var handedOff = false
    try {
      val opened = withContext(Dispatchers.IO) {
        val source = FluidViewerSource.of(
          context = context,
          uri = targetUri,
          name = SpecialGraphicFormats.syntheticNameFor(mime),
          mimeType = mime,
          maxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
        )
        val doc = try {
          FluidViewerRegistry.open(
            context = context,
            source = source,
            options = FluidViewerOptions(
              imageMaxPixels = maxPixels.coerceAtLeast(1L),
              sourceMaxCopyBytes = MAX_GRAPHIC_COPY_BYTES,
            ),
          )
        } catch (t: Throwable) {
          source.closeQuietly()
          throw t
        }
        // M2: registra subito il documento prima del punto di controllo della cancellazione: se `withContext`
        // lancia `CancellationException` subito dopo, il `finally` esterno chiude comunque `doc`.
        openedRef.set(doc)
        ensureActive()
        doc
      }
      if (opened.content is FluidViewerContent.Unknown) {
        document = null
        failed()
      } else {
        document = opened
        handedOff = true
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      document = null
      failed()
    } finally {
      if (!handedOff) {
        openedRef.getAndSet(null)?.closeQuietly()
      }
    }
  }

  DisposableEffect(document) {
    val owned = document
    onDispose { owned?.closeQuietly() }
  }

  return document
}

/**
 * Disegna un [FluidViewerContent.Image] (`SvgPainter` vettoriale, PSD/PSB o RAW a piena risoluzione)
 * centrato con le sue proporzioni e, se [FluidViewerContent.Image.transparent], con una scacchiera chiara dietro
 * i soli bordi dell'immagine per mantenere leggibili i tratti scuri su sfondo nero.
 */
@Composable
internal fun GraphicsImageContent(
  content: FluidViewerContent.Image,
  fallbackAspect: Float,
  modifier: Modifier = Modifier,
) {
  val ratio = (content.aspectRatio?.takeIf { it.isFinite() && it > 0f } ?: fallbackAspect).takeIf { it > 0f } ?: 1f
  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Box(modifier = Modifier.aspectRatio(ratio)) {
      if (content.transparent) {
        TransparencyCheckerboard(modifier = Modifier.fillMaxSize())
      }
      content.draw()
    }
  }
}

/**
 * Disegna un TIFF multipagina ([FluidPageSource]) renderizzando la pagina corrente alla risoluzione dello schermo.
 */
@Composable
internal fun GraphicsMultipageContent(
  pages: FluidPageSource,
  pageIndex: Int,
  screen: IntSize,
  fallback: ImageBitmap?,
  fallbackAspect: Float,
  modifier: Modifier = Modifier,
  onPageSize: (IntSize) -> Unit = {},
) {
  val safeIndex = pageIndex.coerceIn(0, (pages.count - 1).coerceAtLeast(0))
  var rendered by remember(pages, safeIndex) { mutableStateOf<Pair<ImageBitmap, Float>?>(null) }

  LaunchedEffect(pages, safeIndex, screen) {
    if (pages.count <= 0 || screen.width <= 0 || screen.height <= 0) return@LaunchedEffect
    rendered = try {
      withContext(Dispatchers.IO) {
        val raw = pages.size(safeIndex)
        val target = fitPageTarget(raw, screen, DEFAULT_GRAPHIC_MAX_PIXELS)
        val bitmap = pages.render(safeIndex, target)
        val aspect = if (raw.height > 0) raw.width.toFloat() / raw.height else fallbackAspect
        Triple(bitmap, aspect, raw)
      }.let { (bitmap, aspect, raw) ->
        if (raw.width > 0 && raw.height > 0) onPageSize(raw)
        bitmap to aspect
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    val active = rendered
    when {
      active != null -> FitBitmap(bitmap = active.first, aspect = active.second, quality = FilterQuality.High)
      fallback != null -> FitBitmap(bitmap = fallback, aspect = fallbackAspect, quality = FilterQuality.High)
    }
  }
}

/** Capsula Liquid Glass per sfogliare le pagine di un TIFF multipagina (`Pagina 1 di N`), nascosta col chrome. */
@Composable
internal fun MultipageTiffPill(
  pageIndex: Int,
  pageCount: Int,
  visible: Boolean,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedVisibility(
    visible = visible && pageCount > 1,
    enter = GalleryGlassMotion.enter(GalleryGlassGrowth.Height),
    exit = GalleryGlassMotion.exit(GalleryGlassGrowth.Height),
    modifier = modifier
      .navigationBarsPadding()
      .padding(bottom = MultipagePillBottomInset),
  ) {
    val counter = stringResource(
      R.string.viewer_page_counter,
      GalleryNumbers.format(pageIndex + 1),
      GalleryNumbers.format(pageCount),
    )
    Surface(
      shape = FluidCapsuleShape,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 4.dp,
      modifier = Modifier.testTag(MULTIPAGE_PILL_TAG),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(horizontal = 6.dp),
      ) {
        IconButton(
          onClick = onPrevious,
          enabled = pageIndex > 0,
          modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
          Icon(
            imageVector = FluidIcons.ChevronLeft,
            contentDescription = stringResource(R.string.viewer_page_previous),
          )
        }
        Text(
          text = counter,
          style = MaterialTheme.typography.labelLarge,
          modifier = Modifier
            .padding(horizontal = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        )
        IconButton(
          onClick = onNext,
          enabled = pageIndex + 1 < pageCount,
          modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
          Icon(
            imageVector = FluidIcons.ChevronRight,
            contentDescription = stringResource(R.string.viewer_page_next),
          )
        }
      }
    }
  }
}

/**
 * La scacchiera dietro le immagini trasparenti. Wave A2 (P2-3): un solo `drawRect` con uno shader che ripete un riquadro 2x2 (prima un
 * `drawRect` per ogni casella: su un SVG a tutto schermo oltre 3.000 chiamate a fotogramma, rifatte a ogni passo dello zoom). Il riquadro si
 * costruisce una volta per misura e colori ([drawWithCache]).
 */
@Composable
private fun TransparencyCheckerboard(modifier: Modifier = Modifier) {
  val light = MaterialTheme.colorScheme.surfaceContainerLowest
  val dark = MaterialTheme.colorScheme.surfaceContainerHigh
  Spacer(
    modifier = modifier.drawWithCache {
      val brush = checkerboardBrush(tilePx = 12.dp.roundToPx().coerceAtLeast(4), light = light, dark = dark)
      onDrawBehind { drawRect(brush = brush) }
    },
  )
}

/** Il riquadro 2x2 della scacchiera (chiara in alto a sinistra, come le caselle (riga + colonna) pari) ripetuto in entrambe le direzioni. */
internal fun checkerboardBrush(tilePx: Int, light: Color, dark: Color): ShaderBrush {
  val tile = tilePx.coerceAtLeast(1)
  val side = tile * 2
  val image = ImageBitmap(side, side)
  val canvas = androidx.compose.ui.graphics.Canvas(image)
  val paint = Paint().apply { color = light }
  canvas.drawRect(0f, 0f, side.toFloat(), side.toFloat(), paint)
  paint.color = dark
  canvas.drawRect(tile.toFloat(), 0f, side.toFloat(), tile.toFloat(), paint)
  canvas.drawRect(0f, tile.toFloat(), tile.toFloat(), side.toFloat(), paint)
  return ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated))
}

internal fun fitPageTarget(raw: IntSize, screen: IntSize, maxPixels: Long): IntSize {
  val w = raw.width.coerceAtLeast(1)
  val h = raw.height.coerceAtLeast(1)
  val maxSide = max(screen.width, screen.height).coerceAtLeast(1)
  var scale = 1.0
  scale = min(scale, maxSide.toDouble() / max(w, h))
  scale = min(scale, sqrt(maxPixels.coerceAtLeast(1L).toDouble() / (w.toDouble() * h)))
  return IntSize(
    width = max(1, (w * scale).roundToInt()),
    height = max(1, (h * scale).roundToInt()),
  )
}

private fun Closeable.closeQuietly() {
  try {
    close()
  } catch (_: Exception) {
  }
}

internal const val MULTIPAGE_PILL_TAG = "viewer_multipage_tiff_pill"
private const val DEFAULT_GRAPHIC_MAX_PIXELS = 16L * 1024 * 1024
private const val MAX_GRAPHIC_COPY_BYTES = 128L * 1024 * 1024
private val MultipagePillBottomInset = GalleryViewerChromeDefaults.BottomMargin + 48.dp + 16.dp
