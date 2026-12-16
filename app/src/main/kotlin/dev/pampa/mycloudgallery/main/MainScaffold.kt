package dev.pampa.mycloudgallery.main

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.CloudOff
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.Key
import dev.antigravity.fluidengine.ui.fluid.icons.Language
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.ai.bridge.GallerySearchAskAria
import dev.pampa.mycloudgallery.core.designsystem.chrome.GallerySearchBarDefaults
import dev.pampa.mycloudgallery.core.designsystem.icons.Block
import dev.pampa.mycloudgallery.core.designsystem.icons.GppMaybe
import dev.pampa.mycloudgallery.core.designsystem.icons.SignalWifiOff
import dev.pampa.mycloudgallery.core.designsystem.icons.VpnKeyOff
import dev.pampa.mycloudgallery.core.designsystem.icons.VpnLock
import dev.pampa.mycloudgallery.feature.search.contract.SearchScreenState
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarInlineBehavior
import dev.antigravity.fluidengine.ui.fluid.rememberFluidFloatingTabBarScrollConnection
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassQuality
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassQuality
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.antigravity.fluidengine.ui.theme.LocalRouteMotionSignals
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.common.perf.AvvioTrace
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarButton
import dev.pampa.mycloudgallery.core.designsystem.chrome.GallerySearchBar
import dev.pampa.mycloudgallery.core.designsystem.chrome.GallerySearchCircle
import dev.pampa.mycloudgallery.core.designsystem.chrome.gallerySearchPillAlpha
import dev.pampa.mycloudgallery.core.designsystem.chrome.rememberGallerySearchBarState
import dev.pampa.mycloudgallery.core.designsystem.chrome.rememberGallerySearchLift
import dev.pampa.mycloudgallery.core.designsystem.instant.onFirstDraw
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTab
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTabBar
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTabBarDefaults
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTabBarSlot
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTabBarSlotVisibility
import dev.pampa.mycloudgallery.core.designsystem.chrome.LocalGalleryTabBarSlot
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterEntry
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterNote
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterPill
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterTone
import dev.pampa.mycloudgallery.feature.library.library.LibraryTab
import dev.pampa.mycloudgallery.feature.library.library.LibraryTabState
import dev.pampa.mycloudgallery.feature.library.library.rememberEmptyLibraryTabState
import dev.pampa.mycloudgallery.feature.search.contract.SearchSelection
import dev.pampa.mycloudgallery.feature.search.rememberSearchLine
import dev.pampa.mycloudgallery.feature.search.searchFieldHint
import dev.pampa.mycloudgallery.feature.viewer.ViewerServices
import dev.pampa.mycloudgallery.status.GlobalStatus
import kotlinx.coroutines.launch

/** Cio' che lo scaffold passa alle schede Album e Raccolte: lo spazio della pillola, il fondale da rifrangere, l'indicatore. */
@Immutable
class CollectionsSlot(
  val contentPadding: PaddingValues,
  val backdropOut: (GlassBackdropState) -> Unit,
  val statusHeader: @Composable () -> Unit,
)

