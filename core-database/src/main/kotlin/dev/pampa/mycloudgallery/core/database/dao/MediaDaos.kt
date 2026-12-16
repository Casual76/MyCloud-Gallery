package dev.pampa.mycloudgallery.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import dev.pampa.mycloudgallery.core.database.entity.MediaAliasEntity
import dev.pampa.mycloudgallery.core.database.entity.MediaEntity
import dev.pampa.mycloudgallery.core.database.entity.MediaGraph
import dev.pampa.mycloudgallery.core.database.entity.MediaGroupEntity
import dev.pampa.mycloudgallery.core.database.entity.MediaLocationEntity
import dev.pampa.mycloudgallery.core.database.entity.MediaVersionEntity
import dev.pampa.mycloudgallery.core.database.entity.NasShareEntity
import dev.pampa.mycloudgallery.core.database.entity.PlaceCandidateRow
import dev.pampa.mycloudgallery.core.database.entity.StatusCount
import dev.pampa.mycloudgallery.core.database.entity.VersionMetadataEntity
import kotlinx.coroutines.flow.Flow

/**
 * Pacchetto F (FS-1): una posizione del telefono come la vede il confronto degli `_ID` ([LocationDao.phonePositionsOnVolume]). Il percorso e il
 * nome sono dati personali: niente nel `toString`.
 */
class PhonePositionRow(
  @ColumnInfo(name = "location_key") val locationKey: String,
  @ColumnInfo(name = "state") val state: String,
  @ColumnInfo(name = "media_store_id") val mediaStoreId: Long?,
  @ColumnInfo(name = "media_store_version") val mediaStoreVersion: String?,
  @ColumnInfo(name = "relative_path") val relativePath: String?,
  @ColumnInfo(name = "display_name") val displayName: String?,
  @ColumnInfo(name = "last_seen_at") val lastSeenAt: Long,
  @ColumnInfo(name = "observation_revision") val observationRevision: Long = 0,
) {
  override fun toString(): String = "PhonePositionRow($state)"
}

/**
 * I media e il loro grafo. Le scritture che toccano piu' tabelle passano da `MediaCatalog`, che le
 * fa in una transazione applicando le regole di dominio: chiamare questi metodi da soli puo' lasciare
 * i campi derivati (`presence`, `safety`, `sort_time`) indietro.
 */
@Dao
interface MediaDao {

  @Insert
  suspend fun insert(media: MediaEntity)

  @Update
  suspend fun update(media: MediaEntity)

  @Query("DELETE FROM media WHERE media_id = :mediaId")
  suspend fun delete(mediaId: String)

  @Query("SELECT * FROM media WHERE media_id = :mediaId")
  suspend fun get(mediaId: String): MediaEntity?

  @Transaction
  @Query("SELECT * FROM media WHERE media_id = :mediaId")
  suspend fun graph(mediaId: String): MediaGraph?

  /** Wave A3 (5.2): i grafi di [mediaIds] (al piu' 500) in una lettura: Room carica versioni, posizioni e metadati con un `IN` per relazione. */
  @Transaction
  @Query("SELECT * FROM media WHERE media_id IN (:mediaIds)")
  suspend fun graphs(mediaIds: List<String>): List<MediaGraph>

  /** Il grafo di un media che si aggiorna da solo (pannello info, viewer). */
  @Transaction
  @Query("SELECT * FROM media WHERE media_id = :mediaId")
  fun observeGraph(mediaId: String): Flow<MediaGraph?>

  @Query("SELECT media_id FROM media ORDER BY media_id")
  suspend fun allIds(): List<String>

  @Query("SELECT COUNT(*) FROM media")
  suspend fun count(): Int

  @Query("UPDATE media SET current_version_id = :versionId, updated_at = :now WHERE media_id = :mediaId")
  suspend fun setCurrentVersion(mediaId: String, versionId: String, now: Long)

