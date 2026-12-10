package dev.pampa.mycloudgallery.core.designsystem.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.foundation.SyncStatus
import dev.antigravity.fluidengine.ui.fluid.FluidConnectionCapsule
import dev.antigravity.fluidengine.ui.fluid.FluidConnectionLabels
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidConnectionLabels
import dev.antigravity.fluidengine.ui.fluid.currentGlassBackdrop
import dev.pampa.mycloudgallery.core.designsystem.R

// Wave 3 (Cantiere 8, la pulizia del «cruscotto tecnico»): lo stato della connessione nelle Raccolte non e' piu' una riga fissa in cima
// all'elenco ma la capsula della rete dell'engine (`FluidConnectionCapsule`, F8.20), che galleggia sul contenuto solo quando qualcosa
// manca e sparisce quando e' tutto collegato. Qui la galleria le da' il suo significato (il NAS, non un server di sincronizzazione) e le
// sue parole; le fasi, i tempi, il vetro, TalkBack e il pannello sono quelli dell'engine.

/**
 * Lo stato della connessione al NAS come lo dice la capsula ([GalleryConnectionCapsule]). Lo costruisce chi conosce la rete e il NAS (`:app`,
 * dallo stato globale): il design system non sa cosa sia una VPN.
 *
 * Mai un nome di file, di cartella o di condivisione: [label] e [detail] sono frasi fisse dell'app.
 *
 * @param connected tutto collegato (in casa col NAS, o fuori con la VPN, o la sessione a riposo che si riapre da sola): la capsula non c'e'.
 *   Quando torna vero dopo un'assenza dice per un momento «NAS collegato» (e «riprendo il backup» se [pending] > 0), poi sparisce.
 * @param offline nessuna rete: la capsula dice «Offline». Conta solo se non e' [connected].
 * @param label con la rete ma senza il NAS, la frase breve («NAS non raggiungibile», «VPN spenta»); null = «Il NAS non è raggiungibile».
 * @param detail la spiegazione nel pannello che si apre toccando la capsula; null = quella di serie.
 * @param pending quanti elementi aspettano il backup («Offline · 3 in attesa di backup»); 0 = non si dice.
 * @param lastConnectedEpochMillis l'ultimo collegamento riuscito al NAS, per il pannello; null = «non disponibile».
 */
@Immutable
data class GalleryConnection(
  val connected: Boolean,
  val offline: Boolean = false,
  val label: String? = null,
  val detail: String? = null,
  val pending: Int = 0,
  val lastConnectedEpochMillis: Long? = null,
) {
  companion object {
    /** Tutto collegato: la capsula non c'e'. */
    val Connected: GalleryConnection = GalleryConnection(connected = true)

    /** Nessuna rete. */
    val Offline: GalleryConnection = GalleryConnection(connected = false, offline = true)
  }
}

/**
 * Gli ingressi della capsula dell'engine per [connection]: «in linea» e' il NAS collegato; senza il NAS ma con una rete la capsula sta nella
 * fase «senza internet» con la frase della galleria; senza rete, «Offline». Pura.
 */
internal data class GalleryConnectionInputs(val online: Boolean, val network: Boolean, val status: SyncStatus)

internal fun GalleryConnection.capsuleInputs(): GalleryConnectionInputs = GalleryConnectionInputs(
  online = connected,
  network = connected || !offline,
  status = SyncStatus(pending = pending.coerceAtLeast(0), lastSuccessfulSyncEpochMillis = lastConnectedEpochMillis),
)

/**
 * La capsula della connessione (Wave 3): la `FluidConnectionCapsule` dell'engine con le parole della galleria. **Nascosta quando e' tutto
 * collegato** ([GalleryConnection.connected]); senza rete «Offline», con la rete ma senza il NAS la frase di [GalleryConnection.label]; al
 * ritorno «NAS collegato» per un momento e via. Toccata apre il pannello con l'ultimo collegamento, cio' che aspetta il backup e, se c'e'
 * [onRetry], «Riprova».
 *
 * Va nell'`overlay` di una `FluidScreen` (il vetro rifrange la pagina, [backdrop]); posata altrove e' piena. Bersaglio da 44 dp, regione viva
 * educata per TalkBack (l'engine), testo su una riga coi puntini (al 200% si accorcia, non si taglia).
 */
@Composable
fun GalleryConnectionCapsule(
  connection: GalleryConnection,
  modifier: Modifier = Modifier,
  backdrop: GlassBackdropState = currentGlassBackdrop(),
  onRetry: (suspend () -> Unit)? = null,
) {
  val labels = rememberGalleryConnectionLabels(connection)
  val inputs = connection.capsuleInputs()
  CompositionLocalProvider(LocalFluidConnectionLabels provides labels) {
    FluidConnectionCapsule(
      online = inputs.online,
      status = inputs.status,
      modifier = modifier,
      connected = inputs.network,
      onSyncNow = onRetry,
      backdrop = backdrop,
    )
  }
}

/** Le parole della capsula e del pannello per la galleria: quelle dell'engine (in italiano, D-R35-7) con il NAS al posto della sincronizzazione. */
@Composable
private fun rememberGalleryConnectionLabels(connection: GalleryConnection): FluidConnectionLabels {
  val base = LocalFluidConnectionLabels.current
  val resources = LocalContext.current.resources
  val unreachable = stringResource(R.string.connection_panel_unreachable)
  val label = connection.label ?: unreachable
  val detail = connection.detail ?: stringResource(R.string.connection_unreachable_detail)
  val backOnline = stringResource(R.string.connection_back_online)
  val resuming = stringResource(R.string.connection_resuming)
  val panelOnline = stringResource(R.string.connection_panel_online)
  val last = stringResource(R.string.connection_last)
  val lastUnknown = stringResource(R.string.connection_last_unknown)
  val waiting = stringResource(R.string.connection_waiting)
  val nothing = stringResource(R.string.connection_nothing_waiting)
  val offlineDetail = stringResource(R.string.connection_offline_detail)
  val onlineDetail = stringResource(R.string.connection_online_detail)
  val retry = stringResource(R.string.connection_retry)
  val retrying = stringResource(R.string.connection_retrying)
  val retryDone = stringResource(R.string.connection_retry_done)
  val retryFailed = stringResource(R.string.connection_retry_failed)
  return remember(base, resources, label, detail, backOnline, resuming, panelOnline, last, lastUnknown, waiting, nothing, offlineDetail, onlineDetail, retry, retrying, retryDone, retryFailed) {
    base.copy(
      noInternet = label,
      backOnline = backOnline,
      syncing = resuming,
      pending = { n -> resources.getString(R.string.connection_pending, n) },
      panelNoInternet = label,
      panelOnline = panelOnline,
      lastSync = last,
      lastSyncNever = lastUnknown,
      waiting = waiting,
      nothingWaiting = nothing,
      changes = { n -> resources.getQuantityString(R.plurals.connection_items, n, n) },
      offlineDetail = offlineDetail,
      noInternetDetail = detail,
      onlineDetail = onlineDetail,
      syncNow = retry,
      syncingNow = retrying,
      synced2 = retryDone,
      syncFailed = retryFailed,
    )
  }
}
