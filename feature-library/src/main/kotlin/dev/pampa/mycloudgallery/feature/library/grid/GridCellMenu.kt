package dev.pampa.mycloudgallery.feature.library.grid

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import dev.antigravity.fluidengine.ui.fluid.FluidContextAction
import dev.antigravity.fluidengine.ui.fluid.FluidContextMenuController
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.fluidContextMenuAnchor
import dev.antigravity.fluidengine.ui.fluid.rememberFluidContextMenu
import dev.antigravity.fluidengine.ui.haptics.FluidHapticEvent
import dev.antigravity.fluidengine.ui.haptics.FluidHaptics
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Wave B1 (R38, «il vetro ma soprattutto le funzioni»): il menu contestuale rapido di una cella, il `FluidContextMenuController` dell'engine
// sulla griglia che non ha tocchi per cella (un solo `pointerInput`, `GridGestures.kt`).
//
// Come convive con la selezione, deterministico:
//  - **fuori dalla selezione**, la pressione lunga che resta **ferma** fino al rilascio apre il menu (Seleziona, Preferito, Condividi,
//    Nascondi, Elimina), la stessa che **si muove** oltre lo slop entra in selezione e seleziona trascinando, come sempre;
//  - **in selezione** la pressione lunga e' quella di sempre (seleziona e trascina; su una cella gia' scelta, il trascinamento verso
//    un'altra app), e il menu non si apre mai;
//  - senza un `FluidGlassModalHost` (o senza azioni) il rilascio fermo fa quello che faceva la pressione lunga: entra in selezione con
//    la cella. Una griglia senza menu (Nascosti, Eliminati di recente) non cambia niente.
// Il menu si decide **al rilascio**, non allo scadere della pressione: col dito ancora giu' non si sa se diventera' un trascinamento.
//
// L'ancora del menu non e' la cella (le celle si disegnano senza nodi propri): e' un nodo posato sopra di lei solo dal rilascio alla
// chiusura, con la miniatura locale della cella (la stessa bitmap in memoria, `ThumbnailLoader.peek`), che l'engine registra al
// sollevamento. Mentre il menu e' aperto la cella vera resta vuota (`hiddenKey`, come per il viewer): la card sollevata e' lei.
//
// B8 (revisione Wave B): il media del menu deve restare **nella vista autorizzata di adesso** (`MediaGridState.authorizedView`: la Libreria visibile
// con il suo filtro, che non contiene mai i nascosti) per tutta la vita del menu, non solo all'apertura. Una foto nascosta da un'altra
// finestra, tolta dalla sincronizzazione dei dati personali o uscita dal filtro mentre il menu si apre (l'attesa dell'ancora) o e' aperto:
// il menu si chiude subito, l'ancora smette di mostrare la miniatura ricordata e nessuna voce agisce piu' su quel media.
//
// Wave B (B8, round 4): la cella di un media revocato che la griglia disegna ancora (la vista vecchia, mentre il layout nuovo si impagina) la
// tiene vuota l'**esclusione** della griglia (`MediaGridState.authorize`), non `hiddenKey`: quella e' solo la chiave temporanea del menu e
// del viewer, e chi la sposta su un'altra cella (il menu di un'altra foto, il viewer) non rende di nuovo visibile la cella revocata. Il menu la
// restituisce appena si chiude.

/** Quanto si aspetta che l'ancora sia posata sulla cella prima di rinunciare al menu (e selezionare, come prima). */
private const val AnchorPlaceTimeoutMs = 500L

/** Come finisce l'attesa dell'ancora (B8): posata sulla cella, o il media e' uscito dalla vista prima. */
private enum class AnchorWait { Placed, Gone }

/** Wave B (B8) · Com'e' andata la richiesta del menu di una cella ([GridCellMenu.request]): chi chiama decide se ripiegare sulla selezione. */
internal enum class CellMenuRequest {
  /** Il menu si apre (o si sta aprendo) sulla cella: niente altro da fare. */
  Opened,

