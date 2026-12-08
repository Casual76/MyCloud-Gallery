package dev.pampa.mycloudgallery.core.personal.contract

import kotlinx.coroutines.flow.StateFlow

// Fase 6 (docs/fase6-progetto.md §1.3 "core-personal", D41, D48, D50): le impostazioni personali nuove, sincronizzate fra i
// dispositivi dello stesso account come le altre (4.7, l'ultima modifica vince con l'ora del NAS). Firme di P0:
//  - `SearchPersonalSettings` (lettura del testo, ordine dei risultati): l'implementazione in core-personal/.../settings/ e' di P8;
//  - `MotionPersonalSettings` (animazione delle foto in movimento, risposta Q16 (b)): l'implementazione
//    core-personal/.../settings/SyncedMotionSettings.kt e l'interruttore in Impostazioni della Libreria sono di P14.
// I campi delle voci sono in `PersonalFields` (SETTING_TEXT_READING, SETTING_SEARCH_ORDER, SETTING_MOTION_ANIMATION).

/**
 * La scelta dell'account sulla lettura del testo nelle foto (D41; Migrazione R35 Fase 5 `D-R35-1`):
 * con il passaggio al motore OCR 100% locale offline (`:engine-viewer-ocr`, Tesseract 5 `ita+eng`, zero telemetria),
 * la lettura e' **attiva di default** ([DEFAULT]) per tutti gli account che non l'hanno spenta esplicitamente
 * (`PersonalValue.Number(0)`). Ogni dispositivo puo' comunque escludersi ("Non su questo dispositivo") o spegnerla
 * per l'account per risparmiare CPU/batteria.
 */
sealed interface TextReadingChoice {
  /** Spenta esplicitamente dall'utente per l'account. */
  data object Off : TextReadingChoice

  data class OnForAccount(val acceptedTextVersion: Int) : TextReadingChoice {
    init {
      require(acceptedTextVersion > 0) { "Versione del testo non valida." }
    }
  }

  companion object {
    /** Versione predefinita del motore OCR 100% locale (D-R35-1). */
    const val DEFAULT_LOCAL_VERSION: Int = 1

    /** Scelta predefinita per un account che non l'ha disattivata esplicitamente: attiva in locale. */
    val DEFAULT: TextReadingChoice = OnForAccount(DEFAULT_LOCAL_VERSION)

    /**
     * Dal valore della voce ([PersonalValue.Number]):
     * - assente (`null`): [DEFAULT] (attiva in locale di default, D-R35-1);
     * - `0`: [Off] (disattivata esplicitamente);
     * - `1..Int.MAX_VALUE`: [OnForAccount];
     * - altro valore non valido/corrotto: [Off] (prudente).
     */
    fun fromValue(value: PersonalValue?): TextReadingChoice {
      if (value == null) return DEFAULT
      val n = (value as? PersonalValue.Number)?.value ?: return Off
      return if (n in 1..Int.MAX_VALUE.toLong()) OnForAccount(n.toInt()) else Off
    }

    fun toValue(choice: TextReadingChoice): PersonalValue = when (choice) {
      Off -> PersonalValue.Number(0)
      is OnForAccount -> PersonalValue.Number(choice.acceptedTextVersion.toLong())
    }
  }
}

/** L'ordine dei risultati della ricerca come impostazione (D48). core-search ha il suo `ResultOrder`: :app li lega per codice. */
enum class SearchOrderSetting(val code: String) {
  /** "Recenti", il default. */
  RECENT("recent"),

  /** "Pertinenti". */
  RELEVANT("relevant"),
  ;

  companion object {
    /** Un codice sconosciuto (una versione piu' nuova dell'app) = il default. */
    fun fromCode(code: String?): SearchOrderSetting = entries.firstOrNull { it.code == code } ?: RECENT
  }
}

/** Le impostazioni personali della ricerca (D41, D48). Implementazione di P8. */
interface SearchPersonalSettings {
  val textReading: StateFlow<TextReadingChoice>

  suspend fun setTextReading(choice: TextReadingChoice)

  val searchOrder: StateFlow<SearchOrderSetting>

  suspend fun setSearchOrder(order: SearchOrderSetting)
}

/** L'impostazione personale delle foto in movimento (D50, Q16 (b)). Implementazione di P14. */
interface MotionPersonalSettings {
  /** "Animazione delle foto in movimento": accesa di default. Spenta = mai l'animazione d'apertura; il badge funziona sempre. */
  val motionAnimation: StateFlow<Boolean>

  suspend fun setMotionAnimation(on: Boolean)
}
