package dev.pampa.mycloudgallery.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryAccessibilityDataSensitive
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryAccessibilityPrefs
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryAccessibilityScope
import dev.pampa.mycloudgallery.core.designsystem.a11y.rememberGalleryAccessibilityPrefs
import dev.antigravity.fluidengine.ui.fluid.FluidLabels
import dev.antigravity.fluidengine.ui.fluid.FluidMotionPolicyProvider
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLabels
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLanguage
import dev.antigravity.fluidengine.ui.theme.AccentPoles
import dev.antigravity.fluidengine.ui.theme.AccentPreset
import dev.antigravity.fluidengine.ui.theme.FluidTheme
import dev.antigravity.fluidengine.ui.theme.fluidAccentPresetsOf

/**
 * Il marchio della galleria.
 *
 * **Ametista** e' il colore dell'app (#9966CC in chiaro, #B88CE8 in scuro). Un viola vive vicino
 * all'indaco che l'engine usa come ancora del secondario, e senza i poli i tre ruoli (primario,
 * secondario, terziario) collasserebbero in tre sfumature dello stesso viola: per questo l'Ametista
 * porta i suoi poli, uno verso il blu e uno verso il rosa, con la stessa taratura verificata dal
 * test `violetBrandWithPoles` dell'engine.
 */
object GalleryAccent {

  /** Il nome con cui l'Ametista si salva nelle impostazioni. */
  const val AMETHYST_NAME: String = "amethyst"

  val Amethyst: AccentPreset = AccentPreset(
    name = AMETHYST_NAME,
    label = "Ametista",
    light = Color(0xFF9966CC),
    dark = Color(0xFFB88CE8),
    poles = AccentPoles(
      secondaryLight = Color(0xFF007AFF),
      secondaryDark = Color(0xFF0A84FF),
      tertiaryLight = Color(0xFFFF2D55),
      tertiaryDark = Color(0xFFFF375F),
      secondaryBlend = 0.45f,
      tertiaryBlend = 0.40f,
    ),
  )

  /**
   * I preset fra cui l'utente potra' scegliere: l'Ametista per prima (e' anche quella a cui ripiega
   * un nome sconosciuto), poi i preset Fluid con etichette italiane (D-R35-7: app solo italiano).
   */
  val presets: List<AccentPreset> = listOf(Amethyst) + fluidAccentPresetsOf(FluidLanguage.Italian)

  /**
   * I pallini del selettore dell'accento (Impostazioni › Aspetto) oltre a quello del marchio: solo i preset Fluid. Il selettore dell'engine mette il
   * marchio (l'Ametista) sempre per primo e toglie dai preset solo i doppioni di Iris; con [presets] l'Ametista compariva due volte, una spuntata e
   * l'altra no (collaudo Fase 7 sull'emulatore). Un "amethyst" salvato come preset si legge comunque come il marchio: fuori da questa lista
   * l'engine ripiega sul marchio, e il tema (che usa [presets]) da' gli stessi colori.
   */
  val pickerPresets: List<AccentPreset> = presets.filterNot { it.name == AMETHYST_NAME }
}

/**
 * Il tema di MyCloud Gallery.
 *
 * Il default (`EngineSettings()`) e' l'Ametista che segue il tema del sistema. Le altre modalita'
 * sono tutte nel parametro [settings], senza altro codice:
 *  - **Material You**: `EngineSettings(accentMode = AccentMode.DYNAMIC)` (dal sistema, Android 12+;
 *    sotto ripiega sull'Ametista);
 *  - **un preset Fluid**: `EngineSettings(accentMode = AccentMode.CUSTOM_PRESET, customAccentName = "ocean")`;
 *  - chiaro, scuro o AMOLED: `themeMode`.
 *
 * La schermata delle impostazioni che li fa scegliere all'utente, e il salvataggio, arrivano dopo.
 */
/** Le impostazioni correnti dell'aspetto Fluid (tema, OLED, accento, vetro), leggibili dalla vetrina widget e dalle schermate. */
val LocalGalleryEngineSettings = compositionLocalOf { EngineSettings() }

@Composable
fun MyCloudGalleryTheme(
  settings: EngineSettings = EngineSettings(),
  // Fase 10 P8 (D26): "piu' contrasto" e "meno trasparenza" del sistema. Di norma si leggono dal sistema e si aggiornano da
  // sole; i test e gli screenshot le passano. Con "piu' contrasto" lo schema e' a contrasto alto, e con una delle due il
  // vetro della galleria diventa una superficie piena (`galleryGlass`).
  accessibility: GalleryAccessibilityPrefs = rememberGalleryAccessibilityPrefs(),
  // Fase 10 P8 (D24, E-AC10): la finestra si marca "dati sensibili per l'accessibilita'" (Android 14+): la leggono solo gli strumenti
  // veri (TalkBack, Switch Access, Voice Access), non un servizio di accessibilita' qualunque. Si spegne solo nelle anteprime.
  protectAccessibilityData: Boolean = true,
  content: @Composable () -> Unit,
) {
  GalleryAccessibilityDataSensitive(enabled = protectAccessibilityData)
  FluidTheme(
    settings = settings,
    brand = GalleryAccent.Amethyst,
    presets = GalleryAccent.presets,
  ) {
    // D-R35-7 (Fase 0): l'app e' in italiano e basta (`localeFilters += ['it']`): fissiamo lingua e parole
    // dell'engine in italiano alla radice cosi' i componenti Fluid restano italiani anche su telefoni con lingua diversa.
    CompositionLocalProvider(
      LocalFluidLanguage provides FluidLanguage.Italian,
      LocalFluidLabels provides FluidLabels.of(FluidLanguage.Italian),
      LocalGalleryEngineSettings provides settings,
    ) {
      // SOL-2 (review generale): "Rimuovi animazioni" del sistema (scala delle animazioni a zero) deve arrivare a chi guarda `LocalFluidMotionPolicy`: il viewer (le foto in
      // movimento non partono, il pannello delle info scatta) e i componenti dell'engine. `FluidTheme` non lo installa da solo: prima il valore restava quello di serie
      // (`durationScale = 1f`) e `reducedMotion` non era mai vero. Si legge la scala dal contesto della composizione (come Compose per le sue animazioni).
      FluidMotionPolicyProvider {
        GalleryAccessibilityScope(prefs = accessibility, content = content)
      }
    }
  }
}
