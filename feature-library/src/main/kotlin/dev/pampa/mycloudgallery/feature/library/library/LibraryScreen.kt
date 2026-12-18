package dev.pampa.mycloudgallery.feature.library.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarScrollConnection
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivity
import dev.antigravity.fluidengine.ui.fluid.activity.LocalFluidActivityHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.SwapVert
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.core.designsystem.adaptive.DropTarget
import dev.pampa.mycloudgallery.core.designsystem.adaptive.LocalMediaDragPort
import dev.pampa.mycloudgallery.core.designsystem.adaptive.MediaDrag
import dev.pampa.mycloudgallery.core.designsystem.adaptive.MediaDragPort
import dev.pampa.mycloudgallery.core.designsystem.adaptive.mediaDropTarget
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.designsystem.chrome.rememberGallerySearchLift
import dev.pampa.mycloudgallery.core.designsystem.design.ActionBarHeight
import dev.pampa.mycloudgallery.core.designsystem.design.ChromeRestMillis
import dev.pampa.mycloudgallery.core.designsystem.design.ContentRange
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeDefaults
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeDetachedCommand
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeIconButton
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeMenuAnchor
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeSlot
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeSwap
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeTextButton
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryEdgeScrim
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryLegibility
import dev.pampa.mycloudgallery.core.designsystem.design.galleryChromeTag
import dev.pampa.mycloudgallery.core.designsystem.adaptive.LocalNewWindow
import dev.pampa.mycloudgallery.core.designsystem.adaptive.rememberAppWindow
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryFilterOption
import dev.pampa.mycloudgallery.core.designsystem.grid.galleryFilterMenuEntries
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryOnPhoto
import dev.pampa.mycloudgallery.core.library.contract.DragOrigin
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.feature.library.R
import dev.pampa.mycloudgallery.feature.library.countText
import dev.pampa.mycloudgallery.feature.library.grid.ChromeLabelText
import dev.pampa.mycloudgallery.feature.library.grid.GridPullRefreshBox
import dev.pampa.mycloudgallery.feature.library.grid.GridSelectionBar
import dev.pampa.mycloudgallery.feature.library.grid.GridScrubber
import dev.pampa.mycloudgallery.feature.library.grid.GridTopChrome
import dev.pampa.mycloudgallery.feature.library.grid.GridTopEdgeScrim
import dev.pampa.mycloudgallery.feature.library.grid.MediaGridState
import dev.pampa.mycloudgallery.feature.library.grid.gridTopChromeHeight
import dev.pampa.mycloudgallery.feature.library.grid.MediaGrid
import dev.pampa.mycloudgallery.feature.library.grid.ProvideGridGlass
import dev.pampa.mycloudgallery.feature.library.grid.shownDateUnder
import dev.pampa.mycloudgallery.feature.library.grid.jumpToDay
import dev.pampa.mycloudgallery.feature.library.grid.HeaderHandOver
import dev.pampa.mycloudgallery.feature.library.grid.handOverLine
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeTitleAction
import dev.pampa.mycloudgallery.feature.library.grid.MediaGridSection
import dev.pampa.mycloudgallery.feature.library.grid.rememberMediaGridSection
import dev.pampa.mycloudgallery.feature.library.photoVideoSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.MoreHoriz
import dev.antigravity.fluidengine.ui.fluid.icons.OpenInNew
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.pampa.mycloudgallery.core.designsystem.icons.FilterAlt
import dev.pampa.mycloudgallery.core.designsystem.icons.KeyboardDoubleArrowDown

// La Libreria, "vetro adattivo" (direzione C, G2: docs/grafica-progetto.md §4, §11, §12). La struttura:
//
//  - in alto UNA riga di chrome sotto la barra di stato (`GridTopChrome`): a sinistra l'etichetta con la data della sezione
//    in vista (e' l'intestazione agganciata: nessuna seconda fascia di vetro), a destra la capsula con "oggi", la nuvola di
//    stato (B2 della beta: la rete, il NAS e il backup, con il pop-up dei dettagli), "seleziona" e il menu della vista, che
//    porta anche i livelli (niente segmenti: il pinch e' il gesto, il menu la via esplicita). Etichetta e capsula cambiano
//    misura e forma con la molla (B1 della beta), mai di colpo;
//  - in basso SOLO la pillola, che si ripiega scorrendo verso i piu' vecchi; in selezione la barra delle azioni prende il
//    suo posto, alla stessa altezza e nella stessa posizione, e la griglia non si sposta (lo spazio in fondo e' lo stesso);
//  - un fondale di vetro solo, quello della pagina: lo scrubber e' disegnato fuori, la griglia non ne registra un secondo;
//  - la griglia e' una parete di foto squadrata con la fessura di 1 dp; i segni della presenza in alto a destra.