/**
 * Lo scaffold della galleria (G2, come in Foto di Apple): le tre schede **Libreria · Album · Raccolte** nella pillola di vetro del design
 * system, il **cerchio di Cerca** accanto alla pillola, l'indicatore di stato globale e l'accesso alle Impostazioni.
 *
 * **Fase 3: la Libreria e' a tutto schermo e il viewer sta sopra la pillola** (docs/fase3-progetto.md §1.4, D12).
 * - La scheda Libreria non usa `FluidScreen`: la griglia e' la sua lista, con la propria chrome di vetro adattivo (G2,
 *   docs/grafica-progetto.md §12) e lo stato della rete e del NAS in fondo. La pillola si ripiega scorrendo la Libreria. Gli Album
 *   ([albums], `AlbumsTabHost`) e le Raccolte ([collections], P10) sono pagine `FluidScreen` (le Raccolte, sul tablet, due colonne).
 * - **Cerca** (H4 della fase H, 11/11: «stile ricerca in app Apple») non e' una pagina: toccato il cerchio accanto alla pillola, il cerchio **si
 *   allarga di lato** nella barra di ricerca ([search]) mentre la pillola esce nello stesso movimento, il campo prende il fuoco e la barra **sale con
 *   la tastiera**. Dietro resta la Libreria (anche partendo da Album o Raccolte): in alto la barra dei tre suggerimenti prende il posto dei pezzi di
 *   vetro, e scrivendo i risultati prendono il posto della griglia. Indietro o la X chiudono in un passo: la barra torna cerchio, la pillola rientra,
 *   la scheda di partenza e' dov'era. Non e' una rotta: vale uguale sul tablet e con la pillola ripiegata.
 * - La pillola e' **una sola** e sta fuori dalle schede, cosi' la lente che scivola sotto la scheda scelta non si
 *   ricrea passando dalla Libreria alle altre. Il fondale che rifrange arriva dalla scheda in primo piano.
 * - **In selezione la barra delle azioni prende il posto della pillola** (B3 della fase grafica): la pillola e il cerchio escono come la
 *   capsula `ReplacingTabBar` dell'engine e la barra entra nello stesso posto. Vale per la Libreria e per ogni griglia dentro una scheda (il
 *   pannello delle Raccolte sul tablet), che lo chiede con `TakeGalleryTabBarSlot`.
 * - Il viewer (`ViewerOverlay`) e' una sovrapposizione: lo ospita [GalleryRoot] sopra la navigazione (con l'host dei
 *   pop-up); senza (i test della sola scheda) lo scaffold ne ospita uno suo. Toccare di nuovo "Libreria" riporta in
 *   fondo, sui piu' recenti (D1).
 *
 * @param libraryState cio' che la Libreria mostra: dal `LibraryViewModel` (grafo vero, P11); nei test i fake.
 * @param libraryViewer i servizi del viewer per la Libreria (dettagli, azioni, intent); null = solo i pixel dello stato.
 * @param collections la scheda Raccolte; null = una pagina vuota con il titolo (solo le prove che non guardano le schede: gli screenshot passano
 *   dallo scaffold delle prove, `GalleryScaffold`, con le schede vere; in produzione `AppNavHost` le passa sempre).
 * @param albums la scheda Album (`AlbumsTabHost`); null = una pagina vuota con il titolo.
 * @param search la ricerca dentro la Libreria; null = il cerchio apre la barra, ma senza suggerimenti ne' risultati (le prove che non la guardano).
 * @param searchOpen la ricerca e' aperta sopra [selectedTab]; [onOpenSearch] e [onCloseSearch] la aprono (il cerchio, "Trova simili") e la chiudono
 *   (Indietro, la X). [searchFocus]: aperta dal cerchio il campo prende il fuoco e la tastiera sale; [onSearchFocused] consuma la richiesta.
 *
 * Una navigazione sola su ogni formato (telefono e tablet): lo spazio in piu' del tablet si usa dentro le pagine.
 */
