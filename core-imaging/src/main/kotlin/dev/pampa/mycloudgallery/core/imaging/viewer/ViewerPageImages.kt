package dev.pampa.mycloudgallery.core.imaging.viewer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.imaging.contract.ZoomSpec
import dev.pampa.mycloudgallery.core.model.MediaRef
import kotlinx.coroutines.flow.Flow

/**
 * Cantiere 5A (Wave 2A): chi chiede le immagini di una pagina del viewer. Il pager carica la pagina che si guarda e le due vicine (E-V5); per
 * un media del NAS le due cose non costano uguale: l'originale si scarica solo per la pagina che si guarda (o per lo zoom), mai per una vicina
 * sfogliata di passaggio.
 */
enum class ViewerPageRole {
  /** La pagina che si guarda, o quella verso cui il pager sta andando: tutto, compreso l'originale dal NAS (con l'avanzamento). */
  CURRENT,

  /** Una pagina vicina precaricata (±1): l'anteprima e, se c'e' gia' sul telefono (originale letto prima, HQ della replica), la nitida. Mai la rete. */
  NEIGHBOR,
}

/**
 * Le immagini del viewer sapendo il [ViewerPageRole] della pagina. Lo realizza [PipelineViewerImageSource]; il viewer lo usa quando la sua sorgente
 * lo ha e altrimenti chiede `ViewerImageSource.state` come sempre (le sorgenti finte dei test non cambiano).
 *
 * Con [ViewerPageRole.NEIGHBOR] il flusso di un media del NAS senza niente sul telefono emette solo l'anteprima (se c'e') e finisce: niente
 * `Loading`, niente stato finale. Quando la pagina diventa quella che si guarda il viewer lo richiede con [ViewerPageRole.CURRENT].
 */
interface ViewerPageImages {

  fun state(ref: MediaRef, screen: IntSize, role: ViewerPageRole): Flow<ViewerImageState>

  /**
   * Wave A2 (P0-3): come [state], con [preview] la miniatura che il viewer ha gia' in memoria (`ThumbnailLoader.peek` / `peekFallback`).
   * Per un media del telefono l'anteprima e' quella: niente seconda richiesta al MediaProvider (`loadThumbnail`) a ogni pagina. Null =
   * come [state]. Di serie ignora [preview].
   */
  fun state(ref: MediaRef, screen: IntSize, role: ViewerPageRole, preview: ImageBitmap?): Flow<ViewerImageState> = state(ref, screen, role)

  /**
   * Wave A2 (P2-1): la risposta vera dei tasselli per un `ZoomSpec` con `tilesPending` (HEIC, AVIF): fa la prova rimandata e la ricorda.
   * Bloccante (legge il media): da chiamare su un filo di I/O, solo per la pagina che si guarda quando lo zoom si arma. Di serie null.
   */
  fun resolveTiles(ref: MediaRef): ZoomSpec? = null
}
