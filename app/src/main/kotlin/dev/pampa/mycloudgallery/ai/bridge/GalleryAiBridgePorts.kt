package dev.pampa.mycloudgallery.ai.bridge

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.antigravity.fluidengine.ai.bridge.RemoteCall
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.share.AiBridgeUriGate
import dev.pampa.mycloudgallery.feature.integrations.share.IntegrationFileProvider
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// LE PORTE DEL PONTE AI (Fase 5B R35). `GalleryAiToolHostProvider` lo crea il **sistema** (PampAI o un'altra app Pampa lo chiamano), anche a processo
// freddo: legge la galleria da qui, come `GalleryMediaSourceProvider` legge da `MediaSourcePorts`. `MyCloudGalleryApp.onCreate` le installa prima di
// qualunque richiesta ([install]); l'azzeramento e l'arresto della galleria le revocano ([revoke]), e il blocco dell'app chiama [onLocked]: da li'
// le consegne autorizzate si svuotano, i permessi URI vengono revocati esplicitamente, i JPEG gia' consegnati in `cacheDir/ai-bridge/` si cancellano,
// e `IntegrationFileProvider` rifiuta al volo qualsiasi URI di una generazione precedente (anche se scritto da `AiToolHostProvider.export()` durante
// la revoca/blocco). Wave B (B3): ogni consegna e' legata ai media che ha esportato, e un media nascosto dopo `guarda_foto` la chiude alla prima apertura.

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

  /** R38 · P-32: la stessa generazione, osservabile (chi segue un lavoro lungo, come «Modifica con Aria», si ferma al primo cambio). */
  private val generationFlow = MutableStateFlow(0L)
  private val RequestIdUnsafe = Regex("[^A-Za-z0-9_-]")

  /** Le sole cartelle `requestId` autorizzate nella generazione corrente (svuotate atomicamente su [install], [onLocked], [revoke], [reset]). */
  @Volatile
  private var authorizedExports = ConcurrentHashMap<String, AuthorizedExport>()

  /** Wave B (B3) · Una consegna autorizzata: la generazione e gli id che escono davvero come immagini, rivalidati a ogni accesso. */
  private class AuthorizedExport(val gen: Long, val ids: List<MediaId>, val createdAt: Long = System.currentTimeMillis())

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

  /** R38 · P-32 · La generazione come flusso: cambia a ogni [install], [onLocked], [revoke] e [reset], **subito**, sotto lo stesso lucchetto. */
  internal val generations: StateFlow<Long> = generationFlow.asStateFlow()

  /** Il passo di generazione (dentro `partsLock`): il contatore e il flusso insieme. */
  private fun bumpGenerationLocked() {
    generationFlow.value = generation.incrementAndGet()
  }

  /** Mai riassegnare una cartella a un altro export, nemmeno se due id si normalizzano allo stesso modo. */
  internal fun authorizeExport(requestId: String, gen: Long, expectedHost: AppGalleryAiHost, exported: List<MediaId>): Boolean {
    val key = sanitizeRequestId(requestId)
    val export = AuthorizedExport(gen, exported.distinct())
    if (key.isEmpty() || !export.stillAllowed(expectedHost)) return false
    return synchronized(partsLock) {
      generation.get() == gen && host === expectedHost && authorizedExports.putIfAbsent(key, export) == null
    }
  }

  /** Il primo indexOf di un'istantanea puo' costruire l'intero indice. Fuori dal lucchetto,
   * poi verifichiamo che siano ancora proprio la stessa autorizzazione, sessione e galleria. */
  internal fun isExportAllowed(key: String): Boolean {
    val currentHost = host ?: return false
    val export = synchronized(partsLock) { authorizedExports[key] } ?: return false
    val allowed = export.stillAllowed(currentHost)
    return synchronized(partsLock) {
      allowed && host === currentHost && generation.get() == export.gen && authorizedExports[key] === export &&
        System.currentTimeMillis() - export.createdAt in 0 until PARTS_KEEP_MS
    }
  }

  internal fun allowAiBridgeUri(uri: Uri): Boolean {
    val segments = uri.pathSegments
    if (segments.size != 3 || segments[0] != PARTS_DIR || !segments[2].matches(JpegName)) return false
    return isExportAllowed(segments[1])
  }

  private val JpegName = Regex("immagine-[0-9]+[.]jpg")

  /** Wave B (B3) · Vero se tutti i media della consegna si possono mostrare adesso. Fallisce chiuso (un errore vale no). */
  private fun AuthorizedExport.stillAllowed(currentHost: AppGalleryAiHost): Boolean =
    ids.isNotEmpty() && runCatching { ids.all { currentHost.isMediaAllowedNow(it) } }.getOrDefault(false)

  /** All'avvio del processo, prima di qualunque richiesta: le porte vere. Le immagini lasciate da un processo di prima si tolgono. */
  fun install(context: Context, host: AppGalleryAiHost, askAria: GalleryAskAria? = null) {
    val app = context.applicationContext ?: context
    val cache = app.cacheDir
    val authority = "${app.packageName}${GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX}"
    synchronized(partsLock) {
      bumpGenerationLocked()
      authorizedExports = ConcurrentHashMap()
      appContext = app
      cacheDir = cache
      partsAuthority = authority
      this.host = host
      this.aria = askAria
      IntegrationFileProvider.aiBridgeGate = AiBridgeUriGate { uri -> allowAiBridgeUri(uri) }
      IntegrationFileProvider.onAiBridgeDenied = { uri -> sweepDeniedUri(uri) }
    }
    sweepFiles(olderThanMs = 0L, now = System.currentTimeMillis())
  }

  /** Blocco dell'app: invalida tutte le consegne (anche in volo), chiude e svuota Aria, revoca i grant URI e cancella i JPEG in cache. */
  fun onLocked() {
    val currentAria: GalleryAskAria?
    synchronized(partsLock) {
      bumpGenerationLocked()
      authorizedExports = ConcurrentHashMap()
      currentAria = aria
    }
    sweepFiles(olderThanMs = 0L, now = System.currentTimeMillis())
    currentAria?.close()
  }

  /** Azzeramento o galleria ferma: niente risponde piu', la domanda ad Aria si chiude, i grant URI si revocano e le immagini consegnate si cancellano. */
  fun revoke() {
    val currentAria: GalleryAskAria?
    synchronized(partsLock) {
      bumpGenerationLocked()
      authorizedExports = ConcurrentHashMap()
      host = null
      currentAria = aria
      aria = null
      IntegrationFileProvider.aiBridgeGate = AiBridgeUriGate { false }
    }
    sweepFiles(olderThanMs = 0L, now = System.currentTimeMillis())
    currentAria?.close()
  }

  /** Per le prove: le porte come all'avvio, senza file. */
  internal fun reset() {
    synchronized(partsLock) {
      bumpGenerationLocked()
      authorizedExports = ConcurrentHashMap()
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
   * Toglie da `cacheDir/ai-bridge/` le cartelle delle richieste piu' vecchie di [olderThanMs] (0 = tutte), revocando esplicitamente i grant
   * `FLAG_GRANT_READ_URI_PERMISSION` prima di eliminare i file. Le immagini sono JPEG senza EXIF, ma restano foto della persona: non si tengono
   * oltre il tempo che serve a chi le ha chieste. Mai un'eccezione.
   */
  fun sweepParts(olderThanMs: Long = PARTS_KEEP_MS, now: Long = System.currentTimeMillis()) {
    // Scadono anche le autorizzazioni per cui R38 non ha mai creato la cartella.
    // Una nuova generazione sostituisce la mappa, senza attendere scansioni o I/O.
    val exports = authorizedExports
    for ((id, export) in exports) {
      if (olderThanMs <= 0L || now - export.createdAt >= olderThanMs) exports.remove(id, export)
    }
    sweepFiles(olderThanMs, now)
  }

  /**
   * Wave B (M2) · Il rilascio di «Chiedi ad Aria» (viewer chiuso, «Ferma», la X, Aria che si chiude): toglie **solo le consegne scadute** di
   * `cacheDir/ai-bridge/` (oltre [PARTS_KEEP_MS]), revocandone i grant. Le consegne **fresche** di altre domande (un'altra chat di PampAI che ha
   * appena chiamato `guarda_foto`, in volo o in lettura) restano: le spazzano tutte, revoca compresa, solo il blocco ([onLocked]), la revoca
   * ([revoke]) e l'avvio ([install]). Mai un'eccezione.
   */
  fun releaseExpiredParts(now: Long = System.currentTimeMillis()) {
    sweepParts(olderThanMs = PARTS_KEEP_MS, now = now)
  }

  private fun sweepDeniedUri(uri: Uri) {
    val segments = uri.pathSegments
    val req = if (segments.size >= 2 && segments[0] == PARTS_DIR) segments[1] else null
    if (req != null && req.isNotEmpty() && req == sanitizeRequestId(req)) {
      authorizedExports.remove(req)
      cacheDir?.let { discardEntry(File(File(it, PARTS_DIR), req)) }
    }
    if (runCatching { host?.isOpenNow() }.getOrNull() != true) sweepParts(olderThanMs = 0L)
  }

  private fun sweepFiles(olderThanMs: Long, now: Long) {
    val root = cacheDir?.let { File(it, PARTS_DIR) } ?: return
    runCatching {
      root.listFiles()?.forEach { entry ->
        // Le consegne di una nuova sessione possono gia' essere partite, ciascuna nel suo UUID.
        if (olderThanMs <= 0L || now - entry.lastModified() >= olderThanMs) discardEntry(entry)
      }
    }
  }

  private fun discardEntry(entry: File) {
    if (authorizedExports.containsKey(entry.name)) return
    runCatching {
      revokeEntryUris(entry)
      entry.deleteRecursively()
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
