package dev.pampa.mycloudgallery.core.designsystem.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidScrubber
import dev.antigravity.fluidengine.ui.fluid.FluidScrubberFormat
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassRole
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Pause
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow
import dev.antigravity.fluidengine.ui.fluid.icons.Replay
import dev.antigravity.fluidengine.ui.fluid.icons.VolumeOff
import dev.antigravity.fluidengine.ui.fluid.icons.VolumeUp
import dev.pampa.mycloudgallery.core.designsystem.a11y.galleryGlass
import dev.pampa.mycloudgallery.core.designsystem.R
import dev.pampa.mycloudgallery.core.designsystem.chrome.galleryTintOnPhoto
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Le misure della barra del video. */
object GalleryVideoBarDefaults {

  /** La larghezza massima: su un tablet la barra non si allunga fino ai due bordi. */
  val MaxWidth: Dp = 520.dp

  /** Il margine laterale sul telefono. */
  val SideMargin: Dp = 16.dp

  /** La larghezza riservata a un tempo ("1:02:03" sta dentro): i numeri non spostano la barra mentre cambiano. */
  val TimeWidth: Dp = 52.dp
}

/**
 * La barra del video: play/pausa, il tempo, la barra di scorrimento, la durata e l'audio, in una capsula di vetro
 * sopra la foto (`galleryTintOnPhoto`).
 *
 * **Scorrere con precisione.** Mentre il dito trascina la barra, [onScrub] riceve la posizione ad ogni passo e chi
 * ascolta cerca il fotogramma chiave piu' vicino (`CLOSEST_SYNC`: veloce, il video "scorre"); al rilascio
 * [onScrubFinished] riceve la posizione definitiva e chi ascolta cerca il fotogramma esatto. Durante il gesto la
 * barra mostra la posizione del dito, non quella del video, che arriva in ritardo: altrimenti la maniglia
 * tornerebbe indietro sotto il dito a ogni aggiornamento.
 *
 * I tempi sono in cifre tabulari (non ballano) e hanno una larghezza fissa. Ogni tasto ha un bersaglio da 48 dp.
 *
 * Wave 3 (Cantiere 8): la barra di scorrimento e' il `FluidScrubber` dell'engine, fatto per una posizione che **non e' sua** (la
 * possiede il lettore): sotto il dito segue solo il dito, al rilascio resta sul punto lasciato finche' il lettore non ci arriva (niente
 * ritorno indietro, niente lampo), e mostra la parte **gia' caricata** ([buffered]). Un tocco sulla pista, TalkBack ("Indietro di 10
 * secondi", "Avanti di 10 secondi") e la tastiera fanno un salto solo: [onScrubFinished], senza [onScrub] prima. Il tempo a sinistra
 * dice dove sta la maniglia, anche mentre il lettore la raggiunge.
 *
 * @param muted `null` se il video non ha audio: il tasto non compare. Altrimenti lo stato, e [onToggleMute] lo cambia.
 * @param ended a fine video il tasto principale diventa "Rivedi" (riparte da capo).
 * @param buffered la frazione del video gia' caricata (0..1), disegnata sulla pista fra il velo e l'accento; 0 di serie = niente (un
 *   video sul telefono e' tutto li'). Contratto per il viewer (Cantiere 3B): un video dal NAS la passa da Media3 (`bufferedPosition`
 *   su `duration`). Un valore fuori da 0..1 o non finito vale il bordo piu' vicino (o 0).
 */
