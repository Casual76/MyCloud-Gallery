package dev.pampa.mycloudgallery.core.backup.upload

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.nas.contract.NasError
import dev.pampa.mycloudgallery.core.nas.contract.NasIoException
import dev.pampa.mycloudgallery.core.nas.contract.NasRandomFile
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test

/**
 * C2 (audit 1, cantiere 3): la rilettura di verifica riprendibile. Si ferma quando le regole o il tempo lo dicono, salva lo stato dello SHA-256 in un
 * file atomico accanto al diario e il giro dopo riprende da li' (solo se il temporaneo e' lo stesso): il digest finale e' quello di `MessageDigest`
 * e i byte gia' riletti non si rileggono.
 */
class ResumableVerifyTest {

  private val dir: File = Files.createTempDirectory("backup-verify").toFile()

  @After
  fun clean() {
    dir.deleteRecursively()
  }

  /** Un temporaneo del NAS in memoria: conta i byte letti; puo' fallire a un offset o finire prima. */
  private class MemoryFile(
    private val data: ByteArray,
    override val stamp: NasStamp = NasStamp(data.size.toLong(), 1_000, 7),
    private val failAt: Long? = null,
    private val endsAt: Long = data.size.toLong(),
  ) : NasRandomFile {
    var bytesRead = 0L
    override val size: Long get() = stamp.size

    override suspend fun read(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
      if (failAt != null && offset + len > failAt) throw NasIoException(NasError.Timeout)
      if (offset >= endsAt) return -1
      val n = minOf(len.toLong(), endsAt - offset).toInt()
      System.arraycopy(data, offset.toInt(), buf, off, n)
      bytesRead += n
      return n
    }

    override suspend fun readRange(range: LongRange): ByteArray = data.copyOfRange(range.first.toInt(), range.last.toInt() + 1)

    override fun close() = Unit
  }

  private val identity = ResumableNasVerifier.identityOf("Test", SharePath.parse("Backup/.mcg-tmp/x-bk-1"), Sha256("a".repeat(64)))

  private fun verifier(checkpoints: VerifyCheckpoints) = ResumableNasVerifier(checkpoints, chunkBytes = 1_024, checkpointBytes = 4_096, streams = 3)

  private fun sha(data: ByteArray) = Sha256(PhoneReading.hex(MessageDigest.getInstance("SHA-256").digest(data)))

  @Test
  fun unaRiletturaCompletaDaLoSha256DiMessageDigest() = runBlocking {
    val data = Random(1).nextBytes(10_000)
    val traffic = ArrayList<Long>()
    val read = verifier(VerifyCheckpoints.NONE).read(MemoryFile(data), 1, identity, mayContinue = { true }, traffic = { traffic += it })
    assertThat((read as ResumableRead.Done).sha256).isEqualTo(sha(data))
    assertThat(traffic.sum()).isEqualTo(10_000L)
  }

  /**
   * Fermata a meta' dalle regole: lo stato si salva, il giro dopo (un verificatore nuovo, come dopo la morte del processo) riprende dal punto e
   * rilegge solo il resto. Il digest e' quello giusto; il punto resta finche' chi chiama non lo toglie.
   */
  @Test
  fun fermataAMetaRiprendeDalPuntoSalvato() = runBlocking {
    val data = Random(2).nextBytes(20_000)
    val checkpoints = FileVerifyCheckpoints(dir)
    var allowed = 3
    val first = MemoryFile(data)
    val paused = verifier(checkpoints).read(first, 9, identity, mayContinue = { allowed-- > 0 }, traffic = {})
    assertThat(paused).isEqualTo(ResumableRead.Paused)
    val point = checkNotNull(checkpoints.load(9))
    // Tre gruppi da 3 blocchi da 1 KiB.
    assertThat(point.offset).isEqualTo(3L * 3 * 1_024)
    assertThat(checkpoints.itemIds()).containsExactly(9L)

    val second = MemoryFile(data)
    val done = verifier(checkpoints).read(second, 9, identity, mayContinue = { true }, traffic = {})
    assertThat((done as ResumableRead.Done).sha256).isEqualTo(sha(data))
    assertThat(second.bytesRead).isEqualTo(data.size - point.offset)
    checkpoints.clear(9)
    assertThat(checkpoints.itemIds()).isEmpty()
  }

