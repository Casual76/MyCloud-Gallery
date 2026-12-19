package dev.pampa.mycloudgallery.core.designsystem.design

import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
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
 * [galleryChromeCoveredMillis] contro il **bordo vero** del vetro dell'engine, fotogramma per fotogramma, uscendo dalla selezione: nessun tasto comincia
 * a comparire prima che il vetro lo copra (si vedrebbe tagliato), e nessuno aspetta molto dopo (la capsula resterebbe vuota). Il bordo in viaggio non
 * e' pubblico: si legge per riflessione. Se l'engine cambia viaggio o nomi questa prova cade, ed e' il momento di ritarare la tabella o di usare il
 * suo segnale (MG-31 e MG-33, R40).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w753dp-h1204dp-xhdpi")
class GalleryChromeWideningTest {

  private var systemScale = 1f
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
    composeRule.setContent {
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
                  repeat(icons - 1) { GalleryChromeSlot(visible = true) { GalleryChromeIconButton(FluidIcons.Check, "Tasto $it", onClick = {}) } }
                  GalleryChromeIconButton(FluidIcons.Check, "Vista", onClick = {})
                }
              }
            }
          }
        }
      }
    }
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
  }
}
