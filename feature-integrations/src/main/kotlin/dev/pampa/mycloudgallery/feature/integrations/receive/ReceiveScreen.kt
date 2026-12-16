package dev.pampa.mycloudgallery.feature.integrations.receive

import android.text.format.Formatter
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.sharein.FluidShareInTags
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidAmbientCanvas
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.GlassRole
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.antigravity.fluidengine.ui.fluid.fluidGlassPanel
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.icons.ArrowBack
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.Error
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.Lock
import dev.antigravity.fluidengine.ui.fluid.icons.Person
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoAlbum
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.pampa.mycloudgallery.core.backup.contract.DestinationArea
import dev.pampa.mycloudgallery.core.backup.contract.IncomingLimits
import dev.pampa.mycloudgallery.core.backup.contract.IncomingReject
import dev.pampa.mycloudgallery.core.designsystem.a11y.LocalGalleryAccessibility
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeIconButton
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTile
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTileDefaults
import dev.pampa.mycloudgallery.core.designsystem.icons.AddPhotoAlternate
import dev.pampa.mycloudgallery.core.designsystem.icons.HourglassTop
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustration
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import dev.pampa.mycloudgallery.feature.integrations.R
import dev.pampa.mycloudgallery.feature.integrations.picker.UnlockFailure
import kotlinx.coroutines.launch

// Fase 5B (P11, docs/fase5-progetto.md §1.5 `IncomingState`, §2.7, D24, D30; E-X2, E-X7, E-X8, E-S11): la schermata di "Salva sul NAS".
//
// Wave B (Fluid Engine 4.0 R38, E-112/M-149): la schermata e' il foglio di ricezione dell'engine (`FluidShareInSheet`) nel suo vocabolario: il velo
// sopra il fondale, il foglio di vetro modale dal basso con gli angoli continui del foglio, la maniglia (trascinarla giu' annulla, come il tasto), la
// riga del titolo e le etichette di prova dell'engine (`FluidShareInTags`). Il componente dell'engine non si usa cosi' com'e': legge l'intent e copia i
// file da se' (SEC-33 qui passa da `IncomingStager` e dal cancello dell'app, AppLock compreso) e mostra i nomi dei file (E-X7 lo vieta). Il contenuto
// resta lo stesso: la riga in alto, il corpo e la barra in basso sono in colonna dentro il foglio, non sopra (nessun controllo ne copre un altro).
// Con «Nero assoluto» o con le superfici piene dell'accessibilita' il foglio e' opaco e senza fondale (il nero resta nero, il testo non perde contrasto).
//
// **Con l'app bloccata non c'e' niente da vedere** (E-X7): lo stato LOCKED mostra solo lo sblocco. La schermata non mostra mai il nome di un file:
// numeri, tipi e la cartella scelta. L'avviso dell'area comune ("Lo vedranno tutti i familiari") sta sopra il bottone, mai nascosto.

private object ReceiveDimens {
  val MessageMaxWidth = 420.dp
  val Padding = 16.dp
  val NoticeRadius = FluidRadius.Card

  // Il foglio (le misure di `FluidShareInSheet`): largo al massimo come quello dell'engine, staccato dall'alto quanto basta a vedere il velo.
  val SheetMaxWidth = 640.dp
  val SheetTopGap = 24.dp
  val GrabberTop = 6.dp
  val GrabberWidth = 36.dp
  val GrabberHeight = 5.dp
  val GrabberRadius = 3.dp
  val GrabberZone = 20.dp
  val DismissDistance = 110.dp
  val DismissVelocity = 900.dp
}

/** I pesi del foglio, gli stessi dei fogli dell'engine: il velo (23%, 31% sullo scuro), il riempimento sotto il vetro, la maniglia. */
private object ReceiveSheetLook {
  const val ScrimLight = 0.23f
  const val ScrimDark = 0.31f
  const val FrostedFill = 0.62f
  const val GrabberAlpha = 0.22f
}

