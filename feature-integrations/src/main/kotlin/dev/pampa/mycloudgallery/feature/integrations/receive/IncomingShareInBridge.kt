package dev.pampa.mycloudgallery.feature.integrations.receive

import android.app.Activity
import android.app.ComponentCaller
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import dev.antigravity.fluidengine.sharein.FluidCopiedFile
import dev.antigravity.fluidengine.sharein.FluidIncomingFile
import dev.antigravity.fluidengine.sharein.FluidShareIn
import dev.antigravity.fluidengine.sharein.FluidShareInFiles
import dev.antigravity.fluidengine.sharein.FluidShareInPolicy
import dev.antigravity.fluidengine.sharein.FluidShareInProblem
import dev.antigravity.fluidengine.sharein.copy
import dev.antigravity.fluidengine.sharein.fluidLaunchedFromUid
import dev.pampa.mycloudgallery.core.backup.contract.IncomingLimits
import dev.pampa.mycloudgallery.core.backup.contract.IncomingOrigin
import dev.pampa.mycloudgallery.core.backup.contract.IncomingReject
import dev.pampa.mycloudgallery.core.backup.contract.IncomingStream
import dev.pampa.mycloudgallery.core.model.Sha256
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Fase 3 (Fluid Engine 4.0 R35, SEC-33 / F8.154 / F8.156): ponte fra `engine-share-in` e la pipeline di staging
// di MyCloud Gallery (`IncomingStager`, `ReceiveViewModel`).
//  - Verifica SEC-33 sul mittente catturando `ComponentCaller` (API 35+) o `fluidLaunchedFromUid` (API 34) in modo
//    sincrono sul thread chiamante SENZA trattenere riferimenti forti all'Activity sui thread IO.
//  - Metadati (`DISPLAY_NAME`, `SIZE`, `getType`) con limiti P11 su `BlockingGuard` (3 s/voce, 15 s totali, 600 voci)
//    e senza mai sostituire `uri.lastPathSegment` a `DISPLAY_NAME` assente.
//  - Copia reale tramite `FluidShareIn.copy` in `noBackupFilesDir/incoming/.share-in/<sessione>/` (F8.154:
//    `openAssetFileDescriptor`, `checkError()`, `declaredLength`, `StorageManager.getAllocatableBytes`, indice atomico
//    e `copiesToReview` dopo morte processo), seguita da `FluidShareInFiles.release` e spostamento zero-copia
//    (`MovableFileInputStream` -> `renameTo`) dentro `IncomingStager` (MIME dai byte, `ImageBounds`, SHA-256).

/** Una copia dall'esito incerto lasciata da una morte del processo in `noBackupFilesDir/incoming/.share-in/` (F8.154). */
class IncomingReviewCopy(
  val folder: File,
  val file: File,
  val bytes: Long,
  val expectedBytes: Long?,
  val position: Int?,
  val displayName: String? = null,
  val mimeType: String? = null,
) {
  /** Vero se i byte scritti su disco sono inferiori a quelli attesi: copia troncata, da non caricare mai come valida. */
  val truncated: Boolean get() = expectedBytes != null && bytes < expectedBytes

  override fun toString(): String = "IncomingReviewCopy($bytes B)"
}

/** Archivio delle copie interrotte da rivedere (`FluidShareInFiles.copiesToReview`), legato da `ShareReceiverActivity`. */
interface IncomingReviewStore {
  suspend fun list(): List<IncomingReviewCopy>

  suspend fun discardAll(copies: List<IncomingReviewCopy>)

  /** Scarta solo le copie il cui contenuto (SHA-256) è già stato accettato in uno stage valido. */
  suspend fun discardAccepted(copies: List<IncomingReviewCopy>, acceptedSha256: Set<Sha256>): List<IncomingReviewCopy>

  fun streamsOf(copies: List<IncomingReviewCopy>): List<IncomingStream>
}

object NoIncomingReviewStore : IncomingReviewStore {
  override suspend fun list(): List<IncomingReviewCopy> = emptyList()

  override suspend fun discardAll(copies: List<IncomingReviewCopy>) = Unit

  override suspend fun discardAccepted(copies: List<IncomingReviewCopy>, acceptedSha256: Set<Sha256>): List<IncomingReviewCopy> = emptyList()

  override fun streamsOf(copies: List<IncomingReviewCopy>): List<IncomingStream> = emptyList()
}

