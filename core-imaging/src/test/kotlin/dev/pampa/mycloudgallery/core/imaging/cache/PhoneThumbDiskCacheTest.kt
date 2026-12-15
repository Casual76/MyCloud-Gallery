package dev.pampa.mycloudgallery.core.imaging.cache

import android.graphics.Bitmap
import android.graphics.Color
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Una codifica finta e deterministica: larghezza, altezza e pixel in chiaro (piu' [padding] byte), cosi' i test controllano
 * nomi, tetto e permessi senza dipendere dai codificatori della piattaforma.
 */
internal class RawTestCodec(
  private val format: DiskThumbFormat = DiskThumbFormat.WEBP,
  private val padding: Int = 0,
) : ThumbDiskCodec {
  val decodes = AtomicInteger()
  val lastCompact = AtomicInteger(-1)

  override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat? {
    val data = DataOutputStream(out)
    data.writeInt(bitmap.width)
    data.writeInt(bitmap.height)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    pixels.forEach(data::writeInt)
    repeat(padding) { data.write(0) }
    data.flush()
    return format
  }

  override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? {
    decodes.incrementAndGet()
    lastCompact.set(if (compact) 1 else 0)
    return DataInputStream(file.inputStream().buffered()).use { input ->
      val w = input.readInt()
      val h = input.readInt()
      val pixels = IntArray(w * h) { input.readInt() }
      Bitmap.createBitmap(w, h, if (compact) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, w, 0, 0, w, h)
      }
    }
  }
}

