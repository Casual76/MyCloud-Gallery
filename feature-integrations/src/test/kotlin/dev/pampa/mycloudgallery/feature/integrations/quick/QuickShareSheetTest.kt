package dev.pampa.mycloudgallery.feature.integrations.quick

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.share.FluidShareSheetTags
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yConfig
import dev.pampa.mycloudgallery.feature.integrations.picker.LARGE_TEXT
import dev.pampa.mycloudgallery.feature.integrations.picker.PHONE_QUALIFIERS
import dev.pampa.mycloudgallery.feature.integrations.picker.PickerComposeBase
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave 3: il foglio dell'invio rapido sotto «Condividi» (le ultime app scelte e «Altre app…»), letto come lo legge TalkBack: ogni app ha il suo nome
 * («Invia a WhatsApp»), i tasti sono da 48 dp anche col testo grande, il foglio dice solo quanti elementi partono (e se sono copie senza posizione),
 * mai un nome di file. E [QuickShareChoices.resolve] con `known = false` propone solo le app scelte dall'utente.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
class QuickShareSheetTest : PickerComposeBase() {

  private val whatsapp = ShareTarget("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker")
  private val telegram = ShareTarget("org.telegram.messenger", "org.telegram.ui.LaunchActivity")
  private val choices = listOf(QuickShareChoice(whatsapp, "WhatsApp", null), QuickShareChoice(telegram, "Telegram", null))