@Composable
fun GalleryVideoBar(
  positionMs: Long,
  durationMs: Long,
  playing: Boolean,
  backdrop: GlassBackdropState,
  onPlayPause: () -> Unit,
  onScrub: (Long) -> Unit,
  onScrubFinished: (Long) -> Unit,
  modifier: Modifier = Modifier,
  ended: Boolean = false,
  muted: Boolean? = null,
  onToggleMute: () -> Unit = {},
  buffered: Float = 0f,
) {
  val scheme = MaterialTheme.colorScheme
  val duration = durationMs.coerceAtLeast(0L)
  // Il punto sotto il dito mentre trascina, poi quello lasciato finche' il lettore non ci arriva (come la maniglia di FluidScrubber):
  // il tempo a sinistra dice dove sta la maniglia, non dove il lettore e' rimasto.
  var scrub by remember { mutableStateOf<Long?>(null) }
  var held by remember { mutableStateOf<GalleryVideoSeek?>(null) }
  val playerMs = positionMs.coerceIn(0L, duration.coerceAtLeast(positionMs))
  val currentPlayerMs by rememberUpdatedState(playerMs)
  // Il punto lasciato si tiene finche' il lettore non lo raggiunge (GalleryVideoSeek.reached) o per tre secondi al piu', come la maniglia.
  val seek = held
  LaunchedEffect(seek) {
    if (seek == null) return@LaunchedEffect
    withTimeoutOrNull(FluidMotion.ScrubberHoldMillis) { snapshotFlow { currentPlayerMs }.first { seek.reached(it) } }
    held = null
  }
  val shownMs = scrub ?: seek?.target ?: playerMs
  val timeStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TabularFigures)
  val timeText = GalleryVideoTime.format(shownMs)
  val durationText = GalleryVideoTime.format(duration)
  val timeDescription = stringResource(R.string.videobar_time_description, timeText, durationText)
  // Le risorse dalla composizione (`LocalResources`, non `LocalContext`): cambiano con la configurazione e la frase si rifa'.
  val resources = LocalResources.current
  // Il valore a voce del cursore ("0:07 di 2:14"), dal valore che la maniglia mostra: le stesse parole del tempo qui accanto.
  val spoken: FluidScrubberFormat = remember(resources) {
    { shown, range ->
      resources.getString(
        R.string.videobar_time_description,
        GalleryVideoTime.format(shown.toLong()),
        GalleryVideoTime.format(range.endInclusive.toLong()),
      )
    }
  }
  val currentPosition by rememberUpdatedState(playerMs.toFloat())
  val loaded = galleryVideoBuffered(buffered)
  val currentLoaded by rememberUpdatedState(loaded * duration)

  Row(
    modifier = modifier
      .padding(horizontal = GalleryVideoBarDefaults.SideMargin)
      .widthIn(max = GalleryVideoBarDefaults.MaxWidth)
      .fillMaxWidth()
      .galleryGlass(
        state = backdrop,
        tint = galleryTintOnPhoto(floating = true),
        shape = FluidCapsuleShape,
        role = GlassRole.Floating,
      )
      .padding(horizontal = BarPadding),
    horizontalArrangement = Arrangement.spacedBy(BarGap),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BarIconButton(
      icon = when {
        ended -> FluidIcons.Replay
        playing -> FluidIcons.Filled.Pause
        else -> FluidIcons.Filled.PlayArrow
      },
      description = stringResource(
        when {
          ended -> R.string.videobar_replay
          playing -> R.string.videobar_pause
          else -> R.string.videobar_play
        },
      ),
      onClick = onPlayPause,
    )
    Text(
      text = timeText,
      modifier = Modifier
        .widthIn(min = GalleryVideoBarDefaults.TimeWidth)
        .semantics { contentDescription = timeDescription },
      style = timeStyle,
      color = scheme.onSurface,
      textAlign = TextAlign.Center,
      maxLines = 1,
    )
    FluidScrubber(
      // Letta nel disegno: il battito del lettore non ricompone lo scrubber.
      position = { currentPosition },
      onSeek = { value ->
        val target = value.toLong().coerceIn(0L, duration)
        scrub = null
        held = GalleryVideoSeek(from = currentPlayerMs, target = target)
        onScrubFinished(target)
      },
      modifier = Modifier.weight(1f),
      // Senza durata non c'e' niente da scorrere: un intervallo di comodo e la barra spenta.
      valueRange = 0f..(if (duration > 0L) duration.toFloat() else 1f),
      enabled = duration > 0L,
      buffered = if (loaded > 0f && duration > 0L) ({ currentLoaded }) else null,
      onScrub = { value ->
        val target = value.toLong().coerceIn(0L, duration)
        scrub = target
        onScrub(target)
      },
      // Dopo onSeek non c'e' piu' niente da fare. Un gesto annullato (nessun salto): la maniglia torna al lettore e chi ascolta chiude lo
      // scorrimento li' dov'e' (il viewer riprende se andava), come faceva il cursore di prima a ogni fine del gesto.
      onScrubEnd = {
        if (scrub != null) {
          scrub = null
          onScrubFinished(currentPlayerMs)
        }
      },
      // Fase 10 P8 (D23, §2.7 "Viewer": controlli del video con stato): la barra dice cos'e' e a che punto siamo ("0:07 di 2:14").
      contentDescription = stringResource(R.string.videobar_seek),
      valueDescription = spoken,
      keyStep = KeyStepMillis,
      stepBackLabel = stringResource(R.string.videobar_step_back),
      stepForwardLabel = stringResource(R.string.videobar_step_forward),
    )
    Text(
      text = durationText,
      modifier = Modifier.widthIn(min = GalleryVideoBarDefaults.TimeWidth),
      style = timeStyle,
      color = scheme.onSurface,
      textAlign = TextAlign.Center,
      maxLines = 1,
    )
    if (muted != null) {
      BarIconButton(
        icon = if (muted) FluidIcons.VolumeOff else FluidIcons.VolumeUp,
        description = stringResource(if (muted) R.string.videobar_unmute else R.string.videobar_mute),
        onClick = onToggleMute,
      )
    }
  }
}

