package dev.pampa.mycloudgallery.feature.library.library

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidProgressBar
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PhoneAndroid
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarAction
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryGridNotice
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryStripPeer
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryDeleteLocation
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryDeleteLocationKind
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryDeleteScope
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryDeleteSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetScaffold
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetTone
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryFigureState
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncStatus
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.library.ActionNotice
import dev.pampa.mycloudgallery.feature.library.ActionNoticeCard
import dev.pampa.mycloudgallery.feature.library.R
import dev.pampa.mycloudgallery.feature.library.attempt
import dev.pampa.mycloudgallery.feature.library.countText
import dev.pampa.mycloudgallery.feature.library.familyNoticeAfterHide
import dev.pampa.mycloudgallery.feature.library.grid.MediaGridState
import dev.pampa.mycloudgallery.feature.library.grid.SavedGridPosition
import dev.pampa.mycloudgallery.feature.library.grid.SavedSelection
import dev.pampa.mycloudgallery.feature.library.grid.followViews
import dev.pampa.mycloudgallery.feature.library.photoVideoSummary
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.antigravity.fluidengine.ui.fluid.icons.CleaningServices
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Favorite
import dev.antigravity.fluidengine.ui.fluid.icons.ImageSearch
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.LocationOn
import dev.antigravity.fluidengine.ui.fluid.icons.Lock
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.icons.AddPhotoAlternate
import dev.pampa.mycloudgallery.core.designsystem.icons.FilterAltOff

// I pezzi della Libreria: stati, avvisi, piede, azioni della selezione, fogli, effetti e salvataggio della posizione.
// LibraryScreen.kt li dispone.

// ---------------------------------------------------------------------------------------------
// Scelte ricordate (D4, D16): filtro, stile, livello
// ---------------------------------------------------------------------------------------------

/** Sceglie il filtro rapido e lo ricorda (D16). La griglia resta ancorata allo stesso elemento, se c'e' ancora. */
internal suspend fun LibraryTabState.chooseFilter(filter: LibraryFilter) {
  this.filter = filter
  preferences.setFilter(filter)
}

/** Sceglie lo stile delle celle e lo ricorda (D4). Il cambio resta ancorato. */
internal suspend fun LibraryTabState.chooseStyle(style: GridStyle) {
  grid.style = style
  preferences.setStyle(style)
}

/**
 * Nasconde [ids] e, **solo se la scrittura e' riuscita**, chiude la selezione (R8). Se non riesce (disco pieno, database in
 * errore) la Libreria lo dice e la selezione resta aperta: non si fa credere all'utente che le foto private siano
 * nascoste quando tornano in griglia. Se riesce ma i familiari vedono ancora qualcuno degli elementi (area comune, album condivisi)
 * lo dice (E-H2, D23): Nascosti protegge solo dentro l'app.
 *
 * Cantiere 4 (decisione A3, stile Google Foto): riuscito, subito e senza conferme, con "Annulla" sull'avviso (li riporta nella Libreria). L'avviso
 * dei familiari (E-H2), se c'e', resta quello: e' una cosa che l'utente deve sapere.
 */
internal suspend fun LibraryTabState.hide(requested: Set<MediaId>) {
  val ids = grid.authorizedIds(requested)
  if (ids.isEmpty()) return
  if (attempt { actions.setHidden(ids, true) }) {
    grid.stopSelecting()
    notice = familyNoticeAfterHide(actions, ids) ?: ActionNotice.Hidden(ids.size) {
      if (!attempt { actions.setHidden(ids, false) }) notice = ActionNotice.ShowFailed
    }
  } else {
    notice = ActionNotice.HideFailed
  }
}

/**
 * Condividi: oltre il tetto del selettore di sistema si avvisa senza provarci (I8); se Android non lo apre, lo si dice. Si
 * condivide solo cio' che ha una copia sul telefono (GA-8): se la selezione e' tutta sul NAS si dice come fare, se e' mista
 * parte il selettore con quelli del telefono e si dice quanti non ci sono.
 */
internal fun LibraryTabState.shareSelection(requested: Set<MediaId>) {
  val ids = grid.authorizedIds(requested)
  if (ids.isEmpty()) return
  val limit = commands.shareLimit
  val onPhone = commands.onPhone(ids)
  when {
    onPhone.isEmpty() -> notice = ActionNotice.ShareNasOnly
    onPhone.size > limit -> notice = ActionNotice.ShareTooMany(limit)
    !commands.share(onPhone) -> notice = ActionNotice.ShareFailed
    onPhone.size < ids.size -> notice = ActionNotice.SharePartial(ids.size - onPhone.size)
  }
}

/**
 * Gli effetti della Libreria: le preferenze ricordate entrano nella griglia, il filtro sceglie la vista, i conteggi
 * seguono la vista; in debug, la dimensione della Libreria sintetica scelta per M1.
 */
