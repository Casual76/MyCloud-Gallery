package dev.pampa.mycloudgallery.feature.integrations.quick

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Share
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetScaffold
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetTone
import dev.pampa.mycloudgallery.feature.integrations.R

// Wave 3 (decisione di Alessio del 9/12): l'invio rapido sotto «Condividi». Quando le copie sono pronte (anche quelle senza posizione, con «Rimuovi la
// posizione» acceso) e l'utente ha gia' scelto delle app da qui, prima della scelta dell'app di sistema compare questo foglio: le ultime app scelte (al
// piu' [RecentShareTargets.MAX]) e «Altre app…», che apre la scelta di sempre con le stesse copie. Senza app recenti il foglio non c'e' e si va dritti alla
// scelta di sistema (nessun tocco in piu'). Il foglio e' il guscio dei fogli di conferma (`GalleryConfirmSheet`): mentre e' aperto le sovrapposizioni
// delle altre app si nascondono e i tocchi oscurati si scartano. Dice solo quanti elementi partono: mai un nome di file, mai un'anteprima.

/** Cosa dice il foglio: quanti elementi partono e se sono copie senza posizione. */
@Immutable
data class QuickShareSummary(val count: Int, val withoutLocation: Boolean)

/**
 * Il foglio dell'invio rapido. [choices] sono le app gia' risolte (fuori dal thread principale, `QuickShareChoices.resolve`); [onShare] manda le copie
 * pronte all'app scelta, [onMore] apre la scelta dell'app di sistema con le stesse copie, [onDismiss] (Annulla, il gesto indietro, il tocco fuori) toglie
 * le copie preparate.
 */
@Composable
fun QuickShareSheet(
  visible: Boolean,
  choices: List<QuickShareChoice>,
  summary: QuickShareSummary,
  onShare: (ShareTarget) -> Unit,
  onMore: () -> Unit,
  onDismiss: () -> Unit,
) {
  val title = stringResource(R.string.integrations_quick_share_chooser)
  GalleryConfirmSheet(visible = visible, onDismissRequest = onDismiss, paneTitle = title) {
    QuickShareSheetContent(choices = choices, summary = summary, onShare = onShare, onMore = onMore, onCancel = onDismiss)
  }
}

/** Il contenuto del foglio, senza il guscio: per le prove e le anteprime. */
@Composable
fun QuickShareSheetContent(
  choices: List<QuickShareChoice>,
  summary: QuickShareSummary,
  onShare: (ShareTarget) -> Unit,
  onMore: () -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val count = summary.count.coerceAtLeast(1)
  GallerySheetScaffold(
    icon = FluidIcons.Share,
    tone = GallerySheetTone.Brand,
    title = stringResource(R.string.integrations_quick_share_chooser),
    message = if (summary.withoutLocation) {
      pluralStringResource(R.plurals.integrations_quick_share_ready_clean, count, count)
    } else {
      pluralStringResource(R.plurals.integrations_quick_share_ready, count, count)
    },
    modifier = modifier,
    body = {
      QuickShareChips(
        choices = choices.take(RecentShareTargets.MAX),
        onShare = onShare,
        onMore = onMore,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    actions = {
      FluidButton(
        text = stringResource(R.string.integrations_quick_share_cancel),
        onClick = onCancel,
        style = FluidButtonStyle.Tinted,
        size = FluidButtonSize.Large,
        fillWidth = true,
      )
    },
  )
}
