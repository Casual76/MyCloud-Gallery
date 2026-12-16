package dev.pampa.mycloudgallery.feature.settings

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * La regola 1 del design system, verificata sul codice di `:feature-settings`: **nessun colore, raggio, dimensione
 * di testo o movimento scritto a mano** nelle schermate. Come `NoHandWrittenStyleTest` di `:core-designsystem`,
 * in piu' per le Impostazioni: nessun `dp` letterale fuori da `SettingsDimens.kt` (l'unico file delle misure) e
 * nessuna dissolvenza fra pagine.
 *
 * Cerca nei sorgenti di `src/main` e fallisce con la lista delle righe, cosi' un'eccezione non entra di nascosto.
 */
class NoHandWrittenStyleTest {

  private val root = File("src/main/kotlin")

  private val sources: List<File> by lazy {
    root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
  }

  private fun violations(pattern: Regex, allowedFiles: Set<String> = emptySet()): List<String> =
    sources
      .filter { it.name !in allowedFiles }
      .flatMap { file ->
        file.readLines().mapIndexedNotNull { index, line ->
          val code = line.substringBefore("//")
          val trimmed = code.trimStart()
          val isDoc = trimmed.startsWith("*") || trimmed.startsWith("/**")
          if (!isDoc && pattern.containsMatchIn(code)) "${file.name}:${index + 1}: ${line.trim()}" else null
        }
      }

  @Test
  fun sorgentiTrovati() {
    assertWithMessage("src/main/kotlin non trovato dalla cartella ${File(".").absolutePath}")
      .that(sources)
      .isNotEmpty()
  }

  @Test
  fun nessunColoreEsadecimale() {
    val found = violations(Regex("""Color\(\s*0x"""))
    assertWithMessage("Colori scritti a mano:\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun nessunColoreNominato() {
    val found = violations(Regex("""Color\.(White|Black|Red|Green|Blue|Gray|Yellow|Cyan|Magenta|DarkGray|LightGray|Transparent)\b"""))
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

  @Test
  fun nessunDpLetteraleFuoriDaSettingsDimens() {
    val found = violations(Regex("""\b\d+(\.\d+)?\.dp\b"""), allowedFiles = setOf("SettingsDimens.kt"))
    assertWithMessage("Misure scritte a mano (stanno in SettingsDimens, o vengono da GalleryDimens / FluidScreenDefaults):\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  @Test
  fun nessunMovimentoScrittoAMano() {
    val found = violations(Regex("""\b(tween|spring|keyframes|fadeIn|fadeOut|crossfade|Crossfade)\s*[<(]"""))
    assertWithMessage("Movimento scritto a mano (usa FluidMotion; una pagina in arrivo non sfuma mai):\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  @Test
  fun nessunaDipendenzaDaUnAltroFeature() {
    val found = violations(Regex("""import dev\.pampa\.mycloudgallery\.feature\.(onboarding|diagnostics)\b"""))
    assertWithMessage("I feature non si conoscono: le uscite sono callback di :app:\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  @Test
  fun nessunLogCheScriveDatiPersonali() {
    // Log solo con GalleryLog e mai con utente, password, IP: nessun android.util.Log, nessun println.
    val found = violations(Regex("""\bandroid\.util\.Log\b|\bLog\.[vdiwe]\(|\bprintln\("""))
    assertWithMessage("Log non ammessi (usa GalleryLog senza dati personali):\n" + found.joinToString("\n"))
      .that(found)
      .isEmpty()
  }

  @Test
  fun nessunaIconaMaterial_SoloFluidIcons() {
    // Wave 3 (Cantiere 8): tutte le icone sono FluidIcons (core-designsystem/icons/corrispondenza-galleria.csv), mai quelle Material.
    val found = violations(Regex("""\bimport androidx\.compose\.material\.icons\b|(?<![A-Za-z])Icons\.(Rounded|Filled|Outlined|Sharp|TwoTone|AutoMirrored|Default)\b"""))
    assertWithMessage("Icone Material nel codice di produzione (usa FluidIcons):\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun nessunMotivoDellEroeDeprecato_SoloFluidAmbientConIlTono() {
    // Wave B (R38): `FluidHeroMotif` e' deprecato dal 4.0 R5 C9 e ignorato da FluidHero, FluidHeroBand e FluidAmbient: il fondale si sceglie col tono
    // (`FluidAmbient(tone = ...)`). Un motivo passato a mano non disegna niente e torna a far credere che lo faccia.
    val found = violations(Regex("""\bFluidHeroMotif\b|\bmotif\s*=|\bshowMotif\s*="""))
    assertWithMessage("Motivi dell'eroe deprecati (usa FluidAmbient(tone = ...)):\n" + found.joinToString("\n")).that(found).isEmpty()
  }

  @Test
  fun lePagineEroeDiNavigazioneHannoIGruppiDiVetro() {
    // Wave B (R38): sulle pagine con il fondale ambientale i gruppi sono pannelli di vetro (`FluidListGroup(glass = true)`: senza fondale tornano opachi).
    val pages = listOf("SettingsScreen.kt", "SecurityScreen.kt", "NetworkScreen.kt", "DevicesScreen.kt", "FamilyScreen.kt")
    for (name in pages) {
      val file = sources.single { it.name == name }
      val text = file.readText()
      assertWithMessage("$name: fondale ambientale").that(text).contains("ambient = FluidAmbient(")
      assertWithMessage("$name: gruppi senza vetro").that(Regex("""FluidListGroup\s*\{""").containsMatchIn(text)).isFalse()
      assertWithMessage("$name: gruppi di vetro").that(text).contains("FluidListGroup(glass = true)")
    }
  }
}
