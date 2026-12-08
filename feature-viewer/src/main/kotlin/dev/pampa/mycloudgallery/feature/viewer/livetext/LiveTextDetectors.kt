package dev.pampa.mycloudgallery.feature.viewer.livetext

import java.text.Normalizer
import java.util.Locale

/**
 * Un elemento azionabile trovato nel testo della foto (Fase 5A-2, D-R35-1): numero di telefono, indirizzo email, collegamento web
 * (`http`/`https`) o IBAN valido (ISO 13616 + checksum Mod-97).
 *
 * **Nessuna rete e nessun log (D40):** [toString] non stampa mai il valore letto.
 */
internal sealed interface LiveTextEntity {
  /** Il testo mostrato nel chip del foglio (compatto, leggibile). */
  val display: String

  /** Chiave normalizzata per evitare chip doppi sullo stesso valore. */
  val dedupeKey: String

  class Phone(
    override val display: String,
    val dialUri: String,
  ) : LiveTextEntity {
    override val dedupeKey: String = "tel:${dialUri.removePrefix("tel:")}"
    override fun equals(other: Any?): Boolean = other is Phone && dialUri == other.dialUri && display == other.display
    override fun hashCode(): Int = 31 * dialUri.hashCode() + display.hashCode()
    override fun toString(): String = "LiveTextEntity.Phone"
  }

  class Email(
    override val display: String,
    val mailtoUri: String,
  ) : LiveTextEntity {
    override val dedupeKey: String = "mailto:${display.lowercase(Locale.ROOT)}"
    override fun equals(other: Any?): Boolean = other is Email && mailtoUri == other.mailtoUri && display == other.display
    override fun hashCode(): Int = 31 * mailtoUri.hashCode() + display.hashCode()
    override fun toString(): String = "LiveTextEntity.Email"
  }

  class WebLink(
    override val display: String,
    val url: String,
  ) : LiveTextEntity {
    override val dedupeKey: String = "web:${url.lowercase(Locale.ROOT)}"
    override fun equals(other: Any?): Boolean = other is WebLink && url == other.url && display == other.display
    override fun hashCode(): Int = 31 * url.hashCode() + display.hashCode()
    override fun toString(): String = "LiveTextEntity.WebLink"
  }

  class Iban(
    override val display: String,
    val compact: String,
  ) : LiveTextEntity {
    override val dedupeKey: String = "iban:$compact"
    override fun equals(other: Any?): Boolean = other is Iban && compact == other.compact && display == other.display
    override fun hashCode(): Int = 31 * compact.hashCode() + display.hashCode()
    override fun toString(): String = "LiveTextEntity.Iban"
  }
}

/**
 * Rilevatori puri (zero rete, zero log, zero stato) per il foglio «Testo nella foto» (D-R35-1).
 *
 * Ordine di precedenza: IBAN -> email -> URL -> telefono. Gli intervalli già presi da un rilevatore a precedenza maggiore
 * sono esclusi dai successivi, così le cifre di un IBAN o di un URL non diventano mai finti numeri di telefono.
 */
internal object LiveTextDetectors {

  private const val MAX_ENTITIES = 12

  // Matcha sia IBAN maiuscoli raggruppati (es. "IT60 X054 2811 ...") senza ingoiare parole minuscole successive,
  // sia IBAN continui senza spazi (anche minuscoli, es. "it60x0542811101000000123456").
  private val IBAN_CANDIDATE = Regex(
    """(?<![A-Za-z0-9])(?:[A-Z]{2}\d{2}(?:[ \t-]?[A-Z0-9]{2,4}){3,8}|[A-Za-z]{2}\d{2}[A-Za-z0-9]{11,30})(?![A-Za-z0-9])""",
  )
  private val EMAIL_REGEX = Regex("""(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,253}\.[A-Za-z]{2,24}(?![A-Za-z0-9._%+-])""")
  private val URL_REGEX = Regex("""(?<![A-Za-z0-9@])(?:https?://|www\.)[^\s<>()\[\]{}"']{3,512}""", RegexOption.IGNORE_CASE)
  private val PHONE_REGEX = Regex("""(?<![A-Za-z0-9+])(?:\+\d{1,3}[\s.\-()]*)?(?:\(?\d{2,4}\)?[\s.\-()]*)?(?:\d[\s.\-()]?){7,15}(?![A-Za-z0-9])""")
  private val DATE_LIKE = Regex("""^\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}$""")

