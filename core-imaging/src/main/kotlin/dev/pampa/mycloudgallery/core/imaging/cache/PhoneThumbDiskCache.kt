package dev.pampa.mycloudgallery.core.imaging.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.imaging.budget.ImagingBudget
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Il formato di una miniatura su disco: decide come la si rilegge (una JPEG con gainmap resta `ARGB_8888`). */
enum class DiskThumbFormat(val suffix: Char) {
  /** WebP con perdita (API 30+): la piu' piccola; puo' avere l'alfa. */
  WEBP('w'),

  /** JPEG (API 29, dove `WEBP_LOSSY` non c'e'): sempre opaca. */
  JPEG('j'),

  /** JPEG Ultra HDR (API 34+): la gainmap viaggia con la miniatura e la foto HDR resta HDR anche dalla cache su disco. */
  JPEG_GAINMAP('h'),
  ;

  companion object {
    fun ofSuffix(suffix: Char): DiskThumbFormat? = entries.firstOrNull { it.suffix == suffix }
  }
}

/**
 * Come una miniatura diventa byte e torna bitmap. Sta dietro a un'interfaccia perche' i test provino nomi, tetto e
 * permessi con una finta deterministica; [platform] e' quella vera.
 */
interface ThumbDiskCodec {

  /**
   * Scrive [bitmap] in [out] e dice in che formato, oppure null se non la sa (o non la deve) scrivere: allora non si
   * salva niente. **Mai metadati**: nessun EXIF, nessun nome, nessuna data (solo i pixel e, per una foto HDR, la gainmap).
   */
  fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat?

  /** Rilegge [file] scritto in [format]; con [compact] una miniatura opaca puo' tornare direttamente `RGB_565`. Null se illeggibile. */
  fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap?

  companion object {
    /** Qualita' WebP con perdita (API 30+): a 320 px circa 12-25 KB, indistinguibile in una cella. */
    const val WEBP_QUALITY = 78

    /** Qualita' JPEG (API 29 e foto HDR). */
    const val JPEG_QUALITY = 82

    /**
     * La codifica della piattaforma: WebP con perdita q=[WEBP_QUALITY] da API 30, JPEG q=[JPEG_QUALITY] su API 29 (dove una miniatura
     * con trasparenza non si salva: il JPEG non ha l'alfa) e per una foto con gainmap (API 34+: `compress` JPEG scrive l'Ultra HDR).
     * Una bitmap `HARDWARE` non si salva (si dovrebbe rileggere dalla GPU). `Bitmap.compress` non scrive EXIF.
     */
    fun platform(sdkInt: Int = Build.VERSION.SDK_INT): ThumbDiskCodec = PlatformThumbDiskCodec(sdkInt)
  }
}

private class PlatformThumbDiskCodec(private val sdkInt: Int) : ThumbDiskCodec {

  override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat? {
    if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return null
    val gainmap = hasGainmap(bitmap)
    val format = when {
      gainmap -> DiskThumbFormat.JPEG_GAINMAP
      sdkInt >= Build.VERSION_CODES.R && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> DiskThumbFormat.WEBP
      bitmap.hasAlpha() -> return null
      else -> DiskThumbFormat.JPEG
    }
    val written = if (format == DiskThumbFormat.WEBP) {
      bitmap.compress(webpLossy(), ThumbDiskCodec.WEBP_QUALITY, out)
    } else {
      bitmap.compress(Bitmap.CompressFormat.JPEG, ThumbDiskCodec.JPEG_QUALITY, out)
    }
    return if (written) format else null
  }

  @Suppress("NewApi")
  private fun webpLossy(): Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP_LOSSY

  override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? {
    val options = BitmapFactory.Options().apply {
      // Su un'immagine con l'alfa Skia ignora RGB_565 e decodifica ARGB_8888: si chiede solo per i formati senza gainmap.
      inPreferredConfig = if (compact && format != DiskThumbFormat.JPEG_GAINMAP) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    }
    // Il file e' piccolo (10-25 KB): letto in un colpo e decodificato dalla memoria. `decodeFile` farebbe lo stesso con un flusso, ma su API 35
    // chiude il descrittore con `IoBridge`, che sotto Robolectric senza `--add-opens` fallisce.
    val bytes = file.readBytes()
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
  }

