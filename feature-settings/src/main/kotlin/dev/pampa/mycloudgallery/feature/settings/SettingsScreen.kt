package dev.pampa.mycloudgallery.feature.settings

import dev.pampa.mycloudgallery.core.designsystem.design.GalleryInfoRow
import dev.pampa.mycloudgallery.feature.settings.ui.SettingsDimens
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import dev.pampa.mycloudgallery.feature.settings.ui.SettingsStatusHeader
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.SwapVert
import dev.pampa.mycloudgallery.core.designsystem.a11y.GallerySectionHeader
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.family.contract.OnboardingStep
import dev.pampa.mycloudgallery.core.family.contract.StaleReason
import dev.pampa.mycloudgallery.core.family.contract.TrustStatus
import dev.pampa.mycloudgallery.feature.settings.backup.BackupEntryRow
import dev.pampa.mycloudgallery.feature.settings.search.SearchEntryRow
import dev.pampa.mycloudgallery.feature.settings.backup.BackupEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.library.MotionAnimationRow
import dev.pampa.mycloudgallery.feature.settings.library.MotionAnimationViewModel
import dev.pampa.mycloudgallery.feature.settings.map.MapEntryRow
import dev.pampa.mycloudgallery.feature.settings.map.MapEntrySummary
import dev.pampa.mycloudgallery.feature.settings.map.MapEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.memories.MemoriesEntryRow
import dev.pampa.mycloudgallery.feature.settings.memories.MemoriesEntrySummary
import dev.pampa.mycloudgallery.feature.settings.memories.MemoriesEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.people.PeopleEntryRow
import dev.pampa.mycloudgallery.feature.settings.people.PeopleEntrySummary
import dev.pampa.mycloudgallery.feature.settings.people.PeopleEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.sharing.SharingEntryRow
import dev.pampa.mycloudgallery.feature.settings.sharing.SharingEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetContent
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetEntryRow
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconArt
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconChoice
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconEntryRow
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconViewModel
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetEntrySummary
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetEntryViewModel
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetRefresh
import dev.pampa.mycloudgallery.feature.settings.ui.RowTile
import dev.pampa.mycloudgallery.feature.settings.ui.RowStatus
import dev.pampa.mycloudgallery.feature.settings.ui.RowValue
import dev.pampa.mycloudgallery.feature.settings.update.UpdateEntryRow
import dev.pampa.mycloudgallery.feature.settings.update.UpdateEntrySummary
import dev.pampa.mycloudgallery.feature.settings.update.UpdateEntryViewModel
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconStatus
import androidx.compose.runtime.getValue
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.ui.PampaAccountAction
import dev.antigravity.fluidengine.account.ui.PampaAccountRow
import dev.pampa.mycloudgallery.feature.settings.account.PampaAccountViewModel
import dev.pampa.mycloudgallery.feature.settings.account.openPampaAccount
import androidx.compose.ui.platform.LocalContext
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.Palette
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidengine.ui.fluid.icons.Shield
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.antigravity.fluidengine.ui.fluid.icons.Wifi
import dev.pampa.mycloudgallery.core.designsystem.icons.BatteryChargingFull
import dev.pampa.mycloudgallery.core.designsystem.icons.Devices
import dev.pampa.mycloudgallery.core.designsystem.icons.FolderOff
import dev.pampa.mycloudgallery.core.designsystem.icons.HowToReg
import dev.pampa.mycloudgallery.core.designsystem.icons.MonitorHeart
import dev.pampa.mycloudgallery.core.designsystem.icons.SdCard
import dev.pampa.mycloudgallery.core.designsystem.icons.VpnKey

/**
 * Le destinazioni delle Impostazioni. Con [None] (il default) le righe non portano da nessuna parte: e' la
 * forma dello scaffold P0, che gli screenshot di `:app` usano ancora.
 *
 * Wave A4: `@Immutable` (solo `val` di funzioni): la pagina la salta quando i collegamenti non cambiano, anche da `:app`.
 */