@Composable
fun MainScaffold(
  status: GlobalStatus,
  selectedTab: GalleryTab,
  onSelectTab: (GalleryTab) -> Unit,
  onStatusClick: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenTransfers: (() -> Unit)? = null,
  onBackupStatusClick: () -> Unit = {},
  /** Pacchetto X: la riga dell'analisi nella nuvola porta alla pagina "Analisi delle foto". */
  onAnalysisStatusClick: () -> Unit = {},
  // NA-9: la capsula del NAS apre i suoi dettagli (la Diagnostica), non l'azione della rete (WireGuard, la password).
  onNasStatusClick: () -> Unit = onStatusClick,
  /** 08/12/2026 (feedback di Alessio): «Sblocca e riavvia» sotto «Lavori fermi» nella nuvola apre subito lo sblocco; null = la Diagnostica. */
  onNasUnfreezeClick: (() -> Unit)? = null,
  libraryState: LibraryTabState = rememberEmptyLibraryTabState(),
  libraryViewer: ViewerServices? = null,
  collections: (@Composable (CollectionsSlot) -> Unit)? = null,
  /** G2: la scheda Album (`AlbumsTabHost`); null = una pagina vuota (le prove senza le schede). */
  albums: (@Composable (CollectionsSlot) -> Unit)? = null,
  /** H4: la ricerca dentro la Libreria (la barra in basso, i suggerimenti in alto, i risultati al posto della griglia). */
  search: ScaffoldSearch? = null,
  searchOpen: Boolean = false,
  onOpenSearch: () -> Unit = {},
  onCloseSearch: () -> Unit = {},
  searchFocus: Boolean = false,
  onSearchFocused: () -> Unit = {},
) {
  // HR: osserviamo solo inizio/fine dello scorrimento, compresa l'inerzia, senza ricomporre la griglia.
  val workLease = remember { dev.pampa.mycloudgallery.work.UiWorkActivity.budget.lease() }
  LaunchedEffect(libraryState.grid, workLease) {
    androidx.compose.runtime.snapshotFlow { libraryState.grid.listState.isScrollInProgress }.collect { workLease.set(it) }
  }
  LaunchedEffect(selectedTab, searchOpen) { dev.pampa.mycloudgallery.work.UiWorkActivity.budget.interacted() }
  DisposableEffect(workLease) { onDispose { workLease.close() } }
  // Wave B1 (R38): ogni scheda consegna il suo fondale nel **suo** posto ([TabBackdrops]); la pillola, la barra di ricerca, Aria e le notifiche della radice
  // rifrangono solo quello della scheda in vista. Le schede restano vive dentro `FluidTabPages`: una nascosta e' composta ma non contende il fondale.
  val tabBackdrops = remember { TabBackdrops() }
  val rootViewer = LocalViewerHost.current
  val ownViewer = if (rootViewer == null) remember { ViewerHostState(null) } else null
  val viewer = rootViewer ?: checkNotNull(ownViewer)
  val scope = rememberCoroutineScope()
  // Fase 10 (P5, D13 (5)): "Affianca" si ricorda per profilo (le preferenze della Libreria stanno nei dati del profilo): il viewer la legge dall'ospite. Il viewer affiancato non
  // sopravvive a una scheda diversa dalla Libreria (ne' a Cerca, che la copre) ne' all'uscita da questa pagina (impostazioni, altre rotte): il suo posto e' accanto alla griglia.
  val dockPreference by libraryState.preferences.viewerDocked.collectAsState()
  LaunchedEffect(viewer, dockPreference) { viewer.dockChoice = dockPreference }
  SideEffect { viewer.saveDockChoice = { docked -> scope.launch { libraryState.preferences.setViewerDocked(docked) } } }
  LaunchedEffect(selectedTab, searchOpen) { if ((selectedTab != GalleryTab.Library || searchOpen) && viewer.docked) viewer.close() }
  DisposableEffect(viewer) { onDispose { if (viewer.docked) viewer.close() } }
  // La piega della pillola allo scorrimento (G2, scelta 5 dell'utente): la Libreria attacca la connessione alla griglia. In
  // una griglia che si apre in fondo, "verso i piu' vecchi" e' il dito che scende: la pillola si ripiega li'
  // (`OnScrollUp`) e torna tornando verso i recenti.
  val tabBarScroll = rememberFluidFloatingTabBarScrollConnection(inlineBehavior = FluidFloatingTabBarInlineBehavior.OnScrollUp)
  LaunchedEffect(selectedTab, searchOpen) { tabBarScroll.expand() }
  // Con la ricerca aperta Indietro la chiude e torna alla scheda di prima (registrato prima delle schede: i loro BackHandler, come la selezione, vincono).
  BackHandler(enabled = searchOpen) { onCloseSearch() }
  // H4: con la tastiera su, Indietro chiude la ricerca in un passo solo (non prima la tastiera e poi la ricerca).
  SearchImeBack(enabled = searchOpen) { onCloseSearch() }
  // Prova sull'S25 (12/11): con la ricerca aperta la finestra non scorre per la tastiera (la barra sale gia' da sola con gli inset).
  SearchKeepsWindowStill(enabled = searchOpen)

  // Il posto della pillola (B3): lo prende chi, dentro una scheda, mostra la barra delle azioni di una selezione. Wave B1: un posto per scheda, e conta solo
  // quello della scheda in vista: una scheda nascosta (viva in `FluidTabPages`) con una selezione aperta non toglie la pillola alle altre.
  val tabBarSlots = remember { GalleryTab.entries.associateWith { GalleryTabBarSlot() } }
  val navigationBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  // H4: con la ricerca aperta dietro c'e' sempre la Libreria, da qualunque scheda si sia partiti.
  val shownTab = if (searchOpen) GalleryTab.Library else selectedTab
  val tabBarSlot = tabBarSlots.getValue(shownTab)
  val backdrop = tabBackdrops[shownTab]
  val selecting = shownTab == GalleryTab.Library && libraryState.selectionActive
  // Lo spazio della pillola, che sta sopra la barra di navigazione; in selezione la pillola non c'e' e la barra delle
  // azioni prende il suo posto.
  // Pacchetto U, giro 2 (UU2-4): mentre l'avviso dell'aggiornamento sta sopra la pillola, il fondo della Libreria cresce della sua altezza misurata: le
  // foto piu' recenti e il conteggio («1.817 foto, 183 video») salgono sopra la scheda invece di finirci sotto. Sparita la scheda, il fondo torna com'era.
  // Chi e' in fondo e non ha trascinato la griglia resta in fondo da solo (la griglia si riancora quando cambia lo spazio sullo schermo, `MediaGrid`);
  // chi ha trascinato resta dov'e', come per la pillola.
  val notice = LocalTabBarNotice.current
  val noticeShown = notice != null && !searchOpen && !selecting && !tabBarSlot.taken
  val noticeLift = remember { NoticeLift() }
  val lift = if (noticeShown) noticeLift.height else 0.dp
  val pillPadding = PaddingValues(
    bottom = navigationBottom + lift +
      if (selecting) FluidFloatingTabBarDefaults.BottomMargin - FluidFloatingTabBarDefaults.Spacing else GalleryTabBarDefaults.ContentInset,
  )
  val services = libraryViewer ?: remember(libraryState) {
    ViewerServices(
      images = libraryState.viewerImages,
      thumbnails = libraryState.grid.loader,
      placeholders = libraryState.grid.placeholders,
      places = libraryState.grid.placeNames,
    )
  }
  // Ricordato: lo scaffold si ricompone quando entra o esce una selezione (la pillola), e le schede non devono ricomporsi con lui. Uno per scheda: Album e
  // Raccolte consegnano il fondale ciascuna nel suo posto.
  val statusHeader: @Composable () -> Unit = remember(status, onStatusClick) {
    // Lo stesso stato della rete, nello stesso linguaggio, come prima riga dell'elenco (G2). I1 (fase I): un segno solo, la capsula; il resto della
    // frase lo dice TalkBack e lo mostra la pagina che si apre toccandola.
    { NetworkStatusEntry(status = status, onClick = onStatusClick, alignment = Alignment.Start, compact = true) }
  }
  val albumsSlot = remember(statusHeader) {
    CollectionsSlot(PaddingValues(bottom = GalleryTabBarDefaults.ContentInset), tabBackdrops.out(GalleryTab.Albums), statusHeader)
  }
  val collectionsSlot = remember(statusHeader) {
    CollectionsSlot(PaddingValues(bottom = GalleryTabBarDefaults.ContentInset), tabBackdrops.out(GalleryTab.Collections), statusHeader)
  }

  // H4: la barra di ricerca. E' composta mentre la ricerca e' aperta e mentre torna cerchio; la pillola esce mentre la barra si apre e se ne va del tutto a
  // barra aperta (non resta sotto a prendere i tocchi), e rientra mentre la barra si richiude. Lo stesso passo per tutte e due (`FluidMotion.standard`).
  val reduced = LocalFluidMotionPolicy.current.reducedMotion
  val searchCircle = remember { GallerySearchCircle() }
  val searchBar = rememberGallerySearchBarState()
  val searchLift = rememberGallerySearchLift()
  var barAlive by remember { mutableStateOf(searchOpen) }
  SideEffect { if (searchOpen && !barAlive) barAlive = true }
  val pillProgress = animateFloatAsState(
    targetValue = if (searchOpen) 1f else 0f,
    animationSpec = if (reduced) snap() else FluidMotion.standard(),
    label = "pillola e ricerca",
  )
  val pillGone by remember { derivedStateOf { pillProgress.value >= 1f } }
  val focusManager = LocalFocusManager.current
  var searchFocused by remember { mutableStateOf(false) }
  // Il campo lascia il fuoco (e la tastiera scende) quando si entra in selezione e quando si apre il viewer: non resta sopra la barra delle azioni o la foto.
  LaunchedEffect(selecting, searchOpen) { if (selecting && searchOpen) focusManager.clearFocus() }
  LaunchedEffect(viewer, searchOpen) {
    if (searchOpen) snapshotFlow { viewer.request != null }.collect { opened -> if (opened) focusManager.clearFocus() }
  }
  val openSelection = remember(libraryState) {
    SearchSelection(model = libraryState.grid.selection, selecting = { libraryState.grid.selecting }, begin = { libraryState.grid.startSelecting() })
  }
  val searchOpenState = rememberUpdatedState(searchOpen)
  val libraryLayer = remember(search, openSelection, searchLift) {
    search?.let { s ->
      ScaffoldLibrarySearch(
        search = s,
        open = searchOpenState,
        selection = openSelection,
        lift = searchLift,
        onOpen = { view, media, anchor ->
          focusManager.clearFocus()
          s.onResultOpened()
          s.actions.openResults(view, media, anchor)
        },
        onUserScroll = { if (searchFocused) focusManager.clearFocus() },
      )
    }
  }

  // Wave A1 (P0.1): qualita' dinamica del vetro condivisa fra le schede (LibraryTab/Albums/Collections) e la GalleryTabBar flottante. Wave B1: quella della radice
  // se c'e', altrimenti una dello scaffold, sempre ricordata (la struttura della composizione non cambia se la radice cambia idea) e col tetto del movimento fra
  // pagine, come in `FluidScreen` e nelle griglie (`ProvideGridGlass`).
  val routeSignals by rememberUpdatedState(LocalRouteMotionSignals.current)
  val ownGlassQuality = rememberFluidGlassQuality { routeSignals.glassQuality }
  val glassQuality = LocalFluidGlassQuality.current ?: ownGlassQuality
  // Wave B1: il fondale della scheda in vista va anche alle notifiche della radice (`GalleryRoot`), solo mentre lo scaffold e' davanti.
  PublishChromeBackdrop(backdrop)
  CompositionLocalProvider(LocalFluidGlassQuality provides glassQuality) {
  Box(modifier = Modifier.fillMaxSize()) {
    // GF-7 (K3a) e Wave B1 (R38, «Spazialita' e schede senza fermo»): le schede restano **vive** in `FluidTabPages`. Prima ogni cambio di scheda
    // ricomponeva la pagina da zero (`SaveableStateProvider` + `when`): 100-190 ms senza disegnare. Ora una scheda visitata resta composta con il suo
    // stato, le sue liste e la posizione: tornarci non la ricostruisce, e la pagina cambia in un fotogramma insieme al vetro che la rifrange. Una scheda
    // nascosta e' misurata ma non posata (non disegna, non prende tocchi, e' fuori da TalkBack, il suo ciclo di vita resta a `CREATED`, non e' davanti:
    // `LocalFluidRouteFront`), non consegna il fondale alla pillola ([TabBackdrops]) e la sua griglia non tiene la finestra delle miniature (`MediaGrid`).
    // Lo stato salvabile di ogni scheda sopravvive anche alla ricreazione dell'attivita' (la chiave enum si salva per nome, R10-A).
    FluidTabPages(selected = shownTab, modifier = Modifier.fillMaxSize()) { tab ->
      CompositionLocalProvider(LocalGalleryTabBarSlot provides tabBarSlots.getValue(tab)) {
        when {
          tab == GalleryTab.Library -> LibraryTab(
            contentPadding = pillPadding,
            backdropOut = tabBackdrops.out(GalleryTab.Library),
            onOpenViewer = { viewer.open(it, services, fromLibrary = true) },
            onOpenSettings = onOpenSettings,
            onOpenTransfers = onOpenTransfers,
            // B2 (beta): la rete non e' piu' una voce in fondo alla Libreria, e' uno degli stati della nuvola in alto (LibraryCloudNetwork.kt).
            network = libraryNetworkOf(status),
            onNetworkClick = onStatusClick,
            state = libraryState,
            tabBarScroll = tabBarScroll,
            // I dettagli del NAS stanno in Diagnostica, come quelli della rete; i lavori fermi si sbloccano da qui in un tocco (08/12/2026).
            onNasStatusClick = onNasStatusClick,
            onNasUnfreezeClick = onNasUnfreezeClick,
            // Fase 5A (D16): la terza voce del piede apre la pagina Backup.
            onBackupStatusClick = onBackupStatusClick,
            onAnalysisStatusClick = onAnalysisStatusClick,
            // H4: la ricerca dentro la Libreria (i suggerimenti in alto, i risultati al posto della griglia).
            search = libraryLayer,
          )
          tab == GalleryTab.Albums && albums != null -> albums(albumsSlot)
          tab == GalleryTab.Collections && collections != null -> collections(collectionsSlot)
          else -> EmptyTab(
            title = stringResource(tab.label),
            status = status,
            onStatusClick = onStatusClick,
            onOpenSettings = onOpenSettings,
            backdropOut = tabBackdrops.out(tab),
          )
        }
      }
    }

    // La pillola e il cerchio di Cerca; in selezione escono e la barra delle azioni entra nello stesso posto (stessa animazione, quella della
    // capsula `ReplacingTabBar` dell'engine). H4: mentre la barra di ricerca si apre la pillola sfuma e sparisce. Wave B1: solo l'alfa, mai una scala
    // sull'antenato del vetro (`regole.md`: un layer scalato sopra un vetro ne scala anche il fondale campionato, e la rifrazione «scivola»).
    if (!searchOpen || !pillGone) {
      GalleryTabBarSlotVisibility(visible = !selecting && !tabBarSlot.taken, modifier = Modifier.align(Alignment.BottomCenter)) {
        GalleryTabBar(
          selected = selectedTab,
          onSelect = onSelectTab,
          backdrop = backdrop,
          onReselect = { tab -> if (tab == GalleryTab.Library) scope.launch { libraryState.grid.scrollToNewest() } },
          scrollConnection = tabBarScroll,
          onOpenSearch = onOpenSearch,
          searchCircle = searchCircle,
          modifier = Modifier.graphicsLayer {
            val p = pillProgress.value
            if (p > 0f) alpha = gallerySearchPillAlpha(p)
          },
        )
      }
    }

    // H4: la barra di ricerca nel posto della pillola (in selezione esce e la barra delle azioni prende il posto, come per la pillola).
    if (searchOpen || barAlive) {
      GalleryTabBarSlotVisibility(visible = !selecting && !tabBarSlot.taken, modifier = Modifier.align(Alignment.BottomCenter)) {
        val line = search?.let { rememberSearchLine(it.source, it.thumbnails) }
        GallerySearchBar(
          open = searchOpen,
          query = search?.source?.query.orEmpty(),
          onQueryChange = { search?.handlers?.onQueryChange(it) },
          onClose = onCloseSearch,
          onSearch = { search?.handlers?.onSubmit() },
          onCollapsed = { barAlive = false },
          lift = searchLift,
          circle = searchCircle,
          state = searchBar,
          backdrop = backdrop,
          placeholder = searchFieldHint(),
          focus = searchFocus,
          onFocused = onSearchFocused,
          onFocusChanged = { searchFocused = it },
          line = line?.spec,
          onLineClick = line?.action?.let { action -> { search?.runLine(action) } },
          lineActionLabel = line?.actionLabel,
          // Avvio istantaneo: l'apertura di Cerca si chiude al primo fotogramma della barra.
          modifier = Modifier.onFirstDraw { AvvioTrace.pageDrawn(AvvioTrace.PAGE_SEARCH) },
        )
      }
    }

    // Fase 5B (R35): con dei risultati di ricerca, la goccia di «Chiedi ad Aria» a destra sopra la barra (e sopra la riga), che sale con la tastiera come la barra.
    // Offre ad Aria i primi risultati (passeranno dai Nascosti prima di uscire); spenta, non nascosta, quando PampAI manca o va aggiornata.
    val aria = GalleryAiBridgePorts.askAria
    if (searchOpen && aria != null && search != null && !selecting) {
      GallerySearchAskAria(
        aria = aria,
        query = search.source.query,
        results = (search.source.state as? SearchScreenState.Results)?.confident,
        backdrop = backdrop,
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .offset { IntOffset(0, -searchLift.px()) }
          .padding(end = AskAriaSideMargin, bottom = navigationBottom + GallerySearchBarDefaults.ContentInset + GallerySearchBarDefaults.LineInset + AskAriaGap),
      )
    }

    // Pacchetto U (UU-5): l'avviso dell'aggiornamento appoggiato sopra la pillola, solo quando la pillola c'e'. Il visore della radice gli sta sopra.
    // La sua altezza (0 quando non c'e' niente da dire) alza il fondo della Libreria (UU2-4).
    if (notice != null && noticeShown) {
      val density = LocalDensity.current
      notice(
        Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = navigationBottom + GalleryTabBarDefaults.ContentInset)
          .onSizeChanged { size -> noticeLift.height = with(density) { size.height.toDp() } },
      )
    }

    if (ownViewer != null) ViewerLayer(ownViewer)
  }
  }
}

