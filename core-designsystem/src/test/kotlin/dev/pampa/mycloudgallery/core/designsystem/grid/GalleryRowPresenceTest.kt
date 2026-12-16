package dev.pampa.mycloudgallery.core.designsystem.grid

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import kotlinx.coroutines.runBlocking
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
 * I dischi di presenza disegnati dalla riga ([GalleryGridRowPresence]) sono **gli stessi pixel** di quando li disegnava ogni cella: prima i fondi,
 * poi i fili, poi i glifi, ma i dischi non si toccano e stanno sopra la stessa foto. Si confrontano i pixel di una riga di tre celle disegnata nei
 * due modi, a riposo e con una cella premuta (il disco rimpicciolisce con lei).
 *
 * Wave 3 (Cantiere 8, la griglia senza «cruscotto tecnico», [GalleryPresence.shownIn]): «sul telefono e sul NAS» e «al sicuro» non hanno piu' un
 * disco; «solo sul NAS» e «solo sul telefono» solo in selezione o con un filtro; «da verificare» e «problema» sempre. Le due vie (la cella e la
 * riga) seguono la stessa regola: i loro pixel restano uguali in ogni stato.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryRowPresenceTest {

  val composeRule = createComposeRule()

  /** L'activity di prova con la finestra accelerata (come nel manifest vero): senza, `captureToImage` non trova niente da copiare. */
  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  private class RegisterComponentActivity : TestWatcher() {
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

  private companion object {
    /** La riga: tre celle da 80 dp a xhdpi (2 px per dp). */
    const val RowWidth = 480
    const val RowHeight = 160
  }

  private object NoActions : GalleryGridCellActions {
    override fun describe(key: Any): String = "Foto"
    override fun click(key: Any) = Unit
    override fun longClick(key: Any) = Unit
    override val clickLabel: String = "Apri"
    override val longClickLabel: String = "Seleziona"
  }

  /** Un disco che dipende da selezione e filtro, uno che non si vede mai, uno che si vede sempre. */
  private var kinds = arrayOf(GalleryPresence.NasOnly, GalleryPresence.Both, GalleryPresence.ToVerify)
  private val keys = arrayOf<Any>("a", "b", "c")
  private val interaction = GalleryGridInteractionState()
  private val rowDrawn = mutableStateOf(false)
  private val images = List(3) { mutableStateOf<ImageBitmap?>(null) }
  private var host: View? = null

  private fun stage() {
    composeRule.setContent {
      MyCloudGalleryTheme(settings = EngineSettings()) {
        host = LocalView.current
        val style = rememberGalleryGridCellStyle(cornerScale = 0f)
        val byRow = rowDrawn.value
        // Tre celle da 80 dp (160 px a xhdpi) su un fondo pieno: nessuna miniatura, il segnaposto della palette.
        Box(Modifier.testTag("riga").size(240.dp, 80.dp).background(Color.White)) {
          Row {
            for (i in kinds.indices) {
              GalleryGridCell(
                key = keys[i],
                image = images[i],
                badges = if (byRow) GalleryGridCellBadges.None else GalleryGridCellBadges(presence = kinds[i]),
                style = style,
                interaction = interaction,
                actions = NoActions,
                modifier = Modifier.size(80.dp),
              )
            }
          }
          if (byRow) {
            val presence = GalleryRowPresence(
              kinds = Array(kinds.size) { kinds[it] },
              lefts = intArrayOf(0, 160, 320),
              widths = intArrayOf(160, 160, 160),
              height = RowHeight,
              keys = keys,
            )
            GalleryGridRowPresence(presence, style, interaction, Modifier.size(240.dp, 80.dp))
          }
        }
      }
    }
    composeRule.waitForIdle()
  }

  /** I pixel della riga (la vista si disegna su un `Bitmap`, come negli altri test di pixel di questo modulo). */
  private fun capture(byRow: Boolean): IntArray {
    composeRule.runOnIdle { rowDrawn.value = byRow }
    composeRule.waitForIdle()
    val view = host!!
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    val b = composeRule.onNodeWithTag("riga").fetchSemanticsNode().boundsInRoot
    val x0 = b.left.toInt()
    val y0 = b.top.toInt()
    val out = IntArray(RowWidth * RowHeight)
    bitmap.getPixels(out, 0, RowWidth, x0, y0, RowWidth, RowHeight)
    return out
  }

  private fun assertSamePixels(a: IntArray, b: IntArray) {
    var different = 0
    for (i in a.indices) if (a[i] != b[i]) different++
    assertWithMessage("Pixel diversi fra i dischi della cella e quelli della riga").that(different).isEqualTo(0)
  }

  /** Il punto (x, 34) cade nel fondo del disco intero della cella che comincia a [cellLeft] (44 px, a 12 px dall'angolo in alto a destra). */
  private fun discPoint(cellLeft: Int): Int = 34 * RowWidth + cellLeft + 110

  /** Un punto del segnaposto della stessa cella, lontano da ogni segno. */
  private fun placeholderPoint(cellLeft: Int): Int = 100 * RowWidth + cellLeft + 20

  private fun hasDisc(pixels: IntArray, cellLeft: Int): Boolean = pixels[discPoint(cellLeft)] != pixels[placeholderPoint(cellLeft)]

  @Test
  fun laCellaNascostaNonSiDisegnaNeLeiNeIlSuoDisco_eLeAltreRestanoUguali() {
    // CU-1: la cella da cui esce (e in cui rientra) la foto del viewer resta vuota, con il suo disco di presenza; le vicine non cambiano.
    interaction.filterActive = true
    stage()
    val before = capture(byRow = true)
    composeRule.runOnIdle { interaction.hiddenKey = "b" }
    val hidden = capture(byRow = true)
    val white = 0xFFFFFFFF.toInt()
    for (y in 0 until RowHeight) {
      for (x in 0 until RowWidth) {
        val i = y * RowWidth + x
        if (x in 160 until 320) {
          assertWithMessage("la cella nascosta disegna in ($x, $y)").that(hidden[i]).isEqualTo(white)
        } else {
          assertWithMessage("una cella vicina e' cambiata in ($x, $y)").that(hidden[i]).isEqualTo(before[i])
        }
      }
    }
    // La foto e' rientrata: la cella torna com'era.
    composeRule.runOnIdle { interaction.hiddenKey = null }
    assertSamePixels(before, capture(byRow = true))
  }

  @Test
  fun conUnFiltroISegniSonoGliStessiPixelDiQuandoLiDisegnavaLaCella() {
    interaction.filterActive = true
    stage()
    val byCell = capture(byRow = false)
    val byRow = capture(byRow = true)
    // Il confronto vale solo se i dischi si vedono davvero: «solo sul NAS» (col filtro) e «da verificare» si', «sul telefono e sul NAS» no.
    assertThat(hasDisc(byCell, 0)).isTrue()
    assertThat(hasDisc(byCell, 160)).isFalse()
    assertThat(hasDisc(byCell, 320)).isTrue()
    assertSamePixels(byCell, byRow)
  }

  @Test
  fun conUnaCellaPremutaIlSuoDiscoRimpicciolisceConLei() {
    interaction.filterActive = true
    stage()
    composeRule.runOnIdle { runBlocking { interaction.press("c", reducedMotion = true) } }
    composeRule.waitForIdle()
    val byCell = capture(byRow = false)
    val byRow = capture(byRow = true)
    assertSamePixels(byCell, byRow)
    composeRule.runOnIdle { interaction.cancelPress() }
  }

  @Test
  fun aRiposoNiente_SoloSulNasNe_SulTelefonoESulNas_daVerificareSi() {
    // Wave 3: a riposo (niente selezione, niente filtro) la griglia non e' un cruscotto: resta solo il disco che chiede attenzione.
    stage()
    for (byRow in listOf(false, true)) {
      val pixels = capture(byRow)
      assertWithMessage("solo sul NAS a riposo (riga: $byRow)").that(hasDisc(pixels, 0)).isFalse()
      assertWithMessage("sul telefono e sul NAS (riga: $byRow)").that(hasDisc(pixels, 160)).isFalse()
      assertWithMessage("da verificare (riga: $byRow)").that(hasDisc(pixels, 320)).isTrue()
    }
  }

  @Test
  fun inSelezioneSoloSulNasESoloSulTelefonoSiVedono_alSicuroMai() {
    kinds = arrayOf(GalleryPresence.NasOnly, GalleryPresence.Safe, GalleryPresence.PhoneOnly)
    stage()
    val atRest = capture(byRow = true)
    assertThat(hasDisc(atRest, 0)).isFalse()
    assertThat(hasDisc(atRest, 320)).isFalse()
    // La modalita' selezione senza l'animazione dei cerchi (stanno in alto a sinistra e non toccano i dischi): i dischi entrano subito.
    composeRule.runOnIdle { interaction.selectionMode = true }
    composeRule.waitForIdle()
    val byCell = capture(byRow = false)
    val byRow = capture(byRow = true)
    assertThat(hasDisc(byRow, 0)).isTrue()
    assertThat(hasDisc(byRow, 160)).isFalse()
    assertThat(hasDisc(byRow, 320)).isTrue()
    assertSamePixels(byCell, byRow)
    // Fuori dalla selezione tornano via.
    composeRule.runOnIdle { interaction.selectionMode = false }
    composeRule.waitForIdle()
    assertSamePixels(atRest, capture(byRow = true))
  }

  @Test
  fun ilFiltroAccendeESpegneIDischiSoloSulNasESoloSulTelefono() {
    kinds = arrayOf(GalleryPresence.PhoneOnly, GalleryPresence.Both, GalleryPresence.NasOnly)
    stage()
    val atRest = capture(byRow = false)
    assertThat(hasDisc(atRest, 0)).isFalse()
    composeRule.runOnIdle { interaction.filterActive = true }
    composeRule.waitForIdle()
    val filtered = capture(byRow = false)
    assertThat(hasDisc(filtered, 0)).isTrue()
    assertThat(hasDisc(filtered, 160)).isFalse()
    assertThat(hasDisc(filtered, 320)).isTrue()
    assertSamePixels(filtered, capture(byRow = true))
    composeRule.runOnIdle { interaction.filterActive = false }
    composeRule.waitForIdle()
    assertSamePixels(atRest, capture(byRow = false))
  }

  /** Quante celle dicono qualcosa al lettore di schermo. */
  private fun describedCells(): Int = composeRule.onAllNodesWithContentDescription("Foto").fetchSemanticsNodes().size

  @Test
  fun waveB8_laCellaEsclusaSiDisegnaVuotaSenzaMiniaturaNeDisco_ancheConHiddenKeySuUnAltraCella() {
    // Wave B (B8, round 4): l'esclusione (un media revocato che la griglia disegna ancora) e' separata da `hiddenKey`. La cella esclusa e' il solo
    // segnaposto della palette, senza la miniatura arrivata ne' il disco di presenza, e muta per il lettore di schermo; spostare `hiddenKey` su
    // un'altra cella (il viewer, il menu di un'altra foto) non la rende visibile. Le vicine non cambiano.
    interaction.filterActive = true
    stage()
    val empty = capture(byRow = true)
    val red = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }.asImageBitmap()
    composeRule.runOnIdle {
      images[0].value = red
      images[1].value = red
    }
    val loaded = capture(byRow = true)
    val shown = loaded[placeholderPoint(0)]
    assertThat(android.graphics.Color.red(shown)).isGreaterThan(200)
    assertThat(android.graphics.Color.green(shown)).isLessThan(60)
    assertThat(hasDisc(loaded, 0)).isTrue()
    assertThat(describedCells()).isEqualTo(3)
    // Il segnaposto della palette: la cella "b" senza miniatura ne' disco.
    val placeholder = empty[placeholderPoint(160)]

    fun assertExcludedA(pixels: IntArray, others: IntArray) {
      for (y in 0 until RowHeight) {
        for (x in 0 until RowWidth) {
          val i = y * RowWidth + x
          if (x < 160) {
            assertWithMessage("la cella esclusa disegna in ($x, $y)").that(pixels[i]).isEqualTo(placeholder)
          } else if (x >= 320) {
            assertWithMessage("una cella vicina e' cambiata in ($x, $y)").that(pixels[i]).isEqualTo(others[i])
          }
        }
      }
    }

    composeRule.runOnIdle { interaction.excluded = { it == "a" } }
    val excluded = capture(byRow = true)
    assertExcludedA(excluded, loaded)
    for (x in 160 until 320) assertThat(excluded[100 * RowWidth + x]).isEqualTo(loaded[100 * RowWidth + x])
    assertThat(describedCells()).isEqualTo(2)

    composeRule.runOnIdle { interaction.hiddenKey = "b" }
    val hiddenB = capture(byRow = true)
    assertExcludedA(hiddenB, loaded)

    // Finito il ritardo: tutto com'era.
    composeRule.runOnIdle {
      interaction.hiddenKey = null
      interaction.excluded = null
    }
    assertSamePixels(loaded, capture(byRow = true))
    assertThat(describedCells()).isEqualTo(3)
  }

  @Test
  fun lePresenzeSiConfrontanoPerContenuto() {
    fun row(kind: GalleryPresence?) = GalleryRowPresence(arrayOf(kind), intArrayOf(0), intArrayOf(160), 160, arrayOf<Any>("a"))
    assertThat(row(GalleryPresence.NasOnly)).isEqualTo(row(GalleryPresence.NasOnly))
    assertThat(row(GalleryPresence.NasOnly)).isNotEqualTo(row(GalleryPresence.PhoneOnly))
    assertThat(row(null).any).isFalse()
    assertThat(row(GalleryPresence.ToVerify).any).isTrue()
    // Wave 3: «sul telefono e sul NAS» e «al sicuro» non si disegnano mai: valgono nessun disco (niente nodo, niente ridisegno se cambiano fra loro).
    assertThat(row(GalleryPresence.Both).any).isFalse()
    assertThat(row(GalleryPresence.Safe)).isEqualTo(row(GalleryPresence.Both))
    assertThat(row(GalleryPresence.Safe)).isEqualTo(row(null))
  }
}
