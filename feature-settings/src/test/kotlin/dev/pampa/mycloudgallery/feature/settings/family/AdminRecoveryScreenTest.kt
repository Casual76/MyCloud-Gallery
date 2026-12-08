package dev.pampa.mycloudgallery.feature.settings.family

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fluid Engine 4.0 R35 (Fase 0): il campo password di [AdminRecoveryScreen] ha `showClearButton = false`,
 * cosi' non mostra la goccia di svuotamento del nuovo `FluidTextField` su una credenziale.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-rIT-w412dp-h915dp-xhdpi")
class AdminRecoveryScreenTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun ilCampoPasswordAdminNonMostraLaGocciaDiSvuotamento() {
    var clearedUser = false
    var clearedPassword = false
    val state = RecoveryUiState(
      mode = RecoveryMode.REPLACE_ADMIN,
      available = true,
      adminUser = "admin",
      ownUser = "membro",
      adminPassword = "password-di-prova",
      privateShare = "",
    )

    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        AdminRecoveryScreen(
          state = state,
          actions = RecoveryActions(
            onBack = {},
            onAdminUser = { if (it.isEmpty()) clearedUser = true },
            onPrivateShare = {},
            onSearch = {},
            onPickKit = {},
            onBackToSearch = {},
            onCode = {},
            onOldAdmin = {},
            onStateScanned = { dev.pampa.mycloudgallery.core.qr.contract.ScanVerdict.Ignore },
            onClearState = {},
            onRecover = {},
            onAdminPassword = { if (it.isEmpty()) clearedPassword = true },
          ),
        )
      }
    }
    composeRule.waitForIdle()

    // Solo il campo utente ha la goccia di svuotamento: il campo password non ce l'ha (`showClearButton = false`).
    val clearButtons = composeRule.onAllNodesWithContentDescription("Cancella")
    clearButtons.assertCountEquals(1)
    clearButtons[0].performClick()
    composeRule.waitForIdle()

    assertThat(clearedUser).isTrue()
    assertThat(clearedPassword).isFalse()
  }
}
