package dev.pampa.mycloudgallery.core.designsystem.a11y

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidSelectHost
import dev.antigravity.fluidengine.ui.fluid.FluidSelectOption
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSelectHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 10, I3 della revisione di sicurezza (C439): un dialogo e' una finestra a se', con una vista che non discende da quella marcata dal tema.
 * Qui si prova che (1) il problema c'e' (un `Dialog` semplice sotto il tema che marca NON e' marcato: se un giorno lo fosse, l'involucro non
 * servirebbe piu'); (2) [GalleryDialog] e [GalleryAlertDialog] marcano la vista del loro dialogo, anche con il tema che non marca (cosi' la
 * prova non dipende dalla radice), e la marcatura sparisce quando il dialogo si chiude.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class GalleryDialogTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun unDialogSempliceNonEMarcatoDalTemaDellaFinestra() {
    var root: View? = null
    var dialog: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme {
        root = LocalView.current
        Dialog(onDismissRequest = {}) { dialog = LocalView.current; Text("dialogo") }
      }
    }
    composeRule.waitForIdle()
    assertThat(root!!.isAccessibilityDataSensitive).isTrue()
    assertThat(dialog).isNotNull()
    assertThat(dialog).isNotSameInstanceAs(root)
    assertThat(dialog!!.isAccessibilityDataSensitive).isFalse()
  }

  @Test
  fun galleryDialogMarcaLaVistaDelDialogo_ancheSeLaRadiceNonMarca() {
    var root: View? = null
    var dialog: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        root = LocalView.current
        GalleryDialog(onDismissRequest = {}) { dialog = LocalView.current; Text("dialogo") }
      }
    }
    composeRule.waitForIdle()
    assertThat(root!!.isAccessibilityDataSensitive).isFalse()
    assertThat(dialog).isNotSameInstanceAs(root)
    assertThat(dialog!!.isAccessibilityDataSensitive).isTrue()
  }

  @Test
  fun galleryAlertDialogMarcaLaVistaDelDialogo_inOgniSlot() {
    var title: View? = null
    var text: View? = null
    var confirm: View? = null
    var dismiss: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        GalleryAlertDialog(
          onDismissRequest = {},
          confirmButton = { confirm = LocalView.current; Text("Conferma") },
          dismissButton = { dismiss = LocalView.current; Text("Annulla") },
          title = { title = LocalView.current; Text("Titolo") },
          text = { text = LocalView.current; Text("Testo") },
        )
      }
    }
    composeRule.waitForIdle()
    // tutti gli slot stanno nella stessa vista, quella della finestra del dialogo, ed e' marcata
    assertThat(setOf(title, text, confirm, dismiss)).hasSize(1)
    assertThat(title!!.isAccessibilityDataSensitive).isTrue()
  }

  @Test
  fun galleryAlertDialogSenzaTitoloNeTesto_eMarcatoLoStesso() {
    var confirm: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        GalleryAlertDialog(onDismissRequest = {}, confirmButton = { confirm = LocalView.current; Text("Ok") })
      }
    }
    composeRule.waitForIdle()
    assertThat(confirm!!.isAccessibilityDataSensitive).isTrue()
  }

  @Test
  fun laMarcaturaSiToglieQuandoIlDialogoSiChiude() {
    var dialog: View? = null
    var shown by mutableStateOf(true)
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        if (shown) GalleryDialog(onDismissRequest = {}) { dialog = LocalView.current; Text("dialogo") }
      }
    }
    composeRule.waitForIdle()
    val view = dialog!!
    assertThat(view.isAccessibilityDataSensitive).isTrue()
    shown = false
    composeRule.waitForIdle()
    assertThat(view.isAccessibilityDataSensitive).isFalse()
  }

  @Test
  fun galleryFluidAlertSenzaHostMarcaLaFinestraDelDialogo_ancheSenzaContenuto() {
    var root: View? = null
    var alertView: View? = null
    var shown by mutableStateOf(true)
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        root = LocalView.current
        if (shown) {
          GalleryFluidAlert(
            onDismissRequest = {},
            title = "Conferma",
            message = "Messaggio di prova",
            actions = listOf(FluidAlertAction(label = "Ok", onClick = {})),
            content = { alertView = LocalView.current },
          )
        }
      }
    }
    composeRule.waitForIdle()
    assertThat(root!!.isAccessibilityDataSensitive).isFalse()
    assertThat(alertView).isNotNull()
    assertThat(alertView).isNotSameInstanceAs(root)
    assertThat(alertView!!.isAccessibilityDataSensitive).isTrue()

    shown = false
    composeRule.waitForIdle()
    assertThat(alertView!!.isAccessibilityDataSensitive).isFalse()
  }

  @Test
  fun galleryFluidAlertSenzaHostConContentNullo_marcaLaFinestraDelDialogo() {
    var root: View? = null
    var dialogView: View? = null
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        root = LocalView.current
        GalleryFluidAlert(
          onDismissRequest = {},
          title = "Titolo solo testo",
          message = "Nessun contenuto aggiuntivo",
          actions = listOf(FluidAlertAction(label = "Chiudi", onClick = {})),
        )
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Titolo solo testo").assertExists()
    // Verifica la vista reale della finestra Dialog risalendo dal rootView della Dialog tramite Android View decor.
    val roots = android.view.inspector.WindowInspector.getGlobalWindowViews()
    dialogView = roots.lastOrNull { it !== root!!.rootView }
    assertThat(root!!.isAccessibilityDataSensitive).isFalse()
    assertThat(dialogView).isNotNull()
    assertThat(hasSensitiveDescendant(dialogView!!)).isTrue()
  }

  @Test
  fun galleryFluidAlertNellHostUsaLaFinestraPrincipaleELaLasciaMarcataAllaChiusura() {
    var root: View? = null
    var alertView: View? = null
    var shown by mutableStateOf(true)
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = true) {
        root = LocalView.current
        val host = rememberFluidGlassModalHostState()
        val backdrop = rememberGlassBackdrop()
        CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
          Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) {
              if (shown) {
                GalleryFluidAlert(
                  onDismissRequest = {},
                  title = "Avviso in host",
                  actions = listOf(FluidAlertAction(label = "Ok", onClick = {})),
                  content = { alertView = LocalView.current },
                )
              }
            }
            FluidGlassModalHost(state = host, backdrop = backdrop)
          }
        }
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Avviso in host").assertExists()
    assertThat(alertView).isSameInstanceAs(root)
    assertThat(root!!.isAccessibilityDataSensitive).isTrue()

    shown = false
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    // Chiudere l'avviso in-host NON deve mai togliere la marcatura della finestra principale!
    assertThat(root!!.isAccessibilityDataSensitive).isTrue()
  }

  @Test
  fun galleryFluidSelectNellHostRestaNellaFinestraPrincipaleESeleziona() {
    var root: View? = null
    var picked by mutableStateOf("A")
    val options = listOf(FluidSelectOption("A", "Opzione A"), FluidSelectOption("B", "Opzione B"))
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = true) {
        root = LocalView.current
        val selectHost = rememberFluidSelectHostState()
        FluidSelectHost(modifier = Modifier.fillMaxSize(), state = selectHost) {
          GalleryFluidSelect(
            options = options,
            selected = picked,
            onSelect = { picked = it },
          )
        }
      }
    }
    composeRule.waitForIdle()
    val beforeWindows = android.view.inspector.WindowInspector.getGlobalWindowViews().size
    composeRule.onNodeWithText("Opzione A").performClick()
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    assertThat(android.view.inspector.WindowInspector.getGlobalWindowViews().size).isEqualTo(beforeWindows)
    assertThat(root!!.isAccessibilityDataSensitive).isTrue()
    composeRule.onNodeWithText("Opzione B").performClick()
    composeRule.mainClock.advanceTimeBy(600)
    composeRule.waitForIdle()
    assertThat(picked).isEqualTo("B")
    assertThat(root!!.isAccessibilityDataSensitive).isTrue()
  }

  @Test
  fun galleryFluidSelectSenzaHostMarcaLaFinestraDiRipiego() {
    var root: View? = null
    var picked by mutableStateOf("A")
    val options = listOf(FluidSelectOption("A", "Prima"), FluidSelectOption("B", "Seconda"))
    composeRule.setContent {
      MyCloudGalleryTheme(protectAccessibilityData = false) {
        root = LocalView.current
        GalleryFluidSelect(
          options = options,
          selected = picked,
          onSelect = { picked = it },
        )
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Prima").performClick()
    composeRule.waitForIdle()
    val roots = android.view.inspector.WindowInspector.getGlobalWindowViews()
    val dialogView = roots.lastOrNull { it !== root!!.rootView }
    assertThat(dialogView).isNotNull()
    assertThat(hasSensitiveDescendant(dialogView!!)).isTrue()
    composeRule.onNodeWithText("Seconda").performClick()
    composeRule.waitForIdle()
    assertThat(picked).isEqualTo("B")
  }

  private fun hasSensitiveDescendant(view: View): Boolean {
    if (view.isAccessibilityDataSensitive) return true
    if (view is android.view.ViewGroup) {
      for (i in 0 until view.childCount) {
        if (hasSensitiveDescendant(view.getChildAt(i))) return true
      }
    }
    return false
  }
}
