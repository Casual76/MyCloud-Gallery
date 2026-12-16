package dev.pampa.mycloudgallery.feature.library.collections

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Folder
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.feature.library.collections.testing.CollectionsSectionSamples
import org.junit.Test
import org.robolectric.annotation.Config

class CollectionsTileTextTest : ComposeScreenTest() {
  @Test
  @Config(qualifiers = "w800dp-h1280dp-xhdpi")
  fun sulTabletAlDuecentoLeParoleDiUtilityENascostiRestanoIntere() = verificaTitoli(scuro = false)

  @Test
  @Config(qualifiers = "w753dp-h1205dp-340dpi")
  fun sulTabS9AlDuecentoInRtlLeParoleRestanoIntere() = verificaTitoli(scuro = true)

  @Test
  @Config(qualifiers = "w360dp-h900dp-xhdpi")
  fun sulTelefonoAlDuecentoInRtlLeParoleRestanoIntere() = verificaTitoli(scuro = true)

  /** Review di Wave C (P2-3): il numero delle operazioni sul NAS compare e sparisce senza spostare le piastrelle, e le parole restano intere. */
  @Test
  @Config(qualifiers = "w360dp-h900dp-xhdpi")
  fun sulTelefonoIlNumeroDelleOperazioniNonCambiaLeColonne() {
    val titles = listOf("Cartelle NAS", "Spazio NAS", "Cestino del NAS", "Operazioni in corso")
    var active by mutableIntStateOf(0)
    show {
      val state = CollectionsLayoutState(
        listOf(
          CollectionsSection(
            CollectionSections.NAS, SectionText.Raw("NAS"),
            titles.mapIndexed { i, title ->
              SectionRow.Entry(CollectionEntry("nas/$i", title, "Frase", FluidIcons.Folder, FluidTone.Info, badge = if (i == titles.lastIndex) active else 0))
            },
          ),
        ),
      )
      LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) { collectionsGallery(state, null, null, {}, {}) }
    }
    fun places() = titles.map { composeRule.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
    val before = places()
    assertWithMessage("due colonne").that(before.map { it.left }.distinct()).hasSize(2)
    for (count in listOf(2, 128, 0)) {
      composeRule.runOnIdle { active = count }
      composeRule.waitForIdle()
      if (count > 0) composeRule.onNodeWithText("$count", useUnmergedTree = true).assertIsDisplayed()
      assertWithMessage("con $count operazioni").that(places()).isEqualTo(before)
      titles.forEach(::verificaParoleIntere)
    }
  }

  private fun verificaTitoli(scuro: Boolean) {
    val utility = checkNotNull(CollectionsSectionSamples.utility().group.value)
    val state = CollectionsLayoutState(
      listOf(
        CollectionsSection(CollectionSections.UTILITY, SectionText.Raw(utility.title), utility.entries.map { SectionRow.Entry(it) }),
        CollectionsSection("hidden", SectionText.Raw("Nascosti"), listOf(SectionRow.Kind(CollectionRow(CollectionKind.HIDDEN, null)))),
      ),
    )
    show(dark = scuro, fontScale = 2f) {
      CompositionLocalProvider(LocalLayoutDirection provides if (scuro) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) {
          collectionsGallery(state, null, null, {}, {})
        }
      }
    }
    (utility.entries.map { it.title } + "Nascosti").forEach(::verificaParoleIntere)
  }

  private fun verificaParoleIntere(title: String) {
    val node = composeRule.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode()
    val results = mutableListOf<TextLayoutResult>()
    checkNotNull(node.config[SemanticsActions.GetTextLayoutResult].action).invoke(results)
    val layout = results.single()
    assertWithMessage(title).that(layout.hasVisualOverflow).isFalse()
    for (line in 0 until layout.lineCount) {
      assertWithMessage(title).that(layout.isLineEllipsized(line)).isFalse()
      val end = layout.getLineEnd(line, visibleEnd = true)
      assertWithMessage("«$title» dopo «${title.take(end)}»").that(end == title.length || title[end].isWhitespace()).isTrue()
    }
  }
}
