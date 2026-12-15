package dev.pampa.mycloudgallery.imaging

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Lettura posizionale di un Camera RAW seekable: [RawFullPreviewDecoder.decodeSeekable] legge cosi' solo la struttura e
 * l'anteprima scelta, mai l'intero file in memoria.
 */
internal interface RawRandomAccess {
  /** La lunghezza del file in byte. */
  val size: Long

  /** Legge fino a [length] byte da [position] in [dst] a partire da [offset]; meno di [length] solo a fine file. */
  fun read(position: Long, dst: ByteArray, offset: Int, length: Int): Int
}

/** Esattamente [length] byte da [position], oppure `null` se il file finisce prima o la lettura non riesce. */
internal fun RawRandomAccess.readExactly(position: Long, length: Int): ByteArray? {
  if (position < 0L || length < 0 || position + length > size) return null
  val out = ByteArray(length)
  var filled = 0
  return try {
    while (filled < length) {
      val n = read(position + filled, out, filled, length - filled)
      if (n <= 0) return null
      filled += n
    }
    out
  } catch (_: IOException) {
    null
  }
}

/**
 * Un [FileChannel] (file locale o `ParcelFileDescriptor` di un file vero). Le letture posizionali non spostano la
 * posizione del canale; chi lo apre lo chiude.
 */
internal class ChannelRawAccess(private val channel: FileChannel) : RawRandomAccess {
  override val size: Long = channel.size()

  override fun read(position: Long, dst: ByteArray, offset: Int, length: Int): Int =
    channel.read(ByteBuffer.wrap(dst, offset, length), position)
}
