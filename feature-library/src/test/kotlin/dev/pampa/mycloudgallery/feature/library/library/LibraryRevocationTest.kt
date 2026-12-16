package dev.pampa.mycloudgallery.feature.library.library

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarAction
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.LocalMediaActions
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.collections.testing.subsetOf
import dev.pampa.mycloudgallery.feature.library.grid.CommandGate
import dev.pampa.mycloudgallery.feature.library.grid.RegisterComponentActivity
import dev.pampa.mycloudgallery.feature.library.grid.showThemed
import dev.pampa.mycloudgallery.feature.library.library.testing.syntheticLibraryState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class LibraryRevocationTest {
  private val compose = createComposeRule()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  @Test
  fun b8r5_p2_aggiungiAdAlbumFiltraAlComandoAncheConLaSelezioneAncoraIntatta() {
    val sent = mutableListOf<Set<MediaId>>()
    val state = syntheticLibraryState(count = 40, commands = object : LibraryCommands {
      override val canAddToAlbum = true
      override fun addToAlbum(ids: Set<MediaId>) { sent += ids }
    })
    val grid = state.grid
    val gate = CommandGate(grid.view)
    grid.view = gate
    val a = gate.snapshot.idAt(0)
    val b = gate.snapshot.idAt(1)
    grid.startSelecting()
    grid.selection.selectAll(listOf(a, b))
    lateinit var album: GalleryBarAction
    compose.showThemed { album = selectionActions(state, {}, {}).last() }
    compose.runOnIdle {
      gate.denied = b
      assertThat(grid.selection.selected.value.ids).containsExactly(a, b)
      album.onClick()
    }
    assertThat(sent).containsExactly(setOf(a))
  }

  @Test
  fun b8r5_leAzioniGiaComposteRicevonoSoloGliIdAncoraAutorizzati() {
    val sent = mutableMapOf<String, Set<MediaId>>()
    val commands = object : LibraryCommands {
      override val canAddToAlbum = true
      override val deletesThroughSafeSheet = true
      override fun addToAlbum(ids: Set<MediaId>) { sent["album"] = ids }
      override fun deleteFromPhoneSafely(ids: Set<MediaId>) { sent["elimina"] = ids }
      override fun share(ids: Set<MediaId>): Boolean {
        sent["condividi"] = ids
        return true
      }
    }
    val actions = object : LocalMediaActions {
      override suspend fun setFavorite(ids: Set<MediaId>, on: Boolean) { sent["preferito"] = ids }
      override suspend fun setHidden(ids: Set<MediaId>, on: Boolean) { sent["nascondi"] = ids }
    }
    val library = syntheticLibraryState(count = 40)
    val grid = library.grid
    val state = LibraryTabState(grid, library.viewerItems, library.viewerImages, 0, 0, commands = commands, actions = actions)
    val snapshot = grid.view.snapshot
    val indices = (0 until snapshot.size).filter { snapshot.groupSizeAt(it) <= 1 }
    val a = snapshot.idAt(indices[0])
    val b = snapshot.idAt(indices[1])
    grid.startSelecting()
    grid.selection.selectAll(listOf(a, b))
    lateinit var bar: List<GalleryBarAction>
    compose.showThemed { bar = selectionActions(state, {}, {}) }
    val before = bar
    compose.runOnIdle {
      grid.view = InMemoryTimelineView(snapshot.subsetOf(indices.take(1), snapshot.seq + 1), LibraryFilter.ALL)
      grid.selection.selectAll(listOf(b))
      requestPhoneDelete(state) { error("Foglio inatteso") }
      before.forEach {
        grid.startSelecting()
        grid.selection.selectAll(listOf(a, b))
        it.onClick()
      }
    }
    compose.waitForIdle()
    assertThat(sent.keys).containsExactly("condividi", "preferito", "nascondi", "album", "elimina")
    for (ids in sent.values) assertThat(ids).containsExactly(a)
  }
}
