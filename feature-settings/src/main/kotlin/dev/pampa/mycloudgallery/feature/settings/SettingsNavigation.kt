package dev.pampa.mycloudgallery.feature.settings

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import dev.antigravity.fluidengine.ui.navigation.composable
import dev.antigravity.fluidengine.ui.page.FluidBackSwipe
import androidx.navigation.navigation
import dev.pampa.mycloudgallery.core.family.contract.OnboardingStep
import dev.pampa.mycloudgallery.feature.settings.about.AboutRoute
import dev.pampa.mycloudgallery.feature.settings.account.AddressRoute
import dev.pampa.mycloudgallery.feature.settings.account.NasAccountLinks
import dev.pampa.mycloudgallery.feature.settings.account.NasAccountRoute
import dev.pampa.mycloudgallery.feature.settings.account.PasswordRoute
import dev.pampa.mycloudgallery.feature.settings.devices.ApprovalRoute
import dev.pampa.mycloudgallery.feature.settings.devices.DeviceDetailRoute
import dev.pampa.mycloudgallery.feature.settings.devices.DevicesRoute
import dev.pampa.mycloudgallery.feature.settings.family.AdminRecoveryRoute
import dev.pampa.mycloudgallery.feature.settings.family.FamilyLinks
import dev.pampa.mycloudgallery.feature.settings.family.FamilyRejoinRoute
import dev.pampa.mycloudgallery.feature.settings.family.FamilyResetRoute
import dev.pampa.mycloudgallery.feature.settings.family.FamilyRoute
import dev.pampa.mycloudgallery.feature.settings.family.FamilyStateRoute
import dev.pampa.mycloudgallery.feature.settings.family.InviteRoute
import dev.pampa.mycloudgallery.feature.settings.family.KitRoute
import dev.pampa.mycloudgallery.feature.settings.family.StartOverGuideRoute
import dev.pampa.mycloudgallery.feature.settings.network.NetworkRoute
import dev.pampa.mycloudgallery.feature.settings.quality.PreviewQualityRoute
import dev.pampa.mycloudgallery.feature.settings.rules.RulesRoute
import dev.pampa.mycloudgallery.feature.settings.security.BackupNoticeRoute
import dev.pampa.mycloudgallery.feature.settings.security.SecurityRoute
import dev.pampa.mycloudgallery.feature.settings.sharing.SharingRoute
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetSettingsRoute
import dev.pampa.mycloudgallery.feature.settings.appicon.AppIconRoute
import dev.pampa.mycloudgallery.feature.settings.appearance.AppearanceRoute
import dev.pampa.mycloudgallery.feature.settings.ui.SettingsHost
import kotlinx.serialization.Serializable

@Serializable
data object SettingsGraphRoute

@Serializable
data object SettingsHomeRoute

// Le pagine delle Impostazioni (P7). Una rotta per pagina; i nomi degli argomenti (`deviceId`, `requestId`,
// `replace`) sono quelli che i ViewModel leggono dal SavedStateHandle.

@Serializable
data object SettingsDevicesRoute

@Serializable
data class SettingsDeviceRoute(val deviceId: String)

@Serializable
data class SettingsApprovalRoute(val requestId: String)

@Serializable
data object SettingsFamilyRoute

@Serializable
data object SettingsInviteRoute

@Serializable
data object SettingsKitRoute

@Serializable
data class SettingsAdminRecoveryRoute(val replace: Boolean)

@Serializable
data object SettingsFamilyStateRoute

@Serializable
data object SettingsResetRoute

/** "Rientra con un QR nuovo": il dispositivo esce dalla famiglia e torna al benvenuto (verifica funzionale, ON-5). */
@Serializable
data object SettingsRejoinRoute

/** "Ricominciare da zero" dal PC, senza admin ne' kit (verifica funzionale, ON-6). */
@Serializable
data object SettingsStartOverRoute

@Serializable
data object SettingsAccountRoute

@Serializable
data object SettingsPasswordRoute

@Serializable
data object SettingsAddressRoute

@Serializable
data object SettingsNetworkRoute

@Serializable
data object SettingsSecurityRoute

@Serializable
data object SettingsBackupRoute

@Serializable
data object SettingsAboutRoute

/** La qualita' delle anteprime del NAS e le copertine degli album (Fase 4A, P11). */
@Serializable
data object SettingsQualityRoute

