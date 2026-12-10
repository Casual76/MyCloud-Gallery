package dev.pampa.mycloudgallery.lock

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.security.AppLockMode
import dev.pampa.mycloudgallery.core.security.lock.AppLockController
import dev.pampa.mycloudgallery.core.security.lock.AppLockGate
import dev.pampa.mycloudgallery.core.security.lock.AppLockSettings
import dev.pampa.mycloudgallery.core.security.lock.AppLockState
import dev.pampa.mycloudgallery.core.security.lock.AppLockTimeout
import dev.pampa.mycloudgallery.core.security.lock.AuthAvailability
import dev.pampa.mycloudgallery.core.security.lock.AuthPromptText
import dev.pampa.mycloudgallery.core.security.lock.AuthResult
import dev.pampa.mycloudgallery.core.security.lock.LockedScreenState
import dev.pampa.mycloudgallery.core.security.lock.MonotonicClock
import dev.pampa.mycloudgallery.core.security.lock.SystemCredentialAuthenticator
import dev.pampa.mycloudgallery.window.RegisterComponentActivity
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Revisione della Wave 3 (M9): lo stato del tasto per TalkBack mentre la schermata di sistema e' aperta. */
private const val WAITING = "In attesa dello sblocco"

/**
 * La schermata di blocco della Fase 6D (D-R35-6): l'aspetto e' nuovo (`GalleryLockedContent` sopra `FluidLockedContent`), il comportamento **no**. Le
 * regole di ogni stato ([lockedLook]) sono quelle di prima; dentro il vero `AppLockGate` il contenuto non e' in composizione finche' l'app e' bloccata,
 * il tasto non apre una seconda schermata di sistema mentre la prima e' aperta, e lo sblocco riuscito mostra il contenuto. Col testo al 200%, da destra
 * a sinistra e col nero assoluto si legge e si tocca (48 dp).
 */
@RunWith(RobolectricTestRunner::class)
class LockedScreenTest {

  private val rule = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(rule)

  private val context: Context = ApplicationProvider.getApplicationContext()

  private fun string(id: Int): String = context.getString(id)

  private fun state(
    availability: AuthAvailability = AuthAvailability.AVAILABLE,
    lastResult: AuthResult? = null,
    authenticating: Boolean = false,
    onUnlock: () -> Unit = {},
    onSettings: () -> Unit = {},
  ) = LockedScreenState(availability, lastResult, authenticating, onUnlock, onSettings)

  // --- le regole di ogni stato, le stesse di prima ------------------------------------------------------------------------------------------------

  @Test
  fun conLoSbloccoDisponibile_SbloccaChePortaAllaSchermataDiSistema_eFermoMentreEAperta() {
    val ready = lockedLook(state())
    assertThat(ready.action).isEqualTo(R.string.locked_unlock)
    assertThat(ready.opensSecuritySettings).isFalse()
    assertThat(ready.actionEnabled).isTrue()
    assertThat(ready.message).isNull()
    assertThat(lockedLook(state(authenticating = true)).actionEnabled).isFalse()
    assertThat(lockedLook(state(lastResult = AuthResult.LockedOut(permanent = false))).message).isEqualTo(R.string.locked_locked_out)
    assertThat(lockedLook(state(lastResult = AuthResult.Cancelled)).message).isNull()
  }

  @Test
  fun senzaBloccoSchermo_leImpostazioniDiSicurezza_eLaFraseCheLoDice() {
    for (availability in listOf(AuthAvailability.NO_SCREEN_LOCK, AuthAvailability.UNSUPPORTED)) {
      val look = lockedLook(state(availability = availability))
      assertThat(look.action).isEqualTo(R.string.locked_open_security_settings)
      assertThat(look.opensSecuritySettings).isTrue()
      assertThat(look.actionEnabled).isTrue()
      assertThat(look.message).isEqualTo(R.string.locked_no_screen_lock)
    }
  }

  @Test
  fun indisponibilePerOra_SbloccaSempreToccabile_eLaFrase() {
    val look = lockedLook(state(availability = AuthAvailability.TEMPORARILY_UNAVAILABLE, authenticating = true))
    assertThat(look.action).isEqualTo(R.string.locked_unlock)
    assertThat(look.opensSecuritySettings).isFalse()
    assertThat(look.actionEnabled).isTrue()
    assertThat(look.message).isEqualTo(R.string.locked_temporarily_unavailable)
  }

  // --- la schermata ---------------------------------------------------------------------------------------------------------------------------------

