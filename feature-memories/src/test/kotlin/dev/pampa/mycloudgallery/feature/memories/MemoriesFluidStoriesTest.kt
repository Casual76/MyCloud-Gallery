package dev.pampa.mycloudgallery.feature.memories

import android.app.Application
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidStoriesTags
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.memories.contract.Memories
import dev.pampa.mycloudgallery.core.memories.contract.MemoryId
import dev.pampa.mycloudgallery.core.memories.contract.MemoryKind
import dev.pampa.mycloudgallery.core.memories.contract.MemoryView
import dev.pampa.mycloudgallery.core.memories.contract.MusicChoice
import dev.pampa.mycloudgallery.core.memories.testing.FakeMemoryClips
import dev.pampa.mycloudgallery.core.memories.testing.InMemoryMusicSettings
import dev.pampa.mycloudgallery.feature.memories.contract.MusicEvent
import dev.pampa.mycloudgallery.feature.memories.contract.NoMemoryPlaceNames
import dev.pampa.mycloudgallery.feature.memories.contract.NoPlayerClipSurface
import dev.pampa.mycloudgallery.feature.memories.contract.NoPlayerImages
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerEnvironment
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerState
import dev.pampa.mycloudgallery.feature.memories.player.NoPlayerHandlers
import dev.pampa.mycloudgallery.feature.memories.player.PlayerController
import dev.pampa.mycloudgallery.feature.memories.player.PlayerHandlers
import dev.pampa.mycloudgallery.feature.memories.player.PlayerScreen
import dev.pampa.mycloudgallery.feature.memories.player.PlayerTimings
import dev.pampa.mycloudgallery.feature.memories.testing.FakeMusicLibrary
import dev.pampa.mycloudgallery.feature.memories.testing.FakeMusicPlayback
import dev.pampa.mycloudgallery.feature.memories.testing.RecordingPlayerImages
import dev.pampa.mycloudgallery.feature.memories.ui.FinalFilter
import dev.pampa.mycloudgallery.feature.memories.ui.MemoryNames
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Fase 2 (Blocco 2D): migrazione della presentazione Ricordi (`PlayerScreen`) su `FluidStories` (F8.99).
 * Verifica tag ed etichette italiane di `FluidStories`, reattivita' a `FinalFilter.hiddenAmong` (D31/E-H8),
 * sincronizzazione bidirezionale con il focus audio, tenuta del dito (`setHeld`) senza fermare la musica
 * e passaggio fluido alla `EndCard` con ripartenza da «Rivedi».
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Config(application = Application::class, qualifiers = PHONE_QUALIFIERS)
internal class MemoriesFluidStoriesTest : MemoriesScreenTest() {

  private val scenes by lazy { MemoriesScenes(rig) }

  @Test
  fun fluidStoriesEsponeTagEdEtichetteItalianeDiTalkBack() {
    showAll(autoAdvance = false) {
      PlayerScreen(scenes.playerPhoto, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, NoPlayerHandlers)
    }
    composeRule.onNodeWithTag(FluidStoriesTags.Root).assertExists()
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("4 di 9")
    composeRule.onNodeWithTag(FluidStoriesTags.Pause).assertContentDescriptionContains("Pausa")
    composeRule.onNodeWithTag(FluidStoriesTags.Close).assertContentDescriptionContains("Chiudi")
    val story = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
    val actions = story.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
    assertThat(actions).containsExactly("Foto successiva", "Foto precedente", "Pausa", "Chiudi").inOrder()
  }

  @Test
  fun focusAudioSincronizzaPausaERipresaConFluidStories() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val playback = FakeMusicPlayback()
    val library = FakeMusicLibrary().also { it.availableSongs += "riferimento" }
    val settings = InMemoryMusicSettings(MusicChoice.OwnSong("riferimento"))
    val testScope = TestScope(StandardTestDispatcher())
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(testRig.lib.visibility),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      settings,
      library,
      playback,
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()

