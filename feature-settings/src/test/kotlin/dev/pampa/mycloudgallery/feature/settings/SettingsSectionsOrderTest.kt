package dev.pampa.mycloudgallery.feature.settings

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.account.AccountProfile
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.ui.PampaAccountAction
import dev.antigravity.fluidengine.account.ui.PampaAccountLabels
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.family.contract.OnboardingStep
import dev.pampa.mycloudgallery.core.family.contract.TrustStatus
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconArt
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave 3 (Cantiere 8, punto 4; Fase 6A): l'ordine delle sezioni della pagina principale e' Backup -> Foto -> Aspetto -> Privacy -> Famiglia -> NAS ->
 * Avanzate («Da completare», quando c'e', fra il NAS e «Avanzate»); il NAS ha la sua sezione con l'account, la rete e «Quando lavora l'app»; «Aspetto»
 * ha la pagina dell'aspetto, l'icona dell'app e (con Pampa Store) la riga «Account Pampa». Senza Store (`NoStore`) la riga non c'e' (F10.8: i familiari
 * senza Store restano indipendenti, nessun rimando al browser).
 *
 * Una finestra altissima: tutte le sezioni stanno in pagina e si confrontano le loro altezze.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w412dp-h5000dp-xhdpi")
class SettingsSectionsOrderTest {

  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  private val context: Context = ApplicationProvider.getApplicationContext()

  private fun string(id: Int): String = context.getString(id)

  private val art = AppIconArt(foreground = android.R.drawable.ic_menu_gallery, lightBackground = android.R.color.white, darkBackground = android.R.color.black)

  private val signedIn = AccountState.SignedIn(AccountProfile(id = "acc-1", displayName = "Marta", initials = "M", recovery = true))

  private val allLinks = SettingsLinks(
    openBackup = {},
    openTransfers = {},
    openSharing = {},
    openSearch = {},
    openHidden = {},
    openPeople = {},
    openMemories = {},
    openMap = {},
    openWidget = {},
    openAppIcon = {},
    openUpdates = {},
    openAppearance = {},
  )