@Immutable
class SettingsLinks(
  val openDevices: () -> Unit = {},
  val openFamily: () -> Unit = {},
  val openNasAccount: () -> Unit = {},
  val openNetwork: () -> Unit = {},
  val openSecurity: () -> Unit = {},
  val openBackupNotice: () -> Unit = {},
  val openAbout: () -> Unit = {},
  val openQuality: () -> Unit = {},
  /** "Quando lavora l'app" (RE-8): preset, tetto dei dati mobili, roaming. */
  val openRules: () -> Unit = {},
  /**
   * Fase 5A (D16): la voce "Backup" porta alla pagina del backup di feature-backup, che le Impostazioni non conoscono (i feature non si
   * conoscono: la callback la scrive `:app`). Null = la voce non c'e'.
   */
  val openBackup: (() -> Unit)? = null,
  /** Fase 2 (Blocco 2C): ingresso stabile al Centro Trasferimenti unificato (`TransfersDestination`), raggiungibile anche a riposo. */
  val openTransfers: (() -> Unit)? = null,
  /**
   * Fase 5B (P12): la voce "Condivisioni" (rimuovi la posizione). La pagina e' delle Impostazioni stesse, quindi `settingsGraph` la scrive sempre;
   * null (il default dello scaffold) = la voce non c'e'.
   */
  val openSharing: (() -> Unit)? = null,
  /**
   * Fase 6 (P8, P11): la voce "Ricerca e modelli" porta alla pagina di feature-search, che le Impostazioni non conoscono (la callback la
   * scrive `:app`). Null = la voce non c'e'.
   */
  val openSearch: (() -> Unit)? = null,
  /**
   * Fase 7 (P9, D33): la voce "Nascosti" porta alla pagina dei Nascosti di feature-library (dietro la stessa credenziale di sempre), che le
   * Impostazioni non conoscono (la callback la scrive `:app`). Serve a ritrovarli anche quando la sezione Nascosti delle Raccolte e' nascosta
   * (P11). Null = la voce non c'e'.
   */
  val openHidden: (() -> Unit)? = null,
  /**
   * Fase 8 (P7, D3): la voce "Persone" porta alla pagina Impostazioni -> Persone di feature-people, che le Impostazioni non conoscono (la callback la
   * scrive `:app`). Null = la voce non c'e'.
   */
  val openPeople: (() -> Unit)? = null,
  /**
   * Fase 9 (P9, D15, D18): la voce "Ricordi e notifiche" porta alla pagina Impostazioni -> Ricordi e notifiche di feature-memories, che le Impostazioni non conoscono (la
   * callback la scrive `:app`). Null = la voce non c'e'.
   */
  val openMemories: (() -> Unit)? = null,
  /**
   * Fase 9 (P4, D24, Q1 (c)): la voce "Mappa" (sezione "Protezione": decide cosa esce dal telefono) porta alla pagina Impostazioni -> Mappa di feature-map, che le Impostazioni non conoscono (la callback la scrive
   * `:app`). Null = la voce non c'e'.
   */
  val openMap: (() -> Unit)? = null,
  /** Fase 10 (P3, D3, D6): la voce "Widget" (cosa mostra, ogni quanto cambia). La pagina e' delle Impostazioni stesse, quindi `settingsGraph` la scrive sempre; null = la voce non c'e'. */
  val openWidget: (() -> Unit)? = null,
  /** I5: la voce "Icona dell'app" (automatica, chiara, scura). La pagina e' delle Impostazioni; la voce compare solo se `:app` ha collegato l'icona. */
  val openAppIcon: (() -> Unit)? = null,
  /**
   * Pacchetto U (12/11/2026): la voce "Aggiornamenti" porta alla pagina di feature-update, che le Impostazioni non conoscono (la callback la scrive
   * `:app`). Null = la voce non c'e'.
   */
  val openUpdates: (() -> Unit)? = null,
  /**
   * Fase 6A (D-R35-4, F8.78): la voce «Aspetto» (tema, nero assoluto, accento, aptica, cursore del vetro). La pagina e' delle Impostazioni stesse, quindi
   * `settingsGraph` la scrive sempre; null (il default dello scaffold) = la voce non c'e'.
   */
  val openAppearance: (() -> Unit)? = null,
) {
  companion object {
    val None = SettingsLinks()
  }
}

@Composable
internal fun SettingsRoute(
  onBack: () -> Unit,
  links: SettingsLinks,
  openDiagnostics: () -> Unit,
  resumeStep: (OnboardingStep) -> Unit,
  developerSection: (@Composable () -> Unit)?,
) {
  val viewModel: SettingsViewModel = hiltViewModel()
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Wave A4: i flussi delle righe si raccolgono qui ma si LEGGONO solo nelle righe (`SettingsLive`): lo stato del backup ticchetta a
  // 1 Hz e, letto alla radice, ricomponeva ogni secondo l'intera pagina con le sue tredici voci. Ora si ricompone solo la riga.
  val backupViewModel: BackupEntryViewModel = hiltViewModel()
  val backup = backupViewModel.status.collectAsStateWithLifecycle()
  val sharingViewModel: SharingEntryViewModel = hiltViewModel()
  val removeLocation = sharingViewModel.removeLocation.collectAsStateWithLifecycle()
  val motionViewModel: MotionAnimationViewModel = hiltViewModel()
  val motionAnimation = motionViewModel.enabled.collectAsStateWithLifecycle()
  val searchViewModel: dev.pampa.mycloudgallery.feature.settings.search.SearchEntryViewModel = hiltViewModel()
  val searchSummary = searchViewModel.summary.collectAsStateWithLifecycle()
  val peopleViewModel: PeopleEntryViewModel = hiltViewModel()
  val peopleSummary = peopleViewModel.summary.collectAsStateWithLifecycle()
  val memoriesViewModel: MemoriesEntryViewModel = hiltViewModel()
  val memoriesSummary = memoriesViewModel.summary.collectAsStateWithLifecycle()
  val widgetViewModel: WidgetEntryViewModel = hiltViewModel()
  val widgetContent = widgetViewModel.content.collectAsStateWithLifecycle()
  val widgetPeriod = widgetViewModel.period.collectAsStateWithLifecycle()
  val mapViewModel: MapEntryViewModel = hiltViewModel()
  val mapSummary = mapViewModel.summary.collectAsStateWithLifecycle()
  val appIconViewModel: AppIconViewModel = hiltViewModel()
  val appIconChoice = appIconViewModel.choice.collectAsStateWithLifecycle()
  val appIconArt = appIconViewModel.art
  val updateViewModel: UpdateEntryViewModel = hiltViewModel()
  val updateSummary = updateViewModel.summary.collectAsStateWithLifecycle()
  val pampaViewModel: PampaAccountViewModel = hiltViewModel()
  val pampaAccount = pampaViewModel.state.collectAsStateWithLifecycle()
  val live = remember(
    backup, removeLocation, motionAnimation, searchSummary, peopleSummary, memoriesSummary, mapSummary, widgetContent, widgetPeriod,
    appIconChoice, appIconArt, updateSummary, pampaAccount,
  ) {
    StateSettingsLive(
      backup, removeLocation, motionAnimation, searchSummary, peopleSummary, memoriesSummary, mapSummary, widgetContent, widgetPeriod,
      appIconChoice, appIconArt, updateSummary, pampaAccount,
    )
  }
  val context = LocalContext.current
  SettingsContent(
    state = state,
    onBack = onBack,
    openDiagnostics = openDiagnostics,
    resumeStep = resumeStep,
    developerSection = developerSection,
    links = links,
    live = live,
    onMotionAnimation = motionViewModel::set,
    onPampaAccount = { action -> openPampaAccount(context, action) },
  )
}

