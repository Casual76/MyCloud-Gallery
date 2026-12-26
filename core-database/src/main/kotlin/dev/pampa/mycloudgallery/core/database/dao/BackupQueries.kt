package dev.pampa.mycloudgallery.core.database.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import dev.pampa.mycloudgallery.core.database.CatalogBackupKind
import dev.pampa.mycloudgallery.core.database.CatalogCandidateCursor
import dev.pampa.mycloudgallery.core.database.CatalogSource
import dev.pampa.mycloudgallery.core.model.MediaSource

/**
 * Le query dinamiche del backup (Fase 5A, P1; docs/modello-dati.md §12): il testo dipende dalle sorgenti scelte e dagli
 * identificativi chiesti, quindi non possono essere costanti di un `@Query`. Sono qui, **pubbliche**, perche' i test ne guardano
 * il piano (`EXPLAIN QUERY PLAN`: indice usato, nessun `USE TEMP B-TREE`) sullo stesso testo che il catalogo esegue.
 *
 * Tutti i valori viaggiono come parametri legati: nessun testo dell'utente (percorsi, nomi) entra nell'SQL.
 */
object BackupQueries {

  /** Quanti identificativi per `IN (...)` (come [TimelineIndexDao.MAX_IDS]: SQLite su API 29 accetta 999 variabili). */
  const val MAX_IDS: Int = TimelineIndexDao.MAX_IDS

  private const val NAS_COPY_COLUMNS: String =
    "l.location_id AS location_id, v.media_id AS media_id, l.version_id AS version_id, l.share_name AS share_name, " +
      "l.nas_path AS nas_path, l.size AS size, l.modified_at AS modified_at, l.file_id AS file_id, v.full_hash AS full_hash, " +
      "l.verified_at AS verified_at, v.quick_hash AS quick_hash, 0 AS local_day"

  /** Le sorgenti tradotte in condizioni: i codici di `MediaSource` e le cartelle (volume, percorso relativo). */
  private class SourceFilter(sources: Collection<CatalogSource>) {
    val mediaSources: List<String> = buildList {
      if (CatalogSource.Camera in sources) add(MediaSource.CAMERA.code)
      if (CatalogSource.Screenshots in sources) add(MediaSource.SCREENSHOT.code)
    }
    val folders: List<CatalogSource.Folder> = sources.filterIsInstance<CatalogSource.Folder>().distinct()

    /** Le cartelle della fotocamera e degli screenshot, se scelti: conta anche dove sta il file, non solo il tipo del media (che e' della prima copia letta). */
    private val typeFolders: List<String> = sources.flatMap { it.typeFolders }.distinct()
    val isEmpty: Boolean get() = mediaSources.isEmpty() && folders.isEmpty()

    /** `m.source IN (...)`, o `0` se nessuna sorgente e' per `MediaSource`. */
    fun mediaClause(m: String, args: MutableList<Any?>): String {
      if (mediaSources.isEmpty()) return "0"
      args.addAll(mediaSources)
      return "$m.source IN (${mediaSources.joinToString(",") { "?" }})"
    }

    /** La riga [l] del telefono sta in una cartella scelta o in una di quelle dei tipi scelti ([typeFolders]; `LIKE` non distingue le maiuscole), o `0`. */
    fun folderClause(l: String, args: MutableList<Any?>, indexed: Boolean = false): String {
      val chosen = chosenClause(l, args, indexed)
      args.addAll(typeFolders.map { "$it%" })
      return if (typeFolders.isEmpty()) chosen else typeFolders.joinToString(" OR ", "($chosen OR ", ")") { "$l.relative_path LIKE ?" }
    }

    /** `(l.volume = ? AND l.relative_path = ?) OR ...`, o `0`. */
    fun chosenClause(l: String, args: MutableList<Any?>, indexed: Boolean): String {
      if (folders.isEmpty()) return "0"
      // Una query puo' ripetere la selezione due volte e aggiungere le cartelle escluse.
      // Oltre 128 cartelle usiamo un solo parametro, anche su SQLite con limite 999.
      // Hex UTF-8 rende i delimitatori inequivoci e mantiene il confronto esatto (anche Unicode).
      if (folders.size > 128) {
        args += folders.joinToString("", "|") { hex(it.volume) + ":" + hex(it.relativePath) + "|" }
        return "instr(?, '|' || hex($l.volume) || ':' || hex($l.relative_path) || '|') > 0"
      }
      folders.forEach {
        args += it.volume
        args += it.relativePath
      }
      val column = if (indexed) l else "+$l"
      return folders.joinToString(" OR ", "(", ")") { "($column.volume = ? AND $column.relative_path = ?)" }
    }

