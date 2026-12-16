package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.GridSpec
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.index.TimelinePatcher
import dev.pampa.mycloudgallery.core.library.layout.TimelineLayoutEngine
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.ThumbHash
import dev.pampa.mycloudgallery.core.places.testing.FakePlaceData
import dev.pampa.mycloudgallery.core.places.testing.FakePlaces
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * I segnaposto ThumbHash attorno a dove si e' si decodificano su un thread di lavoro (`PlaceholderWarmup`): sull'S25
 * (15/10) le celle del livello piu' fitto, al primo pinch, li decodificavano tutti sul thread principale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class GridPlaceholderWarmupTest {

  val composeRule = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(composeRule)

  /** Una cache che conta da quale thread la si chiama; [threadSafe] decide se la griglia la scalda. */
  private class CountingCache(override val threadSafe: Boolean) : PlaceholderCache {
    val fromWorker: MutableSet<ThumbHash> = ConcurrentHashMap.newKeySet()
    val fromMain: MutableSet<ThumbHash> = ConcurrentHashMap.newKeySet()
    private val pixel = ImageBitmap(1, 1)

    override fun image(h: ThumbHash): ImageBitmap {
      if (Looper.myLooper() == Looper.getMainLooper()) fromMain += h else fromWorker += h
      return pixel
    }
  }

  private fun grid(cache: PlaceholderCache, library: SyntheticLibrary): MediaGridState {
    val view = InMemoryTimelineView(library.index(), LibraryFilter.ALL)
    return MediaGridState(
      view = view,
      loader = ControlledThumbnailLoader(),
      placeholders = cache,
      placeNames = FakePlaces(),
      engine = TimelineLayoutEngine(),
      refOf = { library.ref(it) },
      refAt = { _, index -> library.refAt(index) },
    )
  }

  @Test
  fun b8r5_p2_colonneLaSolaAggiuntaPreservaLaSelezioneEUnaSostituzioneRevoca() {
    val state = grid(CountingCache(true), SyntheticLibrary(seed = 1L, count = 500))
    val all = state.view.snapshot as ColumnarTimelineSnapshot
    val b = all.idAt(35)
    val first = FilteredTimelineView(TimelinePatcher.remove(all, listOf(all.idAt(19))), LibraryFilter.ALL)
    state.view = first
    state.onLayoutShown(state.engine.layout(first, spec), first)
    state.selection.toggle(b)
    state.pinching = true
    runBlocking { state.followViews(flowOf(FilteredTimelineView(all, LibraryFilter.ALL)), doseMillis = 0) }
    assertThat(state.interaction.excluded).isNull()
    assertThat(state.selection.selected.value.ids).containsExactly(b)
    val replaced = FilteredTimelineView(TimelinePatcher.remove(all, listOf(b)), LibraryFilter.ALL)
    runBlocking { state.followViews(flowOf(replaced), doseMillis = 0) }
    assertThat(state.interaction.excluded?.invoke(b)).isTrue()
    assertThat(state.selection.isActive).isFalse()
  }

  @Test
  fun b8r5_p2_colonneIlPreriscaldamentoSaltaSoloIThumbHashEsclusi() {
    val cache = CountingCache(true)
    val state = grid(cache, SyntheticLibrary(seed = 1L, count = 500))
    val first = state.view
    val layout = state.engine.layout(first, spec)
    state.onLayoutShown(layout, first)
    state.view = FilteredTimelineView(first.snapshot, LibraryFilter.VIDEOS)
    val target = checkNotNull(PlaceholderWarmup.around(state, layout))
    val expected = target.window.mapNotNull { i ->
      val index = first.snapshotIndex(i)
      if (state.authorizes(first.snapshot.idAt(index))) first.snapshot.thumbHashAt(index) else null
    }.toSet()
    assertThat(expected).isNotEmpty()
    runBlocking(Dispatchers.Default) { target.warm(cache) }
    assertThat(cache.fromWorker).containsExactlyElementsIn(expected)
  }

  private val spec = GridSpec(GridLevel.DAYS, GridStyle.SQUARE, columns = 4, widthPx = 1080, gapPx = 4, densityDp = 2f)

  @Test
  fun iSegnapostoAttornoAlCentroSiScaldanoSuUnThreadDiLavoro() {
    val library = SyntheticLibrary(seed = 1L, count = 2_000, placeIds = FakePlaceData.IDS)
    val cache = CountingCache(threadSafe = true)
    val state = grid(cache, library)
    composeRule.showThemed { MediaGrid(state = state) }

    val target = composeRule.runOnIdle { PlaceholderWarmup.around(state, state.layout!!) }!!
    val view = target.view
    val expected = target.window.mapNotNull { view.snapshot.thumbHashAt(view.snapshotIndex(it)) }.toSet()
    assertThat(expected.size).isGreaterThan(100)
    composeRule.waitUntil(timeoutMillis = 10_000) { cache.fromWorker.containsAll(expected) }
    // Le celle sullo schermo sono dentro la finestra scaldata.
    assertThat(expected).containsAtLeastElementsIn(cache.fromMain)
  }

  @Test
  fun unaCacheNonSicuraFraThreadNonSiTocca() {
    val library = SyntheticLibrary(seed = 1L, count = 2_000, placeIds = FakePlaceData.IDS)
    val cache = CountingCache(threadSafe = false)
    val state = grid(cache, library)
    composeRule.showThemed { MediaGrid(state = state) }
    composeRule.waitForIdle()
    assertThat(cache.fromMain).isNotEmpty()
    assertThat(cache.fromWorker).isEmpty()
  }

  /** Wave A1: la finestra si misura sulla cache (non ne scaccia le voci) e sta quasi tutta dopo la prima cella sullo schermo. */
  @Test
  fun laFinestraSiMisuraSullaCache() {
    assertThat(PlaceholderWarmup.windowFor(null)).isEqualTo(PlaceholderWarmup.Before + PlaceholderWarmup.After)
    assertThat(PlaceholderWarmup.windowFor(512)).isEqualTo(320)
    assertThat(PlaceholderWarmup.windowFor(2048)).isEqualTo(PlaceholderWarmup.MaxWindow)
    assertThat(PlaceholderWarmup.windowFor(16)).isEqualTo(PlaceholderWarmup.MinWindow)
    for (capacity in listOf(256, 512, 1024, 2048)) assertThat(PlaceholderWarmup.windowFor(capacity)).isLessThan(capacity)
  }

  /** Wave A1: durante lo scorrimento rapido la griglia non scalda niente (la maniglia attraversa migliaia di celle); riparte dove si ferma. */
  @Test
  fun duranteLoScorrimentoRapidoNonSiScaldaNiente() {
    val library = SyntheticLibrary(seed = 1L, count = 2_000, placeIds = FakePlaceData.IDS)
    val cache = CountingCache(threadSafe = true)
    val state = grid(cache, library)
    composeRule.runOnIdle { state.fastScrolling = true }
    composeRule.showThemed { MediaGrid(state = state) }
    composeRule.waitForIdle()
    Thread.sleep(200)
    composeRule.waitForIdle()
    assertThat(cache.fromWorker).isEmpty()

    composeRule.runOnIdle { state.fastScrolling = false }
    composeRule.waitUntil(timeoutMillis = 10_000) { cache.fromWorker.isNotEmpty() }
  }
}
