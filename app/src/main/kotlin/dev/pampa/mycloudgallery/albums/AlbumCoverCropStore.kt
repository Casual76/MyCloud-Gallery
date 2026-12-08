package dev.pampa.mycloudgallery.albums

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumCoverCrops
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Archivio locale dei ritagli di copertina degli album (Fase 4 R35, `:engine-editor` `cropOnly = true`).
 *
 * - I file stanno in `noBackupFilesDir/album-covers/` (JPEG da 512 px max, senza EXIF/GPS), inclusi
 *   nell'azzeramento di `LocalData.MEDIA_DIRS` (M4).
 * - Pulizia automatica su eliminazione/chiusura album, ripristino copertina automatica, cambio copertina
 *   e nascondimento del media (M4).
 * - Cache in memoria vincolata per byte (`MAX_CACHE_BYTES = 12 MiB`) e numero di voci (`MAX_CACHED = 16`)
 *   con azzeramento immediato delle voci espulse (M5).
 * - Nessun riuso della bitmap del chiamante: in `save` si decodifica sempre dal file scritto (M3).
 */
class AlbumCoverCropStore(
  context: Context,
  private val maxCacheBytes: Long = MAX_CACHE_BYTES,
  private val maxEntries: Int = MAX_CACHED,
) : AlbumCoverCrops {

  private class CacheEntry(
    val state: MutableState<ImageBitmap?>,
    var bytes: Long = 0L,
  )

  private val dir: File = File(context.applicationContext.noBackupFilesDir, DIR_NAME)
  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val lock = Any()
  private val entries = LinkedHashMap<String, CacheEntry>(24, 0.75f, true)
  private var totalBytes: Long = 0L
  private val loading = HashSet<String>()

  /** Quanti byte di bitmap risultano attualmente trattenuti in cache (per verifiche di budget M5). */
  internal val cachedBytes: Long
    get() = synchronized(lock) { totalBytes }

  internal val cachedCount: Int
    get() = synchronized(lock) { entries.size }

  override fun imageOf(album: AlbumId, media: MediaId): State<ImageBitmap?> {
    val key = keyOf(album, media)
    var shouldLoad = false
    val entry = synchronized(lock) {
      val existing = entries[key]
      if (existing != null) {
        if (existing.state.value == null && loading.add(key)) shouldLoad = true
        existing
      } else {
        val created = CacheEntry(mutableStateOf(null))
        entries[key] = created
        trimLocked(keepKey = key)
        if (loading.add(key)) shouldLoad = true
        created
      }
    }
    if (shouldLoad) {
      ioScope.launch {
        val decoded = decodeDisk(key)
        synchronized(lock) {
          loading.remove(key)
          if (decoded != null && entries[key] === entry) {
            updateEntryLocked(key, entry, decoded)
          }
        }
      }
    }
    return entry.state
  }

  /** Salva il ritaglio [bitmap] per ([album], [media]) su disco (senza EXIF/GPS) e aggiorna subito le schermate. */
  suspend fun save(album: AlbumId, media: MediaId, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
    val key = keyOf(album, media)
    val file = fileOf(key)
    val tmp = File(dir, ".$key.tmp")
    try {
      if (!dir.isDirectory && !dir.mkdirs()) return@withContext false
      val written = FileOutputStream(tmp).use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
      }
      if (!written) {
        tmp.delete()
        return@withContext false
      }
      if (!tmp.renameTo(file)) {
        tmp.copyTo(file, overwrite = true)
        tmp.delete()
      }
      // Pulisce eventuali ritagli precedenti per lo stesso album con un altro media (sia su disco sia in cache).
      clearAlbumExcept(album, keep = media)
      // M3: decodifichiamo sempre una bitmap indipendente dal file scritto (mai `bitmap.asImageBitmap()` del chiamante).
      val image = BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() ?: return@withContext false
      synchronized(lock) {
        val entry = entries.getOrPut(key) { CacheEntry(mutableStateOf(null)) }
        updateEntryLocked(key, entry, image)
      }
      true
    } catch (e: IOException) {
      tmp.delete()
      GalleryLog.d(TAG) { "ritaglio copertina non salvato: ${e.javaClass.simpleName}" }
      false
    } catch (e: RuntimeException) {
      tmp.delete()
      GalleryLog.d(TAG) { "ritaglio copertina non salvato: ${e.javaClass.simpleName}" }
      false
    }
  }

  /** M4: rimuove su disco e in memoria tutti i ritagli copertina di [album] (eliminazione, chiusura, copertina automatica). */
  fun clearAlbum(album: AlbumId) {
    clearAlbumExcept(album, keep = null)
  }

  /** M4: rimuove su disco e in memoria i ritagli di [album] diversi da [keep] (se [keep] e' null li rimuove tutti). */
  fun clearAlbumExcept(album: AlbumId, keep: MediaId?) {
    val prefix = albumHash(album) + "_"
    val keepKey = keep?.let { keyOf(album, it) }
    val keepFileName = keepKey?.let { "$it.jpg" }
    dir.listFiles()?.forEach { candidate ->
      if (candidate.name.startsWith(prefix) && candidate.name != keepFileName) {
        runCatching { candidate.delete() }
      }
    }
    synchronized(lock) {
      val iter = entries.entries.iterator()
      while (iter.hasNext()) {
        val (k, entry) = iter.next()
        if (k.startsWith(prefix) && k != keepKey) {
          totalBytes -= entry.bytes
          entry.bytes = 0L
          entry.state.value = null
          loading.remove(k)
          iter.remove()
        }
      }
    }
  }

  /** M4: rimuove su disco e in memoria il ritaglio di una singola coppia ([album], [media]) (es. rimozione dall'album). */
  fun clearAlbumMedia(album: AlbumId, media: MediaId) {
    val key = keyOf(album, media)
    runCatching { fileOf(key).delete() }
    synchronized(lock) {
      val removed = entries.remove(key)
      if (removed != null) {
        totalBytes -= removed.bytes
        removed.bytes = 0L
        removed.state.value = null
      }
      loading.remove(key)
      if (totalBytes < 0L) totalBytes = 0L
    }
  }

  /** M4 / E-H1: rimuove su disco e in memoria ogni ritaglio basato su [media] (es. quando il media viene nascosto). */
  fun clearMedia(media: MediaId) {
    val suffixKey = "_${media.value}"
    val suffixFile = "${suffixKey}.jpg"
    dir.listFiles()?.forEach { candidate ->
      if (candidate.name.endsWith(suffixFile)) {
        runCatching { candidate.delete() }
      }
    }
    synchronized(lock) {
      val iter = entries.entries.iterator()
      while (iter.hasNext()) {
        val (k, entry) = iter.next()
        if (k.endsWith(suffixKey)) {
          totalBytes -= entry.bytes
          entry.bytes = 0L
          entry.state.value = null
          loading.remove(k)
          iter.remove()
        }
      }
    }
  }

  /** Svuota completamente disco e cache in memoria. */
  fun clearAll() {
    dir.listFiles()?.forEach { runCatching { it.delete() } }
    synchronized(lock) {
      entries.values.forEach { entry ->
        entry.bytes = 0L
        entry.state.value = null
      }
      entries.clear()
      loading.clear()
      totalBytes = 0L
    }
  }

  private fun updateEntryLocked(key: String, entry: CacheEntry, image: ImageBitmap) {
    totalBytes -= entry.bytes
    val byteSize = estimateBytes(image)
    entry.bytes = byteSize
    entry.state.value = image
    totalBytes += byteSize
    trimLocked(keepKey = key)
  }

  private fun trimLocked(keepKey: String) {
    val iter = entries.entries.iterator()
    while (iter.hasNext() && (entries.size > maxEntries || totalBytes > maxCacheBytes)) {
      val (k, entry) = iter.next()
      if (k == keepKey) continue
      // Togliamo dalla cache senza azzerare `entry.state.value` cosi' le copertine attualmente visibili
      // (es. su tablet con >= 13 album a schermo) non entrano in un ciclo di ricomposizione/rilettura disco.
      totalBytes -= entry.bytes
      entry.bytes = 0L
      loading.remove(k)
      iter.remove()
    }
    if (totalBytes < 0L) totalBytes = 0L
  }

  private fun estimateBytes(image: ImageBitmap): Long =
    image.width.toLong().coerceAtLeast(1L) * image.height.toLong().coerceAtLeast(1L) * 4L

  private fun decodeDisk(key: String): ImageBitmap? {
    val file = fileOf(key)
    if (!file.isFile) return null
    return try {
      BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    } catch (_: Exception) {
      null
    }
  }

  private fun fileOf(key: String): File = File(dir, "$key.jpg")

  private fun keyOf(album: AlbumId, media: MediaId): String = "${albumHash(album)}_${media.value}"

  private fun albumHash(album: AlbumId): String =
    MessageDigest.getInstance("SHA-256")
      .digest(album.value.toByteArray(Charsets.UTF_8))
      .take(8)
      .joinToString("") { "%02x".format(it) }

  companion object {
    private const val TAG = "AlbumCoverCrops"
    internal const val DIR_NAME = "album-covers"
    private const val JPEG_QUALITY = 90
    internal const val MAX_CACHED = 16
    internal const val MAX_CACHE_BYTES = 12L * 1024 * 1024
  }
}
