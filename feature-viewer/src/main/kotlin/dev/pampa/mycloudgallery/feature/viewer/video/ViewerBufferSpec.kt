package dev.pampa.mycloudgallery.feature.viewer.video

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * Quanto il lettore del viewer tiene pronto prima di partire e mentre va (Cantiere 5A, Wave 2A), per `DefaultLoadControl` di Media3.
 *
 * **Partire subito.** Di serie ExoPlayer aspetta un secondo di video pronto prima di partire (due dopo un'interruzione, in streaming): da un NAS lento e'
 * un secondo di miniatura ferma in piu' a ogni video. Qui partono con [bufferForPlaybackMs] (0,4 s) e, dopo un'interruzione, con
 * [bufferForPlaybackAfterRebufferMs] (0,8 s): il primo blocco del NAS (256 KiB) ne contiene gia' di piu'.
 *
 * **Non riempire la memoria.** Il lettore tiene fra [minBufferMs] e [maxBufferMs] secondi di video, e mai piu' di [targetBufferBytes] byte (il tempo
 * non vince sui byte: un 4K a 100 Mbit/s non si porta in memoria trenta secondi). Su un telefono di fascia bassa ([LowMemory]) meno di tutto.
 */
internal data class ViewerBufferSpec(
  val minBufferMs: Int,
  val maxBufferMs: Int,
  val bufferForPlaybackMs: Int,
  val bufferForPlaybackAfterRebufferMs: Int,
  val targetBufferBytes: Int,
) {

  init {
    // Le stesse regole che `DefaultLoadControl.Builder` controlla: un errore qui si vede in un test, non su un telefono.
    require(bufferForPlaybackMs in 0..minBufferMs) { "La partenza chiede piu' di quanto si tiene." }
    require(bufferForPlaybackAfterRebufferMs in 0..minBufferMs) { "La ripartenza chiede piu' di quanto si tiene." }
    require(maxBufferMs >= minBufferMs) { "Il massimo e' sotto il minimo." }
    require(targetBufferBytes > 0) { "Serve un tetto in byte." }
  }

  /** Il `LoadControl` di Media3 con questi numeri. Solo metodi generici del costruttore (valgono per lo streaming e per i file locali). */
  @OptIn(UnstableApi::class)
  fun toLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
    .setBufferDurationsMs(minBufferMs, maxBufferMs, bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs)
    .setTargetBufferBytes(targetBufferBytes)
    .setPrioritizeTimeOverSizeThresholds(false)
    .build()

  companion object {
    private const val MIB = 1024 * 1024

    /** Un telefono normale: parte con 0,4 s, tiene 15-30 s, al piu' 48 MiB. */
    val Standard = ViewerBufferSpec(
      minBufferMs = 15_000,
      maxBufferMs = 30_000,
      bufferForPlaybackMs = 400,
      bufferForPlaybackAfterRebufferMs = 800,
      targetBufferBytes = 48 * MIB,
    )

    /** Un telefono di fascia bassa: parte allo stesso modo, tiene 8-15 s, al piu' 16 MiB. */
    val LowMemory = ViewerBufferSpec(
      minBufferMs = 8_000,
      maxBufferMs = 15_000,
      bufferForPlaybackMs = 400,
      bufferForPlaybackAfterRebufferMs = 800,
      targetBufferBytes = 16 * MIB,
    )

    fun of(lowMemory: Boolean): ViewerBufferSpec = if (lowMemory) LowMemory else Standard
  }
}
