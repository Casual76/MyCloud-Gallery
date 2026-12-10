package dev.pampa.mycloudgallery.account

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Fase 6 della migrazione R35 (Wave 3, Cantiere 3C; D-R35-4, D-R35-5, D-R35-6) nel manifest **unito** di debug (`processDebugManifest`: quello che finisce
 * nell'APK, coi manifest dei moduli dell'engine e il filtro di `filterDebugNativeLibraries`). Le stesse cose che `verifyReleaseManifest` pretende sul
 * manifest di release (`pampaAccountReceiverPolicy`, `disabledByDefault`, l'elenco chiuso dei componenti e dei permessi):
 * - l'avviso di Pampa Store e' un solo ricevitore, esportato con un solo filtro e la sola azione `dev.pampa.account.CHANGED`, e nessun altro la ascolta;
 * - i due ricevitori di `engine-notify` non sono esportati e quello del ripristino e' spento;
 * - c'e' il permesso normale dei Live Updates, e non c'e' `USE_FINGERPRINT` (lo toglie `core-security`, anche quello di `engine-security`);
 * - i tre alias dell'icona restano quelli della galleria (D-R35-4): nessun meta-data `dev.pampa.account.ICON_SET`, quindi `PampaAppIcons` non li tocca;
 * - le `<queries>` di WhatsApp per «Segnala un problema».
 */
class PampaManifestTest {

  private val manifest: Document by lazy {
    val file = File("build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml")
    assertWithMessage("il manifest unito di debug non c'e': ${file.absolutePath}").that(file.isFile).isTrue()
    DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)
  }

  private fun Element.android(name: String): String? = if (hasAttributeNS(ANDROID, name)) getAttributeNS(ANDROID, name) else null

  private fun Element.children(tag: String): List<Element> =
    (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

  private fun all(tag: String): List<Element> =
    (0 until manifest.getElementsByTagName(tag).length).map { manifest.getElementsByTagName(tag).item(it) as Element }

  private fun components(): List<Element> = COMPONENT_TAGS.flatMap { all(it) }

  @Test
  fun lAvvisoDiPampaStoreEUnSoloRicevitoreConLaSolaAzioneDellAvviso() {
    val receivers = all("receiver").filter { it.android("name") == PAMPA_RECEIVER }
    assertThat(receivers).hasSize(1)
    val receiver = receivers.single()
    assertThat(receiver.android("exported")).isEqualTo("true")
    val filters = receiver.children("intent-filter")
    assertThat(filters).hasSize(1)
    val parts = filters.single().childNodes.let { nodes -> (0 until nodes.length).map { nodes.item(it) } }.filterIsInstance<Element>()
      .map { it.tagName + ":" + it.android("name") }
    assertThat(parts).containsExactly("action:$PAMPA_ACTION")
    val listeners = components().filter { component ->
      component.children("intent-filter").any { filter -> filter.children("action").any { it.android("name") == PAMPA_ACTION } }
    }.map { it.android("name") }
    assertThat(listeners).containsExactly(PAMPA_RECEIVER)
  }

  @Test
  fun iRicevitoriDiEngineNotifyNonSonoEsportati_eIlRipristinoESpento() {
    val notify = all("receiver").filter { it.android("name")?.startsWith("dev.antigravity.fluidengine.notify.") == true }.associateBy { it.android("name") }
    assertThat(notify.keys).containsExactly(NOTIFY_RECEIVER, NOTIFY_RESTORE_RECEIVER)
    for (receiver in notify.values) assertThat(receiver.android("exported")).isEqualTo("false")
    assertThat(notify.getValue(NOTIFY_RESTORE_RECEIVER).android("enabled")).isEqualTo("false")
  }

  @Test
  fun ilPermessoDeiLiveUpdatesCe_eUseFingerprintNo() {
    val permissions = all("uses-permission").map { it.android("name") }
    assertThat(permissions).contains("android.permission.POST_PROMOTED_NOTIFICATIONS")
    assertThat(permissions).doesNotContain("android.permission.USE_FINGERPRINT")
  }

  @Test
  fun iTreAliasDellIconaRestanoDellaGalleria_senzaLaFamigliaDIconeDiPampaStore() {
    val withIconSet = components().filter { component -> component.children("meta-data").any { it.android("name") == ICON_SET } }
    assertWithMessage("componenti con il meta-data $ICON_SET (PampaAppIcons cambierebbe l'icona)").that(withIconSet.map { it.android("name") }).isEmpty()
    val aliases = all("activity-alias").map { it.android("name") }
    assertThat(aliases).containsAtLeast(
      "dev.pampa.mycloudgallery.LauncherAuto",
      "dev.pampa.mycloudgallery.LauncherLight",
      "dev.pampa.mycloudgallery.LauncherDark",
    )
  }

  @Test
  fun leQueriesDiWhatsAppPerSegnalaUnProblema() {
    val packages = all("queries").flatMap { it.children("package") }.map { it.android("name") }
    assertThat(packages).containsAtLeast("com.whatsapp", "com.whatsapp.w4b", "com.pampa.store")
  }

  private companion object {
    const val ANDROID = "http://schemas.android.com/apk/res/android"
    const val PAMPA_RECEIVER = "dev.antigravity.fluidengine.account.PampaAccountChangedReceiver"
    const val PAMPA_ACTION = "dev.pampa.account.CHANGED"
    const val NOTIFY_RECEIVER = "dev.antigravity.fluidengine.notify.FluidNotifyReceiver"
    const val NOTIFY_RESTORE_RECEIVER = "dev.antigravity.fluidengine.notify.FluidNotifyRestoreReceiver"
    const val ICON_SET = "dev.pampa.account.ICON_SET"
    val COMPONENT_TAGS = listOf("activity", "activity-alias", "service", "receiver", "provider")
  }
}
