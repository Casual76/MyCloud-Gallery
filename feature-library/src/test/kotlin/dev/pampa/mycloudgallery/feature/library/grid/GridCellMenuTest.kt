package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidContextAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.RowKind
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave B1 (R38): il menu contestuale rapido delle celle ([GridCellMenu]) accanto alla selezione, senza toglierle niente.
 *  - fuori dalla selezione la pressione lunga **ferma** apre il menu della cella (e non seleziona); «Seleziona» entra in selezione con lei;
 *  - la pressione lunga che **si muove** seleziona trascinando, senza menu;
 *  - in selezione la pressione lunga e' quella di sempre;
 *  - senza un host dei pop-up il rilascio fermo seleziona, come prima (la griglia sola dei test di selezione non cambia);
 *  - B8 (revisione Wave B): il media del menu resta nella vista autorizzata per tutta la vita del menu. Uscito dalla vista (nascosto da
 *    un'altra finestra, tolto dalla sincronizzazione, fuori dal filtro) con il menu aperto, il menu si chiude da solo; uscito mentre si
 *    aspetta l'ancora, il menu non si apre mai; una voce toccata quando il media non e' piu' nella vista non fa niente.
 *  - Wave B (B8, round 4): mentre la griglia disegna ancora la vista vecchia, la cella di un media revocato la tiene vuota l'esclusione della
 *    griglia (`MediaGridState.syncExclusion`), non `hiddenKey`: il menu di un'altra cella o il viewer non la rendono di nuovo visibile, la finestra
 *    delle miniature non la chiede, e al riallineamento l'esclusione sparisce. Il ripiego del menu non seleziona mai un media revocato, e
 *    seleziona il media premuto anche se una vista nuova l'ha spostato.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridCellMenuTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private val padding = PaddingValues(top = 100.dp, bottom = 120.dp)
  private val asked = mutableListOf<MediaId>()
  private val shared = mutableListOf<MediaId>()

  /** Cosa succede quando la griglia chiede le voci di una cella (B8: il catalogo che nasconde il media proprio in quell'istante). */
  private var onAsk: (MediaGridState, MediaId) -> Unit = { _, _ -> }

  private fun actionsFor(state: MediaGridState): (MediaId) -> List<FluidContextAction> = { id ->
    asked += id
    onAsk(state, id)
    listOf(
      FluidContextAction(label = SelectLabel) {
        state.startSelecting()
        state.selection.toggle(id)
      },
      FluidContextAction(label = ShareLabel) { shared += id },
    )
  }

  /** La vista della griglia: i pixel si leggono disegnandola su un `Bitmap`, come in `GalleryRowPresenceTest`. */
  private var host: View? = null

  private fun show(state: MediaGridState, hosted: Boolean = true, direction: LayoutDirection = LayoutDirection.Ltr) {
    composeRule.showThemed {
      host = LocalView.current
      if (hosted) {
        val host = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        CompositionLocalProvider(LocalFluidGlassModalHostState provides host, LocalLayoutDirection provides direction) {
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) {
              MediaGrid(state = state, contentPadding = padding, contextActions = actionsFor(state))
            }
            FluidGlassModalHost(state = host, backdrop = backdrop)
          }
        }
      } else {
        MediaGrid(state = state, contentPadding = padding, contextActions = actionsFor(state))
      }
    }
  }

  /** Una cella intera nell'area dei contenuti, vicino al centro, in una fila con almeno [column] + 1 celle: la sua identita' e il suo centro. */
  private fun visibleCell(state: MediaGridState, column: Int = 1): Pair<MediaId, Offset> {
    val l = state.layout!!
    val v = state.viewport
    val top = state.contentTop(l)
    val rows = GridGeometry.rowsBetween(l, v.padTop.toFloat(), (v.height - v.padBottom).toFloat(), top, v)
      .filter { row ->
        val screenTop = GridGeometry.rowScreenTop(l, row, top, v)
        l.rowKind(row) == RowKind.CELLS && l.itemsOf(row).count() > column &&
          screenTop >= v.padTop && screenTop + l.rowHeight(row) <= v.height - v.padBottom
      }
    check(rows.isNotEmpty()) { "Nessuna fila con ${column + 1} celle sullo schermo." }
    val center = state.rowAtCenter(l)
    val row = rows.minBy { kotlin.math.abs(it - center) }
    val position = l.itemsOf(row).first + column
    val screenTop = GridGeometry.rowScreenTop(l, row, top, v)
    return state.idAt(position)!! to Offset(l.itemLeft(position) + l.itemWidth(position) / 2f, screenTop + l.rowHeight(row) / 2f)
  }

  /** La pressione lunga col dito fermo fino al rilascio (lo stesso gesto di `GridDragTest.gridLongPress`). */
  private fun stillLongPress(point: Offset) {
    composeRule.onRoot().performTouchInput {
      down(point)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      move()
      up()
    }
    composeRule.waitForIdle()
  }

  private fun menuShown(): Boolean = composeRule.onAllNodesWithText(ShareLabel).fetchSemanticsNodes().isNotEmpty()

  /** Il colore del pixel [point] della griglia, a griglia ferma. */
  private fun pixelAt(point: Offset): Int {
    composeRule.waitForIdle()
    return drawPixel(point)
  }

  private fun drawPixel(point: Offset): Int {
    val view = host!!
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    return bitmap.getPixel(point.x.roundToInt().coerceIn(0, view.width - 1), point.y.roundToInt().coerceIn(0, view.height - 1))
  }

  /** Una miniatura di un solo colore, riconoscibile nei pixel della griglia. */
  private fun solid(color: Int): ImageBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.asImageBitmap()

  /** Arriva la miniatura di [id] (la chiave della sua cella nel layout disegnato). */
  private fun deliver(loader: ControlledThumbnailLoader, state: MediaGridState, id: MediaId, color: Int) {
    composeRule.runOnUiThread { loader.deliver(state.thumbKey(id), solid(color)) }
    composeRule.waitForIdle()
  }

  private fun isRed(color: Int): Boolean = android.graphics.Color.red(color) > 200 && android.graphics.Color.green(color) < 60 &&
    android.graphics.Color.blue(color) < 60

  private fun isGreen(color: Int): Boolean = android.graphics.Color.green(color) > 200 && android.graphics.Color.red(color) < 60 &&
    android.graphics.Color.blue(color) < 60

  /** Le richieste di miniature mandate al caricatore dalla finestra [from] in poi, come media. */
  private fun requestedSince(loader: ControlledThumbnailLoader, from: Int): List<MediaId> =
    loader.windows.drop(from).flatMap { (visible, ahead) -> (visible + ahead).map { it.key.mediaId } }

  /** La griglia scende di una riga: la sonda della finestra delle miniature cambia e il piano si rifa'. */
  private fun scrollOneRow(state: MediaGridState) {
    composeRule.runOnUiThread {
      state.listState.requestScrollToItem(state.listState.firstVisibleItemIndex + 1, state.listState.firstVisibleItemScrollOffset)
    }
    composeRule.waitForIdle()
  }

  /** Una Libreria oltre `GridLayoutStore.SyncLimit`: i layout delle viste nuove si impaginano su [layoutThread]. */
  private fun largeGrid(loader: ControlledThumbnailLoader, layoutThread: java.util.concurrent.ExecutorService): MediaGridState {
    val (state, _) = syntheticGrid(count = GridLayoutStore.SyncLimit + 500, loader = loader, layoutDispatcher = layoutThread.asCoroutineDispatcher())
    show(state)
    composeRule.waitUntil(5_000L) { state.layout != null }
    composeRule.waitForIdle()
    return state
  }

  /** Il filo dei layout resta occupato finche' [CountDownLatch.countDown]: la vista nuova non si impagina e la griglia disegna quella vecchia. */
  private fun holdLayouts(layoutThread: java.util.concurrent.ExecutorService): CountDownLatch =
    CountDownLatch(1).also { hold -> layoutThread.execute { hold.await() } }

  /** La pressione lunga ferma su [point] in due tempi: dito giu' oltre la pressione lunga, [between], poi il rilascio. */
  private fun stillLongPressAround(point: Offset, between: () -> Unit) {
    composeRule.onRoot().performTouchInput {
      down(point)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      move()
    }
    composeRule.waitForIdle()
    between()
    composeRule.waitForIdle()
    composeRule.onRoot().performTouchInput { up() }
    composeRule.waitForIdle()
  }

  /** La vista di [state] senza [id]: la Libreria visibile dopo che il catalogo l'ha nascosto (i nascosti non sono mai nella vista, E-H1). */
  private fun viewWithout(state: MediaGridState, id: MediaId): TimelineView {
    val snapshot = state.view.snapshot
    val kept = (0 until snapshot.size).filter { snapshot.idAt(it) != id }
    return InMemoryTimelineView(snapshot.subsetOf(kept, snapshot.seq + 1), LibraryFilter.ALL)
  }

  @Test
  fun b8r5_p2_stessoSegnapostoPerLeCelleGiaPresentiEQuelleEntrantiInChiaro() = checkRevokedTint(dark = false)

  @Test
  fun b8r5_p2_stessoSegnapostoPerLeCelleGiaPresentiEQuelleEntrantiInScuro() = checkRevokedTint(dark = true)

  private fun checkRevokedTint(dark: Boolean) {
    val (state, _) = syntheticGrid(level = GridLevel.ALL)
    composeRule.showThemed(dark = dark) {
      host = LocalView.current
      MediaGrid(state, contentPadding = padding)
    }
    val (_, present) = visibleCell(state)
    val snapshot = state.view.snapshot
    composeRule.runOnIdle {
      state.fastScrolling = true
      state.view = InMemoryTimelineView(snapshot.subsetOf(emptyList(), snapshot.seq + 1), LibraryFilter.ALL)
    }
    val expected = pixelAt(present)
    composeRule.runOnIdle { state.listState.requestScrollToItem(0) }
    composeRule.waitForIdle()
    val (_, entering) = visibleCell(state)
    assertThat(pixelAt(entering)).isEqualTo(expected)
  }

  @Test
  fun b8r5_primoDisegnoDopoLaRevocaNonRipeteLaBitmapNeanchePrimaDelSideEffect() {
    val loader = ControlledThumbnailLoader()
    val (state, _) = syntheticGrid(loader = loader)
    show(state, hosted = false)
    val (id, point) = visibleCell(state)
    deliver(loader, state, id, android.graphics.Color.RED)
    assertThat(isRed(pixelAt(point))).isTrue()
    val next = viewWithout(state, id)
    composeRule.runOnUiThread {
      state.view = next
      // Stessa chiamata sul filo della UI, senza ricomposizione, notifica agli osservatori o attesa del layout.
      assertThat(isRed(drawPixel(point))).isFalse()
      assertThat(state.interaction.excluded?.invoke(id)).isTrue()
    }
  }

  @Test
  fun b8r5_inRtlIlMenuSollevaLaCellaDiSinistraSulloStessoLatoFisico() {
    val (state, _) = syntheticGrid()
    show(state, direction = LayoutDirection.Rtl)
    val (id, point) = visibleCell(state, column = 0)
    stillLongPress(point)
    assertThat(state.interaction.hiddenKey).isEqualTo(id)
    val preview = composeRule.onAllNodesWithTag(GridCellMenuTags.LivePreview, useUnmergedTree = true)
      .fetchSemanticsNodes().single().boundsInRoot
    assertThat(preview.center.x).isLessThan(state.viewport.width / 2f)
  }

  @Test
  fun laPressioneLungaFermaApreIlMenuDellaCellaSenzaSelezionare() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)

    stillLongPress(point)

    assertThat(menuShown()).isTrue()
    assertThat(asked).contains(id)
    assertThat(state.selecting).isFalse()
    assertThat(state.selection.selected.value.ids).isEmpty()
    // La cella vera lascia il posto alla card sollevata, come per il viewer.
    assertThat(state.interaction.hiddenKey).isEqualTo(id)
  }

  @Test
  fun selezionaDalMenuEntraInSelezioneConLaCella() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)
    stillLongPress(point)

    composeRule.onNodeWithText(SelectLabel).performClick()
    composeRule.waitForIdle()

    assertThat(state.selecting).isTrue()
    assertThat(state.selection.selected.value.ids).containsExactly(id)
    assertThat(menuShown()).isFalse()
    assertThat(state.interaction.hiddenKey).isNull()
  }

  @Test
  fun unAzioneDelMenuValeSoloPerLaCellaPremuta() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)
    stillLongPress(point)

    composeRule.onNodeWithText(ShareLabel).performClick()
    composeRule.waitForIdle()

    assertThat(shared).containsExactly(id)
    assertThat(state.selecting).isFalse()
    assertThat(state.interaction.hiddenKey).isNull()
  }

  @Test
  fun laPressioneLungaCheSiMuoveSelezionaTrascinandoSenzaMenu() {
    val (state, _) = syntheticGrid(count = 1_200)
    show(state)
    // Una fila con almeno quattro celle: si parte dalla prima e si trascina di 2,4 celle (come `MediaGridBehaviourTest`).
    val (fourth, fourthCenter) = visibleCell(state, column = 3)
    val l = state.layout!!
    val position = l.positionOfViewIndex(state.view.viewIndexOf(fourth)) - 3
    val id = state.idAt(position)!!
    val width = l.itemWidth(position).toFloat()
    val start = Offset(l.itemLeft(position) + width / 2f, fourthCenter.y)

    composeRule.onRoot().performTouchInput {
      down(start)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      move()
      for (i in 1..10) moveTo(start + Offset(width * 2.4f * i / 10, 0f))
      up()
    }
    composeRule.waitForIdle()

    assertThat(menuShown()).isFalse()
    assertThat(asked).isEmpty()
    assertThat(state.selecting).isTrue()
    assertThat(state.selection.selected.value.size).isEqualTo(3)
    assertThat(id in state.selection.selected.value).isTrue()
  }

  @Test
  fun inSelezioneLaPressioneLungaRestaQuellaDiSempre() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (other, _) = visibleCell(state, column = 0)
    val (id, point) = visibleCell(state, column = 1)
    composeRule.runOnIdle {
      state.startSelecting()
      state.selection.toggle(other)
    }
    composeRule.waitForIdle()

    stillLongPress(point)

    assertThat(menuShown()).isFalse()
    assertThat(asked).isEmpty()
    assertThat(state.selection.selected.value.ids).containsAtLeast(other, id)
  }

  @Test
  fun senzaHostIlRilascioFermoSelezionaComePrima() {
    val (state, _) = syntheticGrid(count = 600)
    show(state, hosted = false)
    val (id, point) = visibleCell(state)

    stillLongPress(point)

    assertThat(menuShown()).isFalse()
    assertThat(state.selecting).isTrue()
    assertThat(state.selection.selected.value.ids).containsExactly(id)
  }

  @Test
  fun unAnnullamentoDelSistemaNonApreIlMenuENonSeleziona() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (_, point) = visibleCell(state)

    composeRule.onRoot().performTouchInput {
      down(point)
      advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
      move()
      cancel()
    }
    composeRule.waitForIdle()

    assertThat(menuShown()).isFalse()
    assertThat(state.selecting).isFalse()
  }

  @Test
  fun b8_ilMediaNascostoConIlMenuApertoChiudeIlMenuESpegneAnteprimaEVoci() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)
    stillLongPress(point)
    assertThat(menuShown()).isTrue()
    assertThat(state.interaction.hiddenKey).isEqualTo(id)

    // Un'altra finestra (o la sincronizzazione dei dati personali) nasconde la foto: la vista autorizzata non la contiene piu'.
    composeRule.runOnUiThread { state.view = viewWithout(state, id) }
    composeRule.waitForIdle()

    // Il menu si e' chiuso da solo: niente voci da toccare, la cella non e' piu' sostituita dalla card sollevata (l'ancora con la miniatura
    // ricordata se n'e' andata con il bersaglio del menu).
    assertThat(menuShown()).isFalse()
    assertThat(state.interaction.hiddenKey).isNull()
    assertThat(shared).isEmpty()
    assertThat(state.selecting).isFalse()

    // Il menu non e' rimasto "occupato": una pressione su un'altra cella visibile lo riapre, su un media della vista nuova.
    val (_, otherPoint) = visibleCell(state, column = 0)
    stillLongPress(otherPoint)
    assertThat(menuShown()).isTrue()
    val reopened = state.interaction.hiddenKey as? MediaId
    assertThat(reopened).isNotNull()
    assertThat(reopened).isNotEqualTo(id)
    assertThat(state.view.viewIndexOf(reopened!!)).isAtLeast(0)
  }

  @Test
  fun b8_conUnaLibreriaGrandeLaCellaRevocataRestaVuotaFinoAlLayoutDellaVistaNuova() {
    // Sign-off Wave B (round 3): oltre `GridLayoutStore.SyncLimit` il layout della vista nuova si impagina fuori dal thread principale e la griglia,
    // intanto, disegna ancora la vista vecchia (`shownView`) con la cella revocata. La cella deve restare vuota (mai la miniatura) fino ad allora.
    val layoutThread = Executors.newSingleThreadExecutor()
    try {
      val (state, _) = syntheticGrid(count = GridLayoutStore.SyncLimit + 500, layoutDispatcher = layoutThread.asCoroutineDispatcher())
      show(state)
      composeRule.waitUntil(5_000L) { state.layout != null }
      composeRule.waitForIdle()
      val (id, point) = visibleCell(state)
      stillLongPress(point)
      assertThat(menuShown()).isTrue()
      assertThat(state.interaction.hiddenKey).isEqualTo(id)

      // Il filo dei layout resta occupato: la vista nuova non si impagina, e la griglia disegna ancora quella vecchia.
      val hold = CountDownLatch(1)
      layoutThread.execute { hold.await() }
      composeRule.runOnUiThread { state.view = viewWithout(state, id) }
      composeRule.waitForIdle()

      assertThat(menuShown()).isFalse()
      assertThat(state.shownView.viewIndexOf(id)).isAtLeast(0)
      // Wave B (B8, round 4): la cella la tiene vuota l'esclusione della griglia; il menu restituisce subito la chiave temporanea.
      assertThat(state.interaction.excluded?.invoke(id)).isTrue()
      assertThat(state.interaction.hiddenKey).isNull()
      assertThat(shared).isEmpty()

      // Il layout nuovo arriva: la vista disegnata perde il media, e l'esclusione sparisce (la griglia non lo contiene piu').
      hold.countDown()
      composeRule.waitUntil(5_000L) { state.shownView.viewIndexOf(id) < 0 }
      composeRule.waitForIdle()
      assertThat(state.interaction.excluded).isNull()
      assertThat(state.interaction.hiddenKey).isNull()
    } finally {
      layoutThread.shutdownNow()
    }
  }

  @Test
  fun b8_ilMediaCheEsceMentreSiAspettaLAncoraNonApreMaiIlMenu() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)
    // La foto esce dalla vista nell'istante del rilascio, dopo il controllo delle voci e prima che l'ancora sia posata sulla cella.
    onAsk = { s, askedId ->
      if (askedId == id) {
        onAsk = { _, _ -> }
        s.view = viewWithout(s, askedId)
      }
    }

    stillLongPress(point)

    assertThat(asked).contains(id)
    // Il menu non si e' mai aperto, e nemmeno il ripiego della selezione ha scelto un media che non si vede piu'.
    assertThat(menuShown()).isFalse()
    assertThat(state.interaction.hiddenKey).isNull()
    assertThat(state.selecting).isFalse()
    assertThat(state.selection.selected.value.ids).isEmpty()
  }

  @Test
  fun b8_anteprimaVivaSiSvuotaSulPrimoFotogrammaDiUscitaPrimaCheLAnimazioneFinisca() {
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)
    stillLongPress(point)
    assertThat(menuShown()).isTrue()
    assertThat(composeRule.onAllNodesWithTag(GridCellMenuTags.LivePreview, useUnmergedTree = true).fetchSemanticsNodes()).isNotEmpty()

    // Blocchiamo l'orologio di Compose: l'animazione di uscita del menu (~300 ms) NON arriva a fine corsa, avanziamo solo 2 fotogrammi (~32 ms).
    composeRule.mainClock.autoAdvance = false
    try {
      composeRule.runOnUiThread {
        state.view = viewWithout(state, id)
        Snapshot.sendApplyNotifications()
      }
      composeRule.mainClock.advanceTimeByFrame()
      composeRule.mainClock.advanceTimeByFrame()
      // L'anteprima viva si e' gia' svuotata sul primo giro di ricomposizione (zero pixel registrati nell'ancora), mentre l'uscita e' ancora in corso.
      assertThat(composeRule.onAllNodesWithTag(GridCellMenuTags.LivePreview, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
    } finally {
      composeRule.mainClock.autoAdvance = true
    }
    composeRule.waitForIdle()
    assertThat(menuShown()).isFalse()
  }

  @Test
  fun b8_unaVoceToccataQuandoIlMediaNonEPiuNellaVistaNonFaNiente() {
    val id = MediaId("00000000-0000-4000-8000-000000000b08")
    var allowed = true
    val ran = mutableListOf<String>()
    val guarded = authorizedActions(
      id,
      listOf(
        FluidContextAction(label = ShareLabel) { ran += ShareLabel },
        FluidContextAction(label = "Altro", children = listOf(FluidContextAction(label = SelectLabel) { ran += SelectLabel }), onClick = {}),
      ),
    ) { allowed && it == id }

    guarded[0].onClick()
    guarded[1].children[0].onClick()
    assertThat(ran).containsExactly(ShareLabel, SelectLabel).inOrder()

    allowed = false
    guarded[0].onClick()
    guarded[1].children[0].onClick()
    assertThat(ran).containsExactly(ShareLabel, SelectLabel).inOrder()
    // Le voci restano quelle di prima (etichette, sottomenu): cambia solo il controllo al tocco.
    assertThat(guarded.map { it.label }).containsExactly(ShareLabel, "Altro").inOrder()
  }

  @Test
  fun b8r4_ilMenuDiUnAltraCellaOIlViewerNonRendonoVisibileLaCellaRevocata() {
    // Revisione Wave B (round 4): `releaseHidden(A)` teneva `hiddenKey = A` finche' la vista disegnata conteneva A; il menu di B (o il viewer con
    // `hide(B)`) spostava la chiave su B e la cella di A tornava a disegnare la miniatura ricordata, con il layout nuovo ancora da impaginare.
    val loader = ControlledThumbnailLoader()
    val layoutThread = Executors.newSingleThreadExecutor()
    try {
      val state = largeGrid(loader, layoutThread)
      val (b, bPoint) = visibleCell(state, column = 0)
      val (a, aPoint) = visibleCell(state, column = 1)
      deliver(loader, state, a, android.graphics.Color.RED)
      assertThat(isRed(pixelAt(aPoint))).isTrue()

      stillLongPress(aPoint)
      assertThat(menuShown()).isTrue()
      val hold = holdLayouts(layoutThread)
      composeRule.runOnUiThread { state.view = viewWithout(state, a) }
      composeRule.waitForIdle()
      assertThat(menuShown()).isFalse()
      assertThat(state.shownView.viewIndexOf(a)).isAtLeast(0)
      val revokedAt = loader.windows.size

      // Il menu di B prende la chiave temporanea: A resta escluso, B no.
      stillLongPress(bPoint)
      assertThat(menuShown()).isTrue()
      assertThat(state.interaction.hiddenKey).isEqualTo(b)
      assertThat(state.interaction.excluded?.invoke(a)).isTrue()
      assertThat(state.interaction.excluded?.invoke(b)).isFalse()
      composeRule.onNodeWithText(ShareLabel).performClick()
      composeRule.waitForIdle()
      assertThat(shared).containsExactly(b)
      assertThat(state.interaction.hiddenKey).isNull()
      // A menu chiuso la cella di A non torna alla miniatura, e nemmeno col viewer che nasconde un'altra cella.
      assertThat(isRed(pixelAt(aPoint))).isFalse()
      composeRule.runOnUiThread { state.viewerAnchor.hide(b) }
      assertThat(isRed(pixelAt(aPoint))).isFalse()
      composeRule.runOnUiThread { state.viewerAnchor.hide(null) }
      assertThat(isRed(pixelAt(aPoint))).isFalse()

      // Dopo la revoca nessuna finestra chiede A, nemmeno quella di una riga piu' in giu' (fatta sulla vista disegnata, che contiene ancora A).
      val beforeScroll = loader.windows.size
      scrollOneRow(state)
      composeRule.waitUntil(5_000L) { loader.windows.size > beforeScroll }
      assertThat(state.shownView.viewIndexOf(a)).isAtLeast(0)
      assertThat(loader.windows.size).isGreaterThan(revokedAt)
      assertThat(requestedSince(loader, revokedAt)).doesNotContain(a)
      assertThat(requestedSince(loader, revokedAt)).contains(b)

      hold.countDown()
      composeRule.waitUntil(5_000L) { state.shownView.viewIndexOf(a) < 0 }
      composeRule.waitForIdle()
      assertThat(state.interaction.excluded).isNull()
    } finally {
      layoutThread.shutdownNow()
    }
  }

  @Test
  fun b8r4_nascondiDaUnAltraFinestraSenzaMenuEscludeLaCellaColLayoutTrattenuto() {
    // Nessun menu e nessun `hiddenKey`: la foto si nasconde da un'altra finestra mentre la griglia disegna ancora la vista vecchia.
    val loader = ControlledThumbnailLoader()
    val layoutThread = Executors.newSingleThreadExecutor()
    try {
      val state = largeGrid(loader, layoutThread)
      val (b, bPoint) = visibleCell(state, column = 0)
      val (a, aPoint) = visibleCell(state, column = 1)
      deliver(loader, state, a, android.graphics.Color.RED)
      deliver(loader, state, b, android.graphics.Color.GREEN)
      assertThat(isRed(pixelAt(aPoint))).isTrue()

      val hold = holdLayouts(layoutThread)
      composeRule.runOnUiThread { state.view = viewWithout(state, a) }
      composeRule.waitForIdle()
      val revokedAt = loader.windows.size

      assertThat(state.shownView.viewIndexOf(a)).isAtLeast(0)
      assertThat(state.interaction.hiddenKey).isNull()
      assertThat(state.interaction.excluded?.invoke(a)).isTrue()
      // La cella di A e' vuota (il segnaposto della palette), quella accanto mostra la sua miniatura come prima.
      assertThat(isRed(pixelAt(aPoint))).isFalse()
      assertThat(isGreen(pixelAt(bPoint))).isTrue()
      // In selezione, un tocco sulla cella vuota non sceglie il media revocato (la selezione si e' gia' ripulita al cambio di vista).
      composeRule.runOnUiThread { state.startSelecting() }
      composeRule.waitForIdle()
      composeRule.onRoot().performTouchInput { click(aPoint) }
      composeRule.waitForIdle()
      assertThat(state.selection.selected.value.ids).doesNotContain(a)
      composeRule.runOnUiThread { state.stopSelecting() }
      composeRule.waitForIdle()

      val beforeScroll = loader.windows.size
      scrollOneRow(state)
      composeRule.waitUntil(5_000L) { loader.windows.size > beforeScroll }
      assertThat(requestedSince(loader, revokedAt)).doesNotContain(a)
      hold.countDown()
    } finally {
      layoutThread.shutdownNow()
    }
  }

  @Test
  fun b8r4_alRiallineamentoLEsclusioneSparisceELeCelleSiDisegnanoComePrima() {
    val loader = ControlledThumbnailLoader()
    val layoutThread = Executors.newSingleThreadExecutor()
    try {
      val state = largeGrid(loader, layoutThread)
      val (b, _) = visibleCell(state, column = 0)
      val (a, _) = visibleCell(state, column = 1)
      deliver(loader, state, b, android.graphics.Color.GREEN)
      val hold = holdLayouts(layoutThread)
      composeRule.runOnUiThread { state.view = viewWithout(state, a) }
      composeRule.waitForIdle()
      assertThat(state.interaction.excluded?.invoke(a)).isTrue()

      hold.countDown()
      composeRule.waitUntil(5_000L) { state.shownView.viewIndexOf(a) < 0 }
      composeRule.waitForIdle()
      assertThat(state.shownView).isSameInstanceAs(state.view)
      assertThat(state.interaction.excluded).isNull()
      // B, che resta nella vista, si disegna ancora con la sua miniatura nel layout nuovo.
      val bounds = state.cellBoundsInGrid(b)!!
      assertThat(isGreen(pixelAt(bounds.center))).isTrue()
    } finally {
      layoutThread.shutdownNow()
    }
  }

  @Test
  fun b8r4_senzaRitardoNessunaEsclusione() {
    // Una Libreria piccola impagina la vista nuova sul posto: la vista disegnata non resta mai indietro e l'esclusione non si imposta.
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (a, _) = visibleCell(state)
    composeRule.runOnUiThread { state.view = viewWithout(state, a) }
    composeRule.waitForIdle()
    assertThat(state.shownView).isSameInstanceAs(state.view)
    assertThat(state.interaction.excluded).isNull()
  }

  @Test
  fun b8r4_ilMediaCheEsceFraPressioneERilascioNonSiSelezionaNeLuiNeIlVicino() {
    // Revisione Wave B (round 4): `request()` rifiutava il media revocato con `false` e il chiamante ripiegava su `beginDragSelect(hit)`, cioe'
    // selezionava la posizione premuta: il media revocato col layout vecchio, o il vicino che ha preso il suo posto col layout nuovo.
    val (state, _) = syntheticGrid(count = 600)
    show(state)
    val (id, point) = visibleCell(state)

    stillLongPressAround(point) { composeRule.runOnUiThread { state.view = viewWithout(state, id) } }

    assertThat(menuShown()).isFalse()
    assertThat(state.selecting).isFalse()
    assertThat(state.selection.selected.value.ids).isEmpty()
  }

  @Test
  fun b8r4_ilRipiegoSenzaMenuSelezionaIlMediaPremutoAncheSeLaVistaLoSposta() {
    // Senza host il rilascio fermo seleziona; se intanto una vista nuova ha spostato le celle, si seleziona il media premuto, non la posizione.
    val (state, _) = syntheticGrid(count = 600)
    show(state, hosted = false)
    val (id, point) = visibleCell(state, column = 1)
    val pressed = state.layout!!.positionOfViewIndex(state.view.viewIndexOf(id))
    val left = state.idAt(pressed - 1)!!

    stillLongPressAround(point) {
      composeRule.runOnUiThread { state.view = viewWithout(state, left) }
      composeRule.waitForIdle()
      // La posizione premuta ora e' di un altro media: quello premuto si e' spostato di un posto.
      assertThat(state.idAt(pressed)).isNotEqualTo(id)
    }

    assertThat(state.selecting).isTrue()
    assertThat(state.selection.selected.value.ids).containsExactly(id)
  }

  private companion object {
    const val SelectLabel = "Seleziona"
    const val ShareLabel = "Condividi"
  }
}
