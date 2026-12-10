package dev.pampa.mycloudgallery.feature.settings.rules

import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import dev.antigravity.fluidengine.ui.fluid.FluidSelectOption
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryFluidSelect
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.feature.settings.ui.ChoiceCard
import dev.pampa.mycloudgallery.feature.settings.ui.Condition
import dev.pampa.mycloudgallery.feature.settings.ui.SettingsDimens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.pampa.mycloudgallery.core.designsystem.a11y.GallerySectionHeader
import dev.antigravity.fluidengine.ui.fluid.FluidSwitch
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.pampa.mycloudgallery.core.rules.ByteFormat
import dev.pampa.mycloudgallery.core.rules.Preset
import dev.pampa.mycloudgallery.core.rules.PresetCatalog
import dev.pampa.mycloudgallery.feature.settings.R
import dev.pampa.mycloudgallery.feature.settings.ui.RowTile
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.Language
import dev.antigravity.fluidengine.ui.fluid.icons.Nightlight
import dev.antigravity.fluidengine.ui.fluid.icons.Wifi
import dev.pampa.mycloudgallery.core.designsystem.icons.AllInclusive
import dev.pampa.mycloudgallery.core.designsystem.icons.Balance
import dev.pampa.mycloudgallery.core.designsystem.icons.BatteryFull
import dev.pampa.mycloudgallery.core.designsystem.icons.BatterySaver
import dev.pampa.mycloudgallery.core.designsystem.icons.Power
import dev.pampa.mycloudgallery.core.designsystem.icons.SignalCellularAlt

internal class RulesActions(
  val onBack: () -> Unit,
  val onPreset: (Preset) -> Unit,
  val onCap: (CapChoice) -> Unit,
  val onRoaming: (Boolean) -> Unit,
  val onPauseOnPowerSaver: (Boolean) -> Unit,
) {
  companion object {
    val None = RulesActions({}, {}, {}, {}, {})
  }
}

@Composable
internal fun RulesRoute(onBack: () -> Unit, viewModel: RulesViewModel = hiltViewModel()) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  RulesScreen(
    state = state,
    actions = RulesActions(
      onBack = onBack,
      onPreset = viewModel::choosePreset,
      onCap = viewModel::chooseMobileCap,
      onRoaming = viewModel::setRoaming,
      onPauseOnPowerSaver = viewModel::setPauseOnPowerSaver,
    ),
  )
}

/**
 * Impostazioni → "Quando lavora l'app" (verifica funzionale, RE-8; I3 della fase I): il preset, il tetto dei dati mobili, il roaming e il risparmio
 * energetico. Prima ogni preset era una riga con un paragrafo di sei righe e ogni tetto una riga con la stessa frase (228 parole). Ora i preset sono
 * **quattro schede** con la piastrella e le condizioni in glifi (la notte, la corrente, il Wi-Fi, i dati mobili), il tetto e' una fila di **capsule**,
 * e le frasi stanno dietro la «i». Le stesse scelte dell'onboarding; il motore delle regole le rilegge da solo.
 */
@Composable
internal fun RulesScreen(state: RulesUiState?, actions: RulesActions) {
  FluidScreen(title = stringResource(R.string.rules_title), onBack = actions.onBack) {
    if (state == null) return@FluidScreen

    item { GallerySectionHeader(title = stringResource(R.string.rules_section_preset)) }
    item { PresetGrid(selected = state.preset, onPreset = actions.onPreset) }
    item {
      val info = PresetCatalog.info(state.preset)
      GalleryInfoRow(label = stringResource(R.string.rules_preset_info, info.title), detail = info.summary + "\n" + stringResource(R.string.rules_footnote), modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsDimens.CardPadding))
    }

    item { GallerySectionHeader(title = stringResource(R.string.rules_section_mobile)) }
    item { CapChips(state = state, onCap = actions.onCap) }
    item { GalleryInfoRow(label = stringResource(R.string.rules_cap_info), detail = stringResource(R.string.rules_cap_footnote), modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsDimens.CardPadding)) }

    item { GallerySectionHeader(title = stringResource(R.string.rules_section_roaming)) }
    item {
      FluidListGroup {
        SwitchRow(
          title = stringResource(R.string.rules_roaming),
          icon = FluidIcons.Language,
          on = state.allowRoaming,
          onToggle = { actions.onRoaming(!state.allowRoaming) },
        )
      }
    }
    item { GalleryInfoRow(label = stringResource(R.string.rules_roaming_info), detail = stringResource(R.string.rules_roaming_detail), modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsDimens.CardPadding)) }

    // FAB-4: l'interruttore previsto da docs/regole-attivita.md (§6, punto 7), legato a `pauseOnPowerSaver`: prima non compariva in nessuna schermata.
    item { GallerySectionHeader(title = stringResource(R.string.rules_section_power_saver)) }
    item {
      FluidListGroup {
        SwitchRow(
          title = stringResource(R.string.rules_power_saver),
          icon = FluidIcons.BatterySaver,
          on = state.pauseOnPowerSaver,
          onToggle = { actions.onPauseOnPowerSaver(!state.pauseOnPowerSaver) },
        )
      }
    }
    item {
      GalleryInfoRow(label = stringResource(R.string.rules_power_saver_info), detail = stringResource(R.string.rules_power_saver_detail), modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsDimens.CardPadding))
    }
  }
}