/**
 * Wave A4: i valori delle righe che cambiano da soli (lo stato del backup, i riepiloghi, l'Account Pampa). Si leggono **dentro** la riga che li
 * mostra, mai alla radice della pagina: un valore nuovo ricompone quella riga e basta. Nella pagina vera dietro ci sono i `State` dei flussi
 * ([StateSettingsLive]); nelle prove e negli screenshot valori fissi ([FixedSettingsLive]).
 */
@Stable
internal interface SettingsLive {
  val backupStatus: BackupStatus?
  val removeLocation: Boolean
  val motionAnimation: Boolean?
  val searchSummary: dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary?
  val peopleSummary: PeopleEntrySummary?
  val memoriesSummary: MemoriesEntrySummary?
  val mapSummary: MapEntrySummary?
  val widgetSummary: WidgetEntrySummary
  val appIcon: AppIconEntry?
  val updateSummary: UpdateEntrySummary?
  val pampaAccount: AccountState?
}

/** I valori fissi della firma pubblica di [SettingsScreen] (prove, screenshot, scaffold). */
@Immutable
internal data class FixedSettingsLive(
  override val backupStatus: BackupStatus?,
  override val removeLocation: Boolean,
  override val motionAnimation: Boolean?,
  override val searchSummary: dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary?,
  override val peopleSummary: PeopleEntrySummary?,
  override val memoriesSummary: MemoriesEntrySummary?,
  override val mapSummary: MapEntrySummary?,
  override val widgetSummary: WidgetEntrySummary,
  override val appIcon: AppIconEntry?,
  override val updateSummary: UpdateEntrySummary?,
  override val pampaAccount: AccountState?,
) : SettingsLive

/** La pagina vera: ogni lettura passa dal suo `State`, cosi' Compose sa quale riga ricomporre. */
private class StateSettingsLive(
  private val backup: State<BackupStatus?>,
  private val sharing: State<Boolean>,
  private val motion: State<Boolean?>,
  private val search: State<dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary?>,
  private val people: State<PeopleEntrySummary?>,
  private val memories: State<MemoriesEntrySummary?>,
  private val map: State<MapEntrySummary?>,
  private val widgetContent: State<WidgetContent>,
  private val widgetPeriod: State<WidgetRefresh>,
  private val appIconChoice: State<AppIconChoice?>,
  private val appIconArt: AppIconArt?,
  private val update: State<UpdateEntrySummary?>,
  private val pampa: State<AccountState?>,
) : SettingsLive {
  override val backupStatus: BackupStatus? get() = backup.value
  override val removeLocation: Boolean get() = sharing.value
  override val motionAnimation: Boolean? get() = motion.value
  override val searchSummary: dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary? get() = search.value
  override val peopleSummary: PeopleEntrySummary? get() = people.value
  override val memoriesSummary: MemoriesEntrySummary? get() = memories.value
  override val mapSummary: MapEntrySummary? get() = map.value
  override val widgetSummary: WidgetEntrySummary get() = WidgetEntrySummary(widgetContent.value, widgetPeriod.value)
  override val appIcon: AppIconEntry? get() = appIconChoice.value?.let { choice -> appIconArt?.let { AppIconEntry(choice, it) } }
  override val updateSummary: UpdateEntrySummary? get() = update.value
  override val pampaAccount: AccountState? get() = pampa.value
}

/** La voce "Icona dell'app" (I5): la scelta di adesso e le risorse per disegnarla. */
data class AppIconEntry(val choice: AppIconChoice, val art: AppIconArt)

