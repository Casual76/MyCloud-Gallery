package dev.pampa.mycloudgallery.core.designsystem.a11y

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidSelect
import dev.antigravity.fluidengine.ui.fluid.FluidSelectDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidSelectOption
import dev.antigravity.fluidengine.ui.fluid.FluidSelectionMark
import dev.antigravity.fluidengine.ui.fluid.FluidSelectionMarkShape
import dev.antigravity.fluidengine.ui.fluid.FluidTransitionSource
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidSelectHost
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.KeyboardArrowDown
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone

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

/**
 * Il selettore a tendina fluida di Fluid Engine 4.0 R35 (`F8.145`, [FluidSelect]), sicuro rispetto a C439 su
 * entrambi i percorsi:
 * - con [dev.antigravity.fluidengine.ui.fluid.FluidSelectHost] in scope (`GalleryRoot` in produzione), delega a
 *   [FluidSelect] nella **stessa finestra** marcata dal tema, con shader SDF AGSL `GlassBody8` e rifrazione viva;
 * - senza host (es. schermate montate isolate in test), **non** apre la `Popup` non marcata di `FluidSelect`,
 *   ma apre le opzioni dentro [GalleryDialog], marcando la finestra con [GalleryAccessibilityDataSensitive].
 */
@Composable
fun <T> GalleryFluidSelect(
  options: List<FluidSelectOption<T>>,
  selected: T?,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
  label: String? = null,
  placeholder: String = "",
  enabled: Boolean = true,
  backdrop: GlassBackdropState? = null,
  haptics: Boolean = true,
  maxDropdownHeight: Dp = FluidSelectDefaults.MaxDropdownHeight,
) {
  if (LocalFluidSelectHost.current != null) {
    FluidSelect(
      options = options,
      selected = selected,
      onSelect = onSelect,
      modifier = modifier,
      label = label,
      placeholder = placeholder,
      enabled = enabled,
      backdrop = backdrop,
      haptics = haptics,
      maxDropdownHeight = maxDropdownHeight,
    )
    return
  }
  var open by rememberSaveable { mutableStateOf(false) }
  val chosen = options.firstOrNull { it.value == selected }
  val displayText = chosen?.label ?: placeholder
  FluidListGroup(modifier = modifier) {
    FluidListRow(
      title = displayText,
      subtitle = label.orEmpty(),
      leading = chosen?.icon?.let { icon -> @Composable { Icon(imageVector = icon, contentDescription = null) } },
      badge = {
        Icon(
          imageVector = FluidIcons.KeyboardArrowDown,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      disclosure = false,
      onClick = if (enabled) ({ open = true }) else null,
    )
  }
  if (open) {
    GalleryDialog(onDismissRequest = { open = false }) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = maxDropdownHeight)
          .verticalScroll(rememberScrollState()),
      ) {
        FluidListGroup {
          options.forEachIndexed { index, option ->
            if (index > 0) FluidListDivider()
            val isSelected = option.value == selected
            FluidListRow(
              title = option.label,
              subtitle = option.supportingText.orEmpty(),
              leading = option.icon?.let { icon -> @Composable { Icon(imageVector = icon, contentDescription = null) } },
              badge = {
                FluidSelectionMark(
                  selected = isSelected,
                  shape = FluidSelectionMarkShape.Circle,
                  contentDescription = null,
                )
              },
              tone = if (isSelected) FluidTone.Primary else FluidTone.Neutral,
              selected = isSelected,
              disclosure = false,
              onClick = if (option.enabled) {
                {
                  open = false
                  if (option.value != selected) onSelect(option.value)
                }
              } else {
                null
              },
              modifier = Modifier.semantics(mergeDescendants = true) {
                role = Role.RadioButton
                this.selected = isSelected
              },
            )
          }
        }
      }
    }
  }
}
