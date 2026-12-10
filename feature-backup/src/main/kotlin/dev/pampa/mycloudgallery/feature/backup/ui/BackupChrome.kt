package dev.pampa.mycloudgallery.feature.backup.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidBottomInset
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.feature.backup.BackupDimens

// La chrome delle schermate del backup. Wave 3 (Cantiere 8, punto 5): le sei schermate (pagina Backup, Impostazioni del backup, Cartella del
// dispositivo, Libera spazio, Da decidere, Ricevuti in coda) sono una `FluidScreen` dell'engine: il titolo grande che si ritira nella barra di vetro
// quando passa sotto la barra di stato, il bordo elastico, il bordo dello scorrimento sotto la barra, la colonna di lettura sul tablet, il tasto
// indietro e i comandi come lenti della barra. Prima era una chrome scritta qui (`GalleryTopChrome` sopra una `LazyColumn`). Il contenuto e' la lista
// della pagina (le schede sono suoi elementi: una lista dentro una lista non scorre). D30: nessuno stile nuovo, solo i componenti dell'engine.

/** Che cosa dice la testata: il titolo e, sotto, il luogo o il riepilogo. */
@Immutable
internal data class BackupLabel(val title: String, val subtitle: String? = null)

/**
 * Una pagina del backup su [FluidScreen].
 *
 * @param onBack il tasto indietro; null nel pannello di dettaglio del tablet e dove la pagina e' ospitata (non e' una rotta).
 * @param commands i comandi nella barra a destra (`FluidBarAction`); null = nessun comando.
 * @param hostPadding lo spazio che la pillola delle schede occupa in basso: zero a schermo intero, il suo ingombro quando la pagina sta nel pannello
 *   di dettaglio di un tablet. Revisione della Wave 3 (N9): in fondo vale il **maggiore** fra questo e cio' che la schermata conta gia' (la barra di
 *   sistema e la barra in basso dell'engine), non la somma, come prima della Wave 3 ([backupBottomExtra]).
 * @param backdropOut riceve il fondale della pagina, per il vetro di chi la ospita (la pillola delle schede).
 * @param overlay cio' che sta sopra la lista (dentro la schermata), con il fondale della pagina.
 * @param content gli elementi della lista della pagina.
 */
@Composable
internal fun BackupPage(
  label: BackupLabel,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
  backdropOut: ((GlassBackdropState) -> Unit)? = null,
  commands: (@Composable RowScope.() -> Unit)? = null,
  hostPadding: PaddingValues = PaddingValues(),
  listState: LazyListState = rememberLazyListState(),
  overlay: @Composable BoxScope.(GlassBackdropState) -> Unit = {},
  content: LazyListScope.() -> Unit,
) {
  FluidScreen(
    title = label.title,
    modifier = modifier,
    subtitle = label.subtitle,
    onBack = onBack,
    actions = commands ?: {},
    listState = listState,
    horizontalPadding = GalleryDimens.Gutter,
    contentMaxWidth = BackupDimens.PageMaxWidth,
    itemSpacing = BackupDimens.BlockGap,
    extraBottomPadding = backupBottomExtra(
      host = hostPadding.calculateBottomPadding(),
      counted = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + LocalFluidBottomInset.current,
    ),
    overlay = { backdrop ->
      if (backdropOut != null) SideEffect { backdropOut(backdrop) }
      overlay(backdrop)
    },
    content = content,
  )
}

/**
 * Revisione della Wave 3 (N9): quanto aggiungere in fondo alla schermata perche' lo spazio sia il maggiore fra l'ingombro di chi ospita la pagina ([host])
 * e cio' che `FluidScreen` conta gia' ([counted]: la barra di sistema e la barra in basso dell'engine). Sul tablet la pillola delle schede sta gia' sopra
 * la barra di sistema: sommarle lasciava in fondo un vuoto in piu'.
 */
internal fun backupBottomExtra(host: Dp, counted: Dp): Dp = (host - counted).coerceAtLeast(Dp(0f))
