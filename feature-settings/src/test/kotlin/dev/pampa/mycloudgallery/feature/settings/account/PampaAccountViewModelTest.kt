package dev.pampa.mycloudgallery.feature.settings.account

import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.account.AccountState
import dev.pampa.mycloudgallery.feature.settings.support.MainDispatcherRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/**
 * La riga «Account Pampa» (Fase 6A, F10.8): lo stato viene dallo Store e si rilegge quando la pagina compare; uno Store che non risponde non rompe
 * niente (resta lo stato di prima, di serie `NoStore`: la riga non c'e').
 */
class PampaAccountViewModelTest {

  @get:Rule
  val main = MainDispatcherRule()

  private class FakePort(initial: AccountState, private val fails: Boolean = false) : PampaAccountPort {
    val flow = MutableStateFlow(initial)
    var refreshes = 0
    override val state: StateFlow<AccountState> = flow

    override suspend fun refresh() {
      refreshes++
      if (fails) error("lo Store non risponde")
    }
  }

  @Test
  fun allAperturaRileggeLoStore_eSegueLoStato() {
    val port = FakePort(AccountState.NoStore)
    val viewModel = PampaAccountViewModel(port)
    assertThat(port.refreshes).isEqualTo(1)
    assertThat(viewModel.state.value).isEqualTo(AccountState.NoStore)
    port.flow.value = AccountState.SignedOut
    assertThat(viewModel.state.value).isEqualTo(AccountState.SignedOut)
  }

  @Test
  fun unoStoreCheNonRispondeNonRompeNiente() {
    val port = FakePort(AccountState.NoStore, fails = true)
    val viewModel = PampaAccountViewModel(port)
    assertThat(port.refreshes).isEqualTo(1)
    assertThat(viewModel.state.value).isEqualTo(AccountState.NoStore)
  }
}
