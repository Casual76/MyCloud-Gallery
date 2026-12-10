package dev.pampa.mycloudgallery.feature.albums.list

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonSize
import dev.antigravity.fluidengine.ui.fluid.FluidTextField
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.pampa.mycloudgallery.core.albums.contract.TitleProblem
import dev.pampa.mycloudgallery.core.designsystem.sheet.GalleryConfirmSheet
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetScaffold
import dev.pampa.mycloudgallery.core.designsystem.sheet.GallerySheetTone
import dev.pampa.mycloudgallery.core.model.AlbumKind
import dev.pampa.mycloudgallery.feature.albums.R
import dev.pampa.mycloudgallery.feature.albums.page.CancelButton
import dev.pampa.mycloudgallery.feature.albums.ui.AlbumText
import dev.pampa.mycloudgallery.feature.albums.ui.OptionRow
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoAlbum

// "NUOVO ALBUM" (Fase 7, P10; docs/fase7-progetto.md §2.1 "Creazione"): il nome e che album. Un album a mano nasce subito e si apre; uno smart passa
// dall'editor delle regole, che parte dal nome ("Oslo 2026" diventa periodo e luogo). Un album condiviso non nasce da qui: nasce condividendo un album o
// scegliendo "Nuovo album condiviso" quando si aggiungono delle foto, perche' lo spostamento delle foto vuole il suo foglio di conferma.

@Composable
fun CreateAlbumSheet(
  visible: Boolean,
  problem: TitleProblem?,
  unavailable: Boolean,
  onCreate: (title: String, kind: AlbumKind) -> Unit,
  onDismiss: () -> Unit,
  /** K3b (SOL-10): l'ultimo tentativo non si e' potuto salvare (memoria piena): il nome resta e si puo' riprovare. */
  notSaved: Boolean = false,
  /** K3b (SOL-11): una creazione e' in corso: "Crea" e' spento finche' non torna, cosi' due tocchi non fanno due album. */
  saving: Boolean = false,
  /** Il nome con cui il foglio si apre (di serie vuoto): per gli screenshot dello stato "Non salvato", dove il nome c'e' gia'. */
  initialTitle: String = "",
) {
  GalleryConfirmSheet(visible = visible, onDismissRequest = onDismiss, paneTitle = stringResource(R.string.albums_create_title)) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var kind by rememberSaveable { mutableStateOf(AlbumKind.MANUAL) }
    GallerySheetScaffold(
      icon = FluidIcons.PhotoAlbum,
      tone = GallerySheetTone.Brand,
      title = stringResource(R.string.albums_create_title),
      message = when {
        notSaved -> stringResource(R.string.albums_create_not_saved)
        unavailable -> stringResource(R.string.albums_create_unavailable)
        else -> null
      },
      body = {
        FluidTextField(
          value = title, onValueChange = { title = it }, placeholder = stringResource(R.string.albums_create_name), modifier = Modifier.fillMaxWidth(),
          isError = problem != null, supportingText = problem?.let { stringResource(AlbumText.titleProblem(it)) },
        )
        FluidListGroup {
          OptionRow(
            title = stringResource(R.string.albums_create_kind_manual), detail = stringResource(R.string.albums_create_kind_manual_detail),
            selected = kind == AlbumKind.MANUAL, onSelect = { kind = AlbumKind.MANUAL },
          )
          FluidListDivider()
          OptionRow(
            title = stringResource(R.string.albums_create_kind_smart), detail = stringResource(R.string.albums_create_kind_smart_detail),
            selected = kind == AlbumKind.SMART, onSelect = { kind = AlbumKind.SMART },
          )
        }
      },
      actions = {
        FluidButton(
          text = stringResource(if (kind == AlbumKind.SMART) R.string.albums_create_next else R.string.albums_create_confirm),
          onClick = { onCreate(title, kind) }, enabled = title.isNotBlank() && !saving, size = FluidButtonSize.Large, fillWidth = true,
        )
        CancelButton(onDismiss, label = stringResource(R.string.albums_create_cancel))
      },
    )
  }
}
