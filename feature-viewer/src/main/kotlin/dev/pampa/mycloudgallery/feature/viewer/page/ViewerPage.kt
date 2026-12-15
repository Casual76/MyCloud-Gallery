package dev.pampa.mycloudgallery.feature.viewer.page

import dev.pampa.mycloudgallery.feature.viewer.gesture.ViewerGestureArbiter
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.viewer.FluidViewerContent
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryOnPhoto
import dev.pampa.mycloudgallery.core.imaging.contract.AnimatedSpec
import dev.pampa.mycloudgallery.core.imaging.contract.ImageFailure
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ZoomSpec
import dev.pampa.mycloudgallery.core.imaging.viewer.OriginalFetch
import dev.pampa.mycloudgallery.core.imaging.viewer.ViewerPageImages
import dev.pampa.mycloudgallery.core.imaging.viewer.ViewerPageRole
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.ThumbHash
import dev.pampa.mycloudgallery.feature.viewer.OriginalProgress
import dev.pampa.mycloudgallery.feature.viewer.PageImage
import dev.pampa.mycloudgallery.feature.viewer.PageLoadKey
import dev.pampa.mycloudgallery.feature.viewer.ViewerServices
import dev.pampa.mycloudgallery.feature.viewer.ViewerState
import dev.pampa.mycloudgallery.feature.viewer.R
import dev.pampa.mycloudgallery.feature.viewer.cutout.CutoutController
import dev.pampa.mycloudgallery.feature.viewer.cutout.CutoutOverlay
import dev.pampa.mycloudgallery.feature.viewer.gesture.onTouchDown
import dev.pampa.mycloudgallery.feature.viewer.gesture.touchMovement
import dev.pampa.mycloudgallery.feature.viewer.gesture.viewerLongPress
import dev.pampa.mycloudgallery.core.designsystem.adaptive.DragPointer
import dev.pampa.mycloudgallery.core.designsystem.adaptive.DragSubject
import dev.pampa.mycloudgallery.core.designsystem.adaptive.mediaDragSource
import dev.pampa.mycloudgallery.core.library.contract.DragOrigin
import dev.pampa.mycloudgallery.feature.viewer.livetext.LiveTextController
import dev.pampa.mycloudgallery.feature.viewer.livetext.LiveTextOverlay
import dev.pampa.mycloudgallery.feature.viewer.video.ViewerPlayback
import dev.pampa.mycloudgallery.feature.viewer.video.ViewerPlayer
import dev.pampa.mycloudgallery.feature.viewer.video.collectSurfaceFacts
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import me.saket.telephoto.subsamplingimage.SubSamplingImage
import me.saket.telephoto.subsamplingimage.SubSamplingImageErrorReporter
import me.saket.telephoto.subsamplingimage.SubSamplingImageSource
import me.saket.telephoto.subsamplingimage.rememberSubSamplingImageState
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow

/** Cio' che serve a disegnare una pagina del pager e che non cambia mentre la si guarda. */
@Immutable
internal class PageSpec(
  val id: MediaId,
  /** Dove stanno i byte, o null se adesso non c'e' una copia leggibile (E-P22): la pagina mostra il segnaposto. */
  val ref: MediaRef?,
  val kind: MediaKind,
  /** Larghezza/altezza dall'indice, gia' orientata; 0 se non nota. */
  val aspect: Float,
  val description: String,
  val thumbHash: ThumbHash?,
  val thumbKey: ThumbKey,
)

/**
 * Una pagina del viewer: la foto, il video, la motion photo o l'immagine animata di un elemento.
 *
 * **Come arriva l'immagine, senza salti** (E-V1): la bitmap della miniatura (`peek`, la stessa della cella) o il
 * segnaposto sfocato sono gia' li' al primo fotogramma; poi l'anteprima della sorgente; poi la versione nitida alla
 * taglia dello schermo; poi, per la sola pagina corrente e solo dove i tasselli sono possibili, i tasselli
 * (telephoto) che ricevono la nitida come anteprima. Tutte e quattro occupano **lo stesso rettangolo** (la proporzione
 * e' una sola): chi sostituisce chi non sposta niente.
 *
 * **Carica solo se serve** ([loadActive]): la pagina corrente e le due vicine. Una pagina che scorre via in un fling
 * non avvia nessuna decodifica, e una che esce dalla finestra annulla la sua (E-V5).
 *
 * **Cantiere 5A (Wave 2A).** La pagina corrente ([loadPriority]) passa davanti alle vicine nel cancello delle decodifiche; una pagina che ha gia' la
 * nitida di questo caricamento (stesso schermo, stessi "Riprova") non la ridecodifica quando torna vicina; una vicina del NAS non scarica l'originale
 * ([ViewerPageRole.NEIGHBOR]); l'originale del NAS arrivato con lo zoom rifa solo le misure e i tasselli, non tutto il caricamento; i tasselli non
 * si aprono scorrendo: si accendono quando la pagina corrente resta ferma a 1x ([ZoomableMediaState.TilesSettleMillis]).
 *
 * **Wave 3 (Cantiere 8, MG-07).** Mentre la nitida di un media del NAS arriva dalla rete, sopra la foto c'e' la consegna animata dell'engine
 * ([ViewerDeliveryEffect]): il rumore coi colori della foto che si scioglie, con la capsula dell'avanzamento sul bordo inferiore.
 *
 * **Foto in movimento** (D50, D51): il video sta SOTTO la foto, che si toglie solo al primo fotogramma (niente lampo nero) e torna con
 * una dissolvenza alla fine. La pressione lunga non lo avvia piu' (D45): lo avviano l'animazione d'apertura, il badge "Movimento" e
 * l'azione di TalkBack ([onPlayMotion]); un tocco sulla pagina ferma subito l'animazione ([onMotionTouch]).
 *
 * @param isCurrent la pagina assestata: l'unica con i gesti dello zoom, i tasselli e il video.
 * @param loadPriority la pagina verso cui il pager sta andando (Cantiere 5A): prima nelle decodifiche, e per un media del NAS l'unica che legge
 *   l'originale dalla rete. Di serie [isCurrent].
 * @param onPlayMotion il video intero della foto in movimento (azione di TalkBack); null = la pagina non ne ha una da proporre.
 * @param liveText il testo dal vivo (Fase 6, P12, D43, D45): l'arbitro della pressione prolungata su questa pagina (testo o ritaglio),
 *   la selezione disegnata sopra la foto e l'azione di TalkBack "Testo nella foto". Null = la pagina non li ha.
 * @param cutout il ritaglio del soggetto (Fase 6, P13, D44, D45, D46): il soggetto staccato disegnato sopra la foto, il tocco che lo chiude e l'azione di
 *   TalkBack "Ritaglia il soggetto". Null = la pagina non lo ha.
 */
