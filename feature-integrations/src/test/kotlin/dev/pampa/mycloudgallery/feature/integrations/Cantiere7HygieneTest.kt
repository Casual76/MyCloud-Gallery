package dev.pampa.mycloudgallery.feature.integrations

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * Cantiere 7 (Wave 2D): le stesse regole di igiene del selettore e del provider (`IntegrationHygieneTest`) per i due pacchetti nuovi, il nucleo condiviso
 * (`query/`) e i flussi rapidi (`quick/`: appunti, salvataggio sul telefono, invio rapido): nessun log (le query, i titoli degli album, i nomi delle app scelte
 * e dei file non hanno modo di arrivarci), nessun colore a mano, nessuna frase nel codice, eccezioni a frase fissa, mai i nascosti per nome ne' le richieste
 * di sistema che scrivono sul telefono, e nessun componente o `<queries>` nuovo nel manifest.
 */
class Cantiere7HygieneTest {

  private val base = "src/main/kotlin/dev/pampa/mycloudgallery/feature/integrations"
  private val roots = listOf("$base/query", "$base/quick")

  private fun sources(): List<File> = roots.flatMap { root ->
    File(root).also { check(it.isDirectory) { "Non trovo i sorgenti: $root" } }.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
  }

  /** Toglie i commenti (anche annidati) lasciando intatte le stringhe: un controllo sul codice non deve scattare per cio' che i commenti dicono. */
  private fun stripComments(source: String): String {
    val out = StringBuilder(source.length)
    val newline = 10.toChar()
    val backslash = 92.toChar()
    val quote = 34.toChar()
    val apostrophe = 39.toChar()
    var i = 0
    var depth = 0
    var inString = false
    var inChar = false
    while (i < source.length) {
      val c = source[i]
      val next = if (i + 1 < source.length) source[i + 1] else ' '
      when {
        depth > 0 -> when {
          c == '/' && next == '*' -> { depth++; i += 2 }
          c == '*' && next == '/' -> { depth--; i += 2 }
          else -> { if (c == newline) out.append(c); i++ }
        }
        inString -> {
          out.append(c)
          if (c == backslash && i + 1 < source.length) { out.append(next); i += 2 } else { if (c == quote) inString = false; i++ }
        }
        inChar -> {
          out.append(c)
          if (c == backslash && i + 1 < source.length) { out.append(next); i += 2 } else { if (c == apostrophe) inChar = false; i++ }
        }
        c == '/' && next == '*' -> { depth = 1; i += 2 }
        c == '/' && next == '/' -> { while (i < source.length && source[i] != newline) i++ }
        c == quote -> { inString = true; out.append(c); i++ }
        c == apostrophe -> { inChar = true; out.append(c); i++ }
        else -> { out.append(c); i++ }
      }
    }
    return out.toString()
  }

  private fun violations(pattern: Regex, why: String): List<String> = sources().flatMap { file ->
    stripComments(file.readText()).lineSequence().withIndex().filter { pattern.containsMatchIn(it.value) }
      .map { "${file.name}:${it.index + 1}: $why" }.toList()
  }

  @Test
  fun nessunLogNeStampa() {
    val logging = Regex("""\bLog\s*\.\s*[a-z]\w*\s*\(|\bGalleryLog\b|\bprintln\s*\(|\bSystem\s*\.\s*(out|err)\b|\bprintStackTrace\b|\bTimber\b""")
    assertThat(violations(logging, "log o stampa")).isEmpty()
  }

  @Test
  fun nessunColoreScrittoAManoENessunaFraseNelCodice() {
    val colors = Regex("""\bColor\s*\(\s*0x|\bColor\s*\.\s*(Red|Green|Blue|White|Black|Gray|Grey|Yellow|Cyan|Magenta|Transparent|parseColor)\b|"#[0-9a-fA-F]{3,8}"|\bargb\s*\(""")
    assertThat(violations(colors, "colore scritto a mano")).isEmpty()
    val literal = Regex("""\b(text|contentDescription|title|subtitle|label|summary)\s*=\s*"[^"$]*[A-Za-z]{3,}""")
    assertThat(violations(literal, "frase scritta nel codice")).isEmpty()
    assertThat(File("src/main/res/values/strings_integrations_cantiere7.xml").isFile).isTrue()
  }

  @Test
  fun iMessaggiDelleEccezioniSonoFrasiFisseSenzaDati() {
    val templated = Regex("""(IOException|FileNotFoundException|SecurityException|IllegalStateException|IllegalArgumentException|CancellationException)\s*\(\s*"[^"]*\$""")
    assertThat(violations(templated, "dato nel messaggio di un'eccezione")).isEmpty()
    val concatenated = Regex("""(IOException|FileNotFoundException|SecurityException|CancellationException)\s*\([^)]*\+""")
    assertThat(violations(concatenated, "dato concatenato in un'eccezione")).isEmpty()
  }

  @Test
  fun iToStringNonMostranoDati() {
    val leaking = Regex("""override fun toString\(\)[^=]*=\s*"[^"]*\$\{?(label|title|text|query|displayName|name|packageName|className|uri|key)\b""")
    assertThat(violations(leaking, "toString con un dato dell'utente")).isEmpty()
  }

  @Test
  fun maiINascostiPerNomeNeLeRichiesteDiSistemaCheScrivono() {
    val forbidden = Regex("""\b(HiddenLibrary|hiddenRows|HiddenAccessGate|PhoneMediaRewriter|createWriteRequest|createDeleteRequest|createTrashRequest|MANAGE_MEDIA|MANAGE_EXTERNAL_STORAGE)\b""")
    assertThat(violations(forbidden, "tocca i nascosti o scrive sul telefono fuori da IS_PENDING")).isEmpty()
  }

  @Test
  fun nessunComponenteNeQueriesNuoviNelManifest() {
    val manifest = File("src/main/AndroidManifest.xml").readText().replace(Regex("""<!--[\s\S]*?-->"""), "")
    assertThat(Regex("""<queries\b""").containsMatchIn(manifest)).isFalse()
    assertThat(Regex("""<receiver\b|<service\b|<activity-alias\b""").containsMatchIn(manifest)).isFalse()
    assertThat(Regex("""<activity\b""").findAll(manifest).count()).isEqualTo(2)
    assertThat(Regex("""<provider\b""").findAll(manifest).count()).isEqualTo(3)
  }
}
