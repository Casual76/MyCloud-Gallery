package dev.pampa.mycloudgallery.feature.settings.family

import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoRow
import dev.pampa.mycloudgallery.feature.settings.ui.SettingsDimens
import androidx.compose.foundation.layout.padding
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.theme.FluidCard
import dev.antigravity.fluidengine.ui.fluid.FluidHero
import dev.antigravity.fluidengine.ui.fluid.FluidHeroMotif
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidLoadingBlock
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidSectionFootnote
import dev.pampa.mycloudgallery.core.designsystem.a11y.GallerySectionHeader
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.pampa.mycloudgallery.core.security.input.SecureInput
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.family.contract.OldAdminFate
import dev.pampa.mycloudgallery.core.family.contract.TypedFingerprint
import dev.pampa.mycloudgallery.core.qr.QrScanner
import dev.pampa.mycloudgallery.core.qr.contract.ScanVerdict
import dev.pampa.mycloudgallery.core.security.screen.SensitiveScreen
import dev.pampa.mycloudgallery.feature.settings.R
import dev.pampa.mycloudgallery.feature.settings.ui.CodeField
import dev.pampa.mycloudgallery.feature.settings.ui.CodeFormat
import dev.pampa.mycloudgallery.feature.settings.ui.FeedbackNote
import dev.pampa.mycloudgallery.feature.settings.ui.Note
import dev.pampa.mycloudgallery.feature.settings.ui.RowTile
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.fluid.icons.Description
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Key
import dev.antigravity.fluidengine.ui.fluid.icons.QrCodeScanner
import dev.pampa.mycloudgallery.core.designsystem.icons.AdminPanelSettings
import dev.pampa.mycloudgallery.core.designsystem.icons.RestartAlt
import dev.pampa.mycloudgallery.core.designsystem.icons.SwitchAccount

/** Cio' che la pagina del recupero puo' chiedere. */
internal class RecoveryActions(
  val onBack: () -> Unit,
  val onAdminUser: (String) -> Unit,
  val onPrivateShare: (String) -> Unit,
  val onSearch: () -> Unit,
  val onPickKit: (Int) -> Unit,
  val onBackToSearch: () -> Unit,
  val onCode: (String) -> Unit,
  val onOldAdmin: (OldAdminFate) -> Unit,
  val onStateScanned: (String) -> ScanVerdict,
  val onClearState: () -> Unit,
  val onRecover: () -> Unit,
  val onAdminPassword: (String) -> Unit = {},
  /** Revisione 2, F3: l'impronta della famiglia scritta dal foglio. */
  val onFingerprint: (String) -> Unit = {},
  /** Senza kit ne' codice (ON-6): la guida "ricominciare da zero", dal PC. Null = la voce non c'e'. */
  val onStartOverGuide: (() -> Unit)? = null,
) {
  companion object {
    val None = RecoveryActions({}, {}, {}, {}, {}, {}, {}, {}, { ScanVerdict.Ignore }, {}, {})
  }
}

@Composable
internal fun AdminRecoveryRoute(onBack: () -> Unit, openStartOverGuide: (() -> Unit)? = null) {
  val viewModel: AdminRecoveryViewModel = hiltViewModel()
  val state by viewModel.state.collectAsStateWithLifecycle()
  AdminRecoveryScreen(
    state = state,
    actions = RecoveryActions(
      onBack = onBack,
      onAdminUser = viewModel::setAdminUser,
      onPrivateShare = viewModel::setPrivateShare,
      onSearch = viewModel::search,
      onPickKit = viewModel::pickKit,
      onBackToSearch = viewModel::backToSearch,
      onCode = viewModel::setCode,
      onOldAdmin = viewModel::setOldAdminFate,
      onStateScanned = viewModel::onStateScanned,
      onClearState = viewModel::clearScannedState,
      onRecover = viewModel::recover,
      onAdminPassword = viewModel::setAdminPassword,
      onFingerprint = viewModel::setFingerprint,
      onStartOverGuide = openStartOverGuide,
    ),
  )
}

