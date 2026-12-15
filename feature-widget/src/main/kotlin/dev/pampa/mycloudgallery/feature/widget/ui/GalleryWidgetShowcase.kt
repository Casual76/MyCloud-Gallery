package dev.pampa.mycloudgallery.feature.widget.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.ColorUtils
import androidx.glance.LocalContext as GlanceLocalContext
import androidx.glance.LocalSize as GlanceLocalSize
import androidx.glance.action.Action
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.widget.EngineWidgetPalette
import dev.antigravity.fluidengine.widget.FluidWidgetEntry
import dev.antigravity.fluidengine.widget.FluidWidgetPreview
import dev.antigravity.fluidengine.widget.FluidWidgetShowcase
import dev.antigravity.fluidengine.widget.FluidWidgetShowcaseStrings
import dev.antigravity.fluidengine.widget.FluidWidgetSize
import dev.antigravity.fluidengine.widget.engineWidgetPalette
import dev.antigravity.fluidengine.widget.resolveEngineWidgetLayout
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAccent
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.widget.contract.WidgetSize
import dev.pampa.mycloudgallery.core.widget.contract.WidgetSlot
import dev.pampa.mycloudgallery.feature.widget.R
import dev.pampa.mycloudgallery.feature.widget.contract.WidgetUiCell
import dev.pampa.mycloudgallery.feature.widget.contract.WidgetUiState
import dev.pampa.mycloudgallery.feature.widget.frame.WidgetFrame
import dev.pampa.mycloudgallery.feature.widget.frame.WidgetFrameCell
import dev.pampa.mycloudgallery.feature.widget.frame.WidgetSizing
import dev.pampa.mycloudgallery.feature.widget.glance.GalleryWidgetReceiver
import dev.pampa.mycloudgallery.feature.widget.tap.WidgetTapIntents
import kotlin.math.roundToInt

// LA VETRINA DEL WIDGET (Fase 2, Blocco 2E): vive in `:feature-widget` perche' Glance ed `engine-widget` sono confinati
// qui (`Phase10ArchitectureTest`). Mostra le tre taglie (Piccolo 2x2 = 1 cella, Medio 4x2 = fila da 4, Grande 4x4 = copertina + 6 celle)
// componendo il vero `GalleryWidgetContent` con dati sintetici derivati dalla sola palette del kit (`engineWidgetPalette`):
// nessuna foto dell'utente, nessun titolo o luogo personale, nessun colore o misura scritta a mano (`NoHandWrittenStyleTest`).

/** Vetrina del widget «MyCloud Gallery» da incorporare in Impostazioni → Widget. */
@Composable
fun GalleryWidgetShowcase(
  modifier: Modifier = Modifier,
  settings: EngineSettings = EngineSettings(),
) {
  val context = LocalContext.current
  val title = stringResource(R.string.widget_label)
  val description = stringResource(R.string.widget_picker_description)
  val entry = remember(context, title, description, settings) {
    FluidWidgetEntry(
      provider = ComponentName(context, GalleryWidgetReceiver::class.java),
      title = title,
      description = description,
      preview = FluidWidgetPreview.Glance { GalleryWidgetShowcasePreview(settings) },
      sizes = FluidWidgetSize.all(FluidLanguage.Italian),
    )
  }
  val strings = remember { FluidWidgetShowcaseStrings.of(FluidLanguage.Italian) }
  FluidWidgetShowcase(
    entries = listOf(entry),
    appName = title,
    strings = strings,
    modifier = modifier,
  )
}

/** Anteprima Glance per la taglia corrente (`GlanceLocalSize`), composta con il vero layout `GalleryWidgetContent`. */
@Composable
private fun GalleryWidgetShowcasePreview(settings: EngineSettings) {
  val context = GlanceLocalContext.current
  val dpSize = GlanceLocalSize.current
  val widgetSize = WidgetSizing.classify(dpSize.width.value.roundToInt(), dpSize.height.value.roundToInt())
  val palette = engineWidgetPalette(context, settings, GalleryAccent.Amethyst)
  val layout = resolveEngineWidgetLayout(dpSize)
  val frame = remember(context, widgetSize, palette) { showcaseFrameFor(context, widgetSize, palette) }
  val actions = remember(context) { ShowcaseWidgetActions(context) }
  GalleryWidgetContent(frame = frame, palette = palette, layout = layout, actions = actions)
}