@Composable
private fun BarIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
  Box(
    modifier = Modifier
      .size(GalleryDimens.MinTouchTarget)
      .semantics { contentDescription = description }
      .fluidPressable(
        onClick = onClick,
        pressedScale = PressedScale,
        role = Role.Button,
        focusShape = FluidCapsuleShape,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      modifier = Modifier.size(BarGlyph),
      tint = MaterialTheme.colorScheme.onSurface,
    )
  }
}

/** Il tempo di un video come lo si legge su un lettore: `0:07`, `12:41`, `1:02:03`. Funzione pura. */
object GalleryVideoTime {

  fun format(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / MillisPerSecond)
    val hours = totalSeconds / SecondsPerHour
    val minutes = (totalSeconds % SecondsPerHour) / SecondsPerMinute
    val seconds = totalSeconds % SecondsPerMinute
    return if (hours > 0L) {
      String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
  }

  private const val MillisPerSecond = 1000L
  private const val SecondsPerMinute = 60L
  private const val SecondsPerHour = 3600L
}

/**
 * Wave 3: la parte caricata come la barra la disegna, da [buffered] (0..1): fuori dall'intervallo vale il bordo piu' vicino, un valore non
 * finito vale 0 (niente). Pura.
 */
internal fun galleryVideoBuffered(buffered: Float): Float = if (buffered.isFinite()) buffered.coerceIn(0f, 1f) else 0f

/**
 * Wave 3: un salto chiesto alla barra, da [from] (dov'era il lettore) a [target]. Il lettore l'ha raggiunto ([reached]) quando e' a meno di
 * meta' del salto dal punto (la regola di `FluidScrubber`), con la tolleranza fra 250 ms e un secondo: un salto di un minuto non e'
 * raggiunto prima che il lettore si muova, e un fotogramma chiave vicino ma non uguale lo e' comunque. Pura.
 */
@androidx.compose.runtime.Immutable
internal data class GalleryVideoSeek(val from: Long, val target: Long) {
  fun reached(playerMs: Long): Boolean =
    abs(playerMs - target) <= (abs(target - from) / 2).coerceIn(MinCatchUpMs, MaxCatchUpMs)

  private companion object {
    const val MinCatchUpMs = 250L
    const val MaxCatchUpMs = 1_000L
  }
}

/** Dieci secondi per tasto e per azione di TalkBack: su un video lungo il cinque per cento sarebbe troppo. */
private const val KeyStepMillis = 10_000f
private const val TabularFigures = "tnum"
private val BarPadding = 4.dp
private val BarGap = 2.dp
private val BarGlyph = 24.dp
private const val PressedScale = 0.9f