/**
 * La pagina principale delle Impostazioni (P7): un'apertura con lo stato della famiglia, poi le sezioni nell'ordine di [SettingsSections.Order]
 * (Wave 3: Backup, Foto, Aspetto, Privacy, Famiglia, NAS, Avanzate), i passi saltati dell'onboarding ("Da completare", prima di «Avanzate») e
 * la Diagnostica.
 *
 * Le azioni da admin (richieste da approvare) compaiono solo sul dispositivo che tiene la chiave di
 * famiglia. [developerSection] la passa :app solo in debug.
 */
@Composable
fun SettingsScreen(
  state: SettingsUiState,
  onBack: () -> Unit,
  openDiagnostics: () -> Unit,
  resumeStep: (OnboardingStep) -> Unit,
  developerSection: (@Composable () -> Unit)? = null,
  links: SettingsLinks = SettingsLinks.None,
  backupStatus: BackupStatus? = null,
  removeLocation: Boolean = false,
  motionAnimation: Boolean? = null,
  onMotionAnimation: (Boolean) -> Unit = {},
  searchSummary: dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary? = null,
  peopleSummary: PeopleEntrySummary? = null,
  memoriesSummary: MemoriesEntrySummary? = null,
  mapSummary: MapEntrySummary? = null,
  widgetSummary: WidgetEntrySummary = WidgetEntrySummary(WidgetContent.DEFAULT, WidgetRefresh.DEFAULT),
  appIcon: AppIconEntry? = null,
  updateSummary: UpdateEntrySummary? = null,
  /** Fase 6A (F10.8): lo stato dell'Account Pampa; null (lo scaffold, le prove) o [AccountState.NoStore] = la riga non c'e'. */
  pampaAccount: AccountState? = null,
  onPampaAccount: (PampaAccountAction) -> Unit = {},
) {
  SettingsContent(
    state = state,
    onBack = onBack,
    openDiagnostics = openDiagnostics,
    resumeStep = resumeStep,
    developerSection = developerSection,
    links = links,
    live = FixedSettingsLive(
      backupStatus = backupStatus,
      removeLocation = removeLocation,
      motionAnimation = motionAnimation,
      searchSummary = searchSummary,
      peopleSummary = peopleSummary,
      memoriesSummary = memoriesSummary,
      mapSummary = mapSummary,
      widgetSummary = widgetSummary,
      appIcon = appIcon,
      updateSummary = updateSummary,
      pampaAccount = pampaAccount,
    ),
    onMotionAnimation = onMotionAnimation,
    onPampaAccount = onPampaAccount,
  )
}

