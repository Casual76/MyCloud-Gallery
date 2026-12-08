package dev.pampa.mycloudgallery.core.ai.ocr

import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedBlock
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedLine
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedText
import dev.antigravity.fluidengine.viewer.ocr.FluidRecognizedWord
import dev.antigravity.fluidengine.viewer.ocr.FluidTextQuad
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineError
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineException
import dev.pampa.mycloudgallery.core.ai.contract.OcrImage
import dev.pampa.mycloudgallery.core.ai.contract.OcrResult
import dev.pampa.mycloudgallery.core.ai.contract.TextReadingState
import dev.pampa.mycloudgallery.core.ai.testing.AiTestInputs
import kotlin.math.abs
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Fase 6 + Migrazione R35 Fase 5 (`D-R35-1`): il cancello [GatedTextReader] davanti al motore OCR locale
 * (`TesseractTextReader` / `:engine-viewer-ocr`) e la conversione dei quadrilateri (anche inclinati dopo la
 * riproiezione di `SheetReading`) verso `OcrLayout`.
 */
class TextReadingGateTest {

  private val on = TextReadingState.OnForAccount(thisDevice = true)

  /** Un motore che fa da testimone: se qualcuno lo costruisce da spento, il test lo vede. */
  private class WitnessReader : ReleasableTextReader {
    var reads = 0
    var released = 0

    override suspend fun read(image: OcrImage): OcrResult {
      reads++
      return OcrResult(emptyList(), dense = false)
    }

    override fun release() {
      released++
    }
  }

  private class Gate(var state: TextReadingState) {
    var constructed = 0
    val reader = WitnessReader()
    val gated = GatedTextReader({ state }) {
      constructed++
      reader
    }
  }

  // --- Il cancello --------------------------------------------------------------------------------------------------------------

  @Test
  fun daSpentiIlMotoreNonSiCostruisceNeSiChiama() = runTest {
    val gate = Gate(TextReadingState.Off)
    repeat(3) {
      val thrown = runCatching { gate.gated.read(AiTestInputs.ocr("scontrino")) }.exceptionOrNull()
      assertThat((thrown as AiEngineException).error).isEqualTo(AiEngineError.TEXT_READING_OFF)
    }
    assertThat(gate.constructed).isEqualTo(0)
    assertThat(gate.reader.reads).isEqualTo(0)
    assertThat(gate.gated.isEngineCreated).isFalse()
    gate.gated.release() // rilasciare cio' che non c'e': niente, e il motore resta non costruito
    assertThat(gate.constructed).isEqualTo(0)
  }

  @Test
  fun quandoQuestoDispositivoESclusoEComeSpento() = runTest {
    val gate = Gate(TextReadingState.OnForAccount(thisDevice = false))
    assertThat(runCatching { gate.gated.read(AiTestInputs.ocr("x")) }.exceptionOrNull()).isInstanceOf(AiEngineException::class.java)
    assertThat(gate.constructed).isEqualTo(0)
  }

  @Test
  fun unaLetturaCheHaPassatoIlPrimoControlloMaTrovaLoSpegnimentoAlLucchettoNonCostruisceIlMotore() = runTest {
    var calls = 0
    var constructed = 0
    val gated = GatedTextReader({ if (++calls == 1) on else TextReadingState.Disabling }) {
      constructed++
      WitnessReader()
    }
    val thrown = runCatching { gated.read(AiTestInputs.ocr("a")) }.exceptionOrNull()
    assertThat((thrown as AiEngineException).error).isEqualTo(AiEngineError.TEXT_READING_OFF)
    assertThat(constructed).isEqualTo(0)
    assertThat(gated.isEngineCreated).isFalse()
  }

