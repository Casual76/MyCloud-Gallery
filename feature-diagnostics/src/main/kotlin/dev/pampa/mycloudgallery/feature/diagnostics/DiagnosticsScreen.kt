package dev.pampa.mycloudgallery.feature.diagnostics

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.feedback.FluidFeedbackRow
import dev.antigravity.fluidengine.feedback.LocalFluidFeedback
import dev.antigravity.fluidengine.ui.fluid.FluidGlassBadge
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidSectionFootnote
import dev.pampa.mycloudgallery.core.designsystem.a11y.GallerySectionHeader
import dev.antigravity.fluidengine.ui.theme.FluidInlineMessage
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSection
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSeverity
import dev.pampa.mycloudgallery.feature.diagnostics.ui.icon
import dev.pampa.mycloudgallery.feature.diagnostics.ui.titleRes
import dev.pampa.mycloudgallery.feature.diagnostics.ui.tone
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare

/**
 * La pagina d'ingresso della Diagnostica (docs/fase2-progetto.md §2.6): il riepilogo, le nove sezioni con quante
 * voci hanno e quante sono da guardare, l'esportazione e (Fase 6C) «Segnala un problema».
 *
 * Le firme dello scheletro P0 (`state`, `onBack`, `onRefresh`) restano com'erano: gli screenshot di `:app` le
 * usano. Le uscite verso le sezioni e l'esportazione hanno un valore di partenza che non fa niente.
 */
@Composable
fun DiagnosticsScreen(
  state: DiagnosticsUiState,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onOpenSection: (DiagSection) -> Unit = {},
  onExport: () -> Unit = {},
) {
  FluidScreen(
    title = stringResource(R.string.diagnostics_title),
    subtitle = stringResource(R.string.diagnostics_subtitle),
    onBack = onBack,
    isRefreshing = state.loading,
    onRefresh = onRefresh,
  ) {
    item { Summary(state) }
    item { GallerySectionHeader(title = stringResource(R.string.diagnostics_section_overview)) }
    item {
      FluidListGroup {
        DiagSection.entries.forEachIndexed { index, section ->
          if (index > 0) FluidListDivider()
          SectionRow(section, state, onClick = { onOpenSection(section) })
        }
      }
    }
    item { GallerySectionHeader(title = stringResource(R.string.diagnostics_export_section_share)) }
    item {
      FluidListGroup {
        FluidListRow(
          title = stringResource(R.string.diagnostics_export_row_title),
          subtitle = stringResource(R.string.diagnostics_export_row_subtitle),
          leading = { Icon(imageVector = FluidIcons.IosShare, contentDescription = null) },
          tone = FluidTone.Primary,
          onClick = onExport,
        )
        // Fase 6C (D-R35-5): «Segnala un problema» di `engine-feedback`, solo se c'e' il suo ospite (`ProblemReportHost`, messo dalla navigazione della
        // Diagnostica o, domani, alla radice dell'app): senza, la riga non si disegna (le anteprime e le prove della pagina restano quelle di prima).
        if (LocalFluidFeedback.current != null) {
          FluidListDivider()
          FluidFeedbackRow()
        }
      }
    }
    item {
      FluidSectionFootnote(
        text = pluralStringResource(R.plurals.diagnostics_recent_events, state.recentEvents, state.recentEvents),
      )
    }
  }
}

@Composable
private fun Summary(state: DiagnosticsUiState) {
  val attention = state.attentionCount
  when {
    state.loading && state.sections.isEmpty() -> FluidInlineMessage(
      title = stringResource(R.string.diagnostics_summary_loading_title),
      message = stringResource(R.string.diagnostics_summary_loading_message),
      tone = FluidTone.Info,
    )
    attention == 0 -> FluidInlineMessage(
      title = stringResource(R.string.diagnostics_summary_ok_title),
      message = stringResource(R.string.diagnostics_summary_ok_message),
      tone = FluidTone.Success,
    )
    else -> FluidInlineMessage(
      title = pluralStringResource(R.plurals.diagnostics_summary_attention_title, attention, attention),
      message = stringResource(R.string.diagnostics_summary_attention_message),
      tone = if (state.sections.values.any { items -> items.any { it.severity == DiagSeverity.ERROR } }) {
        FluidTone.Danger
      } else {
        FluidTone.Warning
      },
    )
  }
}

@Composable
private fun SectionRow(section: DiagSection, state: DiagnosticsUiState, onClick: () -> Unit) {
  val count = state.sections[section]?.size ?: 0
  val attention = state.attentionIn(section)
  val worst = state.worst(section)
  FluidListRow(
    title = stringResource(section.titleRes()),
    subtitle = if (count == 0) {
      stringResource(R.string.diagnostics_no_items)
    } else {
      pluralStringResource(R.plurals.diagnostics_items, count, count)
    },
    tone = worst?.tone() ?: FluidTone.Neutral,
    leading = { Icon(imageVector = section.icon(), contentDescription = null) },
    // GF-21: la pillola sta in `labels` (va sotto il titolo se ruberebbe la riga), non in `badge`, che prende la larghezza per primo: a 360 dp con il testo
    // grande «Attività» si spezzava in «Attivit/à» e «Rete e NAS» in «Rete e / NAS» (la stessa correzione di K4 per Impostazioni, Persone e Cerca).
    labels = if (attention > 0) {
      {
        val badgeColor = when (worst) {
          DiagSeverity.ERROR -> MaterialTheme.colorScheme.error
          DiagSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
          else -> MaterialTheme.colorScheme.primary
        }
        FluidGlassBadge(
          text = pluralStringResource(R.plurals.diagnostics_section_attention, attention, attention),
          color = badgeColor,
        )
      }
    } else {
      null
    },
    onClick = onClick,
  )
}
