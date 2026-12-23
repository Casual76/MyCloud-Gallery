package dev.pampa.mycloudgallery.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.Db.T0
import dev.pampa.mycloudgallery.core.database.dao.BackupQueries
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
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
 * 1.1.1 (revisione 8, punto 2): tre copie della stessa foto sul telefono, modificate una per una. Fino alla 1.1.0 contavano solo l'originale e l'ultima: le
 * altre stavano solo sul telefono, il backup non le vedeva e la foto diceva "al sicuro".
 */
@RunWith(AndroidJUnit4::class)
class ModificaDiMezzoRev8Test : CatalogTestBase() {

  private val camera = setOf<CatalogSource>(CatalogSource.Camera)

  @Before
  fun phoneCursor() = runBlocking {
    catalog.saveMediaStoreCursor(MediaStoreCursor("external_primary", msVersion = Db.STORE_V1))
  }

  /** Il file [row] del telefono con il contenuto [seed], salvato [at] minuti dopo. */
  private fun seen(row: Int, seed: Int, at: Int = 0): Observation {
    val content: Fingerprint = smallFull(seed)
    return Observation(Db.phone("IMG_$row.jpg", 100L + row), FileStamp(content.size, T0 + at * 60_000L, 7L + at), content, MediaKind.PHOTO, MediaSource.CAMERA, T0)
  }

  private suspend fun onNas(seed: Int, path: String) {
    val copy = catalog.recordAll(listOf(nasObservation(path, smallFull(seed))), seenAt = T0).single().locationId!!
    assertThat(catalog.markVerified(copy, smallFull(seed).fullHash!!, T0)).isTrue()
  }

  /** Le tre copie modificate (contenuti 2, 3 e 4), con l'originale (1) e l'ultima (4) al sicuro sul NAS: lo stato in cui la 1.1.0 si fermava. */
  private suspend fun threeEdits(): MediaId {
    val id = catalog.record(seen(1, 1)).mediaId!!
    for (row in 2..3) assertThat(catalog.record(seen(row, 1)).mediaId).isEqualTo(id)
    onNas(1, "Backup/S25/IMG_1.jpg")
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    for (row in 1..3) assertThat(catalog.record(seen(row, row + 1, at = row)).mediaId).isEqualTo(id)
    onNas(4, "Backup/S25/IMG_1 (2).jpg")
    assertThat(catalog.media(id)!!.versions).hasSize(4)
    return id
  }

  private suspend fun status(id: MediaId) = catalog.mediaSafety(id)!!.status

  private suspend fun next() = catalog.backupCandidates(camera, CatalogBackupKind.PHOTOS, null, 100).map { it.size to it.quickHash }

  private fun waiting(seed: Int) = smallFull(seed).let { it.size to it.quickHash }

  @Test
  fun leCopieDiMezzoVannoTutteSulNasPrimaDiDireAlSicuro() = runBlocking<Unit> {
    val id = threeEdits()
    assertThat(status(id)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    assertThat(catalog.safetyCounts(camera).safe).isEqualTo(0)

    assertThat(next()).containsExactly(waiting(2))
    onNas(2, "Versioni/Backup/S25/IMG_1 (versione 1).jpg")
    assertThat(status(id)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    assertThat(next()).containsExactly(waiting(3))
    onNas(3, "Versioni/Backup/S25/IMG_1 (versione 2).jpg")
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    assertThat(next()).isEmpty()
  }

  /** Il segno lasciato dalla 1.1.0 e' nel database: si rifa' una volta sola, solo per queste foto. */
  @Test
  fun ilSegnoLasciatoDallaVersioneDiPrimaSiRifaUnaVoltaSola() = runBlocking<Unit> {
    val id = threeEdits()
    val other = catalog.record(Observation(Db.phone("IMG_9.jpg", 109), FileStamp(smallFull(9).size, T0), smallFull(9), MediaKind.PHOTO, MediaSource.CAMERA, T0)).mediaId!!
    onNas(9, "Backup/S25/IMG_9.jpg")
    fun oldMark() = db.openHelper.writableDatabase.execSQL("UPDATE media SET safety = 'safe', backup_todo = 0 WHERE media_id = '${id.value}'")
    oldMark()
    assertThat(status(id)).isEqualTo(SafetyStatus.SAFE)
    assertThat(next()).isEmpty()

    assertThat(catalog.recheckPhoneVersions()).isEqualTo(1)
    assertThat(status(id)).isEqualTo(SafetyStatus.NO_NAS_COPY)
    assertThat(next()).containsExactly(waiting(2))
    assertThat(status(other)).isEqualTo(SafetyStatus.SAFE)

    oldMark()
    assertThat(catalog.recheckPhoneVersions()).isEqualTo(0)
  }

  /** Il ricontrollo parte dalle modifiche (di solito poche), non scorre tutta la libreria. */
  @Test
  fun ilRicontrolloNonScorreTuttaLaLibreria() = runBlocking<Unit> {
    val plan = db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN ${BackupQueries.MIDDLE_VERSIONS_ON_PHONE_SQL}").use { c ->
      buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("detail"))) }
    }
    println("Piano del ricontrollo: $plan")
    assertThat(plan.first()).contains("index_media_version_parent_version_id")
    assertThat(plan.none { it.startsWith("SCAN") }).isTrue()
  }

  /** Le due copie di mezzo solo nell'area comune: il guardiano fa la copia privata anche di quelle. */
  @Test
  fun ilGuardianoVedeAncheUnaCopiaDiMezzo() = runBlocking<Unit> {
    val id = threeEdits()
    catalog.recordAll(listOf(nasObservation("Album/IMG_1 a.jpg", smallFull(2), share = "NAS"), nasObservation("Album/IMG_1 b.jpg", smallFull(3), share = "NAS")), seenAt = T0)
    assertThat(status(id)).isEqualTo(SafetyStatus.ONLY_COMMON_COPY)
    assertThat(catalog.onlyCommonCopies(setOf(id), 10).map { it.common.path.value }).containsExactly("Album/IMG_1 a.jpg", "Album/IMG_1 b.jpg")
  }
}