/**
 * Diventare admin con il kit: il secondo admin, o il recupero dopo aver perso il primo. La finestra e' sotto
 * `FLAG_SECURE` perche' ci si digita il codice di recupero.
 */
@Composable
internal fun AdminRecoveryScreen(state: RecoveryUiState, actions: RecoveryActions) {
  SensitiveScreen()
  val second = state.mode == RecoveryMode.SECOND_ADMIN
  FluidScreen(
    title = stringResource(if (second) R.string.recovery_title_second else R.string.recovery_title_replace),
    onBack = actions.onBack,
    ambient = FluidAmbient(tone = FluidHeroTone.TertiaryToPrimary, motif = FluidHeroMotif.Glow),
  ) {
    if (state.stage == RecoveryStage.DONE) {
      item {
        FluidHero(
          tone = FluidHeroTone.Primary,
          motif = FluidHeroMotif.Dots,
          eyebrow = stringResource(R.string.recovery_done_eyebrow),
          value = stringResource(R.string.recovery_done_value),
          title = stringResource(if (second) R.string.recovery_done_title_second else R.string.recovery_done_title_replace),
          description = stringResource(if (second) R.string.recovery_done_detail_second else R.string.recovery_done_detail_replace),
          icon = FluidIcons.AdminPanelSettings,
        )
      }
      item {
        FluidButton(
          text = stringResource(R.string.recovery_done_back),
          onClick = actions.onBack,
          size = FluidButtonSize.Large,
          fillWidth = true,
        )
      }
      return@FluidScreen
    }

    item {
      FluidHero(
        tone = if (second) FluidHeroTone.PrimaryToSecondary else FluidHeroTone.Alert,
        motif = FluidHeroMotif.Ticks,
        eyebrow = stringResource(if (second) R.string.recovery_eyebrow_second else R.string.recovery_eyebrow_replace),
        value = stringResource(R.string.recovery_value),
        title = stringResource(if (second) R.string.recovery_hero_title_second else R.string.recovery_hero_title_replace),
        description = stringResource(if (second) R.string.recovery_hero_detail_second else R.string.recovery_hero_detail_replace),
        icon = if (second) FluidIcons.AdminPanelSettings else FluidIcons.SwitchAccount,
      )
    }

    if (!state.available) {
      item {
        // Giro 2 della fase I (CS-17): la forma unica dello stato vuoto (figura e titolo); la frase dietro la «i» del componente.
        GalleryFigureState(
          icon = FluidIcons.Key,
          title = stringResource(R.string.recovery_unavailable_title),
          tone = GalleryIllustrationTone.Caution,
          fill = false,
          why = stringResource(R.string.recovery_unavailable_detail),
        )
      }
      return@FluidScreen
    }

    state.feedback?.let { item { FeedbackNote(it) } }

    when (state.stage) {
      RecoveryStage.SEARCH -> recoverySearch(state, actions)
      RecoveryStage.PICK -> recoveryPick(state, actions)
      RecoveryStage.CODE -> recoveryCode(state, actions)
      RecoveryStage.WORKING -> item { FluidLoadingBlock() }
      RecoveryStage.DONE -> Unit
    }

    // Senza kit (nessuno trovato) o senza codice (non apre il kit): come si riparte da zero, dal PC (ON-6). Solo dove
    // si sostituisce l'admin: il secondo admin ha ancora il primo.
    val guide = actions.onStartOverGuide
    if (!second && guide != null && (state.stage == RecoveryStage.SEARCH || state.stage == RecoveryStage.CODE)) {
      item {
        FluidListGroup {
          FluidListRow(
            title = stringResource(R.string.family_startover_link),
            subtitle = stringResource(R.string.family_startover_link_detail),
            tone = FluidTone.Danger,
            leading = { RowTile(FluidIcons.RestartAlt) },
            leadingTile = false,
            onClick = guide,
          )
        }
      }
    }
  }
}

