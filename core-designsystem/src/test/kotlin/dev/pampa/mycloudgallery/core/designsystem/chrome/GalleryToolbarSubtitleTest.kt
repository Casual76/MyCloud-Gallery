package dev.pampa.mycloudgallery.core.designsystem.chrome

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * MG-05 (Wave 3, chiuso dalla R36): una pagina con la barra dichiarata e un sottotitolo, scritta come le pagine dei moduli
 * (`galleryToolbarSubtitle` + `galleryLargeFontSubtitleItem`). Col testo al 200% il sottotitolo si legge **una volta sola**, nella lista sotto il
 * titolo grande (lo mette `FluidScreen` dalla R36; prima lo rimetteva la galleria): niente doppione, niente sottotitolo perso. Col testo normale
 * c'e' come prima.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w360dp-h780dp-xxhdpi")
class GalleryToolbarSubtitleTest {

  @get:Rule
  val composeRule = createComposeRule()

  private val subtitle = "128 foto"

  private fun page(fontScale: Float) {
    composeRule.setContent {
      MyCloudGalleryTheme {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
          val scale = LocalDensity.current.fontScale
          FluidScreen(
            title = "Anna",
            subtitle = galleryToolbarSubtitle(subtitle),
            onBack = {},
            toolbar = {},
          ) {
            galleryLargeFontSubtitleItem(subtitle, scale)
            items(30) { Text("Riga $it") }
          }
        }
      }
    }
    composeRule.waitForIdle()
  }

  @Test
  fun alDoppioDelTestoIlSottotitoloStaUnaVoltaSolaNellaLista() {
    page(fontScale = 2f)
    composeRule.onAllNodesWithText(subtitle, useUnmergedTree = true).assertCountEquals(1)
  }

  @Test
  fun aUnoEVentiCinqueIlSottotitoloCeAncora() {
    page(fontScale = 1.25f)
    assertThat(composeRule.onAllNodesWithText(subtitle, useUnmergedTree = true).fetchSemanticsNodes()).isNotEmpty()
  }

  @Test
  fun colTestoNormaleIlSottotitoloCe() {
    page(fontScale = 1f)
    assertThat(composeRule.onAllNodesWithText(subtitle, useUnmergedTree = true).fetchSemanticsNodes()).isNotEmpty()
  }
}
