package dev.pampa.mycloudgallery.feature.viewer

import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.ThumbHash

/**
 * 1.1.1: **la foto per cui si e' aperto un foglio di conferma**, con la sua copia sul telefono ([phone], null = nessuna) com'era in quel momento. Da qui alla
 * richiesta ad Android passa sempre lei: chi conferma puo' scorrere a un'altra foto mentre l'app conta le copie, e "la foto di adesso" non e' piu' la sua.
 *
 * [matches] dice se e' ancora quella: stessa riga del telefono, e contenuto non cambiato per quanto ne sa la Libreria. Un segnaposto che arriva dopo (una foto
 * appena scattata) non e' un cambio; uno diverso, o il segno "modificata" che compare, si'.
 */
internal class ConfirmedPhoto(
  val id: MediaId,
  val phone: MediaRef.Phone?,
  private val edited: Boolean,
  private val placeholder: ThumbHash?,
) {
  fun matches(now: ConfirmedPhoto): Boolean =
    id == now.id && phone == now.phone && edited == now.edited && (placeholder == null || placeholder == now.placeholder)

  override fun toString(): String = "ConfirmedPhoto(${if (phone != null) "sul telefono" else "non sul telefono"})"

  companion object {
    /** [id] com'e' adesso in [snapshot]; [ref] sono i suoi byte di adesso (null = non c'e' piu'). */
    fun of(id: MediaId, ref: MediaRef?, snapshot: TimelineSnapshot): ConfirmedPhoto {
      val index = snapshot.indexOf(id)
      return ConfirmedPhoto(
        id = id,
        phone = ref as? MediaRef.Phone,
        edited = index >= 0 && CellFlags.has(snapshot.flagsAt(index), CellFlags.EDITED),
        placeholder = if (index >= 0) snapshot.thumbHashAt(index) else null,
      )
    }
  }
}
