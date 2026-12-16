package dev.pampa.mycloudgallery.feature.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.PersistableBundle
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarAction
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.model.GeoPoint
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.security.input.SensitiveClipboard
import java.util.Locale
import dev.antigravity.fluidengine.ui.fluid.icons.AutoAwesome
import dev.antigravity.fluidengine.ui.fluid.icons.ContentCopy
import dev.antigravity.fluidengine.ui.fluid.icons.ContentCut
import dev.antigravity.fluidengine.ui.fluid.icons.DeleteForever
import dev.antigravity.fluidengine.ui.fluid.icons.Download
import dev.antigravity.fluidengine.ui.fluid.icons.Favorite
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.antigravity.fluidengine.ui.fluid.icons.Visibility
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.icons.Draw
import dev.pampa.mycloudgallery.core.designsystem.icons.Fullscreen
import dev.pampa.mycloudgallery.core.designsystem.icons.MotionPhotosOn
import dev.pampa.mycloudgallery.core.designsystem.icons.TextFields
import dev.pampa.mycloudgallery.core.designsystem.icons.VerticalSplit

/**
 * Cosa il viewer puo' fare con un media, in questo momento (D13, menu a capacita'): **solo cio' che funziona**. Una voce
 * che non si puo' eseguire non compare, invece di restare sullo schermo morta.
 *
 *  - Preferito e Nascondi servono le azioni locali (`LocalMediaActions`).
 *  - Condividi e Copia servono un media del telefono e le azioni di sistema (l'URI `content://media/...`).
 *  - Elimina dal telefono serve il cestino di sistema (Android 11+, D14); su Android 10 non c'e'.
 *  - Scarica sul telefono (Fase 4, D20) serve un media del NAS e un `PhoneDownload`.
 *  - Informazioni c'e' sempre.
 *
 * Versioni, correzioni, modifica con, sposta e rinomina arrivano con le loro fasi, senza cambiare la struttura.
 */
internal data class ViewerCapabilities(
  val favorite: Boolean,
  val hide: Boolean,
  val share: Boolean,
  val copy: Boolean,
  val trash: Boolean,
  val download: Boolean = false,
  val edit: Boolean = false,
) {
  companion object {
    /** [secure]: il viewer e' aperto dai Nascosti (gli appunti delle integrazioni non si offrono mai: resta la copia di sempre). */
    fun of(services: ViewerServices, ref: MediaRef, secure: Boolean = false): ViewerCapabilities {
      val phone = ref is MediaRef.Phone
      val intents = services.intents
      return ViewerCapabilities(
        favorite = services.actions != null,
        hide = services.actions != null,
        // Fase 5B: con il backup legato "Condividi" passa da `:app` e vale anche per un media solo sul NAS (E-V7: lo scarica in cache).
        share = (phone && intents != null) || services.backupActions?.capabilities?.share == true,
        // Cantiere 7 (Wave 2D): con gli appunti delle integrazioni anche una foto solo sul NAS si copia (mai dai Nascosti).
        copy = (phone && intents != null) || (!secure && services.imageClipboard != null && ref.isClipboardPhoto()),
        trash = phone && intents?.canTrash == true,
        download = ref is MediaRef.Nas && services.download?.canDownload(ref) == true,
        edit = services.editor != null,
      )
    }
  }
}

/**
 * Una foto che le chat sanno incollare (JPEG, PNG, WebP, GIF, HEIC/HEIF, AVIF): solo queste vanno negli appunti come immagine. Video, RAW e tipi ignoti
 * no (WhatsApp e Telegram non incollano un DNG).
 */
internal fun MediaRef.isClipboardPhoto(): Boolean {
  val mime = when (this) {
    is MediaRef.Phone -> mime
    is MediaRef.Nas -> mime
    is MediaRef.Synthetic -> null
  }?.substringBefore(';')?.trim()?.lowercase() ?: return false
  return mime in ClipboardPhotoTypes
}

