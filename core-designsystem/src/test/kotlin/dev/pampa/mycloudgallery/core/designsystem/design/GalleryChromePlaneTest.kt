package dev.pampa.mycloudgallery.core.designsystem.design

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.FluidGlassAppearance
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainer
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainerDiagnostics
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.FluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassAppearance
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.LocalFluidSurfaceSide
import dev.antigravity.fluidengine.ui.fluid.fluidGlass
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.Add
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.glass.backdrop.FluidGlassDiagnostics
import dev.antigravity.fluidengine.ui.glass.field.FluidGlassProbeDiagnostics
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import java.time.Duration
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * I comandi sul piano di vetro dell'engine (richiesta di Alessio del 17/12/2026): il tasto che va e viene **nasce dalla capsula** accanto e ci
 * **rientra**, la capsula che cambia contenuto resta **lo stesso vetro** con un viaggio solo, e dove il piano non c'e' tutto resta com'era.
 *
 * Robolectric non disegna il vetro: si guarda chi nasce da chi nella diagnostica dell'engine. L'aspetto si guarda sul Tab S9.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryChromePlaneTest {

  /** La «Durata animazione» del sistema: la leggono sia l'engine per il viaggio sia il tema per la sua policy. */
  private var systemScale = 1f
  val composeRule = createComposeRule(effectContext = object : MotionDurationScale { override val scaleFactor: Float get() = systemScale })

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  private val detached = mutableStateOf(false)
  private val extra = mutableStateOf(false)
  private val another = mutableStateOf(false)
  /** Un tasto della capsula che ne diventa un altro della stessa misura: la capsula cambia, ma non si allarga e il vetro non viaggia. */
  private val swapped = mutableStateOf(false)
  private val selecting = mutableStateOf(false)
  private val crowded = mutableStateOf(false)
  private val moving = mutableStateOf(false)
  private val reduced = mutableStateOf(false)
  private val ink = mutableStateOf<Color?>(null)
  private val film = mutableStateOf<State<Float>?>(null)

  /** L'inchiostro che i comandi ricevono, e quante volte il loro contenuto e' nato. */
  private var shownInk = Color.Unspecified
  private var born = 0
  private var recents = 0
  private var host: View? = null

  /** Nei tasti nudi: i recenti tornano nella capsula insieme a tutta la riga, dopo «Fine». */
  private var fromSelection = false

  @Before
  fun start() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
    FluidGlassDiagnostics.forceShaderVerdictsForTesting(accept = true)
  }

  @After
  fun stop() {
    FluidGlassProbeDiagnostics.readerForTesting = null
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
  }

  private fun show(glass: Boolean = true, fontScale: Float = 1f, rtl: Boolean = false, model: FluidGlassModel = FluidGlassModel.Liquid) {
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings()) {
        val source = rememberGlassBackdrop()
        val policy = if (reduced.value) FluidMotionPolicy(durationScale = 0f) else LocalFluidMotionPolicy.current
        CompositionLocalProvider(
          LocalFluidMotionPolicy provides policy,
          LocalFluidGlassModel provides model,
          LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
          LocalDensity provides Density(LocalDensity.current.density, fontScale),
        ) {
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().glassBackdropSource(source).background(MaterialTheme.colorScheme.tertiary))
            val palette = GalleryChromeStyles.adaptivePalette()
            val style = GalleryChromeStyles.adaptive(GalleryLegibility.adapt(palette.unknown, palette))
            GalleryChromeCommands(
              style = ink.value?.let { style.copy(ink = it, filmAlpha = film.value) } ?: style,
              backdrop = if (glass) source else null,
              modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).testTag(Group),
              detached = GalleryChromeDetachedCommand(detached.value, selecting.value, crowded.value, { moving.value }, capsule = another.value to swapped.value) {
                GalleryChromeIconButton(icon = FluidIcons.Add, contentDescription = "Recenti", onClick = { recents++ }, modifier = Modifier.testTag(Detached))
              },
            ) {
              remember { born++ }
              val now = LocalGalleryChromeInk.current
              SideEffect { shownInk = now!! }
              GalleryChromeSwap(state = selecting.value, compact = { it }) { choosing ->
                if (choosing) {
                  GalleryChromeTextButton(label = "Fine", onClick = {}, modifier = Modifier.testTag(Done))
                } else {
                  GalleryChromeSlot(visible = another.value) { GalleryChromeIconButton(icon = FluidIcons.Add, contentDescription = "Nuvola", onClick = {}) }
                  GalleryChromeSlot(visible = extra.value) { GalleryChromeIconButton(icon = FluidIcons.Add, contentDescription = "Attivita", onClick = {}) }
                  GalleryChromeSlot(visible = true) {
                    GalleryChromeIconButton(icon = FluidIcons.Check, contentDescription = "Seleziona", onClick = {}, modifier = Modifier.testTag(Select))
                  }
                  GalleryChromeIconButton(icon = FluidIcons.Check, contentDescription = "Vista", onClick = {}, modifier = Modifier.testTag(View))
                }
              }
            }
          }
        }
      }
    }
    composeRule.waitForIdle()
    // Da qui il tempo passa solo con [advance]: aspettare «che sia tutto fermo» farebbe finire i viaggi e i turni che si vogliono guardare a meta'.
    composeRule.mainClock.autoAdvance = false
    advance(SettleMillis)
  }

  /** Fa passare [millis] a fotogrammi da 16 ms, col filo principale al passo (il viaggio dell'engine parte da li'). */
  private fun advance(millis: Long) {
    var left = millis
    while (left > 0) {
      composeRule.mainClock.advanceTimeBy(Frame)
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Frame))
      left -= Frame
    }
  }

  /** Scrive lo stato e lo consegna **subito** alla composizione: senza, dopo altre classi della suite, la scrittura poteva non arrivare. */
  private fun change(block: () -> Unit) {
    composeRule.runOnIdle(block)
    Snapshot.sendApplyNotifications()
    advance(StartMillis)
  }

  private fun bounds(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

  private val journey get() = FluidGlassContainerDiagnostics.lastJourney
  private val rest get() = FluidGlassContainerDiagnostics.lastRest
  private val journeys get() = FluidGlassContainerDiagnostics.totalJourneys
  private val retargets get() = FluidGlassContainerDiagnostics.totalRetargets

  @Test
  fun ilTastoCheArrivaNasceDallaCapsulaECiRientra() {
    show()
    assertWithMessage("a riposo c'e' solo la capsula: $rest").that(rest.map { it.id }).containsExactly(Commands)
    val view = bounds(View)

    change { detached.value = true }
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == Commands && it.toId == Alone }).isTrue()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
    // Le buone pratiche delle misure: un tasto tondo a se', alla distanza dei pezzi di chrome, coi comandi di sempre fermi al loro posto.
    val alone = rest.single { it.id == Alone }.bounds
    val commands = rest.single { it.id == Commands }.bounds
    assertWithMessage("tondo: $alone").that(alone.width).isWithin(1f).of(alone.height)
    assertWithMessage("a 8 dp dalla capsula: $alone, $commands").that(commands.left - alone.right).isWithin(1f).of(GalleryChromeDefaults.Gap.value * Px)
    assertThat(bounds(View)).isEqualTo(view)

    change { detached.value = false }
    assertWithMessage("$journey").that(journey.any { it.fromId == Alone && it.change == "MergeIntoNeighbour" && it.mergesIntoId == Commands }).isTrue()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
    assertThat(composeRule.onAllNodes(hasTestTag(Detached)).fetchSemanticsNodes()).isEmpty()
  }

  /** Una misura che cambia a ogni fotogramma farebbe ripartire il viaggio a ogni passo: qui ogni cambio e' un viaggio solo. */
  @Test
  fun laCapsulaCheGuadagnaUnTastoFaUnViaggioSoloNelloStessoVetro() {
    show()
    val view = bounds(View)
    change { extra.value = true }
    advance(SettleMillis)
    assertWithMessage("viaggi per un tasto in piu': $journey").that(journeys).isEqualTo(1)
    assertWithMessage("$journey").that(journey.single { it.toId == Commands }.fromId).isEqualTo(Commands)
    assertThat(bounds(View)).isEqualTo(view)

    change { extra.value = false }
    advance(SettleMillis)
    assertWithMessage("viaggi per un tasto in meno: $journey").that(journeys).isEqualTo(2)
    assertWithMessage("nessun viaggio ripartito a meta'").that(retargets).isEqualTo(0)
  }

  /**
   * La regia della selezione: la capsula si stringe su «Fine» col tasto che le scorre accanto, e quando e' arrivata lui ci rientra; uscendo si riapre,
   * e il tasto ne nasce. Nello stesso momento l'engine, che unisce solo i vetri vicini, lo farebbe svanire e ricomparire sul posto.
   */
  @Test
  fun inSelezioneIlTastoRientraDopoLaCapsulaEUscendoNeRinasce() {
    detached.value = true
    show()
    // Due, tre e quattro icone nella capsula: piu' ce ne sono, piu' strada fa fino a «Fine».
    for (icons in 2..4) {
      change {
        extra.value = icons > 2
        another.value = icons > 3
      }
      advance(SettleMillis)
      val before = journeys
      val turned = retargets
      change { selecting.value = true }
      assertWithMessage("la capsula parte subito: $journey").that(journey.single { it.toId == Commands }.fromId).isEqualTo(Commands)
      assertWithMessage("il tasto le scorre accanto: $journey").that(journey.single { it.toId == Alone }.fromId).isEqualTo(Alone)
      advance(TurnMillis)
      assertWithMessage("$icons icone: $journey").that(journey.any { it.fromId == Alone && it.change == "MergeIntoNeighbour" && it.mergesIntoId == Commands }).isTrue()
      advance(SettleMillis)
      assertWithMessage("viaggi per entrare in selezione").that(journeys - before).isEqualTo(1)
      assertWithMessage("ripartenze: solo il turno del tasto").that(retargets - turned).isEqualTo(1)
      val piece = rest.single()
      assertThat(piece.id).isEqualTo(Commands)
      assertWithMessage("il vetro avvolge «Fine»").that(piece.bounds.width)
        .isWithin(1f).of(bounds(Done).width + 2 * GalleryChromeDefaults.CapsulePadding.value * Px)
      assertThat(composeRule.onAllNodes(hasTestTag(Select)).fetchSemanticsNodes()).isEmpty()

      change { selecting.value = false }
      assertWithMessage("prima si riapre la capsula: $journey").that(journey.map { it.toId }).containsExactly(Commands)
      advance(TurnMillis)
      assertWithMessage("$icons icone: $journey").that(journey.any { it.toId == Alone && it.change == "BornFromNeighbour" && it.bornFromId == Commands }).isTrue()
      advance(SettleMillis)
      assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
    }
  }

  @Test
  fun uscendoDallaSelezioneLeIconeAspettanoIlVetro() {
    extra.value = true
    selecting.value = true
    showBare()
    change { selecting.value = false }
    assertCloudWaitsForExpansion()
  }

  @Test
  @Config(qualifiers = "w753dp-h1204dp-night-xhdpi")
  fun dopoFineLaNuvolaAspettaAncheInRtlConTestoGrande() {
    extra.value = true
    selecting.value = true
    showBare(rtl = true, fontScale = 2f)
    change { selecting.value = false }
    assertCloudWaitsForExpansion()
  }

  @Test
  fun dopoFineIlRitardoDellaNuvolaSegueLaScalaDelSistema() {
    systemScale = 2f
    selecting.value = true
    extra.value = true
    showBare()
    change { selecting.value = false }
    advance(2 * CloudHiddenMillis - StartMillis)
    assertThat(contrast(bounds(View))).isGreaterThan(200)
    assertThat(contrast(bounds(First))).isIn(1..8)
    advance(2 * (CloudFullMillis - CloudHiddenMillis))
    assertThat(contrast(bounds(First))).isGreaterThan(220)
  }

  /**
   * La capsula non resta vuota dopo «Fine» (Tab S9, 19/12/2026: 66-75 ms senza niente, poi 300 coi soli tre puntini). In ogni fotogramma si vede
   * qualcosa, almeno al 10%, e la spunta arriva prima della nuvola, che e' piu' lontana dal bordo fermo.
   */
  @Test
  fun dopoFineLaCapsulaNonRestaVuota() = assertNeverEmpty(cloudShown = 352L..368L)

  @Test
  @Config(qualifiers = "w753dp-h1204dp-night-xhdpi")
  fun dopoFineLaCapsulaNonRestaVuotaInRtlConTestoGrande() = assertNeverEmpty(cloudShown = 320L..352L, rtl = true, fontScale = 2f)

  private fun assertNeverEmpty(cloudShown: LongRange, rtl: Boolean = false, fontScale: Float = 1f) {
    extra.value = true
    selecting.value = true
    showBare(rtl = rtl, fontScale = fontScale)
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    var select: Long? = null
    var cloud: Long? = null
    for (millis in Frame..SettleMillis step Frame) {
      advance(Frame)
      assertWithMessage("capsula vuota a $millis ms").that(contrast(bounds(Group))).isAtLeast(Visible)
      if (select == null && contrast(bounds(Select)) >= Visible) select = millis
      if (cloud == null && contrast(bounds(First)) >= Visible) cloud = millis
    }
    // Col testo grande «Fine» sta anche dove torna la spunta, e il contrasto di li' e' il suo.
    if (fontScale == 1f) assertWithMessage("spunta").that(select).isIn(SelectShown)
    assertWithMessage("nuvola").that(cloud).isIn(cloudShown)
  }

  /** Coi recenti dentro la capsula (un telefono stretto) la capsula prende la sua larghezza in piu' passi, ma il viaggio e' uno e parte da «Fine». */
  @Test
  fun dopoFineCoiRecentiNellaCapsulaLaNuvolaAspettaIlVetro() {
    fromSelection = true
    detached.value = true
    extra.value = true
    selecting.value = true
    showBare()
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    val shown = mutableMapOf<String, Long>()
    for (millis in Frame..SettleMillis step Frame) {
      advance(Frame)
      for (tag in listOf(Select, First, Detached)) if (tag !in shown && contrast(bounds(tag)) >= Visible) shown[tag] = millis
    }
    // Il vetro vero con quattro icone copre la spunta a ~143 ms, la nuvola a ~223 e i recenti a ~352.
    assertWithMessage("spunta").that(shown[Select]).isIn(160L..192L)
    assertWithMessage("nuvola").that(shown[First]).isIn(224L..272L)
    assertWithMessage("recenti").that(shown[Detached]).isIn(352L..496L)
  }

  /** «Fine» subito dopo «Seleziona»: Compose riusa la riga che stava uscendo, e anche lei aspetta il vetro che si riapre. */
  @Test
  fun dopoUnaSelezioneBrevissimaLaNuvolaAspettaIlVetro() {
    extra.value = true
    for (held in listOf(112L, 160L, 208L, 272L)) {
      if (held == 112L) showBare()
      composeRule.runOnIdle { selecting.value = true }
      Snapshot.sendApplyNotifications()
      advance(held)
      composeRule.runOnIdle { selecting.value = false }
      Snapshot.sendApplyNotifications()
      for (millis in Frame..CloudHiddenMillis step Frame) {
        advance(Frame)
        assertWithMessage("nuvola a $millis ms, selezione di $held ms").that(contrast(bounds(First))).isAtMost(8)
      }
      advance(SettleMillis)
      assertThat(contrast(bounds(First))).isGreaterThan(220)
    }
  }

  /** Nel verso opposto: entrando in selezione «Fine» prende il posto dei tasti senza un vuoto. */
  @Test
  fun entrandoInSelezioneLaCapsulaNonRestaVuota() {
    extra.value = true
    showBare()
    composeRule.runOnIdle { selecting.value = true }
    Snapshot.sendApplyNotifications()
    for (millis in Frame..SettleMillis step Frame) {
      advance(Frame)
      assertWithMessage("capsula vuota a $millis ms").that(contrast(bounds(Group))).isAtLeast(Visible)
    }
  }

  @Test
  fun dopoFineUnaNuovaSelezioneNonRiaccendeLaNuvola() {
    selecting.value = true
    extra.value = true
    showBare()
    for (after in listOf(192L, 320L)) {
      change { selecting.value = false }
      advance(after - StartMillis)
      val cloud = bounds(First)
      composeRule.runOnIdle { selecting.value = true }
      Snapshot.sendApplyNotifications()
      repeat((OldCommandsGoneMillis / Frame).toInt()) { frame ->
        advance(Frame)
        assertWithMessage("nuvola a $after ms, inversione al fotogramma $frame").that(contrast(cloud)).isAtMost(8)
      }
      assertThat(composeRule.onAllNodes(hasTestTag(First)).fetchSemanticsNodes()).isEmpty()
      advance(SettleMillis)
      assertThat(composeRule.onAllNodes(hasTestTag(First), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
      assertThat(contrast(bounds(Done))).isGreaterThan(220)
    }
  }

  @Test
  fun unCambioDiComandiNonNascondeQuelliGiaVisibili() {
    showBare()
    val select = bounds(Select)
    val menu = bounds(View)
    for (showCloud in listOf(true, false)) {
      composeRule.runOnIdle { extra.value = showCloud }
      Snapshot.sendApplyNotifications()
      repeat(6) {
        advance(4 * Frame)
        assertThat(contrast(select)).isGreaterThan(220)
        assertThat(contrast(menu)).isGreaterThan(220)
      }
      advance(SettleMillis)
    }
  }

  private fun assertCloudWaitsForExpansion() {
    val cloud = bounds(First)
    assertThat(composeRule.onAllNodes(hasTestTag(First)).fetchSemanticsNodes()).hasSize(1)
    advance(160L - StartMillis)
    assertWithMessage("Vista riempie la capsula dopo Fine").that(contrast(bounds(View))).isGreaterThan(200)
    assertThat(composeRule.onAllNodes(hasTestTag(Done)).fetchSemanticsNodes()).isEmpty()
    for (millis in 176L..CloudHiddenMillis step Frame) {
      advance(Frame)
      assertWithMessage("nuvola sul bordo a $millis ms").that(contrast(cloud)).isIn(1..8)
      assertThat(bounds(First)).isEqualTo(cloud)
    }
    advance(CloudFullMillis - CloudHiddenMillis)
    assertThat(contrast(cloud)).isGreaterThan(220)
  }

  /** Lo stesso per un tasto che arriva da solo in una capsula che si allarga (un'attivita' che comincia). */
  @Test
  fun unTastoCheArrivaNellaCapsulaAspettaIlVetro() {
    showBare()
    change { extra.value = true }
    assertWaitsForTheGlass()
  }

  /** E il tasto dei recenti che entra nella capsula gia' visibile (su un telefono stretto, quando si riempie): ci arriva come gli altri, non gia' pieno. */
  @Test
  fun unTastoCheEntraGiaVisibileAspettaIlVetro() {
    showBare()
    change { detached.value = true }
    assertWaitsForTheGlass(Detached)
  }

  private fun assertWaitsForTheGlass(tag: String = First) {
    val waiting = contrast(bounds(tag))
    assertWithMessage("nell'attesa si trova, ma non si vede").that(waiting).isIn(1..8)
    advance(GlassStillFarMillis - StartMillis)
    assertWithMessage("a $GlassStillFarMillis ms il bordo del vetro e' ancora sopra").that(contrast(bounds(tag))).isAtMost(25)
    advance(GlassThereMillis - GlassStillFarMillis)
    assertWithMessage("a $GlassThereMillis ms e' arrivato").that(contrast(bounds(tag))).isGreaterThan(200)
  }

  /** «Fine» sta in una capsula che si stringe, e il vetro l'ha gia' sopra: aspetta solo che i tasti di prima se ne vadano. */
  @Test
  fun entrandoInSelezioneFineNonAspettaIlVetro() {
    showBare()
    change { selecting.value = true }
    advance(DoneThereMillis - StartMillis)
    assertThat(contrast(bounds(Done))).isGreaterThan(200)
  }

  /** Solo i tasti, come stanno sul piano ma senza il vetro: Robolectric non sa disegnarlo, e di questi si vuole leggere l'opacita'. */
  private fun showBare(rtl: Boolean = false, fontScale: Float = 1f) {
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings()) {
        host = LocalView.current
        Box(Modifier.fillMaxSize().background(Color.White)) {
          CompositionLocalProvider(
            LocalGalleryChromeOnPlane provides true,
            LocalGalleryChromeInk provides Color.Black,
            LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
          ) {
            val widening = remember { GalleryChromeWidening() }
            CompositionLocalProvider(LocalGalleryChromeWidening provides widening) {
            // Contro il margine dello schermo, che scrivendo da destra e' il sinistro: qui l'allineamento e' ancora quello della pagina.
            Row(Modifier.align(if (rtl) Alignment.TopStart else Alignment.TopEnd).testTag(Group).tracksWidening(widening).padding(horizontal = GalleryChromeDefaults.CapsulePadding)) {
            // Il tasto dei recenti dentro la capsula: quando c'e', c'e' gia' visibile ([GalleryChromeCommands] lo fa arrivare).
            if (detached.value) {
              GalleryChromeSlot(visible = !selecting.value, arrives = true, waitForTurn = fromSelection) {
                GalleryChromeIconButton(icon = FluidIcons.Add, contentDescription = "Recenti", onClick = {}, modifier = Modifier.testTag(Detached))
              }
            }
            GalleryChromeSwap(state = selecting.value, compact = { it }) { choosing ->
              if (choosing) {
                GalleryChromeTextButton(label = "Fine", onClick = {}, modifier = Modifier.testTag(Done))
              } else {
                GalleryChromeSlot(visible = extra.value) {
                  GalleryChromeIconButton(icon = FluidIcons.Add, contentDescription = "Nuvola", onClick = {}, modifier = Modifier.testTag(First))
                }
                GalleryChromeSlot(visible = true) {
                  GalleryChromeIconButton(icon = FluidIcons.Check, contentDescription = "Seleziona", onClick = {}, modifier = Modifier.testTag(Select))
                }
                GalleryChromeIconButton(icon = FluidIcons.Check, contentDescription = "Vista", onClick = {}, modifier = Modifier.testTag(View))
              }
            }
            }
            }
          }
        }
      }
    }
    composeRule.waitForIdle()
    composeRule.mainClock.autoAdvance = false
    advance(SettleMillis)
  }

  /** «Fine» e i tre puntini stanno nello stesso posto: il primo se ne va prima che l'altro arrivi. */
  @Test
  fun entrandoInSelezioneITastiNonSiSovrappongono() {
    show()
    change { selecting.value = true }
    advance(OldCommandsGoneMillis - StartMillis)
    assertThat(composeRule.onAllNodes(hasTestTag(View)).fetchSemanticsNodes()).isEmpty()
    assertThat(composeRule.onAllNodes(hasTestTag(Done)).fetchSemanticsNodes()).hasSize(1)
  }

  /** «Fine» e subito una strisciata: il turno finisce a pagina in moto, e il tasto aspetta che si fermi (il suo viaggio scorrendo costa fotogrammi). */
  @Test
  fun uscendoDallaSelezioneIlTastoNonNasceScorrendo() {
    detached.value = true
    selecting.value = true
    show()
    change { selecting.value = false }
    change { moving.value = true }
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
    // Una pausa piu' breve del riposo, e si ricomincia.
    composeRule.runOnIdle { moving.value = false }
    Snapshot.sendApplyNotifications()
    advance(ChromeRestMillis / 2)
    change { moving.value = true }
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
    change { moving.value = false }
    advance(StartMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == Commands }).isTrue()
  }

  /** Da fermi il tasto non aspetta due volte: il riposo della pagina sta dentro il turno. */
  @Test
  fun uscendoDallaSelezioneDaFermiIlTastoNasceDopoIlTurno() {
    detached.value = true
    selecting.value = true
    show()
    change { selecting.value = false }
    advance(TurnMillis + 3 * Frame - StartMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == Commands }).isTrue()
  }

  /**
   * Il tasto e la capsula cambiano insieme: tornando in fondo mentre la nuvola va via, o lontano mentre arriva. Se partissero insieme il tasto andrebbe
   * verso una capsula che si sposta, e svanirebbe sul posto o comparirebbe dal niente: aspetta il suo turno. Lo stesso se la capsula cambia appena prima.
   */
  @Test
  fun ilTastoCheRientraAspettaLaCapsulaCheCambia() = assertWaitsForTheCapsule(born = false, together = true)

  @Test
  fun ilTastoCheNasceAspettaLaCapsulaCheCambia() = assertWaitsForTheCapsule(born = true, together = true)

  @Test
  fun laCapsulaCheCambiaPrimaFaAspettareIlTasto() = assertWaitsForTheCapsule(born = false, together = false)

  /**
   * La capsula cambia senza cambiare misura, insieme al tasto: niente viaggio del vetro ridisegna i comandi, e finito il turno il tasto deve partire
   * da solo. Prima restava fermo finche' qualcos'altro non li ridisegnava (trovato da una sequenza casuale del ricontrollo del 17/12/2026).
   */
  @Test
  fun laCapsulaCheCambiaSenzaAllargarsiNonFermaIlTasto() = assertWaitsForTheCapsule(born = true, together = true, widens = false)

  private fun assertWaitsForTheCapsule(born: Boolean, together: Boolean, widens: Boolean = true) {
    detached.value = !born
    another.value = !born && widens
    show()
    val capsule: () -> Unit = { if (widens) { another.value = born } else { swapped.value = !swapped.value } }
    if (together) {
      composeRule.runOnIdle {
        detached.value = born
        capsule()
      }
      Snapshot.sendApplyNotifications()
    } else {
      for (step in listOf(capsule, { detached.value = born })) {
        composeRule.runOnIdle(step)
        Snapshot.sendApplyNotifications()
        advance(Frame)
      }
    }
    val expected = if (born) "BornFromNeighbour" else "MergeIntoNeighbour"
    val changes = ArrayList<String>()
    var leftAt = -1L
    repeat((SettleMillis / Frame).toInt()) { frame ->
      advance(Frame)
      changes += journey.map { it.change }
      if (leftAt < 0 && journey.any { it.change == expected }) leftAt = (frame + 1) * Frame
    }
    assertThat(changes).contains(expected)
    assertThat(changes).containsNoneOf("Dematerialize", "Materialize")
    // Il suo turno, e non oltre: finita l'attesa il tasto parte da solo, senza aspettare che qualcos'altro ridisegni i comandi.
    assertWithMessage("partito a $leftAt ms").that(leftAt).isIn(Range.closed(TurnMillis - 3 * Frame, TurnMillis + 4 * Frame))
    assertThat(rest.map { it.id }).containsExactlyElementsIn(if (born) listOf(Commands, Alone) else listOf(Commands))
  }

  /** Dopo «Fine» la capsula cambia di nuovo durante il turno del tasto (un'attivita' che comincia): il tasto nasce quando lei e' arrivata. */
  @Test
  fun dopoFineLaCapsulaCheCambiaFaAspettareIlTasto() {
    detached.value = true
    selecting.value = true
    show()
    change { selecting.value = false }
    change { another.value = true }
    val changes = ArrayList<String>()
    var bornAt = -1L
    repeat((SettleMillis / Frame).toInt()) { frame ->
      advance(Frame)
      changes += journey.map { it.change }
      if (bornAt < 0 && journey.any { it.change == "BornFromNeighbour" }) bornAt = 2 * StartMillis + (frame + 1) * Frame
    }
    assertThat(changes).containsNoneOf("Dematerialize", "Materialize")
    // Quando il turno della capsula finisce, non un riposo intero dopo (ricontrollo del 18/12/2026).
    assertWithMessage("nato a $bornAt ms").that(bornAt).isIn(Range.closed(StartMillis + TurnMillis, StartMillis + TurnMillis + 4 * Frame))
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  /** Dopo «Fine» un dito tocca la griglia mentre il tasto aspetta la capsula: finita l'attesa, il tasto aspetta anche che la pagina sia di nuovo ferma. */
  @Test
  fun dopoFineUnDitoNellAttesaDellaCapsulaFaAspettareIlTasto() {
    detached.value = true
    selecting.value = true
    show()
    change { selecting.value = false }
    change { another.value = true }
    // La capsula arriva a StartMillis + TurnMillis da «Fine», quando la pagina e' gia' ferma da un pezzo: il dito scende un attimo prima.
    advance(TurnMillis - StartMillis - 3 * Frame)
    composeRule.runOnIdle { moving.value = true }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((WatchedMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertWithMessage("col dito giu'").that(changes).containsNoneOf("BornFromNeighbour", "Materialize")
    composeRule.runOnIdle { moving.value = false }
    Snapshot.sendApplyNotifications()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  /** Tasto e capsula cambiano insieme a pagina ferma, e un dito riprende a scorrere durante l'attesa: il tasto nasce quando la pagina si ferma. */
  @Test
  fun finitoIlTurnoDellaCapsulaIlTastoAspettaLaPaginaFerma() {
    show()
    composeRule.runOnIdle {
      another.value = true
      detached.value = true
    }
    Snapshot.sendApplyNotifications()
    advance(TurnMillis - 15 * Frame)
    composeRule.runOnIdle { moving.value = true }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((WatchedMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertWithMessage("col dito giu'").that(changes).containsNoneOf("BornFromNeighbour", "Materialize")
    composeRule.runOnIdle { moving.value = false }
    Snapshot.sendApplyNotifications()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  /**
   * «Seleziona» mentre il tasto aspetta la capsula: in selezione resta com'era quando e' cominciata. Senza, la fine dell'attesa lo faceva nascere gia'
   * in selezione (e rientrare subito) o svanire sul posto mentre la capsula andava verso «Fine» (ricontrollo del 18/12/2026).
   */
  @Test
  fun sceltoSelezionaSubitoIlTastoCheNasceAspettaLaFine() = assertSelectingDuringTheWait(born = true, afterMillis = 6 * Frame)

  @Test
  fun sceltoSelezionaPiuTardiIlTastoCheNasceAspettaLaFine() = assertSelectingDuringTheWait(born = true, afterMillis = 15 * Frame)

  @Test
  fun sceltoSelezionaSubitoIlTastoCheRientraRientraNellaCapsula() = assertSelectingDuringTheWait(born = false, afterMillis = 6 * Frame)

  @Test
  fun sceltoSelezionaPiuTardiIlTastoCheRientraRientraNellaCapsula() = assertSelectingDuringTheWait(born = false, afterMillis = 15 * Frame)

  private fun assertSelectingDuringTheWait(born: Boolean, afterMillis: Long) {
    another.value = !born
    detached.value = !born
    show()
    composeRule.runOnIdle {
      another.value = born
      detached.value = born
    }
    Snapshot.sendApplyNotifications()
    advance(afterMillis)
    composeRule.runOnIdle { selecting.value = true }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("BornFromNeighbour", "Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /**
   * Una selezione piu' breve del turno durante l'attesa («Seleziona» e subito «Fine»): uscendo la capsula torna da «Fine», e il tasto le lascia il turno.
   * Prima finiva l'attesa mentre lei tornava, e il tasto nasceva dal niente (ricontrollo del 18/12/2026).
   */
  @Test
  fun unaSelezioneBreveNellAttesaNonFaNascereIlTastoDalNiente() = assertShortSelectionDuringTheWait(born = true)

  @Test
  fun unaSelezioneBreveNellAttesaLasciaRientrareIlTasto() = assertShortSelectionDuringTheWait(born = false)

  /**
   * L'attesa della capsula che finisce **dentro** una selezione breve («Seleziona» a 304 ms dal cambio, «Fine» 192 ms dopo): uscendo il tasto riparte
   * da com'era quando la selezione e' cominciata, e dopo il turno nasce dalla capsula o ci rientra, senza svanire sul posto (ricontrollo del 18/12/2026).
   */
  @Test
  fun lAttesaFinitaInUnaSelezioneBreveFaNascereIlTastoDallaCapsula() = assertShortSelectionDuringTheWait(born = true, selectAt = 19 * Frame, doneAfter = 12 * Frame)

  @Test
  fun lAttesaFinitaInUnaSelezioneBreveLasciaRientrareIlTasto() = assertShortSelectionDuringTheWait(born = false, selectAt = 19 * Frame, doneAfter = 12 * Frame)

  private fun assertShortSelectionDuringTheWait(born: Boolean, selectAt: Long = 6 * Frame, doneAfter: Long = 10 * Frame) {
    another.value = !born
    detached.value = !born
    show()
    composeRule.runOnIdle {
      another.value = born
      detached.value = born
    }
    Snapshot.sendApplyNotifications()
    advance(selectAt)
    composeRule.runOnIdle { selecting.value = true }
    Snapshot.sendApplyNotifications()
    advance(doneAfter)
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((2 * SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactlyElementsIn(if (born) listOf(Commands, Alone) else listOf(Commands))
  }

  /** In selezione il tasto resta com'era anche se i comandi si ridisegnano (nella Libreria a ogni foto scelta) mentre l'attesa della capsula finisce. */
  @Test
  fun inSelezioneIlTastoRestaComEraAncheSeIComandiSiRidisegnano() {
    show()
    composeRule.runOnIdle {
      another.value = true
      detached.value = true
    }
    Snapshot.sendApplyNotifications()
    advance(6 * Frame)
    composeRule.runOnIdle { selecting.value = true }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((SettleMillis / (3 * Frame)).toInt()) {
      // Un valore che qui non conta (su un telefono largo il tasto sta comunque fuori), ma che ridisegna i comandi.
      composeRule.runOnIdle { crowded.value = !crowded.value }
      Snapshot.sendApplyNotifications()
      advance(3 * Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("BornFromNeighbour", "Materialize", "Dematerialize")
  }

  /** Con le animazioni del sistema rallentate anche il turno della capsula dura di piu': il tasto non parte verso una capsula ancora in viaggio. */
  @Test
  fun conLeAnimazioniRallentateIlTastoAspettaLaCapsulaPiuALungo() {
    systemScale = 2f
    another.value = true
    detached.value = true
    show()
    advance(SettleMillis)
    change {
      another.value = false
      detached.value = false
    }
    val changes = ArrayList<String>()
    repeat((3 * SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).contains("MergeIntoNeighbour")
    assertThat(changes).containsNoneOf("Dematerialize", "Materialize")
  }

  /** Con le animazioni del sistema rallentate anche il turno del tasto dura di piu': la capsula arriva piu' tardi. */
  @Test
  fun conLeAnimazioniRallentateIlTurnoDuraDiPiu() {
    systemScale = 2f
    detached.value = true
    selecting.value = true
    show()
    change { selecting.value = false }
    advance(TurnMillis + 4 * Frame - StartMillis)
    assertWithMessage("$journey").that(journey.none { it.change == "BornFromNeighbour" }).isTrue()
    advance(TurnMillis)
    assertWithMessage("$journey").that(journey.any { it.change == "BornFromNeighbour" && it.bornFromId == Commands }).isTrue()
  }

  /** La griglia si ferma in fondo un attimo dopo il tocco su «Seleziona»: il tasto rientra al suo turno invece di svanire mentre la capsula e' lontana. */
  @Test
  fun ilTastoNonPiuVolutoInSelezioneRientraAlSuoTurno() {
    detached.value = true
    show()
    change { selecting.value = true }
    change { detached.value = false }
    // I comandi si ricompongono ancora prima del turno: quello che conta resta com'era al tocco.
    change { crowded.value = true }
    val changes = ArrayList<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).contains("MergeIntoNeighbour")
    assertThat(changes).doesNotContain("Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /** Quanto si stacca il punto piu' diverso di [area], da 0 a 255 (la vista si disegna su un `Bitmap`). */
  private fun contrast(area: Rect): Int {
    val view = host!!
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    val greens = buildList {
      for (y in area.top.toInt() until area.bottom.toInt()) for (x in area.left.toInt() until area.right.toInt()) add((bitmap.getPixel(x, y) shr 8) and 0xFF)
    }
    return greens.max() - greens.min()
  }

  @Test
  fun unaSelezioneAnnullataSubitoNonToglieIlTasto() {
    detached.value = true
    show()
    change { selecting.value = true }
    change { selecting.value = false }
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
    assertWithMessage("$journey").that(journey.none { it.change == "BornFromNeighbour" || it.change == "Materialize" }).isTrue()
  }

  /**
   * L'engine muove i vetri nelle coordinate del contenitore. Se il suo bordo finale si spostasse quando i comandi cambiano larghezza, la capsula
   * scivolerebbe via di quel tanto e poi tornerebbe, con le icone ferme (il difetto della prima versione: da 60 a 145 dp). Quindi a ogni cambio il
   * bordo finale della capsula e' lo stesso **nel contenitore** (niente viaggio di lato) e **sullo schermo**, col tasto che ci sta contro.
   */
  @Test
  fun aOgniCambioIlBordoDellaCapsulaRestaFermo() = assertStill(rtl = false)

  @Test
  fun scrivendoDaDestraIlBordoDellaCapsulaRestaFermo() = assertStill(rtl = true)

  private fun assertStill(rtl: Boolean) {
    show(rtl = rtl)
    fun Rect.end() = if (rtl) left else right
    val glass = rest.single().bounds.end()
    val screen = bounds(Group).end()
    val button = bounds(View).end()
    val changes = listOf<Pair<String, () -> Unit>>(
      "nasce il tasto" to { detached.value = true },
      "un'icona in piu'" to { extra.value = true },
      "si entra in selezione" to { selecting.value = true },
      "si esce dalla selezione" to { selecting.value = false },
      "un'icona in meno" to { extra.value = false },
      "rientra il tasto" to { detached.value = false },
    )
    for ((name, block) in changes) {
      change(block)
      advance(SettleMillis)
      assertWithMessage("$name, nel contenitore").that(rest.single { it.id == Commands }.bounds.end()).isWithin(0.5f).of(glass)
      assertWithMessage("$name, sullo schermo").that(bounds(Group).end()).isWithin(0.5f).of(screen)
      assertWithMessage("$name, il tasto contro il bordo").that(bounds(if (selecting.value) Done else View).end()).isWithin(0.5f).of(button)
      // Per la riga che lo ospita il gruppo e' largo quanto i vetri: l'etichetta accanto tiene tutto il resto.
      assertWithMessage("$name, la larghezza del gruppo").that(bounds(Group).width).isWithin(1f)
        .of(rest.maxOf { it.bounds.right } - rest.minOf { it.bounds.left })
    }
    assertThat(journeys).isEqualTo(changes.size.toLong())
  }

  /** Il vetro in viaggio tiene la pellicola della partenza: un inchiostro nuovo aspetta con lei l'arrivo, e da fermo non aspetta niente. */
  @Test
  fun lInchiostroNuovoAspettaLArrivoDelVetro() {
    ink.value = Color.Black
    show()
    change { ink.value = Color.White }
    assertWithMessage("da fermo cambia subito").that(shownInk).isEqualTo(Color.White)

    val arrivals = FluidGlassContainerDiagnostics.totalArrivals
    change { detached.value = true }
    change { ink.value = Color.Black }
    assertInkWaitsForTheGlass(arrivals, before = Color.White, after = Color.Black)
  }

  /** Da fermo l'engine mette una pellicola nuova al fotogramma dopo: l'inchiostro la segue di uno, e non si vede mai su quella di prima. */
  @Test
  fun daFermoLInchiostroArrivaConLaSuaPellicola() {
    class Film : State<Float> {
      var read = false
      override val value: Float get() = 0.5f.also { read = true }
    }
    ink.value = Color.Black
    film.value = Film()
    show()
    val next = Film()
    composeRule.runOnIdle {
      ink.value = Color.White
      film.value = next
    }
    Snapshot.sendApplyNotifications()
    var filmAt = 0
    var inkAt = 0
    for (frame in 1..10) {
      advance(Frame)
      if (filmAt == 0 && next.read) filmAt = frame
      if (inkAt == 0 && shownInk == Color.White) inkAt = frame
    }
    assertWithMessage("la pellicola nuova e' arrivata").that(filmAt).isGreaterThan(0)
    assertWithMessage("l'inchiostro un fotogramma dopo la pellicola").that(inkAt).isEqualTo(filmAt + 1)
  }

  /** Con le animazioni del sistema a meta' velocita' il viaggio dura il doppio, e l'attesa anche. */
  @Test
  fun conLeAnimazioniRallentateLInchiostroAspettaDiPiu() {
    systemScale = 2f
    ink.value = Color.Black
    show()
    advance(SettleMillis)
    val arrivals = FluidGlassContainerDiagnostics.totalArrivals
    change { detached.value = true }
    change { ink.value = Color.White }
    assertInkWaitsForTheGlass(arrivals, before = Color.Black, after = Color.White)
  }

  /** Il tono che cambia nello stesso fotogramma dei comandi: il vetro parte con la pellicola di prima, e l'inchiostro anche. */
  @Test
  fun lInchiostroCheCambiaColTastoParteDaQuelloDiPrima() = assertInkStartsFromBefore { detached.value = true }

  /** In selezione la capsula parte un fotogramma dopo, quando «Fine» ha preso la sua misura. */
  @Test
  fun lInchiostroCheCambiaConLaSelezioneParteDaQuelloDiPrima() = assertInkStartsFromBefore { selecting.value = true }

  private fun assertInkStartsFromBefore(commands: () -> Unit) {
    ink.value = Color.Black
    show()
    val arrivals = FluidGlassContainerDiagnostics.totalArrivals
    composeRule.runOnIdle {
      commands()
      ink.value = Color.White
    }
    Snapshot.sendApplyNotifications()
    advance(Frame)
    assertInkWaitsForTheGlass(arrivals, before = Color.Black, after = Color.White)
  }

  private fun assertInkWaitsForTheGlass(arrivals: Long, before: Color, after: Color) {
    var waited = 0L
    val longest = (SettleMillis * systemScale).toLong()
    while (FluidGlassContainerDiagnostics.totalArrivals == arrivals && waited < longest) {
      assertWithMessage("in viaggio da $waited ms").that(shownInk).isEqualTo(before)
      advance(Frame)
      waited += Frame
    }
    assertWithMessage("il vetro e' arrivato").that(FluidGlassContainerDiagnostics.totalArrivals).isGreaterThan(arrivals)
    // Un arrivo contato subito non sarebbe quello di questo viaggio, e qui sopra non si sarebbe guardato niente.
    assertWithMessage("il viaggio e' stato guardato").that(waited).isAtLeast((WatchedMillis * systemScale).toLong())
    advance(longest)
    assertWithMessage("dopo l'arrivo").that(shownInk).isEqualTo(after)
  }

  /**
   * Il doppio tocco su «Seleziona» (trovato dal ricontrollo del 17/12/2026): nel suo turno il tasto che rientra sta proprio sotto il dito, e il secondo
   * tocco portava la griglia in fondo. Si vede ancora, ma non prende tocchi e TalkBack non lo trova.
   */
  @Test
  fun ilTastoCheRientraNonPrendeTocchi() {
    detached.value = true
    show()
    fun tapAlone() {
      val group = bounds(Group)
      composeRule.onRoot().performTouchInput { click(Offset(group.left + group.height / 2f, group.center.y)) }
      advance(Frame)
    }
    tapAlone()
    assertWithMessage("da fermo il tasto si tocca").that(recents).isEqualTo(1)
    change { selecting.value = true }
    assertWithMessage("si vede ancora: $journey").that(journey.any { it.toId == Alone }).isTrue()
    assertThat(composeRule.onAllNodes(hasTestTag(Detached)).fetchSemanticsNodes()).isEmpty()
    tapAlone()
    assertWithMessage("mentre rientra no").that(recents).isEqualTo(1)
    advance(SettleMillis)
    change { selecting.value = false }
    advance(TurnMillis + SettleMillis)
    tapAlone()
    assertWithMessage("rinato si tocca di nuovo").that(recents).isEqualTo(2)
  }

  /** Cinque tasti su un telefono stretto: quello che va e viene entra nella capsula quando si riempie, e ne riesce quando si libera. */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun conLaCapsulaPienaSuUnTelefonoStrettoIlTastoRientra() {
    detached.value = true
    show()
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
    change { crowded.value = true }
    assertWithMessage("$journey").that(journey.any { it.fromId == Alone && it.mergesIntoId == Commands }).isTrue()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
    assertThat(bounds(Detached).right).isWithin(1f).of(bounds(Select).left)
    change { crowded.value = false }
    assertWithMessage("$journey").that(journey.any { it.toId == Alone && it.bornFromId == Commands }).isTrue()
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  /**
   * Con la capsula piena il tasto sta dentro: se la capsula cambia (la nuvola che va via, un'attivita' che finisce) mentre si torna in fondo, cambia con
   * lei in un viaggio solo. Prima aspettava come un tasto staccato: usciva dalla capsula e ci rientrava, o la capsula si stringeva in due tempi.
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun conLaCapsulaPienaIlTastoDentroNonEsceTornandoInFondo() {
    detached.value = true
    crowded.value = true
    another.value = true
    show()
    composeRule.runOnIdle {
      another.value = false
      crowded.value = false
      detached.value = false
    }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("BornFromNeighbour", "Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun conLaCapsulaPienaIlTastoDentroCambiaConLeiInUnViaggio() {
    detached.value = true
    crowded.value = true
    another.value = true
    show()
    val before = journeys
    val turned = retargets
    composeRule.runOnIdle {
      another.value = false
      detached.value = false
    }
    Snapshot.sendApplyNotifications()
    advance(SettleMillis)
    assertWithMessage("viaggi").that(journeys - before).isEqualTo(1)
    assertWithMessage("ripartenze").that(retargets - turned).isEqualTo(0)
  }

  /**
   * Un'attesa della capsula interrotta da un altro cambio quando il tasto e' ormai dentro (un'attivita' che comincia su un telefono stretto) finisce
   * lo stesso: se no il tasto resterebbe com'era, anche tornando in fondo.
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun unAttesaInterrottaColTastoDentroFinisceLoStesso() {
    detached.value = true
    show()
    change { another.value = true }
    change { crowded.value = true }
    change { swapped.value = true }
    advance(SettleMillis)
    change { detached.value = false }
    advance(SettleMillis)
    assertThat(composeRule.onAllNodes(hasTestTag(Detached), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
  }

  /**
   * Il tasto che entra nella capsula mentre lei si riempie (un'attivita' che comincia su un telefono stretto) cambia con lei, in un viaggio solo:
   * tornando in fondo, o andando lontano. Prima aspettava come un tasto staccato, e la capsula si muoveva due volte (ricontrollo del 18/12/2026).
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun tornandoInFondoMentreLaCapsulaSiRiempieUnViaggioSolo() = assertFillingInOneJourney(born = false)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun andandoLontanoMentreLaCapsulaSiRiempieUnViaggioSolo() = assertFillingInOneJourney(born = true)

  private fun assertFillingInOneJourney(born: Boolean) {
    detached.value = !born
    show()
    val before = journeys
    val turned = retargets
    composeRule.runOnIdle {
      another.value = true
      crowded.value = true
      detached.value = born
    }
    Snapshot.sendApplyNotifications()
    val changes = ArrayList<String>()
    var inside = 0
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
      if (!born) inside += composeRule.onAllNodes(hasTestTag(Detached), useUnmergedTree = true).fetchSemanticsNodes().size
    }
    if (born) {
      assertWithMessage("viaggi e ripartenze: $changes").that(journeys - before + retargets - turned).isEqualTo(1)
    } else {
      // Rientra fondendosi nella capsula che si allarga (l'engine ci aggiunge una ripartenza), e non ricompare dentro di lei.
      assertWithMessage("viaggi: $changes").that(journeys - before).isEqualTo(1)
      assertWithMessage("fotogrammi col tasto dentro la capsula").that(inside).isEqualTo(0)
    }
    assertThat(changes).containsNoneOf("Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /**
   * A 360 dp l'uscita dalla selezione e' un turno della capsula. Se intanto comincia un'attivita', il tasto entra nella capsula e cambia con lei:
   * tornati in fondo durante la selezione non vi lascia un posto vuoto, andati lontano arriva insieme a lei e non dopo (ricontrollo del 18/12/2026).
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun unAttivitaNelTurnoDellUscitaNonLasciaIlTastoNellaCapsulaTornatiInFondo() = assertActivityAfterLeavingSelection(far = false, after = StartMillis)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun unAttivitaInsiemeAFineNonLasciaIlTastoNellaCapsulaTornatiInFondo() = assertActivityAfterLeavingSelection(far = false, after = 0)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun unAttivitaNelTurnoDellUscitaPortaIlTastoNellaCapsulaAndatiLontano() = assertActivityAfterLeavingSelection(far = true, after = StartMillis)

  private fun assertActivityAfterLeavingSelection(far: Boolean, after: Long) {
    another.value = true
    detached.value = !far
    show()
    change { selecting.value = true }
    advance(SettleMillis)
    change { detached.value = far }
    advance(SettleMillis)
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    advance(after)
    startActivity()
    assertTheButtonEntersWithTheActivity(shown = far)
  }

  /**
   * Lo stesso durante l'attesa della nuvola, cominciata col tasto staccato: un'attivita' 160 ms dopo lo fa entrare nella capsula insieme a lei (prima
   * la capsula si allargava due volte, o gli faceva posto tornati in fondo).
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun nellAttesaDellaNuvolaUnAttivitaNonLasciaIlTastoNellaCapsulaTornatiInFondo() = assertActivityDuringTheCloudWait(far = false)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun nellAttesaDellaNuvolaUnAttivitaPortaIlTastoNellaCapsulaAndatiLontano() = assertActivityDuringTheCloudWait(far = true)

  private fun assertActivityDuringTheCloudWait(far: Boolean) {
    detached.value = !far
    show()
    composeRule.runOnIdle { another.value = true }
    Snapshot.sendApplyNotifications()
    advance(10 * Frame)
    startActivity { detached.value = far }
    assertTheButtonEntersWithTheActivity(shown = far)
  }

  /**
   * Entrato nella capsula durante l'attesa della nuvola, il tasto ne esce prima che l'attesa finisca (l'attivita' e' durata poco). La capsula viaggia
   * ancora, e l'engine lo farebbe comparire dal niente lontano dal vetro com'e' adesso: se ne va con lei e ne nasce a fine attesa, o non nasce se
   * intanto si e' tornati in fondo (ricontrollo del 18/12/2026).
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun ilTastoCheEsceDallaCapsulaNellAttesaNasceDaLeiAllaFine() = assertLeavingTheCapsuleDuringTheWait(back = false)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun ilTastoCheEsceDallaCapsulaNellAttesaNonNasceTornatiInFondo() = assertLeavingTheCapsuleDuringTheWait(back = true)

  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun seLAttivitaFinisceInSelezioneIlTastoAspettaLaRiapertura() {
    show()
    change { another.value = true }
    startActivity { detached.value = true }
    advance(4 * Frame)
    composeRule.runOnIdle { selecting.value = true }
    Snapshot.sendApplyNotifications()
    advance(4 * Frame)
    endActivity()
    advance(5 * Frame)
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    val arrivals = mutableSetOf<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      arrivals += journey.filter { it.toId == Alone }.map { it.change }
    }
    assertThat(arrivals).contains("BornFromNeighbour")
    assertThat(arrivals).doesNotContain("Materialize")
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  private fun assertLeavingTheCapsuleDuringTheWait(back: Boolean) {
    show()
    composeRule.runOnIdle { another.value = true }
    Snapshot.sendApplyNotifications()
    advance(10 * Frame)
    startActivity { detached.value = true }
    advance(4 * Frame)
    endActivity()
    if (back) {
      advance(4 * Frame)
      composeRule.runOnIdle { detached.value = false }
      Snapshot.sendApplyNotifications()
    }
    val changes = ArrayList<String>()
    var birthMillis: Long? = null
    repeat((SettleMillis / Frame).toInt()) { frame ->
      advance(Frame)
      if (birthMillis == null && journey.any { it.change == "BornFromNeighbour" }) birthMillis = (frame + 1) * Frame
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("MergeIntoNeighbour", "Materialize", "Dematerialize")
    if (back) {
      assertThat(rest.map { it.id }).containsExactly(Commands)
    } else {
      assertThat(changes).contains("BornFromNeighbour")
      assertThat(birthMillis).isLessThan(TurnMillis)
      assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
    }
  }

  /** Tornati in fondo col tasto dentro la capsula, e l'attivita' che finisce nell'attesa: il tasto non esce, ne' subito ne' a fine attesa. */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun tornatiInFondoColTastoNellaCapsulaNonNasceUscendoNellAttesa() {
    detached.value = true
    show()
    composeRule.runOnIdle { another.value = true }
    Snapshot.sendApplyNotifications()
    advance(10 * Frame)
    startActivity()
    advance(2 * Frame)
    composeRule.runOnIdle { detached.value = false }
    Snapshot.sendApplyNotifications()
    advance(2 * Frame)
    endActivity()
    val changes = ArrayList<String>()
    var apartFrames = 0
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
      apartFrames += journey.count { it.toId == Alone }
    }
    assertWithMessage("fotogrammi col tasto staccato: $changes").that(apartFrames).isEqualTo(0)
    assertThat(changes).containsNoneOf("Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /** Senza attesa, un'attivita' brevissima: il tasto rientra nella capsula che si allarga, e ne esce mentre lei si stringe, senza comparire dal niente. */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun unAttivitaBrevissimaFaRientrareEUscireIlTastoDallaCapsula() {
    detached.value = true
    show()
    startActivity()
    advance(4 * Frame)
    endActivity()
    val changes = ArrayList<String>()
    repeat((SettleMillis / Frame).toInt()) {
      advance(Frame)
      changes += journey.map { it.change }
    }
    assertThat(changes).containsNoneOf("Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands, Alone)
  }

  private fun endActivity() {
    composeRule.runOnIdle {
      extra.value = false
      crowded.value = false
      swapped.value = !swapped.value
    }
    Snapshot.sendApplyNotifications()
  }

  /** Un'attivita' che comincia, come nella Libreria: la capsula cambia e si allarga, e sotto i 411 dp il tasto ci sta dentro. */
  private fun startActivity(also: () -> Unit = {}) {
    composeRule.runOnIdle {
      extra.value = true
      crowded.value = true
      swapped.value = !swapped.value
      also()
    }
    Snapshot.sendApplyNotifications()
  }

  private fun assertTheButtonEntersWithTheActivity(shown: Boolean) {
    val changes = ArrayList<String>()
    var firstInside = -1L
    var framesInside = 0
    var elapsed = 0L
    while (elapsed < SettleMillis) {
      advance(Frame)
      elapsed += Frame
      changes += journey.map { it.change }
      if (composeRule.onAllNodes(hasTestTag(Detached), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
        framesInside++
        if (firstInside < 0) firstInside = elapsed
      }
    }
    if (shown) {
      assertWithMessage("il tasto nella capsula da $firstInside ms").that(firstInside).isIn(Range.closed(Frame, 3 * Frame))
      assertWithMessage("e ci resta").that(framesInside.toLong()).isEqualTo((elapsed - firstInside) / Frame + 1)
    } else {
      assertWithMessage("fotogrammi col tasto nella capsula").that(framesInside).isEqualTo(0)
    }
    assertThat(changes).containsNoneOf("Materialize", "Dematerialize")
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /**
   * La capsula che cambia col tasto dentro, poi il tasto che ne esce: tornando subito in fondo ci rientra subito. Il cambio di quando era dentro non
   * conta piu' (una capsula ricordata male lo terrebbe fuori un turno intero).
   */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun laCapsulaCambiataColTastoDentroNonLoBloccaQuandoEsce() {
    detached.value = true
    crowded.value = true
    show()
    change { another.value = true }
    advance(SettleMillis)
    change {
      crowded.value = false
      swapped.value = true
    }
    // La capsula viaggia ancora: il rientro puo' essere un viaggio nuovo o una ripartenza di quello in corso.
    val before = journeys + retargets
    composeRule.runOnIdle { detached.value = false }
    Snapshot.sendApplyNotifications()
    var mergedAt = -1L
    var elapsed = 0L
    while (elapsed < SettleMillis && mergedAt < 0) {
      advance(Frame)
      elapsed += Frame
      if (journeys + retargets > before && journey.any { it.change == "MergeIntoNeighbour" }) mergedAt = elapsed
    }
    assertWithMessage("rientrato a $mergedAt ms: $journey").that(mergedAt).isIn(Range.closed(Frame, StartMillis + 2 * Frame))
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
  }

  /** Un'attivita' che comincia o finisce appena entrati in selezione, su un telefono stretto: il tasto rientra lo stesso, o non esce affatto. */
  @Test
  @Config(qualifiers = "w360dp-h780dp-xhdpi")
  fun inSelezioneLaCapsulaPienaNonSpostaIlTasto() {
    detached.value = true
    show()
    change { selecting.value = true }
    change { crowded.value = true }
    advance(TurnMillis)
    assertWithMessage("comincia: $journey").that(journey.any { it.fromId == Alone && it.change == "MergeIntoNeighbour" && it.mergesIntoId == Commands }).isTrue()
    advance(SettleMillis)
    change { selecting.value = false }
    advance(SettleMillis)
    assertWithMessage("uscendo entra nella capsula, che e' piena: $rest").that(rest.map { it.id }).containsExactly(Commands)
    assertThat(bounds(Detached).right).isWithin(1f).of(bounds(Select).left)

    change { selecting.value = true }
    change { crowded.value = false }
    var left = SettleMillis
    while (left > 0) {
      assertWithMessage("finisce, a $left ms dalla fine: $journey").that(journey.none { it.toId == Alone || it.fromId == Alone }).isTrue()
      advance(Frame)
      left -= Frame
    }
  }

  /** Le animazioni ridotte accese a pagina aperta tolgono il piano: i comandi sono gli stessi, e un pannello aperto da uno di loro resta aperto. */
  @Test
  fun seIlPianoSeNeVaIComandiNonRinascono() {
    show()
    change { reduced.value = true }
    advance(SettleMillis)
    assertWithMessage("il piano non c'e' piu'").that(FluidGlassContainerDiagnostics.liveContainers).isEqualTo(0)
    change { reduced.value = false }
    advance(SettleMillis)
    assertWithMessage("il piano e' tornato").that(FluidGlassContainerDiagnostics.liveContainers).isEqualTo(1)
    assertThat(born).isEqualTo(1)
  }

  /** Testo ingrandito su un telefono: i 12 dp del tasto staccato servono alla data, e il tasto entra nella capsula, che si allarga nello stesso vetro. */
  @Test
  fun colTestoGrandeSuUnTelefonoIlTastoEntraNellaCapsula() {
    show(fontScale = 1.5f)
    val alone = bounds(Group).width
    change { detached.value = true }
    advance(SettleMillis)
    assertThat(rest.map { it.id }).containsExactly(Commands)
    assertWithMessage("un viaggio solo: $journey").that(journeys).isEqualTo(1)
    assertThat(bounds(Group).width - alone).isWithin(1f).of(bounds(Detached).width)
    assertThat(bounds(Detached).right).isWithin(1f).of(bounds(Select).left)
  }

  @Test
  fun ilTastoSiStaccaDoveCEPosto() {
    assertThat(galleryChromeDetachedFits(fontScale = 1.3f, windowWidthDp = 360)).isTrue()
    assertThat(galleryChromeDetachedFits(fontScale = 1.31f, windowWidthDp = 412)).isFalse()
    assertThat(galleryChromeDetachedFits(fontScale = 2f, windowWidthDp = 480)).isTrue()
    assertThat(galleryChromeDetachedFits(fontScale = 1f, windowWidthDp = 410, crowded = true)).isFalse()
    assertThat(galleryChromeDetachedFits(fontScale = 1.3f, windowWidthDp = 411, crowded = true)).isTrue()
  }

  @Test
  fun lIdentitaEScrittaPrimaDelVetro() {
    detached.value = true
    show()
    assertThat(FluidGlassContainerDiagnostics.totalOrderWarnings).isEqualTo(0)
  }

  /**
   * Il contenitore dell'engine misura cio' che passa sotto e, sopra il nero, da' al contenuto i colori del lato scuro. Qui no: l'inchiostro e i segni
   * della nuvola sono calcolati sui colori del tema, e il pannello che si apre da un tasto deve averli uguali. Accanto, un contenitore nudo dimostra
   * che il giro c'e' stato davvero.
   */
  @Test
  fun sopraIlNeroIComandiTengonoIColoriDelTema() {
    FluidGlassProbeDiagnostics.readerForTesting = { Color.Black }
    var outside: Sides? = null
    var inside: Sides? = null
    var bare: Sides? = null
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
        val source = rememberGlassBackdrop()
        outside = sidesHere()
        Box(Modifier.fillMaxSize()) {
          Box(Modifier.fillMaxSize().glassBackdropSource(source).background(MaterialTheme.colorScheme.scrim))
          val palette = GalleryChromeStyles.adaptivePalette()
          GalleryChromeCommands(
            style = GalleryChromeStyles.adaptive(GalleryLegibility.adapt(palette.unknown, palette)),
            backdrop = source,
            detached = GalleryChromeDetachedCommand(visible = false) {},
            modifier = Modifier.align(Alignment.TopEnd).testTag(Group),
          ) {
            inside = sidesHere()
            GalleryChromeIconButton(icon = FluidIcons.Check, contentDescription = "Seleziona", onClick = {})
          }
          FluidGlassContainer(Modifier.align(Alignment.BottomEnd)) {
            bare = sidesHere()
            Box(Modifier.size(48.dp).fluidGlass(backdrop = source))
          }
        }
      }
    }
    composeRule.waitForIdle()
    advance(FlipMillis)
    assertWithMessage("il contenitore nudo ha girato").that(bare?.scheme).isNotEqualTo(outside?.scheme)
    assertThat(inside?.scheme).isEqualTo(outside?.scheme)
    assertThat(inside?.content).isEqualTo(outside?.content)
    assertThat(inside?.surfaceSide).isEqualTo(outside?.surfaceSide)
    assertThat(inside?.appearance).isEqualTo(outside?.appearance)
  }

  private class Sides(val scheme: Color, val content: Color, val surfaceSide: Boolean?, val appearance: FluidGlassAppearance?)

  @Composable
  private fun sidesHere() =
    Sides(MaterialTheme.colorScheme.onSurface, LocalContentColor.current, LocalFluidSurfaceSide.current, LocalFluidGlassAppearance.current)

  // --- Dove il piano non c'e' ----------------------------------------------------------------------------------------------

  private fun assertInsideTheCapsule() {
    assertThat(FluidGlassContainerDiagnostics.liveContainers).isEqualTo(0)
    val alone = bounds(Group).width
    change { detached.value = true }
    advance(SettleMillis)
    // Il tasto torna in testa alla capsula, senza spazio fra lui e gli altri.
    assertThat(bounds(Group).width - alone).isWithin(1f).of(bounds(Detached).width)
    assertThat(bounds(Detached).right).isWithin(1f).of(bounds(Select).left)
  }

  @Test
  fun senzaVetroIlTastoRestaDentroLaCapsula() {
    show(glass = false)
    assertInsideTheCapsule()
  }

  @Test
  fun conLeAnimazioniRidotteIlTastoRestaDentroLaCapsula() {
    reduced.value = true
    show()
    assertInsideTheCapsule()
  }

  @Test
  fun colVetroDiPrimaIlTastoRestaDentroLaCapsula() {
    show(model = FluidGlassModel.Classic)
    assertInsideTheCapsule()
  }

  @Test
  fun ilPianoChiedeTutteLeCondizioni() {
    fun available(shaders: Boolean = true, backdrop: Boolean = true, model: FluidGlassModel = FluidGlassModel.Liquid, solid: Boolean = false, reduced: Boolean = false) =
      galleryChromePlaneAvailable(shaders = shaders, hasBackdrop = backdrop, model = model, solidSurfaces = solid, reducedMotion = reduced)
    assertThat(available()).isTrue()
    assertThat(available(shaders = false)).isFalse()
    assertThat(available(backdrop = false)).isFalse()
    assertThat(available(model = FluidGlassModel.Classic)).isFalse()
    assertThat(available(solid = true)).isFalse()
    assertThat(available(reduced = true)).isFalse()
  }

  private companion object {
    const val Group = "gruppo"
    const val Detached = "recenti"
    const val Select = "seleziona"
    const val View = "vista"
    const val Done = "fine"
    const val First = "nuvola"

    /** Gli `id` dei due pezzi sul piano (`GalleryChromePlane.kt`). */
    const val Commands = "comandi"
    const val Alone = "staccato"

    const val Px = 2f
    const val Frame = 16L
    const val StartMillis = 128L
    const val SettleMillis = 1_200L
    const val WatchedMillis = 500L
    const val FlipMillis = 3_000L
    const val GlassStillFarMillis = 288L
    const val GlassThereMillis = 400L
    const val OldCommandsGoneMillis = 144L
    const val DoneThereMillis = 320L

    /** Un'icona si vede dal 10% del suo contrasto, come nel verbale dei video. */
    const val Visible = 26

    /** Con tre icone il vetro copre la spunta a ~165 ms e la nuvola a ~310 (`GalleryChromeWideningTest`): fin qui la nuvola non si vede, e qui e' piena. */
    const val CloudHiddenMillis = 304L
    const val CloudFullMillis = 496L
    val SelectShown = 176L..208L
  }
}
