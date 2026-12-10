package dev.pampa.mycloudgallery.theme

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Wave 3 (Cantiere 8): nei pacchetti di `:app` del Cantiere 3C (blocco, tema, impostazioni, account) e in `MainActivity` le icone sono `FluidIcons`
 * (`core-designsystem/icons/corrispondenza-galleria.csv`), mai quelle Material. Gli altri pacchetti di `:app` li controllano i loro cantieri.
 */
class NoMaterialIconsTest {

  private val root = File("src/main/kotlin/dev/pampa/mycloudgallery")

  private val sources: List<File> by lazy {
    PACKAGES.map { File(root, it) }.filter { it.isDirectory }.flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() } +
      listOf(File(root, "MainActivity.kt")).filter { it.isFile }
  }

  @Test
  fun nessunaIconaMaterial_SoloFluidIcons() {
    assertWithMessage("sorgenti di :app non trovati da ${File(".").absolutePath}").that(sources).isNotEmpty()
    val pattern = Regex("""\bimport androidx\.compose\.material\.icons\b|(?<![A-Za-z])Icons\.(Rounded|Filled|Outlined|Sharp|TwoTone|AutoMirrored|Default)\b""")
    val found = sources.flatMap { file ->
      file.readLines().mapIndexedNotNull { index, line ->
        val code = line.substringBefore("//")
        if (!code.trimStart().startsWith("*") && pattern.containsMatchIn(code)) "${file.name}:${index + 1}: ${line.trim()}" else null
      }
    }
    assertWithMessage("Icone Material nel codice di produzione (usa FluidIcons):\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  private companion object {
    val PACKAGES = listOf("lock", "theme", "settings", "account")
  }
}