@Composable
internal fun LibraryScreen(
  contentPadding: PaddingValues,
  backdropOut: (GlassBackdropState) -> Unit,
  onOpenViewer: (ViewerRequest) -> Unit,
  onOpenSettings: () -> Unit,
  state: LibraryTabState,
  tabBarScroll: FluidFloatingTabBarScrollConnection?,
  network: LibraryNetworkStatus?,
  cloudActions: LibraryCloudActions,
  search: LibrarySearchLayer? = null,
  onOpenTransfers: (() -> Unit)? = null,
) {
  val grid = state.grid
  // Wave A1: lo stato del telefono cambia a ogni passo della lettura (`SyncStatus`); la radice ne legge solo i fatti che la cambiano, e i pezzi che
  // mostrano l'avanzamento (il piede, la prima lettura, gli avvisi) lo leggono da soli.
  val phone = state.phone.collectAsState()
  val showPermission by remember(phone) { derivedStateOf { phone.value.access == MediaAccess.NONE } }
  val phoneNotices by remember(phone) { derivedStateOf { phoneHasNotices(phone.value) } }
  val phoneReading by remember(phone) { derivedStateOf { phone.value.firstRead != null || phone.value.selectionPending } }
  // Correzioni 5B (R4, MC-2): la condivisione senza posizione della selezione (avanzamento, rifiuto).
  val share by state.commands.shareProgress.collectAsState()
  val backdrop = rememberGlassBackdrop()
  SideEffect { backdropOut(backdrop) }
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current

  var deleting by remember(grid, grid.selectionDismissals) { mutableStateOf(false) }
  var hidingGroups by remember(grid, grid.selectionDismissals) { mutableStateOf(false) }
  val cellLabels = rememberLibraryCellLabels()
  var noticesHeightPx by remember { mutableIntStateOf(0) }
  var chipsHeightPx by remember { mutableIntStateOf(0) }

  val keeper = rememberSaveable(saver = positionSaver(grid)) { PositionKeeper(null) }
  SideEffect { keeper.restoreOnce(grid) }
  // Fase 10 (P4, D14, E-T8): la selezione sopravvive a una ricreazione vera (densita', lingua, tema, processo morto), fino a 500 elementi; oltre, "tutti" o la sola modalita'.
  val selectionKeeper = rememberSaveable(saver = selectionSaver(grid)) { SelectionKeeper(null) }
  LaunchedEffect(grid, selectionKeeper) { selectionKeeper.restoreWhenReady(grid) }

  // GA-2: in selezione "Indietro" esce dalla selezione, non dall'app (come nelle Raccolte e negli Eliminati di recente).
  BackHandler(enabled = grid.selecting) { grid.stopSelecting() }

  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  // La riga di chrome in alto (cresce con il testo grande): e' la linea sotto cui comincia la griglia.
  val topChrome = gridTopChromeHeight()
  val noticesShown = !showPermission && (phoneNotices || state.notice != null || share is LibraryShare.Preparing)
  if (!noticesShown && noticesHeightPx != 0) SideEffect { noticesHeightPx = 0 }
  val noticesHeight = with(density) { noticesHeightPx.toDp() }
  val chipsHeight = with(density) { chipsHeightPx.toDp() }
  // Wave B1 (F6B): sotto la riga in alto, a filtro attivo, la barra dei filtri; poi gli avvisi. La griglia comincia sotto tutti e due.
  val chipsBlock = if (chipsHeightPx > 0) GalleryChromeDefaults.Gap + chipsHeight else 0.dp
  val noticesTop = topChrome + chipsBlock + GalleryChromeDefaults.Gap
  // Quando ci sono i filtri la dissolvenza delle date deve finire prima di entrare sotto le pillole.
  // La stessa linea guida il disegno, il titolo e il mese di apertura del calendario.
  val stickyTop = if (chipsHeightPx > 0) topChrome + chipsBlock + HeaderHandOver else topChrome
  val topPadding = if (noticesHeightPx > 0) noticesTop + noticesHeight + GalleryChromeDefaults.Gap else stickyTop

  // Il posto della pillola (e della barra delle azioni, che lo prende in selezione): lo stesso nei due casi.
  val slotBottom = navBottom + FluidFloatingTabBarDefaults.BottomMargin
  val bottomPadding = maxOf(slotBottom + ActionBarHeight + GalleryChromeDefaults.Gap, contentPadding.calculateBottomPadding())
  val empty = grid.view.size == 0
  val pillVeil = rememberPillVeil()
  val commands = state.commands
  val pullRefresh: (suspend () -> Unit)? = remember(commands) { if (commands.canRefresh) ({ commands.refresh() }) else null }

  // H4: la ricerca dentro la Libreria. Le due dissolvenze (pezzi in alto <-> suggerimenti, griglia <-> risultati) si leggono solo nel disegno; la
  // composizione cambia due volte per dissolvenza (quando un pezzo entra e quando l'altro esce), mai a ogni fotogramma.
  val reduced = LocalFluidMotionPolicy.current.reducedMotion
  val searching = search?.active == true
  val chipsShown = libraryFilterChipsShown(
    filter = state.filter,
    hasTimeline = state.timeline != null,
    permission = showPermission,
    empty = empty,
    searching = searching,
    selecting = grid.selecting,
  )
  if (!chipsShown && chipsHeightPx != 0) SideEffect { chipsHeightPx = 0 }
  val searchTop = animateFloatAsState(
    targetValue = if (searching && !grid.selecting) 1f else 0f,
    animationSpec = if (reduced) snap() else FluidMotion.crossFade(),
    label = "ricerca in alto",
  )
  val results = animateFloatAsState(
    targetValue = if (searching && search?.showsResults == true) 1f else 0f,
    animationSpec = if (reduced) snap() else FluidMotion.crossFade(),
    label = "risultati",
  )
  // Senza risultati (CU-11) lo strato della ricerca e' un velo e la Libreria resta dietro, attenuata: si dissolve solo sotto risultati veri.
  val cover = animateFloatAsState(
    targetValue = if (searching && search?.coversLibrary == true) 1f else 0f,
    animationSpec = if (reduced) snap() else FluidMotion.crossFade(),
    label = "libreria coperta",
  )
  val libraryTopShown by remember { derivedStateOf { searchTop.value < 1f } }
  // Qui e non nella riga in alto, che con la ricerca aperta lascia la composizione: chiudendola il tasto dei recenti e' gia' al suo posto.
  val capsule = rememberLibraryCapsule(state, network)
  val searchTopShown by remember { derivedStateOf { searchTop.value > 0f } }
  val resultsShown by remember { derivedStateOf { results.value > 0f } }
  // La griglia della Libreria esce dalla composizione solo quando i risultati la coprono del tutto; tornando, e' dov'era (lo stato e' fuori).
  val libraryCovered by remember { derivedStateOf { cover.value >= 1f } }
  val lift = rememberGallerySearchLift()
  // Senza ricerca non c'e' nessuno strato in piu' (la griglia, i pezzi in alto e il velo sono quelli di sempre).
  val searchLayers = searching || searchTopShown || resultsShown

  // I tag della chrome come id di risorsa: gli strumenti di misura sull'emulatore (uiautomator) la trovano per nome.
  // Fase 10 (P6, D21): la Libreria e' una destinazione per le foto trascinate da un'altra app ("Salva sul NAS": si apre il foglio della ricezione, niente parte senza un tocco).
  // Wave A1 (120 Hz): il vetro della pagina segue la sua velocita' e il corpo non si ri-registra durante lo scorrimento rapido, il pinch o
  // un pannello davanti ([ProvideGridGlass]).
  ProvideGridGlass(grid) { glass ->
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).semantics { testTagsAsResourceId = true; isTraversalGroup = true }.mediaDropTarget(DropTarget.Library)) {
      // Il fondale della pagina: la griglia e le sfumature di bordo. Tutto il vetro (chrome, pillola, scrubber) lo rifrange.
      Box(modifier = Modifier.fillMaxSize().then(glass.scrollModifier).glassBackdropSource(backdrop, frozen = glass.frozen)) {
        // CU-4 (giro 1): con la ricerca aperta anche la Libreria sale con la barra e con la tastiera, nello stesso fotogramma (la salita e' letta nel
        // disegno: niente ricomposizione ne' misura per fotogramma), e torna giu' con loro. «La libreria la facciamo scorrere insieme anche alla barra di
        // ricerca, in modo che ci siano sempre visibili i primi risultati»: a campo vuoto le foto piu' recenti restano sopra la tastiera.
        if (!libraryCovered) {
          Box(
            if (searchLayers) {
              Modifier.fillMaxSize().graphicsLayer {
                alpha = 1f - cover.value
                translationY = -lift.px().toFloat()
              }
            } else {
              Modifier.fillMaxSize()
            },
          ) {
            when {
              showPermission -> LibraryPermissionState(
                onAllow = { state.commands.requestMediaAccess() },
                modifier = Modifier.padding(top = topChrome, bottom = bottomPadding),
              )
              empty && phoneReading -> PhoneFirstRead(
                phone = phone,
                modifier = Modifier.padding(top = topChrome, bottom = bottomPadding),
              )
              // Audit 7 (cantiere 1): anche la Libreria vuota (o un filtro senza foto) si aggiorna tirando, dai due bordi, e con il comando per TalkBack.
              empty && state.filter != LibraryFilter.ALL -> GridPullRefreshBox(
                onRefresh = if (searching) null else pullRefresh,
                topPadding = topChrome,
                bottomPadding = bottomPadding,
                staticContent = true,
              ) {
                LibraryFilterEmptyState(
                  filter = state.filter,
                  onShowAll = { scope.launch { state.chooseFilter(LibraryFilter.ALL) } },
                  modifier = Modifier.padding(top = topChrome, bottom = bottomPadding),
                )
              }
              empty -> GridPullRefreshBox(
                onRefresh = if (searching) null else pullRefresh,
                topPadding = topChrome,
                bottomPadding = bottomPadding,
                staticContent = true,
              ) {
                LibraryEmptyState(modifier = Modifier.padding(top = topChrome, bottom = bottomPadding))
              }
              // Fase H (D10) e audit 7: tirando dal bordo alto (il gesto naturale, in cima) o oltre il fondo (i piu' recenti) la Libreria si
              // aggiorna; l'indicatore resta aperto finche' l'aggiornamento finisce davvero. Non con la ricerca aperta (H4): il fondo e' della barra
              // di ricerca e della tastiera, e l'aggiornamento li' darebbe fastidio. Il tiro e' di questo contenitore, non della griglia.
              else -> GridPullRefreshBox(
                onRefresh = if (searching) null else pullRefresh,
                topPadding = topPadding,
                bottomPadding = bottomPadding,
                enabled = { !grid.selecting && !grid.pinching },
              ) {
                LibraryGridDrag(state.debug) {
                  MediaGrid(
                    state = grid,
                    modifier = if (tabBarScroll != null) Modifier.nestedScroll(tabBarScroll) else Modifier,
                    contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
                    onOpen = { id -> onOpenViewer(ViewerRequest(items = state.viewerItems, start = id, anchor = grid.viewerAnchor, secure = false)) },
                    // CS-23 (giro 2): con la ricerca aperta il riepilogo in fondo («1.817 foto, 183 video») sfuma con i pezzi in alto; non resta a meta'
                    // dietro la riga sopra la barra. Solo l'alfa nel disegno: il piede tiene il suo posto e la griglia non salta.
                    footer = { Box(Modifier.graphicsLayer { alpha = 1f - searchTop.value }) { LibraryFooter(state, phone.value) } },
                    stickyTop = stickyTop,
                    onLevelChanged = { level -> scope.launch { state.preferences.setLevel(level) } },
                    // D15: Canc apre il foglio di conferma (lo stesso della barra delle azioni), mai un'eliminazione diretta.
                    onDeleteKey = { requestPhoneDelete(state) { deleting = true } },
                    // Fase 10 (P6, D20): le foto della Libreria (o la selezione) si trascinano verso un'altra app.
                    dragOrigin = DragOrigin.LIBRARY,
                    // Fase 10 P8 (D23): Preferito, Condividi, Nascondi, Elimina come azioni della cella, per TalkBack e Switch Access.
                    cellActions = { id, favorite -> libraryCellActions(state, id, favorite, cellLabels, scope, onDelete = { requestPhoneDelete(state) { deleting = true } }, onHideGroups = { hidingGroups = true }) },
                    // Il tiro (dai due bordi) e' del contenitore qui sopra ([GridPullRefreshBox]): la griglia non ne ha uno suo.
                    onPullRefresh = null,
                    // Wave B1 (R38): la pressione lunga ferma (fuori dalla selezione) apre il menu rapido della cella; quella che si muove seleziona.
                    contextActions = { id -> libraryCellMenu(state, id, cellLabels, scope, onDelete = { requestPhoneDelete(state) { deleting = true } }, onHideGroups = { hidingGroups = true }) },
                  )
                }
              }
            }
          }
        }
        // H4: i risultati al posto della griglia, nello stesso fondale (la barra di ricerca e i suggerimenti li rifrangono).
        if (search != null && resultsShown) {
          search.Results(
            contentPadding = PaddingValues(top = topChrome, bottom = bottomPadding),
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = results.value },
          )
        }
        GridTopEdgeScrim(topChrome, Modifier.align(Alignment.TopCenter))
        // Con la ricerca aperta il velo sotto la barra sale con lei e con la tastiera: il campo e' leggibile anche sopra i risultati.
        BottomEdgeScrim(bottomPadding, slotBottom, pillVeil, lift = if (searching) ({ lift.px().toFloat() }) else null)
      }

      if (!showPermission && (!searching || grid.selecting || state.notice != null || share is LibraryShare.Preparing)) {
        PhoneNotices(
          phone = phone,
          state = state,
          share = share,
          backdrop = backdrop,
          modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = noticesTop, start = GalleryDimens.Gutter, end = GalleryDimens.Gutter)
            .onSizeChanged { noticesHeightPx = it.height }
            // Fase 10 P8 (D23 (3)): gli avvisi si leggono dopo la barra di vetro e prima della griglia.
            .semantics { traversalIndex = -1f }
            .galleryChromeTag("avvisi"),
        )
      }

      if (chipsShown) {
        LibraryFilterChips(
          active = state.filter,
          onChoose = { filter -> scope.launch { state.chooseFilter(filter) } },
          backdrop = backdrop,
          modifier = Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth()
            .padding(top = topChrome + GalleryChromeDefaults.Gap, start = GalleryDimens.Gutter, end = GalleryDimens.Gutter)
            .onSizeChanged { chipsHeightPx = it.height }
            // Si legge dopo la barra di vetro in alto e prima degli avvisi e della griglia (D23 (3)).
            .semantics { traversalIndex = -1.5f },
        )
      }

      if (libraryTopShown) {
        LibraryTopChrome(
          state = state,
          backdrop = backdrop,
          topChrome = topChrome,
          stickyTop = stickyTop,
          capsule = capsule,
          scope = scope,
          onJumpToNewest = {
            // animateScrollToItem non invia alla pillola gli eventi di scorrimento del dito.
            tabBarScroll?.expand()
            scope.launch { grid.scrollToNewest() }
          },
          permission = showPermission,
          empty = empty,
          onOpenSettings = onOpenSettings,
          onOpenTransfers = onOpenTransfers,
          network = network,
          cloudActions = cloudActions,
          searching = searching,
          // Fase 10 P8 (D23 (3)): la barra di vetro in alto si legge **prima** del contenuto, come si vede.
          modifier = Modifier.align(Alignment.TopStart)
            .then(if (searchLayers) Modifier.graphicsLayer { alpha = 1f - searchTop.value } else Modifier)
            .semantics { traversalIndex = -2f },
        )
      }
      // H4: con la ricerca aperta, al posto dei pezzi in alto la barra dei suggerimenti (un cambio di contenuto in dissolvenza, nessuna misura animata).
      if (search != null && searchTopShown) {
        search.Top(backdrop = backdrop, modifier = Modifier.align(Alignment.TopStart).graphicsLayer { alpha = searchTop.value }.semantics { traversalIndex = -2f })
      }

      // Lo stato del NAS e del backup che cambia da solo si annuncia una volta (era nel piede; B2: ora accanto alla nuvola).
      LibraryCloudAnnouncer(state)

      // Lo scrubber fra la chrome in alto e il posto della pillola: la maniglia non arriva mai sotto un altro controllo.
      if (!showPermission && !empty && !resultsShown) {
        GridScrubber(
          grid = grid,
          backdrop = backdrop,
          modifier = Modifier.align(Alignment.TopEnd).padding(top = topPadding + GalleryChromeDefaults.Gap, bottom = bottomPadding),
        )
      }

      // In selezione la barra delle azioni sta al posto della pillola (che `:app` nasconde), mai sopra di lei. G2: i margini del posto (barra di
      // sistema compresa) li mette la barra, che entra ed esce come la capsula `ReplacingTabBar` dell'engine. Resta su `GridSelectionBar`
      // (non `FluidScreen` / `FluidBottomBar`) per preservare la pellicola di vetro adattiva misurata sulle foto chiare (`GalleryChromeActionBar`).
      GridSelectionBar(
        visible = grid.selecting && !showPermission && !empty,
        grid = grid,
        backdrop = backdrop,
        // La barra delle azioni, in fondo, si legge dopo la griglia (D23 (3)).
        modifier = Modifier.align(Alignment.BottomCenter).semantics { traversalIndex = 1f },
        veilAlpha = pillVeil,
      ) {
        selectionActions(state, onDelete = { requestPhoneDelete(state) { deleting = true } }, onHideGroups = { hidingGroups = true })
      }

      // Fase 10 P8 (D23 (6)): "12 selezionati" detto una volta a ogni cambio, mai ripetuto da altro.
      SelectionAnnouncer(grid)

      LibraryDeleteSheet(visible = deleting, state = state, onDismiss = { deleting = false })
      LibraryHideGroupSheet(visible = hidingGroups, state = state, onDismiss = { hidingGroups = false })
      LibraryShareRefusedSheet(
        state = share as? LibraryShare.Refused,
        onShareWithLocation = state.commands::shareWithLocation,
        onDismiss = state.commands::cancelShare,
      )
    }
  }
}

