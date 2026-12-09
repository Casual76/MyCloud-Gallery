package dev.pampa.mycloudgallery.core.models.verify

import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.models.contract.FileStat
import dev.pampa.mycloudgallery.core.models.contract.FileStatReader
import dev.pampa.mycloudgallery.core.models.contract.ModelSpec
import dev.pampa.mycloudgallery.core.models.contract.ModelState
import dev.pampa.mycloudgallery.core.models.contract.ModelFailCode
import dev.pampa.mycloudgallery.core.models.contract.VerifiedModel
import dev.pampa.mycloudgallery.core.models.download.FileDigest
import dev.pampa.mycloudgallery.core.models.store.ModelStore
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.FileChannel
import kotlinx.coroutines.CancellationException

// La VERIFICA (docs/fase6-progetto.md §2.1, D16, E-A2, E-A11): dimensione ESATTA e SHA-256 di un modello, contro il catalogo
// fissato nell'app. Nessuna sorgente, nessuna intestazione, nessuna nota del NAS puo' dire "e' a posto": solo i byte letti qui.
//
// **Sullo stesso descrittore.** Il file si apre UNA volta, in sola lettura; dimensione (`fstat` sul descrittore) e SHA-256 si
// calcolano su quel descrittore, che poi si consegna al chiamante riportato all'inizio: un file sostituito dopo la verifica (una
// rinomina sul percorso) non e' piu' quello che il motore legge. Il descrittore resta aperto finche' il modello non si chiude.
//
// **Verifica istantanea (Cantiere 5B).** Dopo una verifica completa riuscita si salva il timbro `stat` del descrittore ([VerifiedStamps]):
// all'apertura dopo, se il timbro del descrittore appena aperto coincide in ogni campo (dispositivo, inode, dimensione, `ctime`, `mtime`) e non
// e' a rischio, il modello si consegna senza rileggerlo. Ogni riscrittura, sostituzione o cambio di permessi cambia il timbro: si verifica per
// intero come prima. Un file trovato scrivibile non usa mai il timbro. Dopo ogni lettura completa le pagine del modello escono dalla cache del
// kernel ([PageCacheAdvice]): su 3-4 GB di RAM non devono spingere fuori l'app.
//
// Chiamare solo con la cartella bloccata (`ModelStore.lock`) e fuori dal thread principale: una verifica completa di 370 MiB sono un paio di
// secondi.