  /** Riscrive i campi derivati (v2, v4 e v6 compresi): li calcola solo `MediaCatalog`, con le regole di dominio. */
  @Query(
    "UPDATE media SET presence = :presence, safety = :safety, sort_time = :sortTime, local_day = :localDay, " +
      "aspect_milli = :aspectMilli, duration_ms = :durationMs, place_id = :placeId, cell_flags = :cellFlags, " +
      "thumb_hash = :thumbHash, backup_todo = :backupTodo, origin_device = :originDevice, copy_areas = :copyAreas, " +
      "updated_at = :now WHERE media_id = :mediaId",
  )
  suspend fun updateDerived(
    mediaId: String,
    presence: String,
    safety: String,
    sortTime: Long,
    localDay: Int,
    aspectMilli: Int,
    durationMs: Long?,
    placeId: Int?,
    cellFlags: Int,
    thumbHash: ByteArray?,
    backupTodo: Boolean,
    originDevice: String?,
    copyAreas: Int,
    now: Long,
  )

  /** Fase 6 (P1): solo i bit di `cell_flags` che non si ricalcolano dalle regole (`MediaCatalog.setDerivedFlags`). */
  @Query("UPDATE media SET cell_flags = :cellFlags, updated_at = :now WHERE media_id = :mediaId")
  suspend fun setCellFlags(mediaId: String, cellFlags: Int, now: Long)

  @Query("UPDATE media SET kind = :kind, updated_at = :now WHERE media_id = :mediaId")
  suspend fun setKind(mediaId: String, kind: String, now: Long)

  @Query("UPDATE media SET owner_account = :account, updated_at = :now WHERE media_id = :mediaId")
  suspend fun setOwner(mediaId: String, account: String?, now: Long)

  @Query("UPDATE media SET group_id = :groupId, updated_at = :now WHERE media_id = :mediaId")
  suspend fun setGroup(mediaId: String, groupId: String?, now: Long)

  @Insert
  suspend fun insertGroup(group: MediaGroupEntity)

  @Query("SELECT * FROM media_group WHERE group_id = :groupId")
  suspend fun group(groupId: String): MediaGroupEntity?

  @Query("DELETE FROM media_group WHERE group_id = :groupId")
  suspend fun deleteGroup(groupId: String)

  /** La copertina salvata di un gruppo (v4: "Mostra questa come principale" delle copie simili). */
  @Query("UPDATE media_group SET cover_media_id = :coverMediaId WHERE group_id = :groupId")
  suspend fun setGroupCover(groupId: String, coverMediaId: String?)

  /** I membri di un gruppo, in ordine di identita'. */
  @Query("SELECT * FROM media WHERE group_id = :groupId ORDER BY media_id")
  suspend fun groupMembers(groupId: String): List<MediaEntity>

  /** "Tutto al sicuro" / "312 in coda": i media di un account per stato, tra quelli visibili. */
  @Query(
    "SELECT safety AS status, COUNT(*) AS count FROM media " +
      "WHERE owner_account = :account AND presence != 'none' GROUP BY safety",
  )
  fun observeSafetyCounts(account: String): Flow<List<StatusCount>>

  // --- Alias (identita' assorbite da un'unione) ----------------------------------------------------

  @Query("SELECT media_id FROM media_alias WHERE alias_id = :aliasId")
  suspend fun aliasTarget(aliasId: String): String?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAlias(alias: MediaAliasEntity)
}

class VersionOwner(
  @ColumnInfo(name = "version_id") val versionId: String,
  @ColumnInfo(name = "media_id") val mediaId: String,
)

@Dao
interface VersionDao {

  @Insert
  suspend fun insert(version: MediaVersionEntity)

  @Update
  suspend fun update(version: MediaVersionEntity)

  // Righe che altri scrittori possono avere gia' pianificato per la sola copia in attesa.
  @Query("DELETE FROM backup_item WHERE version_id = :versionId")
  suspend fun discardBackup(versionId: String)

