package dev.pampa.mycloudgallery.utility

import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.backup.safety.PhoneCopyReader
import dev.pampa.mycloudgallery.core.backup.safety.PhoneReread
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.database.VersionLocations
import dev.pampa.mycloudgallery.core.library.duplicates.PhoneTrashRef
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaLocation
import dev.pampa.mycloudgallery.core.model.NasArea
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/**
 * Revisione del 21/12, P1: la pulizia dei doppioni toglie un file dal telefono perche' "ce n'e' un altro uguale". Qui lo si **prova sui byte di adesso**,
 * non sull'impronta del catalogo: un video letto senza il permesso della posizione ha nel catalogo lo SHA-256 della copia senza luogo, e risulta uguale a
 * una copia (sul NAS, o sul telefono) che il luogo non l'ha davvero.
 *
 * Passa solo la copia i cui byte sono quelli della sua versione, e solo se di quella versione **resta una copia riletta adesso** con gli stessi byte: un
 * altro file del telefono che non se ne va, o la copia privata sul NAS. Il segno "verificata" del catalogo non basta: dice com'era allora. Nel dubbio (il
 * NAS non risponde, la copia non torna) il file resta sul telefono, e un file che non e' quello della sua versione esce da "al sicuro".
 *
 * Uno scatto simile senza gemelle (la persona ha scelto di eliminarlo con l'avviso che non e' al sicuro) non promette niente: passa. Un doppione identico
 * ([PhoneTrashRef.hasTwin]) rimasto senza gemelle no: la copia da tenere e' sparita nel frattempo, e questa e' l'ultima. Lo stesso con "Ovunque", dove se ne va
 * anche la copia sul NAS: basta che il file sia quello che la persona ha visto.
 *
 * Rileggere puo' durare minuti: alla fine si riguarda che le copie, e le gemelle che restano, siano ancora le stesse righe con lo stesso timbro.
 */
class DuplicateBytesProof(
  private val phone: PhoneBytes,
  private val catalog: suspend () -> MediaCatalog?,
  /** Lo SHA-256 dei byte di adesso di una copia del NAS (`NasCopyReader`), null = non si puo' contarci. Senza NAS, mai. */
  private val nasSha: suspend (String, SharePath, NasStamp) -> Sha256? = { _, _, _ -> null },
  private val nasNow: () -> Long? = { null },
  /** La persona aspetta con il dito sul foglio: niente passo indietro con l'app in uso. */
  private val context: CoroutineContext = Dispatchers.IO,
) {
  /** Le [copies] che si possono togliere. [nasLeaving] sono le copie del NAS che la stessa pulizia manda nel cestino: su quelle non si conta. */
  suspend fun proven(copies: List<PhoneTrashRef>, nasLeaving: Set<LocationId> = emptySet()): List<PhoneTrashRef> {
    if (copies.isEmpty()) return copies
    val catalog = catalog() ?: return emptyList()
    val reader = PhoneCopyReader(phone, { context })
    val leaving = copies.mapNotNullTo(HashSet()) { it.location }
    val kept = HashMap<LocationId, Boolean>()
    // Le copie provate, ciascuna con la gemella che resta sul telefono (null = c'e' quella del NAS, riletta adesso, o e' uno scatto simile).
    val proven = ArrayList<Pair<PhoneTrashRef, MediaLocation?>>()
    for (copy in copies) {
      val location = copy.location ?: continue
      val media = catalog.mediaIdOfLocation(location) ?: continue
      val version = catalog.versionLocations(media).firstOrNull { v -> v.locations.any { it.location.id == location } } ?: continue
      val onNas = version.locations.filter { it.area == NasArea.PRIVATE && it.location.isPresent && it.location.verifiedAtMillis != null }.map { it.location }
      val staying = onNas.filter { it.id !in nasLeaving }
      val twins = version.locations.map { it.location }.filter { it.location is Location.Phone && it.isPresent && it.id !in leaving }
      if (onNas.isEmpty() && twins.isEmpty()) {
        if (!copy.hasTwin) proven += copy to null
        continue
      }
      if (!reads(catalog, reader, version, location, copy.phoneRef(), copy.stamp)) continue
      if (staying.isEmpty() && twins.isEmpty()) {
        // "Ovunque": della versione non resta niente perche' la persona ha scelto cosi'.
        if (!copy.hasTwin) proven += copy to null
        continue
      }
      // Prima le gemelle del telefono (niente rete), poi il NAS.
      val twin = twins.firstOrNull { twin ->
        kept.getOrPut(twin.id) { twin.phoneRef()?.let { reads(catalog, reader, version, twin.id, it, twin.stamp) } == true }
      }
      if (twin != null || staying.any { nas -> kept.getOrPut(nas.id) { onNasNow(catalog, version, nas) } }) proven += copy to twin
    }
    return proven.filter { (copy, twin) -> still(copy.phoneRef(), copy.stamp) && (twin == null || twin.phoneRef()?.let { still(it, twin.stamp) } == true) }
      .map { it.first }
  }

  /** La riga c'e' ancora, con lo stesso timbro. */
  private suspend fun still(ref: PhoneRef, stamp: FileStamp): Boolean = (phone.lookup(ref) as? PhoneLookup.Present)?.stamp?.looksUnchangedFrom(stamp) == true

  /** I byte del file del telefono [ref] sono quelli di [version]? Il catalogo lo viene a sapere (`MediaCatalog.markPhoneCopy`). */
  private suspend fun reads(
    catalog: MediaCatalog, reader: PhoneCopyReader, version: VersionLocations, location: LocationId, ref: PhoneRef, stamp: FileStamp,
  ): Boolean {
    val expected = version.fullHash ?: return false
    return when (val read = reader.read(ref, stamp)) {
      is PhoneReread.Read -> (read.fingerprint.fullHash == expected).also { catalog.markPhoneCopy(location, it) }
      PhoneReread.Unreadable -> false.also { catalog.markPhoneCopy(location, null) }
      // Un permesso che manca non dice niente del file: il segno "al sicuro" resta com'e' (revisione 17).
      is PhoneReread.Denied, PhoneReread.Changed, PhoneReread.Gone -> false
    }
  }

  /** La copia [nas], riletta adesso per intero, ha i byte di [version]? */
  private suspend fun onNasNow(catalog: MediaCatalog, version: VersionLocations, nas: MediaLocation): Boolean {
    val expected = version.fullHash ?: return false
    val where = nas.location as? Location.Nas ?: return false
    val path = try {
      SharePath.parseMediaPath(where.path.value)
    } catch (_: RuntimeException) {
      return false
    }
    val sha = nasSha(where.share, path, where.stampOf(nas.stamp)) ?: return false
    // Come ogni rilettura del NAS: se non torna la copia esce da "al sicuro" e il backup la rifa' (E-B8).
    val now = nasNow() ?: nas.verifiedAtMillis
    if (now != null) catalog.markVerified(nas.id, sha, now)
    return sha == expected
  }

  private fun MediaLocation.phoneRef(): PhoneRef? {
    val where = location as? Location.Phone ?: return null
    return PhoneRef(where.volume, where.mediaStoreId ?: return null, where.mediaStoreVersion ?: return null)
  }

  private fun PhoneTrashRef.phoneRef(): PhoneRef = PhoneRef(ref.volume, ref.mediaStoreId, mediaStoreVersion)
}
