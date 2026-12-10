package dev.pampa.mycloudgallery.feature.viewer.video

import android.app.Application
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.MediaRef
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 3 (Cantiere 8): la barra del video riceve dal lettore Media3 la frazione **gia' caricata** (`GalleryVideoBar(buffered)`, 0..1), da
 * `Player.bufferedPosition`. Funzione pura dello stato del lettore ([PlayerUiState.bufferedFraction]); il caricato cambia con il battito della
 * posizione e non tocca cio' che leggono la pagina e l'overlay (Cantiere 5A: nessuna ricomposizione globale). Revisione della Wave 3 (M8): solo per un
 * video del NAS; un video del telefono e' tutto li' (0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ViewerVideoBufferTest {

  private val nas = PlaybackSource.Nas(MediaRef.Nas(locationId = 7, contentKey = 77, mime = "video/mp4"), Uri.parse("nasmedia://v/7.mp4"))

  private val playing = PlayerUiState(
    source = nas, positionMs = 10_000L, durationMs = 60_000L, playing = true, firstFrame = true, videoWidth = 1920, videoHeight = 1080,
  )

  @Test
  fun unVideoDelTelefonoNonHaParteCaricata() {
    val phone = Uri.parse("content://media/external/video/media/12")
    for (source in listOf(PlaybackSource.Whole(phone), PlaybackSource.Range(phone, 100L, 5_000L), null)) {
      assertThat(playing.copy(source = source, bufferedMs = 30_000L).bufferedFraction).isEqualTo(0f)
      assertThat(playing.copy(source = source, ended = true, playing = false).bufferedFraction).isEqualTo(0f)
    }
  }

  @Test
  fun laFrazioneCaricataEIlBufferSullaDurata() {
    assertThat(playing.copy(bufferedMs = 30_000L).bufferedFraction).isWithin(0.0001f).of(0.5f)
    assertThat(playing.copy(bufferedMs = 60_000L).bufferedFraction).isWithin(0.0001f).of(1f)
  }

  @Test
  fun senzaDurataNonSiDisegnaNiente() {
    assertThat(PlayerUiState(bufferedMs = 5_000L).bufferedFraction).isEqualTo(0f)
  }

  @Test
  fun maiMenoDellaPosizioneEMaiOltreLaFine() {
    // Media3 a volte dice un buffer indietro rispetto alla posizione (subito dopo un salto): cio' che si guarda e' caricato per forza.
    assertThat(playing.copy(bufferedMs = 0L).bufferedFraction).isWithin(0.0001f).of(10_000f / 60_000f)
    assertThat(playing.copy(bufferedMs = 90_000L).bufferedFraction).isEqualTo(1f)
    assertThat(playing.copy(bufferedMs = -1L, positionMs = 0L).bufferedFraction).isEqualTo(0f)
  }

  @Test
  fun aVideoFinitoETuttoCaricato() {
    assertThat(playing.copy(ended = true, playing = false, bufferedMs = 0L).bufferedFraction).isEqualTo(1f)
  }

  @Test
  fun ilCaricatoNonCambiaCioCheLaPaginaELOverlayLeggono() {
    val later = playing.copy(bufferedMs = 42_000L)
    fun surface(s: PlayerUiState) = PlayerSurfaceFacts(s.firstFrame, s.videoWidth, s.videoHeight)
    fun chrome(s: PlayerUiState) = PlayerChromeFacts(s.problem, s.firstFrame)
    assertThat(surface(later)).isEqualTo(surface(playing))
    assertThat(chrome(later)).isEqualTo(chrome(playing))
  }
}