/** Il corpo di [SettingsScreen]: i valori che cambiano da soli arrivano in [live] e si leggono nelle righe (Wave A4). */
@Composable
internal fun SettingsContent(
  state: SettingsUiState,
  onBack: () -> Unit,
  openDiagnostics: () -> Unit,
  resumeStep: (OnboardingStep) -> Unit,
  developerSection: (@Composable () -> Unit)?,
  links: SettingsLinks,
  live: SettingsLive,
  onMotionAnimation: (Boolean) -> Unit,
  onPampaAccount: (PampaAccountAction) -> Unit,
) {
  val family = familyHero(state)
  FluidScreen(
    title = stringResource(R.string.settings_title),
    onBack = onBack,
    ambient = FluidAmbient(tone = family.tone, urgent = false),
  ) {
    // Giro 1 della fase I (CU-5): «La tua famiglia» dice lo stato e basta (quanti dispositivi, chi sei, il segno); la frase solo quando c'e' qualcosa da
    // capire o da fare, dietro la «i».
    item {
      SettingsStatusHeader(
        icon = family.icon,
        family = GalleryIconFamily.People,
        value = family.value(),
        label = family.title(),
        status = family.status,
        action = if (state.isAdmin && state.pendingRequests > 0) {
          {
            FluidButton(
              text = stringResource(R.string.settings_hero_review),
              onClick = { links.openDevices() },
              style = FluidButtonStyle.Filled,
              size = FluidButtonSize.Large,
              fillWidth = true,
              leading = { Icon(FluidIcons.HowToReg, contentDescription = null) },
            )
          }
        } else {
          null
        },
      )
    }
    family.description?.let { why -> item { GalleryInfoRow(label = stringResource(R.string.settings_hero_why), detail = why(), modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsDimens.CardPadding)) } }

    // Pacchetto U (giro 1, UU-4): con una versione nuova la voce «Aggiornamenti» sale qui, in cima, con il segno (come «Aggiornamento disponibile» di
    // iOS); senza, sta in fondo, in «Avanzate».
    // (Wave A4: letto nella costruzione della lista perche' decide dove sta la voce; cambia di rado.)
    val updateAvailable = live.updateSummary?.available != null
    links.openUpdates?.takeIf { updateAvailable }?.let { openUpdates ->
      item(key = "update-available") { FluidListGroup(glass = true) { UpdateEntryRow(summary = live.updateSummary, onClick = openUpdates) } }
    }

    // Wave 3 (Cantiere 8, punto 4; Fase 6A, D-R35-4): l'ordine delle sezioni e' Backup -> Foto -> Aspetto -> Privacy -> Famiglia -> NAS -> Avanzate (la
    // lista nel codice e' [SettingsSections.Order], provata da `SettingsSectionsOrderTest`). Prima cio' che protegge le foto, poi le foto e come appare
    // l'app; il NAS ha un gruppo suo (prima stava con il backup: «Backup e NAS» mescolava la copia delle foto con l'indirizzo e la rete); in fondo cio'
    // che serve di rado. Ogni riga ha la piastrella espressiva della sua famiglia (I3) e lo stato a destra; il sottotitolo solo dove porta uno stato.
    item(key = "section-backup") { GallerySectionHeader(title = stringResource(R.string.settings_section_backup)) }
    item {
      FluidListGroup(glass = true) {
        // Fase 5A (D16): la voce "Backup" (lo stato a destra), solo se `:app` ha scritto dove porta.
        links.openBackup?.let { openBackup ->
          LiveBackupEntryRow(live = live, onClick = openBackup)
          FluidListDivider()
        }
        // Fase 2 (Blocco 2C): ingresso stabile al Centro Trasferimenti unificato, consultabile anche a trasferimenti fermi.
        links.openTransfers?.let { openTransfers ->
          FluidListRow(
            title = stringResource(R.string.settings_transfers),
            subtitle = NO_SUBTITLE,
            leading = { RowTile(FluidIcons.SwapVert, family = GalleryIconFamily.Backup) },
            leadingTile = false,
            onClick = openTransfers,
          )
          FluidListDivider()
        }
        // "Il NAS non e' un backup" (CS-7): la frase la sente TalkBack sempre; in pagina il segno e «Senza copia» solo finche' la famiglia non ha
        // deciso (il passo 13 resta da completare), poi niente: un allarme fisso non diceva piu' niente.
        val noticeTitle = stringResource(R.string.settings_backup_notice)
        val noticeOpen = OnboardingStep.SECURITY_NOTICE in state.pendingSteps
        val noticeValue = stringResource(R.string.backup_value)
        val noticeSpoken = stringResource(R.string.backup_hero_title)
        FluidListRow(
          title = noticeTitle,
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.SdCard, status = if (noticeOpen) GalleryIconStatus.Attention else null, family = GalleryIconFamily.Backup) },
          leadingTile = false,
          labels = if (noticeOpen) ({ RowStatus(noticeValue) }) else null,
          onClick = links.openBackupNotice,
          modifier = Modifier.semantics { contentDescription = if (noticeOpen) "$noticeTitle, $noticeValue. $noticeSpoken" else "$noticeTitle. $noticeSpoken" },
        )
      }
    }

    item(key = "section-photos") { GallerySectionHeader(title = stringResource(R.string.settings_section_photos)) }
    item {
      FluidListGroup(glass = true) {
        FluidListRow(
          title = stringResource(R.string.settings_quality),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.PhotoLibrary) },
          leadingTile = false,
          onClick = links.openQuality,
        )
        // Fase 6 (P8, P11): "Ricerca e modelli", solo se `:app` ha scritto dove porta.
        links.openSearch?.let { openSearch ->
          FluidListDivider()
          LiveSearchEntryRow(live = live, onClick = openSearch)
        }
        // Fase 8 (P7, D3): "Persone" (stato su questo dispositivo), solo se `:app` ha scritto dove porta.
        links.openPeople?.let { openPeople ->
          FluidListDivider()
          LivePeopleEntryRow(live = live, onClick = openPeople)
        }
        // Fase 9 (P9, D15, D18): "Ricordi e notifiche", solo se `:app` ha scritto dove porta.
        links.openMemories?.let { openMemories ->
          FluidListDivider()
          LiveMemoriesEntryRow(live = live, onClick = openMemories)
        }
        // Fase 10 (P3, D3, D6): "Widget", solo se la pagina c'e' (`settingsGraph` la scrive sempre).
        links.openWidget?.let { openWidget ->
          FluidListDivider()
          LiveWidgetEntryRow(live = live, onClick = openWidget)
        }
        // Fase 6 (P14, D50, Q16 (b)): "Animazione delle foto in movimento", impostazione personale sincronizzata. Null = `:app` non l'ha collegata.
        val motionAnimation = live.motionAnimation
        if (motionAnimation != null) {
          FluidListDivider()
          MotionAnimationRow(on = motionAnimation, onToggle = onMotionAnimation)
        }
      }
    }

    // Fase 6A (D-R35-4): «Aspetto» (tema, nero assoluto, accento, aptica, vetro), l'icona dell'app (I5: era fra le foto, accanto al widget) e, con Pampa
    // Store, la riga «Account Pampa» (F10.8: l'account serve alla galleria solo per il tema comune). Senza nessuna delle tre la sezione non c'e'.
    // (Wave A4: letti nella costruzione della lista perche' decidono se la sezione c'e'; cambiano di rado.)
    val pampa = live.pampaAccount?.takeIf { SettingsSections.showsPampaAccount(it) }
    val appIcon = live.appIcon
    val appIconRow = links.openAppIcon?.takeIf { appIcon != null }
    if (links.openAppearance != null || appIconRow != null || pampa != null) {
      item(key = "section-appearance") { GallerySectionHeader(title = stringResource(R.string.settings_section_appearance)) }
      item {
        FluidListGroup(glass = true) {
          var first = true
          links.openAppearance?.let { openAppearance ->
            FluidListRow(
              title = stringResource(R.string.settings_appearance),
              subtitle = NO_SUBTITLE,
              leading = { RowTile(FluidIcons.Palette) },
              leadingTile = false,
              onClick = openAppearance,
            )
            first = false
          }
          if (appIconRow != null && appIcon != null) {
            if (!first) FluidListDivider()
            AppIconEntryRow(choice = appIcon.choice, art = appIcon.art, onClick = appIconRow)
            first = false
          }
          // F10.8 · Senza Pampa Store (`NoStore`, i familiari che non lo hanno) la riga non c'e': l'app resta indipendente e nessun tocco porta al
          // browser (D18, D24). Con lo Store: «Accedi», «Aggiorna Pampa Store» o il nome, e il tocco apre lo Store sulla pagina giusta.
          if (pampa != null) {
            if (!first) FluidListDivider()
            PampaAccountRow(state = pampa, onAction = onPampaAccount)
          }
        }
      }
    }

    item(key = "section-privacy") { GallerySectionHeader(title = stringResource(R.string.settings_section_privacy)) }
    item {
      FluidListGroup(glass = true) {
        FluidListRow(
          title = stringResource(R.string.settings_security),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Shield) },
          leadingTile = false,
          onClick = links.openSecurity,
        )
        // Fase 7 (P9, D33): "Nascosti", sempre raggiungibili da qui anche se la sezione delle Raccolte e' nascosta. Solo se `:app` ha scritto dove porta.
        links.openHidden?.let { openHidden ->
          FluidListDivider()
          FluidListRow(
            title = stringResource(R.string.settings_hidden),
            subtitle = NO_SUBTITLE,
            leading = { RowTile(FluidIcons.VisibilityOff) },
            leadingTile = false,
            onClick = openHidden,
          )
        }
        // Fase 9 (P4, D24, Q1 (c)): "Mappa" (la mappa dettagliata di questo dispositivo), solo se `:app` ha scritto dove porta.
        links.openMap?.let { openMap ->
          FluidListDivider()
          LiveMapEntryRow(live = live, onClick = openMap)
        }
        // Fase 5B (P12): "Condivisioni", con il segno se la posizione si toglie.
        links.openSharing?.let { openSharing ->
          FluidListDivider()
          LiveSharingEntryRow(live = live, onClick = openSharing)
        }
      }
    }

    item(key = "section-family") { GallerySectionHeader(title = stringResource(R.string.settings_section_family)) }
    item {
      FluidListGroup(glass = true) {
        FluidListRow(
          title = stringResource(R.string.settings_devices),
          subtitle = devicesSubtitle(state),
          leading = {
            RowTile(FluidIcons.Devices, status = if (state.pendingRequests > 0 && state.isAdmin) GalleryIconStatus.Attention else null)
          },
          leadingTile = false,
          badge = if (state.pendingRequests > 0 && state.isAdmin) {
            { RowValue(state.pendingRequests.toString()) }
          } else {
            null
          },
          onClick = links.openDevices,
        )
        FluidListDivider()
        FluidListRow(
          title = stringResource(R.string.settings_family),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Group) },
          leadingTile = false,
          onClick = links.openFamily,
        )
      }
    }

    // Wave 3: il NAS ha la sua sezione (l'account e l'indirizzo, la rete di casa e la VPN, quando l'app lavora), dopo la famiglia: si tocca di rado.
    item(key = "section-nas") { GallerySectionHeader(title = stringResource(R.string.settings_section_nas)) }
    item {
      FluidListGroup(glass = true) {
        FluidListRow(
          title = stringResource(R.string.settings_nas_account),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Dns) },
          leadingTile = false,
          onClick = links.openNasAccount,
        )
        FluidListDivider()
        FluidListRow(
          title = stringResource(R.string.settings_network),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Wifi) },
          leadingTile = false,
          onClick = links.openNetwork,
        )
        FluidListDivider()
        FluidListRow(
          title = stringResource(R.string.settings_rules),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Schedule) },
          leadingTile = false,
          onClick = links.openRules,
        )
      }
    }

    if (state.pendingSteps.isNotEmpty()) {
      item(key = "section-pending") { GallerySectionHeader(title = stringResource(R.string.settings_section_pending)) }
      item {
        FluidListGroup(glass = true) {
          state.pendingSteps.forEachIndexed { index, step ->
            if (index > 0) FluidListDivider()
            PendingStepRow(step = step, onClick = { resumeStep(step) })
          }
        }
      }
    }

    item(key = "section-advanced") { GallerySectionHeader(title = stringResource(R.string.settings_section_advanced)) }
    item {
      FluidListGroup(glass = true) {
        // Pacchetto U: "Aggiornamenti", solo se `:app` ha scritto dove porta; con una versione nuova la voce e' in cima (sopra).
        links.openUpdates?.takeIf { !updateAvailable }?.let { openUpdates ->
          UpdateEntryRow(summary = live.updateSummary, onClick = openUpdates)
          FluidListDivider()
        }
        FluidListRow(
          title = stringResource(R.string.settings_diagnostics),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.MonitorHeart) },
          leadingTile = false,
          onClick = openDiagnostics,
        )
        FluidListDivider()
        FluidListRow(
          title = stringResource(R.string.settings_about),
          subtitle = NO_SUBTITLE,
          leading = { RowTile(FluidIcons.Info) },
          leadingTile = false,
          onClick = links.openAbout,
        )
      }
    }

    if (developerSection != null) {
      item { GallerySectionHeader(title = stringResource(R.string.settings_section_developer)) }
      item { developerSection() }
    }
  }
}