private val ClipboardPhotoTypes = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif", "image/avif")

/**
 * Cantiere 7 (Wave 2D): "Copia" passa dagli appunti delle integrazioni (copia preparata, senza posizione se l'impostazione e' accesa) per una foto solo
 * sul NAS, o per una foto del telefono quando "Rimuovi la posizione" e' acceso. Altrimenti resta l'URI del telefono, la copia di sempre (anche per un
 * media fuori dalla vista della Libreria, D36). **Mai dai Nascosti** ([secure]).
 */
internal fun ViewerServices.copiesThroughClipboard(ref: MediaRef, secure: Boolean, withoutLocation: Boolean): Boolean =
  !secure && imageClipboard != null && ref.isClipboardPhoto() && (ref is MediaRef.Nas || withoutLocation)

/** Cosa succede quando si sceglie un'azione. */
internal class ViewerActionHandlers(
  val onToggleFavorite: () -> Unit,
  val onToggleHidden: () -> Unit,
  val onShare: () -> Unit,
  val onCopy: () -> Unit,
  val onDelete: () -> Unit,
  val onInfo: () -> Unit,
  val onDownload: () -> Unit = {},
  val onEdit: () -> Unit = {},
  val onMarkup: () -> Unit = {},
)

/**
 * Le voci del menu ⋮ in tre gruppi: preferito e nascondi; condividi, copia e informazioni; in fondo, dopo
 * un'interruzione, l'unica distruttiva ("Elimina dal telefono"). I gruppi vuoti non lasciano interruzioni doppie.
 *
 * @param secure il viewer e' aperto dai Nascosti: la voce e' "Mostra nella Libreria", non "Nascondi".
 * @param nasActions le voci "Sposta" e "Rinomina" di un media del NAS (Fase 4B): nel gruppo di Condividi, Copia e Informazioni.
 * @param nasDelete la voce "Elimina…" di un media del NAS: in fondo, con l'altra voce che cancella.
 * @param backupActions le voci del backup (Fase 5B, P12): Versioni, Ripristina originale, Correggi, Ruota, Modifica con…, nel gruppo di Condividi.
 * @param shareWithoutLocation "Rimuovi la posizione" e' acceso: la voce Condividi lo dice ("Condividi senza posizione").
 * @param onPlayMotion la voce "Riproduci il movimento" di una foto in movimento (Fase 6, D51): null = la pagina non e' una foto in
 *   movimento o il suo video non si riproduce (E-M16).
 * @param onText la voce "Testo nella foto" (Fase 6, P12, D46): il foglio con il testo letto; null = la foto non ha testo da mostrare (D13).
 * @param onCutout la voce "Ritaglia il soggetto" (Fase 6, P13, D44, D46): il soggetto piu' grande fra cinque punti di prova; null = il ritaglio non c'e' (D13).
 * @param similarActions la voce "Trova simili" (Fase 6, P8, D30): vuota se il media e' nascosto o il viewer non ha la ricerca; vedi `similarMenuEntries`.
 * @param albumActions le voci degli album (Fase 7, P10, D35, D39): "Aggiungi ad album", "Imposta come copertina", "Rimuovi dall'album"; vuota senza album o se la tabella
 *   dei permessi non le da' per questo media; vedi `albumMenuEntries`.
 * @param onAskAria la voce "Chiedi ad Aria" (Fase 5B R35): null = niente voce. **Mai** dai Nascosti: con [secure] la voce non c'e', qualunque cosa arrivi.
 */
