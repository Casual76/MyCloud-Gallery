package dev.pampa.mycloudgallery.feature.integrations.quick

import android.content.Context
import dev.pampa.mycloudgallery.core.mediastore.contract.CopyPublication
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaWriter
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneSaveSource
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveRequest
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveResult
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.R
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.provider.LibraryMediaDocuments
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLimits
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

// Cantiere 7 (Wave 2D): "Rendi disponibile sul telefono". Le gallerie "chiuse" (Instagram, alcune versioni di WhatsApp e Telegram) mostrano solo le foto
// del telefono: una foto che sta **solo sul NAS** non c'e'. Qui una o piu' foto solo-NAS si salvano in `Pictures/MyCloud Gallery/` con il MediaStore, e da
// quel momento ogni app le vede come foto del telefono.
//
// Le regole:
//  - **scrittura atomica** (`PhoneMediaWriter`, la stessa di "Scarica sul telefono", F4-D20): la riga nasce con `IS_PENDING = 1`, i byte si copiano a pezzi
//    (mai il file intero in memoria) con lo SHA-256 mentre arrivano, poi [LocalCopyLinker] collega la copia al media del catalogo **prima** che la riga
//    diventi visibile: la lettura del telefono trova lo stesso file e **non nasce un doppione** nella Libreria. Un guasto a meta' non lascia niente di visibile;
//  - **niente doppioni sul telefono**: un media che ha gia' una copia sul telefono (flag della cella, riferimento del telefono, catalogo [PhoneCopies]) o che e'
//    gia' stato salvato da qui in questo processo non si salva di nuovo: e' "gia' sul telefono";
//  - **mai un nascosto nella galleria pubblica del telefono**: cancello d'ingresso e filtro finale dei nascosti (che fallisce chiuso) prima di tutto, prima di
//    ogni media e di nuovo **dentro** la scrittura, subito prima di renderla visibile: un "Nascondi" o un blocco arrivati durante lo scaricamento la buttano;
//  - **E-X1**: il NAS si prova prima (entro pochi secondi), e ogni lettura ha la sua scadenza;
//  - tetti: al piu' [ShareLimits.MAX_ITEMS] media per volta; nessun log (solo numeri nel [LocalSaveReport]).

/** Acquisisce la sessione per il media in coda e protegge anche l'update del MediaStore. */
fun interface LocalCopyLinker {
  fun publication(id: MediaId, ref: MediaRef.Nas): CopyPublication
}

/** Quali di [ids] hanno gia' una copia sul telefono secondo il catalogo (`:app`: `MediaCatalog.phoneRefs`). */
fun interface PhoneCopies {
  suspend fun onPhone(ids: Collection<MediaId>): Set<MediaId>
}

/** Perche' un salvataggio si e' fermato (prima di tutto o a meta'). */
enum class LocalSaveStop {
  /** App bloccata, non pronta o fermata (anche a meta': quelli gia' salvati restano). */
  LOCKED,

  /** Il NAS non risponde. */
  NAS_UNREACHABLE,

  /** Il telefono e' pieno: niente a meta' resta visibile. */
  PHONE_FULL,

  /** Troppi media insieme. */
  TOO_MANY,
}

/** L'avanzamento: media fatti su totale, byte del media in corso. */
data class LocalSaveProgress(val done: Int, val total: Int, val bytesDone: Long, val bytesTotal: Long)

/** Com'e' andata. Solo numeri: [saved] salvati adesso, [alreadyOnPhone] che c'erano gia', [unavailable] nascosti o spariti, [failed] non riusciti. */
data class LocalSaveReport(
  val saved: Int = 0,
  val alreadyOnPhone: Int = 0,
  val unavailable: Int = 0,
  val failed: Int = 0,
  val stop: LocalSaveStop? = null,
)