@Composable
internal fun LibraryEffects(state: LibraryTabState) {
  val grid = state.grid
  LaunchedEffect(state) {
    launch { state.preferences.level.collect { level -> if (!grid.pinching && level != grid.level) grid.level = level } }
    launch { state.preferences.style.collect { style -> grid.style = style } }
    launch { state.preferences.filter.collect { filter -> state.filter = filter } }
    // FAB-7: la selezione si chiude quando l'eliminazione e' andata avanti (risposta positiva del dialogo di sistema, o il foglio "Prima mettilo al
    // sicuro" che porta altrove), non quando si apre il dialogo: se l'utente annulla o preme "Chiudi" la selezione resta.
    launch { state.commands.selectionSettled.collect { grid.stopSelecting() } }
  }
  // Il filtro sceglie la vista dalla timeline: le viste con lo stesso filtro condividono il lavoro del repository.
  // D3 (fase H): a griglia ferma le viste nuove entrano subito; mentre si scorre al piu' una ogni tanto (`followViews`).
  val timeline = state.timeline
  LaunchedEffect(state, timeline, state.filter) {
    timeline?.view(state.filter)?.let { views -> grid.followViews(views) }
  }
  // Il riepilogo in fondo conta la vista mostrata (fuori dal thread principale: 100 mila elementi).
  LaunchedEffect(state, grid.view) {
    val view = grid.view
    val videos = withContext(Dispatchers.Default) {
      var count = 0
      for (i in 0 until view.size) if (view.snapshot.kindAt(view.snapshotIndex(i)) == MediaKind.VIDEO) count++
      count
    }
    state.videoCount = videos
    state.photoCount = view.size - videos
  }
  state.debug?.let { DebugSyntheticSize(it) }
}

/**
 * Solo debug (M1): la dimensione della Libreria sintetica si legge da un file nella cartella dei file esterni dell'app
 * (`files/m1-synthetic-count`, un numero), cosi' P9 la puo' impostare da `adb` senza toccare l'interfaccia; e scegliendola
 * dal menu si scrive li'. Vedi `docs/bench/M1.md`.
 */
@Composable
private fun DebugSyntheticSize(hooks: LibraryDebugHooks) {
  val context = LocalContext.current
  // Prima si legge, poi si scrive: con due effetti separati la scrittura del valore iniziale (la Libreria del telefono,
  // P11) poteva arrivare prima della lettura e cancellare la scelta fatta da `adb`.
  LaunchedEffect(hooks) {
    val wanted = withContext(Dispatchers.IO) { debugMarker(context)?.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() }
    if (wanted != null && wanted > 0) hooks.select(wanted)
    snapshotFlow { hooks.current }.collect { size ->
      withContext(Dispatchers.IO) { runCatching { debugMarker(context)?.writeText(size.toString()) } }
    }
  }
}

private fun debugMarker(context: Context): File? = context.getExternalFilesDir(null)?.let { File(it, DebugMarkerFile) }

/** Il file con cui `adb` sceglie la dimensione della Libreria sintetica in debug (M1). */
const val DebugMarkerFile: String = "m1-synthetic-count"

// ---------------------------------------------------------------------------------------------
// Posizione salvata (E-P18)
// ---------------------------------------------------------------------------------------------

/**
 * Tiene la posizione salvata e la consegna alla griglia una volta, alla prima composizione della pagina: dopo una ricreazione dell'activity e
 * ogni volta che la Libreria torna in vista dopo Cerca o un'altra scheda (lo stato della pagina sta nel `SaveableStateHolder` dello scaffold, K3a).
 * Se applicarla lo decide la griglia (`MediaGridState.restorePosition`): una griglia viva gia' in quella posizione non si sposta (K6, GS-10).
 */
@Stable
internal class PositionKeeper(private var saved: SavedGridPosition?) {
  fun restoreOnce(grid: MediaGridState) {
    val position = saved ?: return
    saved = null
    grid.restorePosition(position)
  }
}

/**
 * Tiene la selezione salvata finche' la vista ha degli elementi, poi la consegna alla griglia una volta (Fase 10, P4, D14, E-T8). Aspetta la vista perche' `GridEffects` toglie dalla
 * selezione chi non e' nella vista: rimessa a vista ancora vuota, sparirebbe subito.
 */
@Stable
internal class SelectionKeeper(private var saved: SavedSelection?) {
  suspend fun restoreWhenReady(grid: MediaGridState) {
    val selection = saved ?: return
    snapshotFlow { grid.view.size > 0 || grid.selectionDismissals != 0 }.first { it }
    saved = null
    if (grid.selectionDismissals == 0 && !grid.selecting) grid.restoreSelection(selection)
  }
}

/**
 * Il salvataggio della selezione (E-T8): la modalita' selezione e gli id, fino a [SavedSelection.MAX_IDS]; oltre, o con tutta la vista selezionata, il solo "tutti". Una prima
 * voce booleana, poi gli id come testo.
 */
internal fun selectionSaver(grid: MediaGridState): Saver<SelectionKeeper, Any> = Saver(
  save = { _ -> grid.saveSelection()?.let { saved -> ArrayList<Any>(saved.ids.size + 1).apply { add(saved.all); addAll(saved.ids) } } },
  restore = { value ->
    val list = value as? List<*>
    val all = list?.getOrNull(0) as? Boolean
    if (list == null || all == null) {
      SelectionKeeper(null)
    } else {
      SelectionKeeper(SavedSelection(ids = list.drop(1).filterIsInstance<String>(), all = all))
    }
  },
)

