package dev.pampa.mycloudgallery.feature.albums

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.feature.albums.choose.AddToAlbumSheet
import dev.pampa.mycloudgallery.feature.albums.choose.AddToAlbumUi
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumMessage
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumHost
import org.junit.Test

/**
 * Wave 2C: la scelta "Nuovo album" e il titolo scritto stanno fuori dal contenuto del foglio. Quando il foglio si nasconde (il foglio di conferma si apre
 * sopra) e poi riappare, o quando arriva un errore che si puo' riprovare, l'utente ritrova il campo e il suo titolo, senza riscriverlo.
 */
class AddToAlbumSheetKeepsTitleTest : AlbumsComposeTest() {

  @Test
  fun ilTitoloScrittoRestaQuandoIlFoglioSiNascondeERiappareEDopoUnErrore() {
    var hidden by mutableStateOf(false)
    var ui by mutableStateOf(AddToAlbumUi(count = 2, ready = true))
    show { AlbumHost { AddToAlbumSheet(ui, hidden = hidden, handlers = NoAddHandlers) } }
    // Il foglio entra con la sua animazione: si aspetta che ci sia.
    composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Nuovo album").fetchSemanticsNodes().isNotEmpty() }

    clickText("Nuovo album", substring = false)
    composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    composeRule.onNode(hasSetTextAction()).performTextInput("Mare 2026")
    composeRule.waitForIdle()

    composeRule.runOnUiThread { hidden = true }
    composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

    composeRule.runOnUiThread { hidden = false }
    composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    assertThat(composeRule.onAllNodes(hasSetTextAction() and hasText("Mare 2026")).fetchSemanticsNodes()).hasSize(1)

    // Un errore recuperabile (memoria piena): il messaggio arriva e il titolo e' ancora li', pronto per riprovare.
    composeRule.runOnUiThread { ui = ui.copy(message = AlbumMessage.NotSaved) }
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodes(hasSetTextAction() and hasText("Mare 2026")).fetchSemanticsNodes()).hasSize(1)
  }
}
