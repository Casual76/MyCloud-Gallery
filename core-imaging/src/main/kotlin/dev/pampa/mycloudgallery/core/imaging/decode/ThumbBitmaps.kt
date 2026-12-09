package dev.pampa.mycloudgallery.core.imaging.decode

import android.graphics.Bitmap
import android.os.Build

/**
 * Cantiere 5B (fascia bassa): la forma in cui una miniatura appena decodificata entra nella cache. Sui telefoni da 3-4 GB
 * (`ImagingBudget.compactOpaqueThumbnails`) una miniatura **opaca** si tiene in `RGB_565`: 2 byte per pixel invece di 4, la meta' della
 * memoria per la stessa cella (e la cache, a budget in byte con `allocationByteCount`, ne tiene il doppio). Si converte qui, dopo la sorgente,
 * perche' `ContentResolver.loadThumbnail` non lascia scegliere il formato: vale per il telefono, il NAS e ogni altra sorgente.
 *
 * Non si tocca mai:
 * - una miniatura con trasparenza (`hasAlpha`: un PNG, un WebP o una GIF con alfa): `RGB_565` non ha il canale alfa;
 * - un formato che non e' `ARGB_8888` (una bitmap `HARDWARE`, che si dovrebbe rileggere dalla GPU; una `RGBA_F16` o `RGBA_1010102` dell'HDR;
 *   una gia' `RGB_565`);
 * - una foto HDR con la sua gainmap (API 34+): la copia la perderebbe.
 *
 * La bitmap di partenza non si ricicla: la sorgente potrebbe tenerla (la cache non ricicla mai, vedi `ThumbnailCache`); la libera il GC. Se la
 * copia non riesce (memoria finita, formato rifiutato) resta l'originale: una miniatura in `ARGB_8888` e' meglio di nessuna.
 */
object ThumbBitmaps {

  /**
   * Vero se una miniatura con questo [config] e [hasAlpha] (e [hasGainmap]) va tenuta in `RGB_565` quando [compact] (fascia bassa) e' acceso.
   * Pura: la decisione che [forCache] applica.
   */
  fun wantsCompact(config: Bitmap.Config?, hasAlpha: Boolean, hasGainmap: Boolean, compact: Boolean): Boolean =
    compact && config == Bitmap.Config.ARGB_8888 && !hasAlpha && !hasGainmap

  /**
   * La miniatura da mettere in cache: con [compact] e una miniatura opaca in `ARGB_8888`, la sua copia in `RGB_565` (immutabile, pronta per
   * `prepareToDraw`); altrimenti [bitmap] stessa.
   */
  fun forCache(bitmap: Bitmap, compact: Boolean): Bitmap {
    if (!compact || bitmap.isRecycled) return bitmap
    if (!wantsCompact(bitmap.config, bitmap.hasAlpha(), hasGainmap(bitmap), compact)) return bitmap
    return try {
      bitmap.copy(Bitmap.Config.RGB_565, false) ?: bitmap
    } catch (_: OutOfMemoryError) {
      bitmap
    } catch (_: RuntimeException) {
      bitmap
    }
  }

  /** Una gainmap che non si sa leggere vale "c'e'": nel dubbio la miniatura resta com'e'. */
  private fun hasGainmap(bitmap: Bitmap): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    return try {
      bitmap.hasGainmap()
    } catch (_: RuntimeException) {
      true
    } catch (_: LinkageError) {
      true
    }
  }
}
