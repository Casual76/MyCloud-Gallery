// Wave B (B1): la prova del contratto legge il filo (`AiAssistProtocol`) e fa girare l'ospite R38 vero (`AiAssistHost.ask`), interni dell'engine.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistCall
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistCaller
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistChat
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistClient
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistExecutor
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistFileCapabilities
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistFileForm
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistFileHost
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistFileModels
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistFileReader
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistHost
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistIncoming
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPage
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPdfPages
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPolicy
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProtocol
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistSink
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStart
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistTicket
import dev.antigravity.fluidengine.ai.bridge.assist.DirectoryAiAssistFileStorage
import dev.antigravity.fluidengine.ai.bridge.assist.InMemoryAiAssistChatStore
import dev.antigravity.fluidengine.ai.bridge.assist.InMemoryAiAssistConsentStore
import dev.antigravity.fluidengine.aiui.aria.FluidAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaRequest
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** PampAI di prova che legge i file (protocollo 4): ricorda le domande con e senza foto, i biglietti fermati e cosa ha letto. */
private class FilesPampai(
  var files: AiAssistFileCapabilities? = AiAssistFileCapabilities(
    consent = AiAssistConsentState.Allowed,
    original = AiAssistFileCapabilities.Original(types = listOf(AiAssistFileCapabilities.OriginalType("image/jpeg"))),
  ),
  var attach: Boolean = true,
) : AskAriaPampai {
  val asked: MutableList<AiAssistRequest> = mutableListOf()
  val started: MutableList<AiAssistRequest> = mutableListOf()
  val cancelled: MutableList<AiAssistTicket> = mutableListOf()
  val read: MutableList<ByteArray> = mutableListOf()
  val askedConsentNeeds: MutableList<Set<String>> = mutableListOf()
  var askReplies: (AiAssistRequest) -> Flow<AiAssistProgress> = { flowOf(AiAssistProgress(text = "Dalla pagina.", done = true)) }

  /** Come risponde `start`: di serie legge la foto (come PampAI) e parte. */
  var onStart: (AiAssistRequest) -> AiAssistStart = { request ->
    read += request.file!!.source.open().use { it.readBytes() }
    AiAssistStart.Started(TICKET)
  }

  /** Come prosegue la domanda partita con la foto: di serie ricevuta e finita. */
  var progress: () -> Flow<AiAssistProgress> = {
    flowOf(AiAssistProgress(fileReceivedBytes = 10L), AiAssistProgress(text = "Una foto del Duomo.", done = true))
  }

  override suspend fun check(): AiAssistStatus = AiAssistStatus(
    ready = true,
    tools = true,
    page = true,
    appConsent = AiAssistConsentState.Allowed,
    pageConsent = AiAssistConsentState.Allowed,
    protocol = 4,
    files = files,
  )

  override fun ask(request: AiAssistRequest): Flow<AiAssistProgress> {
    asked += request
    return askReplies(request)
  }

  override fun consentIntent(): Intent? = Intent("prova.CONSENSO")

  override fun consentIntent(needs: Set<String>): Intent? {
    askedConsentNeeds += needs
    return Intent("prova.CONSENSO").putExtra("needs", needs.toTypedArray())
  }

  override fun actionIntent(action: String): Intent? = null

  override fun canAttach(): Boolean = attach

  override suspend fun start(request: AiAssistRequest): AiAssistStart {
    started += request
    return onStart(request)
  }

  override fun observe(ticket: AiAssistTicket): Flow<AiAssistProgress> = progress()

  override suspend fun cancel(ticket: AiAssistTicket): Boolean {
    cancelled += ticket
    return true
  }

  companion object {
    val TICKET = AiAssistTicket(sendId = "s1", requestId = "r1", chatId = "c1")
  }
}

/**
 * Verifica solo la cancellazione cooperativa. [transmit] sospende prima dell'invio ([sent]). In R38 il produttore ATOMIC ancora in coda
 * puo' arrivare a METHOD_ASK senza sospendersi anche se annullato (MG-25, R39), e qui non si simula il retry v4. Con
 * [finishAfterSend] falso, dopo la trasmissione la risposta resta aperta finche' non la si annulla ([cancelledAfterSend], come `cancelQuietly`).
 */
private class HeldTransmission(var finishAfterSend: Boolean = true) {
  val transmit = CompletableDeferred<Unit>()
  val sent: MutableList<AiAssistRequest> = mutableListOf()

  @Volatile
  var cancelledAfterSend: Boolean = false

  fun reply(request: AiAssistRequest): Flow<AiAssistProgress> = flow {
    transmit.await()
    sent += request
    emit(AiAssistProgress())
    if (finishAfterSend) {
      emit(AiAssistProgress(text = "Dalla pagina.", done = true))
    } else {
      try {
        awaitCancellation()
      } finally {
        cancelledAfterSend = true
      }
    }
  }
}