/**
 * Solo le dimensioni positive del menu di debug indicano la Libreria sintetica senza file.
 * I suoi id appartengono a un altro catalogo. Non mandarli al provider reale, che li rifiuterebbe come revocati.
 */
@Composable
private fun LibraryGridDrag(debug: LibraryDebugHooks?, content: @Composable () -> Unit) {
  if (debug == null || debug.current <= 0) {
    content()
    return
  }
  val context = LocalContext.current
  val port = remember(context) {
    object : MediaDragPort {
      override suspend fun prepare(origin: String, ids: List<String>): MediaDrag? {
        Toast.makeText(context, R.string.library_debug_drag_no_files, Toast.LENGTH_LONG).show()
        return null
      }
    }
  }
  CompositionLocalProvider(LocalMediaDragPort provides port, content = content)
}

/** La prima lettura della Libreria vuota: legge lei l'avanzamento del telefono, che cambia a ogni passo, non la radice. */
@Composable
private fun PhoneFirstRead(phone: State<LibraryPhoneStatus>, modifier: Modifier = Modifier) {
  LibraryFirstReadState(progress = phone.value.firstRead, modifier = modifier)
}

/** Gli avvisi sotto la barra ([LibraryNotices]): leggono loro lo stato del telefono, cosi' un suo cambio ricompone solo loro. */
@Composable
private fun PhoneNotices(
  phone: State<LibraryPhoneStatus>,
  state: LibraryTabState,
  share: LibraryShare,
  backdrop: GlassBackdropState,
  modifier: Modifier = Modifier,
) {
  LibraryNotices(
    phone = phone.value,
    commands = state.commands,
    notice = state.notice,
    onDismissNotice = { state.notice = null },
    share = share,
    backdrop = backdrop,
    modifier = modifier,
  )
}

