package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.ImageFailure
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 5A (Wave 2A), zero spinner inutili: "Carico l'originale" e "Preparo il video" compaiono solo dopo [LoadingNoticeDelay.MILLIS] (450 ms) di
 * caricamento continuo; cio' che arriva prima non fa lampeggiare niente. Le note che spiegano un problema restano immediate.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class LoadingNoticeDelayTest {

  @get:Rule
  val composeRule = createComposeRule()

  private var kind by mutableStateOf<PageNoticeKind?>(null)
  private var page by mutableStateOf("p1")

  private fun host() {
    composeRule.setContent {
      MyCloudGalleryTheme {
        val shown = rememberDelayedLoadingNotice(kind, page)
        Text(if (shown == null) "niente" else label(shown))
      }
    }
    composeRule.waitForIdle()
  }

  /** Con il tempo guidato dal test la scrittura si applica a mano (come in `ViewerGlassPresenceTest`). */
  private fun write(change: () -> Unit) {
    composeRule.runOnUiThread {
      change()
      Snapshot.sendApplyNotifications()
    }
  }

  private fun label(kind: PageNoticeKind): String = when (kind) {
    is PageNoticeKind.Loading -> "carico ${kind.progress}"
    PageNoticeKind.VideoLoading -> "preparo il video"
    PageNoticeKind.NasUnreachable -> "il NAS non risponde"
    else -> kind.toString()
  }

  @Test
  fun laSogliaEFra400E600Millisecondi() {
    assertThat(LoadingNoticeDelay.MILLIS).isAtLeast(400L)
    assertThat(LoadingNoticeDelay.MILLIS).isAtMost(600L)
  }

  @Test
  fun soloLeNoteDiCaricamentoAspettano() {
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.Loading(null))).isTrue()
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.Loading(0.3f))).isTrue()
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.VideoLoading)).isTrue()
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.NasUnreachable)).isFalse()
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.ImageFailed(ImageFailure.DECODE_FAILED))).isFalse()
    assertThat(LoadingNoticeDelay.isLoading(PageNoticeKind.Downloading(0.4f))).isFalse()
    assertThat(LoadingNoticeDelay.isLoading(null)).isFalse()

    assertThat(LoadingNoticeDelay.shown(PageNoticeKind.Loading(null), waited = false)).isNull()
    assertThat(LoadingNoticeDelay.shown(PageNoticeKind.Loading(null), waited = true)).isEqualTo(PageNoticeKind.Loading(null))
    assertThat(LoadingNoticeDelay.shown(PageNoticeKind.NasUnreachable, waited = false)).isEqualTo(PageNoticeKind.NasUnreachable)
  }

  @Test
  fun carico_LOriginaleCompareSoloDopo450Millisecondi() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.Loading(null) }
    composeRule.mainClock.advanceTimeBy(LoadingNoticeDelay.MILLIS - 50)
    composeRule.onNodeWithText("niente").assertExists()

    composeRule.mainClock.advanceTimeBy(100)
    composeRule.onNodeWithText("carico null").assertExists()
  }

  @Test
  fun unCaricamentoPiuBreveNonFaLampeggiareNiente() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.Loading(null) }
    composeRule.mainClock.advanceTimeBy(300)
    // La nitida arriva prima della soglia: la nota non e' mai comparsa.
    write { kind = null }
    composeRule.mainClock.advanceTimeBy(1_000)
    composeRule.onNodeWithText("niente").assertExists()
  }

  @Test
  fun lAvanzamentoNonRifaLAttesa() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.Loading(0.1f) }
    composeRule.mainClock.advanceTimeBy(300)
    write { kind = PageNoticeKind.Loading(0.2f) }
    composeRule.mainClock.advanceTimeBy(200)
    // 500 ms di caricamento continuo, con l'avanzamento che cambia: la nota c'e', con il valore di adesso.
    composeRule.onNodeWithText("carico 0.2").assertExists()
  }

  @Test
  fun preparoIlVideoAspettaComeLeFoto() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.VideoLoading }
    composeRule.mainClock.advanceTimeBy(200)
    composeRule.onNodeWithText("niente").assertExists()
    composeRule.mainClock.advanceTimeBy(LoadingNoticeDelay.MILLIS)
    composeRule.onNodeWithText("preparo il video").assertExists()
  }

  @Test
  fun leNoteCheSpieganoUnProblemaSonoImmediate() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.NasUnreachable }
    composeRule.mainClock.advanceTimeByFrame()
    composeRule.onNodeWithText("il NAS non risponde").assertExists()
  }

  @Test
  fun cambiandoPaginaLAttesaRicomincia() {
    host()
    composeRule.mainClock.autoAdvance = false

    write { kind = PageNoticeKind.Loading(null) }
    composeRule.mainClock.advanceTimeBy(LoadingNoticeDelay.MILLIS + 50)
    composeRule.onNodeWithText("carico null").assertExists()

    // La pagina nuova e' anche lei in caricamento: la sua nota aspetta da capo.
    write { page = "p2" }
    composeRule.mainClock.advanceTimeBy(100)
    composeRule.onNodeWithText("niente").assertExists()
    composeRule.mainClock.advanceTimeBy(LoadingNoticeDelay.MILLIS)
    composeRule.onNodeWithText("carico null").assertExists()
  }
}