  private val IBAN_LENGTHS = mapOf(
    "AT" to 20, "BE" to 16, "CH" to 21, "DE" to 22, "DK" to 18,
    "ES" to 24, "FI" to 18, "FR" to 27, "GB" to 22, "GR" to 27,
    "IE" to 22, "IT" to 27, "LU" to 20, "MT" to 31, "NL" to 18,
    "NO" to 15, "PL" to 28, "PT" to 25, "SE" to 24, "SI" to 19,
    "SM" to 27, "VA" to 22,
  )

  fun detect(text: String): List<LiveTextEntity> {
    if (text.isBlank()) return emptyList()
    val claimed = ArrayList<IntRange>()
    val found = ArrayList<Pair<Int, LiveTextEntity>>()
    val seen = HashSet<String>()

    fun overlaps(range: IntRange): Boolean = claimed.any { it.first <= range.last && range.first <= it.last }
    fun accept(range: IntRange, entity: LiveTextEntity) {
      if (seen.add(entity.dedupeKey)) {
        claimed += range
        found += range.first to entity
      }
    }

    // 1. IBAN (ISO 13616 + Mod-97)
    for (match in IBAN_CANDIDATE.findAll(text)) {
      val resolved = resolveIbanMatch(text, match.range)
      if (resolved != null) {
        val (ibanRange, compact) = resolved
        val grouped = compact.chunked(4).joinToString(" ")
        accept(ibanRange, LiveTextEntity.Iban(display = grouped, compact = compact))
      } else {
        // Anche un candidato IBAN con checksum errato (es. refuso OCR) non deve generare falsi numeri di telefono sulle sue cifre.
        val compact = match.value.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
        if (compact.length >= 15) claimed += match.range
      }
    }

    // 2. Email
    for (match in EMAIL_REGEX.findAll(text)) {
      if (overlaps(match.range)) continue
      val email = match.value.trimEnd('.', ',', ';', ':')
      if (email.length < 5 || ".." in email) continue
      accept(match.range, LiveTextEntity.Email(display = email, mailtoUri = "mailto:$email"))
    }

    // 3. URL (solo http/https)
    for (match in URL_REGEX.findAll(text)) {
      if (overlaps(match.range)) continue
      val cleaned = trimTrailingPunctuation(match.value)
      val normalized = normalizeHttpUrl(cleaned) ?: continue
      val display = normalized.removePrefix("https://").removePrefix("http://").removeSuffix("/")
      accept(match.range, LiveTextEntity.WebLink(display = display.ifBlank { normalized }, url = normalized))
    }

    // 4. Numeri di telefono (>= 8 cifre, non date, non già coperti da IBAN/URL/email)
    for (match in PHONE_REGEX.findAll(text)) {
      if (overlaps(match.range)) continue
      val raw = match.value.trim().trimEnd('.', ',', ';', '-', ')', '(')
      if (DATE_LIKE.matches(raw)) continue
      val hasPlus = raw.startsWith("+")
      val digits = raw.filter { it.isDigit() }
      if (digits.length !in 8..15) continue
      // Scarta sequenze con separatori misti tipici di codici/orari (es. 10.20.30.40 -> IP)
      if (raw.count { it == '.' } >= 3 && !hasPlus) continue
      val dialTarget = if (hasPlus) "+$digits" else digits
      accept(match.range, LiveTextEntity.Phone(display = raw, dialUri = "tel:$dialTarget"))
    }

    return found.sortedBy { it.first }.map { it.second }.take(MAX_ENTITIES)
  }

  /**
   * Estrae un IBAN valido da [range], troncando eventuali parole maiuscole subito dopo (es. `IT60 ... 456 EUR` -> `EUR`)
   * alla lunghezza prescritta dal paese (o riducendo i gruppi finali separati da spazi per paesi non in tabella).
   */
  private fun resolveIbanMatch(text: String, range: IntRange): Pair<IntRange, String>? {
    val raw = text.substring(range)
    val alnumIndices = ArrayList<Int>(raw.length)
    val alnumChars = StringBuilder(raw.length)
    for (i in raw.indices) {
      val ch = raw[i]
      if (ch.isLetterOrDigit()) {
        alnumIndices += range.first + i
        alnumChars.append(ch.uppercaseChar())
      }
    }
    val compact = alnumChars.toString()
    if (compact.length < 15) return null
    val country = compact.substring(0, 2)
    val expected = IBAN_LENGTHS[country]
    if (expected != null) {
      if (compact.length < expected) return null
      val trimmed = compact.substring(0, expected)
      // Se ci sono caratteri extra dopo la lunghezza del paese, accetta solo se separati da spazio/trattino (es. "... 456 EUR"),
      // non attaccati senza separatore (che sarebbe un codice piu' lungo diverso dall'IBAN).
      if (compact.length > expected) {
        val nextPos = alnumIndices[expected]
        val prevPos = alnumIndices[expected - 1]
        if (nextPos == prevPos + 1) return null
      }
      if (!isValidIban(trimmed)) return null
      return (alnumIndices[0]..alnumIndices[expected - 1]) to trimmed
    }
    if (isValidIban(compact)) return range to compact
    // Paese fuori tabella: prova a rimuovere eventuali token finali separati da spazio (es. valuta "EUR"/"USD").
    var end = raw.length
    while (end > 15) {
      val sep = raw.lastIndexOfAny(charArrayOf(' ', '\t', '-'), startIndex = end - 1)
      if (sep < 15) break
      val subCompact = raw.substring(0, sep).filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
      if (subCompact.length in 15..34 && isValidIban(subCompact)) {
        return (range.first until (range.first + sep)) to subCompact
      }
      end = sep
    }
    return null
  }

