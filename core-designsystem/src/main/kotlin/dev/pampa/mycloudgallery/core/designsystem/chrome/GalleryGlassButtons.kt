package dev.pampa.mycloudgallery.core.designsystem.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidCompactAdaptation
import dev.antigravity.fluidengine.ui.fluid.FluidContextAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassIconButton
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalPortal
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalPresentation
import dev.antigravity.fluidengine.ui.fluid.FluidPresentationMode
import dev.antigravity.fluidengine.ui.fluid.FluidTransitionSource
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.currentGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.fluidTransitionSource
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.MoreVert
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassNamespace
import dev.pampa.mycloudgallery.core.designsystem.R
import dev.pampa.mycloudgallery.core.designsystem.a11y.LocalGalleryAccessibility

// I TASTI DI VETRO DEL VIEWER (grafica beta, G3, B4; Fluid Engine 4.0 R35 F8.140).
// Il tasto di chiusura e il ⋮ sono lo stesso pezzo dell'engine (`FluidGlassIconButton`), col fondale
// che la barra pubblica per i suoi controlli (`currentGlassBackdrop()`).
//
// Il menu ⋮ del viewer (K1, GF-1) e' il popover `MORPH` dell'engine (`FluidGlassModalPortal` con
// `source`, `compactAdaptation = Popover`, `mode = Modal`) e il velo di leggibilita' sotto le voci
// (`GalleryMenuLegibility.onPhoto`): il tasto tondo si trasforma direttamente nel pannello con il
// velo che garantisce 4,5:1 anche su foto chiare in tema scuro.

/**
 * Un tasto tondo di vetro sopra una foto: `FluidGlassIconButton` dell'engine (la lente da 44 dp dentro un riquadro da 48, la pressione che cresce e si accende, l'aptica), con l'inchiostro
 * della barra ([galleryBarInk]: sopra una foto l'accento non regge il contrasto) e il nome per TalkBack sull'icona, come vuole l'engine.
 *
 * @param backdrop di serie quello della barra in cui sta ([currentGlassBackdrop]): la foto e il vetro della barra. Chi lo passa sceglie un altro vetro da rifrangere.
 */
@Composable
fun GalleryGlassIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  backdrop: GlassBackdropState = currentGlassBackdrop(),
) {
  // Il nodo semantico e' il riquadro da 48 dp intero (e non la lente da 44 che e' il bersaglio dentro): nome, ruolo e azione stanno li', e quelli della lente (che l'engine fa
  // coincidere con il suo bersaglio da 44) non si leggono due volte. TalkBack lo evidenzia e lo misura di 48 dp; il tocco vero resta alla lente, che lo allarga a 48 dp da se'.
  FluidGlassIconButton(
    onClick = onClick,
    modifier = modifier.clearAndSetSemantics {
      this.contentDescription = contentDescription
      role = Role.Button
      if (enabled) onClick(label = null) { onClick(); true } else disabled()
    },
    backdrop = backdrop,
    enabled = enabled,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = galleryBarInk(),
      modifier = Modifier.size(GlassGlyph),
    )
  }
}

/**
 * Lo stato del menu ⋮ del viewer, di chi monta il viewer: [isOpen] dice se il menu e' aperto (o si sta aprendo), [close] lo chiude.
 *
 * Il viewer lo legge per due regole (GS-1): con il menu aperto le frecce della tastiera non cambiano foto, e se la foto cambia comunque (un'eliminazione
 * da un altro dispositivo, un tocco sulla griglia affiancata) il menu si chiude. Le voci agiscono sulla foto di quando si sono composte: un menu rimasto
 * aperto sopra un'altra foto agirebbe su quella di prima.
 */
@Stable
class GalleryViewerMenuState internal constructor() {

  /** Il pop-up e' aperto: dal tocco sul ⋮ alla richiesta di chiusura (una voce, Indietro, un tocco fuori, [close]). */
  internal var popoverOpen by mutableStateOf(false)

  /** Il menu e' aperto: dal tocco sul ⋮ alla richiesta di chiusura. */
  val isOpen: Boolean get() = popoverOpen

  /** Chiude il menu (con la sua animazione d'uscita). Senza menu aperto non fa niente. */
  fun close() {
    popoverOpen = false
  }
}

/** Lo stato del menu ⋮ di un viewer: uno per viewer, ricordato. */
@Composable
fun rememberGalleryViewerMenuState(): GalleryViewerMenuState = remember { GalleryViewerMenuState() }

