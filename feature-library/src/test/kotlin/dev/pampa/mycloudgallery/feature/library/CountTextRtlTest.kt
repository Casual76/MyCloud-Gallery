package dev.pampa.mycloudgallery.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.feature.library.collections.ComposeScreenTest
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "ar-rSA-ldrtl-w800dp-h1280dp-xhdpi")
class CountTextRtlTest : ComposeScreenTest() {
  @Test
  fun inRtlIlRiepilogoMantieneOgniNumeroPrimaDelSuoNome() = verificaOrdine("92.018 foto, 7.981 video")

  @Test
  fun inRtlIlNumeroPrecedeSelezionati() = verificaOrdine("7 selezionati")

  private fun verificaOrdine(frase: String) {
    show(dark = true, fontScale = 2f) {
      // Forza anche il paragrafo RTL. Il solo layout RTL puo' ereditare la direzione dalla prima lettera italiana.
      CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalTextStyle provides LocalTextStyle.current.copy(textDirection = TextDirection.Rtl),
      ) {
        Column {
          Text(photoVideoSummary(92_018, 7_981))
          Text(countText(R.plurals.selection_count, 7))
        }
      }
    }
    val node = composeRule.onNodeWithText(frase, substring = true, useUnmergedTree = true).fetchSemanticsNode()
    val results = mutableListOf<TextLayoutResult>()
    checkNotNull(node.config[SemanticsActions.GetTextLayoutResult].action).invoke(results)
    val layout = results.single()
    val text = layout.layoutInput.text.text
    val start = text.indexOf(frase)
    val positions = frase.indices.filterNot { frase[it].isWhitespace() }.map { layout.getBoundingBox(start + it).center.x }
    assertWithMessage(frase).that(positions).isInStrictOrder()
  }
}
