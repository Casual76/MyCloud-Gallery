package dev.pampa.mycloudgallery.editor

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistClient
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistEntry
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditInput
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistImageEditStart
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistOrigin
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistResultReader
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistResultRef
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.ai.bridge.assist.cancelImageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.editImage
import dev.antigravity.fluidengine.ai.bridge.assist.forImageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.imageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.observeImageEdit
import dev.antigravity.fluidengine.ai.bridge.assist.releaseImageEdit
import dev.pampa.mycloudgallery.ai.bridge.ClientAskAriaPampai
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.ai.bridge.GatedPhotoSource
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditPhase
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditPort
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditProgress
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditRequest
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// «MODIFICA CON ARIA» (R38 · P-32 `assist_image_edit`), il lato dell'app. L'editor del viewer manda la foto come la vede (JPEG senza EXIF) e la
// maschera; qui si decide se si puo' e si parla con PampAI (`AiAssistClient.editImage`, `observeImageEdit`, `cancelImageEdit`, `releaseImageEdit`,
// il risultato letto con `AiAssistResultReader`, che ricalcola lo SHA-256).
//
// **Fallisce chiuso**, a ogni passo:
// - il tasto c'e' solo se il provider degli allegati `.ai.attach` e' dichiarato, il ponte e' aperto (app sbloccata, galleria pronta), il media e' una
//   foto **visibile e non nascosta** (`AppGalleryAiHost.photoEditableByAria`, che legge la maschera dei nascosti e fallisce chiuso), l'editor la puo'
//   modificare (`AppViewerEditor.canEdit`, che esclude i nascosti di suo) e PampAI e' pronta (`AiAssistEntry.forImageEdit`);
// - prima dell'invio si ricontrolla tutto: no → **zero richieste** al ponte;
// - i byte escono da [GatedPhotoSource] legata alla sessione del ponte **e** alla visibilita' della foto, ripetute a **ogni lettura** (Wave B · B2:
//   `AppGalleryAiHost.isPhotoAllowedNow`): al blocco dell'app o a un «Nascondi» la sorgente diventa «sensibile» (l'engine rifiuta prima di creare
//   l'indirizzo) e un flusso gia' aperto si ferma alla lettura dopo;
// - un ascolto della visibilita' (Wave B · B2: `AppGalleryAiHost.watchPhoto`, avvisato in modo sincrono da ogni «Nascondi») rende muta la sorgente
//   dal filo del «Nascondi» e ferma la modifica **subito** (`cancelImageEdit`), senza aspettare il guardiano; il guardiano segue la sessione (il
//   blocco, `GalleryAiBridgePorts.onLocked`, la generazione che cambia) e il cancello; lo stesso se l'editor smette di raccogliere (chiusura,
//   secondo piano, «Ferma»); con l'app davanti la stessa revoca arriva all'editor anche a modifica finita ([AppViewerAiEdit.revocations], Wave B · B6),
//   che cancella la bozza di Aria da guardare o gia' applicata;
// - il primo sì (Wave B · B5): se PampAI risponde `consent_required`, l'editor riceve il foglio del sì di PampAI ([ViewerAiEditProgress.NeedsConsent],
//   `AiAssistClient.consentIntent(needs)`) e, dopo il sì, riprova **una volta sola** da capo (tutti i controlli si ripetono);
// - il risultato si copia solo se la foto e' ancora visibile e l'app aperta, e si ricontrolla dopo la copia; poi `releaseImageEdit` (PampAI cancella il
//   suo file). L'originale non si tocca: il risultato e' una bozza nell'editor. Wave B (B2): la bozza accodata si ricontrolla in modo sincrono anche
//   quando l'editor la riceve ([AppViewerAiEdit.draftAllowedNow]): una revoca fra l'accodamento e la ricezione la scarta.

/**
 * R38 · P-32 · Cosa sa fare la modifica **adesso** per quest'app, letto da `assist_scope` ([ClientAriaImageEditPampai.readinessOf]): [ready] solo con
 * PampAI pronta (`AiAssistEntry.forImageEdit`), il blocco `imageEdit` pronto, il sì non negato e il JPEG tra i tipi accettati; [maskAccepted] se il
 * modello accetta una zona.
 */
