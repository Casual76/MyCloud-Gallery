package dev.pampa.mycloudgallery.feature.integrations.picker

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbumKey
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationCategory
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChip
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChipKind
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 7 (Wave 2D): la barra di ricerca, i chip interpretati, le schede rapide e l'elenco degli album del selettore, letti come li legge TalkBack e misurati
 * come i bordi del selettore: ogni controllo ha un nome e un ruolo (campo, scheda, pulsante), e' alto e largo almeno 48 dp, sta nello schermo e non si
 * sovrappone agli altri, a testo 1,0 e 1,3; nessun testo tagliato a 2,0.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
class PickerSearchScreenTest : PickerComposeBase() {

  // Nove celle: tre righe che stanno sotto barra, schede e chip anche a testo 1,3, cosi' nessuna cella e' tagliata dal bordo della griglia.
  private val library = PickerSamples.library(count = 9)
  private val env = PickerSamples.env(library)
  private val multi = PickerSamples.request(multiple = true)
  private val chips = listOf(
    IntegrationChip("marzo 2024", IntegrationChipKind.DATE),
    IntegrationChip("Roma", IntegrationChipKind.PLACE),
    IntegrationChip("Video", IntegrationChipKind.TYPE),
    IntegrationChip("Anna", IntegrationChipKind.PERSON),
  )
  private val album = IntegrationAlbum(IntegrationAlbumKey("00000000-0000-0000-0000-000000000077"), "Mare d'estate", 12, null)

  private fun grid(query: String = "", category: IntegrationCategory = IntegrationCategory.RECENT, withChips: Boolean = false): PickerUi =
    PickerSamples.grid(library, multi, selected = 2).copy(searchAvailable = true, query = query, category = category, chips = if (withChips) chips else emptyList())

  private fun states(): List<Pair<String, PickerUi>> = listOf(
    "barra vuota" to grid(),
    "ricerca con chip" to grid(query = "mare a Roma", withChips = true),
    "nessun risultato" to grid(query = "zzz").copy(items = PickerItems.Empty),
    "scheda video" to grid(category = IntegrationCategory.VIDEOS),
    "elenco album" to grid(category = IntegrationCategory.ALBUMS).copy(items = PickerItems.Empty, albums = listOf(album)),
    "album aperto" to grid(category = IntegrationCategory.ALBUMS).copy(album = album),
    "nessun album" to grid(category = IntegrationCategory.ALBUMS).copy(items = PickerItems.Empty, albums = emptyList()),
  )

  private fun Rect.overlaps(other: Rect): Boolean = left < other.right - 1f && other.left < right - 1f && top < other.bottom - 1f && other.top < bottom - 1f

  private fun Rect.contains(other: Rect): Boolean = left <= other.left + 1f && top <= other.top + 1f && right >= other.right - 1f && bottom >= other.bottom - 1f

  private fun assertBounds(where: String) {
    val min = with(composeRule.density) { GalleryDimens.MinTouchTarget.toPx() }
    val root = composeRule.onAllNodes(SemanticsMatcher("radice") { it.isRoot }).fetchSemanticsNodes().first().boundsInRoot
    val nodes = clickable()
    assertWithMessage("$where: ci sono cose da toccare").that(nodes).isNotEmpty()
    for (node in nodes) {
      val b = node.boundsInRoot
      assertWithMessage("$where: ${node.name()} $b alto almeno 48 dp").that(b.height).isAtLeast(min - 1f)
      assertWithMessage("$where: ${node.name()} $b largo almeno 48 dp").that(b.width).isAtLeast(min - 1f)
      assertWithMessage("$where: ${node.name()} $b dentro lo schermo").that(b.left >= root.left - 1f && b.right <= root.right + 1f).isTrue()
      assertWithMessage("$where: un controllo senza nome $b").that(node.name()).isNotEmpty()
    }
    for (i in nodes.indices) for (j in i + 1 until nodes.size) {
      val a = nodes[i].boundsInRoot
      val b = nodes[j].boundsInRoot
      if (a.contains(b) || b.contains(a)) continue
      assertWithMessage("$where: ${nodes[i].name()} e ${nodes[j].name()} si sovrappongono").that(a.overlaps(b)).isFalse()
    }
  }

  @Test
  fun ogniStatoRispettaIBordiAUnoEATreDecimi() {
    val ui = mutableStateOf(states().first().second)
    show { PickerScreen(ui = ui.value, request = multi, env = env, actions = PickerActions()) }
    for (scale in listOf(1f, LARGE_TEXT)) {
      setFontScale(scale)
      for ((name, state) in states()) {
        composeRule.runOnIdle { ui.value = state }
        composeRule.waitForIdle()
        assertBounds("$name ${scale}x")
      }
    }
  }