  @Test
  fun ilTastoChiamaLaStradaGiusta_eMentreLaSchermataDiSistemaEApertaNonFaNiente() {
    var unlocks = 0
    var settings = 0
    var authenticating by mutableStateOf(false)
    var availability by mutableStateOf(AuthAvailability.AVAILABLE)
    rule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        LockedScreen(state(availability = availability, authenticating = authenticating, onUnlock = { unlocks++ }, onSettings = { settings++ }))
      }
    }
    rule.onNodeWithText(string(R.string.locked_title)).assertIsDisplayed()
    rule.onNodeWithText(string(R.string.locked_subtitle)).assertIsDisplayed()
    val button = rule.onNodeWithText(string(R.string.locked_unlock)).fetchSemanticsNode().boundsInRoot.center
    rule.onNodeWithText(string(R.string.locked_unlock)).performClick()
    assertThat(unlocks).isEqualTo(1)

    authenticating = true
    rule.waitForIdle()
    // Revisione della Wave 3 (M9): con la schermata di sistema aperta il tasto e' spento anche per TalkBack, e un tocco non arriva.
    rule.onNode(hasStateDescription(WAITING)).assertIsNotEnabled()
    assertThat(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()).isEmpty()
    rule.onRoot().performTouchInput { click(button) }
    assertThat(unlocks).isEqualTo(1)

    availability = AuthAvailability.NO_SCREEN_LOCK
    authenticating = false
    rule.waitForIdle()
    rule.onNodeWithText(string(R.string.locked_no_screen_lock)).assertIsDisplayed()
    rule.onNodeWithText(string(R.string.locked_open_security_settings)).performClick()
    assertThat(settings).isEqualTo(1)
    assertThat(unlocks).isEqualTo(1)
  }

  @Test
  fun alDoppioDelTesto_DaDestraASinistra_eColNeroAssoluto_siLeggeESiTocca() {
    var unlocks = 0
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(
        LocalDensity provides Density(density.density, fontScale = 2f),
        LocalLayoutDirection provides LayoutDirection.Rtl,
      ) {
        MyCloudGalleryTheme(settings = EngineSettings(themeMode = ThemeMode.DARK, amoledEnabled = true), protectAccessibilityData = false) {
          LockedScreen(state(lastResult = AuthResult.LockedOut(permanent = false), onUnlock = { unlocks++ }))
        }
      }
    }
    rule.onNodeWithText(string(R.string.locked_locked_out)).performScrollTo().assertIsDisplayed()
    val button = rule.onNodeWithText(string(R.string.locked_unlock)).performScrollTo()
    val height = button.fetchSemanticsNode().boundsInRoot.height
    assertThat(height).isAtLeast(with(rule.density) { 48.dp.toPx() })
    button.performClick()
    assertThat(unlocks).isEqualTo(1)
  }

  // --- dentro il vero cancello: il comportamento del blocco non cambia --------------------------------------------------------------------------------

  private class FakeClock : MonotonicClock {
    override fun elapsedRealtimeMillis(): Long = 0L
  }

  private class FakeAuthenticator : SystemCredentialAuthenticator {
    var calls = 0
    var pending = CompletableDeferred<AuthResult>()

    override fun availability(): AuthAvailability = AuthAvailability.AVAILABLE

    override suspend fun authenticate(text: AuthPromptText): AuthResult {
      calls++
      return pending.await()
    }

    fun answer(result: AuthResult) {
      pending.complete(result)
      pending = CompletableDeferred()
    }
  }

  @Test
  fun dentroAppLockGate_ilContenutoNonCe_unaSchermataDiSistemaAllaVolta_eLoSbloccoLoMostra() {
    val controller = AppLockController(FakeClock())
    controller.updateSettings(AppLockSettings(AppLockMode.SYSTEM_CREDENTIAL, AppLockTimeout.IMMEDIATELY))
    val authenticator = FakeAuthenticator()
    rule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        AppLockGate(
          controller = controller,
          authenticator = authenticator,
          promptText = AuthPromptText("Sblocca", "prova"),
          lockedContent = { LockedScreen(it) },
        ) {
          BasicText("CONTENUTO", Modifier.testTag("content"))
        }
      }
    }
    rule.waitForIdle()
    // Bloccata: il contenuto non e' in composizione, lo sblocco e' partito da solo (una volta). Con la schermata di sistema aperta la porta chiusa e' un
    // nodo solo per TalkBack (revisione della Wave 3, M9), che dice il titolo.
    rule.onAllNodesWithTag("content").assertCountEquals(0)
    rule.onNode(hasContentDescription(string(R.string.locked_title), substring = true)).assertIsDisplayed()
    assertThat(authenticator.calls).isEqualTo(1)

    // Con la schermata di sistema aperta il tasto non ne apre una seconda (revisione della Wave 3, M9: per TalkBack e' spento, «In attesa dello sblocco»).
    rule.onNode(hasStateDescription(WAITING)).assertIsNotEnabled()
    assertThat(rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()).isEmpty()
    rule.onRoot().performTouchInput { click(center) }
    rule.waitForIdle()
    assertThat(authenticator.calls).isEqualTo(1)

    // Annullata: si resta bloccati, il tasto la riapre.
    authenticator.answer(AuthResult.Cancelled)
    rule.waitForIdle()
    rule.onAllNodesWithTag("content").assertCountEquals(0)
    rule.onNodeWithText(string(R.string.locked_unlock)).performClick()
    rule.waitForIdle()
    assertThat(authenticator.calls).isEqualTo(2)

    // Riuscita: il contenuto c'e', la schermata di blocco no.
    authenticator.answer(AuthResult.Success)
    rule.waitForIdle()
    rule.onNodeWithTag("content").assertIsDisplayed()
    assertThat(rule.onAllNodesWithText(string(R.string.locked_title)).fetchSemanticsNodes()).isEmpty()
    assertThat(controller.state.value).isEqualTo(AppLockState.UNLOCKED)
  }
}