  /** Verifica ISO 13616 (lunghezza paese nota o 15..34) + checksum ISO 7064 Mod-97-10 == 1. */
  internal fun isValidIban(raw: String): Boolean {
    val compact = raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
    if (compact.length !in 15..34) return false
    if (!compact[0].isLetter() || !compact[1].isLetter() || !compact[2].isDigit() || !compact[3].isDigit()) return false
    val country = compact.substring(0, 2)
    val expectedLength = IBAN_LENGTHS[country]
    if (expectedLength != null && compact.length != expectedLength) return false
    val rearranged = compact.substring(4) + compact.substring(0, 4)
    var remainder = 0
    for (ch in rearranged) {
      val value = when {
        ch in '0'..'9' -> ch - '0'
        ch in 'A'..'Z' -> ch - 'A' + 10
        else -> return false
      }
      remainder = if (value >= 10) (remainder * 100 + value) % 97 else (remainder * 10 + value) % 97
    }
    return remainder == 1
  }

  private fun trimTrailingPunctuation(raw: String): String {
    var end = raw.length
    while (end > 0 && raw[end - 1] in ".,;:!?)]}\"'") end--
    return raw.substring(0, end)
  }

  private fun normalizeHttpUrl(raw: String): String? {
    val lower = raw.lowercase(Locale.ROOT)
    val candidate = when {
      lower.startsWith("https://") || lower.startsWith("http://") -> raw
      lower.startsWith("www.") -> "https://$raw"
      else -> return null
    }
    val afterScheme = candidate.substringAfter("://", "")
    val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    if (host.length < 4 || '.' !in host || host.startsWith('.') || host.endsWith('.')) return null
    if (host.any { it.isWhitespace() || it == '@' }) return null
    return candidate
  }
}

/**
 * Ricerca locale nel testo riconosciuto della foto (Fase 5A-2, D-R35-1): ignora maiuscole/minuscole e accenti
 * (`caffè` trova `CAFFE` e viceversa) e restituisce gli intervalli esatti nella stringa originale per evidenziarli.
 */
internal object LiveTextSearch {

  fun findMatches(text: String, query: String): List<IntRange> {
    val normalizedQuery = fold(query).first.trim()
    if (normalizedQuery.isEmpty() || text.isEmpty()) return emptyList()
    val (foldedText, indexMap) = fold(text)
    if (foldedText.isEmpty() || normalizedQuery.length > foldedText.length) return emptyList()
    val out = ArrayList<IntRange>()
    var start = 0
    while (start <= foldedText.length - normalizedQuery.length) {
      val hit = foldedText.indexOf(normalizedQuery, startIndex = start)
      if (hit < 0) break
      val endIdx = hit + normalizedQuery.length - 1
      val origStart = indexMap[hit]
      val origEnd = indexMap[endIdx]
      if (origStart in text.indices && origEnd in origStart until text.length) {
        out += origStart..origEnd
      }
      start = hit + normalizedQuery.length
    }
    return out
  }

  private fun fold(input: String): Pair<String, IntArray> {
    val sb = StringBuilder(input.length)
    val map = ArrayList<Int>(input.length)
    for (i in input.indices) {
      val decomposed = Normalizer.normalize(input[i].toString(), Normalizer.Form.NFD)
      for (ch in decomposed) {
        if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
        sb.append(ch.lowercaseChar())
        map += i
      }
    }
    return sb.toString() to map.toIntArray()
  }
}