class ShareInReviewStore(private val root: File) : IncomingReviewStore {
  override suspend fun list(): List<IncomingReviewCopy> = withContext(Dispatchers.IO) {
    if (!root.isDirectory) return@withContext emptyList()
    val folders = root.listFiles()?.filter { it.isDirectory }.orEmpty().sortedBy { it.name }
    val out = ArrayList<IncomingReviewCopy>()
    for (folder in folders) {
      for (copy in FluidShareInFiles.copiesToReview(folder)) {
        out += IncomingReviewCopy(
          folder = folder,
          file = copy.file,
          bytes = copy.bytes,
          expectedBytes = copy.expectedBytes,
          position = copy.position,
          displayName = copy.displayName,
          mimeType = copy.mimeType,
        )
      }
    }
    out
  }

  override suspend fun discardAll(copies: List<IncomingReviewCopy>) {
    withContext(Dispatchers.IO + NonCancellable) {
      for (copy in copies) {
        FluidShareInFiles.discardCopyToReview(copy.folder, copy.file)
      }
    }
  }

  override suspend fun discardAccepted(
    copies: List<IncomingReviewCopy>,
    acceptedSha256: Set<Sha256>,
  ): List<IncomingReviewCopy> = withContext(Dispatchers.IO + NonCancellable) {
    if (copies.isEmpty() || acceptedSha256.isEmpty()) return@withContext emptyList()
    val discarded = ArrayList<IncomingReviewCopy>()
    for (copy in copies) {
      if (!copy.file.isFile) continue
      val hash = computeSha256(copy.file) ?: continue
      if (hash in acceptedSha256) {
        FluidShareInFiles.discardCopyToReview(copy.folder, copy.file)
        discarded += copy
      }
    }
    discarded
  }

  override fun streamsOf(copies: List<IncomingReviewCopy>): List<IncomingStream> = copies.map { copy ->
    IncomingStream(
      origin = IncomingOrigin.CONTENT_OF_ANOTHER_APP,
      displayName = copy.displayName,
      declaredMime = copy.mimeType,
      declaredSize = copy.bytes.takeIf { it >= 0L },
    ) {
      if (!copy.file.isFile) throw IOException("Copia da recuperare non più presente.")
      FileInputStream(copy.file)
    }
  }

  private fun computeSha256(file: File): Sha256? = try {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(64 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val n = input.read(buf)
        if (n < 0) break
        if (n > 0) digest.update(buf, 0, n)
      }
    }
    Sha256(digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) })
  } catch (_: IOException) {
    null
  }
}

object IncomingShareIn {

  /** Politica Gallery per `engine-share-in`: 2 GiB/file, 4 GiB/condivisione, 500 file, 1 GiB margine libero, solo foto/video. */
  val Policy: FluidShareInPolicy = FluidShareInPolicy(
    acceptedTypes = listOf("image/*", "video/*"),
    maxFileBytes = IncomingLimits.MAX_FILE_BYTES,
    maxTotalBytes = IncomingLimits.MAX_STAGE_BYTES,
    maxFiles = IncomingLimits.MAX_ITEMS,
    acceptText = false,
    trustedAuthorities = emptySet(),
    minFreeBytes = IncomingLimits.MIN_FREE_AFTER_BYTES,
  )

  /**
   * Politica per `FluidShareIn.copy`: lascia passare ogni MIME così `IncomingStager` decide dai byte reali
   * (`IncomingMime.of`), accettando anche media condivisi senza MIME dichiarato e rifiutando finti `.jpg`.
   */
  private val CopyPolicy: FluidShareInPolicy = Policy.copy(acceptedTypes = listOf("*/*"))

  private const val INFO_STALL_MS: Long = 3_000L
  private const val INFO_BUDGET_NANOS: Long = 15_000_000_000L
  private const val INFO_COUNT: Int = 600
  private const val COPY_STALL_MS: Long = 30_000L
  private val COPY_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** Cartella delle sessioni `engine-share-in` sotto `noBackupFilesDir/incoming/.share-in/`. */
  fun sessionRoot(context: Context): File = File(File(context.noBackupFilesDir, "incoming"), IncomingStager.SHARE_IN_REVIEW_DIR)

