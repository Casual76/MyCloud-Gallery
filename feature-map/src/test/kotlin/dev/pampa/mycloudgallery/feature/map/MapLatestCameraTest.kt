package dev.pampa.mycloudgallery.feature.map

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.map.contract.GeoBox
import dev.pampa.mycloudgallery.core.map.contract.GeoE6
import dev.pampa.mycloudgallery.core.map.noop.NoMapRegions
import dev.pampa.mycloudgallery.core.map.testing.FakeMapNetworkState
import dev.pampa.mycloudgallery.core.map.testing.InMemoryMapSettings
import dev.pampa.mycloudgallery.core.map.contract.MapNetwork
import dev.pampa.mycloudgallery.feature.map.contract.NoMapMediaPositions
import dev.pampa.mycloudgallery.feature.map.map.MapController
import dev.pampa.mycloudgallery.feature.map.map.MapViewport
import dev.pampa.mycloudgallery.feature.map.map.PlacedBubble
import dev.pampa.mycloudgallery.feature.map.support.FakeMapPoints
import dev.pampa.mycloudgallery.feature.map.support.MapRig
import dev.pampa.mycloudgallery.feature.map.support.TestPlaceNames
import dev.pampa.mycloudgallery.feature.map.ui.FinalFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave 2C, la mappa durante pan e zoom veloci: le bolle si calcolano con `collectLatest`. Un calcolo per una camera gia' superata si annulla appena arriva
 * quella nuova (anche se e' fermo nel filtro dei Nascosti) e le sue bolle **non arrivano mai** sulla mappa; quelle della camera nuova non aspettano in coda.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MapLatestCameraTest {

  private val rig = MapRig()

  private val world = GeoBox(-180_000_000, -85_000_000, 180_000_000, 85_000_000)

  private fun viewport(zoom: Double) = MapViewport(GeoE6(43_000_000, 12_000_000), zoom, world, 412, 892)

  private fun TestScope.controller(mask: HiddenMask) = MapController(
    points = FakeMapPoints(rig.ready), settings = InMemoryMapSettings(), regions = NoMapRegions, network = FakeMapNetworkState(MapNetwork.WIFI),
    names = TestPlaceNames(), filter = FinalFilter(mask), positions = NoMapMediaPositions, snapshot = rig.visibility.snapshot, scope = backgroundScope,
    compute = UnconfinedTestDispatcher(testScheduler),
  )

  /** Una bolla per quello che si vede (cella, copertina, conto, nome, punto): `PlacedBubble` non ha un'uguaglianza per valore. */
  private fun List<PlacedBubble>.seen(): List<Any> = map { it.bubble to it.at }

  /** Le bolle di [zoom] calcolate da una mappa senza intoppi: il riferimento. */
  private fun TestScope.reference(zoom: Double): List<Any> {
    val c = controller(rig.visibility)
    runCurrent()
    c.onIdle(viewport(zoom))
    runCurrent()
    return c.ui.value.bubbles.seen()
  }

  @Test
  fun leBolleDiUnaCameraGiaSuperataNonArrivanoMaiEQuelleNuoveNonAspettano() = runTest {
    val far = reference(3.0)
    val near = reference(6.0)
    assertThat(far).isNotEmpty()
    assertThat(near).isNotEmpty()
    assertThat(far).isNotEqualTo(near)

    // Il filtro dei Nascosti della prima camera resta fermo (la Libreria lenta) finche' non lo si libera.
    val gate = CompletableDeferred<Unit>()
    var armed = false
    var stuck = 0
    val slow = HiddenMask { ids ->
      if (armed) {
        armed = false
        stuck++
        gate.await()
      }
      rig.visibility.hiddenAmong(ids)
    }
    val controller = controller(slow)
    runCurrent()
    val published = ArrayList<List<Any>>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      controller.ui.map { it.bubbles }.distinctUntilChanged().collect { published += it.seen() }
    }

    armed = true
    controller.onIdle(viewport(3.0))
    runCurrent()
    assertThat(stuck).isEqualTo(1)
    assertThat(controller.ui.value.bubbles).isEmpty()

    // Lo zoom va avanti: la camera nuova non aspetta quella vecchia.
    controller.onIdle(viewport(6.0))
    runCurrent()
    assertThat(controller.ui.value.bubbles.seen()).isEqualTo(near)

    // Il filtro vecchio si libera: il suo calcolo era gia' annullato, le sue bolle non arrivano.
    gate.complete(Unit)
    runCurrent()
    assertThat(controller.ui.value.bubbles.seen()).isEqualTo(near)
    assertThat(published).doesNotContain(far)
    assertThat(published.last()).isEqualTo(near)
  }

  @Test
  fun tanteSosteDiFilaPartonoSubitoEArrivaSoloLUltima() = runTest {
    val last = reference(6.0)
    var asked = 0
    val gate = CompletableDeferred<Unit>()
    val slow = HiddenMask { ids ->
      asked++
      gate.await()
      rig.visibility.hiddenAmong(ids)
    }
    val controller = controller(slow)
    runCurrent()
    // Dieci soste di fila mentre la Libreria e' lenta, poi l'ultima: ogni camera parte subito (annullando quella prima), nessuna aspetta in coda.
    for (step in 0 until 10) {
      controller.onIdle(viewport(3.0 + step * 0.25))
      runCurrent()
    }
    controller.onIdle(viewport(6.0))
    runCurrent()
    assertThat(asked).isEqualTo(11)
    assertThat(controller.ui.value.bubbles).isEmpty()

    gate.complete(Unit)
    runCurrent()
    // Solo l'ultima camera arriva sulla mappa.
    assertThat(controller.ui.value.bubbles.seen()).isEqualTo(last)
  }
}
