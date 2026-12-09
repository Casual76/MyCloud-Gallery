package dev.pampa.mycloudgallery.integrations

import android.graphics.Bitmap
import android.os.CancellationSignal
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentThumbnailSource
import dev.pampa.mycloudgallery.feature.integrations.quick.LocalCopyLinker
import dev.pampa.mycloudgallery.feature.integrations.quick.PhoneCopies
import dev.pampa.mycloudgallery.nas.CatalogCopyLinker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

// Cantiere 7 (Wave 2D): le TRADUZIONI di `:app` per le miniature del provider dei documenti e per "Rendi disponibile sul telefono". Le decisioni (vista,
// nascosti, cancello, niente doppioni) sono in feature-integrations; qui solo come si arriva alla pipeline delle miniature e al catalogo.

/**
 * Le miniature del provider dei documenti **solo dalla cache locale**: la pipeline delle miniature con il contesto "non visibile" ([ThumbContext.Ahead]),
 * cosi' per un media solo sul NAS vale la miniatura preparata (replica) o quella provvisoria, e **mai** la lettura dell'originale dal NAS (che la sorgente fa
 * solo per cio' che l'utente sta guardando nella Libreria). Un media del telefono: la miniatura del MediaStore. Annullabile con la coroutine.
 */
class AppDocumentThumbnails(private val source: ThumbnailSource) : DocumentThumbnailSource {
  override suspend fun bitmap(ref: MediaRef, sizePx: Int): Bitmap? {
    val signal = CancellationSignal()
    val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
    return try {
      (source.loadResult(ref, sizePx, signal, ThumbContext.Ahead) as? ThumbResult.Loaded)?.bitmap
    } catch (e: CancellationException) {
      signal.cancel()
      throw e
    } finally {
      handle?.dispose()
    }
  }
}

/** Il collegamento della copia salvata sul telefono al media del NAS (lo stesso di "Scarica sul telefono": niente doppioni nella Libreria). */
class AppLocalCopyLinker(catalog: suspend () -> MediaCatalog?) : LocalCopyLinker {
  private val linker = CatalogCopyLinker(catalog)

  override suspend fun link(id: MediaId, ref: MediaRef.Nas, copy: dev.pampa.mycloudgallery.core.mediastore.contract.PendingCopy) = linker.link(ref, copy)
}

/** Quali media hanno gia' una copia sul telefono secondo il catalogo. Un catalogo che non risponde: nessuno (il salvataggio controlla anche la cella). */
class AppPhoneCopies(private val catalog: suspend () -> MediaCatalog?) : PhoneCopies {
  override suspend fun onPhone(ids: Collection<MediaId>): Set<MediaId> = try {
    catalog()?.phoneRefs(ids)?.keys.orEmpty()
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    emptySet()
  }
}