  @Test
  fun leRegoleDiTalkBackValgonoATestoUnoEDue() {
    val ui = mutableStateOf(states().first().second)
    show { PickerScreen(ui = ui.value, request = multi, env = env, actions = PickerActions()) }
    for ((name, state) in states()) {
      composeRule.runOnIdle { ui.value = state }
      for (scale in listOf(1f, 2f)) {
        fontScale.value = scale
        composeRule.waitForIdle()
        // Le celle di `FluidPreviewGrid` (MG-04) non hanno un ruolo dall'engine: la stessa eccezione di `PickerAccessibilityTest` (pickerA11yConfig).
        val found = A11yAssertions.check(composeRule.onRoot().fetchSemanticsNode(), pickerA11yConfig(composeRule.density))
        assertWithMessage("$name a testo $scale: " + found.joinToString(" | ")).that(found).isEmpty()
      }
    }
  }

  @Test
  fun leSchedeSonoSchedeConLaSceltaDetta_EUnToccoLeCambia() {
    val chosen = ArrayList<IntegrationCategory>()
    show { PickerScreen(ui = grid(category = IntegrationCategory.FAVORITES), request = multi, env = env, actions = PickerActions(onSelectCategory = { chosen += it })) }
    val tabs = composeRule.onAllNodes(SemanticsMatcher("scheda") { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }).fetchSemanticsNodes()
    assertThat(tabs.map { it.name() }).containsExactly("Recenti", "Album", "Preferiti", "Video", "Solo sul NAS").inOrder()
    val selected = tabs.filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map { it.name() }
    assertThat(selected).containsExactly("Preferiti")
    composeRule.onNode(hasText("Solo sul NAS")).performClick()
    assertThat(chosen).containsExactly(IntegrationCategory.NAS_ONLY)
  }

  @Test
  fun laBarraHaUnNome_ScriveECancella_EIChipDiconoCosaHannoCapito() {
    val typed = ArrayList<String>()
    var cleared = 0
    val ui = mutableStateOf(grid())
    show {
      PickerScreen(
        ui = ui.value,
        request = multi,
        env = env,
        actions = PickerActions(onQueryChange = { typed += it }, onClearQuery = { cleared++ }),
      )
    }
    composeRule.onNode(hasContentDescription("Cerca nella libreria")).performTextInput("mare")
    assertThat(typed.last()).isEqualTo("mare")
    // Niente "Cancella" finche' non c'e' testo.
    assertThat(composeRule.onAllNodes(hasContentDescription("Cancella la ricerca")).fetchSemanticsNodes()).isEmpty()

    composeRule.runOnIdle { ui.value = grid(query = "mare a Roma", withChips = true) }
    composeRule.waitForIdle()
    composeRule.onNode(hasText("Ricerca per:")).assertExists()
    composeRule.onNode(hasContentDescription("Luogo: Roma")).assertExists()
    composeRule.onNode(hasContentDescription("Data: marzo 2024")).assertExists()
    composeRule.onNode(hasContentDescription("Persona: Anna")).assertExists()
    composeRule.onNode(hasContentDescription("Cancella la ricerca")).performClick()
    assertThat(cleared).isEqualTo(1)
  }

  @Test
  fun unaRicercaSenzaRisultatiLoDice() {
    show { PickerScreen(ui = grid(query = "zzz").copy(items = PickerItems.Empty), request = multi, env = env, actions = PickerActions()) }
    composeRule.onNode(hasText("Nessun risultato")).assertExists()
  }

  @Test
  fun lElencoDegliAlbumApreUnAlbum_ETuttiGliAlbumTornaIndietro() {
    val opened = ArrayList<IntegrationAlbum>()
    var closed = 0
    val ui = mutableStateOf(grid(category = IntegrationCategory.ALBUMS).copy(items = PickerItems.Empty, albums = listOf(album)))
    show {
      PickerScreen(
        ui = ui.value,
        request = multi,
        env = env,
        actions = PickerActions(onOpenAlbum = { opened += it }, onCloseAlbum = { closed++ }),
      )
    }
    composeRule.onNode(hasText("Mare d'estate")).performClick()
    assertThat(opened).containsExactly(album)
    composeRule.onNode(hasText("12 elementi")).assertExists()
    composeRule.runOnIdle { ui.value = grid(category = IntegrationCategory.ALBUMS).copy(album = album) }
    composeRule.waitForIdle()
    composeRule.onNode(hasContentDescription("Tutti gli album")).performClick()
    assertThat(closed).isEqualTo(1)
  }
}
