package dev.pampa.mycloudgallery.core.models.verify

import dev.pampa.mycloudgallery.core.common.files.Patience
import dev.pampa.mycloudgallery.core.common.files.StateFiles
import dev.pampa.mycloudgallery.core.models.contract.FileStat
import dev.pampa.mycloudgallery.core.models.contract.ModelSpec
import dev.pampa.mycloudgallery.core.models.store.ModelStore
import java.io.File
import java.io.IOException

// IL REGISTRO DEI TIMBRI VERIFICATI (Cantiere 5B, audit 4): la verifica istantanea dei modelli da 157-370 MiB.
//
// Prima ogni `ModelFiles.open` rileggeva il modello per intero (SHA-256): uno o due secondi di disco e CPU a ogni ricerca o tappa del calcolo,
// e centinaia di MB di cache delle pagine su telefoni da 3-4 GB. Adesso, dopo una verifica COMPLETA andata bene, accanto al modello si scrive
// (atomicamente, `StateFiles`) il suo timbro `stat`: dispositivo, inode, dimensione, `ctime` e `mtime` (secondi e nanosecondi). All'apertura
// dopo, se il timbro del descrittore appena aperto coincide in OGNI campo con quello salvato, il modello e' quello verificato e si consegna
// senza rileggerlo. D16 resta intatto:
//  - qualunque riscrittura del file (anche sullo stesso inode, con la stessa dimensione) cambia `ctime` e `mtime`; una sostituzione cambia
//    inode; un cambio di permessi cambia `ctime`. La `ctime` non si puo' rimettere indietro da un'app (solo l'orologio del kernel la scrive);
//  - un timbro mancante, illeggibile, rovinato, di un'altra versione o di un'altra sorgente di `stat` vale "non combacia": verifica completa;
//  - **timbri "a rischio"** (come il "racy git"): se il timbro e' stato scritto entro [RACY_WINDOW_MS] dalla `ctime` registrata, una modifica
//    fatta nello stesso tic dell'orologio dei file potrebbe non aver cambiato i tempi. Quel timbro non basta: si verifica per intero e lo si
//    riscrive (piu' tardi, quindi da li' in poi valido). Costa al piu' una verifica in piu' subito dopo uno scaricamento;
//  - il timbro si toglie insieme al modello (`ModelStore.deleteVerified`, e `promote` che lo sostituisce) e con un modello rifiutato.
//
// Il file e' `models/meta/<sha256>.checked` (lo stesso nome del vecchio timbro del solo refresh: `removeUnlisted` lo riconosce gia'). Mai nei
// log: ne' il nome (contiene l'impronta) ne' il contenuto (`StateFiles` riceve un'etichetta fissa).

/** Il timbro `stat` di un file come lo registra il verificatore: [origin] dice chi l'ha letto (`F` = `fstat` del descrittore, `P` = NIO sul percorso). */
internal data class StampStat(val origin: Char, val stat: FileStat) {
  /** La `ctime` in millisecondi (per il controllo dei timbri a rischio). */
  val ctimeMillis: Long get() = stat.ctimeSeconds * 1_000L + stat.ctimeNanos / 1_000_000L

  companion object {
    const val FSTAT: Char = 'F'
    const val PORTABLE: Char = 'P'
  }
}

internal class VerifiedStamps(private val store: ModelStore) {

  fun file(spec: ModelSpec): File = store.stampFile(spec)

  /**
   * Vero se il timbro salvato per [spec] coincide **in ogni campo** con [current] (stessa sorgente di `stat`, dispositivo, inode, dimensione,
   * `ctime` e `mtime` al nanosecondo) e non e' a rischio. Un timbro assente, rovinato o di un altro formato: falso (si verifica per intero).
   */
  fun matches(spec: ModelSpec, current: StampStat): Boolean {
    if (current.stat.size != spec.sizeBytes) return false
    val file = file(spec)
    val saved = try {
      if (!file.isFile || file.length() > MAX_BYTES) return false
      parse(StateFiles.readText(file, Charsets.US_ASCII, label = LABEL, patience = Patience.NONE) ?: return false, spec)
    } catch (_: IOException) {
      null
    } catch (_: RuntimeException) {
      null
    } ?: return false
    if (saved != current) return false
    // Timbro a rischio: scritto troppo vicino alla `ctime` registrata (stesso tic dell'orologio dei file). La data del file del timbro e'
    // scritta dallo stesso orologio del kernel che scrive la `ctime` del modello (nessuna lettura dell'ora del telefono, D39).
    val writtenAt = file.lastModified()
    return writtenAt > 0L && writtenAt - current.ctimeMillis >= RACY_WINDOW_MS
  }

  /** Salva il timbro dopo una verifica completa riuscita. Un errore di scrittura non e' grave: alla prossima apertura si verifica per intero. */
  fun save(spec: ModelSpec, stamp: StampStat) {
    // Uno `stat` con un'altra dimensione non combacera' mai: nessun timbro (e quello di prima, se c'e', non vale gia' piu').
    if (stamp.stat.size != spec.sizeBytes) return
    try {
      StateFiles.writeText(file(spec), format(spec, stamp), Charsets.US_ASCII, label = LABEL)
    } catch (_: IOException) {
      // Senza timbro la prossima apertura rilegge il modello: piu' lenta, mai meno sicura.
    }
  }

  /** Toglie il timbro (modello rifiutato, tolto o sostituito). */
  fun clear(spec: ModelSpec) {
    StateFiles.delete(file(spec), label = LABEL)
  }

  internal companion object {
    /** Il formato del timbro: cambiarlo invalida tutti i timbri vecchi (si verifica per intero una volta). */
    const val VERSION: String = "v2"

    /** Un timbro scritto entro questo tempo dalla `ctime` registrata non basta (2 s copre anche i file system con i tempi a 2 s). */
    const val RACY_WINDOW_MS: Long = 2_000L

    /** Un timbro e' una riga di un centinaio di caratteri: un file piu' grande non e' un timbro. */
    const val MAX_BYTES: Long = 512L

    /** L'etichetta per i log di `StateFiles`: il nome vero del file contiene l'impronta del modello. */
    const val LABEL: String = "timbro-modello"

    fun format(spec: ModelSpec, stamp: StampStat): String {
      val s = stamp.stat
      return listOf(
        VERSION, stamp.origin.toString(), spec.sha256.hex, spec.sizeBytes, s.device, s.inode, s.size, s.ctimeSeconds, s.ctimeNanos,
        s.mtimeSeconds, s.mtimeNanos,
      ).joinToString(" ")
    }

    /** Il timbro letto, o null se non e' un timbro valido per [spec] (versione, impronta o dimensione diverse, campi mancanti o in piu'). */
    fun parse(text: String, spec: ModelSpec): StampStat? {
      val parts = text.trim().split(' ')
      if (parts.size != 11 || parts[0] != VERSION) return null
      val origin = parts[1].singleOrNull()?.takeIf { it == StampStat.FSTAT || it == StampStat.PORTABLE } ?: return null
      if (parts[2] != spec.sha256.hex || parts[3].toLongOrNull() != spec.sizeBytes) return null
      val n = parts.drop(4).map { it.toLongOrNull() ?: return null }
      return StampStat(origin, FileStat(device = n[0], inode = n[1], size = n[2], ctimeSeconds = n[3], ctimeNanos = n[4], mtimeSeconds = n[5], mtimeNanos = n[6]))
    }
  }
}
