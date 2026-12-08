package dev.pampa.mycloudgallery.ai

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.ai.contract.TextReadingConsent
import dev.pampa.mycloudgallery.core.ai.contract.TextReadingState
import dev.pampa.mycloudgallery.core.personal.contract.TextReadingChoice
import dev.pampa.mycloudgallery.integration.Attese
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Revisione A, LT-3 e I7 (D41): la versione del testo accettata ha effetto. Con un testo della pagina piu' nuovo di quello accettato la
 * lettura resta "attiva per l'account" (la pagina dice che il testo e' cambiato) ma **non qui**: motore, lettura al volo e ML Kit fermi,
 * anche all'avvio del processo. Si riaccende solo riaccettando il testo nuovo.
 */
class TextReadingVersionTest {

  @get:Rule val tmp = TemporaryFolder()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

  @After
  fun tearDown() {
    scope.cancel()
  }

  @Test
  fun lt3_unaVersioneAccettataPiuVecchiaNonAccendeLaLetturaQui() {
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(1), excluded = false, current = 2).activeHere).isFalse()
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(1), excluded = false, current = 2))
      .isEqualTo(TextReadingState.OnForAccount(thisDevice = false))
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(2), excluded = false, current = 2).activeHere).isTrue()
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(3), excluded = false, current = 2).activeHere).isTrue()
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(2), excluded = true, current = 2).activeHere).isFalse()
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.Off, excluded = false, current = 2)).isEqualTo(TextReadingState.Off)
  }

  @Test
  fun i7_ancheAllAvvioDelProcessoLaMemoriaConUnaVersioneVecchiaDiceSpentaQui() {
    val file = File(tmp.root, TextReadingMemory.FILE)
    // L'utente aveva salvato una scelta con la versione 1 (es. dopo averla riattivata da spenta).
    TextReadingMemory(file, current = 1).apply {
      chooseLocally(TextReadingChoice.Off)
      chooseLocally(TextReadingChoice.OnForAccount(1))
      markSynced()
    }
    assertThat(TextReadingMemory(file, current = 1).state().activeHere).isTrue()
    // Un aggiornamento dell'app porta il testo 2 con una scelta di versione 1: non e' attiva qui finche' non conferma.
    assertThat(TextReadingMemory.stateOf(TextReadingChoice.OnForAccount(1), excluded = false, noticeVersion = 1, current = 2).activeHere).isFalse()
  }

  @Test
  fun lt3_ilCommutatoreSiAccendeSoloRiaccettandoIlTestoNuovo() = runBlocking {
    val choice = MutableStateFlow<TextReadingChoice?>(TextReadingChoice.OnForAccount(1))
    val memory = TextReadingMemory(File(tmp.root, TextReadingMemory.FILE), current = 2)
    val switch = AppTextReadingSwitch(
      scope = scope,
      choice = choice,
      setChoice = { choice.value = it; true },
      memory = memory,
      onRelease = { error("nessuno spegnimento atteso: la lettura non era attiva qui") },
    )
    assertThat(switch.state.value.activeHere).isFalse()
    switch.includeThisDevice()
    assertThat(switch.state.value.activeHere).isFalse()

    switch.enableForAccount(TextReadingConsent(textVersion = 2, shownAtMonotonicNanos = 0L))
    withTimeout(Attese.TETTO_MS) { switch.state.first { it.activeHere } }
    assertThat(choice.value).isEqualTo(TextReadingChoice.OnForAccount(2))
  }

  @Test
  fun r35_migrazioneDaFileLegacyV1eV2SpentiConservaOffAncheSenzaRegistro() {
    // File legacy v1 ("1\n0\n0\n"): l'utente aveva la lettura spenta.
    val fileV1 = File(tmp.root, "text-reading-v1").apply { writeText("1\n0\n0\n") }
    val switchV1 = AppTextReadingSwitch(
      scope = scope,
      choice = MutableStateFlow(null),
      setChoice = { false },
      memory = TextReadingMemory(fileV1, current = 2),
    )
    assertThat(switchV1.state.value).isEqualTo(TextReadingState.Off)
    assertThat(switchV1.state.value.activeHere).isFalse()

    // File legacy v2 gia' sincronizzato con Off ("2\n0\n0\n1\n0\n"): non deve riaccendersi al riavvio offline.
    val fileV2 = File(tmp.root, "text-reading-v2").apply { writeText("2\n0\n0\n1\n0\n") }
    val switchV2 = AppTextReadingSwitch(
      scope = scope,
      choice = MutableStateFlow(null),
      setChoice = { false },
      memory = TextReadingMemory(fileV2, current = 2),
    )
    assertThat(switchV2.state.value).isEqualTo(TextReadingState.Off)
    assertThat(switchV2.state.value.activeHere).isFalse()

    // File assente (nuova installazione o nessuna scelta precedente salvata): default locale attivo.
    val fresh = AppTextReadingSwitch(
      scope = scope,
      choice = MutableStateFlow(null),
      setChoice = { false },
      memory = TextReadingMemory(File(tmp.root, "text-reading-fresh"), current = 2),
    )
    assertThat(fresh.state.value).isEqualTo(TextReadingState.OnForAccount(thisDevice = true))

    // File esistente ma corrotto, tronco, con formato sconosciuto o non leggibile: fallisce chiuso su Off.
    val malformed = listOf(
      "tronco" to "2\n0\n",
      "formato-sconosciuto" to "99\n1\n0\n1\n0\n",
      "versione-non-numerica" to "3\nabc\n0\n1\n0\n",
      "vuoto" to "",
    )
    for ((name, content) in malformed) {
      val f = File(tmp.root, "text-reading-$name").apply { writeText(content) }
      assertThat(TextReadingMemory(f, current = 2).state()).isEqualTo(TextReadingState.Off)
    }
    val unreadableDir = File(tmp.root, "text-reading-dir").apply { mkdirs() }
    assertThat(TextReadingMemory(unreadableDir, current = 2).state()).isEqualTo(TextReadingState.Off)
  }
}