  private fun show(
    links: SettingsLinks = allLinks,
    pampa: AccountState? = signedIn,
    onPampa: (PampaAccountAction) -> Unit = {},
    pending: List<OnboardingStep> = emptyList(),
    appIcon: AppIconEntry? = AppIconEntry(AppIconChoice.AUTO, art),
  ) {
    rule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        SettingsScreen(
          state = SettingsUiState(TrustStatus.Approved(admin = false), deviceCount = 3, pendingRequests = 0, pendingSteps = pending),
          onBack = {},
          openDiagnostics = {},
          resumeStep = {},
          links = links,
          motionAnimation = true,
          appIcon = appIcon,
          pampaAccount = pampa,
          onPampaAccount = onPampa,
        )
      }
    }
    rule.waitForIdle()
  }

  /** Le testate delle sezioni in pagina (i nodi «heading» con il titolo di una sezione), dall'alto in basso. */
  private fun headers(): List<String> {
    val titles = (SettingsSections.Order + R.string.settings_section_pending).map { string(it) }
    return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
      .mapNotNull { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        titles.firstOrNull { it.equals(text, ignoreCase = true) }?.let { it to node.boundsInRoot.top }
      }
      .sortedBy { it.second }
      .map { it.first }
  }

  private fun top(text: String): Float = rule.onAllNodesWithText(text).fetchSemanticsNodes().minOf { it.boundsInRoot.top }

  private fun headerTop(id: Int): Float {
    val title = string(id)
    return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
      .first { node -> node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty().equals(title, ignoreCase = true) }
      .boundsInRoot.top
  }

  @Test
  fun leSezioniSonoBackupFotoAspettoPrivacyFamigliaNasAvanzate() {
    show()
    assertThat(headers()).containsExactlyElementsIn(SettingsSections.Order.map { string(it) }).inOrder()
    assertThat(SettingsSections.Order).containsExactly(
      R.string.settings_section_backup,
      R.string.settings_section_photos,
      R.string.settings_section_appearance,
      R.string.settings_section_privacy,
      R.string.settings_section_family,
      R.string.settings_section_nas,
      R.string.settings_section_advanced,
    ).inOrder()
  }

  @Test
  fun daCompletareStaFraIlNasEAvanzate() {
    show(pending = listOf(OnboardingStep.BATTERY))
    val order = headers()
    assertThat(order.indexOf(string(R.string.settings_section_pending))).isEqualTo(order.indexOf(string(R.string.settings_section_nas)) + 1)
    assertThat(order.last()).isEqualTo(string(R.string.settings_section_advanced))
  }

  @Test
  fun ilNasHaLaSuaSezione_conAccountReteEQuandoLavoraLApp() {
    show()
    val nas = headerTop(R.string.settings_section_nas)
    val advanced = headerTop(R.string.settings_section_advanced)
    for (row in listOf(R.string.settings_nas_account, R.string.settings_network, R.string.settings_rules)) {
      val y = top(string(row))
      assertWithMessage(string(row)).that(y).isGreaterThan(nas)
      assertWithMessage(string(row)).that(y).isLessThan(advanced)
    }
    // Il primo gruppo e' solo il backup: l'account del NAS non sta piu' li'.
    assertThat(top(string(R.string.settings_nas_account))).isGreaterThan(headerTop(R.string.settings_section_family))
  }

  @Test
  fun aspettoHaLaPaginaLIconaELAccountPampa() {
    show()
    val appearance = headerTop(R.string.settings_section_appearance)
    val privacy = headerTop(R.string.settings_section_privacy)
    val rows = rule.onAllNodesWithText(string(R.string.settings_appearance)).fetchSemanticsNodes()
      .map { it.boundsInRoot.top }.filter { it > appearance + 1f }
    assertWithMessage("la riga «Aspetto» sotto la sua testata").that(rows).isNotEmpty()
    for (y in listOf(rows.min(), top("Marta"))) {
      assertThat(y).isGreaterThan(appearance)
      assertThat(y).isLessThan(privacy)
    }
  }

  @Test
  fun senzaPampaStoreLaRigaNonCe_eSenzaNessunaVoceNemmenoLaSezione() {
    show(pampa = AccountState.NoStore)
    val labels = PampaAccountLabels()
    assertThat(rule.onAllNodesWithText(labels.title).fetchSemanticsNodes()).isEmpty()
    assertThat(rule.onAllNodesWithText(labels.noStore).fetchSemanticsNodes()).isEmpty()
    // La sezione resta, con la pagina Aspetto e l'icona dell'app: il tema funziona anche senza Store.
    assertThat(headers()).contains(string(R.string.settings_section_appearance))
  }

  @Test
  fun senzaNessunaVoceDellAspetto_laSezioneNonCe() {
    show(links = SettingsLinks(), pampa = AccountState.NoStore, appIcon = null)
    assertThat(headers()).doesNotContain(string(R.string.settings_section_appearance))
    assertThat(headers()).containsAtLeast(string(R.string.settings_section_backup), string(R.string.settings_section_nas)).inOrder()
  }

  @Test
  fun conPampaStoreLaRigaDiceLoStato_eIlToccoApreLaPaginaGiustaDelloStore() {
    val actions = mutableListOf<PampaAccountAction>()
    show(onPampa = { actions += it })
    rule.onNodeWithText("Marta").performClick()
    assertThat(actions).containsExactly(PampaAccountAction.OPEN_ACCOUNT)
  }

  @Test
  fun conPampaStoreMaSenzaAccesso_laRigaDiceDiAccedere() {
    val actions = mutableListOf<PampaAccountAction>()
    show(pampa = AccountState.SignedOut, onPampa = { actions += it })
    val labels = PampaAccountLabels()
    rule.onNodeWithText(labels.signedOut).performClick()
    assertThat(actions).containsExactly(PampaAccountAction.SIGN_IN)
  }

  @Test
  fun conUnoStoreVecchio_laRigaDiceDiAggiornarlo() {
    val actions = mutableListOf<PampaAccountAction>()
    show(pampa = AccountState.StoreTooOld("state"), onPampa = { actions += it })
    rule.onNodeWithText(PampaAccountLabels().storeTooOld).performClick()
    assertThat(actions).containsExactly(PampaAccountAction.UPDATE_STORE)
  }
}