/**
 * La riga di chrome in alto della Libreria: l'etichetta con la sezione in vista e la capsula dei comandi (con la nuvola di stato).
 *
 * Sta in una funzione sua perche' **legge la sezione** sotto la riga, che cambia scorrendo e a ogni livello attraversato
 * da un pinch: cosi' quei cambi ricompongono questa riga e basta, non tutta la Libreria (griglia, avvisi, scrubber, barra
 * delle azioni, fogli). Sull'S25 (15/10, `docs/bench/misure-s25-2026-10-15.md`) i fotogrammi dei cambi di livello del
 * pinch erano i piu' lunghi del thread principale anche per questo. Per lo stesso motivo gli stati del NAS e del backup si
 * leggono qui come `State` e la riga ricompone solo quando cambia **lo stato della nuvola** (non a ogni file contato).
 *
 * Senza il permesso dei media la capsula porta solo la nuvola (se c'e' qualcosa da dire): seleziona e la vista non servono.
 */
@Composable
private fun LibraryTopChrome(
  state: LibraryTabState,
  backdrop: GlassBackdropState,
  topChrome: Dp,
  stickyTop: Dp,
  capsule: State<LibraryCapsule>,
  scope: CoroutineScope,
  onJumpToNewest: () -> Unit,
  permission: Boolean,
  empty: Boolean,
  onOpenSettings: () -> Unit,
  onOpenTransfers: (() -> Unit)?,
  network: LibraryNetworkStatus?,
  cloudActions: LibraryCloudActions,
  searching: Boolean,
  modifier: Modifier = Modifier,
) {
  val grid = state.grid
  val section = rememberMediaGridSection(grid, stickyTop)
  val nas = state.nas.collectAsState()
  val backup = state.backup.collectAsState()
  // Pacchetto XN (decisione dell'utente): dalla Libreria l'analisi non si vede; il tasto della nuvola e' solo di rete, NAS e backup.
  val cloudState by remember(network) { derivedStateOf { libraryCloud(network, nas.value, backup.value)?.state } }
  val lastSync = rememberLastSync(nas, backup)
  val cloud = cloudState
  val moving = { grid.inMotion }
  val shown = capsule.value
  // Fase 2 (Blocco 2C): collega la pillola viva di `FluidActivityHost` alla chrome adattiva della Libreria.
  val activity = LocalFluidActivityHostState.current?.current
  val showActivity = shown.activity
  val showCloud = shown.cloud
  GridTopChrome(
    grid = grid,
    backdrop = backdrop,
    label = libraryLabel(state, section),
    topChrome = topChrome,
    modifier = modifier,
    // H4: con la ricerca aperta il calendario non si apre (anche mentre questi pezzi escono in dissolvenza o tornano per una selezione).
    titleAction = rememberDateJump(state, stickyTop).takeIf { !permission && !empty && !grid.selecting && !searching },
    // Il solo comando che va e viene: esce dalla capsula come tasto tondo e, tornando ai recenti o entrando in selezione, ci rientra.
    detachedCommand = GalleryChromeDetachedCommand(
      visible = shown.far && !empty && !permission,
      selecting = grid.selecting,
      crowded = showActivity,
      moving = moving,
      capsule = showActivity to showCloud,
    ) {
      GalleryChromeIconButton(
        icon = FluidIcons.KeyboardDoubleArrowDown,
        contentDescription = stringResource(R.string.library_jump_today_description),
        // Entrando in selezione il tasto si vede ancora per un attimo: il dito gia' appoggiato, o Invio, non devono portare via dalle foto da scegliere.
        onClick = { if (!grid.selecting) onJumpToNewest() },
        modifier = Modifier.galleryChromeTag("oggi"),
      )
    },
  ) {
    LibraryCommandsContent(
      state = state,
      permission = permission,
      showSelect = !empty,
      onOpenSettings = onOpenSettings,
      onOpenTransfers = onOpenTransfers,
      scope = scope,
      activity = activity,
      showActivity = showActivity,
      showCloud = showCloud,
    ) { cloudModifier ->
      val shown = rememberLastNonNull(cloud)
      if (shown != null) {
        LibraryCloudButton(
          state = shown,
          network = network,
          nas = nas,
          backup = backup,
          // Wave A1: l'analisi e l'indice si raccolgono solo a pop-up aperto (la nuvola non li dice).
          analysis = state.analysis,
          indexSync = state.indexSync,
          lastSync = lastSync,
          commands = state.commands,
          actions = cloudActions,
          modifier = cloudModifier,
        )
      }
    }
  }
}

