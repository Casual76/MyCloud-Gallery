package dev.pampa.mycloudgallery.core.backup.free

import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.nas.contract.NasError
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.util.Locale

// Cantiere 4 (decisione A2 di Alessio, `docs/decisioni.md` D21 aggiornata, L39): i TIMBRI delle copie private, **in blocco per cartella**. La
// verifica di "Libera spazio" non rilegge piu' i GB byte per byte (16 MB/s): per una copia gia' verificata dal backup (`verified_at`) basta che il
// timbro sul NAS (dimensione, data, `fileId`) sia ancora quello registrato. Il timbro si chiede con **un elenco della cartella** (`QUERY_DIRECTORY`)
// quando la cartella ha piu' copie da guardare, con uno `stat` per copia quando sono poche (un elenco di 9.000 voci per 2 file costerebbe di piu').
//
// Fallire chiusi: un nome che l'elenco non riporta identico (normalizzazione Unicode, elenco troncato a 200.000 voci) si chiede con uno `stat`,
// mai dato per assente o presente a occhio; un errore del NAS che non sia "non c'e'" fa rispondere null (E-B9: nessuna decisione senza il NAS).
// Solo letture. Nessun nome, percorso o share esce di qui nei messaggi.

/**
 * I timbri di adesso di un gruppo di copie del NAS, in blocco per cartella.
 *
 * @param listFrom da quante copie nella stessa cartella conviene un elenco della cartella invece di uno `stat` per copia.
 */
internal class FolderStamps(
  private val reader: NasMediaReader,
  private val purpose: Purpose,
  private val listFrom: Int = DEFAULT_LIST_FROM,
) {

  init {
    require(listFrom >= 1) { "Soglia dell'elenco non valida." }
  }

  /** Una copia da guardare: share e percorso del file. */
  data class Copy(val share: String, val path: SharePath) {
    override fun toString(): String = "FolderStamps.Copy"
  }

  /** L'esito di una domanda al NAS per una copia. */
  private sealed interface Probe {
    /** Il timbro di adesso; null = la copia non c'e' (o e' una cartella). */
    class Seen(val stamp: NasStamp?) : Probe

    /** Il NAS non risponde (rete, sessione, permessi): nessuna decisione. */
    data object Down : Probe
  }

  /**
   * Il timbro di adesso di ogni copia di [copies]: null nella mappa = la copia non c'e' piu' (o e' diventata una cartella). L'intera risposta e'
   * null se il NAS non risponde: chi chiama non decide niente (E-B9).
   */
  suspend fun stampsOf(copies: Collection<Copy>): Map<Copy, NasStamp?>? {
    val out = HashMap<Copy, NasStamp?>()
    val byFolder = copies.distinct().groupBy { Folder(it.share.lowercase(Locale.ROOT), it.path.parent()) }
    for ((folder, group) in byFolder) {
      if (group.size < listFrom) {
        for (copy in group) {
          when (val probe = stat(copy)) {
            Probe.Down -> return null
            is Probe.Seen -> out[copy] = probe.stamp
          }
        }
        continue
      }
      // Un elenco solo per la cartella: le voci con il nome esatto di una copia cercata danno il suo timbro.
      val wanted = group.mapTo(HashSet()) { it.path.name }
      val found = HashMap<String, NasStamp>()
      val listed = reader.list(group.first().share, folder.dir, purpose) { page ->
        for (entry in page) {
          if (!entry.isDirectory && entry.name in wanted) found[entry.name] = entry.stamp
        }
      }
      when (listed) {
        is NasResult.Err -> {
          // La cartella non c'e' piu': nessuna delle sue copie c'e'. Ogni altro errore: il NAS non risponde.
          if (listed.error != NasError.NotFound) return null
          for (copy in group) out[copy] = null
          continue
        }
        is NasResult.Ok -> Unit
      }
      for (copy in group) {
        val stamp = found[copy.path.name]
        if (stamp != null) {
          out[copy] = stamp
          continue
        }
        // Non riportata con il nome esatto: lo dice uno stat, per certo.
        when (val probe = stat(copy)) {
          Probe.Down -> return null
          is Probe.Seen -> out[copy] = probe.stamp
        }
      }
    }
    return out
  }

  private suspend fun stat(copy: Copy): Probe = when (val st = reader.stat(copy.share, copy.path, purpose)) {
    is NasResult.Err -> if (st.error == NasError.NotFound) Probe.Seen(null) else Probe.Down
    is NasResult.Ok -> Probe.Seen(st.value?.takeIf { !it.isDirectory }?.stamp)
  }

  /** Una cartella di una share (le share si confrontano senza maiuscole, come Samba); [dir] null = la radice della share. */
  private data class Folder(val share: String, val dir: SharePath?)

  companion object {
    /** Da 4 copie nella stessa cartella in su, un elenco della cartella; sotto, uno `stat` per copia. */
    const val DEFAULT_LIST_FROM: Int = 4
  }
}
