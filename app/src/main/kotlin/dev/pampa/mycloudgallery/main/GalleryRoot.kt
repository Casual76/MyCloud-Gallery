package dev.pampa.mycloudgallery.main

import android.os.Trace
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHost
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.FluidSelectHost
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHost
import dev.antigravity.fluidengine.ui.fluid.activity.rememberFluidActivityHostState
import dev.antigravity.fluidengine.ui.fluid.fluidGlassModalObscured
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSelectHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.ai.bridge.GalleryAskAriaLayer
import dev.pampa.mycloudgallery.core.designsystem.adaptive.GalleryPaneRules
import dev.pampa.mycloudgallery.core.designsystem.adaptive.GalleryPanes
import dev.pampa.mycloudgallery.core.designsystem.adaptive.PaneWindows
import dev.pampa.mycloudgallery.core.designsystem.adaptive.ProvidePaneWindow
import dev.pampa.mycloudgallery.core.designsystem.adaptive.rememberGalleryWindow
import dev.pampa.mycloudgallery.core.designsystem.sheet.LocalConfirmSheetShield
import dev.pampa.mycloudgallery.core.designsystem.sheet.LocalViewerActive
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.security.screen.OverlayShield
import dev.pampa.mycloudgallery.feature.viewer.LocalViewerDock
import dev.pampa.mycloudgallery.feature.viewer.ViewerDock
import dev.pampa.mycloudgallery.feature.viewer.ViewerJump
import dev.pampa.mycloudgallery.feature.viewer.ViewerOverlay
import dev.pampa.mycloudgallery.feature.viewer.ViewerServices
import dev.pampa.mycloudgallery.window.ServesEntryRequests

/**
 * L'host del viewer (D12): il viewer e' una **sovrapposizione**, non una rotta. Uno solo per la galleria, sopra la pillola
 * e sopra le rotte delle Raccolte; la Libreria e le griglie filtrate gli mandano la richiesta con i servizi giusti
 * (quelli del grafo vero, o quelli della Libreria sintetica in debug).
 *
 * **E-V8**: se il viewer era aperto dalla Libreria, l'id dell'elemento guardato si salva; dopo la ricreazione
 * dell'activity (o la morte del processo) la Libreria lo riapre sullo stesso elemento ([pendingLibraryRestore]). Il resto
 * dello stato (barre, pannello, zoom) lo ritrova il viewer da se' (`rememberSaveable`). I Nascosti e le Raccolte non si
 * riaprono: i Nascosti chiedono di nuovo la credenziale (E-H3), le Raccolte tornano alla griglia.
 *
 * **Traccia `MCG:viewerOpen`** (P9, `TraceSectionMetric`): asincrona, dal tocco ([open]) al primo fotogramma disegnato
 * con il viewer, che parte gia' con la bitmap della miniatura (opaco dal primo fotogramma).
 */
@Stable
class ViewerHostState internal constructor(restoreLibraryId: String?) : ViewerDock {

  var request: ViewerRequest? by mutableStateOf(null)
    private set

  var services: ViewerServices by mutableStateOf(ViewerServices())
    private set

  /** L'elemento guardato nel viewer aperto dalla Libreria (per E-V8); null se il viewer e' chiuso o viene da altrove. */
  private var libraryCurrent: String? = null
  private var fromLibrary by mutableStateOf(false)

  // --- Il viewer affiancato alla Libreria (Fase 10, P5, D13 (5)) ---------------------------------------------------------------------------------------------

  /** La finestra e' ampia (>= 1200 dp): la scrive [GalleryRoot] a ogni disegno. */
  var canDock: Boolean by mutableStateOf(false)
    internal set

  /** La scelta "Affianca" del profilo: la Libreria la scrive dalle sue preferenze ([chooseDocked] la cambia subito, le preferenze la ricordano). */
  var dockChoice: Boolean by mutableStateOf(false)
    internal set

  /** Chi ricorda la scelta (le preferenze della Libreria): la scrive la Libreria. */
  internal var saveDockChoice: ((Boolean) -> Unit)? = null

  /** Il viewer aperto e' quello della Libreria (mai i Nascosti, mai una griglia delle Raccolte). */
  val isLibraryViewer: Boolean get() = request != null && fromLibrary

  override val offered: Boolean get() = isLibraryViewer && canDock

  override val docked: Boolean get() = offered && dockChoice

  override fun chooseDocked(docked: Boolean) {
    dockChoice = docked
    saveDockChoice?.invoke(docked)
  }

  override var jump: ViewerJump? by mutableStateOf(null)
    private set

  private var jumpSerial = 0L

  override fun jumpHandled(jump: ViewerJump) {
    if (this.jump == jump) this.jump = null
  }

  /** Dopo una ricreazione: l'elemento da cui riaprire il viewer della Libreria. Lo consuma la Libreria. */
  var pendingLibraryRestore: String? by mutableStateOf(restoreLibraryId)
    private set

  private var traceCookie = 0
  private var tracing = false

