package dev.pampa.mycloudgallery.core.ai.ocr

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.viewer.ocr.FluidLiveText
import dev.pampa.mycloudgallery.core.ai.contract.AiDiag
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineError
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineException
import dev.pampa.mycloudgallery.core.ai.contract.OcrImage
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagCode
import dev.pampa.mycloudgallery.core.model.OcrSource
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 5A (`D-R35-1`): verifica end-to-end su JVM (Robolectric + Tesseract 5 nativo dell'host) che:
 * 1. entrambi i modelli `tessdata_fast` (`ita` da `:engine-viewer-ocr` e `eng` da `:core-ai`) siano negli asset e risolti come `"ita+eng"`;
 * 2. [TesseractTextReader] legga testo italiano e inglese 100% offline con coordinate valide per `OcrLayout`;
 * 3. `SheetReading` raddrizzi una foto inclinata reale (`foto-lettera.jpg` da `engine-viewer-ocr`) riproiettando i quadrilateri;
 * 4. la cache statica di `FluidLiveText` resti vuota dopo ogni lettura e un lettore rilasciato rifiuti nuove letture (`TEXT_READING_OFF`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class TesseractTextReaderTest {

  private val context: Application get() = ApplicationProvider.getApplicationContext()

  @Before
  fun setUp() {
    TesseractTextReader.configureLiveText(context)
  }

  @After
  fun tearDown() {
    FluidLiveText.clearCache()
  }

  @Test
  fun gliAssetContengonoItalianoEIngleseEIlMotoreRisolveItaPiuEng() {
    assertThat(TesseractTextReader.resolveLanguages(context)).isEqualTo("ita+eng")
    assertThat(FluidLiveText.enabled).isFalse()
    assertThat(FluidLiveText.straightenSheets).isTrue()
  }

  @Test
  fun leggeItalianoEIngleseOfflineESenzaLasciareCacheStatica() = runBlocking {
    val bmp = Bitmap.createBitmap(1200, 480, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(Color.WHITE)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 54f
      typeface = Typeface.SANS_SERIF
    }
    canvas.drawText("Fattura mensile settembre", 80f, 160f, paint)
    canvas.drawText("Monthly invoice payment", 80f, 300f, paint)
    val jpeg = ByteArrayOutputStream().apply { bmp.compress(Bitmap.CompressFormat.JPEG, 95, this) }.toByteArray()
    bmp.recycle()

    val reader = TesseractTextReader(context)
    val result = reader.read(OcrImage(jpeg, 1200, 480, OcrSource.ANALYSIS))
    val fullText = result.lines.joinToString(" ") { it.text }.lowercase()

    assertThat(result.lines).isNotEmpty()
    assertThat(fullText).contains("fattura")
    assertThat(fullText).contains("invoice")
    // Nessuna riga deve restare nella cache statica di FluidLiveText (privacy Nascosti / blocco).
    val usedKey = checkNotNull(TesseractTextReader.lastKeyForTest)
    assertThat(FluidLiveText.cached(usedKey)).isNull()

    // Anche con findSheet = false (percorso diretto senza cache dell'engine) legge correttamente senza toccare la cache.
    val direct = TesseractTextReader(context, findSheet = false).read(OcrImage(jpeg, 1200, 480, OcrSource.ANALYSIS))
    assertThat(direct.lines).isNotEmpty()
    assertThat(FluidLiveText.cached(usedKey)).isNull()
  }

  @Test
  fun leggeUnFoglioInclinatoRealePassandoDaSheetReading() = runBlocking {
    val root = generateSequence(File(".").absoluteFile) { it.parentFile }
      .firstOrNull { File(it, "settings.gradle").isFile }
      ?: error("Radice progetto non trovata")
    val tiltedPhoto = File(root, "engine/engine-viewer-ocr/src/test/resources/ocr/foto-lettera.jpg")
    assertThat(tiltedPhoto.isFile).isTrue()

    val jpeg = tiltedPhoto.readBytes()
    val reader = TesseractTextReader(context)
    val result = reader.read(OcrImage(jpeg, 1024, 768, OcrSource.ANALYSIS))
    val joined = result.lines.joinToString(" ") { it.text }.lowercase()

    assertThat(result.lines.size).isAtLeast(3)
    // `foto-lettera.jpg` e' una foto storta di una lettera italiana in prospettiva: SheetReading la raddrizza e legge il testo.
    assertThat(joined.length).isAtLeast(30)
    // I riquadri riproiettati devono avere almeno una riga con inclinazione non nulla coerente con la foto storta.
    assertThat(result.lines.any { it.angle != 0 }).isTrue()
  }

  /** Wave A3 (R36 MG-08): spenta la lettura, anche il Tesseract nativo si chiude; una volta sola, anche se `release` arriva piu' volte. */
  @Test
  fun ilRilascioChiudeIlTesseractNativoUnaVoltaSola() {
    var closed = 0
    val reader = TesseractTextReader(context, releaseEngine = { closed++ })
    reader.release()
    reader.release()
    assertThat(closed).isEqualTo(1)
  }

  /** Wave A3 (R36 MG-08): la lettura diretta (senza raddrizzamento) chiude il riconoscitore nativo appena ha finito. */
  @Test
  fun laLetturaDirettaChiudeIlRiconoscitoreDopoOgniLettura() = runBlocking {
    val bmp = Bitmap.createBitmap(900, 240, Bitmap.Config.ARGB_8888)
    bmp.eraseColor(Color.WHITE)
    Canvas(bmp).drawText("Ricevuta numero sette", 60f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 54f
      typeface = Typeface.SANS_SERIF
    })
    val jpeg = ByteArrayOutputStream().apply { bmp.compress(Bitmap.CompressFormat.JPEG, 95, this) }.toByteArray()
    bmp.recycle()

    var closed = 0
    val reader = TesseractTextReader(context, findSheet = false, releaseEngine = { closed++ })
    val result = reader.read(OcrImage(jpeg, 900, 240, OcrSource.ANALYSIS))
    assertThat(result.lines).isNotEmpty()
    assertThat(closed).isEqualTo(1)

    // Un ingresso che non si decodifica non arriva al motore: niente da chiudere.
    runCatching { reader.read(OcrImage(byteArrayOf(1, 2, 3), 100, 100, OcrSource.ANALYSIS)) }
    assertThat(closed).isEqualTo(1)
  }

  @Test
  fun ingressoCorrottoERilascioFallisconoConICodiciAttesi() = runBlocking {
    val diags = mutableListOf<DiagCode>()
    val reader = TesseractTextReader(context, diag = { diags += it })

    val bad = runCatching { reader.read(OcrImage(byteArrayOf(1, 2, 3), 100, 100, OcrSource.ANALYSIS)) }.exceptionOrNull()
    assertThat((bad as AiEngineException).error).isEqualTo(AiEngineError.BAD_INPUT)
    assertThat(diags).containsExactly(AiDiag.OCR_FAILED)

    reader.release()
    val afterRelease = runCatching { reader.read(OcrImage(byteArrayOf(1, 2, 3), 100, 100, OcrSource.ANALYSIS)) }.exceptionOrNull()
    assertThat((afterRelease as AiEngineException).error).isEqualTo(AiEngineError.TEXT_READING_OFF)
  }
}
