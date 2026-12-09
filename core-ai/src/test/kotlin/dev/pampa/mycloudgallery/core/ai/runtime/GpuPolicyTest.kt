package dev.pampa.mycloudgallery.core.ai.runtime

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.ai.contract.AiBackend
import dev.pampa.mycloudgallery.core.ai.testing.AiTestInputs
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagCode
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Cantiere 5B: la regola "GPU adesso" del 440M ([LiteRtLmImageEmbedder.gpuNow]). Sui telefoni da 3-4 GB con l'app in primo piano il 440M non gira
 * su GPU (circa 800 MB di PSS): il motore si apre su CPU, e un motore GPU gia' aperto si chiude e passa alla CPU. Non e' un ripiego (la GPU non
 * e' rotta): niente `AI_GPU_FALLBACK`, e con la regola di nuovo vera la GPU torna alla prossima apertura.
 */
class GpuPolicyTest {

  private val images = listOf(AiTestInputs.image("cane spiaggia"), AiTestInputs.image("scontrino"))

  private fun embedder(factory: FakeSessionFactory, diags: MutableList<DiagCode>) = LiteRtLmImageEmbedder(factory) { diags += it }

  @Test
  fun conLaGpuNonAmmessaIlMotoreSiApreSuCpuSenzaRipiego() = runTest {
    val factory = FakeSessionFactory()
    val diags = mutableListOf<DiagCode>()
    val embedder = embedder(factory, diags)
    embedder.gpuNow = { false }

    assertThat(embedder.embed(images)).hasSize(2)

    assertThat(factory.attempts).containsExactly(AiBackend.CPU)
    assertThat(embedder.backend.value).isEqualTo(AiBackend.CPU)
    assertThat(diags).isEmpty()
  }

  @Test
  fun unMotoreGpuApertoSiChiudeQuandoLaRegolaCambia_ePoiLaGpuTorna() = runTest {
    val factory = FakeSessionFactory()
    val diags = mutableListOf<DiagCode>()
    val embedder = embedder(factory, diags)
    var foregroundOnLowTier = false
    embedder.gpuNow = { !foregroundOnLowTier }

    embedder.embed(images)
    assertThat(embedder.backend.value).isEqualTo(AiBackend.GPU)

    // L'app torna in primo piano su un telefono da 3-4 GB: alla prossima immagine il motore GPU si chiude e si riapre su CPU.
    foregroundOnLowTier = true
    assertThat(embedder.embed(images)).hasSize(2)
    assertThat(factory.attempts).containsExactly(AiBackend.GPU, AiBackend.CPU).inOrder()
    assertThat(factory.closed.map { it.backend }).containsExactly(AiBackend.GPU)
    assertThat(embedder.backend.value).isEqualTo(AiBackend.CPU)
    assertThat(diags).isEmpty()

    // In secondo piano, dopo il rilascio di fine tappa, la GPU torna.
    foregroundOnLowTier = false
    embedder.release()
    embedder.embed(images)
    assertThat(factory.attempts).containsExactly(AiBackend.GPU, AiBackend.CPU, AiBackend.GPU).inOrder()
    assertThat(embedder.backend.value).isEqualTo(AiBackend.GPU)
    assertThat(diags).isEmpty()
  }

  @Test
  fun unaRegolaCheLanciaValeSi() = runTest {
    val factory = FakeSessionFactory()
    val embedder = embedder(factory, mutableListOf())
    embedder.gpuNow = { throw IllegalStateException("stato del processo non letto") }

    embedder.embed(images)

    assertThat(factory.attempts).containsExactly(AiBackend.GPU)
  }
}
