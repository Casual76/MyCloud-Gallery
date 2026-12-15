package dev.pampa.mycloudgallery.faces

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.MediaGroupKind
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.PersonalFlags
import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.domain.Observation
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B4: dopo uno split di gruppo seguito da «Nascondi» del membro uscito, la mappa in cache di [FacesCellIndex] (30 s) puo' ancora associare
 * il contenuto del membro alla vecchia copertina pubblica. [FacesCellIndex.liveCellsOwning] legge direttamente Room (`cellContentKeysOf`) e
 * rifiuta subito la vecchia copertina; su catalogo assente o errore di I/O fallisce chiuso (vuoto).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FacesCellIndexSplitTest {

  private val t0 = 1_760_000_000_000L
  private val db = GalleryDatabase.build(ApplicationProvider.getApplicationContext(), name = null)
  private val catalog = MediaCatalog(db, AccountId.of("alessio"), zone = { ZoneId.of("Europe/Rome") }) { t0 }

  @After
  fun tearDown() {
    db.close()
  }

  private fun obs(name: String, size: Long, qhHex: String) = Observation(
    Location.Phone("external_primary", "DCIM/Camera/", name, mediaStoreId = size, mediaStoreVersion = "store-v1"),
    FileStamp(size = size, modifiedAtMillis = t0),
    Fingerprint(size, QuickHash(qhHex.repeat(32))),
    MediaKind.PHOTO,
    MediaSource.CAMERA,
    null,
  )

  @Test
  fun dopoSplitENascondiEntroTrentaSecondi_liveCellsOwningRevocaSubitoLaVecchiaCopertina() = runBlocking<Unit> {
    val coverObs = obs("cover.jpg", 10_001L, "aa")
    val memberObs = obs("member.jpg", 10_002L, "bb")
    val cover = catalog.record(coverObs, MediaCatalog.WhenUndecided.KEEP_SEPARATE).mediaId!!
    val member = catalog.record(memberObs, MediaCatalog.WhenUndecided.KEEP_SEPARATE).mediaId!!
    val memberKey = ContentKey.of(memberObs.fingerprint)
    val group = catalog.group(MediaGroupKind.BURST, listOf(cover, member), cover)

    // Orologio fermo: siamo dentro la finestra di cache di 30 s di FacesCellIndex.
    var nowNanos = 1_000L
    val index = FacesCellIndex(catalog = { catalog }, nanos = { nowNanos }, refreshNanos = FacesCellIndex.REFRESH_NANOS)
    assertThat(index.cellsWith(listOf(memberKey))[memberKey]).containsExactly(cover)
    assertThat(index.liveCellsOwning(memberKey, listOf(cover))).containsExactly(cover)
    val versionBefore = index.catalogVersion()
    assertThat(versionBefore).isNotNull()

    // Split del gruppo e «Nascondi» del membro uscito, 1 ms dopo (molto prima dei 30 s).
    nowNanos += 1_000_000L
    catalog.ungroup(group)
    catalog.setPersonalFlags(member, PersonalFlags(hidden = true))

    // La mappa in cache di 30 s ha ancora il vecchio abbinamento cover <- memberKey...
    assertThat(index.cellsWith(listOf(memberKey))[memberKey]).containsExactly(cover)
    // ... ma `catalogVersion()` e' gia' avanzato (invalida subito `dictionaryMemo`/`proposalMemo`) e la verifica live revoca la copertina.
    assertThat(index.catalogVersion()).isNotEqualTo(versionBefore)
    assertThat(index.liveCellsOwning(memberKey, listOf(cover))).isEmpty()
    assertThat(index.liveCellsOwning(memberKey, listOf(cover, member))).isEmpty()
    val liveKeys = index.liveKeysOf(listOf(cover, member))
    assertThat(liveKeys[cover].orEmpty()).doesNotContain(memberKey)
    assertThat(liveKeys).doesNotContainKey(member)
  }

  @Test
  fun senzaCatalogoOSuErroreIo_liveCellsOwningFallisceChiuso() = runBlocking<Unit> {
    val coverObs = obs("cover.jpg", 10_003L, "cc")
    val cover = catalog.record(coverObs, MediaCatalog.WhenUndecided.KEEP_SEPARATE).mediaId!!
    val key = ContentKey.of(coverObs.fingerprint)

    var mode = 0
    val index = FacesCellIndex(
      catalog = {
        when (mode) {
          0 -> catalog
          1 -> null
          else -> throw IOException("catalogo irraggiungibile")
        }
      },
    )
    assertThat(index.cellsWith(listOf(key))[key]).containsExactly(cover)
    assertThat(index.liveCellsOwning(key, listOf(cover))).containsExactly(cover)
    assertThat(index.liveKeysOf(listOf(cover))[cover]).contains(key)
    assertThat(index.catalogVersion()).isNotNull()

    mode = 1
    assertThat(index.liveCellsOwning(key, listOf(cover))).isEmpty()
    assertThat(index.liveKeysOf(listOf(cover))).isEmpty()
    assertThat(index.catalogVersion()).isNull()

    mode = 2
    assertThat(index.liveCellsOwning(key, listOf(cover))).isEmpty()
    assertThat(index.liveKeysOf(listOf(cover))).isEmpty()
    assertThat(index.catalogVersion()).isNull()
  }
}
