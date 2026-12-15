package dev.pampa.mycloudgallery.core.imaging.viewer

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import dev.pampa.mycloudgallery.core.common.coroutines.DefaultDispatcherProvider
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.contract.AnimatedDrawableSource
import dev.pampa.mycloudgallery.core.imaging.contract.AnimatedSpec
import dev.pampa.mycloudgallery.core.imaging.contract.ImageFailure
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageSource
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.imaging.contract.ZoomSpec
import dev.pampa.mycloudgallery.core.imaging.decode.DecodedImage
import dev.pampa.mycloudgallery.core.imaging.decode.ExifOrientation
import dev.pampa.mycloudgallery.core.imaging.decode.GraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.ImageBytes
import dev.pampa.mycloudgallery.core.imaging.decode.ImageFacts
import dev.pampa.mycloudgallery.core.imaging.decode.ImageFailureException
import dev.pampa.mycloudgallery.core.imaging.decode.ImageFormat
import dev.pampa.mycloudgallery.core.imaging.decode.ImageProbe
import dev.pampa.mycloudgallery.core.imaging.decode.NoGraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.ScreenImageDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.TilePolicy
import dev.pampa.mycloudgallery.core.imaging.loader.BitmapPreparer
import dev.pampa.mycloudgallery.core.imaging.source.withCancellationSignal
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.io.FileNotFoundException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.future.await
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/**
 * I contatori del viewer, per i test di budget (E-V5) e la Diagnostica. Solo numeri.
 *
 * @property inFlight decodifiche in corso adesso (non possono superare `ImagingBudget.viewerConcurrency`).
 * @property maxInFlight il massimo di decodifiche in corso osservato.
 * @property waiting pagine che aspettano uno slot di decodifica.
 * @property cancelled pagine uscite prima di avere uno stato finale (il pager le ha lasciate: E-V5).
 * @property deferred pagine vicine del NAS rimaste sull'anteprima senza toccare la rete (Cantiere 5A).
 */
@Immutable
data class ViewerStats(
  val started: Long = 0,
  val completed: Long = 0,
  val cancelled: Long = 0,
  val failed: Long = 0,
  val unavailable: Long = 0,
  val inFlight: Int = 0,
  val maxInFlight: Int = 0,
  val waiting: Int = 0,
  /** Cantiere 5A: pagine vicine del NAS ferme all'anteprima, perche' la nitida avrebbe chiesto la rete ([ViewerPageRole.NEIGHBOR]). */
  val deferred: Long = 0,
)

/**
 * Le immagini del viewer (3.4, D6): dall'anteprima alla versione nitida alla taglia dello schermo, **senza salti**
 * (E-V1), con la sorgente dei byte dietro [ImageOrigin] (il telefono oggi, il NAS in Fase 4).
 *
 * La sequenza di [state] per una pagina:
 * 1. [ViewerImageState.Preview]: la miniatura (da [previews]), subito, alla stessa geometria della versione nitida;
 * 2. [ViewerImageState.Loading]: si aspetta uno slot di decodifica e si apre il media;
 * 3. uno stato finale: [ViewerImageState.Sharp] (dritta, spazio colore conservato, `hdr` se c'e' la gain map),
 *    [ViewerImageState.Unavailable] (sorgente irraggiungibile: E-V1, E-V2) o [ViewerImageState.Failed] (corrotto:
 *    E-M10, memoria finita, formato sconosciuto, mancante).
 *
 * **Concorrenza (E-V5).** Al massimo `budget.viewerConcurrency` (3) pagine aprono e decodificano insieme; le altre
 * aspettano e, se il pager le lascia, **non partono mai**: il flusso si annulla, il `CancellationSignal` scatta e lo
 * slot passa alla pagina che serve. Una sorgente lenta e' un caso normale, non un'eccezione.
 *
 * Tutto il lavoro (I/O, decodifica, `prepareToDraw`) gira su thread di lavoro. [zoomSpec] e [animated] non sospendono:
 * rispondono dalla cache riempita da [state] e, se manca, leggono la testa del file solo da una sorgente locale
 * ([ImageOrigin.openLocal]) — da chiamare fuori dal thread principale.
 *
 * **Il NAS, un download per media (Cantiere 5A).** L'anteprima di un media del NAS viene solo dalla replica o dalla miniatura provvisoria
 * (`ThumbContext.Ahead`): la catena delle miniature non legge l'originale dal NAS per farne una miniatura che la nitida scaricherebbe di nuovo
 * subito dopo. La nitida parte **insieme** all'anteprima (non dopo), e per una pagina vicina ([ViewerPageRole.NEIGHBOR]) si apre solo da cio'
 * che e' gia' sul telefono ([ImageOrigin.openWithoutNetwork]): l'originale si scarica per la pagina che si guarda o per lo zoom, mai per le ±1.
 */
