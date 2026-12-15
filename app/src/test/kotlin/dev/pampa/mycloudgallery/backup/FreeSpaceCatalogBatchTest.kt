package dev.pampa.mycloudgallery.backup

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.free.FreeSpaceCursor
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaMetadata
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.QuickHashAlgorithm
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.model.domain.Observation
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Wave A3 (5.2): le pagine di "Libera spazio" si leggono a lotti (`MediaCatalog.mediaBriefs`: grafi, MIME e problemi con un `IN` per tabella).
 * Sul catalogo vero in memoria: ogni media della pagina e' **uguale** a quello del percorso di prima, un media alla volta (grafo, MIME della
 * versione corrente, problema del backup, giorno e ordine della pagina o, per id, delle righe dell'indice, LS-15).
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FreeSpaceCatalogBatchTest {

  private val db = GalleryDatabase.build(ApplicationProvider.getApplicationContext(), name = null)
  private val catalog = MediaCatalog(db, AccountId.of("alessio"))

  @After
  fun close() = db.close()

  private fun sha256Of(bytes: ByteArray): Sha256 =
    Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })

  private suspend fun photo(n: Int, mime: String? = null): MediaId {
    val bytes = ByteArray(1_000 + n) { (it * 31 + n).toByte() }
    val id = catalog.record(
      Observation(
        location = Location.Phone("external_primary", "DCIM/Camera/", "IMG_$n.jpg", mediaStoreId = 100L + n, mediaStoreVersion = "v1"),
        stamp = FileStamp(bytes.size.toLong(), 1_700_000_000_000L + n * 60_000L),
        fingerprint = Fingerprint(bytes.size.toLong(), QuickHashAlgorithm.ofContent(bytes), sha256Of(bytes)),
        kind = MediaKind.PHOTO,
        source = MediaSource.CAMERA,
      ),
    ).mediaId!!
    if (mime != null) catalog.updateMetadata(catalog.media(id)!!.currentVersionId, MediaMetadata(mimeType = mime))
    return id
  }

  @Test
  fun laPaginaALottiEUgualeAlPercorsoDiPrimaUnMediaAllaVolta() = runBlocking<Unit> {
    val plain = photo(1)
    val jpeg = photo(2, mime = "image/jpeg")
    val troubled = photo(3, mime = "image/heic")
    catalog.markBackupProblem(troubled, BackupProblemCode.MEDIA_PERMISSION.code)
    val free = CatalogFreeSpaceCatalog(catalog)

    val page = free.phoneMedia(null, 10)
    val expected = catalog.phoneMedia(null, 10)
    assertThat(page.map { it.id }).containsExactlyElementsIn(expected.map { it.mediaId }).inOrder()
    assertThat(page.map { it.id }).containsExactly(plain, jpeg, troubled)
    for (item in page) {
      val row = expected.single { it.mediaId == item.id }
      assertThat(item.sortTime).isEqualTo(row.sortTime)
      assertThat(item.localDay).isEqualTo(row.localDay)
      assertThat(item.media).isEqualTo(catalog.media(item.id))
      assertThat(item.mime).isEqualTo(catalog.versionMetadata(item.media.currentVersionId)?.mimeType)
      assertThat(item.problem).isEqualTo(catalog.mediaSafety(item.id)?.problem?.let(CatalogBackupCatalog::problemOf))
    }
    assertThat(page.single { it.id == troubled }.problem).isEqualTo(BackupProblemCode.MEDIA_PERMISSION)
    assertThat(page.single { it.id == jpeg }.mime).isEqualTo("image/jpeg")
    assertThat(page.single { it.id == plain }.mime).isNull()
    assertThat(page.single { it.id == plain }.problem).isNull()

    // A pagine: il cursore riprende dopo l'ultimo, nello stesso ordine.
    val first = free.phoneMedia(null, 2)
    val rest = free.phoneMedia(FreeSpaceCursor(first.last().sortTime, first.last().id), 2)
    assertThat((first + rest).map { it.id }).containsExactlyElementsIn(page.map { it.id }).inOrder()

    // Per id: gli sconosciuti mancano, i ripetuti una volta, nell'ordine chiesto; giorno e ordine dalle righe dell'indice.
    val unknown = MediaId("00000000-0000-4000-8000-000000000999")
    val asked = free.media(listOf(troubled, unknown, jpeg, troubled))
    assertThat(asked.map { it.id }).containsExactly(troubled, jpeg).inOrder()
    val rows = catalog.indexRows(listOf(troubled, jpeg)).associateBy { it.mediaId }
    for (item in asked) {
      val row = rows.getValue(item.id.value)
      val same = page.single { it.id == item.id }
      assertThat(item.sortTime).isEqualTo(row.sortTime)
      assertThat(item.localDay).isEqualTo(row.localDay.takeIf { it != 0 })
      assertThat(item.media).isEqualTo(same.media)
      assertThat(item.problem).isEqualTo(same.problem)
      assertThat(item.mime).isEqualTo(same.mime)
    }
    assertThat(free.media(emptyList())).isEmpty()
  }
}
