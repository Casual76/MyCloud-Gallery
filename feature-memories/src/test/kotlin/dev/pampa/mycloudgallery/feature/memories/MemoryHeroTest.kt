package dev.pampa.mycloudgallery.feature.memories

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.feature.memories.page.MemoryPageHandlers
import dev.pampa.mycloudgallery.feature.memories.page.MemoryPageScreen
import dev.pampa.mycloudgallery.feature.memories.page.NoMemoryPageHandlers
import dev.pampa.mycloudgallery.feature.memories.ui.MemoriesDimens
import dev.pampa.mycloudgallery.feature.memories.ui.MemoryPageTags
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Wave 3 (Cantiere 8, «aperture fotografiche»): la pagina di un ricordo si apre con **la copertina a tutto schermo** (da bordo a bordo, oltre i
 * margini della pagina) e **«Riproduci» di vetro** sopra, in basso al centro. Il tasto avvia la presentazione, si legge col testo al 200% e resta
 * al centro da destra a sinistra; la copertina resta larga quanto lo schermo.
 */
@Config(application = Application::class, qualifiers = "w412dp-h2600dp-xhdpi")
internal class MemoryHeroTest : MemoriesScreenTest() {

  private val scenes by lazy { MemoriesScenes(rig) }

  private fun bounds(tag: String): DpRect = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot().let {
    DpRect(it.left, it.top, it.right, it.bottom)
  }

  private fun assertFullBleedWithCenteredPlay(scene: String) {
    val root = composeRule.onRoot().getUnclippedBoundsInRoot()
    val cover = bounds(MemoryPageTags.Cover)
    val play = bounds(MemoryPageTags.Play)
    assertWithMessage("$scene: la copertina parte dal bordo").that(cover.left.value).isWithin(1f).of(root.left.value)
    assertWithMessage("$scene: la copertina arriva all'altro bordo").that(cover.right.value).isWithin(1f).of(root.right.value)
    assertWithMessage("$scene: non oltre l'altezza massima").that((cover.bottom - cover.top).value).isAtMost(MemoriesDimens.HeroMaxHeight.value + 1f)
    assertWithMessage("$scene: Riproduci sta sulla copertina").that(play.top.value).isAtLeast(cover.top.value)
    assertWithMessage("$scene: Riproduci sta sulla copertina").that(play.bottom.value).isAtMost(cover.bottom.value)
    val playCenter = (play.left.value + play.right.value) / 2f
    val coverCenter = (cover.left.value + cover.right.value) / 2f
    assertWithMessage("$scene: Riproduci al centro").that(playCenter).isWithin(1f).of(coverCenter)
  }

  @Test
  fun copertinaATuttoSchermo_conRiproduciDiVetro() {
    var played = 0
    val handlers = object : MemoryPageHandlers by NoMemoryPageHandlers {
      override fun onPlay() {
        played++
      }
    }
    showAll { MemoryPageScreen(scenes.pageOtd, images.thumbnails, handlers, Modifier.fillMaxSize()) }
    assertFullBleedWithCenteredPlay("pagina")
    composeRule.onNode(hasText("Riproduci"), useUnmergedTree = true).assertExists()
    composeRule.onNodeWithTag(MemoryPageTags.Play, useUnmergedTree = true).performClick()
    composeRule.waitForIdle()
    assertThat(played).isEqualTo(1)
  }

  @Test
  fun col200EInRtl_laCopertinaResteATuttoSchermoERiproduciSiLegge() {
    showAll(fontScale = 2f) {
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MemoryPageScreen(scenes.pageOtd, images.thumbnails, NoMemoryPageHandlers, Modifier.fillMaxSize())
      }
    }
    assertFullBleedWithCenteredPlay("200% e RTL")
    composeRule.onNode(hasText("Riproduci"), useUnmergedTree = true).assertExists()
  }

  @Test
  fun alBuio() {
    showAll(dark = true) { MemoryPageScreen(scenes.pageOtd, images.thumbnails, NoMemoryPageHandlers, Modifier.fillMaxSize()) }
    assertFullBleedWithCenteredPlay("scuro")
  }
}
