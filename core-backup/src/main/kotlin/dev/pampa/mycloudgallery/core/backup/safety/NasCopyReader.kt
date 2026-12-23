package dev.pampa.mycloudgallery.core.backup.safety

import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.trust.nas.SharePath

/**
 * 1.1.1: **i byte di una copia del NAS, riletti adesso per intero**, per chi sta per toglierne un'altra contando su questa (i doppioni). L'istante di
 * verifica del catalogo dice che un giorno era buona, non che lo e' ancora. La stessa rilettura di "Libera spazio" ([NasRereader]), fuori da questo
 * modulo. Solo lettura.
 */
class NasCopyReader(reader: NasMediaReader, purpose: Purpose = Purpose.INTERACTIVE) {

  private val rereader = NasRereader(reader, purpose)

  /** Lo SHA-256 dei byte di adesso. Null = non si puo' contare su quella copia: non c'e', non ha piu' il timbro [stamp], e' occupata, o il NAS non risponde. */
  suspend fun sha256(share: String, path: SharePath, stamp: NasStamp): Sha256? = (rereader.reread(share, path, expectStamp = stamp) as? Reread.Ok)?.sha
}
