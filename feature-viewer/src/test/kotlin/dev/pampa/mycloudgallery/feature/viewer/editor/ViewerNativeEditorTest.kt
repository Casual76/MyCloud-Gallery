package dev.pampa.mycloudgallery.feature.viewer.editor

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.editor.FluidImageEdit
import dev.antigravity.fluidengine.editor.FluidImageEditorTags
import dev.antigravity.fluidengine.ink.FluidInkEditorTags
import dev.pampa.mycloudgallery.core.designsystem.testing.A11yAssertions
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.feature.viewer.ViewerTags
import dev.pampa.mycloudgallery.feature.viewer.ViewerTestBase
import dev.pampa.mycloudgallery.feature.viewer.menu.FakeBackupMediaActions
import dev.pampa.mycloudgallery.feature.viewer.swipeToNext
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test

/**
 * Fase 4 (Blocco 4C): editor foto nativo (`:engine-editor`), annotazioni (`:engine-ink`),
 * avviso esplicito SDR per foto Ultra HDR, salvataggio ricetta non distruttiva e chiusura `VE-4` (HEIC/RAW).
 */
class ViewerNativeEditorTest : ViewerTestBase() {

  private class FakeViewerEditorPort(
    private val editable: Boolean = true,
    private val ultraHdr: Boolean = false,
    private val savedRecipe: String? = null,
    private val baseIsOriginal: Boolean = true,
    /** WA-Fix-1: la risposta di [canEdit] per media (puo' sospendere); null = [editable] per tutti. */
    private val canEditWith: (suspend (MediaId) -> Boolean)? = null,
  ) : ViewerEditorPort {
    var prepareCalls = 0
    var lastPreferOriginal: Boolean? = null
    var savedFilesCount = 0
    var lastSavedRecipe: String? = null
    var lastSavedMime: String? = null

    override suspend fun canEdit(id: MediaId): Boolean = canEditWith?.invoke(id) ?: editable

    override suspend fun prepare(
      id: MediaId,
      preferOriginalForRecipe: Boolean,
      hintUltraHdr: Boolean,
    ): PrepareEditResult {
      prepareCalls++
      lastPreferOriginal = preferOriginalForRecipe
      val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
      return PrepareEditResult.Ready(
        PreparedEditTarget(
          mediaId = id,
          parentVersionId = VersionId.random(),
          sourceUri = null,
          fallbackBitmap = bmp,
          exifSourceUri = null,
          savedRecipe = savedRecipe,
          baseIsOriginal = baseIsOriginal,
          isUltraHdr = ultraHdr || hintUltraHdr,
          preferPng = false,
        ),
      )
    }

    override suspend fun saveEdited(
      target: PreparedEditTarget,
      exportedFile: File,
      mimeType: String,
      editRecipe: String?,
      widthPx: Int,
      heightPx: Int,
    ): SaveEditResult {
      assertThat(exportedFile.isFile).isTrue()
      assertThat(exportedFile.length()).isGreaterThan(0L)
      savedFilesCount++
      lastSavedRecipe = editRecipe
      lastSavedMime = mimeType
      exportedFile.delete()
      return SaveEditResult.Saved(VersionId.random())
    }
  }

  private fun openMenu() {
    composeRule.onNodeWithContentDescription("Altre azioni").performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Informazioni").fetchSemanticsNodes().isNotEmpty() }
  }