  /**
   * Valida il mittente (SEC-33), legge i metadati con i tetti P11 su `Dispatchers.IO` (senza trattenere l'Activity),
   * copia i file ammessi con `FluidShareIn.copy` in `noBackupFilesDir/incoming/.share-in/<sessione>/` uno alla volta
   * in modo annullabile e con watchdog di stallo, poi rilascia le copie complete ad `IncomingStager` per lo spostamento zero-copia.
   * Con [onlyPositions] valorizzato («Riprova lettura»), apre e copia **solo** gli URI in quelle posizioni.
   */
  suspend fun readStreams(
    context: Context,
    intent: Intent,
    request: ReceiveRequest,
    callerUid: Int = fluidLaunchedFromUid(context),
    infoStallMs: Long = INFO_STALL_MS,
    infoBudgetNanos: Long = INFO_BUDGET_NANOS,
    copyStallMs: Long = COPY_STALL_MS,
    onlyPositions: List<Int>? = null,
  ): List<IncomingStream> {
    // 1. Cattura sincrona sul thread chiamante del solo ComponentCaller / UID (nessun riferimento all'Activity su IO).
    val activity = context.findActivity()
    val ioContext = if (activity != null) context.applicationContext else context
    val componentGrant = if (Build.VERSION.SDK_INT >= 35) {
      activity?.let { captureComponentCallerGrant(it, intent) }
    } else null
    val explicitGrants = extractExplicitGrants(intent)
    val allBounded = request.uris.take(ReceiveRequest.MAX_URIS)
    val boundedUris = if (onlyPositions != null) onlyPositions.mapNotNull { allBounded.getOrNull(it) } else allBounded

    return withContext(Dispatchers.IO) {
      val guard = BlockingGuard(Dispatchers.IO)
      val grantCheck: (Uri) -> Boolean = componentGrant ?: fallbackCallerGrant(ioContext, explicitGrants, callerUid)
      val deadline = System.nanoTime() + infoBudgetNanos

      val slots = arrayOfNulls<IncomingStream>(boundedUris.size)
      val grantedFiles = ArrayList<FluidIncomingFile>()
      val grantedSlotIndices = ArrayList<Int>()
      val resolver = ioContext.contentResolver

      // 2. Classificazione origine + controllo SEC-33 + lettura metadati limitata (mai sul main thread, mai lastPathSegment).
      for ((index, uri) in boundedUris.withIndex()) {
        coroutineContext.ensureActive()
        val origin = IncomingOrigins.classify(uri, ioContext)
        if (origin != IncomingOrigin.CONTENT_OF_ANOTHER_APP) {
          slots[index] = rejectedStream(origin)
          continue
        }
        if (!grantCheck(uri)) {
          slots[index] = rejectedStream(IncomingOrigin.NOT_GRANTED)
          continue
        }
        val info = if (grantedFiles.size < INFO_COUNT && System.nanoTime() < deadline) {
          guard.run(infoStallMs) { queryMetadata(resolver, uri) }
        } else null
        grantedFiles += FluidIncomingFile(
          uri = uri,
          mimeType = info?.type,
          name = info?.name,
          sizeBytes = info?.size,
        )
        grantedSlotIndices += index
      }

      if (grantedFiles.isEmpty()) {
        return@withContext slots.map { it ?: rejectedStream(IncomingOrigin.NOT_GRANTED) }
      }

      // 3. Copia durevole con `FluidShareIn.copy` in `noBackupFilesDir/incoming/.share-in/<sessione>/` (F8.154),
      //    file per file, annullabile (zero `runBlocking`) e con watchdog di stallo per singolo file: un file bloccato
      //    non invalida quelli già copiati e la cancellazione dell'utente ferma subito la scrittura su disco.
      val sessionDir = FluidShareInFiles.newSession(sessionRoot(ioContext))
      val copied = ArrayList<FluidCopiedFile?>(grantedFiles.size)
      var runningBytes = 0L
      var okCount = 0
      try {
        for (file in grantedFiles) {
          coroutineContext.ensureActive()
          if (okCount >= CopyPolicy.maxFiles) {
            copied += FluidCopiedFile(file, null, FluidShareInProblem.TooMany)
            continue
          }
          val remainingTotal = CopyPolicy.maxTotalBytes - runningBytes
          if (remainingTotal <= 0L) {
            copied += FluidCopiedFile(file, null, FluidShareInProblem.TooLarge)
            continue
          }
          val filePolicy = CopyPolicy.copy(
            maxTotalBytes = remainingTotal,
            maxFiles = 1,
          )
          val item = copyOneWithStallWatchdog(ioContext, file, filePolicy, sessionDir, copyStallMs)
          copied += item
          if (item != null && item.ok && item.file != null) {
            runningBytes += item.file!!.length()
            okCount++
          }
        }
      } catch (e: CancellationException) {
        withContext(NonCancellable + Dispatchers.IO) {
          runCatching { FluidShareInFiles.dropNow(sessionDir) }
        }
        throw e
      }

      val okFiles = copied.mapNotNull { copy -> copy?.file?.takeIf { copy.ok } }
      val released = if (okFiles.isNotEmpty()) FluidShareInFiles.release(sessionDir, okFiles) else true
      if (okFiles.isEmpty()) {
        runCatching { FluidShareInFiles.dropNow(sessionDir) }
      }

      var accountedBytes = 0L
      for (i in copied.indices) {
        val slotIndex = grantedSlotIndices[i]
        val item = copied[i]
        val localFile = item?.file
        if (item != null && item.ok && localFile != null) {
          accountedBytes += localFile.length()
          slots[slotIndex] = IncomingStream(
            origin = IncomingOrigin.CONTENT_OF_ANOTHER_APP,
            displayName = item.source.name,
            declaredMime = item.source.mimeType,
            // Già su disco nello stesso volume: non ri-sottrarre la sua taglia da `freeBytes()` prima di `renameTo`.
            declaredSize = null,
          ) {
            if (!localFile.isFile) throw IOException("Copia locale non più presente.")
            MovableFileInputStream(localFile, moveSource = released, sessionDir = sessionDir)
          }
        } else {
          slots[slotIndex] = when (item?.problem) {
            FluidShareInProblem.UnsafeUri -> rejectedStream(IncomingOrigin.NOT_GRANTED)
            FluidShareInProblem.TooMany -> preRejectedStream(IncomingReject.TOO_MANY)
            FluidShareInProblem.NoSpace -> preRejectedStream(IncomingReject.NO_SPACE)
            FluidShareInProblem.TypeNotAccepted -> preRejectedStream(IncomingReject.NOT_MEDIA)
            FluidShareInProblem.TooLarge -> {
              val declared = item.source.sizeBytes ?: 0L
              val reason = if (declared > IncomingLimits.MAX_FILE_BYTES || accountedBytes == 0L) {
                IncomingReject.TOO_LARGE
              } else {
                IncomingReject.STAGE_TOO_BIG
              }
              preRejectedStream(reason)
            }
            FluidShareInProblem.Unreadable,
            FluidShareInProblem.NotAShare,
            FluidShareInProblem.Empty,
            null,
            -> preRejectedStream(IncomingReject.UNREADABLE)
          }
        }
      }

      slots.map { it ?: rejectedStream(IncomingOrigin.NOT_GRANTED) }
    }
  }