  /** Un temporaneo diverso (timbro cambiato: riscritto o sostituito) non riprende da un punto vecchio: si rilegge tutto. */
  @Test
  fun unTemporaneoCambiatoNonRiprendeDaUnPuntoVecchio() = runBlocking {
    val data = Random(3).nextBytes(20_000)
    val checkpoints = FileVerifyCheckpoints(dir)
    var allowed = 2
    verifier(checkpoints).read(MemoryFile(data), 4, identity, mayContinue = { allowed-- > 0 }, traffic = {})
    assertThat(checkpoints.load(4)).isNotNull()

    val rewritten = MemoryFile(data, stamp = NasStamp(data.size.toLong(), 2_000, 8))
    val done = verifier(checkpoints).read(rewritten, 4, identity, mayContinue = { true }, traffic = {})
    assertThat((done as ResumableRead.Done).sha256).isEqualTo(sha(data))
    assertThat(rewritten.bytesRead).isEqualTo(data.size.toLong())
    // Un'altra identita' (un altro temporaneo, un altro SHA-256 atteso) neppure.
    allowed = 2
    verifier(checkpoints).read(MemoryFile(data), 5, identity, mayContinue = { allowed-- > 0 }, traffic = {})
    val other = ResumableNasVerifier.identityOf("Test", SharePath.parse("Backup/.mcg-tmp/x-bk-5"), Sha256("b".repeat(64)))
    val fresh = MemoryFile(data)
    verifier(checkpoints).read(fresh, 5, other, mayContinue = { true }, traffic = {})
    assertThat(fresh.bytesRead).isEqualTo(data.size.toLong())
  }

  /** Un errore del NAS a meta': il punto raggiunto si salva e l'errore risale; la ripresa parte da li'. */
  @Test
  fun unErroreDelNasSalvaIlPuntoERisale() = runBlocking {
    val data = Random(4).nextBytes(20_000)
    val checkpoints = FileVerifyCheckpoints(dir)
    val failing = MemoryFile(data, failAt = 12_000)
    val failed = verifier(checkpoints).read(failing, 2, identity, mayContinue = { true }, traffic = {})
    assertThat((failed as ResumableRead.Failed).error).isEqualTo(NasError.Timeout)
    val point = checkNotNull(checkpoints.load(2))
    assertThat(point.offset).isGreaterThan(0L)
    assertThat(point.offset).isAtMost(12_000L)
    val resumed = MemoryFile(data)
    val done = verifier(checkpoints).read(resumed, 2, identity, mayContinue = { true }, traffic = {})
    assertThat((done as ResumableRead.Done).sha256).isEqualTo(sha(data))
    assertThat(resumed.bytesRead).isEqualTo(data.size - point.offset)
  }

  /** Un file che finisce prima della dimensione del suo timbro non e' la copia. */
  @Test
  fun unFileCortoNonELaCopia() = runBlocking {
    val data = Random(5).nextBytes(10_000)
    val read = verifier(VerifyCheckpoints.NONE).read(MemoryFile(data, endsAt = 7_000), 1, identity, mayContinue = { true }, traffic = {})
    assertThat(read).isEqualTo(ResumableRead.Short)
  }

  /** Il file del punto: torna uguale; uno rovinato (un byte cambiato, troncato, di un altro elemento) vale come assente. */
  @Test
  fun ilFileDelPuntoTornaUgualeEUnoRovinatoValeComeAssente() = runBlocking {
    val sha = ResumableSha256().apply { update(ByteArray(5_000) { it.toByte() }) }
    val point = VerifyCheckpoint(77, identity, NasStamp(9_000, 1_234, null), 5_000, sha.snapshot())
    val bytes = FileVerifyCheckpoints.encode(point)
    val back = checkNotNull(FileVerifyCheckpoints.decode(bytes))
    assertThat(back.itemId).isEqualTo(77L)
    assertThat(back.matches(identity, NasStamp(9_000, 1_234, null))).isTrue()
    assertThat(back.offset).isEqualTo(5_000L)
    assertThat(back.state).isEqualTo(point.state)
    val damaged = bytes.copyOf().also { it[20] = (it[20] + 1).toByte() }
    assertThat(FileVerifyCheckpoints.decode(damaged)).isNull()
    assertThat(FileVerifyCheckpoints.decode(bytes.copyOf(bytes.size - 3))).isNull()

    val store = FileVerifyCheckpoints(dir)
    store.save(point)
    assertThat(store.load(77)?.offset).isEqualTo(5_000L)
    // Il nome del file e' solo l'id numerico: nessun nome o percorso dell'utente.
    assertThat(dir.list()!!.toList()).containsExactly("77.state")
    File(dir, "78.state").writeBytes(bytes)
    assertThat(store.load(78)).isNull()
    store.clear(77)
    assertThat(store.load(77)).isNull()
  }
}
