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
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/**
 * Revisione del 21/12, P1: la pulizia dei doppioni toglie un file dal telefono perche' "ce n'e' un altro uguale". Qui lo si **prova sui byte di adesso**,
 * non sull'impronta del catalogo: un video letto senza il permesso della posizione ha nel catalogo lo SHA-256 della copia senza luogo, e risulta uguale a
 * una copia (sul NAS, o sul telefono) che il luogo non l'ha davvero.
 *
 * Passa solo la copia i cui byte sono quelli della sua versione, e solo se di quella versione resta una copia: quella privata verificata sul NAS, o un
 * altro file del telefono che non se ne va e che, riletto, ha gli stessi byte. Nel dubbio il file resta sul telefono.
 *
 * Uno scatto simile senza gemelle (la persona ha scelto di eliminarlo con l'avviso che non e' al sicuro) non promette niente: passa. Un doppione identico
 * ([PhoneTrashRef.hasTwin]) rimasto senza gemelle no: la copia da tenere e' sparita nel frattempo, e questa e' l'ultima.
 *
 * Rileggere puo' durare minuti: alla fine si riguarda che le copie, e le gemelle che restano, siano ancora le stesse righe con lo stesso timbro.
 */
class DuplicateBytesProof(
  private val phone: PhoneBytes,
  private val catalog: suspend () -> MediaCatalog?,
  /** La persona aspetta con il dito sul foglio: niente passo indietro con l'app in uso. */
  private val context: CoroutineContext = Dispatchers.IO,
) {
  suspend fun proven(copies: List<PhoneTrashRef>): List<PhoneTrashRef> {
    if (copies.isEmpty()) return copies
    val catalog = catalog() ?: return emptyList()
    val reader = PhoneCopyReader(phone, { context })
    val leaving = copies.mapNotNullTo(HashSet()) { it.location }
    val kept = HashMap<LocationId, Boolean>()
    // Le copie provate, ciascuna con la gemella che resta sul telefono (null = non serve: c'e' quella del NAS, o e' uno scatto simile).
    val proven = ArrayList<Pair<PhoneTrashRef, MediaLocation?>>()
    for (copy in copies) {
      val location = copy.location ?: continue
      val media = catalog.mediaIdOfLocation(location) ?: continue
      val version = catalog.versionLocations(media).firstOrNull { v -> v.locations.any { it.location.id == location } } ?: continue
      val onNas = version.locations.any { it.area == NasArea.PRIVATE && it.location.isPresent && it.location.verifiedAtMillis != null }
      val twins = version.locations.map { it.location }.filter { it.location is Location.Phone && it.isPresent && it.id !in leaving }
      if (!onNas && twins.isEmpty()) {
        if (!copy.hasTwin) proven += copy to null
        continue
      }
      if (!same(reader, version, copy.phoneRef(), copy)) continue
      val twin = if (onNas) null else twins.firstOrNull { twin -> kept.getOrPut(twin.id) { twin.reads(reader, version) } } ?: continue
      proven += copy to twin
    }
    return proven.filter { (copy, twin) -> still(copy.phoneRef(), copy.stamp) && (twin == null || twin.phoneRef()?.let { still(it, twin.stamp) } == true) }
      .map { it.first }
  }

  /** La riga c'e' ancora, con lo stesso timbro. */
  private suspend fun still(ref: PhoneRef, stamp: FileStamp): Boolean = (phone.lookup(ref) as? PhoneLookup.Present)?.stamp?.looksUnchangedFrom(stamp) == true

  /** I byte di [copy] sono quelli di [version]? */
  private suspend fun same(reader: PhoneCopyReader, version: VersionLocations, ref: PhoneRef, copy: PhoneTrashRef): Boolean {
    val expected = version.fullHash ?: return false
    return (reader.read(ref, copy.stamp) as? PhoneReread.Read)?.fingerprint?.fullHash == expected
  }

  private suspend fun MediaLocation.reads(reader: PhoneCopyReader, version: VersionLocations): Boolean {
    val read = (reader.read(phoneRef() ?: return false, stamp) as? PhoneReread.Read)?.fingerprint?.fullHash
    return read != null && read == version.fullHash
  }

  private fun MediaLocation.phoneRef(): PhoneRef? {
    val where = location as? Location.Phone ?: return null
    return PhoneRef(where.volume, where.mediaStoreId ?: return null, where.mediaStoreVersion ?: return null)
  }

  private fun PhoneTrashRef.phoneRef(): PhoneRef = PhoneRef(ref.volume, ref.mediaStoreId, mediaStoreVersion)
}
