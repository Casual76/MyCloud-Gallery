package dev.pampa.mycloudgallery.feature.library.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.FluidContextAction
import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Favorite
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.a11y.GalleryLiveAnnouncement
import dev.pampa.mycloudgallery.core.designsystem.grid.GalleryCellCustomAction
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.library.ActionNotice
import dev.pampa.mycloudgallery.feature.library.R
import dev.pampa.mycloudgallery.feature.library.countText
import dev.pampa.mycloudgallery.feature.library.grid.MediaGridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Fase 10, P8 (D23, E-AC7, E-AC9): le azioni di una cella al posto dei gesti, per TalkBack e Switch Access. Fanno quello che fa la
// barra delle azioni della selezione, ma su **un** media: nessuna scorciatoia nuova, nessuna scrittura che la barra non faccia gia'.
// "Elimina" non elimina niente da sola: seleziona quel media e apre lo stesso foglio di conferma ("Elimina 1 elemento dal telefono").

/** Le etichette delle azioni di una cella, risolte una volta e riusate a ogni aggiornamento della semantica. */
internal class LibraryCellLabels(
  val favorite: String,
  val unfavorite: String,
  val share: String,
  val hide: String,
  val delete: String,
  /** Wave B1: «Seleziona», la prima voce del menu rapido della cella (non un'azione di TalkBack: la cella ha gia' il suo tocco per selezionare). */
  val select: String = "",
)

@Composable
internal fun rememberLibraryCellLabels(): LibraryCellLabels {
  val favorite = stringResource(R.string.cell_action_favorite)
  val unfavorite = stringResource(R.string.cell_action_unfavorite)
  val share = stringResource(R.string.cell_action_share)
  val hide = stringResource(R.string.cell_action_hide)
  val delete = stringResource(R.string.cell_action_delete)
  val select = stringResource(R.string.grid_action_select)
  return remember(favorite, unfavorite, share, hide, delete, select) { LibraryCellLabels(favorite, unfavorite, share, hide, delete, select) }
}

/** Che cosa fa un'azione di una cella: decide l'icona e il colore nel menu rapido. */
internal enum class LibraryCellActionKind { Favorite, Unfavorite, Share, Hide, Delete }

/** Un'azione su un media: la stessa per TalkBack ([libraryCellActions]) e per il menu rapido ([libraryCellMenu]). */
internal class LibraryCellAction(val kind: LibraryCellActionKind, val label: String, val run: () -> Unit)

/**
 * Le azioni del media [id]: Preferito (o Togli dai preferiti), Condividi, Nascondi e, dove il cestino di sistema c'e', Elimina dal telefono.
 * [onDelete] e [onHideGroups] aprono i fogli della Libreria, che leggono la selezione.
 */
internal fun libraryCellActionList(
  state: LibraryTabState,
  id: MediaId,
  labels: LibraryCellLabels,
  scope: CoroutineScope,
  onDelete: () -> Unit,
  onHideGroups: () -> Unit,
  favorite: Boolean = state.grid.isFavorite(id),
): List<LibraryCellAction> {
  val grid = state.grid
  val ids = setOf(id)
  return buildList {
    add(
      LibraryCellAction(
        if (favorite) LibraryCellActionKind.Unfavorite else LibraryCellActionKind.Favorite,
        if (favorite) labels.unfavorite else labels.favorite,
      ) {
        scope.launch { state.favorite(ids, !favorite) }
      },
    )
    add(LibraryCellAction(LibraryCellActionKind.Share, labels.share) { state.shareSelection(ids) })
    add(
      LibraryCellAction(LibraryCellActionKind.Hide, labels.hide) {
        // Come dalla barra: nascondere la copertina di un gruppo nasconde tutto il gruppo, e prima lo si dice.
        if (grid.hiddenWithGroups(ids) > ids.size) {
          selectOnly(grid, id)
          onHideGroups()
        } else {
          scope.launch { state.hide(ids) }
        }
      },
    )
    if (state.commands.canDeleteFromPhone) {
      add(
        LibraryCellAction(LibraryCellActionKind.Delete, labels.delete) {
          if (state.commands.onPhone(ids).isEmpty()) {
            state.notice = ActionNotice.DeleteNasOnly
          } else {
            selectOnly(grid, id)
            onDelete()
          }
        },
      )
    }
  }
}

