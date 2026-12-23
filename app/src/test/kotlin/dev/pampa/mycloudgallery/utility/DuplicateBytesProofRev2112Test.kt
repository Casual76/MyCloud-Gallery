package dev.pampa.mycloudgallery.utility

import android.app.Application
import android.media.MediaDataSource
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneDenied
import dev.pampa.mycloudgallery.core.backup.contract.PhoneFile
import dev.pampa.mycloudgallery.core.backup.contract.PhoneLookup
import dev.pampa.mycloudgallery.core.backup.contract.PhoneOpen
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.database.MediaStoreCursor
import dev.pampa.mycloudgallery.core.library.duplicates.PhoneTrashRef
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.NasArea
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.model.NasShare
import dev.pampa.mycloudgallery.core.model.SafetyStatus
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.model.domain.Observation
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Revisione del 21/12, P1: anche la pulizia dei doppioni toglie file dal telefono. Un video letto senza il permesso della posizione ha nel catalogo
 * l'impronta della copia senza luogo, e risulta "identico" a una copia che il luogo non l'ha davvero: toglierlo butterebbe l'unico completo.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class DuplicateBytesProofRev2112Test {

  private val db = GalleryDatabase.build(ApplicationProvider.getApplicationContext(), name = null)
  private val me = AccountId.of("prova")
  private val catalog = MediaCatalog(db, me)

  private val redacted = Random(7).nextBytes(150_000)
  private val real = redacted.copyOf().also { b -> for (i in 80_000 until 80_018) b[i] = (b[i] + 1).toByte() }
  private val print = Fingerprint.ofContent(redacted)

  /** I byte veri di ogni riga, e chi si puo' aprire. */
  private val files = HashMap<Long, ByteArray>()
  private var denied: PhoneDenied? = null

  /** Un file rovinato: si apre, ma ogni lettura fallisce. */
  private var broken = false

  /** Che cosa succede appena si apre una riga (la rilettura dura minuti: intanto il telefono cambia). */
  private var onOpen: (Long) -> Unit = {}

  private val phone = object : PhoneBytes {
    override suspend fun lookup(ref: PhoneRef): PhoneLookup = files[ref.mediaStoreId]?.let { PhoneLookup.Present(stamp(it)) } ?: PhoneLookup.Gone

    override suspend fun open(ref: PhoneRef): PhoneOpen {
      denied?.let { return PhoneOpen.Denied(it) }
      val bytes = files[ref.mediaStoreId] ?: return PhoneOpen.Gone
      onOpen(ref.mediaStoreId)
      return PhoneOpen.Opened(PhoneFile(Bytes(bytes, broken), stamp(bytes)))
    }
  }

  private class Bytes(private val data: ByteArray, private val broken: Boolean) : MediaBytes {
    override val size: Long get() = data.size.toLong()

    override suspend fun read(range: LongRange): ByteArray {
      if (broken) throw IOException("memoria rovinata")
      val from = range.first.coerceIn(0, size).toInt()
      return data.copyOfRange(from, (range.last + 1).coerceIn(from.toLong(), size).toInt())
    }

    override fun dataSource(): MediaDataSource = error("non serve")
  }

  private fun stamp(bytes: ByteArray) = FileStamp(bytes.size.toLong(), 1_700_000_000_000L, 7)

  /** I byte veri della copia sul NAS, per percorso; null = il NAS non risponde. */
  private val disk = HashMap<String, ByteArray>()
  private var nasUp = true
  private var nasReads = 0
  private var onNasRead: () -> Unit = {}

  private val proof = DuplicateBytesProof(
    phone, { catalog },
    nasSha = { _, path, _ ->
      nasReads++
      onNasRead()
      disk[path.value]?.takeIf { nasUp }?.let { Sha256.of(it) }
    },
    nasNow = { 9L },
  )

  @Before
  fun shares() = runBlocking {
    catalog.registerShare(NasShare(me, "prova", NasArea.PRIVATE))
    catalog.saveMediaStoreCursor(MediaStoreCursor("external_primary", msVersion = "v1"))
  }

  @After
  fun close() = db.close()

  /** Una riga del telefono che il catalogo conosce con l'impronta [print]; i suoi byte veri sono [bytes]. */
  private suspend fun onPhone(id: Long, folder: String, bytes: ByteArray, twin: Boolean = false): PhoneTrashRef {
    files[id] = bytes
    val media = catalog.record(
      Observation(Location.Phone("external_primary", folder, "VID.mp4", id, "v1"), stamp(bytes), print, MediaKind.VIDEO, MediaSource.CAMERA),
    ).mediaId!!
    val location = catalog.media(media)!!.locations.single { (it.location as? Location.Phone)?.mediaStoreId == id }.id
    return PhoneTrashRef(MediaRef.Phone("external_primary", id, "video/mp4"), stamp(bytes), "v1", location, hasTwin = twin)
  }

  private suspend fun onNas(bytes: ByteArray = redacted): LocationId {
    disk["Backup/S25/VID.mp4"] = bytes
    val copy: LocationId = catalog.recordAll(
      listOf(Observation(Location.Nas(me, "prova", NasPath.of("Backup/S25/VID.mp4")), FileStamp(print.size, 5_000), print, MediaKind.VIDEO, MediaSource.OTHER)),
      seenAt = 1,
    ).single().locationId!!
    assertThat(catalog.markVerified(copy, print.fullHash!!, 1)).isTrue()
    return copy
  }

  private suspend fun mediaOf(copy: PhoneTrashRef): MediaId = catalog.mediaIdOfLocation(copy.location!!)!!

  @Test
  fun ilVideoCompletoNonEIlDoppioneDellaCopiaSenzaLuogo() = runBlocking<Unit> {
    val complete = onPhone(1, "DCIM/Camera/", real)
    val stripped = onPhone(2, "Download/", redacted)
    assertThat(mediaOf(complete)).isEqualTo(mediaOf(stripped))

    // Si tiene la copia senza luogo e si toglie il completo: no.
    assertThat(proof.proven(listOf(complete))).isEmpty()
  }

  @Test
  fun neancheLaCopiaDaTenereSiPrendePerBuona() = runBlocking<Unit> {
    onPhone(1, "DCIM/Camera/", real)
    val stripped = onPhone(2, "Download/", redacted)
    // Il file da togliere e' quello che il catalogo dice, ma quello che resta no: la gemella non c'e'.
    assertThat(proof.proven(listOf(stripped))).isEmpty()
  }

  @Test
  fun unDoppioneVeroSiToglie() = runBlocking<Unit> {
    onPhone(1, "DCIM/Camera/", redacted)
    val copy = onPhone(2, "Download/", redacted.copyOf())
    assertThat(proof.proven(listOf(copy))).containsExactly(copy)
  }

  @Test
  fun conLaCopiaSulNasIlFileDelTelefonoDeveAvereGliStessiByte() = runBlocking<Unit> {
    val complete = onPhone(1, "DCIM/Camera/", real)
    onNas()
    assertThat(proof.proven(listOf(complete))).isEmpty()

    val same = onPhone(2, "Movies/", redacted)
    assertThat(proof.proven(listOf(same))).containsExactly(same)
  }

  @Test
  fun senzaIlPermessoDellaPosizioneNessunDoppioneSiToglie() = runBlocking<Unit> {
    onPhone(1, "DCIM/Camera/", redacted)
    val copy = onPhone(2, "Download/", redacted)
    denied = PhoneDenied.MEDIA_LOCATION
    assertThat(proof.proven(listOf(copy))).isEmpty()
  }

  /** Uno scatto simile senza altre copie: la persona ha gia' letto che non e' al sicuro. Qui non si promette una gemella, quindi non si cerca. */
  @Test
  fun unoScattoSimileSenzaGemelleResta_UnaSceltaDellaPersona() = runBlocking<Unit> {
    val only = onPhone(1, "DCIM/Camera/", real)
    assertThat(proof.proven(listOf(only))).containsExactly(only)
  }

  /** Revisione del 22/12: un doppione identico rimasto senza gemelle e' l'ultima copia. */
  @Test
  fun unDoppioneIdenticoRimastoSoloResta() = runBlocking<Unit> {
    val last = onPhone(1, "DCIM/Camera/", redacted, twin = true)
    assertThat(proof.proven(listOf(last))).isEmpty()
  }

  /** Revisione del 22/12: mentre si rileggono i file dopo, la gemella da tenere sparisce, o la copia da togliere viene riscritta. */
  @Test
  fun cioCheCambiaDuranteLaRiletturaDegliAltriNonPassa() = runBlocking<Unit> {
    onPhone(1, "DCIM/Camera/", redacted)
    val copy = onPhone(2, "Download/", redacted.copyOf(), twin = true)
    val other = onPhone(3, "Movies/", redacted.copyOf(), twin = true)
    // La gemella (riga 1) se ne va mentre si rilegge l'ultimo file.
    onOpen = { if (it == 3L) files.remove(1L) }
    assertThat(proof.proven(listOf(copy, other))).isEmpty()

    files[1L] = redacted
    onOpen = { if (it == 3L) files[2L] = redacted + 0 }
    assertThat(proof.proven(listOf(copy, other))).containsExactly(other)
  }

  // --- Revisione del 23/12: quello che resta si confronta adesso, non si crede a una vecchia conferma ----------------------------------

  /** Due file oggi diversi, e un vecchio "verificata" sul NAS: da solo non basta a dire che una copia resta. */
  @Test
  fun unaVecchiaConfermaDelNasNonBasta() = runBlocking<Unit> {
    val leaving = onPhone(1, "DCIM/Camera/", redacted, twin = true)
    onPhone(2, "Download/", real)
    onNas()
    nasUp = false
    assertThat(proof.proven(listOf(leaving))).isEmpty()

    // Con il NAS che risponde, la sua copia si rilegge: e' quella giusta, e il doppione esce.
    nasUp = true
    assertThat(proof.proven(listOf(leaving))).containsExactly(leaving)
    assertThat(nasReads).isEqualTo(2)
  }

  @Test
  fun seLaCopiaSulNasNonEPiuQuellaNienteSiToglie_eNonEPiuAlSicuro() = runBlocking<Unit> {
    val only = onPhone(1, "DCIM/Camera/", redacted)
    onNas(bytes = real)
    assertThat(catalog.mediaSafety(mediaOf(only))!!.status).isEqualTo(SafetyStatus.SAFE)
    assertThat(proof.proven(listOf(only))).isEmpty()
    assertThat(catalog.mediaSafety(mediaOf(only))!!.status).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
  }

  /** Una gemella buona sul telefono basta: il NAS non si sveglia. */
  @Test
  fun conUnaGemellaBuonaSulTelefonoIlNasNonServe() = runBlocking<Unit> {
    onPhone(1, "DCIM/Camera/", redacted)
    val copy = onPhone(2, "Download/", redacted.copyOf(), twin = true)
    onNas()
    assertThat(proof.proven(listOf(copy))).containsExactly(copy)
    assertThat(nasReads).isEqualTo(0)
  }

  /** La stessa pulizia manda nel cestino anche la copia del NAS: su quella non si puo' contare. */
  @Test
  fun laCopiaDelNasCheSeNeVaNonContaComeQuellaCheResta() = runBlocking<Unit> {
    val leaving = onPhone(1, "DCIM/Camera/", redacted, twin = true)
    onPhone(2, "Download/", real)
    val nas = onNas()
    assertThat(proof.proven(listOf(leaving), nasLeaving = setOf(nas))).isEmpty()
    // "Ovunque" su uno scatto simile: la persona ha scelto di non tenere niente.
    val shot = PhoneTrashRef(leaving.ref, leaving.stamp, leaving.mediaStoreVersion, leaving.location)
    files.remove(2L)
    catalog.markPhoneLocationsVanished(catalog.media(mediaOf(leaving))!!.locations.filter { (it.location as? Location.Phone)?.mediaStoreId == 2L }.map { it.id })
    assertThat(proof.proven(listOf(shot), nasLeaving = setOf(nas))).containsExactly(shot)
    assertThat(nasReads).isEqualTo(0)
  }

  /** Il file da togliere viene salvato di nuovo mentre si rilegge il NAS: l'ultimo sguardo al telefono viene dopo. */
  @Test
  fun unFileCambiatoMentreSiRileggeIlNasResta() = runBlocking<Unit> {
    val copy = onPhone(1, "DCIM/Camera/", redacted)
    onNas()
    onNasRead = { files[1L] = redacted + 0 }
    assertThat(proof.proven(listOf(copy))).isEmpty()
  }

  /** La rilettura trova un file che non e' quello della copia sul NAS: non si toglie, e non e' piu' "al sicuro". */
  @Test
  fun unFileDiversoTrovatoDaiDoppioniNonEPiuAlSicuro() = runBlocking<Unit> {
    val complete = onPhone(1, "DCIM/Camera/", real)
    onNas()
    assertThat(catalog.mediaSafety(mediaOf(complete))!!.status).isEqualTo(SafetyStatus.SAFE)
    assertThat(proof.proven(listOf(complete))).isEmpty()
    assertThat(catalog.mediaSafety(mediaOf(complete))!!.status).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
  }

  /**
   * Revisione 17: un permesso che manca non dice niente del file ne' della copia a casa. Quaranta foto al sicuro, ciascuna con il suo doppione: nessun
   * file si toglie, e restano tutte e quaranta al sicuro.
   */
  @Test
  fun senzaUnPermessoIlSegnoResta_quarantaSuQuaranta() = runBlocking<Unit> {
    val copies = (1L..40L).map { n -> safeTwin(n) }
    suspend fun safe() = copies.count { catalog.mediaSafety(mediaOf(it))!!.status == SafetyStatus.SAFE }
    assertThat(copies.map { mediaOf(it) }.toSet()).hasSize(40)
    assertThat(safe()).isEqualTo(40)
    for (reason in PhoneDenied.entries) {
      denied = reason
      assertThat(proof.proven(copies)).isEmpty()
      assertThat(safe()).isEqualTo(40)
    }
    // Il permesso torna: i doppioni si tolgono, senza rifare niente.
    denied = null
    assertThat(proof.proven(copies)).hasSize(40)
  }

  /** Un file che non si lascia leggere non e' "al sicuro", come prima. */
  @Test
  fun unFileRovinatoTrovatoDaiDoppioniNonEPiuAlSicuro() = runBlocking<Unit> {
    val copy = onPhone(1, "DCIM/Camera/", redacted)
    onNas()
    broken = true
    assertThat(proof.proven(listOf(copy))).isEmpty()
    assertThat(catalog.mediaSafety(mediaOf(copy))!!.status).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
  }

  /** La foto numero [n], con due file uguali sul telefono e la copia verificata sul NAS: il secondo file e' il doppione da togliere. */
  private suspend fun safeTwin(n: Long): PhoneTrashRef {
    val bytes = Random(n).nextBytes(2_000)
    val print = Fingerprint.ofContent(bytes)
    val refs = listOf(1_000 + n to "DCIM/Camera/", 2_000 + n to "Download/").map { (id, folder) ->
      files[id] = bytes
      val seen = Observation(Location.Phone("external_primary", folder, "IMG_$n.jpg", id, "v1"), stamp(bytes), print, MediaKind.PHOTO, MediaSource.CAMERA)
      PhoneTrashRef(MediaRef.Phone("external_primary", id, "image/jpeg"), stamp(bytes), "v1", catalog.record(seen).locationId!!, hasTwin = true)
    }
    val nas = Observation(Location.Nas(me, "prova", NasPath.of("Backup/S25/IMG_$n.jpg")), FileStamp(print.size, 5_000), print, MediaKind.PHOTO, MediaSource.OTHER)
    assertThat(catalog.markVerified(catalog.recordAll(listOf(nas), seenAt = 1).single().locationId!!, print.fullHash!!, 1)).isTrue()
    return refs.last()
  }

  @Test
  fun senzaCatalogoNienteSiToglie() = runBlocking<Unit> {
    val copy = onPhone(1, "DCIM/Camera/", redacted)
    assertThat(DuplicateBytesProof(phone, { null }).proven(listOf(copy))).isEmpty()
  }
}