@Composable
internal fun ViewerPage(
  spec: PageSpec,
  screen: IntSize,
  loadActive: Boolean,
  isCurrent: Boolean,
  state: ViewerState,
  services: ViewerServices,
  playback: ViewerPlayback,
  onTap: () -> Unit,
  onMotionTouch: () -> Unit,
  modifier: Modifier = Modifier,
  onPlayMotion: (() -> Unit)? = null,
  liveText: LiveTextController? = null,
  cutout: CutoutController? = null,
  /** Fase 10 (P6, D20): la foto si puo' trascinare verso un'altra app. Falso dai Nascosti (`ViewerRequest.secure`, E-T18) e di serie. */
  dragEnabled: Boolean = false,
  /**
   * H1: il viewer si chiude sfumando con un video (senza una cella a cui tornare): la superficie del video non sfuma con il layer, quindi la
   * miniatura torna sopra subito, senza dissolvenza, e sfuma lei con il resto.
   */
  exiting: Boolean = false,
  /** Le informazioni stanno nella colonna laterale (la foto accanto e' intera): il doppio tocco ingrandisce anche a colonna aperta. */
  sidePanel: Boolean = false,
  loadPriority: Boolean = isCurrent,
) {
  val id = spec.id
  // Cantiere 5A: lo stato di questa pagina sola (il suo holder nella LRU): l'avanzamento di un'altra pagina non ricompone questa.
  val image = state.images[id] ?: PageImage()
  // Fase 4: "Riprova" rifa il caricamento. Cantiere 5A: l'arrivo dell'originale del NAS no (rifa solo le misure e i tasselli, qui sotto).
  val retry = state.retries[id] ?: 0
  val originalReady = state.originalReady[id] ?: 0
  // Cantiere 5A: per un media del NAS la pagina vicina chiede solo cio' che e' sul telefono; diventata la corrente, chiede anche la rete.
  val role = if (spec.ref is MediaRef.Nas && !loadPriority) ViewerPageRole.NEIGHBOR else ViewerPageRole.CURRENT
  val latestPriority by rememberUpdatedState(loadPriority)

  // Formati grafici estesi (Fase 4 R35: TIFF multipagina, SVG/SVGZ vettoriale, PSD/PSB). Per i formati standard (JPEG, PNG, HEIC, AVIF,
  // WebP, GIF, RAW, video) `isSpecialGraphic` e' falso e non si apre nulla.
  val pageMime = when (val ref = spec.ref) {
    is MediaRef.Phone -> ref.mime
    is MediaRef.Nas -> ref.mime
    else -> null
  }
  val phonePageUri = remember(spec.ref, services.intents) { (spec.ref as? MediaRef.Phone)?.let { services.intents?.uriOf(it) } }
  // Wave A2 (P2-3): un TIFF, SVG o PSD del telefono lo disegna `:engine-viewer-graphics` (qui sotto, [rememberGraphicsDocument]); la nitida della
  // pipeline sarebbe una seconda decodifica dello stesso file, buttata appena il documento si apre. Fino ad allora la pagina mostra la miniatura;
  // se il documento non si apre, la pipeline riparte come per ogni altra foto.
  var graphicsFailed by remember(spec.ref) { mutableStateOf(false) }
  val graphicsOwnsPage = phonePageUri != null && SpecialGraphicFormats.isSpecialGraphic(pageMime) && !graphicsFailed

  LaunchedEffect(id, spec.ref, screen, loadActive, retry, role, graphicsOwnsPage) {
    val ref = spec.ref
    if (ref == null || !loadActive || graphicsOwnsPage || screen.width <= 0 || screen.height <= 0) return@LaunchedEffect
    val key = PageLoadKey(screen, retry)
    // La nitida di questo stesso caricamento c'e' gia' (la pagina torna vicina, diventa la corrente): non si ridecodifica.
    if (state.images[id]?.isSharpFor(key) == true) return@LaunchedEffect
    state.loadGate.withPermit(urgent = { latestPriority }) {
      val images = services.images
      // Wave A2 (P0-3): la miniatura che la griglia ha gia' in memoria (la stessa bitmap della cella, o un'altra taglia dello stesso media) fa da
      // anteprima: per un media del telefono niente seconda `loadThumbnail` al MediaProvider a ogni pagina sfogliata.
      val hint = if (ref is MediaRef.Phone) services.thumbnails.peek(spec.thumbKey) ?: services.thumbnails.peekFallback(spec.thumbKey) else null
      val flow = (images as? ViewerPageImages)?.state(ref, screen, role, hint) ?: images.state(ref, screen)
      flow.collect { next -> state.images.update(id) { it.reduce(next, key) } }
    }
  }

  // Un media del NAS la cui nitida viene dall'HQ della replica: se l'utente ingrandisce si legge l'originale, con
  // l'avanzamento nella nota (D19). Se e' gia' sul telefono (o la nitida viene gia' da lui) non si legge niente.
  val originals = services.originals
  val nasRef = spec.ref as? MediaRef.Nas
  val wantsOriginal = originals != null && nasRef != null && isCurrent && image.sharp != null && spec.kind != MediaKind.VIDEO
  // MG-07: la consegna animata solo per la pagina che legge la nitida dalla rete (le vicine del NAS non scaricano: Cantiere 5A).
  val deliveryActive = nasRef != null && loadActive && role == ViewerPageRole.CURRENT && spec.kind != MediaKind.VIDEO
  val peeked = remember(spec.thumbKey, services.thumbnails) { services.thumbnails.peek(spec.thumbKey) }
  val placeholder = remember(spec.thumbHash, services.placeholders) { spec.thumbHash?.let { services.placeholders.image(it) } }
  val best = image.best ?: peeked
  val facts = rememberPageFacts(spec, services, nasKey = if (nasRef != null) (if (image.sharp != null) 1 else 0) + 2 * originalReady else 0)
  // Wave A2 (P2-1): per HEIC e AVIF la prova dei tasselli si fa quando lo zoom si arma (qui sotto); fino ad allora la nitida.
  var resolvedZoom by remember(spec.ref, facts) { mutableStateOf<ZoomSpec?>(null) }
  val zoomSpec = resolvedZoom ?: facts?.zoom
  val animated = facts?.animated

  // La dimensione dell'originale decide i limiti dello zoom; la proporzione e' una sola per tutte le bitmap della pagina.
  val contentSize = when {
    zoomSpec != null -> Size(zoomSpec.width.toFloat(), zoomSpec.height.toFloat())
    best != null -> Size(best.width.toFloat(), best.height.toFloat())
    spec.aspect > 0f -> Size(spec.aspect * REFERENCE_SIDE, REFERENCE_SIDE)
    else -> Size.Zero
  }
  val drawAspect = when {
    contentSize.width > 0f && contentSize.height > 0f -> contentSize.width / contentSize.height
    else -> spec.aspect
  }
  // Il lettore condiviso: il video di questa pagina (le sue misure decidono lo zoom, H1) e la foto in movimento. Cantiere 5A: senza la posizione,
  // che cambia quattro volte al secondo: la pagina non si ricompone a ogni battito del video.
  val motionUi = playback.collectSurfaceFacts()
  // Lo zoom dei video (H1, D8): con il video che va, il limite e la forma vengono dalle sue misure vere (un 4K si ingrandisce come una foto
  // da 8 MP); prima del primo fotogramma, da quelle della pagina (la miniatura, il catalogo), con la stessa proporzione.
  val videoSize = if (spec.kind == MediaKind.VIDEO && playback.videoFor == spec.id && motionUi.videoWidth > 0 && motionUi.videoHeight > 0) {
    Size(motionUi.videoWidth.toFloat(), motionUi.videoHeight.toFloat())
  } else {
    null
  }
  val zoom = rememberZoomableMediaState(videoSize ?: contentSize, screen)
  // Letti nella composizione solo quando cambiano (non a ogni fotogramma di un pizzico): il segno "e' un video" li usa.
  val zoomedNow by remember(zoom) { derivedStateOf { zoom.isZoomed } }
  val videoFrameShown = spec.kind == MediaKind.VIDEO && isCurrent && playback.videoFor == spec.id && playback.player != null && motionUi.firstFrame

  // Solo per un media del NAS con la nitida gia' arrivata: le pagine del telefono non pagano nemmeno questo effetto.
  // La chiave non comprende `originalReady`: a originale arrivato l'effetto finisce, non si rilancia (se il file sparisse dal
  // disco, un nuovo "Riprova" o un nuovo ingresso nella pagina lo chiedono di nuovo; mai un giro continuo di letture).
  if (wantsOriginal && originals != null && nasRef != null) LaunchedEffect(nasRef, retry) {
    if (withContext(services.dispatchers.io) { originals.localFile(nasRef) } != null) return@LaunchedEffect
    snapshotFlow { zoom.isZoomed }.first { it }
    originals.fetch(nasRef).collect { change ->
      when (change) {
        is OriginalFetch.Reading -> state.originals[id] = OriginalProgress.Reading(change.progress)
        is OriginalFetch.Ready -> {
          // Cantiere 5A: arrivato, si rifanno solo le misure e i tasselli ([rememberPageFacts], `nasKey`); la nitida sullo schermo resta quella
          // che c'e' (nessun caricamento da capo, nessuna nuova decodifica alla taglia dello schermo).
          state.originals.remove(id)
          state.originalReady[id] = (state.originalReady[id] ?: 0) + 1
        }
        is OriginalFetch.Blocked -> state.originals[id] = OriginalProgress.Blocked(change.reason, change.sizeBytes)
        OriginalFetch.Missing -> state.originals[id] = OriginalProgress.Failed(ImageFailure.NOT_FOUND)
        is OriginalFetch.Failed -> state.originals[id] = OriginalProgress.Failed(change.code)
      }
    }
  }

  // Cantiere 5A: i tasselli (telephoto, `BitmapRegionDecoder`) si accendono quando la pagina corrente resta ferma a 1x per
  // [ZoomableMediaState.TilesSettleMillis] e restano finche' e' la corrente: scorrere fra le foto non apre ne' decodifica regioni. Il passaggio
  // avviene solo a foto intera (a zoom in corso telephoto sposterebbe la vista): ingrandita prima del tempo, la foto resta la nitida fino a 1x.
  var tilesArmed by remember(spec.ref) { mutableStateOf(false) }
  LaunchedEffect(isCurrent, zoom) {
    if (!isCurrent) {
      tilesArmed = false
      return@LaunchedEffect
    }
    snapshotFlow { zoom.isZoomed }.collectLatest { zoomed ->
      if (!zoomed && !tilesArmed) {
        delay(ZoomableMediaState.TilesSettleMillis)
        tilesArmed = true
      }
    }
  }
  // Wave A2 (P2-1): la risposta vera dei tasselli di un HEIC/AVIF (`BitmapRegionDecoder` sul file intero) solo per la pagina che si guarda e solo
  // quando lo zoom si arma: le vicine e le foto sfogliate di passaggio non la pagano piu'.
  val pendingZoom = facts?.zoom
  LaunchedEffect(isCurrent, tilesArmed, pendingZoom) {
    val ref = spec.ref
    val pageImages = services.images as? ViewerPageImages
    if (!isCurrent || !tilesArmed || pendingZoom?.tilesPending != true || ref == null || pageImages == null) return@LaunchedEffect
    withContext(services.dispatchers.io) { readOrNull { pageImages.resolveTiles(ref) } }?.let { resolvedZoom = it }
  }

  // Una pagina che smette di essere la corrente torna interamente nello schermo, senza che si veda.
  LaunchedEffect(isCurrent) {
    if (isCurrent) {
      state.zoomReset = { zoom.reset(animated = true) }
      snapshotFlow { zoom.isZoomed }.collect { state.zoomed = it }
    } else {
      zoom.reset(animated = false)
    }
  }
  DisposableEffect(isCurrent) {
    onDispose {
      if (isCurrent) {
        state.zoomReset = null
        state.zoomed = false
      }
    }
  }

  // La motion photo che si muove: il video sta SOTTO la foto, che si toglie solo al primo fotogramma (niente lampo nero).
  val motionPlayer = playback.player
  val motionActive = spec.kind == MediaKind.MOTION_PHOTO && playback.motionFor == spec.id && motionPlayer != null
  val reducedMotion = LocalFluidMotionPolicy.current.reducedMotion
  val imageAlpha by animateFloatAsState(
    targetValue = if (motionActive && motionUi.firstFrame && !playback.motionFading) 0f else 1f,
    // Fermata da un tocco, dal cambio pagina o dalla chiusura: la foto torna subito. Arrivata alla fine: dissolvenza.
    animationSpec = when {
      reducedMotion || !motionActive -> androidx.compose.animation.core.snap()
      playback.motionFading -> FluidMotion.fadeOut()
      else -> FluidMotion.instant()
    },
    label = "motion photo",
  )

  val motionEnabled = isCurrent && spec.kind == MediaKind.MOTION_PHOTO
  val playMotionLabel = stringResource(R.string.motion_play)
  // Il testo dal vivo (P12, D45, D46): la pressione prolungata, l'azione di TalkBack e il tocco che chiude la selezione.
  val textActionLabel = stringResource(R.string.livetext_action)
  val density = LocalDensity.current.density
  val textActionOn = isCurrent && liveText != null && spec.kind != MediaKind.VIDEO && liveText.canOpenSheet(id)
  val cutoutActionLabel = stringResource(R.string.cutout_action)
  val cutoutActionOn = isCurrent && cutout != null && spec.kind != MediaKind.VIDEO && cutout.available
  // Un trascinamento che nessuno consuma Compose lo conta come tocco: con qualcosa di aperto non deve chiuderlo.
  val pageTap: () -> Unit = {
    if (liveText != null && liveText.canDismiss) {
      if (!liveText.touchMoved) liveText.dismiss()
    } else if (cutout != null && cutout.canDismiss) {
      if (!cutout.touchMoved) cutout.dismiss()
    } else {
      onTap()
    }
  }
  // H2 (CG-3): una regola sola per tutti i rami qui sotto, video compreso (`ViewerGestureArbiter.doubleTapZooms`).
  val doubleTapOn = ViewerGestureArbiter.doubleTapZooms(
    infoOpen = state.infoOpen,
    sidePanel = sidePanel,
    textActive = liveText?.active == true,
    cutoutActive = cutout?.active == true,
  )
  val localPageUri = phonePageUri ?: facts?.originalUri
  val graphicsDoc = rememberGraphicsDocument(
    uri = localPageUri,
    mime = pageMime,
    active = isCurrent && spec.kind != MediaKind.VIDEO,
    onFailed = { if (phonePageUri != null) graphicsFailed = true },
  )
  val graphicsPages = (graphicsDoc?.content as? FluidViewerContent.Pages)?.source
  val graphicsImage = graphicsDoc?.content as? FluidViewerContent.Image
  var tiffPageIndex by rememberSaveable(spec.id.value) { mutableIntStateOf(0) }
  var tiffPageSize by remember(graphicsDoc, tiffPageIndex) { mutableStateOf<IntSize?>(null) }
  val safeTiffPageIndex = if (graphicsPages != null && graphicsPages.count > 0) {
    tiffPageIndex.coerceIn(0, graphicsPages.count - 1)
  } else {
    0
  }
  val tiffPageCounter = if (graphicsPages != null && graphicsPages.count > 1) {
    stringResource(
      R.string.viewer_page_counter,
      GalleryNumbers.format(safeTiffPageIndex + 1),
      GalleryNumbers.format(graphicsPages.count),
    )
  } else {
    null
  }
  val prevPageLabel = stringResource(R.string.viewer_page_previous)
  val nextPageLabel = stringResource(R.string.viewer_page_next)

  Box(
    modifier = modifier
      .fillMaxSize()
      .semantics {
        contentDescription = spec.description
        if (tiffPageCounter != null) stateDescription = tiffPageCounter
        // TalkBack: l'azione equivalente al badge "Movimento" (D51), il foglio "Testo nella foto" (D46) e le pagine TIFF.
        val actions = buildList {
          if (motionEnabled && onPlayMotion != null) add(CustomAccessibilityAction(playMotionLabel) { onPlayMotion(); true })
          if (textActionOn && liveText != null) add(CustomAccessibilityAction(textActionLabel) { liveText.openSheet(id); true })
          if (cutoutActionOn && cutout != null) add(CustomAccessibilityAction(cutoutActionLabel) { cutout.cutLargest(id); true })
          if (graphicsPages != null && graphicsPages.count > 1) {
            if (safeTiffPageIndex > 0) add(CustomAccessibilityAction(prevPageLabel) { tiffPageIndex = safeTiffPageIndex - 1; true })
            if (safeTiffPageIndex + 1 < graphicsPages.count) add(CustomAccessibilityAction(nextPageLabel) { tiffPageIndex = safeTiffPageIndex + 1; true })
          }
        }
        if (actions.isNotEmpty()) customActions = actions
      }
      .onTouchDown(enabled = { motionEnabled }, onTouch = onMotionTouch)
      .touchMovement(
        onDown = {
          liveText?.touchDown()
          cutout?.touchDown()
        },
        onMoved = {
          liveText?.touchMoved = true
          if (cutout != null) cutout.touchMoved = true
        },
      )
      // L'arbitro della pressione prolungata (D45): testo letto sotto il dito = testo dal vivo; altrove su una foto = ritaglio (P13).
      .viewerLongPress(
        // Con un soggetto staccato la pressione prolungata e' ferma (i tasti della barra, premuti a lungo, non devono rifare il ritaglio).
        enabled = { isCurrent && liveText != null && liveText.wantsLongPress(id) && cutout?.active != true },
        onLongPress = { position, size ->
          if (liveText != null) {
            val mapping = zoom.contentMapping(Size(size.width.toFloat(), size.height.toFloat()), drawAspect)
            liveText.onLongPress(id, drawAspect, mapping.screenToImage(position), mapping.pxToImageHeights(TEXT_TOUCH_DP * density))
          }
        },
      )
      // Fase 10 (P6, D20): la foto del viewer verso un'altra app. Il mouse la porta via trascinando (da ferma: con lo zoom il trascinamento e' la panoramica); col tocco e la penna
      // serve la pressione lunga, che e' dell'arbitro (testo letto, ritaglio) quando sa cosa farne: li' non si trascina.
      .mediaDragSource(enabled = dragEnabled && isCurrent, origin = DragOrigin.VIEWER.code) { touch ->
        val arbiterOwnsLongPress = liveText != null && liveText.wantsLongPress(id) && cutout?.active != true
        when {
          touch.pointer == DragPointer.MOUSE -> if (zoom.isZoomed) null else DragSubject(listOf(id.value), best)
          arbiterOwnsLongPress -> null
          else -> DragSubject(listOf(id.value), best)
        }
      },
  ) {
    when {
      // H1 (D8): il video si ingrandisce come le foto, con lo stesso codice dei gesti (pizzico, doppio tocco, trascinamento a video ingrandito).
      // La barra del video sta nel chrome, sopra e fuori dallo zoom: resta toccabile e non si ingrandisce. Cambiando pagina lo zoom si azzera
      // come per le foto (`LaunchedEffect(isCurrent)` qui sopra).
      spec.kind == MediaKind.VIDEO -> ZoomableMedia(
        state = zoom,
        contentSize = videoSize ?: contentSize,
        gesturesEnabled = isCurrent,
        onTap = pageTap,
        doubleTapEnabled = doubleTapOn,
      ) {
        VideoContent(
          spec = spec,
          poster = best ?: placeholder,
          drawAspect = videoSize?.let { it.width / it.height } ?: drawAspect,
          isCurrent = isCurrent,
          playback = playback,
          exiting = exiting,
        )
      }
      animated != null && spec.ref != null -> ZoomableMedia(
        state = zoom,
        contentSize = Size(animated.width.toFloat(), animated.height.toFloat()),
        gesturesEnabled = isCurrent,
        onTap = pageTap,
        doubleTapEnabled = doubleTapOn,
      ) {
        AnimatedMedia(
          ref = spec.ref!!,
          loader = services.animated,
          fallback = best,
          aspect = animated.width.toFloat() / animated.height,
          active = isCurrent,
        )
      }
      graphicsPages != null -> {
        LaunchedEffect(safeTiffPageIndex) { zoom.reset(animated = false) }
        val activeTiffSize = tiffPageSize?.let { Size(it.width.toFloat(), it.height.toFloat()) }
          ?: contentSize.takeIf { it != Size.Zero }
          ?: Size(screen.width.toFloat(), screen.height.toFloat())
        ZoomableMedia(
          state = zoom,
          contentSize = activeTiffSize,
          gesturesEnabled = isCurrent,
          onTap = pageTap,
          doubleTapEnabled = doubleTapOn,
        ) {
          GraphicsMultipageContent(
            pages = graphicsPages,
            pageIndex = safeTiffPageIndex,
            screen = screen,
            fallback = best ?: placeholder,
            fallbackAspect = drawAspect,
            onPageSize = { tiffPageSize = it },
          )
        }
      }
      graphicsImage != null -> {
        val imgRatio = graphicsImage.aspectRatio?.takeIf { it.isFinite() && it > 0f }
        val imgSize = when {
          contentSize != Size.Zero -> contentSize
          imgRatio != null -> Size(imgRatio * REFERENCE_SIDE, REFERENCE_SIDE)
          else -> Size(screen.width.toFloat(), screen.height.toFloat())
        }
        ZoomableMedia(
          state = zoom,
          contentSize = imgSize,
          gesturesEnabled = isCurrent,
          onTap = pageTap,
          doubleTapEnabled = doubleTapOn,
        ) {
          GraphicsImageContent(
            content = graphicsImage,
            fallbackAspect = drawAspect,
          )
        }
      }
      best != null || placeholder != null -> {
        // I tasselli leggono dal MediaStore (telefono) o, per un media del NAS, dal temporaneo dell'originale (D19).
        val phoneUri = localPageUri
        val sharp = image.sharp
        // Se i tasselli non si leggono (file rovinato, formato che BitmapRegionDecoder non regge) resta la nitida.
        var tilesFailed by remember(spec.ref) { mutableStateOf(false) }
        val useTiles = isCurrent && tilesArmed && zoomSpec?.tiled == true && phoneUri != null && sharp != null && !tilesFailed
        ZoomableMedia(
          state = zoom,
          contentSize = contentSize,
          gesturesEnabled = isCurrent,
          onTap = pageTap,
          locationKey = useTiles,
          doubleTapEnabled = doubleTapOn,
        ) {
          // La foto in movimento (D50, D51): il video sta SOTTO la foto, che si toglie solo al primo fotogramma (niente lampo nero). Sta dentro
          // lo zoom (H1): a foto ingrandita il movimento parte ingrandito come lei, anche con i tasselli (`followZoom`).
          if (motionActive && motionPlayer != null) {
            VideoSurface(player = motionPlayer, aspect = motionUi.aspect ?: drawAspect, modifier = Modifier.followZoom(zoom))
          }
          Box(Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha }) {
            if (useTiles && phoneUri != null && sharp != null) {
              TiledMedia(uri = phoneUri, preview = sharp, aspect = drawAspect, zoom = zoom, onFailed = { tilesFailed = true })
            } else {
              FitBitmap(
                bitmap = best ?: placeholder!!,
                aspect = drawAspect,
                quality = if (best != null) FilterQuality.High else FilterQuality.Low,
              )
            }
            // MG-07 (Wave 3, Cantiere 8): la consegna animata dell'engine mentre la nitida arriva dal NAS ([ViewerDelivery]). Sta dentro lo zoom e
            // sotto lo stesso strato della foto: copre la foto e solo lei, e se ne va con lei (foto in movimento, chiusura).
            ViewerDeliveryEffect(
              page = id,
              image = { state.images[id] },
              active = deliveryActive,
              photo = best ?: placeholder,
              placeholder = placeholder,
              aspect = drawAspect,
            )
          }
        }
      }
      else -> Box(Modifier.fillMaxSize()) {
        if (motionActive && motionPlayer != null) VideoSurface(player = motionPlayer, aspect = motionUi.aspect ?: drawAspect)
      }
    }
    // Il segno "e' un video" fino al primo fotogramma: fuori dallo zoom (H1), della sua misura; a video ingrandito non copre cio' che si guarda.
    if (spec.kind == MediaKind.VIDEO && !videoFrameShown && !exiting && !zoomedNow) {
      PlayBadge(modifier = Modifier.align(Alignment.Center))
    }
    // La selezione del testo, le maniglie e la barra: sopra la foto, fuori dallo zoom (D43).
    if (isCurrent && liveText != null) {
      LiveTextOverlay(controller = liveText, id = id, zoom = zoom, aspect = drawAspect)
    }
    // Il soggetto staccato e la sua barra (P13, D44): sopra la foto e sopra la selezione, fuori dallo zoom.
    if (isCurrent && cutout != null) {
      CutoutOverlay(controller = cutout, id = id, zoom = zoom, aspect = drawAspect, bitmap = best)
    }
    // Selettore pagina per TIFF multipagina (`:engine-viewer-graphics`): sopra la foto, fuori dallo zoom.
    if (isCurrent && graphicsPages != null && graphicsPages.count > 1) {
      MultipageTiffPill(
        pageIndex = safeTiffPageIndex,
        pageCount = graphicsPages.count,
        visible = state.chromeVisible && !state.infoOpen && cutout?.active != true && liveText?.active != true,
        onPrevious = { if (safeTiffPageIndex > 0) tiffPageIndex = safeTiffPageIndex - 1 },
        onNext = { if (safeTiffPageIndex + 1 < graphicsPages.count) tiffPageIndex = safeTiffPageIndex + 1 },
        modifier = Modifier.align(Alignment.BottomCenter),
      )
    }
  }
}

