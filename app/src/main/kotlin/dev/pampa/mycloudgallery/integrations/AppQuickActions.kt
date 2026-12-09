package dev.pampa.mycloudgallery.integrations

import android.content.Context
import android.widget.Toast
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.quick.ClipboardOutcome
import dev.pampa.mycloudgallery.feature.integrations.quick.LocalAvailabilitySaver
import dev.pampa.mycloudgallery.feature.integrations.quick.MediaClipboard
import dev.pampa.mycloudgallery.feature.integrations.quick.clipboardText
import dev.pampa.mycloudgallery.feature.integrations.quick.localSaveText
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Cantiere 7 (Wave 2D): le AZIONI RAPIDE verso le altre app, come le chiamano le schermate della galleria. Le decisioni (cancello d'ingresso, vista di
// adesso, filtro finale dei nascosti, niente doppioni, posizione tolta) sono tutte in feature-integrations ([LocalAvailabilitySaver], [MediaClipboard]);
// qui solo il lancio nell'ambito delle integrazioni (chiudere la selezione o il viewer non le interrompe) e la frase breve per l'utente (solo numeri e
// codici: mai nomi di file).

class AppQuickActions(
  private val context: Context,
  private val localSaver: LocalAvailabilitySaver,
  private val clipboard: MediaClipboard,
  private val scope: CoroutineScope,
  /** Come si dice all'utente com'e' andata (di serie un avviso breve, sul thread principale). */
  private val say: suspend (String) -> Unit = { text ->
    withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show() }
  },
) {
  private val saving = AtomicBoolean(false)

  /** Vero mentre un "Rendi disponibile sul telefono" e' in corso: un secondo tocco non ne avvia un altro. */
  val busy: Boolean get() = saving.get()

  /**
   * "Rendi disponibile sul telefono" per [ids] (la Libreria passa solo quelli senza una copia sul telefono). Un salvataggio alla volta; l'esito
   * ([localSaveText]) arriva alla fine. Falso se non e' partito (niente da salvare, o un altro in corso).
   */
  fun makeAvailableOnPhone(ids: Collection<MediaId>): Boolean {
    if (ids.isEmpty()) return false
    if (!saving.compareAndSet(false, true)) {
      // Review Wave 2 (N5): un secondo tocco mentre il primo salva non resta muto.
      scope.launch { say(context.getString(R.string.integrations_local_already_running)) }
      return false
    }
    val list = ids.distinct()
    scope.launch {
      try {
        say(context.resources.getQuantityString(R.plurals.integrations_local_started, list.size, list.size))
        val report = localSaver.save(list)
        localSaveText(context, report)?.let { say(it) }
      } finally {
        saving.set(false)
      }
    }
    return true
  }

  /** "Copia immagine" (anche per una foto solo sul NAS, senza posizione se l'impostazione e' accesa): la frase dell'esito per l'utente. */
  suspend fun copyImage(id: MediaId): String = clipboardText(context, clipboard.copy(id))

  /**
   * "Copia" dal viewer: vero se la foto e' negli appunti (il viewer dice "Copiato negli appunti"). Se non lo e', il motivo preciso (app bloccata, NAS
   * che non risponde, posizione che non si toglie) lo dice l'avviso breve, l'unico (il viewer non aggiunge un suo messaggio).
   */
  suspend fun copyImageQuietly(id: MediaId): Boolean {
    val outcome = clipboard.copy(id)
    if (outcome is ClipboardOutcome.Copied) return true
    say(clipboardText(context, outcome))
    return false
  }
}
