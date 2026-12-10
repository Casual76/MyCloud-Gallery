package dev.pampa.mycloudgallery.feature.backup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.BackupSources
import dev.pampa.mycloudgallery.feature.backup.folder.DeviceFolderScreen
import dev.pampa.mycloudgallery.feature.backup.folder.FolderActions
import dev.pampa.mycloudgallery.feature.backup.folder.FolderUi
import dev.pampa.mycloudgallery.feature.backup.free.FreeSheet
import dev.pampa.mycloudgallery.feature.backup.free.FreeSpaceActions
import dev.pampa.mycloudgallery.feature.backup.free.FreeSpaceScreen
import dev.pampa.mycloudgallery.feature.backup.free.FreeSpaceUi
import dev.pampa.mycloudgallery.feature.backup.page.BackupPageActions
import dev.pampa.mycloudgallery.feature.backup.page.BackupPageScreen
import dev.pampa.mycloudgallery.feature.backup.page.BackupPageUi
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedActions
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedScreen
import dev.pampa.mycloudgallery.feature.backup.received.ReceivedUi
import dev.pampa.mycloudgallery.feature.backup.settings.BackupSettingsScreen
import dev.pampa.mycloudgallery.feature.backup.settings.FoldersState
import dev.pampa.mycloudgallery.feature.backup.settings.SettingsActions
import dev.pampa.mycloudgallery.feature.backup.settings.SettingsUi
import dev.pampa.mycloudgallery.feature.backup.tasks.PendingTasksActions
import dev.pampa.mycloudgallery.feature.backup.tasks.PendingTasksScreen
import dev.pampa.mycloudgallery.feature.backup.tasks.PendingTasksUi
import dev.pampa.mycloudgallery.feature.backup.testing.BackupSamples
import dev.pampa.mycloudgallery.feature.backup.testing.ReceivedSamples
import org.junit.Test

/**
 * Wave 3 (Cantiere 8, punto 5): le sei schermate del backup sono una `FluidScreen` dell'engine. Per ognuna, a testo 1,0 e 2,0, in chiaro e in scuro, da
 * sinistra a destra e da destra a sinistra:
 *  - il titolo grande e' l'intestazione della pagina (TalkBack la trova scorrendo per titoli);
 *  - il tasto indietro c'e', ha il suo nome e un bersaglio largo 48 dp e alto quanto la riga dei tasti dell'engine (46 dp: vedi
 *    [ENGINE_BAR_ROW], limite dell'engine segnalato), e in RTL sta a destra;
 *  - la pagina e' **una** lista che scorre (le schede sono suoi elementi: nessuna lista dentro una lista).
 */
class BackupFluidScreenTest : ComposeBackupTallTest() {

  private class Page(val title: String, val content: @Composable () -> Unit)

  private val pages: List<Page> = listOf(
    Page("Backup") {
      BackupPageScreen(state = BackupPageUi(BackupSamples.statuses.first(), BackupSamples.sources, BackupSamples.deviceFolder, sheetOpen = false), actions = BackupPageActions(), onBack = {})
    },
    Page("Impostazioni del backup") {
      BackupSettingsScreen(
        state = SettingsUi(
          folders = FoldersState.Ready(BackupSamples.phoneFolders),
          chosen = BackupSources.DEFAULT,
          deviceFolder = null,
          protectNewPhotos = true,
          rulesAvailable = true,
          editable = true,
        ),
        actions = SettingsActions(),
        onBack = {},
      )
    },
    Page("Cartella del dispositivo") {
      DeviceFolderScreen(
        state = FolderUi.Choose(BackupSamples.deviceFolder, BackupSamples.existingFolderProposal.existing, BackupSamples.existingFolderProposal.alternative),
        actions = FolderActions(),
        onBack = {},
      )
    },
    Page("Libera spazio") {
      FreeSpaceScreen(state = FreeSpaceUi.Idle, sheet = FreeSheet.None, taps = null, actions = FreeSpaceActions(), nowMs = 0L, onBack = {})
    },
    Page("Da decidere") {
      PendingTasksScreen(state = PendingTasksUi(emptyList(), canDeleteOriginal = true), actions = PendingTasksActions(), onBack = {})
    },
    Page("Ricevuti in coda") {
      ReceivedScreen(state = ReceivedUi(ReceivedSamples.few), actions = ReceivedActions(), onBack = {})
    },
  )