/** Le condivisioni: "Rimuovi la posizione" (Fase 5B, P12). */
@Serializable
data object SettingsSharingRoute

/** Il widget "MyCloud Gallery": cosa mostra e ogni quanto cambia (Fase 10, P3). */
@Serializable
data object SettingsWidgetRoute

/** L'icona dell'app: automatica, chiara o scura (I5). */
@Serializable
data object SettingsAppIconRoute

/** Aspetto: tema, nero assoluto, accento, aptica e cursore del vetro (Fase 6A, D-R35-4). */
@Serializable
data object SettingsAppearanceRoute

/** "Quando lavora l'app": preset, tetto dei dati mobili e roaming (verifica funzionale, RE-8). */
@Serializable
data object SettingsRulesRoute

/**
 * Le Impostazioni (P7): Dispositivi (elenco, dettaglio, approvazione, segnala perso), Famiglia (invito, kit di
 * recupero, secondo admin, reset, QR "stato"), Account del NAS (password, indirizzo), Rete e VPN, Sicurezza
 * (blocco app), avviso sul backup esterno e "Da completare".
 *
 * Le uscite verso altre funzioni sono callback di :app, perche' i feature non si conoscono:
 * [openDiagnostics] apre la Diagnostica, [resumeStep] riapre un passo dell'onboarding (i passi saltati,
 * il controllo di WireGuard, la checklist del backup). [developerSection] e' la sezione "Sviluppo" che :app
 * passa **solo in debug** (catalogo dei componenti, stati finti dello scaffold); in release e' null e non
 * esiste.
 *
 * [openBackup] (Fase 5A, D16) porta dalla voce "Backup" alla pagina del backup di feature-backup; null = la voce non c'e'.
 *
 * Ogni pagina vive dentro un [SettingsHost]: i fogli di conferma (perso, reimposta, indirizzo) si aprono
 * anche se :app non ha un host dei pop-up alla radice.
 */
fun NavGraphBuilder.settingsGraph(
  nav: NavController,
  openDiagnostics: () -> Unit,
  resumeStep: (OnboardingStep) -> Unit,
  developerSection: (@Composable () -> Unit)? = null,
  openBackup: (() -> Unit)? = null,
  /** Fase 2 (Blocco 2C): ingresso stabile al Centro Trasferimenti unificato (`TransfersDestination`); null = la voce non c'e'. */
  openTransfers: (() -> Unit)? = null,
  /** Fase 6 (P11): la pagina Ricerca e modelli di feature-search (la scrive `:app`); null = la voce non c'e'. */
  openSearch: (() -> Unit)? = null,
  /** Fase 7 (P9, D33): la pagina dei Nascosti di feature-library (la scrive `:app`); null = la voce "Nascosti" delle Impostazioni non c'e'. */
  openHidden: (() -> Unit)? = null,
  /** Fase 8 (P7, D3): la pagina Impostazioni -> Persone di feature-people (la scrive `:app`); null = la voce "Persone" non c'e'. */
  openPeople: (() -> Unit)? = null,
  /** Fase 9 (P9, D15, D18): la pagina Impostazioni -> Ricordi e notifiche di feature-memories (la scrive `:app`); null = la voce "Ricordi e notifiche" non c'e'. */
  openMemories: (() -> Unit)? = null,
  /** Fase 9 (P4, D24, Q1 (c)): la pagina Impostazioni -> Mappa di feature-map (la scrive `:app`); null = la voce "Mappa" non c'e'. */
  openMap: (() -> Unit)? = null,
  /** Pacchetto U (12/11/2026): la pagina Impostazioni -> Aggiornamenti di feature-update (la scrive `:app`); null = la voce "Aggiornamenti" non c'e'. */
  openUpdates: (() -> Unit)? = null,
  /** Fase 2 (Blocco 2E): la vetrina del widget di `:feature-widget` (Glance/`engine-widget` restano confinati lì). */
  widgetShowcase: (@Composable () -> Unit)? = null,
) {
  val back: () -> Unit = { nav.popBackStack() }
  navigation<SettingsGraphRoute>(startDestination = SettingsHomeRoute) {
    composable<SettingsHomeRoute> {
      SettingsHost {
        // Fase 10 (P5, D13 (4)): da finestra estesa l'elenco sta a sinistra e la pagina scelta a destra; sotto, l'elenco e poi la pagina come prima.
        SettingsPanes(
          list = { twoPane, choose ->
            // Le pagine delle Impostazioni si scelgono nel pannello di destra o si aprono a pagina intera; quelle di altre funzioni (Diagnostica, Backup, Ricerca...) sempre a pagina intera.
            val open: (SettingsPage) -> Unit = { page -> if (twoPane) choose(page) else nav.navigate(page.route) }
            SettingsRoute(
              onBack = back,
              links = SettingsLinks(
                openDevices = { open(SettingsPage.DEVICES) },
                openFamily = { open(SettingsPage.FAMILY) },
                openNasAccount = { open(SettingsPage.ACCOUNT) },
                openNetwork = { open(SettingsPage.NETWORK) },
                openSecurity = { open(SettingsPage.SECURITY) },
                openBackupNotice = { open(SettingsPage.BACKUP_NOTICE) },
                openAbout = { open(SettingsPage.ABOUT) },
                openQuality = { open(SettingsPage.QUALITY) },
                openRules = { open(SettingsPage.RULES) },
                openBackup = openBackup,
                openTransfers = openTransfers,
                openSharing = { open(SettingsPage.SHARING) },
                openSearch = openSearch,
                openHidden = openHidden,
                openPeople = openPeople,
                openMemories = openMemories,
                openMap = openMap,
                openWidget = { open(SettingsPage.WIDGET) },
                openAppIcon = { open(SettingsPage.APP_ICON) },
                openUpdates = openUpdates,
                openAppearance = { open(SettingsPage.APPEARANCE) },
              ),
              openDiagnostics = openDiagnostics,
              resumeStep = resumeStep,
              developerSection = developerSection,
            )
          },
          detail = { page, close -> SettingsPaneHost(page = page, close = close, resumeStep = resumeStep, widgetShowcase = widgetShowcase, openDiagnostics = openDiagnostics) },
        )
      }
    }
    settingsPages(nav = nav, back = back, resumeStep = resumeStep, widgetShowcase = widgetShowcase, openDiagnostics = openDiagnostics)
  }
}

