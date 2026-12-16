package dev.pampa.mycloudgallery.feature.viewer.editor

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import dev.antigravity.fluidengine.editor.FluidImageEditorState
import dev.pampa.mycloudgallery.core.model.MediaId
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

// «MODIFICA CON ARIA» NELL'EDITOR (R38 · P-32 `assist_image_edit` + P-34 `FluidEditorMode.Select`). Nella scheda «Seleziona» dell'editor completo
// (mai `cropOnly`, mai le annotazioni, mai un media dei Nascosti: l'editor li' non c'e' e `:app` risponde comunque «non disponibile»), un tasto di
// vetro chiede ad Aria di modificare la foto, solo nella zona selezionata se c'e' una selezione ([FluidImageEditorState.exportMask]).
//
// - **Cosa esce**: la foto **come si vede adesso nell'editor**, resa in memoria e ricompressa con `Bitmap.compress` (zero EXIF: niente posizione,
//   telefono o data), e la maschera PNG a 8 bit della stessa misura. Wave B (B6): **nessun file su disco** ne' della foto ne' della maschera (la
//   maschera si codifica in RAM con `FluidSelectionMask.encodePng`).
// - **Fallisce chiuso**: prima di rendere un solo pixel si richiede a `:app` se si puo' ([ViewerAiEditPort.available]: Aria pronta, media non
//   nascosto, app sbloccata); no → zero byte e zero richieste. Wave B (B2): la bozza ricevuta si ricontrolla in modo sincrono prima di mostrarla
//   ([ViewerAiEditPort.draftAllowedNow]).
// - **Il risultato e' una bozza**: si guarda, si «Applica» (l'editor riparte da li', ancora da salvare con «Fine») o si «Scarta». L'originale non
//   si tocca mai: si salva solo con «Fine», come una nuova versione.
// - **Si ferma da sola**: chiudere l'editor, mandare l'app in secondo piano (Wave B · B6: anche mentre PampAI chiede il sì, e anche senza il blocco
//   dell'app), il blocco dell'app, Indietro o «Annulla» fermano la modifica in PampAI (`cancelImageEdit`, smettendo di raccoglierla) e cancellano le
//   bozze temporanee, anche una bozza gia' applicata; la revoca della foto con l'app davanti ([ViewerAiEditPort.revocations]) cancella le bozze. Solo
//   il foglio del sì di PampAI aperto da qui non ferma niente.

/** R38 · P-32 · La porta di «Modifica con Aria» verso `:app` (PampAI, `assist_image_edit`). `feature-viewer` non vede il ponte. */
interface ViewerAiEditPort {
  /**
   * Vero se «Modifica con Aria» si puo' offrire **adesso** per [id]: PampAI pronta per la modifica, l'app che puo' mandare file, il media visibile
   * e **non nascosto**, l'app sbloccata. Mai un'eccezione; nel dubbio falso.
   */
  suspend fun available(id: MediaId): Boolean

  /**
   * Manda la modifica e ne segue gli stati, fino a [ViewerAiEditProgress.Ready] (il risultato copiato in [ViewerAiEditRequest.output]) o
   * [ViewerAiEditProgress.Failed]. **Smettere di raccogliere ferma la modifica** in PampAI (`cancelImageEdit`); anche il blocco dell'app la ferma.
   */
  fun edit(request: ViewerAiEditRequest): Flow<ViewerAiEditProgress>

  /**
   * Wave B (B6) · Emette quando [id] non si puo' piu' modificare con Aria (foto nascosta, app bloccata, ponte revocato) anche con l'app davanti:
   * allora la bozza di Aria, da guardare o gia' applicata, si cancella. Di serie non emette mai (finisce subito). Mai un'eccezione.
   */
  fun revocations(id: MediaId): Flow<Unit> = emptyFlow()

  /** Dopo «Applica» valgono le regole del salvataggio locale. */
  fun appliedRevocations(id: MediaId): Flow<Unit> = revocations(id)

  /** Alla ricezione e ad «Applica». Se la foto si e' spostata risolve la posizione
   * fuori dal thread principale, poi ricontrolla la revoca prima di consegnare. */
  suspend fun draftAllowedNow(id: MediaId, draft: ViewerAiEditProgress.Ready): Boolean

  /** L'editor prende in carico o scarta la bozza. Termina l'ascolto della consegna, senza cancellarne il file. */
  fun releaseDraft(draft: ViewerAiEditProgress.Ready) {}

  /**
   * Wave B (B5) · Vero solo se il foglio del sì di PampAI ha davvero concesso app e `image_edit` (`AiAssistConsent.resultOf`): R38 restituisce
   * `RESULT_OK` anche quando la persona sceglie «Non consentire», codificando la decisione negativa nei dati dell'Intent.
   */
  fun consentGranted(resultCode: Int, data: Intent?): Boolean = resultCode == Activity.RESULT_OK
}

/**
 * R38 · P-32 · Una modifica chiesta ad Aria: l'istruzione della persona, la foto in JPEG **senza EXIF** ([image], [width] x [height]), la maschera
 * PNG a 8 bit della stessa misura se c'e' una selezione ([mask], con la sua origine `brush` / `auto` / `mixed`) e il file dove copiare il risultato.
 * [toString] non dice ne' l'istruzione ne' i byte.
 */
