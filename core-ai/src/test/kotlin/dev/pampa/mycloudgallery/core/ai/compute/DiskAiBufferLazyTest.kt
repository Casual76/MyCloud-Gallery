package dev.pampa.mycloudgallery.core.ai.compute

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.trust.data.SegmentClass
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Wave A3 (P0-5, avvio freddo): il buffer di analisi nasce col grafo, sul thread principale. Il costruttore non tocca piu' il disco; la cartella
 * si rilegge una volta sola, al primo accesso vero o con `ensureScanned` (su IO), con gli stessi conti e la stessa pulizia di prima (D10,
 * invariante 9 del §5.5).
 */
class DiskAiBufferLazyTest {
  @get:Rule val tmp = TemporaryFolder()

  private val free = 8L * 1024 * 1024 * 1024

  @Test
  fun ilCostruttoreNonToccaIlDiscoEIlPrimoAccessoRileggeEPulisce() = runTest {
    val dir = tmp.newFolder("buffer")
    val nas = SimNas()
    val a = nas.newKey()
    val b = nas.newKey()
    assertThat(DiskAiBuffer(dir, freeSpace = { free }).put(a, SegmentClass.ANALYSIS, ByteArray(40) { 1 })).isTrue()
    val orphan = File(dir, "${b.hex}.analysis.tmp").apply { writeBytes(ByteArray(7)) } // morte durante una scrittura
    val stranger = File(dir, "estraneo.txt").apply { writeBytes(ByteArray(3)) }

    val reopened = DiskAiBuffer(dir, freeSpace = { free })
    // Il costruttore non legge e non cancella niente.
    assertThat(reopened.isScanned).isFalse()
    assertThat(orphan.exists()).isTrue()
    assertThat(stranger.exists()).isTrue()

    // Il primo accesso vero rilegge la cartella: i conti dai file veri, via i temporanei e i nomi estranei.
    assertThat(reopened.contains(a, SegmentClass.ANALYSIS)).isTrue()
    assertThat(reopened.isScanned).isTrue()
    assertThat(reopened.usedBytes.value).isEqualTo(40)
    assertThat(orphan.exists()).isFalse()
    assertThat(stranger.exists()).isFalse()
    assertThat(reopened.get(a, SegmentClass.ANALYSIS)!!.size).isEqualTo(40)
  }

  @Test
  fun iByteUsatiLettiPerPrimiRileggonoLaCartella() = runTest {
    val dir = tmp.newFolder("buffer")
    val a = SimNas().newKey()
    DiskAiBuffer(dir, freeSpace = { free }).put(a, SegmentClass.HQ, ByteArray(25) { 2 })

    val reopened = DiskAiBuffer(dir, freeSpace = { free })
    assertThat(reopened.isScanned).isFalse()
    // Chi guarda solo i byte usati (la Diagnostica, la scheda dell'analisi) vede gia' il conto vero, mai uno zero inventato.
    assertThat(reopened.usedBytes.value).isEqualTo(25)
    assertThat(reopened.isScanned).isTrue()
  }

  @Test
  fun ensureScannedRileggeUnaVoltaSola() = runTest {
    val dir = tmp.newFolder("buffer")
    val nas = SimNas()
    val a = nas.newKey()
    val b = nas.newKey()
    DiskAiBuffer(dir, freeSpace = { free }).put(a, SegmentClass.ANALYSIS, ByteArray(40) { 1 })

    val reopened = DiskAiBuffer(dir, freeSpace = { free })
    reopened.ensureScanned()
    assertThat(reopened.isScanned).isTrue()
    assertThat(reopened.usedBytes.value).isEqualTo(40)

    // Un blob scritto da un'altra istanza dopo la rilettura non si vede: la cartella si rilegge solo all'apertura (come prima nel costruttore).
    DiskAiBuffer(dir, freeSpace = { free }).put(b, SegmentClass.ANALYSIS, ByteArray(10) { 3 })
    reopened.ensureScanned()
    assertThat(reopened.usedBytes.value).isEqualTo(40)
    assertThat(reopened.contains(b, SegmentClass.ANALYSIS)).isFalse()
  }

  @Test
  fun svuotareUnBufferMaiRilettoLoLasciaVuotoESenzaRiletture() = runTest {
    val dir = tmp.newFolder("buffer")
    val a = SimNas().newKey()
    DiskAiBuffer(dir, freeSpace = { free }).put(a, SegmentClass.ANALYSIS, ByteArray(40) { 1 })

    val reopened = DiskAiBuffer(dir, freeSpace = { free })
    reopened.clear()
    assertThat(reopened.isScanned).isTrue()
    assertThat(reopened.usedBytes.value).isEqualTo(0)
    assertThat(reopened.keys()).isEmpty()
    assertThat(dir.list()!!.toList()).isEmpty()
  }
}