/** Cio' che si sa dell'originale di una pagina: le misure per lo zoom (e i tasselli) e, per GIF e WebP, l'animazione. */
@Immutable
private class PageFacts(val zoom: ZoomSpec?, val animated: AnimatedSpec?, val originalUri: android.net.Uri? = null)

/**
 * Le misure dell'originale, lette **fuori dal thread principale**: `zoomSpec` e `animated` della sorgente aprono il file
 * e ne leggono la testa (un `openFileDescriptor` del provider e un `ImageDecoder` sull'intestazione) quando non le hanno
 * gia' in cache. Lette nella composizione, come prima, costavano dai 5 ai 10 ms per pagina nel primo fotogramma
 * dell'espansione, con tre pagine composte insieme (la corrente e le vicine): il fotogramma da 48 ms che sull'S25 si
 * vedeva come uno scatto all'apertura (13/10).
 *
 * Fino a che non arrivano la pagina usa la proporzione dell'indice e la bitmap della miniatura, che hanno la stessa
 * forma: niente si sposta quando arrivano (cambiano solo il limite dello zoom e la scelta dei tasselli).
 */
@Composable
private fun rememberPageFacts(spec: PageSpec, services: ViewerServices, nasKey: Int = 0): PageFacts? {
  val ref = spec.ref ?: return null
  var facts by remember(ref, spec.kind, services.images) { mutableStateOf<PageFacts?>(null) }
  // [nasKey] cambia per un media del NAS quando arriva la nitida (la posizione e' risolta: ora si sanno le misure del
  // catalogo) e quando arriva l'originale (misure vere, tasselli): le misure si rifanno. Per il telefono e' sempre 0.
  LaunchedEffect(ref, spec.kind, services.images, nasKey) {
    facts = withContext(services.dispatchers.io) {
      PageFacts(
        zoom = readOrNull { services.images.zoomSpec(ref) },
        animated = if (spec.kind != MediaKind.VIDEO) readOrNull { services.images.animated(ref) } else null,
        originalUri = if (ref is MediaRef.Nas) readOrNull { services.originals?.localFile(ref)?.let(android.net.Uri::fromFile) } else null,
      )
    }
  }
  return facts
}

