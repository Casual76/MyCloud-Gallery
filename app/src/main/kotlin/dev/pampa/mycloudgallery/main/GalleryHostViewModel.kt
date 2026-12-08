package dev.pampa.mycloudgallery.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pampa.mycloudgallery.backup.AppBackupActions
import dev.pampa.mycloudgallery.core.nasmedia.contract.Freeze
import dev.pampa.mycloudgallery.core.nasmedia.contract.UserGesture
import dev.pampa.mycloudgallery.core.nasmedia.contract.headlineCount
import dev.pampa.mycloudgallery.feature.library.library.LibraryTabState
import dev.pampa.mycloudgallery.feature.viewer.ViewerServices
import dev.pampa.mycloudgallery.gallery.AppLibraryStates
import dev.pampa.mycloudgallery.gallery.GalleryGraph
import dev.pampa.mycloudgallery.integrations.AppShares
import dev.pampa.mycloudgallery.backup.FiveBUi
import java.util.Optional
import javax.inject.Inject
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Cio' che la navigazione della galleria chiede al grafo: i servizi del viewer (quelli veri, o quelli della Libreria
 * sintetica in debug) e la rilettura dei permessi dopo un dialogo di sistema. Nessuno stato proprio.
 */
@HiltViewModel
class GalleryHostViewModel @Inject constructor(
  private val gallery: GalleryGraph,
  private val states: AppLibraryStates,
  fiveB: Optional<FiveBUi>,
) : ViewModel() {

  /** Fase 5B (P14): i fogli alla radice, "Libera spazio" con la selezione e gli intenti verso le altre app; null senza backup. */
  val fiveB: FiveBUi? = fiveB.orElse(null)

  /** Correzioni 5B (R4, MC-1): ogni "Condividi" dell'app (viewer e selezione), con o senza backup; null solo prima che l'app lo leghi. */
  val shares: AppShares? get() = gallery.shares

  /** Il tocco su un album dal pannello informazioni del viewer: lo lega la navigazione. */
  val albumOpener: dev.pampa.mycloudgallery.albums.AlbumOpener get() = gallery.albumOpener

  /** Il viewer delle Raccolte, dei Nascosti e delle griglie filtrate: il grafo vero. */
  val viewerServices: ViewerServices get() = gallery.viewerServices

  /** Il viewer della Libreria per lo stato mostrato. */
  fun viewerServicesFor(state: LibraryTabState): ViewerServices = states.viewerServicesFor(state)

  /** Dopo un dialogo dei permessi o del cestino: l'accesso si rilegge subito. */
  fun refreshAccess() = gallery.refreshAccess()

  // --- Fase 4A (§1.4): le azioni della Diagnostica sul NAS nella Libreria ---------------------------------------------

  /** "Ferma le scritture sul NAS" / "Riattiva le scritture": l'emergenza dell'utente (D31 resta comunque). */
  fun setNasWritesStopped(stopped: Boolean) {
    gallery.nas?.setWritesStopped(stopped)
  }

  // --- Fase 4B (P16): organizzare il NAS ----------------------------------------------------------------------------------

  /** Il NAS e' collegato (account, aree): solo allora le Raccolte mostrano il gruppo "Sul NAS". */
  val nasConfigured: StateFlow<Boolean> = gallery.nas?.organizer?.let { organizer ->
    organizer.partsState.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, organizer.parts != null)
  } ?: MutableStateFlow(false)

  /**
   * Il media del catalogo dietro un file toccato in Cartelle NAS ([share], [path] vengono dall'elenco che l'utente sta guardando):
   * null se il catalogo non lo conosce (non ancora scansionato, escluso, copertina). Solo per aprirlo nel viewer della Libreria.
   */
  suspend fun mediaIdOfNasFile(share: String, path: SharePath): MediaId? {
    val account = gallery.nas?.organizer?.parts?.account ?: return null
    val catalog = gallery.coreIfReady()?.catalog ?: return null
    val nasPath = runCatching { NasPath.of(path.value) }.getOrNull() ?: return null
    val info = catalog.nasLocationAt(Location.Nas(account, share, nasPath)) ?: return null
    return catalog.mediaIdOfLocation(info.locationId)
  }

  // --- Fase 5A (P7): il backup --------------------------------------------------------------------------------------------

  /** Le azioni del backup (navigazione, permessi, conferme), se il backup c'e': la galleria vi registra la sua schermata. */
  val backupActions: AppBackupActions? get() = gallery.backupUi?.actions

  /** Il backup c'e': solo allora Impostazioni mostra la voce "Backup" e il piede della Libreria porta alla sua pagina. */
  val backupAvailable: Boolean get() = gallery.backup != null

  /** Le aree congelate adesso (D10): per il dialogo di sblocco «Si', tutto a posto — riprendi». */
  val frozenAreas: StateFlow<Map<String, Freeze>> = gallery.nas?.frozen ?: MutableStateFlow(emptyMap())

  /**
   * «Si', tutto a posto — riprendi» (D10; 08/12/2026): scongela le aree il cui conteggio coincide con quello **mostrato** nel dialogo di sblocco
   * (`UserGesture(headlineCount)`: un congelamento cambiato nel frattempo non si scongela con il numero di prima). Vero se almeno una e' stata
   * scongelata: allora riparte subito anche il **backup** ([AppBackupActions.afterUnfreeze]); la verifica del NAS la richiede gia' `NasGraph.release`.
   * Il gesto viene da qui (un tocco), mai da un dato del NAS.
   */
  fun releaseFreeze(confirmedCount: Int, done: (Boolean) -> Unit) {
    val nas = gallery.nas ?: return done(false)
    viewModelScope.launch {
      var released = false
      for ((share, freeze) in nas.frozen.value) {
        if (freeze.headlineCount == confirmedCount && nas.release(share, UserGesture(confirmedCount))) released = true
      }
      if (released) backupActions?.afterUnfreeze()
      done(released)
    }
  }
}