  /** Niente da aprire (nessun host, nessuna voce, la cella fuori dallo schermo, un menu gia' aperto): il ripiego di sempre, la selezione. */
  Unavailable,

  /** Il media non e' piu' nella vista autorizzata: niente menu e **niente selezione**, nemmeno di cio' che ora sta in quella posizione. */
  Revoked,
}

/** Tag stabili per i test dell'anteprima viva del menu contestuale (Wave B · B8). */
internal object GridCellMenuTags {
  const val LivePreview = "grid_cell_menu_live_preview"
}

/** Il menu rapido delle celle di una griglia: uno solo, spostato sulla cella che lo apre. */
@Stable
internal class GridCellMenu(
  private val state: MediaGridState,
  internal val controller: FluidContextMenuController,
  private val scope: CoroutineScope,
  private val haptics: FluidHaptics,
  private val targetState: MutableState<MediaId?>,
  private val previewTargetState: MutableState<MediaId?>,
  private val boundsState: MutableState<Rect>,
) {
  /** Le voci del menu della cella: le aggiorna [rememberGridCellMenu] a ogni composizione. */
  internal var actions: (MediaId) -> List<FluidContextAction> = { emptyList() }

  /** C'e' un host dei pop-up a cui consegnare il menu (`LocalFluidGlassModalHostState`). */
  internal var hosted: Boolean = false

  /** Il media del menu, dal rilascio alla chiusura. Null: l'ancora non e' composta. */
  val target: MediaId? get() = targetState.value

  /** I bordi della cella di [target] nello spazio della griglia, letti al rilascio. */
  internal var bounds: Rect
    get() = boundsState.value
    private set(value) {
      boundsState.value = value
    }

  /** L'ancora e' posata sulla cella di questo media: l'engine sa dov'e' e la puo' sollevare. */
  internal var placed: MediaId? by mutableStateOf(null)

  /** Il menu e' aperto (o sta per aprirsi) su una cella. */
  val busy: Boolean get() = target != null || controller.isOpen

  /**
   * B8: [id] e' ancora nella vista autorizzata di adesso ([MediaGridState.authorizedView], la Libreria visibile con il suo filtro). Legge lo stato della
   * vista, quindi si osserva (`snapshotFlow`, composizione): cambia appena il catalogo nasconde o toglie il media o il filtro lo esclude.
   */
  internal fun authorized(id: MediaId): Boolean = state.authorizes(id)

  /**
   * La pressione lunga ferma su [id] fuori dalla selezione: apre il menu della cella ([CellMenuRequest.Opened]). [CellMenuRequest.Unavailable] se
   * non c'e' niente da aprire (nessun host, nessuna voce, la cella non e' sullo schermo, un menu gia' aperto): chi chiama fa quello che faceva
   * prima, entrare in selezione. B8: il media deve essere nella vista autorizzata adesso, mentre si aspetta l'ancora e per tutto il tempo in cui il
   * menu e' aperto; se non lo e' gia' al rilascio, [CellMenuRequest.Revoked]: chi chiama non seleziona niente.
   */
  fun request(id: MediaId): CellMenuRequest {
    // Wave B (B8) · prima di tutto il resto: un media revocato non apre il menu e non ripiega sulla selezione, con o senza host.
    if (!authorized(id)) return CellMenuRequest.Revoked
    if (!hosted || busy) return CellMenuRequest.Unavailable
    val cell = state.cellBoundsInGrid(id) ?: return CellMenuRequest.Unavailable
    if (actions(id).isEmpty()) return CellMenuRequest.Unavailable
    bounds = cell
    targetState.value = id
    previewTargetState.value = id
    scope.launch {
      // B8: l'attesa dell'ancora finisce anche se il media esce dalla vista prima di essere posato: allora il menu non si apre mai.
      val wait = withTimeoutOrNull(AnchorPlaceTimeoutMs) {
        snapshotFlow { if (!authorized(id)) AnchorWait.Gone else if (placed == id) AnchorWait.Placed else null }.filterNotNull().first()
      }
      if (wait == AnchorWait.Gone || !authorized(id)) {
        // Niente ripiego della selezione: il media non si vede piu', non si sceglie.
        previewTargetState.value = null
        clear()
        return@launch
      }
      if (wait == null || !controller.open()) {
        previewTargetState.value = null
        clear()
        selectOnly(id)
        return@launch
      }
      haptics.play(FluidHapticEvent.Open)
      try {
        // Wave B (B8) · dentro il `try`: da qui in poi il `finally` restituisce sempre la cella, anche con la griglia che esce (lo scope chiuso).
        state.interaction.hiddenKey = id
        // B8: chiuso dall'utente, o il media esce dalla vista mentre il menu e' aperto: allora lo si chiude subito.
        val left = snapshotFlow { if (!authorized(id)) true else if (!controller.isOpen) false else null }.filterNotNull().first()
        if (left) {
          previewTargetState.value = null
          controller.dismiss()
        }
      } finally {
        clear()
        releaseHidden(id)
      }
    }
    return CellMenuRequest.Opened
  }

  /**
   * Restituisce alla griglia la cella del menu, subito e senza lavori in sospeso. Wave B (B8, round 4): un media uscito dalla vista autorizzata che
   * la griglia disegna ancora (la vista vecchia, mentre il layout nuovo si impagina o uno scorrimento trattiene il cambio dei dati) resta vuoto per
   * l'esclusione della griglia ([MediaGridState.authorize]), non per `hiddenKey`. Se intanto la chiave e' passata ad altri (il viewer, il menu
   * di un'altra cella) non si tocca.
   */
  private fun releaseHidden(id: MediaId) {
    if (state.interaction.hiddenKey == id) state.interaction.hiddenKey = null
  }

  /** Chiude il menu (una vista nuova, la griglia che esce). */
  fun dismiss() {
    controller.dismiss()
  }

  private fun clear() {
    targetState.value = null
    placed = null
  }

  /** Il ripiego del menu che non si apre: la pressione lunga di sempre, la selezione con la cella. */
  private fun selectOnly(id: MediaId) {
    if (!authorized(id)) return
    if (!state.selecting) state.startSelecting()
    if (id !in state.selection.selected.value.ids) state.selection.toggle(id)
  }
}