/**
 * H5 (11/11): le voci che portano a una pagina senza uno stato da dire hanno il solo titolo. Il sottotitolo elencava cosa c'e' dentro la pagina
 * ("Password e indirizzo del NAS"): era testo da leggere che non diceva niente di nuovo. Una riga col sottotitolo vuoto e' alta una riga.
 */
private const val NO_SUBTITLE = ""

// Wave A4: ogni riga che mostra un valore che cambia da solo lo legge nel SUO ambito di ricomposizione: un tick del backup (1 Hz) o un
// riepilogo nuovo ricompone quella riga, non il gruppo intorno ne' la pagina.

@Composable
private fun LiveBackupEntryRow(live: SettingsLive, onClick: () -> Unit) {
  BackupEntryRow(status = live.backupStatus, onClick = onClick)
}

@Composable
private fun LiveSearchEntryRow(live: SettingsLive, onClick: () -> Unit) {
  SearchEntryRow(summary = live.searchSummary, onClick = onClick)
}

@Composable
private fun LivePeopleEntryRow(live: SettingsLive, onClick: () -> Unit) {
  PeopleEntryRow(summary = live.peopleSummary, onClick = onClick)
}

@Composable
private fun LiveMemoriesEntryRow(live: SettingsLive, onClick: () -> Unit) {
  MemoriesEntryRow(summary = live.memoriesSummary, onClick = onClick)
}

