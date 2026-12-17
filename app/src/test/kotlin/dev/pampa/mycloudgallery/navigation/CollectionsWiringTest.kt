package dev.pampa.mycloudgallery.navigation

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.albums.noop.NoAlbums
import dev.pampa.mycloudgallery.core.albums.noop.NoTrips
import dev.pampa.mycloudgallery.core.designsystem.state.PhoneTrash
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.library.testing.viewerItems
import dev.pampa.mycloudgallery.core.personal.settings.SyncedCollectionsSettings
import dev.pampa.mycloudgallery.core.personal.testing.InMemoryPersonalStore
import dev.pampa.mycloudgallery.core.personal.contract.PersonalFields
import dev.pampa.mycloudgallery.core.personal.contract.PersonalFingerprint
import dev.pampa.mycloudgallery.core.personal.contract.PersonalKey
import dev.pampa.mycloudgallery.core.personal.contract.PersonalStore
import dev.pampa.mycloudgallery.core.personal.contract.PersonalValue
import dev.pampa.mycloudgallery.feature.albums.contract.AccountNamesAsIs
import dev.pampa.mycloudgallery.feature.albums.contract.FixedAlbumScreensClock
import dev.pampa.mycloudgallery.feature.albums.sections.AlbumEntryTarget
import dev.pampa.mycloudgallery.feature.backup.contract.BackupScreen
import dev.pampa.mycloudgallery.feature.library.collections.CollectionEntryGroup
import dev.pampa.mycloudgallery.feature.library.collections.CollectionItemsSource
import dev.pampa.mycloudgallery.feature.library.collections.CollectionSections
import dev.pampa.mycloudgallery.feature.library.utility.UtilityPage
import dev.pampa.mycloudgallery.feature.nas.contract.NasScreen
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import dev.pampa.mycloudgallery.integration.Attese
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fase 7 (P13; P11, D33, D26): le Raccolte legate in `:app`. Un fornitore per sezione con il codice stabile di `CollectionSections` (il ponte
 * `extraGroups` non c'e' piu'): Cartelle NAS solo con il NAS collegato (e il numero delle operazioni in corso), Utility con "Libera spazio" solo con il
 * backup, "Da tenere al sicuro" senza voci (gli Eliminati di recente stanno nell'Utility, una volta sola). Le voci si aprono per codice; l'ordine e la
 * visibilita' scelti prima che ci sia il registro dei dati personali vi entrano appena c'e'.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CollectionsWiringTest {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  private val library = SyntheticLibrary(count = 40)
  private val items = CollectionItemsSource { filter -> library.viewerItems(filter) }

  @After
  fun tearDown() {
    scope.cancel()
  }

  private fun sections(configured: StateFlow<Boolean>, operations: StateFlow<Int>, freeSpace: Boolean) = AppCollectionsSections(
    resources = ApplicationProvider.getApplicationContext<Application>().resources,
    albums = NoAlbums,
    trips = NoTrips,
    people = AccountNamesAsIs,
    clock = FixedAlbumScreensClock(LocalDate.of(2026, 10, 27)),
    items = items,
    nasConfigured = configured,
    operations = operations,
    freeSpace = freeSpace,
    canTrash = true,
    phoneTrash = PhoneTrash.ANDROID,
    scope = scope,
  )

  private suspend fun StateFlow<CollectionEntryGroup?>.next(test: (CollectionEntryGroup?) -> Boolean) = withTimeout(Attese.TETTO) { first(test) }

  @Test
  fun unFornitorePerSezioneConICodiciStabili() {
    val all = sections(MutableStateFlow(false), MutableStateFlow(0), freeSpace = false).all
    assertThat(all.map { it.code }).containsExactly(
      CollectionSections.ALBUMS, CollectionSections.SMART, CollectionSections.TRIPS, CollectionSections.NAS, CollectionSections.UTILITY, CollectionSections.SAFE,
    )
  }

  @Test
  fun cartelleNasSoloConIlNasEConLeOperazioniInCorso() = runBlocking<Unit> {
    val configured = MutableStateFlow(false)
    val operations = MutableStateFlow(0)
    val nas = sections(configured, operations, freeSpace = false).nas

    assertThat(nas.group.value).isNull()
    configured.value = true
    operations.value = 2
    val group = checkNotNull(nas.group.next { it?.entries?.lastOrNull()?.badge == 2 })
    assertThat(group.title).isEqualTo("Cartelle NAS")
    assertThat(group.code).isEqualTo(CollectionSections.NAS)
    assertThat(group.entries.map { it.code }).containsExactly(
      NasScreen.FOLDERS.route, NasScreen.SPACE.route, NasScreen.TRASH.route, NasScreen.OPERATIONS.route,
    ).inOrder()
    configured.value = false
    assertThat(nas.group.next { it == null }).isNull()
  }

  @Test
  fun utilityConLiberaSpazioSoloColBackupEDaTenereAlSicuroSenzaVoci() = runBlocking<Unit> {
    val with = sections(MutableStateFlow(true), MutableStateFlow(0), freeSpace = true)
    val without = sections(MutableStateFlow(true), MutableStateFlow(0), freeSpace = false)

    val utility = checkNotNull(with.utility.group.next { it != null })
    assertThat(utility.code).isEqualTo(CollectionSections.UTILITY)
    assertThat(utility.entries.map { it.code }).contains(BackupScreen.FREE_SPACE.route)
    assertThat(utility.entries.map { it.code }).contains(UtilityPage.RECENTLY_DELETED.entryCode)
    assertThat(checkNotNull(without.utility.group.next { it != null }).entries.map { it.code }).doesNotContain(BackupScreen.FREE_SPACE.route)
    // D26: gli Eliminati di recente una volta sola (nell'Utility): la sezione "Da tenere al sicuro" c'e' ma senza voci, e toglie quella della scheda.
    val safe = checkNotNull(with.safe.group.value)
    assertThat(safe.code).isEqualTo(CollectionSections.SAFE)
    assertThat(safe.entries).isEmpty()
  }

  @Test
  fun leVociSiApronoPerCodice() {
    assertThat(EntryTarget.of(BackupScreen.FREE_SPACE.route)).isEqualTo(EntryTarget.FreeSpace)
    assertThat(EntryTarget.of(UtilityPage.DUPLICATES.entryCode)).isEqualTo(EntryTarget.Utility(UtilityPage.DUPLICATES))
    assertThat(EntryTarget.of(NasScreen.TRASH.route)).isEqualTo(EntryTarget.Nas(NasScreen.TRASH))
    assertThat(EntryTarget.of(AlbumEntryTarget.ALL_ALBUMS)).isEqualTo(EntryTarget.Album(AlbumEntryTarget.AllAlbums))
    assertThat(EntryTarget.of(AlbumEntryTarget.NEW_ALBUM)).isEqualTo(EntryTarget.Album(AlbumEntryTarget.NewAlbum))
    assertThat(EntryTarget.of(AlbumEntryTarget.ALL_TRIPS)).isEqualTo(EntryTarget.Album(AlbumEntryTarget.Trip(null)))
    assertThat(EntryTarget.of("qualcosa/di-una-versione-nuova")).isEqualTo(EntryTarget.Unknown)
    // Sul tablet le pagine dell'Utility, della 4B e "Libera spazio" stanno nel pannello; quelle degli album sono rotte anche li'.
    assertThat(hasEntryDetail(UtilityPage.EDITED.entryCode)).isTrue()
    assertThat(hasEntryDetail(NasScreen.FOLDERS.route)).isTrue()
    assertThat(hasEntryDetail(BackupScreen.FREE_SPACE.route)).isTrue()
    assertThat(hasEntryDetail(AlbumEntryTarget.ALL_ALBUMS)).isFalse()
    assertThat(hasEntryDetail(AlbumEntryTarget.NEW_ALBUM)).isFalse()
    assertThat(hasEntryDetail("sconosciuta")).isFalse()
  }

  @Test
  fun leScelteFattePrimaDelRegistroViEntranoAppenaCe() = runBlocking<Unit> {
    val stores = MutableStateFlow<PersonalStore?>(null)
    // Il deposito gira come nell'app, su un dispatcher vero: le attese sotto sono sugli eventi (i flussi), col tetto comune.
    val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val layout = AppCollectionsLayoutStore(stores, work)

    layout.setOrder(listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS))
    layout.setHidden(CollectionSections.TRIPS, true)
    assertThat(withTimeout(Attese.TETTO) { layout.order.first { it.isNotEmpty() } }).containsExactly(CollectionSections.UTILITY, CollectionSections.ALBUMS).inOrder()
    assertThat(withTimeout(Attese.TETTO) { layout.hidden.first { it.isNotEmpty() } }).containsExactly(CollectionSections.TRIPS)

    // L'ora del NAS va avanti a ogni scrittura (due voci con la stessa ora si fondono per valore, non per ordine).
    var nasNow = 1_760_000_000_000L
    val store = InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ })
    stores.value = store
    val synced = SyncedCollectionsSettings(store, work)
    withTimeout(Attese.TETTO) { synced.order.first { it.isNotEmpty() } }
    assertThat(synced.order.value).containsExactly(CollectionSections.UTILITY, CollectionSections.ALBUMS).inOrder()
    assertThat(withTimeout(Attese.TETTO) { synced.hidden.first { it.isNotEmpty() } }).containsExactly(CollectionSections.TRIPS)
    // Il deposito legge ormai il registro.
    withTimeout(Attese.TETTO) { layout.hidden.first { it == setOf(CollectionSections.TRIPS) } }

    // Dopo, si scrive direttamente nel registro; e una scelta arrivata da un altro dispositivo si vede.
    layout.setHidden(CollectionSections.TRIPS, false)
    assertThat(withTimeout(Attese.TETTO) { layout.hidden.first { it.isEmpty() } }).isEmpty()
    // Album non si nasconde mai (D33).
    layout.setHidden(CollectionSections.ALBUMS, true)
    assertThat(layout.hidden.value).doesNotContain(CollectionSections.ALBUMS)
    work.cancel()
  }

  /**
   * RC-2: finche' una scelta non e' nel registro vale quella dell'utente (prima, appena il registro c'era, `order` diventava quello del registro, ancora
   * vuoto, e la scelta tornava per un attimo l'ordine predefinito) e una consegna fallita (disco pieno) si ritenta, non resta persa fino alla scelta dopo.
   */
  @Test
  fun unaSceltaNonConsegnataRestaQuellaDellUtenteEsiRitenta() = runBlocking<Unit> {
    val stores = MutableStateFlow<PersonalStore?>(null)
    val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val layout = AppCollectionsLayoutStore(stores, work, retryMs = 10L)
    val mine = listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS)
    layout.setOrder(mine)
    layout.setHidden(CollectionSections.TRIPS, true)
    withTimeout(Attese.TETTO) { layout.order.first { it == mine } }
    withTimeout(Attese.TETTO) { layout.hidden.first { it == setOf(CollectionSections.TRIPS) } }

    val seenOrder = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
    val seenHidden = java.util.concurrent.CopyOnWriteArrayList<Set<String>>()
    val orderWatcher = work.launch { layout.order.collect { seenOrder += it } }
    val hiddenWatcher = work.launch { layout.hidden.collect { seenHidden += it } }

    // Il registro compare ma rifiuta le prime scritture.
    var nasNow = 1_760_000_000_000L
    val flaky = FlakyPersonalStore(InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ }), failures = 3)
    stores.value = flaky
    val synced = SyncedCollectionsSettings(flaky, work)

    // Alla fine la scelta e' nel registro: le consegne fallite si sono ritentate da sole.
    withTimeout(Attese.TETTO) { synced.order.first { it == mine } }
    withTimeout(Attese.TETTO) { synced.hidden.first { it == setOf(CollectionSections.TRIPS) } }
    assertThat(flaky.attempts.get()).isAtLeast(4)

    // E nel frattempo non e' mai tornato l'ordine predefinito, ne' la sezione nascosta e' riapparsa.
    assertThat(layout.order.value).isEqualTo(mine)
    assertThat(layout.hidden.value).containsExactly(CollectionSections.TRIPS)
    assertThat(seenOrder.filter { it != mine }).isEmpty()
    assertThat(seenHidden.filter { it != setOf(CollectionSections.TRIPS) }).isEmpty()
    orderWatcher.cancel()
    hiddenWatcher.cancel()
    work.cancel()
  }

  /**
   * Review di Wave C (P2-1): allo svuotamento delle scelte consegnate `combine` poteva ricevere prima quello e poi il registro, e la sezione nascosta
   * riappariva per un attimo. La corsa si vede una volta ogni tanto (una su molti lotti nella prova qui sopra): qui si ripete la consegna molte volte.
   */
  @Test
  fun allaConsegnaLaSezioneNascostaNonRiappareMai() = runBlocking<Unit> {
    val mine = listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS)
    val hidden = setOf(CollectionSections.TRIPS)
    var nasNow = 1_760_000_000_000L
    repeat(CONSEGNE) { round ->
      val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
      val stores = MutableStateFlow<PersonalStore?>(null)
      val layout = AppCollectionsLayoutStore(stores, work, retryMs = 10L)
      layout.setOrder(mine)
      layout.setHidden(CollectionSections.TRIPS, true)
      withTimeout(Attese.TETTO) { layout.order.first { it == mine } }
      withTimeout(Attese.TETTO) { layout.hidden.first { it == hidden } }
      val wrong = java.util.concurrent.CopyOnWriteArrayList<Any>()
      work.launch(Dispatchers.Unconfined) { layout.order.collect { if (it != mine) wrong.add(it) } }
      work.launch(Dispatchers.Unconfined) { layout.hidden.collect { if (it != hidden) wrong.add(it) } }
      val store = InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ })
      stores.value = store
      val synced = SyncedCollectionsSettings(store, work)
      withTimeout(Attese.TETTO) { synced.hidden.first { it == hidden } }
      // Una seconda scelta tiene in vita l'osservatore oltre lo svuotamento della prima.
      layout.setHidden(CollectionSections.UTILITY, true)
      withTimeout(Attese.TETTO) { layout.hidden.first { CollectionSections.UTILITY in it } }
      assertWithMessage("consegna $round").that(wrong.filter { it != hidden + CollectionSections.UTILITY }).isEmpty()
      work.cancel()
    }
  }

  /**
   * Review critica di Wave C (16/12): la consegna lavorava su una copia delle scelte in attesa, e ricopriva con quella vecchia una scelta scritta nel
   * frattempo. Il valore sbagliato finiva nel registro, quindi su tutti i dispositivi.
   */
  @Test
  fun laConsegnaNonRicopreUnaSceltaPiuNuova() = runBlocking<Unit> {
    val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val stores = MutableStateFlow<PersonalStore?>(null)
    val layout = AppCollectionsLayoutStore(stores, work, retryMs = 10L)
    // Prima del registro: nasconde Viaggi, ci ripensa, riordina.
    layout.setHidden(CollectionSections.TRIPS, true)
    layout.setHidden(CollectionSections.TRIPS, false)
    layout.setOrder(listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS))
    var nasNow = 1_760_000_000_000L
    val gate = CompletableDeferred<Unit>()
    val store = GatedPersonalStore(InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ })).apply { holdOrder = gate }
    stores.value = store
    withTimeout(Attese.TETTO) { store.attempts.first { it > 0 } }
    // Mentre l'ordine si salva nasconde di nuovo Viaggi: e' l'ultima parola dell'utente. Parte subito e arriva fino alla scrittura, prima del cancello.
    val user = work.launch(Dispatchers.Unconfined) { layout.setHidden(CollectionSections.TRIPS, true) }
    gate.complete(Unit)
    withTimeout(Attese.TETTO) { user.join() }
    // Una scelta dopo passa in fondo alla fila: quando e' entrata, la consegna ha finito.
    withTimeout(Attese.TETTO) { layout.setHidden(CollectionSections.UTILITY, true) }
    withTimeout(Attese.TETTO) { store.hiddenWrites.first { it >= 2 } }
    val expected = setOf(CollectionSections.TRIPS, CollectionSections.UTILITY)
    assertThat(SyncedCollectionsSettings(store, work).hidden.value).isEqualTo(expected)
    assertThat(layout.hidden.value).isEqualTo(expected)
    work.cancel()
  }

  /** RC-2 vale anche per la strada diretta: l'ordine A non e' entrato (disco pieno), poi B entra subito. Non si rivede mai l'ordine che il registro aveva. */
  @Test
  fun unOrdineNuovoDopoUnaConsegnaFallitaNonMostraMaiQuelloDelRegistro() = runBlocking<Unit> {
    val first = listOf(CollectionSections.UTILITY, CollectionSections.ALBUMS)
    val second = listOf(CollectionSections.NAS, CollectionSections.UTILITY, CollectionSections.ALBUMS)
    var nasNow = 1_760_000_000_000L
    // Il contratto del deposito (chi sceglie torna quando il flusso lo dice) si guarda alla fine: non deve coprire il lampo.
    val staleOnReturn = mutableListOf<Int>()
    repeat(CONSEGNE) { round ->
      val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
      val stores = MutableStateFlow<PersonalStore?>(null)
      val layout = AppCollectionsLayoutStore(stores, work, retryMs = 60_000L)
      layout.setOrder(first)
      val store = GatedPersonalStore(InMemoryPersonalStore(TrustIds.random(), nasNow = { nasNow++ })).apply { full = true }
      stores.value = store
      withTimeout(Attese.TETTO) { store.attempts.first { it > 0 } }
      val wrong = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
      work.launch(Dispatchers.Unconfined) { layout.order.collect { if (it != first && it != second) wrong.add(it) } }
      store.full = false
      layout.setOrder(second)
      if (layout.order.value != second) staleOnReturn += round
      withTimeout(Attese.TETTO) { layout.order.first { it == second } }
      assertWithMessage("consegna $round").that(wrong).isEmpty()
      work.cancel()
    }
    assertThat(staleOnReturn).isEmpty()
  }

  private companion object {
    const val CONSEGNE = 400
  }
}