  /** Esegue `FluidShareIn.copy` su un solo file in modo annullabile, interrompendolo se non avanza per [copyStallMs]. */
  private suspend fun copyOneWithStallWatchdog(
    ioContext: Context,
    file: FluidIncomingFile,
    policy: FluidShareInPolicy,
    sessionDir: File,
    copyStallMs: Long,
  ): FluidCopiedFile? {
    val progress = AtomicLong(0L)
    val job = COPY_SCOPE.async {
      FluidShareIn.copy(
        context = ioContext,
        files = listOf(file),
        policy = policy,
        into = sessionDir,
        onProgress = { p -> progress.set(p.copiedBytes + 1L) },
      ).firstOrNull()
    }
    try {
      while (true) {
        val before = progress.get()
        val result = withTimeoutOrNull(copyStallMs) { job.await() }
        if (result != null) return result
        if (job.isCompleted) return null
        if (progress.get() == before) {
          job.cancel()
          return null
        }
      }
    } catch (e: CancellationException) {
      job.cancel()
      throw e
    }
  }

  private class Metadata(val name: String?, val type: String?, val size: Long?)

  /** Legge solo `DISPLAY_NAME`, `SIZE` e `getType`; mai `uri.lastPathSegment` come ripiego del nome. */
  private fun queryMetadata(resolver: ContentResolver, uri: Uri): Metadata {
    var name: String? = null
    var size: Long? = null
    try {
      resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          val s = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n)
          if (s >= 0 && !cursor.isNull(s)) size = cursor.getLong(s).takeIf { it >= 0L }
        }
      }
    } catch (_: Exception) {
      // Un provider che non risponde alla query non impedisce la copia con i tetti.
    }
    val type = try {
      resolver.getType(uri)
    } catch (_: Exception) {
      null
    }
    return Metadata(name, type, size)
  }

  private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
      if (current is Activity) return current
      current = current.baseContext
    }
    return null
  }

  @RequiresApi(35)
  private fun captureComponentCallerGrant(activity: Activity, intent: Intent): ((Uri) -> Boolean)? {
    val current = try {
      activity.currentCaller
    } catch (_: IllegalStateException) {
      null
    }
    val stored = activity.caller
    val caller: ComponentCaller? = if (intent === activity.intent) stored ?: current else current
    if (caller != null) {
      return { uri ->
        runCatching {
          caller.checkContentUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
      }
    }
    val initial: ComponentCaller? = activity.initialCaller
    return if (stored != null || initial != null) ({ false }) else null
  }

  private fun fallbackCallerGrant(appContext: Context, explicitGrants: Set<Uri>, callerUid: Int): (Uri) -> Boolean {
    if (callerUid < 0) return { it in explicitGrants }
    val pm = appContext.packageManager
    return { uri ->
      when (runCatching { appContext.checkUriPermission(uri, -1, callerUid, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.getOrNull()) {
        PackageManager.PERMISSION_GRANTED -> true
        PackageManager.PERMISSION_DENIED -> uri in explicitGrants && callerOwnsProvider(pm, uri, callerUid)
        else -> false
      }
    }
  }

  private fun callerOwnsProvider(pm: PackageManager, uri: Uri, callerUid: Int): Boolean {
    val authority = uri.authority ?: return false
    val separator = authority.lastIndexOf('@')
    if (separator >= 0 && authority.substring(0, separator).toIntOrNull() != Process.myUid() / 100_000) return false
    return runCatching {
      @Suppress("DEPRECATION")
      pm.resolveContentProvider(authority.substring(separator + 1), 0)?.applicationInfo?.uid == callerUid
    }.getOrDefault(false)
  }

  private fun extractExplicitGrants(intent: Intent): Set<Uri> {
    if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return emptySet()
    val out = LinkedHashSet<Uri>()
    runCatching {
      intent.clipData?.let { clip ->
        for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(out::add)
      }
    }
    if (intent.action == Intent.ACTION_VIEW) intent.data?.let(out::add)
    return out
  }

  private fun rejectedStream(origin: IncomingOrigin): IncomingStream =
    IncomingStream(origin, null, null, null) { throw IOException("Questo flusso non si apre.") }

  private fun preRejectedStream(reason: IncomingReject): IncomingStream =
    IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, null, null, null) { throw PreRejectedStreamException(reason) }
}

/**
 * Apre [uri] tramite `openAssetFileDescriptor` (mai `openInputStream` nudo) e verifica a fine lettura
 * sia `parcelFileDescriptor.checkError()` (pipe chiusa con errore dal provider remoto) sia `declaredLength`.
 */
internal fun openVerifiedAssetStream(resolver: ContentResolver, uri: Uri): InputStream {
  val afd = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("Nessun flusso.")
  return try {
    val declaredLength = afd.declaredLength
    val raw = afd.createInputStream()
    VerifiedAssetInputStream(afd, raw, declaredLength)
  } catch (e: Exception) {
    runCatching { afd.close() }
    if (e is IOException) throw e else throw IOException("Flusso non apribile.", e)
  }
}

internal class VerifiedAssetInputStream(
  private val afd: AssetFileDescriptor,
  private val inner: InputStream,
  private val declaredLength: Long,
) : InputStream() {
  private var totalRead = 0L
  private var verifiedEof = false

  override fun read(): Int {
    val value = inner.read()
    if (value < 0) verifyEndOfStream() else totalRead++
    return value
  }

  override fun read(b: ByteArray, off: Int, len: Int): Int {
    val n = inner.read(b, off, len)
    if (n < 0) verifyEndOfStream() else totalRead += n
    return n
  }

  private fun verifyEndOfStream() {
    if (verifiedEof) return
    verifiedEof = true
    afd.parcelFileDescriptor?.checkError()
    if (declaredLength >= 0L && totalRead < declaredLength) {
      throw IOException("Flusso troncato.")
    }
  }

  override fun close() {
    var firstError: Throwable? = null
    try {
      inner.close()
    } catch (t: Throwable) {
      firstError = t
    }
    try {
      afd.close()
    } catch (t: Throwable) {
      if (firstError == null) firstError = t
    }
    if (firstError != null) throw firstError
  }
}