/** Una lettura della testa del file che non riesce vale "non si sa": la pagina resta sulla bitmap, senza zoom a tasselli. */
private inline fun <T> readOrNull(read: () -> T?): T? = try {
  read()
} catch (cancelled: CancellationException) {
  throw cancelled
} catch (_: Exception) {
  null
}

/** I tasselli di telephoto sopra la bitmap nitida, che fa da anteprima finche' i tasselli non arrivano. */
@Composable
private fun TiledMedia(
  uri: android.net.Uri,
  preview: ImageBitmap,
  aspect: Float,
  zoom: ZoomableMediaState,
  onFailed: () -> Unit,
) {
  val source = remember(uri, preview) { SubSamplingImageSource.contentUri(uri, preview) }
  DisposableEffect(source) { onDispose { source.close() } }
  val latestOnFailed by rememberUpdatedState(onFailed)
  val reporter = remember {
    object : SubSamplingImageErrorReporter {
      override fun onImageLoadingFailed(e: java.io.IOException, imageSource: SubSamplingImageSource) {
        latestOnFailed()
      }
    }
  }
  val tiles = rememberSubSamplingImageState(imageSource = source, zoomableState = zoom.zoomable, errorReporter = reporter)
  // Cantiere 5A: finche' telephoto non disegna (apre il file, legge le misure), sotto resta la nitida: nessun fotogramma vuoto nel passaggio.
  if (!tiles.isImageDisplayed) FitBitmap(bitmap = preview, aspect = aspect)
  SubSamplingImage(state = tiles, contentDescription = null, modifier = Modifier.fillMaxSize())
}

