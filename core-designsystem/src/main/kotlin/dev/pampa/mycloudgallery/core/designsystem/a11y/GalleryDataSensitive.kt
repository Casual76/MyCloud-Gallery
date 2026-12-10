package dev.pampa.mycloudgallery.core.designsystem.a11y

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView

// Fase 10, P8 (D24, E-AC10): solo gli strumenti di accessibilita' veri leggono i contenuti dell'app.
//
// Da Android 14 una vista si marca `accessibilityDataSensitive`: TalkBack, Switch Access e Voice Access (che dichiarano
// `isAccessibilityTool`) la leggono tutta; un servizio di accessibilita' qualunque (la via preferita del malware per leggere lo
// schermo) non vede quella finestra. `FLAG_SECURE` non li ferma e toglierebbe gli screenshot all'utente.
// Sotto Android 14 non c'e' niente da marcare (limite dichiarato nel progetto: L551).
//
// La prova che la marcatura sulla vista radice copra anche i nodi virtuali di Compose si fa con il servizio di prova **solo debug**
// (`FieldProbeA11yService`, `isAccessibilityTool="false"`): l'esito e' in `docs/decisioni.md`, "Fase 10 P8".

/** Vero se questo Android sa marcare una vista come dati sensibili per l'accessibilita' (Android 14+). */
val AccessibilityDataSensitiveSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

/**
 * Marca la vista che ospita la finestra dell'app come dati sensibili per l'accessibilita' finche' sta in composizione.
 * Il tema della galleria lo fa da solo ([MyCloudGalleryTheme], parametro `protectAccessibilityData`): ogni schermata dell'app,
 * compresi il selettore e la ricezione, lo ha senza saperlo.
 */
@Composable
fun GalleryAccessibilityDataSensitive(enabled: Boolean = true) {
  val view = LocalView.current
  DisposableEffect(view, enabled) {
    if (enabled && AccessibilityDataSensitiveSupported) {
      view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    }
    onDispose {
      if (enabled && AccessibilityDataSensitiveSupported) view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_AUTO)
    }
  }
}

/**
 * Modificatore equivalente a [GalleryAccessibilityDataSensitive]: marca la vista della finestra in cui il nodo
 * viene montato (`LocalView`), senza alterare layout, padding o larghezza. Usato da [GalleryFluidAlert] sul
 * percorso di ripiego (`Dialog` di piattaforma) dove il contenuto opzionale potrebbe essere nullo.
 */
internal fun Modifier.galleryAccessibilityDataSensitive(enabled: Boolean = true): Modifier =
  if (enabled) this then GalleryAccessibilityDataSensitiveElement else this

private data object GalleryAccessibilityDataSensitiveElement : ModifierNodeElement<GalleryAccessibilityDataSensitiveNode>() {
  override fun create(): GalleryAccessibilityDataSensitiveNode = GalleryAccessibilityDataSensitiveNode()
  override fun update(node: GalleryAccessibilityDataSensitiveNode) = Unit
  override fun InspectorInfo.inspectableProperties() {
    name = "galleryAccessibilityDataSensitive"
  }
}

private class GalleryAccessibilityDataSensitiveNode : Modifier.Node(), CompositionLocalConsumerModifierNode {
  private var markedView: View? = null

  // La vista che ospita la composizione non cambia mentre il nodo e' attaccato (se la composizione passa a un'altra vista il nodo si stacca e si
  // riattacca, e qui la si rilegge): basta leggerla all'attacco.
  @SuppressLint("SuspiciousCompositionLocalModifierRead")
  override fun onAttach() {
    if (!AccessibilityDataSensitiveSupported) return
    val view = currentValueOf(LocalView)
    view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    markedView = view
  }

  override fun onDetach() {
    clear()
  }

  override fun onReset() {
    clear()
  }

  private fun clear() {
    val view = markedView ?: return
    markedView = null
    if (AccessibilityDataSensitiveSupported) {
      view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_AUTO)
    }
  }
}
