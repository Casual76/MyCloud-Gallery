package dev.pampa.mycloudgallery.feature.viewer.page

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidPageSource
import dev.pampa.mycloudgallery.feature.viewer.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.viewer.ViewerTestHost
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 4 (Blocco 4B): classificazione formati grafici speciali (`:engine-viewer-graphics`) e
 * selettore pagina accessibile per TIFF multipagina.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GraphicsDocumentViewTest {

  private val composeRule = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  @Test
  fun riconosceSoloIFormatiGraficiSpecialiDelDocumentoELasciaRawEStandardAllaPipeline() {
    for (special in listOf(
      "image/tiff", "image/x-tiff", "image/svg+xml", "image/svg+xml-compressed",
      "image/vnd.adobe.photoshop", "image/x-photoshop", "image/psd",
    )) {
      assertThat(SpecialGraphicFormats.isSpecialGraphic(special)).isTrue()
    }
    // M6: i Camera RAW passano una volta sola dalla pipeline a piena risoluzione (nessuna doppia decodifica da 64 MB).
    for (nonDoc in listOf(
      "image/jpeg", "image/png", "image/heic", "image/heif", "image/avif",
      "image/webp", "image/gif", "image/bmp", "video/mp4",
      "image/x-canon-cr2", "image/x-canon-cr3", "image/x-nikon-nef", "image/x-sony-arw", null,
    )) {
      assertThat(SpecialGraphicFormats.isSpecialGraphic(nonDoc)).isFalse()
    }
  }

  @Test
  fun fitPageTargetContieneTiffGrandiNelBudgetDiSchermoEPixel() {
    val fitted = fitPageTarget(raw = IntSize(8000, 4000), screen = IntSize(1080, 2400), maxPixels = 16_000_000L)
    assertThat(fitted.width).isEqualTo(2400)
    assertThat(fitted.height).isEqualTo(1200)
    val capped = fitPageTarget(raw = IntSize(10000, 10000), screen = IntSize(10000, 10000), maxPixels = 4_000_000L)
    assertThat(capped.width.toLong() * capped.height).isAtMost(4_000_000L)
  }

  @Test
  fun multipageTiffPillNavigaLePagineConPulsantiAccessibili() {
    var page by mutableIntStateOf(0)
    composeRule.setContent {
      ViewerTestHost(dark = true) {
        MultipageTiffPill(
          pageIndex = page,
          pageCount = 3,
          visible = true,
          onPrevious = { page = (page - 1).coerceAtLeast(0) },
          onNext = { page = (page + 1).coerceAtMost(2) },
        )
      }
    }
    composeRule.onNodeWithTag(MULTIPAGE_PILL_TAG).assertIsDisplayed()
    composeRule.onNodeWithText("Pagina 1 di 3").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Pagina precedente").assertIsNotEnabled()
    composeRule.onNodeWithContentDescription("Pagina successiva").assertIsEnabled().performClick()

    composeRule.waitForIdle()
    assertThat(page).isEqualTo(1)
    composeRule.onNodeWithText("Pagina 2 di 3").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Pagina precedente").assertIsEnabled()

    composeRule.onNodeWithContentDescription("Pagina successiva").performClick()
    composeRule.waitForIdle()
    assertThat(page).isEqualTo(2)
    composeRule.onNodeWithText("Pagina 3 di 3").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Pagina successiva").assertIsNotEnabled()
  }

  @Test
  fun multipageContentComunicaLeDimensioniRealiDiOgniPaginaPerLoZoom() {
    val sizes = listOf(IntSize(1200, 800), IntSize(600, 1800))
    val fakePages = object : FluidPageSource {
      override val count: Int = sizes.size
      override suspend fun size(index: Int): IntSize = sizes[index]
      override suspend fun render(index: Int, target: IntSize) =
        android.graphics.Bitmap.createBitmap(target.width.coerceAtLeast(1), target.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
          .asImageBitmap()
    }
    var page by mutableIntStateOf(0)
    val reported = java.util.concurrent.CopyOnWriteArrayList<IntSize>()
    composeRule.setContent {
      ViewerTestHost(dark = true) {
        GraphicsMultipageContent(
          pages = fakePages,
          pageIndex = page,
          screen = IntSize(1080, 2400),
          fallback = null,
          fallbackAspect = 1f,
          onPageSize = { reported += it },
        )
        MultipageTiffPill(
          pageIndex = page,
          pageCount = sizes.size,
          visible = true,
          onPrevious = { page = (page - 1).coerceAtLeast(0) },
          onNext = { page = (page + 1).coerceAtMost(sizes.lastIndex) },
        )
      }
    }
    composeRule.waitUntil(5_000L) { reported.contains(IntSize(1200, 800)) }
    composeRule.onNodeWithContentDescription("Pagina successiva").performClick()
    composeRule.waitUntil(5_000L) { reported.contains(IntSize(600, 1800)) }
    assertThat(reported).containsAtLeast(IntSize(1200, 800), IntSize(600, 1800))
  }
}
