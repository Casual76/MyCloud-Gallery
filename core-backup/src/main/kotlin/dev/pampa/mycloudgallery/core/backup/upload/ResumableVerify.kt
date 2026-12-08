package dev.pampa.mycloudgallery.core.backup.upload

import dev.pampa.mycloudgallery.core.common.files.StateFiles
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.nas.contract.NasError
import dev.pampa.mycloudgallery.core.nas.contract.NasIoException
import dev.pampa.mycloudgallery.core.nas.contract.NasRandomFile
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// C2 (audit 1, cantiere 3): la rilettura di verifica (D4) **riprendibile** per i file grandi. Prima la verifica di un temporaneo era un solo
// `readAll` dall'inizio alla fine: un video da 4 GB su un Wi-Fi lento supera i 10 minuti di un lavoro di Android, Android ferma il lavoro, il
// giro dopo rilegge da zero, all'infinito. Adesso lo stato dello SHA-256 ([ResumableSha256]) si salva ogni 64 MiB in un file di stato atomico
// (`noBackupFilesDir/backup-verify/<id elemento>.state`, scritto con `StateFiles`): il giro dopo riprende da li', se il temporaneo e' ancora lo
// stesso (stessa identita', stesso timbro). Nessuna migrazione dello schema Room: il punto vive accanto al diario, non dentro. Mai nomi, percorsi
// o impronte nei log ne' nei nomi dei file (solo l'id numerico dell'elemento).

/**
 * Il punto di ripresa della rilettura di un temporaneo.
 *
 * @property identity chi e' il temporaneo: un'impronta (SHA-256) di share, percorso e SHA-256 atteso ([ResumableNasVerifier.identityOf]), mai il nome.
 * @property stamp il timbro del temporaneo all'apertura: un file riscritto o sostituito non riprende da qui.
 * @property offset i byte gia' riletti (multiplo dei blocchi letti).
 * @property state lo stato dello SHA-256 dopo [offset] byte ([ResumableSha256.snapshot]).
 */
class VerifyCheckpoint(
  val itemId: Long,
  val identity: ByteArray,
  val stamp: NasStamp,
  val offset: Long,
  val state: ByteArray,
) {
  /** Lo stesso temporaneo: identita' e timbro uguali. */
  fun matches(identity: ByteArray, stamp: NasStamp): Boolean = this.identity.contentEquals(identity) && this.stamp == stamp

  override fun toString(): String = "VerifyCheckpoint($offset B)"
}

/** Dove si salvano i punti di ripresa delle riletture (uno per elemento del diario). */
interface VerifyCheckpoints {
  suspend fun load(itemId: Long): VerifyCheckpoint?

  /** Salva il punto (sostituisce quello di prima). Un errore di I/O risale: chi chiama lo assorbe (si perde solo la ripresa). */
  suspend fun save(checkpoint: VerifyCheckpoint)

  suspend fun clear(itemId: Long)

  /** Gli elementi che hanno un punto salvato (per togliere quelli rimasti di elementi finiti). */
  suspend fun itemIds(): List<Long>

  companion object {
    /** Nessun punto: la rilettura riprende dall'inizio dopo un'interruzione (i test e le varianti senza cartella). */
    val NONE: VerifyCheckpoints = object : VerifyCheckpoints {
      override suspend fun load(itemId: Long): VerifyCheckpoint? = null

      override suspend fun save(checkpoint: VerifyCheckpoint) = Unit

      override suspend fun clear(itemId: Long) = Unit

      override suspend fun itemIds(): List<Long> = emptyList()
    }
  }
}

/**
 * I punti di ripresa in [dir] (`noBackupFilesDir/backup-verify/`), un file per elemento (`<id>.state`), scritti in modo atomico (`StateFiles`:
 * temporaneo, forzato su disco, rinomina). Un file rovinato (CRC, versione, lunghezze) vale come assente. Tutto su `Dispatchers.IO`.
 */
class FileVerifyCheckpoints(private val dir: File) : VerifyCheckpoints {

  private fun fileOf(itemId: Long): File = File(dir, "$itemId$SUFFIX")

  override suspend fun load(itemId: Long): VerifyCheckpoint? = withContext(Dispatchers.IO) {
    val bytes = try {
      StateFiles.readBytes(fileOf(itemId), label = LABEL, maxBytes = MAX_FILE_BYTES.toLong())
    } catch (_: IOException) {
      null
    } ?: return@withContext null
    decode(bytes)?.takeIf { it.itemId == itemId }
  }

  override suspend fun save(checkpoint: VerifyCheckpoint) = withContext(Dispatchers.IO) {
    StateFiles.writeBytes(fileOf(checkpoint.itemId), encode(checkpoint), label = LABEL)
  }

  override suspend fun clear(itemId: Long) {
    withContext(Dispatchers.IO) { StateFiles.delete(fileOf(itemId), label = LABEL) }
  }

