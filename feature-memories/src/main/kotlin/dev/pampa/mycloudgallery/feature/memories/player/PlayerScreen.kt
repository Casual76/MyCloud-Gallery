package dev.pampa.mycloudgallery.feature.memories.player

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidIcon
import dev.antigravity.fluidengine.ui.fluid.FluidPressGrip
import dev.antigravity.fluidengine.ui.fluid.FluidStories
import dev.antigravity.fluidengine.ui.fluid.FluidStoriesLabels
import dev.antigravity.fluidengine.ui.fluid.FluidStory
import dev.antigravity.fluidengine.ui.fluid.icons.ChevronLeft
import dev.antigravity.fluidengine.ui.fluid.icons.ChevronRight
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Pause
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow
import dev.antigravity.fluidengine.ui.fluid.rememberFluidStoriesState
import dev.antigravity.fluidengine.ui.theme.FluidInlineMessage
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIcons
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.memories.R
import dev.pampa.mycloudgallery.feature.memories.contract.MemoriesThumbnails
import dev.pampa.mycloudgallery.feature.memories.contract.MemoryHeader
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerClipSurface
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerImages
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerIntro
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerState
import dev.pampa.mycloudgallery.feature.memories.contract.PlayerUi
import dev.pampa.mycloudgallery.feature.memories.page.cellDescription
import dev.pampa.mycloudgallery.feature.memories.ui.MemoriesDimens
import dev.pampa.mycloudgallery.feature.memories.ui.MemoriesHost
import dev.pampa.mycloudgallery.feature.memories.ui.MemoriesText
import kotlinx.coroutines.flow.distinctUntilChanged

// LA PRESENTAZIONE (`MemoryPlayer`; Fase 9, P9 -> Fluid Engine 4.0 R35 `FluidStories`, F8.99): schermo intero, scuro, sopra tutto nel portale
// `FluidGlassModalHost` (`MemoriesHost`). `PlayerController` resta l'unica fonte di verita' per il filtro finale dei Nascosti (D31/E-H8),
// il focus audio, la musica, TalkBack e la carta finale (`EndCard`). `FluidStories` fornisce barre di avanzamento segmentate, gesti di storia
// (tocco lati, pressione lunga con barre nascoste, trascinamento giu' con elastico, Indietro), azioni TalkBack e barre di sistema coerenti.

/** Cosa la presentazione chiede fuori da se': ognuna passa dal controllore. */
internal interface PlayerHandlers {
  fun onTap()

  fun onPlay()

  fun onPause()

  fun onNext()

  fun onPrevious()

  fun onRestart()

  fun onExit()

  /** Il dito tenuto fermo su `FluidStories`: ferma l'avanzamento senza fermare la musica. */
  fun onHeldChanged(held: Boolean) = Unit

  /** Collega/scollega l'orologio unico di `FluidStories` sul controllore (evita doppi timer e rispetta «Tempo per agire»). */
  fun onExternalClock(enabled: Boolean) = Unit
}