/** Le azioni della schermata. */
class ReceiveActions(
  val onSelect: (DestinationChoice) -> Unit = {},
  val onOpen: (DestinationChoice) -> Unit = {},
  val onUp: () -> Unit = {},
  val onSave: () -> Unit = {},
  val onCancel: () -> Unit = {},
  val onClose: () -> Unit = {},
  val onRetry: () -> Unit = {},
  val onUnlock: () -> Unit = {},
  /** Fase 7 (P10, D35): "Aggiungi ad album" e la scelta dell'album. */
  val onPickAlbum: () -> Unit = {},
  val onSelectAlbum: (IncomingAlbumChoice) -> Unit = {},
  val onSaveToAlbum: () -> Unit = {},
  val onBackFromAlbums: () -> Unit = {},
  /** AA-2: «Nuovo album» dalla scelta dell'album. */
  val onCreateAlbum: (String) -> Unit = {},
  /** Fase 3: riprova la lettura dei file temporaneamente illeggibili finché il permesso è vivo. */
  val onRetryStaging: () -> Unit = {},
  /** Fase 3 (F8.154): recupera le copie interrotte da una sessione precedente (`copiesToReview`). */
  val onRecoverReviewCopies: () -> Unit = {},
  /** Fase 3 (F8.154): scarta le copie interrotte da una sessione precedente. */
  val onDiscardReviewCopies: () -> Unit = {},
)

@Composable
internal fun ReceiveScreen(ui: ReceiveUi, actions: ReceiveActions, modifier: Modifier = Modifier) {
  val dismiss = if (ui.screen == ReceiveScreenState.DONE) actions.onClose else actions.onCancel
  ReceiveSheet(
    title = stringResource(R.string.integrations_receive_title),
    tone = if (ui.screen == ReceiveScreenState.FAILED) FluidHeroTone.Alert else FluidHeroTone.Primary,
    // Mentre salva il foglio non si trascina via (come quello dell'engine): resta il tasto, che fa quello che ha sempre fatto.
    draggable = ui.screen != ReceiveScreenState.SAVING,
    onDismiss = dismiss,
    modifier = modifier,
    header = { ReceiveTopBar(onCancel = dismiss) },
  ) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when (ui.screen) {
        ReceiveScreenState.CHECKING -> Unit
        ReceiveScreenState.LOCKED -> ReceiveMessage(
          icon = FluidIcons.Lock,
          tone = GalleryIllustrationTone.Brand,
          title = stringResource(R.string.integrations_receive_locked_title),
          detail = stringResource(R.string.integrations_receive_locked_detail),
          action = stringResource(R.string.integrations_receive_unlock),
          onAction = actions.onUnlock,
          loading = ui.unlocking,
          footnote = unlockFootnote(ui),
        )
        ReceiveScreenState.NOT_READY -> ReceiveMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_receive_not_ready_title),
          detail = stringResource(R.string.integrations_receive_not_ready_detail),
          action = stringResource(R.string.integrations_receive_close),
          onAction = actions.onCancel,
        )
        ReceiveScreenState.STAGING -> ReceiveBusy(R.string.integrations_receive_staging_title, R.string.integrations_receive_staging_detail)
        ReceiveScreenState.SAVING -> ReceiveBusy(R.string.integrations_receive_saving_title, R.string.integrations_receive_saving_detail)
        ReceiveScreenState.READY -> ReceiveReady(ui, actions)
        ReceiveScreenState.TEST_ONLY -> ReceiveMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_receive_trial_title),
          detail = stringResource(R.string.integrations_receive_trial_detail),
          action = stringResource(R.string.integrations_receive_close),
          onAction = actions.onCancel,
        )
        ReceiveScreenState.STOPPED -> ReceiveMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_stopped_title),
          detail = stringResource(R.string.integrations_receive_stopped_detail),
          action = stringResource(R.string.integrations_receive_close),
          onAction = actions.onCancel,
        )
        ReceiveScreenState.READ_ONLY_VERSION -> ReceiveMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_receive_read_only_title),
          detail = stringResource(R.string.integrations_receive_read_only_detail),
          action = stringResource(R.string.integrations_receive_close),
          onAction = actions.onCancel,
        )
        ReceiveScreenState.NOTHING -> Column(modifier = Modifier.fillMaxSize()) {
          if (ui.reviewCopies.isNotEmpty()) {
            ReceiveReviewBanner(
              copies = ui.reviewCopies,
              onRecover = actions.onRecoverReviewCopies,
              onDiscard = actions.onDiscardReviewCopies,
              modifier = Modifier.padding(ReceiveDimens.Padding),
            )
          }
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            ReceiveMessage(
              icon = FluidIcons.PhotoLibrary,
              tone = GalleryIllustrationTone.Caution,
              title = stringResource(R.string.integrations_receive_nothing_title),
              // IN-11: se dei file buoni non hanno una cartella dove andare, lo si dice anche quando altri file sono stati rifiutati.
              detail = stringResource(if (ui.noFolder || ui.rejected.isEmpty()) R.string.integrations_receive_nothing_no_folder else R.string.integrations_receive_nothing_detail),
              action = stringResource(if (ui.canRetryStaging) R.string.integrations_receive_retry_staging else R.string.integrations_receive_close),
              onAction = if (ui.canRetryStaging) actions.onRetryStaging else actions.onCancel,
              footnote = rejectedLines(ui.rejected).takeIf { it.isNotEmpty() }?.joinToString("\n"),
              footnoteIsError = false,
            )
          }
        }
        ReceiveScreenState.DONE -> ReceiveMessage(
          // CU-39 (fase I): i file sono in coda, non ancora sul NAS: la clessidra dell'attesa, non la spunta.
          icon = FluidIcons.HourglassTop,
          tone = GalleryIllustrationTone.Brand,
          title = pluralStringResource(R.plurals.integrations_receive_done_title, ui.queued, ui.queued),
          detail = doneDetail(ui),
          action = stringResource(R.string.integrations_receive_close),
          onAction = actions.onClose,
        )
        ReceiveScreenState.FAILED -> ReceiveMessage(
          icon = FluidIcons.Error,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_receive_failed_title),
          detail = stringResource(failureText(ui.failure)),
          // IN-11: con i file spariti (o il backup in prova) non c'e' da riprovare: il tasto chiude, e lo dice.
          action = stringResource(if (ui.failure == ReceiveFailure.GONE || ui.failure == ReceiveFailure.TEST_ONLY) R.string.integrations_receive_close else R.string.integrations_receive_retry),
          onAction = actions.onRetry,
        )
      }
    }
  }
}

