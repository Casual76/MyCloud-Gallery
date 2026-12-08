package dev.pampa.mycloudgallery.core.designsystem.a11y

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidTransitionSource
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState

// Fase 10, I3 della revisione di sicurezza (C439): un `Dialog` di Compose (e un `AlertDialog`, un `Popup`) apre una FINESTRA a se', con una
// vista che non discende da quella che il tema marca come "dati sensibili per l'accessibilita'" ([GalleryAccessibilityDataSensitive]):
// un servizio di accessibilita' qualunque, che alla finestra dell'app non vede niente, leggerebbe il dialogo. Queste funzioni sono
// l'UNICO posto in cui l'app apre un dialogo: marcano la vista di ogni finestra separata, e il test di architettura
// (`DialogsUseTest`) vieta `Dialog`, `AlertDialog`, `Popup`, `FluidAlert`, `FluidConfirmationDialog`, `FluidSheet` in qualunque altro file.
//
// I fogli e i menu su `FluidGlassModalPortal` (e `FluidAlert` quando `LocalFluidGlassModalHostState.current != null` e `inHost == true`)
// vivono dentro la composizione dell'app, nella stessa finestra gia' marcata dal tema. Sul ripiego senza host (o con `inHost = false`),
// `GalleryFluidAlert` applica `Modifier.galleryAccessibilityDataSensitive()` direttamente al pannello della `Dialog`, marcando la finestra
// separata senza mai alterare ne' la larghezza ne' la spaziatura interna quando `content == null`, e senza mai togliere la marcatura della
// finestra principale sul percorso in-host.

/** Un dialogo con il contenuto libero: la vista della sua finestra e' marcata finche' il dialogo e' aperto. */
@Composable
fun GalleryDialog(
  onDismissRequest: () -> Unit,
  properties: DialogProperties = DialogProperties(),
  content: @Composable () -> Unit,
) {
  Dialog(onDismissRequest = onDismissRequest, properties = properties) {
    GalleryAccessibilityDataSensitive()
    content()
  }
}

/**
 * Il dialogo di conferma di Material 3 (titolo, testo, due tasti), con la vista della sua finestra marcata. La marcatura sta nello slot del tasto
 * di conferma (sempre presente): e' composto dentro il dialogo e non disegna niente.
 */
@Composable
fun GalleryAlertDialog(
  onDismissRequest: () -> Unit,
  confirmButton: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  dismissButton: (@Composable () -> Unit)? = null,
  icon: (@Composable () -> Unit)? = null,
  title: (@Composable () -> Unit)? = null,
  text: (@Composable () -> Unit)? = null,
  properties: DialogProperties = DialogProperties(),
) {
  AlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = {
      GalleryAccessibilityDataSensitive()
      confirmButton()
    },
    modifier = modifier,
    dismissButton = dismissButton,
    icon = icon,
    title = title,
    text = text,
    properties = properties,
  )
}

/**
 * L'avviso moderno in vetro liquido di Fluid Engine 4.0 (`F8.136`, [FluidAlert]), sicuro rispetto a C439
 * su entrambi i percorsi:
 * - con un `FluidGlassModalHost` in scope (`inHost = true`, il caso normale in produzione), vive nella stessa
 *   finestra gia' marcata dal tema senza mai alterarne lo stato alla chiusura;
 * - senza host (o con `inHost = false`), `FluidAlert` apre una `Dialog` di piattaforma e il modificatore
 *   [galleryAccessibilityDataSensitive] ne marca la vista per tutta la durata dell'apertura, anche con `content = null`.
 */
@Composable
fun GalleryFluidAlert(
  onDismissRequest: () -> Unit,
  title: String,
  actions: List<FluidAlertAction>,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  message: String? = null,
  inHost: Boolean = true,
  source: FluidTransitionSource? = null,
  content: (@Composable ColumnScope.() -> Unit)? = null,
) {
  val usesSeparateWindow = !inHost || LocalFluidGlassModalHostState.current == null
  FluidAlert(
    onDismissRequest = onDismissRequest,
    title = title,
    icon = icon,
    modifier = if (usesSeparateWindow) modifier.galleryAccessibilityDataSensitive() else modifier,
    message = message,
    actions = actions,
    inHost = inHost,
    source = source,
    content = content,
  )
}
