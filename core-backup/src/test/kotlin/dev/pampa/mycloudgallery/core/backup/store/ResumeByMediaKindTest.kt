package dev.pampa.mycloudgallery.core.backup.store

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.NewBackupItem
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.backup.contract.UploadKind
import dev.pampa.mycloudgallery.core.backup.testing.FakeBackupClock
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.entity.MediaEntity
import dev.pampa.mycloudgallery.core.database.entity.MediaVersionEntity
import dev.pampa.mycloudgallery.core.database.transaction
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **C3 (audit 1, cantiere 3)**: il diario su Room legge gli elementi da riprendere **per tipo di media**, nella query (`EXISTS`/`NOT EXISTS` un media
 * `video`), con il tetto e il cursore del giro. Un arretrato di centinaia di foto aperte non toglie mai il posto ai video (prima: i primi 10.000
 * aperti, poi il filtro in memoria, e i video oltre il tetto non arrivavano mai). Le versioni gia' in coda si trovano con una query per pagina.
 */
@RunWith(RobolectricTestRunner::class)
class ResumeByMediaKindTest {

  private val opened = ArrayList<GalleryDatabase>()
  private val context: Application get() = ApplicationProvider.getApplicationContext()
  private val clock = FakeBackupClock()

  private fun database(): GalleryDatabase = GalleryDatabase.build(context, null).also { opened += it }

  @After
  fun close() {
    opened.forEach { it.close() }
    opened.clear()
  }

  private class Seeded(val media: MediaId, val version: VersionId, val video: Boolean)

  /** Media e versioni nel catalogo (le chiavi esterne di `backup_item`), foto o video. */
  private suspend fun GalleryDatabase.seed(count: Int, video: Boolean): List<Seeded> = transaction {
    List(count) {
      val media = MediaId.random()
      val version = VersionId.random()
      mediaDao().insert(
        MediaEntity(
          mediaId = media.value, kind = if (video) "video" else "photo", source = "camera", ownerAccount = null, groupId = null,
          currentVersionId = version.value, createdAt = 0, updatedAt = 0, sortTime = 0, presence = "phone", safety = "no_nas_copy",
        ),
      )
      versionDao().insert(
        MediaVersionEntity(
          versionId = version.value, mediaId = media.value, kind = "original", parentVersionId = null, size = 1_234,
          quickHash = "a".repeat(64), fullHash = null, corrections = "", createdAt = 0,
        ),
      )
      Seeded(media, version, video)
    }
  }

  private fun newItem(seeded: Seeded, index: Int) = NewBackupItem(
    kind = UploadKind.NEW_COPY,
    mediaId = seeded.media,
    versionId = seeded.version,
    size = 1_234,
    phone = PhoneRef("external_primary", index.toLong() + 1, "v1"),
    expected = FileStamp(1_234, 5_000, 7),
    share = "test",
    planned = SharePath.parse("Backup/S25/2026/10/${if (seeded.video) "VID" else "IMG"}_$index.${if (seeded.video) "mp4" else "jpg"}"),
    quickHash = QuickHash("a".repeat(64)),
  )

  @Test
  fun iVideoNonRestanoMaiDietroAUnArretratoDiFoto() = runBlocking<Unit> {
    val db = database()
    val store = RoomBackupStore(db, clock)
    // Prima 400 foto aperte (id piu' vecchi), poi 5 video.
    val photos = db.seed(400, video = false)
    val videos = db.seed(5, video = true)
    store.create(photos.mapIndexed { i, s -> newItem(s, i) })
    val videoItems = store.create(videos.mapIndexed { i, s -> newItem(s, 1_000 + i) })
    assertThat(store.resumesByMedia).isTrue()

    // Il vecchio tetto senza tipo: i video non ci sono nei primi 300.
    assertThat(store.itemsToResume(300).map { it.id }).containsNoneIn(videoItems.map { it.id })
    // Per tipo di media: i video ci sono tutti, subito.
    val resumedVideos = store.itemsToResume(300, setOf(UploadKind.NEW_COPY), BackupKind.VIDEOS)
    assertThat(resumedVideos.map { it.id }).containsExactlyElementsIn(videoItems.map { it.id }).inOrder()
    // Le foto: il tetto, dal piu' vecchio, solo foto.
    val firstPage = store.itemsToResume(300, setOf(UploadKind.NEW_COPY), BackupKind.PHOTOS)
    assertThat(firstPage).hasSize(300)
    assertThat(firstPage.map { it.mediaId }.toSet()).containsNoneIn(videos.map { it.media })
    assertThat(firstPage.map { it.id.value }).isInOrder()
    // Il cursore del giro: la pagina dopo parte dall'ultimo id letto.
    val secondPage = store.itemsToResume(300, setOf(UploadKind.NEW_COPY), BackupKind.PHOTOS, afterId = firstPage.last().id.value)
    assertThat(secondPage).hasSize(100)
    assertThat(secondPage.first().id.value).isGreaterThan(firstPage.last().id.value)
    // Senza tipo di media, solo i tipi chiesti.
    assertThat(store.itemsToResume(1_000, setOf(UploadKind.INCOMING), null)).isEmpty()
    assertThat(store.itemsToResume(1_000, setOf(UploadKind.NEW_COPY), null)).hasSize(405)
  }

  @Test
  fun leVersioniGiaInCodaConUnaQueryPerPagina() = runBlocking<Unit> {
    val db = database()
    val store = RoomBackupStore(db, clock)
    val seeded = db.seed(4, video = false)
    store.create(seeded.take(3).mapIndexed { i, s -> newItem(s, i) })
    val planned = store.openAmong(seeded.map { it.version })
    assertThat(planned).containsExactlyElementsIn(seeded.take(3).map { it.version })
    assertThat(store.openAmong(emptyList())).isEmpty()
  }
}