  private fun hasGainmap(bitmap: Bitmap): Boolean {
    if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    return try {
      bitmap.hasGainmap()
    } catch (_: RuntimeException) {
      false
    } catch (_: LinkageError) {
      false
    }
  }
}
/**
 * Wave A2 (P0-1): la cache **su disco** delle miniature del telefono. `ContentResolver.loadThumbnail` costa 15-40 ms a miniatura (IPC col
 * MediaProvider, decodifica, spesso una riduzione); riletta da qui una miniatura costa una lettura locale e una decodifica di 10-25 KB. Su un
 * Galaxy S25 con 11.800 foto la griglia torna piena subito dopo un riavvio o uno scarto della cache in memoria.
 *
 * **Privacy (vincoli non negoziabili).**
 * - **Fail-closed.** Una miniatura si scrive e si rilegge solo se [allowDiskCache] dice di si' per il suo `MediaId` e [authoritative] dice che
 *   quella risposta fa fede adesso; di serie [allowDiskCache] dice sempre di no. `:app` passa un predicato che risponde no per ogni media
 *   **Nascosto** o comunque non visibile, e nel dubbio (prima della prima istantanea viva, durante un «Nascondi») no. Se il predicato dice no a
 *   una lettura **e fa fede** (prima e dopo la domanda), i file di quel media si cancellano subito; un no "non so ancora" non cancella niente.
 * - **Nomi opachi.** Il nome di un file e' `H(sale|media)-H(sale|volume|_ID|versione|bucket)` (SHA-256 troncato a 16 cifre esadecimali per
 *   parte), col sale casuale di questa installazione ([SALT_FILE], nella cartella): nessun nome di file, percorso, data o EXIF, e chi vede i
 *   nomi non risale agli `_ID` del MediaStore. La prima parte e' la stessa per tutte le taglie e versioni di un media: [evict] le toglie insieme.
 *   Se il sale manca o non e' valido, **prima** di crearne uno nuovo si cancellano tutte le miniature presenti (scritte con un sale perduto,
 *   non si potrebbero piu' togliere una per una).
 * - **Niente metadati nei file.** Solo i pixel (vedi [ThumbDiskCodec]). Il suffisso dice formato e opacita' (`.wo`, `.wa`, `.jo`, `.ho`):
 *   un file opaco torna `RGB_565` in [get] compatta, uno con l'alfa resta `ARGB_8888`.
 * - **Dove.** `cacheDir/phone-thumbs` ([create]): privata dell'app, esclusa dai backup, svuotabile dal sistema.
 * - **Nascondere e azzerare.** [evict] cancella i file di un media (da chiamare quando lo si nasconde o lo si elimina); [reconcileAllowed]
 *   cancella i file di ogni media fuori da un insieme permesso (all'avvio, sulla prima istantanea viva); [clear] cancella tutto e cambia il
 *   sale; [close] fa [clear] e rifiuta tutto per sempre. Una scrittura in volo per un media tolto (o iniziata prima di [clear]) si scarta.
 *
 * **Tetto.** LRU rigoroso in byte ([maxBytes]: 150 MB, 40 MB in fascia bassa): a ogni scrittura si cancellano i file usati meno di recente
 * finche' la somma non torna sotto. L'indice vive in memoria (nome → byte) e si ricostruisce elencando la cartella sul filo di scrittura
 * (ordinata per data di modifica, che una lettura rinnova al piu' una volta ogni [TOUCH_INTERVAL_MS]).
 *
 * **Scritture atomiche, fuori dal percorso della cella, mai in gara con una cancellazione.** [put] mette in coda e torna subito: un solo filo a
 * bassa priorita' codifica **in memoria** (al piu' `maxBytes / 8` byte), senza toccare il disco; poi, **sotto il lucchetto**, ricontrolla
 * generazione, chiusura e permesso, scrive i byte in un file temporaneo e lo rinomina. Cosi' [evict], [clear] e [reconcileAllowed] (che
 * prendono lo stesso lucchetto) non trovano mai un temporaneo aperto, e un file a meta' non esiste mai. Con piu' di [MAX_PENDING] scritture in
 * coda le nuove si scartano (la miniatura resta comunque in memoria): mai una coda senza fondo durante uno scorrimento veloce.
 *
 * Thread-safe; nessun metodo lancia (un errore di I/O vale "non c'e'" / "non salvata").
 *
 * @param allowDiskCache chiamato sui fili di I/O, anche spesso e anche **sotto il lucchetto della cache**: deve essere economico (uno stato in
 *   memoria), non bloccare e non prendere lucchetti.
 * @param writer dove girano le scritture; di serie un filo proprio a bassa priorita' che si spegne quando non serve.
 * @param authoritative se le risposte di [allowDiskCache] fanno fede adesso (stesse regole: economico, senza lucchetti). Finche' dice no la
 *   cache non legge e non scrive niente, ma non cancella nemmeno: un "no" detto prima che lo stato sia noto non e' un "Nascosto".
 */
