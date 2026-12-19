package dev.pampa.mycloudgallery.core.designsystem.design

import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.ui.fluid.FluidGlassContainerDiagnostics
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModel
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.glass.backdrop.FluidGlassDiagnostics
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import java.time.Duration
import kotlinx.coroutines.launch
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
 * Le icone della capsula contro il **bordo vero** del vetro dell'engine, fotogramma per fotogramma, uscendo dalla selezione: nessun tasto comincia
 * a comparire prima che il vetro lo copra (si vedrebbe tagliato), e nessuno aspetta molto dopo (la capsula resterebbe vuota). Prima la tabella
 * ([galleryChromeCoveredMillis]) da sola, poi l'opacita' che le icone vere hanno in [GalleryChromeCommands], anche con un buco di fotogrammi e coi
 * tocchi rapidi. Il bordo in viaggio e l'opacita' disegnata non sono pubblici: si leggono per riflessione. Se l'engine cambia viaggio o nomi questa prova cade, ed e' il momento di ritarare la tabella o di usare il
 * suo segnale (MG-31 e MG-33, R40).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w753dp-h1204dp-xhdpi")
class GalleryChromeWideningTest {

  private var systemScale by mutableFloatStateOf(1f)
  val composeRule = createComposeRule(effectContext = object : MotionDurationScale { override val scaleFactor: Float get() = systemScale })

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      shadowOf(app.packageManager).addOrUpdateActivity(
        ActivityInfo().apply {
          name = ComponentActivity::class.java.name
          packageName = app.packageName
          flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
        },
      )
    }
  }).around(composeRule)

  private val selecting = mutableStateOf(true)

  @Before
  fun start() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
    FluidGlassDiagnostics.forceShaderVerdictsForTesting(accept = true)
    diagnostics("setTrackForTesting", true)
  }

  @After
  fun stop() {
    FluidGlassDiagnostics.resetForTesting()
    FluidGlassContainerDiagnostics.resetForTesting()
  }

  @Test
  fun leIconeNonAnticipanoIlVetroEneanchePerdonoTempo() = assertFollowsTheGlass(icons = 3)

  @Test
  fun conDueIcone() = assertFollowsTheGlass(icons = 2)

  @Test
  fun conQuattroIcone() = assertFollowsTheGlass(icons = 4)

  @Test
  fun conCinqueIcone() = assertFollowsTheGlass(icons = 5)

  @Test
  fun colTestoGrandeEDaDestraASinistra() = assertFollowsTheGlass(icons = 3, fontScale = 2f, rtl = true)

  @Test
  fun conLeAnimazioniRallentate() = assertFollowsTheGlass(icons = 3, scale = 2f)

  @Test
  fun conLeAnimazioniAccelerate() = assertFollowsTheGlass(icons = 3, scale = 0.5f)

  /** La tabella sale sempre: un tasto piu' lontano dal bordo fermo non arriva mai prima di uno piu' vicino. */
  @Test
  fun laTabellaSaleSempre() {
    val samples = (0..100).map { galleryChromeCoveredMillis(it / 100f) }
    samples.zipWithNext().forEach { (a, b) -> assertThat(b).isAtLeast(a) }
  }

  @Test
  fun leIconeVereArrivanoColVetro() {
    showReal()
    val seen = watch("Fine", 0L to { selecting.value = false })
    for ((tag, icon) in seen) {
      assertWithMessage("$tag: coperta a ${icon.covered} ms, visibile a ${icon.shown}").that(icon.shown - icon.covered).isIn(0L..RealLateMillis)
      assertWithMessage("$tag alla fine").that(icon.alpha).isEqualTo(1f)
    }
    assertThat(seen.getValue("spunta").shown).isLessThan(seen.getValue("nuvola").shown)
  }

  /**
   * Un buco di fotogrammi subito dopo «Fine» (il pannello che sale da 30 a 120 Hz, o un fotogramma pesante): nei suoi primi passi l'engine perde quel
   * tempo, e con un orologio a muro le icone arrivavano prima del vetro.
   */
  @Test
  fun conUnBucoDiFotogrammiLeIconeAspettanoLoStessoIlVetro() {
    showReal()
    for (hole in listOf(34L, 60L, 90L)) for (at in 1..9) {
      reset()
      clock.skip(at, hole)
      val seen = watch("Fine, buco di $hole ms al fotogramma $at", 0L to { selecting.value = false })
      // Il passo di riserva del tetto (`CappedSteps`): li' il vetro corre gia' e le icone no, quindi tardano del buco, ma non si vedono tagliate.
      val late = if (at == SpareFrame) RealLateMillis + hole + Frame else RealLateMillis
      for ((tag, icon) in seen) assertWithMessage("$tag, buco di $hole ms al fotogramma $at").that(icon.shown - icon.covered).isAtMost(late)
    }
  }

  /** «Fine», «Seleziona», «Fine» di fila: ogni «Fine» e' un viaggio nuovo del vetro, anche se Compose riprende la riga che stava uscendo. */
  @Test
  fun conFineSelezionaFineLeIconeAspettanoLoStessoIlVetro() {
    showReal()
    for (first in listOf(144L, 256L, 400L, 592L, 704L)) for (second in listOf(96L, 192L, 256L, 320L)) {
      reset()
      watch(
        "Fine, Seleziona a $first, Fine dopo $second",
        0L to { selecting.value = false },
        first to { selecting.value = true },
        first + second to { selecting.value = false },
      )
    }
  }

  /** Con «Seleziona» e «Fine» a uno o due fotogrammi la capsula non fa in tempo a stringersi: il vetro continua il primo viaggio, e le icone con lui. */
  @Test
  fun conDueTocchiQuasiInsiemeLeIconeSeguonoIlViaggioInCorso() {
    showReal()
    for (first in listOf(64L, 96L, 144L, 192L, 256L)) for (second in listOf(16L, 32L, 48L, 64L)) {
      reset()
      watch(
        "Fine, Seleziona a $first, Fine dopo $second",
        0L to { selecting.value = false },
        first to { selecting.value = true },
        first + second to { selecting.value = false },
      )
    }
  }

  /** Un'attivita' che comincia mentre la capsula si riapre la allarga ancora: chi aspettava il vetro non lo anticipa. */
  @Test
  fun unTastoCheArrivaMentreIlVetroSiRiapreNonLoAnticipa() {
    showReal()
    for (after in listOf(48L, 96L, 128L, 160L, 192L, 240L)) {
      composeRule.runOnIdle { activity.value = false }
      reset()
      val seen = watch("Fine, attivita' a $after", 0L to { selecting.value = false }, after to { activity.value = true })
      assertThat(seen.getValue("attivita'").alpha).isEqualTo(1f)
    }
  }

  /** La partenza del vetro non segue la durata delle animazioni, il suo viaggio si': le icone vere tengono conto di tutti e due. */
  @Test
  fun conOgniDurataDelleAnimazioniLeIconeVereSeguonoIlVetro() {
    for (scale in listOf(1f, 0.25f, 0.5f, 2f, 5f)) {
      composeRule.runOnIdle { systemScale = scale }
      if (scale == 1f) showReal() else reset()
      val seen = watch("Fine a ${scale}x", 0L to { selecting.value = false })
      val late = RealLateMillis * maxOf(1f, scale)
      for ((tag, icon) in seen) assertWithMessage("$tag a ${scale}x").that((icon.shown - icon.covered).toFloat()).isAtMost(late)
    }
  }

  @Test
  fun dopoUnaSelezioneBrevissimaLeIconeAspettanoLoStessoIlVetro() {
    showReal()
    for (held in listOf(16L, 32L, 48L, 64L, 80L, 96L, 112L, 160L, 240L, 320L)) {
      reset(selecting = false)
      watch("Seleziona, Fine dopo $held", 0L to { selecting.value = true }, held to { selecting.value = false })
    }
  }

  /** Cio' che si vede di un'icona: da quando il vetro la copre per sempre, da quando si vede per sempre, e quanto alla fine. */
  private class Seen(var covered: Long = 0, var shown: Long = 0, var alpha: Float = 0f)

  /** Esegue [script] (dopo quanti millisecondi, che cosa) e pretende in ogni fotogramma che nessuna icona si veda fuori dal vetro. */
  private fun watch(name: String, vararg script: Pair<Long, () -> Unit>): Map<String, Seen> {
    val seen = LinkedHashMap<String, Seen>()
    var journeys = 0
    for (millis in 0L..script.last().first + (RealWatchedMillis * maxOf(1f, systemScale)).toLong() step Frame) {
      script.firstOrNull { it.first == millis }?.let {
        composeRule.runOnIdle(it.second)
        Snapshot.sendApplyNotifications()
      }
      advance()
      val glass = flying()
      if (glass != null) journeys++
      for ((tag, icon) in icons) {
        if (!icon.isAttached) continue
        val of = seen.getOrPut(tag) { Seen() }
        // L'icona di 22 dp in mezzo al tasto di 48: oltre il bordo che si allarga non deve sporgere.
        val out = if (glass == null) 0f else (glass.left - container().localPositionOf(icon, Offset.Zero).x) / Px - 13f
        of.alpha = drawnAlpha(icon)
        if (out > 0f) of.covered = millis + Frame
        if (of.alpha < VisibleAlpha) of.shown = millis + Frame
        assertWithMessage("$name: $tag a $millis ms sporge di $out dp, opacita' ${of.alpha}").that(out > 0f && of.alpha >= VisibleAlpha).isFalse()
      }
    }
    assertWithMessage("$name: il vetro ha viaggiato").that(journeys).isGreaterThan(0)
    return seen
  }

  private fun reset(selecting: Boolean = true) {
    composeRule.runOnIdle { this.selecting.value = selecting }
    Snapshot.sendApplyNotifications()
    repeat((90 * maxOf(1f, systemScale)).toInt()) { advance() }
  }

  private val activity = mutableStateOf(false)
  private val icons = LinkedHashMap<String, LayoutCoordinates>()
  private val clock = SkippingClock()

  /** La capsula con nuvola, spunta e tre puntini, in una composizione che usa [clock]. */
  private fun showReal() {
    composeRule.setContent {
      val scope = rememberCoroutineScope()
      val recomposer = remember {
        clock.parent = scope.coroutineContext[MonotonicFrameClock]!!
        Recomposer(scope.coroutineContext + clock).also { scope.launch(clock) { it.runRecomposeAndApplyChanges() } }
      }
      AndroidView(
        factory = { context ->
          ComposeView(context).apply {
            setParentCompositionContext(recomposer)
            setContent { Scene(icons = 3, fontScale = 1f, rtl = false) { tag -> Modifier.onPlaced { icons[tag] = it } } }
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    }
    settle()
  }

  /** L'orologio dei fotogrammi della prova, che puo' saltare avanti come fa uno schermo quando perde dei fotogrammi. */
  private class SkippingClock : MonotonicFrameClock {
    lateinit var parent: MonotonicFrameClock
    private var skipped = 0L
    private var left = 0
    private var hole = 0L
    private var last = -1L

    fun skip(at: Int, millis: Long) {
      left = at
      hole = millis * 1_000_000L
    }

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = parent.withFrameNanos { now ->
      if (now != last) {
        last = now
        if (left > 0 && --left == 0) skipped += hole
      }
      onFrame(now + skipped)
    }
  }

  private fun assertFollowsTheGlass(icons: Int, fontScale: Float = 1f, rtl: Boolean = false, scale: Float = 1f) {
    systemScale = scale
    show(icons, fontScale, rtl)
    val narrow = capsule()
    composeRule.runOnIdle { selecting.value = false }
    Snapshot.sendApplyNotifications()
    val edges = ArrayList<Pair<Long, Rect>>()
    for (millis in Frame..(WatchedMillis * maxOf(1f, scale)).toLong() step Frame) {
      advance()
      flying()?.let { edges += millis to it }
    }
    val wide = capsule()
    assertWithMessage("il vetro ha viaggiato").that(edges.size).isGreaterThan(10)
    for (rank in 2..icons) {
      // Dal bordo fermo al bordo esterno dell'icona, con l'aria della curva: lo stesso conto di `uncoveredByTheGlass`.
      val reach = (GalleryChromeDefaults.CapsulePadding.value + rank * 48f - Inset) * Px
      val covered = edges.first { (_, glass) -> (if (rtl) glass.right - wide.left else wide.right - glass.left) >= reach }.first
      val late = JourneyStartMillis * (1f / scale - 1f)
      val shown = ClockStart + (galleryChromeCoveredMillis(((reach - narrow.width) / (wide.width - narrow.width)).coerceAtLeast(0f)) + late) * scale
      assertWithMessage("$icons icone, la $rank dal bordo: coperta a $covered ms, comincia a $shown").that(shown).isAtLeast(covered.toFloat())
      assertWithMessage("$icons icone, la $rank dal bordo: coperta a $covered ms, comincia a $shown").that(shown).isAtMost(covered + LateMillis * maxOf(1f, scale))
    }
  }

  private fun show(icons: Int, fontScale: Float, rtl: Boolean) {
    composeRule.setContent { Scene(icons, fontScale, rtl) }
    settle()
  }

  /** La capsula vera della Libreria con [icons] tasti; [track] segue quelli che il vetro deve scoprire, dal piu' lontano. */
  @Composable
  private fun Scene(icons: Int, fontScale: Float, rtl: Boolean, track: (String) -> Modifier = { Modifier }) {
    MyCloudGalleryTheme(settings = EngineSettings()) {
      val source = rememberGlassBackdrop()
      CompositionLocalProvider(
        LocalFluidGlassModel provides FluidGlassModel.Liquid,
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalDensity provides Density(LocalDensity.current.density, fontScale),
      ) {
        Box(Modifier.fillMaxSize()) {
          Box(Modifier.fillMaxSize().glassBackdropSource(source).background(MaterialTheme.colorScheme.tertiary))
          val palette = GalleryChromeStyles.adaptivePalette()
          GalleryChromeCommands(
            style = GalleryChromeStyles.adaptive(GalleryLegibility.adapt(palette.unknown, palette)),
            backdrop = source,
            modifier = Modifier.align(Alignment.TopEnd),
            detached = GalleryChromeDetachedCommand(visible = false, selecting = selecting.value) {},
          ) {
            GalleryChromeSwap(state = selecting.value, compact = { it }) { choosing ->
              if (choosing) {
                GalleryChromeTextButton(label = "Fine", onClick = {})
              } else {
                GalleryChromeSlot(visible = activity.value) { GalleryChromeIconButton(FluidIcons.Check, "attivita'", onClick = {}, modifier = track("attivita'")) }
                repeat(icons - 1) {
                  val tag = if (it == icons - 2) "spunta" else if (it == 0) "nuvola" else "tasto $it"
                  GalleryChromeSlot(visible = true) { GalleryChromeIconButton(FluidIcons.Check, tag, onClick = {}, modifier = track(tag)) }
                }
                GalleryChromeIconButton(FluidIcons.Check, "Vista", onClick = {})
              }
            }
          }
        }
      }
    }
  }

  private fun settle() {
    composeRule.waitForIdle()
    composeRule.mainClock.autoAdvance = false
    repeat(80) { advance() }
  }

  private fun advance() {
    composeRule.mainClock.advanceTimeBy(Frame)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Frame))
  }

  private fun capsule(): Rect = FluidGlassContainerDiagnostics.lastRest.single().bounds

  /** Il riquadro del vetro in viaggio in questo fotogramma, o null da fermo. */
  private fun flying(): Rect? {
    val container = (diagnostics("getTrackedForTesting") as List<*>).last()!!
    val driver = field(container, "driver")!!
    val frame = field(driver, "frame") ?: return null
    return (field(frame, "pieces") as List<*>).map { field(it!!, "bounds") as Rect }.single()
  }

  private fun container(): LayoutCoordinates = field((diagnostics("getTrackedForTesting") as List<*>).last()!!, "coordinates") as LayoutCoordinates

  /** L'opacita' con cui [icon] e' disegnata: il prodotto di quelle di tutti i livelli che la contengono, com'erano all'ultimo fotogramma. */
  private fun drawnAlpha(icon: LayoutCoordinates): Float {
    val type = generateSequence<Class<*>>(icon.javaClass) { it.superclass }.first { it.simpleName == "NodeCoordinator" }
    fun member(name: String) = type.declaredFields.firstOrNull { it.name == name }?.apply { isAccessible = true } ?: error("Compose non ha piu' NodeCoordinator.$name")
    val layer = member("layer")
    val alpha = member("lastLayerAlpha")
    val parent = member("wrappedBy")
    return generateSequence<Any>(icon) { parent.get(it) }.filter { layer.get(it) != null }.fold(1f) { all, at -> all * alpha.getFloat(at) }
  }

  private fun field(owner: Any, name: String): Any? {
    val found = owner.javaClass.declaredFields.firstOrNull { it.name == name || it.name == "$name\$delegate" } ?: error("l'engine non ha piu' ${owner.javaClass.simpleName}.$name")
    val value = found.apply { isAccessible = true }.get(owner)
    return if (found.name.endsWith("\$delegate")) (value as androidx.compose.runtime.State<*>).value else value
  }

  /** Gli `internal` dell'engine hanno il nome del modulo in coda. */
  private fun diagnostics(name: String, vararg arguments: Any): Any? {
    val method = FluidGlassContainerDiagnostics.javaClass.methods.firstOrNull { it.name.startsWith(name) } ?: error("l'engine non ha piu' $name")
    return method.invoke(FluidGlassContainerDiagnostics, *arguments)
  }

  private companion object {
    const val Frame = 16L
    const val Px = 2f
    const val Inset = 9f
    const val WatchedMillis = 640L

    /** L'orologio della riga parte due fotogrammi dopo il cambio: quello che compone, e quello da cui conta (`GalleryChromePlaneTest` lo vede sulle icone). */
    const val ClockStart = 2 * Frame

    /** Quanto dopo il vetro puo' cominciare un'icona: la tabella e' quella del caso piu' lento. */
    const val LateMillis = 48f

    /** Un'icona si vede dal 10%, come nel verbale dei video. Da quando comincia a quando si vede passa un fotogramma. */
    const val VisibleAlpha = 0.1f
    const val RealLateMillis = 64L
    const val RealWatchedMillis = 1_008L

    /** Il cambio si compone al primo fotogramma, la riga conta dal secondo, il vetro parte al terzo: i suoi passi col tetto finiscono al sesto. */
    const val SpareFrame = 7
  }
}
