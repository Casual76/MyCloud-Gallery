package dev.pampa.mycloudgallery.feature.viewer.livetext

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidChip
import dev.antigravity.fluidengine.ui.fluid.FluidSearchField
import dev.antigravity.fluidengine.ui.fluid.FluidSearchNavigation
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetScaffold
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetTone
import dev.pampa.mycloudgallery.core.designsystem.viewer.GalleryViewerNotice
import dev.pampa.mycloudgallery.core.security.input.SensitiveClipboard
import dev.pampa.mycloudgallery.feature.viewer.R
import dev.pampa.mycloudgallery.feature.viewer.ViewerMessage
import dev.pampa.mycloudgallery.feature.viewer.findActivity
import dev.antigravity.fluidengine.ui.fluid.icons.ContentCopy
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Language
import dev.pampa.mycloudgallery.core.designsystem.icons.Call
import dev.pampa.mycloudgallery.core.designsystem.icons.Mail
import dev.pampa.mycloudgallery.core.designsystem.icons.TextFields

/**
 * Il foglio «Testo nella foto» (D46, potenziato in Fase 5A-2 / D-R35-1):
 * - ricerca locale nel testo riconosciuto (`FluidSearchField` + `FluidSearchNavigation`, senza distinzione di maiuscole o accenti);
 * - azioni rapide locali (chiama con `ACTION_DIAL`, scrivi email, apri link `http`/`https`, copia IBAN validato Mod-97 come sensibile);
 * - il testo letto con selezione di sistema ([SensitiveSelectionContainer]) e «Copia tutto», sempre marcati `EXTRA_IS_SENSITIVE` (R17).
 *
 * Il testo sta solo nella composizione: mai nei log (D40).
 */
@Composable
internal fun LiveTextSheet(
  visible: Boolean,
  text: String,
  onCopyAll: () -> Unit,
  onClose: () -> Unit,
  onAnnounce: (ViewerMessage) -> Unit = {},
) {
  val title = stringResource(R.string.livetext_sheet_title)
  val findPlaceholder = stringResource(R.string.livetext_find_placeholder)
  val ibanClipLabel = stringResource(R.string.livetext_iban_clip_label)
  val context = LocalContext.current
  val scheme = MaterialTheme.colorScheme

  var query by remember(visible, text) { mutableStateOf("") }
  var currentMatch by remember(visible, text, query) { mutableIntStateOf(0) }
  val matches = remember(text, query) { LiveTextSearch.findMatches(text, query) }
  val entities = remember(text) { LiveTextDetectors.detect(text) }

  val safeCurrent = if (matches.isEmpty()) 0 else currentMatch.coerceIn(0, matches.lastIndex)
  val highlighted = remember(text, matches, safeCurrent, scheme) {
    if (matches.isEmpty()) {
      null
    } else {
      buildAnnotatedString {
        append(text)
        val otherStyle = SpanStyle(background = scheme.tertiaryContainer, color = scheme.onTertiaryContainer)
        val activeStyle = SpanStyle(background = scheme.primary, color = scheme.onPrimary)
        matches.forEachIndexed { idx, range ->
          val endExclusive = (range.last + 1).coerceAtMost(text.length)
          if (range.first < endExclusive) {
            addStyle(if (idx == safeCurrent) activeStyle else otherStyle, range.first, endExclusive)
          }
        }
      }
    }
  }

  GalleryConfirmSheet(visible = visible, onDismissRequest = onClose, paneTitle = title) {
    GallerySheetScaffold(
      icon = FluidIcons.TextFields,
      tone = GallerySheetTone.Brand,
      title = title,
      message = null,
      body = {
        if (text.isNotBlank()) {
          FluidSearchField(
            query = query,
            onQueryChange = {
              query = it
              currentMatch = 0
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = findPlaceholder,
            navigation = if (query.isNotBlank()) {
              FluidSearchNavigation(
                current = safeCurrent,
                total = matches.size,
                onPrevious = {
                  if (matches.isNotEmpty()) currentMatch = (safeCurrent - 1 + matches.size) % matches.size
                },
                onNext = {
                  if (matches.isNotEmpty()) currentMatch = (safeCurrent + 1) % matches.size
                },
              )
            } else {
              null
            },
            autoFocus = false,
          )
        }
        if (entities.isNotEmpty()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(CHIP_GAP),
          ) {
            entities.forEach { entity ->
              LiveTextEntityChip(
                entity = entity,
                onClick = { handleEntityClick(context, entity, ibanClipLabel, onAnnounce) },
              )
            }
          }
        }
        SensitiveSelectionContainer {
          if (highlighted != null) {
            Text(
              text = highlighted,
              style = MaterialTheme.typography.bodyLarge,
              color = scheme.onSurface,
            )
          } else {
            Text(
              text = text,
              style = MaterialTheme.typography.bodyLarge,
              color = scheme.onSurface,
            )
          }
        }
      },
      actions = {
        FluidButton(
          text = stringResource(R.string.livetext_copy_all),
          onClick = onCopyAll,
          size = FluidButtonSize.Large,
          fillWidth = true,
        )
        FluidButton(
          text = stringResource(R.string.livetext_close),
          onClick = onClose,
          style = FluidButtonStyle.Tinted,
          size = FluidButtonSize.Large,
          fillWidth = true,
        )
      },
    )
  }
}