  @Query("DELETE FROM pending_task WHERE version_id = :versionId")
  suspend fun discardTasks(versionId: String)

  @Query("DELETE FROM edit_session WHERE version_id = :versionId")
  suspend fun discardSessions(versionId: String)

  // La conferma dell'utente valeva per il piano intero, con la posizione ora ritirata.
  @Query(
    "UPDATE free_space_run SET state = 'expired', updated_at = :now WHERE state IN ('guarding', 'verifying', 'ready') " +
      "AND run_id IN (SELECT run_id FROM free_space_item WHERE version_id = :versionId)",
  )
  suspend fun expireFreeSpacePlans(versionId: String, now: Long)

  @Query("DELETE FROM free_space_item WHERE version_id = :versionId")
  suspend fun discardFreeSpaceItems(versionId: String)

  /** La sola versione EDITED rimasta senza copia perche' la pubblicazione e' stata ritirata. */
  @Query("DELETE FROM media_version WHERE version_id = :versionId AND kind = 'edited'")
  suspend fun deleteUnpublishedEdit(versionId: String)

  /** Una pagina del piano di backup, senza caricare le ricette delle modifiche. */
  @Query("SELECT version_id, media_id FROM media_version WHERE version_id IN (:ids)")
  suspend fun owners(ids: List<String>): List<VersionOwner>

  @Query("SELECT * FROM media_version WHERE version_id = :versionId")
  suspend fun get(versionId: String): MediaVersionEntity?

  @Query("SELECT * FROM media_version WHERE media_id = :mediaId ORDER BY created_at")
  suspend fun forMedia(mediaId: String): List<MediaVersionEntity>

  /** Primo livello del collegamento per impronta: stessa dimensione e stesso hash rapido. */
  @Query("SELECT * FROM media_version WHERE size = :size AND quick_hash = :quickHash")
  suspend fun byQuickFingerprint(size: Long, quickHash: String): List<MediaVersionEntity>

  /** Le versioni con questi byte esatti (deduplica del backup, E-B5). */
  @Query("SELECT * FROM media_version WHERE full_hash = :fullHash")
  suspend fun byFullHash(fullHash: String): List<MediaVersionEntity>

  @Upsert
  suspend fun upsertMetadata(metadata: VersionMetadataEntity)

  @Query("SELECT * FROM version_metadata WHERE version_id = :versionId")
  suspend fun metadata(versionId: String): VersionMetadataEntity?

  /**
   * Le versioni con GPS il cui luogo non e' stato calcolato con il dataset [dataset] (`place_dataset` mancante o di un altro): il ricalcolo dei luoghi a un
   * dataset nuovo. Una versione riscritta con [setPlace] esce da questo elenco, quindi la ripresa dopo la morte del processo non ha bisogno di un cursore.
   */
  @Query(
    "SELECT version_id, latitude, longitude FROM version_metadata WHERE latitude IS NOT NULL AND longitude IS NOT NULL " +
      "AND (place_dataset IS NULL OR place_dataset <> :dataset) LIMIT :limit",
  )
  suspend fun placesToRecompute(dataset: Int, limit: Int): List<PlaceCandidateRow>

  /** Scrive il luogo calcolato con [dataset] (null = nessun luogo abbastanza vicino: il dataset resta scritto, cosi' la versione non torna in coda). */
  @Query("UPDATE version_metadata SET place_id = :placeId, place_dataset = :dataset WHERE version_id = :versionId")
  suspend fun setPlace(versionId: String, placeId: Int?, dataset: Int): Int

  /** Fase 4 (D-R35-2): legge la ricetta di modifica non distruttiva (`FluidImageEdit.encode()`) di una versione `EDITED`. */
  @Query("SELECT edit_recipe FROM media_version WHERE version_id = :versionId")
  suspend fun editRecipe(versionId: String): String?