/**
 * Lo stato della rete: la frase dell'indicatore globale ([GlobalStatus]) come voce di stato (`GalleryFooterEntry`): nel
 * piede della Libreria sopra quella del NAS, in cima alle Raccolte e alle altre schede, con un glifo per stato. Le coppie
 * di colori sono quelle verificate su ogni accento (`GalleryFooterStatusTest`): il `FluidStatusBadge` dell'engine, che
 * c'era prima, nel tono di avviso del tema chiaro tiene il testo a 3,5:1 (G2, misurato).
 * Una frase con il punto ("Rete non riconosciuta ·
 * nessuna connessione al NAS") va in capsula la prima parte e sotto il resto, cosi' la capsula non si tronca; TalkBack
 * dice la frase intera. Il tono non e' l'unico segnale: ogni stato ha la sua frase e il suo glifo. Toccandola si apre
 * cio' che [GlobalStatus.action] dice.
 */
@Composable
private fun NetworkStatusEntry(status: GlobalStatus, onClick: () -> Unit, alignment: Alignment.Horizontal = Alignment.CenterHorizontally, compact: Boolean = false) {
  val tone = when (status.tone) {
    FluidTone.Success, FluidTone.Primary -> GalleryFooterTone.Calm
    FluidTone.Info -> GalleryFooterTone.Working
    FluidTone.Neutral -> GalleryFooterTone.Waiting
    FluidTone.Warning -> GalleryFooterTone.Attention
    FluidTone.Danger -> GalleryFooterTone.Alarm
  }
  val glyph = when (status) {
    GlobalStatus.HOME_CONNECTED -> FluidIcons.Filled.CheckCircle
    GlobalStatus.HOME_IDLE -> FluidIcons.Home
    GlobalStatus.AWAY_VPN_WIFI, GlobalStatus.AWAY_VPN_MOBILE, GlobalStatus.FOREIGN_VPN -> FluidIcons.VpnLock
    GlobalStatus.ROAMING -> FluidIcons.Language
    GlobalStatus.VPN_OFF -> FluidIcons.VpnKeyOff
    GlobalStatus.UNTRUSTED -> FluidIcons.GppMaybe
    GlobalStatus.WAKING_NAS -> null
    GlobalStatus.NAS_UNREACHABLE -> FluidIcons.CloudOff
    GlobalStatus.LOCAL_NETWORK_BLOCKED -> FluidIcons.Block
    GlobalStatus.NEEDS_PASSWORD -> FluidIcons.Key
    GlobalStatus.OFFLINE -> FluidIcons.SignalWifiOff
  }
  val sentence = stringResource(status.label)
  val head = sentence.substringBefore(StatusSeparator).trim()
  val rest = sentence.substringAfter(StatusSeparator, missingDelimiterValue = "").trim().ifEmpty { null }
  val note = GalleryFooterNote(
    tone = tone,
    label = head,
    glyph = glyph,
    detail = rest?.replaceFirstChar { it.titlecase() },
    busy = status == GlobalStatus.WAKING_NAS,
    description = sentence,
  )
  // I1: in cima alle Raccolte lo stato e' un segno, non due righe: la capsula sola (la sua descrizione e' la frase intera).
  if (compact) {
    GalleryFooterPill(note = note, onClick = onClick)
  } else {
    GalleryFooterEntry(note = note, onClick = onClick, alignment = alignment)
  }
}

