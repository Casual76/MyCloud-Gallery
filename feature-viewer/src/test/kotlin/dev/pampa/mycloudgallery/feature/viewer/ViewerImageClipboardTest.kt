package dev.pampa.mycloudgallery.feature.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents
import dev.pampa.mycloudgallery.core.model.MediaRef
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cantiere 7 (Wave 2D), review della Wave 2 (M2, M3, N3, N9): "Copia" del viewer con gli appunti delle integrazioni.
 *  - una foto solo sul NAS si copia (prima la voce non c'era), **mai dai Nascosti** (li' la voce non compare: niente voce morta, D13);
 *  - con "Rimuovi la posizione" acceso la voce resta, come "Copia senza posizione", perche' la copia passa dagli appunti che la tolgono (MC-2 resta per
 *    chi non li ha e per i Nascosti);
 *  - una foto del telefono con l'impostazione spenta resta sulla copia di sempre (l'URI del telefono: vale anche fuori dalla vista della Libreria, D36);
 *  - video, RAW e tipi ignoti non vanno negli appunti come immagine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "it")
class ViewerImageClipboardTest {

  private val context: Context = ApplicationProvider.getApplicationContext()
  private val phoneJpeg = MediaRef.Phone("external_primary", 7L, "image/jpeg")
  private val phoneVideo = MediaRef.Phone("external_primary", 8L, "video/mp4")
  private val nasJpeg = MediaRef.Nas(locationId = 3L, contentKey = 11L, mime = "image/jpeg")
  private val nasHeic = MediaRef.Nas(locationId = 4L, contentKey = 12L, mime = "image/heic; charset=binary")
  private val nasRaw = MediaRef.Nas(locationId = 5L, contentKey = 13L, mime = "image/x-adobe-dng")
  private val nasUnknown = MediaRef.Nas(locationId = 6L, contentKey = 14L, mime = null)

  private val clipboard = ViewerImageClipboard { true }
  private val withClipboard = ViewerServices(intents = FakePhoneMediaIntents(canTrash = true), imageClipboard = clipboard)
  private val withoutClipboard = ViewerServices(intents = FakePhoneMediaIntents(canTrash = true))

  @Test
  fun unaFotoSoloSulNasSiCopiaConGliAppunti_maiDaiNascosti() {
    assertThat(ViewerCapabilities.of(withClipboard, nasJpeg).copy).isTrue()
    assertThat(ViewerCapabilities.of(withClipboard, nasHeic).copy).isTrue()
    // Dai Nascosti la voce non compare: il controllore non la eseguirebbe (D13, niente voci morte).
    assertThat(ViewerCapabilities.of(withClipboard, nasJpeg, secure = true).copy).isFalse()
    // Senza gli appunti delle integrazioni un solo-NAS non ha niente da copiare.
    assertThat(ViewerCapabilities.of(withoutClipboard, nasJpeg).copy).isFalse()
    // RAW e tipi ignoti: le chat non li incollano.
    assertThat(ViewerCapabilities.of(withClipboard, nasRaw).copy).isFalse()
    assertThat(ViewerCapabilities.of(withClipboard, nasUnknown).copy).isFalse()
    // Il telefono: la copia di sempre, anche dai Nascosti.
    assertThat(ViewerCapabilities.of(withClipboard, phoneJpeg, secure = true).copy).isTrue()
  }

  @Test
  fun laStradaDegliAppunti_soloNasOConLaPosizioneDaTogliere_maiDaiNascosti() {
    assertThat(withClipboard.copiesThroughClipboard(nasJpeg, secure = false, withoutLocation = false)).isTrue()
    assertThat(withClipboard.copiesThroughClipboard(nasJpeg, secure = true, withoutLocation = false)).isFalse()
    // Foto del telefono con l'impostazione spenta: l'URI del telefono, come prima (vale anche per una copia fuori dalla vista, D36).
    assertThat(withClipboard.copiesThroughClipboard(phoneJpeg, secure = false, withoutLocation = false)).isFalse()
    // Con "Rimuovi la posizione" acceso: gli appunti, che la tolgono.
    assertThat(withClipboard.copiesThroughClipboard(phoneJpeg, secure = false, withoutLocation = true)).isTrue()
    assertThat(withClipboard.copiesThroughClipboard(phoneJpeg, secure = true, withoutLocation = true)).isFalse()
    assertThat(withClipboard.copiesThroughClipboard(phoneVideo, secure = false, withoutLocation = true)).isFalse()
    assertThat(withoutClipboard.copiesThroughClipboard(nasJpeg, secure = false, withoutLocation = true)).isFalse()
  }

  @Test
  fun conLaPosizioneDaTogliereLaVoceLoDice() {
    val handlers = ViewerActionHandlers({}, {}, {}, {}, {}, {})
    val caps = ViewerCapabilities(favorite = true, hide = true, share = true, copy = true, trash = false)
    fun labels(withoutLocation: Boolean) = viewerMenuEntries(
      context.resources, caps, isFavorite = false, secure = false, handlers = handlers, shareWithoutLocation = withoutLocation,
    ).filterIsInstance<GalleryMenuEntry.Item>().map { it.label }
    assertThat(labels(withoutLocation = false)).contains("Copia")
    assertThat(labels(withoutLocation = true)).contains("Copia senza posizione")
    assertThat(labels(withoutLocation = true)).doesNotContain("Copia")
  }
}
