package dev.pampa.mycloudgallery.feature.integrations.theme

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAppearance
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

// Revisione della Wave 3 (M1): l'aspetto scelto nelle prove delle activity d'ingresso (selettore, ricezione delle condivisioni).

/** Un aspetto fisso; conta le riletture del tema comune (a ogni ritorno in primo piano). */
internal class FixedAppearance(override val current: EngineSettings) : GalleryAppearance {
  var refreshes = 0
  override val changes: Flow<EngineSettings> = flowOf(current)

  override fun refreshShared() {
    refreshes++
  }
}

/**
 * Il fondo della schermata dell'activity in due punti del bordo, fuori dal testo e dai tasti. Si disegna la finestra su una bitmap (la cattura di
 * Compose aspetta un fotogramma che un'activity aperta con `ActivityScenario` sotto Robolectric non da').
 */
internal fun Activity.backgroundSamples(): List<Color> {
  val view = window.decorView
  val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
  view.draw(Canvas(bitmap))
  return listOf(Color(bitmap.getPixel(1, view.height / 2)), Color(bitmap.getPixel(view.width - 2, view.height * 3 / 4)))
}

/** Il nero vero degli schermi OLED (la tavolozza lo mescola all'accento allo 0%: un margine di arrotondamento). */
internal fun Color.isPureBlack(): Boolean = alpha == 1f && maxOf(red, green, blue) < 0.002f
