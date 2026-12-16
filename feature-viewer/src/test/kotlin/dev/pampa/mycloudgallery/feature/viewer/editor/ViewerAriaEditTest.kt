package dev.pampa.mycloudgallery.feature.viewer.editor

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.editor.FluidImageEditorTags
import dev.antigravity.fluidengine.ink.FluidInkEditorTags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.feature.viewer.ViewerTestBase
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowNativeImageDecoder

/**
 * Su Robolectric la sorgente da file descriptor di ImageDecoder puo' fallire (ContentImageOriginTest).
 * Solo per la prova di «Fine» in Annota, diamo al decodificatore nativo gli stessi byte del PNG
 * di passaggio tramite il suo overload ByteBuffer. Se il file manca la prova fallisce.
 */
@Implements(value = ImageDecoder::class, isInAndroidSdk = false, callNativeMethodsByDefault = true)
class MarkupImageDecoder : ShadowNativeImageDecoder() {
  companion object {
    @Implementation
    @JvmStatic
    fun createSource(resolver: ContentResolver, uri: Uri): ImageDecoder.Source {
      check(uri.scheme == ContentResolver.SCHEME_FILE && uri.lastPathSegment?.startsWith(MARKUP_HANDOFF_PREFIX) == true)
      val bytes = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
      return ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    }
  }
}

/**
 * R38 · P-32 / P-34 · «Modifica con Aria» nella scheda «Seleziona» dell'editor del viewer: il tasto solo dove si puo', la foto che esce senza EXIF,
 * la bozza non distruttiva (Applica / Scarta, salvata solo con «Fine» e senza ricetta) e la modifica che si ferma (Ferma, Indietro, secondo piano).
 * Wave B: il foglio del sì di PampAI con un solo riprova (B5), il secondo piano che ferma ogni fase e cancella anche la bozza applicata, la revoca
 * con l'app davanti che cancella le bozze, la maschera in memoria e gli orfani spazzati all'apertura (B6).
 */
class ViewerAriaEditTest : ViewerTestBase() {

  /** L'editor finto (una foto 64 x 48 verde), con o senza «Modifica con Aria». */
  private class EditorPort(private val ai: ViewerAiEditPort?) : ViewerEditorPort {
    var beforeSave: suspend () -> Unit = {}
    var nextFailure: SaveEditResult? = null
    var savedFilesCount = 0
    var lastSavedRecipe: String? = "mai salvato"

    override suspend fun canEdit(id: MediaId): Boolean = true

    override suspend fun prepare(id: MediaId, preferOriginalForRecipe: Boolean, hintUltraHdr: Boolean): PrepareEditResult {
      val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
      return PrepareEditResult.Ready(
        PreparedEditTarget(
          mediaId = id,
          parentVersionId = VersionId.random(),
          sourceUri = null,
          fallbackBitmap = bmp,
          exifSourceUri = null,
          savedRecipe = null,
          baseIsOriginal = true,
          isUltraHdr = false,
          preferPng = false,
          publicationAllowed = { true },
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
      beforeSave()
      nextFailure?.let {
        nextFailure = null
        exportedFile.delete()
        return it
      }
      if (!target.canPublish()) {
        exportedFile.delete()
        return SaveEditResult.Failed
      }
      savedFilesCount++
      lastSavedRecipe = editRecipe
      exportedFile.delete()
      return SaveEditResult.Saved(VersionId.random())
    }

    override fun aiEdit(): ViewerAiEditPort? = ai
  }

  /** La porta di Aria finta: [allow] decide la disponibilita' a ogni domanda, [script] gli stati della modifica. */
  private class AiPort(
    var allow: Boolean = true,
    var consentCheck: (Int, Intent?) -> Boolean = { code, _ -> code == Activity.RESULT_OK },
    private val script: (ViewerAiEditRequest) -> Flow<ViewerAiEditProgress>,
  ) : ViewerAiEditPort {
    val availableCalls = AtomicInteger()
    val requests = ArrayList<ViewerAiEditRequest>()
    val stopped = AtomicInteger()

    /** Wave B (B6): la revoca della foto con l'app davanti (nascosta, app bloccata); non emette finche' una prova non lo chiede. */
    val revoked = MutableSharedFlow<Unit>(replay = 1)

    override fun revocations(id: MediaId): Flow<Unit> = revoked

    /** Wave B (B2): il controllo sincrono alla ricezione della bozza; [allowDraft] falso = revocata fra l'accodamento e la ricezione. */
    @Volatile var allowDraft = true
    val draftChecks = AtomicInteger()
    val releases = AtomicInteger()

    override fun releaseDraft(draft: ViewerAiEditProgress.Ready) {
      releases.incrementAndGet()
    }

    override suspend fun draftAllowedNow(id: MediaId, draft: ViewerAiEditProgress.Ready): Boolean {
      draftChecks.incrementAndGet()
      return allowDraft
    }

    override fun consentGranted(resultCode: Int, data: Intent?): Boolean = consentCheck(resultCode, data)

    override suspend fun available(id: MediaId): Boolean {
      availableCalls.incrementAndGet()
      return allow
    }

    override fun edit(request: ViewerAiEditRequest): Flow<ViewerAiEditProgress> {
      requests += request
      return script(request).onCompletion { cause -> if (cause != null) stopped.incrementAndGet() }
    }
  }

  private fun openEditor() {
    composeRule.onNodeWithContentDescription("Modifica").performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithTag(FluidImageEditorTags.Done).fetchSemanticsNodes().isNotEmpty() }
  }

