package dev.pampa.mycloudgallery.core.ai.ocr

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.viewer.ocr.FluidLiveText
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 5B: Live Text all'avvio freddo e sotto pressione di memoria. Subito (sincrono, senza I/O) la lettura automatica dei visori si spegne
 * (privacy: nessuna lettura fuori dal cancello); il riconoscitore si installa fuori dal thread principale. `onTrimMemory` svuota la cache statica dei
 * testi riconosciuti e chiama il rilascio nativo quando l'engine lo dara' (R36).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LiveTextStartupTest {

  private val context: Application get() = ApplicationProvider.getApplicationContext()

  @After
  fun tearDown() {
    TesseractTextReader.nativeRelease = null
    FluidLiveText.clearCache()
  }

  @Test
  fun allAvvioLaLetturaAutomaticaSiSpegneSubito_eIlRiconoscitoreArrivaFuoriDalThreadPrincipale() = runBlocking {
    FluidLiveText.enabled = true
    val job = TesseractTextReader.configureLiveTextAtStartup(context, CoroutineScope(SupervisorJob()), Dispatchers.IO)
    // Sincrono: prima ancora che il lavoro in background finisca nessun visore legge da solo.
    assertThat(FluidLiveText.enabled).isFalse()
    assertThat(FluidLiveText.straightenSheets).isTrue()
    job.join()
    assertThat(TesseractTextReader.isConfigured).isTrue()
    // Una lettura che arriva dopo (o prima) non reinstalla niente: una volta sola.
    TesseractTextReader.ensureLiveTextConfigured(context)
    assertThat(TesseractTextReader.isConfigured).isTrue()
  }

  @Test
  fun aMemoriaScarsaLaCacheDiLiveTextSiSvuota_eIlRilascioNativoSiChiama() {
    var released = 0
    TesseractTextReader.nativeRelease = { released++ }
    FluidLiveText.remember("prova", FluidRecognizedText.Empty)
    // Sotto la soglia (es. UI nascosta) non si tocca niente.
    TesseractTextReader.onTrimMemory(5)
    assertThat(FluidLiveText.cached("prova")).isNotNull()
    assertThat(released).isEqualTo(0)
    // Da RUNNING_LOW in su: cache vuota e motore nativo rilasciato.
    TesseractTextReader.onTrimMemory(TesseractTextReader.TRIM_LEVEL)
    assertThat(FluidLiveText.cached("prova")).isNull()
    assertThat(released).isEqualTo(1)
  }

  @Test
  fun unRilascioNativoCheLanciaNonFaCadereNiente() {
    TesseractTextReader.nativeRelease = { throw IllegalStateException("motore gia' chiuso") }
    TesseractTextReader.onTrimMemory(80)
  }
}