    private fun hex(value: String): String = buildString {
      val digits = "0123456789ABCDEF"
      for (byte in value.toByteArray(Charsets.UTF_8)) {
        val unsigned = byte.toInt() and 255
        append(digits[unsigned ushr 4]); append(digits[unsigned and 15])
      }
    }
  }

  /**
   * I candidati del backup (`MediaCatalog.backupCandidates`): una pagina per `sort_time` decrescente, dall'indice
   * (`backup_todo`, `sort_time`, `media_id`): si scorrono **solo** i candidati, mai l'intera libreria, e non si ordina in memoria.
   * Per ogni media si sceglie la prima riga del telefono (la piu' vecchia per identita') che sia **presente**, con un `_ID` valido per
   * la versione attuale del MediaStore (E-P22), in una sorgente scelta e senza una copia privata verificata della sua versione, o la cui
   * rilettura non e' riuscita (`MediaCatalog.markPhoneCopy`: si rilegge). **Qualunque** versione, non solo l'originale e la corrente: ogni
   * file del telefono va protetto (`SafetyRules.protectedVersions`). Null se non ci sono sorgenti.
   */
  fun candidates(
    me: String,
    sources: Collection<CatalogSource>,
    kind: CatalogBackupKind,
    after: CatalogCandidateCursor?,
    limit: Int,
  ): SupportSQLiteQuery? {
    val filter = SourceFilter(sources)
    if (filter.isEmpty) return null
    val args = ArrayList<Any?>()
    val sql = StringBuilder()
    sql.append(
      "SELECT m.media_id AS media_id, m.sort_time AS sort_time, m.kind AS kind, m.source AS source, m.local_day AS local_day, " +
        "m.cell_flags AS cell_flags, v.version_id AS version_id, v.size AS version_size, v.quick_hash AS quick_hash, " +
        "(v.kind = 'original') AS is_original, l.volume AS volume, l.media_store_id AS media_store_id, " +
        "l.media_store_version AS media_store_version, l.relative_path AS relative_path, l.display_name AS display_name, " +
        "l.size AS stamp_size, l.modified_at AS stamp_modified_at, l.generation AS stamp_generation, " +
        "(md.taken_at_utc IS NULL OR md.taken_confidence = 'estimated') AS date_estimated " +
        "FROM media m JOIN media_location l ON l.location_id = (" +
        "SELECT MIN(l2.location_id) ${toSend(filter, me, args)}) " +
        "JOIN media_version v ON v.version_id = l.version_id LEFT JOIN version_metadata md ON md.version_id = v.version_id " +
        "WHERE m.backup_todo = 1 AND m.kind ${if (kind == CatalogBackupKind.VIDEOS) "= 'video'" else "!= 'video'"} ",
    )
    if (after != null) {
      sql.append("AND m.sort_time <= ? AND (m.sort_time < ? OR m.media_id < ?) ")
      args += after.sortTime
      args += after.sortTime
      args += after.mediaId.value
    }
    sql.append("ORDER BY m.sort_time DESC, m.media_id DESC LIMIT ?")
    args += limit
    return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
  }

  /**
   * I conteggi per stato di sicurezza dei media propri delle sorgenti (`MediaCatalog.safetyCounts`). Null se non ci sono sorgenti. Con [outside]
   * non conta i media che hanno una posizione del telefono in una di quelle cartelle ([inSources]).
   */
  fun safetyByStatus(me: String, sources: Collection<CatalogSource>, outside: Collection<CatalogSource> = emptyList()): SupportSQLiteQuery? {
    val filter = SourceFilter(sources)
    if (filter.isEmpty) return null
    val args = ArrayList<Any?>()
    val where = inSources(filter, args, outside) + actionableSource(filter, me, args)
    args.add(0, me)
    return SimpleSQLiteQuery(
      "SELECT m.safety AS status, COUNT(*) AS count FROM media m WHERE m.owner_account = ? AND $where GROUP BY m.safety",
      args.toTypedArray(),
    )
  }

