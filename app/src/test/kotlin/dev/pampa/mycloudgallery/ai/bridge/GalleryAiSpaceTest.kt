package dev.pampa.mycloudgallery.ai.bridge

import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.search.FluidEmbeddingSpace
import dev.pampa.mycloudgallery.core.model.SpaceCode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import org.junit.Test

/**
 * Fase 5B (R35): lo spazio dei vettori fra le app Pampa. Le due forme dell'id (`embeddinggemma2-float-v1` dell'engine, `embeddinggemma2_float_v1`
 * della galleria, con o senza `/768`) sono lo stesso spazio; ogni altro no. Il vettore viaggia come Base64 di float little-endian (il formato di
 * `FluidSearchBridge`) e si accetta solo intero: 768 float finiti.
 */
class GalleryAiSpaceTest {

  @Test
  fun leDueFormeDellIdSonoLoStessoSpazio() {
    assertThat(GalleryAiSpace.Fluid).isEqualTo(FluidEmbeddingSpace.EmbeddingGemma2)
    assertThat(GalleryAiSpace.Internal).isEqualTo(SpaceCode.EMBEDDINGGEMMA2_FLOAT_V1)
    for (raw in listOf(
      "embeddinggemma2-float-v1", "embeddinggemma2_float_v1", "embeddinggemma2-float-v1/768", "embeddinggemma2_float_v1/768",
      "EmbeddingGemma2-Float-V1", "  embeddinggemma2_float_v1  ", SpaceCode.EMBEDDINGGEMMA2_FLOAT_V1.code, FluidEmbeddingSpace.EmbeddingGemma2.id,
    )) {
      assertThat(GalleryAiSpace.normalize(raw)).isEqualTo("embeddinggemma2-float-v1")
    }
  }

  @Test
  fun ogniAltroSpazioNonEQuelloDellaGalleria() {
    for (raw in listOf(
      null, "", " ", "embeddinggemma2-float-v2", "embeddinggemma2-int8-v1", "embeddinggemma2-float-v1/256", "embeddinggemma2-float-v1/", "embeddinggemma2-float-v1/768/x",
      "embeddinggemma-float-v1", "clip-vit-b32", "embeddinggemma2 float v1", "embeddinggemma2-float-v1;768",
    )) {
      assertThat(GalleryAiSpace.normalize(raw)).isNull()
    }
  }

  @Test
  fun ilCodecEQuelloDiFluidSearchBridge() {
    val vector = FloatArray(GalleryAiSpace.Dimensions) { (it - 384) / 97f }
    val encoded = GalleryAiSpace.encode(vector)
    // Byte per byte: float little-endian in Base64 standard.
    val bytes = Base64.getDecoder().decode(encoded)
    assertThat(bytes.size).isEqualTo(768 * 4)
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    assertThat(buffer.getFloat(4 * 10)).isEqualTo(vector[10])
    assertThat(GalleryAiSpace.decode(encoded)?.toList()).isEqualTo(vector.toList())
  }

  @Test
  fun unVettoreSiAccettaSoloIntero() {
    assertThat(GalleryAiSpace.decode(null)).isNull()
    assertThat(GalleryAiSpace.decode("")).isNull()
    assertThat(GalleryAiSpace.decode("non base64 !!")).isNull()
    assertThat(GalleryAiSpace.decode(GalleryAiSpace.encode(FloatArray(767)))).isNull()
    assertThat(GalleryAiSpace.decode(GalleryAiSpace.encode(FloatArray(769)))).isNull()
    assertThat(GalleryAiSpace.decode(GalleryAiSpace.encode(FloatArray(768) { if (it == 0) Float.POSITIVE_INFINITY else 0f }))).isNull()
    assertThat(GalleryAiSpace.decode(GalleryAiSpace.encode(FloatArray(768) { if (it == 5) Float.NaN else 0f }))).isNull()
    // Un testo lunghissimo non si prova nemmeno a leggere.
    assertThat(GalleryAiSpace.decode("A".repeat(100_000))).isNull()
    // Lo spazio decide prima del vettore; 768 zeri o sub-epsilon sono scartati; un vettore valido viene normalizzato a norma 1.
    val good = GalleryAiSpace.encode(FloatArray(768) { 0.25f })
    val normalized = checkNotNull(GalleryAiSpace.callerVector(good, "embeddinggemma2_float_v1"))
    assertThat(kotlin.math.sqrt(normalized.sumOf { (it * it).toDouble() })).isWithin(1e-5).of(1.0)
    assertThat(GalleryAiSpace.callerVector(good, null)).isNull()
    assertThat(GalleryAiSpace.callerVector(good, "altro")).isNull()
    assertThat(GalleryAiSpace.callerVector(GalleryAiSpace.encode(FloatArray(768)), "embeddinggemma2-float-v1")).isNull()
    assertThat(GalleryAiSpace.callerVector(GalleryAiSpace.encode(FloatArray(768) { 1e-12f }), "embeddinggemma2-float-v1")).isNull()
  }

  @Test
  fun aNorma1SoloUnVettoreDelloSpazio() {
    val unit = checkNotNull(GalleryAiSpace.unit(FloatArray(768) { 2f }))
    assertThat(kotlin.math.sqrt(unit.sumOf { (it * it).toDouble() })).isWithin(1e-5).of(1.0)
    assertThat(GalleryAiSpace.unit(FloatArray(768))).isNull()
    assertThat(GalleryAiSpace.unit(FloatArray(10) { 1f })).isNull()
  }
}
