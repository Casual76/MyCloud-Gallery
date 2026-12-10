package dev.pampa.mycloudgallery.feature.viewer.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import dev.antigravity.fluidengine.media.FluidDeliveryThumbnailEffect
import dev.antigravity.fluidengine.media.FluidDeliveryThumbnailPhase
import dev.antigravity.fluidengine.media.FluidDeliveryThumbnailState
import dev.pampa.mycloudgallery.feature.viewer.LoadingNoticeDelay
import dev.pampa.mycloudgallery.feature.viewer.PageImage
import dev.pampa.mycloudgallery.feature.viewer.info.averageColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * MG-07 (Wave 3, Cantiere 8): **la consegna animata** dell'engine (`FluidDeliveryThumbnailEffect`, `engine-media`) sopra la foto di un media del
 * NAS mentre la sua nitida arriva dalla rete. La foto parte dal rumore coi suoi colori e si scioglie in se stessa, con la capsula sul bordo
 * inferiore che si riempie con l'avanzamento vero (i byte letti dal NAS) o va da sola quando non si sa; all'arrivo il rumore se ne va e resta la
 * nitida. E' la stessa consegna del pannello degli allegati (R4) e del selettore: un vocabolario solo per «sta arrivando dal NAS».
 *
 * **Quando.** Solo per la pagina che legge davvero dalla rete (un media del NAS, la pagina verso cui si va: le vicine non scaricano, Cantiere 5A),
 * e solo per una lettura che non finisce subito: con l'avanzamento noto (i byte del NAS stanno arrivando) o dopo l'attesa delle note di caricamento
 * ([LoadingNoticeDelay.MILLIS], la regola «zero spinner inutili» della Wave 2); sopra, l'engine aspetta altri 150 ms prima di mostrare qualcosa.
 * L'HQ della replica, che si apre dal telefono, non la mostra mai. L'originale chiesto con lo zoom (la nitida e' gia' sullo schermo) non la mostra:
 * una foto nitida non torna rumore; li' resta la nota di vetro con l'avanzamento.
 *
 * **Senza ricomporre.** L'avanzamento si legge dall'holder della pagina dentro un effetto ([snapshotFlow]) e va allo stato della consegna, che
 * l'engine legge nel disegno: un 1% in piu' non ricompone il pager ne' l'overlay (Cantiere 5A). La cache delle pagine non cambia: la consegna non
 * tiene bitmap sue (usa quella che la pagina gia' disegna), e i tasselli restano della nitida (si accendono dopo 500 ms a 1x, quando la consegna e'
 * finita da un pezzo).
 *
 * **Accessibilita'.** L'effetto e' un disegno: TalkBack sente «Carico l'originale» dalla nota della pagina, come prima.
 */
internal object ViewerDelivery {

  /** Cosa dice lo stato della pagina alla consegna. */
  sealed interface Signal {
    /** La nitida sta arrivando; [progress] da 0 a 1 se si sa (i byte del NAS), null altrimenti. */
    data class Waiting(val progress: Float?) : Signal

    /** La nitida e' arrivata: la consegna si chiude riempiendo la barra. */
    data object Delivered : Signal

    /** Non arrivera' (NAS spento, dati mobili, errore): la consegna si chiude senza riempire la barra. */
    data object Failed : Signal

    /** Niente in corso. */
    data object Idle : Signal
  }

  /** Il segnale di [image] (lo stato di una pagina sola). Funzione pura. */
  fun signalOf(image: PageImage?): Signal = when {
    image == null -> Signal.Idle
    image.sharp != null -> Signal.Delivered
    image.failed != null || image.unavailable != null -> Signal.Failed
    image.loading != null -> Signal.Waiting(image.loading.progress)
    else -> Signal.Idle
  }

  /**
   * Quanto aspetta una lettura **senza** avanzamento prima di aprire la consegna: quanto le note di caricamento. Con l'avanzamento noto si apre
   * subito (i byte stanno arrivando dal NAS: e' una lettura vera, non l'HQ che si apre dal telefono).
   */
  fun startDelayMillis(progress: Float?): Long = if (progress != null) 0L else LoadingNoticeDelay.MILLIS

  /** Il valore per [FluidDeliveryThumbnailState.updateProgress]: NaN = senza totale (il tratto che va da solo). */
  fun fraction(progress: Float?): Float = progress?.coerceIn(0f, 1f) ?: Float.NaN
}

/**
 * La consegna animata sopra la foto della pagina [page] (vedi [ViewerDelivery]). [image] legge lo stato della pagina (il suo holder): si legge solo
 * dentro l'effetto. [active] = la pagina e' un media del NAS e legge dalla rete (la corrente, o quella verso cui si va); quando smette di esserlo
 * la consegna in corso si chiude senza riempire la barra. [photo] e' la bitmap che la pagina sta disegnando (la miniatura, poi la nitida): il
 * rumore prende i suoi colori. [placeholder] il segnaposto sfocato: il suo colore medio fa da velo dove lo shader non c'e' (sotto Android 13).
 * [aspect] la proporzione della foto: l'effetto copre la foto, non le bande ai lati.
 */
@Composable
internal fun BoxScope.ViewerDeliveryEffect(
  page: Any,
  image: () -> PageImage?,
  active: Boolean,
  photo: ImageBitmap?,
  placeholder: ImageBitmap?,
  aspect: Float,
) {
  // Una consegna e' della sua pagina ([page], l'id): se il pager riusasse questo posto per un'altra foto, si riparte da zero.
  var delivery by remember(page) { mutableStateOf<FluidDeliveryThumbnailState?>(null) }
  val latestImage by rememberUpdatedState(image)
  LaunchedEffect(page, active) {
    if (!active) {
      delivery?.finish(success = false)
      return@LaunchedEffect
    }
    snapshotFlow { ViewerDelivery.signalOf(latestImage()) }.distinctUntilChanged().collectLatest { signal ->
      when (signal) {
        is ViewerDelivery.Signal.Waiting -> {
          val running = delivery?.takeIf { it.phase == FluidDeliveryThumbnailPhase.Preparing || it.phase == FluidDeliveryThumbnailPhase.Transferring }
          if (running != null) {
            running.updateProgress(ViewerDelivery.fraction(signal.progress))
          } else {
            // Una lettura che finisce prima dell'attesa non apre niente: `collectLatest` annulla l'attesa al segnale dopo (la nitida arrivata).
            delay(ViewerDelivery.startDelayMillis(signal.progress))
            delivery = FluidDeliveryThumbnailState().also { it.updateProgress(ViewerDelivery.fraction(signal.progress)) }
          }
        }
        ViewerDelivery.Signal.Delivered -> delivery?.finish(success = true)
        ViewerDelivery.Signal.Failed -> delivery?.finish(success = false)
        ViewerDelivery.Signal.Idle -> Unit
      }
    }
  }
  val current = delivery ?: return
  val fallback = MaterialTheme.colorScheme.surfaceContainerHigh
  val veil = remember(placeholder) { placeholder?.let(::averageColor) } ?: fallback
  Box(modifier = Modifier.matchParentSize().testTag(ViewerDeliveryTag), contentAlignment = Alignment.Center) {
    Box(modifier = if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize()) {
      FluidDeliveryThumbnailEffect(
        state = current,
        photo = photo,
        placeholder = veil,
        onFinished = { if (delivery === current) delivery = null },
      )
    }
  }
}

/** Il segno nelle prove della consegna animata sopra la foto. */
internal const val ViewerDeliveryTag: String = "viewer_delivery"
