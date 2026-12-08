package dev.pampa.mycloudgallery.core.nasmedia

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationState
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.domain.Observation
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **Audit 8, Cantiere 2 (versioni mai doppie):** la scansione SMB non fa di un file nuovo in `Versioni/` un media a se' (sul dispositivo
 * che non ha fatto la modifica sarebbe la stessa foto due volte nella Libreria: la innesta l'indice come versione del suo media). I file di
 * `Versioni/` che il catalogo conosce gia' si guardano come sempre: nessuna assenza finta a fine giro, e uno segnato assente torna presente.
 */
@RunWith(AndroidJUnit4::class)
class VersionsFolderScanTest {

  private val h = ScanHarness()

  private val current = "Foto/IMG_1.jpg"
  private val archived = "Versioni/Foto/IMG_1 (originale).jpg"
  private val size = 1_500_000L

  @After
  fun close() = h.close()

  private fun nasAt(path: String) = Location.Nas(h.me, h.share, NasPath.of(path))

  /** Il catalogo conosce gia' la copia archiviata (l'ha messa li' questo dispositivo, o l'indice l'ha innestata). */
  private suspend fun alreadyKnown(path: String, modifiedAt: Long) {
    h.store.recordAll(
      listOf(Observation(nasAt(path), FileStamp(size, modifiedAt), Fingerprint(size, QuickHash("ab".repeat(32))), MediaKind.PHOTO, MediaSource.OTHER)),
      MediaCatalog.WhenUndecided.KEEP_SEPARATE,
      null,
      seenAt = 1L,
    )
  }

  @Test
  fun unFileNuovoInVersioniNonDiventaUnMedia() = runTest {
    h.photo(current, seed = 1)
    h.photo(archived, seed = 2)

    val report = h.scan()

    assertThat(report.complete).isTrue()
    assertThat(h.store.mediaIdAt(h.keyOf(current))).isNotNull()
    assertThat(h.store.mediaIdAt(h.keyOf(archived))).isNull()
    assertThat(h.catalog.nasLocationAt(nasAt(archived))).isNull()
    assertThat(h.db.mediaDao().count()).isEqualTo(1)
  }

  @Test
  fun unFileGiaNotoInVersioniSiGuardaENonDiventaAssente() = runTest {
    h.photo(current, seed = 1)
    val modifiedAt = h.nasNow - 30L * DAY
    h.photo(archived, size = size, seed = 2)
    alreadyKnown(archived, modifiedAt)

    val report = h.scan()

    assertThat(report.complete).isTrue()
    assertThat(h.store.stateOf(h.keyOf(archived))).isEqualTo(LocationState.PRESENT)
    assertThat(h.catalog.nasLocationAt(nasAt(archived))!!.state).isEqualTo(LocationState.PRESENT)
    assertThat(h.db.mediaDao().count()).isEqualTo(2)
  }

  @Test
  fun unFileDiVersioniNotoMaSegnatoAssenteTornaPresente() = runTest {
    h.photo(current, seed = 1)
    val modifiedAt = h.nasNow - 30L * DAY
    h.photo(archived, size = size, seed = 2)
    alreadyKnown(archived, modifiedAt)
    h.store.markVanishedInShare(h.me, h.share, epoch = Long.MAX_VALUE, cap = 10)
    assertThat(h.store.stateOf(h.keyOf(archived))).isEqualTo(LocationState.ABSENT)

    h.scan()

    assertThat(h.store.stateOf(h.keyOf(archived))).isEqualTo(LocationState.PRESENT)
    assertThat(h.catalog.nasLocationAt(nasAt(archived))!!.state).isEqualTo(LocationState.PRESENT)
  }
}
