package dev.pampa.mycloudgallery.core.backup.safety

import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneDenied
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhoneOpen
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.backup.upload.PhoneReading
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** Che cosa ha detto la rilettura completa di un file del telefono. */
sealed interface PhoneReread {
  /** Letto per intero, con il timbro atteso prima e dopo: [fingerprint] ha dimensione, `qh1` e SHA-256 dei byte di adesso. */
  class Read(val fingerprint: Fingerprint) : PhoneReread {
    override fun toString(): String = "PhoneReread.Read(${fingerprint.size} B)"
  }

  /** Il file non e' quello atteso (altro timbro, cambiato durante la lettura, piu' lungo di quanto dice il MediaStore). */
  data object Changed : PhoneReread

  /** La riga non c'e' piu', o il suo `_ID` non vale piu'. */
  data object Gone : PhoneReread

  /** Il telefono non da' i byte veri: manca un permesso (anche solo quello della posizione). */
  data class Denied(val reason: PhoneDenied) : PhoneReread

  /** Il file non si legge. */
  data object Unreadable : PhoneReread
}

/**
 * Revisione del 21/12, P1: **i byte di un file del telefono, riletti adesso per intero**. Li chiede chi sta per proporre di togliere quel file dal telefono
 * perche' "ce n'e' una copia uguale" ("Libera spazio", i doppioni). Il timbro della riga non basta: senza `ACCESS_MEDIA_LOCATION` Android consegna un video
 * con il luogo cancellato, alla stessa dimensione e alla stessa data. Fino alla 1.1.0 l'app ne ha registrato l'impronta e la copia cosi' com'erano, e il
 * catalogo crede uguali due file che non lo sono.
 *
 * Solo lettura, a pezzi, e si puo' interrompere: fra un pezzo e l'altro cede il passo ([yield]: un annullamento vale subito, e [context] rivede se l'app e'
 * in uso).
 */
class PhoneCopyReader(
  private val phone: PhoneBytes,
  private val context: () -> CoroutineContext = { EmptyCoroutineContext },
  private val chunkBytes: Int = 1 shl 20,
) {

  /** Rilegge la riga [ref], che deve avere ancora il timbro [expected]. */
  suspend fun read(ref: PhoneRef, expected: FileStamp): PhoneReread = withContext(context()) {
    val file = when (val opened = phone.open(ref)) {
      PhoneOpen.Gone, PhoneOpen.Stale -> return@withContext PhoneReread.Gone
      is PhoneOpen.Denied -> return@withContext PhoneReread.Denied(opened.reason)
      is PhoneOpen.Opened -> opened.file
    }
    file.use {
      if (!file.stamp.looksUnchangedFrom(expected)) return@withContext PhoneReread.Changed
      val size = file.stamp.size
      val read = try {
        PhoneReading.read(file.bytes, size, chunkBytes, keepInMemory = false, onBytes = { yield() })
      } catch (_: IOException) {
        null
      } ?: return@withContext PhoneReread.Unreadable
      if (!read.endsAtSize) return@withContext PhoneReread.Changed
      when (val after = phone.lookup(ref)) {
        is PhoneLookup.Present -> if (after.stamp != file.stamp) return@withContext PhoneReread.Changed
        PhoneLookup.Gone, PhoneLookup.Stale -> return@withContext PhoneReread.Gone
        is PhoneLookup.Denied -> return@withContext PhoneReread.Denied(after.reason)
      }
      PhoneReread.Read(Fingerprint(size, read.quickHash, read.sha256))
    }
  }
}
