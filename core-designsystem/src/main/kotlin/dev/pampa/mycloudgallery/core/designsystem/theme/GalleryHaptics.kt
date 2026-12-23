package dev.pampa.mycloudgallery.core.designsystem.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.antigravity.fluidengine.ui.haptics.AndroidHapticPort
import dev.antigravity.fluidengine.ui.haptics.FluidHapticsImpl
import dev.antigravity.fluidengine.ui.haptics.HapticPort
import dev.antigravity.fluidengine.ui.haptics.HapticPrimitive
import dev.antigravity.fluidengine.ui.haptics.LocalFluidHaptics

/**
 * Le vibrazioni su **Android 11**, per l'engine 3.0.4 (MG-43 dell'engine). `LOW_TICK` (8) esiste da Android 12, ma un vibratore di Android 11 che sa comporre
 * dice di si' a qualunque numero, e poi `addPrimitive(8)` chiude l'app: gia' al primo avvio. Qui non gliela si chiede: gli eventi che la usano vanno al tocco
 * del sistema, come su ogni telefono che non sa comporre. Sulle altre versioni resta il motore del tema, com'era.
 *
 * Da togliere quando l'engine porta la sua correzione.
 */
@Composable
internal fun GalleryHaptics(enabled: Boolean, content: @Composable () -> Unit) {
  if (Build.VERSION.SDK_INT != Build.VERSION_CODES.R) {
    content()
    return
  }
  val context = LocalContext.current
  val platform = LocalHapticFeedback.current
  val enabledState = rememberUpdatedState(enabled)
  val haptics = remember(context, platform) {
    FluidHapticsImpl(Android11HapticPort(AndroidHapticPort(context.applicationContext, platform)), enabled = { enabledState.value })
  }
  CompositionLocalProvider(LocalFluidHaptics provides haptics, content = content)
}

/** Il vibratore di Android 11 senza le primitive arrivate dopo. */
internal class Android11HapticPort(private val device: HapticPort) : HapticPort by device {
  override fun supportedPrimitives(ids: IntArray): Set<Int> = device.supportedPrimitives(ids.filter { it <= HapticPrimitive.TICK }.toIntArray())
}