internal fun viewerMenuEntries(
  resources: Resources,
  capabilities: ViewerCapabilities,
  isFavorite: Boolean,
  secure: Boolean,
  handlers: ViewerActionHandlers,
  nasActions: List<GalleryMenuEntry> = emptyList(),
  nasDelete: List<GalleryMenuEntry> = emptyList(),
  backupActions: List<GalleryMenuEntry> = emptyList(),
  shareWithoutLocation: Boolean = false,
  onPlayMotion: (() -> Unit)? = null,
  onText: (() -> Unit)? = null,
  onCutout: (() -> Unit)? = null,
  similarActions: List<GalleryMenuEntry> = emptyList(),
  /** Pacchetto X: la voce "Analizza adesso" (solo se il media e' in coda); vedi `analysisMenuEntries`. */
  analysisActions: List<GalleryMenuEntry> = emptyList(),
  albumActions: List<GalleryMenuEntry> = emptyList(),
  /** Fase 10 (P5, D13 (5)): "Affianca alla Libreria" / "Schermo intero", solo da finestra ampia con il viewer aperto dalla Libreria. */
  dock: ViewerDockEntry? = null,
  onAskAria: (() -> Unit)? = null,
): List<GalleryMenuEntry> {
  val groups = mutableListOf<List<GalleryMenuEntry>>()
  groups.add(buildList<GalleryMenuEntry> {
    if (capabilities.favorite) {
      add(
        GalleryMenuEntry.Item(
          label = resources.getString(if (isFavorite) R.string.viewer_action_unfavorite else R.string.viewer_action_favorite),
          onClick = handlers.onToggleFavorite,
          icon = favoriteIcon(isFavorite),
        ),
      )
    }
    if (capabilities.hide) {
      add(
        GalleryMenuEntry.Item(
          label = resources.getString(if (secure) R.string.viewer_action_unhide else R.string.viewer_action_hide),
          onClick = handlers.onToggleHidden,
          icon = if (secure) FluidIcons.Visibility else FluidIcons.VisibilityOff,
        ),
      )
    }
  })
  groups.add(buildList<GalleryMenuEntry> {
    if (onPlayMotion != null) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.motion_play), onPlayMotion, FluidIcons.MotionPhotosOn))
    }
    if (onText != null) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.livetext_action), onText, FluidIcons.TextFields))
    }
    if (onCutout != null) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.cutout_action), onCutout, FluidIcons.ContentCut))
    }
    if (capabilities.edit) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.viewer_action_markup), handlers.onMarkup, FluidIcons.Draw))
    }
    // Fase 5B (R35): «Chiedi ad Aria» sulla foto aperta. Mai dai Nascosti (D22): la foto di un'area protetta non esce verso PampAI.
    if (onAskAria != null && !secure) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.viewer_action_ask_aria), onAskAria, FluidIcons.AutoAwesome))
    }
    if (capabilities.share) {
      val shareLabel = if (shareWithoutLocation) R.string.viewer_backup_action_share_no_location else R.string.viewer_action_share
      add(GalleryMenuEntry.Item(resources.getString(shareLabel), handlers.onShare, FluidIcons.IosShare))
    }
    if (capabilities.copy) {
      // Con "Rimuovi la posizione" acceso la voce c'e' solo se la copia passa dagli appunti delle integrazioni, che la tolgono: lo dice.
      val copyLabel = if (shareWithoutLocation) R.string.viewer_action_copy_no_location else R.string.viewer_action_copy
      add(GalleryMenuEntry.Item(resources.getString(copyLabel), handlers.onCopy, FluidIcons.ContentCopy))
    }
    if (capabilities.download) {
      add(GalleryMenuEntry.Item(resources.getString(R.string.viewer_action_download), handlers.onDownload, FluidIcons.Download))
    }
    addAll(nasActions)
    addAll(backupActions)
    addAll(similarActions)
    addAll(analysisActions)
    addAll(albumActions)
    add(GalleryMenuEntry.Item(resources.getString(R.string.viewer_action_info), handlers.onInfo, FluidIcons.Info))
  })
  groups.add(buildList<GalleryMenuEntry> {
    if (capabilities.trash) {
      add(
        GalleryMenuEntry.Item(
          label = resources.getString(R.string.viewer_action_delete),
          onClick = handlers.onDelete,
          icon = FluidIcons.DeleteForever,
          destructive = true,
        ),
      )
    }
    addAll(nasDelete)
  })
  // La voce dei pannelli non e' un'azione sulla foto: sta in un gruppo suo, dopo le azioni e prima di quelle distruttive.
  if (dock != null) {
    val entry = GalleryMenuEntry.Item(
      label = resources.getString(if (dock.docked) R.string.viewer_action_undock else R.string.viewer_action_dock),
      onClick = dock.onToggle,
      icon = if (dock.docked) FluidIcons.Fullscreen else FluidIcons.VerticalSplit,
    )
    groups.add(groups.size - 1, listOf(entry))
  }
  return groups.filter { it.isNotEmpty() }.flatMapIndexed { index, group ->
    if (index == 0) group else listOf(GalleryMenuEntry.GroupBreak) + group
  }
}

