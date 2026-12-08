package dev.pampa.mycloudgallery.nas

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.index.replica.store.IdentityOutcome
import dev.pampa.mycloudgallery.core.index.replica.store.MergedFile
import dev.pampa.mycloudgallery.core.index.replica.store.SharedIdentity
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationState
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.model.VersionKind
import dev.pampa.mycloudgallery.core.model.domain.Observation
import dev.pampa.mycloudgallery.core.trust.data.MetaFile
import dev.pampa.mycloudgallery.core.trust.data.MetaRecord
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **Audit 8, Cantiere 2** sulle porte vere del catalogo in `:app` (Robolectric, Room in memoria):
 * - Device B: la foto modificata da Device A (il file corrente al suo posto, l'originale archiviato in `Versioni/`) arriva dall'indice come
 *   **un media solo con due versioni**, mai come due foto; una copia archiviata di un media che qui non c'e' ancora non nasce;
 * - le assenze di un giro completo della scansione diventano lapidi (i percorsi arrivano all'outbox, mai nei log);
 * - la scansione sa quali posti il catalogo conosce anche se assenti.
 */
@RunWith(AndroidJUnit4::class)
class Audit8NasPortsTest {

  private val me = AccountId("test")
  private val share = "test"
  private val now = 1_800_000_000_000L
  private var db: GalleryDatabase? = null

  private val media = MediaId("00000000-0000-4000-8000-000000000001")
  private val original = VersionId("00000000-0000-4000-8000-000000000002")
  private val edited = VersionId("00000000-0000-4000-8000-000000000003")

  private val currentPath = "Foto/IMG_1.jpg"
  private val archivedPath = "Versioni/Foto/IMG_1 (originale).jpg"

  @After
  fun close() {
    db?.close()
  }

  private fun catalog(): MediaCatalog {
    val database = GalleryDatabase.build(ApplicationProvider.getApplicationContext<Context>(), name = null).also { db = it }
    return MediaCatalog(database, me, zone = { ZoneOffset.UTC }) { now }
  }

  private fun fingerprint(seed: Int): Fingerprint = Fingerprint.ofContent(Random(seed).nextBytes(200_000)).copy(fullHash = null)

  /** La vista fusa di un record di Device A (lo stesso record da' vincente e identita', con il tipo e il genitore della versione). */
  private fun merged(path: String, fp: Fingerprint, version: VersionId, kind: VersionKind, parent: VersionId?): MergedFile {
    val sharePath = SharePath.parseMediaPath(path)
    val file = MetaFile(
      stamp = NasStamp(fp.size, now - 86_400_000L),
      quickHash = fp.quickHash,
      mediaId = media,
      versionId = version,
      parentVersionId = parent,
      versionKind = kind,
      kind = MediaKind.PHOTO,
      source = MediaSource.OTHER,
    )
    return MergedFile(
      pathKey = path.lowercase(),
      path = sharePath,
      winner = MetaRecord.Present(sharePath, 1, file),
      winnerDevice = "a",
      provisional = true,
      identity = SharedIdentity(media, version, ContentKey.of(fp.quickHash, fp.size), kind, parent),
    )
  }

  @Test
  fun deviceB_laFotoModificataArrivaComeUnMediaConDueVersioniMaiDueFoto() = runBlocking<Unit> {
    val c = catalog()
    val port = CatalogReplicaPort(c, { me }, { it })
    val editedFp = fingerprint(1)
    val originalFp = fingerprint(2)

    // Come `LocalReplica`: prima i file dei media, poi le copie archiviate in `Versioni/`.
    val first = port.applyMerged(share, listOf(merged(currentPath, editedFp, edited, VersionKind.EDITED, original)))
    assertThat(first).containsExactly(IdentityOutcome.ADOPTED)
    val second = port.applyMerged(share, listOf(merged(archivedPath, originalFp, original, VersionKind.ORIGINAL, null)))
    assertThat(second).containsExactly(IdentityOutcome.CONVERGED)

    assertThat(db!!.mediaDao().count()).isEqualTo(1)
    val graph = c.media(media)!!
    assertThat(graph.versions.map { it.id }).containsExactly(original, edited)
    assertThat(graph.originalVersion.id).isEqualTo(original)
    assertThat(graph.currentVersionId).isEqualTo(edited)
    assertThat(graph.currentVersion.parentId).isEqualTo(original)
    assertThat(graph.locations).hasSize(2)
    assertThat(c.indexRows(listOf(media)).map { it.mediaId }).containsExactly(media.value)

    // Un secondo giro della replica con gli stessi record non cambia niente.
    port.applyMerged(share, listOf(merged(currentPath, editedFp, edited, VersionKind.EDITED, original)))
    port.applyMerged(share, listOf(merged(archivedPath, originalFp, original, VersionKind.ORIGINAL, null)))
    assertThat(db!!.mediaDao().count()).isEqualTo(1)
    assertThat(c.media(media)!!.versions).hasSize(2)
  }

  @Test
  fun deviceB_unaCopiaArchiviataDiUnMediaCheQuiNonCeNonNasce() = runBlocking<Unit> {
    val c = catalog()
    val port = CatalogReplicaPort(c, { me }, { it })
    val outcome = port.applyMerged(share, listOf(merged(archivedPath, fingerprint(3), original, VersionKind.ORIGINAL, null)))
    assertThat(outcome).containsExactly(IdentityOutcome.DEFERRED)
    assertThat(db!!.mediaDao().count()).isEqualTo(0)
    assertThat(c.nasLocationAt(Location.Nas(me, share, NasPath.of(archivedPath)))).isNull()
  }

  @Test
  fun leAssenzeDiUnGiroCompletoArrivanoAlleLapidiEIPostiAssentiRestanoNoti() = runBlocking<Unit> {
    val c = catalog()
    val tombstones = ArrayList<Pair<String, List<NasPath>>>()
    val store = MediaCatalogScanStore(c) { s, paths -> tombstones += s to paths }
    val fp = fingerprint(4)
    c.recordAll(
      listOf(Observation(Location.Nas(me, share, NasPath.of("Foto/A.jpg")), FileStamp(fp.size, now), fp, MediaKind.PHOTO, MediaSource.OTHER)),
      MediaCatalog.WhenUndecided.KEEP_SEPARATE,
      seenAt = now,
    )

    val count = store.markVanishedInShare(me, share, epoch = now + 1, cap = 10)

    assertThat(count).isEqualTo(1)
    assertThat(tombstones).containsExactly(share to listOf(NasPath.of("Foto/A.jpg")))
    assertThat(c.nasLocationAt(Location.Nas(me, share, NasPath.of("Foto/A.jpg")))!!.state).isEqualTo(LocationState.ABSENT)
    val key = Location.Nas(me, share, NasPath.of("Foto/A.jpg")).key
    val unknown = Location.Nas(me, share, NasPath.of("Foto/B.jpg")).key
    assertThat(store.knownAnyState(listOf(key, unknown))).containsExactly(key)
  }

  @Test
  fun unaLapideCheNonSiAccodaNonFermaLaScansione() = runBlocking<Unit> {
    val c = catalog()
    val store = MediaCatalogScanStore(c) { _, _ -> throw IllegalStateException("outbox chiusa") }
    val fp = fingerprint(5)
    c.recordAll(
      listOf(Observation(Location.Nas(me, share, NasPath.of("Foto/C.jpg")), FileStamp(fp.size, now), fp, MediaKind.PHOTO, MediaSource.OTHER)),
      MediaCatalog.WhenUndecided.KEEP_SEPARATE,
      seenAt = now,
    )
    assertThat(store.markVanishedInShare(me, share, epoch = now + 1, cap = 10)).isEqualTo(1)
  }
}
