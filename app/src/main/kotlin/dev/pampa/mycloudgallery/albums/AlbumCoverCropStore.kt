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
import java.util.concurrent.atomic.AtomicInteger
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
 * - Cache in memoria vincolata per byte (`MAX_CACHE_BYTES = 12 MiB`) e numero di copertine caricate (`MAX_CACHED = 64`)
 *   con azzeramento immediato delle voci espulse (M5).
 * - Nessun riuso della bitmap del chiamante: in `save` si decodifica sempre dal file scritto (M3).
 * - Wave A4 (Audit P4 4.1): **cache negativa** (ogni voce e' da leggere, mancante o caricata: un album senza ritaglio non rilegge il disco a ogni
 *   ricomposizione) e **chiave leggera** in memoria (album e media in chiaro): lo SHA-256 dell'album serve solo per il nome del file, si calcola
 *   una volta per album e solo quando si tocca il disco.
 */
class AlbumCoverCropStore(
  context: Context,
  private val maxCacheBytes: Long = MAX_CACHE_BYTES,
  private val maxEntries: Int = MAX_CACHED,
) : AlbumCoverCrops {

  /** Wave A4: a che punto e' una voce. */
  private enum class Load {
    /** Il disco si sta leggendo (o si leggera'). */
    UNLOADED,

    /** Sul disco non c'e' un ritaglio: non si rilegge finche' la voce resta (un `save` la riempie). */
    MISSING,

    /** La bitmap e' in [CacheEntry.state]. */
    LOADED,
  }

  private class CacheEntry(
    val album: AlbumId,
    val media: MediaId,
    val state: MutableState<ImageBitmap?>,
    var bytes: Long = 0L,
    var load: Load = Load.UNLOADED,
  )

  private val dir: File = File(context.applicationContext.noBackupFilesDir, DIR_NAME)
  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val lock = Any()
  private val entries = LinkedHashMap<String, CacheEntry>(96, 0.75f, true)
  private var totalBytes: Long = 0L
  private var loadedCount: Int = 0

  /** Wave A4: lo SHA-256 (troncato) di ogni album, calcolato una volta; sotto [lock]. */
  private val albumHashes = HashMap<AlbumId, String>()

  private val hashCount = AtomicInteger()
  private val diskReadCount = AtomicInteger()

  /** Quanti byte di bitmap risultano attualmente trattenuti in cache (per verifiche di budget M5). */
  internal val cachedBytes: Long
    get() = synchronized(lock) { totalBytes }

  /** Quante copertine caricate tiene la cache (le voci "mancante" non pesano). */
  internal val cachedCount: Int
    get() = synchronized(lock) { loadedCount }

  /** Wave A4: quante volte si e' calcolato uno SHA-256 di album (per le prove: una volta per album). */
  internal val hashes: Int get() = hashCount.get()

  /** Wave A4: quante letture del disco (per le prove: una per voce, mai una per ricomposizione). */
  internal val diskReads: Int get() = diskReadCount.get()

  override fun imageOf(album: AlbumId, media: MediaId): State<ImageBitmap?> {
    val key = memoryKeyOf(album, media)
    var shouldLoad = false
    val entry = synchronized(lock) {
      entries[key] ?: CacheEntry(album, media, mutableStateOf(null)).also { created ->
        entries[key] = created
        trimLocked(keepKey = key)
        shouldLoad = true
      }
    }
    if (shouldLoad) {
      ioScope.launch {
        val decoded = decodeDisk(album, media)
        synchronized(lock) {
          if (entries[key] !== entry || entry.load != Load.UNLOADED) return@synchronized
          if (decoded != null) updateEntryLocked(key, entry, decoded) else entry.load = Load.MISSING
        }
      }
    }
    return entry.state
  }

  /** Salva il ritaglio [bitmap] per ([album], [media]) su disco (senza EXIF/GPS) e aggiorna subito le schermate. */
  suspend fun save(album: AlbumId, media: MediaId, bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
    val key = memoryKeyOf(album, media)
    val diskKey = diskKeyOf(album, media)
    val file = fileOf(diskKey)
    val tmp = File(dir, ".$diskKey.tmp")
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
        val entry = entries.getOrPut(key) { CacheEntry(album, media, mutableStateOf(null)) }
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
    val keepFileName = keep?.let { "${diskKeyOf(album, it)}.jpg" }
    dir.listFiles()?.forEach { candidate ->
      if (candidate.name.startsWith(prefix) && candidate.name != keepFileName) {
        runCatching { candidate.delete() }
      }
    }
    synchronized(lock) {
      removeLocked { it.album == album && it.media != keep }
    }
  }

  /** M4: rimuove su disco e in memoria il ritaglio di una singola coppia ([album], [media]) (es. rimozione dall'album). */
  fun clearAlbumMedia(album: AlbumId, media: MediaId) {
    runCatching { fileOf(diskKeyOf(album, media)).delete() }
    synchronized(lock) {
      removeLocked { it.album == album && it.media == media }
    }
  }

  /** M4 / E-H1: rimuove su disco e in memoria ogni ritaglio basato su [media] (es. quando il media viene nascosto). */
  fun clearMedia(media: MediaId) {
    val suffixFile = "_${media.value}.jpg"
    dir.listFiles()?.forEach { candidate ->
      if (candidate.name.endsWith(suffixFile)) {
        runCatching { candidate.delete() }
      }
    }
    synchronized(lock) {
      removeLocked { it.media == media }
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
      totalBytes = 0L
      loadedCount = 0
    }
  }

  /** Toglie le voci per cui [which] e' vero, azzerando lo stato (le schermate non mostrano piu' il ritaglio). */
  private inline fun removeLocked(which: (CacheEntry) -> Boolean) {
    val iter = entries.values.iterator()
    while (iter.hasNext()) {
      val entry = iter.next()
      if (!which(entry)) continue
      forgetLocked(entry)
      entry.state.value = null
      iter.remove()
    }
  }

  /** I conti di una voce che esce (senza toccare lo stato: chi la mostra la tiene finche' non ricompone). */
  private fun forgetLocked(entry: CacheEntry) {
    totalBytes -= entry.bytes
    if (entry.load == Load.LOADED) loadedCount--
    entry.bytes = 0L
    if (totalBytes < 0L) totalBytes = 0L
    if (loadedCount < 0) loadedCount = 0
  }

  private fun updateEntryLocked(key: String, entry: CacheEntry, image: ImageBitmap) {
    totalBytes -= entry.bytes
    if (entry.load != Load.LOADED) loadedCount++
    val byteSize = estimateBytes(image)
    entry.bytes = byteSize
    entry.load = Load.LOADED
    entry.state.value = image
    totalBytes += byteSize
    trimLocked(keepKey = key)
  }

  /**
   * M5: le copertine caricate restano entro [maxEntries] e [maxCacheBytes]; le voci "mancante" (Wave A4, nessun peso) restano entro
   * [MISSING_FACTOR] volte [maxEntries] in tutto. Si toglie dalla piu' vecchia, mai [keepKey].
   */
  private fun trimLocked(keepKey: String) {
    val iter = entries.entries.iterator()
    while (iter.hasNext()) {
      val overLoaded = loadedCount > maxEntries || totalBytes > maxCacheBytes
      val overAll = entries.size > maxEntries * MISSING_FACTOR
      if (!overLoaded && !overAll) break
      val (k, entry) = iter.next()
      if (k == keepKey) continue
      // Sopra solo il tetto delle caricate: una voce senza bitmap non libera niente, resta.
      if (!overAll && entry.load != Load.LOADED) continue
      // Togliamo dalla cache senza azzerare `entry.state.value` cosi' le copertine attualmente visibili
      // (es. su tablet con molti album a schermo) non entrano in un ciclo di ricomposizione/rilettura disco.
      forgetLocked(entry)
      iter.remove()
    }
  }

  private fun estimateBytes(image: ImageBitmap): Long =
    image.width.toLong().coerceAtLeast(1L) * image.height.toLong().coerceAtLeast(1L) * 4L

  private fun decodeDisk(album: AlbumId, media: MediaId): ImageBitmap? {
    val file = fileOf(diskKeyOf(album, media))
    diskReadCount.incrementAndGet()
    if (!file.isFile) return null
    return try {
      BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    } catch (_: Exception) {
      null
    }
  }

  private fun fileOf(diskKey: String): File = File(dir, "$diskKey.jpg")

  /** Wave A4: la chiave in memoria, senza hash. */
  private fun memoryKeyOf(album: AlbumId, media: MediaId): String = "${album.value}:${media.value}"

  /** Il nome del file (senza estensione): lo SHA-256 troncato dell'album, poi il media (cosi' si puliscono per album e per media). */
  private fun diskKeyOf(album: AlbumId, media: MediaId): String = "${albumHash(album)}_${media.value}"

  private fun albumHash(album: AlbumId): String {
    synchronized(lock) { albumHashes[album] }?.let { return it }
    hashCount.incrementAndGet()
    val hash = MessageDigest.getInstance("SHA-256")
      .digest(album.value.toByteArray(Charsets.UTF_8))
      .take(8)
      .joinToString("") { "%02x".format(it) }
    synchronized(lock) {
      if (albumHashes.size >= MAX_HASHES) albumHashes.clear()
      albumHashes[album] = hash
    }
    return hash
  }

  companion object {
    private const val TAG = "AlbumCoverCrops"
    internal const val DIR_NAME = "album-covers"
    private const val JPEG_QUALITY = 90
    /** Wave A4: 64 copertine caricate (erano 16: con piu' album a schermo si espellevano e si rileggevano dal disco a ogni scorrimento). */
    internal const val MAX_CACHED = 64
    internal const val MAX_CACHE_BYTES = 12L * 1024 * 1024

    /** Wave A4: le voci in tutto (anche "mancante", senza peso) restano entro questo multiplo di [MAX_CACHED]. */
    private const val MISSING_FACTOR = 8

    /** Wave A4: quanti hash di album si ricordano (gli album di una libreria; oltre si ricomincia). */
    private const val MAX_HASHES = 1_024
  }
}