/**
 * R38 · MG-01 · «Chiedi ad Aria» con la foto aperta allegata: un JPEG senza EXIF **in memoria**, solo per una foto visibile e non nascosta, con l'app
 * aperta e PampAI che legge i file. **Fallisce chiuso**: nascosto, bloccata, filtro rotto, nascosta durante la decodifica → nessun byte, nessun
 * file su disco. Il blocco, la chiusura del viewer, «Ferma» e `close()` fermano il biglietto, rendono muta la sorgente e puliscono `ai-bridge/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class GalleryAskAriaPhotoTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private lateinit var rig: BridgeRig
  private var releases = 0

  @Before
  fun setUp() {
    GalleryAiBridgePorts.reset()
    rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
  }

  @After
  fun tearDown() {
    GalleryAiBridgePorts.reset()
  }

  private fun TestScope.aria(pampai: FilesPampai, afterDescribe: () -> Unit = {}): GalleryAskAria = GalleryAskAria(
    pampai,
    describe = { ids, chars -> rig.host.describe(ids, chars).also { afterDescribe() } },
    scope = TestScope(StandardTestDispatcher(testScheduler)),
    now = { 0L },
    photos = HostAskAriaPhotos(rig.host),
    onRelease = {
      releases++
      GalleryAiBridgePorts.sweepParts(olderThanMs = 0L)
    },
  )

  private fun TestScope.askAbout(aria: GalleryAskAria, id: MediaId, question: String = "Cosa si vede?") {
    aria.askAboutMedia(id)
    aria.send(FluidAskAriaRequest("q-${question.hashCode()}", question))
    advanceUntilIdle()
  }

  /** Tutti i file sotto la cache e i file dell'app: una domanda ad Aria non ne deve creare nessuno. */
  private fun filesOnDisk(): Set<String> =
    listOf(context.cacheDir, context.filesDir).flatMap { root -> root.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList() }.toSet()

  private fun ByteArray.indexOf(needle: ByteArray): Int {
    outer@ for (i in 0..size - needle.size) {
      for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
      return i
    }
    return -1
  }

  // --- La foto pubblica -----------------------------------------------------------------------------------------------------------------------

  @Test
  fun dalViewerUnaFotoVisibileSiAllegaComeJpegSenzaExifInMemoria() = runTest {
    val before = filesOnDisk()
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val request = pampai.started.single()
    assertThat(pampai.asked).isEmpty()
    assertThat(request.chat).isEqualTo(AiAssistChat.New)
    assertThat(request.tools).isEqualTo(AiAssistRequest.ToolsCallerOnly)
    assertThat(request.untrusted).isTrue()
    // Wave B (B1): la domanda con il file e' una v4 **senza pagina** (l'host R38 rifiuta una v4 con la pagina).
    assertThat(request.page).isNull()
    val file = checkNotNull(request.file)
    assertThat(file.type).isEqualTo("image/jpeg")
    assertThat(file.form).isEqualTo(AiAssistFileForm.Original)
    // Il nome che PampAI mostra: tipo e data, mai il nome del file sul telefono o sul NAS.
    assertThat(file.name).isEqualTo("Foto del 12 marzo 2024.jpg")
    val jpeg = pampai.read.single()
    assertThat(jpeg.size).isGreaterThan(2)
    assertThat(jpeg[0]).isEqualTo(0xFF.toByte())
    assertThat(jpeg[1]).isEqualTo(0xD8.toByte())
    // Zero EXIF (niente segmento APP1 «Exif»), quindi zero GPS, modello o data originale.
    assertThat(jpeg.indexOf("Exif".toByteArray())).isEqualTo(-1)
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Done)
    assertThat(aria.turn?.answer).isEqualTo("Una foto del Duomo.")
    // Nessun file scritto: la foto sta solo in memoria. Finita la domanda, il biglietto si dimentica.
    assertThat(filesOnDisk()).isEqualTo(before)
    assertThat(File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR).listFiles().orEmpty()).isEmpty()
    assertThat(aria.attachmentInFlight).isFalse()
    assertThat(pampai.cancelled).isEmpty()
    // Wave B (B2): finita la consegna nessuno ascolta piu' la visibilita'.
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun laDomandaConLaFotoEUnaV4SenzaPaginaCheLHostR38Accetta() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val request = pampai.started.single()
    val photo = request.file!!.source

    // 1. Il filo, come lo scrive `AiAssistClient.start` e come lo rilegge l'ospite: protocollo 4, chat nuova, un file, **nessuna pagina**.
    val uri = "content://$GalleryPkg.ai.attach/f/gettoneDiProvaMG01xxxxxx"
    val json = AiAssistProtocol.askRequest(request, "invioDiProvaMG01xxxxxx", uri)
    val wire = checkNotNull(AiAssistProtocol.askOf(json))
    assertThat(wire.pageSent).isFalse()
    assertThat(wire.page).isNull()
    assertThat(wire.protocol).isEqualTo(AiAssistProtocol.PROTOCOL_FILES)
    assertThat(wire.v4).isTrue()
    assertThat(wire.chatNew).isTrue()
    assertThat(wire.untrusted).isTrue()
    assertThat(wire.tools).isIn(AiAssistRequest.ClientTools)
    assertThat(wire.files.single().type).isEqualTo("image/jpeg")
    // Senza pagina il filo non porta l'id ne' l'indirizzo del media.
    assertThat(json.toString()).doesNotContain(Ids.PHOTO.value)

    // 2. L'ospite R38 vero (l'ordine dei controlli di `chatRefusal`), con un lettore che apre la sorgente della galleria come farebbe il tubo.
    val delivered = ByteArrayOutputStream()
    var opened = 0
    val executed = mutableListOf<AiAssistCall>()
    val reader = object : AiAssistFileReader {
      override fun providerOwner(authority: String): String? = if (authority == "$GalleryPkg.ai.attach") GalleryPkg else null

      override fun open(uri: String): AiAssistIncoming {
        opened++
        val tee = object : FilterInputStream(photo.open()) {
          override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> if (n > 0) delivered.write(b, off, n) }
        }
        return object : AiAssistIncoming {
          override val stream: InputStream = tee
          override fun checkError() {}
          override fun close() { tee.close() }
        }
      }
    }
    val host = r38Host(reader, executed)
    val caller = AiAssistCaller(GalleryPkg, "MyCloud Gallery")
    // Controprova: la stessa domanda con la pagina (com'era prima di Wave B) e' rifiutata dall'ospite, prima di aprire l'indirizzo.
    val withPage = AiAssistRequest(
      task = request.task,
      page = AiAssistPage(title = "Una foto di MyCloud Gallery"),
      tools = request.tools,
      chat = AiAssistChat.New,
      file = request.file,
      untrusted = true,
    )
    val refused = host.ask(caller, AiAssistProtocol.askRequest(withPage, "invioDiProvaMG01conPagina", uri), null).response
    assertThat(AiAssistProtocol.errorOf(refused)?.code).isEqualTo(AiAssistError.Failed)
    assertThat(opened).isEqualTo(0)
    // La domanda vera passa: niente errore, una chat nuova.
    val accepted = host.ask(caller, json, null).response
    assertThat(AiAssistProtocol.errorOf(accepted)).isNull()
    assertThat(AiAssistProtocol.chatIdOf(accepted)).isNotNull()
    advanceUntilIdle()
    // L'ospite ha letto la foto dalla sorgente in memoria e ha fatto rispondere l'esecutore.
    assertThat(opened).isEqualTo(1)
    assertThat(delivered.size()).isGreaterThan(2)
    assertThat(delivered.toByteArray()[0]).isEqualTo(0xFF.toByte())
    assertThat(delivered.toByteArray()[1]).isEqualTo(0xD8.toByte())
    assertThat(executed).hasSize(1)
    aria.stop()
    advanceUntilIdle()
  }

  // --- Fallisce chiuso ------------------------------------------------------------------------------------------------------------------------

  @Test
  fun unNascostoNonAllegaNienteENonLeggeUnPixel() = runTest {
    val before = filesOnDisk()
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.HIDDEN)
    assertThat(pampai.started).isEmpty()
    assertThat(rig.frames.asked).doesNotContain(Ids.HIDDEN)
    // Wave B (B3): fallisce chiuso, nemmeno la via di prima parte (una domanda senza la foto su cui si chiedeva).
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(filesOnDisk()).isEqualTo(before)
  }

  @Test
  fun conLAppBloccataNessunByteENessunaDomanda() = runTest {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(pampai.asked).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
  }

  @Test
  fun conIlFiltroDeiNascostiRottoNessunByte() = runTest {
    rig.mask = BrokenMask
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
    // Wave B (B3): «tutti nascosti» vale anche per la via di prima: non parte niente.
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
  }

  @Test
  fun nascostaDuranteLaDecodificaPerdeLAllegato() = runTest {
    rig.frames.onFrame = { rig.mask = BrokenMask }
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(rig.frames.asked).contains(Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(pampai.read).isEmpty()
    // Wave B (B3): la via di prima rifa' la pagina dopo la decodifica e trova la foto nascosta: non parte niente.
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
  }

  @Test
  fun nascostaDavveroDuranteJpegNonParteNienteNemmenoConUnaPaginaVecchia() = runTest {
    // Wave B (B3): «Nascondi» come lo fa la galleria (confine, istantanea viva, catalogo, Libreria visibile) mentre si decodifica la foto.
    rig.frames.onFrame = { id -> if (id == Ids.PHOTO) rig.hide(Ids.PHOTO) }
    val before = filesOnDisk()
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(rig.frames.asked).contains(Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(pampai.asked).isEmpty()
    assertThat(pampai.read).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(aria.turn?.retryable).isFalse()
    assertThat(aria.attachmentInFlight).isFalse()
    assertThat(rig.signal.listenerCount).isEqualTo(0)
    assertThat(filesOnDisk()).isEqualTo(before)
  }

  // --- Wave B (B2): nascosta dopo la decodifica ---------------------------------------------------------------------------------------------

  @Test
  fun nascostaPrimaCheIlTuboLeggaNessunByteEDomandaFermata() = runTest {
    val pampai = FilesPampai().apply {
      onStart = { request ->
        // `start` ha la sorgente, PampAI non ha ancora aperto l'indirizzo: la foto si nasconde adesso.
        rig.hide(Ids.PHOTO)
        assertThat(request.file!!.source.sensitive).isTrue()
        assertThrows(IOException::class.java) { request.file!!.source.open() }
        AiAssistStart.Started(FilesPampai.TICKET)
      }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(pampai.read).isEmpty()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.attachmentInFlight).isFalse()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat((pampai.started.single().file!!.source as GatedPhotoSource).holdsBytes).isFalse()
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun nascostaMentreIlTuboLeggeIlFlussoSiFermaAllaLetturaDopo() = runTest {
    var partial = 0
    val pampai = FilesPampai().apply {
      onStart = { request ->
        val stream = request.file!!.source.open()
        val buffer = ByteArray(1_024)
        partial = stream.read(buffer)
        rig.hide(Ids.PHOTO)
        // Il flusso gia' aperto dal filo della consegna si ferma alla lettura dopo.
        assertThrows(IOException::class.java) { stream.read(buffer) }
        AiAssistStart.Started(FilesPampai.TICKET)
      }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(partial).isEqualTo(1_024)
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun nascostaDopoLAvvioPrimaDellaConsegnaFermaSubitoSorgenteEBiglietto() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(aria.attachmentInFlight).isTrue()
    assertThat(rig.signal.listenerCount).isEqualTo(1)
    val source = pampai.started.single().file!!.source as GatedPhotoSource
    // Il tubo dell'engine ha aperto l'indirizzo e sta copiando.
    val stream = source.open()
    assertThat(stream.read(ByteArray(512))).isEqualTo(512)
    rig.hide(Ids.PHOTO)
    // Subito, sul filo del «Nascondi», prima ancora che la domanda si fermi sul filo principale.
    assertThat(source.sensitive).isTrue()
    assertThat(source.holdsBytes).isFalse()
    assertThrows(IOException::class.java) { stream.read(ByteArray(512)) }
    advanceUntilIdle()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(aria.attachmentInFlight).isFalse()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
    assertThat(pampai.read).isEmpty()
  }

  @Test
  fun ancheSenzaAvvisoOgniLetturaRipeteIlControlloPerMedia() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val source = pampai.started.single().file!!.source
    val stream = source.open()
    assertThat(stream.read(ByteArray(256))).isEqualTo(256)
    // Solo il primo passo di «Nascondi» (l'istantanea viva perde la foto), nessun avviso: la lettura dopo non passa lo stesso.
    rig.forgetLive(Ids.PHOTO)
    assertThrows(IOException::class.java) { stream.read(ByteArray(256)) }
    assertThat(source.sensitive).isTrue()
    aria.stop()
    advanceUntilIdle()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
  }

  @Test
  fun bloccataDuranteLaDecodificaNonParteNiente() = runTest {
    rig.frames.onFrame = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.GALLERY_CLOSED)
  }

  @Test
  fun unVideoNonSiAllegaENonSiDecodifica() = runTest {
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.VIDEO)
    assertThat(pampai.started).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
    assertThat(pampai.asked.single().page?.address).isEqualTo(MediaLinkUri.of(Ids.VIDEO))
  }

  @Test
  fun dallaRicercaNessunAllegato() = runTest {
    val pampai = FilesPampai()
    val aria = aria(pampai)
    aria.offerSearch("duomo", listOf(Ids.PHOTO))
    aria.send(FluidAskAriaRequest("q1", "Riassumi"))
    advanceUntilIdle()
    assertThat(pampai.started).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
  }

  @Test
  fun senzaProviderSenzaSiOSenzaUnModelloCheVedeLaViaDiPrima() = runTest {
    val cases = listOf(
      FilesPampai(attach = false),
      FilesPampai(files = null),
      FilesPampai(files = AiAssistFileCapabilities(consent = AiAssistConsentState.NotAsked, original = AiAssistFileCapabilities.Original(types = listOf(AiAssistFileCapabilities.OriginalType("image/jpeg"))))),
      FilesPampai(files = AiAssistFileCapabilities.textOnly().copy(consent = AiAssistConsentState.Allowed)),
    )
    for (pampai in cases) {
      val aria = aria(pampai)
      askAbout(aria, Ids.PHOTO)
      assertThat(pampai.started).isEmpty()
      assertThat(pampai.asked).hasSize(1)
      assertThat(pampai.asked.single().file).isNull()
    }
    assertThat(rig.frames.asked).isEmpty()
  }

  @Test
  fun unRifiutoOUnProviderMancanteTornanoAllaViaDiPrima() = runTest {
    val refused = FilesPampai().apply { onStart = { AiAssistStart.Refused(AiAssistError(AiAssistError.NeedsUpdate, needs = setOf(AiAssistError.NeedsFile))) } }
    askAbout(aria(refused), Ids.PHOTO)
    assertThat(refused.started).hasSize(1)
    assertThat(refused.asked).hasSize(1)
    assertThat(refused.started.single().file!!.source.sensitive).isTrue()

    // `AiAssistAttachments.requireDeclared` senza il provider nel manifest: l'eccezione non rompe la domanda.
    val missing = FilesPampai().apply { onStart = { throw IllegalStateException("F9.13: manca il provider") } }
    val aria = aria(missing)
    askAbout(aria, Ids.PHOTO)
    assertThat(missing.asked).hasSize(1)
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Done)
  }

  // --- Revoca: blocco, viewer chiuso, Ferma, close ------------------------------------------------------------------------------------------

  @Test
  fun ilBloccoDopoLAvvioRendeMutaLaSorgenteEFermaIlBiglietto() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    // Aria installata nelle porte, come nell'app: il blocco la chiude.
    GalleryAiBridgePorts.install(context, rig.host, aria)
    askAbout(aria, Ids.PHOTO)
    val source = pampai.started.single().file!!.source
    assertThat(aria.attachmentInFlight).isTrue()
    assertThat(source.sensitive).isFalse()
    GalleryAiBridgePorts.onLocked()
    // Subito, prima ancora che Aria si chiuda sul thread principale: la sessione e' cambiata, nessun byte esce.
    assertThat(source.sensitive).isTrue()
    assertThrows(IOException::class.java) { source.open() }
    advanceUntilIdle()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(aria.attachmentInFlight).isFalse()
    assertThat(aria.turn).isNull()
    assertThat(pampai.read).isEmpty()
  }

  @Test
  fun chiudereIlViewerPrimaDellaConsegnaFermaLaDomanda() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val source = pampai.started.single().file!!.source as GatedPhotoSource
    val before = releases
    aria.onViewerClosed()
    advanceUntilIdle()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(source.holdsBytes).isFalse()
    assertThat(source.sensitive).isTrue()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_CLOSED)
    assertThat(releases).isEqualTo(before + 1)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun dopoLaConsegnaChiudereIlViewerNonFermaLaDomandaMaNonAllegaPiu() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      progress = { flow { emit(AiAssistProgress(fileReceivedBytes = 10L)); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val source = pampai.started.single().file!!.source as GatedPhotoSource
    // Ricevuta: i byte in memoria e l'ascolto della visibilita' non ci sono piu'.
    assertThat(source.holdsBytes).isFalse()
    assertThat(rig.signal.listenerCount).isEqualTo(0)
    val before = releases
    aria.onViewerClosed()
    advanceUntilIdle()
    assertThat(pampai.cancelled).isEmpty()
    assertThat(releases).isEqualTo(before + 1)
    // Una nuova domanda sullo stesso soggetto, a viewer chiuso: nessun allegato.
    aria.send(FluidAskAriaRequest("q2", "E il cielo?"))
    advanceUntilIdle()
    assertThat(pampai.started).hasSize(1)
    assertThat(pampai.asked).hasSize(1)
    aria.stop()
    advanceUntilIdle()
  }

  @Test
  fun chiudereIlViewerSenzaAriaNonTocca() = runTest {
    val aria = aria(FilesPampai())
    aria.onViewerClosed()
    advanceUntilIdle()
    assertThat(releases).isEqualTo(0)
  }

  @Test
  fun fermaFermaIlBigliettoEDimenticaIByte() = runTest {
    val never = CompletableDeferred<Unit>()
    val pampai = FilesPampai().apply {
      onStart = { AiAssistStart.Started(FilesPampai.TICKET) }
      progress = { flow { emit(AiAssistProgress()); never.await() } }
    }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    val source = pampai.started.single().file!!.source as GatedPhotoSource
    val before = releases
    aria.stop()
    advanceUntilIdle()
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(source.holdsBytes).isFalse()
    // Wave B (M2): anche «Ferma» rilascia (nell'app: solo le consegne scadute), e la X pure.
    assertThat(releases).isEqualTo(before + 1)
    aria.forget()
    assertThat(releases).isEqualTo(before + 2)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  // --- Wave B (M1): fermata o sostituita mentre `start` (non annullabile) era in corso ------------------------------------------------------

  @Test
  fun fermataMentrePartivaAnnullaIlBigliettoSenzaToccareLoStato() = runTest {
    lateinit var asker: GalleryAskAria
    val pampai = FilesPampai().apply {
      onStart = {
        asker.stop()
        AiAssistStart.Started(FilesPampai.TICKET)
      }
    }
    asker = aria(pampai)
    askAbout(asker, Ids.PHOTO)
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    // «Ferma» ha dimenticato la domanda: la domanda che tornava da `start` non la riscrive, non osserva e non ripiega sulla via di prima.
    assertThat(asker.turn).isNull()
    assertThat(asker.attachmentInFlight).isFalse()
    assertThat(pampai.asked).isEmpty()
    assertThat((pampai.started.single().file!!.source as GatedPhotoSource).holdsBytes).isFalse()
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun unNuovoInvioMentrePartivaNonSiFaRubareLaDomanda() = runTest {
    lateinit var asker: GalleryAskAria
    val second = AiAssistTicket(sendId = "s2", requestId = "r2", chatId = "c2")
    var starts = 0
    val pampai = FilesPampai()
    pampai.onStart = { request ->
      starts++
      if (starts == 1) {
        // Mentre la prima partiva, la persona ha mandato un'altra domanda.
        asker.send(FluidAskAriaRequest("q-2", "E il cielo?"))
        AiAssistStart.Started(FilesPampai.TICKET)
      } else {
        pampai.read += request.file!!.source.open().use { it.readBytes() }
        AiAssistStart.Started(second)
      }
    }
    asker = aria(pampai)
    askAbout(asker, Ids.PHOTO)
    assertThat(pampai.started).hasSize(2)
    // Il biglietto della prima e' annullato; lo stato e' della seconda, che ha avuto la sua risposta.
    assertThat(pampai.cancelled).containsExactly(FilesPampai.TICKET)
    assertThat(asker.turn?.question).isEqualTo("E il cielo?")
    assertThat(asker.turn?.state).isEqualTo(FluidAriaState.Done)
    assertThat(pampai.asked).isEmpty()
    assertThat(asker.attachmentInFlight).isFalse()
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun closeRilasciaIPermessiELeConsegneDiAiBridge() = runTest {
    // Il rilascio vero (`GalleryAiBridgePorts.sweepParts(0)`: revoca dei grant e cancellazione di `cacheDir/ai-bridge/`) e' provato in
    // `GalleryAiToolHostProviderTest`; qui si prova che `close()` lo chiama. Senza file veri: `FileProvider` tiene in una cache statica le radici
    // del primo `cacheDir` che vede, e una prova che la riempisse romperebbe le prove successive dello stesso processo.
    val aria = aria(FilesPampai())
    askAbout(aria, Ids.PHOTO)
    val before = releases
    aria.close()
    advanceUntilIdle()
    assertThat(releases).isEqualTo(before + 1)
    assertThat(File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR).listFiles().orEmpty()).isEmpty()
  }

  // --- La porta e la sorgente ----------------------------------------------------------------------------------------------------------------

  @Test
  fun laPortaVeraNonAllegaSenzaIlProviderDeiFileENonLanciaMai() {
    val client = AiAssistClient(context)
    assertThat(ClientAskAriaPampai(client).canAttach()).isFalse()
    assertThat(ClientAskAriaPampai(client, attachDeclared = { error("rotto") }).canAttach()).isFalse()
    assertThat(ClientAskAriaPampai(client, attachDeclared = { true }).canAttach()).isTrue()
    // Mai un'eccezione, qualunque cosa dica il manifest delle prove.
    ClientAskAriaPampai.attachDeclaredIn(context)
  }

  @Test
  fun laSorgenteDaIByteUnaVoltaSoloSeLaSessioneEAperta() {
    var open = true
    val source = GatedPhotoSource(byteArrayOf(1, 2, 3)) { open }
    assertThat(source.size).isEqualTo(3L)
    assertThat(source.sensitive).isFalse()
    assertThat(source.open().readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
    open = false
    assertThat(source.sensitive).isTrue()
    assertThrows(IOException::class.java) { source.open() }
    // Una sessione chiusa dimentica i byte: riaprirla non li riporta.
    open = true
    assertThat(source.holdsBytes).isFalse()
    assertThrows(IOException::class.java) { source.open() }
    val broken = GatedPhotoSource(byteArrayOf(9)) { error("rotto") }
    assertThat(broken.sensitive).isTrue()
  }

  @Test
  fun unFlussoGiaApertoSiFermaAllaLetturaDopoQuandoLaFotoNonPuoPiuUscire() {
    // Wave B (B2): il controllo si ripete a ogni lettura, a pezzi di al piu' 16 KiB.
    var allowed = true
    val bytes = ByteArray(40_000) { it.toByte() }
    val source = GatedPhotoSource(bytes) { allowed }
    val stream = source.open()
    val buffer = ByteArray(64 * 1024)
    assertThat(stream.read(buffer)).isEqualTo(GatedPhotoSource.CHUNK_BYTES)
    allowed = false
    assertThrows(IOException::class.java) { stream.read(buffer) }
    assertThrows(IOException::class.java) { stream.read() }
    // Un no chiude anche la sorgente: tornare permessa non riporta i byte.
    allowed = true
    assertThat(source.isRevoked).isTrue()
    assertThat(source.holdsBytes).isFalse()
    assertThrows(IOException::class.java) { stream.read(buffer) }
    assertThrows(IOException::class.java) { source.open() }

    // `close()` (anche da un altro filo) uccide il flusso aperto.
    val other = GatedPhotoSource(bytes) { true }
    val open = other.open()
    assertThat(open.read()).isEqualTo(0)
    other.close()
    assertThat(other.sensitive).isTrue()
    assertThrows(IOException::class.java) { open.read() }
    assertThrows(IOException::class.java) { open.read(buffer, 0, 10) }

    // Un controllo che si rompe vale no.
    var broken = false
    val fragile = GatedPhotoSource(bytes) { if (broken) error("rotto") else true }
    val fragileStream = fragile.open()
    assertThat(fragileStream.read(buffer, 0, 100)).isEqualTo(100)
    broken = true
    assertThrows(IOException::class.java) { fragileStream.read(buffer, 0, 100) }

    // Letto tutto, con il permesso sempre valido: i byte giusti, poi la fine.
    val whole = GatedPhotoSource(bytes) { true }.open().use { it.readBytes() }
    assertThat(whole).isEqualTo(bytes)
  }

  // --- Wave B (sign-off): B2 canResolve pre-register, B3 solo forgetLive durante onFrame, B5 bisogni consenso ----------------------

  @Test
  fun b2_seIlConfineNonSaRisponderePrimaDellaRegistrazione_nonEsceUnByte() = runTest {
    // Una transizione «Nascondi» ha gia' abbassato `canResolve()` prima che la foto sia ancora tolta dall'istantanea viva e prima di `watchPhoto`.
    rig.signal.resolvable = false
    assertThat(rig.host.isPhotoAllowedNow(Ids.PHOTO)).isFalse()
    var fired = 0
    val handle = rig.host.watchPhoto(Ids.PHOTO) { fired++ }
    assertThat(fired).isEqualTo(1)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
    handle.close()

    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(pampai.started).isEmpty()
    assertThat(pampai.asked).isEmpty()
    assertThat(pampai.read).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
  }

  @Test
  fun b3_seDuranteOnFrameAvvieneSoloForgetLive_nonPartonoNeAllegatoNePagina() = runTest {
    // Sequenza reale di `CatalogLocalMediaActions`: rimuove dall'istantanea viva prima di scrivere nel catalogo e prima che `timeline` segua.
    rig.frames.onFrame = { rig.forgetLive(Ids.PHOTO) }
    val pampai = FilesPampai()
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)

    assertThat(pampai.started).isEmpty()
    assertThat(pampai.asked).isEmpty()
    assertThat(pampai.read).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
  }

  @Test
  fun b5_alConsensoRichiestoDallaRicercaChiedeSoloLaPaginaMaiIlFileInsieme() = runTest {
    val pampai = FilesPampai().apply {
      askReplies = {
        flowOf(
          AiAssistProgress(
            error = AiAssistError(
              AiAssistError.ConsentRequired,
              needs = setOf(AiAssistError.NeedsApp, AiAssistError.NeedsPage),
            ),
          ),
        )
      }
    }
    val aria = aria(pampai)
    aria.offerSearch("firenze", listOf(Ids.PHOTO))
    aria.send(FluidAskAriaRequest("q-search", "Riassumi"))
    advanceUntilIdle()

    assertThat(pampai.asked).hasSize(1)
    assertThat(pampai.askedConsentNeeds).containsExactly(setOf(AiAssistError.NeedsApp, AiAssistError.NeedsPage))
    assertThat(pampai.askedConsentNeeds.single()).doesNotContain(AiAssistError.NeedsFile)
    assertThat(aria.consent).isNotNull()

    // Anche il cliente vero, senza bisogni espliciti, chiede la pagina e **mai** pagina + file insieme (`AiAssistConsent.begin` darebbe precedenza al file).
    val realIntent = ClientAskAriaPampai(AiAssistClient(context), attachDeclared = { true }).consentIntent()
    if (realIntent != null) {
      assertThat(AiAssistConsent.wantsPage(realIntent)).isTrue()
      assertThat(AiAssistConsent.wantsFile(realIntent)).isFalse()
    }
  }

  // --- Wave B (B3): la pagina della via di prima non esce dopo un «Nascondi» -------------------------------------------------------------------

  @Test
  fun b3_paginaDellaFoto_nascostaMentreLaTrasmissioneETrattenuta_nonSiTrasmetteEIlTurnoSiChiude() = runTest {
    val held = HeldTransmission()
    // Senza il provider dei file: la via di prima, con la pagina (id, data, luogo, persone, testo letto).
    val pampai = FilesPampai(attach = false).apply { askReplies = held::reply }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    // La pagina e' costruita e la domanda e' in partenza (il flusso freddo e' raccolto), ma non ancora trasmessa.
    assertThat(pampai.asked.single().page?.address).isEqualTo(MediaLinkUri.of(Ids.PHOTO))
    assertThat(held.sent).isEmpty()
    assertThat(rig.signal.listenerCount).isEqualTo(1)

    rig.hide(Ids.PHOTO)
    held.transmit.complete(Unit)
    advanceUntilIdle()

    assertThat(held.sent).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun ricercaSenzaRisultatiVisibili_ilBloccoDopoDescribeFermaAncheLeParole() = runTest {
    val pampai = FilesPampai()
    val aria = aria(pampai, afterDescribe = { GalleryAiBridgePorts.onLocked() })
    aria.offerSearch("firenze", listOf(Ids.HIDDEN))
    aria.send(FluidAskAriaRequest("q-vuota", "Riassumi"))
    advanceUntilIdle()
    assertThat(pampai.asked).isEmpty()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.GALLERY_CLOSED)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun b3_paginaDellaRicerca_unRisultatoNascostoMentreLaTrasmissioneETrattenuta_nonSiTrasmette() = runTest {
    val held = HeldTransmission()
    val pampai = FilesPampai().apply { askReplies = held::reply }
    val aria = aria(pampai)
    aria.offerSearch("firenze", listOf(Ids.PHOTO, Ids.VIDEO))
    aria.send(FluidAskAriaRequest("q-ricerca", "Riassumi"))
    advanceUntilIdle()
    // Il video (un risultato di qualunque tipo) e' nella pagina costruita.
    assertThat(pampai.asked.single().page?.lines.orEmpty().joinToString("\n")).contains(Ids.VIDEO.value)
    assertThat(held.sent).isEmpty()

    rig.hide(Ids.VIDEO)
    held.transmit.complete(Unit)
    advanceUntilIdle()

    assertThat(held.sent).isEmpty()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.RESULTS_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun b3_ilControlloSincronoPrimaDiAsk_unaPaginaGiaCostruitaNonParteSeIlMediaNonCePiu() = runTest {
    // Il primo passo di «Nascondi» (l'istantanea viva perde il media, senza avvisi) subito dopo la costruzione della pagina, prima di `ask`.
    val photo = FilesPampai(attach = false)
    askAbout(aria(photo, afterDescribe = { rig.forgetLive(Ids.PHOTO) }), Ids.PHOTO)
    assertThat(photo.asked).isEmpty()

    rig.live.value = rig.snapshot
    val search = FilesPampai()
    val aria = aria(search, afterDescribe = { rig.forgetLive(Ids.VIDEO) })
    aria.offerSearch("firenze", listOf(Ids.PHOTO, Ids.VIDEO))
    aria.send(FluidAskAriaRequest("q-ricerca", "Riassumi"))
    advanceUntilIdle()
    assertThat(search.asked).isEmpty()
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.RESULTS_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  @Test
  fun b3_nascostaDopoLaTrasmissione_laRaccoltaSiFermaELaDomandaSiAnnullaInPampai() = runTest {
    val held = HeldTransmission(finishAfterSend = false).apply { transmit.complete(Unit) }
    val pampai = FilesPampai(attach = false).apply { askReplies = held::reply }
    val aria = aria(pampai)
    askAbout(aria, Ids.PHOTO)
    assertThat(held.sent).hasSize(1)
    assertThat(aria.turn?.state).isNotEqualTo(FluidAriaState.Error)

    rig.hide(Ids.PHOTO)
    advanceUntilIdle()

    // Smettere di raccogliere chiude il `channelFlow` dell'engine, che annulla la domanda in PampAI.
    assertThat(held.cancelledAfterSend).isTrue()
    assertThat(aria.turn?.state).isEqualTo(FluidAriaState.Error)
    assertThat(aria.turn?.error).isEqualTo(GalleryAskAria.PHOTO_UNAVAILABLE)
    assertThat(rig.signal.listenerCount).isEqualTo(0)
  }

  /** Wave B (B1): l'ospite R38 vero di PampAI per un solo chiamante (la galleria), che legge le foto JPEG e applica il contratto non fidato. */
  private fun TestScope.r38Host(reader: AiAssistFileReader, executed: MutableList<AiAssistCall>): AiAssistHost {
    val consents = InMemoryAiAssistConsentStore().apply {
      setAppConsent(GalleryPkg, AiAssistConsentState.Allowed)
      setFileConsent(GalleryPkg, AiAssistConsentState.Allowed)
    }
    val policy = AiAssistPolicy(mapOf(GalleryPkg to AiAssistPolicy.Entry(GalleryPkg, "MyCloud Gallery", setOf(AiAssistPolicy.ScopeAnswer, AiAssistPolicy.ScopeFile))))
    val noPdf = object : AiAssistPdfPages {
      override fun count(file: File): Int = error("niente PDF")

      override fun keep(file: File, from: Int, to: Int, out: File): Unit = error("niente PDF")
    }
    val photos = AiAssistFileCapabilities(original = AiAssistFileCapabilities.Original(types = listOf(AiAssistFileCapabilities.OriginalType("image/jpeg"))))
    val files = AiAssistFileHost(
      InMemoryAiAssistChatStore(),
      DirectoryAiAssistFileStorage(Files.createTempDirectory("pampai-r38").toFile()),
      noPdf,
      reader,
      AiAssistFileModels { _, _ -> photos },
    )
    val executor = object : AiAssistExecutor {
      override suspend fun execute(call: AiAssistCall, sink: AiAssistSink) {
        executed += call
        sink.text("Una foto del Duomo.")
      }

      override val untrustedContract: Int get() = AiAssistExecutor.UNTRUSTED_CONTRACT
    }
    val dispatcher = StandardTestDispatcher(testScheduler)
    return AiAssistHost(executor, consents, policy, scope = TestScope(dispatcher), clock = { testScheduler.currentTime }, files = files, io = dispatcher)
  }

  private companion object {
    /** Il pacchetto della galleria come lo vede PampAI nella prova dell'ospite. */
    const val GalleryPkg = "dev.pampa.mycloudgallery"
  }
}
