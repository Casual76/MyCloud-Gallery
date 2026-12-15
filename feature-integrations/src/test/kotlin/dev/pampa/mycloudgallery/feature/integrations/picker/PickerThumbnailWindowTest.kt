package dev.pampa.mycloudgallery.feature.integrations.picker

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.model.MediaId
import java.util.concurrent.Executors
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave A4, il selettore senza tempeste: la finestra delle miniature segue solo i cambi della prima e dell'ultima cella visibili (non ogni fotogramma di
 * scorrimento) e prepara le richieste fuori dal thread principale; la selezione si allinea al ViewModel solo con cio' che cambia; la posizione di un media fra
 * gli elementi si trova senza scorrere tutta la griglia.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PickerThumbnailWindowTest {

  private val library = PickerSamples.library(count = 40)
  private val items = PickerItems.of(library.items.view.value.snapshot, PickerSamples.request(multiple = true))

  @Test
  fun laFinestraSiMuoveSoloQuandoCambianoLeRighe_nonAOgniFotogramma() = runBlocking {
    val calls = ArrayList<Pair<List<ThumbRequest>, List<ThumbRequest>>>()
    // Come lo scorrimento: lo stesso paio per molti fotogrammi di fila, una griglia vuota (-1) per un attimo, poi righe nuove.
    val frames = flowOf(0 to 5, 0 to 5, 0 to 5, 0 to 5, -1 to -1, -1 to -1, 2 to 7, 2 to 7, 2 to 7, 0 to 5)
    followThumbnailWindow(frames, items, { id -> library.items.refOrNull(id) }, EmptyCoroutineContext) { visible, ahead -> calls += visible to ahead }
    assertThat(calls).hasSize(3)
    val (visible, ahead) = calls.first()
    val withRef = (0..5).filter { library.items.refOrNull(items.idAt(it)) != null }
    assertThat(visible.map { it.key.mediaId }).containsExactlyElementsIn(withRef.map { items.idAt(it) }).inOrder()
    // Una schermata in arrivo dopo l'ultima visibile.
    assertThat(ahead.map { it.key.mediaId }).containsExactlyElementsIn((6..11).filter { library.items.refOrNull(items.idAt(it)) != null }.map { items.idAt(it) }).inOrder()
  }

  @Test
  fun leRichiesteSiPreparanoSulDispatcherDiCalcolo_laFinestraRestaDiChiChiama(): Unit = runBlocking {
    val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "finestra-calcolo") }
    try {
      val refThreads = HashSet<String>()
      val windowThreads = HashSet<String>()
      val caller = Thread.currentThread().name.substringBefore(" @")
      followThumbnailWindow(flowOf(0 to 9, 10 to 19), items, { id ->
        synchronized(refThreads) { refThreads += Thread.currentThread().name.substringBefore(" @") }
        library.items.refOrNull(id)
      }, executor.asCoroutineDispatcher()) { _, _ -> windowThreads += Thread.currentThread().name.substringBefore(" @") }
      assertThat(refThreads).containsExactly("finestra-calcolo")
      assertThat(windowThreads).containsExactly(caller)
      Unit
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun laSelezioneSiAllineaConLaSolaDifferenza() {
    assertThat(selectionDiff(linkedSetOf("a", "b"), linkedSetOf("a", "b"))).isNull()
    assertThat(selectionDiff(emptySet(), emptySet())).isNull()
    // Una scelta in piu' in coda: si aggiunge solo quella.
    val append = selectionDiff(linkedSetOf("a", "b"), linkedSetOf("a", "b", "c")) as SelectionDiff.Patch
    assertThat(append.removed).isEmpty()
    assertThat(append.added).containsExactly("c")
    // Una tolta in mezzo: i numeri delle altre scalano da soli, si toglie solo quella.
    val removal = selectionDiff(linkedSetOf("a", "b", "c"), linkedSetOf("a", "c")) as SelectionDiff.Patch
    assertThat(removal.removed).containsExactly("b")
    assertThat(removal.added).isEmpty()
    // Tolta e aggiunta insieme (un trascinamento): ancora solo la differenza.
    val both = selectionDiff(linkedSetOf("a", "b", "c"), linkedSetOf("a", "c", "d", "e")) as SelectionDiff.Patch
    assertThat(both.removed).containsExactly("b")
    assertThat(both.added).containsExactly("d", "e").inOrder()
    // Le rimaste cambiano ordine (i numeri dei segni): da capo, come prima.
    assertThat(selectionDiff(linkedSetOf("a", "b"), linkedSetOf("b", "a"))).isEqualTo(SelectionDiff.Rebuild)
    // Una nuova prima delle rimaste: non basta aggiungerla in coda.
    assertThat(selectionDiff(linkedSetOf("a", "b"), linkedSetOf("z", "a", "b"))).isEqualTo(SelectionDiff.Rebuild)
  }

  @Test
  fun laPosizioneDiUnMediaSiTrovaSenzaScorrereLaGriglia() {
    assertThat(items.size).isAtLeast(10)
    for (position in 0 until items.size) {
      val id = items.idAt(position)
      val linear = (0 until items.size).first { items.idAt(it) == id }
      assertThat(items.positionOf(id)).isEqualTo(linear)
    }
    assertThat(items.positionOf(MediaId("00000000-0000-4000-8000-0000000000ff"))).isEqualTo(-1)
    assertThat(PickerItems.Empty.positionOf(items.idAt(0))).isEqualTo(-1)
  }
}
