package dev.pampa.mycloudgallery.feature.library.collections

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidConnectionCapsuleTags
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryConnection
import org.junit.Test

/**
 * Wave 3 (Cantiere 8): nelle Raccolte lo stato della connessione e' la capsula della rete (`GalleryConnectionCapsule`, la
 * `FluidConnectionCapsule` dell'engine), **nascosta quando e' tutto collegato**, al posto della riga fissa in cima. Senza lo stato (`:app` che
 * non lo passa ancora) resta la riga di prima.
 */
class CollectionsConnectionCapsuleTest : ComposeScreenTest() {

  private var connection by mutableStateOf<GalleryConnection?>(GalleryConnection.Connected)

  private fun showScreen(dark: Boolean = false, fontScale: Float? = null) = show(dark = dark, fontScale = fontScale) {
    ModalTestHost {
      CollectionsScreen(
        state = layoutOf(canTrash = true),
        contentPadding = PaddingValues(),
        backdropOut = {},
        onOpenCollection = {},
        onOpenSettings = {},
        statusHeader = { Text("Stato globale") },
        detail = { kind -> Text("dettaglio ${kind.code}") },
        connection = connection,
      )
    }
  }

  @Test
  fun tuttoCollegato_nessunaCapsulaENessunaRigaDiStato() {
    showScreen()
    composeRule.onNodeWithTag(FluidConnectionCapsuleTags.Capsule).assertDoesNotExist()
    composeRule.onNodeWithText("Stato globale").assertDoesNotExist()
  }

  @Test
  fun senzaRete_laCapsulaDiceOffline() {
    connection = GalleryConnection.Offline
    showScreen()
    composeRule.onNodeWithTag(FluidConnectionCapsuleTags.Capsule).assertExists()
    composeRule.onNodeWithContentDescription("Offline").assertExists()
  }

  @Test
  fun conLaReteMaSenzaIlNas_laFraseDellaGalleriaECioCheAspettaIlBackup() {
    connection = GalleryConnection(connected = false, label = "NAS non raggiungibile", pending = 3)
    showScreen()
    composeRule.onNodeWithContentDescription("NAS non raggiungibile · 3 in attesa di backup").assertExists()
  }

  @Test
  fun senzaUnaFraseDiceCheIlNasNonERaggiungibile() {
    connection = GalleryConnection(connected = false)
    showScreen()
    composeRule.onNodeWithContentDescription("Il NAS non è raggiungibile").assertExists()
  }

  @Test
  fun ilNasCheTorna_diceNasCollegatoEPoiSparisce() {
    connection = GalleryConnection.Offline
    showScreen()
    composeRule.onNodeWithContentDescription("Offline").assertExists()
    composeRule.mainClock.autoAdvance = false
    // Con il tempo guidato dal test la scrittura si applica a mano (come in `LoadingNoticeDelayTest` del viewer): altrimenti la capsula non
    // vede il ritorno finche' l'orologio e' fermo.
    composeRule.runOnUiThread {
      connection = GalleryConnection.Connected
      Snapshot.sendApplyNotifications()
    }
    composeRule.mainClock.advanceTimeBy(200)
    composeRule.onNodeWithContentDescription("NAS collegato").assertExists()
    // «NAS collegato» senza niente da mandare resta un momento (2 s, l'engine) e poi la capsula se ne va: tutto collegato, niente capsula.
    composeRule.mainClock.advanceTimeBy(2_500)
    composeRule.mainClock.autoAdvance = true
    composeRule.waitUntil(5_000L) {
      composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, FluidConnectionCapsuleTags.Capsule), useUnmergedTree = true)
        .fetchSemanticsNodes().isEmpty()
    }
    composeRule.onNodeWithTag(FluidConnectionCapsuleTags.Capsule).assertDoesNotExist()
  }

  @Test
  fun perTalkBackELUnTastoConLaFrase() {
    connection = GalleryConnection(connected = false, label = "VPN spenta")
    showScreen()
    composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("VPN spenta")))
      .assertExists()
      // Eccezione dichiarata (revisione della Wave 3, M10), come la riga della barra di `FluidScreen` nelle prove del backup: il bersaglio della capsula e'
      // dell'engine, 44 dp (`FluidConnectionCapsuleDefaults.TouchTarget`), non i 48 dp delle nostre prove. Soglia fissa, non letta dall'engine:
      // TODO(R38, MG-12), all'engine si chiede la capsula da 48 dp. Quando arriva, qui torna 48.
      .assertHeightIsAtLeast(ENGINE_CAPSULE_MIN_TARGET)
  }

  @Test
  fun alDoppioDelTestoEScuroLaFraseResta() {
    connection = GalleryConnection(connected = false, label = "Rete non riconosciuta")
    showScreen(dark = true, fontScale = 2f)
    composeRule.onNodeWithContentDescription("Rete non riconosciuta").assertExists()
  }

  @Test
  fun senzaLoStato_restaLaRigaDiPrimaESenzaCapsula() {
    connection = null
    showScreen()
    composeRule.onNodeWithText("Stato globale").assertExists()
    composeRule.onNodeWithTag(FluidConnectionCapsuleTags.Capsule).assertDoesNotExist()
  }
}

/** L'eccezione dichiarata per la capsula della connessione dell'engine (revisione della Wave 3, M10; TODO(R38, MG-12)): 44 dp invece di 48. */
private val ENGINE_CAPSULE_MIN_TARGET = 44.dp
