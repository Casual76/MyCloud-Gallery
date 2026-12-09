package dev.pampa.mycloudgallery.core.ai.compute

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.ai.contract.AiScope
import dev.pampa.mycloudgallery.core.ai.contract.AiStatus
import dev.pampa.mycloudgallery.core.ai.contract.AiStop
import dev.pampa.mycloudgallery.core.ai.contract.AiWaitReason
import dev.pampa.mycloudgallery.core.model.MediaKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Cantiere 5B: la memoria del telefono nel calcolo (telefoni da 3-4 GB). Fra un lotto e l'altro la memoria scarsa ([AiMemoryState.LOW]) ferma la
 * tappa **pulita** ([AiStop.MEMORY_LOW]: cio' che e' finito e' salvato e pubblicato, l'unita' lasciata, niente ricalcolato alla ripresa). Prima
 * di ogni media la memoria stretta ([AiMemoryState.BUSY]) fa aspettare **quel** media, mai saltarlo, e mai fermare o saltare il lotto intero.
 */
class MemoryGateTest {

  private val forever = Duration.INFINITE
  private val common = TestFamily.COMMON

  @Test
  fun laMemoriaScarsaFraUnLottoELAltroFermaPulitaLaTappa_eLaRipresaNonRicalcolaNiente() = runTest {
    val f = TestFamily()
    val keys = (1..6).map { f.nas.add(common, concepts = "gita $it") }
    val phone = f.anna()
    phone.restart(AiComputeConfig(batch = 2, reducedBatch = 1))
    // Dopo i primi due media la memoria e' scarsa: il controllo fra il primo lotto e il secondo ferma la tappa.
    phone.memory = { if (phone.embedded >= 2) AiMemoryState.LOW else AiMemoryState.OK }

    val r = phone.engine.run(AiScope.Share(common), forever)

    assertThat(r.stoppedBy).isEqualTo(AiStop.MEMORY_LOW)
    assertThat(r.computed).isEqualTo(2)
    assertThat(phone.embedded).isEqualTo(2)
    // Pulita: i due finiti sono pubblicati, l'unita' e' lasciata (nessuna prenotazione appesa), lo stato dice "riprendo fra poco".
    assertThat(f.published(common, phone.id)).hasSize(2)
    assertThat(f.nas.of(common).leases).isEmpty()
    assertThat(phone.engine.status.value).isEqualTo(AiStatus.Waiting(AiWaitReason.NEXT_STAGE))
    assertThat(phone.engine.counters.memoryStops.get()).isEqualTo(1)

    // La memoria torna: il resto si calcola, i due di prima no.
    phone.memory = { AiMemoryState.OK }
    phone.engine.run(AiScope.Share(common), forever)
    assertThat(phone.embedded).isEqualTo(6)
    assertThat(f.published(common, phone.id)).containsExactlyElementsIn(keys)
    assertThat(phone.images.perImage.values.toSet()).containsExactly(1)
  }

  @Test
  fun laMemoriaScarsaAMetaLottoFermaAlMediaDopo_eIlLottoFattoFinoALiEPubblicato() = runTest {
    val f = TestFamily()
    (1..6).forEach { f.nas.add(common, concepts = "mare $it") }
    val phone = f.anna()
    phone.restart(AiComputeConfig(batch = 4, reducedBatch = 1))
    phone.memory = { if (phone.embedded >= 1) AiMemoryState.LOW else AiMemoryState.OK }

    val r = phone.engine.run(AiScope.Share(common), forever)

    assertThat(r.stoppedBy).isEqualTo(AiStop.MEMORY_LOW)
    assertThat(r.computed).isEqualTo(1)
    // Il media finito prima dello stop e' salvato e messo nell'outbox col suo lotto: niente si perde.
    assertThat(f.published(common, phone.id)).hasSize(1)
    assertThat(f.nas.of(common).leases).isEmpty()
  }

  @Test
  fun laMemoriaStrettaFaAspettareIlMedia_senzaSaltareNienteNeFermareIlLotto() = runTest {
    val f = TestFamily()
    val keys = (1..6).map { f.nas.add(common, concepts = "neve $it") }
    val phone = f.anna()
    val pauses = ArrayList<Duration>()
    phone.restart(AiComputeConfig(batch = 3, reducedBatch = 1, busyPause = 1.seconds, busyMaxWait = 10.seconds), pauses = pauses)
    // Stretta per tre letture (il primo media aspetta tre pause), poi la memoria torna.
    phone.memory = { if (pauses.size < 3) AiMemoryState.BUSY else AiMemoryState.OK }

    val r = phone.engine.run(AiScope.Share(common), forever)

    assertThat(r.stoppedBy).isNull()
    assertThat(r.computed).isEqualTo(6)
    assertThat(r.skipped).isEqualTo(0)
    assertThat(pauses).containsExactly(1.seconds, 1.seconds, 1.seconds)
    assertThat(f.published(common, phone.id)).containsExactlyElementsIn(keys)
    assertThat(phone.engine.counters.memoryWaits.get()).isEqualTo(1)
    assertThat(phone.engine.counters.memoryStops.get()).isEqualTo(0)
  }

  @Test
  fun lAttesaDellaMemoriaEPerLotto_poiIMediaVannoAvanti_laTappaNonSiFermaPerLaMemoriaStretta() = runTest {
    val f = TestFamily()
    (1..4).forEach { f.nas.add(common, concepts = "bosco $it") }
    val phone = f.anna()
    val pauses = ArrayList<Duration>()
    phone.restart(AiComputeConfig(batch = 2, reducedBatch = 1, busyPause = 1.seconds, busyMaxWait = 3.seconds), pauses = pauses)
    phone.memory = { AiMemoryState.BUSY }

    val r = phone.engine.run(AiScope.Share(common), forever)

    assertThat(r.stoppedBy).isNull()
    assertThat(r.computed).isEqualTo(4)
    // Review Wave 2 (M6): tre pause da 1 s **per lotto** (l'attesa massima), poi i media del lotto vanno avanti senza aspettare: due lotti da due.
    // Prima erano tre pause per ogni media: con la memoria stretta a lungo la tappa faceva pochi media.
    assertThat(pauses).hasSize(2 * 3)
    assertThat(phone.engine.counters.memoryWaits.get()).isEqualTo(2)
  }

  @Test
  fun iMediaDelSoloTelefonoSiFermanoPulitiAncheLoro() = runTest {
    val f = TestFamily()
    val phone = f.anna()
    (1..5).forEach { phone.phoneMedia[f.nas.newKey()] = MediaKind.PHOTO to "casa $it" }
    phone.restart(AiComputeConfig(batch = 2, reducedBatch = 1))
    phone.memory = { if (phone.embedded >= 2) AiMemoryState.LOW else AiMemoryState.OK }

    val r = phone.engine.run(AiScope.PhoneOnly, forever)

    assertThat(r.stoppedBy).isEqualTo(AiStop.MEMORY_LOW)
    assertThat(r.computed).isEqualTo(2)
  }

  @Test
  fun tuttiGliAmbitiSiFermanoAllaMemoriaScarsa() = runTest {
    val f = TestFamily()
    (1..3).forEach { f.nas.add(common, concepts = "lago $it") }
    val phone = f.anna()
    phone.memory = { AiMemoryState.LOW }

    val results = phone.engine.runAll(forever)

    assertThat(results).hasSize(1)
    assertThat(results.single().second.stoppedBy).isEqualTo(AiStop.MEMORY_LOW)
    assertThat(phone.embedded).isEqualTo(0)
  }

  @Test
  fun unaLetturaDellaMemoriaCheLanciaValeCeMemoria() = runTest {
    val f = TestFamily()
    (1..3).forEach { f.nas.add(common, concepts = "prato $it") }
    val phone = f.anna()
    phone.memory = { throw IllegalStateException("ActivityManager non risponde") }

    val r = phone.engine.run(AiScope.Share(common), forever)

    assertThat(r.stoppedBy).isNull()
    assertThat(r.computed).isEqualTo(3)
  }

  @Test
  fun loStatoDellaMemoriaDaiNumeriDiMemoryInfo() {
    val mib = 1L shl 20
    val margin = AiMemoryState.DEFAULT_MARGIN_BYTES
    assertThat(AiMemoryState.of(availBytes = 3_000 * mib, thresholdBytes = 200 * mib, lowMemory = false)).isEqualTo(AiMemoryState.OK)
    assertThat(AiMemoryState.of(availBytes = 3_000 * mib, thresholdBytes = 200 * mib, lowMemory = true)).isEqualTo(AiMemoryState.LOW)
    assertThat(AiMemoryState.of(availBytes = 200 * mib, thresholdBytes = 200 * mib, lowMemory = false)).isEqualTo(AiMemoryState.LOW)
    assertThat(AiMemoryState.of(availBytes = 150 * mib, thresholdBytes = 200 * mib, lowMemory = false)).isEqualTo(AiMemoryState.LOW)
    assertThat(AiMemoryState.of(availBytes = 200 * mib + margin, thresholdBytes = 200 * mib, lowMemory = false)).isEqualTo(AiMemoryState.BUSY)
    assertThat(AiMemoryState.of(availBytes = 200 * mib + margin + 1, thresholdBytes = 200 * mib, lowMemory = false)).isEqualTo(AiMemoryState.OK)
    // Numeri non noti non fermano niente.
    assertThat(AiMemoryState.of(availBytes = 0, thresholdBytes = 0, lowMemory = false)).isEqualTo(AiMemoryState.OK)
    assertThat(AiMemoryState.of(availBytes = 100 * mib, thresholdBytes = -1, lowMemory = false, marginBytes = 0)).isEqualTo(AiMemoryState.OK)
  }

  @Test
  fun loStopPerMemoriaDiceRiprendoFraPoco() {
    assertThat(AiComputeEngine.waitingFor(AiStop.MEMORY_LOW)).isEqualTo(AiStatus.Waiting(AiWaitReason.NEXT_STAGE))
  }
}
