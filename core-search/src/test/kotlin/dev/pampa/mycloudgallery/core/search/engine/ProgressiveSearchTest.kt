package dev.pampa.mycloudgallery.core.search.engine

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.AiTextRecord
import dev.pampa.mycloudgallery.core.database.CellContent
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.search.contract.PlaceLookup
import dev.pampa.mycloudgallery.core.search.contract.SearchRequest
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.index.CellKeys
import dev.pampa.mycloudgallery.core.search.index.InMemoryTextRows
import dev.pampa.mycloudgallery.core.search.index.ListCellKeys
import dev.pampa.mycloudgallery.core.search.index.LocalAiIndex
import dev.pampa.mycloudgallery.core.search.index.TextRowStore
import dev.pampa.mycloudgallery.core.search.index.key
import dev.pampa.mycloudgallery.core.search.index.ocrBody
import dev.pampa.mycloudgallery.core.search.testing.FakeSearchData
import dev.pampa.mycloudgallery.core.search.testing.FixedToday
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Wave 2C — LA RICERCA PROGRESSIVA: aprire l'indice non aspetta piu' la riconciliazione del testo letto (le righe SQL riscritte dal registro, lenta su un
 * archivio grande). Date, tipi, luoghi e il testo gia' nelle righe rispondono subito; il testo che si sta allineando arriva dopo e, grazie a
 * `SearchData.contentVersion` e a [LiveResults.live], si fonde da solo nei risultati in vista.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressiveSearchTest {
  @get:Rule val temp = TemporaryFolder()

  /** Le righe SQL del testo con la riscrittura ferma a un cancello: la riconciliazione "lenta" finche' la prova non la lascia andare. */
  private class SlowRows(val rows: InMemoryTextRows = InMemoryTextRows()) : TextRowStore by rows {
    val gate = CompletableDeferred<Unit>()
    var replaces = 0

    override suspend fun replace(records: List<AiTextRecord>) {
      replaces++
      gate.await()
      rows.replace(records)
    }
  }

  private val library = SyntheticLibrary(seed = 17, count = 60)
  private val snapshot = library.snapshot

  /** La cella `i` ha la chiave `i`. */
  private fun cells() = ListCellKeys((0 until snapshot.size).map { CellContent(it + 1L, snapshot.idAt(it), listOf(key(it)), emptyList()) })

  /** Un indice con il testo "scontrino farmacia" sulla cella [cell] nel registro, ma con la riga SQL persa (va riconciliata alla riapertura). */
  private suspend fun preparedDir(cell: Int): File {
    val dir = temp.newFolder()
    val rows = InMemoryTextRows()
    LocalAiIndex(dir, rows).also { index ->
      index.open()
      index.saveText(key(cell), ocrBody("scontrino farmacia"))
      index.close()
    }
    return dir
  }

  private fun ids(r: SearchResults): List<MediaId> = (0 until r.confident.size).map { r.confident.snapshot.idAt(r.confident.snapshotIndex(it)) }

  @Test
  fun lApertura_NonAspettaLaRiconciliazioneDelTesto_EPoiLaFaABlocchi() = runTest {
    val dir = preparedDir(cell = 5)
    val slow = SlowRows()
    val index = LocalAiIndex(dir, slow)

    // Si apre subito: nessuna riga riscritta, il testo e' nel registro (scelto) ma non ancora nelle righe.
    index.open(deferTextReconcile = true)
    assertThat(slow.replaces).isEqualTo(0)
    assertThat(index.textsPending).isTrue()
    assertThat(slow.rows.matches(listOf(listOf("farmacia"))).all).isEmpty()
    val before = index.contentVersion.value

    val reconcile = launch { index.reconcileTexts() }
    runCurrent()
    assertThat(slow.replaces).isEqualTo(1)
    assertThat(reconcile.isActive).isTrue()

    slow.gate.complete(Unit)
    runCurrent()
    assertThat(reconcile.isCompleted).isTrue()
    assertThat(index.textsPending).isFalse()
    assertThat(slow.rows.matches(listOf(listOf("farmacia"))).all).containsExactly(key(5))
    // Il testo ritrovato e' cercabile: la versione del contenuto cresce (Cerca rifa' la ricerca in vista).
    assertThat(index.contentVersion.value).isGreaterThan(before)
    index.close()
  }

  @Test
  fun dateETipiRispondonoSubito_MentreIlTestoSiAllinea_EPoiIlTestoSiFondeDaSolo() = runTest {
    val textCell = 5
    val dir = preparedDir(textCell)
    val slow = SlowRows()
    val index = LocalAiIndex(dir, slow)
    val keys = CellKeys(cells())
    val base = FakeSearchData(snapshot)
    val data = IndexSearchData(base, keys, index)
    val engine = LocalSearchEngine(data, index, keys, slow, EmbedderQueryEmbedding(null), FixedToday(), LibraryPlaces(PlaceLookup { null }))

    index.open(deferTextReconcile = true)
    val reconcile = launch { index.reconcileTexts() }
    runCurrent()
    assertThat(reconcile.isActive).isTrue()

    // Riconciliazione ancora ferma: "video" risponde subito, per intero.
    val videos = (0 until snapshot.size).count { snapshot.kindAt(it) == MediaKind.VIDEO }
    assertThat(engine.search(SearchRequest("video")).confident.size).isEqualTo(videos)
    // Il testo da allineare non c'e' ancora (nessuna attesa, nessun errore).
    val first = engine.search(SearchRequest("farmacia"))
    assertThat(ids(first)).doesNotContain(snapshot.idAt(textCell))

    // La ricerca resta in vista e segue il contenuto: quando la riconciliazione finisce, il testo si fonde da solo.
    val seen = ArrayList<SearchResults>()
    backgroundScope.launch {
      LiveResults.live(first, data, since = null, quietMillis = 300, maxWaitMillis = 1_000) { engine.search(SearchRequest("farmacia")) }
        .collect { seen += it }
    }
    runCurrent()
    slow.gate.complete(Unit)
    runCurrent()
    assertThat(reconcile.isCompleted).isTrue()
    advanceTimeBy(301)
    runCurrent()
    assertThat(seen).isNotEmpty()
    assertThat(ids(seen.last())).contains(snapshot.idAt(textCell))
    index.close()
  }
}