// --- Il foglio --------------------------------------------------------------------------------------------------------------

/**
 * Il foglio di ricezione nel vocabolario di `FluidShareInSheet` (R38, E-112/M-149): il velo sopra il fondale (la sola cosa che il vetro campiona), il
 * foglio di vetro modale dal basso con gli angoli continui di [FluidRadius.Sheet], la maniglia da 36 × 5 dp. Entra salendo (niente col movimento ridotto);
 * trascinato giu' oltre [ReceiveDimens.DismissDistance] (o lanciato) chiama [onDismiss], la stessa cosa del tasto in alto. [header] e' la riga del titolo,
 * dove si afferra; [body] il resto, in colonna.
 */
@Composable
private fun ReceiveSheet(
  title: String,
  tone: FluidHeroTone,
  draggable: Boolean,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  header: @Composable () -> Unit,
  body: @Composable ColumnScope.() -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  // «Nero assoluto»: il fondo e il foglio restano del nero vero dello schermo (niente fondale colorato, niente pellicola del vetro).
  val pureBlack = scheme.background.let { it.alpha == 1f && maxOf(it.red, it.green, it.blue) < PureBlackThreshold }
  val solid = pureBlack || LocalGalleryAccessibility.current.solidSurfaces
  val dark = scheme.surface.luminance() < 0.5f
  val reduced = LocalFluidMotionPolicy.current.reducedMotion
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val appear = remember { Animatable(if (reduced) 1f else 0f) }
  val drag = remember { Animatable(0f) }
  var sheetHeight by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) { if (!reduced) appear.animateTo(1f, FluidMotion.PopoverOpenY) }
  val backdrop = rememberGlassBackdrop()
  val shape = ContinuousCornerShape(topStart = FluidRadius.Sheet, topEnd = FluidRadius.Sheet)

  Box(modifier = modifier.fillMaxSize().background(scheme.background)) {
    // Il fondale e il velo: lo stesso velo dei fogli dell'engine. Non si tocca (nessun controllo sotto il foglio): si chiude dal tasto o dalla maniglia.
    Box(
      Modifier
        .fillMaxSize()
        .testTag(FluidShareInTags.Scrim)
        .glassBackdropSource(backdrop),
    ) {
      if (!solid) FluidAmbientCanvas(FluidAmbient(tone = tone))
      Box(Modifier.fillMaxSize().background(scheme.scrim.copy(alpha = if (dark) ReceiveSheetLook.ScrimDark else ReceiveSheetLook.ScrimLight)))
    }
    Column(
      Modifier
        .align(Alignment.BottomCenter)
        .widthIn(max = ReceiveDimens.SheetMaxWidth)
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(top = ReceiveDimens.SheetTopGap)
        .onSizeChanged { sheetHeight = it.height }
        .graphicsLayer { translationY = (1f - appear.value) * sheetHeight + drag.value }
        .testTag(FluidShareInTags.Sheet)
        .semantics { paneTitle = title }
        .then(
          if (solid) {
            Modifier.background(if (pureBlack) scheme.background else scheme.surface, shape)
          } else {
            Modifier
              .background(scheme.surface.copy(alpha = ReceiveSheetLook.FrostedFill), shape)
              .fluidGlassPanel(backdrop, GlassDefaults.modalTint(), shape, GlassRole.Modal)
          },
        )
        // La barra di navigazione e la tastiera (il nome di un album nuovo) stanno dentro il materiale, sotto i tasti.
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
    ) {
      Column(
        Modifier
          .fillMaxWidth()
          .draggable(
            state = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } },
            orientation = Orientation.Vertical,
            enabled = draggable,
            onDragStopped = { velocity ->
              val far = drag.value > with(density) { ReceiveDimens.DismissDistance.toPx() }
              val fling = velocity > with(density) { ReceiveDimens.DismissVelocity.toPx() }
              if (far || fling) onDismiss()
              // Il foglio torna su in ogni caso: se chi lo ospita non si chiude (uno stato che resta), non resta a meta'.
              drag.animateTo(0f, FluidMotion.SheetSettle)
            },
          ),
      ) {
        // La maniglia: 36 × 5 dp, come i fogli dell'engine. E' un segno, non un controllo (il tasto per chiudere e' nella riga sotto).
        Box(Modifier.fillMaxWidth().height(ReceiveDimens.GrabberZone), contentAlignment = Alignment.TopCenter) {
          Box(
            Modifier
              .padding(top = ReceiveDimens.GrabberTop)
              .size(ReceiveDimens.GrabberWidth, ReceiveDimens.GrabberHeight)
              .clip(ContinuousCornerShape(ReceiveDimens.GrabberRadius))
              .background(scheme.onSurface.copy(alpha = ReceiveSheetLook.GrabberAlpha)),
          )
        }
        header()
      }
      body()
    }
  }
}