/** Costruisce un fotogramma sintetico (zero dati personali) con la disposizione effettiva di [WidgetGridPlan] per [size]. */
internal fun showcaseFrameFor(context: Context, size: WidgetSize, palette: EngineWidgetPalette): WidgetFrame {
  val count = size.cells
  val label = context.getString(R.string.widget_label)
  val uiCells = List(count) { index ->
    val kind = if (index == VIDEO_SAMPLE_INDEX && count > 1) MediaKind.VIDEO else MediaKind.PHOTO
    WidgetUiCell(index = index, kind = kind, localDay = SAMPLE_DAY)
  }
  val frameCells = List(count) { index ->
    WidgetFrameCell(bitmap = syntheticSampleTile(context, palette, index), description = label)
  }
  return WidgetFrame(
    slot = WidgetSlot(SHOWCASE_SLOT_ID),
    state = WidgetUiState.Photos(size = size, cells = uiCells),
    cells = frameCells,
    title = null,
    message = null,
  )
}

/** Disegna una piastrella fotografica sintetica (cielo e profilo di colline) derivata esclusivamente dai ruoli di [palette]. */
private fun syntheticSampleTile(context: Context, palette: EngineWidgetPalette, variant: Int): Bitmap {
  val tones = listOf(
    palette.primaryTone.container to palette.accent,
    palette.secondaryTone.container to palette.primaryTone.content,
    palette.successTone.container to palette.accent,
    palette.warningTone.container to palette.secondaryTone.content,
    palette.accentContainer to palette.primaryTone.content,
    palette.neutralTone.container to palette.onSurfaceVariant,
    palette.primaryTone.container to palette.successTone.content,
  )
  val (topProvider, bottomProvider) = tones[variant % tones.size]
  val topArgb = topProvider.getColor(context).toArgb()
  val bottomArgb = bottomProvider.getColor(context).toArgb()
  val cardArgb = palette.card.getColor(context).toArgb()
  val skyTop = ColorUtils.blendARGB(topArgb, cardArgb, SKY_TOP_BLEND)
  val skyBottom = ColorUtils.blendARGB(bottomArgb, topArgb, SKY_BOTTOM_BLEND)
  val hillBack = ColorUtils.blendARGB(bottomArgb, cardArgb, HILL_BACK_BLEND)
  val hillFront = ColorUtils.blendARGB(bottomArgb, topArgb, HILL_FRONT_BLEND)
  val sunTint = ColorUtils.blendARGB(cardArgb, topArgb, SUN_BLEND)

  val width = SAMPLE_TILE_WIDTH_PX
  val height = SAMPLE_TILE_HEIGHT_PX
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  val paint = Paint(Paint.ANTI_ALIAS_FLAG)

  paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), skyTop, skyBottom, Shader.TileMode.CLAMP)
  canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
  paint.shader = null

  // Sole stilizzato in posizione diversa per variante, così ogni cella della griglia è visivamente distinta.
  paint.color = sunTint
  val sunX = width * (0.24f + ((variant * 19) % 52) / 100f)
  val sunY = height * (0.24f + ((variant * 11) % 22) / 100f)
  canvas.drawCircle(sunX, sunY, height * SUN_RADIUS_FRACTION, paint)

  // Due profili di colline sfalsati.
  val crestShift = ((variant % 4) - 1.5f) * width * 0.08f
  paint.color = hillBack
  val backPath = Path().apply {
    moveTo(0f, height.toFloat())
    lineTo(0f, height * 0.66f)
    quadTo(width * 0.35f + crestShift, height * 0.44f, width.toFloat(), height * 0.68f)
    lineTo(width.toFloat(), height.toFloat())
    close()
  }
  canvas.drawPath(backPath, paint)

  paint.color = hillFront
  val frontPath = Path().apply {
    moveTo(0f, height.toFloat())
    lineTo(0f, height * 0.78f)
    quadTo(width * 0.68f - crestShift, height * 0.56f, width.toFloat(), height * 0.76f)
    lineTo(width.toFloat(), height.toFloat())
    close()
  }
  canvas.drawPath(frontPath, paint)

  return bitmap
}

private class ShowcaseWidgetActions(context: Context) : WidgetActions {
  private val open: Action = WidgetTapIntents.openAppAction(context)

  override fun cell(index: Int): Action = open

  override val openApp: Action get() = open
}

private const val SHOWCASE_SLOT_ID: Int = 1
private const val SAMPLE_DAY: Int = 20260101
private const val VIDEO_SAMPLE_INDEX: Int = 2
private const val SAMPLE_TILE_WIDTH_PX: Int = 160
private const val SAMPLE_TILE_HEIGHT_PX: Int = 120
private const val SKY_TOP_BLEND: Float = 0.25f
private const val SKY_BOTTOM_BLEND: Float = 0.35f
private const val HILL_BACK_BLEND: Float = 0.28f
private const val HILL_FRONT_BLEND: Float = 0.15f
private const val SUN_BLEND: Float = 0.30f
private const val SUN_RADIUS_FRACTION: Float = 0.12f
