package dev.pampa.mycloudgallery.core.mediastore.android

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.ChangedRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreChange
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audit 7 (cantiere 1): l'URI dell'avviso del MediaStore non si butta. La riga indicata ([AndroidMediaStoreSource.changedRowOf]) esce sul
 * **fronte di salita** ([leadingEdge]): subito, senza la finestra fissa da 1,5 s; una raffica ravvicinata si accorpa in un'uscita per finestra.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LiveChangesTest {

  private val window = 250.milliseconds

  private class Emitted(val atMs: Long, val change: MediaStoreChange)

  @Test
  fun ilPrimoAvvisoEsceSubitoSenzaAspettareLaFinestra() = runTest {
    val upstream = MutableSharedFlow<ChangedRow>(extraBufferCapacity = 64)
    val out = mutableListOf<Emitted>()
    backgroundScope.launch { upstream.leadingEdge(window).collect { out += Emitted(currentTime, it) } }
    runCurrent()

    advanceTimeBy(5_000)
    upstream.emit(ChangedRow("external_primary", 42))
    runCurrent()

    assertThat(out).hasSize(1)
    assertThat(out[0].atMs).isEqualTo(5_000L)
    assertThat(out[0].change.rows).containsExactly(ChangedRow("external_primary", 42))
  }

  @Test
  fun unaRafficaRavvicinataSiAccorpaEPoiIlProssimoEsceDiNuovoSubito() = runTest {
    val upstream = MutableSharedFlow<ChangedRow>(extraBufferCapacity = 64)
    val out = mutableListOf<Emitted>()
    backgroundScope.launch { upstream.leadingEdge(window).collect { out += Emitted(currentTime, it) } }
    runCurrent()

    // Lo scatto (inserimento IS_PENDING) esce subito; la pubblicazione e i due screenshot che seguono si accorpano.
    upstream.emit(ChangedRow(null, 1))
    runCurrent()
    advanceTimeBy(40)
    upstream.emit(ChangedRow(null, 1))
    advanceTimeBy(40)
    upstream.emit(ChangedRow(null, 2))
    upstream.emit(ChangedRow(null, 3))
    runCurrent()
    assertThat(out).hasSize(1)
    advanceTimeBy(window.inWholeMilliseconds)
    runCurrent()
    assertThat(out).hasSize(2)
    assertThat(out[1].atMs).isEqualTo(window.inWholeMilliseconds)
    assertThat(out[1].change.rows).containsExactly(ChangedRow(null, 1), ChangedRow(null, 2), ChangedRow(null, 3))

    // Una finestra vuota chiude la raffica: il prossimo avviso esce subito.
    advanceTimeBy(2_000)
    val before = currentTime
    upstream.emit(ChangedRow(null, 9))
    runCurrent()
    assertThat(out).hasSize(3)
    assertThat(out[2].atMs).isEqualTo(before)
  }

  @Test
  fun unaRafficaLungaEsceUnaVoltaPerFinestraMaiRimandataAllInfinito() = runTest {
    val upstream = MutableSharedFlow<ChangedRow>(extraBufferCapacity = 64)
    val out = mutableListOf<Emitted>()
    backgroundScope.launch { upstream.leadingEdge(window).collect { out += Emitted(currentTime, it) } }
    runCurrent()

    // 50 foto di un invio, una ogni 20 ms (un secondo intero).
    for (i in 1L..50L) {
      upstream.emit(ChangedRow("external_primary", i))
      runCurrent()
      advanceTimeBy(20)
    }
    advanceTimeBy(2 * window.inWholeMilliseconds)
    runCurrent()

    // Tutte le righe escono, in poche uscite (la prima subito, poi una per finestra), nessuna perduta.
    assertThat(out.flatMap { it.change.rows }.map { it.id }.toSet()).isEqualTo((1L..50L).toSet())
    assertThat(out.size).isAtMost(1 + (1_000 / window.inWholeMilliseconds).toInt() + 1)
    assertThat(out[0].atMs).isEqualTo(0L)
    out.zipWithNext().forEach { (a, b) -> assertThat(b.atMs - a.atMs).isAtMost(window.inWholeMilliseconds) }
  }

  @Test
  fun lUriDellAvvisoDiceLaRiga() {
    fun row(uri: String) = AndroidMediaStoreSource.changedRowOf(Uri.parse(uri))
    assertThat(row("content://media/external_primary/images/media/42")).isEqualTo(ChangedRow("external_primary", 42))
    assertThat(row("content://media/external_primary/video/media/7")).isEqualTo(ChangedRow("external_primary", 7))
    // L'alias di tutti i volumi esterni: la riga si cerca su ogni volume montato.
    assertThat(row("content://media/external/images/media/5")).isEqualTo(ChangedRow(null, 5))
    assertThat(row("content://media/external/file/9")).isEqualTo(ChangedRow(null, 9))
    assertThat(row("content://media/external/images/media/5?limit=1")).isEqualTo(ChangedRow(null, 5))
  }

  @Test
  fun unAvvisoSenzaRigaNonEsceQui() {
    fun row(uri: String?) = AndroidMediaStoreSource.changedRowOf(uri?.let(Uri::parse))
    assertThat(row(null)).isNull()
    assertThat(row("content://media/external/images/media")).isNull()
    assertThat(row("content://media/external")).isNull()
    assertThat(row("content://media/external_primary/images/media/abc")).isNull()
    assertThat(row("content://media/external_primary/images/media/0")).isNull()
    assertThat(row("content://media/external_primary/audio/media/3")).isNull()
    assertThat(row("content://altro/external/images/media/3")).isNull()
  }
}