  @Test
  fun leUltimeAppEAltreAppConIlLoroNome_ESoloNumeri() {
    val shared = mutableListOf<ShareTarget>()
    var more = 0
    var cancelled = 0
    show {
      QuickShareSheetContent(
        choices = choices,
        summary = QuickShareSummary(count = 3, withoutLocation = false),
        onShare = { shared += it },
        onMore = { more++ },
        onCancel = { cancelled++ },
      )
    }
    composeRule.onNodeWithText("3 elementi pronti da inviare.").assertExists()
    composeRule.onNode(hasContentDescription("Invia a Telegram") and hasClickAction()).performClick()
    composeRule.onNode(hasContentDescription("Invia a WhatsApp") and hasClickAction()).performClick()
    composeRule.onNode(hasContentDescription("Altre app…") and hasClickAction()).performClick()
    composeRule.onNodeWithText("Annulla").performClick()
    assertThat(shared).containsExactly(telegram, whatsapp).inOrder()
    assertThat(more).isEqualTo(1)
    assertThat(cancelled).isEqualTo(1)

    // Nell'albero di TalkBack nessun nome di file, solo app e numeri.
    val spoken = ArrayList<String>()
    fun collect(node: androidx.compose.ui.semantics.SemanticsNode) {
      node.config.getOrNull(SemanticsProperties.Text)?.forEach { spoken += it.text }
      node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { spoken += it }
      node.children.forEach(::collect)
    }
    composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::collect)
    val joined = spoken.joinToString("\n")
    assertThat(joined).doesNotContain(".jpg")
    assertThat(joined).doesNotContain("content://")
  }

  /**
   * Wave B: il foglio parla la lingua del foglio Condividi dell'engine (`FluidShareSheet`): la testata col titolo come intestazione, la fila delle
   * app a bolle da 80 dp con le etichette di prova dell'engine, «Altre app…» e «Annulla» con le loro. Le scelte passano sempre da `:app`.
   */
  @Test
  fun parlaLaLinguaDelFoglioCondividiDellEngine() {
    val shared = mutableListOf<ShareTarget>()
    var more = 0
    var cancelled = 0
    show {
      QuickShareSheetContent(
        choices = choices,
        summary = QuickShareSummary(2, false),
        onShare = { shared += it },
        onMore = { more++ },
        onCancel = { cancelled++ },
      )
    }
    composeRule.onNodeWithTag(FluidShareSheetTags.Header).assertExists()
    composeRule.onNode(isHeading() and hasText("Condividi con")).assertExists()
    composeRule.onNodeWithTag(FluidShareSheetTags.Apps).assertExists()
    composeRule.onNodeWithTag(FluidShareSheetTags.app(whatsapp.packageName))
      .assertHasClickAction()
      .assertWidthIsEqualTo(80.dp)
      .performClick()
    composeRule.onNodeWithTag(FluidShareSheetTags.app(telegram.packageName)).performClick()
    composeRule.onNodeWithTag(FluidShareSheetTags.MoreApps).assertHasClickAction().performClick()
    composeRule.onNodeWithTag(FluidShareSheetTags.Close).assertHasClickAction().performClick()
    assertThat(shared).containsExactly(whatsapp, telegram).inOrder()
    assertThat(more).isEqualTo(1)
    assertThat(cancelled).isEqualTo(1)
  }

  @Test
  fun conRimuoviLaPosizioneIlFoglioDiceCheSonoCopieSenzaPosizione() {
    show {
      QuickShareSheetContent(choices = choices.take(1), summary = QuickShareSummary(count = 1, withoutLocation = true), onShare = {}, onMore = {}, onCancel = {})
    }
    composeRule.onNodeWithText("1 copia senza posizione pronta da inviare.").assertExists()
  }

  @Test
  fun alPiuQuattroApp() {
    val many = (1..6).map { QuickShareChoice(ShareTarget("com.app$it.chat", "com.app$it.chat.Share"), "App $it", null) }
    show { QuickShareSheetContent(choices = many, summary = QuickShareSummary(2, false), onShare = {}, onMore = {}, onCancel = {}) }
    val apps = composeRule.onAllNodes(hasContentDescription("Invia a", substring = true) and hasClickAction()).fetchSemanticsNodes()
    assertThat(apps).hasSize(RecentShareTargets.MAX)
  }

  @Test
  fun aUnoEADueVolteIlTestoOgniTastoHaNomeRuoloE48Dp() {
    show { QuickShareSheetContent(choices = choices, summary = QuickShareSummary(2, false), onShare = {}, onMore = {}, onCancel = {}) }
    for (scale in listOf(1f, LARGE_TEXT, 2f)) {
      setFontScale(scale)
      val found = A11yAssertions.check(composeRule.onRoot().fetchSemanticsNode(), A11yConfig(density = composeRule.density))
      assertWithMessage("foglio a testo $scale: " + found.joinToString(" | ")).that(found).isEmpty()
    }
  }

  @Test
  fun resolveSenzaLeAppNoteProponeSoloLeScelteDellUtente() {
    val context: Context = ApplicationProvider.getApplicationContext()
    val pm = shadowOf(context.packageManager)
    fun install(pkg: String, activity: String, label: String) {
      val app = ApplicationInfo().apply {
        packageName = pkg
        nonLocalizedLabel = label
        enabled = true
      }
      pm.installPackage(PackageInfo().apply {
        packageName = pkg
        applicationInfo = app
      })
      val info = ActivityInfo().apply {
        packageName = pkg
        name = activity
        applicationInfo = app
        exported = true
        enabled = true
      }
      pm.addOrUpdateActivity(info)
      pm.addResolveInfoForIntent(
        Intent(Intent.ACTION_SEND).setType("image/*").setPackage(pkg),
        ResolveInfo().apply { activityInfo = info },
      )
    }
    install("org.telegram.messenger", "org.telegram.ui.LaunchActivity", "Telegram")
    // WhatsApp e' visibile e accetta le foto, ma l'utente non l'ha mai scelta da qui.
    install("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker", "WhatsApp")
    val onlyRecent = QuickShareChoices.resolve(context, listOf(telegram), max = RecentShareTargets.MAX, known = false)
    assertThat(onlyRecent.map { it.target }).containsExactly(telegram)
    assertThat(QuickShareChoices.resolve(context, emptyList(), max = RecentShareTargets.MAX, known = false)).isEmpty()
  }
}