/** Che cosa porta la capsula dei comandi della Libreria: il tasto dei recenti ([far]), l'attivita' in corso, la nuvola. */
@Immutable
internal data class LibraryCapsule(val far: Boolean, val activity: Boolean, val cloud: Boolean)

/**
 * [LibraryCapsule], deciso **a griglia ferma** ([ChromeRestMillis]) e **tutto insieme**. Finche' la griglia scorre (dito, lancio, maniglia, pinch) la
 * capsula resta com'e': ogni cambio e' un viaggio del vetro, e sul Tab S9 il 17/12/2026 un viaggio mentre la griglia scorreva costava 5,6 punti di
 * fotogrammi in ritardo. Insieme, perche' il tasto e la capsula che cambiano nello stesso fotogramma si mettono in fila (`GalleryChromeDetachedCommand`);
 * a un fotogramma di distanza il tasto partirebbe verso una capsula che poi si sposta, e svanirebbe sul posto.
 *
 * Il tasto dei recenti ha un'isteresi (B1): c'e' oltre [TodayAfterScreens] schermate, non c'e' piu' sotto [TodayHideBelowScreens].
 */
@Composable
private fun rememberLibraryCapsule(state: LibraryTabState, network: LibraryNetworkStatus?): State<LibraryCapsule> {
  val grid = state.grid
  val host = LocalFluidActivityHostState.current
  val net = rememberUpdatedState(network)
  // Letti solo dentro l'attesa qui sotto: la pagina non si ricompone quando cambiano.
  val nas = state.nas.collectAsState()
  val backup = state.backup.collectAsState()
  fun now(far: Boolean) = LibraryCapsule(
    far = grid.screensFromNewest() > if (far) TodayHideBelowScreens else TodayAfterScreens,
    activity = host?.current != null,
    cloud = libraryCloud(net.value, nas.value, backup.value) != null,
  )
  // Alla prima composizione l'attivita' e la nuvola ci sono gia' se ci sono; il tasto dei recenti nasce a griglia ferma.
  val shown = remember(state) { mutableStateOf(Snapshot.withoutReadObservation { now(far = false) }.copy(far = false)) }
  LaunchedEffect(state, host) {
    snapshotFlow { if (grid.inMotion) null else now(shown.value.far) }
      .collectLatest { next ->
        if (next != null && next != shown.value) {
          delay(ChromeRestMillis)
          shown.value = next
        }
      }
  }
  return shown
}