/**
 * Un GIF o un WebP animato (E-M11): il `Drawable` di `ImageDecoder` si anima da solo e si disegna nel rettangolo della
 * foto. Nella griglia restano fermi; qui partono quando la pagina e' la corrente, e si fermano quando non lo e' piu'.
 * Fino a che il decoder non ha finito si vede la bitmap [fallback] (la miniatura): niente pagina vuota.
 */
@Composable
private fun AnimatedMedia(
  ref: MediaRef,
  loader: dev.pampa.mycloudgallery.feature.viewer.AnimatedDrawableLoader?,
  fallback: ImageBitmap?,
  aspect: Float,
  active: Boolean,
) {
  var drawable by remember(ref) { mutableStateOf<Drawable?>(null) }
  LaunchedEffect(ref, loader, active) {
    if (active && loader != null && drawable == null) drawable = loader.load(ref)
  }
  val current = drawable
  if (current == null) {
    if (fallback != null) FitBitmap(bitmap = fallback, aspect = aspect)
    return
  }
  val tick = remember(current) { mutableIntStateOf(0) }
  DisposableEffect(current, active) {
    val handler = Handler(Looper.getMainLooper())
    val callback = object : Drawable.Callback {
      override fun invalidateDrawable(who: Drawable) {
        tick.intValue++
      }

      override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
        handler.postAtTime(what, who, `when`)
      }

      override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        handler.removeCallbacks(what, who)
      }
    }
    current.callback = callback
    if (current is AnimatedImageDrawable) current.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
    val animatable = current as? Animatable
    if (active) animatable?.start() else animatable?.stop()
    onDispose {
      animatable?.stop()
      current.callback = null
      handler.removeCallbacksAndMessages(null)
    }
  }
  Canvas(modifier = Modifier.fillMaxSize()) {
    tick.intValue // si ridisegna a ogni fotogramma dell'animazione
    val target = fitRect(size, aspect)
    current.setBounds(0, 0, target.width.toInt().coerceAtLeast(1), target.height.toInt().coerceAtLeast(1))
    drawIntoCanvas { canvas ->
      val native = canvas.nativeCanvas
      native.save()
      native.translate(target.left, target.top)
      current.draw(native)
      native.restore()
    }
  }
}

