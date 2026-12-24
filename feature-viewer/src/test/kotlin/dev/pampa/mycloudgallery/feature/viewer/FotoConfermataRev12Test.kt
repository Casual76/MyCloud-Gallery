package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.library.contract.ViewerRequest
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.nasops.testing.NasOpsTestKit
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuAction
import dev.pampa.mycloudgallery.feature.viewer.menu.FakeBackupMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.KitNasMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.NasActionTarget
import dev.pampa.mycloudgallery.feature.viewer.menu.NasAreaScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * 1.1.1 (revisione 12, P1-2): **nel cestino va la foto confermata**, mai quella che si guarda quando l'app ha finito di contare le copie. Confermo «Ovunque» su A,
 * scorro a B mentre si conta: la richiesta ad Android e' per A. Se A o la sua copia intanto sono cambiate, niente richiesta, e lo si dice.
 */
class FotoConfermataRev12Test : ViewerTestBase() {

  private val counting = CompletableDeferred<Unit>()
  private val kit = NasOpsTestKit().apply { putFile("test", "Viaggi/IMG_1.jpg", byteArrayOf(1, 2, 3, 4)) }
  private val file = runBlocking { kit.itemOf("test", "Viaggi/IMG_1.jpg") }

  /** Ogni foto e' sul telefono e sul NAS: "Elimina" offre "Solo dal telefono" e "Ovunque". */
  private val nas = KitNasMediaActions(
    kit,
    phoneCopy = {
      NasActionTarget(file, NasAreaScope.PRIVATE, writable = true, onPhone = true, isVideo = false, viaPhoneCopy = true)
    },
  )

  /** Gli elementi della Libreria di prova, con cio' che cambia mentre si aspetta. */
  private inner class ChangingItems : ViewerItems {
    val changed = HashMap<MediaId, MediaRef?>()
    override val view: StateFlow<TimelineView> get() = fixture.items.view
    override fun ref(id: MediaId): MediaRef = refOrNull(id) ?: throw NoSuchElementException("sparita")
    override fun refOrNull(id: MediaId): MediaRef? = if (id in changed) changed[id] else fixture.items.ref(id)
  }

  private val items = ChangingItems()

  private fun open(start: Int, backup: FakeBackupMediaActions? = null) {
    val request: ViewerRequest = fixture.request(startIndex = start).copy(items = items)
    show(request, services(backupActions = backup, nasActions = if (backup != null) nas else null))
  }

  private fun waitForText(text: String) =
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

  private fun swipe() {
    composeRule.onNodeWithTag(ViewerTags.Pager).performTouchInput { swipeToNext() }
    composeRule.waitForIdle()
  }

  private fun phone(index: Int) = fixture.items.ref(fixture.idAt(index)) as MediaRef.Phone

  /** Confermo «Ovunque» per la foto [index]: il conto delle copie resta fermo su [counting]. */
  private fun confirmEverywhere(index: Int, backup: FakeBackupMediaActions) {
    backup.counting = { counting.await() }
    open(index, backup)
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    waitForText("Ovunque")
    composeRule.onNodeWithText("Ovunque").performClick()
    waitForText("Elimina ovunque")
    composeRule.onNodeWithText("Elimina ovunque").performClick()
    composeRule.waitForIdle()
    assertThat(intents.trashRequests).isEmpty()
  }

  @Test
  fun ovunqueSuUnaFoto_poiSiScorre_alCestinoVaQuellaConfermata() {
    confirmEverywhere(4, FakeBackupMediaActions(morePhoneCopies = false))
    swipe()
    composeRule.onNodeWithContentDescription("6 di 50").assertExists()

    counting.complete(Unit)
    composeRule.waitForIdle()
    assertThat(intents.trashRequests.single().first).containsExactly(phone(4))
  }

  @Test
  fun seLaCopiaDelTelefonoCambiaMentreSiConta_nienteRichiesta_eLoSiDice() {
    confirmEverywhere(4, FakeBackupMediaActions(morePhoneCopies = false))
    swipe()
    items.changed[fixture.idAt(4)] = MediaRef.Phone("external_primary", 7_777L, "image/jpeg")

    counting.complete(Unit)
    waitForText("Dal telefono non ho eliminato niente")
    assertThat(intents.trashRequests).isEmpty()
  }

  /** Con piu' copie la richiesta la fa `:app`: chiede anche lei se la foto e' ancora quella. */
  @Test
  fun conPiuCopie_unaFotoSparitaMentreSiConta_nonSiChiedeNiente() {
    val backup = FakeBackupMediaActions(morePhoneCopies = true)
    confirmEverywhere(4, backup)
    swipe()
    items.changed[fixture.idAt(4)] = null

    counting.complete(Unit)
    waitForText("Dal telefono non ho eliminato niente")
    assertThat(backup.everywherePhone).isEmpty()
    assertThat(intents.trashRequests).isEmpty()
  }

  /** Il foglio aperto per A, e A esce dalla vista (tolta da un altro dispositivo): il visore passa a B, il tocco sul foglio non deve togliere B. */
  @Test
  fun ilFoglioApertoPerUnaFotoSparita_nonToglieLaVicina() {
    open(4)
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    waitForText("Eliminare la foto dal telefono?")
    items.changed[fixture.idAt(4)] = null
    fixture.items.publish(fixture.without(setOf(fixture.idAt(4))))
    composeRule.waitForIdle()

    // Il foglio era di quella foto: si chiude con lei (banco del 24/12).
    composeRule.onNode(hasText("Elimina dal telefono") and hasClickAction()).assertDoesNotExist()
    assertThat(intents.trashRequests).isEmpty()
  }

  /** «Solo dal telefono»: il foglio del backup si apre per la foto confermata. */
  @Test
  fun soloDalTelefonoPassaLaFotoDelFoglio() {
    val backup = FakeBackupMediaActions()
    open(4, backup)
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    waitForText("Solo dal telefono")
    composeRule.onNode(hasText("Elimina dal telefono") and hasClickAction()).performClick()
    composeRule.waitForIdle()
    assertThat(backup.performed).containsExactly(BackupMenuAction.PHONE_ONLY_DELETE to fixture.idAt(4))
  }

  private companion object {
    const val TIMEOUT = 10_000L
  }
}