@Composable
internal fun PlayerScreen(
  ui: PlayerUi,
  thumbnails: MemoriesThumbnails,
  images: PlayerImages,
  clips: PlayerClipSurface,
  handlers: PlayerHandlers,
  modifier: Modifier = Modifier,
) {
  // Un host dei modali c'e' sempre (la radice di `:app`, o il ripiego di `MemoriesHost` nei test e nelle anteprime).
  MemoriesHost {
    // La presentazione e' sempre scura (§2.4): un tema scuro dedicato, qualunque sia il tema dell'app.
    PlayerTheme {
      val state = ui.state
      val snapshot = ui.snapshot
      val darkGround = MaterialTheme.colorScheme.background
      val darkAccent = MaterialTheme.colorScheme.primary
      val darkInk = MaterialTheme.colorScheme.onBackground

      val storiesVisible = !ui.gone &&
        snapshot != null &&
        (state is PlayerState.Playing || state is PlayerState.Paused) &&
        ui.items.isNotEmpty()

      Box(modifier = modifier.fillMaxSize().background(darkGround)) {
        when {
          ui.gone -> Gone(handlers)
          state == null || snapshot == null || ui.items.isEmpty() -> Loading()
          state is PlayerState.Ended -> EndCard(ui, state, snapshot, thumbnails, handlers)
          else -> Unit
        }
      }

      // Orologio unico: mentre `PlayerScreen` è montato, `FluidStories` guida i tempi delle slide (compreso «Tempo per agire»).
      DisposableEffect(handlers) {
        handlers.onExternalClock(true)
        onDispose { handlers.onExternalClock(false) }
      }

      val memoryId = ui.header?.id
      val activeItem = state?.itemOrNull()
      val activeMedia = activeItem?.media
      val currentMediaIds = remember(ui.items) { ui.items.mapTo(HashSet(ui.items.size)) { it.media } }
      val vettedStore = remember(memoryId) { LinkedHashSet<MediaId>() }
      // D31 / E-H8: una foto futura non ancora approvata da `PlayerController` (`FinalFilter.hiddenAmong`) non espone
      // mai né la sua immagine né la sua descrizione TalkBack prima che il controllore la pubblichi come elemento corrente;
      // se il ricordo sparisce (`ui.gone`) o esce dalla riproduzione, svuotiamo subito lo stato autorizzato.
      val vettedIds = remember(memoryId, storiesVisible, ui.gone, activeMedia, currentMediaIds) {
        if (!storiesVisible || ui.gone) {
          vettedStore.clear()
          emptySet()
        } else {
          vettedStore.retainAll(currentMediaIds)
          if (activeMedia != null) vettedStore.add(activeMedia)
          vettedStore.toSet()
        }
      }
      val introLatch = remember(memoryId) { IntroLatch() }
      if (ui.intro != null) introLatch.seen = true

      val context = LocalContext.current
      val resources = context.resources
      val accessibility = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
      var systemTalkBack by remember(accessibility) { mutableStateOf(accessibility?.isTouchExplorationEnabled == true) }
      DisposableEffect(accessibility) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { systemTalkBack = it }
        accessibility?.addTouchExplorationStateChangeListener(listener)
        systemTalkBack = accessibility?.isTouchExplorationEnabled == true
        onDispose { accessibility?.removeTouchExplorationStateChangeListener(listener) }
      }

      val controllerIndex = state?.indexOrNull()?.coerceIn(0, (ui.items.size - 1).coerceAtLeast(0)) ?: 0
      val isPlaying = state is PlayerState.Playing
      val isTalkBack = state?.talkBack == true
      val talkBackActive = isTalkBack || systemTalkBack
      val controllerPaused = state is PlayerState.Paused || talkBackActive
      val isReducedMotion = state?.reducedMotion == true

      val memoryTitle = remember(resources, ui.header) {
        ui.header?.let { header ->
          MemoriesText.title(resources, header.kind, header.title, header.personName, header.placeNames)
        }
      }
      val labels = remember(resources) {
        FluidStoriesLabels(
          next = resources.getString(R.string.memorie_player_next),
          previous = resources.getString(R.string.memorie_player_previous),
          pause = resources.getString(R.string.memorie_player_pause),
          resume = resources.getString(R.string.memorie_player_play),
          close = resources.getString(R.string.memorie_player_close_short),
          paused = resources.getString(R.string.memorie_player_pause),
          position = { n, total -> resources.getString(R.string.memorie_player_position, n, total) },
        )
      }

      val showFooter = ui.musicMissing || ui.intro != null || (ui.controls && !systemTalkBack)
      // Wave A4: le storie si rifanno solo quando cambia cio' che le fa (elementi, approvate, descrizioni, durate, colori): non a ogni `PlayerUi` nuovo
      // (indice, pausa, controlli). Cio' che cambia mentre si guarda (in riproduzione, l'introduzione, i controlli) si legge dentro le storie, dallo stato.
      val playingNow by rememberUpdatedState(isPlaying)
      val introNow by rememberUpdatedState(ui.intro)
      val reducedNow by rememberUpdatedState(isReducedMotion)
      val uiNow by rememberUpdatedState(ui)
      val talkBackNow by rememberUpdatedState(isTalkBack)
      val introSeen = introLatch.seen
      val header = ui.header
      val activeStories = remember(
        storiesVisible, snapshot, ui.items, vettedIds, resources, isTalkBack, introSeen, header, darkGround, darkAccent, darkInk, showFooter, thumbnails, images, clips,
        handlers,
      ) {
        activeStoriesOf(storiesVisible, snapshot) { snap ->
          val count = ui.items.size
          ui.items.mapIndexed { i, item ->
            val isVetted = item.media in vettedIds
            val at = snap.indexOf(item.media)
            val baseDescription = if (isVetted) describe(resources, header, snap, at) else ""
            val position = resources.getString(R.string.memorie_player_position, i + 1, count)
            val spoken = when {
              !isVetted -> ""
              isTalkBack -> "$baseDescription. $position"
              else -> baseDescription
            }
            val introExtra = if (i == 0 && introSeen) PlayerTimings.INTRO_MS else 0L
            // Orologio unico in `FluidStories` (onora «Tempo per agire», pausa, dito tenuto fermo, trascinamento e TalkBack).
            val storyDuration = durationOf(item) + introExtra
            FluidStory(
              key = item.media.value,
              description = spoken,
              durationMillis = storyDuration,
              ground = darkGround,
              accent = darkAccent,
              ink = darkInk,
              background = {
                PlayerTheme {
                  Box(Modifier.fillMaxSize()) {
                    if (isVetted) {
                      PlayerStage(
                        snapshot = snap,
                        item = item,
                        index = i,
                        moving = isCurrent && playingNow && introNow == null,
                        reducedMotion = reducedNow,
                        durationMs = durationOf(item),
                        thumbnails = thumbnails,
                        images = images,
                        clips = clips,
                        modifier = Modifier.fillMaxSize(),
                      )
                    }
                    TopScrim(modifier = Modifier.align(Alignment.TopCenter))
                  }
                }
              },
              footer = if (showFooter) {
                {
                  PlayerTheme {
                    StoryFooter(
                      ui = uiNow,
                      playing = playingNow,
                      talkBack = talkBackNow,
                      systemTalkBack = systemTalkBack,
                      handlers = handlers,
                    )
                  }
                }
              } else {
                null
              },
              content = {},
            )
          }
        }
      }

      val storiesState = rememberFluidStoriesState(initialIndex = controllerIndex)
      val bridge = remember {
        StoriesBridge(
          syncedIndex = controllerIndex,
          syncedPaused = controllerPaused,
          syncedHeld = false,
          ready = false,
        )
      }
      val currentHandlers by rememberUpdatedState(handlers)
      val currentTalkBack by rememberUpdatedState(talkBackActive)
      val fallbackPaneTitle = stringResource(R.string.memorie_player_loading)

      FluidStories(
        visible = storiesVisible,
        stories = activeStories,
        // R36 (MG-06): la chiusura e la fine sono due cose. «Chiudi» (e Indietro) esce; la fine dell'ultima foto, anche con un tocco a destra o con
        // «Foto successiva» di TalkBack, arriva una volta sola su `onFinished` e apre sempre la scheda finale (`EndCard`).
        onDismissRequest = { currentHandlers.onExit() },
        state = storiesState,
        title = if (ui.intro == null) memoryTitle else null,
        paneTitle = memoryTitle ?: fallbackPaneTitle,
        onFinished = { currentHandlers.onNext() },
        labels = labels,
      )

      // 1. Controllore -> FluidStories: mantiene l'indice e la pausa allineati senza generare echi verso il controllore.
      // `ui.navigationRevision` garantisce il riallineamento anche quando `previous()` annulla un avanzamento in corso
      // lasciando invariato `controllerIndex` (es. tocco sul lato destro in pausa seguito dal tasto «Precedente» in basso).
      LaunchedEffect(storiesVisible, controllerIndex, controllerPaused, activeStories.size, ui.navigationRevision) {
        if (!storiesVisible) {
          bridge.ready = false
          if (bridge.syncedHeld) {
            bridge.syncedHeld = false
            currentHandlers.onHeldChanged(false)
          }
          return@LaunchedEffect
        }
        bridge.syncedIndex = controllerIndex
        bridge.syncedPaused = controllerPaused
        if (storiesState.index != controllerIndex) storiesState.goTo(controllerIndex)
        if (controllerPaused && !storiesState.paused) storiesState.pause()
        else if (!controllerPaused && storiesState.paused) storiesState.resume()
        bridge.ready = true
      }

      // 2. FluidStories -> Controllore: gesti di storia (tocco lati, pausa/riprendi, dito tenuto fermo, azioni TalkBack).
      LaunchedEffect(storiesState, storiesVisible) {
        if (!storiesVisible) return@LaunchedEffect
        snapshotFlow { StoriesSignal(storiesState.index, storiesState.paused, storiesState.held) }
          .distinctUntilChanged()
          .collect { signal ->
            if (!bridge.ready) return@collect
            if (signal.index != bridge.syncedIndex) {
              val previous = bridge.syncedIndex
              bridge.syncedIndex = signal.index
              if (signal.index > previous) currentHandlers.onNext() else currentHandlers.onPrevious()
            }
            if (signal.paused != bridge.syncedPaused) {
              if (currentTalkBack && !signal.paused) {
                // Con TalkBack l'avanzamento è solo manuale. Da R36 (MG-06) `FluidStories` non offre più Pausa/Riproduci con TalkBack: questa
                // difesa resta per una ripresa arrivata da un'altra strada, cosi' lo stato annunciato resta coerente.
                storiesState.pause()
                bridge.syncedPaused = true
              } else {
                bridge.syncedPaused = signal.paused
                if (signal.paused) currentHandlers.onPause() else currentHandlers.onPlay()
              }
            }
            if (signal.held != bridge.syncedHeld) {
              bridge.syncedHeld = signal.held
              currentHandlers.onHeldChanged(signal.held)
            }
          }
      }
    }
  }
}

