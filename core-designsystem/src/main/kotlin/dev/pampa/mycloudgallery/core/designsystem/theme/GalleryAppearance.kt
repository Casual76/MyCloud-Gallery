package dev.pampa.mycloudgallery.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.antigravity.fluidengine.foundation.EngineSettings
import kotlinx.coroutines.flow.Flow

// Revisione della Wave 3 (M1): l'aspetto scelto in Impostazioni › Aspetto (tema, «Nero assoluto», accento, vetro, aptica; con Pampa Store il tema comune)
// vale **dappertutto**, non solo nella `MainActivity`: anche nel selettore aperto da un'altra app (`PickerActivity`), nella ricezione delle condivisioni
// (`ShareReceiverActivity`) e nel widget. La porta sta qui, nel modulo che dipinge il tema, cosi' la leggono tutti senza dipendere dalle Impostazioni:
// `feature-settings` la lega con Hilt (`AppearanceSettings` la estende), `feature-integrations` la riceve da Hilt, `:app` la passa al widget.

/** L'aspetto dell'app, per chi dipinge con il tema della galleria. */
interface GalleryAppearance {

  /** Cosa dipinge il tema adesso: gia' quello giusto al primo fotogramma (la copia salvata), cosi' il tema non lampeggia su quello di serie. */
  val current: EngineSettings

  /** I cambi dell'aspetto (il primo valore e' quello di adesso). */
  val changes: Flow<EngineSettings>

  /** Rilegge il tema comune di Pampa Store, in sottofondo (a ogni ritorno in primo piano). Senza Store non fa niente di visibile. */
  fun refreshShared()
}

/**
 * Il tema della galleria con l'aspetto scelto: `MyCloudGalleryTheme(settings = …)` dal primo fotogramma, che segue i cambi e a ogni ritorno in primo piano
 * chiede di rileggere il tema comune. Senza [appearance] (un processo senza le Impostazioni, le prove) e' il tema di serie, come prima.
 */
@Composable
fun GalleryAppearanceTheme(appearance: GalleryAppearance?, content: @Composable () -> Unit) {
  if (appearance == null) {
    MyCloudGalleryTheme(content = content)
    return
  }
  val changes = remember(appearance) { appearance.changes }
  val settings by changes.collectAsState(initial = appearance.current)
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner, appearance) {
    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) appearance.refreshShared() }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  MyCloudGalleryTheme(settings = settings, content = content)
}
