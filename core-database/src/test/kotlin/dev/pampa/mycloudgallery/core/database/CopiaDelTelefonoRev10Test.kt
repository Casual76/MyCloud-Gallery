package dev.pampa.mycloudgallery.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.Db.T0
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.SafetyStatus
import dev.pampa.mycloudgallery.core.model.domain.Observation
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Revisione del 23/12 sulla 1.1.1: un file del telefono che, riletto, non e' la copia che c'e' sul NAS (un video salvato senza il luogo), o che non si lascia
 * leggere, **non e' "al sicuro"**. Il segno torna solo con una copia fedele, e sta nel database: un riavvio non lo riaccende.
 */
@RunWith(AndroidJUnit4::class)
class CopiaDelTelefonoRev10Test : CatalogTestBase() {

  private val camera = setOf<CatalogSource>(CatalogSource.Camera)

  @Before
  fun phoneCursor() = runBlocking {
    catalog.saveMediaStoreCursor(MediaStoreCursor("external_primary", msVersion = Db.STORE_V1))
  }

  private fun seen(fingerprint: Fingerprint, modifiedAt: Long = T0, generation: Long = 7) =
    Observation(Db.phone("VID_1.mp4", 101), FileStamp(fingerprint.size, modifiedAt, generation), fingerprint, MediaKind.VIDEO, MediaSource.CAMERA, T0)

  /** Un video sul telefono con la sua copia privata verificata: "al sicuro". */
  private suspend fun safeVideo(): MediaId {
    val id = catalog.record(seen(smallFull(1))).mediaId!!
    val copy = catalog.recordAll(listOf(nasObservation("Backup/S25/VID_1.mp4", smallFull(1), kind = MediaKind.VIDEO)), seenAt = T0).single().locationId!!
    assertThat(catalog.markVerified(copy, smallFull(1).fullHash!!, T0)).isTrue()
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    return id
  }

  private suspend fun phoneCopy(id: MediaId): LocationId = catalog.media(id)!!.locations.single { it.isPhone }.id

  private suspend fun status(id: MediaId) = catalog.mediaSafety(id)!!.status

  private suspend fun safeCell(id: MediaId) = CellFlags.has(db.mediaDao().get(id.value)!!.cellFlags, CellFlags.SAFE)

  private suspend fun candidates() = catalog.backupCandidates(camera, CatalogBackupKind.VIDEOS, null, 100).map { it.mediaId }

  @Test
  fun unFileDiversoDallaCopiaSulNasNonEPiuAlSicuro() = runBlocking<Unit> {
    val id = safeVideo()
    catalog.markPhoneCopy(phoneCopy(id), same = false)

    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    assertThat(safeCell(id)).isFalse()
    assertThat(catalog.safety(id)!!.isSafe).isFalse()
    assertThat(catalog.safetyCounts(camera).safe).isEqualTo(0)
    // Lo si dice, e il backup non lo rilegge a ogni giro.
    assertThat(catalog.mediaSafety(id)!!.problem).isEqualTo("verify_failed")
    assertThat(candidates()).isEmpty()
    // La copia sul NAS e' com'era: non e' lei quella sbagliata.
    assertThat(catalog.media(id)!!.locations.single { it.isNas }.verifiedAtMillis).isEqualTo(T0)
  }

  /** Le cose di tutti i giorni non riaccendono il segno: la copia del NAS riletta (a rotazione), il telefono riletto uguale, "Riprova". */
  @Test
  fun ilSegnoNonTornaSenzaUnaCopiaFedele() = runBlocking<Unit> {
    val id = safeVideo()
    catalog.markPhoneCopy(phoneCopy(id), same = false)

    val nas = catalog.media(id)!!.locations.single { it.isNas }.id
    assertThat(catalog.markVerified(nas, smallFull(1).fullHash!!, T0 + 5)).isTrue()
    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    catalog.record(seen(smallQuick(1)))
    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    // Una data nuova con la stessa impronta rapida: del mezzo del file non dice niente.
    catalog.record(seen(smallQuick(1), modifiedAt = T0 + 60_000, generation = 9))
    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    catalog.markBackupProblem(id, null)
    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    assertThat(safeCell(id)).isFalse()
    // Dopo "Riprova" il backup lo rilegge davvero.
    assertThat(candidates()).containsExactly(id)
  }

  @Test
  fun unFileCheNonSiLeggeNonEAlSicuro_eIlBackupLoRicontrolla() = runBlocking<Unit> {
    val id = safeVideo()
    catalog.markPhoneCopy(phoneCopy(id), same = null)
    assertThat(status(id)).isEqualTo(SafetyStatus.PRIVATE_COPY_UNVERIFIED)
    assertThat(catalog.mediaSafety(id)!!.problem).isNull()
    assertThat(candidates()).containsExactly(id)

    // Riletto per intero, e' lui: torna al sicuro e non e' piu' da rileggere.
    catalog.markPhoneCopy(phoneCopy(id), same = true)
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    assertThat(safeCell(id)).isTrue()
    assertThat(candidates()).isEmpty()
  }

  /** Il file cambia davvero: e' una versione nuova, e deve poter andare sul NAS. Con la sua copia il media torna al sicuro. */
  @Test
  fun unaVersioneNuovaSiSalvaEConLaSuaCopiaIlMediaTornaAlSicuro() = runBlocking<Unit> {
    val id = safeVideo()
    catalog.markPhoneCopy(phoneCopy(id), same = false)
    catalog.record(seen(smallFull(2), modifiedAt = T0 + 60_000, generation = 9))
    assertThat(status(id)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    assertThat(catalog.mediaSafety(id)!!.problem).isNull()
    assertThat(candidates()).containsExactly(id)

    val copy = catalog.recordAll(listOf(nasObservation("Backup/S25/VID_1 (2).mp4", smallFull(2), kind = MediaKind.VIDEO)), seenAt = T0).single().locationId!!
    assertThat(catalog.markVerified(copy, smallFull(2).fullHash!!, T0 + 90_000)).isTrue()
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
  }

  /** Tolto dal telefono, resta la copia del NAS, che e' quella che e': verificata. */
  @Test
  fun senzaPiuIlFileDelTelefonoContaLaCopiaDelNas() = runBlocking<Unit> {
    val id = safeVideo()
    val phone = phoneCopy(id)
    catalog.markPhoneCopy(phone, same = false)
    catalog.markPhoneLocationsVanished(listOf(phone))
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    assertThat(catalog.mediaSafety(id)!!.problem).isNull()
  }

  /** Senza una copia che lo dicesse "al sicuro" non c'e' un segno da togliere: un video ancora in coda resta in coda. */
  @Test
  fun unMediaSenzaCopiaVerificataNonCambia() = runBlocking<Unit> {
    val id = catalog.record(seen(smallFull(1))).mediaId!!
    catalog.markPhoneCopy(phoneCopy(id), same = false)
    assertThat(status(id)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    assertThat(catalog.mediaSafety(id)!!.problem).isNull()
    assertThat(candidates()).containsExactly(id)
  }
}