/** Il cuore indica lo stato corrente della foto sia nel menu sia nella barra. */
private fun favoriteIcon(isFavorite: Boolean) = if (isFavorite) FluidIcons.Filled.Favorite else FluidIcons.Favorite

/**
 * Le azioni rapide della capsula in basso: condividi, preferito, informazioni, elimina; e, con testo letto nella foto, il pulsante "Testo"
 * ([onText], Fase 6, P12, D43): il primo tocco evidenzia le righe, il secondo apre il foglio "Testo nella foto".
 */
internal fun viewerBarActions(
  resources: Resources,
  capabilities: ViewerCapabilities,
  isFavorite: Boolean,
  handlers: ViewerActionHandlers,
  onText: (() -> Unit)? = null,
): List<GalleryBarAction> = buildList {
  if (onText != null) {
    add(GalleryBarAction(FluidIcons.TextFields, resources.getString(R.string.livetext_action), onText))
  }
  if (capabilities.share) {
    add(GalleryBarAction(FluidIcons.IosShare, resources.getString(R.string.viewer_action_share), handlers.onShare))
  }
  if (capabilities.edit) {
    add(GalleryBarAction(FluidIcons.Tune, resources.getString(R.string.viewer_action_edit), handlers.onEdit))
  }
  if (capabilities.favorite) {
    add(
      GalleryBarAction(
        icon = favoriteIcon(isFavorite),
        contentDescription = resources.getString(if (isFavorite) R.string.viewer_action_unfavorite else R.string.viewer_action_favorite),
        onClick = handlers.onToggleFavorite,
      ),
    )
  }
  add(GalleryBarAction(FluidIcons.Info, resources.getString(R.string.viewer_action_info), handlers.onInfo))
  if (capabilities.trash) {
    add(GalleryBarAction(FluidIcons.DeleteForever, resources.getString(R.string.viewer_action_delete), handlers.onDelete, destructive = true))
  }
}

/** Le azioni di sistema che il viewer lancia: tutte esplicite, tutte a un tocco dell'utente. */
internal object ViewerSystem {

  /**
   * Mette negli appunti l'URI del media (non i byte). Se il viewer e' aperto dai Nascosti l'appunto e' marcato come
   * **sensibile** (`EXTRA_IS_SENSITIVE`): da Android 13 il sistema non ne mostra l'anteprima.
   */
  fun copyUri(context: Context, uri: Uri, label: String, sensitive: Boolean): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    // `newUri` chiede il tipo al provider; se il provider non risponde (URI revocato) l'appunto resta valido, senza tipo.
    val clip = try {
      ClipData.newUri(context.contentResolver, label, uri)
    } catch (_: RuntimeException) {
      ClipData.newRawUri(label, uri)
    }
    if (sensitive) {
      clip.description.extras = PersistableBundle().apply { putBoolean(SensitiveClipboard.EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
    return true
  }

  /** L'intento `geo:` per "Apri in Mappe" (D18): la posizione esce dall'app solo qui, con la conferma dell'utente. */
  fun mapsIntent(point: GeoPoint): Intent {
    val lat = String.format(Locale.US, "%.6f", point.latitude)
    val lon = String.format(Locale.US, "%.6f", point.longitude)
    return Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))
  }
}
