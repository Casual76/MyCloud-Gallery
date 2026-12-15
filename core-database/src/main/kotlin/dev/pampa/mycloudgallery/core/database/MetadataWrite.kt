package dev.pampa.mycloudgallery.core.database

import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaMetadata
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.model.WorkState

/**
 * Wave A3 (P0-3): l'esito di un media della fase META da scrivere insieme agli altri del lotto (`MediaCatalog.recordMetadataBatch`): lo stato della
 * fase [work] e, se il file si e' letto, i metadati [metadata] della versione [versionId] con il tipo definitivo [kind]. Dati dell'utente: niente
 * nei log.
 */
class MetadataWrite(
  val mediaId: MediaId,
  val work: WorkState,
  val versionId: VersionId? = null,
  val metadata: MediaMetadata? = null,
  val kind: MediaKind? = null,
) {
  override fun toString(): String = "MetadataWrite(${work.status})"
}
