package dev.pampa.mycloudgallery.feature.integrations.picker

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import dev.antigravity.fluidengine.media.FluidDeliveryThumbnailEffect
import dev.antigravity.fluidengine.media.FluidDeliveryThumbnailState
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.theme.FluidCard
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.FluidPreviewGridSection
import dev.antigravity.fluidengine.ui.fluid.FluidPreviewGrid
import dev.antigravity.fluidengine.ui.fluid.FluidSelectionMode
import dev.antigravity.fluidengine.ui.fluid.FluidSelectionMark
import dev.antigravity.fluidengine.ui.fluid.FluidSelectionState
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.antigravity.fluidengine.ui.fluid.rememberFluidPreviewGridState
import dev.antigravity.fluidengine.ui.fluid.icons.ArrowBack
import dev.antigravity.fluidengine.ui.fluid.icons.CalendarMonth
import dev.antigravity.fluidengine.ui.fluid.icons.ChevronRight
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.LocationOn
import dev.antigravity.fluidengine.ui.fluid.icons.Lock
import dev.antigravity.fluidengine.ui.fluid.icons.Person
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.Search
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryDialog
import dev.pampa.mycloudgallery.core.designsystem.design.GalleryChromeIconButton
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryBadge
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryBadgeView
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryPlaceholder
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustration
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.imaging.contract.PlaceholderCache
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbBucket
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailLoader
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.R
import dev.pampa.mycloudgallery.feature.integrations.provider.DocumentPolicy
import dev.pampa.mycloudgallery.feature.integrations.provider.NasUnreachableReason
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationCategory
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChip
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationChipKind
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import kotlin.math.max
import kotlin.math.min
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

// Fase 5B (P10, docs/fase5-progetto.md §1.5 `PickerState`, §2.7, D23, D30; E-X1, E-X6, E-X7): la schermata del selettore. Funzionale, solo con
// i componenti che il design system ha gia' (D30): la griglia di anteprime dell'engine (`FluidPreviewGrid`, Wave 3, MG-04), `GalleryChromeIconButton`, `GalleryIllustration`, i bottoni
// di Fluid, i colori e le forme del tema. **Niente vetro e niente sovrapposizioni**: la riga in alto e la barra in basso sono in colonna con la
// griglia, non sopra: i controlli non coprono mai una foto e le foto non passano mai sotto i controlli (il filone grafico rifinisce).
//
// **Con l'app bloccata la griglia non e' nemmeno in composizione** (E-X7): lo stato [PickerScreenState.LOCKED] mostra solo lo sblocco.
// Nessuna cella porta un nome di file: la descrizione per TalkBack dice solo "Foto"/"Video" e dove sta.
//
// Cantiere 7 (Wave 2D): sopra la griglia la barra di ricerca (se c'e' il motore), le schede rapide (Recenti · Album · Preferiti · Video · Solo sul NAS)
// e, durante una ricerca, i chip di cio' che il motore ha capito (date, luoghi, tipi, persone). Tutto in colonna con la griglia (mai sopra una foto), ogni
// controllo alto almeno 48 dp con il suo ruolo (scheda, pulsante, campo), le schede vanno a capo invece di scorrere (nessun controllo mezzo fuori dallo
// schermo). I chip sono solo da leggere (non si toccano). Un album si apre dalla sua riga e si chiude con "Tutti gli album".

/** Le dimensioni della schermata. */
private object PickerDimens {
  val CellMin = 104.dp

  // MG-04: le colonne di partenza (a 104 dp per cella, come prima: 3 sul telefono), il velo sulla foto scelta e il margine del segno a un tocco.
  const val MinColumns = 3
  const val SelectedVeilAlpha = 0.2f
  val MarkInset = 4.dp
  val BarPadding = 16.dp
  val BarGap = 12.dp
  val MessageMaxWidth = 420.dp
  val NoticeRadius = FluidRadius.Card
  val DeliveryPreviewSize = 88.dp
  val PreviewMaxHeight = 360.dp

  // Cantiere 7.
  val SearchHeight = 52.dp
  val TabGap = 6.dp
  val AlbumRowHeight = 64.dp
  val AlbumCover = 48.dp
  const val MaxChips = 8
}

/** Cio' che serve a disegnare le celle: le miniature, i segnaposto e come arrivare al riferimento di un media. */
@Immutable
class PickerEnv(
  val loader: ThumbnailLoader,
  val placeholders: PlaceholderCache,
  val refOf: (MediaId) -> MediaRef?,
)

/** Le azioni della schermata. */
class PickerActions(
  val onTap: (MediaId) -> Unit = {},
  /** Selezione trascinando (`fluidDragSelection`, Fase 3): applica il nuovo insieme rispettando i tetti. */
  val onApplySelection: (Set<MediaId>) -> Unit = {},
  val onConfirm: () -> Unit = {},
  val onCancel: () -> Unit = {},
  val onUnlock: () -> Unit = {},
  val onDismissNotice: () -> Unit = {},
  /** "Annulla" mentre si preparano le copie senza posizione. */
  val onCancelDelivery: () -> Unit = {},
  /** Cantiere 7: una scheda rapida. */
  val onSelectCategory: (IntegrationCategory) -> Unit = {},
  /** Cantiere 7: il testo della barra di ricerca. */
  val onQueryChange: (String) -> Unit = {},
  /** Cantiere 7: "Cancella la ricerca". */
  val onClearQuery: () -> Unit = {},
  /** Cantiere 7: apre un album della scheda "Album". */
  val onOpenAlbum: (IntegrationAlbum) -> Unit = {},
  /** Cantiere 7: "Tutti gli album". */
  val onCloseAlbum: () -> Unit = {},
)