private fun androidx.compose.foundation.lazy.LazyListScope.recoverySearch(state: RecoveryUiState, actions: RecoveryActions) {
  item {
    GallerySectionHeader(
      title = stringResource(R.string.recovery_section_where),
      detail = stringResource(R.string.recovery_section_where_detail),
    )
  }
  item {
    FluidCard {
      FluidTextField(
        value = state.adminUser,
        onValueChange = actions.onAdminUser,
        label = stringResource(R.string.recovery_field_user),
        placeholder = stringResource(R.string.invite_field_user_hint),
        supportingText = stringResource(R.string.recovery_field_user_help),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
      )
      // L'area privata dell'admin si apre solo con il suo account: se non e' quello di questo dispositivo serve la sua
      // password, per una sola ricerca (mai salvata).
      if (state.needsAdminPassword) {
        FluidTextField(
          value = state.adminPassword,
          onValueChange = actions.onAdminPassword,
          label = stringResource(R.string.recovery_field_password),
          supportingText = stringResource(R.string.recovery_field_password_help),
          keyboardOptions = SecureInput.keyboardOptions(ImeAction.Next),
          visualTransformation = SecureInput.hidden,
          showClearButton = false,
        )
      }
      FluidTextField(
        value = state.privateShare,
        onValueChange = actions.onPrivateShare,
        label = stringResource(R.string.recovery_field_share),
        placeholder = state.adminUser.ifBlank { stringResource(R.string.invite_field_share_hint) },
        supportingText = stringResource(R.string.recovery_field_share_help),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
      )
    }
  }
  item {
    FluidButton(
      text = stringResource(R.string.recovery_search),
      onClick = actions.onSearch,
      size = FluidButtonSize.Large,
      fillWidth = true,
      enabled = state.canSearch,
      loading = state.searching,
    )
  }
  item { FluidSectionFootnote(text = stringResource(R.string.recovery_search_footnote)) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.recoveryPick(state: RecoveryUiState, actions: RecoveryActions) {
  item {
    GallerySectionHeader(
      title = stringResource(R.string.recovery_section_kits),
      detail = stringResource(R.string.recovery_section_kits_detail),
    )
  }
  item {
    FluidListGroup {
      state.kits.forEachIndexed { index, kit ->
        if (index > 0) FluidListDivider()
        FluidListRow(
          title = stringResource(R.string.recovery_kit_row, index + 1),
          subtitle = kit.fileName,
          tone = FluidTone.Warning,
          leading = { RowTile(FluidIcons.Description) },
          leadingTile = false,
          onClick = { actions.onPickKit(index) },
        )
      }
    }
  }
  item {
    FluidButton(
      text = stringResource(R.string.recovery_other_account),
      onClick = actions.onBackToSearch,
      style = FluidButtonStyle.Tinted,
      size = FluidButtonSize.Large,
      fillWidth = true,
    )
  }
}

private fun androidx.compose.foundation.lazy.LazyListScope.recoveryCode(state: RecoveryUiState, actions: RecoveryActions) {
  item {
    GallerySectionHeader(
      title = stringResource(R.string.recovery_section_code),
      detail = stringResource(R.string.recovery_section_code_detail),
    )
  }
  item {
    FluidCard {
      CodeField(
        value = state.code,
        onValueChange = actions.onCode,
        maxChars = CodeFormat.RECOVERY_CHARS,
        label = stringResource(R.string.recovery_code_label),
        placeholder = stringResource(R.string.recovery_code_placeholder),
        secret = true,
        isError = state.feedback?.message == R.string.recovery_wrong_code,
        supportingText = stringResource(R.string.recovery_code_hint),
      )
    }
  }

  item { StateScanSection(state = state, actions = actions) }

  // Revisione 2, F3: senza il QR di stato, l'impronta della famiglia scritta sul foglio accanto al codice.
  if (state.needsFingerprint) {
    item {
      FluidCard {
        FluidTextField(
          value = state.fingerprint,
          onValueChange = actions.onFingerprint,
          label = stringResource(R.string.recovery_settings_fingerprint_label),
          supportingText = stringResource(R.string.recovery_settings_fingerprint_hint),
          isError = state.fingerprint.isNotBlank() && !TypedFingerprint.isComplete(state.fingerprint),
        )
      }
    }
  }

  if (state.mode == RecoveryMode.REPLACE_ADMIN) {
    item {
      GallerySectionHeader(
        title = stringResource(R.string.recovery_section_old),
        detail = stringResource(R.string.recovery_section_old_detail),
      )
    }
    item {
      FluidListGroup {
        OldAdminRow(R.string.recovery_old_lost, R.string.recovery_old_lost_detail, state.oldAdmin == OldAdminFate.LOST) {
          actions.onOldAdmin(OldAdminFate.LOST)
        }
        FluidListDivider()
        OldAdminRow(R.string.recovery_old_revoked, R.string.recovery_old_revoked_detail, state.oldAdmin == OldAdminFate.REVOKED) {
          actions.onOldAdmin(OldAdminFate.REVOKED)
        }
      }
    }
  }

  item {
    FluidButton(
      text = stringResource(R.string.recovery_action),
      onClick = actions.onRecover,
      size = FluidButtonSize.Large,
      fillWidth = true,
      enabled = state.canRecover,
    )
  }
  item { FluidSectionFootnote(text = stringResource(R.string.recovery_action_footnote)) }
}

/** Lo "stato della famiglia" (M7): facoltativo ma consigliato, alza la versione minima del registro accettato. */
@Composable
private fun StateScanSection(state: RecoveryUiState, actions: RecoveryActions) {
  var scanning by rememberSaveable { mutableStateOf(false) }
  FluidCard {
    when {
      state.stateVersion != null -> {
        FluidListRow(
          title = stringResource(R.string.recovery_state_read, state.stateVersion),
          subtitle = stringResource(R.string.recovery_state_read_detail),
          tone = FluidTone.Success,
          leading = { RowTile(FluidIcons.Check) },
          leadingTile = false,
          disclosure = false,
        )
        FluidButton(
          text = stringResource(R.string.recovery_state_remove),
          onClick = { actions.onClearState(); scanning = false },
          style = FluidButtonStyle.Plain,
          size = FluidButtonSize.Medium,
        )
      }
      scanning -> {
        QrScanner(
          accept = { text ->
            val verdict = actions.onStateScanned(text)
            if (verdict == ScanVerdict.Accept) scanning = false
            verdict
          },
          onCancel = { scanning = false },
          modifier = Modifier.fillMaxWidth(),
        )
      }
      else -> {
        Note(
          title = stringResource(R.string.recovery_state_title),
          message = stringResource(R.string.recovery_state_message),
          tone = FluidTone.Warning,
        )
        FluidButton(
          text = stringResource(R.string.recovery_state_scan),
          onClick = { scanning = true },
          style = FluidButtonStyle.Tinted,
          size = FluidButtonSize.Medium,
          leading = { Icon(FluidIcons.QrCodeScanner, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer) },
        )
      }
    }
  }
}

@Composable
private fun OldAdminRow(title: Int, detail: Int, selected: Boolean, onSelect: () -> Unit) {
  FluidListRow(
    title = stringResource(title),
    subtitle = stringResource(detail),
    selected = selected,
    disclosure = false,
    onClick = onSelect,
    badge = {
      if (selected) {
        Icon(FluidIcons.Check, contentDescription = stringResource(R.string.selected), tint = MaterialTheme.colorScheme.primary)
      }
    },
  )
}
