package dev.pampa.mycloudgallery.core.models.verify

import dev.pampa.mycloudgallery.core.models.contract.ModelFiles
import dev.pampa.mycloudgallery.core.models.contract.ModelId
import dev.pampa.mycloudgallery.core.models.contract.VerifiedModel
import dev.pampa.mycloudgallery.core.models.store.ModelStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * L'unico modo di avere un modello da caricare (D16, D33, E-A11): ad **ogni** apertura controlla il file e, solo se torna, consegna il
 * modello con il descrittore su cui ha controllato. La prima apertura (e ogni apertura dopo che il file e' stato toccato: riscritto, sostituito,
 * reso scrivibile, ripristinato da un backup di sistema) rilegge il file per intero, dimensione e SHA-256 contro il catalogo, e salva il timbro
 * `stat` del descrittore; le aperture dopo, con lo stesso timbro in ogni campo (dispositivo, inode, dimensione, `ctime`, `mtime`), sono
 * istantanee (Cantiere 5B, [VerifiedStamps]). Un file che non torna e' tolto subito, con il suo timbro, e il modello torna in coda: il
 * prossimo `ensure` lo riprende dalle sorgenti. Null = assente, rifiutato o illeggibile.
 *
 * Una verifica completa sono circa un secondo per 157 MiB, un paio per 370 MiB; con il timbro pochi microsecondi.
 */
internal class LocalModelFiles(
  private val store: ModelStore,
  private val verifier: ModelVerifier,
  private val io: CoroutineDispatcher,
) : ModelFiles {

  override suspend fun open(id: ModelId): VerifiedModel? {
    val spec = store.spec(id) ?: return null
    return store.lock.withLock {
      withContext(io) {
        when (val opened = verifier.openVerified(spec)) {
          is ModelVerifier.Opened.Verified -> opened.model
          else -> null
        }
      }
    }
  }
}