@Composable
internal fun PickerScreen(
  ui: PickerUi,
  request: PickerRequest,
  env: PickerEnv,
  actions: PickerActions,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .windowInsetsPadding(WindowInsets.safeDrawing),
  ) {
    PickerTopBar(subtitle = subtitleOf(request), onCancel = actions.onCancel)
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when (ui.screen) {
        PickerScreenState.CHECKING -> Unit
        PickerScreenState.LOCKED -> PickerMessage(
          icon = FluidIcons.Lock,
          tone = GalleryIllustrationTone.Brand,
          title = stringResource(R.string.integrations_picker_locked_title),
          detail = stringResource(R.string.integrations_picker_locked_detail),
          action = stringResource(R.string.integrations_picker_unlock),
          onAction = actions.onUnlock,
          loading = ui.unlocking,
          footnote = unlockFootnote(ui),
        )
        PickerScreenState.NOT_READY -> PickerMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_picker_not_ready_title),
          detail = stringResource(R.string.integrations_picker_not_ready_detail),
          action = stringResource(R.string.integrations_picker_close),
          onAction = actions.onCancel,
        )
        PickerScreenState.STOPPED -> PickerMessage(
          icon = FluidIcons.Settings,
          tone = GalleryIllustrationTone.Caution,
          title = stringResource(R.string.integrations_stopped_title),
          detail = stringResource(R.string.integrations_picker_stopped_detail),
          action = stringResource(R.string.integrations_picker_close),
          onAction = actions.onCancel,
        )
        PickerScreenState.DELIVERING -> PickerBusy(ui, env, actions.onCancelDelivery)
        PickerScreenState.GRID -> PickerBody(ui, request, env, actions)
      }
    }
    // R8: anche con una scelta sola un tocco sceglie e "Scegli" consegna (un tocco da una sovrapposizione non consegna niente da solo).
    if (ui.screen == PickerScreenState.GRID) {
      PickerBottomBar(selected = ui.selected.size, onConfirm = actions.onConfirm)
    }
  }
}

// --- Riga in alto ---------------------------------------------------------------------------------------------------------

