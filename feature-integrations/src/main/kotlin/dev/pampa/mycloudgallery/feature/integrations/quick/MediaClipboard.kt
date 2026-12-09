package dev.pampa.mycloudgallery.feature.integrations.quick

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.R
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Cantiere 7 (Wave 2D): "Copia" una foto negli appunti di Android, per incollarla in WhatsApp, Telegram, Instagram o nel browser (le gallerie "chiuse" che
// non aprono il nostro selettore ma accettano un'immagine incollata). Funziona anche per le foto **solo sul NAS**: si scarica in cache con l'avanzamento e
// una scadenza.
//
// Le regole:
//  - **mai l'originale del MediaStore negli appunti**: sempre una copia nostra in `cacheDir/share/` (la cartella che il `FileProvider` delle integrazioni gia'
//    serve: nessun componente nuovo, nessun percorso nuovo), con un indirizzo `content://` del nostro `IntegrationFileProvider`. Il sistema da' il permesso di
//    lettura a chi incolla; noi lo revochiamo e togliamo il file quando la copia finisce;
//  - **"Rimuovi la posizione"** acceso: la copia e' quella senza posizione del solito stripper (`LocationFreeShare`, ricontrollata da piu' lettori). Se la
//    posizione non si toglie, negli appunti non va niente (si fallisce chiusi, mai l'originale per ripiego);
//  - **mai un nascosto, mai a app bloccata**: il cancello d'ingresso e il filtro finale dei nascosti (nucleo condiviso) prima della copia e di nuovo prima di
//    metterla negli appunti;
//  - **la copia non resta**: si toglie (permesso revocato, file cancellato, appunti svuotati se e' ancora la nostra) alla copia successiva, al blocco
//    dell'app ([release], legato da `:app` al cancello), a un "Nascondi" ([revokeMedia]), e comunque dopo [ttlMs]. Al riavvio la pulizia dell'avvio di
//    `ShareCache` toglie cio' che fosse rimasto.
// Nessun log: solo esiti a codice ([ClipboardOutcome]).

/** Com'e' finita una copia negli appunti. Solo codici: nessun nome. */
sealed interface ClipboardOutcome {
  /** Negli appunti. [withoutLocation]: e' una copia senza posizione. */
  data class Copied(val withoutLocation: Boolean) : ClipboardOutcome

  /** L'app e' bloccata, non pronta o fermata: niente. */
  data object Locked : ClipboardOutcome

  /** Il media non c'e' (piu'), non e' nella vista o e' nascosto. */
  data object Unavailable : ClipboardOutcome

  /** Negli appunti solo foto (un video non si incolla nelle chat). */
  data object NotAPhoto : ClipboardOutcome

  /** Una foto solo sul NAS con il NAS che non risponde (E-X1). */
  data object NasUnreachable : ClipboardOutcome

  /** La copia (lo scaricamento dal NAS) non e' finita entro la scadenza: niente resta in cache. */
  data object TooSlow : ClipboardOutcome

  /** La copia si e' fermata per [stop] (la posizione non si toglie, niente spazio, guasto): niente negli appunti. */
  data class Refused(val stop: ShareStop) : ClipboardOutcome
}

/** Gli appunti di sistema visti da [MediaClipboard]. `:app` (o il test) lega [AndroidClipboardSink]. */
interface ClipboardSink {
  /** Mette negli appunti l'immagine [uri] di tipo [mime] con l'etichetta [label] (una frase dell'app, mai un nome di file). */
  fun put(uri: Uri, mime: String, label: String)

  /** Svuota gli appunti **solo** se contengono ancora [uri] (mai cio' che l'utente ha copiato dopo da un'altra app). */
  fun clearIf(uri: Uri)
}

/** Gli appunti di Android. L'immagine e' segnata come sensibile (Android 13+: niente anteprima nella notifica degli appunti). */
class AndroidClipboardSink(context: Context) : ClipboardSink {
  private val manager: ClipboardManager? = context.applicationContext.getSystemService(ClipboardManager::class.java)

  override fun put(uri: Uri, mime: String, label: String) {
    val description = ClipDescription(label, arrayOf(mime))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    manager?.setPrimaryClip(ClipData(description, ClipData.Item(uri)))
  }

  override fun clearIf(uri: Uri) {
    try {
      val clip = manager?.primaryClip ?: return
      if (clip.itemCount > 0 && clip.getItemAt(0).uri == uri && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip()
    } catch (_: SecurityException) {
      // Dallo sfondo gli appunti non si leggono: resta un indirizzo che non apre piu' niente (permesso revocato, file tolto).
    }
  }
}

/** La preparazione della copia (`LocationFreeShare.prepare` con `copyPhone = true`): [removeLocation] secondo l'impostazione, [onBytes] l'avanzamento. */
fun interface ClipboardPreparer {
  suspend fun prepare(id: MediaId, removeLocation: Boolean, onBytes: (done: Long, total: Long) -> Unit): SharePreparation
}

class MediaClipboard(
  private val gate: () -> EntryDecision,
  private val query: IntegrationQuery,
  private val library: IntegrationLibrary,
  private val preparer: ClipboardPreparer,
  private val removeLocation: () -> Boolean,
  private val sink: ClipboardSink,
  private val label: String,
  private val scope: CoroutineScope,
  private val ttlMs: Long = TTL_MS,
  private val prepareTimeoutMs: Long = PREPARE_TIMEOUT_MS,
  private val probeTimeoutMs: Long = DocumentPolicy.NAS_PROBE_DEADLINE_MS,
) {

  private class Held(val media: MediaId, val uri: Uri, val lease: ShareLease) {
    var expiry: Job? = null
  }

  private val lock = Any()
  private var held: Held? = null

  /** C'e' una copia negli appunti (per i test e per la UI: solo un sì o no). */
  val holding: Boolean get() = synchronized(lock) { held != null }

  /**
   * Copia [id] negli appunti. Sospende finche' la copia e' pronta (una foto solo sul NAS si scarica, entro [prepareTimeoutMs]); [onBytes] riceve
   * l'avanzamento. Una cancellazione toglie la copia fatta.
   */
  suspend fun copy(id: MediaId, onBytes: (done: Long, total: Long) -> Unit = { _, _ -> }): ClipboardOutcome {
    if (gate() != EntryDecision.ALLOWED) return ClipboardOutcome.Locked
    // La vista di adesso e il filtro finale dei nascosti (fallisce chiuso).
    if (query.visibleIds(listOf(id)).isEmpty()) return ClipboardOutcome.Unavailable
    val view = query.view
    val inView = view.viewIndexOf(id)
    if (inView < 0) return ClipboardOutcome.Unavailable
    val kind = view.snapshot.kindAt(view.snapshotIndex(inView))
    if (kind == MediaKind.VIDEO) return ClipboardOutcome.NotAPhoto
    val ref = library.items.refOrNull(id) ?: return ClipboardOutcome.Unavailable
    if (ref is MediaRef.Nas) {
      val reach = try {
        withTimeoutOrNull(probeTimeoutMs) { library.nasReach() }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
      if (reach !is NasReach.Reachable) return ClipboardOutcome.NasUnreachable
    }
    val withoutLocation = removeLocation()
    val prepared = withTimeoutOrNull(prepareTimeoutMs) { preparer.prepare(id, withoutLocation, onBytes) } ?: return ClipboardOutcome.TooSlow
    val ready = when (prepared) {
      is SharePreparation.Stopped -> return when (prepared.stop) {
        ShareStop.NAS_UNREACHABLE -> ClipboardOutcome.NasUnreachable
        ShareStop.UNAVAILABLE, ShareStop.NOTHING -> ClipboardOutcome.Unavailable
        else -> ClipboardOutcome.Refused(prepared.stop)
      }
      is SharePreparation.Ready -> prepared
    }
    // Solo una copia nostra (mai l'indirizzo del MediaStore, che non si puo' revocare) e, con l'impostazione accesa, solo quella ripulita.
    val file = ready.files.singleOrNull()
    if (file?.file == null || (withoutLocation && ready.stripped != 1)) {
      ready.lease.release()
      return ClipboardOutcome.Refused(ShareStop.FAILED)
    }
    // L'ultimo controllo: il blocco o un "Nascondi" arrivati durante lo scaricamento fermano tutto.
    val stillAllowed = try {
      gate() == EntryDecision.ALLOWED && query.visibleIds(listOf(id)).isNotEmpty()
    } catch (e: CancellationException) {
      ready.lease.release()
      throw e
    }
    if (!stillAllowed) {
      ready.lease.release()
      return if (gate() != EntryDecision.ALLOWED) ClipboardOutcome.Locked else ClipboardOutcome.Unavailable
    }
    val next = Held(id, file.uri, ready.lease)
    val previous = synchronized(lock) { held.also { held = next } }
    previous?.let(::drop)
    try {
      sink.put(file.uri, file.mime, label)
    } catch (e: RuntimeException) {
      release()
      return ClipboardOutcome.Refused(ShareStop.FAILED)
    }
    next.expiry = scope.launch {
      delay(ttlMs)
      releaseIf(next)
    }
    return ClipboardOutcome.Copied(withoutLocation)
  }

  /** Toglie la copia negli appunti (il blocco dell'app, l'azzeramento): appunti svuotati se e' ancora la nostra, permesso revocato, file cancellato. */
  fun release() {
    val current = synchronized(lock) { held.also { held = null } } ?: return
    drop(current)
  }

  /** Un "Nascondi" fatto adesso: se la copia negli appunti e' di uno di [ids], se ne va subito. */
  fun revokeMedia(ids: Collection<MediaId>) {
    val current = synchronized(lock) { held?.takeIf { it.media in ids }?.also { held = null } } ?: return
    drop(current)
  }

  private fun releaseIf(target: Held) {
    val mine = synchronized(lock) { (held === target).also { if (it) held = null } }
    if (mine) drop(target)
  }

  private fun drop(entry: Held) {
    entry.expiry?.cancel()
    runCatching { sink.clearIf(entry.uri) }
    entry.lease.release()
  }

  companion object {
    /** Quanto resta una copia negli appunti: il tempo di aprire la chat e incollarla. */
    const val TTL_MS: Long = 15L * 60_000

    /** Quanto si aspetta la copia (lo scaricamento di una foto solo sul NAS) prima di rinunciare. */
    const val PREPARE_TIMEOUT_MS: Long = 120_000L
  }
}

/** La frase per l'utente di un esito di [MediaClipboard.copy] (solo codici: mai il nome del file). */
fun clipboardText(context: Context, outcome: ClipboardOutcome): String = context.getString(
  when (outcome) {
    is ClipboardOutcome.Copied -> if (outcome.withoutLocation) R.string.integrations_clipboard_copied_no_location else R.string.integrations_clipboard_copied
    ClipboardOutcome.Locked -> R.string.integrations_clipboard_locked
    ClipboardOutcome.Unavailable -> R.string.integrations_clipboard_unavailable
    ClipboardOutcome.NotAPhoto -> R.string.integrations_clipboard_not_photo
    ClipboardOutcome.NasUnreachable -> R.string.integrations_clipboard_nas_unreachable
    ClipboardOutcome.TooSlow -> R.string.integrations_clipboard_too_slow
    is ClipboardOutcome.Refused -> when (outcome.stop) {
      ShareStop.CANNOT_REMOVE_LOCATION, ShareStop.LOCATION_REMAINS -> R.string.integrations_clipboard_no_location
      else -> R.string.integrations_clipboard_failed
    }
  },
)