class PhoneThumbDiskCache(
  private val directory: File,
  val maxBytes: Long = ImagingBudget.DISK_CACHE_BYTES,
  private val allowDiskCache: (MediaId) -> Boolean = { false },
  private val codec: ThumbDiskCodec = ThumbDiskCodec.platform(),
  writer: Executor? = null,
  private val clockMs: () -> Long = System::currentTimeMillis,
  private val authoritative: () -> Boolean = { true },
) {

  init {
    require(maxBytes > 0) { "Il tetto della cache su disco e' positivo." }
  }

  private class Entry(val bytes: Long, val format: DiskThumbFormat, val opaque: Boolean, var touchedAt: Long)

  /** I byte di una codifica, in memoria e con un tetto: oltre [limit] la scrittura fallisce (e la miniatura non si salva). */
  private class BoundedBytes(private val limit: Long) : ByteArrayOutputStream(16 * 1024) {
    var overflowed = false
      private set

    override fun write(b: Int) {
      ensure(1)
      super.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
      ensure(len)
      super.write(b, off, len)
    }

    private fun ensure(more: Int) {
      if (count.toLong() + more > limit) {
        overflowed = true
        throw IOException("miniatura oltre il tetto per voce")
      }
    }
  }

  private val writer: Executor = writer ?: defaultWriter()
  private val lock = Any()

  /** Nome (senza suffisso) → voce, in ordine d'uso: la testa e' la meno usata di recente. Null finche' non si e' elencata la cartella. */
  private var index: LinkedHashMap<String, Entry>? = null

  /** Prefisso del media → nomi dei suoi file (tutte le taglie e versioni), per [evict]. */
  private val byMedia = HashMap<String, MutableSet<String>>()
  private var usedBytes = 0L
  private var salt: ByteArray? = null

  /** Cresce a ogni [evict], [reconcileAllowed] e [clear]: una scrittura nata prima vede che il mondo e' cambiato. */
  private var generation = 0L
  private var clearedAt = 0L
  /** B2: generazione dell'ultima [reconcileAllowed]: scarta anche una prima scrittura in volo non ancora in [byMedia]. */
  private var reconciledAt = 0L
  private val evictedAt = HashMap<String, Long>()
  private val pending = AtomicInteger()
  private val dropped = AtomicLong()

  /** Dopo [close]: niente si legge, niente si scrive, niente si ricrea (nemmeno il sale). */
  @Volatile private var closed = false

  /** Le scritture scartate perche' la coda era piena (per i test e le statistiche). */
  val droppedWrites: Long get() = dropped.get()

  /** I byte occupati secondo l'indice (0 finche' l'indice non c'e'). */
  val sizeBytes: Long get() = synchronized(lock) { usedBytes }

  /** Quanti file ci sono secondo l'indice. */
  val entryCount: Int get() = synchronized(lock) { index?.size ?: 0 }

  init {
    // L'indice si costruisce sul filo di scrittura: la prima cella non aspetta l'elenco di migliaia di file.
    this.writer.execute { synchronized(lock) { if (!closed) ensureIndexLocked() } }
  }

  /**
   * La miniatura di [key] salvata, oppure null (mai salvata, illeggibile, oppure il media non si puo' tenere su disco: allora, se la risposta fa
   * fede, i suoi file si cancellano). Legge e decodifica sul filo di chi chiama (un filo di I/O). Con [compact] una miniatura opaca torna gia'
   * `RGB_565`; una con l'alfa resta `ARGB_8888`.
   */
  fun get(key: ThumbKey, ref: MediaRef.Phone, compact: Boolean = false): Bitmap? {
    if (!admitted(key.mediaId, evictOnNo = true)) return null
    val name = nameOf(key, ref) ?: return null
    val format: DiskThumbFormat
    val opaque: Boolean
    val file: File
    synchronized(lock) {
      if (closed) return null
      val known = index
      if (known != null) {
        val entry = known[name] ?: return null
        format = entry.format
        opaque = entry.opaque
        file = fileOf(name, format, opaque)
        val now = clockMs()
        if (now - entry.touchedAt >= TOUCH_INTERVAL_MS) {
          entry.touchedAt = now
          file.setLastModified(now)
        }
      } else {
        // L'indice non c'e' ancora (primi istanti): si guarda il file direttamente.
        var found: Pair<DiskThumbFormat, Boolean>? = null
        search@ for (candidate in DiskThumbFormat.entries) {
          for (candidateOpaque in OPACITIES) {
            if (fileOf(name, candidate, candidateOpaque).isFile) {
              found = candidate to candidateOpaque
              break@search
            }
          }
        }
        val (foundFormat, foundOpaque) = found ?: return null
        format = foundFormat
        opaque = foundOpaque
        file = fileOf(name, format, opaque)
      }
    }
    val bitmap = try {
      codec.decode(file, format, compact && opaque)
    } catch (_: IOException) {
      null
    } catch (_: RuntimeException) {
      null
    } catch (_: OutOfMemoryError) {
      null
    }
    if (bitmap == null) {
      synchronized(lock) { removeLocked(name) ?: file.delete() }
      return null
    }
    // Nascosto (o chiusa) mentre si decodificava: non esce niente.
    if (!admitted(key.mediaId, evictOnNo = true)) return null
    return bitmap
  }

  /**
   * Salva [bitmap] come miniatura di [key], **in coda** (torna subito). Non salva niente se il media non si puo' tenere su disco: il permesso si
   * richiede anche sul filo di scrittura, sotto il lucchetto, subito prima di creare il file. [bitmap] non va riciclata (le miniature non si
   * riciclano mai: le libera il GC).
   */
  fun put(key: ThumbKey, ref: MediaRef.Phone, bitmap: Bitmap) {
    if (!admitted(key.mediaId, evictOnNo = false)) return
    // Prima si conta, poi si legge la generazione: chi svuota `evictedAt` (a coda vuota) non perde mai una scrittura nata prima di un evict.
    if (pending.incrementAndGet() > MAX_PENDING) {
      pending.decrementAndGet()
      dropped.incrementAndGet()
      return
    }
    val scheduledAt = synchronized(lock) { generation }
    try {
      writer.execute {
        try {
          write(key, ref, bitmap, scheduledAt)
        } finally {
          pending.decrementAndGet()
        }
      }
    } catch (_: RuntimeException) {
      // RejectedExecutionException: il filo e' spento (processo in chiusura). Niente da salvare.
      pending.decrementAndGet()
    }
  }

  /**
   * Cancella **tutti** i file di [mediaId] (ogni taglia e versione), anche se l'indice non e' ancora pronto, e scarta le scritture in volo per
   * lui. Da chiamare quando un media si nasconde (prima di mostrare l'esito) o si elimina. Blocca per il tempo delle cancellazioni.
   */
  fun evict(mediaId: MediaId) {
    synchronized(lock) {
      if (closed) return
      val prefix = mediaPrefixLocked(mediaId) ?: return
      generation++
      evictedAt[prefix] = generation
      evictPrefixLocked(prefix)
    }
  }

  /**
   * Tiene su disco **solo** i media di [allowedIds]: cancella file e voci di ogni altro media (e scarta le loro scritture in volo). Da
   * chiamare con tutti i media visibili della prima istantanea viva, prima di aprire la cache: un media nascosto o tolto mentre l'app era
   * spenta (o fuori dalla selezione parziale) perde le sue miniature. Con la cartella vuota non calcola nemmeno un hash. Dice quanti media
   * ha tolto. Blocca per il tempo delle cancellazioni (gli hash si calcolano fuori dal lucchetto).
   */
  fun reconcileAllowed(allowedIds: Sequence<MediaId>): Int {
    val currentSalt = synchronized(lock) {
      if (closed) return 0
      ensureIndexLocked()
      if (byMedia.isEmpty()) {
        // B2: anche a cartella vuota, una prima scrittura gia' in codifica prima della riconciliazione deve essere scartata.
        generation++
        reconciledAt = generation
        return 0
      }
      saltLocked() ?: run {
        generation++
        reconciledAt = generation
        return 0
      }
    }
    val keep = HashSet<String>()
    for (id in allowedIds) keep += hash(currentSalt, "m", id.value)
    synchronized(lock) {
      // Un clear() nel frattempo ha cambiato il sale (e gia' cancellato tutto): i prefissi calcolati non valgono piu'.
      if (closed || salt !== currentSalt) return 0
      // B2: avanza sempre `reconciledAt` (anche se `doomed` e' vuoto), cosi' ogni prima scrittura in volo fuori da `byMedia` si scarta.
      generation++
      reconciledAt = generation
      val doomed = byMedia.keys.filter { it !in keep }
      for (prefix in doomed) {
        evictedAt[prefix] = generation
        evictPrefixLocked(prefix)
      }
      return doomed.size
    }
  }

  /** Come [reconcileAllowed] su una collezione. */
  fun reconcileAllowed(allowedIds: Collection<MediaId>): Int = reconcileAllowed(allowedIds.asSequence())

  /**
   * Cancella tutto e cambia il sale (i nomi di prima non si ricostruiscono piu'). Da chiamare all'azzeramento dei dati, quando la cache su disco
   * si spegne, o quando lo stato dei Nascosti non si puo' piu' garantire. Le scritture in volo si scartano.
   */
  fun clear() {
    synchronized(lock) {
      generation++
      clearedAt = generation
      index?.clear()
      byMedia.clear()
      usedBytes = 0L
      salt = null
      directory.listFiles()?.forEach { it.delete() }
      // L'indice, ora vuoto, resta valido: niente da rielencare.
      if (index == null) index = LinkedHashMap(256, 0.75f, true)
    }
  }

  /** [clear] e poi chiude per sempre: ogni lettura torna null, ogni scrittura (anche gia' in coda) si scarta. Per lo spegnimento del grafo. */
  fun close() {
    synchronized(lock) { closed = true }
    clear()
  }

  // --- Interni -------------------------------------------------------------------------------------------

  private fun allowed(mediaId: MediaId): Boolean = try {
    allowDiskCache(mediaId)
  } catch (_: RuntimeException) {
    // Fail-closed: un predicato che non risponde vale "no".
    false
  }

  private fun sure(): Boolean = try {
    authoritative()
  } catch (_: RuntimeException) {
    false
  }

  /**
   * Si puo' leggere o scrivere [mediaId] adesso: cache aperta, risposta che fa fede (prima e dopo la domanda) e predicato che dice si'. Con
   * [evictOnNo] un "no" che fa fede cancella anche i file del media; un "no" detto mentre lo stato non e' noto non cancella niente.
   */
  private fun admitted(mediaId: MediaId, evictOnNo: Boolean): Boolean {
    if (closed) return false
    val before = sure()
    val yes = allowed(mediaId)
    val after = sure()
    if (yes && before && after && !closed) return true
    if (evictOnNo && !yes && before && after) evictForbidden(mediaId)
    return false
  }

  /** Il media non si puo' tenere: via i suoi file. Con l'indice pronto costa una ricerca in memoria; senza, ci pensa il filo di scrittura. */
  private fun evictForbidden(mediaId: MediaId) {
    val ready = synchronized(lock) {
      if (closed) return
      if (index == null) return@synchronized false
      val prefix = mediaPrefixLocked(mediaId) ?: return@synchronized true
      if (byMedia[prefix]?.isNotEmpty() == true) {
        generation++
        evictedAt[prefix] = generation
        evictPrefixLocked(prefix)
      }
      true
    }
    if (!ready) {
      try {
        writer.execute { evict(mediaId) }
      } catch (_: RuntimeException) {
        evict(mediaId)
      }
    }
  }

  private fun write(key: ThumbKey, ref: MediaRef.Phone, bitmap: Bitmap, scheduledAt: Long) {
    if (!admitted(key.mediaId, evictOnNo = false)) return
    val name = synchronized(lock) {
      if (closed) return
      ensureIndexLocked()
      nameLocked(key, ref)
    } ?: return
    // 1) Codifica in memoria, fuori dal lucchetto: il disco non si tocca finche' non si sa che il file si puo' tenere.
    val encoded = BoundedBytes(maxBytes / MAX_ENTRY_FRACTION)
    val format = try {
      codec.encode(bitmap, encoded)
    } catch (_: IOException) {
      null
    } catch (_: RuntimeException) {
      null
    } catch (_: OutOfMemoryError) {
      null
    }
    val bytes = encoded.size().toLong()
    if (format == null || encoded.overflowed || bytes <= 0L) return
    // Un JPEG non ha l'alfa; un WebP ce l'ha se ce l'ha la bitmap. Decide come si rilegge (`RGB_565` solo se opaca).
    val opaque = format != DiskThumbFormat.WEBP || !bitmap.hasAlpha()
    // 2) Sotto il lucchetto: ultimo controllo e poi file temporaneo + rinomina. Un evict/clear/reconcile aspetta qui e non vede mai un `.tmp`.
    synchronized(lock) {
      val prefix = name.substring(0, PART_CHARS)
      val evicted = evictedAt[prefix] ?: 0L
      if (closed || clearedAt > scheduledAt || reconciledAt > scheduledAt || evicted > scheduledAt || nameLocked(key, ref) != name) return
      // L'ultima parola al permesso (economico e senza lucchetti per contratto), qui dove nessuno puo' cancellare nel frattempo.
      if (!admitted(key.mediaId, evictOnNo = false)) return
      if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return
      val tmp = File(directory, name + TMP_SUFFIX)
      val target = fileOf(name, format, opaque)
      var published = false
      try {
        FileOutputStream(tmp).use { out -> encoded.writeTo(out) }
        removeLocked(name)
        if (!tmp.renameTo(target)) return
        published = true
      } catch (_: IOException) {
        return
      } catch (_: RuntimeException) {
        return
      } finally {
        if (!published) tmp.delete()
      }
      val known = ensureIndexLocked()
      known[name] = Entry(bytes, format, opaque, clockMs())
      byMedia.getOrPut(prefix) { HashSet(4) }.add(name)
      usedBytes += bytes
      trimLocked()
      if (pending.get() <= 1) evictedAt.clear()
    }
  }

  /** LRU rigoroso: via i file meno usati di recente finche' la somma non sta nel tetto. */
  private fun trimLocked() {
    val known = index ?: return
    val iterator = known.entries.iterator()
    while (usedBytes > maxBytes && iterator.hasNext()) {
      val (name, entry) = iterator.next()
      iterator.remove()
      usedBytes -= entry.bytes
      byMedia[name.substring(0, PART_CHARS)]?.let { names ->
        names.remove(name)
        if (names.isEmpty()) byMedia.remove(name.substring(0, PART_CHARS))
      }
      fileOf(name, entry.format, entry.opaque).delete()
    }
  }

  private fun removeLocked(name: String): Unit? {
    val entry = index?.remove(name) ?: return null
    usedBytes -= entry.bytes
    val prefix = name.substring(0, PART_CHARS)
    byMedia[prefix]?.let { names ->
      names.remove(name)
      if (names.isEmpty()) byMedia.remove(prefix)
    }
    fileOf(name, entry.format, entry.opaque).delete()
    return Unit
  }

  private fun evictPrefixLocked(prefix: String) {
    val names = byMedia.remove(prefix)
    if (names != null) {
      for (name in names) {
        val entry = index?.remove(name) ?: continue
        usedBytes -= entry.bytes
        fileOf(name, entry.format, entry.opaque).delete()
      }
    }
    // Senza indice (primi istanti) si cerca nella cartella: i nomi del media iniziano tutti cosi'. Con l'indice, l'indice fa fede (ogni
    // scrittura passa da li', sotto questo lucchetto, e l'elenco iniziale ha visto il resto).
    if (index == null) {
      directory.listFiles { _, fileName -> fileName.startsWith(prefix) }?.forEach { it.delete() }
    }
  }

  /** Elenca la cartella una volta: i file buoni entrano nell'indice dal piu' vecchio, i temporanei e gli estranei si cancellano. */
  private fun ensureIndexLocked(): LinkedHashMap<String, Entry> {
    index?.let { return it }
    // Prima il sale: se manca (o non vale) la cartella si svuota qui, prima di elencarla.
    saltLocked()
    val built = LinkedHashMap<String, Entry>(256, 0.75f, true)
    byMedia.clear()
    usedBytes = 0L
    val files = directory.listFiles().orEmpty()
    val good = ArrayList<Pair<File, Long>>(files.size)
    for (file in files) {
      val fileName = file.name
      if (fileName == SALT_FILE) continue
      if (!NAME_PATTERN.matches(fileName)) {
        file.delete()
        continue
      }
      good += file to file.lastModified()
    }
    good.sortBy { it.second }
    for ((file, modified) in good) {
      val fileName = file.name
      val format = DiskThumbFormat.ofSuffix(fileName[fileName.length - 2])
      val opaque = fileName.last() == OPAQUE
      val name = fileName.substring(0, NAME_CHARS)
      val bytes = file.length()
      if (format == null || bytes <= 0L) {
        file.delete()
        continue
      }
      // Due file per lo stesso nome (formato o opacita' diversi): vince il piu' recente, l'altro si cancella.
      built.remove(name)?.let { older ->
        usedBytes -= older.bytes
        fileOf(name, older.format, older.opaque).delete()
      }
      built[name] = Entry(bytes, format, opaque, modified)
      byMedia.getOrPut(name.substring(0, PART_CHARS)) { HashSet(4) }.add(name)
      usedBytes += bytes
    }
    index = built
    trimLocked()
    return built
  }

  private fun nameOf(key: ThumbKey, ref: MediaRef.Phone): String? = synchronized(lock) { if (closed) null else nameLocked(key, ref) }

  private fun nameLocked(key: ThumbKey, ref: MediaRef.Phone): String? {
    val prefix = mediaPrefixLocked(key.mediaId) ?: return null
    val variant = hash(saltLocked() ?: return null, "v", ref.volume, ref.mediaStoreId.toString(), key.versionKey.toString(), key.bucket.name)
    return "$prefix-$variant"
  }

  private fun mediaPrefixLocked(mediaId: MediaId): String? {
    val currentSalt = saltLocked() ?: return null
    return hash(currentSalt, "m", mediaId.value)
  }

  /**
   * Il sale di questa installazione: letto da [SALT_FILE] o creato. Se manca, e' vuoto o non vale, **prima** di crearne uno nuovo si cancellano
   * tutti i file della cartella: miniature scritte con un sale perduto non si potrebbero piu' ritrovare per media (ne' togliere con [evict]).
   * Se il nuovo sale non si puo' salvare vale per questo processo soltanto (e al prossimo avvio la cartella si svuota di nuovo).
   */
  private fun saltLocked(): ByteArray? {
    salt?.let { return it }
    if (closed) return null
    val file = File(directory, SALT_FILE)
    val read = try {
      if (file.isFile && file.length() == SALT_BYTES.toLong()) file.readBytes().takeIf { it.size == SALT_BYTES } else null
    } catch (_: IOException) {
      null
    }
    val value = read ?: ByteArray(SALT_BYTES).also { bytes ->
      wipeForNewSaltLocked()
      SecureRandom().nextBytes(bytes)
      try {
        if (directory.isDirectory || directory.mkdirs()) {
          val tmp = File(directory, SALT_FILE + TMP_SUFFIX)
          tmp.writeBytes(bytes)
          if (!tmp.renameTo(file)) tmp.delete()
        }
      } catch (_: IOException) {
        GalleryLog.d(TAG) { "sale della cache su disco non salvato" }
      }
    }
    salt = value
    return value
  }

  /** Sale perduto: via ogni file (miniature, temporanei, il vecchio sale non valido) e via l'indice, che parlava di quei file. */
  private fun wipeForNewSaltLocked() {
    val files = directory.listFiles().orEmpty()
    if (files.isNotEmpty()) {
      GalleryLog.d(TAG) { "sale assente o non valido: si svuota la cache su disco (${files.size} file)" }
      files.forEach { it.delete() }
    }
    index?.clear()
    byMedia.clear()
    usedBytes = 0L
  }

  private fun fileOf(name: String, format: DiskThumbFormat, opaque: Boolean): File =
    File(directory, "$name.${format.suffix}${if (opaque) OPAQUE else ALPHA}")

  companion object {
    /** La cartella, dentro `cacheDir`. */
    const val DIRECTORY = "phone-thumbs"

    /** Il file del sale (16 byte casuali). */
    const val SALT_FILE = ".k"

    /** Scritture in coda oltre le quali le nuove si scartano. */
    const val MAX_PENDING = 24

    /** Una lettura rinnova la data del file al piu' una volta ogni 6 ore: l'ordine LRU sopravvive a un riavvio senza una scrittura a lettura. */
    const val TOUCH_INTERVAL_MS: Long = 6L * 60L * 60L * 1000L

    private const val TAG = "PhoneThumbDisk"
    private const val SALT_BYTES = 16
    private const val PART_CHARS = 16
    private const val NAME_CHARS = PART_CHARS * 2 + 1
    private const val MAX_ENTRY_FRACTION = 8
    private const val TMP_SUFFIX = ".tmp"

    /** Secondo carattere del suffisso: miniatura opaca (si rilegge `RGB_565` se compatta) o con l'alfa (sempre `ARGB_8888`). */
    private const val OPAQUE = 'o'
    private const val ALPHA = 'a'
    private val OPACITIES = booleanArrayOf(true, false)
    private val NAME_PATTERN = Regex("[0-9a-f]{16}-[0-9a-f]{16}\\.[wjh][oa]")
    private val HEX = "0123456789abcdef".toCharArray()

    /**
     * La cache di `:app`: `cacheDir/phone-thumbs`, col tetto del [budget] ([ImagingBudget.phoneThumbDiskBytes]). [allowDiskCache] deve dire
     * no per ogni media Nascosto o non visibile (fail-closed: nel dubbio, no); [authoritative] dice quando quel "no" fa fede (vedi la classe).
     */
    fun create(
      context: Context,
      budget: ImagingBudget,
      allowDiskCache: (MediaId) -> Boolean,
      authoritative: () -> Boolean = { true },
    ): PhoneThumbDiskCache =
      PhoneThumbDiskCache(
        directory = File(context.applicationContext.cacheDir, DIRECTORY),
        maxBytes = budget.phoneThumbDiskBytes,
        allowDiskCache = allowDiskCache,
        authoritative = authoritative,
      )

    /** SHA-256 di sale e parti (separate da un byte 0), troncato a 16 cifre esadecimali. */
    internal fun hash(salt: ByteArray, vararg parts: String): String {
      val digest = MessageDigest.getInstance("SHA-256")
      digest.update(salt)
      for (part in parts) {
        digest.update(0)
        digest.update(part.toByteArray(Charsets.UTF_8))
      }
      val bytes = digest.digest()
      val out = CharArray(PART_CHARS)
      for (i in 0 until PART_CHARS / 2) {
        val b = bytes[i].toInt() and 0xFF
        out[i * 2] = HEX[b ushr 4]
        out[i * 2 + 1] = HEX[b and 0x0F]
      }
      return String(out)
    }

    private fun defaultWriter(): Executor =
      ThreadPoolExecutor(1, 1, 5L, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread({
          android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
          runnable.run()
        }, "phone-thumb-disk").apply { isDaemon = true }
      }.apply { allowCoreThreadTimeOut(true) }
  }
}
