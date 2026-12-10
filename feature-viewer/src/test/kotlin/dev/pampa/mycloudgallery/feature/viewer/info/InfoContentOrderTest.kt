package dev.pampa.mycloudgallery.feature.viewer.info

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterNote
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryFooterTone
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.viewer.details.ViewerFormat
import dev.pampa.mycloudgallery.feature.viewer.menu.MediaAnalysis
import dev.pampa.mycloudgallery.feature.viewer.menu.MediaAnalysisKind
import dev.pampa.mycloudgallery.feature.viewer.menu.NasActionsPhoneTest
import dev.pampa.mycloudgallery.feature.viewer.sampleDetails
import org.junit.Test

/**
 * Wave 3 (Cantiere 8, «pulizia del cruscotto tecnico»): nel pannello informazioni lo **stato** (la capsula del backup e quella dell'analisi) sta
 * in fondo, dopo le persone, lo scatto e la mappa con gli album e le copie; sotto resta solo la riga del file. Prima stava subito sotto la testa.
 * L'ordine si legge dalle posizioni dei blocchi ([InfoContentTags]), anche col testo al 200% (le capsule vanno a capo, l'ordine no).
 */
class InfoContentOrderTest : NasActionsPhoneTest() {

  @Composable
  private fun Panel() {
    val format = ViewerFormat(LocalContext.current)
    val id = MediaId("00000000-0000-0000-0000-000000000042")
    val model = buildInfoModel(format, InfoInputs(kind = MediaKind.PHOTO, details = sampleDetails(id), exifPending = true))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
      InfoContent(
        model = model,
        backup = GalleryFooterNote(tone = GalleryFooterTone.Calm, label = "Al sicuro"),
        extras = listOf(InfoSectionModel(header = "Album", rows = emptyList(), content = { Text("Vacanze") })),
        onOpenMaps = null,
        leading = listOf(InfoSectionModel(header = "Persone", rows = emptyList(), content = { Text("Anna") })),
        analysis = analysisBadge(format, MediaAnalysis(MediaAnalysisKind.QUEUED), video = false),
        onAnalysis = {},
      )
    }
  }

  private fun top(tag: String): Float = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot().top.value

  private fun assertOrder() {
    val order = listOf(
      InfoContentTags.Head,
      InfoContentTags.People,
      InfoContentTags.Shot,
      InfoContentTags.Extras,
      InfoContentTags.Status,
      InfoContentTags.File,
    )
    val tops = order.map { it to top(it) }
    tops.zipWithNext().forEach { (above, below) ->
      assertWithMessage("${above.first} deve stare sopra ${below.first}").that(above.second).isLessThan(below.second)
    }
  }

  @Test
  fun backupEAnalisiStannoInFondoDopoPersoneEScatto() {
    show { Panel() }
    assertOrder()
  }

  @Test
  fun lOrdineRestaColTestoAl200() {
    show(fontScale = 2f) { Panel() }
    assertOrder()
  }

  @Test
  fun lOrdineRestaAlBuio() {
    show(dark = true) { Panel() }
    assertOrder()
  }
}
