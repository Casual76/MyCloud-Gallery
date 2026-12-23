package dev.pampa.mycloudgallery.core.designsystem.theme

import android.content.Context
import android.os.Vibrator
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.ui.haptics.FluidHapticEvent
import dev.antigravity.fluidengine.ui.haptics.FluidHaptics
import dev.antigravity.fluidengine.ui.haptics.LocalFluidHaptics
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSystemVibrator

/**
 * Android 11 con un vibratore che sa comporre: dice di si' a ogni primitiva, anche a `LOW_TICK` (8), che esiste da Android 12, e poi chiude l'app con
 * `primitiveId is out of range of [0, 7]`. Visto il 23/12/2026 sull'emulatore, al primo avvio.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [30], shadows = [GalleryHapticsTest.ComposingVibrator::class])
class GalleryHapticsTest {

  /** Il vibratore di quell'emulatore: Robolectric di suo non risponde a questa domanda, e l'engine andrebbe sempre al ripiego. */
  @Implements(className = "android.os.SystemVibrator", isInAndroidSdk = false)
  class ComposingVibrator : ShadowSystemVibrator() {
    @Implementation
    protected fun arePrimitivesSupported(vararg ids: Int): BooleanArray = BooleanArray(ids.size) { true }
  }

  @get:Rule
  val composeRule = createComposeRule()

  private val fallbacks = mutableListOf<HapticFeedbackType>()

  private fun vibrator() =
    shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)

  private fun haptics(settings: EngineSettings = EngineSettings()): FluidHaptics {
    lateinit var haptics: FluidHaptics
    val platform = object : HapticFeedback {
      override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        fallbacks += hapticFeedbackType
      }
    }
    composeRule.setContent {
      CompositionLocalProvider(LocalHapticFeedback provides platform) {
        MyCloudGalleryTheme(settings = settings) { haptics = LocalFluidHaptics.current }
      }
    }
    composeRule.waitForIdle()
    return haptics
  }

  @Test
  fun nessunaVibrazioneChiudeLApp() {
    val haptics = haptics()
    val failed = FluidHapticEvent.entries.mapNotNull { event -> runCatching { haptics.play(event) }.exceptionOrNull()?.let { "$event: $it" } }
    assertWithMessage("vibrazioni che chiudono l'app").that(failed).isEmpty()
  }

  @Test
  fun lowTickDiventaIlToccoDelSistema() {
    haptics().play(FluidHapticEvent.Tick)
    assertThat(fallbacks).hasSize(1)
    assertThat(vibrator().primitiveEffects).isEmpty()
  }

  /** Il ripiego vale solo per chi usa la primitiva che manca: le altre composizioni si sentono come prima. */
  @Test
  fun leAltreVibrazioniRestanoComposte() {
    haptics().play(FluidHapticEvent.Confirm)
    assertThat(vibrator().primitiveEffects).isNotEmpty()
    assertThat(fallbacks).isEmpty()
  }

  @Test
  fun lInterruttoreDelleVibrazioniValeAncora() {
    val haptics = haptics(EngineSettings(hapticsEnabled = false))
    haptics.play(FluidHapticEvent.Tick)
    haptics.play(FluidHapticEvent.Confirm)
    assertThat(fallbacks).isEmpty()
    assertThat(vibrator().primitiveEffects).isEmpty()
  }
}