  /** Fase 4 (D-R35-2): aggiorna la ricetta di modifica non distruttiva associata alla versione [versionId]. */
  @Query("UPDATE media_version SET edit_recipe = :recipe WHERE version_id = :versionId")
  suspend fun setEditRecipe(versionId: String, recipe: String?): Int
}

@Dao
interface LocationDao {

  @Insert
  suspend fun insert(location: MediaLocationEntity): Long

  @Update
  suspend fun update(location: MediaLocationEntity)

  @Query("DELETE FROM media_location WHERE location_id = :locationId")
  suspend fun delete(locationId: Long)

  @Query("SELECT * FROM media_location WHERE location_id = :locationId")
  suspend fun get(locationId: Long): MediaLocationEntity?

  /** Il posto (chiave normalizzata, E-N7). */
  @Query("SELECT * FROM media_location WHERE location_key = :locationKey")
  suspend fun byKey(locationKey: String): MediaLocationEntity?

  /** Cache MediaStore: le posizioni che hanno in cache questo `_ID` su questo volume. */
  @Query("SELECT * FROM media_location WHERE volume = :volume AND media_store_id = :mediaStoreId")
  suspend fun byMediaStoreId(volume: String, mediaStoreId: Long): List<MediaLocationEntity>

  /** Il contenuto conosciuto di una cartella, per confrontarlo con una scansione (E-N5). */
  @Query("SELECT * FROM media_location WHERE folder_key = :folderKey ORDER BY location_key")
  suspend fun inFolder(folderKey: String): List<MediaLocationEntity>

  /** Le posizioni sparite con questi byte probabili: candidate a uno spostamento (E-N1). */
  @Query(
    "SELECT l.* FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.state = 'absent' AND l.location_type = :type AND v.size = :size AND v.quick_hash = :quickHash",
  )
  suspend fun vanishedWithContent(type: String, size: Long, quickHash: String): List<MediaLocationEntity>

  /** Le posizioni assenti da prima di [before], le piu' vecchie prima. */
  @Query("SELECT * FROM media_location WHERE state = 'absent' AND absent_since <= :before ORDER BY absent_since, location_id")
  suspend fun absentSince(before: Long): List<MediaLocationEntity>

  /** I media con almeno una copia su un volume del telefono (cambia la versione del MediaStore: E-P22). */
  @Query(
    "SELECT DISTINCT v.media_id FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.location_type = 'phone' AND l.volume = :volume",
  )
  suspend fun mediaIdsOnVolume(volume: String): List<String>

  @Query("SELECT * FROM media_location WHERE location_type = 'phone' AND volume = :volume AND state = 'present'")
  suspend fun presentOnVolume(volume: String): List<MediaLocationEntity>

  /**
   * Pacchetto F (FS-1): le posizioni del telefono di un volume, presenti e assenti (non le non raggiungibili), con le sole colonne del
   * confronto degli `_ID` con il MediaStore: chi manca, chi ha un `_ID` di un'altra versione, chi e' assente e ricompare. Solo lettura.
   *
   * Wave A3 (P0-3): **senza** la revisione dell'osservazione (`observation_revision` vale 0). Prima una sottoquery correlata su `catalog_meta`
   * per ognuna delle decine di migliaia di righe, a ogni confronto; la revisione serve solo a chi si segna assente, e si legge a lotti per
   * quelle (`CatalogMetaDao.getAll`) prima della prova.
   */
  @Query(
    "SELECT location_key, state, media_store_id, media_store_version, relative_path, display_name, last_seen_at, " +
      "0 AS observation_revision FROM media_location " +
      "WHERE location_type = 'phone' AND volume = :volume AND state IN ('present', 'absent')",
  )
  suspend fun phonePositionsOnVolume(volume: String): List<PhonePositionRow>

