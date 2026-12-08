package dev.pampa.mycloudgallery.feature.albums

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.albums.tab.ALBUMS_REFRESH_ANNOUNCER_TAG
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabRefresh
import dev.pampa.mycloudgallery.feature.albums.tab.AlbumsTabScreen
import dev.pampa.mycloudgallery.feature.albums.tab.NoAlbumsTabHandlers
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumHost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Audit 7 (cantiere 1): tira per aggiornare anche nella scheda Album. Un aggiornamento alla volta, l'indicatore aperto finche' il lavoro finisce
 * davvero (il tetto e' solo una sicura, e allora l'annuncio dice che continua in sottofondo), il tiro dal bordo alto che lo fa partire e l'esito
 * annunciato a TalkBack.
 */
class AlbumsTabRefreshTest : AlbumsComposeTest() {

  private val tab = AlbumsTabScenes()

  @Test
  fun unAggiornamentoAllaVoltaEIndicatoreApertoFinoAllEsitoVero() = runTest(StandardTestDispatcher()) {
    val done = CompletableDeferred<Unit>()
    var calls = 0
    val refresh = AlbumsTabRefresh(this, work = { calls++; done.await() })

    assertThat(refresh.refresh()).isTrue()
    runCurrent()
    assertThat(refresh.refreshing).isTrue()
    // Un secondo tiro (o il comando del menu) mentre lavora non ne accoda un altro.
    assertThat(refresh.refresh()).isFalse()
    // Ben oltre i 2,5 s di una volta: l'indicatore resta finche' il lavoro non finisce.
    advanceTimeBy(8_000)
    assertThat(refresh.refreshing).isTrue()

    done.complete(Unit)
    advanceUntilIdle()
    assertThat(refresh.refreshing).isFalse()
    assertThat(refresh.outcome).isEqualTo(AlbumsTabRefresh.Outcome.DONE)
    assertThat(calls).isEqualTo(1)
  }

  @Test
  fun unLavoroCheNonTornaChiudeLIndicatoreAlTettoEDiceCheContinua() = runTest(StandardTestDispatcher()) {
    val refresh = AlbumsTabRefresh(this, work = { CompletableDeferred<Unit>().await() })
    refresh.refresh()
    advanceUntilIdle()
    assertThat(refresh.refreshing).isFalse()
    assertThat(refresh.outcome).isEqualTo(AlbumsTabRefresh.Outcome.STILL_RUNNING)
  }

  @Test
  fun tirandoDalBordoAltoLaSchedaSiAggiorna() {
    var calls = 0
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    try {
      val refresh = AlbumsTabRefresh(scope, work = { calls++ })
      show { AlbumHost { AlbumsTabScreen(tab.almostEmpty(), tab.scenes.thumbnails.thumbnails, NoAlbumsTabHandlers, refresh = refresh) } }
      composeRule.waitForIdle()

      // Un dito che scende piano con la lista in cima, e si alza fermo: il tira-per-aggiornare della pagina.
      composeRule.onRoot().performTouchInput {
        val start = Offset(width * 0.5f, height * 0.3f)
        down(start)
        for (i in 1..40) {
          moveTo(start + Offset(0f, height * 0.4f * i / 40))
          advanceEventTime(16)
        }
        repeat(6) { move(); advanceEventTime(16) }
        up()
      }
      composeRule.waitForIdle()
      composeRule.mainClock.advanceTimeBy(3_000)
      composeRule.waitForIdle()

      assertThat(calls).isEqualTo(1)
      assertThat(refresh.refreshing).isFalse()
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun lAggiornamentoSiAnnunciaATalkBackAllInizioEAllaFine() {
    val gate = CompletableDeferred<Unit>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    try {
      val refresh = AlbumsTabRefresh(scope, work = { gate.await() })
      show { AlbumHost { AlbumsTabScreen(tab.almostEmpty(), tab.scenes.thumbnails.thumbnails, NoAlbumsTabHandlers, refresh = refresh) } }
      composeRule.waitForIdle()
      // Lo spinner gira finche' il lavoro non finisce: l'orologio si muove a mano, un fotogramma alla volta.
      composeRule.mainClock.autoAdvance = false

      composeRule.runOnUiThread { refresh.refresh() }
      composeRule.waitForIdle()
      composeRule.mainClock.advanceTimeByFrame()
      composeRule.mainClock.advanceTimeByFrame()
      composeRule.waitForIdle()
      val running = composeRule.onNodeWithTag(ALBUMS_REFRESH_ANNOUNCER_TAG, useUnmergedTree = true).fetchSemanticsNode()
      assertThat(running.config[SemanticsProperties.ContentDescription]).containsExactly("Aggiornamento in corso")

      composeRule.runOnUiThread { gate.complete(Unit) }
      composeRule.waitForIdle()
      composeRule.mainClock.advanceTimeByFrame()
      composeRule.mainClock.advanceTimeByFrame()
      composeRule.waitForIdle()
      assertThat(refresh.refreshing).isFalse()
      val done = composeRule.onNodeWithTag(ALBUMS_REFRESH_ANNOUNCER_TAG, useUnmergedTree = true).fetchSemanticsNode()
      assertThat(done.config[SemanticsProperties.ContentDescription]).containsExactly("Album aggiornati")
    } finally {
      scope.cancel()
    }
  }
}
