package dev.pampa.mycloudgallery.ai.bridge

import dev.antigravity.fluidengine.search.FluidEmbeddingSpace
import dev.pampa.mycloudgallery.core.model.SpaceCode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale

// LO SPAZIO DEI VETTORI FRA LE APP PAMPA (Fase 5B R35, ecosistema Aria/PampAI). «Cerca in Pampa» (`FluidPampaSearch`) e PampAI mandano il vettore
// della domanda come `meaning` (Base64 di float little-endian) con lo `space` dell'engine (`embeddinggemma2-float-v1`, a volte con la coda
// `/768`); dentro la galleria lo stesso spazio si chiama col codice stabile `embeddinggemma2_float_v1` (`SpaceCode`). Qui le due forme si
// riconoscono come una sola, e un vettore si accetta solo se e' esattamente quello dello spazio: 768 float finiti. Il formato e' quello di
// `FluidSearchBridge.encodeVector`/`decodeVector` (interni all'engine): lo si rifa' identico, byte per byte.

/** Lo spazio dei vettori della galleria visto dal ponte: normalizzazione degli id e codec del vettore. Puro: si prova sulla JVM. */
object GalleryAiSpace {

  /** Lo spazio dell'engine (`embeddinggemma2-float-v1`, 768): quello che «Cerca in Pampa» e PampAI nominano. */
  val Fluid: FluidEmbeddingSpace = FluidEmbeddingSpace.EmbeddingGemma2

  /** Lo spazio interno della galleria (`embeddinggemma2_float_v1`): lo stesso modello e la stessa dimensione. */
  val Internal: SpaceCode = SpaceCode.CURRENT

  /** Quanti float ha un vettore dello spazio. */
  val Dimensions: Int = Fluid.dimensions

  /** Il testo Base64 piu' lungo che si prova a leggere: 768 float sono 3 072 byte, 4 096 caratteri. Oltre e' un vettore di un altro spazio (o un abuso). */
  private val MaxEncodedChars: Int = ((Dimensions * Float.SIZE_BYTES + 2) / 3) * 4

  init {
    // Le due forme devono restare lo stesso spazio: se un giorno divergono, il ponte non deve mescolare vettori.
    check(Internal.space.id == Fluid.id && Internal.space.dimension == Fluid.dimensions) { "Spazio della galleria e dell'engine diversi." }
  }

  /**
   * L'id dello spazio in forma dell'engine (`embeddinggemma2-float-v1`) se [raw] e' lo spazio della galleria in una delle sue forme: quella
   * dell'engine, quella interna con i trattini bassi (`embeddinggemma2_float_v1`), con o senza la coda della dimensione (`/768`), maiuscole o
   * spazi ai bordi compresi. Null per qualunque altro spazio, per un'altra dimensione o per un testo vuoto.
   */
  fun normalize(raw: String?): String? {
    val text = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
    val slash = text.indexOf('/')
    val base = if (slash >= 0) text.substring(0, slash) else text
    if (slash >= 0 && text.substring(slash + 1) != Dimensions.toString()) return null
    val canonical = base.replace('_', '-')
    return if (canonical == Fluid.id) Fluid.id else null
  }

  /** Vero se [raw] nomina lo spazio della galleria ([normalize]). */
  fun matches(raw: String?): Boolean = normalize(raw) != null

  /** Il vettore in Base64 di float little-endian (il formato di `FluidSearchBridge`). */
  fun encode(vector: FloatArray): String {
    val buffer = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    for (x in vector) buffer.putFloat(x)
    return Base64.getEncoder().encodeToString(buffer.array())
  }

  /**
   * Il vettore di [text] (Base64 di float little-endian) se e' **esattamente** un vettore dello spazio: [Dimensions] float, tutti finiti.
   * Null per un testo vuoto, troppo lungo, non Base64, di una lunghezza che non e' un multiplo di 4 byte o di un'altra dimensione.
   */
  fun decode(text: String?): FloatArray? {
    val clean = text?.trim()?.takeIf { it.isNotEmpty() && it.length <= MaxEncodedChars } ?: return null
    val bytes = try {
      Base64.getDecoder().decode(clean)
    } catch (_: IllegalArgumentException) {
      return null
    }
    if (bytes.size != Dimensions * Float.SIZE_BYTES) return null
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val vector = FloatArray(Dimensions) { buffer.getFloat(it * Float.SIZE_BYTES) }
    return vector.takeIf { v -> v.all { it.isFinite() } }
  }

  /**
   * Il vettore del chiamante per una ricerca: solo se [space] e' lo spazio della galleria e [meaning] un vettore valido e non nullo
   * ([decode] + [unit], norma L2 > [MIN_NORM], restituito gia' normalizzato a norma 1). Un vettore tutto zero o senza spazio dichiarato
   * non si usa (come in `FluidSearchBridge`: vettori di spazi diversi non si confrontano).
   */
  fun callerVector(meaning: String?, space: String?): FloatArray? =
    if (matches(space)) decode(meaning)?.let(::unit) else null

  /** Sotto questa norma L2 il vettore e' nullo (stessa soglia di `QueryVectors.MIN_NORM`). */
  private const val MIN_NORM: Double = 1e-6

  /** [vector] a norma 1 (una copia), o null se non e' dello spazio, non e' finito o ha norma nulla. */
  fun unit(vector: FloatArray): FloatArray? {
    if (vector.size != Dimensions || vector.any { !it.isFinite() }) return null
    var sum = 0.0
    for (x in vector) sum += x.toDouble() * x
    if (!sum.isFinite()) return null
    val norm = kotlin.math.sqrt(sum)
    if (!(norm > MIN_NORM) || !norm.isFinite()) return null
    return FloatArray(vector.size) { (vector[it] / norm).toFloat() }
  }
}
