package dev.pampa.mycloudgallery.core.designsystem.theme

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.FluidLabels
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLabels
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLanguage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * D-R35-7 (Fase 0): l'app e' 100% in italiano (`localeFilters += ['it']`), quindi [MyCloudGalleryTheme]
 * fissa lingua e parole dell'engine in italiano alla radice anche su un dispositivo impostato in inglese.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xhdpi")
class GalleryThemeLocaleTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun ilTemaFissaLinguaEParoleFluidInItalianoAncheSuDispositivoInglese() {
    var language: FluidLanguage? = null
    var labels: FluidLabels? = null

    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        language = LocalFluidLanguage.current
        labels = LocalFluidLabels.current
      }
    }
    composeRule.waitForIdle()

    assertThat(language).isEqualTo(FluidLanguage.Italian)
    assertThat(labels).isNotNull()
    assertThat(labels!!.back).isEqualTo("Indietro")
    assertThat(labels!!.close).isEqualTo("Chiudi")
    assertThat(labels!!.clear).isEqualTo("Cancella")
    assertThat(labels!!.confirm).isEqualTo("Conferma")
    assertThat(labels!!.cancel).isEqualTo("Annulla")
  }
}