/**
 * Fase H (R2, scelta dell'utente dell'11/11): toccare la data in alto apre il calendario del salto a una data ([LibraryDateCalendar]), ancorato
 * all'etichetta. Si apre sul mese che l'etichetta dice in quel momento (letto all'apertura, mai scorrendo); un giorno scelto porta la griglia li'
 * e chiude il calendario. Il salto gira nello scope della riga in alto, non in quello del pop-up, che lascia la composizione alla chiusura; se
 * scende da Anni o Mesi a Giorni il livello si ricorda come quando lo si sceglie dal menu.
 */
@Composable
private fun rememberDateJump(state: LibraryTabState, stickyTop: Dp): GalleryChromeTitleAction {
  val grid = state.grid
  val scope = rememberCoroutineScope()
  val linePx = with(LocalDensity.current) { handOverLine(stickyTop).roundToPx() }
  val label = stringResource(R.string.library_date_jump)
  // H3, giro 1 (CU-10): i giorni con foto pronti prima del tocco, a griglia ferma da un po' e a priorita' minima; mai all'avvio ne' scorrendo.
  // Wave B1: solo con la Libreria davanti (`FluidTabPages` la tiene viva anche nascosta: li' non prepara niente).
  val front = LocalFluidRouteFront.current
  LaunchedEffect(grid, front) {
    snapshotFlow { front.value }.distinctUntilChanged().collectLatest { shown -> if (shown) grid.days.keepWarm(grid) }
  }
  return remember(state, linePx, label) {
    GalleryChromeTitleAction(label = label, paneTitle = label) { close ->
      val shown = remember { grid.shownDateUnder(linePx) }
      LibraryDateCalendar(
        grid = grid,
        shown = shown,
        today = grid.currentDay,
        onPick = { days, date ->
          close()
          scope.launch { grid.jumpToDay(days, date) { level -> scope.launch { state.preferences.setLevel(level) } } }
        },
      )
    }
  }
}

/** L'ultimo valore non nullo: la nuvola che sparisce si vede ancora mentre il suo posto si chiude. */
@Composable
private fun <T : Any> rememberLastNonNull(value: T?): T? {
  val last = remember { mutableStateOf(value) }
  if (value != null && value != last.value) SideEffect { last.value = value }
  return value ?: last.value
}

/**
 * Che cosa dice l'etichetta in alto: in selezione quanti sono gli scelti; scorrendo la sezione sotto la riga di chrome
 * (data e luogo); in cima, dove non c'e' ancora una sezione, "Libreria" e il riepilogo. Un filtro attivo si dice sempre,
 * davanti al luogo ("Video · Oslo"): la griglia non mostra tutto, e lo si vede senza aprire il menu. La data porta le sue forme
 * piu' corte (GF-2): sul telefono stretto, con quattro tasti nella capsula, l'etichetta mostra la prima che entra.
 */
@Composable
private fun libraryLabel(state: LibraryTabState, section: MediaGridSection?): ChromeLabelText {
  val grid = state.grid
  // Wave A1: la selezione si legge solo in selezione; fuori, un tocco che la svuota non ricompone la riga in alto.
  val selected = if (grid.selecting) grid.selection.selected.collectAsState().value else null
  val filter = if (state.filter == LibraryFilter.ALL) null else filterLabel(state.filter)
  return when {
    selected != null && selected.isEmpty -> ChromeLabelText(stringResource(R.string.library_select_items), null)
    selected != null -> ChromeLabelText(countText(R.plurals.selection_count, selected.size), null)
    section != null -> ChromeLabelText(section.title, listOfNotNull(filter, section.place).joinToString(" · ").ifEmpty { null }, section.shorterTitles)
    else -> {
      val total = state.photoCount + state.videoCount
      val summary = if (total > 0) photoVideoSummary(state.photoCount, state.videoCount) else null
      // GF-22: il riepilogo si mostra intero o non si mostra («1.817 foto, 18…» a 360 dp con quattro tasti non si legge): prima la forma intera, poi il totale
      // («2.000 elementi», con il plurale giusto), poi il solo filtro (un filtro attivo si dice sempre) e, se nemmeno questo entra, niente seconda riga.
      val shorter = if (summary == null) null else listOfNotNull(listOfNotNull(filter, countText(R.plurals.collection_count, total)).joinToString(" · "), filter)
      ChromeLabelText(stringResource(R.string.library_title), listOfNotNull(filter, summary).joinToString(" · ").ifEmpty { null }, shorterSubtitles = shorter)
    }
  }
}

