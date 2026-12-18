package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainerDiagnostics
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivity
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHost
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHostState
import dev.antigravity.fluidengine.ui.glass.backdrop.FluidGlassDiagnostics
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeTagPrefix
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.LibraryNasStatus
import dev.pampa.mycloudgallery.feature.library.collections.CollectionGridScreen
import dev.pampa.mycloudgallery.feature.library.collections.CollectionKind
import dev.pampa.mycloudgallery.feature.library.collections.testing.FakeCollectionsWorld
import dev.pampa.mycloudgallery.feature.library.collections.testing.fakeGridEnvironment
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.grid.showThemed
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La Libreria vera col morph dell'engine (richiesta di Alessio del 17/12/2026): lontano dai piu' recenti il tasto per tornarci **esce dalla capsula
 * dei comandi**, e ci **rientra** tornando in fondo o entrando in selezione. I comandi di sempre non si spostano mai, e finche' la griglia si muove
 * non parte niente.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h780dp-xhdpi")
class LibraryCommandsMorphTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  @Before
  fun start() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
    FluidGlassDiagnostics.forceShaderVerdictsForTesting(accept = true)
  }

  @After
  fun stop() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
  }

  private val activities = FluidActivityHostState()
  private var transfers = 0

  /** La ricerca aperta senza risultati: i pezzi in alto della Libreria lasciano il posto ai suoi. */
  private class Search : LibrarySearchLayer {
    override var active by mutableStateOf(false)
    override val showsResults get() = false
    override val coversLibrary get() = false

    @Composable
    override fun Top(backdrop: GlassBackdropState, modifier: Modifier) = Box(modifier)

    @Composable
    override fun Results(contentPadding: PaddingValues, modifier: Modifier) = Box(modifier)
  }

  private val search = Search()

  private fun show(activity: FluidActivity? = null): LibraryTabState {
    activity?.let(activities::publish)
    val state = syntheticLibraryState(level = GridLevel.DAYS, nas = LibraryNasStatus.UpToDate(atNasMillis = 1_000L))
    composeRule.showThemed {
      FluidActivityHost(activities) {
        Box(modifier = Modifier.fillMaxSize()) {
          LibraryTab(
            contentPadding = PaddingValues(bottom = FluidFloatingTabBarDefaults.ContentInset),
            backdropOut = {},
            onOpenViewer = {},
            onOpenSettings = {},
            onOpenTransfers = { transfers++ },
            state = state,
            search = search,
          )
        }
      }
    }
    advance(SettleMillis)
    return state
  }

  private fun advance(millis: Long) {
    var left = millis
    while (left > 0) {
      composeRule.mainClock.advanceTimeBy(Frame)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Frame))
      left -= Frame
    }
  }

  private fun scrollTo(state: LibraryTabState, index: Int) {
    composeRule.runOnIdle {
      state.grid.userScrolled = true
      state.grid.listState.requestScrollToItem(index, 0)
    }
    Snapshot.sendApplyNotifications()
    advance(StartMillis)
  }

  private fun tagged(name: String): List<SemanticsNode> =
    composeRule.onAllNodes(hasTestTag("$GalleryChromeTagPrefix$name"), useUnmergedTree = true).fetchSemanticsNodes()

  private val journey get() = FluidGlassContainerDiagnostics.lastJourney
  private val journeys get() = FluidGlassContainerDiagnostics.totalJourneys

  @Test
  fun ilTastoDeiRecentiEsceDallaCapsulaECiRientra() {
    val state = show()
    assertThat(tagged("oggi")).isEmpty()
    val select = tagged("seleziona").single().boundsInRoot
    val view = tagged("vista").single().boundsInRoot
    val still = journeys

    scrollTo(state, 0)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertWithMessage("un viaggio solo per tutto lo scorrimento").that(journeys - still).isEqualTo(1)
    assertThat(tagged("oggi")).hasSize(1)
    assertWithMessage("i comandi di sempre non si spostano").that(tagged("seleziona").single().boundsInRoot).isEqualTo(select)
    assertThat(tagged("vista").single().boundsInRoot).isEqualTo(view)

    composeRule.runOnIdle { state.grid.startSelecting() }
    Snapshot.sendApplyNotifications()
    // La capsula si stringe su «Fine» col tasto accanto, che ci rientra quando e' arrivata.
    advance(TurnMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "MergeIntoNeighbour" && it.mergesIntoId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(tagged("oggi")).isEmpty()
    assertThat(tagged("fine")).hasSize(1)

    composeRule.runOnIdle { state.grid.stopSelecting() }
    Snapshot.sendApplyNotifications()
    advance(TurnMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(tagged("oggi")).hasSize(1)
  }

  @Test
  fun ilTastoDeiRecentiPortaInFondoERientra() {
    val state = show()
    scrollTo(state, 0)
    advance(SettleMillis)
    composeRule.onNodeWithContentDescription("Torna ai più recenti").performClick()
    advance(JumpMillis)
    assertThat(tagged("oggi")).isEmpty()
    assertWithMessage("$journey").that(journey.any { it.change == "MergeIntoNeighbour" && it.mergesIntoId == "comandi" }).isTrue()
  }

  /**
   * La misura sul Tab S9 del 17/12/2026: un viaggio del vetro mentre la griglia scorre costa 5,6 punti di fotogrammi in ritardo. Finche' il dito
   * la muove (e nelle pause brevi fra una strisciata e l'altra) la capsula non cambia: il tasto nasce, e rientra, a griglia ferma.
   */
  @Test
  fun mentreSiScorreLaCapsulaNonCambia() {
    val state = show()
    composeRule.mainClock.autoAdvance = false
    val still = journeys
    drags(1)
    assertWithMessage("schermate dai piu' recenti").that(state.grid.screensFromNewest()).isGreaterThan(2.5f)
    advance(HoldMillis)
    assertWithMessage("col dito giu'").that(tagged("oggi")).isEmpty()
    assertThat(journeys).isEqualTo(still)
    composeRule.onRoot().performTouchInput { up() }
    advance(StartMillis)
    assertWithMessage("a griglia ferma: $journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(journeys - still).isEqualTo(1)

    drags(-1)
    assertWithMessage("schermate dai piu' recenti").that(state.grid.screensFromNewest()).isLessThan(1f)
    advance(HoldMillis)
    assertWithMessage("col dito giu'").that(tagged("oggi")).hasSize(1)
    assertThat(journeys - still).isEqualTo(1)
    composeRule.onRoot().performTouchInput { up() }
    advance(StartMillis)
    assertWithMessage("a griglia ferma: $journey").that(journey.any { it.change == "MergeIntoNeighbour" && it.mergesIntoId == "comandi" }).isTrue()
    advance(SettleMillis)
    assertThat(tagged("oggi")).isEmpty()
  }

  /** Sei strisciate di mezzo schermo con pause piu' brevi di un riposo; l'ultima resta col dito giu'. [way] 1 = verso le foto vecchie. */
  private fun drags(way: Int) {
    repeat(6) { n ->
      if (n > 0) {
        composeRule.onRoot().performTouchInput { up() }
        advance(PauseMillis)
      }
      composeRule.onRoot().performTouchInput { down(Offset(width * 0.4f, height * if (way > 0) 0.25f else 0.8f)) }
      repeat(12) {
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, way * height / 22f)) }
        advance(Frame)
      }
      // Il dito si ferma prima di alzarsi: nessun lancio.
      advance(PauseMillis)
    }
  }

  /** Un doppio tocco su «Seleziona»: il secondo cade sul tasto che sta rientrando, e la griglia deve restare dov'e'. */
  @Test
  fun ilDoppioToccoSuSelezionaNonPortaInFondo() {
    val state = show()
    scrollTo(state, 10)
    advance(SettleMillis)
    composeRule.mainClock.autoAdvance = false
    val at = tagged("seleziona").single().boundsInRoot.center
    for (tap in 1..2) {
      composeRule.onRoot().performTouchInput { click(at) }
      Snapshot.sendApplyNotifications()
      advance(DoubleTapMillis)
    }
    advance(JumpMillis)
    assertThat(state.grid.selecting).isTrue()
    assertThat(state.grid.listState.firstVisibleItemIndex).isEqualTo(10)
  }

  /** Il dito gia' appoggiato sul tasto quando comincia la selezione (dalla tastiera, o con un altro dito): alzarlo non porta via dalle foto. */
  @Test
  fun ilDitoGiaSulTastoNonPortaInFondo() {
    val state = show()
    scrollTo(state, 10)
    advance(SettleMillis)
    composeRule.mainClock.autoAdvance = false
    val at = tagged("oggi").single().boundsInRoot.center
    composeRule.onRoot().performTouchInput { down(at) }
    advance(StartMillis)
    composeRule.runOnUiThread { state.grid.startSelecting() }
    Snapshot.sendApplyNotifications()
    composeRule.onRoot().performTouchInput { up() }
    advance(JumpMillis)
    assertThat(state.grid.selecting).isTrue()
    assertThat(state.grid.listState.firstVisibleItemIndex).isEqualTo(10)
  }

  /** Con un'attivita' in corso la capsula ha tutti i suoi tasti: a 360 dp quello dei recenti resta dentro, e la data si legge intera. */
  @Test
  fun conUnAttivitaInCorsoIlTastoRestaNellaCapsula() {
    val state = show(FluidActivity.sync(id = "backup", title = "Backup"))
    assertThat(tagged("attivita")).hasSize(1)
    scrollTo(state, 0)
    advance(SettleMillis)
    assertThat(tagged("oggi")).hasSize(1)
    assertThat(FluidGlassContainerDiagnostics.lastRest.map { it.id }).containsExactly("comandi")
  }

  /** Scrive lo stato col tempo in mano al test: aspettare «che sia tutto fermo» farebbe finire lo scorrimento che si vuole guardare. */
  private fun change(block: () -> Unit) {
    composeRule.mainClock.autoAdvance = false
    composeRule.runOnUiThread(block)
    Snapshot.sendApplyNotifications()
  }

  /** Un dito che porta la griglia e resta giu'. */
  private fun drag(way: Int) {
    composeRule.onRoot().performTouchInput { down(Offset(width * 0.4f, height * if (way > 0) 0.3f else 0.75f)) }
    repeat(5) {
      composeRule.onRoot().performTouchInput { moveBy(Offset(0f, way * height / 20f)) }
      advance(Frame)
    }
  }

  /** «Fine» e subito una strisciata: il turno del tasto finisce a griglia in moto, e lui aspetta che si fermi. */
  @Test
  fun dopoFineIlTastoNonNasceScorrendo() {
    val state = show()
    scrollTo(state, 60)
    advance(SettleMillis)
    change { state.grid.startSelecting() }
    advance(SettleMillis)
    change { state.grid.stopSelecting() }
    advance(PauseMillis)
    drag(-1)
    advance(SettleMillis)
    assertThat(state.grid.inMotion).isTrue()
    assertThat(tagged("seleziona")).hasSize(1)
    assertWithMessage("col dito giu'").that(tagged("oggi")).isEmpty()
    composeRule.onRoot().performTouchInput { up() }
    advance(StartMillis)
    assertWithMessage("a griglia ferma: $journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == "comandi" }).isTrue()
  }

  /** Un backup che comincia o finisce mentre si scorre: la capsula gli apre e chiude il posto quando la griglia si ferma. A 360 dp vale due viaggi. */
  @Test
  fun unAttivitaCheVaEVieneScorrendoNonMuoveLaCapsula() {
    val state = show()
    scrollTo(state, 60)
    advance(SettleMillis)
    for (running in listOf(true, false)) {
      composeRule.mainClock.autoAdvance = false
      drag(-1)
      val still = journeys
      change { if (running) activities.publish(FluidActivity.sync(id = "backup", title = "Backup")) else activities.remove("backup") }
      advance(SettleMillis)
      assertThat(state.grid.inMotion).isTrue()
      assertWithMessage("col dito giu', attivita' $running").that(journeys).isEqualTo(still)
      assertThat(tagged("attivita")).hasSize(if (running) 0 else 1)
      composeRule.onRoot().performTouchInput { up() }
      advance(SettleMillis)
      assertThat(tagged("attivita")).hasSize(if (running) 1 else 0)
      assertThat(journeys).isGreaterThan(still)
    }
  }

  /** La nuvola che va via mentre si scorre: il suo posto si chiude quando la griglia si ferma. */
  @Test
  fun laNuvolaCheVaViaScorrendoNonMuoveLaCapsula() {
    val state = show()
    scrollTo(state, 60)
    advance(SettleMillis)
    assertThat(tagged("nuvola")).hasSize(1)
    drag(-1)
    val still = journeys
    change { cloud(state, LibraryNasStatus.Idle) }
    advance(SettleMillis)
    assertThat(state.grid.inMotion).isTrue()
    assertThat(journeys).isEqualTo(still)
    assertThat(tagged("nuvola")).hasSize(1)
    composeRule.onRoot().performTouchInput { up() }
    advance(SettleMillis)
    assertThat(tagged("nuvola")).isEmpty()
  }

  /** Tornando in fondo mentre la nuvola va via, tasto e capsula cambiano insieme: il tasto rientra lo stesso, dopo di lei, e non svanisce sul posto. */
  @Test
  fun tornandoInFondoMentreVaViaLaNuvolaIlTastoRientra() {
    assertReturnsWhile { cloud(it, LibraryNasStatus.Idle) }
    assertThat(tagged("nuvola")).isEmpty()
  }

  /** Lo stesso quando finisce un'attivita', su un telefono dove il tasto con l'attivita' sta ancora fuori dalla capsula. */
  @Test
  @Config(qualifiers = "w412dp-h915dp-xhdpi")
  fun tornandoInFondoMentreFinisceUnAttivitaIlTastoRientra() {
    assertReturnsWhile(FluidActivity.sync(id = "backup", title = "Backup")) { activities.remove("backup") }
    assertThat(tagged("attivita")).isEmpty()
  }

  private fun assertReturnsWhile(activity: FluidActivity? = null, meanwhile: (LibraryTabState) -> Unit) {
    val state = show(activity)
    scrollTo(state, 0)
    advance(SettleMillis)
    assertThat(tagged("oggi")).hasSize(1)
    drag(-1)
    change {
      state.grid.listState.requestScrollToItem(Int.MAX_VALUE / 2, 0)
      meanwhile(state)
    }
    advance(PauseMillis)
    composeRule.onRoot().performTouchInput { up() }
    val changes = ArrayList<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(tagged("oggi")).isEmpty()
    assertThat(changes).contains("MergeIntoNeighbour")
    assertThat(changes).doesNotContain("Dematerialize")
  }

  /**
   * Un'attivita' che finisce mentre la griglia si muove: il suo tasto resta finche' la capsula non puo' cambiare, e toccato porta ai Trasferimenti,
   * non all'attivita' che non c'e' piu'.
   */
  @Test
  fun ilTastoDiUnAttivitaFinitaPortaAiTrasferimenti() {
    var opened = 0
    val state = show(FluidActivity.sync(id = "backup", title = "Backup", onOpen = { opened++ }))
    assertThat(tagged("attivita")).hasSize(1)
    change { state.grid.pinching = true }
    advance(PauseMillis)
    change { activities.remove("backup") }
    advance(SettleMillis)
    assertThat(tagged("attivita")).hasSize(1)
    composeRule.onAllNodes(hasTestTag("${GalleryChromeTagPrefix}attivita"), useUnmergedTree = true)[0].performClick()
    advance(PauseMillis)
    assertThat(opened).isEqualTo(0)
    assertThat(transfers).isEqualTo(1)
  }

  /** Dopo «Fine» con due dita giu' la griglia si muove anche senza scorrere: il tasto aspetta anche loro. */
  @Test
  fun dopoFineConDueDitaGiuIlTastoAspetta() {
    val state = show()
    scrollTo(state, 60)
    advance(SettleMillis)
    change { state.grid.startSelecting() }
    advance(SettleMillis)
    change {
      state.grid.stopSelecting()
      state.grid.pinching = true
    }
    advance(SettleMillis)
    assertThat(tagged("seleziona")).hasSize(1)
    assertThat(tagged("oggi")).isEmpty()
    change { state.grid.pinching = false }
    advance(StartMillis)
    assertThat(tagged("oggi")).hasSize(1)
  }

  private fun cloud(state: LibraryTabState, status: LibraryNasStatus) {
    (state.nas as MutableStateFlow<LibraryNasStatus>).value = status
  }

  /** La ricerca aperta e richiusa lontano dai recenti: il tasto c'era, e torna insieme agli altri senza nascere di nuovo. */
  @Test
  fun chiudendoLaRicercaIlTastoCeGia() {
    val state = show()
    scrollTo(state, 60)
    advance(SettleMillis)
    change { search.active = true }
    advance(SettleMillis)
    assertThat(tagged("oggi")).isEmpty()
    val still = journeys
    change { search.active = false }
    advance(3 * Frame)
    assertThat(tagged("seleziona")).hasSize(1)
    assertThat(tagged("oggi")).hasSize(1)
    advance(SettleMillis)
    assertThat(journeys).isEqualTo(still)
  }

  /** Un livello scelto dal menu e subito la selezione: il salto arriva in fondo, e per la pagina la griglia torna ferma. */
  @Test
  fun unLivelloSceltoPrimaDellaSelezioneArrivaInFondo() {
    val state = show()
    composeRule.mainClock.autoAdvance = false
    composeRule.onRoot().performTouchInput { click(tagged("vista").single().boundsInRoot.center) }
    advance(SettleMillis)
    val months = composeRule.onAllNodes(hasText("Mesi"), useUnmergedTree = true).fetchSemanticsNodes().last()
    composeRule.onRoot().performTouchInput { click(months.boundsInRoot.center) }
    advance(PauseMillis)
    assertThat(state.grid.level).isEqualTo(GridLevel.MONTHS)
    change { state.grid.startSelecting() }
    advance(SettleMillis)
    assertThat(state.grid.pinch.scale.value).isEqualTo(1f)
    assertThat(state.grid.inMotion).isFalse()
  }

  /** Con due dita giu' la griglia si muove anche senza scorrere: il tasto aspetta anche loro. */
  @Test
  fun conLeDitaCheNePizzicanoIlTastoNonNasce() {
    val state = show()
    change { state.grid.pinching = true }
    scrollTo(state, 0)
    advance(SettleMillis)
    assertThat(tagged("oggi")).isEmpty()
    change { state.grid.pinching = false }
    advance(StartMillis)
    assertThat(tagged("oggi")).hasSize(1)
  }

  /** Fra una schermata e mezza e due il tasto resta com'era: chi si ferma li' non lo vede andare e venire. */
  @Test
  fun fraUnaSchermataEMezzaEDueIlTastoRestaComEra() {
    val state = show()
    val between = (state.grid.listState.layoutInfo.totalItemsCount downTo 0).first { row ->
      scrollTo(state, row)
      state.grid.screensFromNewest() > 1.6f
    }
    assertThat(state.grid.screensFromNewest()).isLessThan(2f)
    advance(SettleMillis)
    assertWithMessage("salendo").that(tagged("oggi")).isEmpty()
    scrollTo(state, 0)
    advance(SettleMillis)
    assertThat(tagged("oggi")).hasSize(1)
    scrollTo(state, between)
    advance(SettleMillis)
    assertWithMessage("scendendo").that(tagged("oggi")).hasSize(1)
  }

  /** Alessio vuole vedere prima la Libreria: le altre pagine a griglia tengono la capsula di sempre. */
  @Test
  fun leAltrePagineTengonoLaCapsulaDiSempre() {
    val environment = fakeGridEnvironment()
    val items = FakeCollectionsWorld().source.items(CollectionKind.FAVORITES.filter!!)
    composeRule.showThemed {
      CollectionGridScreen(
        kind = CollectionKind.FAVORITES,
        items = items,
        environment = environment,
        onFavorite = { _, _ -> },
        onHide = {},
        onOpenViewer = {},
        onBack = {},
      )
    }
    advance(SettleMillis)
    assertThat(tagged("seleziona")).hasSize(1)
    assertThat(FluidGlassContainerDiagnostics.liveContainers).isEqualTo(0)
  }

  private companion object {
    const val Frame = 16L
    /** Oltre il riposo della griglia (`ChromeRestMillis`), a viaggio appena partito. */
    const val StartMillis = 240L

    /** Una pausa fra due strisciate, piu' breve del riposo. */
    const val PauseMillis = 64L
    const val HoldMillis = 600L
    const val SettleMillis = 1_500L

    /** Oltre il turno del tasto staccato (400 ms, `GalleryChromePlane.kt`), prima che il suo viaggio finisca. */
    const val TurnMillis = 560L
    const val DoubleTapMillis = 240L
    const val JumpMillis = 3_000L
  }
}
