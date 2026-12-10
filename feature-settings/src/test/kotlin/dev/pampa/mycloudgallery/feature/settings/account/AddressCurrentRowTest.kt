package dev.pampa.mycloudgallery.feature.settings.account

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoRowTag
import dev.pampa.mycloudgallery.feature.settings.R
import dev.pampa.mycloudgallery.feature.settings.sharing.SharingComposeBase
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave 3 (Cantiere 8, punto 2): l'indirizzo attuale del NAS non e' piu' l'apertura della pagina (`FluidHero` con l'IP scritto in grande) ma una riga come le
 * altre, «Indirizzo attuale» col valore a destra; il perche' resta dietro la «i». Anche al doppio del testo la riga dice tutte e due le cose.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w412dp-h1800dp-xhdpi")
class AddressCurrentRowTest : SharingComposeBase() {

  private val ip = "192.168.178.58"

  @Test
  fun lIndirizzoAttualeEUnaRigaColValoreADestra() {
    show { AddressScreen(AddressUiState(available = true, currentIp = ip), AddressActions.None) }
    // Una riga sola (un nodo per TalkBack) con il nome e il valore.
    val rows = rule.onAllNodes(hasText(string(R.string.address_eyebrow)) and hasText(ip)).fetchSemanticsNodes()
    assertThat(rows).hasSize(1)
    // Il perche' c'e', dietro la «i»: la riga della «i» (`GalleryInfoRow`) e' un tasto solo che TalkBack sente come «titolo. spiegazione».
    val why = rule.onAllNodes(hasTestTag(GalleryInfoRowTag) and hasContentDescription(string(R.string.address_hero_title), substring = true))
    assertThat(why.fetchSemanticsNodes()).hasSize(1)
  }

  @Test
  fun alDoppioDelTestoLaRigaDiceAncoraIlValore() {
    show(dark = true, scale = 2f) { AddressScreen(AddressUiState(available = true, currentIp = ip), AddressActions.None) }
    assertThat(rule.onAllNodes(hasText(string(R.string.address_eyebrow)) and hasText(ip)).fetchSemanticsNodes()).isNotEmpty()
  }

  @Test
  fun nelSorgenteNessunFluidHeroMostraLIp() {
    val source = File("src/main/kotlin/dev/pampa/mycloudgallery/feature/settings/account/AddressScreen.kt").readText()
    val heroes = Regex("""FluidHero\(([\s\S]*?)\n\s*\)""").findAll(source).map { it.groupValues[1] }.toList()
    for (hero in heroes) assertWithMessage("un FluidHero con l'indirizzo").that(hero).doesNotContain("currentIp")
  }
}
