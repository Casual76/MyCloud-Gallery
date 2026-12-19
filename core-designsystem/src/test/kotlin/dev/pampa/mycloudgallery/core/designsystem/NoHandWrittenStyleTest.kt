package dev.pampa.mycloudgallery.core.designsystem

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * La regola 1 del design system, verificata sul codice: **nessun colore, raggio o dimensione di testo
 * scritto a mano** nei file della galleria. Cerca nei sorgenti di `src/main` e fallisce con la lista
 * delle righe, cosi' un'eccezione non puo' entrare di nascosto.
 *
 * Le eccezioni sono poche, dichiarate qui e motivate nel file che le contiene:
 *  - `GalleryTheme.kt`: i colori del marchio Ametista *sono* la definizione del marchio;
 *  - `GalleryTokens.kt`: la coppia "sopra una foto" (`Color.White` sullo scrim);
 *  - `FluidIconsOutline.kt` e `FluidIconsFilled.kt` (in `icon/fluid/` e, dalla Wave 3, in `icons/`): generati da
 *    `engine/tools/icons/gen_fluid_icons.py --app` (`SolidColor(Color.Black)` e' la maschera tintabile di `ImageVector`, mai un colore UI);
 *  - `GalleryMotion.kt` e `ComponentCatalog.kt`: le `tween` delle specifiche di movimento, con gli easing di `FluidMotion` (come fa
 *    l'engine in `RouteMotion`). In `GalleryMotion.kt` ce ne sono due, dei tasti che arrivano col vetro della capsula, con durate loro (`GalleryMotionSpringsTest`).
 */
class NoHandWrittenStyleTest {

  private val root = File("src/main/kotlin/dev/pampa/mycloudgallery/core/designsystem")

  private val sources: List<File> by lazy {
    root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
  }

  private fun rel(file: File): String = file.relativeTo(root).invariantSeparatorsPath

  private fun violations(pattern: Regex, allowedPaths: Set<String> = emptySet()): List<String> =
    sources
      .filter { rel(it) !in allowedPaths }
      .flatMap { file ->
        file.readLines().mapIndexedNotNull { index, line ->
          val code = line.substringBefore("//")
          val isDoc = code.trimStart().startsWith("*") || code.trimStart().startsWith("/**")
          if (!isDoc && pattern.containsMatchIn(code)) "${rel(file)}:${index + 1}: ${line.trim()}" else null
        }
      }

  @Test
  fun sorgentiTrovati() {
    assertWithMessage("src/main/kotlin non trovato dalla cartella ${File(".").absolutePath}")
      .that(sources)
      .isNotEmpty()
  }

  @Test
  fun nessunColoreEsadecimaleFuoriDalMarchio() {
    val found = violations(Regex("""Color\(\s*0x"""), allowedPaths = setOf("theme/GalleryTheme.kt"))
    assertWithMessage("Colori scritti a mano:\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun nessunColoreNominatoFuoriDallaCoppiaSopraUnaFoto() {
    val found = violations(
      Regex("""Color\.(White|Black|Red|Green|Blue|Gray|Yellow|Cyan|Magenta|DarkGray|LightGray)\b"""),
      allowedPaths = setOf(
        "theme/GalleryTokens.kt",
        "icon/fluid/FluidIconsOutline.kt",
        "icon/fluid/FluidIconsFilled.kt",
        // Wave 3 (Cantiere 8): le icone della galleria generate da `core-designsystem/icons/icone-galleria.txt`.
        "icons/FluidIconsOutline.kt",
        "icons/FluidIconsFilled.kt",
      ),
    )
    assertWithMessage("Colori nominati a mano:\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun nessunRaggioCircolare() {
    val found = violations(Regex("""\b(RoundedCornerShape|CircleShape|CutCornerShape)\b"""))
    assertWithMessage("Angoli circolari (usa ContinuousCornerShape / FluidRadius):\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  @Test
  fun nessunaDimensioneDiTestoLetterale() {
    val found = violations(Regex("""\b\d+(\.\d+)?\.sp\b|\bfontSize\s*="""))
    assertWithMessage("Dimensioni di testo scritte a mano (usa MaterialTheme.typography):\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  /**
   * Wave 3 (Cantiere 8, «Salto grafico»): le icone sono `FluidIcons` (Material Symbols Rounded, peso 500), quelle dell'engine e quelle generate
   * in `icons/` (`core-designsystem/icons/corrispondenza-galleria.csv`). Nessuna icona Material nel codice di produzione del design system: ne'
   * gli import di `androidx.compose.material.icons` ne' `Icons.Rounded.*`, `Icons.Filled.*`, `Icons.AutoMirrored.*`, `Icons.Outlined.*`,
   * `Icons.Default.*`.
   */
  @Test
  fun nessunaIconaMaterial() {
    val found = violations(MaterialIcons)
    assertWithMessage("Icone Material (usa FluidIcons, corrispondenza-galleria.csv):\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun laRegolaDelleIconeMaterialLeRiconosce() {
    // La regola trova gli usi e gli import, non `FluidIcons.Filled.X` ne' le icone generate.
    assertThat(MaterialIcons.containsMatchIn("icon = Icons.Rounded.Favorite")).isTrue()
    assertThat(MaterialIcons.containsMatchIn("Icons.AutoMirrored.Rounded.ArrowBack")).isTrue()
    assertThat(MaterialIcons.containsMatchIn("import androidx.compose.material.icons.rounded.Close")).isTrue()
    assertThat(MaterialIcons.containsMatchIn("icon = FluidIcons.Filled.Favorite")).isFalse()
    assertThat(MaterialIcons.containsMatchIn("import dev.pampa.mycloudgallery.core.designsystem.icons.Chat")).isFalse()
  }

  @Test
  fun nessunaTweenFuoriDallaSpecificaDelMovimento() {
    val found = violations(Regex("""\btween\s*[<(]"""), allowedPaths = setOf("motion/GalleryMotion.kt"))
    assertWithMessage("tween scritte a mano (usa FluidMotion):\n" + found.joinToString("\n")).that(found).isEmpty()
  }
}

/** Wave 3: un'icona Material (un uso o un import), mai `FluidIcons`. */
private val MaterialIcons = Regex("""\bandroidx\.compose\.material\.icons\b|(?<![\w.])Icons\.(AutoMirrored\.)?(Rounded|Filled|Outlined|Default|Sharp|TwoTone)\b""")
