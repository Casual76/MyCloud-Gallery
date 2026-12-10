package dev.pampa.mycloudgallery.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.CloudOff
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.Key
import dev.antigravity.fluidengine.ui.fluid.icons.Language
import dev.pampa.mycloudgallery.core.designsystem.icons.Block
import dev.pampa.mycloudgallery.core.designsystem.icons.GppMaybe
import dev.pampa.mycloudgallery.core.designsystem.icons.SignalWifiOff
import dev.pampa.mycloudgallery.core.designsystem.icons.VpnKeyOff
import dev.pampa.mycloudgallery.core.designsystem.icons.VpnLock
import dev.pampa.mycloudgallery.feature.library.library.LibraryNetworkAction
import dev.pampa.mycloudgallery.feature.library.library.LibraryNetworkSeverity
import dev.pampa.mycloudgallery.feature.library.library.LibraryNetworkStatus
import dev.pampa.mycloudgallery.status.GlobalStatus
import dev.pampa.mycloudgallery.status.StatusAction

// B2 della beta (lista dell'utente del 31/10): nella Libreria la rete non e' piu' una voce in fondo alla griglia ma uno degli stati
// della nuvola in alto a destra. La Libreria non vede `GlobalStatus` (sta in :app): qui l'indicatore globale diventa il suo dato,
// `LibraryNetworkStatus`, con le stesse frasi, gli stessi glifi e le stesse uscite della voce della rete (`NetworkStatusEntry` di
// `MainScaffold`, che resta in cima alle Raccolte e a Cerca).

/**
 * Quanto pesa uno stato della rete sulla nuvola: a posto (non dice niente), il NAS che si sveglia (un lavoro), senza rete (la nuvola
 * barrata), da guardare (rete non riconosciuta, VPN spenta, roaming con le attivita' ferme, NAS non raggiungibile), serve l'utente (la
 * password, la rete locale negata da Android). Esaustiva: uno stato nuovo non compila finche' non ha il suo peso.
 */
fun libraryNetworkSeverity(status: GlobalStatus): LibraryNetworkSeverity = when (status) {
  GlobalStatus.HOME_CONNECTED, GlobalStatus.HOME_IDLE, GlobalStatus.AWAY_VPN_WIFI, GlobalStatus.AWAY_VPN_MOBILE -> LibraryNetworkSeverity.Fine
  GlobalStatus.WAKING_NAS -> LibraryNetworkSeverity.Working
  GlobalStatus.OFFLINE -> LibraryNetworkSeverity.Offline
  GlobalStatus.ROAMING, GlobalStatus.VPN_OFF, GlobalStatus.UNTRUSTED, GlobalStatus.FOREIGN_VPN, GlobalStatus.NAS_UNREACHABLE -> LibraryNetworkSeverity.Attention
  GlobalStatus.LOCAL_NETWORK_BLOCKED, GlobalStatus.NEEDS_PASSWORD -> LibraryNetworkSeverity.Alarm
}

/** L'uscita del tasto sotto un problema della rete: quella che il tocco sull'indicatore apre ([GlobalStatus.action]). */
fun libraryNetworkAction(status: GlobalStatus): LibraryNetworkAction = when (status.action) {
  StatusAction.OPEN_DIAGNOSTICS -> LibraryNetworkAction.DIAGNOSTICS
  StatusAction.OPEN_WIREGUARD -> LibraryNetworkAction.WIREGUARD
  StatusAction.ENTER_PASSWORD -> LibraryNetworkAction.PASSWORD
}

/** Il glifo di uno stato della rete: gli stessi della voce della rete (`NetworkStatusEntry`). Null mentre il NAS si sveglia. */
fun libraryNetworkGlyph(status: GlobalStatus): ImageVector? = when (status) {
  GlobalStatus.HOME_CONNECTED -> FluidIcons.Filled.CheckCircle
  GlobalStatus.HOME_IDLE -> FluidIcons.Home
  GlobalStatus.AWAY_VPN_WIFI, GlobalStatus.AWAY_VPN_MOBILE, GlobalStatus.FOREIGN_VPN -> FluidIcons.VpnLock
  GlobalStatus.ROAMING -> FluidIcons.Language
  GlobalStatus.VPN_OFF -> FluidIcons.VpnKeyOff
  GlobalStatus.UNTRUSTED -> FluidIcons.GppMaybe
  GlobalStatus.WAKING_NAS -> null
  GlobalStatus.NAS_UNREACHABLE -> FluidIcons.CloudOff
  GlobalStatus.LOCAL_NETWORK_BLOCKED -> FluidIcons.Block
  GlobalStatus.NEEDS_PASSWORD -> FluidIcons.Key
  GlobalStatus.OFFLINE -> FluidIcons.SignalWifiOff
}

/**
 * Lo stato della rete per la nuvola della Libreria: la frase dell'indicatore divisa al punto come nella voce della rete ("Rete non
 * riconosciuta" e, sotto, "Nessuna connessione al NAS"), la frase intera per TalkBack, il peso, il glifo e l'uscita.
 */
@Composable
fun libraryNetworkOf(status: GlobalStatus): LibraryNetworkStatus {
  val sentence = stringResource(status.label)
  return remember(status, sentence) {
    val head = sentence.substringBefore(SENTENCE_SEPARATOR).trim()
    val rest = sentence.substringAfter(SENTENCE_SEPARATOR, missingDelimiterValue = "").trim().ifEmpty { null }
    LibraryNetworkStatus(
      severity = libraryNetworkSeverity(status),
      label = head,
      detail = rest?.replaceFirstChar { it.titlecase() },
      glyph = libraryNetworkGlyph(status),
      action = libraryNetworkAction(status),
      description = sentence,
    )
  }
}

/** Il punto in mezzo delle frasi dell'indicatore globale: prima la cosa, poi la conseguenza (come in `MainScaffold`). */
private const val SENTENCE_SEPARATOR = " · "