class PipelineViewerImageSource(
  private val origin: ImageOrigin,
  private val previews: ThumbnailSource,
  private val budget: ImagingBudget,
  private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
  private val preparer: BitmapPreparer = BitmapPreparer.Platform,
  private val tiles: TilePolicy = TilePolicy(),
  private val previewPx: Int = ThumbBucket.L.px,
  private val graphicDecoder: GraphicFormatDecoder = NoGraphicFormatDecoder,
) : ViewerImageSource, AnimatedDrawableSource, ViewerPageImages {

  private val slots = Semaphore(budget.viewerConcurrency)
  private val statsFlow = MutableStateFlow(ViewerStats())
  private val facts: MutableMap<MediaRef, ImageFacts> = lruMap(FACTS_ENTRIES)
  private val zoomSpecs: MutableMap<MediaRef, ZoomSpec> = lruMap(FACTS_ENTRIES)

  /**
   * Wave A2 (P0-3): le sonde della testa in corso, per media. Chi arriva mentre un'altra e' in volo (lo zoom e l'animazione chiesti dalla
   * pagina mentre la nitida si decodifica) aspetta la sua risposta invece di riaprire il media: una sola sonda per media alla volta.
   */
  private val factsInFlight = ConcurrentHashMap<MediaRef, CompletableFuture<ImageFacts?>>()
  private val probes = AtomicLong()

  /** Quante sonde della testa sono state fatte davvero (per i test della deduplica). */
  val probeCount: Long get() = probes.get()

  val stats: StateFlow<ViewerStats> = statsFlow

  override fun state(ref: MediaRef, screen: IntSize): Flow<ViewerImageState> = state(ref, screen, ViewerPageRole.CURRENT)

  override fun state(ref: MediaRef, screen: IntSize, role: ViewerPageRole): Flow<ViewerImageState> = state(ref, screen, role, preview = null)

  /**
   * Wave A2 (P0-3): con [preview] (la miniatura gia' in memoria del viewer) un media del telefono non chiede l'anteprima al MediaProvider:
   * si emette quella, e un video la usa anche come immagine finale se e' abbastanza grande ([usableHint]).
   */
  override fun state(ref: MediaRef, screen: IntSize, role: ViewerPageRole, preview: ImageBitmap?): Flow<ViewerImageState> = flow {
    statsFlow.update { it.copy(started = it.started + 1) }
    var outcome = Outcome.CANCELLED
    try {
      outcome = if (ref is MediaRef.Nas && !isVideo(ref)) {
        emitNas(ref, screen, role)
      } else {
        // Il telefono resta sul percorso di sempre, senza un coroutine in piu' nell'apertura del viewer
        // (docs/bench/misure-s25-2026-10-13.md §3.3). Un video del NAS non apre mai l'originale: la nitida e' la sua miniatura.
        val hint = preview?.takeIf { ref is MediaRef.Phone && usableHint(ref, it) }
        val previewBitmap = if (hint != null) hint.asAndroidBitmap() else loadPreview(ref)
        if (hint != null) {
          emit(ViewerImageState.Preview(hint))
        } else if (previewBitmap != null) {
          emit(ViewerImageState.Preview(previewBitmap.asImageBitmap()))
        }
        emit(ViewerImageState.Loading(progress = null))
        emit(withSlot { produce(ref, screen, previewBitmap) { } })
        Outcome.TERMINAL
      }
    } finally {
      statsFlow.update {
        when (outcome) {
          Outcome.TERMINAL -> it.copy(completed = it.completed + 1)
          Outcome.DEFERRED -> it.copy(deferred = it.deferred + 1)
          Outcome.CANCELLED -> it.copy(cancelled = it.cancelled + 1)
        }
      }
    }
  }

  /**
   * Una foto del NAS (Cantiere 5A): la nitida (HQ della replica, originale gia' sul telefono o, per la pagina che si guarda, l'originale letto
   * dal NAS) parte **subito**, accanto all'anteprima; la sequenza che esce resta `Preview → Loading(progress) → finale`. La lettura dalla rete
   * racconta l'avanzamento. Per una pagina vicina che avrebbe bisogno della rete il flusso si ferma all'anteprima ([Outcome.DEFERRED]).
   */
  private suspend fun FlowCollector<ViewerImageState>.emitNas(ref: MediaRef.Nas, screen: IntSize, role: ViewerPageRole): Outcome =
    coroutineScope {
      val progress = Channel<Float?>(Channel.CONFLATED)
      val work = async {
        withSlot {
          if (role == ViewerPageRole.NEIGHBOR) {
            produceWithoutNetwork(ref, screen)
          } else {
            produce(ref, screen, preview = null) { value -> progress.trySend(value) }
          }
        }
      }
      val preview = loadPreview(ref)
      if (preview != null) emit(ViewerImageState.Preview(preview.asImageBitmap()))
      if (role == ViewerPageRole.NEIGHBOR) {
        // Una pagina vicina non dice "Carico l'originale": non lo sta caricando.
        val done = work.await() ?: return@coroutineScope Outcome.DEFERRED
        emit(done)
        return@coroutineScope Outcome.TERMINAL
      }
      emit(ViewerImageState.Loading(progress = null))
      var final: ViewerImageState? = null
      while (final == null) {
        select<Unit> {
          progress.onReceive { value -> emit(ViewerImageState.Loading(value)) }
          work.onAwait { done -> final = done ?: fail(ImageFailure.DECODE_FAILED) }
        }
      }
      emit(final!!)
      Outcome.TERMINAL
    }

  override fun zoomSpec(ref: MediaRef): ZoomSpec? {
    zoomSpecs[ref]?.let { return it }
    val known = factsOf(ref)
    if (known == null) {
      // Un media remoto la cui nitida viene da un ripiego (l'HQ della replica): le misure dell'originale sono quelle del
      // catalogo, senza tasselli finche' l'originale non e' sul telefono. Non si tiene in cache: cambia quando arriva.
      val declared = origin.declaredSize(ref) ?: return null
      return ZoomSpec(width = declared.width, height = declared.height, tiled = false)
    }
    if (tiles.needsProbe(known)) {
      // Wave A2 (P2-1): HEIC/AVIF: la prova dei tasselli legge tutto il file; si rimanda a [resolveTiles] (zoom armato sulla pagina
      // che si guarda). Non si tiene in cache: la risposta vera arriva dopo.
      return ZoomSpec(width = known.uprightWidth, height = known.uprightHeight, tiled = false, tilesPending = true)
    }
    return resolvedSpec(ref, known)
  }

  override fun resolveTiles(ref: MediaRef): ZoomSpec? {
    zoomSpecs[ref]?.let { return it }
    val known = factsOf(ref) ?: return zoomSpec(ref)
    return resolvedSpec(ref, known)
  }

  private fun resolvedSpec(ref: MediaRef, known: ImageFacts): ZoomSpec {
    val spec = ZoomSpec(
      width = known.uprightWidth,
      height = known.uprightHeight,
      tiled = tiles.supportsTiles(known) { origin.openLocal(ref) },
    )
    zoomSpecs[ref] = spec
    return spec
  }

  override fun animated(ref: MediaRef): AnimatedSpec? = factsOf(ref)?.animated

  override suspend fun drawable(ref: MediaRef, maxSide: Int): AnimatedImageDrawable? {
    val opened = withContext(dispatchers.io) { origin.open(ref) } as? OriginResult.Opened ?: return null
    return opened.bytes.use { bytes ->
      withContext(dispatchers.default) {
        try {
          val known = ImageProbe.probe(bytes)
          if (known.animated == null) return@withContext null
          decodeAnimated(bytes, maxSide) as? AnimatedImageDrawable
        } catch (e: CancellationException) {
          throw e
        } catch (e: ImageFailureException) {
          null
        } catch (e: OutOfMemoryError) {
          null
        } catch (e: Exception) {
          null
        }
      }
    }
  }

  // --- La sequenza ----------------------------------------------------------------------------------------

  /**
   * L'anteprima: la miniatura. Un errore qui non e' un errore del viewer (si passa alla versione nitida senza).
   *
   * Cantiere 5A: per un media del NAS la richiesta e' "in arrivo" (`ThumbContext.Ahead`): replica o miniatura provvisoria, mai l'originale letto
   * dal NAS per farne una miniatura. Quell'originale lo scarica, una volta sola, la nitida.
   */
  private suspend fun loadPreview(ref: MediaRef): Bitmap? = try {
    withCancellationSignal { signal ->
      withContext(dispatchers.io) {
        val bitmap = if (ref is MediaRef.Nas) {
          (previews.loadResult(ref, previewPx, signal, ThumbContext.Ahead) as? ThumbResult.Loaded)?.bitmap
        } else {
          previews.load(ref, previewPx, signal)
        }
        bitmap?.also { preparer.prepare(it) }
      }
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: OutOfMemoryError) {
    null
  } catch (e: Exception) {
    null
  }

  /** Esegue [block] dentro uno degli slot di decodifica; aspettare lo slot si annulla con il flusso. */
  private suspend fun <T> withSlot(block: suspend () -> T): T {
    statsFlow.update { it.copy(waiting = it.waiting + 1) }
    try {
      slots.acquire()
    } finally {
      statsFlow.update { it.copy(waiting = it.waiting - 1) }
    }
    statsFlow.update { it.copy(inFlight = it.inFlight + 1, maxInFlight = max(it.maxInFlight, it.inFlight + 1)) }
    try {
      return block()
    } finally {
      statsFlow.update { it.copy(inFlight = it.inFlight - 1) }
      slots.release()
    }
  }

  /**
   * Cantiere 5A: la nitida di una pagina vicina, solo da cio' che e' gia' sul telefono ([ImageOrigin.openWithoutNetwork]). Null = servirebbe la
   * rete: la pagina resta sull'anteprima.
   */
  private suspend fun produceWithoutNetwork(ref: MediaRef, screen: IntSize): ViewerImageState? {
    val result = try {
      withContext(dispatchers.io) { origin.openWithoutNetwork(ref) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.d(TAG) { "apertura locale non riuscita: ${e.javaClass.simpleName}" }
      return null
    } ?: return null
    return when (result) {
      // Il motivo per cui la rete non c'e' lo dira' la pagina quando sara' quella che si guarda: qui non si e' chiesto niente al NAS.
      is OriginResult.Unreachable -> null
      OriginResult.Missing -> fail(ImageFailure.NOT_FOUND)
      is OriginResult.Failed -> fail(result.code)
      is OriginResult.Opened -> result.bytes.use { decode(ref, it, screen, cacheFacts = result.isOriginal) }
    }
  }

  private suspend fun produce(
    ref: MediaRef,
    screen: IntSize,
    preview: Bitmap?,
    onProgress: (Float?) -> Unit,
  ): ViewerImageState {
    if (isVideo(ref)) {
      // I video li riproduce il player: qui resta il fotogramma-miniatura come immagine finale.
      return if (preview != null) {
        ViewerImageState.Sharp(preview.asImageBitmap(), hdr = false, colorSpace = preview.colorSpace)
      } else {
        fail(ImageFailure.UNSUPPORTED_FORMAT)
      }
    }
    val result = try {
      withContext(dispatchers.io) { origin.open(ref, onProgress) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // Una sorgente che lancia (un database che non risponde, un provider rotto) e' un'immagine che non si apre, non un viewer che muore.
      GalleryLog.d(TAG) { "apertura non riuscita: ${e.javaClass.simpleName}" }
      return fail(ImageFailure.DECODE_FAILED)
    }
    return when (result) {
      is OriginResult.Unreachable -> {
        statsFlow.update { it.copy(unavailable = it.unavailable + 1) }
        ViewerImageState.Unavailable(result.reason, result.sizeBytes)
      }
      OriginResult.Missing -> fail(ImageFailure.NOT_FOUND)
      is OriginResult.Failed -> fail(result.code)
      is OriginResult.Opened -> result.bytes.use { decode(ref, it, screen, cacheFacts = result.isOriginal) }
    }
  }

  private suspend fun decode(ref: MediaRef, bytes: ImageBytes, screen: IntSize, cacheFacts: Boolean): ViewerImageState =
    try {
      withCancellationSignal { signal ->
        withContext(dispatchers.default) {
          // Wave A2 (P0-3): una sola sonda per media alla volta. Se un'altra e' in volo (lo zoom della pagina) si usa la sua risposta;
          // altrimenti questa decodifica fa da sonda e pubblica i fatti appena la testa e' letta.
          val owned = if (cacheFacts) CompletableFuture<ImageFacts?>() else null
          val running = owned?.let { factsInFlight.putIfAbsent(ref, it) }
          val mine = owned.takeIf { running == null }
          try {
            try {
              val decoded = decodeSharp(ref, bytes, screen, signal, running, mine)
              // Se la pagina e' uscita mentre si decodificava, la bitmap non si prepara ne' si consegna.
              ensureActive()
              preparer.prepare(decoded.bitmap)
              ViewerImageState.Sharp(decoded.bitmap.asImageBitmap(), decoded.hdr, decoded.colorSpace)
            } catch (e: ImageFailureException) {
              if (e.code == ImageFailure.UNSUPPORTED_FORMAT || e.code == ImageFailure.DECODE_FAILED) {
                decodeGraphicFallback(ref, bytes, screen, cacheFacts, signal) ?: throw e
              } else {
                throw e
              }
            } catch (e: java.io.IOException) {
              decodeGraphicFallback(ref, bytes, screen, cacheFacts, signal) ?: throw e
            }
          } finally {
            if (mine != null) {
              mine.complete(facts[ref])
              factsInFlight.remove(ref, mine)
            }
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: ImageFailureException) {
      fail(e.code)
    } catch (e: OutOfMemoryError) {
      GalleryLog.w(TAG) { "memoria esaurita nel decodificare un'immagine" }
      fail(ImageFailure.OUT_OF_MEMORY)
    } catch (e: FileNotFoundException) {
      fail(ImageFailure.NOT_FOUND)
    } catch (e: Exception) {
      GalleryLog.d(TAG) { "decodifica non riuscita: ${e.javaClass.simpleName}" }
      fail(ImageFailure.DECODE_FAILED)
    }

  /**
   * Wave A2 (P0-3): la nitida. Con la risposta di una sonda in volo ([running]) si decodifica con quella (nessuna testa riletta); altrimenti
   * la testa breve ([ImageProbe.probeHead], senza le misure) e poi la decodifica che legge le misure dall'ascoltatore della testa: due
   * aperture del media invece di tre (quattro per HEIC/RAW). I fatti si pubblicano in [mine] e in cache appena si conoscono.
   *
   * WA-Fix-1 (P2): la sonda in volo e' **condivisa** (lo zoom, altre pagine dello stesso media). Si aspetta una sua copia (`thenApply`): l'`await` di
   * kotlinx annulla il futuro che aspetta quando chi aspetta se ne va, e annullare quello condiviso faceva fallire con una cancellazione tutti gli altri
   * che lo aspettavano (una pagina che scorre via spegneva la nitida dell'altra). Se il futuro condiviso e' stato annullato davvero e questa pagina e' viva,
   * si legge la testa da se'.
   */
  private suspend fun decodeSharp(
    ref: MediaRef,
    bytes: ImageBytes,
    screen: IntSize,
    signal: android.os.CancellationSignal,
    running: CompletableFuture<ImageFacts?>?,
    mine: CompletableFuture<ImageFacts?>?,
  ): DecodedImage {
    if (running != null) {
      val known = try {
        running.thenApply { it }.await()
      } catch (e: CancellationException) {
        // Annullati noi: si esce. Annullata la sonda condivisa mentre noi siamo vivi: niente fatti da lei, si sonda qui sotto.
        currentCoroutineContext().ensureActive()
        null
      }
      if (known != null) return ScreenImageDecoder.decode(bytes, known, screen, budget, signal)
    }
    probes.incrementAndGet()
    val head = ImageProbe.probeHead(bytes, readSize = false)
    return ScreenImageDecoder.decodeProbing(bytes, head, screen, budget, signal) { known ->
      if (mine != null) {
        facts[ref] = known
        mine.complete(known)
      }
    }
  }

  /** Ripiego tramite `engine-viewer-graphics` per RAW (CR2/CR3/NEF/ARW/DNG), TIFF, PSD/PSB e SVG/SVGZ. */
  private suspend fun decodeGraphicFallback(
    ref: MediaRef,
    bytes: ImageBytes,
    screen: IntSize,
    cacheFacts: Boolean,
    signal: android.os.CancellationSignal,
  ): ViewerImageState.Sharp? {
    if (graphicDecoder === NoGraphicFormatDecoder) return null
    val mime = mimeOf(ref)
    val sniffed = ImageProbe.sniffFormat(bytes)
    if (!graphicDecoder.supports(mime, sniffed)) return null
    val maxSide = min(max(max(screen.width, screen.height), 1), budget.rawMaxSide)
    val bitmap = graphicDecoder.decodeBytes(bytes, mime, sniffed, maxSide, budget.viewerMaxPixels, signal) ?: return null
    currentCoroutineContext().ensureActive()
    if (cacheFacts) {
      facts[ref] = ImageFacts(
        format = sniffed.takeIf { it != ImageFormat.UNKNOWN } ?: ImageFormat.TIFF_RAW,
        decoderWidth = bitmap.width,
        decoderHeight = bitmap.height,
        manual = ExifOrientation.NORMAL,
        animated = null,
        sizeBytes = bytes.sizeBytes,
      )
    }
    preparer.prepare(bitmap)
    return ViewerImageState.Sharp(bitmap.asImageBitmap(), hdr = false, colorSpace = bitmap.colorSpace)
  }

  private fun mimeOf(ref: MediaRef): String? = when (ref) {
    is MediaRef.Phone -> ref.mime
    is MediaRef.Nas -> ref.mime
    is MediaRef.Synthetic -> null
  }

  private fun fail(code: ImageFailure): ViewerImageState.Failed {
    statsFlow.update { it.copy(failed = it.failed + 1) }
    return ViewerImageState.Failed(code)
  }

  private fun isVideo(ref: MediaRef): Boolean = when (ref) {
    is MediaRef.Phone -> ref.mime?.startsWith("video/") == true
    is MediaRef.Nas -> ref.mime?.startsWith("video/") == true
    is MediaRef.Synthetic -> false
  }

  /**
   * La testa del file di [ref]: dalla cache, oppure (solo da una sorgente locale) leggendola adesso. Wave A2 (P0-3): se un'altra sonda dello
   * stesso media e' in volo (la decodifica della nitida, o un'altra chiamata) si aspetta la sua risposta invece di riaprire il media.
   * Bloccante: da chiamare fuori dal thread principale.
   */
  private fun factsOf(ref: MediaRef): ImageFacts? {
    facts[ref]?.let { return it }
    val mine = CompletableFuture<ImageFacts?>()
    val running = factsInFlight.putIfAbsent(ref, mine)
    if (running != null) return awaitFacts(ref, running)
    try {
      facts[ref]?.let { return it }
      val local = origin.openLocal(ref) ?: return null
      val known = try {
        probes.incrementAndGet()
        local.use { ImageProbe.probe(it) }
      } catch (_: ImageFailureException) {
        null
      } catch (_: Exception) {
        null
      }
      if (known != null) facts[ref] = known
      return known
    } finally {
      mine.complete(facts[ref])
      factsInFlight.remove(ref, mine)
    }
  }

  /** La risposta di una sonda in volo; se tarda troppo (o non c'e') quella in cache. Mai un'eccezione. */
  private fun awaitFacts(ref: MediaRef, running: CompletableFuture<ImageFacts?>): ImageFacts? =
    try {
      running.get(FACTS_WAIT_MS, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      null
    } catch (_: Exception) {
      null
    } ?: facts[ref]

  /**
   * Wave A2: una miniatura gia' in memoria vale come anteprima di una foto (la nitida arriva subito dopo); per un video, che la tiene come
   * immagine finale, solo se e' grande almeno 3/4 dell'anteprima che si chiederebbe ([previewPx]).
   */
  private fun usableHint(ref: MediaRef.Phone, hint: ImageBitmap): Boolean =
    !isVideo(ref) || max(hint.width, hint.height) * 4 >= previewPx * 3

  /**
   * Il disegno animato di [bytes] con il lato lungo al massimo [maxSide]: un GIF tiene in memoria piu' fotogrammi,
   * quindi anche il tetto sui pixel e' un quarto di quello di una bitmap ferma.
   */
  private fun decodeAnimated(bytes: ImageBytes, maxSide: Int): Drawable =
    ImageDecoder.decodeDrawable(bytes.decoderSource()) { decoder, info, _ ->
      val w = info.size.width
      val h = info.size.height
      var scale = 1.0
      scale = min(scale, max(maxSide, 1).toDouble() / max(w, h))
      scale = min(scale, sqrt(budget.viewerMaxPixels.toDouble() / 4.0 / (w.toDouble() * h)))
      if (scale < 1.0) decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
    }

  /** Come e' finito il flusso di una pagina, per i contatori. */
  private enum class Outcome { TERMINAL, DEFERRED, CANCELLED }

  private companion object {
    const val TAG = "ViewerImages"
    const val FACTS_ENTRIES = 64

    /** Quanto aspetta al massimo chi chiede i fatti mentre un'altra sonda e' in volo (la testa arriva in decine di millisecondi). */
    const val FACTS_WAIT_MS = 5_000L

    fun <K, V> lruMap(max: Int): MutableMap<K, V> = Collections.synchronizedMap(
      object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
      },
    )
  }
}