@Composable
private fun PickerTopBar(subtitle: String, onCancel: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GalleryChromeIconButton(
      icon = FluidIcons.Close,
      contentDescription = stringResource(R.string.integrations_picker_cancel),
      onClick = onCancel,
    )
    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics(mergeDescendants = true) { heading() }) {
      Text(
        text = stringResource(R.string.integrations_picker_title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun subtitleOf(request: PickerRequest): String = stringResource(
  when {
    request.images && request.videos -> R.string.integrations_picker_subtitle_both
    request.videos -> R.string.integrations_picker_subtitle_videos
    else -> R.string.integrations_picker_subtitle_photos
  },
)

/** IN-10: la frase sotto "Sblocca": niente se l'utente ha solo annullato, cosa fare se il telefono non ha un blocco schermo, altrimenti "riprova". */
@Composable
private fun unlockFootnote(ui: PickerUi): String? = when {
  !ui.unlockFailed -> null
  ui.unlockFailure == UnlockFailure.CANCELLED -> null
  ui.unlockFailure == UnlockFailure.NO_SCREEN_LOCK -> stringResource(R.string.integrations_picker_unlock_no_screen_lock)
  else -> stringResource(R.string.integrations_picker_unlock_failed)
}

// --- Barra in basso --------------------------------------------------------------------------------

@Composable
private fun PickerBottomBar(selected: Int, onConfirm: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(PickerDimens.BarPadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(PickerDimens.BarGap),
  ) {
    Text(
      text = if (selected == 0) {
        stringResource(R.string.integrations_picker_nothing_selected)
      } else {
        pluralStringResource(R.plurals.integrations_picker_selected_count, selected, selected)
      },
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
    )
    FluidButton(
      text = if (selected == 0) {
        stringResource(R.string.integrations_picker_choose)
      } else {
        pluralStringResource(R.plurals.integrations_picker_choose_count, selected, selected)
      },
      onClick = onConfirm,
      size = FluidButtonSize.Large,
      enabled = selected > 0,
    )
  }
}

// --- Corpo: griglia, vuoto, avviso ----------------------------------------------------------------------------------------

@Composable
private fun PickerBody(ui: PickerUi, request: PickerRequest, env: PickerEnv, actions: PickerActions) {
  Column(modifier = Modifier.fillMaxSize()) {
    val notice = ui.notice
    if (notice != null) PickerNoticeBanner(notice, actions.onDismissNotice)
    // Cantiere 7: la ricerca, le schede, i chip interpretati, l'album aperto.
    if (ui.searchAvailable) PickerSearchBar(query = ui.query, searching = ui.searching, onChange = actions.onQueryChange, onClear = actions.onClearQuery)
    PickerTabs(selected = ui.category, onSelect = actions.onSelectCategory)
    if (ui.searchActive && ui.chips.isNotEmpty()) PickerChips(ui.chips)
    val album = ui.album
    if (ui.category == IntegrationCategory.ALBUMS && album != null) PickerAlbumHeader(album, actions.onCloseAlbum)
    when {
      ui.showsAlbumList -> PickerAlbumList(ui.albums, env, actions.onOpenAlbum, Modifier.weight(1f).fillMaxWidth())
      ui.items.size == 0 && ui.searchActive -> if (ui.searching) {
        PickerSearching()
      } else {
        PickerMessage(
          icon = FluidIcons.Search,
          tone = GalleryIllustrationTone.Brand,
          title = stringResource(R.string.integrations_picker_search_empty_title),
          detail = stringResource(R.string.integrations_picker_search_empty_detail),
          action = null,
          onAction = null,
        )
      }
      ui.items.size == 0 && ui.category != IntegrationCategory.RECENT -> PickerMessage(
        icon = FluidIcons.PhotoLibrary,
        tone = GalleryIllustrationTone.Brand,
        title = stringResource(R.string.integrations_picker_category_empty_title),
        detail = stringResource(R.string.integrations_picker_category_empty_detail),
        action = null,
        onAction = null,
        detailBehindInfo = true,
      )
      ui.items.size == 0 -> PickerMessage(
        icon = FluidIcons.PhotoLibrary,
        tone = GalleryIllustrationTone.Brand,
        title = stringResource(R.string.integrations_picker_empty_title),
        detail = stringResource(R.string.integrations_picker_empty_detail),
        action = null,
        onAction = null,
        // CU-39 (fase I): e' un perche', non un'istruzione: dietro la «i» (TalkBack lo sente).
        detailBehindInfo = true,
      )
      else -> PickerGrid(ui, request, env, actions, Modifier.weight(1f).fillMaxWidth())
    }
  }
}

// --- Ricerca, schede, chip, album (Cantiere 7) ----------------------------------------------------------------------------

/** La barra di ricerca: un campo alto almeno 48 dp con il suo nome, il segno di "sto cercando" e "Cancella la ricerca" (48 dp) quando c'e' testo. */
@Composable
private fun PickerSearchBar(query: String, searching: Boolean, onChange: (String) -> Unit, onClear: () -> Unit) {
  val scheme = MaterialTheme.colorScheme
  val label = stringResource(R.string.integrations_picker_search_label)
  val focus = LocalFocusManager.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .heightIn(min = PickerDimens.SearchHeight)
      .background(scheme.surfaceContainerHigh, FluidCapsuleShape)
      .padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(imageVector = FluidIcons.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    Box(modifier = Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
      if (query.isEmpty()) {
        // Il segnaposto e' solo da vedere: il campo ha gia' il suo nome per TalkBack.
        Text(
          text = stringResource(R.string.integrations_picker_search_hint),
          modifier = Modifier.clearAndSetSemantics {},
          style = MaterialTheme.typography.bodyLarge,
          color = scheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = GalleryDimens.MinTouchTarget)
          .semantics { contentDescription = label },
        decorationBox = { inner -> Box(modifier = Modifier.heightIn(min = GalleryDimens.MinTouchTarget), contentAlignment = Alignment.CenterStart) { inner() } },
      )
    }
    if (searching) FluidSpinner(size = 18.dp)
    if (query.isNotEmpty()) {
      GalleryChromeIconButton(icon = FluidIcons.Close, contentDescription = stringResource(R.string.integrations_picker_search_clear), onClick = onClear)
    }
  }
}

/** Le schede rapide: vanno a capo invece di scorrere (nessuna mezza fuori dallo schermo), ognuna alta e larga almeno 48 dp, ruolo "scheda". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerTabs(selected: IntegrationCategory, onSelect: (IntegrationCategory) -> Unit) {
  val scheme = MaterialTheme.colorScheme
  FlowRow(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(PickerDimens.TabGap),
  ) {
    for (category in IntegrationCategory.entries) {
      val on = category == selected
      val label = stringResource(tabLabelOf(category))
      Box(
        modifier = Modifier
          .heightIn(min = GalleryDimens.MinTouchTarget)
          .widthIn(min = GalleryDimens.MinTouchTarget)
          .semantics { this.selected = on }
          .fluidPressable(onClick = { onSelect(category) }, role = Role.Tab, focusShape = FluidCapsuleShape)
          .padding(vertical = 4.dp)
          .then(
            if (on) {
              Modifier.background(scheme.secondaryContainer, FluidCapsuleShape)
            } else {
              Modifier.border(1.dp, scheme.outlineVariant, FluidCapsuleShape)
            },
          )
          .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelLarge,
          color = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

private fun tabLabelOf(category: IntegrationCategory): Int = when (category) {
  IntegrationCategory.RECENT -> R.string.integrations_picker_tab_recent
  IntegrationCategory.ALBUMS -> R.string.integrations_picker_tab_albums
  IntegrationCategory.FAVORITES -> R.string.integrations_picker_tab_favorites
  IntegrationCategory.VIDEOS -> R.string.integrations_picker_tab_videos
  IntegrationCategory.NAS_ONLY -> R.string.integrations_picker_tab_nas_only
}

/** I chip di cio' che il motore ha capito: solo da leggere, ognuno con il suo genere per TalkBack ("Luogo: Roma"). Vanno a capo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerChips(chips: List<IntegrationChip>) {
  val scheme = MaterialTheme.colorScheme
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
    Text(
      text = stringResource(R.string.integrations_picker_chips_title),
      style = MaterialTheme.typography.labelMedium,
      color = scheme.onSurfaceVariant,
    )
    FlowRow(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      for (chip in chips.take(PickerDimens.MaxChips)) {
        val description = chipDescription(chip)
        Row(
          modifier = Modifier
            .background(scheme.tertiaryContainer, FluidCapsuleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = description },
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(imageVector = chipIconOf(chip.kind), contentDescription = null, tint = scheme.onTertiaryContainer, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = chip.label,
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onTertiaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun chipDescription(chip: IntegrationChip): String = stringResource(
  when (chip.kind) {
    IntegrationChipKind.DATE -> R.string.integrations_picker_chip_date
    IntegrationChipKind.PLACE -> R.string.integrations_picker_chip_place
    IntegrationChipKind.TYPE -> R.string.integrations_picker_chip_type
    IntegrationChipKind.PERSON -> R.string.integrations_picker_chip_person
    IntegrationChipKind.WORD -> R.string.integrations_picker_chip_word
    IntegrationChipKind.OTHER -> R.string.integrations_picker_chip_other
  },
  chip.label,
)

private fun chipIconOf(kind: IntegrationChipKind): ImageVector = when (kind) {
  IntegrationChipKind.DATE -> FluidIcons.CalendarMonth
  IntegrationChipKind.PLACE -> FluidIcons.LocationOn
  IntegrationChipKind.TYPE -> FluidIcons.PhotoLibrary
  IntegrationChipKind.PERSON -> FluidIcons.Person
  IntegrationChipKind.WORD, IntegrationChipKind.OTHER -> FluidIcons.Search
}

/** "Sto cercando": niente da toccare. */
@Composable
private fun PickerSearching() {
  Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    FluidSpinner(size = 32.dp)
    Text(
      text = stringResource(R.string.integrations_picker_search_searching),
      modifier = Modifier.padding(top = 12.dp),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** L'album aperto: "Tutti gli album" (48 dp) e il titolo. */
@Composable
private fun PickerAlbumHeader(album: IntegrationAlbum, onBack: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GalleryChromeIconButton(icon = FluidIcons.ArrowBack, contentDescription = stringResource(R.string.integrations_picker_album_back), onClick = onBack)
    Text(
      text = album.title,
      modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** Gli album con la copertina (se visibile), il titolo e quanti elementi: una riga da 64 dp per album, ruolo "pulsante". */
@Composable
private fun PickerAlbumList(albums: List<IntegrationAlbum>?, env: PickerEnv, onOpen: (IntegrationAlbum) -> Unit, modifier: Modifier) {
  if (albums == null) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) { FluidSpinner(size = 32.dp) }
    return
  }
  if (albums.isEmpty()) {
    PickerMessage(
      icon = FluidIcons.PhotoLibrary,
      tone = GalleryIllustrationTone.Brand,
      title = stringResource(R.string.integrations_picker_albums_empty_title),
      detail = stringResource(R.string.integrations_picker_albums_empty_detail),
      action = null,
      onAction = null,
      detailBehindInfo = true,
    )
    return
  }
  // Le copertine come richieste "da tenere" accanto alla finestra (non sono la griglia): si tolgono quando l'elenco sparisce.
  LaunchedEffect(albums, env) {
    env.loader.keep(ALBUM_COVERS_OWNER, albums.mapNotNull { album -> album.cover?.let { id -> env.refOf(id)?.let { ThumbRequest(coverKey(id), it) } } })
  }
  DisposableEffect(env) { onDispose { env.loader.keep(ALBUM_COVERS_OWNER, emptyList()) } }
  LazyColumn(modifier = modifier, contentPadding = PaddingValues(vertical = 4.dp)) {
    items(albums, key = { it.key.value }) { album -> PickerAlbumRow(album, env, onOpen) }
  }
}

@Composable
private fun PickerAlbumRow(album: IntegrationAlbum, env: PickerEnv, onOpen: (IntegrationAlbum) -> Unit) {
  val scheme = MaterialTheme.colorScheme
  val count = pluralStringResource(R.plurals.integrations_picker_album_count, album.count, album.count)
  val cover = album.cover
  val ref = remember(cover) { cover?.let(env.refOf) }
  val thumbnail: ImageBitmap? = if (cover != null && ref != null) env.loader.image(coverKey(cover), ref).value else null
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = PickerDimens.AlbumRowHeight)
      .semantics(mergeDescendants = true) {}
      .fluidPressable(onClick = { onOpen(album) }, role = Role.Button)
      .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .size(PickerDimens.AlbumCover)
        .clip(ContinuousCornerShape(FluidRadius.Small))
        .background(scheme.surfaceContainerHighest),
      contentAlignment = Alignment.Center,
    ) {
      if (thumbnail != null) {
        Image(bitmap = thumbnail, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      } else {
        Icon(imageVector = FluidIcons.PhotoLibrary, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      }
    }
    Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
      Text(text = album.title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(text = count, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Icon(imageVector = FluidIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
  }
}

private fun coverKey(id: MediaId): ThumbKey = ThumbKey(id, DEFAULT_VERSION_KEY, ThumbBucket.S)

private const val ALBUM_COVERS_OWNER = "picker-albums"

/**
 * MG-04 (Wave 3, R36): la griglia del selettore e' una [FluidPreviewGrid], col pizzico fra le densita' (e «Meno colonne» / «Piu' colonne» per
 * TalkBack), lo scorrimento rapido con la striscia di TalkBack a 48 dp (R36), la selezione trascinando e la scelta numerata dell'engine.
 *
 * - **Le scelte restano del ViewModel.** La griglia sceglie nel suo [FluidSelectionState]; ogni cambio torna a [PickerActions]: una cella sola che
 *   entra o esce e' un tocco ([PickerActions.onTap], con i tetti e gli avvisi di sempre), piu' celle insieme sono un trascinamento
 *   ([PickerActions.onApplySelection]). Poi lo stato della griglia si riallinea a [PickerUi.selected]: una scelta che il ViewModel rifiuta (un tetto)
 *   non resta segnata.
 * - **A un tocco** ([PickerRequest.allowMultiple] falso) la griglia non ha selezione propria: il tocco va al ViewModel e il segno lo disegna la cella.
 * - **Gli elementi sono le posizioni** di [PickerItems] (gia' senza nascosti, filtrati a monte): nessuna copia degli id, la chiave e' l'id del media.
 * - **TalkBack** legge la cella come prima («Foto, solo sul NAS») e il segno dell'engine («Selezionato, numero 2»); nessun nome di file.
 */
@Composable
private fun PickerGrid(ui: PickerUi, request: PickerRequest, env: PickerEnv, actions: PickerActions, modifier: Modifier) {
  val items = ui.items
  val sections = remember(items) { listOf(FluidPreviewGridSection(key = PICKER_SECTION, title = null, items = PickerPositions(items.size))) }
  val gridState = rememberFluidPreviewGridState(initialDensity = 0)
  val multiple = request.allowMultiple
  val selection = remember(multiple) { if (multiple) FluidSelectionState<String>() else null }
  val currentSelected by rememberUpdatedState(ui.selected)
  val currentTap by rememberUpdatedState(actions.onTap)
  val currentApply by rememberUpdatedState(actions.onApplySelection)
  var previewId by remember { mutableStateOf<MediaId?>(null) }
  // Cresce a ogni scelta passata al ViewModel: se la rifiuta (un tetto) [PickerUi.selected] non cambia, ma la griglia si riallinea lo stesso.
  var echo by remember { mutableIntStateOf(0) }

  if (selection != null) {
    // Il ViewModel decide: la griglia segue sempre la sua scelta, nell'ordine (il numero di ogni segno).
    LaunchedEffect(selection, ui.selected, echo) {
      val wanted = ui.selected.mapTo(LinkedHashSet()) { it.value }
      val shown = (selection.mode as? FluidSelectionMode.Explicit)?.keys.orEmpty()
      when (val diff = selectionDiff(shown, wanted)) {
        null -> Unit
        // Wave A4: solo cio' che cambia (prima `clear()` e tutte le scelte di nuovo, una alla volta: un insieme nuovo per ognuna).
        is SelectionDiff.Patch -> {
          selection.forget(diff.removed)
          for (key in diff.added) selection.select(key)
        }
        // L'ordine delle scelte rimaste e' cambiato (i numeri dei segni): si rifa' tutto, come prima.
        SelectionDiff.Rebuild -> {
          selection.clear()
          for (key in wanted) selection.select(key)
        }
      }
    }
    LaunchedEffect(selection) {
      snapshotFlow { (selection.mode as? FluidSelectionMode.Explicit)?.keys }.collect { keys ->
        if (keys == null) return@collect
        val chosen = currentSelected
        val desired = keys.mapTo(LinkedHashSet()) { MediaId(it) }
        if (desired == chosen) return@collect
        val changed = (desired - chosen) + (chosen - desired)
        if (changed.size == 1) currentTap(changed.first()) else currentApply(desired)
        echo++
      }
    }
  }

  BoxWithConstraints(modifier = modifier) {
    val base = (maxWidth / PickerDimens.CellMin).toInt().coerceAtLeast(PickerDimens.MinColumns)
    val columns = remember(base) { listOf(base, (base * 5 + 2) / 3, base * 3) }
    val dense = gridState.density >= columns.lastIndex
    ThumbnailWindow(gridState.gridState, items, env)
    FluidPreviewGrid(
      sections = sections,
      itemKey = { position -> items.idAt(position).value },
      modifier = Modifier.fillMaxSize(),
      state = gridState,
      columns = columns,
      spacing = GalleryDimens.GridGap,
      contentPadding = PaddingValues(GalleryDimens.GridGap),
      selection = selection,
      inSelectionMode = selection != null,
      onItemClick = { position -> currentTap(items.idAt(position)) },
      numbered = selection != null,
      onItemLongPress = { position -> previewId = items.idAt(position) },
    ) { position, selectedInGrid ->
      val id = items.idAt(position)
      PickerCell(
        items = items,
        position = position,
        // A un tocco la griglia non ha selezione: lo stato e' quello del ViewModel, e il segno lo disegna la cella.
        selected = if (selection != null) selectedInGrid else id in ui.selected,
        ownMark = selection == null,
        dense = dense,
        env = env,
      )
    }
  }

  val activePreview = previewId
  if (activePreview != null) {
    // Wave A4: la posizione con l'indice inverso degli elementi, non una scansione di tutta la griglia.
    val previewPosition = remember(items, activePreview) { items.positionOf(activePreview).takeIf { it >= 0 } }
    LaunchedEffect(activePreview, previewPosition) {
      if (previewPosition == null) previewId = null
    }
    if (previewPosition != null) {
      PickerPreviewDialog(
        items = items,
        position = previewPosition,
        selected = activePreview in ui.selected,
        env = env,
        onToggle = { actions.onTap(activePreview) },
        onDismiss = { previewId = null },
      )
    }
  }
}

/** Le posizioni di [PickerItems] come lista, senza copiarle: la griglia ne legge una alla volta. */
private class PickerPositions(override val size: Int) : AbstractList<Int>() {
  override fun get(index: Int): Int {
    if (index !in 0 until size) throw IndexOutOfBoundsException()
    return index
  }
}

private const val PICKER_SECTION = "picker"

/**
 * Il contenuto di una cella di [FluidPreviewGrid]: la miniatura (o il segnaposto), i segni di «solo sul NAS» e della durata. Il tocco, la
 * pressione lunga e il segno della scelta sono della griglia; qui solo cio' che TalkBack legge della cella («Foto, solo sul NAS») e lo stato
 * scelto, che si fondono nel nodo della griglia. Con [ownMark] (a un tocco) il segno lo disegna la cella, nello stesso angolo.
 */
@Composable
private fun PickerCell(
  items: PickerItems,
  position: Int,
  selected: Boolean,
  ownMark: Boolean,
  dense: Boolean,
  env: PickerEnv,
) {
  val snapshot = items.snapshot
  val index = items.snapshotIndex(position)
  val id = remember(items, position) { items.idAt(position) }
  val kind = snapshot.kindAt(index)
  val nasOnly = !snapshot.hasFlag(index, CellFlags.ON_PHONE) && snapshot.hasFlag(index, CellFlags.ON_NAS)
  val ref = remember(id) { env.refOf(id) }
  val thumbnail: ImageBitmap? = if (ref != null) env.loader.image(thumbKey(items, position, id), ref).value else null
  val placeholder = remember(items, position) { snapshot.thumbHashAt(index)?.let { env.placeholders.image(it) } }
  val shown = thumbnail ?: placeholder
  val photo = stringResource(R.string.integrations_picker_cell_photo)
  val video = stringResource(R.string.integrations_picker_cell_video)
  val onNas = stringResource(R.string.integrations_picker_cell_nas_only)
  val description = buildString {
    append(if (kind == MediaKind.VIDEO) video else photo)
    if (nasOnly) append(", ").append(onNas)
  }
  Box(
    modifier = Modifier
      .fillMaxSize()
      .semantics {
        contentDescription = description
        this.selected = selected
      },
  ) {
    GalleryPlaceholder(modifier = Modifier.matchParentSize(), active = shown == null)
    shown?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    if (selected) {
      // La foto scelta si vela appena, come nel selettore di sistema: il segno resta quello che dice il numero.
      Box(modifier = Modifier.matchParentSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = PickerDimens.SelectedVeilAlpha)))
    }
    Box(modifier = Modifier.matchParentSize().padding(GalleryDimens.BadgeInset)) {
      if (nasOnly) Box(Modifier.align(Alignment.TopEnd)) { GalleryBadgeView(GalleryBadge.NasOnly) }
      // La durata in basso a sinistra: in basso a destra c'e' il segno della scelta. Alla densita' piu' fitta non c'e' spazio per tutti e due.
      if (kind == MediaKind.VIDEO && !dense) {
        Box(Modifier.align(Alignment.BottomStart)) { GalleryBadgeView(GalleryBadge.VideoDuration(duration(snapshot.durationMsAt(index)))) }
      }
    }
    if (ownMark) {
      FluidSelectionMark(
        selected = selected,
        onPhoto = true,
        modifier = Modifier.align(Alignment.BottomEnd).padding(PickerDimens.MarkInset),
      )
    }
  }
}

/** Anteprima a pressione prolungata (Fase 3): nessun nome di file né percorso, solo immagine e scelta (R8: mai consegna diretta). */
@Composable
private fun PickerPreviewDialog(
  items: PickerItems,
  position: Int,
  selected: Boolean,
  env: PickerEnv,
  onToggle: () -> Unit,
  onDismiss: () -> Unit,
) {
  val snapshot = items.snapshot
  val index = items.snapshotIndex(position)
  val id = items.idAt(position)
  val kind = snapshot.kindAt(index)
  val nasOnly = !snapshot.hasFlag(index, CellFlags.ON_PHONE) && snapshot.hasFlag(index, CellFlags.ON_NAS)
  val ref = remember(id) { env.refOf(id) }
  val thumbnail: ImageBitmap? = if (ref != null) env.loader.image(thumbKey(items, position, id), ref).value else null
  val placeholder = remember(items, position) { snapshot.thumbHashAt(index)?.let { env.placeholders.image(it) } }
  val shown = thumbnail ?: placeholder
  val subtitle = buildString {
    append(stringResource(if (kind == MediaKind.VIDEO) R.string.integrations_picker_cell_video else R.string.integrations_picker_cell_photo))
    if (nasOnly) append(", ").append(stringResource(R.string.integrations_picker_cell_nas_only))
  }
  GalleryDialog(onDismissRequest = onDismiss) {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { if (dialogWindow != null) OverlayShield.protect(dialogWindow) }
    // Wave B (R38): il riquadro e' una card dell'engine in evidenza (angoli continui, superficie alta), non piu' una Surface di M3. Sta in una
    // finestra di dialogo a se', quindi senza fondale da attraversare: resta opaca, come deve (l'anteprima non si legge attraverso il vetro).
    // Senza `animateContent`: la finestra prende la misura del riquadro, e un riquadro che anima la sua misura dentro una finestra che lo insegue
    // (col quadrato a tutta larghezza dell'anteprima) non si ferma mai. La Surface di prima non animava.
    FluidCard(
      modifier = Modifier.widthIn(max = PickerDimens.MessageMaxWidth),
      highlighted = true,
      animateContent = false,
      animatePress = false,
    ) {
      Text(
        text = stringResource(R.string.integrations_picker_preview_title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() },
      )
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = PickerDimens.PreviewMaxHeight)
          .aspectRatio(1f)
          .clip(ContinuousCornerShape(FluidRadius.Small))
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        shown?.let { Image(bitmap = it, contentDescription = subtitle, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
      }
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(PickerDimens.BarGap, Alignment.End),
      ) {
        FluidButton(
          text = stringResource(R.string.integrations_picker_preview_close),
          onClick = onDismiss,
          style = FluidButtonStyle.Tinted,
          size = FluidButtonSize.Large,
        )
        FluidButton(
          text = stringResource(if (selected) R.string.integrations_picker_preview_deselect else R.string.integrations_picker_preview_select),
          onClick = {
            onToggle()
            onDismiss()
          },
          style = FluidButtonStyle.Filled,
          size = FluidButtonSize.Large,
        )
      }
    }
  }
}

private fun thumbKey(items: PickerItems, position: Int, id: MediaId): ThumbKey {
  val snapshot = items.snapshot
  val version = (snapshot as? ColumnarTimelineSnapshot)?.versionKeyAt(items.snapshotIndex(position)) ?: DEFAULT_VERSION_KEY
  return ThumbKey(id, version, ThumbBucket.M)
}

/** Le miniature guidate dalla finestra (D5): quelle sullo schermo con la precedenza, poi una schermata in arrivo. Alla chiusura la finestra si svuota. */
@Composable
private fun ThumbnailWindow(state: LazyGridState, items: PickerItems, env: PickerEnv) {
  LaunchedEffect(state, items, env) {
    val rows = snapshotFlow {
      val visible = state.layoutInfo.visibleItemsInfo
      if (visible.isEmpty()) -1 to -1 else visible.first().index to visible.last().index
    }
    followThumbnailWindow(rows, items, env.refOf, Dispatchers.Default, env.loader::window)
  }
  DisposableEffect(env) { onDispose { env.loader.window(emptyList(), emptyList()) } }
}

/**
 * Wave A4: la finestra delle miniature segue solo i **cambi** della prima e dell'ultima cella visibili ([rows]: lo stesso paio non si ripete, prima arrivava a
 * ogni fotogramma di scorrimento, ~120 volte al secondo), e prepara le richieste su [compute] (fuori dal thread principale); [window] riceve le richieste
 * visibili e quelle in arrivo.
 */
internal suspend fun followThumbnailWindow(
  rows: Flow<Pair<Int, Int>>,
  items: PickerItems,
  refOf: (MediaId) -> MediaRef?,
  compute: CoroutineContext,
  window: (List<ThumbRequest>, List<ThumbRequest>) -> Unit,
) {
  rows.distinctUntilChanged().collect { (first, last) ->
    if (first < 0) return@collect
    val (visible, ahead) = withContext(compute) { thumbnailWindowRequests(items, first, last, refOf) }
    window(visible, ahead)
  }
}

/** Le richieste per le celle da [first] a [last]: quelle visibili, poi una schermata in arrivo (dopo, e mezza prima). */
internal fun thumbnailWindowRequests(items: PickerItems, first: Int, last: Int, refOf: (MediaId) -> MediaRef?): Pair<List<ThumbRequest>, List<ThumbRequest>> {
  fun request(position: Int): ThumbRequest? {
    val id = items.idAt(position)
    val ref = refOf(id) ?: return null
    return ThumbRequest(thumbKey(items, position, id), ref)
  }
  val visible = (first..min(last, items.size - 1)).mapNotNull(::request)
  val span = max(last - first + 1, 1)
  val ahead = ((last + 1)..min(last + span, items.size - 1)).mapNotNull(::request) +
    (max(first - span / 2, 0) until min(first, items.size)).mapNotNull(::request)
  return visible to ahead
}

/** Wave A4: come portare la selezione della griglia a quella del ViewModel. */
internal sealed interface SelectionDiff {
  /** Togliere [removed] e aggiungere [added] in quest'ordine basta: le scelte rimaste tengono il loro ordine (e il numero del segno). */
  class Patch(val removed: Set<String>, val added: List<String>) : SelectionDiff

  /** Le scelte rimaste hanno cambiato ordine: si rifa' la selezione da capo. */
  data object Rebuild : SelectionDiff
}

/** Wave A4: la differenza fra la selezione mostrata [shown] e quella voluta [wanted] (entrambe nell'ordine delle scelte); null se sono gia' uguali. */
internal fun selectionDiff(shown: Set<String>, wanted: Set<String>): SelectionDiff? {
  if (shown.size == wanted.size && shown.asSequence().zip(wanted.asSequence()).all { (a, b) -> a == b }) return null
  val kept = shown.filter { it in wanted }
  val added = wanted.filter { it !in shown }
  val order = wanted.iterator()
  for (key in kept) if (!order.hasNext() || order.next() != key) return SelectionDiff.Rebuild
  // Dopo le rimaste, nell'ordine voluto vengono proprio le nuove: si aggiungono in coda.
  return SelectionDiff.Patch(removed = shown.filterTo(HashSet()) { it !in wanted }, added = added)
}

private fun duration(ms: Long): String {
  val seconds = (ms / 1000).coerceAtLeast(0)
  val h = seconds / 3600
  val m = (seconds % 3600) / 60
  val s = seconds % 60
  return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

// --- Avviso ---------------------------------------------------------------------------------------------------------------

@Composable
private fun PickerNoticeBanner(notice: PickerNotice, onDismiss: () -> Unit) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 8.dp)
      .background(scheme.tertiaryContainer, ContinuousCornerShape(PickerDimens.NoticeRadius))
      .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = noticeText(notice),
      modifier = Modifier.weight(1f).padding(vertical = 8.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = scheme.onTertiaryContainer,
    )
    GalleryChromeIconButton(
      icon = FluidIcons.Close,
      contentDescription = stringResource(R.string.integrations_picker_notice_dismiss),
      onClick = onDismiss,
      tint = scheme.onTertiaryContainer,
    )
  }
}

@Composable
internal fun noticeText(notice: PickerNotice): String {
  val context = LocalContext.current
  return when (notice) {
    is PickerNotice.NasUnreachable -> stringResource(
      when (notice.reason) {
        NasUnreachableReason.OFFLINE -> R.string.integrations_picker_notice_nas_offline
        NasUnreachableReason.METERED -> R.string.integrations_picker_notice_nas_metered
        NasUnreachableReason.UNAVAILABLE -> R.string.integrations_picker_notice_nas_unavailable
      },
    )
    is PickerNotice.TooManyNasOnly ->
      if (notice.bytes > 0) {
        stringResource(
          R.string.integrations_picker_notice_too_many_nas_size,
          notice.count,
          Formatter.formatShortFileSize(context, notice.bytes),
          DocumentPolicy.MAX_NAS_ONLY_ITEMS,
          Formatter.formatShortFileSize(context, DocumentPolicy.MAX_NAS_ONLY_BYTES),
        )
      } else {
        stringResource(
          R.string.integrations_picker_notice_too_many_nas,
          notice.count,
          DocumentPolicy.MAX_NAS_ONLY_ITEMS,
          Formatter.formatShortFileSize(context, DocumentPolicy.MAX_NAS_ONLY_BYTES),
        )
      }
    is PickerNotice.TooMany -> stringResource(R.string.integrations_picker_notice_too_many, notice.max)
    PickerNotice.NothingAvailable -> stringResource(R.string.integrations_picker_notice_nothing)
    is PickerNotice.NoLocation -> stringResource(
      when (notice.stop) {
        ShareStop.NO_SPACE -> R.string.integrations_picker_notice_no_location_space
        ShareStop.TOO_BIG, ShareStop.TOO_MANY -> R.string.integrations_picker_notice_no_location_big
        ShareStop.UNAVAILABLE -> R.string.integrations_picker_notice_no_location_gone
        ShareStop.CANNOT_REMOVE_LOCATION, ShareStop.LOCATION_REMAINS ->
          if (notice.removedFromChoice) R.string.integrations_picker_notice_no_location_removed else R.string.integrations_picker_notice_no_location_format
        else -> R.string.integrations_picker_notice_no_location_failed
      },
    )
  }
}

// --- Stati senza griglia --------------------------------------------------------------------------------------------------

@Composable
private fun PickerBusy(ui: PickerUi, env: PickerEnv, onCancel: () -> Unit) {
  val progress = ui.progress
  val activeId = remember(ui.selected, progress?.done) {
    val list = ui.selected.toList()
    if (list.isEmpty()) null else list[(progress?.done ?: 0).coerceIn(0, list.lastIndex)]
  }
  val activePosition = remember(ui.items, activeId) { if (activeId == null) -1 else ui.items.positionOf(activeId) }
  val previewPhoto: ImageBitmap? = if (activeId != null && activePosition >= 0) {
    val thumb = env.loader.peek(thumbKey(ui.items, activePosition, activeId))
    val placeholder = remember(ui.items, activePosition) {
      ui.items.snapshot.thumbHashAt(ui.items.snapshotIndex(activePosition))?.let { env.placeholders.image(it) }
    }
    thumb ?: placeholder
  } else {
    null
  }

  Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    if (activeId != null) {
      Box(
        modifier = Modifier
          .size(PickerDimens.DeliveryPreviewSize)
          .clip(ContinuousCornerShape(FluidRadius.Card))
          .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
      ) {
        previewPhoto?.let {
          Image(bitmap = it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        // MG-07 (Wave 3, R36): la consegna animata dell'engine sulla miniatura dell'elemento in corso. Un tentativo per elemento: quando la
        // preparazione passa al successivo, l'effetto riparte col suo stato. Senza avanzamento ("Rimuovi la posizione" spento) e' indeterminato.
        val delivery = remember(activeId) { FluidDeliveryThumbnailState() }
        val fraction = progress?.let { if (it.bytesTotal > 0) (it.bytesDone.toFloat() / it.bytesTotal).coerceIn(0f, 1f) else Float.NaN } ?: Float.NaN
        LaunchedEffect(delivery, fraction) { delivery.updateProgress(fraction) }
        FluidDeliveryThumbnailEffect(
          state = delivery,
          photo = previewPhoto,
          placeholder = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
      }
    } else {
      FluidSpinner(size = 32.dp)
    }
    // "Rimuovi la posizione" acceso: si preparano le copie (un video solo-NAS puo' volerci un po'), con l'avanzamento e "Annulla".
    val preparing = progress != null
    Text(
      text = stringResource(if (preparing) R.string.integrations_picker_preparing_title else R.string.integrations_picker_loading_title),
      modifier = Modifier.padding(top = 16.dp),
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Text(
      text = stringResource(if (preparing) R.string.integrations_picker_preparing_detail else R.string.integrations_picker_loading_detail),
      modifier = Modifier.padding(top = 4.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    if (progress != null) {
      Text(
        text = stringResource(R.string.integrations_picker_preparing_count, (progress.done + 1).coerceAtMost(progress.total), progress.total),
        modifier = Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
      )
      val fraction = if (progress.bytesTotal > 0) (progress.bytesDone.toFloat() / progress.bytesTotal).coerceIn(0f, 1f) else 0f
      LinearProgressIndicator(progress = { fraction }, modifier = Modifier.padding(top = 8.dp).widthIn(max = PickerDimens.MessageMaxWidth).fillMaxWidth())
      FluidButton(
        text = stringResource(R.string.integrations_picker_preparing_cancel),
        onClick = onCancel,
        modifier = Modifier.padding(top = 16.dp),
        size = FluidButtonSize.Large,
        style = FluidButtonStyle.Tinted,
      )
    }
  }
}

@Composable
private fun PickerMessage(
  icon: ImageVector,
  tone: GalleryIllustrationTone,
  title: String,
  detail: String,
  action: String?,
  onAction: (() -> Unit)?,
  loading: Boolean = false,
  footnote: String? = null,
  detailBehindInfo: Boolean = false,
) {
  // CS-26 (fase I): la forma comune dello stato (figura e titolo); la frase resta aperta quando e' un'istruzione o un errore, e cosi' la nota;
  // quando e' solo un perche' ([detailBehindInfo], CU-39) sta dietro la «i» sotto il titolo.
  Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.Center,
  ) {
    GalleryFigureState(icon = icon, title = title, tone = tone, fill = false, why = if (detailBehindInfo) detail else null) {
      if (!detailBehindInfo) {
        Text(
          text = detail,
          modifier = Modifier.widthIn(max = PickerDimens.MessageMaxWidth),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
      if (action != null && onAction != null) {
        FluidButton(text = action, onClick = onAction, size = FluidButtonSize.Large, style = FluidButtonStyle.Filled, loading = loading, enabled = !loading)
      }
      if (footnote != null) {
        Text(
          text = footnote,
          modifier = Modifier.widthIn(max = PickerDimens.MessageMaxWidth),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
}

private const val DEFAULT_VERSION_KEY: Long = 1L