  @Query(
    "SELECT location_key, state, media_store_id, media_store_version, relative_path, display_name, last_seen_at, " +
      "COALESCE((SELECT value FROM catalog_meta WHERE `key` = 'phone_observation_revision:' || location_key), 0) AS observation_revision FROM media_location " +
      "WHERE location_type = 'phone' AND volume = :volume AND media_store_id = :id AND media_store_version = :version AND state = 'present'",
  )
  suspend fun phonePositionsAtRow(volume: String, id: Long, version: String): List<PhonePositionRow>

  /** Pacchetto F (FS3-1): fino a [limit] posizioni presenti del telefono nella cartella [folderKey], in ordine di chiave (i vivi di controllo). */
  @Query(
    "SELECT location_key, state, media_store_id, media_store_version, relative_path, display_name, last_seen_at, " +
      "COALESCE((SELECT value FROM catalog_meta WHERE `key` = 'phone_observation_revision:' || location_key), 0) AS observation_revision FROM media_location " +
      "WHERE folder_key = :folderKey AND location_type = 'phone' AND state = 'present' ORDER BY location_key LIMIT :limit",
  )
  suspend fun phonePresentInFolder(folderKey: String, limit: Int): List<PhonePositionRow>

  /** Pacchetto F (FS3-1): fino a [limit] posizioni presenti del telefono del [volume], in ordine di chiave (i vivi di controllo). */
  @Query(
    "SELECT location_key, state, media_store_id, media_store_version, relative_path, display_name, last_seen_at, " +
      "COALESCE((SELECT value FROM catalog_meta WHERE `key` = 'phone_observation_revision:' || location_key), 0) AS observation_revision FROM media_location " +
      "WHERE location_type = 'phone' AND volume = :volume AND state = 'present' ORDER BY location_key LIMIT :limit",
  )
  suspend fun phonePresentOnVolume(volume: String, limit: Int): List<PhonePositionRow>

  /**
   * Le posizioni di un volume che una scansione completa iniziata a [epoch] non ha visto: presenti (o non
   * raggiungibili) con `last_seen_at` precedente. Le piu' vecchie prima, al massimo [limit].
   */
  @Query(
    "SELECT * FROM media_location WHERE location_type = 'phone' AND volume = :volume " +
      "AND state IN ('present', 'unavailable') AND last_seen_at < :epoch ORDER BY last_seen_at, location_id LIMIT :limit",
  )
  suspend fun notSeenSince(volume: String, epoch: Long, limit: Int): List<MediaLocationEntity>

  @Query("SELECT v.media_id FROM media_location l JOIN media_version v ON v.version_id = l.version_id WHERE l.location_id = :locationId")
  suspend fun mediaIdOf(locationId: Long): String?

  /**
   * Gli **hash completi rimandati** (Fase 3, P11; docs/fase3-progetto.md §2.1, riga "Impronta"): le copie presenti sul
   * telefono, con un `_ID` in cache, di versioni **senza hash completo** piu' grandi di [minSize] che hanno la stessa
   * impronta rapida (dimensione e hash rapido) di una versione di un **altro** media. Sono i media nati separati
   * (`KEEP_SEPARATE`) perche' leggere il file intero durante la lettura del telefono costava troppo: la manutenzione
   * in carica calcola l'hash completo e il catalogo decide. Le piu' vecchie prima, al massimo [limit].
   *
   * Solo una query: lo schema non cambia (l'esistenza del gemello usa l'indice `size, quick_hash`).
   *
   * **Audit 8 (Cantiere 2, zero doppioni).** Un media in un gruppo provvisorio `PROBABLE_DUPLICATE` (telefono↔NAS, NAS↔NAS) entra
   * **qualunque sia la sua dimensione**: il gruppo si risolve solo quando *tutti* i membri hanno l'hash completo, e una foto di 5 MB
   * nata prima della sua copia sul NAS non lo aveva mai (la lettura del telefono lo calcola solo quando le regole lo chiedono). Con
   * la soglia > [minSize] quel gruppo restava "da verificare" per sempre.
   */
  @Query(
    "SELECT l.* FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.location_type = 'phone' AND l.state = 'present' AND l.media_store_id IS NOT NULL " +
      "AND v.full_hash IS NULL " +
      "AND (v.size > :minSize OR EXISTS (SELECT 1 FROM media m JOIN media_group g ON g.group_id = m.group_id " +
      "WHERE m.media_id = v.media_id AND g.kind = 'probable_duplicate')) " +
      "AND EXISTS (SELECT 1 FROM media_version o WHERE o.size = v.size AND o.quick_hash = v.quick_hash " +
      "AND o.media_id != v.media_id) " +
      "ORDER BY l.location_id LIMIT :limit",
  )
  suspend fun deferredFullHashes(minSize: Long, limit: Int): List<MediaLocationEntity>