  /** Apre il viewer (se non e' gia' aperto) con [services]. [fromLibrary] = la richiesta viene dalla scheda Libreria. */
  fun open(request: ViewerRequest, services: ViewerServices, fromLibrary: Boolean = false) {
    if (this.request != null) {
      // Affiancato (D13 (5)): un tocco su una cella della griglia a lato cambia la foto del viewer, senza animazione d'apertura; la griglia non si muove.
      if (docked && fromLibrary && !request.secure) jump = ViewerJump(request.start, ++jumpSerial)
      return
    }
    traceCookie++
    Trace.beginAsyncSection(TRACE_VIEWER_OPEN, traceCookie)
    tracing = true
    this.fromLibrary = fromLibrary && !request.secure
    libraryCurrent = if (this.fromLibrary) request.start.value else null
    this.services = services
    this.request = request
  }

  internal fun onCurrentChanged(id: MediaId) {
    if (fromLibrary) libraryCurrent = id.value
  }

  internal fun onFirstFrame() {
    if (!tracing) return
    Trace.endAsyncSection(TRACE_VIEWER_OPEN, traceCookie)
    tracing = false
  }

  fun close() {
    pendingLibraryRestore = null
    request = null
    jump = null
    libraryCurrent = null
    fromLibrary = false
    if (tracing) onFirstFrame()
  }

  /** La Libreria ha riaperto (o rinunciato a riaprire) il viewer dopo una ricreazione. */
  fun consumeLibraryRestore(): String? = pendingLibraryRestore.also { pendingLibraryRestore = null }

  companion object {
    /** Il nome della sezione di traccia che misura `ViewerBenchmark` (P9, `BenchmarkTarget.TRACE_VIEWER_OPEN`). */
    const val TRACE_VIEWER_OPEN: String = "MCG:viewerOpen"

    /** Si salva solo l'id dell'elemento della Libreria (mai dei Nascosti: la richiesta sicura non si ricorda). */
    val Saver: Saver<ViewerHostState, String> = Saver(
      save = { it.libraryCurrent ?: it.pendingLibraryRestore },
      restore = { ViewerHostState(it) },
    )
  }
}

/** R7: la difesa dalle sovrapposizioni di core-security, per ogni foglio di conferma del design system. */
internal val ConfirmSheetShield: @Composable () -> Unit = { OverlayShield() }

/** L'host del viewer della galleria, se c'e' (null nei test che compongono la sola scheda). */
val LocalViewerHost = staticCompositionLocalOf<ViewerHostState?> { null }

/**
 * La radice della galleria (stato `Main`): **l'host dei pop-up** (`FluidGlassModalHost`) e **l'host del viewer**, sopra
 * la navigazione. Cosi' i fogli (eliminazione, menu, conferme del viewer) stanno sopra la pillola e sopra il viewer
 * (prima il foglio di eliminazione della Libreria finiva sotto la pillola, nota di P7), e il viewer sta sopra la pillola e
 * sopra le rotte delle Raccolte.
 */