data class AriaEditReadiness(val ready: Boolean, val maskAccepted: Boolean) {
  companion object {
    val NotReady: AriaEditReadiness = AriaEditReadiness(ready = false, maskAccepted = false)
  }
}

/** R38 · P-32 · Le operazioni di PampAI che servono alla modifica (sopra [AiAssistClient]; sostituibili nelle prove). Mai un'eccezione attesa. */
interface AriaImageEditPampai {
  /** Vero se l'app puo' mandare file a PampAI (il provider `.ai.attach` dell'engine e' dichiarato). */
  fun canAttach(): Boolean

  suspend fun readiness(): AriaEditReadiness

  suspend fun editImage(request: AiAssistImageEditRequest): AiAssistImageEditStart

  fun observeImageEdit(opId: String): Flow<AiAssistImageEditProgress>

  suspend fun cancelImageEdit(opId: String)

  suspend fun releaseImageEdit(opId: String)

  /** Copia il risultato [ref] in [target]; null se e' andata bene, altrimenti l'errore. */
  suspend fun copyResult(ref: AiAssistResultRef, target: File, allowed: () -> Boolean): AiAssistError?

  /**
   * Wave B (B5) · Il foglio del sì di PampAI per [needs] (`AiAssistClient.consentIntent(needs)`, da aprire con `StartActivityForResult`), o null se
   * PampAI non c'e'. Mai un'eccezione.
   */
  fun consentIntent(needs: Set<String>): Intent?

  /**
   * Wave B (B5) · Interpreta l'esito del foglio del sì di PampAI con `AiAssistConsent.resultOf`: R38 torna `RESULT_OK` anche per un «no».
   * Vero solo se sono concessi sia l'app sia `image_edit`.
   */
  fun consentGranted(resultCode: Int, data: Intent?): Boolean {
    val answer = runCatching { AiAssistConsent.resultOf(resultCode, data) }.getOrNull() ?: return false
    return answer.app == AiAssistConsentState.Allowed &&
      answer.needs[AiAssistError.NeedsImageEdit] == AiAssistConsentState.Allowed
  }
}

/** R38 · P-32 · La porta vera, sopra [AiAssistClient]. [attachDeclared] come in [ClientAskAriaPampai]: di serie falso (niente modifica). */
class ClientAriaImageEditPampai(
  context: Context,
  private val client: AiAssistClient,
  private val attachDeclared: () -> Boolean = { false },
) : AriaImageEditPampai {
  private val app: Context = context.applicationContext ?: context

  override fun canAttach(): Boolean = runCatching(attachDeclared).getOrDefault(false)

  override suspend fun readiness(): AriaEditReadiness = readinessOf(client.check())

  override suspend fun editImage(request: AiAssistImageEditRequest): AiAssistImageEditStart = client.editImage(request)

  override fun observeImageEdit(opId: String): Flow<AiAssistImageEditProgress> = client.observeImageEdit(opId)

  override suspend fun cancelImageEdit(opId: String) {
    client.cancelImageEdit(opId)
  }

  override suspend fun releaseImageEdit(opId: String) {
    client.releaseImageEdit(opId)
  }

  override suspend fun copyResult(ref: AiAssistResultRef, target: File, allowed: () -> Boolean): AiAssistError? {
    val host = client.host()?.packageName ?: return AiAssistError(AiAssistError.NotInstalled)
    return copyAriaResult(app, host, ref, target, allowed)
  }

  override fun consentIntent(needs: Set<String>): Intent? = runCatching { client.consentIntent(needs) }.getOrNull()

  companion object {
    /** La lettura di `assist_scope` per la modifica: nel dubbio non pronta. */
    fun readinessOf(status: AiAssistStatus): AriaEditReadiness {
      val scope = status.imageEdit ?: return AriaEditReadiness.NotReady
      val ready = AiAssistEntry.forImageEdit(status).enabled && scope.ready && scope.consent != AiAssistConsentState.Denied &&
        (scope.inputTypes.isEmpty() || ViewerAiEditRequest.JPEG_MIME in scope.inputTypes)
      return AriaEditReadiness(ready = ready, maskAccepted = ready && scope.maskAccepted)
    }
  }
}

/**
 * R38 ottiene il resolver su IO, dopo la verifica di URI e proprietario, nell'espressione
 * che apre il flusso. Il contesto vive per una sola copia e avvolge solo l'applicazione.
 * Il lettore conserva tutti i suoi controlli (dimensione, SHA-256 e temporaneo atomico).
 */