  /** I media con almeno una copia in una share: sono gli unici toccati da un cambio della sua area. */
  @Query(
    "SELECT DISTINCT v.media_id FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.location_type = 'nas' AND l.account_id = :account AND l.share_key = :shareKey",
  )
  suspend fun mediaIdsInShare(account: String, shareKey: String): List<String>

  // --- v3: il NAS (docs/fase4-progetto.md §2.3) ------------------------------------------------------------------

  /**
   * I file noti (presenti o non raggiungibili, **non** gli assenti) che stanno direttamente in una cartella del NAS
   * ([folderKey] = `Location.Nas.folderKey`): la scansione li confronta con l'elenco della cartella (scorciatoia del
   * timbro, D9, E-N5). Nessun ordine: chi chiama li mette in una mappa per chiave di posto.
   */
  @Query(KNOWN_IN_FOLDER_SQL)
  suspend fun knownInFolder(folderKey: String): List<MediaLocationEntity>

  /** Quanti file presenti ha una share nel catalogo (le soglie del congelamento, D10). */
  @Query(COUNT_PRESENT_IN_SHARE_SQL)
  suspend fun countPresentInShare(account: String, shareKey: String): Int

  /**
   * Le posizioni di una share che un giro completo iniziato a [epoch] non ha visto: presenti o non raggiungibili con
   * `last_seen_at` precedente. Le viste meno di recente prima, al massimo [limit] (indice `account_id, share_key,
   * last_seen_at`: nessun ordinamento in memoria).
   */
  @Query(NOT_SEEN_IN_SHARE_SQL)
  suspend fun notSeenInShareSince(account: String, shareKey: String, epoch: Long, limit: Int): List<MediaLocationEntity>

  /** Le posizioni presenti di una share, al massimo [limit] (share non piu' accessibile, E-R10). */
  @Query(PRESENT_IN_SHARE_SQL)
  suspend fun presentInShare(account: String, shareKey: String, limit: Int): List<MediaLocationEntity>

  // --- P11: le operazioni della scansione aggiunte da P5 e quelle della replica (porte NasScanStore e ReplicaCatalog) ---

  /** Le posizioni della share con uno di questi `FileId` (E-N1), a qualunque percorso e in qualunque stato. */
  @Query("SELECT * FROM media_location WHERE account_id = :account AND share_key = :shareKey AND file_id IN (:fileIds) ORDER BY location_id")
  suspend fun byFileIds(account: String, shareKey: String, fileIds: List<Long>): List<MediaLocationEntity>

  /** Quante posizioni (presenti o non raggiungibili) della share non sono state viste dal giro iniziato a [epoch] (D10). */
  @Query(
    "SELECT COUNT(*) FROM media_location WHERE account_id = :account AND share_key = :shareKey " +
      "AND state IN ('present', 'unavailable') AND last_seen_at < :epoch",
  )
  suspend fun countNotSeenInShare(account: String, shareKey: String, epoch: Long): Int