@Composable
private fun LiveWidgetEntryRow(live: SettingsLive, onClick: () -> Unit) {
  WidgetEntryRow(summary = live.widgetSummary, onClick = onClick)
}

@Composable
private fun LiveMapEntryRow(live: SettingsLive, onClick: () -> Unit) {
  MapEntryRow(summary = live.mapSummary, onClick = onClick)
}

@Composable
private fun LiveSharingEntryRow(live: SettingsLive, onClick: () -> Unit) {
  SharingEntryRow(removeLocation = live.removeLocation, onClick = onClick)
}

/**
 * Wave 3 (Cantiere 8, punto 4; Fase 6A): l'ordine delle sezioni della pagina principale, i titoli come risorse. «Da completare» (solo con passi saltati)
 * sta fra il NAS e «Avanzate»; «Sviluppo» (solo in debug) in fondo. Le prove leggono le testate in pagina e le confrontano con questa lista.
 */
internal object SettingsSections {
  val Order: List<Int> = listOf(
    R.string.settings_section_backup,
    R.string.settings_section_photos,
    R.string.settings_section_appearance,
    R.string.settings_section_privacy,
    R.string.settings_section_family,
    R.string.settings_section_nas,
    R.string.settings_section_advanced,
  )

  /**
   * F10.8 · La riga «Account Pampa» si mostra solo con Pampa Store sul telefono (firmato come l'app). Senza (`NoStore`: i familiari che non lo usano)
   * non c'e': niente rimandi a uno Store che non hanno, nessuna pagina web da aprire (D18, D24), e il tema resta quello dell'app.
   */
  fun showsPampaAccount(state: AccountState): Boolean = state !is AccountState.NoStore
}

/** Un passo saltato dell'onboarding, con un nome che dice cosa c'e' da fare (non solo "passo 10"). */
@Composable
private fun PendingStepRow(step: OnboardingStep, onClick: () -> Unit) {
  val (title, icon) = when (step) {
    OnboardingStep.FOLDERS -> R.string.pending_folders to FluidIcons.FolderOff
    OnboardingStep.BATTERY -> R.string.pending_battery to FluidIcons.BatteryChargingFull
    OnboardingStep.VPN -> R.string.pending_vpn to FluidIcons.VpnKey
    else -> R.string.pending_generic to FluidIcons.Tune
  }
  FluidListRow(
    title = if (title == R.string.pending_generic) stringResource(title, step.number) else stringResource(title),
    // I3: il titolo dice gia' che cosa c'e' da fare; il perche' e' nella pagina del passo. Il segno dice che manca.
    subtitle = NO_SUBTITLE,
    leading = { RowTile(icon, status = GalleryIconStatus.Attention) },
    leadingTile = false,
    onClick = onClick,
  )
}

