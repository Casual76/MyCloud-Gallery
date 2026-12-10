package dev.pampa.mycloudgallery.feature.integrations.quick

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Revisione della Wave 3 (M4): il foglio dell'invio rapido propone solo le app recenti che accettano **l'invio vero** (azione e tipo), e un lancio fallito
 * toglie un'app dalle recenti solo se l'app non c'e' piu'.
 *  - un editor che prende una foto sola (`ACTION_SEND` di sole foto) non compare per tre video (`ACTION_SEND_MULTIPLE`), ne' per un video;
 *  - un'app che prende tutto compare sempre;
 *  - [QuickShareChoices.isGone] e' vero solo per un'app disinstallata o un'activity spenta, mai per un'app che c'e'.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class QuickShareForSendTest {

  private val context: Context = ApplicationProvider.getApplicationContext()
  private val editor = ShareTarget("com.esempio.editor", "com.esempio.editor.ModificaFoto")
  private val telegram = ShareTarget("org.telegram.messenger", "org.telegram.ui.LaunchActivity")
  private val gone = ShareTarget("com.esempio.sparita", "com.esempio.sparita.Ricevi")

  private fun install(target: ShareTarget, label: String, enabled: Boolean = true, vararg filters: IntentFilter) {
    val pm = shadowOf(context.packageManager)
    val app = ApplicationInfo().apply {
      packageName = target.packageName
      nonLocalizedLabel = label
      this.enabled = true
    }
    pm.installPackage(PackageInfo().apply {
      packageName = target.packageName
      applicationInfo = app
    })
    pm.addOrUpdateActivity(ActivityInfo().apply {
      packageName = target.packageName
      name = target.className
      applicationInfo = app
      exported = true
      this.enabled = enabled
    })
    for (filter in filters) pm.addIntentFilterForActivity(target.component, filter)
  }

  private fun filter(action: String, type: String) = IntentFilter(action).apply {
    addCategory(Intent.CATEGORY_DEFAULT)
    addDataType(type)
  }

  private fun send(action: String, type: String) = Intent(action).setType(type)

  @Test
  fun soloLeAppRecentiCheAccettanoLInvioVero() {
    install(editor, "Editor", true, filter(Intent.ACTION_SEND, "image/*"))
    install(telegram, "Telegram", true, filter(Intent.ACTION_SEND, "*/*"), filter(Intent.ACTION_SEND_MULTIPLE, "*/*"))
    val recent = listOf(editor, telegram)

    // Il tipo come lo mette `ShareIntents.send` (foto, video o qualunque).
    val photo = QuickShareChoices.forSend(context, recent, send(Intent.ACTION_SEND, "image/*"))
    assertThat(photo.map { it.target }).containsExactly(editor, telegram).inOrder()

    val threeVideos = QuickShareChoices.forSend(context, recent, send(Intent.ACTION_SEND_MULTIPLE, "video/*"))
    assertWithMessage("l'editor di foto non prende tre video").that(threeVideos.map { it.target }).containsExactly(telegram)

    val oneVideo = QuickShareChoices.forSend(context, recent, send(Intent.ACTION_SEND, "video/*"))
    assertWithMessage("l'editor di foto non prende un video").that(oneVideo.map { it.target }).containsExactly(telegram)

    val twoPhotos = QuickShareChoices.forSend(context, recent, send(Intent.ACTION_SEND_MULTIPLE, "image/*"))
    assertWithMessage("l'editor prende una foto sola").that(twoPhotos.map { it.target }).containsExactly(telegram)

    // Mai la nostra app, mai un'app che non c'e', mai un'app senza azione.
    assertThat(QuickShareChoices.forSend(context, listOf(ShareTarget(context.packageName, "x.Y"), gone), send(Intent.ACTION_SEND, "image/jpeg"))).isEmpty()
    assertThat(QuickShareChoices.forSend(context, recent, Intent().setType("image/jpeg"))).isEmpty()
  }

  @Test
  fun unAppSiDimenticaSoloSeNonCePiu() {
    install(editor, "Editor", true, filter(Intent.ACTION_SEND, "image/*"))
    install(telegram, "Telegram", false, filter(Intent.ACTION_SEND, "*/*"))
    assertWithMessage("un'app che c'e' ma non prende quell'invio resta").that(QuickShareChoices.isGone(context, editor)).isFalse()
    assertWithMessage("un'app disinstallata si dimentica").that(QuickShareChoices.isGone(context, gone)).isTrue()
    assertWithMessage("un'activity spenta non si puo' avviare").that(QuickShareChoices.isGone(context, telegram)).isTrue()
  }
}
