package dev.pampa.mycloudgallery.core.mediastore.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.DeletedRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreSource
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaStore
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.model.LocationState
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P1 (revisione di Wave A) sul confronto degli `_ID` con la cache:
 * - dopo un riavvio le annotazioni su disco scelgono l'intervallo breve ([PhoneSyncConfig.suspectReconcileEvery]) gia' al primo ritorno: prima la
 *   memoria era vuota finche' un confronto non le leggeva, e il primo confronto aspettava l'intervallo lento;
 * - un confronto fermato da un'ondata senza vivi di controllo non conta come fatto a quella generazione;
 * - un recupero puntuale senza esito (una lettura incompleta del provider, a generazione ferma) scade dopo [PhoneSyncConfig.absenceUnknownRetry].
 */
@RunWith(AndroidJUnit4::class)
class ReconcileCadenceTest : PhoneSyncTestBase() {

  /** I numeri del telefono vero: il confronto lento ogni 30 minuti, quello con annotazioni da provare ogni 2. */
  override val config = PhoneSyncConfig(
    batchSize = 3,
    vanishCap = 2,
    vanishAlarmMin = 50,
    quickReconcileEvery = 30.minutes,
    suspectReconcileEvery = 2.minutes,
  )

  /**
   * Un provider in ricostruzione (generazione ferma): gli `_ID` in [hidden] sono nell'elenco degli `_ID` ma non ancora nelle query ne' nel
   * controllo puntuale. Il resto e' [FakeMediaStore].
   */
  private class RebuildingStore(private val store: FakeMediaStore) : MediaStoreSource, MediaStorePointCheck {
    val hidden = HashSet<Long>()

    override suspend fun volumes(): Set<String> = store.volumes()
    override suspend fun version(volume: String): String = store.version(volume)
    override suspend fun generation(volume: String): Long? = store.generation(volume)
    override suspend fun query(volume: String, sinceGeneration: Long?, afterId: Long?, limit: Int): List<MediaStoreRow> =
      store.query(volume, sinceGeneration, afterId, limit).filter { it.id !in hidden }
    override suspend fun deletedSince(volume: String, generation: Long): List<DeletedRow>? = store.deletedSince(volume, generation)
    override suspend fun allIds(volume: String): LongArray = store.allIds(volume)
    override suspend fun open(row: MediaStoreRow): MediaBytes = store.open(row)
    override fun changes(): Flow<Unit> = store.changes()
    override suspend fun stillThere(volume: String, ids: Collection<Long>, places: Collection<PhonePlace>): List<PointRow> =
      store.stillThere(volume, ids, places).filter { it.row.id !in hidden }
  }

  private fun syncWith(config: PhoneSyncConfig, source: MediaStoreSource = store, pointCheck: MediaStorePointCheck? = store) =
    DefaultPhoneLibrarySync(
      source = source,
      access = access,
      catalog = catalog,
      reads = reads,
      clock = { now },
      monotonicMs = { mono },
      dispatchers = InlineDispatchers,
      config = config,
      pointCheck = pointCheck,
      fileProbe = store,
    )

  private suspend fun lastReconcileAt(): Long? = catalog.mediaStoreCursor(PRIMARY)!!.lastReconcileAt

  @Test
  fun dopoUnRiavvioLeAnnotazioniSuDiscoScelgonoLIntervalloBreve() = runBlocking<Unit> {
    val rows = (1L..3L).map { store.put(photo(it, taken = T0 + it * MINUTE)) }
    val first = newSync()
    first.syncNow(SyncReason.APP_START)
    // Una cancellazione che `deleted_files` non dice: oltre i 30 minuti il confronto la trova e la annota, anche su disco.
    store.deletedFilesEmptyForApps = true
    store.remove(PRIMARY, 1)
    advance(31 * MINUTE)
    first.syncNow(SyncReason.FOREGROUND)
    assertThat(first.stats.snapshot.value.suspectedAbsences).isEqualTo(1)
    val noted = lastReconcileAt()
    assertThat(noted).isEqualTo(now)

    // Il processo riparte: la memoria e' vuota, l'annotazione e' su disco. Tre minuti dopo (oltre i 2 delle annotazioni, sotto i 30 del confronto
    // lento), a generazione ferma, il ritorno in primo piano confronta e la vede mancare in questo processo (FS3-2: la prova al giro dopo).
    val restarted = newSync()
    advance(3 * MINUTE)
    restarted.syncNow(SyncReason.FOREGROUND)
    assertThat(lastReconcileAt()).isEqualTo(now)
    assertThat(stateAt(rows[0])).isEqualTo(LocationState.PRESENT)

    // Il giro dopo, altri tre minuti (sei dalla prima osservazione, oltre i cinque dell'attesa): la prova, ed e' assente.
    advance(3 * MINUTE)
    assertThat(restarted.syncNow(SyncReason.FOREGROUND).vanished).isEqualTo(1)
    assertThat(stateAt(rows[0])).isEqualTo(LocationState.ABSENT)
    assertThat(stateAt(rows[1])).isEqualTo(LocationState.PRESENT)
  }