/**
 * Il video della pagina corrente: la superficie e il suo primo fotogramma, con la miniatura sopra finche' non arriva. Sta dentro lo zoom della
 * pagina (H1): il tocco (barre) e il doppio tocco (zoom) sono di `ZoomableMedia`, come per le foto.
 */
@Composable
private fun VideoContent(
  spec: PageSpec,
  poster: ImageBitmap?,
  drawAspect: Float,
  isCurrent: Boolean,
  playback: ViewerPlayback,
  exiting: Boolean,
) {
  val ui = playback.collectSurfaceFacts()
  val player = playback.player
  val showSurface = isCurrent && playback.videoFor == spec.id && player != null
  val frameShown = showSurface && ui.firstFrame
  val reducedMotion = LocalFluidMotionPolicy.current.reducedMotion
  val posterAlpha by animateFloatAsState(
    targetValue = if (frameShown) 0f else 1f,
    animationSpec = if (reducedMotion || exiting) androidx.compose.animation.core.snap() else FluidMotion.fadeOut(),
    label = "video poster",
  )
  Box(modifier = Modifier.fillMaxSize()) {
    if (showSurface && player != null) {
      VideoSurface(player = player, aspect = ui.aspect ?: drawAspect)
    }
    if (poster != null && posterAlpha > 0f) {
      Box(Modifier.fillMaxSize().graphicsLayer { alpha = posterAlpha }) {
        FitBitmap(bitmap = poster, aspect = drawAspect)
      }
    }
  }
}