  /**
   * D-9, D-11 (prove sul campo): i byte da caricare dei media propri delle sorgenti che aspettano il backup senza una copia sul NAS (`no_nas_copy`,
   * gli stessi di [safetyByStatus]) e senza un problema che li ferma: la dimensione delle versioni che un giro manderebbe ([toSend]). Null se non ci sono sorgenti.
   * Prima la pagina diceva "Da caricare: 0 B" con 296 media in coda: i byte venivano solo dal diario, che ha gli elementi di un giro alla volta.
   */
  fun queuedBytes(me: String, sources: Collection<CatalogSource>): SupportSQLiteQuery? {
    val filter = SourceFilter(sources)
    if (filter.isEmpty) return null
    val args = ArrayList<Any?>()
    args += me
    return SimpleSQLiteQuery(
      "SELECT COALESCE(SUM(v.size), 0) FROM media m CROSS JOIN media_version v ON v.media_id = m.media_id " +
        "WHERE m.owner_account = ? AND m.safety = 'no_nas_copy' AND EXISTS (SELECT 1 ${toSend(filter, me, args)} AND v2.version_id = v.version_id) " +
        "AND NOT EXISTS (SELECT 1 FROM backup_problem p WHERE p.media_id = m.media_id AND p.marks_cell = 1)",
      args.toTypedArray(),
    )
  }

  /** I problemi del backup per codice dei media propri delle sorgenti (`MediaCatalog.safetyCounts`). Null se non ci sono sorgenti. */
  fun problemsByCode(me: String, sources: Collection<CatalogSource>, outside: Collection<CatalogSource> = emptyList()): SupportSQLiteQuery? {
    val filter = SourceFilter(sources)
    if (filter.isEmpty) return null
    val args = ArrayList<Any?>()
    // Il `+`: si parte dai problemi, e l'elenco dei media delle sorgenti si prepara solo se ce n'e' almeno uno.
    val where = inSources(filter, args, outside, id = "+m.media_id") + actionableSource(filter, me, args)
    args.add(0, me)
    return SimpleSQLiteQuery(
      // I problemi sono pochi: partire dai media riesegue i predicati di cartella per tutta la libreria, anche senza problemi.
      "SELECT p.code AS code, COUNT(*) AS count FROM backup_problem p CROSS JOIN media m ON m.media_id = p.media_id " +
        "WHERE m.owner_account = ? AND $where GROUP BY p.code",
      args.toTypedArray(),
    )
  }

  /**
   * 1.1.1, una volta sola (`MediaCatalog.recheckPhoneVersions`): i media segnati "al sicuro" con una versione ne' originale ne' corrente che e' ancora
   * un file del telefono, che la regola di prima non guardava. Si parte dalle modifiche (l'indice di `parent_version_id`), non da tutta la libreria.
   */
  const val MIDDLE_VERSIONS_ON_PHONE_SQL: String =
    "SELECT v.media_id FROM media_version v CROSS JOIN media m ON m.media_id = v.media_id " +
      "WHERE v.parent_version_id > '' AND v.version_id != m.current_version_id AND v.kind != 'original' AND +m.safety = 'safe' " +
      "AND EXISTS (SELECT 1 FROM media_location l WHERE l.version_id = v.version_id AND l.location_type = 'phone' AND l.state != 'absent')"

  /**
   * **Che cosa manda un giro**, scritto una volta sola: i file del telefono (`l2`) del media `m`, di qualunque versione (`v2`), in una sorgente scelta e senza una
   * copia privata verificata della loro versione, o la cui rilettura non e' riuscita. Lo usano i candidati, la coda (quanti e quanti byte) e la singola foto:
   * «da salvare» e' solo cio' che un giro prenderebbe. Con [readable] solo i file che il MediaStore di adesso sa aprire.
   */
  private fun toSend(filter: SourceFilter, me: String, args: MutableList<Any?>, readable: Boolean = true): String {
    val media = filter.mediaClause("m", args)
    val folders = filter.folderClause("l2", args)
    args += me
    val here = if (!readable) "+l2.state != 'absent'" else "+l2.state = 'present' AND l2.media_store_id IS NOT NULL " +
      "AND EXISTS (SELECT 1 FROM media_store_cursor c WHERE c.volume = l2.volume AND c.ms_version = l2.media_store_version)"
    return "FROM media_version v2 CROSS JOIN media_location l2 ON l2.version_id = v2.version_id " +
      "WHERE v2.media_id = m.media_id AND +l2.location_type = 'phone' AND $here AND ($media OR $folders) " +
      "AND (NOT EXISTS (SELECT 1 FROM media_location n JOIN nas_share s ON s.account_id = n.account_id AND s.share_key = n.share_key " +
      "WHERE n.version_id = v2.version_id AND +n.location_type = 'nas' AND +n.state = 'present' AND +n.verified_at IS NOT NULL " +
      "AND v2.full_hash IS NOT NULL AND +n.account_id = ? AND s.area = 'private') " +
      "OR EXISTS (SELECT 1 FROM nas_copy_mismatch x WHERE x.location_id = l2.location_id AND x.size = l2.size AND x.modified_at = l2.modified_at))"
  }