    val handlers = object : PlayerHandlers {
      override fun onTap() = controller.tap()
      override fun onPlay() = controller.resume()
      override fun onPause() = controller.pause()
      override fun onNext() = controller.next()
      override fun onPrevious() = controller.previous()
      override fun onRestart() = controller.restart()
      override fun onHeldChanged(held: Boolean) = controller.setHeld(held)
      override fun onExit() = controller.exit()
    }

    showAll(autoAdvance = false) {
      val ui by controller.ui.collectAsState()
      PlayerScreen(ui, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
    }

    composeRule.onNodeWithTag(FluidStoriesTags.Pause).assertContentDescriptionContains("Pausa")

    // Perdita focus audio -> il controllore mette in pausa e FluidStories aggiorna il pulsante e la stateDescription.
    playback.emit(MusicEvent.FOCUS_LOST)
    testScope.runCurrent()
    settle(200L)
    composeRule.onNodeWithTag(FluidStoriesTags.Pause).assertContentDescriptionContains("Riproduci")
    assertShows("pausa da focus", "Riproduci", "Indietro", "Avanti")

    // Ritorno focus audio -> FluidStories riprende automaticamente.
    playback.emit(MusicEvent.FOCUS_GAINED)
    testScope.runCurrent()
    settle(200L)
    composeRule.onNodeWithTag(FluidStoriesTags.Pause).assertContentDescriptionContains("Pausa")

    // Pressione del tasto Pausa nella barra di FluidStories -> propaga al controllore e ferma la musica.
    composeRule.onNodeWithTag(FluidStoriesTags.Pause).performClick()
    settle(100L)
    testScope.runCurrent()
    assertThat(controller.ui.value.state).isInstanceOf(PlayerState.Paused::class.java)
    assertThat(playback.calls.count { it == "pause" }).isGreaterThan(0)
  }

  @Test
  fun nascostoDurantePresentazioneSiAggiornaSuFluidStories_eFineApreEndCard() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val members = runBlocking { testRig.members(memoryId) }
    val testScope = TestScope(StandardTestDispatcher())
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(testRig.lib.visibility),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()

    val handlers = object : PlayerHandlers {
      override fun onTap() = controller.tap()
      override fun onPlay() = controller.resume()
      override fun onPause() = controller.pause()
      override fun onNext() = controller.next()
      override fun onPrevious() = controller.previous()
      override fun onRestart() = controller.restart()
      override fun onHeldChanged(held: Boolean) = controller.setHeld(held)
      override fun onExit() = controller.exit()
    }

    showAll(autoAdvance = false) {
      val ui by controller.ui.collectAsState()
      PlayerScreen(ui, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
    }

    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("1 di 9")

    // D31 / E-H8: nascondiamo il secondo elemento prima del passaggio -> il filtro finale lo elimina (8 elementi).
    testRig.lib.hide(members[1])
    controller.next()
    testScope.runCurrent()
    settle(200L)
    assertThat(controller.ui.value.items.map { it.media }).doesNotContain(members[1])
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("2 di 8")

    // Avanziamo fino alla fine -> FluidStories si chiude ed emerge EndCard; «Rivedi» riapre da 1 di 8.
    repeat(7) {
      controller.next()
      testScope.runCurrent()
    }
    settle(900L)
    assertShows("carta finale", "Fine del ricordo", "8 foto", "Rivedi")

    clickText("Rivedi")
    testScope.runCurrent()
    settle(500L)
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("1 di 8")
  }