internal suspend fun copyAriaResult(
  context: Context, host: String, ref: AiAssistResultRef, target: File, allowed: () -> Boolean,
): AiAssistError? {
  val guarded = object : ContextWrapper(context.applicationContext ?: context) {
    override fun getApplicationContext(): Context = this

    override fun getContentResolver(): ContentResolver {
      val resolver = super.getContentResolver()
      if (!runCatching(allowed).getOrDefault(false)) throw SecurityException("Modifica revocata")
      return resolver
    }
  }
  return AiAssistResultReader(guarded, host).copyTo(ref, target)
}

/** R38 · P-32 · Il cancello della modifica: la sessione del ponte e la visibilita' del media. Sostituibile nelle prove. */
interface AriaEditGate {
  /** La sessione di adesso (la generazione del ponte). */
  fun session(): Long

  /** Vero se [session] e' ancora quella corrente e il cancello lascia passare (app sbloccata, galleria pronta). Non aspetta. */
  fun isOpen(session: Long): Boolean

  /** Vero se [id] e' una foto visibile e non nascosta, col cancello aperto. Nel dubbio falso. */
  suspend fun photoVisible(id: MediaId): Boolean

  /** Aspetta al piu' [timeoutMs] che la sessione cambi (blocco, revoca); vero se e' cambiata. */
  suspend fun awaitChange(session: Long, timeoutMs: Long): Boolean

  /**
   * Wave B (B2) · Il controllo **sincrono e per media** di adesso, che la sorgente ripete a ogni lettura: [isOpen] **e** [id] ancora una foto della
   * Libreria visibile e dell'istantanea viva. Solo letture di variabili, da qualunque filo; nel dubbio falso.
   */
  fun photoAllowedNow(session: Long, id: MediaId): Boolean

  /** Si prepara sul produttore. Il thread principale fara' solo controlli puntuali. */
  suspend fun draftCheck(session: Long, id: MediaId): () -> Boolean? = { photoAllowedNow(session, id) }

  /**
   * Wave B (B2) · Ascolta la visibilita' di [id]: [onRevoked] arriva **subito** (dal filo del «Nascondi»), una volta sola, quando la foto non si puo'
   * piu' mostrare o il confine non sa rispondere. Il [AutoCloseable] smette di ascoltare.
   */
  fun watch(id: MediaId, onRevoked: () -> Unit): AutoCloseable
}

/** R38 · P-32 · Il cancello vero: [GalleryAiBridgePorts] e `AppGalleryAiHost.photoEditableByAria`. */
object BridgeAriaEditGate : AriaEditGate {
  override fun session(): Long = GalleryAiBridgePorts.currentGeneration()

  override fun isOpen(session: Long): Boolean =
    GalleryAiBridgePorts.isCurrent(session) && GalleryAiBridgePorts.current()?.isOpenNow() == true

  override suspend fun photoVisible(id: MediaId): Boolean = GalleryAiBridgePorts.current()?.photoEditableByAria(id) == true

  override suspend fun awaitChange(session: Long, timeoutMs: Long): Boolean =
    withTimeoutOrNull(timeoutMs) { GalleryAiBridgePorts.generations.first { it != session } } != null

  override fun photoAllowedNow(session: Long, id: MediaId): Boolean {
    val host = GalleryAiBridgePorts.current() ?: return false
    return isOpen(session) && host.isPhotoAllowedNow(id) && GalleryAiBridgePorts.isCurrent(session)
  }

  override suspend fun draftCheck(session: Long, id: MediaId): () -> Boolean? = withContext(Dispatchers.Default) {
    val host = GalleryAiBridgePorts.current() ?: return@withContext { false }
    val check = host.mediaCheck(id, photoOnly = true)
    return@withContext { if (isOpen(session) && GalleryAiBridgePorts.current() === host) check() else false }
  }

  override fun watch(id: MediaId, onRevoked: () -> Unit): AutoCloseable {
    val host = GalleryAiBridgePorts.current()
    if (host == null) {
      onRevoked()
      return AutoCloseable { }
    }
    return host.watchPhoto(id, onRevoked)
  }
}