/** Un registro come quello vero, una scrittura alla volta, che si puo' riempire ([full]) e che puo' trattenere la scrittura dell'ordine ([holdOrder]). */
private class GatedPersonalStore(private val inner: PersonalStore) : PersonalStore by inner {
  private val lock = Mutex()
  val attempts = MutableStateFlow(0)
  val hiddenWrites = MutableStateFlow(0)

  @Volatile var full = false

  @Volatile var holdOrder: CompletableDeferred<Unit>? = null

  override suspend fun set(key: PersonalKey, value: PersonalValue, fingerprint: PersonalFingerprint?) = lock.withLock {
    attempts.update { it + 1 }
    if (full) throw java.io.IOException("disco pieno")
    val order = key.field == PersonalFields.SETTING_COLLECTIONS_ORDER
    if (order) holdOrder?.await()
    inner.set(key, value, fingerprint)
    if (!order) hiddenWrites.update { it + 1 }
  }
}

/** Un registro che rifiuta le prime [failures] scritture (disco pieno) e poi funziona. */
private class FlakyPersonalStore(private val inner: PersonalStore, failures: Int) : PersonalStore by inner {
  private val left = java.util.concurrent.atomic.AtomicInteger(failures)
  val attempts = java.util.concurrent.atomic.AtomicInteger()

  override suspend fun set(key: dev.pampa.mycloudgallery.core.personal.contract.PersonalKey, value: dev.pampa.mycloudgallery.core.personal.contract.PersonalValue, fingerprint: dev.pampa.mycloudgallery.core.personal.contract.PersonalFingerprint?) {
    attempts.incrementAndGet()
    if (left.getAndDecrement() > 0) throw java.io.IOException("disco pieno")
    inner.set(key, value, fingerprint)
  }
}