/**
 * Le pagine delle Impostazioni (tutte tranne l'elenco), registrate in una navigazione: quella dell'app (a pagina intera) o quella del pannello di destra delle Impostazioni a due pannelli ([SettingsPaneHost]):
 * ogni pagina e' la stessa nei due posti. [back] e' l'"Indietro" della pagina nella navigazione che la ospita.
 *
 * Fluid Engine 3.0: sono pagine Fluid (`composable` dell'engine) in tutti e due i posti, quindi i due host sono `FluidNavHost`. [backSwipe] e' da dove si
 * tira indietro una pagina col dito: da qualunque punto a pagina intera, solo dal bordo del pannello nel pannello di destra.
 * [openDiagnostics] (Wave B, R38) e' la riga «Segnala un problema» di Informazioni: apre la Diagnostica, dove vive il foglio di `engine-feedback`; null = la riga non c'e'.
 */
internal fun NavGraphBuilder.settingsPages(
  nav: NavController,
  back: () -> Unit,
  resumeStep: (OnboardingStep) -> Unit,
  backSwipe: FluidBackSwipe = FluidBackSwipe.Anywhere,
  widgetShowcase: (@Composable () -> Unit)? = null,
  openDiagnostics: (() -> Unit)? = null,
) {
  // --- Dispositivi ---
  composable<SettingsDevicesRoute>(backSwipe = backSwipe) {
    SettingsHost {
      DevicesRoute(
        onBack = back,
        openRequest = { nav.navigate(SettingsApprovalRoute(it)) },
        openDevice = { nav.navigate(SettingsDeviceRoute(it)) },
      )
    }
  }
  composable<SettingsDeviceRoute>(backSwipe = backSwipe) { SettingsHost { DeviceDetailRoute(onBack = back) } }
  composable<SettingsApprovalRoute>(backSwipe = backSwipe) { SettingsHost { ApprovalRoute(onBack = back) } }

  // --- Famiglia ---
  composable<SettingsFamilyRoute>(backSwipe = backSwipe) {
    SettingsHost {
      FamilyRoute(
        links = FamilyLinks(
          onBack = back,
          openInvite = { nav.navigate(SettingsInviteRoute) },
          openRecoveryKit = { nav.navigate(SettingsKitRoute) },
          openFamilyState = { nav.navigate(SettingsFamilyStateRoute) },
          openSecondAdmin = { nav.navigate(SettingsAdminRecoveryRoute(replace = false)) },
          openReplaceAdmin = { nav.navigate(SettingsAdminRecoveryRoute(replace = true)) },
          openReset = { nav.navigate(SettingsResetRoute) },
          openRejoin = { nav.navigate(SettingsRejoinRoute) },
          openStartOverGuide = { nav.navigate(SettingsStartOverRoute) },
        ),
      )
    }
  }
  composable<SettingsInviteRoute>(backSwipe = backSwipe) { SettingsHost { InviteRoute(onBack = back) } }
  composable<SettingsKitRoute>(backSwipe = backSwipe) {
    SettingsHost {
      KitRoute(
        onBack = back,
        onSecondAdmin = { nav.navigate(SettingsAdminRecoveryRoute(replace = false)) },
        onReplaceAdmin = { nav.navigate(SettingsAdminRecoveryRoute(replace = true)) },
      )
    }
  }
  composable<SettingsAdminRecoveryRoute>(backSwipe = backSwipe) {
    SettingsHost { AdminRecoveryRoute(onBack = back, openStartOverGuide = { nav.navigate(SettingsStartOverRoute) }) }
  }
  composable<SettingsRejoinRoute>(backSwipe = backSwipe) { SettingsHost { FamilyRejoinRoute(onBack = back) } }
  composable<SettingsStartOverRoute>(backSwipe = backSwipe) { SettingsHost { StartOverGuideRoute(onBack = back) } }
  composable<SettingsFamilyStateRoute>(backSwipe = backSwipe) { SettingsHost { FamilyStateRoute(onBack = back) } }
  composable<SettingsResetRoute>(backSwipe = backSwipe) {
    SettingsHost { FamilyResetRoute(onBack = back, onInvite = { nav.navigate(SettingsInviteRoute) }) }
  }

  // --- Account del NAS ---
  composable<SettingsAccountRoute>(backSwipe = backSwipe) {
    SettingsHost {
      NasAccountRoute(
        links = NasAccountLinks(
          onBack = back,
          openPassword = { nav.navigate(SettingsPasswordRoute) },
          openAddress = { nav.navigate(SettingsAddressRoute) },
        ),
      )
    }
  }
  composable<SettingsPasswordRoute>(backSwipe = backSwipe) { SettingsHost { PasswordRoute(onBack = back) } }
  composable<SettingsAddressRoute>(backSwipe = backSwipe) { SettingsHost { AddressRoute(onBack = back) } }

  // --- Rete, sicurezza, backup ---
  composable<SettingsNetworkRoute>(backSwipe = backSwipe) {
    SettingsHost { NetworkRoute(onBack = back, configureVpn = { resumeStep(OnboardingStep.VPN) }) }
  }
  composable<SettingsSecurityRoute>(backSwipe = backSwipe) {
    SettingsHost { SecurityRoute(onBack = back, openBackupNotice = { nav.navigate(SettingsBackupRoute) }) }
  }
  composable<SettingsBackupRoute>(backSwipe = backSwipe) {
    SettingsHost {
      BackupNoticeRoute(onBack = back, onReviewChecklist = { resumeStep(OnboardingStep.SECURITY_NOTICE) })
    }
  }

  // --- Anteprime del NAS (Fase 4A) ---
  composable<SettingsQualityRoute>(backSwipe = backSwipe) { SettingsHost { PreviewQualityRoute(onBack = back) } }

  // --- Quando lavora l'app (verifica funzionale, RE-8) ---
  composable<SettingsRulesRoute>(backSwipe = backSwipe) { SettingsHost { RulesRoute(onBack = back) } }

  // --- Condivisioni senza posizione (Fase 5B) ---
  composable<SettingsSharingRoute>(backSwipe = backSwipe) { SettingsHost { SharingRoute(onBack = back) } }
  composable<SettingsWidgetRoute>(backSwipe = backSwipe) { SettingsHost { WidgetSettingsRoute(onBack = back, widgetShowcase = widgetShowcase) } }
  composable<SettingsAppIconRoute>(backSwipe = backSwipe) { SettingsHost { AppIconRoute(onBack = back) } }
  composable<SettingsAppearanceRoute>(backSwipe = backSwipe) { SettingsHost { AppearanceRoute(onBack = back) } }

  // --- Informazioni e licenze ---
  composable<SettingsAboutRoute>(backSwipe = backSwipe) { SettingsHost { AboutRoute(onBack = back, onReportProblem = openDiagnostics) } }
}
