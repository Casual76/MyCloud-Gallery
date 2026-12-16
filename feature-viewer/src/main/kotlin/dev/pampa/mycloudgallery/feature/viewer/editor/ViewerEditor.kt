package dev.pampa.mycloudgallery.feature.viewer.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.VersionId
import java.io.File

/** Modalita' di apertura dell'editor integrato del viewer (Fase 4 R35). */
enum class ViewerEditLaunchMode {
  /** Editor completo (`Regola` + `Ritaglia` + passaggio a `Annota`). */
  FULL,

  /** Solo ritaglio e rotazione (`cropOnly = true`, es. rotazione HEIC/RAW che chiude VE-4). */
  CROP_ONLY,

  /** Annotazione a penna/evidenziatore (`:engine-ink`). */
  MARKUP,
}

/**
 * Sorgente locale preparata da `:app` per l'editor o per le annotazioni.
 * Chiamare sempre [cleanup] alla chiusura della sessione (in `DisposableEffect` / `finally`).
 */
class PreparedEditTarget(
  val mediaId: MediaId,
  /** Versione corrente da cui nasce la nuova `VersionKind.EDITED`. */
  val parentVersionId: VersionId,
  /** URI locale della foto da aprire (originale se c'e' una ricetta salvata, altrimenti versione corrente). */
  val sourceUri: Uri?,
  /** Bitmap decodificata per i formati che `FluidEditorSource.uri` non legge (CR2/CR3/NEF/ARW/TIFF/PSD/SVG). */
  val fallbackBitmap: Bitmap?,
  /** URI da cui rileggere gli EXIF originali di scatto (data, fotocamera, GPS) prima di salvare. */
  val exifSourceUri: Uri?,
  /** Ricetta non distruttiva (`FluidImageEdit.encode()`) letta da Room `media_version.edit_recipe`, solo se si riapre dall'originale. */
  val savedRecipe: String?,
  /**
   * Vero se la sorgente aperta coincide con la versione `ORIGINAL` del media (A1): la nuova ricetta
   * `edit_recipe` si salva in Room SOLO quando questo flag e' vero, altrimenti alla riapertura verrebbe
   * applicata all'originale perdendo annotazioni, correzioni o modifiche esterne precedenti.
   */
  val baseIsOriginal: Boolean = false,
  /** Vero se la foto ha una gainmap Ultra HDR attiva: richiede conferma esplicita prima dell'export SDR. */
  val isUltraHdr: Boolean,
  /** Vero se il formato di uscita preferito e' PNG (es. sorgente PNG con alfa). */
  val preferPng: Boolean,
  /** File temporaneo privato creato per la sessione (es. copia scaricata dal NAS) da rimuovere alla chiusura. */
  val tempFileToDelete: File? = null,
  /** Sessione di apertura e visibilita' viva. Senza autorizzazione esplicita non si pubblica. */
  private val publicationAllowed: () -> Boolean = { false },
) {
  @Volatile
  private var cleaned = false

  @Volatile
  private var revoked = false

  fun revokePublication() {
    revoked = true
  }

  /** La revoca esplicita riguarda l'export in corso. Ogni altro «Fine» riapre tutti i controlli in :app. */
  fun finishPublication() {
    revoked = false
  }

  fun canPublish(): Boolean = runCatching(publicationAllowed).getOrDefault(false) && !cleaned && !revoked

  fun cleanup() {
    if (cleaned) return
    cleaned = true
    tempFileToDelete?.delete()
    // M3: non chiamiamo `fallbackBitmap.recycle()` qui perche' un `editorState.export` asincrono o Compose
    // possono ancora leggere la bitmap durante la chiusura dell'overlay; Android 8+ libera la memoria nativa col GC.
  }

  override fun toString(): String = "PreparedEditTarget(media=$mediaId, hdr=$isUltraHdr, recipe=${savedRecipe != null}, baseOrig=$baseIsOriginal)"
}

/** Esito della preparazione della sorgente locale per l'editor. */
sealed interface PrepareEditResult {
  class Ready(val target: PreparedEditTarget) : PrepareEditResult

  data object Unavailable : PrepareEditResult
}

/** Esito del salvataggio di una modifica o annotazione come nuova `VersionKind.EDITED`. */
@Immutable
sealed interface SaveEditResult {
  data class Saved(val versionId: VersionId) : SaveEditResult

  /** La foto resta disponibile, ma questo tentativo e' stato ritirato. Tenere l'editor aperto. */
  data object Withdrawn : SaveEditResult

  data object Failed : SaveEditResult
}

/**
 * Porta fra `feature-viewer` e `:app` per l'editor nativo (`:engine-editor`) e le annotazioni (`:engine-ink`).
 * `feature-viewer` non conosce il database, MediaStore ne' il NAS: delega preparazione e salvataggio a `:app`.
 */
interface ViewerEditorPort {

  /** Vero se [id] e' modificabile (non video, non nascosto, di questo account). */
  suspend fun canEdit(id: MediaId): Boolean

  /**
   * Prepara la sorgente locale di [id]. Con [preferOriginalForRecipe] true, se la versione corrente ha una
   * `edit_recipe` valida in Room e l'`ORIGINAL` e' accessibile, apre l'`ORIGINAL` + ricetta per una modifica
   * non distruttiva. [hintUltraHdr] indica se il viewer ha gia' rilevato una gainmap attiva.
   */
  suspend fun prepare(
    id: MediaId,
    preferOriginalForRecipe: Boolean,
    hintUltraHdr: Boolean,
  ): PrepareEditResult

  /**
   * Salva il file esportato [exportedFile] come nuova `VersionKind.EDITED` di [target.mediaId]:
   * re-inietta obbligatoriamente gli EXIF di scatto (`ShotExifPreserver`), salva in MediaStore senza duplicati
   * (mai per media nascosti), aggiorna `media_version.edit_recipe` se [editRecipe] != null e pianifica il backup
   * sul NAS se attivo. Elimina sempre [exportedFile] prima di tornare.
   */
  suspend fun saveEdited(
    target: PreparedEditTarget,
    exportedFile: File,
    mimeType: String,
    editRecipe: String?,
    widthPx: Int,
    heightPx: Int,
  ): SaveEditResult

  /**
   * R38 · P-32 · «Modifica con Aria» nella scheda «Seleziona» dell'editor completo (P-34), o null: nessun tasto. Di serie null (le porte di
   * prova e quelle senza Aria non cambiano). `:app` lo lega a PampAI (`assist_image_edit`), mai per un media nascosto.
   */
  fun aiEdit(): ViewerAiEditPort? = null
}
