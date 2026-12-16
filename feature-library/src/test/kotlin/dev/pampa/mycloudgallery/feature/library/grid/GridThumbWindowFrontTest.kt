package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidengine.ui.theme.LocalFluidRouteFront
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import dev.pampa.mycloudgallery.core.model.MediaId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave B1 (R38, `FluidTabPages`): la finestra delle miniature e' **della griglia davanti**. Il caricatore ne ha una sola per tutti (vince l'ultima
 * chiamata): una griglia in una scheda nascosta resta composta e misurata, ma non manda finestre (annullerebbe quella della scheda in vista);
 * tornata davanti, rimanda subito la sua.
 *
 * Wave B (B7, round 4): anche un piano **gia' in calcolo** quando la griglia va dietro non si consegna. `collectLatest` annulla il lavoro, ma la
 * notifica di `snapshotFlow` arriva dopo che il piano finito ha ripreso sul thread principale: la griglia rilegge `front` prima di consegnare.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridThumbWindowFrontTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private val padding = PaddingValues(top = 100.dp, bottom = 120.dp)
  private var page by mutableStateOf(GRID)
  private var scope: CoroutineScope? = null

  @Test
  fun laGrigliaNascostaNonMandaFinestreETornataDavantiRimandaLaSua() {
    val loader = ControlledThumbnailLoader()
    val (state, _) = syntheticGrid(count = 1_200, loader = loader)
    composeRule.showThemed {
      scope = rememberCoroutineScope()
      FluidTabPages(selected = page, modifier = Modifier.fillMaxSize()) { key ->
        if (key == GRID) MediaGrid(state = state, contentPadding = padding) else Text(OTHER)
      }
    }
    composeRule.waitForIdle()
    assertThat(loader.windows).isNotEmpty()

    page = OTHER
    composeRule.waitForIdle()
    val whileHidden = loader.windows.size
    // Nascosta, la griglia si muove ancora (salta ai piu' vecchi): niente finestre al caricatore.
    composeRule.runOnIdle { scope!!.launch { state.listState.scrollToItem(0) } }
    composeRule.waitForIdle()
    assertThat(loader.windows.size).isEqualTo(whileHidden)

    page = GRID
    composeRule.waitForIdle()
    // `followThumbWindow` calcola il piano su `Dispatchers.Default`: aspettiamo che posti la finestra nuova al caricatore.
    composeRule.waitUntil(5_000L) { loader.windows.size > whileHidden }
    assertThat(loader.windows.size).isGreaterThan(whileHidden)
    // La finestra rimandata e' quella di dove si e' adesso: in cima, sui piu' vecchi.
    val (visible, _) = loader.windows.last()
    assertThat(visible).isNotEmpty()
  }

  @Test
  fun b7_unaGrigliaPosataDietroNonMandaNemmenoLaPrimaFinestra_eDavantiLaManda() {
    // Sign-off Wave B (round 3): `onPlaced` mandava la prima finestra (`sendFirstWindow`) anche a una griglia posata dietro (una pagina che entra
    // durante una transizione, una scheda nascosta), sostituendo la finestra condivisa di chi e' davanti.
    val loader = ControlledThumbnailLoader()
    val (state, _) = syntheticGrid(count = 1_200, loader = loader)
    val front = mutableStateOf(false)
    composeRule.showThemed {
      CompositionLocalProvider(LocalFluidRouteFront provides front) {
        MediaGrid(state = state, contentPadding = padding)
      }
    }
    composeRule.waitForIdle()
    assertThat(state.layout).isNotNull()
    assertThat(loader.windows).isEmpty()

    composeRule.runOnIdle { front.value = true }
    composeRule.waitForIdle()
    composeRule.waitUntil(5_000L) { loader.windows.isNotEmpty() }
    assertThat(loader.windows.last().first).isNotEmpty()
  }

  /**
   * Il dispatcher del piano delle miniature ([MediaGridState.planDispatcher]) che riproduce la corsa in modo deterministico: esegue il piano sul
   * posto e, se armato, cambia la pagina o la vista appena il piano è pronto, prima che la griglia riprenda. E' l'ordine della corsa vera: il piano
   * finito su `Dispatchers.Default` riprende sul thread principale con la griglia gia' dietro, quando `collectLatest` non ha ancora ricevuto da
   * `snapshotFlow` il cambio di `front` (ne' annullato il lavoro).
   */
  private class AfterPlanDispatcher(private val afterPlan: () -> Unit) : CoroutineDispatcher() {
    var armed = false
    var flipped = 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
      block.run()
      if (armed) {
        armed = false
        flipped++
        afterPlan()
      }
    }
  }

  @Test
  fun b8r5_unPianoProntoNonPubblicaIdRevocatiNeMiniatureAncheSeRestaDavanti() {
    val loader = ControlledThumbnailLoader()
    lateinit var revoke: () -> Unit
    val planner = AfterPlanDispatcher { revoke() }
    val (state, _) = syntheticGrid(count = 1_200, loader = loader, planDispatcher = planner)
    val snapshot = state.view.snapshot
    // Metà delle celle resta visibile a entrambe le estremità: sia il piano scartato sia il sostituto hanno lavoro.
    val next = InMemoryTimelineView(snapshot.subsetOf((0 until snapshot.size step 2).toList(), snapshot.seq + 1), LibraryFilter.ALL)
    composeRule.showThemed {
      scope = rememberCoroutineScope()
      MediaGrid(state = state, contentPadding = padding)
    }
    val before = loader.windows.size
    val published = mutableListOf<MediaId>()
    val observer = scope!!.launch(Dispatchers.Unconfined) {
      state.visibleIds.collect { ids -> if (state.view === next) published.addAll(ids) }
    }
    revoke = {
      state.fastScrolling = true
      state.view = next
    }
    planner.armed = true
    composeRule.runOnIdle { scope!!.launch { state.listState.scrollToItem(0) } }
    composeRule.waitForIdle()
    assertThat(planner.flipped).isEqualTo(1)
    observer.cancel()
    val delivered = loader.windows.drop(before).flatMap { (visible, ahead) -> visible + ahead }
    assertThat(delivered).isNotEmpty()
    assertThat(delivered.filter { next.viewIndexOf(it.key.mediaId) < 0 }).isEmpty()
    assertThat(published).isNotEmpty()
    assertThat(published.filter { next.viewIndexOf(it) < 0 }).isEmpty()
  }

  @Test
  fun b7r4_unPianoGiaInCalcoloNonSiConsegnaSeLaGrigliaVaDietroPrimaCheRiprenda() {
    val loader = ControlledThumbnailLoader()
    val front = mutableStateOf(true)
    val planner = AfterPlanDispatcher { front.value = false }
    val (state, _) = syntheticGrid(count = 1_200, loader = loader, planDispatcher = planner)
    composeRule.showThemed {
      scope = rememberCoroutineScope()
      CompositionLocalProvider(LocalFluidRouteFront provides front) {
        MediaGrid(state = state, contentPadding = padding)
      }
    }
    composeRule.waitUntil(5_000L) { loader.windows.isNotEmpty() }
    composeRule.waitForIdle()
    val before = loader.windows.size

    // La griglia salta ai piu' vecchi: il piano nuovo e' in calcolo quando la griglia va dietro (una scheda, una pagina che copre).
    planner.armed = true
    composeRule.runOnIdle { scope!!.launch { state.listState.scrollToItem(0) } }
    composeRule.waitForIdle()

    assertThat(planner.flipped).isEqualTo(1)
    assertThat(front.value).isFalse()
    // Il piano pronto non ha sostituito la finestra condivisa del caricatore (che e' di chi sta davanti adesso).
    assertThat(loader.windows.size).isEqualTo(before)

    // Tornata davanti, la griglia rimanda la sua finestra, da capo.
    composeRule.runOnIdle { front.value = true }
    composeRule.waitUntil(5_000L) { loader.windows.size > before }
    assertThat(loader.windows.last().first).isNotEmpty()
  }

  private companion object {
    const val GRID = "griglia"
    const val OTHER = "Un'altra scheda"
  }
}
