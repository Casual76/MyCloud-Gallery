package dev.pampa.mycloudgallery.core.mediastore.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.ChangedRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreSource
import dev.pampa.mycloudgallery.core.mediastore.contract.PauseReason
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncStatus
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audit 7 (cantiere 1): le **foto nuove istantanee**. Un avviso del MediaStore con la riga (nuovo scatto, screenshot, download) la fa leggere per
 * `_ID` e registrare subito ([DefaultPhoneLibrarySync.syncLive]), senza aspettare l'accorpamento da 1,5 s ne' il giro per generazione; durante
 * una prima lettura lunga passa fra un micro-lotto e l'altro; senza `ACCESS_MEDIA_LOCATION` una foto i cui byte l'oscuramento non tocca entra
 * subito (senza coordinate), una con il GPS aspetta il permesso come prima (D9).
 */
@RunWith(AndroidJUnit4::class)
class LiveFastPathTest : PhoneSyncTestBase() {

  private fun live(vararg rows: MediaStoreRow): List<ChangedRow> = rows.map { ChangedRow(it.volume, it.id) }

  @Test
  fun unaFotoIndicataEntraSubitoPerIdSenzaIlGiroPerGenerazione() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    val cursor = catalog.mediaStoreCursor(PRIMARY)!!
    val queries = store.queries.size

    val shot = store.put(photo(2, taken = T0 + MINUTE))
    sync.noteLive(live(shot))
    val report = sync.syncLive()

    assertThat(report.added).isEqualTo(1)
    assertThat(mediaAt(shot)).isNotNull()
    // Nessuna scansione per generazione: la riga si e' letta per `_ID`, e il cursore non si e' mosso (lo fara' il giro per generazione).
    assertThat(store.queries.size).isEqualTo(queries)
    assertThat(catalog.mediaStoreCursor(PRIMARY)).isEqualTo(cursor)
    assertThat(sync.liveBacklog).isEqualTo(0)

