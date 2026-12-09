package dev.pampa.mycloudgallery.feature.integrations.quick

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Cantiere 7 (Wave 2D): l'invio rapido alle ultime app scelte, senza componenti nel manifest e senza `<queries>`. Si ricorda solo cio' che l'utente ha
 * scelto (detto dal sistema al ricevitore registrato a runtime e non esportato), al piu' quattro, mai la nostra app; un'app che non c'e' piu' sparisce; la
 * scorciatoia compare solo se il sistema dice il nome dell'app.
 */
@RunWith(AndroidJUnit4::class)
class RecentShareTargetsTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private val whatsapp = ShareTarget("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker")
  private val telegram = ShareTarget("org.telegram.messenger", "org.telegram.ui.LaunchActivity")

  @Test
  fun leUltimeAppScelteDallaPiuRecente_AlPiuQuattro_MaiLaNostra() {
    val targets = RecentShareTargets(InMemoryShareTargetStore(), ownPackage = "dev.pampa.mycloudgallery")
    targets.record(whatsapp)
    targets.record(telegram)
    targets.record(whatsapp)
    assertThat(targets.recent()).containsExactly(whatsapp, telegram).inOrder()
    targets.record(ShareTarget("dev.pampa.mycloudgallery", "dev.pampa.mycloudgallery.MainActivity"))
    assertThat(targets.recent()).hasSize(2)
    for (n in 1..5) targets.record(ShareTarget("com.example.app$n", "com.example.Share"))
    assertThat(targets.recent()).hasSize(RecentShareTargets.MAX)
    assertThat(targets.recent().first().packageName).isEqualTo("com.example.app5")
    targets.forget(targets.recent().first())
    assertThat(targets.recent().map { it.packageName }).doesNotContain("com.example.app5")
    targets.clear()
    assertThat(targets.recent()).isEmpty()
    // Mai nei log.
    assertThat(whatsapp.toString()).doesNotContain("whatsapp")
  }

  @Test
  fun lArchivioSuFileSopravviveEScartaLeRigheRovinate() {
    val dir = Files.createTempDirectory("targets").toFile()
    try {
      val file = File(dir, "share-targets")
      RecentShareTargets(FileShareTargetStore(file), "dev.pampa.mycloudgallery").apply {
        record(telegram)
        record(whatsapp)
      }
      assertThat(RecentShareTargets(FileShareTargetStore(file), "dev.pampa.mycloudgallery").recent()).containsExactly(whatsapp, telegram).inOrder()
      file.writeText("../../etc/passwd\ncom.whatsapp/com.whatsapp.Main\nnome con spazi/x\n\ncom.ok/\n")
      assertThat(FileShareTargetStore(file).read()).containsExactly(ShareTarget("com.whatsapp", "com.whatsapp.Main"))
      assertThat(ShareTarget.of("com.whatsapp", "a/b")).isNull()
      assertThat(ShareTarget.of("whatsapp", "Main")).isNull()
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun laSceltaDellAppPortaIlRitornoSulNostroPacchetto() {
    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg")
    val chooser = ShareChooser.chooser(context, send, null)
    assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
    // Da Android 15 (flag `enableChooserResult`) il sistema mette il mittente sotto EXTRA_CHOOSER_RESULT_INTENT_SENDER; il ritorno porta comunque
    // EXTRA_CHOSEN_COMPONENT, che e' cio' che legge il ricevitore. Prima di 15 sta sotto EXTRA_CHOSEN_COMPONENT_INTENT_SENDER.
    @Suppress("DEPRECATION")
    val sender = chooser.getParcelableExtra<IntentSender>(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER)
      ?: chooser.getParcelableExtra<IntentSender>("android.intent.extra.CHOOSER_RESULT_INTENT_SENDER")
    assertThat(sender).isNotNull()
    @Suppress("DEPRECATION")
    assertThat(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.action).isEqualTo(Intent.ACTION_SEND)
  }

  @Test
  fun ilRicevitoreRegistraLAppSceltaDalSistema_ESoloQuella() {
    val targets = RecentShareTargets(InMemoryShareTargetStore(), context.packageName)
    val tracker = ShareTargetTracker(context, targets)
    tracker.attach()
    try {
      context.sendBroadcast(
        Intent(ShareChooser.ACTION_CHOSEN).setPackage(context.packageName).putExtra(Intent.EXTRA_CHOSEN_COMPONENT, whatsapp.component),
      )
      ShadowLooper.idleMainLooper()
      assertThat(targets.recent()).containsExactly(whatsapp)
      // Un ritorno senza componente, o con un componente rovinato, non cambia niente.
      assertThat(ShareTargetTracker.chosenOf(Intent(ShareChooser.ACTION_CHOSEN))).isNull()
      assertThat(ShareTargetTracker.chosenOf(Intent().putExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName("x", "y")))).isNull()
    } finally {
      tracker.detach()
    }
  }

  @Test
  fun leScorciatoieCompaionoSoloPerLeAppCheIlSistemaLasciaVedere() {
    val pm = shadowOf(context.packageManager)
    val app = ApplicationInfo().apply {
      packageName = "org.telegram.messenger"
      nonLocalizedLabel = "Telegram"
      enabled = true
    }
    pm.installPackage(PackageInfo().apply {
      packageName = "org.telegram.messenger"
      applicationInfo = app
    })
    pm.addOrUpdateActivity(ActivityInfo().apply {
      packageName = "org.telegram.messenger"
      name = "org.telegram.ui.LaunchActivity"
      applicationInfo = app
      exported = true
      enabled = true
    })
    val choices = QuickShareChoices.resolve(context, listOf(whatsapp, telegram, ShareTarget(context.packageName, "x.Y")))
    // WhatsApp non e' visibile (o non c'e'): niente scorciatoia senza nome. La nostra app mai.
    assertThat(choices.map { it.target }).containsExactly(telegram)
    assertThat(choices.single().label).isEqualTo("Telegram")
  }
}