/**
 * Il menu rapido di una griglia con le voci [actions] di una cella. Un solo controller per tutta la griglia: le voci si chiedono al momento
 * dell'apertura, per la cella che l'ha chiesto.
 *
 * B8: l'anteprima e' un composable **vivo** passato a `rememberFluidContextMenu(preview = ...)` invece di una registrazione `GraphicsLayer`
 * dell'ancora: `GridCellMenuAnchor` non disegna mai la foto (zero pixel registrati nella display list dell'engine), mentre [GridCellMenuLivePreview]
 * legge direttamente `state.authorizedView` in composizione e si svuota sul **primo fotogramma** se il media esce dalla vista autorizzata, anche durante
 * l'animazione di chiusura del menu.
 */
@Composable
internal fun rememberGridCellMenu(
  state: MediaGridState,
  haptics: FluidHaptics,
  actions: (MediaId) -> List<FluidContextAction>,
): GridCellMenu {
  val currentActions by rememberUpdatedState(actions)
  val target = remember(state) { mutableStateOf<MediaId?>(null) }
  val previewTarget = remember(state) { mutableStateOf<MediaId?>(null) }
  val bounds = remember(state) { mutableStateOf(Rect.Zero) }
  // B8: lambda ricordata per identita' stabile (`controller.lift.preview === livePreview`), ma dentro legge gli stati Compose vivi
  // (`previewTarget.value`, `bounds.value`, `state.authorizedView`), cosi' si svuota sul primo fotogramma se il media esce dalla vista.
  val livePreview: @Composable () -> Unit = remember(state, previewTarget, bounds) {
    { GridCellMenuLivePreview(state, previewTarget.value, bounds.value) }
  }
  // B8: le voci agiscono solo se, al tocco, il media e' ancora nella vista autorizzata (un'ultima difesa oltre alla chiusura automatica).
  val controller = rememberFluidContextMenu(
    actions = { target.value?.takeIf(state::authorizes)?.let { id -> authorizedActions(id, currentActions(id), state::authorizes) }.orEmpty() },
    preview = livePreview,
  )
  val scope = rememberCoroutineScope()
  val menu = remember(state, controller, scope, haptics) { GridCellMenu(state, controller, scope, haptics, target, previewTarget, bounds) }
  val hosted = LocalFluidGlassModalHostState.current != null
  SideEffect {
    menu.actions = { currentActions(it) }
    menu.hosted = hosted
  }
  return menu
}

