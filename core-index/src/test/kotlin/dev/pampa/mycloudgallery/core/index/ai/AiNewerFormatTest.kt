package dev.pampa.mycloudgallery.core.index.ai

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.index.contract.SyncScope
import dev.pampa.mycloudgallery.core.index.p3.TestFile
import dev.pampa.mycloudgallery.core.index.replica.store.HeadRow
import dev.pampa.mycloudgallery.core.index.replica.store.SegmentState
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.OcrEngineCode
import dev.pampa.mycloudgallery.core.model.OcrSource
import dev.pampa.mycloudgallery.core.trust.RejectReason
import dev.pampa.mycloudgallery.core.trust.crypto.Hashes
import dev.pampa.mycloudgallery.core.trust.data.AiBody
import dev.pampa.mycloudgallery.core.trust.data.AiClass
import dev.pampa.mycloudgallery.core.trust.data.AiFormatSupport
import dev.pampa.mycloudgallery.core.trust.data.AiSegments
import dev.pampa.mycloudgallery.core.trust.data.ClassedSegment
import dev.pampa.mycloudgallery.core.trust.data.DeviceHead
import dev.pampa.mycloudgallery.core.trust.data.HeadKind
import dev.pampa.mycloudgallery.core.trust.data.HeadSeries
import dev.pampa.mycloudgallery.core.trust.data.IndexKeys
import dev.pampa.mycloudgallery.core.trust.data.OcrBody
import dev.pampa.mycloudgallery.core.trust.data.SegmentClass
import dev.pampa.mycloudgallery.core.trust.data.SegmentRef
import dev.pampa.mycloudgallery.core.trust.nas.NasLayout
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Fase 5B R35, resilienza fra versioni (E-I3, D-R35-1): un dispositivo con un'app piu' vecchia (che conosce solo ML Kit) trova sul NAS un
 * segmento `ocr` letto con Tesseract da un'app piu' nuova. Non e' rovinato: lo mette da parte come [SegmentState.UNSUPPORTED] (non
 * `REJECTED`) e non lo riscarica a ogni giro; quando l'app si aggiorna lo riprende e lo applica **senza** che l'autore pubblichi una testa
 * nuova. Un segmento davvero rovinato nella stessa testa resta rifiutato e non si riscarica (E-I17).
 */
class AiNewerFormatTest {

  @get:Rule val tmp = TemporaryFolder()

  private val share = "test-comune"

  /** L'app vecchia: legge solo i corpi `ocr` di ML Kit. */
  private val mlkitOnly = AiFormatSupport(setOf(OcrEngineCode.MLKIT_V2_LATIN))

  /** Pubblica nella testa `ai` di [device] i segmenti dati, con l'impronta giusta (come in AiReplicaTest). */
  private suspend fun forge(ai: AiWorld, device: AiDevice, segments: List<Pair<ByteArray, ClassedSegment>>, after: Long = 0) {
    val fs = ai.world.nas.share(share)
    segments.forEach { (bytes, seg) -> fs.publishExclusive(NasLayout.aiSegment(device.id, seg.ref.hash), bytes) }
    val state = ai.world.trust.state
    HeadSeries.publish(fs, state, device.base.signer, HeadKind.AI, after, device.base.account) { v ->
      DeviceHead(state.registry.familyId, device.id, fs.shareName, HeadKind.AI, v, state.registry.version, ai.clock.nowMillis(), segments.map { it.second }.sortedBy { it.ref.hash })
        .sign(device.base.signer)
    }
  }

  /** Un segmento `ai` scritto a mano (per un corpo rovinato che il codificatore non accetterebbe). */
  private fun raw(cls: AiClass, entries: List<Pair<ContentKey, ByteArray>>): Pair<ByteArray, ClassedSegment> {
    val sorted = entries.sortedWith { a, b -> IndexKeys.compare(a.first.bytes(), b.first.bytes()) }
    val out = ByteArrayOutputStream()
    out.write("MCGB".toByteArray())
    out.write(2)
    out.write(byteArrayOf(cls.code.toByte(), 0, 0, 0))
    out.write(ByteBuffer.allocate(4).putInt(sorted.size).array())
    sorted.forEach { (k, b) -> out.write(k.bytes()); out.write(ByteBuffer.allocate(4).putInt(b.size).array()) }
    sorted.forEach { out.write(it.second) }
    val bytes = out.toByteArray()
    return bytes to ClassedSegment(cls.segmentClass, SegmentRef(Hashes.sha256Name(bytes), bytes.size.toLong()))
  }

  private fun encoded(cls: AiClass, entries: List<Pair<ContentKey, AiBody>>): Pair<ByteArray, ClassedSegment> =
    AiSegments.encode(cls, entries).let { it.bytes to it.classed }

  private fun files(ai: AiWorld, n: Int): List<TestFile> = (1..n).map { ai.file(share, "Scontrini/IMG_$it.jpg") }

