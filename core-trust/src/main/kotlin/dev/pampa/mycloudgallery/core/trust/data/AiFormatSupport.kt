package dev.pampa.mycloudgallery.core.trust.data

import dev.pampa.mycloudgallery.core.model.OcrEngineCode
import dev.pampa.mycloudgallery.core.trust.RejectReason
import dev.pampa.mycloudgallery.core.trust.TrustFormat
import dev.pampa.mycloudgallery.core.trust.ensure
import dev.pampa.mycloudgallery.core.trust.violation

/**
 * Cio' che QUESTA versione dell'app sa leggere nei dati AI condivisi (Fase 5B R35, resilienza fra versioni; E-I3, D-R35-1).
 *
 * Un corpo `ocr` scritto con un motore che quest'app non conosce (un [OcrEngineCode] aggiunto da una versione piu' nuova, come
 * `TESSERACT_V5_LOCAL` per un'app che conosce solo ML Kit) **non e' un dato rovinato**: e' scritto da un'app piu' nuova. Si rifiuta con
 * [RejectReason.NEWER_FORMAT] (non `INVALID_FIELD`), cosi' chi replica lo mette da parte e lo riprova da solo quando l'app impara a
 * leggerlo ([level] cambia), senza aspettare che l'autore ripubblichi. Un motore 0 (mai assegnato) resta un campo non valido.
 *
 * Di serie ([CURRENT]) tutti i motori di [OcrEngineCode]: solo i test simulano un'app piu' vecchia con un insieme ridotto.
 */
class AiFormatSupport(ocrEngines: Set<OcrEngineCode> = OcrEngineCode.entries.toSet()) {

  /** I motori OCR i cui corpi si leggono. */
  val ocrEngines: Set<OcrEngineCode> = ocrEngines.toSet()

  init {
    require(this.ocrEngines.isNotEmpty()) { "Almeno un motore OCR leggibile." }
  }

  /**
   * Il LIVELLO DI LETTURA: un numero positivo che cambia quando cambia cio' che si sa leggere (un motore OCR nuovo, una versione dei
   * segmenti `ai` piu' nuova, [TrustFormat.NEWEST_READABLE_VERSION]). Chi replica lo salva accanto a un segmento messo da parte perche'
   * "piu' nuovo" e lo riprova quando il livello dell'app non e' piu' quello: dopo un aggiornamento, mai a ogni giro. I codici si aggiungono
   * soltanto, quindi due versioni dell'app con letture diverse hanno livelli diversi.
   */
  val level: Int = this.ocrEngines.map { it.wire }.sorted()
    .fold(TrustFormat.NEWEST_READABLE_VERSION.toLong()) { acc, wire -> (acc * LEVEL_BASE + wire) % LEVEL_MODULUS }
    .toInt()
    .coerceAtLeast(1)

  /** Il motore del byte [wire] di un corpo `ocr`: 0 = campo non valido; un motore che quest'app non conosce = formato piu' nuovo. */
  internal fun ocrEngine(wire: Int): OcrEngineCode {
    ensure(wire != 0, RejectReason.INVALID_FIELD, "ocr: motore 0")
    return ocrEngines.firstOrNull { it.wire == wire } ?: violation(RejectReason.NEWER_FORMAT, "ocr: motore di una versione piu' nuova")
  }

  override fun toString(): String = "AiFormatSupport(livello $level, ${ocrEngines.size} motori ocr)"

  companion object {
    private const val LEVEL_BASE = 257L
    private const val LEVEL_MODULUS = 2_147_483_647L

    /** Cio' che questa versione dell'app legge: tutti i motori che conosce. */
    val CURRENT: AiFormatSupport = AiFormatSupport()
  }
}