/** Una riga con l'interruttore: la piastrella, il titolo, l'interruttore; per TalkBack un interruttore con il suo stato. */
@Composable
private fun SwitchRow(title: String, icon: ImageVector, on: Boolean, onToggle: () -> Unit) {
  FluidListRow(
    title = title,
    subtitle = "",
    leading = { RowTile(icon) },
    leadingTile = false,
    badge = { FluidSwitch(checked = on, onCheckedChange = null) },
    disclosure = false,
    onClick = onToggle,
    modifier = Modifier.semantics(mergeDescendants = true) {
      role = Role.Switch
      toggleableState = ToggleableState(on)
    },
  )
}

/** I quattro preset in due colonne: la scheda con la piastrella, il nome e le condizioni in glifi. */
@Composable
private fun PresetGrid(selected: Preset, onPreset: (Preset) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(SettingsDimens.ChoiceGap)) {
    PresetChoices.chunked(2).forEach { pair ->
      Row(horizontalArrangement = Arrangement.spacedBy(SettingsDimens.ChoiceGap), modifier = Modifier.height(IntrinsicSize.Max)) {
        pair.forEach { preset ->
          ChoiceCard(
            title = PresetCatalog.info(preset).title,
            icon = preset.icon(),
            family = preset.family(),
            conditions = preset.conditions(),
            selected = preset == selected,
            onClick = { if (preset != selected) onPreset(preset) },
            modifier = Modifier.weight(1f).fillMaxHeight(),
          )
        }
      }
    }
  }
}

/** Le condizioni di un preset, in glifi (e a voce per TalkBack): quando parte, con quale alimentazione, su quale rete. */
@Composable
private fun Preset.conditions(): List<Condition> {
  val night = Condition(FluidIcons.Nightlight, stringResource(R.string.rules_condition_night))
  val plugged = Condition(FluidIcons.Power, stringResource(R.string.rules_condition_plugged))
  val battery = Condition(FluidIcons.BatteryFull, stringResource(R.string.rules_condition_battery))
  val wifi = Condition(FluidIcons.Wifi, stringResource(R.string.rules_condition_wifi))
  val mobile = Condition(FluidIcons.SignalCellularAlt, stringResource(R.string.rules_condition_mobile))
  val heavyPlugged = Condition(FluidIcons.Power, stringResource(R.string.rules_condition_heavy_plugged))
  val heavyHome = Condition(FluidIcons.Home, stringResource(R.string.rules_condition_heavy_home))
  return when (this) {
    Preset.NIGHT -> listOf(night, plugged, wifi)
    Preset.BALANCED -> listOf(wifi, battery, heavyPlugged)
    Preset.WIFI_ALWAYS -> listOf(wifi, battery, heavyHome)
    Preset.MAXIMUM -> listOf(wifi, mobile, battery)
    Preset.CUSTOM -> emptyList()
  }
}

/** La famiglia della piastrella di un preset: la notte nell'indaco, il Wi-Fi nella rete, il resto nel backup. */
private fun Preset.family(): GalleryIconFamily = when (this) {
  Preset.NIGHT -> GalleryIconFamily.Search
  Preset.WIFI_ALWAYS -> GalleryIconFamily.Network
  Preset.BALANCED, Preset.MAXIMUM, Preset.CUSTOM -> GalleryIconFamily.Backup
}

/**
 * Il tetto dei dati mobili in un selettore fluido `GalleryFluidSelect` (C439-safe): «Come il preset»
 * (con il nome del preset e il suo tetto), i tagli, «Nessun tetto».
 */
@Composable
private fun CapChips(state: RulesUiState, onCap: (CapChoice) -> Unit) {
  val name = PresetCatalog.info(state.preset).title
  val preset = state.presetCapBytes?.let { stringResource(R.string.rules_cap_preset_chip, name, ByteFormat.size(it)) } ?: stringResource(R.string.rules_cap_preset, name)
  val options = buildList<FluidSelectOption<CapChoice>> {
    add(FluidSelectOption(value = CapChoice.FromPreset, label = preset))
    for (bytes in MobileCapOptions) {
      add(FluidSelectOption(value = CapChoice.Limit(bytes), label = ByteFormat.size(bytes)))
    }
    add(FluidSelectOption(value = CapChoice.Unlimited, label = stringResource(R.string.rules_cap_none)))
  }
  GalleryFluidSelect(
    options = options,
    selected = state.cap,
    onSelect = onCap,
    modifier = Modifier.fillMaxWidth(),
  )
}

private fun Preset.icon(): ImageVector = when (this) {
  Preset.NIGHT -> FluidIcons.Nightlight
  Preset.BALANCED -> FluidIcons.Balance
  Preset.WIFI_ALWAYS -> FluidIcons.Wifi
  Preset.MAXIMUM -> FluidIcons.AllInclusive
  Preset.CUSTOM -> FluidIcons.Balance
}
