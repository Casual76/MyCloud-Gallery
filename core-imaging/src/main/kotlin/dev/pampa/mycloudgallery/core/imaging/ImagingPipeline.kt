package dev.pampa.mycloudgallery.core.imaging

import android.content.Context
import dev.pampa.mycloudgallery.core.common.coroutines.DefaultDispatcherProvider
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.cache.PhoneThumbDiskCache
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.decode.GraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.NoGraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.loader.PipelineThumbnailLoader
import dev.pampa.mycloudgallery.core.imaging.noop.NoThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.placeholder.ThumbHashDecoder
import dev.pampa.mycloudgallery.core.imaging.placeholder.ThumbHashPlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.source.PhoneThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.source.RoutingThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.viewer.ContentImageOrigin
import dev.pampa.mycloudgallery.core.imaging.viewer.PipelineViewerImageSource
import dev.pampa.mycloudgallery.core.model.MediaId

/**
 * Il montaggio della pipeline per `:app` (P11): un posto solo che sa quali pezzi vanno insieme, cosi' il grafo di
 * Hilt scrive una riga per oggetto. `core-*` non usa Hilt (D23): `:app` chiama queste funzioni da un modulo `@Provides`
 * e le tiene `@Singleton`.
 *
 * ```
 * val budget = ImagingBudget.of(context)
 * val sources = ImagingPipeline.thumbnailSource(context, synthetic = debugSyntheticSource)   // null/niente in release
 * val loader = ImagingPipeline.thumbnailLoader(sources, budget)
 * val viewer = ImagingPipeline.viewerImageSource(context, sources, budget)
 * val placeholders = ImagingPipeline.placeholderCache(budget, ThumbHashCodec::decode)
 * ```
 *
 * `onTrimMemory(level)` dell'applicazione va a `loader.trim(level)`.
 */
object ImagingPipeline {

  /**
   * La sorgente delle miniature: il telefono dal MediaStore. [synthetic] e' la sorgente della Libreria sintetica
   * (`SyntheticThumbnailSource`, solo build di debug: sta in `testing`, che la release non porta). [nas] (Fase 4, P7) e'
   * `NasThumbnailSource`: replica, miniatura provvisoria, originale solo se visibile; `:app` la costruisce con la replica
   * (`ReplicaBlobs`, `ProvisionalThumbnails`) e, per l'ultimo gradino, `NasMediaOriginalThumbnails` sopra `NasMediaReader`.
   *
   * Wave A2 (P0-1): [diskCache] e' la cache su disco delle miniature del telefono ([phoneThumbDiskCache]); null = nessuna (com'era). La usa
   * solo il caricatore della griglia (che passa la chiave): l'anteprima del viewer e gli altri usi di [ThumbnailSource.load] non la toccano.
   */
  fun thumbnailSource(
    context: Context,
    synthetic: ThumbnailSource = NoThumbnailSource,
    nas: ThumbnailSource = NoThumbnailSource,
    graphicDecoder: GraphicFormatDecoder = NoGraphicFormatDecoder,
    diskCache: PhoneThumbDiskCache? = null,
  ): ThumbnailSource =
    RoutingThumbnailSource(
      phone = PhoneThumbnailSource(context.applicationContext.contentResolver, graphicFallback = graphicDecoder, diskCache = diskCache),
      synthetic = synthetic,
      nas = nas,
    )

  fun thumbnailLoader(
    source: ThumbnailSource,
    budget: ImagingBudget,
    dispatchers: DispatcherProvider = DefaultDispatcherProvider,
  ): PipelineThumbnailLoader = PipelineThumbnailLoader(source = source, budget = budget, dispatchers = dispatchers)

  /** Le immagini del viewer: i byte dal MediaStore, l'anteprima dalla stessa sorgente delle miniature. */
  fun viewerImageSource(
    context: Context,
    thumbnails: ThumbnailSource,
    budget: ImagingBudget,
    dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    graphicDecoder: GraphicFormatDecoder = NoGraphicFormatDecoder,
  ): PipelineViewerImageSource = PipelineViewerImageSource(
    origin = ContentImageOrigin(context.applicationContext.contentResolver),
    previews = thumbnails,
    budget = budget,
    dispatchers = dispatchers,
    graphicDecoder = graphicDecoder,
  )

  /**
   * Wave A2 (P0-1): la cache su disco delle miniature del telefono, in `cacheDir/phone-thumbs`, col tetto di [budget]. [allowDiskCache] deve
   * dire **no** per ogni media Nascosto o non visibile (e nel dubbio no): fail-closed. [authoritative] dice quando quel "no" fa fede (prima
   * della prima istantanea viva e durante un «Nascondi» no: la cache non legge, non scrive e non cancella). `:app` chiama
   * `reconcileAllowed(visibili)` sulla prima istantanea viva, `evict(mediaId)` quando nasconde o elimina un media, `clear()` all'azzeramento
   * e `close()` allo spegnimento.
   */
  fun phoneThumbDiskCache(
    context: Context,
    budget: ImagingBudget,
    allowDiskCache: (MediaId) -> Boolean,
    authoritative: () -> Boolean = { true },
  ): PhoneThumbDiskCache = PhoneThumbDiskCache.create(context, budget, allowDiskCache, authoritative)

  /** I segnaposto: [decoder] e' `ThumbHashCodec::decode` di `core-metadata` (questo modulo non lo vede). */
  fun placeholderCache(budget: ImagingBudget, decoder: ThumbHashDecoder): ThumbHashPlaceholderCache =
    ThumbHashPlaceholderCache(decoder, budget.placeholderEntries)
}