  override suspend fun itemIds(): List<Long> = withContext(Dispatchers.IO) {
    dir.listFiles().orEmpty().mapNotNull { f -> if (f.isFile && f.name.endsWith(SUFFIX)) f.name.removeSuffix(SUFFIX).toLongOrNull() else null }
  }

  override fun toString(): String = "FileVerifyCheckpoints"

  companion object {
    private const val SUFFIX = ".state"
    private const val LABEL = "punto della verifica"
    private const val MAGIC = 0x4D434756 // "MCGV"
    private const val VERSION = 1
    private const val MAX_FILE_BYTES = 512

    /** Il punto in byte: magia, versione, campi, CRC32 di tutto cio' che precede. */
    fun encode(cp: VerifyCheckpoint): ByteArray {
      require(cp.identity.size == ResumableSha256.DIGEST_BYTES && cp.state.size <= ResumableSha256.MAX_SNAPSHOT_BYTES) { "Punto non valido." }
      val body = ByteArrayOutputStream()
      DataOutputStream(body).use { out ->
        out.writeInt(MAGIC)
        out.writeByte(VERSION)
        out.writeLong(cp.itemId)
        out.write(cp.identity)
        out.writeLong(cp.stamp.size)
        out.writeLong(cp.stamp.modifiedAtMillis)
        out.writeBoolean(cp.stamp.fileId != null)
        out.writeLong(cp.stamp.fileId ?: 0L)
        out.writeLong(cp.offset)
        out.writeShort(cp.state.size)
        out.write(cp.state)
      }
      val bytes = body.toByteArray()
      val crc = CRC32().apply { update(bytes) }.value
      return bytes + ByteArray(8) { i -> (crc ushr (56 - 8 * i)).toByte() }
    }

    /** Il punto da [bytes], o null se non e' un punto valido (mai un'eccezione). */
    fun decode(bytes: ByteArray): VerifyCheckpoint? {
      if (bytes.size < 8 + 4 || bytes.size > MAX_FILE_BYTES) return null
      val body = bytes.copyOfRange(0, bytes.size - 8)
      var crc = 0L
      for (i in 0 until 8) crc = (crc shl 8) or (bytes[body.size + i].toLong() and 0xff)
      if (CRC32().apply { update(body) }.value != crc) return null
      return try {
        DataInputStream(ByteArrayInputStream(body)).use { input ->
          if (input.readInt() != MAGIC || input.readUnsignedByte() != VERSION) return null
          val itemId = input.readLong()
          val identity = ByteArray(ResumableSha256.DIGEST_BYTES).also { input.readFully(it) }
          val size = input.readLong()
          val modified = input.readLong()
          val hasFileId = input.readBoolean()
          val fileId = input.readLong()
          val offset = input.readLong()
          val stateSize = input.readUnsignedShort()
          if (size < 0 || offset < 0 || offset > size || stateSize > ResumableSha256.MAX_SNAPSHOT_BYTES) return null
          val state = ByteArray(stateSize).also { input.readFully(it) }
          if (input.available() != 0) return null
          VerifyCheckpoint(itemId, identity, NasStamp(size, modified, if (hasFileId) fileId else null), offset, state)
        }
      } catch (_: IOException) {
        null
      } catch (_: IllegalArgumentException) {
        null
      }
    }
  }
}

/** Come e' finita una rilettura riprendibile. */
sealed interface ResumableRead {
  /** Tutto riletto: lo SHA-256 dei byte e il timbro dell'apertura. */
  class Done(val sha256: Sha256, val stamp: NasStamp) : ResumableRead

  /** Le regole, il tempo della tappa o "Ferma" l'hanno fermata: il punto e' salvato, il giro dopo riprende da li'. */
  data object Paused : ResumableRead

  /** Il file finisce prima della dimensione del suo timbro: non e' la copia (la verifica non torna). */
  data object Short : ResumableRead

  /** Un errore del NAS (il punto raggiunto, se nuovo, e' salvato). */
  class Failed(val error: NasError) : ResumableRead
}

/**
 * **C2**: la rilettura completa di un temporaneo (D4) che si ferma e riprende. Legge a blocchi da [chunkBytes] con [streams] letture in volo sullo
 * stesso handle (come `readAll`, senza tenere in memoria piu' di `streams` blocchi, buffer riusati), aggiorna lo SHA-256 in ordine e:
 * - ogni [checkpointBytes] (64 MiB) registra il traffico e **poi** salva il punto (stato dello SHA-256 e byte riletti; prima il registro, poi il
 *   punto, come nel caricamento);
 * - fra un gruppo di blocchi e l'altro chiede [read]`(mayContinue)`: regole, tempo della tappa, "Ferma". Se no, salva dove e' arrivato e si ferma;
 * - riparte da un punto salvato solo se identita' e timbro del temporaneo sono quelli di allora e lo stato dello SHA-256 e' valido.
 *
 * Chi chiama toglie il punto quando la verifica ha deciso (tornata o no) o quando il temporaneo non c'e' piu'. Mai `Error` catturati.
 */