/**
 * Le azioni personalizzate del media [id] per TalkBack e Switch Access ([libraryCellActionList]). Si costruiscono a ogni aggiornamento della semantica,
 * anche scorrendo: [favorite] lo legge la griglia alla posizione che ha già.
 */
internal fun libraryCellActions(
  state: LibraryTabState,
  id: MediaId,
  favorite: Boolean,
  labels: LibraryCellLabels,
  scope: CoroutineScope,
  onDelete: () -> Unit,
  onHideGroups: () -> Unit,
): List<GalleryCellCustomAction> =
  libraryCellActionList(state, id, labels, scope, onDelete, onHideGroups, favorite).map { action -> GalleryCellCustomAction(action.label) { action.run(); true } }

/**
 * Wave B1 (R38): il menu contestuale rapido del media [id] (la pressione lunga ferma sulla cella, fuori dalla selezione; `GridCellMenu`).
 * «Seleziona» entra in selezione con la cella (quello che faceva la pressione lunga), poi le stesse azioni di TalkBack sullo stesso media,
 * Elimina in fondo, in una sezione sua e col colore dell'errore. Nessuna scrittura nuova: Elimina apre il solito foglio di conferma.
 */
internal fun libraryCellMenu(
  state: LibraryTabState,
  id: MediaId,
  labels: LibraryCellLabels,
  scope: CoroutineScope,
  onDelete: () -> Unit,
  onHideGroups: () -> Unit,
): List<FluidContextAction> = buildList {
  val grid = state.grid
  add(
    FluidContextAction(label = labels.select, icon = FluidIcons.CheckCircle) {
      if (!grid.selecting) grid.startSelecting()
      if (id !in grid.selection.selected.value.ids) grid.selection.toggle(id)
    },
  )
  libraryCellActionList(state, id, labels, scope, onDelete, onHideGroups).forEach { action ->
    val delete = action.kind == LibraryCellActionKind.Delete
    add(
      FluidContextAction(
        label = action.label,
        icon = action.kind.icon(),
        destructive = delete,
        startsSection = delete,
        onClick = action.run,
      ),
    )
  }
}

private fun LibraryCellActionKind.icon(): ImageVector = when (this) {
  LibraryCellActionKind.Favorite -> FluidIcons.Favorite
  LibraryCellActionKind.Unfavorite -> FluidIcons.Filled.Favorite
  LibraryCellActionKind.Share -> FluidIcons.IosShare
  LibraryCellActionKind.Hide -> FluidIcons.VisibilityOff
  LibraryCellActionKind.Delete -> FluidIcons.Delete
}

/** Il media scelto e basta: la selezione che il foglio di conferma legge. */
private fun selectOnly(grid: MediaGridState, id: MediaId) {
  grid.startSelecting()
  grid.selection.clear()
  grid.selection.toggle(id)
}

/**
 * L'annuncio della selezione per i lettori di schermo: un nodo di un punto, senza disegno, con `liveRegion` educata e il numero
 * degli scelti. Si annuncia a ogni cambio ("12 selezionati") e solo in selezione; senza selezione non c'e' niente da dire.
 */
@Composable
internal fun SelectionAnnouncer(grid: MediaGridState) {
  val selected by grid.selection.selected.collectAsState()
  val text = if (grid.selecting && selected.size > 0) countText(R.plurals.selection_count, selected.size) else null
  if (text != null) GalleryLiveAnnouncement(text)
}