  /** Il media [id] ha un file che il backup salva e che a casa non c'e' ancora (`MediaCatalog.awaitsBackup`). Null se non ci sono sorgenti. */
  fun awaitsBackup(me: String, id: String, sources: Collection<CatalogSource>): SupportSQLiteQuery? {
    val filter = SourceFilter(sources)
    if (filter.isEmpty) return null
    val args = arrayListOf<Any?>(id)
    return SimpleSQLiteQuery("SELECT COUNT(*) FROM media m WHERE m.media_id = ? AND EXISTS (SELECT 1 ${toSend(filter, me, args, readable = false)})", args.toTypedArray())
  }

  /** Senza una copia sul NAS conta solo cio' che un giro manderebbe: non le assenze storiche, ne' una versione che sta solo fuori dalle cartelle scelte. */
  private fun actionableSource(filter: SourceFilter, me: String, args: MutableList<Any?>): String =
    " AND (m.safety != 'no_nas_copy' OR EXISTS (SELECT 1 ${toSend(filter, me, args)}))"

  /**
   * Il media appartiene a una sorgente: per `MediaSource`, o con una posizione del telefono in una delle cartelle, comprese quelle della fotocamera e
   * degli screenshot. Con [outside] (le altre sorgenti scelte, per le righe della fotocamera e degli screenshot della pagina Backup) **non** ci appartiene
   * un media dell'altro tipo, ne' uno con una posizione del telefono in una cartella scelta: quella vince sul tipo (O-2, come il piano).
   *
   * Pacchetto F (12/11, prove sul campo): per `MediaSource` solo i media che **questo telefono ha avuto** ([ON_THIS_PHONE], la regola del
   * guardiano D2), come gia' per le cartelle. Il tipo si decide anche dal nome del file, e la lettura del NAS lo decide per i file del NAS: i vecchi
   * "Screenshot_..." dell'area privata finivano nella riga "Screenshot" senza che il backup del telefono potesse salvarli (copie mai rilette,
   * "in coda" per sempre, e media rimasti senza posizioni dopo la deduplica: sul telefono dell'utente, con ogni probabilita', i 1.340 "da salvare"
   * contro 503 "in coda"). La riga e l'anello non arrivavano mai al 100%.
   */
  private fun inSources(filter: SourceFilter, args: MutableList<Any?>, outside: Collection<CatalogSource> = emptyList(), id: String = "m.media_id"): String {
    val media = filter.mediaClause("sm", args)
    val folders = filter.folderClause("l", args)
    val uploaded = filter.mediaClause("bm", args)
    // Una lettura sola delle righe del telefono, dall'indice del volume, poi per chiave.
    val belongs = "$id IN (SELECT v.media_id FROM media_location l CROSS JOIN media_version v ON v.version_id = l.version_id " +
      "CROSS JOIN media sm ON sm.media_id = v.media_id WHERE l.location_type = 'phone' AND l.volume > '' AND ($media OR $folders) " +
      "UNION SELECT pb.media_id FROM backup_item pb JOIN media bm ON bm.media_id = pb.media_id WHERE pb.kind = 'new_copy' AND $uploaded)"
    val excluded = SourceFilter(outside)
    if (excluded.isEmpty) return belongs
    val otherType = excluded.mediaClause("m", args)
    val chosen = excluded.chosenClause("x", args, indexed = true)
    return "($belongs AND NOT $otherType AND m.media_id NOT IN (SELECT xv.media_id FROM media_version xv JOIN media_location x ON x.version_id = xv.version_id " +
      "WHERE x.location_type = 'phone' AND $chosen))"
  }

