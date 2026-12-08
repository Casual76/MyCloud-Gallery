package dev.pampa.mycloudgallery.ai.bridge

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.albums.AlbumViewerAnchor
import dev.pampa.mycloudgallery.albums.AlbumViewerItems
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.library.data.TimelineViewerItems
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.main.ViewerHostState
import dev.pampa.mycloudgallery.window.ServesEntryRequests
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// L'INDIRIZZO DI UN MEDIA, DOPO IL BLOCCO (Fase 5B R35; lo stesso schema del tocco sul widget, `AppWidgetNavigation`). L'evento interno porta solo l'id;
// se aprirlo lo decide la Libreria visibile **adesso** e il filtro finale dei Nascosti, che **fallisce chiuso**: un media nascosto, eliminato, membro
// di un gruppo nascosto o di cui il filtro non sa rispondere non si apre mai, e l'app dice solo «non disponibile» (mai perche'). Lo serve solo la
// finestra principale, sotto il blocco dell'app (questa composizione esiste solo ad app sbloccata).

/** L'indirizzo di un media per la schermata principale. */
@HiltViewModel
class MediaLinkHostViewModel @Inject constructor(
  val requests: OpenMediaLinkRequests,
  private val gallery: GalleryGraph,
) : ViewModel() {

  /** Il viewer sul **solo** media dell'indirizzo, vivo sull'istantanea visibile; o perche' no. */
  suspend fun viewerOf(media: MediaId): MediaLinkOutcome =
    when (val found = resolveMediaLink(gallery.visibleTimeline.snapshot, gallery.hiddenMask, media)) {
      is LinkedMedia.Found -> MediaLinkOutcome.Open(
        ViewerRequest(
          items = AlbumViewerItems(found.view, gallery.visibleTimeline.snapshot, TimelineViewerItems(gallery.repository, LibraryFilter.ALL), viewModelScope),
          start = media,
          anchor = AlbumViewerAnchor,
          secure = false,
        ),
      )
      LinkedMedia.Gone -> MediaLinkOutcome.Gone
      LinkedMedia.NotReady -> MediaLinkOutcome.NotReady
    }
}

/** Cosa fare di un indirizzo `mycloudgallery://media/<id>`. */
sealed interface MediaLinkOutcome {
  /** Apri il viewer su questa richiesta (mai sicura: un nascosto non arriva qui). */
  data class Open(val request: ViewerRequest) : MediaLinkOutcome

  /** Il media non si puo' mostrare (non c'e', e' nascosto, o il filtro non ha risposto): la Libreria con «Questa foto non è disponibile». */
  data object Gone : MediaLinkOutcome

  /** L'istantanea della Libreria non e' arrivata nel tempo (a freddo): la Libreria, senza avviso. */
  data object NotReady : MediaLinkOutcome
}

/** Cosa trova la ricerca del media dell'indirizzo (puro: si prova sulla JVM). */
sealed interface LinkedMedia {
  data class Found(val view: IndexOrderedTimelineView) : LinkedMedia

  data object Gone : LinkedMedia

  data object NotReady : LinkedMedia
}

/**
 * Cerca [media] sull'istantanea **visibile** e lo passa dal filtro finale dei nascosti. A freddo l'istantanea puo' essere ancora null: si **aspetta**
 * (al piu' [waitMs]) invece di rispondere «non c'e'». Il filtro **fallisce chiuso**: un errore di [mask] vale «nascosto» ([LinkedMedia.Gone]).
 */
suspend fun resolveMediaLink(
  snapshot: StateFlow<TimelineSnapshot?>,
  mask: HiddenMask,
  media: MediaId,
  waitMs: Long = MEDIA_LINK_SNAPSHOT_WAIT_MS,
): LinkedMedia {
  val current = snapshot.value ?: withTimeoutOrNull(waitMs) { snapshot.filterNotNull().first() } ?: return LinkedMedia.NotReady
  val view = IndexOrderedTimelineView.of(current, listOf(media))
  if (view.size == 0) return LinkedMedia.Gone
  val hidden = try {
    mask.hiddenAmong(listOf(media))
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    return LinkedMedia.Gone
  }
  return if (media in hidden) LinkedMedia.Gone else LinkedMedia.Found(view)
}

/** Quanto aspetta l'istantanea un indirizzo a freddo prima di aprire la Libreria senza avviso (come il tocco sul widget). */
const val MEDIA_LINK_SNAPSHOT_WAIT_MS: Long = 3_000

/**
 * L'indirizzo di un media servito **dopo il blocco dell'app** (questa composizione esiste solo ad app sbloccata) e solo dalla finestra principale. Un
 * viewer gia' aperto si chiude prima (come per il widget), poi la navigazione torna alla radice e si apre il viewer; altrimenti la Libreria, con
 * l'avviso se il media non e' disponibile.
 */
@Composable
fun MediaLinkEffect(
  viewer: ViewerHostState?,
  host: MediaLinkHostViewModel,
  toMain: () -> Unit,
  openViewer: (ViewerRequest) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  ServesEntryRequests {
    ServeOpenMediaLinkRequests(host.requests) { media ->
      scope.launch {
        when (val outcome = host.viewerOf(media)) {
          is MediaLinkOutcome.Open -> {
            viewer?.close()
            toMain()
            openViewer(outcome.request)
          }
          MediaLinkOutcome.Gone -> {
            viewer?.close()
            toMain()
            Toast.makeText(context.applicationContext, R.string.media_link_unavailable, Toast.LENGTH_SHORT).show()
          }
          MediaLinkOutcome.NotReady -> {
            viewer?.close()
            toMain()
          }
        }
      }
    }
  }
}