/** Sotto questa soglia il fondo del tema e' il nero vero degli schermi OLED («Nero assoluto»): la tavolozza lo mescola all'accento allo 0%. */
private const val PureBlackThreshold = 0.002f

// --- Riga in alto -----------------------------------------------------------------------------------------------------------

@Composable
private fun ReceiveTopBar(onCancel: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GalleryChromeIconButton(
      icon = FluidIcons.Close,
      contentDescription = stringResource(R.string.integrations_receive_cancel),
      onClick = onCancel,
    )
    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics(mergeDescendants = true) { heading() }) {
      Text(
        text = stringResource(R.string.integrations_receive_title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
      )
      Text(
        text = stringResource(R.string.integrations_receive_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

// --- Il foglio: riepilogo, avvisi, cartella, bottone ------------------------------------------------------------------------------

@Composable
private fun ReceiveReady(ui: ReceiveUi, actions: ReceiveActions) {
  Column(modifier = Modifier.fillMaxSize()) {
    Column(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(ReceiveDimens.Padding),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      ReceiveSummary(ui)
      if (ui.reviewCopies.isNotEmpty()) {
        ReceiveReviewBanner(
          copies = ui.reviewCopies,
          onRecover = actions.onRecoverReviewCopies,
          onDiscard = actions.onDiscardReviewCopies,
        )
      }
      val lines = rejectedLines(ui.rejected)
      if (lines.isNotEmpty()) ReceiveRejected(lines, canRetry = ui.canRetryStaging, onRetry = actions.onRetryStaging)
      // D35: la scelta dell'album prende il posto di quella della cartella (la cartella scelta resta quella dove si salva).
      if (ui.albumPick) ReceiveAlbums(ui, actions) else ReceiveDestinations(ui, actions)
    }
    ReceiveBottomBar(ui, actions)
  }
}

@Composable
private fun ReceiveSummary(ui: ReceiveUi) {
  val context = LocalContext.current
  val size = Formatter.formatShortFileSize(context, ui.bytes)
  val photos = if (ui.photos > 0) pluralStringResource(R.plurals.integrations_receive_photos, ui.photos, ui.photos) else null
  val videos = if (ui.videos > 0) pluralStringResource(R.plurals.integrations_receive_videos, ui.videos, ui.videos) else null
  val text = when {
    photos != null && videos != null -> stringResource(R.string.integrations_receive_summary_both, photos, videos, size)
    else -> stringResource(R.string.integrations_receive_summary_one, photos ?: videos.orEmpty(), size)
  }
  // I4: il conto da solo, con il segno delle foto che arrivano; «Da salvare» non serve (il titolo della pagina lo dice).
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    GalleryIconTile(icon = FluidIcons.AddPhotoAlternate, family = GalleryIconFamily.Photos, size = GalleryIconTileDefaults.Medium)
    Text(text = text, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
  }
}

@Composable
private fun ReceiveReviewBanner(
  copies: List<IncomingReviewCopy>,
  onRecover: () -> Unit,
  onDiscard: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scheme = MaterialTheme.colorScheme
  val totalBytes = copies.sumOf { it.bytes.coerceAtLeast(0L) }
  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(scheme.secondaryContainer, ContinuousCornerShape(ReceiveDimens.NoticeRadius))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = pluralStringResource(R.plurals.integrations_receive_review_title, copies.size, copies.size),
      style = MaterialTheme.typography.titleSmall,
      color = scheme.onSecondaryContainer,
    )
    Text(
      text = stringResource(R.string.integrations_receive_review_detail, Formatter.formatShortFileSize(context, totalBytes)),
      style = MaterialTheme.typography.bodyMedium,
      color = scheme.onSecondaryContainer,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FluidButton(
        text = stringResource(R.string.integrations_receive_review_recover),
        onClick = onRecover,
        size = FluidButtonSize.Medium,
        style = FluidButtonStyle.Filled,
      )
      FluidButton(
        text = stringResource(R.string.integrations_receive_review_discard),
        onClick = onDiscard,
        size = FluidButtonSize.Medium,
        style = FluidButtonStyle.Tinted,
      )
    }
  }
}

@Composable
private fun ReceiveRejected(lines: List<String>, canRetry: Boolean = false, onRetry: () -> Unit = {}) {
  val scheme = MaterialTheme.colorScheme
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .background(scheme.tertiaryContainer, ContinuousCornerShape(ReceiveDimens.NoticeRadius))
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(text = stringResource(R.string.integrations_receive_rejected_title), style = MaterialTheme.typography.titleSmall, color = scheme.onTertiaryContainer)
    for (line in lines) Text(text = line, style = MaterialTheme.typography.bodyMedium, color = scheme.onTertiaryContainer)
    if (canRetry) {
      FluidButton(
        text = stringResource(R.string.integrations_receive_retry_staging),
        onClick = onRetry,
        size = FluidButtonSize.Medium,
        style = FluidButtonStyle.Tinted,
        modifier = Modifier.padding(top = 4.dp),
      )
    }
  }
}

@Composable
private fun ReceiveDestinations(ui: ReceiveUi, actions: ReceiveActions) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (ui.trail.isNotEmpty()) {
        GalleryChromeIconButton(
          icon = FluidIcons.ArrowBack,
          contentDescription = stringResource(R.string.integrations_receive_up),
          onClick = actions.onUp,
        )
      }
      Text(
        text = stringResource(R.string.integrations_receive_where),
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
    FluidListGroup {
      ui.choices.forEachIndexed { index, choice ->
        if (index > 0) FluidListDivider()
        // I4 (fase I): l'area si riconosce dal segno (la persona per la tua, il gruppo per quella di tutti); la parola la dice TalkBack.
        val common = choice.destination.area == DestinationArea.COMMON
        val area = stringResource(if (common) R.string.integrations_receive_area_common else R.string.integrations_receive_area_private)
        FluidListRow(
          title = choice.name,
          subtitle = "",
          leading = {
            GalleryIconTile(
              icon = if (common) FluidIcons.Group else FluidIcons.Person,
              family = if (common) GalleryIconFamily.People else GalleryIconFamily.Security,
            )
          },
          leadingTile = false,
          selected = choice == ui.selected,
          disclosure = false,
          onClick = { actions.onSelect(choice) },
          modifier = Modifier.semantics { stateDescription = area },
        )
      }
    }
    // Un solo bottone per le sottocartelle, sotto la lista e non dentro le righe: nessun controllo ne contiene un altro.
    val selected = ui.selected
    if (selected != null) {
      FluidButton(
        text = stringResource(R.string.integrations_receive_open_folder),
        onClick = { actions.onOpen(selected) },
        size = FluidButtonSize.Large,
        style = FluidButtonStyle.Tinted,
        fillWidth = true,
      )
      if (ui.noSubfolders) {
        Text(
          text = stringResource(R.string.integrations_receive_no_subfolders),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** La scelta dell'album (Fase 7, P10, D35): le righe sono album, la scelta e' una sola; il nome di un album e' un dato dell'utente e sta solo qui. */
@Composable
private fun ReceiveAlbums(ui: ReceiveUi, actions: ReceiveActions) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      GalleryChromeIconButton(
        icon = FluidIcons.ArrowBack,
        contentDescription = stringResource(R.string.integrations_receive_album_back),
        onClick = actions.onBackFromAlbums,
      )
      Text(
        text = stringResource(R.string.integrations_receive_album_where),
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
    FluidListGroup {
      ui.albums.forEachIndexed { index, choice ->
        if (index > 0) FluidListDivider()
        val kind = stringResource(if (choice.shared) R.string.integrations_receive_album_shared else R.string.integrations_receive_album_mine)
        FluidListRow(
          title = choice.name,
          subtitle = "",
          leading = {
            GalleryIconTile(
              icon = if (choice.shared) FluidIcons.Group else FluidIcons.PhotoAlbum,
              family = if (choice.shared) GalleryIconFamily.People else GalleryIconFamily.Photos,
            )
          },
          leadingTile = false,
          selected = choice == ui.selectedAlbum,
          disclosure = false,
          onClick = { actions.onSelectAlbum(choice) },
          modifier = Modifier.semantics { stateDescription = kind },
        )
      }
    }
    // AA-2: «Nuovo album» (un album a mano: nessun file si sposta, nessuna conferma da chiedere). Anche quando non c'e' ancora nessun album.
    if (ui.canCreateAlbum) NewAlbum(ui, actions)
    Text(
      text = stringResource(R.string.integrations_receive_album_hint),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun NewAlbum(ui: ReceiveUi, actions: ReceiveActions) {
  var title by rememberSaveable { mutableStateOf("") }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = stringResource(R.string.integrations_receive_album_new),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
    )
    FluidTextField(
      value = title,
      onValueChange = { title = it },
      placeholder = stringResource(R.string.integrations_receive_album_new_name),
      modifier = Modifier.fillMaxWidth(),
      isError = ui.newAlbumProblem != null,
      supportingText = when (ui.newAlbumProblem) {
        NewAlbumProblem.INVALID_TITLE -> stringResource(R.string.integrations_receive_album_new_invalid)
        NewAlbumProblem.UNAVAILABLE -> stringResource(R.string.integrations_receive_album_new_unavailable)
        null -> null
      },
    )
    FluidButton(
      text = stringResource(R.string.integrations_receive_album_new_create),
      onClick = { actions.onCreateAlbum(title) },
      size = FluidButtonSize.Large,
      style = FluidButtonStyle.Tinted,
      fillWidth = true,
      enabled = title.isNotBlank() && !ui.creatingAlbum,
    )
  }
}

@Composable
private fun ReceiveBottomBar(ui: ReceiveUi, actions: ReceiveActions) {
  val scheme = MaterialTheme.colorScheme
  // Wave B (R38): la barra sta sullo stesso materiale del foglio (niente fascia opaca): la separa dal corpo una riga, come nei fogli dell'engine.
  FluidListDivider()
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(ReceiveDimens.Padding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // D24: nell'area comune il foglio lo dice, qui sopra il bottone, sempre visibile.
    if (ui.commonNotice) {
      Text(
        text = stringResource(R.string.integrations_receive_common_notice),
        style = MaterialTheme.typography.titleSmall,
        color = scheme.error,
      )
    }
    if (ui.albumPick) {
      // D35: salvare e aggiungere all'album e' "Salva sul NAS" nella cartella scelta piu' la promessa dell'album: il tocco e' uno solo e la conferma nasce da li'.
      FluidButton(
        text = stringResource(R.string.integrations_receive_album_save),
        onClick = actions.onSaveToAlbum,
        size = FluidButtonSize.Large,
        style = FluidButtonStyle.Filled,
        fillWidth = true,
        enabled = ui.selected != null && ui.selectedAlbum != null,
      )
    } else {
      FluidButton(
        text = stringResource(R.string.integrations_receive_save),
        onClick = actions.onSave,
        size = FluidButtonSize.Large,
        style = FluidButtonStyle.Filled,
        fillWidth = true,
        enabled = ui.selected != null,
        modifier = Modifier.testTag(FluidShareInTags.Save),
      )
      // D13: la voce c'e' solo se ci sono album dove aggiungere.
      if (ui.albums.isNotEmpty() || ui.canCreateAlbum) {
        FluidButton(
          text = stringResource(R.string.integrations_receive_album_open),
          onClick = actions.onPickAlbum,
          size = FluidButtonSize.Large,
          style = FluidButtonStyle.Tinted,
          fillWidth = true,
          enabled = ui.selected != null,
        )
      }
    }
    FluidButton(
      text = stringResource(R.string.integrations_receive_cancel),
      onClick = actions.onCancel,
      size = FluidButtonSize.Large,
      style = FluidButtonStyle.Tinted,
      fillWidth = true,
      modifier = Modifier.testTag(FluidShareInTags.Cancel),
    )
  }
}

// --- Stati senza corpo --------------------------------------------------------------------------------------------------------

@Composable
private fun ReceiveBusy(title: Int, detail: Int) {
  Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    FluidSpinner(size = 32.dp)
    Text(
      text = stringResource(title),
      modifier = Modifier.padding(top = 16.dp).widthIn(max = ReceiveDimens.MessageMaxWidth),
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Text(
      text = stringResource(detail),
      modifier = Modifier.padding(top = 4.dp).widthIn(max = ReceiveDimens.MessageMaxWidth),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun ReceiveMessage(
  icon: ImageVector,
  tone: GalleryIllustrationTone,
  title: String,
  detail: String,
  action: String?,
  onAction: (() -> Unit)?,
  loading: Boolean = false,
  footnote: String? = null,
  footnoteIsError: Boolean = true,
) {
  // CS-26 (fase I): la forma comune dello stato (figura e titolo); la frase resta aperta (e' un'istruzione o un errore) e cosi' la nota.
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.Center,
  ) {
    GalleryFigureState(icon = icon, title = title, tone = tone, fill = false) {
      Text(
        text = detail,
        modifier = Modifier.widthIn(max = ReceiveDimens.MessageMaxWidth),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      if (action != null && onAction != null) {
        FluidButton(text = action, onClick = onAction, size = FluidButtonSize.Large, style = FluidButtonStyle.Filled, loading = loading, enabled = !loading)
      }
      if (footnote != null) {
        Text(
          text = footnote,
          modifier = Modifier.widthIn(max = ReceiveDimens.MessageMaxWidth),
          style = MaterialTheme.typography.bodyMedium,
          color = if (footnoteIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
}

// --- Testi --------------------------------------------------------------------------------------------------------------------

/** IN-10: la frase sotto "Sblocca": niente se l'utente ha solo annullato, cosa fare se il telefono non ha un blocco schermo, altrimenti "riprova". */
@Composable
private fun unlockFootnote(ui: ReceiveUi): String? = when {
  !ui.unlockFailed -> null
  ui.unlockFailure == UnlockFailure.CANCELLED -> null
  ui.unlockFailure == UnlockFailure.NO_SCREEN_LOCK -> stringResource(R.string.integrations_receive_unlock_no_screen_lock)
  else -> stringResource(R.string.integrations_receive_unlock_failed)
}

/** Il dettaglio di "In coda": la frase di sempre; il NAS spento o i dati mobili (IN-11) lo dicono come sono; i file non letti (IN-12) si contano. */
@Composable
private fun doneDetail(ui: ReceiveUi): String {
  val base = stringResource(
    when (ui.nasWait) {
      NasWait.NONE -> R.string.integrations_receive_done_detail
      NasWait.OFFLINE -> R.string.integrations_receive_done_offline
      NasWait.METERED -> R.string.integrations_receive_done_metered
    },
  )
  val withAlbum = when {
    ui.addedToAlbum != null -> base + "\n" + stringResource(if (ui.addedToAlbum.shared) R.string.integrations_receive_done_album_shared else R.string.integrations_receive_done_album, ui.addedToAlbum.name)
    ui.albumNotRegistered -> base + "\n" + stringResource(R.string.integrations_receive_done_album_failed)
    else -> base
  }
  return if (ui.notQueued > 0) withAlbum + "\n" + pluralStringResource(R.plurals.integrations_receive_done_not_queued, ui.notQueued, ui.notQueued) else withAlbum
}

private fun failureText(failure: ReceiveFailure?): Int = when (failure) {
  ReceiveFailure.CONFIRMATION -> R.string.integrations_receive_failed_confirmation
  ReceiveFailure.DESTINATION -> R.string.integrations_receive_failed_destination
  ReceiveFailure.TEST_ONLY -> R.string.integrations_receive_trial_detail
  ReceiveFailure.GONE -> R.string.integrations_receive_failed_gone
  ReceiveFailure.UNAVAILABLE, null -> R.string.integrations_receive_failed_unavailable
}

/** Le righe dei file rifiutati: una per motivo, con il numero. Solo numeri e tetti: nessun nome. */
@Composable
internal fun rejectedLines(rejected: Map<IncomingReject, Int>): List<String> {
  val context = LocalContext.current
  return IncomingReject.entries.mapNotNull { reason ->
    val count = rejected[reason] ?: 0
    if (count <= 0) null else rejectedLine(context, reason, count)
  }
}

internal fun rejectedLine(context: android.content.Context, reason: IncomingReject, count: Int): String {
  fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
  val resources = context.resources
  return when (reason) {
    IncomingReject.FILE_SCHEME -> resources.getQuantityString(R.plurals.integrations_receive_rejected_file_scheme, count, count)
    IncomingReject.OWN_PROVIDER -> resources.getQuantityString(R.plurals.integrations_receive_rejected_own_provider, count, count)
    IncomingReject.NOT_GRANTED -> resources.getQuantityString(R.plurals.integrations_receive_rejected_not_granted, count, count)
    IncomingReject.TOO_LARGE -> resources.getQuantityString(R.plurals.integrations_receive_rejected_too_large, count, count, size(IncomingLimits.MAX_FILE_BYTES))
    IncomingReject.TOO_MANY -> context.getString(R.string.integrations_receive_rejected_too_many, count, IncomingLimits.MAX_ITEMS)
    IncomingReject.STAGE_TOO_BIG -> context.getString(R.string.integrations_receive_rejected_stage_too_big, count, size(IncomingLimits.MAX_STAGE_BYTES))
    IncomingReject.NO_SPACE -> context.getString(R.string.integrations_receive_rejected_no_space, count, size(IncomingLimits.MIN_FREE_AFTER_BYTES))
    IncomingReject.NOT_MEDIA -> resources.getQuantityString(R.plurals.integrations_receive_rejected_not_media, count, count)
    IncomingReject.UNREADABLE -> resources.getQuantityString(R.plurals.integrations_receive_rejected_unreadable, count, count)
    IncomingReject.NOT_AVAILABLE -> resources.getQuantityString(R.plurals.integrations_receive_rejected_not_available, count, count)
  }
}
