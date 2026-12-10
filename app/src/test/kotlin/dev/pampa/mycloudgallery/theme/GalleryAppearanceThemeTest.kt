package dev.pampa.mycloudgallery.theme

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassPreference
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAppearanceTheme
import dev.pampa.mycloudgallery.feature.settings.appearance.AppearanceSettings
import dev.pampa.mycloudgallery.feature.settings.appearance.AppearanceState
import dev.pampa.mycloudgallery.window.RegisterComponentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L'aspetto alla radice (Fase 6A, D-R35-4): il tema dell'app dipinge le scelte di Impostazioni › Aspetto dal primo fotogramma (il nero vero col «Nero
 * assoluto», il tema chiaro, il cursore del vetro), le segue quando cambiano, e a ogni ritorno in primo piano chiede di rileggere il tema comune.
 */
@RunWith(RobolectricTestRunner::class)
class GalleryAppearanceThemeTest {

  private val rule = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(rule)

  private class FakeAppearance(initial: EngineSettings) : AppearanceSettings {
    val flow = MutableStateFlow(AppearanceState(shown = initial))
    var refreshes = 0
    override val state: StateFlow<AppearanceState> = flow

    override fun change(next: EngineSettings) {
      flow.value = flow.value.copy(shown = next)
    }

    override fun followShared() = Unit

    override fun refreshShared() {
      refreshes++
    }
  }

  @Test
  fun colNeroAssolutoIlFondoENeroVero_dalPrimoFotogramma_ePoiSegueLeScelte() {
    val appearance = FakeAppearance(EngineSettings(themeMode = ThemeMode.DARK, amoledEnabled = true))
    val backgrounds = mutableListOf<Color>()
    rule.setContent {
      GalleryAppearanceTheme(appearance) {
        backgrounds += MaterialTheme.colorScheme.background
      }
    }
    rule.waitForIdle()
    assertThat(isPureBlack(backgrounds.first())).isTrue()

    appearance.change(EngineSettings(themeMode = ThemeMode.LIGHT))
    rule.waitForIdle()
    assertThat(backgrounds.last().luminance()).isGreaterThan(0.5f)

    appearance.change(EngineSettings(themeMode = ThemeMode.DARK, amoledEnabled = false))
    rule.waitForIdle()
    assertThat(isPureBlack(backgrounds.last())).isFalse()
    assertThat(backgrounds.last().luminance()).isLessThan(0.5f)
  }

  /** Il nero vero degli schermi OLED (la tavolozza lo mescola all'accento allo 0%: si confronta con un margine di arrotondamento). */
  private fun isPureBlack(color: Color): Boolean = color.alpha == 1f && maxOf(color.red, color.green, color.blue) < 0.002f

  @Test
  fun ilCursoreDelVetroArrivaAlTema() {
    val appearance = FakeAppearance(EngineSettings(glassPreference = 0f))
    var glass = -1f
    rule.setContent {
      GalleryAppearanceTheme(appearance) { glass = LocalFluidGlassPreference.current }
    }
    rule.waitForIdle()
    assertThat(glass).isEqualTo(0f)
  }

  @Test
  fun alRitornoInPrimoPianoSiRileggeIlTemaComune() {
    val appearance = FakeAppearance(EngineSettings())
    rule.setContent { GalleryAppearanceTheme(appearance) {} }
    rule.waitForIdle()
    // L'activity delle prove e' gia' avviata: l'osservatore riceve ON_START appena si registra.
    assertThat(appearance.refreshes).isAtLeast(1)
  }
}
