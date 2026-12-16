package dev.pampa.mycloudgallery.feature.integrations.picker

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.testing.NasMix
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounter
import dev.pampa.mycloudgallery.feature.integrations.provider.IntegrationCounters
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.testing.FakeEntryGate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fase 3 (Blocco 3B — `:engine-media` F8.147 + `PickerScreen` R35):
 * - selezione ordinata numerata (`FluidSelectionMark` con numero d'ordine e ricalcolo allo scarto);
 * - `PickerViewModel.applySelection` (drag-select rispettando ordine, tetto reale `MAX_NAS_ONLY_ITEMS = 100`,
 *   tetto reale `MAX_PICKED_ITEMS = 500`, avviso e conteggio unico `PICKER_TOO_MANY` per gesto);
 * - anteprima a pressione prolungata (`PickerPreviewDialog`) senza nomi di file nell'albero semantico e senza consegna diretta (R8);
 * - `PickerBusy` con anteprima arrotondata, avanzamento e «Annulla» (Wave 3: con la consegna animata dell'engine, MG-07).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
class PickerR35UpgradeTest : PickerComposeBase() {

  private val library = PickerSamples.library(count = 12)
  private val env = PickerSamples.env(library)
  private val multi = PickerSamples.request(multiple = true)

  @Test
  fun selezioneOrdinataNumeraLeScelteEScalaQuandoUnaSiToglie() {
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    val first = items.idAt(2)
    val second = items.idAt(0)
    val ui = mutableStateOf(PickerUi(PickerScreenState.GRID, items, selected = linkedSetOf(first, second)))

    show {
      PickerScreen(
        ui = ui.value,
        request = multi,
        env = env,
        actions = PickerActions(
          onTap = { id ->
            val current = ui.value.selected
            ui.value = ui.value.copy(selected = if (id in current) current - id else current + id)
          },
        ),
      )
    }

    // MG-04 (Wave 3): il segno numerato e' quello di `FluidPreviewGrid`, che TalkBack legge con la cella («Foto, Selezionato, numero 1»).
    composeRule.onNode(hasContentDescription("Selezionato, numero 1")).assertExists()
    composeRule.onNode(hasContentDescription("Selezionato, numero 2")).assertExists()

    // Togliendo il primo elemento scelto, il secondo scala a "Selezionato, numero 1".
    composeRule.runOnIdle { ui.value = ui.value.copy(selected = ui.value.selected - first) }
    composeRule.waitForIdle()
    composeRule.onNode(hasContentDescription("Selezionato, numero 1")).assertExists()
    assertThat(composeRule.onAllNodes(hasContentDescription("Selezionato, numero 2")).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun pressioneProlungataApreAnteprimaSenzaNomiFileESelezionaSenzaConsegnare() {
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    val ui = mutableStateOf(PickerUi(PickerScreenState.GRID, items))
    var confirmed = 0

    show {
      PickerScreen(
        ui = ui.value,
        request = multi,
        env = env,
        actions = PickerActions(
          onTap = { id ->
            val cur = ui.value.selected
            ui.value = ui.value.copy(selected = if (id in cur) cur - id else cur + id)
          },
          onConfirm = { confirmed++ },
        ),
      )
    }

    composeRule.onAllNodes(hasContentDescription("Foto", substring = true) and hasClickAction())[0]
      .performTouchInput { longClick() }
    composeRule.waitForIdle()

    composeRule.onNodeWithText("Anteprima").assertExists()
    composeRule.onNodeWithText("Chiudi").assertExists()

    // Verifica reale sull'intero albero semantico (incluso il dialogo): nessun nome file, estensione o prefisso segreto.
    val allStrings = ArrayList<String>()
    fun collect(node: androidx.compose.ui.semantics.SemanticsNode) {
      node.config.getOrNull(SemanticsProperties.Text)?.forEach { allStrings += it.text }
      node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { allStrings += it }
      node.children.forEach(::collect)
    }
    composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::collect)
    val joined = allStrings.joinToString("\n")
    assertThat(joined).contains("Anteprima")
    assertThat(joined).doesNotContain("IMG_")
    assertThat(joined).doesNotContain(".jpg")
    assertThat(joined).doesNotContain(".mp4")
    assertThat(joined).doesNotContain("SEGRETO_")

    composeRule.onNodeWithText("Seleziona").performClick()
    composeRule.waitForIdle()

    assertThat(ui.value.selected).hasSize(1)
    assertThat(confirmed).isEqualTo(0) // R8: l'anteprima seleziona soltanto, mai consegna diretta
    assertThat(composeRule.onAllNodes(hasContentDescription("Selezionato, numero 1")).fetchSemanticsNodes()).hasSize(1)
  }

  /**
   * Wave B (R38): il riquadro dell'anteprima e' una card dell'engine in evidenza (`FluidCard`), non piu' una `Surface` opaca di M3; e non anima la sua
   * misura, perche' dentro una finestra che lo insegue l'animazione non si ferma mai (la prova qui sopra non tornerebbe mai ferma).
   */
  @Test
  fun ilRiquadroDellAnteprimaEUnaCardDellEngine() {
    val source = java.io.File("src/main/kotlin/dev/pampa/mycloudgallery/feature/integrations/picker/PickerScreen.kt").readLines()
      .map { it.substringBefore("//") }
      .filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("/**") }
      .joinToString("\n")
    assertThat(Regex("""\bSurface\s*\(""").containsMatchIn(source)).isFalse()
    val card = source.substringAfter("FluidCard(", missingDelimiterValue = "").substringBefore(") {")
    assertThat(card).contains("animateContent = false")
  }

  @Test
  fun pickerBusyConSceltaAttivaMostraAnteprimaEAvanzamentoConAnnulla() {
    val items = PickerItems.of(library.items.view.value.snapshot, multi)
    val chosen = linkedSetOf(items.idAt(0), items.idAt(1))
    var cancelled = 0
    val ui = PickerUi(
      screen = PickerScreenState.DELIVERING,
      items = items,
      selected = chosen,
      progress = PickerProgress(done = 0, total = 2, bytesDone = 50, bytesTotal = 100),
    )

    show {
      PickerScreen(
        ui = ui,
        request = multi,
        env = env,
        actions = PickerActions(onCancelDelivery = { cancelled++ }),
      )
    }

    composeRule.onNodeWithText("Tolgo la posizione dai file").assertExists()
    composeRule.onNodeWithText("1 di 2").assertExists()
    composeRule.onNodeWithText("Annulla").performClick()
    assertThat(cancelled).isEqualTo(1)
  }

  @Test
  fun applySelectionPreservaOrdineRaggiungeTettiRealiEContaUnaVoltaPerGesto() {
    IntegrationCounters.reset()
    // 1) Libreria con > 100 elementi solo-NAS per raggiungere DAVVERO il tetto `MAX_NAS_ONLY_ITEMS` (100).
    val nasHeavy = FakeIntegrationLibrary(
      SyntheticLibrary(seed = 29, count = 260, mix = NasMix(nasOnlyPercent = 65, bothPercentOfPhone = 10)),
    )
    val vmNas = PickerViewModel(
      request = multi,
      gate = FakeEntryGate(EntryDecision.ALLOWED),
      library = nasHeavy,
      issuer = null,
      authority = "dev.pampa.mycloudgallery.test.integrations.documents",
      compute = kotlin.coroutines.EmptyCoroutineContext,
    )
    vmNas.refreshGate()
    val items = vmNas.ui.value.items
    val a = items.idAt(3)
    val b = items.idAt(1)
    val c = items.idAt(4)
    vmNas.onTap(a)
    vmNas.applySelection(linkedSetOf(b, a, c))
    assertThat(vmNas.ui.value.selected.toList()).containsExactly(a, b, c).inOrder()

    val snapshot = items.snapshot
    val nasOnlyIds = LinkedHashSet<MediaId>()
    for (i in 0 until items.size) {
      val sIdx = items.snapshotIndex(i)
      if (!snapshot.hasFlag(sIdx, CellFlags.ON_PHONE) && snapshot.hasFlag(sIdx, CellFlags.ON_NAS)) {
        nasOnlyIds += items.idAt(i)
      }
    }
    assertThat(nasOnlyIds.size).isGreaterThan(DocumentPolicy.MAX_NAS_ONLY_ITEMS)

    val beforeCount = IntegrationCounters.get(IntegrationCounter.PICKER_TOO_MANY)
    vmNas.applySelection(nasOnlyIds)
    assertThat(vmNas.ui.value.selected).hasSize(DocumentPolicy.MAX_NAS_ONLY_ITEMS)
    assertThat(vmNas.ui.value.notice).isInstanceOf(PickerNotice.TooManyNasOnly::class.java)
    assertThat(IntegrationCounters.get(IntegrationCounter.PICKER_TOO_MANY)).isEqualTo(beforeCount + 1L)

    // Un secondo evento di trascinamento oltre lo stesso tetto NON gonfia il contatore `PICKER_TOO_MANY`.
    vmNas.applySelection(nasOnlyIds)
    assertThat(IntegrationCounters.get(IntegrationCounter.PICKER_TOO_MANY)).isEqualTo(beforeCount + 1L)

    // 2) Libreria con > 500 elementi sul telefono per raggiungere DAVVERO il tetto `MAX_PICKED_ITEMS` (500).
    val phoneHeavy = FakeIntegrationLibrary(
      SyntheticLibrary(seed = 31, count = 540, mix = NasMix(nasOnlyPercent = 0, bothPercentOfPhone = 0)),
    )
    val vmTotal = PickerViewModel(
      request = multi,
      gate = FakeEntryGate(EntryDecision.ALLOWED),
      library = phoneHeavy,
      issuer = null,
      authority = "dev.pampa.mycloudgallery.test.integrations.documents",
      compute = kotlin.coroutines.EmptyCoroutineContext,
    )
    vmTotal.refreshGate()
    val allPhone = LinkedHashSet<MediaId>()
    for (i in 0 until vmTotal.ui.value.items.size) allPhone += vmTotal.ui.value.items.idAt(i)
    assertThat(allPhone.size).isGreaterThan(DocumentPolicy.MAX_PICKED_ITEMS)

    val beforeTotal = IntegrationCounters.get(IntegrationCounter.PICKER_TOO_MANY)
    vmTotal.applySelection(allPhone)
    assertThat(vmTotal.ui.value.selected).hasSize(DocumentPolicy.MAX_PICKED_ITEMS)
    assertThat(vmTotal.ui.value.notice).isEqualTo(PickerNotice.TooMany(DocumentPolicy.MAX_PICKED_ITEMS))
    assertThat(IntegrationCounters.get(IntegrationCounter.PICKER_TOO_MANY)).isEqualTo(beforeTotal + 1L)
  }
}
