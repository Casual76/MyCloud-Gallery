package dev.pampa.mycloudgallery.core.imaging.source

import android.os.CancellationSignal
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.model.MediaRef

/**
 * Wave A2 (P0-1): una sorgente di miniature che usa anche la **chiave** della cache. Il contratto [ThumbnailSource][dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource]
 * riceve solo il riferimento e la taglia; la cache su disco del telefono (`PhoneThumbDiskCache`) ha bisogno del `MediaId` (il permesso: mai i
 * Nascosti su disco) e della versione (una foto modificata non riusa la miniatura vecchia). Il caricatore la chiama al posto di `loadResult`
 * quando la sorgente la implementa; chi non la implementa resta com'era.
 *
 * Il caricatore la chiama gia' su un filo di I/O: chi la implementa non ci rimbalza sopra.
 */
interface KeyedThumbnailSource {

  /**
   * La miniatura di [ref] per [key] (taglia `key.bucket.px`), con lo stesso significato di `ThumbnailSource.loadResult`: null se non c'e'.
   * Con [compact] una miniatura opaca puo' arrivare gia' `RGB_565` (la cache in memoria la vuole cosi': `ImagingBudget.compactsBucket`).
   */
  suspend fun loadKeyed(
    key: ThumbKey,
    ref: MediaRef,
    cancel: CancellationSignal,
    context: ThumbContext,
    compact: Boolean,
  ): ThumbResult?
}
