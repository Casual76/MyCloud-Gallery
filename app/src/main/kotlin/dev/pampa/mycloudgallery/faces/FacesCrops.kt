package dev.pampa.mycloudgallery.faces

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import dev.pampa.mycloudgallery.ai.CutoutSources
import dev.pampa.mycloudgallery.core.ai.contract.AiBuffer
import dev.pampa.mycloudgallery.core.ai.compute.AiOriginBuffer
import dev.pampa.mycloudgallery.core.ai.compute.FramesBlob
import dev.pampa.mycloudgallery.core.ai.cutout.CutoutSource
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.model.FaceBox
import dev.pampa.mycloudgallery.core.model.FaceLocator
import dev.pampa.mycloudgallery.core.trust.data.SegmentClass
import dev.pampa.mycloudgallery.feature.people.contract.PeopleCrops
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// LE COPERTINE E I RITAGLI DEI VOLTI (Fase 8, P13; docs/fase8-progetto.md D25, D28, §2.6 "Copertine e ritagli"): si ritagliano **al momento** dalla migliore
// immagine che il dispositivo ha gia' -- l'anteprima o l'HQ nel buffer, altrimenti l'originale del telefono, il file portato dal NAS o l'HQ della replica --
// e **non si salvano** (la cache e' solo in memoria, in `GuardedPeopleCrops`). Mai uno scaricamento solo per un ritaglio. Il cancello (media mostrabile) lo
// applica chi avvolge questa porta. Nessun log, nessun file, nessun `cacheDir` (D37).

/**
 * La sorgente dei ritagli: nessun ritaglio fuori dalla memoria.
 *
 * Wave A4 (Audit P4 2.5): al piu' [PARALLEL] ritagli insieme (una pagina Persone che si apre chiede decine di volti: senza tetto erano decine di
 * decodifiche parallele), e **un solo ritaglio** per volto e taglia anche se lo chiedono in tanti insieme (la griglia, la scheda, la ricerca): chi arriva
 * mentre e' in corso aspetta lo stesso risultato. Ognuno ha gia' passato il cancello per conto suo (lo applica chi avvolge questa porta); se tutti quelli che
 * aspettano se ne vanno, il ritaglio si ferma. La decodifica e' **della sola regione** del volto, gia' alla taglia chiesta ([decodeAndCrop]).
 */
class AppPeopleCropSource(
  private val cells: FacesCellIndex,
  private val buffer: AiBuffer,
  private val catalog: suspend () -> MediaCatalog?,
  private val sources: CutoutSources,
) : PeopleCrops {

  private val permits = Semaphore(PARALLEL)

  /** Dove vivono i ritagli in corso: non legati a chi li ha chiesti per primo (chi se ne va non toglie il ritaglio a chi aspetta ancora). */
  private val flights = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  /** Un ritaglio in corso e quanti lo aspettano; sotto il lucchetto di [inFlight]. */
  private class Flight(val job: Deferred<Bitmap?>) {
    var waiters = 0
  }

  private val inFlight = HashMap<String, Flight>()

  override suspend fun crop(face: FaceLocator, sizePx: Int): Bitmap? {
    if (sizePx <= 0) return null
    val key = face.encode() + "@" + sizePx
    val flight = synchronized(inFlight) {
      inFlight.getOrPut(key) { Flight(flights.async(start = CoroutineStart.LAZY) { permits.withPermit { produce(face, sizePx) } }) }
        .also { it.waiters++ }
    }
    flight.job.start()
    try {
      return flight.job.await()
    } finally {
      synchronized(inFlight) {
        flight.waiters--
        if (flight.waiters == 0) {
          if (inFlight[key] === flight) inFlight.remove(key)
          // Nessuno lo aspetta piu' (le celle sono uscite dallo schermo): il ritaglio non continua per niente.
          if (!flight.job.isCompleted) flight.job.cancel()
        }
      }
    }
  }

  /** Quanti ritagli sono in corso adesso (per le prove). */
  internal val inFlightCount: Int get() = synchronized(inFlight) { inFlight.size }

  private suspend fun produce(face: FaceLocator, sizePx: Int): Bitmap? = try {
    fromBuffer(face, sizePx) ?: fromBestLocal(face, sizePx)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    null
  } catch (e: OutOfMemoryError) {
    null
  }

  /** I byte gia' nel buffer di analisi: l'HQ, poi l'anteprima; per un fotogramma di un video il blob dei fotogrammi. */
  private suspend fun fromBuffer(face: FaceLocator, sizePx: Int): Bitmap? {
    val key = face.contentKey
    val origin = buffer as? AiOriginBuffer
    suspend fun bytesOf(cls: SegmentClass): ByteArray? = origin?.getFor(key, cls, null)?.bytes ?: buffer.get(key, cls)
    if (face.frame > 0) {
      val frames = bytesOf(SegmentClass.FRAMES)?.let { FramesBlob.split(it) } ?: return null
      return frames.getOrNull(face.frame)?.let { decodeAndCrop(ImageDecoder.createSource(ByteBuffer.wrap(it.jpeg)), face.box, sizePx) }
    }
    for (cls in listOf(SegmentClass.HQ, SegmentClass.ANALYSIS)) {
      bytesOf(cls)?.let { bytes -> decodeAndCrop(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), face.box, sizePx)?.let { return it } }
    }
    val frames = bytesOf(SegmentClass.FRAMES)?.let { FramesBlob.split(it) }
    return frames?.firstOrNull()?.let { decodeAndCrop(ImageDecoder.createSource(ByteBuffer.wrap(it.jpeg)), face.box, sizePx) }
  }

  /** La migliore immagine locale del media (originale del telefono, file portato dal NAS, HQ della replica): mai una rete. */
  private suspend fun fromBestLocal(face: FaceLocator, sizePx: Int): Bitmap? {
    if (face.frame > 0) return null
    val cell = cells.cellOf(face.contentKey) ?: return null
    val current = catalog() ?: return null
    val ref = current.phoneRefs(listOf(cell))[cell] ?: current.nasRefs(listOf(cell))[cell] ?: return null
    val source = when (val picked = sources.of(ref)) {
      null -> return null
      is CutoutSource.OfBytes -> ImageDecoder.createSource(ByteBuffer.wrap(picked.bytes))
      is CutoutSource.OfFile -> ImageDecoder.createSource(picked.file)
      is CutoutSource.OfUri -> ImageDecoder.createSource(picked.resolver, picked.uri)
    }
    return decodeAndCrop(source, face.box, sizePx)
  }

  /**
   * Wave A4 (Audit P4 2.5): decodifica **solo la regione** del volto, gia' alla taglia chiesta (orientamento EXIF compreso). Il quadrato attorno al volto
   * (con un po' di margine, [CropGeometry]) si calcola dalla misura dell'immagine nell'intestazione; `setTargetSize` scala l'immagine perche' il quadrato
   * venga di circa [sizePx] (mai un ingrandimento in decodifica) e `crop` tiene solo il quadrato: prima si decodificava la foto intera fino a 2048 px
   * (12,5 MB per un avatar da 96 px). Un'ultima scalatura porta il quadrato esattamente a [sizePx].
   */
  private fun decodeAndCrop(source: ImageDecoder.Source, box: FaceBox, sizePx: Int): Bitmap? {
    var empty = false
    val region = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      val plan = CropGeometry.plan(info.size.width, info.size.height, box, sizePx)
      if (plan == null) {
        empty = true
        // Una misura vuota: la decodifica minima possibile, poi si scarta.
        decoder.setTargetSize(1, 1)
        return@decodeBitmap
      }
      if (plan.targetWidth != info.size.width || plan.targetHeight != info.size.height) decoder.setTargetSize(plan.targetWidth, plan.targetHeight)
      decoder.crop = plan.crop
    }
    if (empty || region.width <= 0 || region.height <= 0) {
      region.recycle()
      return null
    }
    if (region.width == sizePx && region.height == sizePx) return region
    val scaled = Bitmap.createScaledBitmap(region, sizePx, sizePx, true)
    if (scaled !== region) region.recycle()
    return scaled
  }

  override fun toString(): String = "AppPeopleCropSource"

  private companion object {
    /** Wave A4: quanti ritagli (decodifiche) insieme al piu'. */
    const val PARALLEL = 3
  }
}

