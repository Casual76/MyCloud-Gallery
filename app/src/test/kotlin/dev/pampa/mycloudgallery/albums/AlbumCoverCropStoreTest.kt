package dev.pampa.mycloudgallery.albums

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.integration.Attese
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave A4 (Audit P4 4.1): i ritagli di copertina degli album. Un album senza ritaglio non rilegge il disco a ogni ricomposizione (cache negativa), la chiave
 * in memoria non passa da uno SHA-256 (lo si calcola una volta per album, solo per il nome del file) e un `save` riempie lo stesso stato che le schermate
 * stanno gia' guardando.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class AlbumCoverCropStoreTest {

  private val app: Application get() = ApplicationProvider.getApplicationContext()

  private suspend fun until(what: () -> Boolean) {
    withTimeout(Attese.TETTO) { while (!what()) delay(5) }
  }

  @Test
  fun unAlbumSenzaRitaglio_nonRileggeIlDisco_eLoShaSiFaUnaVolta() = runBlocking {
    val store = AlbumCoverCropStore(app)
    store.clearAll()
    val album = AlbumId.random()
    val media = MediaId.random()
    val state = store.imageOf(album, media)
    // Le ricomposizioni chiedono di continuo la stessa copertina.
    repeat(200) { assertThat(store.imageOf(album, media)).isSameInstanceAs(state) }
    until { store.diskReads >= 1 }
    repeat(200) { store.imageOf(album, media) }
    delay(50)
    assertThat(state.value).isNull()
    assertThat(store.diskReads).isEqualTo(1)
    assertThat(store.hashes).isEqualTo(1)
    // Una voce "mancante" non pesa fra le copertine caricate.
    assertThat(store.cachedCount).isEqualTo(0)
    assertThat(store.cachedBytes).isEqualTo(0)
  }

  @Test
  fun unSaveRiempieLoStatoGiaGuardato_senzaAltriHash() = runBlocking {
    val store = AlbumCoverCropStore(app)
    store.clearAll()
    val album = AlbumId.random()
    val media = MediaId.random()
    val bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
    try {
      val state = store.imageOf(album, media)
      until { store.diskReads >= 1 }
      assertThat(store.save(album, media, bitmap)).isTrue()
      assertThat(state.value).isNotNull()
      assertThat(store.cachedCount).isEqualTo(1)
      assertThat(store.hashes).isEqualTo(1)
      repeat(100) { assertThat(store.imageOf(album, media).value).isNotNull() }
      assertThat(store.diskReads).isEqualTo(1)
      // Il media nascosto: il ritaglio sparisce da disco e da memoria, e la voce nuova legge il disco una volta sola.
      store.clearMedia(media)
      assertThat(state.value).isNull()
      val again = store.imageOf(album, media)
      until { store.diskReads >= 2 }
      repeat(100) { store.imageOf(album, media) }
      delay(50)
      assertThat(again.value).isNull()
      assertThat(store.diskReads).isEqualTo(2)
    } finally {
      bitmap.recycle()
      store.clearAll()
    }
  }

  @Test
  fun leVociMancantiNonEspellonoLeCopertineCaricate() = runBlocking {
    val store = AlbumCoverCropStore(app, maxEntries = 2)
    store.clearAll()
    val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
    try {
      val album = AlbumId.random()
      val media = MediaId.random()
      assertThat(store.save(album, media, bitmap)).isTrue()
      val loaded = store.imageOf(album, media)
      // Dieci album senza ritaglio (sotto il tetto di tutte le voci, 2 x 8): la copertina caricata resta.
      repeat(10) { store.imageOf(AlbumId.random(), MediaId.random()) }
      until { store.diskReads >= 10 }
      assertThat(store.cachedCount).isEqualTo(1)
      assertThat(loaded.value).isNotNull()
      assertThat(store.imageOf(album, media)).isSameInstanceAs(loaded)
    } finally {
      bitmap.recycle()
      store.clearAll()
    }
  }

  @Test
  fun ilTettoDelleCopertineEDiSessantaquattro() {
    assertThat(AlbumCoverCropStore.MAX_CACHED).isEqualTo(64)
  }
}