@Composable
private fun LiveTextEntityChip(
  entity: LiveTextEntity,
  onClick: () -> Unit,
) {
  val icon = when (entity) {
    is LiveTextEntity.Phone -> FluidIcons.Call
    is LiveTextEntity.Email -> FluidIcons.Mail
    is LiveTextEntity.WebLink -> FluidIcons.Language
    is LiveTextEntity.Iban -> FluidIcons.ContentCopy
  }
  val label = when (entity) {
    is LiveTextEntity.Iban -> stringResource(R.string.livetext_iban_chip, entity.display)
    else -> entity.display
  }
  val spoken = when (entity) {
    is LiveTextEntity.Phone -> stringResource(R.string.livetext_action_call, entity.display)
    is LiveTextEntity.Email -> stringResource(R.string.livetext_action_email, entity.display)
    is LiveTextEntity.WebLink -> stringResource(R.string.livetext_action_open_link, entity.display)
    is LiveTextEntity.Iban -> stringResource(R.string.livetext_action_copy_iban, entity.display)
  }
  FluidChip(
    label = label,
    selected = false,
    onClick = onClick,
    modifier = Modifier.semantics { contentDescription = spoken },
    leading = {
      Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(CHIP_ICON))
    },
  )
}

private fun handleEntityClick(
  context: Context,
  entity: LiveTextEntity,
  ibanClipLabel: String,
  onAnnounce: (ViewerMessage) -> Unit,
) {
  if (entity is LiveTextEntity.Iban) {
    val ok = LiveTextSystem.copy(context, ibanClipLabel, entity.compact)
    onAnnounce(if (ok) ViewerMessage.TextCopied else ViewerMessage.ActionFailed)
    return
  }
  val intent = LiveTextSystem.actionIntent(entity) ?: run {
    onAnnounce(ViewerMessage.ActionFailed)
    return
  }
  if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  try {
    context.startActivity(intent)
  } catch (_: ActivityNotFoundException) {
    onAnnounce(ViewerMessage.ActionFailed)
  } catch (_: SecurityException) {
    onAnnounce(ViewerMessage.ActionFailed)
  }
}

/**
 * La selezione di sistema (`SelectionContainer`) i cui "Copia" scrivono negli appunti **segnando il testo come sensibile** (R17, `EXTRA_IS_SENSITIVE`): un
 * codice o una password fotografati non finiscono nell'anteprima degli appunti ne' nella cronologia di Gboard e della tastiera Samsung. Prima solo "Copia" e
 * "Copia tutto" dell'app erano sensibili; il "Copia" del menu di sistema usava gli appunti di Compose, senza il segno. Qui gli appunti di Compose si sostituiscono
 * per la sola selezione del foglio, con la stessa copia, piu' il segno ([SensitiveClipboards]).
 */
@Composable
internal fun SensitiveSelectionContainer(content: @Composable () -> Unit) {
  val clipboard = LocalClipboard.current
  val sensitive = remember(clipboard) { SensitiveClipboards.wrap(clipboard) }
  CompositionLocalProvider(LocalClipboard provides sensitive) {
    SelectionContainer(content = content)
  }
}

/** Gli appunti di Compose con il segno "sensibile" su ogni testo che si copia (R17). */
internal object SensitiveClipboards {

  fun wrap(inner: Clipboard): Clipboard = object : Clipboard by inner {
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
      clipEntry?.let { mark(it.clipData) }
      inner.setClipEntry(clipEntry)
    }
  }

  /** Il segno sul [ClipData], come `SensitiveClipboard.copy` (core-security): Android 13+ non ne mostra l'anteprima. */
  fun mark(clip: ClipData) {
    clip.description.extras = PersistableBundle().apply { putBoolean(SensitiveClipboard.EXTRA_IS_SENSITIVE, true) }
  }
}

/** "Leggo il testo…" (D42): la lettura al volo dell'immagine mostrata, al piu' due secondi. Sta dove stanno gli avvisi brevi. */
@Composable
internal fun LiveTextReadingNotice(backdrop: GlassBackdropState, modifier: Modifier = Modifier) {
  GalleryViewerNotice(
    icon = FluidIcons.TextFields,
    title = stringResource(R.string.livetext_reading),
    backdrop = backdrop,
    modifier = modifier,
  )
}

private val CHIP_GAP = 8.dp
private val CHIP_ICON = 16.dp
