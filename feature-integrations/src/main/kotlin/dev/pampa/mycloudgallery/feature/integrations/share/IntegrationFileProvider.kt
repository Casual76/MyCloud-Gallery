package dev.pampa.mycloudgallery.feature.integrations.share

import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider

/**
 * Cancello in-process per gli URI consegnati da `GalleryAiToolHostProvider` (`cacheDir/ai-bridge/`).
 * **Fail-closed di default**: senza cancello installato, nessun file sotto `ai-bridge/` puo' essere letto o interrogato.
 */
fun interface AiBridgeUriGate {
  fun allow(uri: Uri): Boolean
}

/**
 * Il `FileProvider` delle integrazioni (Fase 5B, D25, D26, C17; docs/fase5-progetto.md §2.7): serve solo `cacheDir/share/`, `cacheDir/edit/`
 * e, dalla Fase 5B R35, `cacheDir/ai-bridge/` (`res/xml/integration_file_paths.xml`). Non e' esportato e ogni permesso lo da' l'app uno per uno
 * (`FLAG_GRANT_READ_URI_PERMISSION` e `ClipData` sempre, Android 17 e 18) e lo revoca dopo l'uso.
 *
 * Per gli URI sotto `ai-bridge/` (le foto JPEG senza EXIF consegnate a PampAI da `guarda_foto`), il provider verifica [aiBridgeGate]
 * **al momento dell'accesso** (`openFile`, `query`, `getType`): anche se una revoca o AppLock scattano esattamente durante
 * `AiToolHostProvider.export()`, nessun chiamante puo' mai leggere o interrogare un URI di una sessione revocata o bloccata; al rifiuto
 * il grant viene revocato subito e [onAiBridgeDenied] elimina l'eventuale file orfano.
 */
class IntegrationFileProvider : FileProvider() {

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
    enforceAiBridgeGate(uri)
    return super.openFile(uri, mode)
  }

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    enforceAiBridgeGate(uri)
    return super.query(uri, projection, selection, selectionArgs, sortOrder)
  }

  override fun getType(uri: Uri): String? {
    if (isAiBridgeUri(uri) && !aiBridgeGate.allow(uri)) {
      denyAiBridge(uri)
      return null
    }
    return super.getType(uri)
  }

  private fun enforceAiBridgeGate(uri: Uri) {
    if (!isAiBridgeUri(uri)) return
    if (aiBridgeGate.allow(uri)) return
    denyAiBridge(uri)
    throw SecurityException("ai-bridge non disponibile")
  }

  private fun denyAiBridge(uri: Uri) {
    runCatching { context?.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    runCatching { onAiBridgeDenied?.invoke(uri) }
  }

  companion object {
    /** Il segmento radice dichiarato in `res/xml/integration_file_paths.xml` per le parti del ponte AI. */
    const val AI_BRIDGE_SEGMENT: String = "ai-bridge"

    /** Cancello live per gli URI `ai-bridge`: installato da `GalleryAiBridgePorts`, fail-closed di default. */
    @Volatile
    var aiBridgeGate: AiBridgeUriGate = AiBridgeUriGate { false }

    /** Pulizia aggiuntiva sul rifiuto di un URI `ai-bridge` (es. rimozione di un file orfano scritto durante una revoca). */
    @Volatile
    var onAiBridgeDenied: ((Uri) -> Unit)? = null

    fun isAiBridgeUri(uri: Uri): Boolean = uri.pathSegments.firstOrNull() == AI_BRIDGE_SEGMENT
  }
}