/**
 * Dentro la capsula dei comandi: l'attivita' in corso, la nuvola, seleziona, la vista; in selezione solo "Fine". Senza il permesso dei
 * media solo la nuvola. Il ritorno ai recenti sta fuori: va e viene scorrendo, ed e' un tasto a se' che nasce da questa capsula
 * (`detachedCommand` di [GridTopChrome]).
 *
 * B1 della beta: la capsula **non cambia misura di colpo**. L'attivita', la nuvola e "seleziona" compaiono e scompaiono aprendo e
 * chiudendo il loro posto ([GalleryChromeSlot]); entrando e uscendo dalla selezione i comandi diventano "Fine" (e viceversa) in
 * dissolvenza mentre la capsula va dalla larghezza vecchia alla nuova ([GalleryChromeSwap]). Il vetro avvolge i tasti, quindi si
 * muove con loro.
 */
@Composable
private fun LibraryCommandsContent(
  state: LibraryTabState,
  permission: Boolean,
  showSelect: Boolean,
  onOpenSettings: () -> Unit,
  onOpenTransfers: (() -> Unit)?,
  scope: CoroutineScope,
  activity: FluidActivity?,
  showActivity: Boolean,
  showCloud: Boolean,
  cloud: @Composable (Modifier) -> Unit,
) {
  val grid = state.grid
  val lastActivity = rememberLastNonNull(activity)
  GalleryChromeSwap(state = grid.selecting && !permission, compact = { it }) { selecting ->
    if (selecting) {
      GalleryChromeTextButton(label = stringResource(R.string.library_done), onClick = { grid.stopSelecting() }, modifier = Modifier.galleryChromeTag("fine"))
    } else {
      GalleryChromeSlot(visible = showActivity) {
        val current = lastActivity
        if (current != null) {
          // Un'attivita' finita mentre si scorreva ha ancora il suo tasto finche' la griglia non si ferma: porta ai Trasferimenti.
          val openTarget = (if (activity != null) current.onOpen else null) ?: onOpenTransfers
          GalleryChromeIconButton(
            icon = current.icon ?: current.kind.icon,
            contentDescription = stringResource(R.string.library_activity_open_description, current.title),
            onClick = { openTarget?.invoke() },
            enabled = openTarget != null,
            modifier = Modifier.galleryChromeTag("attivita"),
          )
        }
      }
      GalleryChromeSlot(visible = showCloud) { cloud(Modifier.galleryChromeTag("nuvola")) }
      GalleryChromeSlot(visible = showSelect && !permission) {
        GalleryChromeIconButton(
          icon = FluidIcons.CheckCircle,
          contentDescription = stringResource(R.string.library_select),
          onClick = { grid.startSelecting() },
          modifier = Modifier.galleryChromeTag("seleziona"),
        )
      }
      LibraryViewMenu(state, permission, scope, onOpenSettings, onOpenTransfers)
    }
  }
}

/** Il tasto del menu della vista: i tre puntini, o il filtro se un filtro e' attivo. */
@Composable
private fun LibraryViewMenu(state: LibraryTabState, permission: Boolean, scope: CoroutineScope, onOpenSettings: () -> Unit, onOpenTransfers: (() -> Unit)?) {
  val description = stringResource(R.string.library_view_menu)
  val filterActive = !permission && state.filter != LibraryFilter.ALL
  val reducedMotion = LocalFluidMotionPolicy.current.reducedMotion
  // Le voci si fanno solo a menu aperto (dentro il pop-up): qui non si legge il livello, quindi un pinch che attraversa i
  // livelli non ricompone la capsula dei comandi. Le azioni girano nello [scope] della pagina, non in quello del pop-up, che lascia la composizione
  // quando il menu si chiude, e neanche in quello della capsula, che la lascia entrando in selezione: il salto di livello deve arrivare in fondo, o la
  // griglia resta con la scala a meta' e per [MediaGridState.inMotion] non si ferma piu'.
  GalleryChromeMenuAnchor(
    paneTitle = description,
    modifier = Modifier.galleryChromeTag("vista"),
    entries = { libraryMenu(state, permission, onOpenSettings, onOpenTransfers, scope, reducedMotion) },
  ) { open ->
    GalleryChromeIconButton(icon = if (filterActive) FluidIcons.FilterAlt else FluidIcons.MoreHoriz, contentDescription = description, onClick = open)
  }
}

/**
 * Il menu della vista ("Vista", il nome che cercano anche gli scenari di misura): i livelli (scelta 4 dell'utente: nel
 * menu, non sempre in vista), il filtro (D16), lo stile (D4), in debug la Libreria sintetica, i Trasferimenti, le Impostazioni. Si compone
 * dentro il pop-up, a menu aperto; [scope] e' quello di chi posa il menu.
 */
