package dev.pampa.mycloudgallery.feature.settings.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidAppearanceStrings
import dev.antigravity.fluidengine.ui.fluid.FluidGlassPreference
import dev.antigravity.fluidengine.ui.fluid.FluidHeroMotif
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.fluidAppearanceSection
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAccent
import dev.pampa.mycloudgallery.feature.settings.R
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/**
 * Impostazioni › Aspetto (Fase 6A, D-R35-4; Cantiere 8, punto 4): la sezione dell'engine (`fluidAppearanceSection`) con il tema (Sistema, Chiaro,
 * Scuro), **«Nero assoluto»** per gli schermi OLED (spento, ma presente, col tema chiaro), l'accento (l'Ametista e i preset della galleria, gli stessi
 * di `MyCloudGalleryTheme`), l'aptica e il **cursore del vetro** (da trasparente al vetro di serie: sui telefoni meno potenti un vetro piu' trasparente
 * e' anche piu' leggero). Con Pampa Store sotto le voci compare «Da Pampa Store» o «Solo in quest'app», e in fondo «Torna a seguire Pampa Store»
 * (F8.78); senza Store ([AppearanceState.origin] `null`) e' la sezione di sempre.
 *
 * Le parole sono quelle italiane dell'engine (D-R35-7: l'app e' solo in italiano), anche su un telefono in un'altra lingua: le risorse dell'engine
 * ripiegano sull'inglese, quindi qui si passano dal codice.
 */
@Composable
fun AppearanceScreen(
  state: AppearanceState,
  onBack: () -> Unit,
  onChange: (EngineSettings) -> Unit,
  onFollowShared: () -> Unit,
) {
  val footnote = stringResource(R.string.appearance_footnote)
  FluidScreen(
    title = stringResource(R.string.appearance_title),
    onBack = onBack,
    // Il canvas ambientale: i gruppi della sezione sono di vetro, e il cursore si vede mentre lo si muove.
    ambient = FluidAmbient(tone = FluidHeroTone.Primary, motif = FluidHeroMotif.Glow),
  ) {
    fluidAppearanceSection(
      settings = state.shown,
      onSettingsChange = onChange,
      brand = GalleryAccent.Amethyst,
      // Il marchio e' gia' il primo pallino: qui solo gli altri (con `presets` l'Ametista compariva due volte).
      presets = GalleryAccent.pickerPresets,
      strings = AppearanceWords,
      glass = true,
      title = null,
      glassPreference = state.shown.glassPreference ?: FluidGlassPreference.Default,
      onGlassPreferenceChange = { value -> onChange(state.shown.copy(glassPreference = value)) },
      shared = state.origin,
      onFollowShared = onFollowShared,
      footnote = footnote,
    )
  }
}

/** Le parole della sezione dell'engine, fisse in italiano (D-R35-7). */
internal val AppearanceWords: FluidAppearanceStrings = FluidAppearanceStrings.of(FluidLanguage.Italian)

@Composable
internal fun AppearanceRoute(onBack: () -> Unit) {
  val viewModel: AppearanceViewModel = hiltViewModel()
  val state by viewModel.state.collectAsStateWithLifecycle()
  AppearanceScreen(state = state, onBack = onBack, onChange = viewModel::change, onFollowShared = viewModel::followShared)
}

/** La pagina Aspetto sopra l'unico archivio del processo ([AppearanceSettings], lo stesso che legge il tema alla radice). */
@HiltViewModel
class AppearanceViewModel @Inject constructor(private val settings: AppearanceSettings) : ViewModel() {

  val state: StateFlow<AppearanceState> = settings.state

  fun change(next: EngineSettings) = settings.change(next)

  fun followShared() = settings.followShared()
}