/**
 * Il tasto ⋮ del viewer: lo stesso tasto di vetro tondo del tasto di chiusura ([GalleryGlassIconButton], col fondale della barra) e, toccato, il **pop-up `MORPH`**
 * dell'engine che cresce dal tasto cedendogli il posto (`FluidTransitionSource`), con le voci di [entries] sopra un velo del colore della pagina che le fa leggere sopra qualunque foto
 * ([GalleryMenuLegibility.onPhoto]: voci a 4,5:1 col margine dei veli, la voce distruttiva a 4,5:1). Se le voci non ci stanno, scorrono.
 *
 * Il pop-up vive nel `FluidGlassModalHost` alla radice dell'app (senza host il tocco non apre niente) e prende il fuoco: con il menu aperto i tasti
 * vanno a lui e non al viewer. Il portale si compone dalla prima apertura: un viewer che non apre il menu non lo paga.
 *
 * @param state di chi monta il viewer ([rememberGalleryViewerMenuState]): dice al viewer se il menu e' aperto e glielo fa chiudere.
 */
@Composable
fun GalleryViewerMenuButton(
  entries: List<GalleryMenuEntry>,
  state: GalleryViewerMenuState,
  modifier: Modifier = Modifier,
  contentDescription: String = stringResource(R.string.topbar_more),
  backdrop: GlassBackdropState = currentGlassBackdrop(),
) {
  var armed by remember { mutableStateOf(false) }
  var bounds by remember { mutableStateOf<Rect?>(null) }
  val namespace = rememberFluidGlassNamespace()
  val source = remember(namespace) { FluidTransitionSource(ViewerMenuSourceId, namespace) }
  GalleryGlassIconButton(
    icon = FluidIcons.MoreVert,
    contentDescription = contentDescription,
    onClick = {
      armed = true
      state.popoverOpen = true
    },
    modifier = modifier
      .fluidTransitionSource(ViewerMenuSourceId, namespace, FluidCapsuleShape)
      .onGloballyPositioned { bounds = it.boundsInRoot() },
    backdrop = backdrop,
  )
  // Se il tasto lascia la composizione con il menu aperto (la barra che sparisce), il portale se ne va con lui: il menu non resta "aperto" per il viewer.
  DisposableEffect(state) { onDispose { state.popoverOpen = false } }
  if (!armed) return
  val inks = viewerMenuInks()
  FluidGlassModalPortal(
    visible = state.popoverOpen,
    onDismissRequest = { state.popoverOpen = false },
    origin = { bounds },
    presentation = FluidGlassModalPresentation.Popover,
    paneTitle = contentDescription,
    source = source,
    compactAdaptation = FluidCompactAdaptation.Popover,
    mode = FluidPresentationMode.Modal,
  ) {
    Box(modifier = Modifier.background(inks.veil).verticalScroll(rememberScrollState())) {
      GalleryMenuPanel(entries = entries, onItemSelected = { state.popoverOpen = false }, destructiveColor = inks.destructive)
    }
  }
}

/** Il velo e il rosso del menu del viewer per il tema, la pellicola dei modali e le superfici piene di adesso. */
@Composable
private fun viewerMenuInks(): GalleryMenuInks {
  val scheme = MaterialTheme.colorScheme
  val film = GlassDefaults.modalTint().overlay
  val dark = GlassDefaults.isDarkSurface()
  val solid = LocalGalleryAccessibility.current.solidSurfaces
  return remember(scheme, film, dark, solid) { GalleryMenuLegibility.onPhoto(scheme, film, dark, solid) }
}

/**
 * Le voci del menu della galleria come voci del menu dell'engine: stesse etichette, icone, stato (spenta, distruttiva, scelta) e azioni; un'interruzione di gruppo fra due
 * voci diventa `startsSection` sulla voce che segue (la banda del menu di iOS). Un'interruzione in testa, in coda o doppia non conta. La voce scelta
 * ([GalleryMenuEntry.Item.selected]) porta la spunta dell'engine (`FluidContextAction.selected`).
 */
fun List<GalleryMenuEntry>.toContextActions(): List<FluidContextAction> {
  val actions = ArrayList<FluidContextAction>(size)
  var startsSection = false
  for (entry in this) {
    when (entry) {
      GalleryMenuEntry.GroupBreak -> startsSection = actions.isNotEmpty()
      is GalleryMenuEntry.Item -> {
        actions += FluidContextAction(
          label = entry.label,
          icon = entry.icon,
          destructive = entry.destructive,
          enabled = entry.enabled,
          startsSection = startsSection,
          selected = entry.selected,
          onClick = entry.onClick,
        )
        startsSection = false
      }
    }
  }
  return actions
}

private val GlassGlyph = 22.dp
private const val ViewerMenuSourceId = "gallery-viewer-menu"