/**
 * Come si presenta la famiglia in cima alla pagina: il tono dell'ambiente, il glifo e il segno, il valore, chi sei, e la frase solo per gli stati da
 * capire (null quando va tutto bene: giro 1 della fase I, CU-5).
 */
private class FamilyHero(
  val tone: FluidHeroTone,
  val value: @Composable () -> String,
  val title: @Composable () -> String,
  val description: (@Composable () -> String)? = null,
  val status: GalleryIconStatus? = null,
  val icon: ImageVector = FluidIcons.Group,
)

private fun familyHero(state: SettingsUiState): FamilyHero = when {
  state.trust is TrustStatus.NotConfigured -> FamilyHero(
    tone = FluidHeroTone.Secondary,
    value = { stringResource(R.string.hero_none_value) },
    title = { stringResource(R.string.hero_none_title) },
    description = { stringResource(R.string.hero_none_detail) },
  )
  state.trust is TrustStatus.Stale -> FamilyHero(
    tone = FluidHeroTone.Alert,
    value = { deviceCountText(state.deviceCount) },
    title = { stringResource(R.string.hero_stale_title) },
    description = { stringResource(staleDetail(state.trust.reason)) },
    status = GalleryIconStatus.Attention,
  )
  // R7: il Keystore non risponde. Mai l'apertura "tutto a posto" (l'ultimo ramo): niente fiducia finche' non torna.
  state.trust is TrustStatus.KeystoreUnavailable -> FamilyHero(
    tone = FluidHeroTone.Alert,
    value = { stringResource(R.string.hero_keystore_value) },
    title = { stringResource(R.string.hero_keystore_title) },
    description = { stringResource(R.string.hero_keystore_detail) },
    status = GalleryIconStatus.Problem,
  )
  state.trust is TrustStatus.Revoked || state.trust is TrustStatus.Retired || state.trust is TrustStatus.Lost -> FamilyHero(
    tone = FluidHeroTone.Alert,
    value = { stringResource(R.string.hero_inactive_value) },
    title = { stringResource(R.string.hero_inactive_title) },
    description = { stringResource(R.string.hero_inactive_detail) },
    status = GalleryIconStatus.Problem,
  )
  state.trust is TrustStatus.Pending -> FamilyHero(
    tone = FluidHeroTone.Tertiary,
    value = { stringResource(R.string.hero_pending_value) },
    title = { stringResource(R.string.hero_pending_title) },
    description = { stringResource(R.string.hero_pending_detail) },
    // CU-7: l'attesa e' la clessidra, e solo quella (giro 2: il segno comune dell'attesa sulla piastrella della famiglia).
    status = GalleryIconStatus.Waiting,
  )
  state.isAdmin && state.pendingRequests > 0 -> FamilyHero(
    tone = FluidHeroTone.TertiaryToPrimary,
    value = { pluralStringResource(R.plurals.hero_requests_value, state.pendingRequests, state.pendingRequests) },
    title = { stringResource(R.string.hero_requests_title) },
    description = { stringResource(R.string.hero_requests_detail) },
    status = GalleryIconStatus.Attention,
  )
  // Giro 2 (CU-29): l'unico admin e' un rischio vero, e la pagina Famiglia lo dice con «attenzione»: qui lo stesso segno, il perche' dietro la «i».
  state.soleAdmin -> FamilyHero(
    tone = FluidHeroTone.PrimaryToSecondary,
    value = { deviceCountText(state.deviceCount) },
    title = { stringResource(R.string.hero_ok_title_admin) },
    description = { pluralStringResource(R.plurals.family_hero_detail_admin, 1, 1) },
    status = GalleryIconStatus.Attention,
  )
  else -> FamilyHero(
    tone = FluidHeroTone.PrimaryToSecondary,
    value = { deviceCountText(state.deviceCount) },
    title = { stringResource(if (state.isAdmin) R.string.hero_ok_title_admin else R.string.hero_ok_title) },
    status = GalleryIconStatus.Done,
  )
}

private fun staleDetail(reason: StaleReason): Int = when (reason) {
  StaleReason.NOT_REFRESHED -> R.string.stale_not_refreshed
  StaleReason.NEWER_UNVERIFIED -> R.string.stale_newer_unverified
  StaleReason.LISTING_TRUNCATED -> R.string.stale_listing_truncated
  StaleReason.NEEDS_APP_UPDATE -> R.string.stale_needs_update
  StaleReason.EQUIVOCATION -> R.string.stale_equivocation
}

@Composable
private fun deviceCountText(count: Int): String = pluralStringResource(R.plurals.settings_devices_count, count, count)

/**
 * CS-6 (fase H): la riga dice solo cio' che la testata sopra non dice gia'. Il numero dei dispositivi (e "Nessuna famiglia") sta grande nella testata
 * "La tua famiglia": ripeterlo una riga sotto era rumore. Resta il conto delle richieste da approvare, che e' una cosa da fare.
 */
@Composable
private fun devicesSubtitle(state: SettingsUiState): String = when {
  state.pendingRequests > 0 && state.isAdmin ->
    pluralStringResource(R.plurals.settings_devices_pending, state.pendingRequests, state.pendingRequests)
  else -> NO_SUBTITLE
}
