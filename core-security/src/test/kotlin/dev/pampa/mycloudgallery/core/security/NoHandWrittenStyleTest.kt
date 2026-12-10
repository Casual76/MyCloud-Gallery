package dev.pampa.mycloudgallery.core.security

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Le regole di stile sul codice di `:core-security` (Wave 3, Cantiere 8; Fase 6D). Il modulo non disegna schermate: l'unico pezzo visibile e' l'aspetto
 * della porta chiusa (`lock/LockedLook.kt`, sopra `FluidLockedContent` dell'engine), che non scrive colori, raggi o testi a mano e non usa icone Material.
 */
class NoHandWrittenStyleTest {

  private val sources: List<File> = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

  private fun violations(pattern: Regex): List<String> =
    sources.flatMap { file ->
      file.readLines().mapIndexedNotNull { index, line ->
        val code = line.substringBefore("//")
        val trimmed = code.trimStart()
        if (!trimmed.startsWith("*") && pattern.containsMatchIn(code)) "${file.name}:${index + 1}: ${line.trim()}" else null
      }
    }

  @Test
  fun sorgentiTrovati() {
    assertWithMessage("src/main/kotlin non trovato dalla cartella ${File(".").absolutePath}").that(sources).isNotEmpty()
  }

  @Test
  fun nessunaIconaMaterial_SoloFluidIcons() {
    // Wave 3 (Cantiere 8): tutte le icone sono FluidIcons (core-designsystem/icons/corrispondenza-galleria.csv), mai quelle Material.
    val found = violations(Regex("""\bimport androidx\.compose\.material\.icons\b|(?<![A-Za-z])Icons\.(Rounded|Filled|Outlined|Sharp|TwoTone|AutoMirrored|Default)\b"""))
    assertWithMessage("Icone Material nel codice di produzione (usa FluidIcons):\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun nessunoStileScrittoAMano() {
    val found = violations(
      Regex("""Color\(\s*0x|Color\.(White|Black|Red|Green|Blue|Gray)\b|\b(RoundedCornerShape|CircleShape|CutCornerShape)\b|\b\d+(\.\d+)?\.sp\b|\bfontSize\s*="""),
    )
    assertWithMessage("Colori, angoli o testi scritti a mano:\n" + found.joinToString("\n")).that(found).isEmpty()
  }
}