/**
 * Wave A4 (Audit P4 2.5): la geometria del ritaglio di un volto, pura (provata in `CropGeometryTest`): il quadrato attorno al volto nell'immagine intera,
 * e come chiederlo a `ImageDecoder` perche' esca gia' alla taglia giusta (la misura a cui scalare l'immagine e il quadrato in quella misura).
 */
internal object CropGeometry {
  /** Il quadrato del ritaglio e' il volto con questo margine attorno (fronte e mento compresi). */
  const val MARGIN = 1.5f

  /** Mai un ritaglio piu' piccolo di cosi' (pixel dell'immagine intera): un volto minuscolo non diventa un ingrandimento sfocato. */
  const val MIN_SIDE = 24

  /** Come decodificare: scala l'immagine a [targetWidth] x [targetHeight] e tieni [crop] (in quella misura). */
  class Plan(val targetWidth: Int, val targetHeight: Int, val crop: Rect)

  /** Il quadrato attorno a [box] in un'immagine [w] x [h] (pixel interi), o null se l'immagine e' vuota. */
  fun square(w: Int, h: Int, box: FaceBox): Rect? {
    if (w <= 0 || h <= 0) return null
    val full = FaceBox.MAX.toFloat()
    val cx = (box.x0 + box.x1) / 2f / full * w
    val cy = (box.y0 + box.y1) / 2f / full * h
    val faceSide = max((box.x1 - box.x0) / full * w, (box.y1 - box.y0) / full * h)
    val side = min(max(faceSide * MARGIN, MIN_SIDE.toFloat()), min(w, h).toFloat()).toInt().coerceAtLeast(1)
    val left = (cx - side / 2f).toInt().coerceIn(0, w - side)
    val top = (cy - side / 2f).toInt().coerceIn(0, h - side)
    return Rect(left, top, left + side, top + side)
  }

  /**
   * Il piano per un ritaglio di circa [sizePx]: l'immagine si scala di `sizePx / lato del quadrato` (mai oltre 1: un ingrandimento lo fa la scalatura
   * finale, non la decodifica) e il quadrato si riporta nella misura scalata, sempre dentro l'immagine e sempre quadrato.
   */
  fun plan(w: Int, h: Int, box: FaceBox, sizePx: Int): Plan? {
    val square = square(w, h, box) ?: return null
    val scale = min(1.0, sizePx.toDouble() / square.width())
    val tw = max(1, (w * scale).roundToInt())
    val th = max(1, (h * scale).roundToInt())
    val side = (square.width() * scale).roundToInt().coerceIn(1, min(tw, th))
    val left = (square.left * scale).roundToInt().coerceIn(0, tw - side)
    val top = (square.top * scale).roundToInt().coerceIn(0, th - side)
    return Plan(tw, th, Rect(left, top, left + side, top + side))
  }
}
