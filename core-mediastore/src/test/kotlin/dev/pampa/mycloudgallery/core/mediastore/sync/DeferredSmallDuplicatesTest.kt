package dev.pampa.mycloudgallery.core.mediastore.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audit 7 (coordinamento cantiere 2): niente piu' soglia minima di 64 MiB per gli hash completi rimandati. Una copia **piccola** del telefono
 * rimasta senza hash completo accanto a un gemello per impronta rapida (un `PROBABLE_DUPLICATE`, o due copie che la lettura non ha potuto
 * confrontare) la manutenzione la rilegge e il dubbio si risolve: prima restava "da verificare" per sempre.
 */
@RunWith(AndroidJUnit4::class)
class DeferredSmallDuplicatesTest : PhoneSyncTestBase() {

  /** La soglia della lettura e' quella di sempre (64 MiB); la lettura non rilegge le copie gia' note (come quando il budget del lotto e' finito). */
  override val config = PhoneSyncConfig(batchSize = 3, vanishCap = 2, vanishAlarmMin = 50, maxCandidateHashesPerBatch = 0)

  private fun pass() = DeferredFullHashes(store, access, catalog, db, config, monotonicMs = { mono }, dispatchers = InlineDispatchers)

  @Test
  fun laSogliaDegliHashRimandatiNonEPiuQuellaDellaLettura() {
    val defaults = PhoneSyncConfig()
    assertThat(defaults.deferredFullHashMinBytes).isEqualTo(0L)
    assertThat(defaults.fullHashMaxBytes).isEqualTo(64L * 1024 * 1024)
  }

  @Test
  fun dueCopiePiccoleRimasteInDubbioSiUnisconoInManutenzione() = runBlocking<Unit> {
    val bytes = FakeMediaContent.jpeg(5_000, seed = 11)
    val first = store.put(photo(1, taken = T0, size = 5_000), bytes)
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    // Il gemello arriva dopo: la lettura calcola il suo hash completo ma non puo' rileggere la copia gia' nota, e nel dubbio non unisce.
    val twin = store.put(photo(2, taken = T0 + MINUTE, name = "copia.jpg", path = "Download/", size = 5_000), bytes.copyOf())
    sync.syncNow(SyncReason.CONTENT_CHANGE)
    assertThat(mediaAt(first)).isNotEqualTo(mediaAt(twin))
    assertThat(mediaCount()).isEqualTo(2)

    // 5 KB, ben sotto i 64 MiB: con la soglia di prima la manutenzione non l'avrebbe mai riletta.
    val report = pass().run(5.minutes)

    assertThat(report.hashed).isAtLeast(1)
    assertThat(report.merged).isEqualTo(1)
    assertThat(mediaCount()).isEqualTo(1)
    assertThat(mediaAt(first)).isEqualTo(mediaAt(twin))
    assertThat(pass().run(5.minutes).hashed).isEqualTo(0)
  }
}