/**
 * B8: anteprima **viva** della cella nel menu contestuale (`FluidCustomLiftedPreview`). Non usa mai una registrazione congelata in `GraphicsLayer`:
 * controlla [MediaGridState.authorizedView] in composizione a ogni istante; se [id] esce dalla vista autorizzata (nascosto, tolto, filtrato) l'immagine e il
 * riferimento alla bitmap spariscono immediatamente anche mentre l'animazione di uscita del menu e' ancora in corso.
 */
@Composable
private fun GridCellMenuLivePreview(state: MediaGridState, id: MediaId?, bounds: Rect) {
  val density = LocalDensity.current
  val size = with(density) { DpSize(bounds.width.coerceAtLeast(1f).toDp(), bounds.height.coerceAtLeast(1f).toDp()) }
  val allowed = id != null && state.authorizes(id)
  val thumbnail = remember(id, allowed) {
    if (allowed && id != null) state.thumbKey(id).let { key -> state.loader.peek(key) ?: state.loader.peekFallback(key) } else null
  }
  Box(modifier = Modifier.size(size)) {
    if (allowed) {
      if (thumbnail != null) {
        Image(
          bitmap = thumbnail,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize().testTag(GridCellMenuTags.LivePreview),
        )
      } else {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).testTag(GridCellMenuTags.LivePreview))
      }
    }
  }
}

/**
 * B8: le voci [actions] del media [id], ciascuna (anche dentro un sottomenu) con il controllo al tocco: se [allowed] dice che il media non e'
 * piu' nella vista autorizzata, la voce non fa niente. Pura, per le prove.
 */
internal fun authorizedActions(id: MediaId, actions: List<FluidContextAction>, allowed: (MediaId) -> Boolean): List<FluidContextAction> =
  actions.map { action ->
    action.copy(
      children = authorizedActions(id, action.children, allowed),
      onClick = { if (allowed(id)) action.onClick() },
    )
  }

/**
 * L'ancora del menu di [menu]: composta solo mentre il menu si apre o e' aperto, posata sui bordi della cella per dare posizione e misura
 * all'engine. B8: non disegna mai la miniatura della foto (`drawWithContent {}`), cosi' nessuna registrazione `GraphicsLayer` trattiene pixel
 * della foto dopo una revoca; l'anteprima e' composta dal vivo in [GridCellMenuLivePreview]. Invisibile a TalkBack (`cellActions`).
 */
@Composable
internal fun BoxScope.GridCellMenuAnchor(menu: GridCellMenu) {
  val id = menu.target ?: return
  val bounds = menu.bounds
  val density = LocalDensity.current
  val size = with(density) { DpSize(bounds.width.toDp(), bounds.height.toDp()) }
  Box(
    modifier = Modifier
      // Le celle usano place: sia l'origine del Box sia lo spostamento sono fisici anche in RTL.
      .align(AbsoluteAlignment.TopLeft)
      .absoluteOffset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
      .size(size)
      .clearAndSetSemantics {}
      .onGloballyPositioned { if (menu.authorized(id)) menu.placed = id }
      .fluidContextMenuAnchor(menu.controller)
      .drawWithContent {},
  )
}
