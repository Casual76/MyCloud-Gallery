package dev.pampa.mycloudgallery.feature.viewer

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.nasops.testing.NasOpsTestKit
import dev.pampa.mycloudgallery.feature.viewer.menu.FakeBackupMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.KitNasMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.NasActionTarget
import dev.pampa.mycloudgallery.feature.viewer.menu.NasAreaScope
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * 1.1.1 (revisione 20, rilievo 2): **si elimina la foto che si vede.** Scorro, la sesta e' gia' a schermo e il visore dice «6 di 50», ma per circa 370 ms «quella di
 * adesso» e' ancora la quinta. La 1.1.0 prendeva la foto alla conferma, ed era quella giusta; fissarla al tocco (revisione 12) l'aveva resa quella sbagliata.
 */
class FotoCheSiVedeRev20Test : ViewerTestBase() {

  private val kit = NasOpsTestKit().apply { putFile("test", "Viaggi/IMG_1.jpg", byteArrayOf(1, 2, 3, 4)) }
  private val file = runBlocking { kit.itemOf("test", "Viaggi/IMG_1.jpg") }
  private val nas = KitNasMediaActions(
    kit,
    phoneCopy = { NasActionTarget(file, NasAreaScope.PRIVATE, writable = true, onPhone = true, isVideo = false, viaPhoneCopy = true) },
  )

  private fun shows(text: String) = composeRule.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

  private fun hasLine(text: String) = composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

  private fun phone(index: Int) = fixture.items.ref(fixture.idAt(index)) as MediaRef.Phone

  /** Un colpo di pollice normale: un terzo dello schermo in un decimo di secondo. Ci si ferma al primo fotogramma in cui il visore dice «6 di 50». */
  private fun swipeUntilNextIsShown() {
    composeRule.mainClock.autoAdvance = false
    composeRule.onNodeWithTag(ViewerTags.Pager).performTouchInput { swipeRight(startX = width * 0.35f, endX = width * 0.65f, durationMillis = 100) }
    var frames = 0
    while (!shows("6 di 50") && frames++ < 200) composeRule.mainClock.advanceTimeByFrame()
    check(shows("6 di 50"))
  }

  private fun settle() {
    composeRule.mainClock.autoAdvance = true
    composeRule.waitForIdle()
  }

  /** Tocca «Elimina» [after] ms dopo che si legge «6 di 50», e conferma il foglio se si e' aperto. */
  private fun deleteWhileSettling(after: Long) {
    show(fixture.request(startIndex = 4), services())
    swipeUntilNextIsShown()
    composeRule.mainClock.advanceTimeBy(after)
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    settle()
    // Il foglio si riconosce dal tasto: la frase dice «la foto» o «il video» di quella che si guarda adesso, e qui la sesta e' un video.
    val confirm = hasText("Elimina dal telefono") and hasClickAction()
    if (composeRule.onAllNodes(confirm).fetchSemanticsNodes().isNotEmpty()) composeRule.onNode(confirm).performClick()
    composeRule.waitForIdle()
    assertWithMessage("si vedeva la sesta; $after ms dopo, nel cestino").that(intents.trashRequests.flatMap { it.first }).doesNotContain(phone(4))
  }

  @Test
  fun appenaSiVedeLaSesta_nonSiEliminaLaQuinta() = deleteWhileSettling(after = 0)

  @Test
  fun aMetaStrada_nonSiEliminaLaQuinta() = deleteWhileSettling(after = 192)

  @Test
  fun quasiFerma_nonSiEliminaLaQuinta() = deleteWhileSettling(after = 352)

  /** La stessa cosa con la copia a casa: il foglio che chiede «Solo dal telefono» o «Ovunque». */
  @Test
  fun conLaCopiaACasa_nonSiEliminaLaQuinta() {
    show(fixture.request(startIndex = 4), services(backupActions = FakeBackupMediaActions(morePhoneCopies = false), nasActions = nas))
    swipeUntilNextIsShown()
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    settle()
    if (hasLine("Ovunque")) {
      composeRule.onNodeWithText("Ovunque").performClick()
      composeRule.waitForIdle()
      composeRule.onNodeWithText("Elimina ovunque").performClick()
      composeRule.waitForIdle()
    }
    assertThat(intents.trashRequests.flatMap { it.first }).doesNotContain(phone(4))
  }

  /**
   * A ogni istante dello scorrimento, anche prima che la foto nuova passi la meta' dello schermo (trovato sul banco il 24/12: dito alzato e subito «Elimina», la pagina era
   * ancora la prima, il foglio si apriva e la foto cambiava sotto). Se alla fine si conferma, va nel cestino la foto che si vede.
   */
  @Test
  fun aOgniIstanteDelloScorrimento_vaNelCestinoSoloLaFotoCheSiVede() {
    show(fixture.request(startIndex = 4), services())
    val wrong = ArrayList<String>()
    listOf(0L, 16L, 32L, 48L, 64L, 96L, 128L, 192L, 256L, 320L, 384L, 448L).forEachIndexed { step, after ->
      intents.trashRequests.clear()
      composeRule.mainClock.autoAdvance = false
      composeRule.onNodeWithTag(ViewerTags.Pager).performTouchInput { swipeRight(startX = width * 0.35f, endX = width * 0.65f, durationMillis = 100) }
      composeRule.mainClock.advanceTimeBy(after)
      composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
      settle()
      val seen = 5 + step
      check(shows("${seen + 1} di 50")) { "dopo $after ms non si vede la ${seen + 1}" }
      val confirm = hasText("Elimina dal telefono") and hasClickAction()
      if (composeRule.onAllNodes(confirm).fetchSemanticsNodes().isNotEmpty()) composeRule.onNode(confirm).performClick()
      composeRule.waitForIdle()
      val asked = intents.trashRequests.flatMap { it.first }
      if (asked.any { it != phone(seen) }) wrong += "$after ms: si vede ${phone(seen).mediaStoreId}, nel cestino ${asked.map { it.mediaStoreId }}"
    }
    assertThat(wrong).isEmpty()
  }

  /** Ferma la foto, il tasto fa il suo: si elimina la sesta. */
  @Test
  fun fermaLaFoto_siEliminaLaSesta() {
    show(fixture.request(startIndex = 4), services())
    swipeUntilNextIsShown()
    settle()
    composeRule.onNodeWithContentDescription("Elimina dal telefono").performClick()
    composeRule.waitForIdle()
    composeRule.onNode(hasText("Elimina dal telefono") and hasClickAction()).performClick()
    composeRule.waitForIdle()
    assertThat(intents.trashRequests.single().first).containsExactly(phone(5))
  }
}