/** Il salvataggio della posizione come elemento ancorato + scostamento (mai come indice). */
internal fun positionSaver(grid: MediaGridState): Saver<PositionKeeper, Any> = Saver(
  save = { _ ->
    grid.savePosition()?.let { arrayListOf(it.mediaId, it.fy, it.screenFraction, it.atNewest) }
  },
  restore = { value ->
    val list = value as? List<*> ?: return@Saver PositionKeeper(null)
    val id = list.getOrNull(0) as? String
    val fy = list.getOrNull(1) as? Float
    val fraction = list.getOrNull(2) as? Float
    val atNewest = list.getOrNull(3) as? Boolean
    if (id == null || fy == null || fraction == null || atNewest == null) PositionKeeper(null) else PositionKeeper(SavedGridPosition(id, fy, fraction, atNewest))
  },
)

// ---------------------------------------------------------------------------------------------
// Stati (§2.4)
// ---------------------------------------------------------------------------------------------

/**
 * I filtri rapidi del menu della vista, nell'ordine in cui compaiono: tutti, "Documenti" compreso (Fase 6, P8, D34). Fase 7 (P0, D24):
 * "Modificate" ([LibraryFilter.EDITED]) e' una pagina dell'Utility, non un chip della Libreria: resta fuori (lo decide P8). Fase grafica (G2b):
 * Fotocamera e Messaggistica sono voci della scheda Album e delle Raccolte, non chip: restano fuori anche loro (il chip "WhatsApp" resta).
 */
internal val QuickFilters: List<LibraryFilter> =
  LibraryFilter.entries.filter { it != LibraryFilter.EDITED && it != LibraryFilter.CAMERA && it != LibraryFilter.MESSAGING }

@Composable
internal fun filterLabel(filter: LibraryFilter): String = stringResource(
  when (filter) {
    LibraryFilter.ALL -> R.string.library_filter_all
    LibraryFilter.WITHOUT_SCREENSHOTS_AND_WHATSAPP -> R.string.library_filter_no_screenshots_whatsapp
    LibraryFilter.SCREENSHOTS -> R.string.library_filter_screenshots
    LibraryFilter.WHATSAPP -> R.string.library_filter_whatsapp
    LibraryFilter.VIDEOS -> R.string.library_filter_videos
    LibraryFilter.FAVORITES -> R.string.library_filter_favorites
    LibraryFilter.DOCUMENTS -> R.string.library_filter_documents
    LibraryFilter.EDITED -> R.string.library_filter_edited
    LibraryFilter.CAMERA -> R.string.library_filter_camera
    LibraryFilter.MESSAGING -> R.string.library_filter_messaging
  },
)

/**
 * Gli stati della Libreria senza griglia (I4, fase I: «l'app parla troppo»): **una figura, un titolo, il tasto**. Niente paragrafi:
 * la figura dice il caso (la galleria, il lucchetto, il filtro spento), il titolo lo nomina in poche parole, il tasto lo risolve.
 */
@Composable
private fun LibraryFigureState(
  icon: ImageVector,
  title: String,
  modifier: Modifier = Modifier,
  tone: GalleryIllustrationTone = GalleryIllustrationTone.Brand,
  below: (@Composable () -> Unit)? = null,
) {
  // La forma comune di core-designsystem (fase I: una sola forma di stato vuoto), nata qui.
  GalleryFigureState(icon = icon, title = title, modifier = modifier, tone = tone, action = below)
}

/**
 * Nessun permesso: il lucchetto, che cosa serve e il tasto che lo risolve (la richiesta parte solo da un tocco). Lo stato del NAS e
 * del backup non sta piu' qui sotto (B2 della beta): lo dice la nuvola in alto.
 */
@Composable
internal fun LibraryPermissionState(onAllow: () -> Unit, modifier: Modifier = Modifier) {
  LibraryFigureState(
    icon = FluidIcons.Lock,
    title = stringResource(R.string.library_permission_title),
    tone = GalleryIllustrationTone.Danger,
    modifier = modifier,
  ) {
    FluidButton(text = stringResource(R.string.library_permission_action), onClick = onAllow, size = FluidButtonSize.Large)
  }
}

/** La Libreria vuota (accesso completo, niente da mostrare): la figura della galleria e il titolo. */
@Composable
internal fun LibraryEmptyState(modifier: Modifier = Modifier) {
  LibraryFigureState(icon = FluidIcons.PhotoLibrary, title = stringResource(R.string.library_empty_title), modifier = modifier)
}

/** La prima lettura con la Libreria ancora vuota: la figura, il titolo e a che punto si e' (la barra e il numero). */
@Composable
internal fun LibraryFirstReadState(progress: SyncStatus.Scanning?, modifier: Modifier = Modifier) {
  LibraryFigureState(icon = FluidIcons.PhotoLibrary, title = stringResource(R.string.library_first_read_title), modifier = modifier) {
    progress?.let { FirstReadProgress(it) }
  }
}

