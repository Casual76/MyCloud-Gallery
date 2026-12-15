package dev.pampa.mycloudgallery.core.library.data

import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView

/**
 * Cantiere 5B (audit 4): due viste della timeline che differiscono **solo per i flag** delle celle (l'aggiornamento "solo flag" del
 * repository, [TimelineFlagPatch]). Per la griglia vuol dire che i layout dei quattro livelli (Anni, Mesi, Giorni, Comodo) restano validi:
 * stesse celle, nello stesso ordine, con gli stessi giorni, proporzioni e gruppi. Cambia solo cio' che la cella disegna (il segno "al
 * sicuro", il cuore, il badge di presenza). Wave A3: anche un indice ricostruito con la stessa geometria ([sameGeometry]: solo ThumbHash o
 * riferimenti diversi) tiene i layout.
 */
object TimelineFlagsOnly {

  /**
   * Vero se [next] e' [previous] con al piu' altri flag: stesso tipo di vista e stesso filtro, indici che **condividono per identita'**
   * ogni colonna tranne quella dei flag (O(1)), e la stessa mappa delle celle. La mappa si confronta solo quando serve: per una vista
   * filtrata senza filtro e' l'identita'; con un filtro (che puo' dipendere dai flag: i preferiti) o con una vista corretta o ordinata si
   * confrontano dimensione e posizioni, O(n) interi. Falso nel dubbio (tipi di indice diversi, un indice ricostruito o fuso).
   */
  fun sameLayout(previous: TimelineView, next: TimelineView): Boolean {
    if (previous === next) return true
    if (previous.javaClass != next.javaClass || previous.filter != next.filter) return false
    val a = previous.snapshot as? ColumnarTimelineSnapshot ?: return false
    val b = next.snapshot as? ColumnarTimelineSnapshot ?: return false
    if (!sharesAllButFlags(a, b) && !sameGeometry(a, b)) return false
    if (previous is FilteredTimelineView && previous.filter == LibraryFilter.ALL) return true
    val size = previous.size
    if (size != next.size) return false
    for (v in 0 until size) if (previous.snapshotIndex(v) != next.snapshotIndex(v)) return false
    return true
  }

  /**
   * Wave A3 (P1-5): i due indici hanno la stessa **geometria** della griglia, anche se ricostruiti (array diversi con lo stesso contenuto):
   * stesso numero di celle, stessi media nello stesso ordine, stessi giorni, proporzioni, luoghi (le intestazioni delle sezioni) e gruppi. Il
   * motore dei layout legge solo questi; un indice nuovo per un ThumbHash arrivato o un riferimento cambiato (`_ID`, volume, MIME, chiave di
   * contenuto), o per altri dati che la cella disegna (tipo, durata, sorgente, numero del gruppo), tiene i layout dei quattro livelli. Prima
   * ogni ThumbHash scritto da META rifaceva tutti i layout. O(n) confronti di interi, solo quando gli array non sono gli stessi.
   */
  internal fun sameGeometry(a: ColumnarTimelineSnapshot, b: ColumnarTimelineSnapshot): Boolean =
    a === b || (
      a.size == b.size &&
        same(a.idMsb, b.idMsb) && same(a.idLsb, b.idLsb) && same(a.localDay, b.localDay) && same(a.aspect, b.aspect) &&
        same(a.place, b.place) && same(a.groupIndex, b.groupIndex) && same(a.groupMsb, b.groupMsb) && same(a.groupLsb, b.groupLsb)
      )

  private fun same(x: LongArray, y: LongArray): Boolean = x === y || x.contentEquals(y)

  private fun same(x: IntArray, y: IntArray): Boolean = x === y || x.contentEquals(y)

  private fun same(x: ShortArray, y: ShortArray): Boolean = x === y || x.contentEquals(y)

  /** I due indici hanno le stesse colonne (gli stessi array, non solo uguali) tranne, al piu', quella dei flag. */
  internal fun sharesAllButFlags(a: ColumnarTimelineSnapshot, b: ColumnarTimelineSnapshot): Boolean =
    a === b || (
      a.size == b.size &&
        a.idMsb === b.idMsb && a.idLsb === b.idLsb && a.sortTime === b.sortTime && a.localDay === b.localDay &&
        a.kind === b.kind && a.source === b.source && a.aspect === b.aspect && a.duration === b.duration && a.place === b.place &&
        a.groupSize === b.groupSize && a.thumbOffsets === b.thumbOffsets && a.thumbBytes === b.thumbBytes &&
        a.refId === b.refId && a.refVolume === b.refVolume && a.refMime === b.refMime && a.contentKey === b.contentKey &&
        a.volumes === b.volumes && a.mimes === b.mimes &&
        a.groupIndex === b.groupIndex && a.groupMsb === b.groupMsb && a.groupLsb === b.groupLsb
      )
}