  /**
   * D8, le copie private con la stessa dimensione (e lo stesso `qh1`, se noto) dell'**area privata** [shareKey] del proprietario
   * [me], in qualunque cartella (`MediaCatalog.privateCopies`). Dall'indice (`size`, `quick_hash`) di `media_version`. Mai
   * un'altra area privata (l'account e la share sono quelli chiesti), mai l'area comune.
   */
  fun privateCopies(me: String, shareKey: String, size: Long, quickHash: String?, limit: Int): SupportSQLiteQuery {
    val args = ArrayList<Any?>()
    args += size
    if (quickHash != null) args += quickHash
    args += me
    args += shareKey
    args += limit
    return SimpleSQLiteQuery(
      // CROSS JOIN: si parte sempre dalle versioni con quella dimensione (indice `size`, `quick_hash`) e si scende per `version_id`;
      // senza statistiche il piano partirebbe dalle 100.000 copie della share. I `+` tolgono gli altri indici dalla scelta.
      "SELECT $NAS_COPY_COLUMNS FROM media_version v CROSS JOIN media_location l ON l.version_id = v.version_id " +
        "WHERE v.size = ? ${if (quickHash != null) "AND v.quick_hash = ? " else ""}" +
        "AND +l.location_type = 'nas' AND +l.state = 'present' AND +l.account_id = ? AND +l.share_key = ? " +
        "AND EXISTS (SELECT 1 FROM nas_share s WHERE s.account_id = l.account_id AND s.share_key = l.share_key AND s.area = 'private') " +
        "LIMIT ?",
      args.toTypedArray(),
    )
  }

  /** Le copie private di [shareKey] mai rilette, con l'hash della versione noto: dall'indice (`account_id`, `share_key`, `verified_at`). */
  fun unverified(me: String, shareKey: String, limit: Int): SupportSQLiteQuery = SimpleSQLiteQuery(UNVERIFIED_SQL, arrayOf(me, shareKey, limit))

  /** La riverifica a rotazione: le copie private di [shareKey] gia' verificate, dalla verifica piu' vecchia, dall'indice di `verified_at`. */
  fun rotation(me: String, shareKey: String, limit: Int): SupportSQLiteQuery = SimpleSQLiteQuery(ROTATION_SQL, arrayOf(me, shareKey, limit))

  /** Le copie del NAS dell'account di versioni senza hash completo con la fase `FULL_HASH` in coda (le piu' vecchie prima). */
  fun fullHash(me: String, limit: Int): SupportSQLiteQuery = SimpleSQLiteQuery(FULL_HASH_SQL, arrayOf(me, limit))

  /** Le copie private di [shareKey] dei media [ids] (al massimo [MAX_IDS]): la verifica sul momento. */
  fun onTheSpot(me: String, shareKey: String, ids: List<String>, limit: Int): SupportSQLiteQuery {
    require(ids.isNotEmpty() && ids.size <= MAX_IDS) { "Da 1 a $MAX_IDS identificativi per una sola query." }
    // I parametri sono nell'ordine del testo: gli identificativi, l'account, la share, il tetto.
    return SimpleSQLiteQuery(
      "SELECT $NAS_COPY_COLUMNS FROM media_version v CROSS JOIN media_location l ON l.version_id = v.version_id " +
        "WHERE v.media_id IN (${ids.joinToString(",") { "?" }}) AND +l.account_id = ? AND +l.share_key = ? " +
        "AND +l.location_type = 'nas' AND +l.state = 'present' LIMIT ?",
      (ids + listOf(me, shareKey)).toTypedArray<Any?>() + limit,
    )
  }

