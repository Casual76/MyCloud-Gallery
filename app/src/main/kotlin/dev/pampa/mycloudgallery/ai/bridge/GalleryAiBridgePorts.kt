package dev.pampa.mycloudgallery.ai.bridge

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.antigravity.fluidengine.ai.bridge.RemoteCall
import dev.pampa.mycloudgallery.feature.integrations.share.AiBridgeUriGate
import dev.pampa.mycloudgallery.feature.integrations.share.IntegrationFileProvider
import java.io.File
import java.util.concurrent.atomic.AtomicLong

// LE PORTE DEL PONTE AI (Fase 5B R35). `GalleryAiToolHostProvider` lo crea il **sistema** (PampAI o un'altra app Pampa lo chiamano), anche a processo
// freddo: legge la galleria da qui, come `GalleryMediaSourceProvider` legge da `MediaSourcePorts`. `MyCloudGalleryApp.onCreate` le installa prima di
// qualunque richiesta ([install]); l'azzeramento e l'arresto della galleria le revocano ([revoke]), e il blocco dell'app chiama [onLocked]: da li'
// le consegne autorizzate si svuotano, i permessi URI vengono revocati esplicitamente, i JPEG gia' consegnati in `cacheDir/ai-bridge/` si cancellano,
// e `IntegrationFileProvider` rifiuta al volo qualsiasi URI di una generazione precedente (anche se scritto da `AiToolHostProvider.export()` durante
// la revoca/blocco).

/** Il contesto con cui girano i tool del ponte: chi chiama (verificato dal sistema) e la lingua. Niente stato dell'app. */
class GalleryAiContext(val call: RemoteCall)

/** Le porte del ponte AI e di «Chiedi ad Aria», per processo. */
object GalleryAiBridgePorts {

  /** La cartella delle parti consegnate (`AiToolHostProvider`): `cacheDir/ai-bridge/`, servita dal FileProvider delle integrazioni. */
  const val PARTS_DIR: String = "ai-bridge"

  /** Quanto restano le immagini consegnate a un'altra app prima della pulizia (il permesso di lettura e' temporaneo comunque). */
  const val PARTS_KEEP_MS: Long = 10 * 60_000L

  private val partsLock = Any()
  private val generation = AtomicLong(0L)
  private val RequestIdUnsafe = Regex("[^A-Za-z0-9_-]")

  /** Le sole cartelle `requestId` autorizzate nella generazione corrente (svuotate atomicamente su [install], [onLocked], [revoke], [reset]). */
  private val authorizedExports = HashMap<String, Long>()

  @Volatile
  private var host: AppGalleryAiHost? = null

  @Volatile
  private var aria: GalleryAskAria? = null

  @Volatile
  private var appContext: Context? = null

  @Volatile
  private var cacheDir: File? = null

  @Volatile
  private var partsAuthority: String? = null

  /** Hook per le prove: se null revoca con `Context.revokeUriPermission`. */
  @Volatile
  internal var uriRevokerForTest: ((Context, Uri, Int) -> Unit)? = null

  /** La logica dei tool, se installata (null prima dell'avvio del processo e dopo un azzeramento). */
  fun current(): AppGalleryAiHost? = host

  /** «Chiedi ad Aria» dell'app (null nelle prove che non lo montano e dopo un azzeramento). */
  val askAria: GalleryAskAria? get() = aria

  /** La generazione della sessione corrente: cresce a ogni [install], [onLocked], [revoke] e [reset]. */
  internal fun currentGeneration(): Long = generation.get()

  /** Vero se la sessione [gen] e' ancora quella corrente e il ponte e' installato. */
  internal fun isCurrent(gen: Long): Boolean = generation.get() == gen && host != null

  /**
   * Autorizza la consegna dei file di `guarda_foto` per [requestId] nella sessione [gen], verificando atomicamente sotto [partsLock]
   * che la generazione non sia cambiata e il cancello sia ancora aperto. Restituisce falso se nel frattempo e' scattato AppLock o revoca.
   */
  internal fun authorizeExport(requestId: String, gen: Long, expectedHost: AppGalleryAiHost): Boolean {
    val sanitized = sanitizeRequestId(requestId)
    if (sanitized.isEmpty()) return false
    return synchronized(partsLock) {
      if (generation.get() != gen || host !== expectedHost || !expectedHost.isOpenNow()) {
        false
      } else {
        authorizedExports[sanitized] = gen
        true
      }
    }
  }

  /** Vero se in questo istante `AiToolHostProvider.export()` puo' emettere URI per almeno una consegna autorizzata nella sessione corrente. */
  internal fun isExportAllowed(): Boolean = synchronized(partsLock) {
    val currentHost = host ?: return@synchronized false
    if (!currentHost.isOpenNow()) return@synchronized false
    val gen = generation.get()
    authorizedExports.values.any { it == gen }
  }

  /**
   * Cancello live per [IntegrationFileProvider] sugli URI `ai-bridge/<requestId>/...`: vero **solo** se il ponte e' installato,
   * AppLock e' aperto e `<requestId>` risulta autorizzato nella generazione corrente.
   */
  internal fun allowAiBridgeUri(uri: Uri): Boolean = synchronized(partsLock) {
    val currentHost = host ?: return@synchronized false
    if (!currentHost.isOpenNow()) return@synchronized false
    val segments = uri.pathSegments
    if (segments.size < 3 || segments[0] != PARTS_DIR) return@synchronized false
    val req = segments[1]
    authorizedExports[req] == generation.get()
  }

