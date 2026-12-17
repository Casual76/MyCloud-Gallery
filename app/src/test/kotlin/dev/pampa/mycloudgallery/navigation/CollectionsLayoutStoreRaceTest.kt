package dev.pampa.mycloudgallery.navigation

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.personal.contract.PersonalFingerprint
import dev.pampa.mycloudgallery.core.personal.contract.PersonalKey
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStore
import dev.pampa.mycloudgallery.core.personal.contract.PersonalValue
import dev.pampa.mycloudgallery.core.personal.testing.InMemoryPersonalStore
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import dev.pampa.mycloudgallery.feature.library.collections.CollectionSections
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Le corse del deposito delle Raccolte, una per una e **senza caso**: tempo virtuale, e i passi trattenuti a mano dove la corsa succede (ricontrollo di
 * Wave C, 17/12). Le prove con i dispatcher veri e molti giri stanno in [CollectionsWiringTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionsLayoutStoreRaceTest {
  private val trips = CollectionSections.TRIPS
  private val first = listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS)
  private val second = listOf(CollectionSections.NAS, CollectionSections.UTILITY, CollectionSections.ALBUMS)
  private fun text(order: List<String>) = PersonalValue.Text(order.joinToString(","))

  /** Il registro: si puo' riempire ([full]), trattenere la prossima scrittura **prima** che entri ([hold]) e sapere quando una e' entrata. */
  private class Registry(private val inner: PersonalStore) : PersonalStore by inner {
    val written = mutableListOf<PersonalValue>()
    var attempts = 0
    var full = false
    var hold: CompletableDeferred<Unit>? = null
    var onWritten: () -> Unit = {}

    override suspend fun set(key: PersonalKey, value: PersonalValue, fingerprint: PersonalFingerprint?) {
      attempts++
      hold?.let { gate ->
        hold = null
        gate.await()
      }
      if (full) throw IOException("disco pieno")
      inner.set(key, value, fingerprint)
      written += value
      onWritten()
    }
  }

  private var nasNow = 1_760_000_000_000L
  private fun registry() = Registry(InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ }))

  // --- La consegna e' gia' dentro la scrittura della scelta vecchia quando l'utente ne fa una nuova ------------------------------------------

  /** Il registro finisce con cio' che ha scritto per ultimo: deve essere la scelta nuova, non quella della consegna. */
  private fun TestScope.overtaken(old: suspend AppCollectionsLayoutStore.() -> Unit, new: suspend AppCollectionsLayoutStore.() -> Unit): Pair<Registry, AppCollectionsLayoutStore> {
    val registry = registry()
    val gate = CompletableDeferred<Unit>()
    registry.hold = gate
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    launch { layout.old() }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.runCurrent()
    assertThat(registry.attempts).isEqualTo(1)
    launch { layout.new() }
    testScheduler.runCurrent()
    gate.complete(Unit)
    testScheduler.advanceTimeBy(1_000)
    testScheduler.runCurrent()
    return registry to layout
  }

  @Test
  fun laConsegnaGiaPartitaNonRicopreLaVisibilitaSceltaDopo() = runTest {
    val (registry, layout) = overtaken({ setHidden(trips, true) }, { setHidden(trips, false) })
    assertThat(registry.written.last()).isEqualTo(PersonalValue.Flag(false))
    assertThat(layout.hidden.value).isEmpty()
  }

  @Test
  fun laConsegnaGiaPartitaNonRicopreLOrdineSceltoDopo() = runTest {
    val (registry, layout) = overtaken({ setOrder(first) }, { setOrder(second) })
    assertThat(registry.written.last()).isEqualTo(text(second))
    assertThat(layout.order.value).isEqualTo(second)
  }

  // --- Chi ha scelto se ne va appena la scelta e' scritta (scheda chiusa), con una scelta vecchia ancora in attesa -------------------------------

  private fun TestScope.closedAfterWriting(old: suspend AppCollectionsLayoutStore.() -> Unit, new: suspend AppCollectionsLayoutStore.() -> Unit): Pair<Registry, AppCollectionsLayoutStore> {
    val registry = registry().apply { full = true }
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    launch { layout.old() }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.runCurrent()
    assertThat(registry.attempts).isEqualTo(1)
    registry.full = false
    var user: Job? = null
    registry.onWritten = { user?.cancel() }
    user = launch { layout.new() }
    testScheduler.advanceTimeBy(10_000)
    testScheduler.runCurrent()
    assertThat(user.isCancelled).isTrue()
    return registry to layout
  }

  @Test
  fun laSchedaChiusaDopoLaScritturaNonRimetteLOrdineVecchio() = runTest {
    val (registry, layout) = closedAfterWriting({ setOrder(first) }, { setOrder(second) })
    assertThat(registry.written).containsExactly(text(second))
    assertThat(layout.order.value).isEqualTo(second)
  }

  @Test
  fun laSchedaChiusaDopoLaScritturaNonRimetteLaVisibilitaVecchia() = runTest {
    val (registry, layout) = closedAfterWriting({ setHidden(trips, true) }, { setHidden(trips, false) })
    assertThat(registry.written).containsExactly(PersonalValue.Flag(false))
    assertThat(layout.hidden.value).isEmpty()
  }

  // --- Il contratto di `CollectionsLayoutStore`: chi sceglie torna quando il flusso lo dice ----------------------------------------------------

  @Test
  fun chiSceglieTornaQuandoIlFlussoDiceLaScelta() = runTest {
    for (attached in listOf(false, true)) {
      val layout = AppCollectionsLayoutStore(MutableStateFlow<PersonalStore?>(if (attached) registry() else null), backgroundScope)
      testScheduler.runCurrent()
      var hiddenOnReturn: Set<String>? = null
      var orderOnReturn: List<String>? = null
      // Senza attesa tornerebbe subito, prima che il deposito abbia avuto modo di fare un solo passo.
      launch(UnconfinedTestDispatcher(testScheduler)) {
        layout.setHidden(trips, true)
        hiddenOnReturn = layout.hidden.value
        layout.setOrder(second)
        orderOnReturn = layout.order.value
      }
      testScheduler.runCurrent()
      assertWithMessage("visibilita', registro=$attached").that(hiddenOnReturn).isEqualTo(setOf(trips))
      assertWithMessage("ordine, registro=$attached").that(orderOnReturn).isEqualTo(second)
    }
  }

  // --- Un flusso in ritardo ------------------------------------------------------------------------------------------------------------------

  /** Trattiene i passi della coroutine numero [target] (nell'ordine in cui compaiono) finche' non la si rilascia: un collettore rimasto indietro. */
  private class Late(private val inner: CoroutineDispatcher, private val target: Int) : CoroutineDispatcher() {
    private val seen = ArrayList<Job>()
    private val waiting = ArrayList<Pair<CoroutineContext, Runnable>>()
    private var held = false
    val count: Int get() = seen.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
      val job = context[Job]
      if (job != null && job !in seen) seen += job
      if (held && seen.getOrNull(target) === job) waiting += context to block else inner.dispatch(context, block)
    }

    fun hold() {
      held = true
    }

    fun release() {
      held = false
      waiting.forEach { (context, block) -> inner.dispatch(context, block) }
      waiting.clear()
    }
  }

  /** Esegue i passi solo quando glielo si dice: chi sceglie resta indietro rispetto al deposito. */
  private class ByHand : CoroutineDispatcher() {
    private val steps = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
      steps += block
    }

    fun run() {
      while (true) (steps.poll() ?: return).run()
    }
  }

  /**
   * La scelta [old] non entra (disco pieno), [new] si'. Un collettore alla volta del deposito resta indietro per tutto il tempo e poi recupera: [shown] non
   * deve mai mostrare altro che le due scelte, e alla fine deve dire [expected].
   */
  private fun <T> TestScope.eachCollectorLate(
    allowed: Set<T>,
    expected: T,
    shown: AppCollectionsLayoutStore.() -> StateFlow<T>,
    old: suspend AppCollectionsLayoutStore.() -> Unit,
    new: suspend AppCollectionsLayoutStore.() -> Unit,
  ) {
    var target = 0
    do {
      val late = Late(StandardTestDispatcher(testScheduler), target)
      val work = CoroutineScope(SupervisorJob() + late)
      val stores = MutableStateFlow<PersonalStore?>(null)
      val layout = AppCollectionsLayoutStore(stores, work)
      testScheduler.runCurrent()
      val seen = mutableListOf<T>()
      val watcher = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { layout.shown().collect { seen += it } }
      late.hold()
      val hand = ByHand()
      val caller = CoroutineScope(SupervisorJob() + hand)
      fun steps() = repeat(6) {
        hand.run()
        testScheduler.runCurrent()
      }
      caller.launch { layout.old() }
      steps()
      val registry = registry().apply { full = true }
      stores.value = registry
      testScheduler.runCurrent()
      registry.full = false
      caller.launch { layout.new() }
      steps()
      late.release()
      steps()
      assertWithMessage("collettore $target in ritardo, visti $seen").that(layout.shown().value).isEqualTo(expected)
      // Prima della scelta vecchia c'e' il valore di partenza: conta cio' che si vede da quando una delle due e' comparsa.
      assertWithMessage("collettore $target in ritardo").that(seen.dropWhile { it !in allowed }.filter { it !in allowed }).isEmpty()
      watcher.cancel()
      caller.cancel()
      work.cancel()
      testScheduler.runCurrent()
      target++
    } while (target < late.count)
    // Il deposito ha almeno i due flussi, le loro sorgenti e la consegna: se no la prova non ha provato niente.
    assertThat(target).isAtLeast(6)
  }

  @Test
  fun unCollettoreInRitardoNonFermaLOrdineSuQuelloVecchio() = runTest {
    eachCollectorLate(setOf(first, second), second, { order }, { setOrder(first) }, { setOrder(second) })
  }

  @Test
  fun unCollettoreInRitardoNonFaRiapparireLaSezioneNascostaDueVolte() = runTest {
    eachCollectorLate(setOf(setOf(trips)), setOf(trips), { hidden }, { setHidden(trips, true) }, { setHidden(trips, true) })
  }

  @Test
  fun unCollettoreInRitardoNonTieneNascostaLaSezioneRimostrata() = runTest {
    eachCollectorLate(setOf(setOf(trips), emptySet()), emptySet(), { hidden }, { setHidden(trips, true) }, { setHidden(trips, false) })
  }
}
