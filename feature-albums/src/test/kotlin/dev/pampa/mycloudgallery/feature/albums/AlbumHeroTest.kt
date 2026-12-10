package dev.pampa.mycloudgallery.feature.albums

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.albums.contract.Album
import dev.pampa.mycloudgallery.core.albums.contract.CoverRef
import dev.pampa.mycloudgallery.feature.albums.page.AlbumMemberUi
import dev.pampa.mycloudgallery.feature.albums.page.AlbumPageScreen
import dev.pampa.mycloudgallery.feature.albums.page.AlbumPageTags
import dev.pampa.mycloudgallery.feature.albums.page.AlbumPageUi
import dev.pampa.mycloudgallery.feature.albums.page.NoAlbumPageHandlers
import dev.pampa.mycloudgallery.feature.albums.page.albumDatesOf
import dev.pampa.mycloudgallery.feature.albums.page.heroCoverOf
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumDimens
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumHost
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumText
import java.time.LocalDate
import org.junit.Test

/**
 * Wave 3 (Cantiere 8, «aperture fotografiche»): la pagina di un album si apre con **la testata fotografica** (la copertina da bordo a bordo, sotto le
 * date dalla foto piu' vecchia alla piu' recente) e, per un album condiviso, **il mosaico dei membri** (`FluidAvatarStack`). Mentre l'album si apre,
 * lo scheletro in `FluidSkeletonTile`. La copertina si mostra solo se e' fra gli elementi visibili dell'album (Nascosti, fail-closed). Col testo al
 * 200% e da destra a sinistra la copertina resta larga quanto lo schermo.
 */
class AlbumHeroTest : AlbumsComposeTest() {

  private val scenes = Scenes()

  private fun showPage(ui: AlbumPageUi, title: String = "Album", fontScale: Float? = null, rtl: Boolean = false, dark: Boolean = false) {
    show(dark = dark, fontScale = fontScale) {
      AlbumHost {
        if (rtl) {
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            AlbumPageScreen(ui, title, scenes.thumbnails.thumbnails, NoAlbumPageHandlers)
          }
        } else {
          AlbumPageScreen(ui, title, scenes.thumbnails.thumbnails, NoAlbumPageHandlers)
        }
      }
    }
  }

  private fun exists(tag: String): Boolean = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

  private fun assertCoverFullBleed(scene: String) {
    val root = composeRule.onRoot().getUnclippedBoundsInRoot()
    val cover = composeRule.onNodeWithTag(AlbumPageTags.Cover, useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertWithMessage("$scene: la copertina parte dal bordo").that(cover.left.value).isWithin(1f).of(root.left.value)
    assertWithMessage("$scene: la copertina arriva all'altro bordo").that(cover.right.value).isWithin(1f).of(root.right.value)
    assertWithMessage("$scene: non oltre l'altezza massima").that((cover.bottom - cover.top).value).isAtMost(AlbumDimens.HeroMaxHeight.value + 1f)
  }

  private fun contentDescriptionOf(tag: String): String =
    composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")

  @Test
  fun unAlbumHaLaTestataFotograficaConLeDate() {
    showPage(scenes.pageUi(scenes.birthday), "Compleanno di Anna")
    assertThat(exists(AlbumPageTags.Hero)).isTrue()
    assertCoverFullBleed("compleanno")
    val dates = albumDatesOf(scenes.content(scenes.birthday).items)!!
    val spoken = contentDescriptionOf(AlbumPageTags.Dates)
    assertWithMessage("le date si leggono come frase").that(spoken).contains(AlbumText.day(dates.last))
    // Un album personale non ha membri.
    assertThat(exists(AlbumPageTags.Members)).isFalse()
  }

  @Test
  fun unAlbumCondivisoHaIlMosaicoDeiMembri() {
    val members = listOf(AlbumMemberUi(key = scenes.marco.value, name = "Marco"), AlbumMemberUi(key = "io", name = "Tu"), AlbumMemberUi(key = scenes.chiara.value, name = "Chiara"))
    showPage(scenes.pageUi(scenes.christmas).copy(members = members), "Natale in famiglia")
    assertThat(exists(AlbumPageTags.Members)).isTrue()
    val spoken = contentDescriptionOf(AlbumPageTags.Members)
    assertThat(spoken).contains("Marco")
    assertThat(spoken).contains("Chiara")
  }

  @Test
  fun col200EInRtl_laCopertinaResteDaBordoABordoEIMembriSiLeggono() {
    val members = listOf(AlbumMemberUi(key = scenes.marco.value, name = "Marco"), AlbumMemberUi(key = "io", name = "Tu"))
    showPage(scenes.pageUi(scenes.osloShared).copy(members = members), "Vacanza a Oslo", fontScale = 2f, rtl = true)
    assertCoverFullBleed("200% e RTL")
    assertThat(exists(AlbumPageTags.Dates)).isTrue()
    assertThat(contentDescriptionOf(AlbumPageTags.Members)).contains("Marco")
  }

  @Test
  fun alBuio() {
    showPage(scenes.pageUi(scenes.lake), "Gita al lago", dark = true)
    assertCoverFullBleed("scuro")
  }

  @Test
  fun mentreLAlbumSiApre_loScheletroInFluidSkeletonTile() {
    showPage(AlbumPageUi(), "Compleanno di Anna")
    assertThat(exists(AlbumPageTags.Skeleton)).isTrue()
    assertThat(contentDescriptionOf(AlbumPageTags.Skeleton)).isEqualTo("Apro l’album…")
    assertThat(exists(AlbumPageTags.Hero)).isFalse()
  }

  @Test
  fun unaCopertinaCheNonEFraGliElementiVisibiliNonSiMostra_Nascosti() {
    val content = scenes.content(scenes.birthday)
    val album = content.album as Album.Manual
    assertThat(heroCoverOf(album, content.items)).isNotNull()
    // Una copertina che la vista di adesso non ha (nascosta, sparita): la testata resta con le date, senza foto.
    val foreign = album.copy(cover = CoverRef.Chosen(AlbumsTestWorld.media(119)))
    assertThat(heroCoverOf(foreign, content.items)).isNull()
  }

  @Test
  fun leDateDellaTestata() {
    assertThat(AlbumText.dateRange(LocalDate.of(2026, 3, 14), LocalDate.of(2026, 3, 14))).isEqualTo("14 marzo 2026")
    assertThat(AlbumText.dateRange(LocalDate.of(2026, 3, 3), LocalDate.of(2026, 3, 14))).isEqualTo("3–14 marzo 2026")
    assertThat(AlbumText.dateRange(LocalDate.of(2026, 3, 3), LocalDate.of(2026, 4, 14))).isEqualTo("3 marzo – 14 aprile 2026")
    assertThat(AlbumText.dateRange(LocalDate.of(2025, 3, 3), LocalDate.of(2026, 4, 14))).isEqualTo("3 mar 2025 – 14 apr 2026")
    // L'ordine non conta.
    assertThat(AlbumText.dateRange(LocalDate.of(2026, 3, 14), LocalDate.of(2026, 3, 3))).isEqualTo("3–14 marzo 2026")
  }
}