/** Un filtro senza risultati: il filtro spento, il titolo e "Mostra tutto" (§2.4, D16). */
@Composable
internal fun LibraryFilterEmptyState(filter: LibraryFilter, onShowAll: () -> Unit, modifier: Modifier = Modifier) {
  val title = stringResource(
    when (filter) {
      LibraryFilter.SCREENSHOTS -> R.string.library_filter_empty_screenshots
      LibraryFilter.WHATSAPP -> R.string.library_filter_empty_whatsapp
      LibraryFilter.VIDEOS -> R.string.library_filter_empty_videos
      LibraryFilter.FAVORITES -> R.string.library_filter_empty_favorites
      LibraryFilter.DOCUMENTS -> R.string.library_filter_empty_documents
      LibraryFilter.EDITED -> R.string.library_filter_empty_edited
      LibraryFilter.CAMERA -> R.string.library_filter_empty_camera
      LibraryFilter.MESSAGING -> R.string.library_filter_empty_messaging
      LibraryFilter.WITHOUT_SCREENSHOTS_AND_WHATSAPP, LibraryFilter.ALL -> R.string.library_filter_empty_no_screenshots_whatsapp
    },
  )
  LibraryFigureState(icon = FluidIcons.FilterAltOff, title = title, modifier = modifier) {
    FluidButton(text = stringResource(R.string.library_filter_show_all), onClick = onShowAll, size = FluidButtonSize.Large, style = FluidButtonStyle.Tinted)
  }
}

