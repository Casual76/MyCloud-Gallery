package dev.pampa.mycloudgallery.feature.integrations.theme

import android.content.Context
import androidx.annotation.VisibleForTesting
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryAppearance

// Revisione della Wave 3 (M1): il selettore aperto da un'altra app (`PickerActivity`) e la ricezione delle condivisioni (`ShareReceiverActivity`) dipingono
// con l'aspetto scelto in Impostazioni › Aspetto (tema, «Nero assoluto», accento, vetro; con Pampa Store il tema comune), come la `MainActivity`. La porta
// ([GalleryAppearance], `core-designsystem`) la da' Hilt: la lega `feature-settings` (lo stesso archivio della pagina Aspetto, uno per processo).

/** L'aspetto dal grafo Hilt del processo. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface IntegrationsAppearanceEntryPoint {
  fun galleryAppearance(): GalleryAppearance
}

/** L'aspetto per le activity d'ingresso. */
object IntegrationsAppearance {

  /** Solo per le prove: l'aspetto da usare al posto di quello di Hilt (le prove girano con un'`Application` senza Hilt). */
  @VisibleForTesting
  @Volatile
  var forTests: GalleryAppearance? = null

  /** L'aspetto del processo; null (il tema di serie, come prima) se il grafo Hilt non c'e' o non risponde: l'activity si apre lo stesso. */
  fun of(context: Context): GalleryAppearance? = forTests ?: try {
    EntryPointAccessors.fromApplication(context.applicationContext, IntegrationsAppearanceEntryPoint::class.java).galleryAppearance()
  } catch (_: RuntimeException) {
    null
  }
}