private class IntroLatch(var seen: Boolean = false)

private class StoriesBridge(
  var syncedIndex: Int,
  var syncedPaused: Boolean,
  var syncedHeld: Boolean,
  var ready: Boolean,
)

private data class StoriesSignal(val index: Int, val paused: Boolean, val held: Boolean)

@Composable
private fun TopScrim(modifier: Modifier = Modifier) {
  val scrim = MaterialTheme.colorScheme.scrim
  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(MemoriesDimens.PlayerTopScrim)
      .background(Brush.verticalGradient(listOf(scrim.copy(alpha = VEIL_ALPHA), scrim.copy(alpha = 0f)))),
  )
}

@Composable
private fun StoryFooter(
  ui: PlayerUi,
  playing: Boolean,
  talkBack: Boolean,
  systemTalkBack: Boolean,
  handlers: PlayerHandlers,
) {
  val scrim = MaterialTheme.colorScheme.scrim
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .background(Brush.verticalGradient(listOf(scrim.copy(alpha = 0f), scrim.copy(alpha = VEIL_ALPHA))))
      .padding(MemoriesDimens.PlayerInset),
    verticalArrangement = Arrangement.spacedBy(MemoriesDimens.TightGap),
  ) {
    if (ui.musicMissing) {
      FluidInlineMessage(
        message = stringResource(R.string.memorie_player_music_missing),
        tone = FluidTone.Warning,
        title = stringResource(R.string.memorie_message_title),
      )
    }
    ui.intro?.let { intro -> Intro(intro, talkBack = talkBack) }
    if (ui.controls && !systemTalkBack) {
      Controls(playing = playing, talkBack = talkBack, handlers = handlers)
    }
  }
}

