package dev.pampa.mycloudgallery.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.BackupSetupStep
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.family.contract.TrustStatus
import dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-sw800dp-w800dp-h1280dp-xhdpi")
class SettingsTabletFitTest {

  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  private fun show(fontScale: Float) {
    rule.setContent {
      MyCloudGalleryTheme {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
          SettingsScreen(
            state = SettingsUiState(TrustStatus.NotConfigured, deviceCount = 0, pendingRequests = 0, pendingSteps = emptyList()),
            onBack = {},
            openDiagnostics = {},
            resumeStep = {},
            links = SettingsLinks(openBackup = {}, openSearch = {}),
            backupStatus = BackupStatus.NotConfigured(setOf(BackupSetupStep.DEVICE_FOLDER)),
            searchSummary = SearchEntrySummary(indexer = false, textReadingHere = false, modelMissing = true),
          )
        }
      }
    }
  }

  private fun assertWhole(text: String, maxLines: Int = 1) {
    val node = rule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
    val results = mutableListOf<TextLayoutResult>()
    checkNotNull(node.config[SemanticsActions.GetTextLayoutResult].action).invoke(results)
    val layout = results.single()
    val where = "«$text» in ${layout.size.width} px"
    assertWithMessage(where).that(layout.lineCount).isIn(1..maxLines)
    for (line in 0 until layout.lineCount) {
      assertWithMessage("$where, riga ${line + 1} troncata").that(layout.isLineEllipsized(line)).isFalse()
    }
    assertWithMessage(where).that(layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)).isEqualTo(text.length)
  }

  @Test
  fun valoriInteriATestoNormale() {
    show(fontScale = 1f)
    assertWhole("Da preparare")
    assertWhole("Manca un modello")
  }

  @Test
  fun backupTitoloEValoreInteriAl200Percento() {
    show(fontScale = 2f)
    assertWhole("Da preparare")
    assertWhole("Backup")
  }

  @Test
  fun ricercaTitoloEValoreInteriAl200Percento() {
    show(fontScale = 2f)
    assertWhole("Manca un modello")
    assertWhole("Ricerca e modelli")
  }

  @Test
  fun senzaFamigliaLaTestataNonChiamaTelefonoIlTablet() {
    show(fontScale = 2f)
    val label = rule.activity.getString(R.string.hero_none_title)
    assertWhole(label, maxLines = 2)
    assertThat(label.lowercase()).contains("famiglia")
    assertThat(label.lowercase()).doesNotContain("telefono")
  }
}