  @Test
  fun unaLetturaInCorsoDopoIlRilascioNonRiapreIlMotoreVecchio_ELaProssimaNeCostruisceUnoNuovo() = runTest {
    val readers = mutableListOf<WitnessReader>()
    var state: TextReadingState = on
    val gated = GatedTextReader({ state }) { WitnessReader().also { readers += it } }
    gated.read(AiTestInputs.ocr("a"))
    gated.release()
    assertThat(readers.single().released).isEqualTo(1)
    state = TextReadingState.Disabling
    assertThat(runCatching { gated.read(AiTestInputs.ocr("b")) }.exceptionOrNull()).isInstanceOf(AiEngineException::class.java)
    assertThat(readers).hasSize(1)
    state = on
    gated.read(AiTestInputs.ocr("c"))
    assertThat(readers).hasSize(2)
  }

  @Test
  fun loStatoDiSpegnimentoInCorsoEComeSpento() = runTest {
    val gate = Gate(TextReadingState.Disabling)
    assertThat(runCatching { gate.gated.read(AiTestInputs.ocr("x")) }.exceptionOrNull()).isInstanceOf(AiEngineException::class.java)
    assertThat(gate.constructed).isEqualTo(0)
  }

  @Test
  fun daAttiviIlMotoreSiCostruisceUnaVoltaSola() = runTest {
    val gate = Gate(on)
    gate.gated.read(AiTestInputs.ocr("a"))
    gate.gated.read(AiTestInputs.ocr("b"))
    assertThat(gate.constructed).isEqualTo(1)
    assertThat(gate.reader.reads).isEqualTo(2)
  }

  @Test
  fun loSpegnimentoVaSubitoEIlMotoreSiRilascia() = runTest {
    val gate = Gate(on)
    gate.gated.read(AiTestInputs.ocr("a"))
    gate.state = TextReadingState.Disabling
    assertThat(runCatching { gate.gated.read(AiTestInputs.ocr("b")) }.exceptionOrNull()).isInstanceOf(AiEngineException::class.java)
    gate.gated.release()
    assertThat(gate.reader.released).isEqualTo(1)
    assertThat(gate.gated.isEngineCreated).isFalse()
    gate.gated.release()
    assertThat(gate.reader.released).isEqualTo(1) // idempotente
    // Riacceso: un motore nuovo.
    gate.state = on
    gate.gated.read(AiTestInputs.ocr("c"))
    assertThat(gate.constructed).isEqualTo(2)
  }

  // --- Conversione quadrilateri riproiettati da SheetReading -> OcrLayout -------------------------------------------------------

  @Test
  fun iQuadrilateriInclinatiDiSheetReadingConservanoAngoloEParole() {
    // Una riga inclinata verso il basso a destra (~14 gradi) su un'immagine 1000 x 1000.
    val w1Quad = FluidTextQuad(
      topLeft = Offset(0.10f, 0.20f),
      topRight = Offset(0.30f, 0.25f),
      bottomRight = Offset(0.29f, 0.29f),
      bottomLeft = Offset(0.09f, 0.24f),
    )
    val w2Quad = FluidTextQuad(
      topLeft = Offset(0.34f, 0.26f),
      topRight = Offset(0.54f, 0.31f),
      bottomRight = Offset(0.53f, 0.35f),
      bottomLeft = Offset(0.33f, 0.30f),
    )
    val lineQuad = FluidTextQuad.span(w1Quad, w2Quad)
    val recognized = FluidRecognizedText(
      blocks = listOf(
        FluidRecognizedBlock(
          lines = listOf(
            FluidRecognizedLine(
              words = listOf(
                FluidRecognizedWord("Fattura", w1Quad, 0.95f),
                FluidRecognizedWord("Invoice", w2Quad, 0.92f),
              ),
              quad = lineQuad,
            ),
          ),
          quad = lineQuad,
        ),
      ),
      width = 1000,
      height = 1000,
      language = "ita+eng",
    )

    val raw = TesseractTextReader.toRawLines(recognized, 1000, 1000)
    val layout = OcrLayout.convert(raw, 1000, 1000)
    assertThat(layout.lines).hasSize(1)
    val line = layout.lines.single()
    assertThat(line.text).isEqualTo("Fattura Invoice")
    assertThat(line.words).hasSize(2)
    assertThat(line.words[0].start).isLessThan(line.words[1].start)
    // atan2(0.11, 0.44) ~= 14.04 gradi
    assertThat(abs(line.angle - 14)).isAtMost(2)
  }
}