    // Il giro per generazione che segue la ritrova con la scorciatoia del timbro: nessun doppione, nessuna versione nuova.
    val opens = store.opens
    sync.syncNow(SyncReason.CONTENT_CHANGE)
    assertThat(store.opens).isEqualTo(opens)
    assertThat(mediaCount()).isEqualTo(2)
    assertThat(versionCount()).isEqualTo(2)
  }

  @Test
  fun avvisiRipetutiDellaStessaRigaSiLeggonoUnaVolta() = runBlocking<Unit> {
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    // Un invio di Quick Share: piu' righe in una transazione, poi gli avvisi doppi della pubblicazione.
    val rows = store.putTogether((10L..14L).map { photo(it, taken = T0 + it * MINUTE) })
    sync.noteLive(live(*rows.toTypedArray()))
    sync.noteLive(live(*rows.toTypedArray()))
    val opens = store.opens

    val report = sync.syncLive()

    assertThat(report.added).isEqualTo(5)
    assertThat(store.opens - opens).isEqualTo(5)
    rows.forEach { assertThat(mediaAt(it)).isNotNull() }
  }

  @Test
  fun unaRigaInScritturaNonEntraFinoAllaPubblicazione() = runBlocking<Unit> {
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    // La fotocamera inserisce la riga IS_PENDING (primo avviso), poi la pubblica (secondo avviso).
    val pending = store.putPending(photo(3, taken = T0))
    sync.noteLive(live(pending))
    assertThat(sync.syncLive().added).isEqualTo(0)
    assertThat(mediaAt(pending)).isNull()

    val published = store.publish(PRIMARY, 3)
    sync.noteLive(live(published))
    assertThat(sync.syncLive().added).isEqualTo(1)
    assertThat(mediaAt(published)).isNotNull()
  }

  @Test
  fun senzaAccessoCompletoIlPercorsoRapidoNonLegge() = runBlocking<Unit> {
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    setAccess(MediaAccess.PARTIAL)
    store.setSelection(PRIMARY, emptySet())
    val shot = store.put(photo(4, taken = T0))
    sync.noteLive(live(shot))
    val opens = store.opens

    val report = sync.syncLive()

    assertThat(report.completed).isFalse()
    assertThat(store.opens).isEqualTo(opens)
    assertThat(mediaAt(shot)).isNull()
    // La coda non resta piena: le righe le trova il giro per generazione quando potra'.
    assertThat(sync.liveBacklog).isEqualTo(0)
  }

  @Test
  fun inPrimoPianoLaFotoNuovaArrivaSenzaIlSegnaleAccorpato() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    // La rete di sicurezza (il segnale accorpato a 1,5 s) qui non arriva mai: resta solo l'avviso con la riga.
    val onlyLive = object : MediaStoreSource by store, MediaStoreRowLookup by store {
      override fun changes(): Flow<Unit> = emptyFlow()
    }
    val sync = DefaultPhoneLibrarySync(
      source = onlyLive, access = access, catalog = catalog, reads = reads, clock = { now }, monotonicMs = { mono },
      dispatchers = InlineDispatchers, config = config,
    )
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      sync.attach(scope)
      waitUntil { mediaCount() == 1 }
      val shot = store.put(photo(2, taken = T0 + MINUTE))
      waitUntil { mediaAt(shot) != null }
      assertThat(mediaCount()).isEqualTo(2)
    } finally {
      sync.detach()
      scope.cancel()
    }
  }

  @Test
  fun durantelaPrimaLetturaLaFotoNuovaPassaFraUnLottoELAltro() = runBlocking<Unit> {
    val old = (1L..12L).map { store.put(photo(it, taken = T0 + it * MINUTE)) }
    val order = ArrayList<Long>()
    var shot: MediaStoreRow? = null
    lateinit var sync: DefaultPhoneLibrarySync
    val watched = object : MediaStoreSource by store, MediaStoreRowLookup by store {
      override suspend fun query(volume: String, sinceGeneration: Long?, afterId: Long?, limit: Int): List<MediaStoreRow> {
        val rows = store.query(volume, sinceGeneration, afterId, limit)
        // Mentre la prima lettura prende il secondo lotto, l'utente scatta una foto (la piu' recente di tutte).
        if (store.queries.size == 2 && shot == null) {
          shot = store.put(photo(100, taken = T0 + 1_000 * MINUTE)).also { sync.noteLive(live(it)) }
        }
        return rows
      }

      override suspend fun open(row: MediaStoreRow): MediaBytes = store.open(row).also { order += row.id }
    }
    sync = DefaultPhoneLibrarySync(
      source = watched, access = access, catalog = catalog, reads = reads, clock = { now }, monotonicMs = { mono },
      dispatchers = InlineDispatchers, config = config,
    )

    val report = sync.syncNow(SyncReason.APP_START)

    assertThat(report.fullScan).isTrue()
    // La scansione aveva gia' passato la testa: senza il percorso rapido la foto sarebbe arrivata solo al giro dopo.
    assertThat(mediaAt(shot!!)).isNotNull()
    // Servita fra un lotto e l'altro: dopo il secondo lotto (12, 11, 10 | 9, 8, 7), prima dei piu' vecchi.
    assertThat(order.indexOf(100L)).isGreaterThan(order.indexOf(7L))
    assertThat(order.indexOf(100L)).isLessThan(order.indexOf(1L))
    old.forEach { assertThat(mediaAt(it)).isNotNull() }
  }

  @Test
  fun dentroUnLottoLungoLaFotoNuovaPassaFraUnMicroLottoEDLAltro() = runBlocking<Unit> {
    (1L..10L).forEach { store.put(photo(it, taken = T0 + it * MINUTE)) }
    val order = ArrayList<Long>()
    var shot: MediaStoreRow? = null
    lateinit var sync: DefaultPhoneLibrarySync
    val watched = object : MediaStoreSource by store, MediaStoreRowLookup by store {
      override suspend fun open(row: MediaStoreRow): MediaBytes {
        order += row.id
        // Alla prima foto letta del lotto unico (10 righe), un nuovo scatto e un avviso doppio di una riga del lotto stesso.
        if (order.size == 1) {
          shot = store.put(photo(200, taken = T0 + 1_000 * MINUTE)).also { sync.noteLive(live(it)) }
          sync.noteLive(listOf(ChangedRow(PRIMARY, 8)))
        }
        return store.open(row)
      }
    }
    sync = DefaultPhoneLibrarySync(
      source = watched, access = access, catalog = catalog, reads = reads, clock = { now }, monotonicMs = { mono },
      dispatchers = InlineDispatchers, config = PhoneSyncConfig(batchSize = 10, vanishCap = 2, vanishAlarmMin = 50, liveCheckEvery = 2),
    )

    sync.syncNow(SyncReason.APP_START)

    assertThat(mediaAt(shot!!)).isNotNull()
    // Servita dopo due righe del lotto, non alla sua fine.
    assertThat(order.indexOf(200L)).isLessThan(order.indexOf(1L))
    assertThat(order.indexOf(200L)).isAtMost(3)
    // La riga del lotto stesso resta al lotto (letta una volta): il percorso rapido non la rilegge prima di lui.
    assertThat(order.count { it == 8L }).isEqualTo(1)
    assertThat(mediaCount()).isEqualTo(11)
  }

  @Test
  fun senzaPosizioneUnaFotoSenzaGpsEntraSubitoUnaConIlGpsAspetta() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    newSync().syncNow(SyncReason.APP_START)

    setAccess(MediaAccess.FULL, mediaLocation = false)
    val screenshot = store.put(
      photo(2, taken = T0 + MINUTE, name = "Screenshot_2.jpg", path = "Pictures/Screenshots/", size = 6_000),
      FakeMediaContent.jpegWithExif(6_000, seed = 2, gps = false),
    )
    val withGps = store.put(photo(3, taken = T0 + 2 * MINUTE, size = 6_000), FakeMediaContent.jpegWithExif(6_000, seed = 3, gps = true))
    val sync = newSync()

    val denied = sync.syncNow(SyncReason.CONTENT_CHANGE)

    // Lo screenshot entra subito (senza coordinate): i suoi byte l'oscuramento non li tocca, sono gli originali.
    assertThat(mediaAt(screenshot)).isNotNull()
    assertThat(denied.added).isEqualTo(1)
    // La foto con il GPS aspetta il permesso: mai un'impronta su byte oscurati (D9), e mai chiesti gli originali senza permesso.
    assertThat(mediaAt(withGps)).isNull()
    assertThat(denied.pendingMediaLocation).isEqualTo(1)
    assertThat(sync.status.value).isEqualTo(SyncStatus.Paused(PauseReason.MEDIA_LOCATION_DENIED))
    assertThat(store.redactedOpenAttempts).isEqualTo(0)

    // Il permesso arriva: entra la foto con il GPS; lo screenshot non si rilegge e non cambia versione.
    setAccess(MediaAccess.FULL, mediaLocation = true)
    val screenshotId = mediaAt(screenshot)!!
    val granted = newSync().syncNow(SyncReason.PERMISSION_CHANGED)
    assertThat(granted.pendingMediaLocation).isEqualTo(0)
    assertThat(mediaAt(withGps)).isNotNull()
    assertThat(mediaAt(screenshot)).isEqualTo(screenshotId)
    assertThat(db.versionDao().forMedia(screenshotId.value)).hasSize(1)
    assertThat(mediaCount()).isEqualTo(3)
  }

  @Test
  fun senzaPosizioneIlPercorsoRapidoMostraSubitoUnoScreenshot() = runBlocking<Unit> {
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    setAccess(MediaAccess.FULL, mediaLocation = false)
    val screenshot = store.put(
      photo(5, taken = T0, name = "Screenshot_5.jpg", path = "Pictures/Screenshots/", size = 6_000),
      FakeMediaContent.jpegWithExif(6_000, seed = 5, gps = false),
    )
    sync.noteLive(live(screenshot))

    val report = sync.syncLive()

    assertThat(report.added).isEqualTo(1)
    assertThat(report.pendingMediaLocation).isEqualTo(0)
    assertThat(mediaAt(screenshot)).isNotNull()
    assertThat(store.asSeenOpens).isEqualTo(1)
    assertThat(store.redactedOpenAttempts).isEqualTo(0)
  }

  private suspend fun waitUntil(condition: suspend () -> Boolean) {
    withTimeout(15_000) {
      while (!condition()) delay(20)
    }
  }
}
