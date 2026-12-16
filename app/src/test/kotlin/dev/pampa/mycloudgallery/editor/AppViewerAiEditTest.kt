package dev.pampa.mycloudgallery.editor

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditResult
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditStart
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistOrigin
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistResultRef
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.pampa.mycloudgallery.ai.bridge.Cell
import dev.pampa.mycloudgallery.ai.bridge.snapshotOf
import dev.pampa.mycloudgallery.ai.bridge.BridgeRig
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.ai.bridge.GatedPhotoSource
import dev.pampa.mycloudgallery.ai.bridge.Ids
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditPhase
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditProgress
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditRequest
import dev.pampa.mycloudgallery.gallery.AnalysisVisibilityBoundary
import dev.pampa.mycloudgallery.integration.until
import dev.pampa.mycloudgallery.integration.Attese
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * R38 · P-32 · «Modifica con Aria», il lato dell'app ([AppViewerAiEdit]): **fallisce chiuso**. Un media nascosto, l'app bloccata, PampAI non pronta o il
 * provider degli allegati assente → zero byte e **zero richieste**; il blocco, il nascondere o l'editor che smette di raccogliere durante la modifica
 * → `cancelImageEdit` subito e niente bozza; il risultato si copia solo se tutto e' ancora aperto, poi `releaseImageEdit`. Wave B: ogni lettura dei byte
 * ripete il controllo per media e un «Nascondi» ferma subito (B2); il primo sì di PampAI apre il suo foglio e il riprova ripete ogni controllo (B5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppViewerAiEditTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Before
  fun setUp() {
    GalleryAiBridgePorts.reset()
  }

  @After
  fun tearDown() {
    GalleryAiBridgePorts.reset()
  }

  /**
   * Il cancello di prova: sessione, apertura e visibilita' a mano; [lock] cambia la sessione come `GalleryAiBridgePorts.onLocked`. Wave B (B2):
   * [hide] toglie la foto dal controllo per media e avvisa **subito** gli ascolti (come il «Nascondi» vero); [hideQuietly] solo il controllo, senza
   * avvisi.
   */
  private class Gate : AriaEditGate {
    val generation = MutableStateFlow(1L)
    @Volatile var open = true
    @Volatile var visible = true
    @Volatile var allowed = true
    var visibleCalls = 0
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun lock() {
      open = false
      generation.value = generation.value + 1
    }

    fun hide() {
      allowed = false
      visible = false
      listeners.forEach { it() }
    }

    fun hideQuietly() {
      allowed = false
    }

    override fun photoAllowedNow(session: Long, id: MediaId): Boolean = isOpen(session) && allowed

    override fun watch(id: MediaId, onRevoked: () -> Unit): AutoCloseable {
      listeners += onRevoked
      return AutoCloseable { listeners -= onRevoked }
    }

    override fun session(): Long = generation.value

    override fun isOpen(session: Long): Boolean = open && generation.value == session

    override suspend fun photoVisible(id: MediaId): Boolean {
      visibleCalls++
      return visible
    }

    override suspend fun awaitChange(session: Long, timeoutMs: Long): Boolean =
      withTimeoutOrNull(timeoutMs) { generation.first { it != session } } != null
  }

  /** PampAI di prova: conta tutto, risponde con [start] e segue con [follow]; [copy] scrive il risultato. */
  private class Pampai(
    var attach: Boolean = true,
    var ready: AriaEditReadiness = AriaEditReadiness(ready = true, maskAccepted = true),
    var start: (AiAssistImageEditRequest) -> AiAssistImageEditStart = { AiAssistImageEditStart.Started(it.opId) },
    var follow: (String) -> Flow<AiAssistImageEditProgress> = { emptyFlowOf() },
    var copy: suspend (AiAssistResultRef, File) -> AiAssistError? = { _, target -> target.writeBytes(byteArrayOf(1, 2, 3)); null },
  ) : AriaImageEditPampai {
    var readinessCalls = 0
    val edits = ArrayList<AiAssistImageEditRequest>()
    val cancelled = ArrayList<String>()
    val released = ArrayList<String>()
    var copies = 0

    /** Wave B (B5): il foglio del sì finto (null = PampAI non lo sa aprire) e i bisogni chiesti. */
    var consent: Intent? = Intent(CONSENT_ACTION)
    val consentNeeds = ArrayList<Set<String>>()

    override fun consentIntent(needs: Set<String>): Intent? {
      consentNeeds += needs
      return consent
    }

    override fun canAttach(): Boolean = attach

    override suspend fun readiness(): AriaEditReadiness {
      readinessCalls++
      return ready
    }

    override suspend fun editImage(request: AiAssistImageEditRequest): AiAssistImageEditStart {
      edits += request
      return start(request)
    }

    override fun observeImageEdit(opId: String): Flow<AiAssistImageEditProgress> = follow(opId)

    override suspend fun cancelImageEdit(opId: String) {
      cancelled += opId
    }

    override suspend fun releaseImageEdit(opId: String) {
      released += opId
    }

    var beforeOpen: () -> Unit = {}

    override suspend fun copyResult(ref: AiAssistResultRef, target: File, allowed: () -> Boolean): AiAssistError? {
      beforeOpen()
      if (!allowed()) return AiAssistError(AiAssistError.NotAuthorized)
      copies++
      return copy(ref, target)
    }

    companion object {
      const val CONSENT_ACTION = "dev.pampa.test.PAMPAI_CONSENT"

      fun emptyFlowOf(): Flow<AiAssistImageEditProgress> = flow { }
    }
  }

  private fun port(pampai: Pampai, gate: Gate, canEdit: Boolean = true) = AppViewerAiEdit(pampai, gate) { canEdit }

  private fun request(mask: ByteArray? = null, origin: String? = null) = ViewerAiEditRequest(
    mediaId = Ids.PHOTO,
    instruction = "togli la persona",
    image = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 9, 9),
    width = 64,
    height = 48,
    mask = mask,
    maskOrigin = origin,
    output = File(temp.root, "aria-edit-out.img").apply { writeBytes(byteArrayOf(0)) },
  )

  private fun ref() = AiAssistResultRef(
    id = "r1",
    uri = "content://dev.pampa.pampai.ai.result/r1",
    kind = "image",
    mime = "image/jpeg",
    bytes = 3,
    sha256 = "0".repeat(64),
    expiresInMillis = 3_600_000L,
  )

  private fun done(opId: String) = AiAssistImageEditProgress(
    opId,
    phase = AiAssistImageEdit.PhaseDelivering,
    result = AiAssistImageEditResult(ref(), 64, 48, text = "Fatto"),
  )

  // --- La disponibilita' ------------------------------------------------------------------------------------------------------------------

  @Test
  fun disponibileSoloConTuttoAperto() = runTest {
    val pampai = Pampai()
    val gate = Gate()
    assertThat(port(pampai, gate).available(Ids.PHOTO)).isTrue()

    assertThat(port(Pampai(attach = false), Gate()).available(Ids.PHOTO)).isFalse()
    assertThat(port(Pampai(), Gate().apply { visible = false }).available(Ids.PHOTO)).isFalse()
    assertThat(port(Pampai(), Gate().apply { open = false }).available(Ids.PHOTO)).isFalse()
    assertThat(port(Pampai(), Gate(), canEdit = false).available(Ids.PHOTO)).isFalse()
    assertThat(port(Pampai(ready = AriaEditReadiness.NotReady), Gate()).available(Ids.PHOTO)).isFalse()
  }

  @Test
  fun unNascostoOUnBloccoNonChiedonoNienteAPampai() = runTest {
    val hidden = Pampai()
    assertThat(port(hidden, Gate().apply { visible = false }).available(Ids.PHOTO)).isFalse()
    val locked = Pampai()
    assertThat(port(locked, Gate().apply { open = false }).available(Ids.PHOTO)).isFalse()
    assertThat(hidden.readinessCalls + locked.readinessCalls).isEqualTo(0)
  }

  @Test
  fun unErroreNellaDomandaVaLeNonDisponibile() = runTest {
    val pampai = object : AriaImageEditPampai by Pampai() {
      override suspend fun readiness(): AriaEditReadiness = throw IOException("PampAI caduta")
    }
    assertThat(AppViewerAiEdit(pampai, Gate()) { true }.available(Ids.PHOTO)).isFalse()
  }

  @Test
  fun unPampaiDiPrimaSenzaBloccoImageEditNonEPronto() {
    assertThat(ClientAriaImageEditPampai.readinessOf(AiAssistStatus(ready = true))).isEqualTo(AriaEditReadiness.NotReady)
    assertThat(ClientAriaImageEditPampai.readinessOf(AiAssistStatus(ready = false))).isEqualTo(AriaEditReadiness.NotReady)
  }

  // --- L'invio che fallisce chiuso ----------------------------------------------------------------------------------------------------------

  @Test
  fun mediaNascosto_zeroByteEZeroRichieste() = runTest {
    val pampai = Pampai()
    val req = request()
    val states = port(pampai, Gate().apply { visible = false }).edit(req).toList()
    assertThat(states).containsExactly(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.readinessCalls).isEqualTo(0)
    assertThat(pampai.edits).isEmpty()
    assertThat(pampai.cancelled + pampai.released).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun appBloccata_zeroByteEZeroRichieste() = runTest {
    val pampai = Pampai()
    val states = port(pampai, Gate().apply { open = false }).edit(request()).toList()
    assertThat(states).containsExactly(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.readinessCalls).isEqualTo(0)
    assertThat(pampai.edits).isEmpty()
  }

  @Test
  fun senzaProviderDegliAllegatiNessunInvio() = runTest {
    val pampai = Pampai(attach = false)
    port(pampai, Gate()).edit(request()).toList()
    assertThat(pampai.edits).isEmpty()
  }

  @Test
  fun unaZonaConUnModelloCheNonLaSa_nessunInvio() = runTest {
    val pampai = Pampai(ready = AriaEditReadiness(ready = true, maskAccepted = false))
    val states = port(pampai, Gate()).edit(request(mask = byteArrayOf(1, 2))).toList()
    assertThat(states).containsExactly(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_NO_MASK))
    assertThat(pampai.edits).isEmpty()
  }

  // --- La modifica ------------------------------------------------------------------------------------------------------------------------

  @Test
  fun laModificaSegueLeFasi_copiaIlRisultato_eLoRilascia() = runTest {
    val pampai = Pampai()
    pampai.follow = { op ->
      flow {
        emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseReceiving))
        emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseReceiving, receivedBytes = 5))
        emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseQueued, position = 2))
        emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseConfirming, awaitingConfirmation = true))
        emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseEditing, spent = true))
        emit(done(op))
      }
    }
    val req = request(mask = byteArrayOf(7, 7), origin = "pennello-strano")
    val states = port(pampai, Gate()).edit(req).toList()

    val sent = pampai.edits.single()
    assertThat(sent.instruction).isEqualTo("togli la persona")
    assertThat(sent.image.mime).isEqualTo("image/jpeg")
    assertThat(sent.image.size).isEqualTo(5L)
    assertThat(sent.image.width to sent.image.height).isEqualTo(64 to 48)
    assertThat(sent.mask!!.mime).isEqualTo("image/png")
    assertThat(sent.mask!!.width to sent.mask!!.height).isEqualTo(64 to 48)
    assertThat(sent.maskOrigin).isEqualTo(AiAssistImageEdit.OriginBrush)
    assertThat(sent.output).isEqualTo(AiAssistImageEdit.OutputSame)
    assertThat(sent.untrusted).isFalse()
    assertThat(sent.origin).isEqualTo(AiAssistOrigin.Foreground)
    // La foto ricevuta da PampAI: i byte non restano in memoria.
    assertThat(sent.image.source.sensitive).isTrue()

    val phases = states.filterIsInstance<ViewerAiEditProgress.Working>().map { it.phase }.distinct()
    assertThat(phases).containsExactly(
      ViewerAiEditPhase.Sending,
      ViewerAiEditPhase.Queued,
      ViewerAiEditPhase.AwaitingConfirmation,
      ViewerAiEditPhase.Editing,
    ).inOrder()
    assertThat(states.filterIsInstance<ViewerAiEditProgress.Working>().firstOrNull { it.phase == ViewerAiEditPhase.Queued }?.position).isEqualTo(2)
    val ready = states.last() as ViewerAiEditProgress.Ready
    assertThat(ready.file).isEqualTo(req.output)
    assertThat(ready.file.readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
    assertThat(ready.width to ready.height).isEqualTo(64 to 48)
    assertThat(ready.note).isEqualTo("Fatto")
    assertThat(pampai.cancelled).isEmpty()
    assertThat(pampai.released).containsExactly(sent.opId)
  }

  @Test
  fun rifiutataSubito_silDiceENonResiduaNiente() = runTest {
    val pampai = Pampai(start = { AiAssistImageEditStart.Refused(it.opId, AiAssistError(AiAssistError.NotAuthorized)) })
    val req = request()
    val states = port(pampai, Gate()).edit(req).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AiAssistError(AiAssistError.NotAuthorized).message()))
    assertThat(pampai.cancelled + pampai.released).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun ilBloccoDuranteLaModificaLaAnnullaSubito_eLaFotoDiventaMuta() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseEditing)); awaitCancellation() } })
    val req = request()
    launch {
      delay(2_500)
      gate.lock()
    }
    val states = port(pampai, gate).edit(req).toList()

    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    val op = pampai.edits.single().opId
    assertThat(pampai.cancelled).containsExactly(op)
    assertThat(pampai.released).containsExactly(op)
    assertThat(pampai.copies).isEqualTo(0)
    assertThat(pampai.edits.single().image.source.sensitive).isTrue()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun unaFotoNascostaDuranteLaModificaLaAnnulla() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseQueued)); awaitCancellation() } })
    launch {
      delay(1_500)
      gate.visible = false
    }
    val states = port(pampai, gate).edit(request()).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.cancelled).hasSize(1)
  }

  @Test
  fun lEditorCheSmetteDiRaccogliereAnnullaLaModifica() = runTest {
    val pampai = Pampai(follow = { op -> flow { emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseEditing)); awaitCancellation() } })
    val req = request()
    // Le prime due fasi (Invio, Modifica), poi l'editor si chiude.
    val seen = port(pampai, Gate()).edit(req).take(2).toList()
    assertThat(seen.map { (it as ViewerAiEditProgress.Working).phase }).containsExactly(ViewerAiEditPhase.Sending, ViewerAiEditPhase.Editing).inOrder()
    val op = pampai.edits.single().opId
    assertThat(pampai.cancelled).containsExactly(op)
    assertThat(pampai.released).containsExactly(op)
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun nascostaAModificaFinita_ilRisultatoNonSiCopia() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { gate.visible = false; emit(done(op)) } })
    val req = request()
    val states = port(pampai, gate).edit(req).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.copies).isEqualTo(0)
    assertThat(pampai.released).hasSize(1)
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun bloccataDuranteLaCopia_laBozzaNonArrivaESiCancella() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(done(op)) } })
    pampai.copy = { _, target ->
      target.writeBytes(byteArrayOf(4, 5, 6))
      gate.lock()
      null
    }
    val req = request()
    val states = port(pampai, gate).edit(req).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(states.none { it is ViewerAiEditProgress.Ready }).isTrue()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun unaCopiaRifiutataDalLettoreSiDice() = runTest {
    val pampai = Pampai(follow = { op -> flow { emit(done(op)) } }, copy = { _, _ -> AiAssistError(AiAssistError.Failed) })
    val req = request()
    val states = port(pampai, Gate()).edit(req).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AiAssistError(AiAssistError.Failed).message()))
    assertThat(req.output.exists()).isFalse()
  }

  // --- Wave B (B2): ogni lettura ripete il controllo per media, e un «Nascondi» ferma subito ------------------------------------------------

  @Test
  fun nascostaPrimaCheIlTuboLegga_nessunByteEsce_eLaModificaSiFerma() = runTest {
    val gate = Gate()
    var read: Result<ByteArray>? = null
    val pampai = Pampai(start = { req ->
      gate.hide()
      read = runCatching { req.image.source.open().use { it.readBytes() } }
      AiAssistImageEditStart.Started(req.opId)
    })
    val req = request(mask = byteArrayOf(7, 7))
    val states = port(pampai, gate).edit(req).toList()

    assertThat(read!!.exceptionOrNull()).isInstanceOf(IOException::class.java)
    val sent = pampai.edits.single()
    assertThat(sent.image.source.sensitive).isTrue()
    assertThat(sent.mask!!.source.sensitive).isTrue()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.cancelled).containsExactly(sent.opId)
    assertThat(pampai.released).containsExactly(sent.opId)
    assertThat(gate.listeners).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun ancheSenzaAvvisoUnFlussoApertoSiFermaAllaLetturaDopo() = runTest {
    val gate = Gate()
    var first = -1
    var second: Result<Int>? = null
    val pampai = Pampai(start = { req ->
      val input = req.image.source.open()
      first = input.read()
      // Solo il controllo per media cambia (nessun avviso): la sorgente se ne accorge da sola alla lettura dopo.
      gate.hideQuietly()
      second = runCatching { input.read() }
      AiAssistImageEditStart.Started(req.opId)
    })
    val states = port(pampai, gate).edit(request()).toList()

    assertThat(first).isEqualTo(0xFF)
    assertThat(second!!.exceptionOrNull()).isInstanceOf(IOException::class.java)
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.cancelled).hasSize(1)
  }

  @Test
  fun nascostaDopoLAvvio_laModificaSiFermaSubitoSenzaAspettareIlGuardiano() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseEditing)); awaitCancellation() } })
    launch {
      delay(100)
      gate.hide()
    }
    val req = request()
    val states = port(pampai, gate).edit(req).toList()

    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    // L'avviso del «Nascondi» ferma tutto da solo: il guardiano (un giro al secondo) non ha nemmeno fatto il primo giro.
    assertThat(testScheduler.currentTime).isLessThan(AppViewerAiEdit.GUARD_TICK_MS)
    val op = pampai.edits.single().opId
    assertThat(pampai.cancelled).containsExactly(op)
    assertThat(pampai.released).containsExactly(op)
    assertThat(pampai.edits.single().image.source.sensitive).isTrue()
    assertThat(gate.listeners).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun conIlCancelloVeroUnNascondiRendeMutaLaFotoDalSuoFilo_eFermaLaModifica() = runBlocking {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val following = CompletableDeferred<Unit>()
    val pampai = Pampai(follow = { op -> flow {
      emit(AiAssistImageEditProgress(op, phase = AiAssistImageEdit.PhaseEditing))
      following.complete(Unit)
      awaitCancellation()
    } })
    val editPort = AppViewerAiEdit(pampai, BridgeAriaEditGate) { true }
    var mutedAtTheStartOfHide = false
    launch {
      withTimeout(Attese.TETTO) { following.await() }
      val source = pampai.edits.single().image.source as GatedPhotoSource
      // Il primo avviso del «Nascondi» (prima ancora di togliere la foto dall'istantanea viva) rende muta la sorgente.
      rig.hide(Ids.PHOTO) { mutedAtTheStartOfHide = source.isRevoked }
    }
    val states = withTimeout(Attese.TETTO) { editPort.edit(request()).toList() }

    assertThat(mutedAtTheStartOfHide).isTrue()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.cancelled).containsExactly(pampai.edits.single().opId)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun ilControlloVeroPerMediaSeguelIstantaneaViva() = runBlocking {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val gate = BridgeAriaEditGate
    val session = gate.session()
    assertThat(gate.photoAllowedNow(session, Ids.PHOTO)).isTrue()
    // Il primo passo di «Nascondi» (`repository.forget`) basta: niente esce piu', anche prima del resto.
    rig.forgetLive(Ids.PHOTO)
    assertThat(gate.photoAllowedNow(session, Ids.PHOTO)).isFalse()
    assertThat(gate.photoAllowedNow(session + 1, Ids.VIDEO)).isFalse()
  }

  // --- Wave B (B5): il primo sì di PampAI ----------------------------------------------------------------------------------------------------

  @Test
  fun ilSiChiestoDaPampaiApreIlSuoFoglio_coiBisogniDellaModificaSeNonNeDice() = runTest {
    val pampai = Pampai(start = { AiAssistImageEditStart.Refused(it.opId, AiAssistError(AiAssistError.ConsentRequired)) })
    val req = request()
    val states = port(pampai, Gate()).edit(req).toList()

    val needs = states.last() as ViewerAiEditProgress.NeedsConsent
    assertThat(needs.intent.action).isEqualTo(Pampai.CONSENT_ACTION)
    assertThat(pampai.consentNeeds).containsExactly(setOf(AiAssistError.NeedsImageEdit))
    assertThat(pampai.cancelled + pampai.released).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun iBisogniDettiDaPampaiPassanoAlFoglio() = runTest {
    val error = AiAssistError(AiAssistError.ConsentRequired, needs = setOf(AiAssistError.NeedsApp, AiAssistError.NeedsImageEdit))
    val pampai = Pampai(start = { AiAssistImageEditStart.Refused(it.opId, error) })
    port(pampai, Gate()).edit(request()).toList()
    assertThat(pampai.consentNeeds.single()).containsExactly(AiAssistError.NeedsApp, AiAssistError.NeedsImageEdit)
  }

  @Test
  fun senzaIlFoglioDiPampaiUnMessaggioChiaro() = runTest {
    val pampai = Pampai(start = { AiAssistImageEditStart.Refused(it.opId, AiAssistError(AiAssistError.ConsentRequired)) })
    pampai.consent = null
    val states = port(pampai, Gate()).edit(request()).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CONSENT_UNAVAILABLE))
  }

  @Test
  fun nascostaMentrePampaiChiedevaIlSi_nessunFoglio() = runTest {
    val gate = Gate()
    val pampai = Pampai(start = {
      gate.hide()
      AiAssistImageEditStart.Refused(it.opId, AiAssistError(AiAssistError.ConsentRequired))
    })
    val states = port(pampai, gate).edit(request()).toList()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.consentNeeds).isEmpty()
  }

  @Test
  fun ilRiprovaDopoIlSiRipeteOgniControllo_nascostaOBloccataIntantoZeroRichieste() = runTest {
    for (meanwhile in listOf<(Gate) -> Unit>({ it.hide() }, { it.lock() })) {
      val gate = Gate()
      val pampai = Pampai(start = { AiAssistImageEditStart.Refused(it.opId, AiAssistError(AiAssistError.ConsentRequired)) })
      val editPort = port(pampai, gate)
      assertThat(editPort.edit(request()).toList().last()).isInstanceOf(ViewerAiEditProgress.NeedsConsent::class.java)
      val readinessBefore = pampai.readinessCalls

      // Mentre il foglio del sì e' aperto la foto diventa nascosta (o l'app si blocca): il riprova non manda niente e non chiede niente.
      meanwhile(gate)
      val retry = editPort.edit(request()).toList()
      assertThat(retry).containsExactly(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
      assertThat(pampai.edits).hasSize(1)
      assertThat(pampai.readinessCalls).isEqualTo(readinessBefore)
    }
  }

  // --- Wave B (B6): la revoca con l'app davanti arriva all'editor anche a modifica finita ---------------------------------------------------

  @Test
  fun laRevocaArrivaSubitoAlNascondi_senzaAspettareIlGuardiano() = runTest {
    val gate = Gate()
    val signal = async { port(Pampai(), gate).revocations(Ids.PHOTO).toList() }
    runCurrent()
    assertThat(signal.isCompleted).isFalse()
    assertThat(gate.listeners).hasSize(1)

    gate.hide()
    runCurrent()
    assertThat(signal.await()).containsExactly(Unit)
    assertThat(testScheduler.currentTime).isLessThan(AppViewerAiEdit.GUARD_TICK_MS)
    assertThat(gate.listeners).isEmpty()
  }

  @Test
  fun laRevocaArrivaAlBlocco_eSubitoSeLaFotoNonSiPuoGiaMandare() = runTest {
    val gate = Gate()
    val signal = async { port(Pampai(), gate).revocations(Ids.PHOTO).toList() }
    runCurrent()
    gate.lock()
    runCurrent()
    assertThat(signal.await()).containsExactly(Unit)
    assertThat(testScheduler.currentTime).isLessThan(AppViewerAiEdit.GUARD_TICK_MS)

    val closed = Gate().apply { allowed = false }
    assertThat(port(Pampai(), closed).revocations(Ids.PHOTO).toList()).containsExactly(Unit)
    assertThat(closed.listeners).isEmpty()
  }

  // --- Il cancello vero -------------------------------------------------------------------------------------------------------------------

  @Test
  fun ilCancelloVeroLasciaPassareSoloUnaFotoVisibileENonNascosta() = runBlocking {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val gate = BridgeAriaEditGate
    val session = gate.session()
    assertThat(gate.isOpen(session)).isTrue()
    assertThat(gate.photoVisible(Ids.PHOTO)).isTrue()
    assertThat(gate.photoVisible(Ids.HIDDEN)).isFalse()
    assertThat(gate.photoVisible(Ids.VIDEO)).isFalse()
    assertThat(gate.photoVisible(Ids.UNKNOWN)).isFalse()

    // La maschera dei nascosti rotta vale «nascosto».
    rig.mask = dev.pampa.mycloudgallery.core.library.contract.HiddenMask { throw IOException("rotta") }
    assertThat(gate.photoVisible(Ids.PHOTO)).isFalse()
  }

  @Test
  fun ilCancelloVeroSiChiudeAlBloccoEAvvisaSubito() = runBlocking {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val gate = BridgeAriaEditGate
    val session = gate.session()
    assertThat(gate.awaitChange(session, 10L)).isFalse()

    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    assertThat(gate.isOpen(session)).isFalse()
    assertThat(gate.photoVisible(Ids.PHOTO)).isFalse()

    rig.gate.decision = EntryDecision.ALLOWED
    GalleryAiBridgePorts.onLocked()
    assertThat(GalleryAiBridgePorts.generations.value).isNotEqualTo(session)
    assertThat(gate.awaitChange(session, 10L)).isTrue()
    assertThat(gate.isOpen(session)).isFalse()
  }

  @Test
  fun conIlPonteSpentoNienteEDisponibile() = runBlocking {
    val gate = BridgeAriaEditGate
    assertThat(gate.isOpen(gate.session())).isFalse()
    assertThat(gate.photoVisible(Ids.PHOTO)).isFalse()
    val pampai = Pampai()
    assertThat(AppViewerAiEdit(pampai, gate) { true }.available(Ids.PHOTO)).isFalse()
    assertThat(pampai.readinessCalls).isEqualTo(0)
  }

  // --- Wave B (sign-off): B2 canResolve pre-register + revoca prima della consegna finale, B5 resultOf -----------------------

  @Test
  fun b2_seIlConfineNonSaRisponderePrimaDellaRegistrazione_laModificaNonParte() = runBlocking {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    // Una transizione «Nascondi» ha gia' chiuso `canResolve()` prima che la foto sparisca dall'istantanea viva e prima di `watch()`.
    rig.signal.resolvable = false
    val gate = BridgeAriaEditGate
    val session = gate.session()
    assertThat(gate.photoAllowedNow(session, Ids.PHOTO)).isFalse()
    var fired = 0
    val handle = gate.watch(Ids.PHOTO) { fired++ }
    assertThat(fired).isEqualTo(1)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
    handle.close()

    val pampai = Pampai()
    val req = request()
    val states = AppViewerAiEdit(pampai, gate) { true }.edit(req).toList()
    assertThat(pampai.edits).isEmpty()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun b2_seLaRevocaScattaDuranteLaCopiaDelRisultato_laBozzaNonArrivaESiCancella() = runTest {
    val gate = Gate()
    val pampai = Pampai(
      follow = { op -> flow { emit(done(op)) } },
      copy = { _, target ->
        target.writeBytes(byteArrayOf(1, 2, 3))
        // Revoca che arriva sul filo della copia (anche se `photoVisible` non fosse ancora aggiornato).
        gate.hide()
        null
      },
    )
    val req = request()
    val states = port(pampai, gate).edit(req).toList()

    assertThat(pampai.copies).isEqualTo(1)
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun b2_seLaRevocaScattaDentroLUltimoCanEdit_laBozzaNonArrivaESiCancella() = runTest {
    val gate = Gate()
    var copied = false
    val pampai = Pampai(
      follow = { op -> flow { emit(done(op)) } },
      copy = { _, target ->
        target.writeBytes(byteArrayOf(1, 2, 3))
        copied = true
        null
      },
    )
    // L'ultima rivalidazione (dopo la copia): «Nascondi» arriva mentre `canEdit` e' sospeso, e `canEdit` risponde comunque si'.
    val editPort = AppViewerAiEdit(pampai, gate) {
      if (copied) {
        yield()
        gate.hide()
      }
      true
    }
    val req = request()
    val states = editPort.edit(req).toList()

    assertThat(pampai.copies).isEqualTo(1)
    assertThat(states.none { it is ViewerAiEditProgress.Ready }).isTrue()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun b2_seLaRevocaScattaDentroIlCanEditPrimaDellaCopia_laCopiaNonParte() = runTest {
    val gate = Gate()
    var finishedSeen = false
    val pampai = Pampai(follow = { op -> flow { finishedSeen = true; emit(done(op)) } })
    // Il controllo prima della copia: «Nascondi» arriva mentre `canEdit` e' sospeso, e `canEdit` risponde comunque si'.
    val editPort = AppViewerAiEdit(pampai, gate) {
      if (finishedSeen && pampai.copies == 0) {
        yield()
        gate.hide()
      }
      true
    }
    val req = request()
    val states = editPort.edit(req).toList()

    assertThat(pampai.copies).isEqualTo(0)
    assertThat(states.none { it is ViewerAiEditProgress.Ready }).isTrue()
    assertThat(states.last()).isEqualTo(ViewerAiEditProgress.Failed(AppViewerAiEdit.MESSAGE_CLOSED))
    assertThat(pampai.released).containsExactly(pampai.edits.single().opId)
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun b2_unaRevocaConLaBozzaInCoda_ilControlloSincronoDellEditorLaRifiuta() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(done(op)) } })
    val editPort = port(pampai, gate)
    val hold = CompletableDeferred<Unit>()
    val received = ArrayList<ViewerAiEditProgress>()
    // Buffer reale. L'editor si ferma sul primo Working, il produttore termina e rilascia PampAI.
    val consumer = launch {
      editPort.edit(request()).collect { p ->
        received += p
        if (p is ViewerAiEditProgress.Working) hold.await()
      }
    }
    runCurrent()
    assertThat(pampai.copies).isEqualTo(1)
    assertThat(received).containsExactly(ViewerAiEditProgress.Working(ViewerAiEditPhase.Sending))

    assertThat(pampai.released).hasSize(1)
    // Una revoca transitoria: il controllo corrente da solo direbbe di si'.
    gate.hide()
    gate.visible = true
    gate.allowed = true
    hold.complete(Unit)
    consumer.join()
    val ready = received.last() as ViewerAiEditProgress.Ready
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isFalse()
    assertThat(gate.listeners).isEmpty()
  }

  @Test
  fun laPresaInCaricoRilasciaLaConsegnaAncheSeIlFileResta() = runTest {
    val gate = Gate()
    val editPort = port(Pampai(follow = { op -> flow { emit(done(op)) } }), gate)
    val ready = editPort.edit(request()).toList().last() as ViewerAiEditProgress.Ready
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isTrue()
    editPort.releaseDraft(ready)
    assertThat(ready.file.exists()).isTrue()
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isFalse()
    assertThat(gate.listeners).isEmpty()
  }

  @Test
  fun bozzaApplicata_ilCatalogoNascostoPrevaleAncheConIstantaneaIndietro() = runBlocking<Unit> {
    val boundary = AnalysisVisibilityBoundary({ true }, { null }) { true }
    val rig = BridgeRig(boundary = boundary)
    GalleryAiBridgePorts.install(context, rig.host)
    rig.visibility.hidden += Ids.PHOTO
    val editPort = AppViewerAiEdit(Pampai(), BridgeAriaEditGate) { true }
    withTimeout(Attese.TETTO) { editPort.appliedRevocations(Ids.PHOTO).first() }
    assertThat(boundary.listenerCount).isEqualTo(0)
  }

  @Test
  fun laBozzaApplicataRestaPerUnAltraFoto_maSiRitiraPerUnCompagnoDiGruppo() = runBlocking<Unit> {
    lateinit var rig: BridgeRig
    val boundary = AnalysisVisibilityBoundary({ true }, { rig.timeline.value }) { true }
    rig = BridgeRig(boundary = boundary)
    GalleryAiBridgePorts.install(context, rig.host)
    val editPort = AppViewerAiEdit(Pampai(), BridgeAriaEditGate) { true }
    val revoked = async { editPort.appliedRevocations(Ids.PHOTO).first() }
    until("ascolto della bozza applicata") { boundary.listenerCount == 1 }
    boundary.transitionFor(setOf(Ids.UNKNOWN)) {
      assertThat(boundary.canKeepDraft(Ids.PHOTO)).isTrue()
      assertThat(boundary.canPublish(Ids.PHOTO)).isFalse()
    }
    assertThat(revoked.isCompleted).isFalse()
    boundary.transitionFor(setOf(Ids.NAS_ONLY)) { include ->
      include(setOf(Ids.NAS_ONLY, Ids.PHOTO))
      assertThat(boundary.canKeepDraft(Ids.PHOTO)).isFalse()
    }
    withTimeout(Attese.TETTO) { revoked.await() }
    assertThat(boundary.listenerCount).isEqualTo(0)
  }

  @Test
  fun bozzaApplicata_unAvvisoMediaStoreNonLaRitiraMaNascondiSi() = runBlocking<Unit> {
    lateinit var rig: BridgeRig
    val boundary = AnalysisVisibilityBoundary({ true }, { rig.timeline.value }) { true }
    rig = BridgeRig(boundary = boundary)
    GalleryAiBridgePorts.install(context, rig.host)
    val editPort = AppViewerAiEdit(Pampai(), BridgeAriaEditGate) { true }
    val revoked = async { editPort.appliedRevocations(Ids.PHOTO).first() }
    until("ascolto della bozza applicata") { boundary.listenerCount == 1 }
    boundary.contentChanged()
    assertThat(boundary.canResolve()).isFalse()
    assertThat(revoked.isCompleted).isFalse()
    boundary.transition { rig.forgetLive(Ids.PHOTO) }
    withTimeout(Attese.TETTO) { revoked.await() }
    assertThat(boundary.listenerCount).isEqualTo(0)
  }

  @Test
  fun unArrivoInTestaDuranteLAnteprimaLasciaLaBozzaApplicabile() = runBlocking<Unit> {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val editPort = AppViewerAiEdit(Pampai(follow = { op -> flow { emit(done(op)) } }), BridgeAriaEditGate) { true }
    val ready = editPort.edit(request()).toList().last() as ViewerAiEditProgress.Ready
    val caller = Thread.currentThread()
    val moved = snapshotOf(Cell(Ids.UNKNOWN), Cell(Ids.PHOTO))
    val nuova = object : TimelineSnapshot by moved {
      override fun indexOf(id: MediaId): Int {
        check(Thread.currentThread() !== caller)
        return moved.indexOf(id)
      }
    }
    rig.timeline.value = nuova
    rig.live.value = nuova
    rig.signal.fire()
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isTrue()
    rig.forgetLive(Ids.PHOTO)
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isFalse()
    editPort.releaseDraft(ready)
  }

  @Test
  fun dopoLaConsegnaNeApplicaNeGliAvvisiCostruisconoLIndiceDiUnaNuovaIstantanea() = runBlocking<Unit> {
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val editPort = AppViewerAiEdit(Pampai(follow = { op -> flow { emit(done(op)) } }), BridgeAriaEditGate) { true }
    val ready = editPort.edit(request()).toList().last() as ViewerAiEditProgress.Ready
    val cold = object : TimelineSnapshot by rig.snapshot {
      var indexed = false
      override fun indexOf(id: MediaId): Int {
        indexed = true
        return rig.snapshot.indexOf(id)
      }
    }
    rig.live.value = cold
    rig.timeline.value = cold
    rig.signal.fire()
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isTrue()
    assertThat(cold.indexed).isFalse()
    editPort.releaseDraft(ready)
  }

  @Test
  fun annullatoDentroEmitDiReady_nonLasciaAscoltoNeBozza() = runTest {
    val gate = Gate()
    val req = request()
    val editPort = port(Pampai(follow = { op -> flow { emit(done(op)) } }), gate)
    val entered = CompletableDeferred<Unit>()
    val consumer = launch {
      editPort.edit(req).collect {
        if (it is ViewerAiEditProgress.Ready) {
          entered.complete(Unit)
          awaitCancellation()
        }
      }
    }
    entered.await()
    consumer.cancel()
    consumer.join()
    assertThat(gate.listeners).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun chiusuraConReadyNelBuffer_rilasciaAscoltoEFile() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(done(op)) } })
    val editPort = port(pampai, gate)
    val req = request()
    val consumer = launch { editPort.edit(req).collect { awaitCancellation() } }
    runCurrent()
    assertThat(pampai.released).hasSize(1)
    consumer.cancel()
    consumer.join()
    assertThat(gate.listeners).isEmpty()
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun unaRevocaTransitoriaDopoLaRicercaDellOspiteFermaLaLettura() = runTest {
    val gate = Gate()
    val pampai = Pampai(follow = { op -> flow { emit(done(op)) } })
    pampai.beforeOpen = { gate.hide(); gate.allowed = true; gate.visible = true }
    val req = request()
    val states = port(pampai, gate).edit(req).toList()
    assertThat(states.last()).isInstanceOf(ViewerAiEditProgress.Failed::class.java)
    assertThat(pampai.copies).isEqualTo(0)
    assertThat(req.output.exists()).isFalse()
  }

  @Test
  fun ilLettoreR38RicontrollaSuIoPrimaDiAprireIlFlusso() = runBlocking<Unit> {
    val host = context.packageName
    val token = "r".repeat(20)
    val authority = "$host.ai.result"
    val result = ref().copy(
      id = token, uri = "content://$authority/r/$token",
      sha256 = "039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81",
    )
    shadowOf(context.packageManager).addOrUpdateProvider(ProviderInfo().apply {
      this.authority = authority
      packageName = host
      name = "$host.ResultProvider"
    })
    var opens = 0
    shadowOf(context.contentResolver).registerInputStreamSupplier(Uri.parse(result.uri)) {
      opens++
      byteArrayOf(1, 2, 3).inputStream()
    }
    val target = File(temp.root, "risultato.jpg")
    val error = copyAriaResult(context, host, result, target) { false }
    assertThat(error?.code).isEqualTo(AiAssistError.NotAuthorized)
    assertThat(opens).isEqualTo(0)
    assertThat(target.exists()).isFalse()
    assertThat(copyAriaResult(context, host, result, target) { true }).isNull()
    assertThat(opens).isEqualTo(1)
    assertThat(target.readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
  }

  @Test
  fun b2_laBozzaConsegnataPassaIlControlloSincronoSoloFinchéTuttoEAperto() = runTest {
    val gate = Gate()
    val editPort = port(Pampai(follow = { op -> flow { emit(done(op)) } }), gate)
    val ready = editPort.edit(request()).toList().last() as ViewerAiEditProgress.Ready
    // Una bozza che questa porta non ha consegnato: no.
    val foreign = ViewerAiEditProgress.Ready(File(temp.root, "altra.img").apply { writeBytes(byteArrayOf(1)) }, "image/jpeg", 1, 1)
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, foreign)).isFalse()
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isTrue()
    // Il blocco (la sessione della modifica non e' piu' quella corrente): no, anche senza avvisi.
    gate.lock()
    assertThat(editPort.draftAllowedNow(Ids.PHOTO, ready)).isFalse()

    // Il cancello vero: basta il primo passo di «Nascondi» (l'istantanea viva perde la foto).
    val rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
    val real = AppViewerAiEdit(Pampai(follow = { op -> flow { emit(done(op)) } }), BridgeAriaEditGate) { true }
    val delivered = real.edit(request()).toList().last() as ViewerAiEditProgress.Ready
    assertThat(real.draftAllowedNow(Ids.PHOTO, delivered)).isTrue()
    rig.forgetLive(Ids.PHOTO)
    assertThat(real.draftAllowedNow(Ids.PHOTO, delivered)).isFalse()
  }

  @Test
  fun b5_consentGrantedUsaAiAssistConsentResultOf_eRifiutaResultOkConDecisioneNegativa() {
    val editPort = port(Pampai(), Gate())

    val allowed = AiAssistConsent.resultIntent(
      AiAssistConsent.Step.Decided(
        app = AiAssistConsentState.Allowed,
        page = AiAssistConsentState.NotAsked,
        file = AiAssistConsentState.NotAsked,
        needs = mapOf(AiAssistError.NeedsImageEdit to AiAssistConsentState.Allowed),
      ),
    )
    val deniedEdit = AiAssistConsent.resultIntent(
      AiAssistConsent.Step.Decided(
        app = AiAssistConsentState.Allowed,
        page = AiAssistConsentState.NotAsked,
        file = AiAssistConsentState.NotAsked,
        needs = mapOf(AiAssistError.NeedsImageEdit to AiAssistConsentState.Denied),
      ),
    )
    val deniedApp = AiAssistConsent.resultIntent(
      AiAssistConsent.Step.Decided(
        app = AiAssistConsentState.Denied,
        page = AiAssistConsentState.NotAsked,
        file = AiAssistConsentState.NotAsked,
        needs = mapOf(AiAssistError.NeedsImageEdit to AiAssistConsentState.NotAsked),
      ),
    )

    assertThat(editPort.consentGranted(Activity.RESULT_OK, allowed)).isTrue()
    assertThat(editPort.consentGranted(Activity.RESULT_OK, deniedEdit)).isFalse()
    assertThat(editPort.consentGranted(Activity.RESULT_OK, deniedApp)).isFalse()
    assertThat(editPort.consentGranted(Activity.RESULT_OK, null)).isFalse()
    assertThat(editPort.consentGranted(Activity.RESULT_CANCELED, allowed)).isFalse()
  }
}
