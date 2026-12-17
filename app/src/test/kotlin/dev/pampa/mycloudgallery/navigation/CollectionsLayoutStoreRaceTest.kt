package dev.pampa.mycloudgallery.navigation

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.personal.contract.PersonalFields
import dev.pampa.mycloudgallery.core.personal.contract.PersonalFingerprint
import dev.pampa.mycloudgallery.core.personal.contract.PersonalKey
import dev.pampa.mycloudgallery.core.personal.contract.PersonalKind
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStore
import dev.pampa.mycloudgallery.core.personal.contract.PersonalValue
import dev.pampa.mycloudgallery.core.personal.testing.InMemoryPersonalStore
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import dev.pampa.mycloudgallery.feature.library.collections.CollectionSections
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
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

  // --- La consegna che riprova aspetta il suo turno dietro a una scelta nuova: quella vecchia si rilegge, e non c'e' piu' ----------------------

  /** Solo l'ordine: la consegna comincia da li' e aspetta li' il suo turno. Per la visibilita' c'e' `laConsegnaNonRicopreUnaSceltaPiuNuova` di [CollectionsWiringTest]. */
  @Test
  fun laConsegnaInFilaNonRicopreLOrdineNuovo() = runTest {
    val registry = registry().apply { full = true }
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    launch { layout.setOrder(first) }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.runCurrent()
    assertThat(registry.attempts).isEqualTo(1)
    registry.full = false
    val gate = CompletableDeferred<Unit>()
    registry.hold = gate
    launch { layout.setOrder(second) }
    testScheduler.runCurrent()
    assertThat(registry.attempts).isEqualTo(2)
    testScheduler.advanceTimeBy(60) // La consegna riprova adesso, e la scelta nuova e' ancora dentro la scrittura.
    testScheduler.runCurrent()
    gate.complete(Unit)
    testScheduler.advanceTimeBy(10_000)
    testScheduler.runCurrent()
    assertThat(registry.written).containsExactly(text(second))
    assertThat(layout.order.value).isEqualTo(second)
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

  /** Un dispatcher che decide quando far girare i passi, ma conta il tempo finto della prova (senza, le attese del deposito userebbero quello vero). */
  @OptIn(InternalCoroutinesApi::class)
  private abstract class Stepped(private val clock: TestDispatcher) : CoroutineDispatcher(), Delay {
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) = clock.scheduleResumeAfterDelay(timeMillis, continuation)

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle = clock.invokeOnTimeout(timeMillis, block, context)
  }

  /** Trattiene i passi delle coroutine numero [targets] (nell'ordine in cui compaiono) finche' non le si rilascia: collettori rimasti indietro. */
  private class Late(private val inner: TestDispatcher, private vararg val targets: Int) : Stepped(inner) {
    private val seen = ArrayList<Job>()
    private val held = HashSet<Int>()
    private val waiting = ArrayList<Triple<Int, CoroutineContext, Runnable>>()
    val count: Int get() = seen.size

    /** Il collettore trattenuto aveva davvero qualcosa da fare. */
    val wasLate: Boolean get() = waiting.isNotEmpty()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
      val job = context[Job]
      if (job != null && job !in seen) seen += job
      val number = seen.indexOf(job)
      if (number in held) waiting += Triple(number, context, block) else inner.dispatch(context, block)
    }

    fun hold() {
      held += targets.toSet()
    }

    fun release(target: Int = targets.single()) {
      held -= target
      val ready = waiting.filter { it.first == target }
      waiting -= ready.toSet()
      ready.forEach { (_, context, block) -> inner.dispatch(context, block) }
    }
  }

  /** Esegue i passi solo quando glielo si dice: chi sceglie resta indietro rispetto al deposito. */
  private class ByHand(clock: TestDispatcher) : Stepped(clock) {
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
    var lateOnes = 0
    do {
      val late = Late(StandardTestDispatcher(testScheduler), target)
      val work = CoroutineScope(SupervisorJob() + late)
      val stores = MutableStateFlow<PersonalStore?>(null)
      val layout = AppCollectionsLayoutStore(stores, work)
      testScheduler.runCurrent()
      val seen = mutableListOf<T>()
      val watcher = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { layout.shown().collect { seen += it } }
      late.hold()
      val hand = ByHand(StandardTestDispatcher(testScheduler))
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
      if (late.wasLate) lateOnes++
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
    // I due flussi, le loro sorgenti e la consegna: se nessuno era davvero in ritardo la prova non ha provato niente.
    assertThat(lateOnes).isAtLeast(5)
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

  /**
   * La consegna riesce subito, ma due collettori (ogni coppia, in ogni ordine) restano indietro e recuperano uno alla volta. La scelta [chosen] si vede gia' e
   * non deve sparire mai, nemmeno mentre il deposito passa dalla memoria al registro, che all'inizio non la conosce.
   */
  private fun <T> TestScope.eachPairLate(chosen: T, shown: AppCollectionsLayoutStore.() -> StateFlow<T>, choose: suspend AppCollectionsLayoutStore.() -> Unit) {
    var count: Int
    var one = 0
    do {
      var two = 0
      do {
        val late = Late(StandardTestDispatcher(testScheduler), one, two)
        val work = CoroutineScope(SupervisorJob() + late)
        val stores = MutableStateFlow<PersonalStore?>(null)
        val layout = AppCollectionsLayoutStore(stores, work)
        testScheduler.runCurrent()
        launch { layout.choose() }
        testScheduler.runCurrent()
        val seen = mutableListOf<T>()
        val watcher = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { layout.shown().collect { seen += it } }
        late.hold()
        val registry = registry()
        stores.value = registry
        testScheduler.runCurrent()
        late.release(one)
        testScheduler.runCurrent()
        late.release(two)
        testScheduler.runCurrent()
        assertWithMessage("collettori $one e $two in ritardo").that(seen.distinct()).containsExactly(chosen)
        assertThat(registry.written).hasSize(1)
        watcher.cancel()
        work.cancel()
        testScheduler.runCurrent()
        count = late.count
        two++
      } while (two < count)
      one++
    } while (one < count)
    assertThat(count).isAtLeast(10)
  }

  @Test
  fun lOrdineSceltoNonSpariscePassandoAlRegistro() = runTest { eachPairLate(second, { order }, { setOrder(second) }) }

  @Test
  fun laSezioneNascostaNonRicomparePassandoAlRegistro() = runTest { eachPairLate(setOf(trips), { hidden }, { setHidden(trips, true) }) }

  /**
   * Il registro dice [before], l'utente sceglie altro ([mine]) e subito un altro dispositivo rimette [before]: con un collettore in ritardo il valore torna
   * uguale all'ultimo che ha visto, e per lui non e' cambiato niente. Lo schermo deve finire comunque su cio' che dice il registro.
   */
  private suspend fun <T> TestScope.putBackElsewhere(
    field: String,
    before: PersonalValue,
    expected: T,
    shown: AppCollectionsLayoutStore.() -> StateFlow<T>,
    mine: suspend AppCollectionsLayoutStore.() -> Unit,
  ) {
    val key = PersonalKey(PersonalKind.SETTING, PersonalFields.SETTINGS_SUBJECT, field)
    var target = 0
    var lateOnes = 0
    do {
      val registry = registry()
      registry.set(key, before)
      val late = Late(StandardTestDispatcher(testScheduler), target)
      val work = CoroutineScope(SupervisorJob() + late)
      val layout = AppCollectionsLayoutStore(MutableStateFlow<PersonalStore?>(registry), work)
      testScheduler.runCurrent()
      assertThat(layout.shown().value).isEqualTo(expected)
      late.hold()
      val user = backgroundScope.launch { layout.mine() }
      testScheduler.runCurrent()
      registry.set(key, before)
      testScheduler.runCurrent()
      if (late.wasLate) lateOnes++
      late.release()
      testScheduler.advanceTimeBy(60_000)
      testScheduler.runCurrent()
      assertWithMessage("collettore $target in ritardo").that(layout.shown().value).isEqualTo(expected)
      assertThat(user.isCompleted).isTrue()
      work.cancel()
      testScheduler.runCurrent()
      target++
    } while (target < late.count)
    assertThat(lateOnes).isAtLeast(5)
  }

  @Test
  fun lOrdineRimessoSubitoDaUnAltroDispositivoSiVede() = runTest {
    putBackElsewhere(PersonalFields.SETTING_COLLECTIONS_ORDER, text(first), first, { order }, { setOrder(second) })
  }

  @Test
  fun laSezioneRimostrataSubitoDaUnAltroDispositivoSiVede() = runTest {
    putBackElsewhere(PersonalFields.collectionsHidden(trips), PersonalValue.Flag(false), emptySet(), { hidden }, { setHidden(trips, true) })
  }

  // --- La scelta aspetta il suo turno, o il registro se ne va ------------------------------------------------------------------------------------

  /** La consegna sta scrivendo la scelta vecchia, quella nuova aspetta il suo turno e la scheda si chiude: deve entrare lo stesso. */
  @Test
  fun laSceltaInFilaEntraAncheSeLaSchedaSiChiude() = runTest {
    val registry = registry()
    val gate = CompletableDeferred<Unit>()
    registry.hold = gate
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    launch { layout.setOrder(first) }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.runCurrent()
    val user = launch { layout.setOrder(second) }
    testScheduler.runCurrent()
    user.cancel()
    testScheduler.runCurrent()
    gate.complete(Unit)
    testScheduler.advanceTimeBy(10_000)
    testScheduler.runCurrent()
    assertThat(registry.written).containsExactly(text(first), text(second)).inOrder()
    assertThat(layout.order.value).isEqualTo(second)
  }

  /** Il registro si sgancia mentre una scrittura e' in corso, l'utente sceglie ancora, il registro torna: vale l'ultima scelta. */
  private fun TestScope.chosenWhileDetached(waiting: Boolean, third: List<String>) {
    val registry = registry()
    val gate = CompletableDeferred<Unit>()
    val stores = MutableStateFlow<PersonalStore?>(if (waiting) null else registry)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    testScheduler.runCurrent()
    registry.hold = gate
    // In volo c'e' la consegna di una scelta in attesa, oppure una scelta scritta direttamente.
    launch { layout.setOrder(first) }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.runCurrent()
    assertThat(registry.attempts).isEqualTo(1)
    stores.value = null
    testScheduler.runCurrent()
    launch { layout.setOrder(third) }
    testScheduler.runCurrent()
    gate.complete(Unit)
    testScheduler.advanceTimeBy(10_000)
    assertThat(layout.order.value).isEqualTo(third)
    stores.value = registry
    testScheduler.advanceTimeBy(10_000)
    testScheduler.runCurrent()
    assertThat(registry.written.last()).isEqualTo(text(third))
    assertThat(layout.order.value).isEqualTo(third)
  }

  @Test
  fun laConsegnaFinitaDopoLoSganciamentoNonToglieLaSceltaNuova() = runTest { chosenWhileDetached(waiting = true, third = second) }

  @Test
  fun laScritturaFinitaDopoLoSganciamentoNonToglieLaSceltaNuova() = runTest { chosenWhileDetached(waiting = false, third = second) }

  /** Disco pieno a lungo: la consegna smette di provare, ma la prima scelta che riesce a entrare porta con se' anche quelle rimaste indietro. */
  @Test
  fun dopoTroppiTentativiUnaSceltaNuovaFaRiprovareAncheLeVecchie() = runTest {
    val registry = registry().apply { full = true }
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, backgroundScope, retryMs = 50L)
    launch { layout.setOrder(first) }
    testScheduler.runCurrent()
    stores.value = registry
    testScheduler.advanceTimeBy(60_000)
    val tried = registry.attempts
    testScheduler.advanceTimeBy(60_000)
    assertThat(registry.attempts).isEqualTo(tried)
    assertThat(layout.order.value).isEqualTo(first)
    registry.full = false
    launch { layout.setHidden(trips, true) }
    testScheduler.advanceTimeBy(1_000)
    testScheduler.runCurrent()
    assertThat(registry.written).containsExactly(PersonalValue.Flag(true), text(first)).inOrder()
    assertThat(layout.order.value).isEqualTo(first)
    assertThat(layout.hidden.value).containsExactly(trips)
  }
}