  /**
   * D9: i media propri con la sola copia nell'area **comune** (`only_common_copy`), una riga per versione da proteggere senza
   * copia privata (esistente) e con una copia comune presente (la piu' vecchia per identita'). [ids] null = tutti.
   *
   * Campo, gruppo A (D2, risposta Q4 (b)): con [ids] null (il guardiano di sottofondo, `GuardScope.All`) solo i media che **questo telefono ha
   * avuto**: una posizione del telefono (presente o assente) o un elemento `new_copy` del diario (il backup li ha caricati da qui). La copia
   * privata nasce "quando sparisce la copia del telefono": un media che non e' mai stato sul telefono (messo sul NAS dal PC e poi spostato
   * nell'area comune) non ha una copia del telefono che possa sparire, e resta protetto dai 30 giorni del cestino (L44). Con [ids] (prima di
   * "Libera spazio" e di "Elimina solo dal telefono") si chiede per quei media e basta.
   */
  fun onlyCommonCopies(me: String, ids: List<String>?, limit: Int): SupportSQLiteQuery {
    require(ids == null || ids.size <= MAX_IDS) { "Troppi identificativi per una sola query." }
    val args = ArrayList<Any?>()
    args += me
    if (ids != null) args.addAll(ids)
    args += me
    args += limit
    return SimpleSQLiteQuery(
      "SELECT l.location_id AS location_id, m.media_id AS media_id, l.version_id AS version_id, l.share_name AS share_name, " +
        "l.nas_path AS nas_path, l.size AS size, l.modified_at AS modified_at, l.file_id AS file_id, v.full_hash AS full_hash, " +
        "l.verified_at AS verified_at, v.quick_hash AS quick_hash, m.local_day AS local_day " +
        "FROM media m JOIN media_version v ON v.media_id = m.media_id AND (v.version_id = m.current_version_id OR v.kind = 'original' " +
        "OR EXISTS (SELECT 1 FROM media_location f WHERE f.version_id = v.version_id AND f.location_type = 'phone' AND f.state != 'absent')) " +
        "JOIN media_location l ON l.location_id = (SELECT MIN(c.location_id) FROM media_location c " +
        "JOIN nas_share cs ON cs.account_id = c.account_id AND cs.share_key = c.share_key " +
        "WHERE c.version_id = v.version_id AND c.location_type = 'nas' AND c.state = 'present' AND cs.area = 'common') " +
        "WHERE m.safety = 'only_common_copy' AND m.owner_account = ? " +
        (if (ids != null) "AND m.media_id IN (${ids.joinToString(",") { "?" }}) " else FORMER_PHONE_MEDIA) +
        "AND NOT EXISTS (SELECT 1 FROM media_location p JOIN nas_share ps ON ps.account_id = p.account_id AND ps.share_key = p.share_key " +
        "WHERE p.version_id = v.version_id AND p.location_type = 'nas' AND p.state != 'absent' AND ps.area = 'private' " +
        "AND p.account_id = ?) LIMIT ?",
      args.toTypedArray(),
    )
  }

  /**
   * Campo, gruppo A (D2): il media e' stato su questo telefono (una sua posizione del telefono, anche assente, o un suo caricamento dal telefono).
   * Sul media `m`; gli alias `pv`, `pl`, `pb` sono solo suoi.
   */
  private const val ON_THIS_PHONE: String =
    "(EXISTS (SELECT 1 FROM media_version pv JOIN media_location pl ON pl.version_id = pv.version_id " +
      "WHERE pv.media_id = m.media_id AND pl.location_type = 'phone') " +
      "OR EXISTS (SELECT 1 FROM backup_item pb WHERE pb.media_id = m.media_id AND pb.kind = 'new_copy'))"

  private const val FORMER_PHONE_MEDIA: String = "AND $ON_THIS_PHONE "

  /**
   * Le copie private di una share mai rilette, con l'hash della versione noto. **Mai** quelle la cui rilettura non e' tornata (segnate
   * non integre sullo stesso timbro: `nas_copy_mismatch`) ne' quelle di un media con un problema che chiede l'utente: la stessa copia
   * rovinata non si rilegge a ogni giro.
   */
  const val UNVERIFIED_SQL: String =
    "SELECT $NAS_COPY_COLUMNS FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.account_id = ? AND l.share_key = ? AND l.verified_at IS NULL AND l.location_type = 'nas' AND l.state = 'present' " +
      "AND v.full_hash IS NOT NULL " +
      "AND NOT EXISTS (SELECT 1 FROM nas_copy_mismatch x WHERE x.location_id = l.location_id AND x.size = l.size AND x.modified_at = l.modified_at) " +
      "AND NOT EXISTS (SELECT 1 FROM backup_problem bp WHERE bp.media_id = v.media_id AND bp.marks_cell = 1) " +
      "ORDER BY l.location_id LIMIT ?"

  const val ROTATION_SQL: String =
    "SELECT $NAS_COPY_COLUMNS FROM media_location l JOIN media_version v ON v.version_id = l.version_id " +
      "WHERE l.account_id = ? AND l.share_key = ? AND l.verified_at IS NOT NULL AND l.location_type = 'nas' AND l.state = 'present' " +
      "ORDER BY l.verified_at, l.location_id LIMIT ?"

  const val FULL_HASH_SQL: String =
    "SELECT $NAS_COPY_COLUMNS FROM work_state w CROSS JOIN media m ON m.media_id = w.media_id " +
      "CROSS JOIN media_version v ON v.version_id = m.current_version_id CROSS JOIN media_location l ON l.version_id = v.version_id " +
      "WHERE w.stage = 'full_hash' AND w.status = 'pending' AND v.full_hash IS NULL AND +l.location_type = 'nas' " +
      "AND +l.state = 'present' AND +l.account_id = ? ORDER BY w.updated_at LIMIT ?"
}
