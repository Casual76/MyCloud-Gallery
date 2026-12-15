package dev.pampa.mycloudgallery.core.ai.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.antigravity.fluidengine.viewer.ocr.FluidLiveText
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedText
import dev.antigravity.fluidengine.viewer.ocr.FluidTesseractRecognizer
import dev.antigravity.fluidengine.viewer.ocr.FluidTextQuad
import dev.pampa.mycloudgallery.core.ai.contract.AiDiag
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineError
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineException
import dev.pampa.mycloudgallery.core.ai.contract.OcrImage
import dev.pampa.mycloudgallery.core.ai.contract.OcrResult
import dev.pampa.mycloudgallery.core.ai.contract.TextReader
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagCode
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Un lettore che tiene risorse native e si puo' rilasciare (allo spegnimento della lettura, E-A18). */
interface ReleasableTextReader : TextReader {
  /**
   * Chiude il lettore. Idempotente. **Un lettore rilasciato e' finito**: una `read` che lo teneva in mano
   * (partita un istante prima del rilascio) lancia `TEXT_READING_OFF` invece di continuare. Per riaccendere
   * si costruisce un lettore nuovo (lo fa il cancello [GatedTextReader]).
   */
  fun release()
}

/**
 * Il motore OCR 100% locale della Migrazione Fluid Engine 4.0 R35 (Fase 5, decisione `D-R35-1`): **Tesseract 5**
 * tramite `:engine-viewer-ocr` (Apache-2.0, Leptonica BSD-2-Clause, JavaCPP Apache-2.0) con modelli LSTM `fast`
 * italiano e inglese (`ita+eng`) nell'APK e raddrizzamento automatico dei fogli inclinati (`SheetReading` via
 * `FluidLiveText.read(..., findSheet = true)`).
 *
 * - **Zero rete, zero telemetria**: nessun SDK Google, nessun ML Kit, nessun DataTransport.
 * - **Ingresso**: un [OcrImage] di `ModelInputs.forOcr` (JPEG baseline nostro, gia' raddrizzato, senza EXIF/ICC).
 * - **Uscita**: le righe del formato (`OcrLine` con riquadro, inclinazione e word spans calcolati dai quadrilateri
 *   riproiettati di `SheetReading` via [OcrLayout]) e `dense` ([OcrDensity]); zero righe = "analizzata, nessun testo".
 * - **Privacy della cache**: `FluidLiveText.clearCache()` viene sempre chiamato in `finally` e in [release], cosi'
 *   nessun testo riconosciuto (es. di un media nascosto o dopo il blocco app) resta mai nella cache statica del processo.
 */
