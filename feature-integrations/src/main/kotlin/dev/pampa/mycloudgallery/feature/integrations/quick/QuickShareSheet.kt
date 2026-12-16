package dev.pampa.mycloudgallery.feature.integrations.quick

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.MoreHoriz
import dev.antigravity.fluidengine.ui.fluid.icons.Share
import dev.antigravity.fluidengine.ui.fluid.share.FluidShareSheetTags
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTile
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTileDefaults
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.feature.integrations.R

// Wave 3 (decisione di Alessio del 9/12): l'invio rapido sotto «Condividi». Quando le copie sono pronte (anche quelle senza posizione, con «Rimuovi la
// posizione» acceso) e l'utente ha gia' scelto delle app da qui, prima della scelta dell'app di sistema compare questo foglio: le ultime app scelte (al
// piu' [RecentShareTargets.MAX]) e «Altre app…», che apre la scelta di sempre con le stesse copie. Senza app recenti il foglio non c'e' e si va dritti alla
// scelta di sistema (nessun tocco in piu'). Il foglio e' il guscio dei fogli di conferma (`GalleryConfirmSheet`): mentre e' aperto le sovrapposizioni
// delle altre app si nascondono e i tocchi oscurati si scartano. Dice solo quanti elementi partono: mai un nome di file, mai un'anteprima.
//
// Wave B (Fluid Engine 4.0 R38): il contenuto parla la lingua del foglio Condividi dell'engine (`FluidShareSheet`): la testata (al posto della miniatura
// una tessera, perche' qui non si mostra mai un'anteprima), la fila delle app a bolle da 60 dp col nome sotto, «Altre app…» come riga con i tre puntini,
// le etichette di prova dell'engine (`FluidShareSheetTags`). Il componente dell'engine non si usa cosi' com'e': vuole un `FluidShareItem` e lancia lui
// gli intent (le sue app e il suo «Altre app…»), mentre qui le copie, la loro custodia e il controllo dei nascosti restano di `:app` (`AppShares`), che
// riceve la scelta da [onShare] e [onMore]. Il «Rimuovi la posizione» e l'aggancio prima di un'app esterna stanno anch'essi in `:app`, prima del foglio.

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
  val message = if (summary.withoutLocation) {
    pluralStringResource(R.plurals.integrations_quick_share_ready_clean, count, count)
  } else {
    pluralStringResource(R.plurals.integrations_quick_share_ready, count, count)
  }
  Column(
    modifier = modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(top = QuickShareDimens.Top, bottom = QuickShareDimens.Bottom),
    verticalArrangement = Arrangement.spacedBy(QuickShareDimens.Gap),
  ) {
    QuickShareHeader(title = stringResource(R.string.integrations_quick_share_chooser), message = message)
    // Il corpo scorre, il tasto no (come in `GallerySheetScaffold`): col testo ingrandito «Annulla» resta in vista.
    Column(
      modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(QuickShareDimens.Gap),
    ) {
      QuickShareApps(choices = choices.take(RecentShareTargets.MAX), onShare = onShare)
      val more = stringResource(R.string.integrations_quick_share_more)
      FluidListGroup(modifier = Modifier.padding(horizontal = QuickShareDimens.Inset)) {
        FluidListRow(
          title = more,
          subtitle = "",
          leading = { Icon(imageVector = FluidIcons.MoreHoriz, contentDescription = null) },
          tone = FluidTone.Neutral,
          disclosure = false,
          onClick = onMore,
          modifier = Modifier.testTag(FluidShareSheetTags.MoreApps).semantics { contentDescription = more },
        )
      }
    }
    FluidButton(
      text = stringResource(R.string.integrations_quick_share_cancel),
      onClick = onCancel,
      style = FluidButtonStyle.Tinted,
      size = FluidButtonSize.Large,
      fillWidth = true,
      modifier = Modifier.padding(horizontal = QuickShareDimens.Inset).testTag(FluidShareSheetTags.Close),
    )
  }
}

/** Le misure del foglio Condividi dell'engine (testata a 16 dp dal bordo, fila delle app a 10, bolle da 80 con l'icona da 60). */
private object QuickShareDimens {
  val Top = 4.dp
  val Bottom = 16.dp
  val Gap = 12.dp
  val Inset = 16.dp
  val RowInset = 10.dp
  val HeaderGap = 12.dp
  val BubbleWidth = 80.dp
  val BubbleIcon = 60.dp
  val BubbleGlyph = 28.dp
  val BubbleLabelGap = 6.dp
  val BubbleLabelMax = 76.dp
  val BubbleSpacing = 2.dp
  val BubblePadding = 4.dp
}

/** Quanto pesa il fondo della bolla senza icona: lo stesso di «Altro» nel foglio dell'engine. */
private const val BubbleFillAlpha = 0.08f

/** La testata: una tessera al posto della miniatura (mai un'anteprima), il titolo (un'intestazione) e quanti elementi partono. */
@Composable
private fun QuickShareHeader(title: String, message: String) {
  Row(
    modifier = Modifier.testTag(FluidShareSheetTags.Header).fillMaxWidth().padding(horizontal = QuickShareDimens.Inset),
    horizontalArrangement = Arrangement.spacedBy(QuickShareDimens.HeaderGap),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GalleryIconTile(icon = FluidIcons.Share, family = GalleryIconFamily.People, size = GalleryIconTileDefaults.Medium)
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() },
      )
      // Sul vetro il testo prende il colore pieno: il secondario, sopra una foto qualunque, non regge il contrasto.
      Text(text = message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
  }
}

/** La fila delle app scelte di recente, a bolle come quella del foglio dell'engine. Il nome per TalkBack e' «Invia a …»; l'etichetta e' da vedere. */
@Composable
private fun QuickShareApps(choices: List<QuickShareChoice>, onShare: (ShareTarget) -> Unit) {
  if (choices.isEmpty()) return
  Row(
    modifier = Modifier
      .testTag(FluidShareSheetTags.Apps)
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = QuickShareDimens.RowInset),
    horizontalArrangement = Arrangement.spacedBy(QuickShareDimens.BubbleSpacing),
  ) {
    for (choice in choices) {
      val name = stringResource(R.string.integrations_quick_share_to, choice.label)
      Column(
        modifier = Modifier
          .testTag(FluidShareSheetTags.app(choice.target.packageName))
          .width(QuickShareDimens.BubbleWidth)
          .semantics { contentDescription = name }
          .fluidPressable(onClick = { onShare(choice.target) }, role = Role.Button)
          .padding(vertical = QuickShareDimens.BubblePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        val icon = choice.icon
        if (icon != null) {
          Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(QuickShareDimens.BubbleIcon))
        } else {
          Box(
            modifier = Modifier
              .size(QuickShareDimens.BubbleIcon)
              .clip(FluidCapsuleShape)
              .background(MaterialTheme.colorScheme.onSurface.copy(alpha = BubbleFillAlpha)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(imageVector = FluidIcons.IosShare, contentDescription = null, modifier = Modifier.size(QuickShareDimens.BubbleGlyph))
          }
        }
        Spacer(modifier = Modifier.height(QuickShareDimens.BubbleLabelGap))
        // Il nome lo dice gia' la bolla («Invia a WhatsApp»): l'etichetta e' solo da vedere.
        Text(
          text = choice.label,
          modifier = Modifier.widthIn(max = QuickShareDimens.BubbleLabelMax).clearAndSetSemantics {},
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
