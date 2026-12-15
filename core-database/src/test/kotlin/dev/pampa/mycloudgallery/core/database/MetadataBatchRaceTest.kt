package dev.pampa.mycloudgallery.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.Db.T0
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.model.WorkErrorCode
import dev.pampa.mycloudgallery.core.model.WorkStage
import dev.pampa.mycloudgallery.core.model.WorkState
import dev.pampa.mycloudgallery.core.model.WorkStatus
import dev.pampa.mycloudgallery.core.model.domain.WorkRules
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B5 (revisione di Wave A): `MediaCatalog.recordMetadataBatch` scrive solo gli esiti META che valgono ancora al commit. Fra la lettura dei byte e
 * il commit del lotto un editor puo' registrare una versione nuova (META `PENDING` sulla nuova), un'unione puo' togliere un media del lotto, un
 * altro puo' chiudere la fase: quegli esiti si scartano per intero, gli altri si scrivono, e il lotto non fallisce.
 */
@RunWith(AndroidJUnit4::class)
class MetadataBatchRaceTest : CatalogTestBase() {

  private suspend fun phone(n: Int) = catalog.record(phoneObservation("IMG_$n.jpg", 100L + n, smallFull(n), T0 - n)).mediaId!!

  private suspend fun meta(id: MediaId): WorkState = catalog.workStates(id).first { it.stage == WorkStage.META }

  /** L'esito "letto" che META scriverebbe per [id] sulla versione [version], con lo stato [state] letto prima dei byte. */
  private fun read(id: MediaId, state: WorkState, version: VersionId) =
    MetadataWrite(id, WorkRules.succeeded(state, version, now), version, exifMetadata(EXIF_TAKEN), MediaKind.MOTION_PHOTO)

  @Test
  fun unaVersioneNuovaEUnMediaUnitoDuranteIlLottoNonSiSovrascrivonoNeFannoFallireIlLotto() = runBlocking<Unit> {
    val edited = phone(1)
    val copy = phone(2)
    val healthy = phone(3)
    val base = phone(4)
    // Quello che META ha letto prima dei byte: stati e versioni correnti di allora.
    val v1 = catalog.versionOf(edited)
    val copyVersion = catalog.versionOf(copy)
    val healthyVersion = catalog.versionOf(healthy)
    val writes = listOf(
      read(edited, meta(edited), v1),
      read(copy, meta(copy), copyVersion),
      read(healthy, meta(healthy), healthyVersion),
    )

    // Intanto: (a) un editor salva una versione nuova di [edited] (META torna PENDING su V2)...
    val bytes = smallFull(11)
    val v2 = catalog.addEditedVersion(edited, v1, bytes.fullHash!!, bytes.quickHash, bytes.size)!!
    assertThat(meta(edited).status).isEqualTo(WorkStatus.PENDING)
    assertThat(meta(edited).versionId).isEqualTo(v2)
    // ...e (b) [copy] era la copia salvata da un editor di [base]: diventa una sua versione e il media [copy] se ne va (alias).
    assertThat(catalog.linkCopyAsVersion(base, copy, catalog.versionOf(base))).isEqualTo(copyVersion)
    assertThat(db.mediaDao().get(copy.value)).isNull()
    val baseBefore = meta(base)
    val changesBefore = catalog.changeSeq()

    val outcome = catalog.recordMetadataBatch(writes)

    assertThat(outcome.recorded).containsExactly(healthy)
    assertThat(outcome.discarded).containsExactly(edited, copy)
    // (a) Il PENDING della versione nuova resta: niente DONE(V1), niente metadati ne' tipo da byte che non sono piu' i correnti.
    val editedMeta = meta(edited)
    assertThat(editedMeta.status).isEqualTo(WorkStatus.PENDING)
    assertThat(editedMeta.versionId).isEqualTo(v2)
    assertThat(db.mediaDao().get(edited.value)!!.kind).isEqualTo(MediaKind.PHOTO.code)
    assertThat(db.versionDao().metadata(v1.value)?.takenAtUtc).isNotEqualTo(EXIF_TAKEN)
    assertThat(db.versionDao().metadata(v2.value)?.takenAtUtc).isNotEqualTo(EXIF_TAKEN)
    // (b) Il media unito non fa fallire il lotto e il suo esito non finisce sul media in cui e' entrato.
    assertThat(meta(base)).isEqualTo(baseBefore)
    assertThat(meta(base).status).isEqualTo(WorkStatus.PENDING)
    assertThat(meta(base).versionId).isEqualTo(copyVersion)
    assertThat(db.mediaDao().get(base.value)!!.kind).isEqualTo(MediaKind.PHOTO.code)
    assertThat(db.versionDao().metadata(copyVersion.value)?.takenAtUtc).isNotEqualTo(EXIF_TAKEN)
    // L'elemento sano del lotto: fase fatta, metadati e tipo scritti, un solo cambiamento annunciato.
    assertThat(meta(healthy).status).isEqualTo(WorkStatus.DONE)
    assertThat(meta(healthy).versionId).isEqualTo(healthyVersion)
    assertThat(db.versionDao().metadata(healthyVersion.value)!!.takenAtUtc).isEqualTo(EXIF_TAKEN)
    assertThat(db.mediaDao().get(healthy.value)!!.kind).isEqualTo(MediaKind.MOTION_PHOTO.code)
    assertThat(catalog.changeSeq() - changesBefore).isEqualTo(1L)
    db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { assertThat(it.count).isEqualTo(0) }
  }

  @Test
  fun unaFaseGiaChiusaDaUnAltroNonSiSovrascrive() = runBlocking<Unit> {
    val closed = phone(5)
    val healthy = phone(6)
    val version = catalog.versionOf(closed)
    val seen = meta(closed)
    val failure = MetadataWrite(closed, WorkRules.failed(seen.copy(versionId = version), WorkErrorCode("DECODE_FAILED"), now))
    val ok = read(healthy, meta(healthy), catalog.versionOf(healthy))
    // Un altro (la META del NAS sulla stessa versione) ha gia' chiuso la fase.
    catalog.updateWork(closed, WorkRules.succeeded(seen, version, now))

    val outcome = catalog.recordMetadataBatch(listOf(failure, ok))

    assertThat(outcome.recorded).containsExactly(healthy)
    assertThat(outcome.discarded).containsExactly(closed)
    assertThat(meta(closed).status).isEqualTo(WorkStatus.DONE)
    assertThat(meta(closed).attempts).isEqualTo(0)
    assertThat(meta(healthy).status).isEqualTo(WorkStatus.DONE)
  }

  @Test
  fun unMediaCancellatoONessunEsitoValidoNonScriveNiente() = runBlocking<Unit> {
    val gone = MediaId.random()
    val outcome = catalog.recordMetadataBatch(
      listOf(MetadataWrite(gone, WorkRules.pending(WorkStage.META, VersionId.random(), now).copy(status = WorkStatus.DONE), null)),
    )
    assertThat(outcome.recorded).isEmpty()
    assertThat(outcome.discarded).containsExactly(gone)
    assertThat(catalog.recordMetadataBatch(emptyList()).recorded).isEmpty()
  }

  private companion object {
    const val EXIF_TAKEN: Long = T0 - 7 * Db.DAY
  }
}