internal class ModelVerifier(
  private val store: ModelStore,
  private val statReader: FileStatReader = FileStatReader.None,
  private val digest: suspend (FileChannel, Long) -> Sha256 = FileDigest::sha256,
  private val stamps: VerifiedStamps = VerifiedStamps(store),
  /** Le pagine lette dalla verifica completa escono dalla cache del kernel (`posix_fadvise`); nei test si conta. */
  private val dropPages: (FileDescriptor) -> Unit = PageCacheAdvice::drop,
  /**
   * Lo `stat` sul percorso per il timbro dove il lettore di `stat` non c'e' ([FileStatReader.None]: la JVM dei test). Con un lettore vero
   * (Android, `fstat` del descrittore) non si usa mai: il timbro viene solo dal descrittore.
   */
  private val portableStat: (File) -> FileStat? = PortableFileStat::read,
) {

  /** Quante aperture si sono consegnate col timbro, senza rileggere il modello (Diagnostica, test). */
  @Volatile var stampHits: Int = 0
    private set

  /** Quante verifiche complete (SHA-256 di tutto il file) sono state fatte (Diagnostica, test). */
  @Volatile var fullVerifications: Int = 0
    private set

  /**
   * All'avvio e dalla pagina Ricerca e modelli: lo stato del modello dice il vero. Con un timbro che combacia e' istantaneo; altrimenti si
   * verifica per intero (e si salva il timbro). Il modello aperto si richiude subito.
   */
  suspend fun refreshVerified(spec: ModelSpec) {
    (openVerified(spec) as? Opened.Verified)?.model?.close()
  }

  sealed interface Opened {
    /** Dimensione e impronta tornano: il modello e' pronto, con il suo descrittore. */
    class Verified(val model: VerifiedModel) : Opened

    /** Il file non c'e'. */
    data object Missing : Opened

    /** C'era ma non torna (dimensione o impronta): e' stato tolto, insieme ai programmi compilati (E-A11). */
    data object Rejected : Opened

    /** Un errore di lettura del disco: il file non si e' toccato (potrebbe essere passeggero). */
    data object Unreadable : Opened
  }

  /**
   * Apre e verifica `models/<sha256>`. Aggiorna lo stato (`Verifying`, poi `Ready`, o `Failed(VERIFY_FAILED)` se rifiutato). Il file
   * rifiutato si toglie subito (con il suo timbro), cosi' non puo' essere caricato per sbaglio da nessun altro percorso. Con un timbro che
   * combacia ([VerifiedStamps]) il modello si consegna senza rileggerlo; altrimenti verifica completa e timbro nuovo.
   */
  suspend fun openVerified(spec: ModelSpec): Opened {
    val file = store.finalFile(spec)
    val before = store.stateOf(spec.id)
    if (!file.isFile) {
      if (before is ModelState.Ready || before == ModelState.Verifying) store.set(spec.id, ModelState.Absent)
      return Opened.Missing
    }
    val stream = try {
      FileInputStream(file)
    } catch (e: IOException) {
      return Opened.Unreadable
    }
    var handedOver = false
    var verdict: Opened? = null
    var hashed = false
    try {
      store.set(spec.id, ModelState.Verifying)
      val channel = stream.channel
      // Un file scrivibile puo' essere stato toccato: non si fida di nessun timbro (e torna in sola lettura).
      val wasWritable = file.canWrite()
      if (wasWritable) file.setReadOnly()
      val startStat = try { statReader.stat(stream.fd) } catch (_: RuntimeException) { null }
      val startStamp = stampOf(startStat, file)
      // Verifica istantanea: stesso file, mai toccato da quando e' stato verificato per intero.
      if (!wasWritable && startStamp != null && channel.size() == spec.sizeBytes && stamps.matches(spec, startStamp)) {
        channel.position(0)
        val now = store.nanos()
        store.set(spec.id, ModelState.Ready(spec.sizeBytes, store.readSource(spec), now))
        val model = VerifiedModel(spec, file, now, onClose = { stream.close() }, descriptor = stream.fd, channel = channel, stat = startStat)
        handedOver = true
        stampHits++
        return Opened.Verified(model)
      }
      hashed = true
      fullVerifications++
      val hashOk = channel.size() == spec.sizeBytes && digest(channel, spec.sizeBytes) == spec.sha256
      if (hashOk) {
        channel.position(0)
        // D16, I1: il file verificato e' in sola lettura (anche quelli promossi da una versione precedente). Il cambio di permessi cambia la
        // `ctime`, quindi si fa PRIMA di prendere lo `stat` con cui `PATH_CHECKED` confrontera' il percorso.
        if (file.canWrite()) file.setReadOnly()
        val stat = try {
          statReader.stat(stream.fd)
        } catch (e: RuntimeException) {
          null
        }
        if (startStat != null && stat != null && startStat != stat) {
          store.set(spec.id, before)
          return Opened.Unreadable
        }
        // Il timbro solo se il file non e' cambiato durante la lettura (stesso timbro prima e dopo).
        val endStamp = stampOf(stat, file)
        if (startStamp != null && endStamp == startStamp) stamps.save(spec, endStamp)
        val now = store.nanos()
        store.set(spec.id, ModelState.Ready(spec.sizeBytes, store.readSource(spec), now))
        val model = VerifiedModel(spec, file, now, onClose = { stream.close() }, descriptor = stream.fd, channel = channel, stat = stat)
        handedOver = true
        verdict = Opened.Verified(model)
      }
    } catch (c: CancellationException) {
      store.set(spec.id, before)
      throw c
    } catch (e: IOException) {
      store.set(spec.id, before)
      return Opened.Unreadable
    } finally {
      if (hashed) dropPages(stream.fd)
      if (!handedOver) stream.close()
    }
    // Non torna: il flusso e' chiuso (su Windows un file aperto non si toglie) e il file sparisce subito.
    return verdict ?: run {
      reject(spec)
      Opened.Rejected
    }
  }

  /**
   * Il timbro del file aperto: dal `fstat` del descrittore se il lettore c'e'; dal percorso ([portableStat]) solo dove non c'e' un lettore
   * ([FileStatReader.None], la JVM). Null = nessun timbro: si verifica per intero.
   */
  private fun stampOf(stat: FileStat?, file: File): StampStat? = when {
    stat != null -> StampStat(StampStat.FSTAT, stat)
    statReader === FileStatReader.None -> portableStat(file)?.let { StampStat(StampStat.PORTABLE, it) }
    else -> null
  }

  /** True se [file] (un parziale completo) ha la dimensione e l'impronta del catalogo. */
  suspend fun matches(spec: ModelSpec, file: File): Boolean {
    if (!file.isFile || file.length() != spec.sizeBytes) return false
    return try {
      FileInputStream(file).use { input ->
        try {
          FileDigest.sha256(input.channel, spec.sizeBytes) == spec.sha256
        } finally {
          dropPages(input.fd)
        }
      }
    } catch (e: IOException) {
      false
    }
  }

  /** Il file non torna: si toglie con tutto cio' che ne dipende e si conta. Il resto (rimetterlo in coda) lo fa il prossimo `ensure`. */
  private fun reject(spec: ModelSpec) {
    store.deleteVerified(spec)
    store.counters.verifyFailed()
    store.set(spec.id, ModelState.Failed(ModelFailCode.VERIFY_FAILED))
  }
}