@Composable
private fun FirstReadProgress(scanning: SyncStatus.Scanning) {
  val total = scanning.total
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(ProgressGap),
  ) {
    if (total != null && total > 0) {
      FluidProgressBar(progress = { scanning.done.toFloat() / total })
      Text(
        text = stringResource(R.string.library_first_read_progress, GalleryNumbers.format(scanning.done), GalleryNumbers.format(total)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Text(
        text = countText(R.plurals.library_first_read_progress_unknown, scanning.done),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * In fondo alla lista, sotto i piu' recenti: il riepilogo e l'avanzamento della prima lettura. Le tre voci di stato (la rete, il NAS,
 * il backup) che stavano qui sotto **non ci sono piu'** (B2 della beta, lista dell'utente del 31/10): le dice la nuvola in alto.
 */
@Composable
internal fun LibraryFooter(state: LibraryTabState, phone: LibraryPhoneStatus) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = GalleryDimens.Gutter, vertical = FooterPadding),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(ProgressGap),
  ) {
    Text(
      text = photoVideoSummary(state.photoCount, state.videoCount),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    phone.firstRead?.let { Column(modifier = Modifier.widthIn(max = StateTextMaxWidth)) { FirstReadProgress(it) } }
  }
}

/** Se [LibraryNotices] mostra qualcosa: serve a chi misura la loro altezza per sapere quando e' tornata a zero. */
internal fun hasNotices(phone: LibraryPhoneStatus, notice: ActionNotice?, share: LibraryShare = LibraryShare.Idle): Boolean =
  phoneHasNotices(phone) || notice != null || share is LibraryShare.Preparing

/** La parte di [hasNotices] che viene dal telefono: la Libreria la deriva da sola, senza ricomporre a ogni passo della lettura. */
internal fun phoneHasNotices(phone: LibraryPhoneStatus): Boolean = phone.access == MediaAccess.PARTIAL || phone.pendingLocation > 0

/**
 * Gli avvisi sotto la barra: accesso parziale (E-P1), foto in attesa del permesso della posizione (E-P21) e, in cima, l'azione
 * dell'utente che non e' riuscita o non e' partita ([notice], R8 e I8) e la condivisione senza posizione che si prepara ([share], R4).
 */
@Composable
internal fun LibraryNotices(
  phone: LibraryPhoneStatus,
  commands: LibraryCommands,
  backdrop: GlassBackdropState,
  modifier: Modifier = Modifier,
  notice: ActionNotice? = null,
  onDismissNotice: () -> Unit = {},
  share: LibraryShare = LibraryShare.Idle,
) {
  if (!hasNotices(phone, notice, share)) return
  val partial = phone.access == MediaAccess.PARTIAL
  val pending = phone.pendingLocation > 0
  val partialTitle = stringResource(R.string.library_partial_title)
  val partialAction = stringResource(R.string.library_partial_action)
  val pendingTitle = countText(R.plurals.library_pending_title, phone.pendingLocation)
  val pendingAction = stringResource(R.string.library_pending_action)
  // CU-40 (fase I): le due strisce insieme hanno la stessa forma (il tasto accanto per tutte e due, o sotto per tutte e due).
  val partialPeers = if (pending) listOf(GalleryStripPeer(pendingTitle, pendingAction)) else emptyList()
  val pendingPeers = if (partial) listOf(GalleryStripPeer(partialTitle, partialAction)) else emptyList()
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(NoticeSpacing), horizontalAlignment = Alignment.CenterHorizontally) {
    if (share is LibraryShare.Preparing) LibraryShareNotice(share = share, backdrop = backdrop, onCancel = commands::cancelShare)
    if (notice != null) ActionNoticeCard(notice = notice, backdrop = backdrop, onDismiss = onDismissNotice)
    if (partial) {
      GalleryGridNotice(
        icon = FluidIcons.PhotoLibrary,
        title = partialTitle,
        message = "",
        backdrop = backdrop,
        actionLabel = partialAction,
        onAction = { commands.requestMediaAccess() },
        family = GalleryIconFamily.Photos,
        peers = partialPeers,
      )
    }
    if (pending) {
      GalleryGridNotice(
        icon = FluidIcons.LocationOn,
        title = pendingTitle,
        message = "",
        backdrop = backdrop,
        actionLabel = pendingAction,
        onAction = { commands.requestMediaLocation() },
        family = GalleryIconFamily.Places,
        peers = pendingPeers,
      )
    }
  }
}

/** I callback della barra possono sopravvivere a una revoca. La selezione si legge al comando. */
private fun MediaGridState.withSelection(command: (Set<MediaId>) -> Unit): () -> Unit = {
  val ids = authorizedIds(selection.selected.value.ids)
  if (ids.isNotEmpty()) command(ids)
}

/** Il lancio della coroutine può a sua volta seguire una revoca. Vale anche per il menu della singola cella. */
internal suspend fun LibraryTabState.favorite(requested: Set<MediaId>, on: Boolean) {
  val ids = grid.authorizedIds(requested)
  if (ids.isNotEmpty() && !attempt { actions.setFavorite(ids, on) }) notice = ActionNotice.FavoriteFailed
}

/**
 * Le azioni della selezione, nella barra al posto della pillola (§2.4, D13): Condividi, Preferito, Nascondi, Elimina dal
 * telefono (D14, solo dove il cestino di sistema c'e'). Con niente di selezionato le azioni sono spente.
 */
@Composable
internal fun selectionActions(
  state: LibraryTabState,
  onDelete: () -> Unit,
  onHideGroups: () -> Unit,
): List<GalleryBarAction> {
  val grid = state.grid
  val scope = rememberCoroutineScope()
  val selected by grid.selection.selected.collectAsState()
  val any = !selected.isEmpty
  // Anche la vista e' una chiave: un preferito cambiato ripubblica l'indice e l'azione deve dire l'opposto.
  val view = grid.authorizedView
  val allFavorite = remember(selected, view) { selected.ids.isNotEmpty() && selected.ids.all { grid.isFavorite(it) } }
  val actions = buildList {
    add(GalleryBarAction(FluidIcons.IosShare, stringResource(R.string.library_action_share), { state.shareSelection(grid.selection.selected.value.ids) }, enabled = any))
    add(
      GalleryBarAction(
        icon = if (allFavorite) FluidIcons.Filled.Favorite else FluidIcons.Favorite,
        contentDescription = stringResource(if (allFavorite) R.string.library_action_unfavorite else R.string.library_action_favorite),
        onClick = grid.withSelection { ids ->
          scope.launch { state.favorite(ids, !allFavorite) }
        },
        enabled = any,
      ),
    )
    add(
      GalleryBarAction(
        icon = FluidIcons.VisibilityOff,
        contentDescription = stringResource(R.string.library_action_hide),
        onClick = grid.withSelection { ids ->
          // P5/P11: nascondere la copertina di un gruppo nasconde tutto il gruppo; prima lo si dice (foglio).
          if (grid.hiddenWithGroups(ids) > ids.size) {
            onHideGroups()
          } else {
            scope.launch { state.hide(ids) }
          }
        },
        enabled = any,
      ),
    )
    // Fase 7 (P10, P13, D35): "Aggiungi ad album" per i media scelti; la scelta dell'album (e, per un condiviso, la conferma col conteggio) la
    // mostra `:app` sopra la Libreria. Un album personale non sposta niente; i nascosti non sono nella Libreria.
    if (state.commands.canAddToAlbum) {
      add(
        GalleryBarAction(
          FluidIcons.AddPhotoAlternate,
          stringResource(R.string.library_action_add_to_album),
          grid.withSelection { ids ->
            state.commands.addToAlbum(ids)
            grid.stopSelecting()
          },
          enabled = any,
        ),
      )
    }
    // Correzioni F (TS-4, D30): "Trova simili" dalla selezione. Cerca i media vicini al centroide di quelli scelti e apre i risultati in Cerca; niente si scrive.
    // Oltre il tetto lo dice senza partire; se nessuna foto scelta e' ancora stata analizzata lo dice, invece di aprire una ricerca vuota.
    if (state.commands.canFindSimilar) {
      add(
        GalleryBarAction(
          FluidIcons.ImageSearch,
          stringResource(R.string.library_action_find_similar),
          grid.withSelection { ids ->
            val limit = state.commands.findSimilarLimit
            if (ids.size > limit) {
              state.notice = ActionNotice.SimilarTooMany(limit)
            } else {
              when (state.commands.findSimilar(ids)) {
                SimilarSelectionOutcome.STARTED -> grid.stopSelecting()
                SimilarSelectionOutcome.NOT_ANALYZED -> state.notice = ActionNotice.SimilarNotAnalyzed
              }
            }
          },
          enabled = any,
        ),
      )
    }
    // Cantiere 7 (Wave 2D): "Rendi disponibile sul telefono" per i media scelti che sono solo sul NAS (una copia nella galleria del telefono, senza
    // doppioni). Se hanno gia' tutti una copia sul telefono lo si dice, invece di non fare niente.
    if (state.commands.canMakeAvailableOnPhone) {
      add(
        GalleryBarAction(
          FluidIcons.PhoneAndroid,
          stringResource(R.string.library_action_make_available),
          grid.withSelection { ids ->
            val nasOnly = ids - state.commands.onPhone(ids)
            if (nasOnly.isEmpty()) {
              state.notice = ActionNotice.AlreadyOnPhone
            } else {
              state.commands.makeAvailableOnPhone(nasOnly)
              grid.stopSelecting()
            }
          },
          enabled = any,
        ),
      )
    }
    // Fase 5B (P14, D21): "Libera spazio" per i media scelti, solo quelli con una copia sul telefono; la pagina verifica e conferma.
    if (state.commands.canFreeSpace) {
      add(
        GalleryBarAction(
          FluidIcons.CleaningServices,
          stringResource(R.string.library_action_free_space),
          grid.withSelection { ids ->
            val onPhone = state.commands.onPhone(ids)
            if (onPhone.isEmpty()) {
              state.notice = ActionNotice.DeleteNasOnly
            } else {
              state.commands.freeSpace(onPhone)
              grid.stopSelecting()
            }
          },
          enabled = any,
        ),
      )
    }
    if (state.commands.canDeleteFromPhone) {
      add(
        GalleryBarAction(
          FluidIcons.Delete,
          stringResource(R.string.library_action_delete),
          // Oltre il tetto di una richiesta di sistema non si apre nemmeno il foglio: si dice subito quanti se ne possono (I8). Se non c'e'
          // niente sul telefono nemmeno (GA-8): da qui non c'e' niente da eliminare.
          grid.withSelection { ids ->
            val onPhone = state.commands.onPhone(ids)
            when {
              onPhone.isEmpty() -> state.notice = ActionNotice.DeleteNasOnly
              onPhone.size > state.commands.deleteLimit -> state.notice = ActionNotice.DeleteTooMany(state.commands.deleteLimit)
              else -> onDelete()
            }
          },
          destructive = true,
          enabled = any,
        ),
      )
    }
  }
  return actions
}

/**
 * "Elimina dal telefono" sulla selezione di adesso, da qualunque parte arrivi (la barra delle azioni, il tasto Canc, l'azione della cella per
 * TalkBack). 5B I3 (decisione dell'utente, G2): con il backup attivo ([LibraryCommands.deletesThroughSafeSheet]) passa dal foglio della 5B
 * "Prima mettilo al sicuro", lo stesso del viewer, per i soli media con una copia sul telefono. FAB-7: la selezione **resta** finche' l'utente non
 * va avanti dal foglio ("Continua" o il cestino dopo l'avviso: [LibraryCommands.selectionSettled]); se preme "Chiudi" la ritrova com'era. Il foglio
 * sta alla radice, e il seguito e' suo. Altrimenti [openSheet] apre il foglio di sempre ([LibraryDeleteSheet]).
 */
internal fun requestPhoneDelete(state: LibraryTabState, openSheet: () -> Unit) {
  val commands = state.commands
  val grid = state.grid
  val ids = grid.authorizedIds(grid.selection.selected.value.ids)
  if (ids.isEmpty()) return
  if (!commands.deletesThroughSafeSheet) {
    openSheet()
    return
  }
  val onPhone = commands.onPhone(ids)
  if (onPhone.isEmpty()) {
    state.notice = ActionNotice.DeleteNasOnly
    return
  }
  commands.deleteFromPhoneSafely(onPhone)
}

/**
 * Il foglio "Elimina dal telefono" (D14): un posto solo, il telefono, e l'avviso che sul NAS non c'e' ancora una copia **solo per i media che
 * non sono al sicuro** (D-B1: prima l'avviso era fisso e diceva il falso per foto gia' al sicuro). Con una selezione mista lo dice con i numeri.
 */
@Composable
internal fun LibraryDeleteSheet(visible: Boolean, state: LibraryTabState, onDismiss: () -> Unit) {
  // Wave A1: il foglio sta sempre alla radice della Libreria, e ogni tocco in selezione cambia la selezione. Mai aperto non compone niente; chiuso
  // non la legge ne' la scorre (`onPhone`, i flag dell'indice): tiene i fatti dell'ultima apertura, cosi' il testo non cambia mentre esce.
  val facts = rememberFactsWhileVisible(visible) { deleteFactsNow(state) } ?: return
  var scope by remember { mutableStateOf(GalleryDeleteScope.PhoneOnly) }
  // GA-8: il foglio conta e tocca solo i media che hanno una copia sul telefono; gli altri, solo sul NAS, restano dove sono e lo dice.
  val onPhone = facts.onPhone
  if (onPhone.isEmpty()) {
    if (visible) LaunchedEffect(state) { onDismiss() }
    return
  }
  val nasLeft = facts.nasLeft
  val unsafe = facts.unsafe
  // K4: con dei video nella selezione il titolo non dice "foto" ma "elementi" (e il dettaglio parla al maschile).
  val hasVideo = facts.hasVideo
  val phoneDetail = deletePhoneDetail(total = onPhone.size, unsafe = unsafe, items = hasVideo)
  val nasLeftDetail = if (nasLeft > 0) pluralStringResource(R.plurals.library_delete_nas_left, nasLeft, GalleryNumbers.format(nasLeft)) else null
  GalleryDeleteSheet(
    visible = visible,
    count = onPhone.size,
    scope = scope,
    onScopeChange = { scope = it },
    locations = listOf(
      GalleryDeleteLocation(
        title = stringResource(R.string.library_delete_location_phone),
        kind = GalleryDeleteLocationKind.Phone,
        detail = if (nasLeftDetail != null) "$phoneDetail $nasLeftDetail" else phoneDetail,
      ),
    ),
    onConfirm = {
      // Se la richiesta di sistema non parte la selezione resta aperta e lo si dice (I8). FAB-7: se parte, la selezione resta fino alla risposta
      // positiva del dialogo ([LibraryCommands.selectionSettled]): annullando li' non si perde la scelta.
      // Mai aggiungere media entrati dopo l'apertura del foglio, né conservare quelli usciti o revocati.
      val confirmed = state.grid.authorizedIds(onPhone).intersect(state.grid.selection.selected.value.ids)
      val failed = confirmed.isNotEmpty() && !state.commands.deleteFromPhone(confirmed)
      onDismiss()
      if (failed) state.notice = ActionNotice.DeleteFailed
    },
    onDismissRequest = onDismiss,
    scopes = listOf(GalleryDeleteScope.PhoneOnly),
    title = if (hasVideo) deleteItemsTitle(onPhone.size) else null,
  )
}

/** Cio' che il foglio "Elimina dal telefono" dice e tocca, letto dalla selezione a foglio aperto. */
internal class DeleteSheetFacts(val onPhone: Set<MediaId>, val nasLeft: Int, val unsafe: Int, val hasVideo: Boolean)

/** Cio' che il foglio "Nascondi" dei gruppi dice e tocca, letto dalla selezione a foglio aperto. */
internal class HideSheetFacts(val ids: Set<MediaId>, val total: Int)

/**
 * Wave A1: i fatti di un foglio che sta sempre in composizione ma si apre di rado. Null finche' il foglio non si e' mai aperto (chi chiama non
 * compone niente). A foglio aperto [read] gira, e con lui le sue letture della selezione e della vista; a foglio chiuso non gira (le sue
 * raccolte si fermano) e resta l'ultima risposta, per l'uscita animata e per la prossima apertura, che rilegge.
 */
@Composable
internal fun <T : Any> rememberFactsWhileVisible(visible: Boolean, read: @Composable () -> T): T? {
  val last = remember { arrayOfNulls<Any>(1) }
  if (visible) {
    val now = read()
    last[0] = now
    return now
  }
  @Suppress("UNCHECKED_CAST")
  return last[0] as T?
}

@Composable
private fun deleteFactsNow(state: LibraryTabState): DeleteSheetFacts {
  val grid = state.grid
  val selected by grid.selection.selected.collectAsState()
  // D-B1: la vista è una chiave anche per i flag di sicurezza a foglio aperto.
  return remember(selected, grid.authorizedView) {
    val ids = grid.authorizedIds(selected.ids)
    val onPhone = state.commands.onPhone(ids)
    DeleteSheetFacts(
      onPhone = onPhone,
      nasLeft = ids.size - onPhone.size,
      unsafe = grid.unsafeAmong(onPhone),
      hasVideo = grid.hasVideoAmong(onPhone),
    )
  }
}

@Composable
private fun hideFactsNow(state: LibraryTabState): HideSheetFacts {
  val grid = state.grid
  val selected by grid.selection.selected.collectAsState()
  return remember(selected, grid.authorizedView) {
    val ids = grid.authorizedIds(selected.ids)
    HideSheetFacts(ids = ids, total = grid.hiddenWithGroups(ids))
  }
}

/** K4: il titolo del foglio quando nella selezione c'e' almeno un video: "Eliminare N elementi?" (un solo elemento: "Eliminare questo elemento?"). */
@Composable
internal fun deleteItemsTitle(count: Int): String = pluralStringResource(R.plurals.library_delete_title_items, count, GalleryNumbers.format(count))

/** K4: se fra [ids] c'e' almeno un video. Stessa chiave di [unsafeAmong]: un id che non e' nell'indice corrente non conta. */
internal fun MediaGridState.hasVideoAmong(ids: Set<MediaId>): Boolean {
  val snapshot = authorizedView.snapshot
  return ids.any { id ->
    val index = snapshot.indexOf(id)
    index >= 0 && snapshot.kindAt(index) == MediaKind.VIDEO
  }
}

/**
 * D-B1: quanti fra [ids] (media con una copia sul telefono) **non** sono al sicuro sul NAS, dai flag dell'indice (`CellFlags.SAFE`, lo stesso
 * segno della cella: copia nell'area privata riletta e verificata qui, D8). Un id che non e' nell'indice corrente conta come non al sicuro: nel
 * dubbio l'avviso c'e', mai il contrario.
 */
internal fun MediaGridState.unsafeAmong(ids: Set<MediaId>): Int {
  val snapshot = authorizedView.snapshot
  return ids.count { id ->
    val index = snapshot.indexOf(id)
    index < 0 || !CellFlags.has(snapshot.flagsAt(index), CellFlags.SAFE)
  }
}

/**
 * La frase del posto "Telefono" nel foglio "Elimina dal telefono" (D-B1, E-D14): [total] media sul telefono, [unsafe] senza una copia al sicuro.
 * Tutti al sicuro: lo dice e basta. Nessuno al sicuro: l'avviso di sempre, con "prima mettilo al sicuro". Misti: con i numeri ("2 di 5").
 */
@Composable
internal fun deletePhoneDetail(total: Int, unsafe: Int, items: Boolean = false): String = when {
  // [items]: il titolo dice "elementi" (c'e' un video) e le frasi parlano al maschile; altrimenti "foto", al femminile.
  unsafe <= 0 -> pluralStringResource(if (items) R.plurals.library_delete_phone_safe_items else R.plurals.library_delete_phone_safe, total)
  unsafe >= total -> pluralStringResource(if (items) R.plurals.library_delete_phone_unsafe_all_items else R.plurals.library_delete_phone_unsafe_all, total)
  else -> pluralStringResource(
    if (items) R.plurals.library_delete_phone_unsafe_some_items else R.plurals.library_delete_phone_unsafe_some,
    unsafe,
    GalleryNumbers.format(unsafe),
    GalleryNumbers.format(total),
  )
}

/**
 * Il foglio "Nascondi" quando la selezione contiene la copertina di un gruppo (raffica, RAW+JPEG): nel catalogo il
 * nascosto vale per tutto il gruppo (E-H1, nota di P5), quindi il foglio dice quanti elementi spariscono davvero.
 */
@Composable
internal fun LibraryHideGroupSheet(visible: Boolean, state: LibraryTabState, onDismiss: () -> Unit) {
  // Wave A1: come [LibraryDeleteSheet], chiuso non legge la selezione e non conta i gruppi.
  val facts = rememberFactsWhileVisible(visible) { hideFactsNow(state) } ?: return
  val scope = rememberCoroutineScope()
  val total = facts.total
  val title = countText(R.plurals.library_hide_group_title, total)
  GalleryConfirmSheet(visible = visible, onDismissRequest = onDismiss, paneTitle = title) {
    GallerySheetScaffold(
      icon = FluidIcons.VisibilityOff,
      tone = GallerySheetTone.Caution,
      title = title,
      message = stringResource(R.string.library_hide_group_message),
      actions = {
        FluidButton(
          text = stringResource(R.string.library_action_hide),
          onClick = {
            val ids = facts.ids.intersect(state.grid.selection.selected.value.ids)
            onDismiss()
            scope.launch { state.hide(ids) }
          },
          size = FluidButtonSize.Large,
          fillWidth = true,
        )
        FluidButton(
          text = stringResource(R.string.library_hide_group_cancel),
          onClick = onDismiss,
          style = FluidButtonStyle.Tinted,
          size = FluidButtonSize.Large,
          fillWidth = true,
        )
      },
    )
  }
}

/**
 * Quanti media nasconde davvero nascondere [ids]: una copertina porta con se' tutto il suo gruppo (`groupSizeAt`).
 * Un id che non e' nell'indice corrente conta per uno.
 */
internal fun MediaGridState.hiddenWithGroups(ids: Set<MediaId>): Int {
  val snapshot = authorizedView.snapshot
  return ids.sumOf { id ->
    val index = snapshot.indexOf(id)
    if (index >= 0) snapshot.groupSizeAt(index).coerceAtLeast(1) else 1
  }
}

/** Se [id] e' un preferito (dai flag dell'indice). */
internal fun MediaGridState.isFavorite(id: MediaId): Boolean {
  // L'indice piu' recente (la vista corrente): un preferito appena cambiato ripubblica l'indice con lo stesso ordine.
  // La posizione si cerca **in questo indice** (FAB-2): `indexOf` della griglia risponde per l'indice mostrato, che con una foto arrivata in
  // cima durante la selezione e' scalato di una riga rispetto a questo, e si leggerebbero i flag della foto accanto.
  val snapshot = authorizedView.snapshot
  val index = snapshot.indexOf(id)
  return index >= 0 && CellFlags.has(snapshot.flagsAt(index), CellFlags.FAVORITE)
}

private val StateTextMaxWidth = 340.dp
private val ProgressGap = 6.dp
private val FooterPadding = 16.dp
private val NoticeSpacing = 8.dp