  /** All'avvio del processo, prima di qualunque richiesta: le porte vere. Le immagini lasciate da un processo di prima si tolgono. */
  fun install(context: Context, host: AppGalleryAiHost, askAria: GalleryAskAria? = null) {
    val app = context.applicationContext ?: context
    synchronized(partsLock) {
      generation.incrementAndGet()
      authorizedExports.clear()
      appContext = app
      cacheDir = app.cacheDir
      partsAuthority = "${app.packageName}${GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX}"
      this.host = host
      this.aria = askAria
      IntegrationFileProvider.aiBridgeGate = AiBridgeUriGate { uri -> allowAiBridgeUri(uri) }
      IntegrationFileProvider.onAiBridgeDenied = { uri -> sweepDeniedUri(uri) }
      sweepPartsLocked(olderThanMs = 0L, now = System.currentTimeMillis())
    }
  }

  /** Blocco dell'app: invalida tutte le consegne (anche in volo), chiude e svuota Aria, revoca i grant URI e cancella i JPEG in cache. */
  fun onLocked() {
    val currentAria: GalleryAskAria?
    synchronized(partsLock) {
      generation.incrementAndGet()
      authorizedExports.clear()
      currentAria = aria
      sweepPartsLocked(olderThanMs = 0L, now = System.currentTimeMillis())
    }
    currentAria?.close()
  }

  /** Azzeramento o galleria ferma: niente risponde piu', la domanda ad Aria si chiude, i grant URI si revocano e le immagini consegnate si cancellano. */
  fun revoke() {
    val currentAria: GalleryAskAria?
    synchronized(partsLock) {
      generation.incrementAndGet()
      authorizedExports.clear()
      host = null
      currentAria = aria
      aria = null
      IntegrationFileProvider.aiBridgeGate = AiBridgeUriGate { false }
      sweepPartsLocked(olderThanMs = 0L, now = System.currentTimeMillis())
    }
    currentAria?.close()
  }

  /** Per le prove: le porte come all'avvio, senza file. */
  internal fun reset() {
    synchronized(partsLock) {
      generation.incrementAndGet()
      authorizedExports.clear()
      host = null
      aria = null
      appContext = null
      cacheDir = null
      partsAuthority = null
      uriRevokerForTest = null
      IntegrationFileProvider.aiBridgeGate = AiBridgeUriGate { false }
      IntegrationFileProvider.onAiBridgeDenied = null
    }
  }

  /**
   * Revoca i grant URI ed elimina l'eventuale cartella residua di un [requestId] riusato prima di una nuova consegna di `guarda_foto`.
   * Mai un'eccezione.
   */
  internal fun sweepRequestParts(requestId: String) {
    val sanitized = sanitizeRequestId(requestId)
    if (sanitized.isEmpty()) return
    synchronized(partsLock) {
      authorizedExports.remove(sanitized)
      val entry = cacheDir?.let { File(File(it, PARTS_DIR), sanitized) } ?: return
      if (!entry.exists()) return
      runCatching {
        revokeEntryUris(entry)
        entry.deleteRecursively()
      }
    }
  }

  /**
   * Toglie da `cacheDir/ai-bridge/` le cartelle delle richieste piu' vecchie di [olderThanMs] (0 = tutte), revocando esplicitamente i grant
   * `FLAG_GRANT_READ_URI_PERMISSION` prima di eliminare i file. Le immagini sono JPEG senza EXIF, ma restano foto della persona: non si tengono
   * oltre il tempo che serve a chi le ha chieste. Mai un'eccezione.
   */
  fun sweepParts(olderThanMs: Long = PARTS_KEEP_MS, now: Long = System.currentTimeMillis()) {
    synchronized(partsLock) {
      sweepPartsLocked(olderThanMs, now)
    }
  }

  private fun sweepDeniedUri(uri: Uri) {
    val segments = uri.pathSegments
    val req = if (segments.size >= 2 && segments[0] == PARTS_DIR) segments[1] else null
    synchronized(partsLock) {
      if (req != null) {
        authorizedExports.remove(req)
        val entry = cacheDir?.let { File(File(it, PARTS_DIR), req) }
        if (entry != null && entry.exists()) {
          runCatching {
            revokeEntryUris(entry)
            entry.deleteRecursively()
          }
        }
      }
      if (host?.isOpenNow() != true) {
        sweepPartsLocked(olderThanMs = 0L, now = System.currentTimeMillis())
      }
    }
  }

  private fun sweepPartsLocked(olderThanMs: Long, now: Long) {
    val root = cacheDir?.let { File(it, PARTS_DIR) } ?: return
    runCatching {
      root.listFiles()?.forEach { entry ->
        if (olderThanMs <= 0L || now - entry.lastModified() > olderThanMs) {
          authorizedExports.remove(entry.name)
          revokeEntryUris(entry)
          entry.deleteRecursively()
        }
      }
    }
  }

  private fun sanitizeRequestId(requestId: String): String = requestId.replace(RequestIdUnsafe, "_")

  private fun revokeEntryUris(entry: File) {
    val ctx = appContext ?: return
    val authority = partsAuthority ?: return
    val files = if (entry.isDirectory) entry.walkBottomUp().filter { it.isFile }.toList() else listOf(entry)
    for (file in files) {
      runCatching {
        val uri = FileProvider.getUriForFile(ctx, authority, file)
        val revoker = uriRevokerForTest
        if (revoker != null) {
          revoker(ctx, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
          ctx.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      }
    }
  }
}
