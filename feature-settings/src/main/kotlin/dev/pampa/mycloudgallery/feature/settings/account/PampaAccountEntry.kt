package dev.pampa.mycloudgallery.feature.settings.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.PampaAccount
import dev.antigravity.fluidengine.account.ui.PampaAccountAction
import dev.antigravity.fluidengine.account.ui.openPampaAccountAction
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// L'ACCOUNT PAMPA NELLE IMPOSTAZIONI (Fase 6A, D-R35-4, F10.8). Per la galleria l'account serve a una cosa sola: il tema comune di Pampa Store
// (`dev.pampa.mycloudgallery` e' in `AppPolicy` con `emptyMap()` e `Places.NEVER`: niente sincronizzazione nel cloud, niente luoghi). La riga sta nella
// sezione «Aspetto» e c'e' solo con lo Store sul telefono (`SettingsSections.showsPampaAccount`): i familiari senza Store non la vedono, e l'app resta
// indipendente (ripiego `NoStore`). `engine-account` non usa mai la rete: parla solo con lo Store firmato come l'app.

/** L'Account Pampa visto dalle Impostazioni, dietro un'interfaccia: le prove passano uno stato loro e non toccano lo Store vero. */
interface PampaAccountPort {

  /** Lo stato dell'account (`NoStore`, `StoreTooOld`, `SignedOut`, `SignedIn`), che segue gli avvisi e le installazioni dello Store. */
  val state: StateFlow<AccountState>

  /** Rilegge dallo Store (una chiamata locale al provider firmato). */
  suspend fun refresh()
}

/** [PampaAccountPort] sopra `engine-account` (`PampaAccount`, un cliente per processo). */
internal class EnginePampaAccountPort(private val context: Context) : PampaAccountPort {

  override val state: StateFlow<AccountState> get() = PampaAccount.state(context)

  override suspend fun refresh() {
    PampaAccount.refresh(context)
  }
}

/**
 * Lo stato della riga «Account Pampa». Si rilegge quando la pagina compare (come la riga collegata dell'engine): un accesso fatto nello Store mentre
 * l'app era aperta si vede subito. Un errore dello Store lascia lo stato di prima (per `engine-account` una risposta strana e' «non disponibile»).
 */
@HiltViewModel
class PampaAccountViewModel @Inject constructor(private val port: PampaAccountPort) : ViewModel() {

  val state: StateFlow<AccountState> = port.state

  init {
    viewModelScope.launch {
      try {
        port.refresh()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Lo Store non ha risposto: resta lo stato di prima (di serie `NoStore`, cioe' la riga non c'e').
      }
    }
  }
}

/**
 * Cosa fa un tocco sulla riga: lo Store sulla pagina giusta (accesso, account, aggiornamento). **Mai il browser**: senza Store la riga non c'e', e anche
 * se un tocco arrivasse con [PampaAccountAction.DOWNLOAD_STORE] la pagina web non si apre (`downloadPage = null`, D18 e D24). Se niente sul telefono sa
 * aprire lo Store, il tocco non fa niente (mai un crash).
 */
fun openPampaAccount(context: Context, action: PampaAccountAction): Boolean = openPampaAccountAction(context, action, downloadPage = null)

/** L'adattatore che le Impostazioni legano da sole: nessuna riga in `:app`. */
@Module
@InstallIn(SingletonComponent::class)
object PampaAccountModule {

  @Provides
  fun pampaAccountPort(@ApplicationContext context: Context): PampaAccountPort = EnginePampaAccountPort(context)
}