  /**
   * Le posizioni non assenti sotto una cartella: quelle direttamente dentro ([exact]) e quelle nelle sottocartelle
   * (`folder_key` fra [lo] = `exact + "/"` e [hi] = `exact + "0"`, il carattere dopo `/`): un intervallo sull'indice.
   */
  @Query(
    "SELECT * FROM media_location WHERE (folder_key = :exact OR (folder_key > :lo AND folder_key < :hi)) AND state != 'absent'",
  )
  suspend fun underFolder(exact: String, lo: String, hi: String): List<MediaLocationEntity>

  /** I file presenti della share, versione corrente, per le unita' di lavoro della preparazione (D13). */
  @Query(NAS_WORK_ROWS_SQL)
  suspend fun nasWorkRows(account: String, shareKey: String): List<NasWorkRow>

  /**
   * R10 (revisione 4A): impronta rapida e dimensione delle posizioni del NAS non assenti (tutte le share, tutti gli account):
   * le miniature provvisorie di una chiave si tengono solo se qualcuna la usa ancora.
   */
  @Query(
    "SELECT v.quick_hash AS quickHash, l.size AS size FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.share_key IS NOT NULL AND l.state != 'absent' AND v.quick_hash IS NOT NULL",
  )
  suspend fun liveNasFingerprints(): List<NasFingerprintRow>

  /** Tutte le posizioni della share per l'account (qualunque stato): la replica le confronta per percorso. */
  @Query("SELECT * FROM media_location WHERE account_id = :account AND share_key = :shareKey")
  suspend fun inShare(account: String, shareKey: String): List<MediaLocationEntity>

  companion object {
    const val KNOWN_IN_FOLDER_SQL: String = "SELECT * FROM media_location WHERE folder_key = :folderKey AND state != 'absent'"

    const val COUNT_PRESENT_IN_SHARE_SQL: String =
      "SELECT COUNT(*) FROM media_location WHERE account_id = :account AND share_key = :shareKey AND state = 'present'"

    const val NOT_SEEN_IN_SHARE_SQL: String =
      "SELECT * FROM media_location WHERE account_id = :account AND share_key = :shareKey " +
        "AND state IN ('present', 'unavailable') AND last_seen_at < :epoch ORDER BY last_seen_at, location_id LIMIT :limit"

    const val NAS_WORK_ROWS_SQL: String =
      "SELECT l.location_id AS locationId, l.nas_path AS path, l.size AS size, l.modified_at AS modifiedAt, " +
        "l.file_id AS fileId, v.version_id AS versionId, v.media_id AS mediaId, v.quick_hash AS quickHash, m.kind AS kind, " +
        "m.source AS source, m.local_day AS localDay, vm.mime_type AS mime FROM media_location l " +
        "JOIN media_version v ON v.version_id = l.version_id JOIN media m ON m.media_id = v.media_id " +
        "LEFT JOIN version_metadata vm ON vm.version_id = v.version_id " +
        "WHERE l.account_id = :account AND l.share_key = :shareKey AND l.state = 'present' AND m.current_version_id = v.version_id"

    const val PRESENT_IN_SHARE_SQL: String =
      "SELECT * FROM media_location WHERE account_id = :account AND share_key = :shareKey AND state = 'present' " +
        "ORDER BY last_seen_at, location_id LIMIT :limit"
  }
}

@Dao
interface NasShareDao {

  @Upsert
  suspend fun upsert(share: NasShareEntity)

  @Query("SELECT * FROM nas_share")
  suspend fun all(): List<NasShareEntity>
}

/** Una riga di [LocationDao.liveNasFingerprints]. */
data class NasFingerprintRow(val quickHash: String, val size: Long)

/** Una riga di [LocationDao.nasWorkRows]. */
data class NasWorkRow(
  val locationId: Long,
  val path: String,
  val size: Long,
  val modifiedAt: Long,
  val fileId: Long?,
  val versionId: String,
  val mediaId: String,
  val quickHash: String?,
  val kind: String,
  val source: String,
  val localDay: Int?,
  val mime: String?,
)