  /** Un giro dell'app di [reader] che sa leggere [support]; restituisce quanti segmenti `ai` ha scaricato. */
  private suspend fun round(reader: AiDevice, support: AiFormatSupport): Int {
    val remote = reader.remote()
    val reads = reader.aiRemoteReading(support)
    reader.engine(remote, reader.shareSync(remote, reads, support = support)).sync(SyncScope(setOf(share), setOf(SegmentClass.THUMB_S)), Duration.INFINITE)
    return reads.segmentReads.get()
  }

  private suspend fun states(reader: AiDevice, author: AiDevice): Map<String, SegmentState> =
    reader.aiStore.segments(share, author.id).associate { it.hash to it.state }

  @Test
  fun unMotoreOcrSconosciuto_siRiprendeDopoLAggiornamento_senzaUnaTestaNuova_eIlRovinatoResta() = runTest {
    val ai = AiWorld(tmp.root)
    val preparer = ai.device("Tablet")
    val author = ai.device("Telefono nuovo")
    val reader = ai.device("Telefono vecchio")
    val fs = files(ai, 3)
    preparer.prepare(fs)

    val vec = encoded(AiClass.VEC, listOf(fs[0].contentKey to AiBodies.vec(1)))
    val tesseractBody = AiBodies.ocr("Totale euro 12").let { OcrBody(OcrEngineCode.TESSERACT_V5_LOCAL, it.recipe, OcrSource.ANALYSIS, it.lines) }
    val tesseract = encoded(AiClass.OCR, listOf(fs[1].contentKey to tesseractBody))
    val nan = AiSegments.encodeBody(AiBodies.vec(3)).also { it[8] = 0x7e; it[9] = 0 }
    val corrupt = raw(AiClass.VEC, listOf(fs[2].contentKey to nan))
    forge(ai, author, listOf(vec, tesseract, corrupt))
    val headsBefore = author.aiHeads()

    // 1. L'app vecchia: il vettore si applica, Tesseract e' "piu' nuovo" (non rifiutato), il segmento rovinato e' rifiutato.
    assertThat(round(reader, mlkitOnly)).isEqualTo(3)
    assertThat(reader.winners().keys).containsExactly(Triple(share, fs[0].contentKey, AiClass.VEC))
    assertThat(states(reader, author)).containsExactly(
      vec.second.ref.hash, SegmentState.APPLIED,
      tesseract.second.ref.hash, SegmentState.UNSUPPORTED,
      corrupt.second.ref.hash, SegmentState.REJECTED,
    )
    assertThat(reader.counters.rejected()).containsExactly(RejectReason.NEWER_FORMAT, 1, RejectReason.INVALID_FIELD, 1)
    val parked = reader.aiStore.segments(share, author.id).single { it.state == SegmentState.UNSUPPORTED }
    assertThat(parked.readLevel).isEqualTo(mlkitOnly.level)

    // 2. Un altro giro della stessa app vecchia, senza teste nuove: niente si riscarica (ne' il "piu' nuovo" ne' il rovinato).
    assertThat(round(reader, mlkitOnly)).isEqualTo(0)
    assertThat(states(reader, author).getValue(tesseract.second.ref.hash)).isEqualTo(SegmentState.UNSUPPORTED)

    // 3. L'app si aggiorna (conosce Tesseract). Nessuna testa nuova sul NAS: si riscarica SOLO il segmento messo da parte, e si applica.
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(1)
    assertThat(author.aiHeads()).isEqualTo(headsBefore)
    assertThat(reader.winners().keys).containsExactly(
      Triple(share, fs[0].contentKey, AiClass.VEC),
      Triple(share, fs[1].contentKey, AiClass.OCR),
    )
    val applied = reader.sink.applied.map { it.entry }.filterIsInstance<AiEntry.Text>().single()
    assertThat(applied.body.engine).isEqualTo(OcrEngineCode.TESSERACT_V5_LOCAL)
    assertThat(states(reader, author)).containsExactly(
      vec.second.ref.hash, SegmentState.APPLIED,
      tesseract.second.ref.hash, SegmentState.APPLIED,
      corrupt.second.ref.hash, SegmentState.REJECTED,
    )

    // 4. Ancora un giro con l'app aggiornata: niente da riscaricare, il rovinato resta fuori finche' l'autore non ripubblica (E-I17).
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(0)
    assertThat(states(reader, author).getValue(corrupt.second.ref.hash)).isEqualTo(SegmentState.REJECTED)
  }