  @Test
  fun ditoTenutoFermoCongelaAvanzamentoSenzaFermareLaMusica() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val playback = FakeMusicPlayback()
    val library = FakeMusicLibrary().also { it.availableSongs += "riferimento" }
    val testScope = TestScope(StandardTestDispatcher())
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(testRig.lib.visibility),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.OwnSong("riferimento")),
      library,
      playback,
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()
    testScope.advanceTimeBy(PlayerTimings.INTRO_MS)
    testScope.runCurrent()
    val pausedBeforeHold = playback.calls.count { it == "pause" }

    controller.setHeld(true)
    testScope.advanceTimeBy(PlayerTimings.PHOTO_MS * 3)
    testScope.runCurrent()
    val duringHold = controller.ui.value.state as PlayerState.Playing
    assertThat(duringHold.index).isEqualTo(0)
    assertThat(playback.calls.count { it == "pause" }).isEqualTo(pausedBeforeHold)

    controller.setHeld(false)
    testScope.advanceTimeBy(PlayerTimings.PHOTO_MS)
    testScope.runCurrent()
    val afterRelease = controller.ui.value.state as PlayerState.Playing
    assertThat(afterRelease.index).isEqualTo(1)
  }

  @Test
  fun descrizioneNonPrecedeFinalFilterEdUscitaPulisceCache() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val members = runBlocking { testRig.members(memoryId) }
    val gate = CompletableDeferred<Unit>()
    var gateNext = false
    val testScope = TestScope(StandardTestDispatcher())
    val delayedMask = HiddenMask { ids ->
      if (gateNext && members[1] in ids) {
        gate.await()
        setOf(members[1])
      } else {
        testRig.lib.visibility.hiddenAmong(ids)
      }
    }
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(delayedMask),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()

    val handlers = object : PlayerHandlers {
      override fun onTap() = controller.tap()
      override fun onPlay() = controller.resume()
      override fun onPause() = controller.pause()
      override fun onNext() = controller.next()
      override fun onPrevious() = controller.previous()
      override fun onRestart() = controller.restart()
      override fun onHeldChanged(held: Boolean) = controller.setHeld(held)
      override fun onExternalClock(enabled: Boolean) = controller.setExternalClock(enabled)
      override fun onExit() = controller.exit()
    }

    showAll(autoAdvance = false) {
      val ui by controller.ui.collectAsState()
      PlayerScreen(ui, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
    }

    // L'elemento corrente (0) è approvato e descritto.
    val initialDesc = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    assertThat(initialDesc).isNotEmpty()

    // Blocchiamo `FinalFilter.hiddenAmong` sul passaggio successivo e attiviamo l'azione TalkBack «Foto successiva».
    gateNext = true
    val nextAction = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsActions.CustomActions)?.first { it.label == "Foto successiva" }
    checkNotNull(nextAction).action()
    settle(100L)
    testScope.runCurrent()

    // D31 / E-H8: finché il filtro non autorizza il nuovo elemento, la descrizione pubblicata resta vuota (mai l'elemento nascosto!).
    val pendingDesc = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    assertThat(pendingDesc).isEmpty()

    // Sblocchiamo il filtro -> members[1] viene eliminato e viene approvato members[2].
    gate.complete(Unit)
    testScope.runCurrent()
    settle(200L)
    assertThat(controller.ui.value.items.map { it.media }).doesNotContain(members[1])
    val approvedDesc = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    assertThat(approvedDesc).isNotEmpty()

    // Nascondiamo tutti gli elementi rimanenti -> ui.gone = true, FluidStories si smonta subito senza cache residua.
    members.forEach { testRig.lib.hide(it) }
    testScope.runCurrent()
    settle(200L)
    assertThat(controller.ui.value.gone).isTrue()
    assertThat(composeRule.onAllNodesWithTag(FluidStoriesTags.Story).fetchSemanticsNodes()).isEmpty()
  }

  @Test
  fun orologioUnicoESerializzazioneNonSaltanoFotoConFiltroLento500ms() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val testScope = TestScope(StandardTestDispatcher())
    val slowMask = HiddenMask { ids ->
      delay(500L)
      testRig.lib.visibility.hiddenAmong(ids)
    }
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(slowMask),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    controller.setExternalClock(true)
    testScope.advanceTimeBy(600L)
    testScope.runCurrent()
    assertThat((controller.ui.value.state as PlayerState.Playing).index).isEqualTo(0)

    // Con orologio esterno attivo, il controller NON avanza da solo dopo PHOTO_MS * 3 (niente doppio timer!).
    testScope.advanceTimeBy(PlayerTimings.INTRO_MS + PlayerTimings.PHOTO_MS * 3)
    testScope.runCurrent()
    assertThat((controller.ui.value.state as PlayerState.Playing).index).isEqualTo(0)

    // Due chiamate `next()` sovrapposte mentre il filtro impiega 500 ms (> 200 ms) avanzano di UNA sola foto, mai due.
    controller.next()
    testScope.advanceTimeBy(250L)
    testScope.runCurrent()
    controller.next()
    testScope.advanceTimeBy(400L)
    testScope.runCurrent()
    assertThat((controller.ui.value.state as PlayerState.Playing).index).isEqualTo(1)
  }

  @Test
  fun conTalkBackRiproduciNonAlteraStatoAnnunciato() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    shadowOf(manager).setTouchExplorationEnabled(true)
    var playCalls = 0
    val handlers = object : PlayerHandlers by NoPlayerHandlers {
      override fun onPlay() {
        playCalls++
      }
    }
    try {
      showAll(autoAdvance = false) {
        PlayerScreen(scenes.playerTalkBack, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
      }
      settle(100L)
      // Clic sul tasto Pausa/Riproduci nella barra di FluidStories -> deve restare in pausa e non chiamare onPlay().
      composeRule.onNodeWithTag(FluidStoriesTags.Pause).performClick()
      settle(150L)
      val stateAfterButton = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.StateDescription)
      assertThat(stateAfterButton).isEqualTo("Pausa")
      assertThat(playCalls).isEqualTo(0)

      // Anche l'azione accessibilità Riproduci/Pausa sul nodo Story mantiene lo stato annunciato in pausa.
      val pauseAction = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
        .config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == "Riproduci" || it.label == "Pausa" }
      checkNotNull(pauseAction).action()
      settle(150L)
      val stateAfterAction = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.StateDescription)
      assertThat(stateAfterAction).isEqualTo("Pausa")
      assertThat(playCalls).isEqualTo(0)
    } finally {
      shadowOf(manager).setTouchExplorationEnabled(false)
    }
  }

  @Test
  fun advanceRicontrollaOltreITreElementiEFallisceChiusoSuTimeout() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val members = runBlocking { testRig.members(memoryId) }
    val reemit = MutableStateFlow(0)
    val memories = object : Memories by testRig.memories {
      override fun memory(id: MemoryId): Flow<MemoryView?> = combine(testRig.memories.memory(id), reemit) { view, _ -> view }
    }
    var hideFirstFour = false
    var hangFilter = false
    val testScope = TestScope(StandardTestDispatcher())
    val mask = HiddenMask { ids ->
      if (hangFilter) {
        delay(PlayerTimings.MASK_WAIT_MS * 3)
        emptySet()
      } else if (hideFirstFour) {
        ids.filter { it in members.subList(1, 5) }.toSet()
      } else {
        testRig.lib.visibility.hiddenAmong(ids)
      }
    }
    val controller = PlayerController(
      memoryId,
      memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(mask),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    controller.setExternalClock(true)
    testScope.runCurrent()

    // Nascondiamo 4 elementi consecutivi (1..4): anche il 4o elemento (oltre il primo lotto da 3) viene ricontrollato
    // dal filtro e saltato -> il primo elemento approvato diventa members[5].
    hideFirstFour = true
    controller.next()
    testScope.runCurrent()
    val playing = controller.ui.value.state as PlayerState.Playing
    assertThat(playing.item.media).isEqualTo(members[5])
    assertThat(controller.ui.value.items.map { it.media }).doesNotContain(members[4])

    // Timeout del filtro -> fallisce chiuso verso Ended troncando i rimanenti (solo members[0] e members[5]).
    hangFilter = true
    controller.next()
    testScope.advanceTimeBy(PlayerTimings.MASK_WAIT_MS + 100L)
    testScope.runCurrent()
    val endedAfterTimeout = controller.ui.value.state as PlayerState.Ended
    assertThat(endedAfterTimeout.count).isEqualTo(2)
    assertThat(controller.ui.value.items.map { it.media }).containsExactly(members[0], members[5]).inOrder()

    // Anche se il filtro torna a rispondere e il ricordo riemette la vista completa, NON ripopola gli elementi
    // troncati né nella carta finale né premendo «Rivedi».
    hangFilter = false
    reemit.value = 1
    testScope.runCurrent()
    val endedAfterReemit = controller.ui.value.state as PlayerState.Ended
    assertThat(endedAfterReemit.count).isEqualTo(2)
    assertThat(controller.ui.value.items.map { it.media }).containsExactly(members[0], members[5]).inOrder()

    controller.restart()
    testScope.runCurrent()
    assertThat(controller.ui.value.items.map { it.media }).containsExactly(members[0], members[5]).inOrder()
    assertThat((controller.ui.value.state as PlayerState.Playing).item.media).isEqualTo(members[0])

    // Se anche tutte le foto approvate rimaste (members[0], members[5]) vengono nascoste -> `gone = true` permanente:
    // una successiva emissione con 3+ foto visibili (i vecchi elementi troncati) NON deve mai far ripartire `begin(shown)`.
    hideFirstFour = false
    testRig.lib.hide(members[0])
    testRig.lib.hide(members[5])
    reemit.value = 2
    testScope.runCurrent()
    assertThat(controller.ui.value.gone).isTrue()
    assertThat(controller.ui.value.items).isEmpty()

    reemit.value = 3
    testScope.runCurrent()
    assertThat(controller.ui.value.gone).isTrue()
    assertThat(controller.ui.value.items).isEmpty()
    assertThat(controller.ui.value.state).isNull()
  }

  @Test
  fun inPausaToccoDestroEPulsantePrecedenteInBassoRiallineaFluidStories() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val members = runBlocking { testRig.members(memoryId) }
    var slowNext = false
    val testScope = TestScope(StandardTestDispatcher())
    val mask = HiddenMask { ids ->
      if (slowNext) delay(500L)
      testRig.lib.visibility.hiddenAmong(ids)
    }
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(mask),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()

    val handlers = object : PlayerHandlers {
      override fun onTap() = controller.tap()
      override fun onPlay() = controller.resume()
      override fun onPause() = controller.pause()
      override fun onNext() = controller.next()
      override fun onPrevious() = controller.previous()
      override fun onRestart() = controller.restart()
      override fun onHeldChanged(held: Boolean) = controller.setHeld(held)
      override fun onExternalClock(enabled: Boolean) = controller.setExternalClock(enabled)
      override fun onExit() = controller.exit()
    }

    showAll(autoAdvance = false) {
      val ui by controller.ui.collectAsState()
      PlayerScreen(ui, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
    }

    // Avanziamo alla foto 2 (indice 1) e mettiamo in pausa così compaiono i pulsanti in basso («Foto precedente»).
    controller.next()
    controller.pause()
    testScope.runCurrent()
    settle(150L)
    assertThat((controller.ui.value.state as PlayerState.Paused).item.media).isEqualTo(members[1])
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("2 di 9")

    // Tocco sul lato destro di FluidStories mentre il filtro finale impiega 500 ms -> FluidStories passa alla slide 3 (vuota).
    slowNext = true
    composeRule.onNodeWithTag(FluidStoriesTags.Story).performTouchInput {
      click(Offset(width * 0.85f, height * 0.35f))
    }
    settle(100L)
    testScope.advanceTimeBy(200L)
    testScope.runCurrent()
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("3 di 9")

    // Tocco sul pulsante «Foto precedente» in basso (che chiama direttamente `handlers.onPrevious()`):
    // annulla il filtro pendente e RIALLINEA FluidStories alla foto 2 (`2 di 9`, approvata e descritta), mai bloccato su 3 di 9 vuota!
    composeRule.onNodeWithContentDescription("Foto precedente").performClick()
    testScope.runCurrent()
    settle(150L)
    testScope.advanceTimeBy(600L)
    testScope.runCurrent()
    settle(150L)

    assertThat((controller.ui.value.state as PlayerState.Paused).item.media).isEqualTo(members[1])
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("2 di 9")
    val descAfterBack = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    assertThat(descAfterBack).isNotEmpty()
  }

  @Test
  fun precedenteDuranteFiltroLento500msInFluidStoriesTornaAllaFotoDiPartenza() {
    val testRig = MemoriesRig()
    runBlocking { testRig.refresh() }
    val memoryId = testRig.card(MemoryKind.ON_THIS_DAY, 1).id
    val members = runBlocking { testRig.members(memoryId) }
    var slowNext = false
    val testScope = TestScope(StandardTestDispatcher())
    val mask = HiddenMask { ids ->
      if (slowNext) delay(500L)
      testRig.lib.visibility.hiddenAmong(ids)
    }
    val controller = PlayerController(
      memoryId,
      testRig.memories,
      MemoryNames(testRig.people, NoMemoryPlaceNames),
      FinalFilter(mask),
      FakeMemoryClips(),
      RecordingPlayerImages(),
      InMemoryMusicSettings(MusicChoice.None),
      FakeMusicLibrary(),
      FakeMusicPlayback(),
      testScope.backgroundScope,
      PlayerEnvironment(),
    )
    testScope.runCurrent()

    val handlers = object : PlayerHandlers {
      override fun onTap() = controller.tap()
      override fun onPlay() = controller.resume()
      override fun onPause() = controller.pause()
      override fun onNext() = controller.next()
      override fun onPrevious() = controller.previous()
      override fun onRestart() = controller.restart()
      override fun onHeldChanged(held: Boolean) = controller.setHeld(held)
      override fun onExternalClock(enabled: Boolean) = controller.setExternalClock(enabled)
      override fun onExit() = controller.exit()
    }

    showAll(autoAdvance = false) {
      val ui by controller.ui.collectAsState()
      PlayerScreen(ui, images.thumbnails, NoPlayerImages, NoPlayerClipSurface, handlers)
    }

    // Portiamoci alla foto 2 (indice 1) così «Precedente» avrebbe un elemento prima (indice 0).
    controller.next()
    testScope.runCurrent()
    settle(150L)
    assertThat((controller.ui.value.state as PlayerState.Playing).item.media).isEqualTo(members[1])
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("2 di 9")

    // Avviamo «Foto successiva» da FluidStories con filtro lento 500 ms.
    slowNext = true
    val nextAction = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsActions.CustomActions)?.first { it.label == "Foto successiva" }
    checkNotNull(nextAction).action()
    settle(100L)
    testScope.advanceTimeBy(200L)
    testScope.runCurrent()

    // Mentre il filtro è ancora in sospeso, premiamo «Foto precedente» su FluidStories:
    // annulla l'avanzamento pendente e resta alla foto 2 (indice 1), senza arretrare alla foto 1 (indice 0)!
    val prevAction = composeRule.onNodeWithTag(FluidStoriesTags.Story).fetchSemanticsNode()
      .config.getOrNull(SemanticsActions.CustomActions)?.first { it.label == "Foto precedente" }
    checkNotNull(prevAction).action()
    settle(100L)
    testScope.advanceTimeBy(600L)
    testScope.runCurrent()
    settle(150L)
    assertThat((controller.ui.value.state as PlayerState.Playing).item.media).isEqualTo(members[1])
    composeRule.onNodeWithTag(FluidStoriesTags.Progress).assertContentDescriptionContains("2 di 9")
  }
}