@Composable
private fun libraryMenu(
  state: LibraryTabState,
  permission: Boolean,
  onOpenSettings: () -> Unit,
  onOpenTransfers: (() -> Unit)?,
  scope: CoroutineScope,
  reducedMotion: Boolean,
): List<GalleryMenuEntry> {
  val settings = GalleryMenuEntry.Item(label = stringResource(R.string.library_open_settings), onClick = onOpenSettings, icon = FluidIcons.Settings)
  val transfers = onOpenTransfers?.let { open ->
    GalleryMenuEntry.Item(label = stringResource(R.string.library_open_transfers), onClick = open, icon = FluidIcons.SwapVert)
  }
  if (permission) return listOfNotNull(transfers, settings)
  val grid = state.grid
  val labels = levelLabels()
  val levels = GridLevel.entries.map { level ->
    GalleryFilterOption(labels[level.ordinal], selected = level == grid.level) {
      scope.launch { grid.selectLevel(level, reducedMotion) }
      scope.launch { state.preferences.setLevel(level) }
    }
  }
  val filters = if (state.timeline != null) {
    // Fase 6 (P8, D34): il chip "Documenti" e' fra i filtri rapidi; un catalogo senza il bit `CellFlags.DOCUMENT` mostra lo stato vuoto del filtro.
    QuickFilters
      .map { filter -> GalleryFilterOption(filterLabel(filter), selected = filter == state.filter) { scope.launch { state.chooseFilter(filter) } } }
  } else {
    emptyList()
  }
  val styles = GridStyle.entries.map { style ->
    GalleryFilterOption(
      label = stringResource(if (style == GridStyle.SQUARE) R.string.library_style_square else R.string.library_style_justified),
      selected = style == grid.style,
    ) { scope.launch { state.chooseStyle(style) } }
  }
  // Solo debug: 0 = la Libreria vera del telefono (P11: la sintetica ha un database a parte e si sceglie da qui).
  val sizes = state.debug?.let { hooks ->
    hooks.sizes.map { size ->
      val label = if (size == 0) stringResource(R.string.library_debug_phone) else stringResource(R.string.library_debug_synthetic, GalleryNumbers.format(size))
      GalleryFilterOption(label, selected = size == hooks.current) { hooks.select(size) }
    }
  }.orEmpty()
  // Fase 10 (P4, D16, E-T6): "Apri in una nuova finestra" solo da una finestra estesa o in DeX (la porta dice se si offre); apre la Libreria in una seconda finestra.
  val newWindow = LocalNewWindow.current
  // La finestra dell'app, non quella del pannello: con il viewer affiancato la Libreria e' un pannello stretto e la voce deve restare dov'era (Fase 10, P5).
  val window = rememberAppWindow()
  val openNewWindow = if (newWindow != null && newWindow.isOffered(window)) {
    GalleryMenuEntry.Item(label = stringResource(R.string.library_open_new_window), onClick = newWindow::openLibrary, icon = FluidIcons.OpenInNew)
  } else {
    null
  }
  return galleryFilterMenuEntries(
    groups = listOf(levels, filters, styles, sizes),
    trailing = listOfNotNull(openNewWindow, transfers, settings),
  )
}

@Composable
private fun levelLabels(): List<String> = listOf(
  stringResource(dev.pampa.mycloudgallery.core.designsystem.R.string.level_years),
  stringResource(dev.pampa.mycloudgallery.core.designsystem.R.string.level_months),
  stringResource(dev.pampa.mycloudgallery.core.designsystem.R.string.level_days),
  stringResource(dev.pampa.mycloudgallery.core.designsystem.R.string.level_all),
)

/**
 * La sfumatura del colore della pagina in basso, **dentro** il fondale: dietro la pillola dell'engine, che ha la sua
 * pellicola fissa, garantisce un fondo alle etichette sopra qualunque foto. Al bordo della pillola l'opacita' e' calcolata
 * ([rememberPillVeil]), sotto sale fino al bordo dello schermo.
 */
@Composable
private fun BoxScope.BottomEdgeScrim(bottomPadding: Dp, slotBottom: Dp, pillVeil: Float, lift: (() -> Float)? = null) {
  val height = bottomPadding + BottomFade
  val pillTop = height - slotBottom - ActionBarHeight
  GalleryEdgeScrim(
    color = MaterialTheme.colorScheme.background,
    stops = listOf(0.dp to 0f, pillTop to pillVeil, height to maxOf(pillVeil, BottomVeilAtEdge)),
    // H4: la salita con la tastiera e' una traslazione letta nel disegno (niente misure che cambiano a ogni fotogramma).
    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height)
      .then(if (lift != null) Modifier.graphicsLayer { translationY = -lift() } else Modifier),
  )
}

/**
 * Il velo del colore della pagina dietro la pillola, all'altezza del suo bordo alto: il minimo che porta le etichette della
 * pillola dell'engine (`onSurface` sulla pellicola `floatingTint`) a 4,5:1 piu' il margine misurato sopra il bianco e il
 * nero pieni. Nel tema chiaro e' poco; nel tema scuro, dove la pellicola grigia sopra una foto bianca lasciava le etichette
 * a 3,2:1 (misurato in G1), circa 0,6.
 */
@Composable
private fun rememberPillVeil(): Float {
  val scheme = MaterialTheme.colorScheme
  val film = GlassDefaults.floatingTint().overlay
  return remember(scheme, film) {
    val worst = ContentRange(listOf(GalleryOnPhoto.Content, scheme.scrim))
    GalleryLegibility.minimalUnderlayAlpha(scheme.onSurface, film, scheme.background, worst, GalleryChromeDefaults.MeasuredTarget, MinBottomVeil, MaxBottomVeil)
  }
}

// La sfumatura della pagina in basso, dietro la pillola (l'opacita' al bordo della pillola e' calcolata).
private val BottomFade = 32.dp
// Il minimo al bordo della pillola non e' solo aritmetica: l'etichetta della scheda scelta sta sul pomello, tinto
// d'accento dall'engine, e sopra una foto qualunque scendeva a 3,7:1 con il velo calcolato per le altre (misurato in G1).
private const val MinBottomVeil = 0.55f
private const val MaxBottomVeil = 0.90f
private const val BottomVeilAtEdge = 0.90f

/** Da quante schermate di distanza dai piu' recenti compare "vai a oggi". */
private const val TodayAfterScreens = 2f

/** Sotto quante schermate sparisce di nuovo (l'isteresi di "vai a oggi"). */
private const val TodayHideBelowScreens = 1.5f