  @Test
  fun conEditorApertoTalkBackNonRaggiungeLeAzioniDelViewerEAnnullaLeRipristina() {
    fun actions() = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
      .fetchSemanticsNodes().flatMap(A11yAssertions::customActionLabels)

    show(services = services(editor = FakeViewerEditorPort()))
    assertThat(actions()).containsAtLeast("Foto precedente", "Foto successiva")
    composeRule.onNodeWithContentDescription("Modifica").performSemanticsAction(SemanticsActions.OnClick)
    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Altre azioni").assertDoesNotExist()
    composeRule.onNodeWithContentDescription("Modifica").assertDoesNotExist()
    assertThat(actions()).containsNoneOf("Foto precedente", "Foto successiva")

    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).performSemanticsAction(SemanticsActions.OnClick)
    composeRule.onNodeWithContentDescription("Modifica").assertIsDisplayed()
    assertThat(actions()).containsAtLeast("Foto precedente", "Foto successiva")
  }

  @Test
  fun leFrecceDellaCronologiaHannoRuoloPulsanteENomiDistintiDaAnnulla() {
    show(services = services(editor = FakeViewerEditorPort()))
    composeRule.onNodeWithContentDescription("Modifica").performSemanticsAction(SemanticsActions.OnClick)
    composeRule.onNodeWithText("Annulla").assertIsDisplayed()
    val arrows = listOf(FluidImageEditorTags.Undo to "Annulla l'ultima modifica", FluidImageEditorTags.Redo to "Ripristina")
    for ((tag, label) in arrows) {
      composeRule.onNodeWithTag(tag)
        .assert(hasContentDescription(label))
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        .assertIsNotEnabled()
    }
  }

  @Test
  fun conEditorLegatoCompaionoModificaInBarraEAnnotaNelMenu_maMaiNeiNascosti() {
    val port = FakeViewerEditorPort()
    show(services = services(editor = port))

    composeRule.onNodeWithContentDescription("Modifica").assertExists()
    openMenu()
    composeRule.onNodeWithText("Annota").assertExists()
  }

  /**
   * WA-Fix-1 (P2): passando a un'altra foto la risposta della foto di prima non vale. Finche' la verifica della foto nuova non risponde, "Modifica" non c'e'
   * (prima restava la risposta della foto di prima, modificabile: una foto nascosta o di un altro account mostrava "Modifica" per tutta l'attesa).
   */
  @Test
  fun passandoAUnAltraFotoModificaNonEreditaLaRispostaDellaFotoDiPrima() {
    // Due foto di seguito (un video non ha "Modifica" comunque).
    val photos = fixture.indicesOf(MediaKind.PHOTO).toSet()
    val index = photos.sorted().first { it + 1 in photos }
    val start = fixture.idAt(index)
    val pending = CompletableDeferred<Boolean>()
    val port = FakeViewerEditorPort(canEditWith = { id -> if (id == start) true else pending.await() })
    show(request = fixture.request(startIndex = index), services = services(editor = port))
    composeRule.onNodeWithContentDescription("Modifica").assertExists()

    composeRule.onNodeWithTag(ViewerTags.Pager).performTouchInput { swipeToNext() }
    composeRule.waitForIdle()
    composeRule.onNodeWithContentDescription("${index + 2} di 50").assertExists()
    // La verifica della foto nuova non ha ancora risposto: niente "Modifica".
    assertThat(composeRule.onAllNodesWithContentDescription("Modifica").fetchSemanticsNodes()).isEmpty()

    pending.complete(true)
    composeRule.waitForIdle()
    composeRule.onNodeWithContentDescription("Modifica").assertExists()
  }

  @Test
  fun neiNascostiNonCompaionoModificaNeAnnota() {
    val port = FakeViewerEditorPort()
    show(request = fixture.request(secure = true), services = services(editor = port))

    assertThat(composeRule.onAllNodesWithContentDescription("Modifica").fetchSemanticsNodes()).isEmpty()
    openMenu()
    assertThat(composeRule.onAllNodesWithText("Annota").fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun fotoUltraHdrChiedeConfermaEsplicitaPrimaDiSalvareInSdr() {
    // Ricetta gia' modificata (esposizione +0.25) cosi' Fine chiede il salvataggio subito.
    val initialRecipe = FluidImageEdit.Original.with(
      dev.antigravity.fluidengine.editor.FluidAdjustment.Exposure,
      0.25f,
    ).encode()
    val port = FakeViewerEditorPort(ultraHdr = true, savedRecipe = initialRecipe)
    show(services = services(editor = port))

    composeRule.onNodeWithContentDescription("Modifica").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithTag(FluidImageEditorTags.Done).fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithTag(FluidImageEditorTags.Done).performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithText("Salvare in gamma standard (SDR)?").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("Salvare in gamma standard (SDR)?").assertIsDisplayed()
    assertThat(port.savedFilesCount).isEqualTo(0)

    composeRule.onNodeWithText("Salva in SDR").performClick()
    composeRule.waitUntil(TIMEOUT) { port.savedFilesCount == 1 }
    assertThat(port.lastSavedRecipe).isNotNull()
    assertThat(port.lastSavedMime).isEqualTo("image/jpeg")
  }

  @Test
  fun annotaApreFluidInkEditorEChiudiTornaAlViewer() {
    val port = FakeViewerEditorPort()
    show(services = services(editor = port))

    openMenu()
    composeRule.onNodeWithText("Annota").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithTag(FluidInkEditorTags.Editor).fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithTag(FluidInkEditorTags.Editor).assertIsDisplayed()
    assertThat(port.lastPreferOriginal).isFalse()

    composeRule.onNodeWithTag(FluidInkEditorTags.Cancel).performClick()
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithTag(FluidInkEditorTags.Editor).fetchSemanticsNodes()).isEmpty()
    composeRule.onNodeWithContentDescription("Altre azioni").assertExists()
  }

  @Test
  fun ve4_ruotaSuHeicORawApreEditorInModalitaCropOnly() {
    val port = FakeViewerEditorPort()
    val backup = object : dev.pampa.mycloudgallery.feature.viewer.menu.BackupMediaActions by FakeBackupMediaActions(rotatable = true) {
      override suspend fun prefersEditorForRotate(id: MediaId): Boolean = true
    }
    show(services = services(backupActions = backup, editor = port))

    openMenu()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Ruota").fetchSemanticsNodes().isNotEmpty() }
    composeRule.onNodeWithText("Ruota").performClick()

    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithTag(ViewerEditorTags.Overlay).fetchSemanticsNodes().isNotEmpty()
    }
    // In modalita' `cropOnly = true` la scheda e' Ritaglia e il tasto Ruota e' subito visibile.
    composeRule.onNodeWithTag(FluidImageEditorTags.Rotate).assertExists()
    assertThat(port.prepareCalls).isEqualTo(1)
  }

  @Test
  fun a1_conBaseNonOriginaleLaRicettaNonVienePersistita() {
    val port = FakeViewerEditorPort(baseIsOriginal = false)
    show(services = services(editor = port))

    composeRule.onNodeWithContentDescription("Modifica").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithTag(FluidImageEditorTags.Done).fetchSemanticsNodes().isNotEmpty()
    }
    // Ruota in Ritaglia per produrre una modifica rispetto a Original.
    composeRule.onNodeWithText("Ritaglia").performClick()
    composeRule.waitUntil(TIMEOUT) {
      composeRule.onAllNodesWithTag(FluidImageEditorTags.Rotate).fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithTag(FluidImageEditorTags.Rotate).performClick()
    composeRule.onNodeWithTag(FluidImageEditorTags.Done).performClick()

    composeRule.waitUntil(TIMEOUT) { port.savedFilesCount == 1 }
    assertThat(port.lastSavedRecipe).isNull()
  }

  @Test
  fun m1_ruotaSuHeicNonRicadeMaiSuCorrezioneExifQuandoEditorNonPermesso() {
    val performed = ArrayList<dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuAction>()
    val port = FakeViewerEditorPort(editable = false)
    val backup = object : dev.pampa.mycloudgallery.feature.viewer.menu.BackupMediaActions by FakeBackupMediaActions(rotatable = true) {
      override suspend fun prefersEditorForRotate(id: MediaId): Boolean = true
      override fun perform(action: dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuAction, id: MediaId) {
        performed += action
      }
    }
    show(services = services(backupActions = backup, editor = port))

    openMenu()
    composeRule.waitForIdle()
    // Con `preferEditorRotate == true` e `canEdit == false`, la voce «Ruota» non e' esposta ne' cade su EXIF.
    assertThat(composeRule.onAllNodesWithText("Ruota").fetchSemanticsNodes()).isEmpty()
    assertThat(performed).isEmpty()
  }

  @Test
  fun preparedTargetCleanupEliminaTemporaneoSenzaRiciclareBitmapInUso() {
    val tmp = File.createTempFile("edit-cleanup-", ".tmp")
    val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    val target = PreparedEditTarget(
      mediaId = MediaId.random(),
      parentVersionId = VersionId.random(),
      sourceUri = null,
      fallbackBitmap = bmp,
      exifSourceUri = null,
      savedRecipe = null,
      isUltraHdr = false,
      preferPng = false,
      tempFileToDelete = tmp,
    )
    assertThat(tmp.exists()).isTrue()
    target.cleanup()
    target.cleanup() // idempotente
    assertThat(tmp.exists()).isFalse()
    // M3: non ricicla la bitmap condivisa con un export asincrono.
    assertThat(bmp.isRecycled).isFalse()
    bmp.recycle()
  }

  /**
   * Wave A2 (R37, E-109): una foto gia' modificata si riapre dalla ricetta salvata (`resume`) con la foto com'e' come partenza: la ricetta ripresa
   * e' una modifica, quindi «Annulla» chiede conferma invece di chiudere in silenzio (prima la ricetta era la partenza e l'editor diceva "nessuna
   * modifica").
   */
  @Test
  fun r37_unaModificaRipresaParteDallaFotoComEAnnullareChiedeConferma() {
    val recipe = FluidImageEdit.Original.with(dev.antigravity.fluidengine.editor.FluidAdjustment.Exposure, 25f).encode()
    val port = FakeViewerEditorPort(savedRecipe = recipe)
    show(services = services(editor = port))

    composeRule.onNodeWithContentDescription("Modifica").performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithTag(FluidImageEditorTags.Done).fetchSemanticsNodes().isNotEmpty() }
    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Annullare le modifiche?").fetchSemanticsNodes().isNotEmpty() }
    // L'editor e' ancora aperto e niente e' stato salvato.
    composeRule.onNodeWithTag(ViewerEditorTags.Overlay).assertExists()
    assertThat(port.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun senzaRicettaSalvataAnnullareChiudeSubito() {
    val port = FakeViewerEditorPort()
    show(services = services(editor = port))

    composeRule.onNodeWithContentDescription("Modifica").performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithTag(FluidImageEditorTags.Done).fetchSemanticsNodes().isNotEmpty() }
    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithTag(ViewerEditorTags.Overlay).fetchSemanticsNodes().isEmpty() }
    assertThat(composeRule.onAllNodesWithText("Annullare le modifiche?").fetchSemanticsNodes()).isEmpty()
  }

  private companion object {
    const val TIMEOUT = 5_000L
  }
}
