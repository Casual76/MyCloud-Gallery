package dev.pampa.mycloudgallery.feature.backup

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Il telefono (412 dp) e il tablet (1280 dp, orizzontale) dei test di layout. */
const val PHONE_QUALIFIERS = "w412dp-h915dp-xhdpi"
const val TABLET_QUALIFIERS = "w1280dp-h800dp-land-xhdpi"

/** Il telefono degli screenshot per l'utente (K3a, GF-3): il suo Galaxy S25, 360 x 780 dp. Non 412 dp, dove entrano piu' cose che sul suo schermo. */
const val SHOT_PHONE_QUALIFIERS = "w360dp-h780dp-xhdpi"

/** Il testo ingrandito dei test (come nella Libreria). */
const val LARGE_TEXT = 1.3f

/**
 * Wave 3 (Cantiere 8, punto 5): le pagine del backup sono `FluidScreen`, e la barra in alto e' dell'engine. I suoi controlli stanno nella riga dei
 * tasti, alta 46 dp: «Indietro» (`FluidBackButton`) e le azioni della barra (`FluidTopBarActions`, per esempio «Impostazioni del backup») hanno il
 * riquadro del tocco da 48 dp, ma la riga lo stringe a 46 **in altezza**; «Torna all'inizio» (il tocco sulla barra) arriva a 48 uscendo di 1 dp sopra e
 * sotto la riga, e sullo schermo ne misura 47 (la riga lo taglia), largo quanto la barra. E' un limite dell'engine, dichiarato come la capsula della rete
 * da 44 dp (`CollectionsConnectionCapsuleTest`) e la stessa barra in `SharingScreenTest`: TODO(R38, MG-12), all'engine si chiede la riga da 48 dp.
 *
 * Revisione della Wave 3 (M10): l'eccezione e' la piu' stretta possibile. Vale **solo** per un controllo che sta tutto dentro la riga della barra
 * ([isEngineBarControl]: i bordi dei nodi «Torna all'inizio» della scena), **solo per l'altezza** (la larghezza resta 48 dp) e con la soglia **fissa**
 * di [ENGINE_BAR_ROW_MIN_HEIGHT], non letta dall'engine: se l'engine stringe ancora la riga, le prove se ne accorgono. Un «Indietro» fuori dalla riga,
 * e ogni controllo delle pagine (che sono nostri), restano a 48 dp.
 */
internal const val ENGINE_BAR_ROW: String = "Torna all'inizio"

/** L'altezza minima che le prove accettano per un controllo dentro la riga della barra dell'engine: fissa (TODO(R38, MG-12)). */
internal val ENGINE_BAR_ROW_MIN_HEIGHT: Dp = 46.dp

/**
 * Se il controllo con i bordi [bounds] sta tutto dentro la riga della barra dell'engine ([barRows], i bordi dei nodi «Torna all'inizio» della scena;
 * 1 px di tolleranza). La riga stessa ci sta (sono i suoi bordi). Nessuna eccezione per nome.
 */
internal fun isEngineBarControl(bounds: Rect, barRows: List<Rect>): Boolean =
  barRows.any { row ->
    bounds.left >= row.left - 1f && bounds.top >= row.top - 1f && bounds.right <= row.right + 1f && bounds.bottom <= row.bottom + 1f
  }

/** L'altezza minima, in px: 48 dp, o [ENGINE_BAR_ROW_MIN_HEIGHT] per un controllo dentro la riga della barra (vedi [ENGINE_BAR_ROW]). */
internal fun Density.minHeightPx(engineBar: Boolean): Float =
  (if (engineBar) ENGINE_BAR_ROW_MIN_HEIGHT else GalleryDimens.MinTouchTarget).toPx()

/** La larghezza minima, in px: sempre 48 dp, anche nella barra dell'engine. */
internal fun Density.minWidthPx(): Float = GalleryDimens.MinTouchTarget.toPx()

/** Registra a mano l'activity vuota di Compose (non e' nel manifest di un modulo libreria). */
class RegisterComponentActivity : TestWatcher() {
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

/**
 * La base dei test Compose di questo modulo (Robolectric, grafica nativa, telefono da 412 dp): mostra un contenuto nel tema della galleria
 * dentro un host dei fogli (senza non si aprono) e un fondale di vetro. `setContent` si chiama **una volta** per prova: gli stati cambiano
 * dagli stati che il contenuto legge, non rimostrando la scena.
 */
abstract class BackupComposeBase {

  val composeRule: AndroidComposeTestRule<*, ComponentActivity> = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  /** Il testo ingrandito di adesso: un test lo cambia con [setFontScale] senza rimostrare la scena. */
  protected val fontScale: MutableState<Float> = mutableStateOf(1f)

  /** Mostra [content] nel tema, con un host dei fogli in scena, e aspetta che tutto sia assestato. */
  protected fun show(dark: Boolean = false, fontScale: Float? = null, content: @Composable () -> Unit) {
    this.fontScale.value = fontScale ?: 1f
    composeRule.setContent {
      val settings = EngineSettings(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
      MyCloudGalleryTheme(settings = settings) {
        val density = LocalDensity.current
        val host = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        CompositionLocalProvider(
          LocalFluidGlassModalHostState provides host,
          LocalDensity provides Density(density.density, this@BackupComposeBase.fontScale.value),
        ) {
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) { content() }
            FluidGlassModalHost(state = host, backdrop = backdrop)
          }
        }
      }
    }
    composeRule.waitForIdle()
  }

  /** Cambia il testo ingrandito della scena gia' mostrata. */
  protected fun setFontScale(value: Float) {
    composeRule.runOnIdle { fontScale.value = value }
    composeRule.waitForIdle()
  }

  /** I bordi della riga dei tasti della barra dell'engine (il nodo «Torna all'inizio»), se la scena ne ha una. */
  protected fun engineBarRows(): List<Rect> = clickable().filter { it.name() == ENGINE_BAR_ROW }.map { it.boundsInRoot }

  /** Ogni nodo toccabile sullo schermo (con un'azione di tocco e dimensioni). */
  protected fun clickable(): List<SemanticsNode> =
    composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
      .filter { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }

  /**
   * Il nome che TalkBack legge per un nodo: la descrizione, o il testo, o (per una riga di Fluid, che e' un contenitore toccabile con il
   * suo testo in un nodo figlio) quello dei figli.
   */
  protected fun SemanticsNode.name(): String =
    config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(", ").orEmpty().ifEmpty {
      config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
    }.ifEmpty { children.joinToString(" ") { it.name() }.trim() }
}

/** La base dei test Compose a un solo dispositivo (il telefono da 412 dp). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
abstract class ComposeBackupTest : BackupComposeBase()

/** Lo stesso sul tablet (1280 dp, orizzontale). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = TABLET_QUALIFIERS)
abstract class ComposeBackupTabletTest : BackupComposeBase()

/** Un telefono alto: i test dei bordi vedono tutta la pagina (una riga mezza fuori da una lista che scorre non e' un controllo storto). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h2600dp-xhdpi")
abstract class ComposeBackupTallTest : BackupComposeBase()

/** Un tablet alto, per lo stesso motivo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w1280dp-h1600dp-xhdpi")
abstract class ComposeBackupTallTabletTest : BackupComposeBase()
