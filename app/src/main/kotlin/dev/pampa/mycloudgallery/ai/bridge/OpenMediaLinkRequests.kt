package dev.pampa.mycloudgallery.ai.bridge

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.pampa.mycloudgallery.core.model.MediaId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// L'INDIRIZZO DI UN MEDIA, DENTRO L'APP (Fase 5B R35; lo stesso schema del tocco sul widget, `OpenWidgetRequests`). `MainActivity` riconosce
// `ACTION_VIEW` con `mycloudgallery://media/<uuid>` mentre ripulisce l'intent (`MainActivity.entryOf`) e lo trasforma in questo evento interno,
// **che porta solo l'id** gia' validato da `MediaLinkUri.parse`: nessun extra, nessun dato, nessuna categoria. Resta in attesa finche' l'app non e'
// sbloccata; lo serve chi sta **sotto** il blocco app ([ServeOpenMediaLinkRequests], dentro `AppLockGate`) e **solo la finestra principale**
// (`ServesEntryRequests`). Se aprire il viewer lo decide `MediaLinkEffect`, sulla Libreria visibile adesso e con il filtro finale dei Nascosti.

/**
 * L'indirizzo di un media in attesa di essere servito. Uno per processo, costruito da Hilt. Una richiesta nuova **sostituisce** quella ancora in
 * attesa (conta l'ultima: due indirizzi prima dello sblocco non aprono due viewer).
 */
@Singleton
class OpenMediaLinkRequests @Inject constructor() {
  private val pendingFlow = MutableStateFlow<MediaId?>(null)

  /** L'indirizzo che nessuno ha ancora servito, o null. */
  val pending: StateFlow<MediaId?> = pendingFlow

  /** Un indirizzo arrivato da fuori: [id] e' gia' validato da `MediaLinkUri.parse`. */
  fun post(id: MediaId) {
    pendingFlow.value = id
  }

  /** Lo serve chi e' sotto il blocco app: vero **una volta sola** per [id] (falso se non era quello in attesa o se l'ha gia' preso un altro). */
  fun consume(id: MediaId): Boolean = pendingFlow.compareAndSet(id, null)

  /** Dimentica la richiesta in attesa (azzeramento dell'app). */
  fun clear() {
    pendingFlow.value = null
  }
}

/**
 * Serve l'indirizzo di un media **dopo il blocco app**: va messo dentro il contenuto di `AppLockGate` (che non e' in composizione finche' l'app e'
 * bloccata) e dentro `ServesEntryRequests` (con due finestre lo serve la principale). [onOpen] parte quando l'app e' sbloccata e c'e' un indirizzo,
 * una volta per indirizzo.
 */
@Composable
fun ServeOpenMediaLinkRequests(requests: OpenMediaLinkRequests, onOpen: (MediaId) -> Unit) {
  val pending by requests.pending.collectAsState()
  LaunchedEffect(pending) {
    val id = pending ?: return@LaunchedEffect
    if (requests.consume(id)) onOpen(id)
  }
}
