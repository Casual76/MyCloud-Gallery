package dev.pampa.mycloudgallery.feature.viewer.livetext

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.pampa.mycloudgallery.core.security.input.SensitiveClipboard

/**
 * Le azioni di sistema del testo dal vivo (D43, D-R35-1): tutte esplicite, tutte a un tocco dell'utente. Mai nei log: il testo passa
 * da qui agli appunti o all'intento di sistema scelto dall'utente e basta (D40).
 */
internal object LiveTextSystem {

  /**
   * Il testo negli appunti **segnato come sensibile** (`ClipDescription.EXTRA_IS_SENSITIVE`, Android 13+: niente anteprima negli
   * appunti e nei suggerimenti della tastiera). Falso se il sistema non ha gli appunti.
   */
  fun copy(context: Context, label: String, text: String): Boolean = SensitiveClipboard.copy(context, label, text)

  /** `ACTION_SEND` di testo semplice nel selettore di sistema. Nessun URI, nessun permesso: solo il testo scelto. */
  fun shareIntent(text: String): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_TEXT, text)
    }
    return Intent.createChooser(send, null)
  }

  /**
   * L'intento esplicito per un elemento rilevato nel foglio «Testo nella foto»:
   * - telefono: `ACTION_DIAL` (mai `ACTION_CALL`: l'utente conferma sempre nel dialer, nessun permesso richiesto);
   * - email: `ACTION_SENDTO` (`mailto:`);
   * - link web: `ACTION_VIEW` solo su `http`/`https`;
   * - IBAN: `null` (si copia sempre negli appunti sensibili con [copy]).
   */
  fun actionIntent(entity: LiveTextEntity): Intent? = when (entity) {
    is LiveTextEntity.Phone -> Intent(Intent.ACTION_DIAL, Uri.parse(entity.dialUri))
    is LiveTextEntity.Email -> Intent(Intent.ACTION_SENDTO, Uri.parse(entity.mailtoUri))
    is LiveTextEntity.WebLink -> {
      val uri = Uri.parse(entity.url)
      val scheme = uri.scheme?.lowercase()
      if (scheme == "http" || scheme == "https") Intent(Intent.ACTION_VIEW, uri) else null
    }
    is LiveTextEntity.Iban -> null
  }
}
