package dev.pampa.mycloudgallery.core.designsystem.catalog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pampa.mycloudgallery.core.designsystem.R
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryBarButton
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuButton
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuEntry
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuPanel
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryMenuSurface
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryNavigationIcon
import dev.pampa.mycloudgallery.core.designsystem.chrome.GalleryTopBar
import dev.antigravity.fluidengine.ui.fluid.icons.Delete
import dev.antigravity.fluidengine.ui.fluid.icons.Download
import dev.antigravity.fluidengine.ui.fluid.icons.DriveFileMove
import dev.antigravity.fluidengine.ui.fluid.icons.Edit
import dev.antigravity.fluidengine.ui.fluid.icons.EditCalendar
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.History
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.IosShare
import dev.antigravity.fluidengine.ui.fluid.icons.Palette
import dev.antigravity.fluidengine.ui.fluid.icons.RotateRight
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.icons.DriveFileRenameOutline

/** Il menu ⋮: quello del viewer (completo, tre gruppi e la voce che cancella) e uno breve. */
internal fun menuSections(): List<CatalogSection> = listOf(
  CatalogSection(R.string.sec_menu_viewer, R.string.sec_menu_viewer_detail) { ViewerMenu() },
  CatalogSection(R.string.sec_menu_short, R.string.sec_menu_short_detail) { ShortMenu() },
)

/** Le voci del menu ⋮ del viewer (piano, 3.4), in gruppi: correggere, spostare, e infine eliminare. */
@Composable
internal fun sampleViewerMenu(): List<GalleryMenuEntry> = listOf(
  GalleryMenuEntry.Item(stringResource(R.string.menu_view_original), {}, FluidIcons.History),
  GalleryMenuEntry.Item(stringResource(R.string.menu_fix_date), {}, FluidIcons.EditCalendar),
  GalleryMenuEntry.Item(stringResource(R.string.menu_rotate), {}, FluidIcons.RotateRight),
  GalleryMenuEntry.GroupBreak,
  GalleryMenuEntry.Item(stringResource(R.string.menu_download), {}, FluidIcons.Download),
  GalleryMenuEntry.Item(stringResource(R.string.menu_share), {}, FluidIcons.IosShare),
  GalleryMenuEntry.Item(stringResource(R.string.menu_edit_with), {}, FluidIcons.Edit),
  GalleryMenuEntry.GroupBreak,
  GalleryMenuEntry.Item(stringResource(R.string.menu_move), {}, FluidIcons.DriveFileMove),
  GalleryMenuEntry.Item(stringResource(R.string.menu_rename), {}, FluidIcons.DriveFileRenameOutline),
  GalleryMenuEntry.Item(stringResource(R.string.menu_hide), {}, FluidIcons.VisibilityOff),
  GalleryMenuEntry.Item(stringResource(R.string.menu_details), {}, FluidIcons.Info),
  GalleryMenuEntry.GroupBreak,
  GalleryMenuEntry.Item(stringResource(R.string.menu_delete), {}, FluidIcons.Delete, destructive = true),
)

/** Il menu ⋮ della Libreria: poche voci. */
@Composable
internal fun sampleLibraryMenu(): List<GalleryMenuEntry> = listOf(
  GalleryMenuEntry.Item(stringResource(R.string.menu_library_size), {}, FluidIcons.Palette),
  GalleryMenuEntry.Item(stringResource(R.string.menu_library_settings), {}, FluidIcons.Settings),
)

@Composable
private fun ViewerMenu() {
  CatalogPhotoStage(scene = SampleScene.Meadow, height = ViewerMenuStageHeight, scrim = PopupScrim) { backdrop ->
    GalleryTopBar(
      title = stringResource(R.string.sample_date_long),
      subtitle = stringResource(R.string.sample_time_place),
      backdrop = backdrop,
      modifier = Modifier.align(Alignment.TopCenter),
      onPhoto = true,
      onNavigate = {},
      navigationIcon = GalleryNavigationIcon.Back,
      actions = {
        GalleryBarButton(
          icon = FluidIcons.Info,
          contentDescription = stringResource(R.string.bar_action_info),
          onClick = {},
        )
        // Il tasto ⋮ resta com'e': aperto, il menu e' quello che sta sotto.
        GalleryMenuButton(entries = sampleViewerMenu(), backdrop = backdrop)
      },
    )
    GalleryMenuSurface(
      backdrop = backdrop,
      modifier = Modifier
        .align(Alignment.TopEnd)
        .padding(top = MenuTopOffset, end = MenuEndOffset),
    ) {
      GalleryMenuPanel(entries = sampleViewerMenu())
    }
  }
}

@Composable
private fun ShortMenu() {
  CatalogPhotoStage(scene = SampleScene.Sunset, height = ShortMenuStageHeight, scrim = PopupScrim) { backdrop ->
    Box(
      modifier = Modifier
        .align(Alignment.Center)
        .padding(horizontal = 12.dp),
    ) {
      GalleryMenuSurface(backdrop = backdrop) {
        GalleryMenuPanel(
          entries = listOf(
            GalleryMenuEntry.Item(stringResource(R.string.menu_share), {}, FluidIcons.IosShare),
            GalleryMenuEntry.Item(
              label = stringResource(R.string.menu_download),
              onClick = {},
              icon = FluidIcons.Download,
              enabled = false,
            ),
            GalleryMenuEntry.GroupBreak,
            GalleryMenuEntry.Item(stringResource(R.string.menu_delete), {}, FluidIcons.Delete, destructive = true),
          ),
        )
      }
    }
  }
}

private val ViewerMenuStageHeight = 660.dp
private val ShortMenuStageHeight = 300.dp
private val MenuTopOffset = 56.dp
private val MenuEndOffset = 12.dp

/** Il velo che il pop-up vero mette sulla pagina: leggero, perche il pannello si separa da solo. */
private const val PopupScrim = 0.14f
