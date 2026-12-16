package dev.pampa.mycloudgallery.ai.bridge

import android.content.Context
import android.graphics.Bitmap
import android.os.CancellationSignal
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistClient
import dev.pampa.mycloudgallery.ai.AiStack
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.security.lock.AppLockController
import dev.pampa.mycloudgallery.core.security.lock.AppLockState
import dev.pampa.mycloudgallery.describe.FacesDescribePeople
import dev.pampa.mycloudgallery.faces.FacesGraph
import dev.pampa.mycloudgallery.faces.PeopleBridge
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.integrations.IntegrationsGraph
import dev.pampa.mycloudgallery.memories.IndexMemoryPeople
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// IL PONTE AI NELL'APP (Fase 5B R35). Lega le porte vere a `GalleryAiBridgePorts` all'avvio del processo (`MyCloudGalleryApp.onCreate`, prima di qualunque
// richiesta di PampAI o di «Cerca in Pampa»): il cancello d'ingresso delle integrazioni, la Libreria visibile, il filtro dei Nascosti, la ricerca e il
// motore delle query, i luoghi offline, le persone (con le regole del descrittore), il testo letto (solo con la lettura attiva qui) e la sorgente delle
// miniature (telefono e replica locale del NAS: mai la rete). Nessun I/O qui: si costruiscono oggetti, le letture partono alle richieste.

/** Il cablaggio del ponte AI e di «Chiedi ad Aria». */
object GalleryAiBridgeWiring {

  /**
   * Installa il ponte. La revoca (azzeramento, famiglia che cambia) e' di `IntegrationsGraph.revokeAll`, con le altre porte d'ingresso; il blocco dell'app
   * chiude Aria e ne dimentica la domanda anche in secondo piano.
   */
  fun install(
    context: Context,
    gallery: GalleryGraph,
    ai: AiStack,
    integrations: IntegrationsGraph,
    faces: FacesGraph,
    peopleBridge: PeopleBridge,
    lock: AppLockController,
    scope: CoroutineScope,
  ) {
    val app = context.applicationContext
    val items = gallery.viewerItems(LibraryFilter.ALL)
    val people = IndexMemoryPeople({ faces.live.value?.people }, peopleBridge) {
      faces.live.value?.people?.list?.value to gallery.visibleMedia.snapshot.value?.seq
    }
    val host = AppGalleryAiHost(
      GalleryAiSources(
        gate = integrations.entryGate,
        timeline = gallery.visibleTimeline.snapshot,
        hiddenMask = gallery.hiddenMask,
        search = { ai.search.engine },
        embedding = { ai.search.embedding },
        places = gallery.places,
        people = FacesDescribePeople(people, gallery.visibleMedia, gallery.hiddenMask),
        texts = MediaTexts { ids -> if (!ai.ai.textReadingHere.value) emptyMap() else ai.search.mediaText.texts(ids) },
        frames = MediaFrames { id, px -> frameOf(items, gallery.thumbnailSource, id, px) },
        // Wave B (B2): «Nascondi» toglie subito la foto dall'istantanea viva e avvisa il confine prima di tornare: la foto allegata ad Aria o in
        // modifica con Aria si ferma in quell'istante (non al prossimo giro della Libreria visibile, ne' al prossimo controllo periodico).
        liveTimeline = gallery.repository.snapshot,
        visibility = gallery.analysisVisibility,
        publications = gallery.analysisVisibility,
      ),
    )
    // R38 · MG-01: la foto aperta si allega (in memoria, senza EXIF, mai dai Nascosti) solo se il provider dei file dell'engine e' dichiarato.
    val attachDeclared by lazy { ClientAskAriaPampai.attachDeclaredIn(app) }
    val aria = GalleryAskAria(
      ClientAskAriaPampai(AiAssistClient(app), attachDeclared = { attachDeclared }),
      describe = { ids, chars -> host.describe(ids, chars) },
      photos = HostAskAriaPhotos(host),
      // Wave B (M2): viewer chiuso, «Ferma», la X o Aria chiusa: solo le consegne scadute. Quelle fresche di altre domande restano; il blocco,
      // la revoca e l'avvio le spazzano tutte (`GalleryAiBridgePorts.onLocked`/`revoke`/`install`).
      onRelease = ::releaseAskAria,
    )
    GalleryAiBridgePorts.install(app, host, aria)
    // «Chiedi ad Aria» dal viewer (mai dai Nascosti: la voce non c'e' con `request.secure`).
    gallery.askAria = { id -> GalleryAiBridgePorts.askAria?.askAboutMedia(id) }
    scope.launch(Dispatchers.IO) {
      lock.state.collect { if (it == AppLockState.LOCKED) GalleryAiBridgePorts.onLocked() }
    }
  }

  /** Wave B (M2) · Il rilascio di «Chiedi ad Aria» nell'app: [GalleryAiBridgePorts.releaseExpiredParts]. Mai un'eccezione. */
  internal fun releaseAskAria() {
    GalleryAiBridgePorts.releaseExpiredParts()
  }

  /**
   * I pixel di [id] per `guarda_foto`: la sorgente delle miniature in modalita' [ThumbContext.Ahead] (telefono e replica locale del NAS:
   * **mai** apertura dell'originale SMB dalla rete), annullabile. Null per un media sintetico, solo-NAS senza replica o illeggibile.
   */
  internal suspend fun frameOf(items: ViewerItems, source: ThumbnailSource, id: MediaId, px: Int): Bitmap? {
    val ref = items.refOrNull(id) ?: return null
    if (ref is MediaRef.Synthetic) return null
    val signal = CancellationSignal()
    val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
    return try {
      withContext(Dispatchers.IO) {
        (source.loadResult(ref, px, signal, ThumbContext.Ahead) as? ThumbResult.Loaded)?.bitmap
      }
    } catch (e: CancellationException) {
      signal.cancel()
      throw e
    } finally {
      handle?.dispose()
    }
  }
}