/**
 * La pagina di una scheda che lo scaffold non ha ricevuto (solo nelle prove che non passano le schede vere): il titolo, la riga della rete e
 * nient'altro. In produzione non si vede mai: `AppNavHost` passa sempre Raccolte, Album e Cerca. Z1 (10/11): prima diceva "… arriveranno qui".
 */
@Composable
private fun EmptyTab(
  title: String,
  status: GlobalStatus,
  onStatusClick: () -> Unit,
  onOpenSettings: () -> Unit,
  backdropOut: (GlassBackdropState) -> Unit,
) {
  val settingsLabel = stringResource(R.string.main_open_settings)
  FluidScreen(
    title = title,
    toolbar = {
      button(
        id = "settings",
        icon = FluidIcons.Settings,
        label = settingsLabel,
        onClick = onOpenSettings,
      )
    },
    extraBottomPadding = GalleryTabBarDefaults.ContentInset,
    // La pillola non e' qui dentro (e' una sola per tutte le schede): questa pagina le consegna solo il suo fondale.
    overlay = { pageBackdrop -> SideEffect { backdropOut(pageBackdrop) } },
  ) {
    item(key = "status") { NetworkStatusEntry(status = status, onClick = onStatusClick, alignment = Alignment.Start) }
  }
}

/** Il punto in mezzo delle frasi dell'indicatore globale: prima la cosa, poi la conseguenza. */
private const val StatusSeparator = " · "

/**
 * Wave B1: pubblica il fondale della scheda in vista per le notifiche della radice ([LocalGalleryChromeBackdrop]), solo mentre lo scaffold e' davanti
 * (`LocalFluidRouteFront`): coperto da un'altra rotta, la notifica torna alla superficie dipinta invece di campionare un fondale che non si disegna.
 */
@Composable
private fun PublishChromeBackdrop(backdrop: GlassBackdropState?) {
  val slot = LocalGalleryChromeBackdrop.current ?: return
  val front by LocalFluidRouteFront.current
  val published = if (front) backdrop else null
  SideEffect { slot.offer(published) }
  DisposableEffect(slot) { onDispose { slot.offer(null) } }
}

/** Fase 5B (R35): la goccia di Aria nella ricerca sta a 16 dp dal bordo e 8 dp sopra la riga della barra. */
private val AskAriaSideMargin = 16.dp
private val AskAriaGap = 8.dp
