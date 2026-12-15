package dev.pampa.mycloudgallery.backup

import dev.pampa.mycloudgallery.core.backup.contract.BackupSource
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.metadata.contract.SourceClassifier
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.feature.backup.contract.SourceNewestMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * I3 (fase I): le ultime foto di ogni sorgente del backup, per le copertine della pagina Backup e delle sue impostazioni («la nostra mostra
 * solo il testo»). Una lettura del catalogo **gia' scritto** (le righe del MediaStore che il catalogo ha letto, come [CatalogPhoneFolders]), dal
 * piu' recente, che si ferma quando ogni sorgente ha le sue; mai una seconda lettura del MediaStore.
 *
 * Solo lettura e solo identita': gli id possono essere di media nascosti o eliminati. Chi li mostra (`BackupCovers` di feature-backup) li passa
 * dalla Libreria visibile, che non contiene mai un nascosto, e chiede le miniature alla stessa cache della griglia. Nessuna decisione del backup
 * passa di qui. Le cartelle della fotocamera e degli screenshot si riconoscono dal percorso (O-2), come nelle impostazioni.
 */
class CatalogSourceNewest(private val database: GalleryDatabase) : SourceNewestMedia {

  /**
   * Wave A3 (5.2): prima le cartelle del telefono con una copia presente (poche righe, senza ordinare), riconosciute per sorgente dal percorso
   * (O-2); poi, **per ogni sorgente chiesta**, una query mirata sulle sue cartelle dal piu' recente con un `LIMIT`. Prima si leggevano in Kotlin
   * fino a 20.000 righe ordinate di tutta la libreria a ogni apertura della pagina.
   */
  override suspend fun newest(sources: List<BackupSource>, perSource: Int): Map<String, List<MediaId>> = withContext(Dispatchers.IO) {
    if (sources.isEmpty() || perSource <= 0) return@withContext emptyMap()
    val wanted = sources.mapTo(LinkedHashSet()) { it.id }
    val db = database.openHelper.readableDatabase
    val foldersOf = LinkedHashMap<String, MutableList<Pair<String, String>>>()
    db.query(
      "SELECT DISTINCT l.volume, l.relative_path FROM media_location l " +
        "WHERE l.location_type = 'phone' AND l.state = 'present' AND l.volume IS NOT NULL AND l.relative_path IS NOT NULL",
    ).use { c ->
      while (c.moveToNext()) {
        val volume = c.getString(0)
        val path = c.getString(1)
        val id = sourceIdOf(volume, path) ?: continue
        if (id in wanted) foldersOf.getOrPut(id) { ArrayList() } += volume to path
      }
    }
    val out = HashMap<String, List<MediaId>>()
    for ((id, folders) in foldersOf) {
      // (sort_time, media_id) dal piu' recente; un media con due copie nella stessa sorgente conta una volta.
      val found = ArrayList<Pair<Long, String>>()
      for (chunk in folders.chunked(MAX_FOLDERS_PER_QUERY)) {
        val args = ArrayList<Any?>()
        val where = chunk.joinToString(" OR ", "(", ")") { (volume, path) ->
          args += volume
          args += path
          "(l.volume = ? AND l.relative_path = ?)"
        }
        args += perSource + EXTRA_ROWS
        db.query(
          "SELECT m.media_id, m.sort_time FROM media m JOIN media_location l ON l.version_id = m.current_version_id " +
            "WHERE l.location_type = 'phone' AND l.state = 'present' AND $where " +
            "ORDER BY m.sort_time DESC, m.media_id DESC LIMIT ?",
          args.toTypedArray(),
        ).use { c ->
          while (c.moveToNext()) found += c.getLong(1) to c.getString(0)
        }
      }
      val list = ArrayList<MediaId>(perSource)
      for ((_, raw) in found.sortedWith(compareByDescending<Pair<Long, String>> { it.first }.thenByDescending { it.second })) {
        val media = runCatching { MediaId(raw) }.getOrNull() ?: continue
        if (media in list) continue
        list += media
        if (list.size == perSource) break
      }
      if (list.isNotEmpty()) out[id] = list
    }
    out
  }

  private fun sourceIdOf(volume: String, path: String): String? {
    if (volume.isBlank() || path.isBlank()) return null
    return when (SourceClassifier.folderOwner(path)) {
      MediaSource.CAMERA -> BackupSource.Camera.id
      MediaSource.SCREENSHOT -> BackupSource.Screenshots.id
      else -> BackupSource.Folder(volume, path).id
    }
  }

  private companion object {
    /** Cartelle per query (due parametri ciascuna: ben sotto i 999 di SQLite su API 29). */
    const val MAX_FOLDERS_PER_QUERY = 100

    /** Righe in piu' oltre al tetto per sorgente: lo stesso media con piu' copie nella stessa sorgente si conta una volta. */
    const val EXTRA_ROWS = 16
  }
}