/**
 * Wave A2 (P0-1): la cache su disco delle miniature del telefono. Prima di tutto la privacy: fail-closed (di serie non scrive niente; un
 * media non permesso non si scrive ne' si rilegge, e i suoi file spariscono), nomi opachi senza `_ID` ne' `MediaId`, `evict` per media e
 * `clear` totale anche con le scritture in volo; poi il tetto LRU, l'indice che si ricostruisce e la coda limitata.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneThumbDiskCacheTest {

  private val direct = Executor { it.run() }

  /** Un esecutore a mano: le scritture restano in coda finche' il test non le fa girare. */
  private class ManualExecutor : Executor {
    val queue = ArrayDeque<Runnable>()
    override fun execute(command: Runnable) {
      queue += command
    }

    fun runAll() {
      while (queue.isNotEmpty()) queue.removeFirst().run()
    }
  }

  private fun dir(): File = createTempDirectory("phone-thumbs").toFile()

  private fun id(index: Int) = MediaId("00000000-0000-4000-8000-%012d".format(index))

  private fun key(index: Int, bucket: ThumbBucket = ThumbBucket.M, version: Long = 1) = ThumbKey(id(index), version, bucket)

  private fun ref(index: Int) = MediaRef.Phone("external_primary", mediaStoreId = 900_000_000L + index, mime = "image/jpeg")

  /** 10x10 opaca: 8 + 400 byte con la codifica finta. (Sotto Robolectric NATIVE una ARGB_8888 nasce con l'alfa: si dichiara opaca.) */
  private fun bitmap(color: Int = Color.rgb(20, 120, 220)): Bitmap =
    Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
      eraseColor(color)
      setHasAlpha(false)
    }

  /** 10x10 con trasparenza vera. */
  private fun translucent(alpha: Int = 80): Bitmap =
    Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
      eraseColor(Color.argb(alpha, 10, 20, 30))
      setHasAlpha(true)
    }

  private val entryBytes = 8L + 10 * 10 * 4

  private fun thumbFiles(directory: File): List<File> =
    directory.listFiles().orEmpty().filter { it.name != PhoneThumbDiskCache.SALT_FILE }

  @Test
  fun diSerieNonScriveNienteENonRileggeNiente() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, codec = RawTestCodec(), writer = direct)
    cache.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(cache.get(key(1), ref(1))).isNull()
    assertThat(cache.entryCount).isEqualTo(0)
  }

  @Test
  fun unMediaPermessoSiScriveESiRilegge() {
    val directory = dir()
    val codec = RawTestCodec()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = codec, writer = direct)
    cache.put(key(1), ref(1), bitmap(Color.RED))
    val read = cache.get(key(1), ref(1))!!
    assertThat(read.width).isEqualTo(10)
    assertThat(read.getPixel(5, 5)).isEqualTo(Color.RED)
    assertThat(cache.entryCount).isEqualTo(1)
    assertThat(cache.sizeBytes).isEqualTo(entryBytes)
    // Un'altra taglia o un'altra versione non c'e'.
    assertThat(cache.get(key(1, ThumbBucket.L), ref(1))).isNull()
    assertThat(cache.get(key(1, version = 2), ref(1))).isNull()
    // Con compact la codifica puo' tornare RGB_565.
    assertThat(cache.get(key(1), ref(1), compact = true)!!.config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(codec.lastCompact.get()).isEqualTo(1)
  }

  @Test
  fun iNomiSonoOpachiSenzaIdNeMediaIdNeVolume() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    cache.put(key(1, ThumbBucket.S), ref(1), bitmap())
    cache.put(key(1, ThumbBucket.L), ref(1), bitmap())
    cache.put(key(2), ref(2), bitmap())
    val names = thumbFiles(directory).map { it.name }
    assertThat(names).hasSize(3)
    for (name in names) {
      // Formato (w = WebP) e opacita' (o = opaca) nel suffisso, nient'altro.
      assertThat(name).matches("[0-9a-f]{16}-[0-9a-f]{16}\\.wo")
      assertThat(name).doesNotContain("90000000")
      assertThat(name).doesNotContain("external")
      assertThat(name).doesNotContain(id(1).value)
      assertThat(name).doesNotContain("000000000001")
    }
    // Le taglie dello stesso media condividono il prefisso (per evict); media diversi no.
    val prefixes = names.map { it.substring(0, 16) }.toSet()
    assertThat(prefixes).hasSize(2)
    // Il sale c'e' ed e' casuale: un'altra cartella da' nomi diversi per la stessa miniatura.
    val other = dir()
    PhoneThumbDiskCache(other, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).put(key(2), ref(2), bitmap())
    assertThat(thumbFiles(other).single().name).isNotIn(names)
  }

  @Test
  fun evictTogliTutteLeTaglieDiUnMediaELasciaGliAltri() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    for (bucket in ThumbBucket.entries) cache.put(key(1, bucket), ref(1), bitmap())
    cache.put(key(1, version = 2), ref(1), bitmap())
    cache.put(key(2), ref(2), bitmap())
    assertThat(thumbFiles(directory)).hasSize(6)
    cache.evict(id(1))
    assertThat(thumbFiles(directory)).hasSize(1)
    for (bucket in ThumbBucket.entries) assertThat(cache.get(key(1, bucket), ref(1))).isNull()
    assertThat(cache.get(key(2), ref(2))).isNotNull()
    assertThat(cache.entryCount).isEqualTo(1)
    assertThat(cache.sizeBytes).isEqualTo(entryBytes)
  }

  @Test
  fun evictFunzionaAncheSenzaIndice() {
    // L'indice si costruisce sul filo di scrittura: prima che ci sia, evict guarda nella cartella.
    val directory = dir()
    PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).apply {
      put(key(1), ref(1), bitmap())
      put(key(1, ThumbBucket.L), ref(1), bitmap())
      put(key(2), ref(2), bitmap())
    }
    val idle = ManualExecutor()
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = idle)
    reopened.evict(id(1))
    assertThat(thumbFiles(directory)).hasSize(1)
    idle.runAll()
    assertThat(reopened.get(key(2), ref(2))).isNotNull()
  }

  @Test
  fun unMediaNascostoDopoNonSiRileggeEISuoiFileSpariscono() {
    val directory = dir()
    val hidden = HashSet<MediaId>()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { it !in hidden }, codec = RawTestCodec(), writer = direct)
    cache.put(key(1), ref(1), bitmap())
    cache.put(key(1, ThumbBucket.L), ref(1), bitmap())
    cache.put(key(2), ref(2), bitmap())
    // Nascosto senza che nessuno chiami evict: la prima lettura non da' niente e cancella i suoi file.
    hidden += id(1)
    assertThat(cache.get(key(1), ref(1))).isNull()
    assertThat(thumbFiles(directory)).hasSize(1)
    // E non si riscrive.
    cache.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(cache.get(key(2), ref(2))).isNotNull()
  }

  @Test
  fun unPredicatoCheLanciaValeNo() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { error("stato non pronto") }, codec = RawTestCodec(), writer = direct)
    cache.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(cache.get(key(1), ref(1))).isNull()
  }

  @Test
  fun unaScritturaInVoloPerUnMediaNascostoOEvictatoSiScarta() {
    val directory = dir()
    val hidden = HashSet<MediaId>()
    val queue = ManualExecutor()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { it !in hidden }, codec = RawTestCodec(), writer = queue)
    queue.runAll()
    // In coda mentre era visibile; poi si nasconde (stato + evict) prima che la scrittura giri.
    cache.put(key(1), ref(1), bitmap())
    cache.put(key(2), ref(2), bitmap())
    hidden += id(1)
    cache.evict(id(1))
    queue.runAll()
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(cache.get(key(1), ref(1))).isNull()
    assertThat(cache.get(key(2), ref(2))).isNotNull()

    // Un evict (un'eliminazione) senza cambio di permesso scarta lo stesso la scrittura nata prima.
    cache.put(key(3), ref(3), bitmap())
    cache.evict(id(3))
    queue.runAll()
    assertThat(cache.get(key(3), ref(3))).isNull()
    assertThat(thumbFiles(directory)).hasSize(1)
  }

  @Test
  fun clearCancellaTuttoCambiaIlSaleEScartaLeScrittureInVolo() {
    val directory = dir()
    val queue = ManualExecutor()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = queue)
    cache.put(key(1), ref(1), bitmap())
    queue.runAll()
    val before = thumbFiles(directory).single().name
    cache.put(key(2), ref(2), bitmap())
    cache.clear()
    queue.runAll()
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(cache.entryCount).isEqualTo(0)
    assertThat(cache.sizeBytes).isEqualTo(0)
    assertThat(cache.get(key(1), ref(1))).isNull()
    // Dopo clear la stessa miniatura ha un nome nuovo (sale nuovo).
    cache.put(key(1), ref(1), bitmap())
    queue.runAll()
    assertThat(thumbFiles(directory).single().name).isNotEqualTo(before)
  }

  @Test
  fun ilTettoLruCancellaIMenoUsatiDiRecente() {
    val directory = dir()
    var now = 1_000L
    val cache = PhoneThumbDiskCache(
      directory,
      maxBytes = entryBytes * 8,
      allowDiskCache = { true },
      codec = RawTestCodec(),
      writer = direct,
      clockMs = { now },
    )
    for (i in 1..8) cache.put(key(i), ref(i), bitmap())
    assertThat(cache.entryCount).isEqualTo(8)
    // La 1 si usa: la meno usata diventa la 2.
    now += PhoneThumbDiskCache.TOUCH_INTERVAL_MS
    assertThat(cache.get(key(1), ref(1))).isNotNull()
    cache.put(key(9), ref(9), bitmap())
    cache.put(key(10), ref(10), bitmap())
    assertThat(cache.sizeBytes).isAtMost(entryBytes * 8)
    assertThat(cache.entryCount).isEqualTo(8)
    assertThat(thumbFiles(directory)).hasSize(8)
    assertThat(cache.get(key(1), ref(1))).isNotNull()
    assertThat(cache.get(key(2), ref(2))).isNull()
    assertThat(cache.get(key(3), ref(3))).isNull()
    assertThat(cache.get(key(10), ref(10))).isNotNull()
  }

  @Test
  fun unaMiniaturaTroppoGrandePerIlTettoNonSiSalva() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, maxBytes = entryBytes * 4, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    cache.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).isEmpty()
  }

  @Test
  fun lIndiceSiRicostruisceDallaCartellaETogliTemporaneiEFileEstranei() {
    val directory = dir()
    PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).apply {
      put(key(1), ref(1), bitmap())
      put(key(2), ref(2), bitmap())
    }
    File(directory, "0123456789abcdef-0123456789abcdef.w.7.tmp").writeBytes(ByteArray(10))
    File(directory, "0123456789abcdef-0123456789abcdef.tmp").writeBytes(ByteArray(10))
    File(directory, "IMG_20260101.jpg").writeBytes(ByteArray(10))
    // Un file del formato di prima (suffisso senza opacita'): non si saprebbe come rileggerlo, si cancella.
    File(directory, "0123456789abcdef-0123456789abcdef.w").writeBytes(ByteArray(10))
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    assertThat(reopened.entryCount).isEqualTo(2)
    assertThat(reopened.sizeBytes).isEqualTo(entryBytes * 2)
    assertThat(reopened.get(key(1), ref(1))).isNotNull()
    assertThat(thumbFiles(directory)).hasSize(2)
  }

  @Test
  fun unFileIllegibileSiCancella() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    cache.put(key(1), ref(1), bitmap())
    thumbFiles(directory).single().writeBytes(ByteArray(3))
    assertThat(cache.get(key(1), ref(1))).isNull()
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(cache.entryCount).isEqualTo(0)
  }

  @Test
  fun conLaCodaPienaLeScrittureNuoveSiScartano() {
    val directory = dir()
    val queue = ManualExecutor()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = queue)
    queue.runAll()
    repeat(PhoneThumbDiskCache.MAX_PENDING + 5) { cache.put(key(it), ref(it), bitmap()) }
    assertThat(cache.droppedWrites).isEqualTo(5)
    assertThat(queue.queue).hasSize(PhoneThumbDiskCache.MAX_PENDING)
    queue.runAll()
    assertThat(cache.entryCount).isEqualTo(PhoneThumbDiskCache.MAX_PENDING)
  }

  @Test
  fun laCodificaDellaPiattaformaSuApi29ScriveJpegSenzaAlfa() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = ThumbDiskCodec.platform(sdkInt = 29), writer = direct)
    val opaque = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
      eraseColor(Color.rgb(200, 40, 40))
      setHasAlpha(false)
    }
    cache.put(key(1), ref(1), opaque)
    val file = thumbFiles(directory).single()
    assertThat(file.name).endsWith(".jo")
    // Un JPEG: FF D8, e nessun segmento EXIF (APP1 "Exif").
    val bytes = file.readBytes()
    assertThat(bytes[0]).isEqualTo(0xFF.toByte())
    assertThat(bytes[1]).isEqualTo(0xD8.toByte())
    assertThat(String(bytes, Charsets.ISO_8859_1)).doesNotContain("Exif")
    val read = cache.get(key(1), ref(1))!!
    assertThat(read.width).isEqualTo(64)
    assertThat(read.height).isEqualTo(48)
    // Su API 29 una miniatura con trasparenza non si salva (il JPEG non ha l'alfa).
    val alpha = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(80, 0, 0, 0)) }
    cache.put(key(2), ref(2), alpha)
    assertThat(thumbFiles(directory)).hasSize(1)
  }

  // --- WA-Fix-1 (B2): nessuna gara fra scrittura e cancellazione, sale perduto, riconciliazione, opacita', chiusura ---------------------

  @Test
  fun unEvictDuranteLaCodificaNonTrovaMaiUnFileNeUnTemporaneoENonNasceDopo() {
    val directory = dir()
    // I byte della miniatura si preparano qui: il codec li scrive a meta', si ferma sul cancello, poi scrive il resto.
    val payload = ByteArrayOutputStream().also { RawTestCodec().encode(bitmap(), it) }.toByteArray()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val codec = object : ThumbDiskCodec {
      private val raw = RawTestCodec()

      override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat? {
        out.write(payload, 0, payload.size / 2)
        entered.countDown()
        check(release.await(10, TimeUnit.SECONDS)) { "il test non ha aperto il cancello" }
        out.write(payload, payload.size / 2, payload.size - payload.size / 2)
        return DiskThumbFormat.WEBP
      }

      override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? = raw.decode(file, format, compact)
    }
    val worker = Executors.newSingleThreadExecutor()
    try {
      val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = codec, writer = worker)
      cache.put(key(1), ref(1), bitmap())
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue()
      // La codifica e' a meta' e il disco non e' stato toccato: ne' il file finale ne' un temporaneo.
      assertThat(thumbFiles(directory)).isEmpty()
      cache.evict(id(1))
      // Prima ancora di sbloccare il codec: niente.
      assertThat(thumbFiles(directory)).isEmpty()
      release.countDown()
      worker.shutdown()
      assertThat(worker.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
      // E dopo: la scrittura nata prima dell'evict si e' scartata senza creare niente.
      assertThat(thumbFiles(directory)).isEmpty()
      assertThat(cache.entryCount).isEqualTo(0)
      assertThat(cache.sizeBytes).isEqualTo(0)
      assertThat(cache.get(key(1), ref(1))).isNull()
    } finally {
      release.countDown()
      worker.shutdownNow()
    }
  }

  @Test
  fun unClearDuranteLaCodificaNonLasciaNiente() {
    val directory = dir()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val payload = ByteArrayOutputStream().also { RawTestCodec().encode(bitmap(), it) }.toByteArray()
    val codec = object : ThumbDiskCodec {
      override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat? {
        out.write(payload, 0, 16)
        entered.countDown()
        check(release.await(10, TimeUnit.SECONDS))
        out.write(payload, 16, payload.size - 16)
        return DiskThumbFormat.WEBP
      }

      override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? = null
    }
    val worker = Executors.newSingleThreadExecutor()
    try {
      val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = codec, writer = worker)
      cache.put(key(1), ref(1), bitmap())
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue()
      cache.clear()
      assertThat(directory.listFiles().orEmpty()).isEmpty()
      release.countDown()
      worker.shutdown()
      assertThat(worker.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
      assertThat(thumbFiles(directory)).isEmpty()
      assertThat(cache.entryCount).isEqualTo(0)
    } finally {
      release.countDown()
      worker.shutdownNow()
    }
  }

  @Test
  fun senzaSaleLeMiniatureDiPrimaSiCancellanoPrimaDiCrearneUnoNuovo() {
    val directory = dir()
    PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).apply {
      put(key(1), ref(1), bitmap())
      put(key(2), ref(2), bitmap())
    }
    assertThat(thumbFiles(directory)).hasSize(2)
    val salt = File(directory, PhoneThumbDiskCache.SALT_FILE)
    val oldSalt = salt.readBytes()
    assertThat(salt.delete()).isTrue()
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    // Scritte con un sale perduto non si potrebbero piu' togliere per media: via tutte.
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(reopened.entryCount).isEqualTo(0)
    assertThat(reopened.sizeBytes).isEqualTo(0)
    assertThat(reopened.get(key(1), ref(1))).isNull()
    // Il sale nuovo c'e', valido e diverso.
    assertThat(salt.length()).isEqualTo(16L)
    assertThat(salt.readBytes()).isNotEqualTo(oldSalt)
  }

  @Test
  fun unSaleNonValidoSvuotaLaCartellaAncheSenzaIndice() {
    val directory = dir()
    PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).apply {
      put(key(1), ref(1), bitmap())
      put(key(2), ref(2), bitmap())
    }
    // Un sale troncato (5 byte invece di 16) vale come assente; e la prima lettura arriva prima dell'indice.
    File(directory, PhoneThumbDiskCache.SALT_FILE).writeBytes(ByteArray(5))
    val idle = ManualExecutor()
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = idle)
    assertThat(reopened.get(key(1), ref(1))).isNull()
    assertThat(thumbFiles(directory)).isEmpty()
    assertThat(File(directory, PhoneThumbDiskCache.SALT_FILE).length()).isEqualTo(16L)
    idle.runAll()
    assertThat(reopened.entryCount).isEqualTo(0)
  }

  @Test
  fun reconcileAllowedTogliOgniMediaFuoriDaiPermessi() {
    val directory = dir()
    PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct).apply {
      put(key(1), ref(1), bitmap())
      put(key(1, ThumbBucket.L), ref(1), bitmap())
      put(key(2), ref(2), bitmap())
      put(key(3), ref(3), bitmap())
    }
    // Riaperta (l'app riparte): fra un avvio e l'altro la 1 e' stata nascosta e la 3 tolta dalla selezione parziale.
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    assertThat(reopened.entryCount).isEqualTo(4)
    assertThat(reopened.reconcileAllowed(listOf(id(2), id(7)))).isEqualTo(2)
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(reopened.entryCount).isEqualTo(1)
    assertThat(reopened.sizeBytes).isEqualTo(entryBytes)
    assertThat(reopened.get(key(1), ref(1))).isNull()
    assertThat(reopened.get(key(1, ThumbBucket.L), ref(1))).isNull()
    assertThat(reopened.get(key(3), ref(3))).isNull()
    assertThat(reopened.get(key(2), ref(2))).isNotNull()
    // Una seconda volta non c'e' piu' niente da togliere.
    assertThat(reopened.reconcileAllowed(listOf(id(2)))).isEqualTo(0)
  }

  @Test
  fun reconcileAllowedScartaLeScrittureInVoloDeiMediaTolti() {
    val directory = dir()
    val queue = ManualExecutor()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = queue)
    cache.put(key(1), ref(1), bitmap())
    cache.put(key(2), ref(2), bitmap())
    queue.runAll()
    // Una riscrittura della 1 in coda, poi la riconciliazione la toglie: la scrittura nata prima non la riporta.
    cache.put(key(1, ThumbBucket.L), ref(1), bitmap())
    assertThat(cache.reconcileAllowed(listOf(id(2)))).isEqualTo(1)
    queue.runAll()
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(cache.get(key(1, ThumbBucket.L), ref(1))).isNull()
    assertThat(cache.get(key(2), ref(2))).isNotNull()
  }

  @Test
  fun reconcileAllowedConLaCartellaVuotaNonLeggeNemmenoIPermessi() {
    val directory = dir()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = direct)
    val untouchable = sequence<MediaId> { error("con la cartella vuota non si calcola nemmeno un hash") }
    assertThat(cache.reconcileAllowed(untouchable)).isEqualTo(0)
  }

  @Test
  fun opacaTornaRgb565ConLAlfaRestaArgb8888AncheDopoLaRiapertura() {
    val directory = dir()
    val codec = RawTestCodec()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = codec, writer = direct)
    cache.put(key(1), ref(1), bitmap(Color.RED))
    cache.put(key(2), ref(2), translucent(alpha = 80))
    val suffixes = thumbFiles(directory).map { it.name.substringAfterLast('.') }.sorted()
    assertThat(suffixes).containsExactly("wa", "wo")

    val opaque = cache.get(key(1), ref(1), compact = true)!!
    assertThat(opaque.config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(codec.lastCompact.get()).isEqualTo(1)
    val alpha = cache.get(key(2), ref(2), compact = true)!!
    // Con l'alfa la richiesta compatta non arriva al codec: resta ARGB_8888 e la trasparenza sopravvive.
    assertThat(codec.lastCompact.get()).isEqualTo(0)
    assertThat(alpha.config).isEqualTo(Bitmap.Config.ARGB_8888)
    assertThat(Color.alpha(alpha.getPixel(5, 5))).isEqualTo(80)

    // L'opacita' e' nel nome del file: un indice ricostruito la ritrova (anche il percorso senza indice).
    val reopenedCodec = RawTestCodec()
    val idle = ManualExecutor()
    val reopened = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = reopenedCodec, writer = idle)
    assertThat(reopened.get(key(2), ref(2), compact = true)!!.config).isEqualTo(Bitmap.Config.ARGB_8888)
    assertThat(reopenedCodec.lastCompact.get()).isEqualTo(0)
    idle.runAll()
    assertThat(reopened.get(key(1), ref(1), compact = true)!!.config).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(reopened.get(key(2), ref(2), compact = true)!!.config).isEqualTo(Bitmap.Config.ARGB_8888)
  }

  @Test
  fun unNoNonAutorevoleNonLeggeNonScriveENonCancella() {
    val directory = dir()
    var sure = true
    val hidden = HashSet<MediaId>()
    val cache = PhoneThumbDiskCache(
      directory,
      allowDiskCache = { sure && it !in hidden },
      codec = RawTestCodec(),
      writer = direct,
      authoritative = { sure },
    )
    cache.put(key(1), ref(1), bitmap())
    assertThat(thumbFiles(directory)).hasSize(1)
    // Stato non noto (avvio prima della prima istantanea viva, un «Nascondi» in corso): niente letture, niente scritture, niente cancellazioni.
    sure = false
    assertThat(cache.get(key(1), ref(1))).isNull()
    cache.put(key(2), ref(2), bitmap())
    assertThat(thumbFiles(directory)).hasSize(1)
    assertThat(cache.entryCount).isEqualTo(1)
    // Di nuovo autorevole: la miniatura c'era ancora.
    sure = true
    assertThat(cache.get(key(1), ref(1))).isNotNull()
    // Un no autorevole (Nascosto) cancella subito.
    hidden += id(1)
    assertThat(cache.get(key(1), ref(1))).isNull()
    assertThat(thumbFiles(directory)).isEmpty()
  }

  @Test
  fun closeCancellaTuttoEScartaAncheLeScrittureGiaInCoda() {
    val directory = dir()
    val queue = ManualExecutor()
    val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = RawTestCodec(), writer = queue)
    cache.put(key(1), ref(1), bitmap())
    queue.runAll()
    cache.put(key(2), ref(2), bitmap())
    cache.close()
    queue.runAll()
    // Niente miniature, niente temporanei e nemmeno un sale ricreato.
    assertThat(directory.listFiles().orEmpty()).isEmpty()
    assertThat(cache.get(key(1), ref(1))).isNull()
    cache.put(key(3), ref(3), bitmap())
    cache.evict(id(3))
    assertThat(cache.reconcileAllowed(listOf(id(3)))).isEqualTo(0)
    queue.runAll()
    assertThat(directory.listFiles().orEmpty()).isEmpty()
  }

  /**
   * B2: una **prima** scrittura (nessun file precedente, media assente da `byMedia`) ferma nella codifica mentre gira
   * [PhoneThumbDiskCache.reconcileAllowed] viene scartata prima di pubblicare, sia con altri file gia' presenti sia con la cartella vuota.
   */
  @Test
  fun reconcileAllowedScartaAncheUnaPrimaScritturaInVoloSenzaFilePrecedente() {
    for (withExisting in listOf(false, true)) {
      val directory = dir()
      val inEncode = CountDownLatch(1)
      val release = CountDownLatch(1)
      val blockFirstWrite = AtomicBoolean(false)
      val inner = RawTestCodec()
      val codec = object : ThumbDiskCodec {
        override fun encode(bitmap: Bitmap, out: OutputStream): DiskThumbFormat? {
          if (blockFirstWrite.compareAndSet(true, false)) {
            inEncode.countDown()
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue()
          }
          return inner.encode(bitmap, out)
        }

        override fun decode(file: File, format: DiskThumbFormat, compact: Boolean): Bitmap? = inner.decode(file, format, compact)
      }
      val worker = Executors.newSingleThreadExecutor()
      try {
        val cache = PhoneThumbDiskCache(directory, allowDiskCache = { true }, codec = codec, writer = worker)
        if (withExisting) {
          cache.put(key(2), ref(2), bitmap())
          worker.submit {}.get(5, TimeUnit.SECONDS)
          assertThat(thumbFiles(directory)).hasSize(1)
        }
        // Prima scrittura in assoluto per il media 3 (non in byMedia): si ferma in encode().
        blockFirstWrite.set(true)
        cache.put(key(3), ref(3), bitmap())
        assertThat(inEncode.await(5, TimeUnit.SECONDS)).isTrue()
        // reconcileAllowed ammette solo il media 2 (esclude il 3) mentre la prima scrittura del 3 e' in volo.
        assertThat(cache.reconcileAllowed(listOf(id(2)))).isEqualTo(0)
        release.countDown()
        worker.submit {}.get(5, TimeUnit.SECONDS)

        assertThat(cache.get(key(3), ref(3))).isNull()
        assertThat(thumbFiles(directory)).hasSize(if (withExisting) 1 else 0)
        if (withExisting) assertThat(cache.get(key(2), ref(2))).isNotNull()
      } finally {
        release.countDown()
        worker.shutdownNow()
      }
    }
  }
}
