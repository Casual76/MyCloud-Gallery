package dev.pampa.mycloudgallery.feature.settings.appearance

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.AccentMode
import dev.antigravity.fluidengine.foundation.EngineAppearanceItem
import dev.antigravity.fluidengine.foundation.EngineAppearanceOrigin
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAccent
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Impostazioni › Aspetto (Fase 6A, D-R35-4; Cantiere 8, punto 4): il tema, «Nero assoluto» (spento col tema chiaro), l'accento, l'aptica e il cursore del
 * vetro, in italiano anche dove l'engine ripiegherebbe sull'inglese (D-R35-7). Con Pampa Store «Da Pampa Store» / «Solo in quest'app» e «Torna a seguire
 * Pampa Store»; senza, la sezione di sempre. Col testo al 200%, da destra a sinistra e nel tema scuro si legge e si tocca (48 dp).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w412dp-h1800dp-xhdpi")
class AppearanceScreenTest {

  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  private val words = AppearanceWords

  private fun show(
    initial: AppearanceState,
    changes: MutableList<EngineSettings> = mutableListOf(),
    onFollowShared: () -> Unit = {},
    fontScale: Float = 1f,
    direction: LayoutDirection = LayoutDirection.Ltr,
  ): (AppearanceState) -> Unit {
    var state by mutableStateOf(initial)
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), LocalLayoutDirection provides direction) {
        MyCloudGalleryTheme(settings = state.shown, protectAccessibilityData = false) {
          AppearanceScreen(
            state = state,
            onBack = {},
            onChange = { next ->
              changes += next
              state = state.copy(shown = next)
            },
            onFollowShared = onFollowShared,
          )
        }
      }
    }
    rule.waitForIdle()
    return { state = it }
  }

  /**
   * Una voce che la pagina mostra: scritta (`Text`) o detta a TalkBack. Le righe di scelta dell'engine (`FluidChoiceRow`) dicono il sottotitolo, e
   * quindi «Da Pampa Store» / «Solo in quest'app», solo nella descrizione («Chiaro, Solo in quest'app»); il cursore del vetro (`FluidSliderRow`)
   * ha il titolo come nome dello slider, e il testo sopra e' solo da leggere (senza semantica).
   */
  private fun shows(text: String): SemanticsMatcher = hasText(text, substring = true) or hasContentDescription(text, substring = true)

  private fun scrollTo(text: String): SemanticsNodeInteraction {
    rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(shows(text))
    rule.waitForIdle()
    val written = rule.onAllNodesWithText(text, substring = true)
    return if (written.fetchSemanticsNodes().isNotEmpty()) written.onFirst() else rule.onAllNodes(shows(text)).onFirst()
  }

  @Test
  fun laPaginaHaTemaNeroAssolutoAccentoApticaECursoreDelVetro_inItaliano() {
    show(AppearanceState())
    for (text in listOf(words.themeSystem, words.themeLight, words.themeDark, words.pureBlack, words.accent, words.haptics, words.glassPreference)) {
      scrollTo(text)
      assertThat(rule.onAllNodes(shows(text)).fetchSemanticsNodes()).isNotEmpty()
    }
    // Senza Pampa Store nessuna voce dice da dove viene, ne' scritto ne' a voce.
    assertThat(rule.onAllNodes(shows(words.fromShared)).fetchSemanticsNodes()).isEmpty()
    assertThat(rule.onAllNodes(shows(words.localChoice)).fetchSemanticsNodes()).isEmpty()
    assertThat(rule.onAllNodesWithText(words.followShared).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun scegliereScuroEPoiIlNeroAssoluto_daIlNeroVeroPerGliSchermiOled() {
    val changes = mutableListOf<EngineSettings>()
    show(AppearanceState(EngineSettings(themeMode = ThemeMode.LIGHT)), changes)
    // Col tema chiaro il nero non ha dove andare: l'interruttore c'e' ma non risponde.
    scrollTo(words.pureBlack).performClick()
    rule.waitForIdle()
    assertThat(changes).isEmpty()

    scrollTo(words.themeDark)
    rule.onNodeWithText(words.themeDark).performClick()
    rule.waitForIdle()
    assertThat(changes.last().themeMode).isEqualTo(ThemeMode.DARK)

    scrollTo(words.pureBlack).performClick()
    rule.waitForIdle()
    val last = changes.last()
    assertThat(last.amoledEnabled || last.themeMode == ThemeMode.AMOLED).isTrue()
  }

  @Test
  fun conPampaStore_leVociDiconoDaDoveVengono_eSiPuoTornareASeguireLoStore() {
    var follows = 0
    val shared = EngineAppearanceOrigin(shared = setOf(EngineAppearanceItem.Theme, EngineAppearanceItem.Accent, EngineAppearanceItem.Glass))
    val update = show(AppearanceState(EngineSettings(themeMode = ThemeMode.DARK), origin = shared), onFollowShared = { follows++ })
    scrollTo(words.fromShared)
    assertThat(rule.onAllNodes(shows(words.fromShared)).fetchSemanticsNodes()).isNotEmpty()
    assertThat(rule.onAllNodesWithText(words.followShared).fetchSemanticsNodes()).isEmpty()

    // Un'eccezione di quest'app: «Solo in quest'app» e, in fondo, «Torna a seguire Pampa Store».
    update(AppearanceState(EngineSettings(themeMode = ThemeMode.LIGHT), origin = shared.copy(local = setOf(EngineAppearanceItem.Theme))))
    rule.waitForIdle()
    scrollTo(words.localChoice)
    // Sotto il tema scelto (Chiaro) la riga lo dice a TalkBack.
    assertThat(rule.onAllNodes(hasContentDescription("${words.themeLight}, ${words.localChoice}")).fetchSemanticsNodes()).isNotEmpty()
    scrollTo(words.followShared).performClick()
    rule.waitForIdle()
    assertThat(follows).isEqualTo(1)
  }

  /**
   * Collaudo Fase 7 sull'emulatore: l'Ametista compariva due volte fra i pallini (il marchio e di nuovo come preset), una spuntata e l'altra no. Ora c'e'
   * un pallino solo, ed e' quello spuntato sia col marchio di serie sia con un "amethyst" salvato come preset (da una versione di prima o dallo Store).
   */
  @Test
  fun lAmetistaEUnPallinoSolo_spuntatoAncheSeSalvataComePreset() {
    val amethystDot = hasContentDescription(GalleryAccent.Amethyst.label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
    val update = show(AppearanceState())
    scrollTo(words.accent)
    rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(amethystDot)
    rule.waitForIdle()
    rule.onAllNodes(amethystDot).assertCountEquals(1)
    rule.onNode(amethystDot).assertIsSelected()

    update(AppearanceState(EngineSettings(accentMode = AccentMode.CUSTOM_PRESET, customAccentName = GalleryAccent.AMETHYST_NAME)))
    rule.waitForIdle()
    rule.onAllNodes(amethystDot).assertCountEquals(1)
    rule.onNode(amethystDot).assertIsSelected()
  }

  @Test
  fun alDoppioDelTesto_DaDestraASinistra_eNelTemaScuro_leRigheSiToccanoA48dp() {
    val changes = mutableListOf<EngineSettings>()
    show(AppearanceState(EngineSettings(themeMode = ThemeMode.DARK, amoledEnabled = true)), changes, fontScale = 2f, direction = LayoutDirection.Rtl)
    val min = with(rule.density) { 48.dp.toPx() }
    for (text in listOf(words.themeLight, words.pureBlack, words.haptics)) {
      val node = scrollTo(text).fetchSemanticsNode()
      assertThat(node.boundsInRoot.height).isAtLeast(min)
    }
    scrollTo(words.haptics).performClick()
    rule.waitForIdle()
    assertThat(changes.last().hapticsEnabled).isFalse()
  }
}