class LocalAvailabilitySaver(
  private val gate: () -> EntryDecision,
  private val query: IntegrationQuery,
  private val library: IntegrationLibrary,
  private val writer: PhoneMediaWriter,
  private val linker: LocalCopyLinker,
  private val phoneCopies: PhoneCopies = PhoneCopies { emptySet() },
  private val readDeadlineMs: Long = DocumentPolicy.READ_DEADLINE_MS,
  private val probeDeadlineMs: Long = DocumentPolicy.NAS_PROBE_DEADLINE_MS,
) {

  /** I media salvati da qui in questo processo: finche' la Libreria non si aggiorna, non si salvano due volte. */
  private val savedHere: MutableSet<MediaId> = Collections.synchronizedSet(HashSet())

  /** Salva sul telefono quelli di [ids] che stanno solo sul NAS, uno dopo l'altro. Annullabile: un annullamento non lascia niente a meta'. */
  suspend fun save(ids: List<MediaId>, onProgress: (LocalSaveProgress) -> Unit = {}): LocalSaveReport {
    val wanted = ids.distinct()
    if (gate() != EntryDecision.ALLOWED) return LocalSaveReport(stop = LocalSaveStop.LOCKED)
    if (wanted.isEmpty()) return LocalSaveReport()
    if (wanted.size > MAX_ITEMS) return LocalSaveReport(stop = LocalSaveStop.TOO_MANY)

    // 1. La vista di adesso e il filtro finale dei nascosti: un nascosto non arriva mai nella galleria del telefono.
    val visible = query.visibleIds(wanted)
    var unavailable = wanted.size - visible.size

    // 2. Cio' che e' gia' sul telefono (la cella, il riferimento, il catalogo, i salvati da qui) non si salva di nuovo.
    val view = query.view
    val snapshot = view.snapshot
    val catalogOnPhone = try {
      phoneCopies.onPhone(visible)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptySet()
    }
    val todo = ArrayList<Pair<MediaId, MediaRef.Nas>>()
    var already = 0
    for (id in visible) {
      val v = view.viewIndexOf(id)
      val onPhoneFlag = v >= 0 && snapshot.hasFlag(view.snapshotIndex(v), CellFlags.ON_PHONE)
      when (val ref = library.items.refOrNull(id)) {
        is MediaRef.Phone -> already++
        is MediaRef.Nas -> if (onPhoneFlag || id in catalogOnPhone || id in savedHere) already++ else todo += id to ref
        is MediaRef.Synthetic, null -> unavailable++
      }
    }
    if (todo.isEmpty()) return LocalSaveReport(alreadyOnPhone = already, unavailable = unavailable)

    val publications = todo.map { (id, ref) -> linker.publication(id, ref) }

    // 3. Il NAS risponde? (E-X1) Detto prima di scrivere qualunque cosa.
    val reach = try {
      withTimeoutOrNull(probeDeadlineMs) { library.nasReach() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
    if (reach !is NasReach.Reachable) return LocalSaveReport(alreadyOnPhone = already, unavailable = unavailable, stop = LocalSaveStop.NAS_UNREACHABLE)

    // 4. Uno per volta, ognuno con i suoi controlli.
    var saved = 0
    var failed = 0
    val infos = library.fileInfos(todo.map { it.first })
    for ((index, pair) in todo.withIndex()) {
      val (id, ref) = pair
      onProgress(LocalSaveProgress(index, todo.size, 0L, 0L))
      if (gate() != EntryDecision.ALLOWED) {
        return LocalSaveReport(saved, already, unavailable, failed, LocalSaveStop.LOCKED)
      }
      if (query.visibleIds(listOf(id)).isEmpty()) {
        unavailable++
        continue
      }
      val info = infos[id]
      if (info == null) {
        unavailable++
        continue
      }
      when (val result = saveOne(id, ref, info.displayName, info.mime, publications[index]) { done, total -> onProgress(LocalSaveProgress(index, todo.size, done, total)) }) {
        is SaveResult.Saved -> {
          saved++
          savedHere += id
        }
        SaveResult.Cancelled -> throw CancellationException("Salvataggio annullato.")
        is SaveResult.Failed -> {
          if (result.code == PHONE_FULL) return LocalSaveReport(saved, already, unavailable, failed + 1, LocalSaveStop.PHONE_FULL)
          if (result.code == REFUSED_LATE && gate() != EntryDecision.ALLOWED) return LocalSaveReport(saved, already, unavailable, failed, LocalSaveStop.LOCKED)
          if (result.code == REFUSED_LATE) unavailable++ else failed++
        }
      }
    }
    onProgress(LocalSaveProgress(todo.size, todo.size, 0L, 0L))
    return LocalSaveReport(saved, already, unavailable, failed)
  }

  /** Dimentica i salvati da qui (azzeramento dell'app). */
  fun reset() = savedHere.clear()

  private suspend fun saveOne(id: MediaId, ref: MediaRef.Nas, name: String, mime: String, publication: CopyPublication, onBytes: (Long, Long) -> Unit): SaveResult {
    val reader = try {
      library.openNas(ref)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    } ?: return SaveResult.Failed(SOURCE_FAILED)
    try {
      var refusedLate = false
      val request = SaveRequest(
        LibraryMediaDocuments.safeName(name, FALLBACK_NAME), LibraryMediaDocuments.safeMime(mime), reader.size.coerceAtLeast(0L),
      ) { copy, commit ->
        publication(copy, commit).also { accepted -> refusedLate = !accepted }
      }
      val total = reader.size
      val source = PhoneSaveSource { sink ->
        val buffer = ByteArray(CHUNK)
        var at = 0L
        while (at < total) {
          val want = minOf(CHUNK.toLong(), total - at).toInt()
          // E-X1: ogni lettura ha la sua scadenza; un NAS che si pianta ferma il salvataggio (la riga in attesa si toglie).
          val n = withTimeoutOrNull(readDeadlineMs) { reader.read(at, buffer, 0, want) } ?: throw IOException("Lettura scaduta.")
          if (n <= 0) throw IOException("Lettura accorciata.")
          sink(buffer, n)
          at += n
        }
      }
      val result = try {
        writer.saveToPictures(
          request = request,
          source = source,
          expectedSha256 = null,
          progress = { done -> onBytes(done, total) },
          beforePublish = {
            // L'ultimo controllo, con la copia ancora invisibile: un blocco o un "Nascondi" arrivati durante lo scaricamento la buttano (il writer toglie la riga
            // in attesa: niente diventa visibile).
            if (gate() != EntryDecision.ALLOWED || query.view.viewIndexOf(id) < 0 || query.hiddenAmong(listOf(id)).isNotEmpty()) {
              refusedLate = true
              throw LateRefusal()
            }
          },
        )
      } catch (e: CancellationException) {
        throw e
      } catch (_: IOException) {
        // Un writer che lascia uscire l'errore di `beforePublish` (la copia non e' stata resa visibile).
        SaveResult.Failed(if (refusedLate) REFUSED_LATE else LINK_FAILED)
      }
      return if (refusedLate && result !is SaveResult.Saved) SaveResult.Failed(REFUSED_LATE) else result
    } finally {
      runCatching { reader.close() }
    }
  }

  private class LateRefusal : IOException("Rifiutato prima della pubblicazione.")

  companion object {
    const val MAX_ITEMS: Int = ShareLimits.MAX_ITEMS
    private const val CHUNK: Int = 1 shl 20
    private const val FALLBACK_NAME = "media"
    private const val PHONE_FULL = "PHONE_FULL"
    private const val SOURCE_FAILED = "SOURCE_FAILED"
    private const val REFUSED_LATE = "REFUSED_LATE"
    private const val LINK_FAILED = "LINK_FAILED"
  }
}

/** La frase per l'utente di un [LocalSaveReport] (solo numeri). Null se non c'e' niente da dire. */
fun localSaveText(context: Context, report: LocalSaveReport): String? {
  report.stop?.let { stop ->
    val reason = when (stop) {
      LocalSaveStop.LOCKED -> context.getString(R.string.integrations_local_locked)
      LocalSaveStop.NAS_UNREACHABLE -> context.getString(R.string.integrations_local_nas_unreachable)
      LocalSaveStop.PHONE_FULL -> context.getString(R.string.integrations_local_phone_full)
      LocalSaveStop.TOO_MANY -> context.getString(R.string.integrations_local_too_many, LocalAvailabilitySaver.MAX_ITEMS)
    }
    if (report.saved == 0) return reason
    return context.resources.getQuantityString(R.plurals.integrations_local_saved, report.saved, report.saved) + " " + reason
  }
  val parts = ArrayList<String>()
  if (report.saved > 0) parts += context.resources.getQuantityString(R.plurals.integrations_local_saved, report.saved, report.saved)
  if (report.alreadyOnPhone > 0) parts += context.resources.getQuantityString(R.plurals.integrations_local_already, report.alreadyOnPhone, report.alreadyOnPhone)
  val notDone = report.failed + report.unavailable
  if (notDone > 0) parts += context.resources.getQuantityString(R.plurals.integrations_local_failed, notDone, notDone)
  return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
}
