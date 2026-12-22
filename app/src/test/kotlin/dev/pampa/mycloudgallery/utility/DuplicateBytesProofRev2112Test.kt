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
import dev.pampa.mycloudgallery.core.model.domain.Observation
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
  private var denied = false

  /** Che cosa succede appena si apre una riga (la rilettura dura minuti: intanto il telefono cambia). */
  private var onOpen: (Long) -> Unit = {}

  private val phone = object : PhoneBytes {
    override suspend fun lookup(ref: PhoneRef): PhoneLookup = files[ref.mediaStoreId]?.let { PhoneLookup.Present(stamp(it)) } ?: PhoneLookup.Gone

    override suspend fun open(ref: PhoneRef): PhoneOpen {
      if (denied) return PhoneOpen.Denied(PhoneDenied.MEDIA_LOCATION)
      val bytes = files[ref.mediaStoreId] ?: return PhoneOpen.Gone
      onOpen(ref.mediaStoreId)
      return PhoneOpen.Opened(PhoneFile(Bytes(bytes), stamp(bytes)))
    }
  }

  private class Bytes(private val data: ByteArray) : MediaBytes {
    override val size: Long get() = data.size.toLong()

    override suspend fun read(range: LongRange): ByteArray {
      val from = range.first.coerceIn(0, size).toInt()
      return data.copyOfRange(from, (range.last + 1).coerceIn(from.toLong(), size).toInt())
    }

    override fun dataSource(): MediaDataSource = error("non serve")
  }

  private fun stamp(bytes: ByteArray) = FileStamp(bytes.size.toLong(), 1_700_000_000_000L, 7)

  private val proof = DuplicateBytesProof(phone, { catalog })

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

  private suspend fun onNas() {
    val copy: LocationId = catalog.recordAll(
      listOf(Observation(Location.Nas(me, "prova", NasPath.of("Backup/S25/VID.mp4")), FileStamp(print.size, 5_000), print, MediaKind.VIDEO, MediaSource.OTHER)),
      seenAt = 1,
    ).single().locationId!!
    assertThat(catalog.markVerified(copy, print.fullHash!!, 1)).isTrue()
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
    denied = true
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

  @Test
  fun senzaCatalogoNienteSiToglie() = runBlocking<Unit> {
    val copy = onPhone(1, "DCIM/Camera/", redacted)
    assertThat(DuplicateBytesProof(phone, { null }).proven(listOf(copy))).isEmpty()
  }
}
