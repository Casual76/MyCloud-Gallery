package dev.pampa.mycloudgallery.feature.albums.page

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.feature.albums.R
import dev.pampa.mycloudgallery.feature.albums.contract.AlbumAction
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Edit
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.Image
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.Lock
import dev.antigravity.fluidengine.ui.fluid.icons.LockOpen
import dev.antigravity.fluidengine.ui.fluid.icons.SwapVert
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.icons.AddPhotoAlternate
import dev.pampa.mycloudgallery.core.designsystem.icons.FolderOpen
import dev.pampa.mycloudgallery.core.designsystem.icons.LinkOff
import dev.pampa.mycloudgallery.core.designsystem.icons.Verified

// IL MENU ⋮ DELLA PAGINA (Fase 7, P10): le azioni che la tabella dei permessi da' a me ([AlbumPolicy]), in gruppi separati da una banda:
// aggiungere, cambiare l'album, i permessi e la condivisione, e in fondo chi chiude o toglie. L'unica voce che cancella (l'album) e' l'ultima e
// ha il colore dell'errore. Il livello si cambia dal foglio "Permessi", non da qui.

private class MenuItemSpec(val label: Int, val icon: ImageVector, val group: Int, val destructive: Boolean = false)

private val Specs: Map<AlbumAction, MenuItemSpec> = mapOf(
  AlbumAction.ADD_MEDIA to MenuItemSpec(R.string.album_action_add, FluidIcons.AddPhotoAlternate, 0),
  AlbumAction.ADOPT_FOLDER_FILES to MenuItemSpec(R.string.album_action_adopt, FluidIcons.FolderOpen, 0),
  AlbumAction.RENAME to MenuItemSpec(R.string.album_action_rename, FluidIcons.Edit, 1),
  AlbumAction.SET_COVER to MenuItemSpec(R.string.album_action_cover, FluidIcons.Image, 1),
  AlbumAction.SET_SORT to MenuItemSpec(R.string.album_action_sort, FluidIcons.SwapVert, 1),
  AlbumAction.EDIT_RULES to MenuItemSpec(R.string.album_action_edit_rules, FluidIcons.Tune, 1),
  AlbumAction.FREEZE to MenuItemSpec(R.string.album_action_freeze, FluidIcons.Lock, 1),
  AlbumAction.UNFREEZE to MenuItemSpec(R.string.album_action_unfreeze, FluidIcons.LockOpen, 1),
  AlbumAction.SHOW_PERMISSIONS to MenuItemSpec(R.string.album_action_permissions, FluidIcons.Group, 2),
  AlbumAction.SHARE to MenuItemSpec(R.string.album_action_share, FluidIcons.IosShare, 2),
  AlbumAction.INHERIT to MenuItemSpec(R.string.album_action_inherit, FluidIcons.Verified, 2),
  AlbumAction.LEAVE to MenuItemSpec(R.string.album_action_leave, FluidIcons.VisibilityOff, 3),
  AlbumAction.STOP_SHARING to MenuItemSpec(R.string.album_action_stop, FluidIcons.LinkOff, 3),
  AlbumAction.DELETE_ALBUM to MenuItemSpec(R.string.album_action_delete_shared, FluidIcons.Delete, 3, destructive = true),
  AlbumAction.DELETE_PERSONAL to MenuItemSpec(R.string.album_action_delete, FluidIcons.Delete, 3, destructive = true),
)

/** Le voci del menu ⋮ per [actions] (nell'ordine dei gruppi), una banda fra un gruppo e l'altro. Il livello ([AlbumAction.CHANGE_LEVEL]) non e' una voce. */
@Composable
internal fun pageMenu(actions: List<AlbumAction>, onAction: (AlbumAction) -> Unit, newWindow: GalleryMenuEntry.Item? = null): List<GalleryMenuEntry> {
  val items = actions.mapNotNull { action -> Specs[action]?.let { action to it } }.sortedBy { (_, spec) -> spec.group }
  val out = ArrayList<GalleryMenuEntry>()
  var lastGroup = -1
  var windowPlaced = newWindow == null
  for ((action, spec) in items) {
    // Fase 10 (P5, D16): "Apri in una nuova finestra" non e' un'azione sull'album: sta da sola, prima di chi chiude o toglie (l'ultima voce resta quella che cancella).
    if (!windowPlaced && spec.group == LAST_GROUP) {
      if (lastGroup >= 0) out += GalleryMenuEntry.GroupBreak
      out += checkNotNull(newWindow)
      windowPlaced = true
      lastGroup = LAST_GROUP - 1
    }
    if (lastGroup >= 0 && spec.group != lastGroup) out += GalleryMenuEntry.GroupBreak
    lastGroup = spec.group
    out += GalleryMenuEntry.Item(label = stringResource(spec.label), onClick = { onAction(action) }, icon = spec.icon, destructive = spec.destructive)
  }
  if (!windowPlaced) {
    if (out.isNotEmpty()) out += GalleryMenuEntry.GroupBreak
    out += checkNotNull(newWindow)
  }
  return out
}

/** Il gruppo di chi chiude o toglie, in fondo al menu. */
private const val LAST_GROUP = 3
