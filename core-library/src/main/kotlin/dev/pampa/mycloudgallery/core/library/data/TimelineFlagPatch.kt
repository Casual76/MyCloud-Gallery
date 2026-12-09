package dev.pampa.mycloudgallery.core.library.data

import dev.pampa.mycloudgallery.core.database.entity.IndexRow
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.TimelineIndexReader
import dev.pampa.mycloudgallery.core.library.index.TimelinePatcher
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef

/**
 * Cantiere 5B (audit 4): l'aggiornamento **solo flag** dell'indice. Durante il backup il catalogo annuncia un cambiamento per ogni file messo
 * al sicuro (`SAFE`), e lo stesso fanno un preferito o una copia comparsa sul NAS: cambia un bit di una cella, nient'altro. Il percorso
 * normale ([TimelinePatcher.patch]) rifa' comunque la fusione di **tutte** le colonne (identita', istanti, segnaposto, riferimenti: qualche
 * megabyte per 100 mila elementi) e il nuovo indice non ha piu' niente in comune con il vecchio, quindi la griglia ricalcola i quattro layout.
 *
 * Qui, se ogni riga riletta coincide con la sua cella in **tutto tranne i flag** (istante, giorno, tipo, sorgente, proporzione, durata, luogo,
 * gruppo, segnaposto, riferimento ai byte), il nuovo indice **condivide per identita'** ogni colonna di quello di prima e ricopia solo
 * l'array dei flag. L'ordine non cambia (stessi istanti e stesse identita'), e il risultato e' colonna per colonna quello del percorso normale
 * (`TimelineFlagPatchTest` lo confronta con la patch completa e con la ricostruzione). In ogni altro caso (un elemento che entra, esce o
 * cambia altro) risponde null e vale il percorso normale.
 */
internal object TimelineFlagPatch {

  /**
   * Il nuovo indice con i soli flag aggiornati, o null se il cambiamento non e' "solo flag". [ids] sono le identita' annunciate, [rows]
   * le loro righe ancora nell'indice (rilette dopo il commit), [refs] e [nasRefs] i riferimenti ai byte come per [TimelinePatcher.patch].
   * Chi chiama garantisce che il cambiamento non sia strutturale e che i gruppi non siano da ricalcolare.
   */
  fun apply(
    current: ColumnarTimelineSnapshot,
    ids: Collection<MediaId>,
    rows: List<IndexRow>,
    refs: Map<String, MediaRef.Phone>,
    nasRefs: Map<String, MediaRef.Nas>,
    seq: Long,
  ): ColumnarTimelineSnapshot? {
    if (rows.isEmpty() || current.size == 0) return null
    val unique = rows.associateBy { it.mediaId }
    // Ogni identita' annunciata ha la sua riga (nessuna e' uscita dall'indice) e ogni riga e' stata annunciata.
    val announced = ids.mapTo(HashSet(ids.size * 2)) { it.value }
    if (unique.size != announced.size || !announced.containsAll(unique.keys)) return null
    if (unique.values.any { it.groupId != null }) return null
    val fresh = TimelineIndexReader.fromRows(unique.values.toList(), seq, emptyMap(), refs, nasRefs)
    // Una riga che non si legge (identita' non valida) la lascia decidere al percorso normale.
    if (fresh.size != unique.size) return null
    val positions = IntArray(fresh.size)
    for (k in 0 until fresh.size) {
      val i = current.indexOf(fresh.idMsb[k], fresh.idLsb[k])
      // Un elemento nuovo (entra nell'indice): non e' un cambiamento di flag.
      if (i < 0 || !sameExceptFlags(current, i, fresh, k)) return null
      positions[k] = i
    }
    var flags: IntArray? = null
    for (k in 0 until fresh.size) {
      val i = positions[k]
      val value = fresh.flags[k]
      if (current.flags[i] == value) continue
      val out = flags ?: current.flags.copyOf().also { flags = it }
      out[i] = value
    }
    val newFlags = flags ?: return TimelinePatcher.withSeq(current, seq)
    return ColumnarTimelineSnapshot(
      seq, current.size, current.idMsb, current.idLsb, current.sortTime, current.localDay, current.kind, current.source, newFlags,
      current.aspect, current.duration, current.place, current.groupSize, current.thumbOffsets, current.thumbBytes, current.refId,
      current.refVolume, current.refMime, current.contentKey, current.volumes, current.mimes, current.groupIndex, current.groupMsb,
      current.groupLsb,
    )
  }

  /** La cella [i] di [current] e la riga [k] di [fresh] coincidono in tutto tranne i flag. */
  private fun sameExceptFlags(current: ColumnarTimelineSnapshot, i: Int, fresh: ColumnarTimelineSnapshot, k: Int): Boolean {
    if (current.sortTime[i] != fresh.sortTime[k] || current.localDay[i] != fresh.localDay[k]) return false
    if (current.kind[i] != fresh.kind[k] || current.source[i] != fresh.source[k]) return false
    if (current.aspect[i] != fresh.aspect[k] || current.duration[i] != fresh.duration[k] || current.place[i] != fresh.place[k]) return false
    // Gruppi: la riga non ne ha (controllato da chi chiama e sopra), quindi nemmeno la cella deve averne uno.
    if (current.groupSize[i] != fresh.groupSize[k] || current.groupKeyAt(i) != null) return false
    if (!sameThumb(current, i, fresh, k)) return false
    // Il riferimento ai byte (telefono o NAS, con la chiave di contenuto): gli indici dei volumi e dei MIME sono per indice, si confronta il valore.
    return current.thumbRefAt(i) == fresh.thumbRefAt(k) && current.contentKey[i] == fresh.contentKey[k]
  }

  private fun sameThumb(current: ColumnarTimelineSnapshot, i: Int, fresh: ColumnarTimelineSnapshot, k: Int): Boolean {
    val from = current.thumbOffsets[i]
    val len = current.thumbOffsets[i + 1] - from
    val freshFrom = fresh.thumbOffsets[k]
    if (fresh.thumbOffsets[k + 1] - freshFrom != len) return false
    for (q in 0 until len) if (current.thumbBytes[from + q] != fresh.thumbBytes[freshFrom + q]) return false
    return true
  }
}
