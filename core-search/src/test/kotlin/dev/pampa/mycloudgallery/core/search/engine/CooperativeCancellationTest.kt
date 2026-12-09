package dev.pampa.mycloudgallery.core.search.engine

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.index.CancelCheck
import dev.pampa.mycloudgallery.core.search.index.CellKeys
import dev.pampa.mycloudgallery.core.search.index.CellMap
import dev.pampa.mycloudgallery.core.search.index.InMemoryTextRows
import dev.pampa.mycloudgallery.core.search.index.ListCellKeys
import dev.pampa.mycloudgallery.core.search.index.LocalAiIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Wave 2C — LA CANCELLAZIONE COOPERATIVA ([CancelCheck]): una lettera nuova annulla la ricerca vecchia, e il lavoro pesante (candidati, mappa delle celle,
 * punteggi) si ferma **subito**, non a fine scansione. Senza i controlli, una ricerca senza sospensioni vere (tutto in memoria) arrivava fino in fondo
 * anche se nessuno la aspettava piu', rubando il processore a quella nuova.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CooperativeCancellationTest {
  @get:Rule val temp = TemporaryFolder()

  @Test
  fun unaRicercaAnnullataSiFermaAMetaScansione_ENonArrivaInFondo() = runTest {
    val fixture = EngineFixture(temp.newFolder(), SyntheticLibrary(seed = 9, count = COUNT))
    fixture.open()
    val base = fixture.snapshot
    var reads = 0
    lateinit var search: Job
    // Il tipo di ogni cella si legge una volta per cella ("video"): alla centesima lettura l'utente ha gia' scritto un'altra lettera.
    fixture.data.snapshot.value = object : TimelineSnapshot by base {
      override fun kindAt(i: Int): MediaKind {
        if (++reads == 100) search.cancel()
        return base.kindAt(i)
      }
    }
    val engine = fixture.engine(embedder = null)
    var finished = false
    search = launch {
      engine.search(SearchRequest("video"))
      finished = true
    }
    runCurrent()
    search.join()

    assertThat(search.isCancelled).isTrue()
    assertThat(finished).isFalse()
    // Si e' fermata al primo controllo dopo l'annullamento, molto prima della fine della Libreria.
    assertThat(reads).isAtMost(100 + CancelCheck.EVERY)
    assertThat(reads).isLessThan(COUNT / 4)

    // Il motore e' sano: la ricerca dopo arriva in fondo e trova i video.
    fixture.data.snapshot.value = base
    val videos = (0 until base.size).count { base.kindAt(it) == MediaKind.VIDEO }
    assertThat(engine.search(SearchRequest("video")).confident.size).isEqualTo(videos)
  }

  @Test
  fun laMappaDelleCelleNonSiCostruisceAMetaPerUnaRicercaAnnullata() {
    val library = SyntheticLibrary(seed = 3, count = 5_000)
    val index = LocalAiIndex(temp.newFolder(), InMemoryTextRows())
    val keys = CellKeys(ListCellKeys())
    val cancelled = Job().also { it.cancel() }
    assertThrows(CancellationException::class.java) { CellMap.build(library.snapshot, keys, index, job = cancelled) }
    // Senza annullamento (o fuori dalle coroutine) si costruisce come sempre.
    assertThat(CellMap.build(library.snapshot, keys, index, job = Job()).size).isEqualTo(5_000)
    assertThat(CellMap.build(library.snapshot, keys, index).size).isEqualTo(5_000)
  }

  @Test
  fun ilControlloGuardaSoloOgniTantiGiri() {
    val cancelled = Job().also { it.cancel() }
    // Fra un controllo e l'altro nessun costo: solo ai multipli di EVERY.
    CancelCheck.every(cancelled, 1)
    CancelCheck.every(cancelled, CancelCheck.EVERY - 1)
    assertThrows(CancellationException::class.java) { CancelCheck.every(cancelled, CancelCheck.EVERY) }
    CancelCheck.every(null, 0)
  }

  private companion object {
    const val COUNT = 20_000
  }
}