  private fun goSelect() {
    composeRule.onNodeWithTag(FluidImageEditorTags.ModeSelect).performClick()
    composeRule.waitForIdle()
  }

  private fun exists(tag: String): Boolean = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

  private fun waitFor(tag: String) = composeRule.waitUntil(TIMEOUT) { exists(tag) }

  private fun waitEnabled(tag: String) = composeRule.waitUntil(TIMEOUT) {
    composeRule.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
  }

  private fun openMarkupOnDraft() {
    waitEnabled(FluidImageEditorTags.Done)
    waitEnabled("fluid-editor:annota")
    composeRule.onNodeWithTag("fluid-editor:annota").performSemanticsAction(SemanticsActions.OnClick)
    waitFor(FluidInkEditorTags.Editor)
  }

  private fun ask(instruction: String) {
    waitFor(ViewerAiEditTags.Action)
    composeRule.onNodeWithTag(ViewerAiEditTags.Action).performClick()
    waitFor(ViewerAiEditTags.PromptField)
    // Il tag sta sull'involucro di `FluidTextField`: si scrive nel campo vero dentro.
    composeRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(ViewerAiEditTags.PromptField))).performTextInput(instruction)
    composeRule.onNodeWithText("Modifica").performClick()
  }

  /** Quante volte la porta finta ha gia' risposto (per «prima il sì, poi la bozza»). */
  private val consentCalls = AtomicInteger()

  /** Il foglio del sì finto di PampAI (Robolectric non lo risolve: resta tra le attivita' avviate per un risultato). */
  private fun consentIntent(): Intent = Intent(CONSENT_ACTION)

  private fun awaitConsentSheet(): ShadowActivity.IntentForResult {
    composeRule.waitUntil(TIMEOUT) { shadowOf(composeRule.activity).peekNextStartedActivityForResult() != null }
    return shadowOf(composeRule.activity).nextStartedActivityForResult
  }

  /** Una bozza vera: un JPEG 64 x 48 rosso scritto dove l'editor l'ha chiesto. */
  private fun readyFor(request: ViewerAiEditRequest): ViewerAiEditProgress.Ready {
    val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
    FileOutputStream(request.output).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    return ViewerAiEditProgress.Ready(request.output, ViewerAiEditRequest.JPEG_MIME, 64, 48, "Fatto")
  }

  @Test
  fun senzaAriaNellEditorNessunTasto_eSelezionaCEComunque() {
    show(services = services(editor = EditorPort(ai = null)))
    openEditor()
    goSelect()
    assertThat(exists(ViewerAiEditTags.Action)).isFalse()
  }

  @Test
  fun ilTastoCompareSoloNellaSchedaSeleziona() {
    val ai = AiPort { flow { } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    composeRule.waitForIdle()
    assertThat(exists(ViewerAiEditTags.Action)).isFalse()
    goSelect()
    waitFor(ViewerAiEditTags.Action)
    composeRule.onNodeWithTag(FluidImageEditorTags.ModeAdjust).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Action) }
    assertThat(ai.requests).isEmpty()
  }

  @Test
  fun mediaNascostoOAppBloccata_nessunTastoEZeroRichieste() {
    val ai = AiPort(allow = false) { error("non si deve chiedere niente") }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    composeRule.waitUntil(TIMEOUT) { ai.availableCalls.get() > 0 }
    composeRule.waitForIdle()
    assertThat(exists(ViewerAiEditTags.Action)).isFalse()
    assertThat(ai.requests).isEmpty()
  }

  @Test
  fun nascostoTraIlTastoELInvio_zeroByteEZeroRichieste() {
    val ai = AiPort { error("non si deve chiedere niente") }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    waitFor(ViewerAiEditTags.Action)
    // La foto diventa nascosta (o l'app si blocca) dopo che il tasto si e' visto: il ricontrollo prima del primo pixel la ferma.
    ai.allow = false
    ask("togli il cielo")
    waitFor(ViewerAiEditTags.Failed)
    assertThat(ai.requests).isEmpty()
  }

  @Test
  fun laFotoEsceSenzaExif_eLaBozzaApplicataSiSalvaSoloConFineESenzaRicetta() {
    val ai = AiPort { request -> flow { emit(ViewerAiEditProgress.Working(ViewerAiEditPhase.Editing)); emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("  togli\nla persona  ")
    waitFor(ViewerAiEditTags.Draft)

    val request = ai.requests.single()
    assertThat(request.instruction).isEqualTo("togli la persona")
    assertThat(request.mask).isNull()
    assertThat(request.width).isEqualTo(64)
    assertThat(request.height).isEqualTo(48)
    // Un JPEG ricompresso in memoria: niente blocco EXIF (ne' posizione, ne' telefono, ne' data).
    assertThat(request.image.take(2)).containsExactly(0xFF.toByte(), 0xD8.toByte()).inOrder()
    assertThat(String(request.image, Charsets.ISO_8859_1)).doesNotContain("Exif")
    // La bozza non e' ancora niente: nessun salvataggio.
    assertThat(editor.savedFilesCount).isEqualTo(0)

    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    assertThat(editor.savedFilesCount).isEqualTo(0)
    assertThat(request.output.isFile).isTrue()
    assertThat(ai.releases.get()).isEqualTo(1)

    waitEnabled(FluidImageEditorTags.Done)
    composeRule.onNodeWithTag(FluidImageEditorTags.Done).performClick()
    composeRule.waitUntil(TIMEOUT) { editor.savedFilesCount == 1 }
    assertThat(editor.lastSavedRecipe).isNull()
  }

  @Test
  fun unRitiroConservaLaBozzaApplicataEFineSiPuoRipetere() = esitoDiFine(ritiro = true)

  @Test
  fun unErroreDiScritturaChiudeLEditorECancellaLaBozzaApplicata() = esitoDiFine(ritiro = false)

  @Test
  @Config(shadows = [MarkupImageDecoder::class])
  fun unRitiroInAnnotaConservaIlPngEFineSiPuoRipetere() = esitoDiFine(ritiro = true, annota = true)

  private fun esitoDiFine(ritiro: Boolean, annota: Boolean = false) {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    editor.nextFailure = if (ritiro) SaveEditResult.Withdrawn else SaveEditResult.Failed
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Apply)
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    val draft = ai.requests.single().output
    if (annota) openMarkupOnDraft()
    val done = if (annota) FluidInkEditorTags.Done else FluidImageEditorTags.Done
    waitEnabled(done)
    composeRule.onNodeWithTag(done).performClick()
    if (ritiro) {
      composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Salvataggio interrotto").fetchSemanticsNodes().isNotEmpty() }
      assertThat(exists(ViewerEditorTags.Overlay)).isTrue()
      assertThat(draft.isFile).isTrue()
      composeRule.onNodeWithText("OK").performClick()
      waitEnabled(done)
      composeRule.onNodeWithTag(done).performClick()
    }
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerEditorTags.Overlay) && !draft.exists() }
    assertThat(editor.savedFilesCount).isEqualTo(if (ritiro) 1 else 0)
  }

  @Test
  fun nascondiDopoFine_ritiraAncheLaBozzaDiAriaInSalvataggio() = revocaDopoFine(annota = false)

  @Test
  @Config(shadows = [MarkupImageDecoder::class])
  fun nascondiDopoFineInAnnota_ritiraAncheIlPngDiPassaggio() = revocaDopoFine(annota = true)

  private fun revocaDopoFine(annota: Boolean) {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    val started = CompletableDeferred<Unit>()
    val resume = CompletableDeferred<Unit>()
    editor.beforeSave = { started.complete(Unit); resume.await() }
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Apply)
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    if (annota) openMarkupOnDraft()
    val done = if (annota) FluidInkEditorTags.Done else FluidImageEditorTags.Done
    waitEnabled(done)
    composeRule.onNodeWithTag(done).performClick()
    composeRule.waitUntil(TIMEOUT) { started.isCompleted }
    val draft = ai.requests.single().output
    val tmp = File(composeRule.activity.cacheDir, ARIA_EDIT_TMP_DIR)
    ai.revoked.tryEmit(Unit)
    try {
      composeRule.waitUntil(TIMEOUT) { !draft.exists() && tmp.listFiles().orEmpty().none { it.name.startsWith(MARKUP_HANDOFF_PREFIX) } }
    } finally {
      resume.complete(Unit)
    }
    composeRule.waitForIdle()
    assertThat(editor.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun applicaRipeteIlControlloAncheSeLaRevocaNonEAncoraArrivataSulFiloPrincipale() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Apply)
    ai.allowDraft = false
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    waitFor(ViewerAiEditTags.Failed)
    assertThat(ai.requests.single().output.exists()).isFalse()
    assertThat(ai.releases.get()).isEqualTo(1)
    assertThat(editor.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun scartaCancellaLaBozza_eNonSalvaNiente() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Draft)
    val output = ai.requests.single().output
    assertThat(output.isFile).isTrue()

    composeRule.onNodeWithTag(ViewerAiEditTags.Discard).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    assertThat(output.exists()).isFalse()
    assertThat(ai.releases.get()).isEqualTo(1)
    assertThat(editor.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun fermaInterrompeLaModifica_eCancellaIlFileTemporaneo() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.Working(ViewerAiEditPhase.Queued, position = 2)); awaitCancellation() } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("rendi il cielo azzurro")
    waitFor(ViewerAiEditTags.Working)
    composeRule.onNodeWithText("In coda").assertExists()

    composeRule.onNodeWithTag(ViewerAiEditTags.Stop).performClick()
    composeRule.waitUntil(TIMEOUT) { ai.stopped.get() == 1 }
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Working) }
    assertThat(ai.requests.single().output.exists()).isFalse()
  }

  @Test
  fun inSecondoPianoLaModificaSiFerma() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.Working(ViewerAiEditPhase.Editing)); awaitCancellation() } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli i fili della luce")
    waitFor(ViewerAiEditTags.Working)

    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    composeRule.waitUntil(TIMEOUT) { ai.stopped.get() == 1 }
    assertThat(ai.requests.single().output.exists()).isFalse()
  }

  @Test
  fun ancheMentrePampaiChiedeIlSiIlSecondoPianoFerma_eLoDiceAlRitorno() {
    // Wave B (B6): niente eccezione per «Aspetto la conferma in PampAI»; si ferma anche senza il blocco dell'app.
    val ai = AiPort { flow { emit(ViewerAiEditProgress.Working(ViewerAiEditPhase.AwaitingConfirmation)); awaitCancellation() } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli i fili della luce")
    waitFor(ViewerAiEditTags.Working)

    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    composeRule.waitUntil(TIMEOUT) { ai.stopped.get() == 1 }
    assertThat(ai.requests.single().output.exists()).isFalse()
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Working) }
    waitFor(ViewerAiEditTags.Failed)
    composeRule.onNodeWithText(STOPPED_IN_BACKGROUND).assertExists()
    assertThat(ai.requests).hasSize(1)
  }

  @Test
  fun inSecondoPianoUnaBozzaDaGuardareSiCancella() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Draft)
    val output = ai.requests.single().output
    assertThat(output.isFile).isTrue()

    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    assertThat(output.exists()).isFalse()
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    waitFor(ViewerAiEditTags.Failed)
  }

  @Test
  fun inSecondoPianoAncheLaBozzaGiaApplicataSiCancella_eLEditorTornaAllaFotoDiPartenza() {
    // Wave B (B6): anche con il blocco dell'app spento (qui non c'e'), la foto modificata da Aria non resta in `editor-tmp/`.
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' calda")
    waitFor(ViewerAiEditTags.Apply)
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    val applied = ai.requests.single().output
    assertThat(applied.isFile).isTrue()

    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    assertThat(applied.exists()).isFalse()
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    waitFor(ViewerEditorTags.AriaDraftDropped)
    assertThat(exists(ViewerEditorTags.Overlay)).isTrue()
    assertThat(editor.savedFilesCount).isEqualTo(0)
    // La bozza non c'e' piu': «Annulla» non chiede di scartarla.
    composeRule.onNodeWithText("OK").performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerEditorTags.AriaDraftDropped) }
    composeRule.waitUntil(TIMEOUT) { exists(FluidImageEditorTags.Cancel) }
    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).performClick()
    composeRule.waitForIdle()
    assertThat(composeRule.onAllNodesWithText("Scartare la modifica di Aria?").fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun unaRevocaConLAppDavantiCancellaLaBozzaDaGuardare() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' luce")
    waitFor(ViewerAiEditTags.Draft)
    val output = ai.requests.single().output
    assertThat(output.isFile).isTrue()

    // La foto diventa nascosta (o l'app si blocca) mentre la bozza aspetta «Applica»: la bozza sparisce, anche dal disco.
    ai.revoked.tryEmit(Unit)
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    assertThat(output.exists()).isFalse()
    waitFor(ViewerAiEditTags.Failed)
  }

  @Test
  fun unaRevocaConLAppDavantiCancellaAncheLaBozzaGiaApplicata() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' calda")
    waitFor(ViewerAiEditTags.Apply)
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }
    val applied = ai.requests.single().output
    assertThat(applied.isFile).isTrue()

    ai.revoked.tryEmit(Unit)
    waitFor(ViewerEditorTags.AriaDraftDropped)
    assertThat(applied.exists()).isFalse()
    assertThat(editor.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun b2_unaRevocaFraLAccodamentoELaRicezioneDellaBozza_nessunaBozzaEIlFileSiCancella() {
    // Il consumatore resta trattenuto sul primo `Working` mentre `:app` (qui il produttore) accoda la bozza dopo i suoi controlli.
    val holdConsumer = CompletableDeferred<Unit>()
    val queued = AtomicBoolean(false)
    val ai = AiPort { request ->
      channelFlow {
        send(ViewerAiEditProgress.Working(ViewerAiEditPhase.Delivering))
        send(readyFor(request))
        queued.set(true)
      }.onEach { if (it is ViewerAiEditProgress.Working) holdConsumer.await() }
    }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' luce")
    composeRule.waitUntil(TIMEOUT) { queued.get() }
    val output = ai.requests.single().output
    assertThat(output.isFile).isTrue()

    // La foto viene nascosta (o l'app si blocca) con la bozza in coda; poi il consumatore riparte e la riceve.
    ai.allowDraft = false
    holdConsumer.complete(Unit)
    waitFor(ViewerAiEditTags.Failed)

    assertThat(ai.draftChecks.get()).isEqualTo(1)
    assertThat(exists(ViewerAiEditTags.Draft)).isFalse()
    assertThat(exists(ViewerAiEditTags.Apply)).isFalse()
    assertThat(output.exists()).isFalse()
  }

  @Test
  fun quandoPampaiChiedeIlSiSiApreIlSuoFoglio_eDopoIlSiSiRiprovaUnaVoltaDaCapo() {
    val ai = AiPort { request ->
      flow { if (consentCalls.getAndIncrement() == 0) emit(ViewerAiEditProgress.NeedsConsent(consentIntent())) else emit(readyFor(request)) }
    }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")

    val sheet = awaitConsentSheet()
    assertThat(sheet.intent.action).isEqualTo(CONSENT_ACTION)
    assertThat(ai.requests).hasSize(1)
    assertThat(ai.requests.single().output.exists()).isFalse()
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_OK, null) }

    waitFor(ViewerAiEditTags.Draft)
    assertThat(ai.requests).hasSize(2)
    // Il riprova ripete ogni controllo: la disponibilita' si richiede di nuovo, prima e dopo aver reso la foto.
    assertThat(ai.availableCalls.get()).isAtLeast(5)
  }

  @Test
  fun annullareIlFoglioDelSiLasciaLaModificaFermaConUnMessaggioChiaro() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.NeedsConsent(consentIntent())) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")

    val sheet = awaitConsentSheet()
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_CANCELED, null) }
    waitFor(ViewerAiEditTags.Failed)
    composeRule.onNodeWithText(CONSENT_DECLINED).assertExists()
    assertThat(ai.requests).hasSize(1)
    assertThat(exists(ViewerAiEditTags.Working)).isFalse()
  }

  @Test
  fun nascostaOAppBloccataMentreSiDiceSi_nonRiparteNiente() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.NeedsConsent(consentIntent())) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")

    val sheet = awaitConsentSheet()
    ai.allow = false
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_OK, null) }
    waitFor(ViewerAiEditTags.Failed)
    assertThat(ai.requests).hasSize(1)
  }

  @Test
  fun seDopoIlSiPampaiLoChiedeAncora_ilFoglioNonSiRiapre() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.NeedsConsent(consentIntent())) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")

    val sheet = awaitConsentSheet()
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_OK, null) }
    waitFor(ViewerAiEditTags.Failed)
    composeRule.onNodeWithText(CONSENT_DECLINED).assertExists()
    assertThat(ai.requests).hasSize(2)
    assertThat(shadowOf(composeRule.activity).peekNextStartedActivityForResult()).isNull()
  }

  @Test
  fun ilFoglioDelSiApertoDaQuiNonFermaNienteNelSecondoPianoCheGliServe() {
    val ai = AiPort { request ->
      flow { if (consentCalls.getAndIncrement() == 0) emit(ViewerAiEditProgress.NeedsConsent(consentIntent())) else emit(readyFor(request)) }
    }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")

    val sheet = awaitConsentSheet()
    // Il foglio di PampAI copre l'editor: la nostra attivita' va in secondo piano per lui.
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_OK, null) }
    waitFor(ViewerAiEditTags.Draft)
    assertThat(ai.requests).hasSize(2)
    assertThat(composeRule.onAllNodesWithText(STOPPED_IN_BACKGROUND).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun conLaSelezioneLaMascheraEsceInMemoria_eNessunFileDiMascheraInEditorTmp() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    // «Inverti» su una selezione vuota seleziona tutta la foto. Un tocco diretto prova anche che il tasto «Modifica con Aria» sta sotto la
    // seconda barra dell'editor e non copre la capsula «Inverti / Cancella».
    composeRule.onNodeWithTag(FluidImageEditorTags.SelectInvert).performClick()
    composeRule.waitForIdle()
    ask("cambia lo sfondo")
    waitFor(ViewerAiEditTags.Draft)

    val request = ai.requests.single()
    val mask = checkNotNull(request.mask)
    // Un PNG vero, della stessa misura della foto che esce.
    assertThat(mask.take(4)).containsExactly(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()).inOrder()
    assertThat(request.width).isEqualTo(64)
    assertThat(request.height).isEqualTo(48)
    val tmp = File(composeRule.activity.cacheDir, ARIA_EDIT_TMP_DIR)
    val names = tmp.listFiles().orEmpty().map { it.name }
    assertThat(names.filter { it.startsWith(ARIA_EDIT_LEGACY_MASK_PREFIX) || it.endsWith(".png") }).isEmpty()
    assertThat(names.filter { it.startsWith("aria-") }).containsExactly(request.output.name)
  }

  @Test
  fun lAperturaDellEditorSpazzaGliOrfaniDiAria_maiIFileDelSalvataggio() {
    val tmp = File(composeRule.activity.cacheDir, ARIA_EDIT_TMP_DIR).apply { mkdirs() }
    val old = System.currentTimeMillis() - 60_000L
    val orphans = listOf("aria-edit-1.img", "aria-mask-2.png", "markup-handoff-3.png").map { name ->
      File(tmp, name).apply { writeText("x"); setLastModified(old) }
    }
    val saving = File(tmp, "fluid-edit-out-4.jpg").apply { writeText("x"); setLastModified(old) }
    show(services = services(editor = EditorPort(AiPort { flow { } })))
    openEditor()
    composeRule.waitUntil(TIMEOUT) { orphans.none(File::exists) }
    assertThat(saving.exists()).isTrue()
  }

  @Test
  fun laPuliziaDegliOrfaniNonToccaIFileNatiDopoLApertura() {
    val dir = Files.createTempDirectory("orfani").toFile()
    try {
      val before = System.currentTimeMillis() - 10_000L
      val old = File(dir, "aria-edit-old.img").apply { writeText("x"); setLastModified(before - 1_000L) }
      val fresh = File(dir, "aria-edit-fresh.img").apply { writeText("x"); setLastModified(before + 1_000L) }
      val other = File(dir, "fluid-ink-out-1.png").apply { writeText("x"); setLastModified(before - 1_000L) }
      assertThat(sweepAriaEditOrphans(dir, before)).isEqualTo(1)
      assertThat(old.exists()).isFalse()
      assertThat(fresh.exists()).isTrue()
      assertThat(other.exists()).isTrue()
      assertThat(sweepAriaEditOrphans(File(dir, "manca"), before)).isEqualTo(0)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun laMascheraStaSottoIlTettoDeiPixelEConservaLeProporzioni() {
    assertThat(ViewerAiEditPayload.maskSizeFor(64, 48)).isEqualTo(64 to 48)
    assertThat(ViewerAiEditPayload.maskSizeFor(0, -3)).isEqualTo(1 to 1)
    val (w, h) = ViewerAiEditPayload.maskSizeFor(8_000, 6_000)
    assertThat(w.toLong() * h).isAtMost(ViewerAiEditPayload.MAX_MASK_PIXELS + w + h)
    assertThat(w.toDouble() / h).isWithin(0.01).of(8_000.0 / 6_000.0)
  }

  @Test
  fun indietroDuranteLaModificaLaFerma_eNonChiudeLEditor() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.Working(ViewerAiEditPhase.Sending)); awaitCancellation() } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' contrasto")
    waitFor(ViewerAiEditTags.Working)

    composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    composeRule.waitUntil(TIMEOUT) { ai.stopped.get() == 1 }
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Working) }
    assertThat(exists(ViewerEditorTags.Overlay)).isTrue()
  }

  @Test
  fun unErroreDiAriaSiDice_eNonResiduaNiente() {
    val ai = AiPort { flow { emit(ViewerAiEditProgress.Failed("PampAI non ha un modello che modifica le foto")) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("togli la persona")
    waitFor(ViewerAiEditTags.Failed)
    composeRule.onNodeWithText("PampAI non ha un modello che modifica le foto").assertExists()
    assertThat(ai.requests.single().output.exists()).isFalse()
  }

  @Test
  fun annullareConUnaBozzaApplicataENonSalvataChiedeConferma() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    val editor = EditorPort(ai)
    show(services = services(editor = editor))
    openEditor()
    goSelect()
    ask("piu' calda")
    waitFor(ViewerAiEditTags.Apply)
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }

    composeRule.waitUntil(TIMEOUT) { exists(FluidImageEditorTags.Cancel) }
    composeRule.onNodeWithTag(FluidImageEditorTags.Cancel).performClick()
    composeRule.waitUntil(TIMEOUT) { composeRule.onAllNodesWithText("Scartare la modifica di Aria?").fetchSemanticsNodes().isNotEmpty() }
    assertThat(exists(ViewerEditorTags.Overlay)).isTrue()
    assertThat(editor.savedFilesCount).isEqualTo(0)
  }

  @Test
  fun lIstruzioneSiRipulisce() {
    assertThat(cleanAriaInstruction("  a\u0000b\tc\n ")).isEqualTo("a b c")
    assertThat(cleanAriaInstruction("x".repeat(1_500))).hasLength(ARIA_EDIT_MAX_INSTRUCTION_CHARS)
    assertThat(cleanAriaInstruction(" \n\t ")).isEmpty()
  }

  @Test
  fun b5_resultOkConDecisioneNegativaDiConsentGrantedNonRiprova() {
    val ai = AiPort(consentCheck = { _, _ -> false }) {
      flow { emit(ViewerAiEditProgress.NeedsConsent(Intent(CONSENT_ACTION))) }
    }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' calda")
    composeRule.waitUntil(TIMEOUT) { shadowOf(composeRule.activity).peekNextStartedActivityForResult() != null }
    val sheet = shadowOf(composeRule.activity).nextStartedActivityForResult
    // R38 torna RESULT_OK anche sul «Non consentire» (codificato nell'Intent): `consentGranted` dice falso → nessun riprova.
    composeRule.runOnUiThread { shadowOf(composeRule.activity).receiveResult(sheet.intent, Activity.RESULT_OK, Intent()) }
    waitFor(ViewerAiEditTags.Failed)
    assertThat(ai.requests).hasSize(1)
    composeRule.onNodeWithText(CONSENT_DECLINED).assertExists()
  }

  @Test
  fun laPuliziaToglieIPartDiAriaOrfaniERispettaLaCopiaInCorso() {
    val dir = Files.createTempDirectory("bozze").toFile()
    val active = File(dir, "aria-edit-uno.img")
    val kept = File(dir, ".aria-edit-uno.img.123.part")
    val orphan = File(dir, ".aria-edit-due.img.456.part")
    val other = File(dir, ".altra.img.456.part")
    try {
      listOf(active, kept, orphan, other).forEach { it.writeBytes(byteArrayOf(1)) }
      ActiveAriaEditFiles.track(active)
      assertThat(sweepAriaEditOrphans(dir, Long.MAX_VALUE)).isEqualTo(1)
      assertThat(orphan.exists()).isFalse()
      assertThat(kept.exists()).isTrue()
      assertThat(other.exists()).isTrue()
    } finally {
      ActiveAriaEditFiles.untrack(active)
      dir.deleteRecursively()
    }
  }

  @Test
  fun b6_laPuliziaDegliOrfaniRispettaIBozzeAttiveDiUnAltraFinestra() {
    val dir = Files.createTempDirectory("orfani-multiwin").toFile()
    val activeWindow1 = File(dir, "aria-edit-win1.img").apply { writeText("attiva") }
    val orphan = File(dir, "aria-edit-orphan.img").apply { writeText("vecchia") }
    val activeHandoff = File(dir, "markup-handoff-win1.png").apply { writeText("annota") }
    try {
      val before = System.currentTimeMillis() + 10_000L
      ActiveAriaEditFiles.track(activeWindow1)
      ActiveAriaEditFiles.track(activeHandoff)

      // Finestra 2 apre l'editor e spazza: toglie solo l'orfano, mai i file tracciati dalla finestra 1.
      assertThat(sweepAriaEditOrphans(dir, before)).isEqualTo(1)
      assertThat(orphan.exists()).isFalse()
      assertThat(activeWindow1.exists()).isTrue()
      assertThat(activeHandoff.exists()).isTrue()

      // Quando la finestra 1 rilascia i file, diventano spazzabili.
      ActiveAriaEditFiles.untrack(activeWindow1)
      ActiveAriaEditFiles.untrack(activeHandoff)
      assertThat(sweepAriaEditOrphans(dir, before)).isEqualTo(2)
      assertThat(activeWindow1.exists()).isFalse()
      assertThat(activeHandoff.exists()).isFalse()
    } finally {
      ActiveAriaEditFiles.untrack(activeWindow1)
      ActiveAriaEditFiles.untrack(activeHandoff)
      dir.deleteRecursively()
    }
  }

  @Test
  fun b6_unaRevocaMentreSiEInAnnotaCancellaSiaLaBozzaSiaIlPngDiPassaggio() {
    val ai = AiPort { request -> flow { emit(readyFor(request)) } }
    show(services = services(editor = EditorPort(ai)))
    openEditor()
    goSelect()
    ask("piu' luminosa")
    waitFor(ViewerAiEditTags.Apply)
    val draft = ai.requests.single().output
    composeRule.onNodeWithTag(ViewerAiEditTags.Apply).performClick()
    composeRule.waitUntil(TIMEOUT) { !exists(ViewerAiEditTags.Draft) }

    // Passaggio ad «Annota» con la bozza di Aria applicata: nasce il PNG di handoff in `editor-tmp/`.
    openMarkupOnDraft()
    val tmp = File(composeRule.activity.cacheDir, ARIA_EDIT_TMP_DIR)
    composeRule.waitUntil(TIMEOUT) { tmp.listFiles().orEmpty().any { it.name.startsWith(MARKUP_HANDOFF_PREFIX) } }

    // Revoca live mentre si e' in «Annota» (o durante il passaggio): entrambi i file spariscono subito e si torna all'editor pulito.
    ai.revoked.tryEmit(Unit)
    composeRule.waitUntil(TIMEOUT) { !draft.exists() && tmp.listFiles().orEmpty().none { it.name.startsWith(MARKUP_HANDOFF_PREFIX) } }
    waitFor(ViewerEditorTags.AriaDraftDropped)
  }

  private companion object {
    const val TIMEOUT = 5_000L
    const val CONSENT_ACTION = "dev.pampa.test.PAMPAI_CONSENT"
    const val CONSENT_DECLINED = "Senza il tuo sì in PampAI Aria non può modificare la foto. Puoi riprovare quando vuoi."
    const val STOPPED_IN_BACKGROUND = "La modifica si è fermata perché l'app è passata in secondo piano."
  }
}
