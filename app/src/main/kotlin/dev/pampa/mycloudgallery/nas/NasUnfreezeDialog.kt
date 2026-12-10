package dev.pampa.mycloudgallery.nas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.LockOpen
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryFluidAlert
import dev.pampa.mycloudgallery.core.model.FreezeReason
import dev.pampa.mycloudgallery.core.nasmedia.contract.headlineCount
import dev.pampa.mycloudgallery.main.GalleryHostViewModel

/**
 * Lo sblocco di un'area del NAS congelata (D10, §1.4), **semplificato il 08/12/2026 sul feedback di Alessio**: prima chiedeva di riscrivere a mano il
 * numero dei file in un campo di testo, e per arrivarci bisognava cercare la riga giusta in Diagnostica. Ora e' un [GalleryFluidAlert] chiaro: quanti
 * file risultano cambiati, spariti o non piu' foto, e un solo tasto primario **«Si', tutto a posto — riprendi»** che manda il conteggio **mostrato**
 * ([headlineCount]: un congelamento cambiato nel frattempo non si scongela con il numero di quello vecchio), scongela e fa ripartire subito la verifica
 * del NAS e il backup ([GalleryHostViewModel.releaseFreeze]). Si apre in un tocco dalla pagina Backup («Sblocca e riavvia backup»), dalla nuvola
 * della Libreria e dalla Diagnostica. Nessun nome di share o cartella: solo il numero.
 */
@Composable
fun NasUnfreezeDialog(host: GalleryHostViewModel, onDismiss: () -> Unit) {
  val frozen by host.frozenAreas.collectAsStateWithLifecycle()
  val current = frozen.values.minByOrNull { it.sinceNasMillis }
  NasUnfreezePrompt(
    count = current?.headlineCount,
    reason = current?.reason,
    onRelease = host::releaseFreeze,
    onDismiss = onDismiss,
  )
}

/**
 * Il dialogo per un congelamento di [count] file per [reason] (null = niente da sbloccare: si chiude da solo, senza mostrarsi). [onRelease] riceve il
 * conteggio mostrato e risponde se lo sblocco e' riuscito: si chiude solo allora; se no resta aperto e lo dice.
 */
@Composable
internal fun NasUnfreezePrompt(
  count: Int?,
  onRelease: (Int, (Boolean) -> Unit) -> Unit,
  onDismiss: () -> Unit,
  reason: FreezeReason? = null,
) {
  if (count == null) {
    LaunchedEffect(Unit) { onDismiss() }
    return
  }
  var failed by remember { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  val what = pluralStringResource(
    when (reason) {
      FreezeReason.VANISHED -> R.plurals.nas_unfreeze_vanished
      FreezeReason.NOT_MEDIA -> R.plurals.nas_unfreeze_not_media
      FreezeReason.CHANGED, null -> R.plurals.nas_unfreeze_changed
    },
    count,
    count,
  )
  val message = listOfNotNull(
    what,
    stringResource(R.string.nas_unfreeze_text),
    if (failed) stringResource(R.string.nas_unfreeze_failed) else null,
  ).joinToString("\n\n")
  GalleryFluidAlert(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.nas_unfreeze_title),
    icon = FluidIcons.LockOpen,
    message = message,
    actions = listOf(
      FluidAlertAction(
        label = stringResource(R.string.nas_unfreeze_cancel),
        onClick = onDismiss,
        emphasis = FluidAlertAction.Emphasis.Normal,
      ),
      FluidAlertAction(
        label = stringResource(R.string.nas_unfreeze_confirm),
        onClick = {
          if (!busy) {
            busy = true
            failed = false
            onRelease(count) { released ->
              busy = false
              if (released) onDismiss() else failed = true
            }
          }
        },
        emphasis = FluidAlertAction.Emphasis.Preferred,
      ),
    ),
  )
}