  @Test
  fun unConfrontoFermatoDaUnOndataNonContaComeFatto() = runBlocking<Unit> {
    val sharp = config.copy(vanishAlarmMin = 2)
    val rows = (1L..3L).map { store.put(photo(it, taken = T0 + it * MINUTE)) }
    syncWith(sharp).syncNow(SyncReason.APP_START)
    // Dopo un riavvio il provider si ricostruisce a generazione ferma e mostra una riga su tre: due mancanti su un vivo e' un'ondata, e con un
    // solo vivo di controllo (ne servono 20) il confronto si ferma senza provare ne' annotare niente.
    store.setSelection(PRIMARY, setOf(1L))
    val sync = syncWith(sharp)
    advance(31 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    assertThat(lastReconcileAt()).isEqualTo(now)
    assertThat(sync.stats.snapshot.value.absencesBlocked).isAtLeast(1)
    assertThat(sync.stats.snapshot.value.suspectedAbsences).isEqualTo(0)

    // Il provider torna completo, la generazione e' sempre quella: il confronto fermato dall'ondata non conta come fatto e il ritorno lo rifa'.
    store.setSelection(PRIMARY, null)
    advance(31 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    val finished = lastReconcileAt()
    assertThat(finished).isEqualTo(now)
    rows.forEach { assertThat(stateAt(it)).isEqualTo(LocationState.PRESENT) }

    // Questo si' e' arrivato in fondo: a generazione ferma il ritorno dopo lo salta (Wave A3).
    advance(31 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    assertThat(lastReconcileAt()).isEqualTo(finished)
  }

  @Test
  fun unRecuperoPuntualeSenzaEsitoScade() = runBlocking<Unit> {
    // Qui il confronto lento ogni 2 minuti: piu' spesso della scadenza (15), cosi' si vede anche il salto dentro la scadenza.
    val quick = config.copy(quickReconcileEvery = 2.minutes, suspectReconcileEvery = null)
    val rebuilding = RebuildingStore(store)
    // Gli stessi byte (un JPEG per il controllo della firma) prima e dopo il ripristino.
    val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + Random(3).nextBytes(3_996)
    val original = store.put(photo(3, taken = T0 + 3 * MINUTE), content = bytes)
    (1L..2L).forEach { store.put(photo(it, taken = T0 + it * MINUTE)) }
    val sync = syncWith(quick, source = rebuilding, pointCheck = rebuilding)
    sync.syncNow(SyncReason.APP_START)
    // IMG_3.jpg cancellata (detta da `deleted_files`, provata subito): assente.
    advance(3 * MINUTE)
    store.remove(PRIMARY, 3)
    assertThat(sync.syncNow(SyncReason.CONTENT_CHANGE).vanished).isEqualTo(1)
    assertThat(stateAt(original)).isEqualTo(LocationState.ABSENT)

    // Torna nello stesso posto con un `_ID` nuovo (ripristinata da un'altra app), ma il provider e' in ricostruzione: l'`_ID` 7 e' nell'elenco,
    // non ancora nelle query ne' nel controllo puntuale. Il confronto chiede il controllo puntuale per il recupero e non trova niente.
    rebuilding.hidden += 7L
    store.put(photo(7, taken = T0 + 3 * MINUTE, name = original.displayName, modified = original.dateModifiedMs), content = bytes)
    advance(3 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    val checked = lastReconcileAt()
    assertThat(checked).isEqualTo(now)
    assertThat(stateAt(original)).isEqualTo(LocationState.ABSENT)

    // Il provider finisce di ricostruirsi senza che la generazione salga. Dentro la scadenza il confronto fatto a questa generazione vale ancora.
    rebuilding.hidden.clear()
    advance(3 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    assertThat(lastReconcileAt()).isEqualTo(checked)
    assertThat(stateAt(original)).isEqualTo(LocationState.ABSENT)

    // Oltre la scadenza (15 minuti dal controllo) si confronta di nuovo anche a generazione ferma, e il file ripristinato torna presente.
    advance(13 * MINUTE)
    sync.syncNow(SyncReason.FOREGROUND)
    assertThat(lastReconcileAt()).isEqualTo(now)
    assertThat(stateAt(original)).isEqualTo(LocationState.PRESENT)
  }
}
