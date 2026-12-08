package dev.pampa.mycloudgallery.work

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.NetworkState
import dev.pampa.mycloudgallery.core.rules.NetworkTransport
import dev.pampa.mycloudgallery.core.rules.PowerState
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.RuleEvaluator
import dev.pampa.mycloudgallery.core.rules.SystemState
import dev.pampa.mycloudgallery.core.rules.SystemStateProvider
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.rules.WorkRequest
import dev.pampa.mycloudgallery.core.rules.run.StageRules
import dev.pampa.mycloudgallery.core.rules.settings.QuickPhotoProtection
import dev.pampa.mycloudgallery.core.rules.settings.RuleSettings
import dev.pampa.mycloudgallery.core.rules.settings.quickPhotosRuleSet
import dev.pampa.mycloudgallery.core.rules.traffic.BillingCycle
import dev.pampa.mycloudgallery.core.rules.traffic.CycleUsage
import java.time.LocalDateTime
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * **A4 (audit 1, regola approvata da Alessio)**: il risparmio energetico ferma il backup **a batteria**; in carica e sul Wi-Fi di casa non lo ferma
 * (le altre regole valgono come sempre).
 */
class BackupPowerSaverTest {

  private fun state(pluggedIn: Boolean, home: Boolean = true, powerSaver: Boolean = true, transport: NetworkTransport = NetworkTransport.WIFI) = SystemState(
    now = LocalDateTime.of(2026, 12, 8, 14, 0),
    power = PowerState(pluggedIn = pluggedIn, levelPercent = 80, powerSaveMode = powerSaver),
    network = NetworkState(transport = transport, isHome = home),
    nasReachable = true,
  )

  private class FixedState(var value: SystemState) : SystemStateProvider {
    override fun current(): SystemState = value

    override fun observe(): Flow<SystemState> = flowOf(value)
  }

  private val usage = CycleUsage(BillingCycle(YearMonth.of(2026, 12)))

  @Test
  fun ilRisparmioEnergeticoNonContaSoloInCaricaSulWifiDiCasa() {
    assertThat(SmartPowerSaver.ignoresPowerSaver(state(pluggedIn = true))).isTrue()
    assertThat(SmartPowerSaver.ignoresPowerSaver(state(pluggedIn = false))).isFalse()
    assertThat(SmartPowerSaver.ignoresPowerSaver(state(pluggedIn = true, home = false))).isFalse()
    assertThat(SmartPowerSaver.ignoresPowerSaver(state(pluggedIn = true, transport = NetworkTransport.CELLULAR))).isFalse()
    assertThat(SmartPowerSaver.withoutPowerSaver(state(pluggedIn = true)).power.powerSaveMode).isFalse()
    assertThat(SmartPowerSaver.blockedByPowerSaver(RuleDecision.Wait(WaitReason.PowerSaver))).isTrue()
    assertThat(SmartPowerSaver.blockedByPowerSaver(RuleDecision.Stop(WaitReason.NeedsPower, listOf(WaitReason.PowerSaver)))).isTrue()
    assertThat(SmartPowerSaver.blockedByPowerSaver(RuleDecision.Wait(WaitReason.NeedsPower))).isFalse()
    assertThat(SmartPowerSaver.blockedByPowerSaver(RuleDecision.Run(network = NetworkClass.HOME_WIFI))).isFalse()
  }

  /** Le regole della tappa: in carica a casa si rivalutano senza il risparmio energetico; a batteria resta la pausa. */
  @Test
  fun leRegoleDellaTappaSiRivalutanoSoloInCaricaACasa() = runBlocking {
    val provider = FixedState(state(pluggedIn = true))
    val inner = object : StageRules {
      override suspend fun decide(request: WorkRequest, running: Boolean): RuleDecision = RuleDecision.Wait(WaitReason.PowerSaver)

      override suspend fun isPluggedIn(): Boolean = provider.value.power.pluggedIn
    }
    val seen = ArrayList<SystemState>()
    val rules = SmartPowerSaverStageRules(inner, provider) { _, state, _ ->
      seen += state
      RuleDecision.Run(network = NetworkClass.HOME_WIFI)
    }
    val request = QuickPhotoProtection.REQUEST

    assertThat(rules.decide(request, running = false)).isEqualTo(RuleDecision.Run(network = NetworkClass.HOME_WIFI))
    assertThat(seen.single().power.powerSaveMode).isFalse()
    assertThat(seen.single().power.pluggedIn).isTrue()

    provider.value = state(pluggedIn = false)
    assertThat(rules.decide(request, running = true)).isEqualTo(RuleDecision.Wait(WaitReason.PowerSaver))
    assertThat(seen).hasSize(1)
  }

  /** Con il valutatore vero: a batteria con il risparmio energetico la corsa aspetta; in carica sul Wi-Fi di casa parte. */
  @Test
  fun conIlValutatoreVero() = runBlocking {
    val evaluator = RuleEvaluator()
    val settings = RuleSettings()
    val rules = checkNotNull(settings.quickPhotosRuleSet())
    val request = QuickPhotoProtection.REQUEST
    val provider = FixedState(state(pluggedIn = false))
    val inner = object : StageRules {
      override suspend fun decide(request: WorkRequest, running: Boolean): RuleDecision =
        evaluator.evaluate(request, rules, provider.current(), usage, running)

      override suspend fun isPluggedIn(): Boolean = provider.current().power.pluggedIn
    }
    val smart = SmartPowerSaverStageRules(inner, provider) { r, s, running -> evaluator.evaluate(r, rules, s, usage, running) }

    // A batteria, risparmio energetico acceso: pausa.
    val onBattery = smart.decide(request, running = false)
    assertThat(SmartPowerSaver.blockedByPowerSaver(onBattery)).isTrue()

    // In carica sul Wi-Fi di casa: il risparmio energetico non ferma il backup.
    provider.value = state(pluggedIn = true)
    assertThat(SmartPowerSaver.blockedByPowerSaver(inner.decide(request, running = false))).isTrue()
    assertThat(smart.decide(request, running = false)).isInstanceOf(RuleDecision.Run::class.java)

    // In carica ma fuori casa: la regola non cambia niente (il risparmio energetico resta una ragione per aspettare).
    provider.value = state(pluggedIn = true, home = false)
    assertThat(smart.decide(request, running = false)).isNotInstanceOf(RuleDecision.Run::class.java)
  }
}