/**
 * R38 · P-32 · [ViewerAiEditPort] vero: «Modifica con Aria» nell'editor del viewer.
 *
 * @param canEdit la stessa domanda dell'editor ([AppViewerEditor.canEdit]: niente nascosti, niente video, niente PSD, niente media altrui).
 */
class AppViewerAiEdit internal constructor(
  private val pampai: AriaImageEditPampai,
  private val gate: AriaEditGate,
  private val canEdit: suspend (MediaId) -> Boolean,
) : ViewerAiEditPort {

  // L'identita' e' la singola Ready, anche se qualcuno riusa un percorso.
  private val deliveries = ConcurrentHashMap<ViewerAiEditProgress.Ready, Delivery>()

  private class Delivery(
    val id: MediaId,
    val session: Long,
    var allowed: () -> Boolean?,
    val revoked: CompletableDeferred<Unit>,
    val watch: AutoCloseable,
  )

  private suspend fun Delivery.confirm(): Boolean {
    repeat(3) {
      if (revoked.isCompleted) return false
      allowed()?.let { return it }
      allowed = gate.draftCheck(session, id)
    }
    return allowed() == true
  }

  override fun releaseDraft(draft: ViewerAiEditProgress.Ready) {
    val delivery = deliveries.remove(draft) ?: return
    runCatching { delivery.watch.close() }
  }

  override suspend fun available(id: MediaId): Boolean = try {
    allowedNow(id, gate.session()) && pampai.readiness().ready
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    false
  }

  override fun consentGranted(resultCode: Int, data: Intent?): Boolean =
    runCatching { pampai.consentGranted(resultCode, data) }.getOrDefault(false)

  /** Il controllo finale resta sincrono. Solo uno spostamento richiede di risolvere
   * di nuovo le posizioni su Default, senza interrompere l'ascolto della consegna. */
  override suspend fun draftAllowedNow(id: MediaId, draft: ViewerAiEditProgress.Ready): Boolean {
    val allowed = try {
      val delivery = deliveries[draft] ?: return false
      if (delivery.id != id || delivery.revoked.isCompleted) false else {
        delivery.confirm() && deliveries[draft] === delivery && !delivery.revoked.isCompleted
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      false
    }
    if (!allowed) releaseDraft(draft)
    return allowed
  }

  override fun edit(request: ViewerAiEditRequest): Flow<ViewerAiEditProgress> = flow {
    // Il produttore puo' aver finito prima che il consumatore si chiuda con Ready ancora nel buffer.
    // Solo dopo il ritorno di emit la responsabilita' passa all'editor. Se il ricevente
    // e' annullato durante la consegna, il finally possiede ancora sia l'ascolto sia il file.
    val queued = AtomicReference<ViewerAiEditProgress.Ready?>()
    try {
      produceEdit(request, queued::set).collect { progress ->
        emit(progress)
        if (progress is ViewerAiEditProgress.Ready) queued.compareAndSet(progress, null)
      }
    } finally {
      queued.getAndSet(null)?.let {
        releaseDraft(it)
        it.file.delete()
      }
    }
  }

  private fun produceEdit(
    request: ViewerAiEditRequest,
    onQueued: (ViewerAiEditProgress.Ready) -> Unit,
  ): Flow<ViewerAiEditProgress> = channelFlow {
    val session = gate.session()
    val id = request.mediaId
    var opId: String? = null
    var finished = false
    var delivered = false
    var image: GatedPhotoSource? = null
    var mask: GatedPhotoSource? = null
    var watch: AutoCloseable? = null
    try {
      // Il ricontrollo prima di qualunque richiesta: un media nascosto, l'app bloccata o PampAI non pronta → zero byte, zero richieste.
      val readiness = if (allowedNow(id, session)) pampai.readiness() else AriaEditReadiness.NotReady
      if (!readiness.ready || !allowedNow(id, session)) {
        send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
        return@channelFlow
      }
      if (request.mask != null && !readiness.maskAccepted) {
        send(ViewerAiEditProgress.Failed(MESSAGE_NO_MASK))
        return@channelFlow
      }
      send(ViewerAiEditProgress.Working(ViewerAiEditPhase.Sending))
      // Wave B (B2): la sessione **e** la visibilita' della foto, adesso, a ogni lettura dei byte.
      val allowed = { gate.photoAllowedNow(session, id) }
      val maskBytes = request.mask
      val photo = GatedPhotoSource(request.image, allowed).also { image = it }
      val zone = maskBytes?.let { bytes -> GatedPhotoSource(bytes, allowed).also { mask = it } }
      // Wave B (B2): un «Nascondi» rende muti i byte dal suo filo, in quell'istante, e ferma la modifica senza aspettare il guardiano.
      val revoked = CompletableDeferred<Unit>()
      val onRevoked = {
        photo.close()
        zone?.close()
        revoked.complete(Unit)
        Unit
      }
      watch = try {
        gate.watch(id, onRevoked)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        onRevoked()
        null
      }
      if (revoked.isCompleted || !allowed()) {
        send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
        return@channelFlow
      }
      val edit = AiAssistImageEditRequest(
        instruction = request.instruction,
        image = AiAssistImageEditInput(photo, ViewerAiEditRequest.JPEG_MIME, request.image.size.toLong(), request.width, request.height),
        mask = if (zone != null && maskBytes != null) {
          AiAssistImageEditInput(zone, ViewerAiEditRequest.PNG_MIME, maskBytes.size.toLong(), request.width, request.height)
        } else {
          null
        },
        maskOrigin = request.maskOrigin?.takeIf { it in MASK_ORIGINS } ?: AiAssistImageEdit.OriginBrush,
        output = AiAssistImageEdit.OutputSame,
        untrusted = false,
        origin = AiAssistOrigin.Foreground,
      )
      // L'opId si sa prima dell'invio: anche un'interruzione a meta' dell'invio si annulla nel `finally`.
      opId = edit.opId
      when (val start = pampai.editImage(edit)) {
        is AiAssistImageEditStart.Refused -> {
          // Rifiutata subito (l'engine ha gia' chiuso gli indirizzi): niente da annullare ne' da rilasciare.
          opId = null
          send(if (revoked.isCompleted || !allowed()) ViewerAiEditProgress.Failed(MESSAGE_CLOSED) else refusalOf(start.error))
          return@channelFlow
        }
        is AiAssistImageEditStart.Started -> Unit
      }
      // Nascosta o bloccata mentre partiva: si ferma qui (il `finally` annulla e rilascia).
      if (revoked.isCompleted || !allowed()) {
        send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
        return@channelFlow
      }
      val outcome = coroutineScope {
        val following = async {
          pampai.observeImageEdit(edit.opId)
            .onEach { p ->
              // La foto ricevuta e controllata da PampAI: i byte non servono piu'.
              if (p.receivedBytes != null) {
                photo.close()
                zone?.close()
              }
              if (!p.finished) send(ViewerAiEditProgress.Working(phaseOf(p), p.position))
            }
            .firstOrNull { it.finished }
            ?.let { Outcome.Finished(it) }
            ?: Outcome.Failed(AiAssistError(AiAssistError.Failed).message())
        }
        val guard = async { awaitClosed(id, session); Outcome.Closed }
        select<Outcome> {
          following.onAwait { it }
          guard.onAwait { it }
          revoked.onAwait { Outcome.Closed }
        }.also {
          following.cancel()
          guard.cancel()
        }
      }
      when (outcome) {
        Outcome.Closed -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
        is Outcome.Failed -> {
          finished = true
          send(ViewerAiEditProgress.Failed(outcome.message))
        }
        is Outcome.Finished -> {
          finished = true
          val result = outcome.progress.result
          val error = outcome.progress.error
          when {
            result == null -> send(ViewerAiEditProgress.Failed((error ?: AiAssistError(AiAssistError.Failed)).message()))
            result.ref.mime !in RESULT_MIMES -> send(ViewerAiEditProgress.Failed(AiAssistError(AiAssistError.Failed).message()))
            revoked.isCompleted || !allowed() || !allowedNow(id, session) -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
            // Wave B (B2) · `allowedNow` puo' sospendersi (in `canEdit`): una revoca arrivata li' dentro si rilegge qui, senza sospensioni fino
            // all'avvio della copia.
            revoked.isCompleted || !allowed() -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
            else -> {
              val copyError = pampai.copyResult(result.ref, request.output) { allowed() && !revoked.isCompleted }
              when {
                revoked.isCompleted || !allowed() -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
                copyError != null -> send(ViewerAiEditProgress.Failed(copyError.message()))
                // Il blocco o il nascondere durante la copia (o una revoca gia' scattata prima): la bozza non arriva all'editor.
                !allowedNow(id, session) -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
                // Wave B (B2) · `allowedNow` puo' sospendersi (in `canEdit`): una revoca arrivata li' dentro si rilegge qui, senza piu' sospensioni
                // fra questo controllo e la consegna.
                revoked.isCompleted || !allowed() -> send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
                else -> {
                  val ready = ViewerAiEditProgress.Ready(request.output, result.ref.mime, result.width, result.height, result.text)
                  // Trasferiamo lo stesso ascolto, senza staccarlo fra invio, ricezione e «Applica».
                  val delivery = Delivery(id, session, gate.draftCheck(session, id), revoked, checkNotNull(watch))
                  if (!delivery.confirm() || revoked.isCompleted) {
                    send(ViewerAiEditProgress.Failed(MESSAGE_CLOSED))
                    return@channelFlow
                  }
                  deliveries[ready] = delivery
                  watch = null
                  onQueued(ready)
                  send(ready)
                  delivered = true
                }
              }
            }
          }
        }
      }
    } finally {
      watch?.let { runCatching { it.close() } }
      image?.close()
      mask?.close()
      val op = opId
      if (op != null) {
        withContext(NonCancellable) {
          if (!finished) safely { pampai.cancelImageEdit(op) }
          safely { pampai.releaseImageEdit(op) }
        }
      }
      if (!delivered) request.output.delete()
    }
  }

  /**
   * Wave B (B6) · Emette una volta quando [id] non si puo' piu' mandare ad Aria, anche con l'app davanti: un «Nascondi» (l'ascolto della visibilita',
   * subito, dal suo filo), il blocco o la revoca del ponte (la sessione che cambia), il cancello chiuso, la foto non piu' visibile. Se gia' adesso
   * non si puo', emette subito. L'editor allora cancella la bozza di Aria, da guardare o gia' applicata.
   */
  override fun revocations(id: MediaId): Flow<Unit> = channelFlow {
    val session = gate.session()
    val revoked = CompletableDeferred<Unit>()
    val watch = try {
      gate.watch(id) { revoked.complete(Unit) }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      revoked.complete(Unit)
      null
    }
    try {
      if (revoked.isCompleted || !gate.photoAllowedNow(session, id)) {
        send(Unit)
        return@channelFlow
      }
      coroutineScope {
        val guard = async { awaitClosed(id, session) }
        select<Unit> {
          revoked.onAwait { }
          guard.onAwait { }
        }
        guard.cancel()
      }
      send(Unit)
    } finally {
      watch?.let { runCatching { it.close() } }
    }
  }

  /** Una base gia' applicata vive nell'editor locale. Le notifiche di MediaStore della
   * copia in attesa non sono revoche. La sessione, la selezione e la foto viva restano vincolanti. */
  override fun appliedRevocations(id: MediaId): Flow<Unit> = flow {
    val session = gate.session()
    val host = GalleryAiBridgePorts.current()
    val attempt = host?.publication(id, session, photoOnly = true, draftOnly = true)
    if (host != null && attempt != null) {
      attempt.use {
        coroutineScope {
          val guard = async {
            while (attempt.refresh() && host.notHiddenForPublication(id)) {
              if (gate.awaitChange(session, GUARD_TICK_MS)) break
            }
          }
          select<Unit> {
            attempt.withdrawn.onAwait { }
            guard.onAwait { }
          }
          guard.cancel()
        }
      }
    }
    emit(Unit)
  }.flowOn(Dispatchers.Default)

  /** Il ponte aperto, la foto visibile e non nascosta, l'editor che la puo' modificare, il provider degli allegati: tutto adesso. */
  private suspend fun allowedNow(id: MediaId, session: Long): Boolean =
    gate.isOpen(session) && pampai.canAttach() && gate.photoVisible(id) && guarded { canEdit(id) } && gate.isOpen(session)

  /**
   * Wave B (B5) · Un rifiuto di PampAI come lo vede l'editor: per `consent_required` il foglio del sì (coi bisogni detti da PampAI, o quello della
   * modifica se non ne dice), che l'editor apre e dopo il quale riprova una volta; senza PampAI un errore chiaro. Gli altri rifiuti, il loro messaggio.
   */
  private fun refusalOf(error: AiAssistError): ViewerAiEditProgress {
    if (error.code != AiAssistError.ConsentRequired) return ViewerAiEditProgress.Failed(error.message())
    val needs = error.needs.ifEmpty { setOf(AiAssistError.NeedsImageEdit) }
    val intent = try {
      pampai.consentIntent(needs)
    } catch (_: Exception) {
      null
    }
    return if (intent == null) ViewerAiEditProgress.Failed(MESSAGE_CONSENT_UNAVAILABLE) else ViewerAiEditProgress.NeedsConsent(intent)
  }

  /**
   * Torna quando la sessione cambia (blocco, revoca), il cancello si chiude o la foto non e' piu' visibile. Wave B (B2): il controllo sincrono per media
   * a ogni giro; l'avviso di un «Nascondi» arriva prima, dall'ascolto.
   */
  private suspend fun awaitClosed(id: MediaId, session: Long) {
    var ticks = 0
    while (true) {
      if (!gate.isOpen(session) || !gate.photoAllowedNow(session, id)) return
      if (gate.awaitChange(session, GUARD_TICK_MS)) return
      ticks++
      if (ticks % VISIBILITY_EVERY_TICKS == 0 && !guarded { gate.photoVisible(id) }) return
    }
  }

  private sealed interface Outcome {
    data object Closed : Outcome
    data class Failed(val message: String) : Outcome
    data class Finished(val progress: AiAssistImageEditProgress) : Outcome
  }

  companion object {
    /** Il messaggio quando la foto non si puo' piu' mandare (nascosta, app bloccata, galleria ferma, PampAI non pronta). */
    const val MESSAGE_CLOSED: String = "La foto non si può più modificare con Aria: la modifica si è fermata"

    /** Wave B (B5): PampAI chiede il sì ma il suo foglio non si puo' aprire (PampAI non c'e' piu'). */
    const val MESSAGE_CONSENT_UNAVAILABLE: String = "Per modificare le foto con Aria serve il tuo sì in PampAI: apri PampAI e riprova"

    /** Il messaggio quando il modello di PampAI non accetta una zona. */
    const val MESSAGE_NO_MASK: String = "Il modello scelto in PampAI non sa modificare solo una zona: togli la selezione per modificare tutta la foto"

    internal const val GUARD_TICK_MS: Long = 1_000L
    internal const val VISIBILITY_EVERY_TICKS: Int = 2

    private val MASK_ORIGINS = setOf(AiAssistImageEdit.OriginBrush, AiAssistImageEdit.OriginAuto, AiAssistImageEdit.OriginMixed)
    private val RESULT_MIMES = setOf(ViewerAiEditRequest.JPEG_MIME, ViewerAiEditRequest.PNG_MIME)

    /** La porta vera per [AppViewerEditor]: PampAI col suo cliente, il cancello del ponte. */
    fun create(context: Context, canEdit: suspend (MediaId) -> Boolean): AppViewerAiEdit {
      val app = context.applicationContext ?: context
      val declared by lazy { ClientAskAriaPampai.attachDeclaredIn(app) }
      return AppViewerAiEdit(ClientAriaImageEditPampai(app, AiAssistClient(app)) { declared }, BridgeAriaEditGate, canEdit)
    }

    internal fun phaseOf(p: AiAssistImageEditProgress): ViewerAiEditPhase = when {
      p.awaitingConfirmation || p.phase == AiAssistImageEdit.PhaseConfirming -> ViewerAiEditPhase.AwaitingConfirmation
      p.phase == AiAssistImageEdit.PhaseQueued -> ViewerAiEditPhase.Queued
      p.phase == AiAssistImageEdit.PhaseEditing -> ViewerAiEditPhase.Editing
      p.phase == AiAssistImageEdit.PhaseDelivering -> ViewerAiEditPhase.Delivering
      else -> ViewerAiEditPhase.Sending
    }

    private suspend fun safely(block: suspend () -> Unit) {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Annullare e rilasciare sono cortesie verso PampAI: un errore qui non cambia cio' che l'editor vede.
      }
    }

    private suspend fun guarded(block: suspend () -> Boolean): Boolean = try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      false
    }
  }
}