class TesseractTextReader internal constructor(
  context: Context,
  private val diag: (DiagCode) -> Unit = {},
  private val findSheet: Boolean = true,
  private val recognizeBlock: (suspend (Bitmap) -> FluidRecognizedText?)? = null,
  /**
   * Wave A3 (R36 MG-08): chi chiude il Tesseract nativo del processo (`FluidTesseractRecognizer.release()`: modello, tabelle e immagini di
   * Leptonica, decine di MB fuori dallo heap). Null = quello vero; le prove lo contano.
   */
  private val releaseEngine: (() -> Unit)? = null,
) : ReleasableTextReader {

  constructor(
    context: Context,
    diag: (DiagCode) -> Unit = {},
  ) : this(context = context, diag = diag, findSheet = true, recognizeBlock = null)

  private val appContext: Context = context.applicationContext ?: context
  private val lock = Any()
  private var released = false

  /**
   * Wave A3 (R36 MG-08): chiude il Tesseract nativo. Thread-safe e senza attese: la chiusura va in coda sul filo di Tesseract e arriva dopo la
   * lettura in corso (mai a meta'); chiamarla piu' volte e' come chiamarla una. La lettura dopo lo ricarica da se'.
   */
  private fun releaseNativeEngine() {
    try {
      val hook = releaseEngine
      if (hook != null) hook() else FluidTesseractRecognizer(appContext).release()
    } catch (e: RuntimeException) {
      // Solo memoria: il motore resta caricato fino al prossimo `onTrimMemory`.
    } catch (e: LinkageError) {
      // Librerie native assenti (prove su JVM senza JavaCPP): niente da chiudere.
    }
  }

  override suspend fun read(image: OcrImage): OcrResult {
    ensureNotReleased()
    val bitmap = decode(image.jpeg) ?: run {
      diag(AiDiag.OCR_FAILED)
      throw AiEngineException(AiEngineError.BAD_INPUT)
    }
    val width = bitmap.width
    val height = bitmap.height
    var handedToEngine = false
    val recognized: FluidRecognizedText = try {
      ensureNotReleased()
      if (recognizeBlock != null) {
        recognizeBlock.invoke(bitmap) ?: run {
          diag(AiDiag.OCR_FAILED)
          throw AiEngineException(AiEngineError.INIT_FAILED)
        }
      } else if (!findSheet) {
        // Senza raddrizzamento foglio possiamo chiamare direttamente il riconoscitore senza toccare la cache di FluidLiveText.
        // Wave A3 (R36 MG-08): il riconoscitore diretto si chiude sempre (anche se fallisce o la lettura si annulla): niente Tesseract ne'
        // immagini di Leptonica lasciati caricati in memoria nativa dopo la lettura.
        val recognizer = FluidTesseractRecognizer(appContext, languages = resolveLanguages(appContext))
        try {
          if (!recognizer.available) {
            diag(AiDiag.OCR_FAILED)
            throw AiEngineException(AiEngineError.INIT_FAILED)
          }
          recognizer.recognize(bitmap)
        } finally {
          releaseNativeEngine()
        }
      } else {
        ensureLiveTextConfigured(appContext)
        // Chiave opaca irripetibile + mutex di processo + clearCache NonCancellable in finally: anche se release()
        // o una cancellazione scattano durante il blocco NonCancellable di FluidLiveText.read, nessuna voce resta
        // nella cache statica dell'engine. TODO(R37): usare una modalita' senza cache esposta da engine-viewer-ocr.
        val key = "mcg-ocr-${UUID.randomUUID()}"
        lastKeyForTest = key
        liveTextMutex.withLock {
          ensureNotReleased()
          try {
            FluidLiveText.read(appContext, key = key, findSheet = true) {
              handedToEngine = true
              bitmap
            } ?: run {
              diag(AiDiag.OCR_FAILED)
              throw AiEngineException(AiEngineError.INIT_FAILED)
            }
          } finally {
            withContext(NonCancellable) {
              FluidLiveText.clearCache()
            }
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: AiEngineException) {
      throw e
    } catch (t: Throwable) {
      diag(AiDiag.OCR_FAILED)
      throw AiEngineException(if (t is OutOfMemoryError) AiEngineError.OUT_OF_MEMORY else AiEngineError.INIT_FAILED, t)
    } finally {
      if (recognizeBlock == null) FluidLiveText.clearCache()
      if (!handedToEngine && !bitmap.isRecycled) bitmap.recycle()
    }
    ensureNotReleased()
    val layout = OcrLayout.convert(toRawLines(recognized, width, height), width, height)
    return OcrResult(layout.lines, dense = OcrDensity.isDense(layout.textHeightsPx))
  }

  override fun release() {
    val first = synchronized(lock) {
      val was = released
      released = true
      !was
    }
    FluidLiveText.clearCache()
    // Wave A3 (R36 MG-08): spenta la lettura, anche il Tesseract nativo si chiude (prima restava caricato fino a `onTrimMemory`). Una volta sola.
    if (first) releaseNativeEngine()
  }

  private fun ensureNotReleased() {
    val isReleased = synchronized(lock) { released }
    if (isReleased) {
      FluidLiveText.clearCache()
      throw AiEngineException(AiEngineError.TEXT_READING_OFF)
    }
  }

  private fun decode(jpeg: ByteArray): Bitmap? {
    if (jpeg.isEmpty()) return null
    val raw = try {
      BitmapFactory.decodeByteArray(
        jpeg,
        0,
        jpeg.size,
        BitmapFactory.Options().apply {
          inPreferredConfig = Bitmap.Config.ARGB_8888
          inMutable = false
        },
      )
    } catch (_: RuntimeException) {
      null
    } catch (_: OutOfMemoryError) {
      null
    } ?: return null
    if (raw.width <= 0 || raw.height <= 0) {
      raw.recycle()
      return null
    }
    if (raw.config == Bitmap.Config.ARGB_8888) return raw
    val copy = try {
      raw.copy(Bitmap.Config.ARGB_8888, false)
    } catch (_: OutOfMemoryError) {
      null
    } finally {
      raw.recycle()
    }
    return copy
  }

  companion object {
    private const val TESSDATA_DIR = "fluid-ocr/tessdata"
    private val liveTextMutex = Mutex()
    private val configured = AtomicBoolean(false)

    @Volatile
    internal var lastKeyForTest: String? = null
      private set

    /**
     * Lingue disponibili negli asset dell'APK: `"ita+eng"` quando entrambi i modelli `tessdata_fast` sono presenti
     * (`ita` da `:engine-viewer-ocr` + `eng` da `:core-ai`), con ripiego automatico su `"ita"` (o `"eng"`).
     */
    fun resolveLanguages(context: Context): String {
      val app = context.applicationContext ?: context
      val hasIta = hasAsset(app, "ita")
      val hasEng = hasAsset(app, "eng")
      return when {
        hasIta && hasEng -> "ita+eng"
        hasIta -> "ita"
        hasEng -> "eng"
        else -> "ita"
      }
    }

    /** Chi installa il riconoscitore: uno alla volta, e una volta sola (avvio in background e prima lettura possono arrivare insieme). */
    private val configureLock = Any()

    /**
     * Configura `:engine-viewer-ocr` per MyCloud Gallery all'avvio del processo:
     * - disattiva l'estensione automatica dei visori (`FluidLiveText.enabled = false`) cosi' nessuna lettura parte
     *   fuori dal cancello `GatedTextReader` e da `HiddenMask`;
     * - imposta il riconoscitore Tesseract 5 offline con le lingue risolte (`ita+eng`).
     *
     * Tutto insieme, sul thread di chi chiama (legge gli asset dell'APK): all'avvio si usa [configureLiveTextAtStartup].
     */
    fun configureLiveText(context: Context) {
      disableAutomaticLiveText()
      synchronized(configureLock) {
        installRecognizer(context)
        configured.set(true)
      }
    }

    /**
     * Cantiere 5B (avvio freddo): la parte **senza I/O** di [configureLiveText], da fare subito sul thread principale. E' quella che conta per la
     * privacy: con `FluidLiveText.enabled = false` nessun visore legge da solo, quindi un visore aperto prima che il riconoscitore sia installato
     * non legge niente fuori dal cancello.
     */
    fun disableAutomaticLiveText() {
      FluidLiveText.enabled = false
      FluidLiveText.straightenSheets = true
    }

    /**
     * Cantiere 5B (avvio freddo): la configurazione all'avvio **fuori dal thread principale**. Subito (sincrono, senza I/O) lo spegnimento della
     * lettura automatica ([disableAutomaticLiveText]); il riconoscitore (lingue dagli asset dell'APK) su [dispatcher]. Sicuro anche se una lettura
     * arriva prima della fine: ogni lettura chiama [ensureLiveTextConfigured], che installa il riconoscitore se manca ancora (una volta sola).
     */
    fun configureLiveTextAtStartup(context: Context, scope: CoroutineScope, dispatcher: CoroutineDispatcher = Dispatchers.IO): Job {
      disableAutomaticLiveText()
      val app = context.applicationContext ?: context
      // R36 (MG-08): sotto pressione di memoria si chiude anche il motore nativo di Tesseract (uno per processo, dopo la lettura in corso, mai a
      // meta'); la lettura dopo lo ricarica da se'. Costruire il riconoscitore non carica niente.
      if (nativeRelease == null) nativeRelease = { FluidTesseractRecognizer(app).release() }
      return scope.launch(dispatcher) {
        try {
          ensureLiveTextConfigured(app)
        } catch (e: RuntimeException) {
          // Asset illeggibili: la prima lettura riprova (e se non riesce lo dice con OCR_FAILED).
        }
      }
    }

    /** Vero quando il riconoscitore e' installato (all'avvio in background o alla prima lettura). */
    val isConfigured: Boolean get() = configured.get()

    private fun installRecognizer(context: Context) {
      val app = context.applicationContext ?: context
      val languages = resolveLanguages(app)
      FluidLiveText.recognizer = { ctx -> FluidTesseractRecognizer(ctx, languages = languages) }
    }

    internal fun ensureLiveTextConfigured(context: Context) {
      if (configured.get()) return
      synchronized(configureLock) {
        if (configured.get()) return
        installRecognizer(context)
        configured.set(true)
      }
    }

    /** `ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW`: da qui in su la memoria e' davvero scarsa (in primo piano o in cache). */
    const val TRIM_LEVEL: Int = 10

    /**
     * Cantiere 5B, R36 (MG-08): il rilascio del motore nativo di Tesseract (`FluidTesseractRecognizer.release()`), legato da
     * [configureLiveTextAtStartup]; finche' e' null (prove, avvio non ancora fatto) sotto pressione si svuota solo la cache dei testi.
     */
    @Volatile
    var nativeRelease: (() -> Unit)? = null

    /**
     * Cantiere 5B: la memoria e' scarsa (`onTrimMemory` da [TRIM_LEVEL] in su, `onLowMemory`): si svuota la cache statica di Live Text (testi
     * riconosciuti e loro riquadri) e si chiude il motore nativo ([nativeRelease], R36 MG-08). Una lettura in corso
     * finisce comunque (svuota la cache anche lei, in `finally`); la prossima riapre cio' che serve. Leggero: gira sul thread principale.
     */
    fun onTrimMemory(level: Int) {
      if (level < TRIM_LEVEL) return
      try {
        FluidLiveText.clearCache()
        nativeRelease?.invoke()
      } catch (e: RuntimeException) {
        // Solo memoria: niente di grave.
      }
    }

    private fun hasAsset(context: Context, lang: String): Boolean = try {
      context.assets.open("$TESSDATA_DIR/$lang.traineddata").use { true }
    } catch (_: Exception) {
      false
    }

    /**
     * Converte l'output di `:engine-viewer-ocr` (quadrilateri normalizzati `0..1`, anche storti dopo la riproiezione
     * prospettica di `SheetReading`) in [RawLine] / [RawWord] in pixel per [OcrLayout.convert].
     */
    internal fun toRawLines(recognized: FluidRecognizedText, imageWidth: Int, imageHeight: Int): List<RawLine> {
      if (recognized.isEmpty || imageWidth <= 0 || imageHeight <= 0) return emptyList()
      val w = imageWidth.toFloat()
      val h = imageHeight.toFloat()
      return recognized.lines.map { line ->
        val corners = quadToPoints(line.quad, w, h)
        val b = line.quad.bounds
        RawLine(
          text = line.text,
          corners = corners,
          box = RawBox(b.left * w, b.top * h, b.right * w, b.bottom * h),
          angleDegrees = null,
          words = line.words.map { word ->
            RawWord(word.text, quadToPoints(word.quad, w, h))
          },
        )
      }
    }

    private fun quadToPoints(quad: FluidTextQuad, width: Float, height: Float): List<RawPoint> = listOf(
      RawPoint(quad.topLeft.x * width, quad.topLeft.y * height),
      RawPoint(quad.topRight.x * width, quad.topRight.y * height),
      RawPoint(quad.bottomRight.x * width, quad.bottomRight.y * height),
      RawPoint(quad.bottomLeft.x * width, quad.bottomLeft.y * height),
    )
  }
}
