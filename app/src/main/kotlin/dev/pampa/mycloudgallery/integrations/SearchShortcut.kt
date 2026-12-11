package dev.pampa.mycloudgallery.integrations

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.feature.library.library.LibraryTabState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Cantiere 7 (Wave 2D): la scorciatoia dinamica «Cerca foto» (tenendo premuta l'icona dell'app, o fissata sulla schermata home): apre MyCloud Gallery su
// Cerca. **Nessun componente nuovo**: e' una scorciatoia dinamica (`ShortcutManagerCompat.pushDynamicShortcut`) con un intento **esplicito** sulla
// `MainActivity` (gia' esportata, il launcher) e un'azione fissa, senza dati ne' extra. La `MainActivity` riconosce l'azione **per uguaglianza esatta**
// mentre ripulisce l'intento (come i Ricordi e il widget) e la trasforma in un evento interno ([SearchShortcutRequests]) servito **dopo il blocco app**.
// Un'altra app che manda la stessa azione ottiene al piu' questo: Cerca, dietro il blocco.

object SearchShortcut {
  /** L'id della scorciatoia (uno solo: pubblicarla di nuovo la aggiorna). */
  const val ID: String = "mcg-search-photos"

  /** L'azione che la `MainActivity` riconosce (sola azione: nessun extra, nessun dato). */
  const val ACTION_SEARCH_PHOTOS: String = "dev.pampa.mycloudgallery.action.SEARCH_PHOTOS"

  /** Il nome della classe della `MainActivity` (l'intento e' esplicito sul nostro pacchetto). */
  private const val MAIN_ACTIVITY: String = "dev.pampa.mycloudgallery.MainActivity"

  /** L'intento della scorciatoia: esplicito, solo l'azione. */
  fun intent(context: Context): Intent = Intent(ACTION_SEARCH_PHOTOS).setClassName(context.packageName, MAIN_ACTIVITY)

  /** La scorciatoia, con le frasi dell'app e l'icona dell'app. */
  fun info(context: Context): ShortcutInfoCompat = ShortcutInfoCompat.Builder(context, ID)
    .setShortLabel(context.getString(R.string.integrations_shortcut_search_short))
    .setLongLabel(context.getString(R.string.integrations_shortcut_search_long))
    .setDisabledMessage(context.getString(R.string.integrations_shortcut_search_disabled))
    .setIcon(IconCompat.createWithResource(context, context.applicationInfo.icon.takeIf { it != 0 } ?: R.mipmap.ic_launcher))
    .setIntent(intent(context))
    .build()

  /** Pubblica (o aggiorna) la scorciatoia. Una chiamata al sistema: mai sul thread principale all'avvio. Falso se il sistema la rifiuta (limiti, launcher). */
  fun publish(context: Context): Boolean = try {
    ShortcutManagerCompat.pushDynamicShortcut(context.applicationContext, info(context.applicationContext))
    true
  } catch (_: RuntimeException) {
    false
  }

  /** Toglie la scorciatoia. */
  fun remove(context: Context) {
    runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context.applicationContext, listOf(ID)) }
  }

  /** Per `MainActivity.entryOf`: vero se l'intento in arrivo e' quello della scorciatoia (solo l'azione, per uguaglianza esatta). */
  fun isSearchRequest(incoming: Intent?): Boolean = incoming?.action == ACTION_SEARCH_PHOTOS
}

/**
 * **Il tocco sulla scorciatoia** «Cerca foto»: la `MainActivity` riconosce [SearchShortcut.ACTION_SEARCH_PHOTOS] mentre ripulisce l'intento e lo trasforma in
 * questo evento interno, senza portare niente. Resta in attesa finche' l'app non e' sbloccata: lo serve solo chi sta sotto il blocco app
 * ([ServeSearchShortcutRequests], dentro `AppLockGate`), che apre Cerca. Uno per processo.
 */
@Singleton
class SearchShortcutRequests @Inject constructor() {
  private val pendingFlow = MutableStateFlow(false)

  /** C'e' una richiesta che nessuno ha ancora servito. */
  val pending: StateFlow<Boolean> = pendingFlow

  /** Una richiesta di aprire Cerca. Piu' richieste prima di essere servite sono una sola. */
  fun request() {
    pendingFlow.value = true
  }

  /** La serve chi e' sotto il blocco app: vero una volta sola per richiesta. */
  fun take(): Boolean = pendingFlow.compareAndSet(true, false)
}

/** La richiesta della scorciatoia per le schermate (Hilt): la stessa, unica per processo. */
@HiltViewModel
class SearchShortcutHostViewModel @Inject constructor(val requests: SearchShortcutRequests) : ViewModel()

/**
 * Il primo passo del tocco sulla scorciatoia, sopra la navigazione (sotto il blocco app, solo nella finestra principale): finche' c'e' una richiesta,
 * chiude il viewer e torna alla schermata principale ([toMain]), **senza** consumarla. La consuma la schermata principale ([ServeSearchShortcutRequests]),
 * che apre Cerca: cosi' funziona anche con un'altra pagina sopra (Impostazioni, un album).
 */
@Composable
fun SearchShortcutToMainEffect(requests: SearchShortcutRequests, closeViewer: () -> Unit, toMain: () -> Unit) {
  val pending by requests.pending.collectAsState()
  LaunchedEffect(pending) {
    if (pending) {
      closeViewer()
      toMain()
    }
  }
}

/** Serve la richiesta di aprire Cerca **dopo il blocco app**: va messo dentro il contenuto di `AppLockGate`; [onOpen] parte una volta per richiesta. */
@Composable
fun ServeSearchShortcutRequests(requests: SearchShortcutRequests, library: LibraryTabState, onOpen: () -> Unit) {
  val pending by requests.pending.collectAsState()
  LaunchedEffect(pending) {
    if (pending && requests.take()) {
      library.commands.dismissSelectionSheet()
      library.grid.stopSelecting()
      onOpen()
    }
  }
}