@Composable
private fun Loading() {
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(
      text = stringResource(R.string.memorie_player_loading),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun Gone(handlers: PlayerHandlers) {
  // Giro 1 (CU-23): la forma unica degli stati vuoti, al centro: la figura, il titolo e il tasto per tornare.
  GalleryFigureState(
    icon = GalleryIcons.Memories.icon,
    title = stringResource(R.string.memorie_gone_title),
    modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(MemoriesDimens.PlayerInset),
  ) {
    FluidButton(
      text = stringResource(R.string.memorie_back_to_memories),
      onClick = handlers::onExit,
      style = FluidButtonStyle.Tinted,
      size = FluidButtonSize.Large,
      fillWidth = true,
    )
  }
}

/**
 * La frase di TalkBack per una foto: "Foto del 12 marzo 2025, Oslo", e "con Anna" solo dentro l'app (§2.4). Mai il nome del file. Wave A4: prende la sola
 * intestazione (l'unica parte di `PlayerUi` che la frase usa), cosi' le storie non dipendono da tutto `PlayerUi`.
 */
internal fun describe(resources: android.content.res.Resources, header: MemoryHeader?, snapshot: TimelineSnapshot, at: Int): String {
  val base = if (at >= 0) cellDescription(resources, snapshot, at) else resources.getString(R.string.memorie_cell_undated)
  // Con il descrittore legato da :app il luogo c'e' gia' nella frase: non si dice due volte.
  val withPlace = header?.placeNames?.firstOrNull()?.let { if (base.contains(it)) base else "$base, $it" } ?: base
  return header?.personName?.let { resources.getString(R.string.memorie_player_photo_with, withPlace, it) } ?: withPlace
}

/**
 * Wave A4: le storie della presentazione, o nessuna (D31 / E-H8: nessun contenuto vecchio tenuto durante l'uscita o quando il ricordo diventa `gone`) se non
 * si vedono o manca l'istantanea.
 */
private inline fun activeStoriesOf(visible: Boolean, snapshot: TimelineSnapshot?, build: (TimelineSnapshot) -> List<FluidStory>): List<FluidStory> =
  if (visible && snapshot != null) build(snapshot) else emptyList()

/**
 * In basso (dentro `FluidStory.footer`, raggiungibile da TalkBack): "Pausa" o "Riproduci" a tutta larghezza e, sotto,
 * "Foto precedente" e "Foto successiva" una accanto all'altra. Con TalkBack niente "Riproduci": non parte niente da solo.
 * Tutti i pulsanti cedono il dito (`FluidPressGrip.YieldsToScroll`) sopra i gesti della storia.
 */
@Composable
private fun Controls(playing: Boolean, talkBack: Boolean, handlers: PlayerHandlers) {
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MemoriesDimens.TightGap)) {
    if (!talkBack) {
      FluidButton(
        text = stringResource(if (playing) R.string.memorie_player_pause else R.string.memorie_player_play),
        onClick = if (playing) handlers::onPause else handlers::onPlay,
        size = FluidButtonSize.Large,
        fillWidth = true,
        grip = FluidPressGrip.YieldsToScroll,
        leading = { FluidIcon(imageVector = if (playing) FluidIcons.Pause else FluidIcons.PlayArrow, contentDescription = null) },
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MemoriesDimens.TightGap)) {
      // Il testo e' corto (un bottone da 54 dp non regge due righe a testo grande); per TalkBack la frase intera.
      val previous = stringResource(R.string.memorie_player_previous)
      val next = stringResource(R.string.memorie_player_next)
      FluidButton(
        text = stringResource(R.string.memorie_player_back),
        onClick = handlers::onPrevious,
        style = FluidButtonStyle.Tinted,
        size = FluidButtonSize.Large,
        grip = FluidPressGrip.YieldsToScroll,
        modifier = Modifier.weight(1f).semantics { contentDescription = previous },
        leading = { FluidIcon(imageVector = FluidIcons.ChevronLeft, contentDescription = null) },
      )
      FluidButton(
        text = stringResource(R.string.memorie_player_forward),
        onClick = handlers::onNext,
        style = FluidButtonStyle.Tinted,
        size = FluidButtonSize.Large,
        grip = FluidPressGrip.YieldsToScroll,
        modifier = Modifier.weight(1f).semantics { contentDescription = next },
        leading = { FluidIcon(imageVector = FluidIcons.ChevronRight, contentDescription = null) },
      )
    }
  }
}

/** Il titolo sopra la copertina per i primi 2 secondi (§2.4), su un velo per la leggibilita'. Con TalkBack resta finche' l'utente non va avanti. */
@Composable
private fun Intro(intro: PlayerIntro, talkBack: Boolean, modifier: Modifier = Modifier) {
  val resources = LocalContext.current.resources
  val header = intro.header
  val title = MemoriesText.title(resources, header.kind, header.title, header.personName, header.placeNames)
  val subtitle = MemoriesText.subtitle(resources, header.title, header.placeNames)
  Column(
    modifier = modifier
      .fillMaxWidth()
      .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(MemoriesDimens.TightGap),
  ) {
    Text(text = title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (talkBack) {
      Text(
        text = stringResource(R.string.memorie_player_intro_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private const val VEIL_ALPHA: Float = 0.72f

/** Nessuna azione: per le anteprime e gli screenshot. */
internal object NoPlayerHandlers : PlayerHandlers {
  override fun onTap() = Unit

  override fun onPlay() = Unit

  override fun onPause() = Unit

  override fun onNext() = Unit

  override fun onPrevious() = Unit

  override fun onRestart() = Unit

  override fun onExit() = Unit
}
