package dev.pampa.mycloudgallery.core.albums.personal

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.albums.contract.AddOutcome
import dev.pampa.mycloudgallery.core.albums.contract.CreateOutcome
import dev.pampa.mycloudgallery.core.albums.testing.FakeAlbumFamily
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.VisibleMedia
import dev.pampa.mycloudgallery.core.library.noop.EmptyTimelineSnapshot
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.personal.store.LedgerPersonalStore
import dev.pampa.mycloudgallery.core.personal.testing.InMemoryPersonalLedger
import dev.pampa.mycloudgallery.core.trust.crypto.TrustIds
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Wave 2C — ALBUM FUORI DAL THREAD PRINCIPALE: il contenuto di un album (righe, filtro dei nascosti, ordine) si calcola sul dispatcher di calcolo anche
 * quando chi lo raccoglie (la pagina dell'album) e' su un altro thread. Prima `map` girava nel contesto di chi raccoglieva: con Compose, il thread principale.
 * Il filtro dei nascosti resta lo stesso (D22): un nascosto non compare.
 */
@RunWith(AndroidJUnit4::class)
class CatalogAlbumsOffMainTest {

  private val room = AlbumsRoom()
  private val ledger = InMemoryPersonalLedger()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val compute = Executors.newSingleThreadExecutor { Thread(it, "album-calcolo") }.asCoroutineDispatcher()

  @After
  fun close() {
    scope.cancel()
    compute.close()
    room.close()
  }

  @Test
  fun ilContenutoDiUnAlbumSiCalcolaSulDispatcherDiCalcolo_NonSuQuelloDiChiRaccoglie() = runBlocking<Unit> {
    val threads = CopyOnWriteArrayList<String>()
    val real = RoomVisibility(room)
    val recording = object : VisibleMedia, HiddenMask {
      override val snapshot: StateFlow<TimelineSnapshot?> get() = real.snapshot

      override suspend fun visible(ids: Collection<MediaId>): Set<MediaId> = real.visible(ids).also { threads += threadName() }

      override suspend fun hiddenAmong(ids: Collection<MediaId>): Set<MediaId> = real.hiddenAmong(ids).also { threads += threadName() }
    }
    val store = LedgerPersonalStore(TrustIds.random(), { T0 }, ledger, RoomFingerprints(room))
    val albums = CatalogAlbums(store, room.catalog, room.db, recording, recording, FakeAlbumFamily(account = AccountId("alessio")), scope, compute = compute)
    val photos = (1..3).map { room.record(it) }
    val manual = (albums.create("Mare", AlbumKind.MANUAL, null) as CreateOutcome.Created).id
    assertThat(albums.add(manual, photos)).isEqualTo(AddOutcome.Added(3, 0))
    real.snapshot.value = EmptyTimelineSnapshot

    threads.clear()
    val caller = threadName()
    val content = albums.content(manual).first { it != null }!!

    assertThat(content.album.id).isEqualTo(manual)
    assertThat(threads).isNotEmpty()
    assertThat(threads).doesNotContain(caller)
    assertThat(threads.toSet()).containsExactly("album-calcolo")
  }
}

/**
 * Il nome del thread di adesso, senza il suffisso che `kotlinx.coroutines` aggiunge in modalita' debug (` @coroutine#N`, attiva con le asserzioni della
 * JVM, come sotto Gradle): la prova confronta il thread, non la coroutine.
 */
private fun threadName(): String = Thread.currentThread().name.substringBefore(" @coroutine#")
