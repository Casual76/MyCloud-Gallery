package dev.pampa.mycloudgallery.nas

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryFluidAlert
import dev.pampa.mycloudgallery.core.nasmedia.contract.headlineCount
import dev.pampa.mycloudgallery.main.GalleryHostViewModel

/**
 * "Ho controllato, continua" (D10, §1.4; Fluid Engine 4.0 R35 `F8.136`): la doppia conferma dello scongelamento.
 * Mostra quanti file sono cambiati nella situazione anomala e chiede di **riscrivere quel numero**: solo cosi' le
 * scritture automatiche ripartono e le assenze si possono di nuovo segnare. Usa [GalleryFluidAlert] (sicuro su C439
 * sia nell'host sia sul ripiego) e [FluidTextField] con `shakeOnError`. Nessun nome di share o cartella: solo il numero.
 */
@Composable
fun NasUnfreezeDialog(host: GalleryHostViewModel, onDismiss: () -> Unit) {
  val frozen by host.frozenAreas.collectAsStateWithLifecycle()
  val count = frozen.values.minByOrNull { it.sinceNasMillis }?.headlineCount
  NasUnfreezePrompt(
    count = count,
    onRelease = host::releaseFreeze,
    onDismiss = onDismiss,
  )
}

@Composable
internal fun NasUnfreezePrompt(
  count: Int?,
  onRelease: (Int, (Boolean) -> Unit) -> Unit,
  onDismiss: () -> Unit,
) {
  if (count == null) {
    LaunchedEffect(Unit) { onDismiss() }
    return
  }
  var typed by remember { mutableStateOf("") }
  var wrong by remember { mutableStateOf(false) }
  var errorTrigger by remember { mutableIntStateOf(0) }
  GalleryFluidAlert(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.nas_unfreeze_title),
    message = pluralStringResource(R.plurals.nas_unfreeze_text, count, count),
    actions = listOf(
      FluidAlertAction(
        label = stringResource(R.string.nas_unfreeze_cancel),
        onClick = onDismiss,
        emphasis = FluidAlertAction.Emphasis.Normal,
      ),
      FluidAlertAction(
        label = stringResource(R.string.nas_unfreeze_confirm),
        onClick = {
          val number = typed.toIntOrNull()
          if (number != count) {
            wrong = true
            errorTrigger++
          } else {
            onRelease(number) { released ->
              if (released) {
                onDismiss()
              } else {
                wrong = true
                errorTrigger++
              }
            }
          }
        },
        emphasis = FluidAlertAction.Emphasis.Preferred,
      ),
    ),
  ) {
    FluidTextField(
      value = typed,
      onValueChange = { value ->
        typed = value.filter(Char::isDigit).take(MAX_DIGITS)
        wrong = false
      },
      modifier = Modifier.fillMaxWidth(),
      label = stringResource(R.string.nas_unfreeze_field),
      isError = wrong,
      supportingText = if (wrong) stringResource(R.string.nas_unfreeze_wrong) else null,
      singleLine = true,
      showClearButton = false,
      errorTrigger = errorTrigger,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
  }
}

private const val MAX_DIGITS = 9