  private fun check(page: Page, where: String, rtl: Boolean) {
    val headings = composeRule.onAllNodes(hasText(page.title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
    assertWithMessage("$where: il titolo grande e' l'intestazione").that(headings).isNotEmpty()
    val back = composeRule.onAllNodes(hasContentDescription("Indietro") and hasClickAction()).fetchSemanticsNodes()
    assertWithMessage("$where: il tasto indietro").that(back).hasSize(1)
    // «Indietro» e' della barra dell'engine: dentro la sua riga puo' essere alto 46 dp (ENGINE_BAR_ROW, soglia fissa, TODO(R38, MG-12)); fuori, 48.
    // Largo resta da 48.
    val bounds = back.single().boundsInRoot
    val inBar = isEngineBarControl(bounds, engineBarRows())
    with(composeRule.density) {
      assertWithMessage("$where: indietro largo 48 dp").that(bounds.width).isAtLeast(minWidthPx() - 1f)
      assertWithMessage("$where: indietro alto almeno la riga dei tasti dell'engine").that(bounds.height).isAtLeast(minHeightPx(engineBar = inBar) - 1f)
    }
    val root = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot
    val atStart = if (rtl) bounds.center.x > root.center.x else bounds.center.x < root.center.x
    assertWithMessage("$where: indietro dal lato dell'inizio").that(atStart).isTrue()
    assertWithMessage("$where: una lista sola che scorre").that(composeRule.onAllNodes(hasScrollAction()).fetchSemanticsNodes()).hasSize(1)
  }

  private fun showPage(page: Page, dark: Boolean, rtl: Boolean, fontScale: Float) {
    show(dark = dark, fontScale = fontScale) {
      CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { page.content() }
    }
  }

  private fun verifyPage(index: Int, dark: Boolean, rtl: Boolean, fontScale: Float) {
    val page = pages[index]
    showPage(page, dark, rtl, fontScale)
    check(page, "${page.title} (scuro=$dark, rtl=$rtl, testo=$fontScale)", rtl)
  }

  @Test fun paginaBackup() = verifyPage(0, dark = false, rtl = false, fontScale = 1f)

  @Test fun paginaBackupScuraRtlTestoDoppio() = verifyPage(0, dark = true, rtl = true, fontScale = 2f)

  @Test fun impostazioni() = verifyPage(1, dark = false, rtl = false, fontScale = 1f)

  @Test fun impostazioniScureRtlTestoDoppio() = verifyPage(1, dark = true, rtl = true, fontScale = 2f)

  @Test fun cartellaDelDispositivo() = verifyPage(2, dark = false, rtl = false, fontScale = 1f)

  @Test fun cartellaDelDispositivoScuraRtlTestoDoppio() = verifyPage(2, dark = true, rtl = true, fontScale = 2f)

  @Test fun liberaSpazio() = verifyPage(3, dark = false, rtl = false, fontScale = 1f)

  @Test fun liberaSpazioScuraRtlTestoDoppio() = verifyPage(3, dark = true, rtl = true, fontScale = 2f)

  @Test fun daDecidere() = verifyPage(4, dark = false, rtl = false, fontScale = 1f)

  @Test fun daDecidereScuraRtlTestoDoppio() = verifyPage(4, dark = true, rtl = true, fontScale = 2f)

  @Test fun ricevutiInCoda() = verifyPage(5, dark = false, rtl = false, fontScale = 1f)

  @Test fun ricevutiInCodaScuraRtlTestoDoppio() = verifyPage(5, dark = true, rtl = true, fontScale = 2f)
}
