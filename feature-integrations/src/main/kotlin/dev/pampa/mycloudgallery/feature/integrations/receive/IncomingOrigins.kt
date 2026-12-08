package dev.pampa.mycloudgallery.feature.integrations.receive

import android.content.Context
import android.net.Uri
import dev.pampa.mycloudgallery.core.backup.contract.IncomingOrigin
import java.util.Locale

// Fase 5B (P11, docs/fase5-progetto.md D24, C18, E-X2) + Migrazione R35 Fase 3 (SEC-33 / F8.156):
// da dove viene un flusso che un'altra app ci passa, guardando il SOLO indirizzo e il proprietario reale del provider.
// Ammesso un solo caso: un `content://` di un'altra app (il controllo di permesso del chiamante SEC-33 è in `IncomingShareIn`).
// Tutto il resto si rifiuta **senza aprirlo**:
//  - `file://` (e ogni indirizzo non `content://`): percorso non consentito;
//  - un `content://` di un provider **dell'app stessa** (risolto via `PackageManager.resolveContentProvider` sull'autorità
//    senza prefisso `userId@`, con ripiego su prefisso `<pacchetto>` quando il `PackageManager` non risponde).

object IncomingOrigins {

  /** Autorità normalizzata come la legge Android: senza prefisso `userId@` (`10@media` -> `media`), in minuscolo. */
  internal fun normalizedAuthority(uri: Uri): String? =
    uri.encodedAuthority?.let { Uri.decode(it) }?.substringAfterLast('@')?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

  fun classify(uri: Uri, ownPackage: String): IncomingOrigin {
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme != "content") return IncomingOrigin.FILE_SCHEME
    val authority = normalizedAuthority(uri) ?: return IncomingOrigin.FILE_SCHEME
    val own = ownPackage.lowercase(Locale.ROOT)
    return if (authority == own || authority.startsWith("$own.")) IncomingOrigin.OWN_PROVIDER else IncomingOrigin.CONTENT_OF_ANOTHER_APP
  }

  /** Classifica [uri] risolvendo il proprietario reale del provider via `PackageManager` (allineato a `engine-share-in`). */
  fun classify(uri: Uri, context: Context): IncomingOrigin {
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme != "content") return IncomingOrigin.FILE_SCHEME
    val authority = normalizedAuthority(uri) ?: return IncomingOrigin.FILE_SCHEME
    val own = context.packageName
    val owner = runCatching {
      @Suppress("DEPRECATION")
      context.packageManager.resolveContentProvider(authority, 0)?.packageName
    }.getOrNull()
    if (owner != null) {
      return if (owner == own) IncomingOrigin.OWN_PROVIDER else IncomingOrigin.CONTENT_OF_ANOTHER_APP
    }
    return classify(uri, own)
  }
}
