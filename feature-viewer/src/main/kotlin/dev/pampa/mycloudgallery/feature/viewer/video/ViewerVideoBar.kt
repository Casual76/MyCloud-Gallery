package dev.pampa.mycloudgallery.feature.viewer.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.pampa.mycloudgallery.core.designsystem.viewer.GalleryVideoBar

/**
 * La barra del video del viewer (play, tempo, scorrimento, audio) **con il suo stato del lettore** (Cantiere 5A, Wave 2A): il battito della posizione
 * (`Media3ViewerPlayer`, ogni 250 ms mentre il video va) ricompone solo questa barra, non l'overlay del viewer che la contiene (barre, note, menu ⋮,
 * pannello informazioni). L'overlay legge del lettore solo cio' che gli serve ([collectChromeFacts]).
 *
 * **Il caricato (Wave 3, Cantiere 8).** La pista mostra fin dove il lettore ha gia' il video ([PlayerUiState.bufferedFraction]): un video del NAS
 * che arriva a pezzi si vede arrivare, e si sa fin dove si puo' scorrere senza attese. Un video del telefono e' tutto li': nessuna parte caricata.
 *
 * **Scorrere.** Mentre il dito trascina, il video si ferma e cerca il fotogramma chiave piu' vicino; al rilascio cerca quello esatto e, se andava,
 * riparte (come in Foto).
 */
@Composable
internal fun ViewerVideoBar(playback: ViewerPlayback, backdrop: GlassBackdropState, modifier: Modifier = Modifier) {
  val ui = playback.collectPlayerState()
  val player = playback.player
  var scrubWasPlaying by remember { mutableStateOf<Boolean?>(null) }
  GalleryVideoBar(
    positionMs = ui.positionMs,
    durationMs = ui.durationMs,
    playing = ui.playing,
    ended = ui.ended,
    backdrop = backdrop,
    onPlayPause = { if (ui.playing) player?.pause() else player?.play() },
    onScrub = { position ->
      if (scrubWasPlaying == null) {
        scrubWasPlaying = ui.playing
        if (ui.playing) player?.pause()
      }
      player?.seekTo(position, exact = false)
    },
    onScrubFinished = { position ->
      player?.seekTo(position, exact = true)
      if (scrubWasPlaying == true) player?.play()
      scrubWasPlaying = null
    },
    modifier = modifier,
    muted = if (ui.hasAudio) ui.muted else null,
    onToggleMute = { player?.setMuted(!ui.muted) },
    // Wave 3 (Cantiere 8): la parte del video gia' caricata dal lettore Media3 (`Player.bufferedPosition`), disegnata sulla pista.
    buffered = ui.bufferedFraction,
  )
}