/** La superficie del video: una `SurfaceView` (D7, per l'HDR), nel rettangolo del video, al centro. */
@Composable
internal fun VideoSurface(player: ViewerPlayer, aspect: Float, modifier: Modifier = Modifier) {
  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    AndroidView(
      factory = { context -> SurfaceView(context) },
      update = { player.bind(it) },
      onRelease = { player.bind(null) },
      modifier = Modifier.aspectRatio(if (aspect > 0f) aspect else DEFAULT_VIDEO_ASPECT),
    )
  }
}

/** Il segno "e' un video": un cerchio scuro con il triangolo, al centro. Non e' un tasto: il video parte da solo. */
@Composable
private fun PlayBadge(modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .size(BadgeSize)
      .background(GalleryOnPhoto.scrim(), FluidCapsuleShape),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = FluidIcons.Filled.PlayArrow,
      contentDescription = null,
      modifier = Modifier.size(BadgeGlyph),
      tint = GalleryOnPhoto.Content,
    )
  }
}

private val BadgeSize: Dp = 64.dp
private val BadgeGlyph: Dp = 36.dp
/** Quanto puo' distare il dito da una parola perche' la si consideri toccata (D43). */
private const val TEXT_TOUCH_DP = 12f
private const val REFERENCE_SIDE = 1000f
private const val DEFAULT_VIDEO_ASPECT = 16f / 9f
