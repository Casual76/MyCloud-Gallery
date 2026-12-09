package dev.pampa.mycloudgallery.feature.viewer

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.viewer.page.ZoomableMediaState
import dev.pampa.mycloudgallery.feature.viewer.video.Media3ViewerPlayer
import dev.pampa.mycloudgallery.feature.viewer.video.PlayerChromeFacts
import dev.pampa.mycloudgallery.feature.viewer.video.PlayerSurfaceFacts
import dev.pampa.mycloudgallery.feature.viewer.video.PlayerUiState
import dev.pampa.mycloudgallery.feature.viewer.video.ViewerBufferSpec
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 5A (Wave 2A): il lettore che parte subito e le parti del viewer che non si ricompongono per niente.
 *  - `DefaultLoadControl` del viewer: parte con 250-500 ms di video pronto, riparte con 500-1000 ms, tiene in memoria quanto il telefono regge;
 *  - i tasselli dello zoom si accendono solo oltre 1,05x;
 *  - cio' che la pagina e l'overlay leggono del lettore non cambia con la posizione (il battito da 250 ms tocca solo la barra del video).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(UnstableApi::class)
class ViewerFluidPlaybackTest {

  // --- Il buffer del lettore -------------------------------------------------------------------------------------------

  @Test
  fun ilLettorePartePrimaDelDefaultDiMedia3() {
    for (spec in listOf(ViewerBufferSpec.Standard, ViewerBufferSpec.LowMemory)) {
      assertThat(spec.bufferForPlaybackMs).isIn(250..500)
      assertThat(spec.bufferForPlaybackAfterRebufferMs).isIn(500..1_000)
      assertThat(spec.bufferForPlaybackMs).isLessThan(DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS)
      assertThat(spec.bufferForPlaybackAfterRebufferMs).isLessThan(DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
      assertThat(spec.maxBufferMs).isAtLeast(spec.minBufferMs)
      // Le regole di Media3 valgono: il LoadControl si costruisce.
      assertThat(spec.toLoadControl()).isNotNull()
    }
  }

  @Test
  fun inFasciaBassaIlLettoreTieneMenoMemoria() {
    val low = ViewerBufferSpec.of(lowMemory = true)
    val standard = ViewerBufferSpec.of(lowMemory = false)

    assertThat(low).isEqualTo(ViewerBufferSpec.LowMemory)
    assertThat(standard).isEqualTo(ViewerBufferSpec.Standard)
    assertThat(low.targetBufferBytes).isLessThan(standard.targetBufferBytes)
    assertThat(low.maxBufferMs).isLessThan(standard.maxBufferMs)
    // Ragionevoli per la RAM: mai i 50 s e i 130 MB dello streaming di serie.
    assertThat(standard.maxBufferMs).isAtMost(30_000)
    assertThat(standard.targetBufferBytes).isAtMost(64 * 1024 * 1024)
  }

  @Test
  fun unBufferCheNonRispettaLeRegoleDiMedia3NonSiCostruisce() {
    assertThrows(IllegalArgumentException::class.java) {
      ViewerBufferSpec(minBufferMs = 300, maxBufferMs = 30_000, bufferForPlaybackMs = 400, bufferForPlaybackAfterRebufferMs = 200, targetBufferBytes = 1)
    }
    assertThrows(IllegalArgumentException::class.java) {
      ViewerBufferSpec(minBufferMs = 15_000, maxBufferMs = 10_000, bufferForPlaybackMs = 400, bufferForPlaybackAfterRebufferMs = 800, targetBufferBytes = 1)
    }
  }

  @Test
  fun ilLettoreVeroUsaIlBufferDelTelefono() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val player = Media3ViewerPlayer(context)

    assertThat(player.bufferSpec).isEqualTo(ViewerBufferSpec.of(ViewerImageBudget.isLowMemory(context)))
    player.release()
  }

  // --- I tasselli non si aprono scorrendo -------------------------------------------------------------------------------

  @Test
  fun iTasselliAspettanoLaPaginaFermaA1x() {
    // Piu' lungo di un passaggio di pagina in uno scorrimento (le pagine di un fling restano correnti per poche decine di ms), piu' corto di quanto
    // serve per decidere di ingrandire: la pagina su cui ci si ferma ha i tasselli pronti prima del primo pizzico. Il passaggio avviene a 1x
    // (ViewerTilesTest lo prova a fondo con gli otto orientamenti).
    assertThat(ZoomableMediaState.TilesSettleMillis).isAtLeast(300L)
    assertThat(ZoomableMediaState.TilesSettleMillis).isAtMost(800L)
  }

  // --- Il battito del lettore -----------------------------------------------------------------------------------------

  @Test
  fun laPosizioneDelVideoNonCambiaCioCheLaPaginaELOverlayLeggono() {
    val start = PlayerUiState(positionMs = 0L, durationMs = 60_000L, playing = true, firstFrame = true, videoWidth = 1920, videoHeight = 1080)
    val later = start.copy(positionMs = 250L)

    // Le parti scelte dalla pagina e dall'overlay sono uguali: Compose non le vede cambiare a ogni battito.
    fun surface(s: PlayerUiState) = PlayerSurfaceFacts(s.firstFrame, s.videoWidth, s.videoHeight)
    fun chrome(s: PlayerUiState) = PlayerChromeFacts(s.problem, s.firstFrame)
    assertThat(surface(later)).isEqualTo(surface(start))
    assertThat(chrome(later)).isEqualTo(chrome(start))
    assertThat(surface(start).aspect).isWithin(0.001f).of(16f / 9f)
    // Il primo fotogramma, invece, si vede.
    assertThat(surface(start.copy(firstFrame = false))).isNotEqualTo(surface(start))
  }
}
