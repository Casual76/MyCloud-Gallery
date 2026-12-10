package dev.pampa.mycloudgallery.feature.diagnostics.feedback

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.diagnostics.FluidReportSections
import dev.antigravity.fluidengine.feedback.FluidFeedbackDraft
import dev.antigravity.fluidengine.feedback.FluidFeedbackFile
import dev.antigravity.fluidengine.feedback.FluidFeedbackInfo
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSection
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSeverity
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagText
import dev.pampa.mycloudgallery.core.common.diagnostics.ExportValue
import dev.pampa.mycloudgallery.feature.diagnostics.R
import dev.pampa.mycloudgallery.feature.diagnostics.aggregate.DiagnosticsSnapshot
import dev.pampa.mycloudgallery.feature.diagnostics.catalog.DiagCodes
import dev.pampa.mycloudgallery.feature.diagnostics.export.DiagnosticsExporter
import dev.pampa.mycloudgallery.feature.diagnostics.export.ExportDocument
import dev.pampa.mycloudgallery.feature.diagnostics.export.ExportEnvironment
import dev.pampa.mycloudgallery.feature.diagnostics.item
import dev.pampa.mycloudgallery.feature.diagnostics.testHasher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * «Segnala un problema» (Fase 6C, D-R35-5): **il testo che parte non ha dati personali e nessun indirizzo web**. La sezione della galleria e'
 * l'esportazione gia' ripulita della Diagnostica (`DiagnosticsExporter.render`), solo se rispetta ancora la sua grammatica; si controlla il testo prodotto
 * davvero, cioe' i file dello ZIP che `engine-feedback` scrive (`LEGGIMI.txt`, `segnalazione.json`, `sezione-diagnostica.txt`), con dati personali messi
 * apposta in ogni punto da cui potrebbero entrare (il testo a schermo delle voci, le impronte). Niente GitHub: nessun indirizzo, nessun browser.
 */
@RunWith(RobolectricTestRunner::class)
class ProblemReportTest {

  private object Personal {
    const val USER = "mario.rossi"
    const val IP = "192.168.178.58"
    const val SHARE_PATH = "/Backup/Telefono di Mario/IMG_20251012_083000.jpg"
    const val SSID = "CasaRossi-5G"
    const val NAS_NAME = "WDMyCloud-EX2-di-casa"

    val all = listOf(USER, "mario", "rossi", IP, "192.168", "178.58", SHARE_PATH, "IMG_2025", "/Backup", SSID, "CasaRossi", NAS_NAME, "WDMyCloud")
  }

  @After
  fun tearDown() {
    FluidReportSections.remove(ProblemReport.SECTION_KEY)
    ProblemReport.latest = null
  }

  /** Un'esportazione vera, da voci con dati personali nel testo a schermo e nelle impronte. */
  private fun document(): ExportDocument {
    val items = listOf(
      item(
        code = DiagCodes.NAS_AUTH_FAILED,
        severity = DiagSeverity.ERROR,
        detail = DiagText(R.string.diagnostics_passthrough, listOf("${Personal.USER} su ${Personal.NAS_NAME} (${Personal.IP}) in ${Personal.SSID}")),
        export = mapOf("gateway" to testHasher.hash(Personal.USER), "ula0" to testHasher.hash(Personal.IP), "total" to ExportValue.Num(2)),
      ),
      item(
        code = DiagCodes.NAS_SHARE_MISSING,
        severity = DiagSeverity.WARNING,
        detail = DiagText(R.string.diagnostics_passthrough, listOf(Personal.SHARE_PATH)),
        export = mapOf("ula2" to testHasher.hash(Personal.SHARE_PATH)),
      ),
    )
    return DiagnosticsExporter.render(DiagnosticsSnapshot(mapOf(DiagSection.NETWORK_AND_NAS to items), recentEvents = 0), ExportEnvironment(sdkInt = 35))
  }

  private fun assertClean(text: String) {
    for (forbidden in Personal.all) {
      assertWithMessage("«$forbidden» e' finito nella segnalazione").that(text.contains(forbidden, ignoreCase = true)).isFalse()
    }
    assertWithMessage("un indirizzo web nella segnalazione").that(Regex("""https?://""").containsMatchIn(text)).isFalse()
  }

  @Test
  fun laSezioneEDavveroLEsportazioneRipulita_eSoloSeRispettaLaGrammatica() {
    val document = document()
    assertThat(ProblemReport.sectionText(document)).isEqualTo(document.text)
    assertClean(ProblemReport.sectionText(document))
    // Un testo fuori dalla grammatica dell'esportazione non parte (meglio niente che un dato personale).
    assertThat(ProblemReport.sectionText(ExportDocument("utente ${Personal.USER} a ${Personal.IP}", itemCount = 1))).isEmpty()
    assertThat(ProblemReport.sectionText(null)).isEmpty()
  }

  @Test
  fun soloIlFile_niente_GitHub() {
    assertThat(ProblemReport.Config.github).isNull()
    assertThat(ProblemReport.Config.appName).isEqualTo("MyCloud Gallery")
  }

  @Test
  fun iFileDelloZip_nonHannoDatiPersonali_neIndirizziWeb_eHannoLaSezioneDellaDiagnostica() = runBlocking {
    val document = document()
    ProblemReport.latest = document
    ProblemReport.install()
    val draft = FluidFeedbackDraft(description = "Il backup si ferma a meta'")
    val info = FluidFeedbackInfo.collect(RuntimeEnvironment.getApplication(), ProblemReport.Config).collectAppSections(draft)
    val entries = FluidFeedbackFile.entries(draft, info, screenshot = null)
    val names = entries.map { it.first }
    assertThat(names).contains(FluidFeedbackFile.Names.appSection(ProblemReport.SECTION_KEY))
    val all = entries.joinToString("\n") { String(it.second, Charsets.UTF_8) }
    assertClean(all)
    // La sezione c'e' davvero, con i codici del catalogo dell'esportazione.
    val section = String(entries.first { it.first == FluidFeedbackFile.Names.appSection(ProblemReport.SECTION_KEY) }.second, Charsets.UTF_8)
    assertThat(section).contains(DiagnosticsExporter.FORMAT)
    assertThat(section).contains(DiagCodes.NAS_AUTH_FAILED.id)
  }
}