class ResumableNasVerifier(
  private val checkpoints: VerifyCheckpoints,
  private val chunkBytes: Int = 1 shl 20,
  private val checkpointBytes: Long = 64L shl 20,
  private val streams: Int = 4,
) {

  init {
    require(chunkBytes > 0 && checkpointBytes >= chunkBytes && streams in 1..8) { "Misure della verifica non valide." }
  }

  suspend fun read(
    file: NasRandomFile,
    itemId: Long,
    identity: ByteArray,
    mayContinue: suspend () -> Boolean,
    traffic: suspend (Long) -> Unit,
  ): ResumableRead {
    val size = file.size
    val stamp = file.stamp
    val saved = loadQuietly(itemId)
    var sha: ResumableSha256? = null
    if (saved != null && saved.matches(identity, stamp) && saved.offset in 1..size) {
      sha = ResumableSha256.restore(saved.state)?.takeIf { it.totalBytes == saved.offset }
    }
    if (sha == null && saved != null) clearQuietly(itemId)
    val digest = sha ?: ResumableSha256()
    var offset = digest.totalBytes
    if (offset > 0) GalleryLog.d(TAG) { "rilettura ripresa da ${offset shr 20} MiB di ${size shr 20} MiB" }
    val buffers = Array(streams) { ByteArray(chunkBytes) }
    var lastPoint = offset
    var unrecorded = 0L
    try {
      while (offset < size) {
        if (!mayContinue()) {
          traffic(unrecorded)
          unrecorded = 0
          if (offset > lastPoint) saveQuietly(VerifyCheckpoint(itemId, identity, stamp, offset, digest.snapshot()))
          return ResumableRead.Paused
        }
        val groupStart = offset
        val count = minOf(streams.toLong(), (size - groupStart + chunkBytes - 1) / chunkBytes).toInt()
        val lengths = IntArray(count) { i -> minOf(chunkBytes.toLong(), size - (groupStart + i.toLong() * chunkBytes)).toInt() }
        val got = coroutineScope {
          (0 until count).map { i -> async { readFully(file, groupStart + i.toLong() * chunkBytes, buffers[i], lengths[i]) } }.awaitAll()
        }
        for (i in 0 until count) {
          unrecorded += got[i]
          if (got[i] != lengths[i]) return ResumableRead.Short
          digest.update(buffers[i], 0, lengths[i])
          offset += lengths[i]
        }
        if (offset - lastPoint >= checkpointBytes && offset < size) {
          // Prima il registro del traffico, poi il punto di ripresa: mai il contrario.
          traffic(unrecorded)
          unrecorded = 0
          saveQuietly(VerifyCheckpoint(itemId, identity, stamp, offset, digest.snapshot()))
          lastPoint = offset
        }
      }
      return ResumableRead.Done(Sha256(ResumableSha256.hex(digest.digest())), stamp)
    } catch (e: NasIoException) {
      // Il punto raggiunto (blocchi interi, gia' nello SHA-256) si salva: il giro dopo non rilegge da capo.
      if (offset > lastPoint) {
        traffic(unrecorded)
        unrecorded = 0
        saveQuietly(VerifyCheckpoint(itemId, identity, stamp, offset, digest.snapshot()))
      }
      return ResumableRead.Failed(e.error)
    } finally {
      // Il traffico gia' passato si conta anche se la rilettura si e' interrotta (non durante un annullamento: il processo se ne va).
      if (unrecorded > 0 && currentCoroutineContext().isActive) traffic(unrecorded)
    }
  }

  private suspend fun readFully(file: NasRandomFile, at: Long, buffer: ByteArray, want: Int): Int {
    var done = 0
    while (done < want) {
      val n = file.read(at + done, buffer, done, want - done)
      if (n <= 0) break
      done += n
    }
    return done
  }

  private suspend fun loadQuietly(itemId: Long): VerifyCheckpoint? = try {
    checkpoints.load(itemId)
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    null
  }

  private suspend fun saveQuietly(checkpoint: VerifyCheckpoint) {
    try {
      checkpoints.save(checkpoint)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Si perde solo la ripresa: la rilettura in corso va avanti.
      GalleryLog.w(TAG) { "punto della rilettura non salvato" }
    }
  }

  private suspend fun clearQuietly(itemId: Long) {
    try {
      checkpoints.clear(itemId)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      GalleryLog.w(TAG) { "punto della rilettura non tolto" }
    }
  }

  companion object {
    private const val TAG = "BackupVerify"

    /** L'identita' di un temporaneo: SHA-256 di share (senza maiuscole, come Samba), percorso e SHA-256 atteso. Mai il nome nel punto salvato. */
    fun identityOf(share: String, path: SharePath, expected: Sha256?): ByteArray =
      MessageDigest.getInstance("SHA-256").digest("${share.lowercase(Locale.ROOT)}\n${path.value}\n${expected?.hex.orEmpty()}".toByteArray(Charsets.UTF_8))
  }
}
