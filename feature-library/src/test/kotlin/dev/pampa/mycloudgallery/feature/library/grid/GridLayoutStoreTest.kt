package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.CatalogChange
import dev.pampa.mycloudgallery.core.database.entity.IndexRow
import dev.pampa.mycloudgallery.core.library.contract.GridLayout
import dev.pampa.mycloudgallery.core.library.contract.GridLayoutEngine
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.GridSpec
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.data.CatalogTimelineRepository
import dev.pampa.mycloudgallery.core.library.data.TimelineSource
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.TimelineIndexReader
import dev.pampa.mycloudgallery.core.library.layout.TimelineLayoutEngine
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 5B (audit 4): i layout della griglia e gli aggiornamenti "solo flag". Durante il backup ogni file messo al sicuro cambiava l'indice e
 * la griglia ricalcolava i quattro layout (Anni, Mesi, Giorni, Comodo); ora una vista che cambia solo i flag tiene i layout pronti, e una vista
 * piccola impagina sul posto solo il livello che si guarda (gli altri sul dispatcher dei layout).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GridLayoutStoreTest {

  /** Il motore vero, che conta i layout e ricorda su quale thread li ha fatti. */
  private class CountingEngine : GridLayoutEngine {
    private val engine = TimelineLayoutEngine()
    val threads: MutableList<Pair<GridLevel, String>> = Collections.synchronizedList(ArrayList())

    override fun layout(view: TimelineView, spec: GridSpec): GridLayout {
      threads += spec.level to threadName()
      return engine.layout(view, spec)
    }
  }

  /** Un catalogo minimo in memoria per il repository: righe, cambiamenti con `seq` +1, riferimenti ai byte del telefono. */
  private class Rows(n: Int) : TimelineSource {
    val rows = LinkedHashMap<String, IndexRow>()
    var seq = 0L
    private val flow = MutableSharedFlow<CatalogChange>(extraBufferCapacity = 256)

    init {
      repeat(n) { k ->
        val id = UUID(7L, k.toLong()).toString()
        rows[id] = IndexRow(id, 1_700_000_000_000L - k * 3_600_000L, 20231114 - k / 24, if (k % 9 == 0) "video" else "photo", "camera", 0,
          if (k % 3 == 0) 750 else 1_333, if (k % 9 == 0) 2_000L else null, null, null, null)
      }
    }

    override val changes: Flow<CatalogChange> get() = flow

    override suspend fun changeSeq(): Long = seq

    override suspend fun buildIndex(): ColumnarTimelineSnapshot =
      TimelineIndexReader.fromRows(rows.values.toList(), seq, emptyMap(), phoneRefs(rows.keys.map { MediaId(it) }))

    override suspend fun indexRows(ids: Collection<MediaId>): List<IndexRow> = ids.mapNotNull { rows[it.value] }

    override suspend fun groupSizes(): Map<String, Int> = emptyMap()

    override suspend fun phoneRefs(ids: Collection<MediaId>): Map<String, MediaRef.Phone> =
      ids.filter { it.value in rows }.associate { it.value to MediaRef.Phone("external_primary", it.value.hashCode().toLong() and 0xffff, "image/jpeg") }

    fun commit(ids: Collection<String>, structural: Boolean) {
      seq++
      check(flow.tryEmit(CatalogChange(seq, ids.mapTo(LinkedHashSet()) { MediaId(it) }, structural)))
    }
  }

  /** Il dispatcher dei layout di fondo: un thread con il suo nome, per dire dove si e' impaginato ogni livello. */
  private val background = Executors.newSingleThreadExecutor { Thread(it, "layout-di-fondo").apply { isDaemon = true } }.asCoroutineDispatcher()

  @After
  fun close() = background.close()

  /** La vista di [filter] quando l'indice e' arrivato a [seq] (la vista si aggiorna subito dopo l'indice: si aspetta lei). */
  private suspend fun CatalogTimelineRepository.viewAt(filter: LibraryFilter, seq: Long): TimelineView =
    withTimeout(10_000) { view(filter).first { it.snapshot.seq >= seq } }

  private fun inputs(view: TimelineView) = GridLayoutInputs(view, GridStyle.SQUARE, widthPx = 1_080, gapPx = 4, densityDp = 2.75f, columns = listOf(12, 8, 4, 3))

  /** Il repository vero sopra [rows]: le viste che pubblica sono quelle che la griglia riceve. */
  private fun <T> withRepository(rows: Rows, block: suspend (CatalogTimelineRepository) -> T): T = runBlocking {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repo = CatalogTimelineRepository(rows, null, scope)
      repo.start()
      block(repo)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun unaVistaCheCambiaSoloIFlag_tieneIQuattroLayoutSenzaRicalcolarli() {
    val rows = Rows(400)
    withRepository(rows) { repo ->
      val engine = CountingEngine()
      val store = GridLayoutStore(engine, background)
      val first = inputs(repo.view(LibraryFilter.ALL).value)
      store.compute(first, GridLevel.DAYS)
      assertThat(engine.threads).hasSize(4)
      val shown = GridLevel.entries.associateWith { store.get(first, it)!! }

      // Il backup mette al sicuro dieci file: solo i flag.
      val safe = rows.rows.keys.take(10)
      for (id in safe) rows.rows[id] = rows.rows.getValue(id).copy(cellFlags = CellFlags.SAFE or CellFlags.ON_NAS)
      rows.commit(safe, structural = false)
      val second = inputs(repo.viewAt(LibraryFilter.ALL, rows.seq))
      assertThat(repo.flagPatches).isEqualTo(1)
      assertThat(second).isNotEqualTo(first)

      // In composizione (prima di qualunque calcolo) i layout ci sono gia', gli stessi oggetti.
      for (level in GridLevel.entries) assertThat(store.get(second, level)).isSameInstanceAs(shown.getValue(level))
      store.compute(second, GridLevel.DAYS)
      assertThat(engine.threads).hasSize(4)
      for (level in GridLevel.entries) assertThat(store.get(second, level)).isSameInstanceAs(shown.getValue(level))

      // Una proporzione cambiata non e' "solo flag": i layout si rifanno.
      val changed = rows.rows.keys.drop(30).first()
      rows.rows[changed] = rows.rows.getValue(changed).copy(aspectMilli = 1_000)
      rows.commit(listOf(changed), structural = false)
      val third = inputs(repo.viewAt(LibraryFilter.ALL, rows.seq))
      assertThat(store.get(third, GridLevel.DAYS)).isNull()
      store.compute(third, GridLevel.DAYS)
      assertThat(engine.threads).hasSize(8)
    }
  }

  @Test
  fun iPreferitiCheCambiano_rifannoILayoutDellaVistaDeiPreferiti() {
    val rows = Rows(200)
    withRepository(rows) { repo ->
      val engine = CountingEngine()
      val store = GridLayoutStore(engine, background)
      val first = inputs(repo.view(LibraryFilter.FAVORITES).value)
      store.compute(first, GridLevel.DAYS)
      val liked = rows.rows.keys.take(3)
      for (id in liked) rows.rows[id] = rows.rows.getValue(id).copy(cellFlags = CellFlags.FAVORITE)
      rows.commit(liked, structural = false)
      // Solo flag per l'indice, ma la vista dei preferiti ha tre celle in piu': il layout di prima non vale.
      val second = inputs(repo.viewAt(LibraryFilter.FAVORITES, rows.seq))
      assertThat(repo.flagPatches).isEqualTo(1)
      assertThat(second.view.size).isEqualTo(3)
      assertThat(store.get(second, GridLevel.DAYS)).isNull()
    }
  }

  @Test
  fun unaVistaPiccola_impaginaSulPostoSoloIlLivelloVisibile_gliAltriSulDispatcher() {
    val rows = Rows(300)
    withRepository(rows) { repo ->
      val engine = CountingEngine()
      val store = GridLayoutStore(engine, background)
      val here = threadName()
      store.compute(inputs(repo.view(LibraryFilter.ALL).value), GridLevel.MONTHS)
      val byLevel = engine.threads.toMap()
      assertThat(byLevel.getValue(GridLevel.MONTHS)).isEqualTo(here)
      for (level in GridLevel.entries - GridLevel.MONTHS) assertThat(byLevel.getValue(level)).isEqualTo("layout-di-fondo")
    }
  }

  /** Wave A1: durante uno scorrimento si impagina solo il livello che si vede; gli altri tre (quelli di un pinch) a griglia ferma. */
  @Test
  fun gliAltriLivelliAspettanoLaGrigliaFerma() {
    val rows = Rows(300)
    withRepository(rows) { repo ->
      val engine = CountingEngine()
      val store = GridLayoutStore(engine, background)
      val current = inputs(repo.view(LibraryFilter.ALL).value)
      val atRest = CompletableDeferred<Unit>()
      coroutineScope {
        val computing = launch { store.compute(current, GridLevel.DAYS) { atRest.await() } }
        withTimeout(10_000) { while (store.get(current, GridLevel.DAYS) == null) delay(5) }
        delay(50)
        // In movimento: c'e' solo il livello visibile.
        assertThat(engine.threads.map { it.first }).containsExactly(GridLevel.DAYS)
        for (level in GridLevel.entries - GridLevel.DAYS) assertThat(store.get(current, level)).isNull()
        // Ferma: arrivano gli altri tre.
        atRest.complete(Unit)
        computing.join()
        assertThat(engine.threads).hasSize(4)
        for (level in GridLevel.entries) assertThat(store.get(current, level)).isNotNull()
      }
    }
  }

  /** Wave A1: con tutti i livelli gia' pronti non si aspetta niente. */
  @Test
  fun conTuttiILivelliProntiNonSiAspetta() {
    val rows = Rows(200)
    withRepository(rows) { repo ->
      val store = GridLayoutStore(CountingEngine(), background)
      val current = inputs(repo.view(LibraryFilter.ALL).value)
      store.compute(current, GridLevel.DAYS)
      var waited = false
      store.compute(current, GridLevel.MONTHS) { waited = true }
      assertThat(waited).isFalse()
    }
  }

  @Test
  fun unLimiteSincronoPiuBasso_mandaSulDispatcherAncheIlLivelloVisibile() {
    val rows = Rows(300)
    withRepository(rows) { repo ->
      val engine = CountingEngine()
      val store = GridLayoutStore(engine, background, syncLimit = 100)
      val current = inputs(repo.view(LibraryFilter.ALL).value)
      assertThat(store.layoutNowIfSmall(current, GridLevel.DAYS)).isNull()
      store.compute(current, GridLevel.DAYS)
      assertThat(engine.threads.map { it.second }.toSet()).containsExactly("layout-di-fondo")
    }
  }
}

/**
 * Il nome del thread di adesso, senza il suffisso che `kotlinx.coroutines` aggiunge in modalita' debug (` @coroutine#N`, attiva con le asserzioni della
 * JVM, come sotto Gradle): il test confronta il thread, non la coroutine.
 */
private fun threadName(): String = Thread.currentThread().name.substringBefore(" @coroutine#")