  @Test
  fun unSegmentoPiuNuovoAncheDopoLAggiornamento_restaDaParteConIlLivelloNuovo_eNonSiRiscaricaAOgniGiro() = runTest {
    val ai = AiWorld(tmp.root)
    val preparer = ai.device("Tablet")
    val author = ai.device("Telefono del futuro")
    val reader = ai.device("Telefono")
    val fs = files(ai, 1)
    preparer.prepare(fs)
    // Un motore che nemmeno l'app di oggi conosce (scritto da una versione futura).
    val future = OcrEngineCode.entries.maxOf { it.wire } + 1
    val body = AiSegments.encodeBody(AiBodies.ocr("Totale euro 12")).also { it[1] = future.toByte() }
    val segment = raw(AiClass.OCR, listOf(fs[0].contentKey to body))
    forge(ai, author, listOf(segment))

    assertThat(round(reader, mlkitOnly)).isEqualTo(1)
    assertThat(reader.aiStore.segments(share, author.id).single().readLevel).isEqualTo(mlkitOnly.level)
    // Aggiornata, l'app riprova una volta; ancora "piu' nuovo": da parte con il livello nuovo, e non si riscarica piu' a ogni giro.
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(1)
    val row = reader.aiStore.segments(share, author.id).single()
    assertThat(row.state).isEqualTo(SegmentState.UNSUPPORTED)
    assertThat(row.readLevel).isEqualTo(AiFormatSupport.CURRENT.level)
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(0)
    assertThat(reader.winners()).isEmpty()
  }

  @Test
  fun upgradeDaPreR35_recuperaUnaVoltaGliOcrRejectedConEntriesZero_eNonVaInLoopSuiCorrotti() = runTest {
    val ai = AiWorld(tmp.root)
    val preparer = ai.device("Tablet")
    val author = ai.device("Telefono R35")
    val reader = ai.device("Telefono aggiornato da 98caf9e9")
    val fs = files(ai, 3)
    preparer.prepare(fs)

    val tesseractBody = AiBodies.ocr("Ricevuta parcheggio").let { OcrBody(OcrEngineCode.TESSERACT_V5_LOCAL, it.recipe, OcrSource.ANALYSIS, it.lines) }
    val tesseract = encoded(AiClass.OCR, listOf(fs[0].contentKey to tesseractBody))
    val corruptOcrBody = AiSegments.encodeBody(AiBodies.ocr("x")).also { it[1] = 0 } // motore 0 = INVALID_FIELD
    val corruptOcr = raw(AiClass.OCR, listOf(fs[1].contentKey to corruptOcrBody))
    val nanVec = AiSegments.encodeBody(AiBodies.vec(3)).also { it[8] = 0x7e; it[9] = 0 }
    val corruptVec = raw(AiClass.VEC, listOf(fs[2].contentKey to nanVec))
    forge(ai, author, listOf(tesseract, corruptOcr, corruptVec))

    // Semina la replica esattamente come la lasciava 98caf9e9: testa salvata + tutti e tre i segmenti REJECTED con entries = 0.
    val remoteHead = reader.remote().let { reader.aiRemoteReading(AiFormatSupport.CURRENT).latestHead(share, author.id, null) }
    val accepted = ((remoteHead as dev.pampa.mycloudgallery.core.index.contract.RemoteResult.Ok).value as dev.pampa.mycloudgallery.core.index.contract.HeadFetch.Accepted).head
    val headRow = HeadRow(share, author.id, accepted.version, accepted.mark.contentHash, accepted.registryVersion, accepted.createdAtNasMillis)
    reader.aiStore.applyHead(
      AiHeadApplication(
        head = headRow,
        segments = listOf(
          AiSegmentRow(author.id, tesseract.second.ref.hash, AiClass.OCR, tesseract.second.ref.size, SegmentState.REJECTED, entries = 0),
          AiSegmentRow(author.id, corruptOcr.second.ref.hash, AiClass.OCR, corruptOcr.second.ref.size, SegmentState.REJECTED, entries = 0),
          AiSegmentRow(author.id, corruptVec.second.ref.hash, AiClass.VEC, corruptVec.second.ref.size, SegmentState.REJECTED, entries = 0),
        ),
        entries = emptyMap(),
      ),
    )

    // 1. Primo giro dopo l'upgrade a R35 (nessuna testa nuova sul NAS): riprova SOLO i 2 OCR legacy (entries=0), NON il VEC corrotto.
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(2)
    assertThat(reader.winners().keys).containsExactly(Triple(share, fs[0].contentKey, AiClass.OCR))
    val rowsAfter = reader.aiStore.segments(share, author.id).associateBy { it.hash }
    assertThat(rowsAfter.getValue(tesseract.second.ref.hash).state).isEqualTo(SegmentState.APPLIED)
    assertThat(rowsAfter.getValue(corruptOcr.second.ref.hash).state).isEqualTo(SegmentState.REJECTED)
    assertThat(rowsAfter.getValue(corruptOcr.second.ref.hash).entries).isLessThan(0)
    assertThat(rowsAfter.getValue(corruptVec.second.ref.hash).state).isEqualTo(SegmentState.REJECTED)

    // 2. Giro successivo: il corrotto ha entries < 0, quindi 0 download (nessun loop).
    assertThat(round(reader, AiFormatSupport.CURRENT)).isEqualTo(0)
  }
}