@Composable
fun GalleryRoot(content: @Composable () -> Unit) {
  val viewer = rememberSaveable(saver = ViewerHostState.Saver) { ViewerHostState(null) }
  val modal = rememberFluidGlassModalHostState()
  val notifications = rememberFluidNotificationHostState()
  val activities = rememberFluidActivityHostState()
  val selectHost = rememberFluidSelectHostState()
  val backdrop = rememberGlassBackdrop()
  // Wave B1: il fondale della scheda in vista, che lo scaffold principale offre alle notifiche (lo stesso che la pillola rifrange gia').
  val chromeBackdrop = remember { GalleryChromeBackdrop() }
  // Fase 10 (P5, D13 (5)): da finestra ampia, con "Affianca" scelto, la Libreria sta a sinistra (40%) e il viewer a destra (60%): ogni pannello e' una finestra piu' stretta
  // per le schermate dentro. Il posto di `content` e del viewer nell'albero e' sempre lo stesso: cambiare pannelli non ricrea niente (E-T2).
  val window = rememberGalleryWindow()
  SideEffect { viewer.canDock = GalleryPaneRules.canDock(window) }
  val panes = GalleryPaneRules.libraryViewer(window, viewerOpen = viewer.isLibraryViewer, wantsDock = viewer.dockChoice)
  val split = remember(window, panes) { (panes as? GalleryPanes.Docked)?.let { GalleryPaneRules.split(window, it) } }
  // R7 (revisione 4B): i fogli di conferma nascondono le sovrapposizioni delle altre app mentre sono aperti (L34).
  CompositionLocalProvider(
    LocalFluidGlassModalHostState provides modal,
    LocalFluidNotificationHostState provides notifications,
    LocalViewerHost provides viewer,
    LocalViewerDock provides viewer,
    LocalViewerActive provides (viewer.request != null),
    LocalConfirmSheetShield provides ConfirmSheetShield,
    LocalGalleryChromeBackdrop provides chromeBackdrop,
  ) {
    FluidActivityHost(state = activities) {
      FluidSelectHost(modifier = Modifier.fillMaxSize(), state = selectHost) {
        Box(modifier = Modifier.fillMaxSize()) {
          // Il fondale della radice lo campiona solo il vetro dei pop-up (`FluidGlassModalHost`): c'e' solo mentre un pop-up
          // e' sullo schermo, dall'apertura alla fine dell'uscita (`isOnScreen`). Senza pop-up era un layer fuori schermo a
          // tutto schermo in piu', ridisegnato a ogni fotogramma di scorrimento, pinch e apertura del viewer (che ci sta
          // dentro), in un RenderThread gia' oltre il budget di memoria: sull'S25 le miniature si ricaricavano a ogni
          // fotogramma. Il pop-up si compone un fotogramma dopo l'apertura (il portale scrive `visible` in un SideEffect):
          // nello stesso fotogramma questa radice si ricompone con il fondale, che si registra prima che il vetro lo legga.
          // Wave B1: senza un pop-up aperto le notifiche rifrangono il fondale della scheda in vista che lo scaffold offre ([GalleryChromeBackdrop]):
          // e' gia' registrato per la pillola, quindi nessun layer in piu' a riposo. Fuori dallo scaffold (o coperto da un'altra rotta) resta la
          // superficie dipinta, senza campionare un fondale non registrato.
          // Fase 5B (R35): «Chiedi ad Aria» (sopra la galleria e il viewer) usa lo stesso fondale mentre la sua superficie e' aperta.
          val aria = GalleryAiBridgePorts.askAria
          val rootSource = if (modal.isOnScreen || aria?.surface?.isOpen == true) Modifier.glassBackdropSource(backdrop) else Modifier
          Box(modifier = Modifier.fillMaxSize().then(rootSource).fluidGlassModalObscured()) {
            GalleryPanesLayout(panes = panes, split = split, library = content, viewer = { ViewerLayer(viewer) })
          }
          // La superficie di Aria: sotto il blocco dell'app (questa radice esiste solo ad app sbloccata) e solo nella finestra principale (una sola Perla).
          if (aria != null) ServesEntryRequests { GalleryAskAriaLayer(aria, backdrop) }
          FluidGlassModalHost(state = modal, backdrop = backdrop)
          RootNotifications(notifications, modal, backdrop, chromeBackdrop, Modifier.align(Alignment.TopCenter))
        }
      }
    }
  }
}

/**
 * Le notifiche in-app della radice. Con un pop-up sullo schermo rifrangono il fondale della radice (registrato solo allora); altrimenti quello della
 * scheda in vista offerto dallo scaffold (Wave B1), o nessuno. Una funzione a se': la lettura di [chrome] ricompone solo lei.
 */
@Composable
private fun RootNotifications(
  notifications: FluidNotificationHostState,
  modal: FluidGlassModalHostState,
  root: GlassBackdropState,
  chrome: GalleryChromeBackdrop,
  modifier: Modifier,
) {
  FluidNotificationHost(
    state = notifications,
    modifier = modifier,
    backdrop = if (modal.isOnScreen) root else chrome.current,
  )
}

/**
 * I due pannelli della galleria: la Libreria (con tutta la navigazione) e il viewer. A finestra intera (default) il contenuto riempie tutto e il viewer gli sta sopra; affiancati, la
 * Libreria prende la sua frazione a sinistra e il viewer il resto a destra. Solo i modificatori cambiano: i due `Box` e quello che c'e' dentro restano dove sono.
 */
@Composable
internal fun GalleryPanesLayout(
  panes: GalleryPanes,
  split: PaneWindows?,
  library: @Composable () -> Unit,
  viewer: @Composable () -> Unit,
) {
  val docked = panes as? GalleryPanes.Docked
  val libraryModifier = when {
    docked != null -> Modifier.fillMaxHeight().fillMaxWidth(docked.gridFraction)
    LocalViewerActive.current -> Modifier.fillMaxSize().clearAndSetSemantics { hideFromAccessibility() }
    else -> Modifier.fillMaxSize()
  }
  Box(modifier = Modifier.fillMaxSize()) {
    Box(modifier = libraryModifier) {
      ProvidePaneWindow(split?.grid, library)
    }
    Box(
      modifier = if (docked != null) {
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(1f - docked.gridFraction)
      } else {
        Modifier.fillMaxSize()
      },
    ) {
      ProvidePaneWindow(split?.other, viewer)
    }
  }
}

/** Il viewer di [host], con la fine della sezione di traccia al primo fotogramma disegnato. */
@Composable
internal fun ViewerLayer(host: ViewerHostState) {
  val request = host.request
  ViewerOverlay(
    request = request,
    onClosed = host::close,
    services = host.services,
    onCurrentChanged = host::onCurrentChanged,
  )
  if (request != null) {
    LaunchedEffect(request) {
      // La composizione con il viewer e' gia' avvenuta: il fotogramma successivo e' il primo disegnato.
      withFrameNanos { }
      host.onFirstFrame()
    }
  }
}