class ViewerAiEditRequest(
  val mediaId: MediaId,
  val instruction: String,
  val image: ByteArray,
  val width: Int,
  val height: Int,
  val mask: ByteArray?,
  val maskOrigin: String?,
  val output: File,
) {
  val imageMime: String get() = JPEG_MIME

  override fun toString(): String = "ViewerAiEditRequest(${width}x$height, mask=${mask != null})"

  companion object {
    const val JPEG_MIME: String = "image/jpeg"
    const val PNG_MIME: String = "image/png"
  }
}

/** R38 · P-32 · Le fasi di una modifica, per le parole del velo. */
enum class ViewerAiEditPhase { Preparing, Sending, Queued, AwaitingConfirmation, Editing, Delivering }

/** R38 · P-32 · Lo stato di una modifica come lo vede l'editor. */
sealed interface ViewerAiEditProgress {
  data class Working(val phase: ViewerAiEditPhase, val position: Int? = null) : ViewerAiEditProgress

  /** Il risultato, copiato e controllato in [file]: una bozza da guardare. [note] e' la frase del modello (facoltativa). */
  class Ready(val file: File, val mimeType: String, val width: Int, val height: Int, val note: String? = null) : ViewerAiEditProgress {
    override fun toString(): String = "ViewerAiEditProgress.Ready(${width}x$height, $mimeType)"
  }

  data class Failed(val message: String) : ViewerAiEditProgress

  /**
   * Wave B (B5) · PampAI chiede il sì per la modifica: [intent] e' il suo foglio (da aprire con `StartActivityForResult`). Dopo il sì l'editor riprova
   * **una volta sola**, da capo; senza il sì la modifica resta ferma con un messaggio chiaro.
   */
  class NeedsConsent(val intent: Intent) : ViewerAiEditProgress {
    override fun toString(): String = "ViewerAiEditProgress.NeedsConsent"
  }
}

/** R38 · P-32 · La foto e la maschera da mandare ad Aria, in memoria. */
internal class ViewerAiEditPayload(val jpeg: ByteArray, val width: Int, val height: Int, val mask: ByteArray?, val maskOrigin: String?) {
  override fun toString(): String = "ViewerAiEditPayload(${width}x$height, mask=${mask != null})"

  companion object {
    /** Il lato lungo della foto senza selezione. */
    const val MAX_SIDE: Int = 2_560

    /** I pixel al piu' della maschera (e quindi della foto con la selezione): sotto i 16 MP di uscita di PampAI. */
    const val MAX_MASK_PIXELS: Long = 12_000_000L

    const val JPEG_QUALITY: Int = 92

    /** Wave B (B6) · Le misure della maschera per una foto di [outW] x [outH]: le stesse, ridotte sotto [MAX_MASK_PIXELS] (almeno 1 x 1). Pura. */
    internal fun maskSizeFor(outW: Int, outH: Int): Pair<Int, Int> {
      val w = max(1, outW)
      val h = max(1, outH)
      val k = min(1.0, sqrt(MAX_MASK_PIXELS.toDouble() / (w.toDouble() * h)))
      return max(1, (w * k).roundToInt()) to max(1, (h * k).roundToInt())
    }

    /**
     * La foto come si vede in [state] (geometria e regolazioni applicate), ricompressa in JPEG **senza EXIF** (`Bitmap.compress` non ne scrive),
     * e, se c'e' una selezione, la maschera della stessa misura. Wave B (B6): tutto **in memoria**, zero file. Fuori dal thread principale.
     */
    suspend fun build(state: FluidImageEditorState): ViewerAiEditPayload {
      var mask: ByteArray? = null
      var origin: String? = null
      var maskW = 0
      var maskH = 0
      val selection = if (state.hasSelection) state.selectionMask else null
      if (selection != null) {
        // Le misure della foto che esce (come `FluidImageExport.exportMask`), ridotte sotto [MAX_MASK_PIXELS]; la maschera si porta li' e si codifica
        // in RAM.
        val (sw, sh) = state.sourceSize ?: (selection.width to selection.height)
        val (outW, outH) = state.edit.geometry.outputSize(sw, sh)
        val (w, h) = maskSizeFor(outW, outH)
        mask = selection.resized(w, h).encodePng()
        maskW = w
        maskH = h
        origin = state.selectionOrigin
      }
      val rendered = state.render(maxSide = if (mask != null) max(maskW, maskH) else MAX_SIDE)
      val sized = if (mask != null && (rendered.width != maskW || rendered.height != maskH)) {
        // Allineata alla maschera al pixel (PampAI rifiuta `mask_size` / `misaligned`).
        Bitmap.createScaledBitmap(rendered, maskW, maskH, true)
      } else {
        rendered
      }
      return try {
        val out = ByteArrayOutputStream()
        check(sized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) { "JPEG non scritto" }
        ViewerAiEditPayload(out.toByteArray(), sized.width, sized.height, mask, origin)
      } finally {
        if (sized !== rendered && !sized.isRecycled) sized.recycle()
        if (!rendered.isRecycled) rendered.recycle()
      }
    }
  }
}
