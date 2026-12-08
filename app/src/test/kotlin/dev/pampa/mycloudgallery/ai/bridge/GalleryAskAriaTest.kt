package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.aiui.aria.FluidAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaRequest
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaStage
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaState
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PampAI di prova: risponde con [replies] e ricorda le domande. */
private class FakePampai(
  var status: AiAssistStatus = AiAssistStatus(ready = true, tools = true, page = true, appConsent = AiAssistConsentState.Allowed, pageConsent = AiAssistConsentState.Allowed),
  var replies: List<AiAssistProgress> = listOf(AiAssistProgress(text = "Una spiaggia al tramonto.", done = true)),
) : AskAriaPampai {
  val asked: MutableList<AiAssistRequest> = mutableListOf()
  var consents: Int = 0

  override suspend fun check(): AiAssistStatus = status

  override fun ask(request: AiAssistRequest): Flow<AiAssistProgress> {
    asked += request
    return flowOf(*replies.toTypedArray())
  }

  override fun consentIntent(): Intent? {
    consents++
    return Intent("prova.CONSENSO")
  }

  override fun actionIntent(action: String): Intent? = null
}

/**
 * Fase 5B (R35): «Chiedi ad Aria» nella galleria. La domanda parte con `tools = caller_only` e `untrusted = true`; la pagina porta i soli fatti puliti
 * dei media **visibili** (mai un nascosto, mai percorsi o coordinate), con il loro id per `dettagli_media` e `guarda_foto`; con l'app bloccata non parte
 * niente; il primo si' di PampAI fa ripartire la domanda.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GalleryAskAriaTest {

  private val rig = BridgeRig()

  private fun TestScope.aria(pampai: FakePampai): GalleryAskAria =
    GalleryAskAria(pampai, describe = { ids, chars -> rig.host.describe(ids, chars) }, scope = TestScope(StandardTestDispatcher(testScheduler)), now = { 0L })

  @Test
  fun dalViewerLaPaginaPortaLaFotoConIlSuoIdEDomandaSoloAiToolDellaGalleria() = runTest {
    val pampai = FakePampai()
    val aria = aria(pampai)
    aria.askAboutMedia(Ids.PHOTO)
    aria.send(FluidAskAriaRequest("q1", "Cosa si vede?"))
    advanceUntilIdle()
    val request = pampai.asked.single()
    assertThat(request.tools).isEqualTo(AiAssistRequest.ToolsCallerOnly)
    assertThat(request.untrusted).isTrue()
    val page = checkNotNull(request.page)
    assertThat(page.address).isEqualTo(MediaLinkUri.of(Ids.PHOTO))
    assertThat(page.preview()).contains(Ids.PHOTO.value)
    assertThat(page.preview()).contains("Firenze")
    assertThat(page.preview()).contains("Anna")
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Done)
    assertThat(aria.turn?.answer).isEqualTo("Una spiaggia al tramonto.")
  }

  @Test
  fun dallaRicercaLaPaginaPortaIPrimiCinqueVisibiliMaiUnNascosto() = runTest {
    val pampai = FakePampai()
    val aria = aria(pampai)
    aria.offerSearch("mare", listOf(Ids.HIDDEN, Ids.PHOTO, Ids.UNKNOWN, Ids.VIDEO, Ids.NAS_ONLY))
    aria.send(FluidAskAriaRequest("q1", "Riassumi"))
    advanceUntilIdle()
    val page = checkNotNull(pampai.asked.single().page)
    val text = page.preview()
    assertThat(text).doesNotContain(Ids.HIDDEN.value)
    assertThat(text).doesNotContain(Ids.UNKNOWN.value)
    assertThat(text).contains(Ids.PHOTO.value)
    assertThat(text).contains(Ids.VIDEO.value)
    // Nell'ordine dei risultati, uno per riga, l'id davanti.
    assertThat(page.lines.first()).startsWith("1. id ${Ids.PHOTO.value}")
    for (forbidden in listOf("/storage", "smb://", "content://", "latitude", "longitude")) assertThat(text).doesNotContain(forbidden)
  }

  @Test
  fun conIlFiltroDeiNascostiRottoLaPaginaNonPortaNessunMedia() = runTest {
    rig.mask = BrokenMask
    val pampai = FakePampai()
    val aria = aria(pampai)
    aria.offerSearch("mare", listOf(Ids.PHOTO, Ids.VIDEO))
    aria.send(FluidAskAriaRequest("q1", "Riassumi"))
    advanceUntilIdle()
    val text = checkNotNull(pampai.asked.single().page).preview()
    assertThat(text).doesNotContain(Ids.PHOTO.value)
    assertThat(text).doesNotContain(Ids.VIDEO.value)
  }

  @Test
  fun conLAppBloccataNonParteNiente() = runTest {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val pampai = FakePampai()
    val aria = aria(pampai)
    aria.askAboutMedia(Ids.PHOTO)
    aria.send(FluidAskAriaRequest("q1", "Cosa si vede?"))
    advanceUntilIdle()
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
  }

  @Test
  fun senzaPampaiLaDomandaNonParteEDiceIlPerche() = runTest {
    val pampai = FakePampai(status = AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotInstalled)))
    val aria = aria(pampai)
    aria.send(FluidAskAriaRequest("q1", "Ciao"))
    advanceUntilIdle()
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isNotEmpty()
  }

  @Test
  fun ilPrimoSiDiPampaiFaRipartireLaDomandaUnaVolta() = runTest {
    val pampai = FakePampai(replies = listOf(AiAssistProgress(error = AiAssistError(AiAssistError.ConsentRequired, needs = setOf(AiAssistError.NeedsApp)))))
    val aria = aria(pampai)
    aria.send(FluidAskAriaRequest("q1", "Ciao"))
    advanceUntilIdle()
    assertThat(pampai.consents).isEqualTo(1)
    assertThat(aria.consent).isNotNull()
    // L'utente dice si' nel foglio di PampAI: la domanda riparte, e questa volta un altro «serve il si'» resta un errore (niente giri infiniti).
    val yes = Intent()
      .putExtra("dev.antigravity.fluidengine.ai.extra.ASSIST_APP_CONSENT", "allowed")
      .putExtra("dev.antigravity.fluidengine.ai.extra.ASSIST_CONSENT", "allowed")
    aria.onConsentResult(android.app.Activity.RESULT_OK, yes)
    advanceUntilIdle()
    assertThat(pampai.asked).hasSize(2)
    assertThat(pampai.consents).isEqualTo(1)
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
  }

  @Test
  fun chiudereDimenticaLaDomandaLaBozzaPendingEIlSoggetto() = runTest {
    val aria = aria(FakePampai())
    val restored = checkNotNull(
      FluidAskAriaState.Saver.restore(listOf("Working", "Domanda sensibile non ancora inviata", "true", "p-1", "Invio in sospeso")),
    )
    aria.replaceSurfaceForTest(restored)
    assertThat(aria.surface.draft).isNotEmpty()
    assertThat(aria.surface.pending?.id).isEqualTo("p-1")
    assertThat(aria.surface.unread).isTrue()
    assertThat(aria.surface.stage).isEqualTo(FluidAskAriaStage.Working)

    aria.askAboutMedia(Ids.PHOTO)
    aria.send(FluidAskAriaRequest("q1", "Cosa si vede?"))
    advanceUntilIdle()
    val surfaceBefore = aria.surface
    aria.close()
    assertThat(aria.turn).isNull()
    assertThat(aria.subject).isNull()
    assertThat(aria.activeSubject).isNull()
    assertThat(aria.surface).isNotSameInstanceAs(surfaceBefore)
    assertThat(aria.surface.stage).isEqualTo(FluidAskAriaStage.Closed)
    assertThat(aria.surface.isOpen).isFalse()
    assertThat(aria.surface.draft).isEmpty()
    assertThat(aria.surface.pending).isNull()
    assertThat(aria.surface.unread).isFalse()
  }
}
