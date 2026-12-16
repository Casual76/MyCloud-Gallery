package dev.pampa.mycloudgallery.core.designsystem.grid

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawModifierNode
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.fluid.icons.Cloud
import dev.antigravity.fluidengine.ui.fluid.icons.ContentCopy
import dev.antigravity.fluidengine.ui.fluid.icons.Favorite
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.PhoneAndroid
import dev.antigravity.fluidengine.ui.fluid.icons.PlayArrow
import dev.antigravity.fluidengine.ui.fluid.icons.PriorityHigh
import dev.antigravity.fluidengine.ui.fluid.icons.Tune
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.BrokenImage
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.CloudDone
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.HourglassTop
import dev.pampa.mycloudgallery.core.designsystem.icon.fluid.VerifiedUser
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidMotion
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.LocalFluidMotionPolicy
import dev.pampa.mycloudgallery.core.designsystem.R
import dev.pampa.mycloudgallery.core.designsystem.media.GalleryCellDefaults
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryOnPhoto
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// La cella **leggera** della griglia della Libreria (docs/fase3-progetto.md §1.2, §2.4, §7).
//
// `GalleryMediaCell` (catalogo 1.2) e' il componente di riferimento: bello, ma costruito per una manciata di celle
// (otto `Box`, quattro animazioni per cella, un `fluidPressable` a testa). Una griglia a 120 Hz ne mostra cento e ne
// compone una fila nuova a ogni fotogramma di un lancio: qui la stessa cella e' **un solo nodo** che si disegna da se'
// (`CacheDrawModifierNode`, cioe' `drawWithCache` in forma di nodo), con gli stessi colori, raggi e badge.
//
// Le tre regole che la rendono economica:
//  1. **niente composizione per lo stato**: la miniatura, la pressione e la selezione si leggono dentro il nodo
//     (`observeReads`), e quando cambiano si ridisegna **solo questa cella** (Wave A1: senza un layer per cella, si
//     registra di nuovo la fila, che e' il layer dell'elemento della lista): una miniatura che arriva non ricompone niente;
//  2. **niente tocchi per cella**: i gesti li riconosce la griglia, con un solo `pointerInput` e il layout per l'hit
//     test; la cella legge soltanto chi e' premuto ([GalleryGridInteractionState]);
//  3. **niente animazioni fuori dalla selezione e dalla pressione**: la dissolvenza della miniatura esiste solo per una
//     miniatura che arriva mentre la cella e' gia' sullo schermo, e il luccichio del segnaposto non c'e' (il ThumbHash e'
//     gia' un'anteprima).

/**
 * I segni di una cella: quelli della Fase 3 (D15: durata, preferito, modificata, non leggibile) e, dalla Fase 4 (G2), la
 * **presenza** (D18): dove sta il media, telefono, NAS o tutti e due. Un valore: si confronta.
 */
@Immutable
data class GalleryGridCellBadges(
  val favorite: Boolean = false,
  val edited: Boolean = false,
  /** La durata gia' formattata ("0:42") per un video, null per il resto. */
  val duration: String? = null,
  /** Il file non si legge (E-M10): niente miniatura, mai; la cella lo dice con un glifo. */
  val unreadable: Boolean = false,
  /** Dove sta il media (`PresenceBadge` dell'indice), o null se l'indice non lo dice (nessun NAS, libreria sintetica). */
  val presence: GalleryPresence? = null,
  /**
   * Fase 5 (D36): quante copie simili raccoglie la cella (la copertina di un gruppo `SIMILAR_COPIES`, `groupSizeAt`); da 2 in su si
   * disegna il segno "copie" con il numero, in basso a sinistra accanto ai segni del contenuto. 0 = niente. Un intero: nessuna
   * allocazione per cella.
   */
  val copies: Int = 0,
) {
  companion object {
    val None: GalleryGridCellBadges = GalleryGridCellBadges()
  }
}

/**
 * La presenza di un media, come la cella la disegna (G2, `docs/grafica-progetto.md` §12): un disco **in alto a destra**,
 * l'unico angolo libero (in alto a sinistra c'e' il cerchio della selezione, in basso i segni del contenuto). E' il
 * `PresenceBadge` dell'indice (`core-model`), ripetuto qui perche' il design system non conosce i flag.
 *
 * La gerarchia la fa la **taglia**, non l'alfa (l'inchiostro resta pieno): [prominent] sono gli stati che dicono "guarda"
 * (non e' ancora sul NAS, e' solo sul NAS, e' da verificare) e prendono il disco intero dei badge (22 dp, glifo 14);
 * gli altri sono lo stato di tutti i giorni (sul telefono e sul NAS, al sicuro) e prendono un disco piu' piccolo (18 dp,
 * glifo 12), cosi' una Libreria tutta al sicuro non e' una pioggia di segni.
 *
 * Wave 3 (Cantiere 8, la griglia senza «cruscotto tecnico»): **quando** un disco si vede lo dice [shownIn]. Lo stato di tutti
 * i giorni ([Both], [Safe]) non si disegna piu'; [PhoneOnly] e [NasOnly] solo mentre si seleziona o con un filtro attivo (e' li'
 * che serve sapere dove sta un media); [ToVerify] e [Problem] chiedono attenzione e restano sempre.
 */
enum class GalleryPresence(val prominent: Boolean) {
  /** Solo sul telefono: non e' ancora sul NAS. */
  PhoneOnly(prominent = true),

  /** Solo sul NAS: si apre quando il NAS risponde. */
  NasOnly(prominent = true),

  /** Video uguale sul telefono e sul NAS in attesa dell'impronta completa (D21, E-L9). */
  ToVerify(prominent = true),

  /** Sul telefono e sul NAS. */
  Both(prominent = false),

  /** Copia privata verificata sul NAS (D8): al sicuro. */
  Safe(prominent = false),

  /**
   * Fase 5 (D15, `PresenceBadge.PROBLEM`): un errore del backup che chiede l'utente (illeggibile, verifica fallita tre volte, sparito
   * prima del backup). Disco intero come gli stati che chiedono attenzione. In fondo all'enumerazione: i glifi sono indicizzati
   * per posizione.
   */
  Problem(prominent = true),
  ;

  /**
   * Wave 3 (Cantiere 8): se il disco si vede, con la griglia in selezione ([selecting]) o con un filtro attivo ([filtered]). Sul
   * telefono e sul NAS, al sicuro: mai (era il «cruscotto tecnico» sopra ogni foto). Solo sul telefono, solo sul NAS: solo in
   * selezione o con un filtro. Da verificare, problema del backup: sempre. Pura.
   */
  fun shownIn(selecting: Boolean, filtered: Boolean): Boolean = when (this) {
    Both, Safe -> false
    PhoneOnly, NasOnly -> selecting || filtered
    ToVerify, Problem -> true
  }
}

/** Wave 3: un disco che non si vede mai ([GalleryPresence.Both], [GalleryPresence.Safe]): le righe e le celle lo trattano come nessun disco. */
internal val GalleryPresence.everShown: Boolean
  get() = this != GalleryPresence.Both && this != GalleryPresence.Safe

/** Wave 3: un disco che si vede solo in selezione o con un filtro: chi lo disegna deve leggere quei due stati, gli altri no. */
internal val GalleryPresence.contextual: Boolean
  get() = this == GalleryPresence.PhoneOnly || this == GalleryPresence.NasOnly

/** Wave 3: la presenza da disegnare adesso, o null ([GalleryPresence.shownIn]). */
internal fun GalleryPresence?.shownOrNull(selecting: Boolean, filtered: Boolean): GalleryPresence? =
  this?.takeIf { it.shownIn(selecting, filtered) }

/**
 * Cio' che la griglia condivide con tutte le sue celle: chi e' premuto, se si sta selezionando e cosa. Le celle lo
 * leggono dentro il proprio nodo; quando cambia, solo le celle il cui stato cambia davvero si ridisegnano.
 *
 * Le chiavi sono opache (la galleria usa il `MediaId`): il design system non sa cosa sia un media.
 */
@Stable
class GalleryGridInteractionState {

  /** La chiave della cella sotto il dito, o null. */
  var pressedKey: Any? by mutableStateOf(null)

  /** Quanto e' premuta la cella [pressedKey] (0..1): la griglia lo anima con le molle di `FluidMotion`. */
  val pressProgress: Animatable<Float, AnimationVector1D> = Animatable(0f)

  /** Vero in modalita' selezione: ogni cella mostra il cerchio. */
  var selectionMode: Boolean by mutableStateOf(false)

  /** L'apparizione dei cerchi (0..1), una per tutta la griglia. */
  val selectionModeProgress: Animatable<Float, AnimationVector1D> = Animatable(0f)

  /** Le chiavi selezionate. */
  var selectedKeys: Set<Any> by mutableStateOf(emptySet())

  /**
   * Wave 3 (Cantiere 8): la griglia mostra una vista **filtrata** (un filtro attivo). Con un filtro, come in selezione, le celle dicono se
   * un media e' solo sul telefono o solo sul NAS ([GalleryPresence.shownIn]); fuori no. Falso di serie: una griglia che non lo imposta
   * mostra quei due dischi solo in selezione. Lo leggono solo le celle (e le righe) con uno di quei due dischi.
   */
  var filterActive: Boolean by mutableStateOf(false)

  /**
   * La cella che non si disegna, o null (CU-1): quella da cui esce e in cui rientra la foto del viewer, che vola al suo posto. La cella resta
   * dov'e' (niente layout, niente ricomposizione) e semplicemente non disegna, con i suoi segni e il suo disco di presenza.
   */
  var hiddenKey: Any? by mutableStateOf(null)

  /**
   * Wave B (B8) · Le celle **escluse**, o null: media revocati (nascosti, tolti, usciti dal filtro) che la griglia disegna ancora perche' il
   * layout della vista nuova non e' pronto. Una cella esclusa si disegna vuota, col solo segnaposto della palette (niente miniatura, ripiego,
   * ThumbHash, segni ne' disco di presenza) e senza voce per l'accessibilita'. Separata da [hiddenKey], che e' la chiave temporanea del viewer e
   * del menu: chi la sposta su un'altra cella non rende visibile una cella esclusa. Il predicato non deve leggere stati; la griglia lo imposta
   * solo mentre e' in ritardo sulla vista autorizzata, e lo cambia (o lo toglie) assegnandone un altro: le celle lo leggono nel nodo.
   */
  var excluded: ((Any) -> Boolean)? by mutableStateOf(null)

  /** Solo per i test di budget: chiamata a ogni disegno di una cella, con la sua chiave. Mai in produzione. */
  var drawProbe: ((Any) -> Unit)? = null

  /**
   * Wave A1 (120 Hz): vero mentre la griglia si muove (scorrimento, lancio, barra di scorrimento, pizzico). Lo imposta la griglia; le celle lo
   * leggono **solo** quando arriva una miniatura, senza osservarlo: una miniatura che arriva mentre il contenuto scorre compare subito, senza
   * dissolvenza (una dissolvenza per cella a ogni fila nuova di un lancio e' lavoro a ogni fotogramma che nessuno vede). Falso di serie.
   */
  var contentMoving: () -> Boolean = { false }

  /** Il dito si appoggia su [key]: la cella cede (`FluidMotion.instant`, arriva in fondo prima che il dito si alzi). */
  suspend fun press(key: Any, reducedMotion: Boolean) {
    if (pressedKey != key) {
      pressProgress.snapTo(0f)
      pressedKey = key
    }
    if (reducedMotion) pressProgress.snapTo(1f) else pressProgress.animateTo(1f, FluidMotion.instant())
  }

  /** Il dito si alza: la cella torna (la pressione e' gia' arrivata in fondo, vedi [press]). */
  suspend fun release(reducedMotion: Boolean) {
    val key = pressedKey ?: return
    if (reducedMotion) pressProgress.snapTo(0f) else pressProgress.animateTo(0f, FluidMotion.fadeOut())
    if (pressedKey == key) pressedKey = null
  }

  /** La pressione si annulla subito (il dito ha cominciato a scorrere): nessuna animazione. */
  fun cancelPress() {
    pressedKey = null
  }

  /** Entra o esce dalla modalita' selezione, con la molla della chrome. */
  suspend fun animateSelectionMode(on: Boolean, reducedMotion: Boolean) {
    selectionMode = on
    val target = if (on) 1f else 0f
    if (reducedMotion) selectionModeProgress.snapTo(target) else selectionModeProgress.animateTo(target, FluidMotion.snappy())
  }
}

/**
 * Le azioni e la voce di una cella, per l'accessibilità. Una sola istanza per griglia.
 * Compose può ricostruire la semantica già all'invalidazione, anche senza un lettore di schermo attivo.
 */
@Stable
interface GalleryGridCellActions {

  /** La descrizione per il lettore di schermo ("Foto, 12 marzo 2024, 10:15, Oslo"). */
  fun describe(key: Any): String

  /** La griglia con una raccolta può riusare la posizione già risolta per questa costruzione della semantica. */
  fun describeAt(key: Any, place: Int): String = describe(key)

  /** Il tocco: apre, o in modalita' selezione seleziona. */
  fun click(key: Any)

  /** La pressione lunga: seleziona. */
  fun longClick(key: Any)

  /** Le etichette delle due azioni ("Apri", "Seleziona"). */
  val clickLabel: String?
  val longClickLabel: String?

  /**
   * Fase 10 P8 (D23): le azioni **personalizzate** della cella per i lettori di schermo e per Switch Access ("Preferito",
   * "Condividi", "Nascondi", "Elimina"), costruite insieme alla descrizione. Vuote di serie. Ogni azione fa quello
   * che farebbe il gesto equivalente e ritorna vero se l'ha eseguita.
   */
  fun customActions(key: Any): List<GalleryCellCustomAction> = emptyList()

  /** Come [describeAt]: le azioni con la posizione già risolta, senza cercarla di nuovo. */
  fun customActionsAt(key: Any, place: Int): List<GalleryCellCustomAction> = customActions(key)

  /** Ricontrolla al comando eventuali permessi cambiati da quando il servizio ha letto il nodo. */
  fun runCustomAction(key: Any, action: GalleryCellCustomAction): Boolean = action.run()

  /** Posizione nella raccolta (da zero), [NoCollection] senza raccolta, [Excluded] per un nodo da omettere del tutto. */
  fun place(key: Any, excluded: ((Any) -> Boolean)?): Int =
    if (excluded?.invoke(key) == true) Excluded else NoCollection

  companion object {
    const val Excluded = -1
    const val NoCollection = -2
  }
}

/** Un'azione personalizzata di una cella: l'etichetta che il lettore pronuncia e cio' che fa. */
class GalleryCellCustomAction(val label: String, val run: () -> Boolean)

/**
 * Le misure, i colori, i glifi e il testo delle celle di una griglia, **risolti una volta** dal tema: ogni cella li
 * legge senza toccare una `CompositionLocal`. Lo crea [rememberGalleryGridCellStyle].
 */
@Stable
class GalleryGridCellStyle internal constructor(
  internal val density: Density,
  internal val layoutDirection: LayoutDirection,
  internal val placeholderTint: Color,
  internal val frameColor: Color,
  internal val pressDim: Color,
  internal val badgeScrim: Color,
  internal val badgeContent: Color,
  internal val badgeHairline: Color,
  internal val ringFill: Color,
  internal val selectedFill: Color,
  internal val checkTint: Color,
  internal val unreadableTint: Color,
  internal val play: VectorPainter,
  internal val favorite: VectorPainter,
  internal val edited: VectorPainter,
  internal val check: VectorPainter,
  internal val broken: VectorPainter,
  /** I glifi della presenza, nell'ordine di [GalleryPresence]. */
  internal val presenceGlyphs: List<VectorPainter>,
  /** Il glifo del segno "copie" (D36). */
  internal val copies: VectorPainter,
  internal val textMeasurer: TextMeasurer,
  internal val badgeText: TextStyle,
  internal val selectedText: String,
  internal val notSelectedText: String,
  internal val loadingText: String,
  /** Quanto dell'angolo continuo resta (1 = quello di sempre, 0 = la parete di foto squadrata della Libreria, G2). */
  internal val cornerScale: Float = 1f,
) {
  internal val onPhotoFilter: ColorFilter = ColorFilter.tint(badgeContent)
  internal val checkFilter: ColorFilter = ColorFilter.tint(checkTint)
  internal val unreadableFilter: ColorFilter = ColorFilter.tint(unreadableTint)

  private fun Dp.px(): Float = with(density) { toPx() }

  /** Le misure dei segni in pixel: le legge anche [badgeSlots], che le dispone. */
  internal val metrics = badgeMetrics(density)
  internal val badgeHeight = metrics.badgeHeight
  internal val badgeGlyph = metrics.glyph
  internal val badgeInset = metrics.inset
  internal val iconPadding = metrics.iconPadding
  internal val labeledPadding = metrics.labeledPadding
  internal val glyphGap = metrics.glyphGap
  internal val clusterGap = metrics.clusterGap
  internal val hairline = BadgeHairline.px()
  internal val indicator = metrics.indicator
  internal val ring = SelectionRing.px()
  internal val checkSize = SelectionCheck.px()
  internal val brokenSize = BrokenGlyph.px()
  internal val badgesMinSide = metrics.minSide
  private val maxCorner = FluidRadius.Small.px()
  private val referenceCell = CornerReferenceCell.px()

  private val outlines = HashMap<Long, Outline>()

  /**
   * La sagoma di una cella grande [size]: un angolo continuo che scala col lato (le celle di "Anni" sono piccole, e
   * dieci dp di raggio su un francobollo lo farebbero sembrare un bottone). Una cache piccola: le celle di una griglia
   * quadrata hanno tutte la stessa misura.
   */
  internal fun outlineFor(size: Size): Outline {
    val packed = (size.width.toBits().toLong() shl 32) or (size.height.toBits().toLong() and 0xFFFFFFFFL)
    outlines[packed]?.let { return it }
    if (outlines.size >= MaxCachedOutlines) outlines.clear()
    val share = (min(size.width, size.height) / referenceCell).coerceIn(MinCornerShare, 1f)
    val radius = with(density) { (maxCorner * share * cornerScale).toDp() }
    return ContinuousCornerShape(radius).createOutline(size, layoutDirection, density).also { outlines[packed] = it }
  }

  internal fun capsule(size: Size): Outline = FluidCapsuleShape.createOutline(size, layoutDirection, density)

  private val prominentDisc: Outline by lazy(LazyThreadSafetyMode.NONE) { capsule(Size(metrics.presenceDisc, metrics.presenceDisc)) }
  private val quietDisc: Outline by lazy(LazyThreadSafetyMode.NONE) { capsule(Size(metrics.quietDisc, metrics.quietDisc)) }

  /** La sagoma del disco di presenza (intero per gli stati che dicono "guarda", piccolo per gli altri): una per stile, per le righe che lo disegnano ([GalleryGridRowPresence]). */
  internal fun presenceOutline(prominent: Boolean): Outline = if (prominent) prominentDisc else quietDisc
}

/**
 * La **parete di foto** (G2, scelta 3 dell'utente in `docs/grafica-progetto.md` §11): celle squadrate separate da una
 * fessura di 1 dp, come Foto e Galleria. E' la griglia della Libreria e delle Raccolte.
 */
object GalleryWall {
  /** La fessura fra le celle. */
  val Gap: Dp = 1.dp

  /** Quanto dell'angolo continuo resta alle celle: niente. */
  const val CornerScale: Float = 0f
}

/**
 * Lo stile delle celle della griglia, dal tema corrente. Uno per griglia.
 *
 * @param cornerScale quanto dell'angolo continuo resta: 1 di serie, 0 per le celle squadrate della parete di foto
 *   ([GalleryWall], la griglia della Libreria e delle Raccolte dalla G2).
 */
@Composable
fun rememberGalleryGridCellStyle(cornerScale: Float = 1f): GalleryGridCellStyle {
  val scheme = MaterialTheme.colorScheme
  val density = LocalDensity.current
  val direction = LocalLayoutDirection.current
  val textMeasurer = rememberTextMeasurer(cacheSize = TextCacheSize)
  val badgeText = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum", color = GalleryOnPhoto.Content)
  val play = rememberVectorPainter(FluidIcons.Filled.PlayArrow)
  val favorite = rememberVectorPainter(FluidIcons.Filled.Favorite)
  val edited = rememberVectorPainter(FluidIcons.Tune)
  val check = rememberVectorPainter(FluidIcons.Check)
  val broken = rememberVectorPainter(FluidIcons.BrokenImage)
  val presenceGlyphs = GalleryPresence.entries.map { rememberVectorPainter(it.glyph) }
  val copies = rememberVectorPainter(FluidIcons.ContentCopy)
  val selectedText = stringResource(R.string.cell_selected)
  val notSelectedText = stringResource(R.string.cell_not_selected)
  val loadingText = stringResource(R.string.cell_loading)
  return remember(scheme, density, direction, textMeasurer, badgeText, play, favorite, edited, check, broken, presenceGlyphs, copies, selectedText, cornerScale) {
    GalleryGridCellStyle(
      density = density,
      layoutDirection = direction,
      placeholderTint = lerp(scheme.surfaceContainerHighest, scheme.primary, PlaceholderAccentShare),
      frameColor = scheme.primaryContainer,
      pressDim = scheme.scrim.copy(alpha = PressedDimAlpha),
      badgeScrim = GalleryOnPhoto.scrim(scheme),
      badgeContent = GalleryOnPhoto.Content,
      badgeHairline = GalleryOnPhoto.Content.copy(alpha = HairlineAlpha),
      ringFill = scheme.scrim.copy(alpha = RingFillAlpha),
      selectedFill = scheme.primary,
      checkTint = scheme.onPrimary,
      unreadableTint = scheme.onSurfaceVariant,
      play = play,
      favorite = favorite,
      edited = edited,
      check = check,
      broken = broken,
      presenceGlyphs = presenceGlyphs,
      copies = copies,
      textMeasurer = textMeasurer,
      badgeText = badgeText,
      selectedText = selectedText,
      notSelectedText = notSelectedText,
      loadingText = loadingText,
      cornerScale = cornerScale.coerceIn(0f, 1f),
    )
  }
}

/**
 * Una cella della griglia: la miniatura di un media, con il segnaposto, i badge, la pressione e la selezione.
 *
 * Non ha tocchi propri (li gestisce la griglia, [GalleryGridCellActions] serve solo all'accessibilita') ne' misura
 * propria: chi la mette in una fila le da' la larghezza e l'altezza della sua colonna.
 *
 * @param key l'identita' opaca della cella: confrontata con [GalleryGridInteractionState.pressedKey] e `selectedKeys`.
 * @param image la miniatura, come stato osservabile: letta **nel nodo**, mai nella composizione.
 * @param fallback una miniatura di un'altra taglia gia' in memoria, finche' [image] non arriva (un cambio di livello non
 *   fa lampeggiare i segnaposto).
 * @param placeholder il segnaposto sfocato (ThumbHash) gia' in memoria, o null.
 * @param placeholderState Wave A1: il segnaposto sfocato che si sta decodificando fuori dal thread principale, letto **nel nodo** (come
 *   [image]): quando arriva ridisegna solo questa cella, senza ricomporre. Conta solo se [placeholder] e' null.
 * @param placeholderColor Wave A1: la tinta da dipingere finche' non c'e' nessuna immagine (il colore medio del ThumbHash, istantaneo);
 *   [Color.Unspecified] per la tinta della palette.
 */
@Composable
fun GalleryGridCell(
  key: Any,
  image: State<ImageBitmap?>,
  badges: GalleryGridCellBadges,
  style: GalleryGridCellStyle,
  interaction: GalleryGridInteractionState,
  actions: GalleryGridCellActions,
  modifier: Modifier = Modifier,
  fallback: ImageBitmap? = null,
  placeholder: ImageBitmap? = null,
  placeholderState: State<ImageBitmap?>? = null,
  placeholderColor: Color = Color.Unspecified,
) {
  Spacer(
    modifier.then(
      GalleryGridCellElement(key, image, fallback, placeholder, placeholderState, placeholderColor, badges, style, interaction, actions),
    ),
  )
}

private class GalleryGridCellElement(
  val key: Any,
  val image: State<ImageBitmap?>,
  val fallback: ImageBitmap?,
  val placeholder: ImageBitmap?,
  val placeholderState: State<ImageBitmap?>?,
  val placeholderColor: Color,
  val badges: GalleryGridCellBadges,
  val style: GalleryGridCellStyle,
  val interaction: GalleryGridInteractionState,
  val actions: GalleryGridCellActions,
) : ModifierNodeElement<GalleryGridCellNode>() {

  override fun create(): GalleryGridCellNode =
    GalleryGridCellNode(key, image, fallback, placeholder, placeholderState, placeholderColor, badges, style, interaction, actions)

  override fun update(node: GalleryGridCellNode) {
    node.update(key, image, fallback, placeholder, placeholderState, placeholderColor, badges, style, interaction, actions)
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "galleryGridCell"
  }

  override fun equals(other: Any?): Boolean =
    other is GalleryGridCellElement && other.key == key && other.image === image && other.fallback === fallback &&
      other.placeholder === placeholder && other.placeholderState === placeholderState && other.placeholderColor == placeholderColor &&
      other.badges == badges && other.style === style && other.interaction === interaction && other.actions === actions

  override fun hashCode(): Int {
    var h = key.hashCode()
    h = 31 * h + System.identityHashCode(image)
    h = 31 * h + System.identityHashCode(fallback)
    h = 31 * h + System.identityHashCode(placeholder)
    h = 31 * h + System.identityHashCode(placeholderState)
    h = 31 * h + placeholderColor.hashCode()
    h = 31 * h + badges.hashCode()
    h = 31 * h + System.identityHashCode(style)
    h = 31 * h + System.identityHashCode(interaction)
    return 31 * h + System.identityHashCode(actions)
  }
}

/** Cantiere 5B: che cosa deve rifare una cella dopo un `update` del suo modificatore. */
internal enum class GridCellDrawChange {
  /** Niente: la cella si disegna come prima. */
  NONE,

  /** Solo il disegno (cio' che `onDrawBehind` legge al momento: l'interazione). */
  REDRAW,

  /** La cache del disegno (la foto mostrata, il segnaposto, i segni, lo stile), e quindi anche il disegno. */
  REBUILD,
}

/**
 * Cantiere 5B: che cosa cambia nel disegno di una cella con un `update`. La cache (`buildDraw`) contiene la foto mostrata (la miniatura o, se
 * non c'e' ancora, il ripiego), il segnaposto, i segni e lo stile: si rifa' solo se uno di questi cambia davvero (per identita' le bitmap e lo
 * stile, per valore i segni). Un ripiego che cambia mentre la miniatura c'e' gia' ([showsBitmap]) non si vede: niente da rifare. Un'interazione
 * diversa (letta al momento del disegno) chiede solo di ridisegnare. Un'altra cella ([newItem]) rifa' sempre tutto. Pura: provata senza Compose.
 */
internal fun gridCellDrawChange(
  newItem: Boolean,
  showsBitmap: Boolean,
  oldFallback: Any?,
  newFallback: Any?,
  oldPlaceholder: Any?,
  newPlaceholder: Any?,
  oldBadges: Any,
  newBadges: Any,
  oldStyle: Any,
  newStyle: Any,
  oldInteraction: Any,
  newInteraction: Any,
): GridCellDrawChange = when {
  newItem -> GridCellDrawChange.REBUILD
  oldStyle !== newStyle || oldPlaceholder !== newPlaceholder || oldBadges != newBadges -> GridCellDrawChange.REBUILD
  !showsBitmap && oldFallback !== newFallback -> GridCellDrawChange.REBUILD
  oldInteraction !== newInteraction -> GridCellDrawChange.REDRAW
  else -> GridCellDrawChange.NONE
}

private class GalleryGridCellNode(
  var key: Any,
  var image: State<ImageBitmap?>,
  var fallback: ImageBitmap?,
  var placeholder: ImageBitmap?,
  var placeholderState: State<ImageBitmap?>?,
  var placeholderColor: Color,
  var badges: GalleryGridCellBadges,
  var style: GalleryGridCellStyle,
  var interaction: GalleryGridInteractionState,
  var actions: GalleryGridCellActions,
) : DelegatingNode(), ObserverModifierNode, SemanticsModifierNode, CompositionLocalConsumerModifierNode {

  override val shouldAutoInvalidate: Boolean get() = false

  /** La miniatura che si disegna adesso (quella di [image] quando c'e'). */
  private var bitmap: ImageBitmap? = null
  private var isPressed = false
  private var isSelected = false
  private var inSelectionMode = false
  private var isHidden = false

  /** Wave 3: il disco di presenza che la cella disegna adesso ([GalleryPresence.shownIn]); null = nessuno. E' dentro la cache del disegno. */
  private var shownPresence: GalleryPresence? = null

  /** Wave A1: il segnaposto che si disegna adesso ([placeholder], o quello arrivato da [placeholderState]). */
  private var shownPlaceholder: ImageBitmap? = null

  /** La dissolvenza della miniatura che arriva mentre la cella e' sullo schermo (e la griglia e' ferma). */
  private val imageAlpha = Animatable(1f)
  private var fadeJob: Job? = null

  /**
   * Wave A1: i pennelli del ritaglio, uno per la foto e uno per il segnaposto, tenuti per bitmap e misura: si rifanno quando cambia l'immagine,
   * non quando cambiano i segni (prima ogni ricostruzione della cache rifaceva `BitmapShader` e matrice). Servono solo alle celle con l'angolo:
   * quelle squadrate della parete di foto disegnano la bitmap direttamente ([drawCropped]).
   */
  private val photoBrush = CropBrushCache()
  private val placeholderBrush = CropBrushCache()

  /** Wave A1: la disposizione dei segni, tenuta per segni, disco, misura e stile (misurare il testo della durata costa). */
  private var badgeLayoutCache: BadgeLayout? = null
  private var badgeLayoutFor: GalleryGridCellBadges? = null
  private var badgeLayoutPresence: GalleryPresence? = null
  private var badgeLayoutSize: Size = Size.Unspecified
  private var badgeLayoutStyle: GalleryGridCellStyle? = null

  /** La cella selezionata: la foto si rimpicciolisce in una cornice dell'accento. */
  private val selectedProgress = Animatable(0f)

  private val cache = delegate(CacheDrawModifierNode { buildDraw() })

  override fun onAttach() {
    observe(initial = true)
  }

  override fun onObservedReadsChanged() {
    observe(initial = false)
  }

  fun update(
    key: Any,
    image: State<ImageBitmap?>,
    fallback: ImageBitmap?,
    placeholder: ImageBitmap?,
    placeholderState: State<ImageBitmap?>?,
    placeholderColor: Color,
    badges: GalleryGridCellBadges,
    style: GalleryGridCellStyle,
    interaction: GalleryGridInteractionState,
    actions: GalleryGridCellActions,
  ) {
    val newItem = key != this.key || image !== this.image
    // Cio' che il lettore di schermo legge cambia con un'altra cella, con le azioni, con i segni e con la miniatura (o il ripiego) che c'e' o non
    // c'e': per il resto (la stessa cella che si ridisegna) la semantica non si invalida. Ogni invalidazione costa una chiamata al sistema se un servizio di
    // accessibilita' (o UiAutomation) e' acceso: sul Tab S9 erano ~0,13 ms a cella, 98 celle in un cambio di livello.
    val semanticsChanged = newItem || actions !== this.actions || badges != this.badges || (fallback == null) != (this.fallback == null)
    // Cantiere 5B: la cache del disegno si rifa' solo se cambia cio' che `buildDraw` mette dentro (la foto mostrata, il segnaposto, i segni, lo
    // stile) e il disegno si ripete solo se cambia cio' che legge al momento (l'interazione). Prima ogni `update` (un ripiego che se ne va dopo
    // l'arrivo della miniatura, delle azioni nuove, una riga ricomposta per il flag di un'altra cella) rifaceva tutto.
    val drawChange = gridCellDrawChange(
      newItem = newItem,
      showsBitmap = bitmap != null,
      oldFallback = this.fallback, newFallback = fallback,
      oldPlaceholder = this.placeholder, newPlaceholder = placeholder,
      oldBadges = this.badges, newBadges = badges,
      oldStyle = this.style, newStyle = style,
      oldInteraction = this.interaction, newInteraction = interaction,
    )
    // Wave A1: il segnaposto che arriva da uno stato e la tinta si leggono al disegno: basta ridisegnare.
    val placeholderSourceChanged = placeholderState !== this.placeholderState || placeholderColor != this.placeholderColor
    this.key = key
    this.image = image
    this.fallback = fallback
    this.placeholder = placeholder
    this.placeholderState = placeholderState
    this.placeholderColor = placeholderColor
    this.badges = badges
    this.style = style
    this.interaction = interaction
    this.actions = actions
    if (newItem) {
      // Un'altra cella (la fila e' stata riusata per un'altra posizione): niente animazioni ereditate.
      bitmap = null
      isPressed = false
      isSelected = false
    }
    if (isAttached) observe(initial = newItem)
    when {
      drawChange == GridCellDrawChange.REBUILD -> cache.invalidateDrawCache()
      drawChange == GridCellDrawChange.REDRAW || placeholderSourceChanged -> cache.invalidateDraw()
      else -> Unit
    }
    if (semanticsChanged) invalidateSemantics()
  }

  private fun observe(initial: Boolean) {
    var newBitmap: ImageBitmap? = null
    var newPressed = false
    var newMode = false
    var newSelected = false
    var newHidden = false
    var newFiltered = false
    var newPlaceholder: ImageBitmap? = null
    val presence = badges.presence
    observeReads {
      newBitmap = image.value
      // Wave A1: il segnaposto che si decodifica altrove si osserva qui, come la miniatura (null se la cella ne ha gia' uno, o nessuno).
      newPlaceholder = placeholder ?: placeholderState?.value
      newPressed = interaction.pressedKey == key
      newMode = interaction.selectionMode
      newSelected = newMode && key in interaction.selectedKeys
      newHidden = interaction.hiddenKey == key
      // Wave 3: il filtro si legge (e si osserva) solo se il disco di questa cella dipende da lui: un filtro che cambia non tocca le altre.
      if (presence?.contextual == true) newFiltered = interaction.filterActive
    }
    val reduced = currentValueOf(LocalFluidMotionPolicy).reducedMotion

    // Wave 3 (Cantiere 8): il disco di presenza e' nella cache del disegno; la si rifa' solo se il disco che si vede cambia davvero (entrare
    // in selezione con un «solo sul NAS», un filtro che si accende), non per ogni cella a ogni cambio di modo.
    val newShown = presence.shownOrNull(selecting = newMode, filtered = newFiltered)
    if (newShown != shownPresence) {
      shownPresence = newShown
      cache.invalidateDrawCache()
    }

    if (newPlaceholder !== shownPlaceholder) {
      shownPlaceholder = newPlaceholder
      // Il disegno legge il segnaposto al momento: la cache (sagoma, segni) resta.
      cache.invalidateDraw()
    }

    if (newBitmap !== bitmap) {
      // Wave A1: niente dissolvenza mentre la griglia si muove (letto senza osservarlo: muoversi non ridisegna nessuna cella).
      val arriving = bitmap == null && newBitmap != null && !initial && !reduced &&
        !Snapshot.withoutReadObservation { interaction.contentMoving() }
      val loadedChanged = (bitmap == null) != (newBitmap == null)
      bitmap = newBitmap
      if (arriving) {
        fadeJob?.cancel()
        fadeJob = coroutineScope.launch {
          imageAlpha.snapTo(0f)
          imageAlpha.animateTo(1f, FluidMotion.fadeIn())
        }
      } else if (imageAlpha.value != 1f || imageAlpha.isRunning) {
        // Una coroutine per cella (e il suo `CoroutineScope`) costava ~0,13 ms: si lancia solo se c'e' davvero da riportare l'alfa a 1.
        fadeJob?.cancel()
        fadeJob = coroutineScope.launch { imageAlpha.snapTo(1f) }
      }
      // Wave A1: la foto si legge al disegno (pennello tenuto per bitmap): basta ridisegnare, la disposizione dei segni resta.
      cache.invalidateDraw()
      // "In caricamento" vale finche' la miniatura non c'e': si aggiorna solo quando arriva o se ne va. A un nodo appena agganciato (`initial`) la semantica
      // la invalida gia' l'aggancio al `LayoutNode`, e a uno riusato `update`: qui non si ripete.
      if (loadedChanged && !initial) invalidateSemantics()
    }
    if (newPressed != isPressed) {
      isPressed = newPressed
      cache.invalidateDraw()
    }
    if (newHidden != isHidden) {
      isHidden = newHidden
      cache.invalidateDraw()
    }
    if (newMode != inSelectionMode) {
      inSelectionMode = newMode
      cache.invalidateDraw()
      invalidateSemantics()
    }
    if (newSelected != isSelected) {
      isSelected = newSelected
      val target = if (newSelected) 1f else 0f
      coroutineScope.launch {
        if (initial || reduced) selectedProgress.snapTo(target) else selectedProgress.animateTo(target, FluidMotion.standard())
      }
      invalidateSemantics()
    } else if (initial) {
      val target = if (newSelected) 1f else 0f
      if (selectedProgress.value != target || selectedProgress.isRunning) coroutineScope.launch { selectedProgress.snapTo(target) }
    }
  }

  override fun SemanticsPropertyReceiver.applySemantics() {
    // Wave B (B8) · la cella esclusa e' un posto vuoto: niente descrizione (data, luogo) e niente tocco, pressione lunga o azioni sul media revocato.
    val target = key
    val source = actions
    val place = source.place(target, interaction.excluded)
    if (place == GalleryGridCellActions.Excluded) return
    val s = style
    contentDescription = source.describeAt(target, place)
    val chosen = isSelected
    if (inSelectionMode) {
      role = Role.Checkbox
      toggleableState = ToggleableState(chosen)
      selected = chosen
      stateDescription = if (chosen) s.selectedText else s.notSelectedText
    } else {
      role = Role.Button
      if (bitmap == null && fallback == null && !badges.unreadable) stateDescription = s.loadingText
    }
    // Un servizio può conservare il callback oltre il riuso della riga. Non indirizzarlo mai alla nuova cella.
    onClick(label = actions.clickLabel) {
      if (key != target || interaction.excluded?.invoke(target) == true) return@onClick false
      actions.click(target)
      true
    }
    onLongClick(label = actions.longClickLabel) {
      if (key != target || interaction.excluded?.invoke(target) == true) return@onLongClick false
      actions.longClick(target)
      true
    }
    if (place >= 0) collectionItemInfo = CollectionItemInfo(rowIndex = place, rowSpan = 1, columnIndex = 0, columnSpan = 1)
    val extra = source.customActionsAt(target, place)
    if (extra.isNotEmpty()) customActions = extra.map { action ->
      CustomAccessibilityAction(action.label) {
        key == target && source === actions && interaction.excluded?.invoke(target) != true && source.runCustomAction(target, action)
      }
    }
  }

  private fun CacheDrawScope.buildDraw(): DrawResult {
    val s = style
    val outline = s.outlineFor(size)
    // Wave A1: le celle squadrate della parete di foto (angolo 0) disegnano la bitmap ritagliata con `drawImage`, senza shader ne' sagoma.
    val square = s.cornerScale == 0f
    val badgeLayout = badgeLayoutFor(s, size)
    val indicatorCenter = Offset(s.badgeInset + s.indicator / 2f, s.badgeInset + s.indicator / 2f)

    return onDrawBehind {
      // CU-1: la cella da cui esce o in cui rientra la foto del viewer resta vuota.
      if (isHidden) return@onDrawBehind
      // Wave B (B8) · la cella esclusa: il solo segnaposto della palette (non la tinta del ThumbHash, che viene dalla foto), nessun altro pixel.
      // Leggere qui evita di attendere la notifica di observeReads per il primo disegno dopo una revoca.
      if (interaction.excluded?.invoke(key) == true) {
        drawOutline(outline, s.placeholderTint)
        return@onDrawBehind
      }
      interaction.drawProbe?.invoke(key)
      val pressAmount = if (isPressed) interaction.pressProgress.value.coerceIn(0f, 1f) else 0f
      val pressScale = lerpFloat(1f, GalleryCellDefaults.PressedScale, pressAmount)
      val selectedAmount = selectedProgress.value.coerceIn(0f, 1f)
      val modeAmount = if (inSelectionMode || interaction.selectionModeProgress.isRunning) {
        interaction.selectionModeProgress.value.coerceIn(0f, 1f)
      } else {
        0f
      }
      // Letti al disegno (Wave A1): la miniatura e il segnaposto che arrivano ridisegnano senza ricostruire la cache.
      val shown = bitmap
      val photo = shown ?: fallback
      val under = shownPlaceholder

      // Wave A1: a riposo (nessuna pressione, nessuna selezione) niente trasformazioni: la cella si disegna dritta.
      scaledIf(pressScale) {
        // 1. La cornice dell'accento, solo attorno alla foto rimpicciolita di una cella selezionata.
        if (selectedAmount > 0f) drawOutline(outline, s.frameColor, alpha = selectedAmount)

        // 2. La foto: sotto il ripiego (se e' la miniatura che arriva), o il segnaposto, o la tinta; sopra la miniatura.
        scaledIf(lerpFloat(1f, GalleryCellDefaults.SelectedScale, selectedAmount)) {
          val alpha = if (photo != null) imageAlpha.value.coerceIn(0f, 1f) else 0f
          if (alpha < 1f) {
            val underlay = if (shown != null) fallback ?: under else under
            when {
              underlay == null -> drawOutline(outline, if (placeholderColor.isSpecified) placeholderColor else s.placeholderTint)
              underlay === fallback -> drawCropped(underlay, outline, square, photoBrush, 1f, separate = true)
              else -> drawCropped(underlay, outline, square, placeholderBrush, 1f)
            }
            if (badges.unreadable) drawBroken(s)
          }
          if (photo != null && alpha > 0f) drawCropped(photo, outline, square, photoBrush, alpha)
          if (pressAmount > 0f) drawOutline(outline, s.pressDim, alpha = pressAmount)
        }

        // 3. I segni: quelli del contenuto agli angoli in basso, la presenza in alto a destra.
        badgeLayout?.let { drawBadges(s, it) }

        // 4. Il cerchio di selezione, in alto a sinistra.
        if (modeAmount > 0f) drawSelectionIndicator(s, indicatorCenter, modeAmount, selectedAmount)
      }
    }
  }

  /** Wave A1: la disposizione dei segni, rifatta solo se cambiano i segni, il disco che si vede, la misura o lo stile. */
  private fun CacheDrawScope.badgeLayoutFor(s: GalleryGridCellStyle, size: Size): BadgeLayout? {
    if (badgeLayoutFor == badges && badgeLayoutPresence == shownPresence && badgeLayoutSize == size && badgeLayoutStyle === s) {
      return badgeLayoutCache
    }
    val layout = if (min(size.width, size.height) >= s.badgesMinSide) layoutBadges(s, badges, shownPresence, size) else null
    badgeLayoutCache = layout
    badgeLayoutFor = badges
    badgeLayoutPresence = shownPresence
    badgeLayoutSize = size
    badgeLayoutStyle = s
    return layout
  }

  /**
   * [image] ritagliata al centro nella cella (come `ContentScale.Crop`). Squadrata ([square]): `drawImage` con il rettangolo sorgente, nessun
   * pennello. Con l'angolo: la sagoma riempita con il pennello di [brushes]. [separate]: il ripiego sotto una miniatura che arriva, che non
   * deve prendere il posto del pennello della miniatura (si rifa' al volo: succede solo durante una dissolvenza).
   */
  private fun DrawScope.drawCropped(
    image: ImageBitmap,
    outline: Outline,
    square: Boolean,
    brushes: CropBrushCache,
    alpha: Float,
    separate: Boolean = false,
  ) {
    if (square) {
      drawCroppedImage(image, alpha)
    } else {
      drawOutline(outline, if (separate) cropBrush(image, size) else brushes.brushFor(image, size), alpha = alpha)
    }
  }

  private fun DrawScope.drawBroken(s: GalleryGridCellStyle) {
    val side = min(s.brokenSize, min(size.width, size.height) / 2f)
    translate((size.width - side) / 2f, (size.height - side) / 2f) {
      with(s.broken) { draw(Size(side, side), colorFilter = s.unreadableFilter) }
    }
  }

  private fun DrawScope.drawSelectionIndicator(s: GalleryGridCellStyle, center: Offset, mode: Float, fill: Float) {
    val radius = s.indicator / 2f
    drawCircle(s.ringFill, radius = radius, center = center, alpha = mode * (1f - fill))
    if (fill > 0f) drawCircle(s.selectedFill, radius = radius, center = center, alpha = mode * fill)
    drawCircle(s.badgeContent, radius = radius - s.ring / 2f, center = center, alpha = mode, style = Stroke(width = s.ring))
    if (fill > 0f) {
      val side = s.checkSize * fill
      translate(center.x - side / 2f, center.y - side / 2f) {
        with(s.check) { draw(Size(side, side), alpha = mode, colorFilter = s.checkFilter) }
      }
    }
  }

  private fun DrawScope.drawBadges(s: GalleryGridCellStyle, layout: BadgeLayout) {
    layout.end?.let { pill ->
      translate(pill.left, pill.top) {
        drawPill(s, pill)
        translate(s.labeledPadding, (pill.size.height - s.badgeGlyph) / 2f) {
          with(s.play) { draw(Size(s.badgeGlyph, s.badgeGlyph), colorFilter = s.onPhotoFilter) }
        }
        pill.text?.let { text ->
          drawText(text, topLeft = Offset(s.labeledPadding + s.badgeGlyph + s.glyphGap, (pill.size.height - text.size.height) / 2f))
        }
      }
    }
    layout.start?.let { pill ->
      translate(pill.left, pill.top) {
        drawPill(s, pill)
        var x = (pill.size.width - pill.glyphsWidth) / 2f
        val y = (pill.size.height - s.badgeGlyph) / 2f
        for (painter in pill.glyphs) {
          translate(x, y) { with(painter) { draw(Size(s.badgeGlyph, s.badgeGlyph), colorFilter = s.onPhotoFilter) } }
          x += s.badgeGlyph + s.clusterGap
        }
        pill.copies?.let { number ->
          translate(x, y) { with(s.copies) { draw(Size(s.badgeGlyph, s.badgeGlyph), colorFilter = s.onPhotoFilter) } }
          drawText(number, topLeft = Offset(x + s.badgeGlyph + s.glyphGap, (pill.size.height - number.size.height) / 2f))
        }
      }
    }
    layout.presence?.let { disc ->
      translate(disc.left, disc.top) {
        drawPill(s, disc)
        val glyph = disc.glyphsWidth
        translate((disc.size.width - glyph) / 2f, (disc.size.height - glyph) / 2f) {
          with(disc.glyphs.single()) { draw(Size(glyph, glyph), colorFilter = s.onPhotoFilter) }
        }
      }
    }
  }

  private fun DrawScope.drawPill(s: GalleryGridCellStyle, pill: Pill) {
    drawOutline(pill.outline, s.badgeScrim)
    drawOutline(pill.outline, s.badgeHairline, style = Stroke(width = s.hairline))
  }

  override fun onDetach() {
    bitmap = null
    shownPlaceholder = null
    fadeJob = null
    photoBrush.clear()
    placeholderBrush.clear()
  }
}

/** Wave A1: senza trasformazione quando il fattore e' 1 (la cella a riposo): niente `save`/`concat`/`restore` per cella a ogni fotogramma. */
private inline fun DrawScope.scaledIf(factor: Float, block: DrawScope.() -> Unit) {
  if (factor == 1f) block() else scale(factor, block = block)
}

/** Wave A1: [image] ritagliata al centro dentro la cella (come `ContentScale.Crop`) con `drawImage`, per le celle squadrate. */
private fun DrawScope.drawCroppedImage(image: ImageBitmap, alpha: Float) {
  val width = size.width.roundToInt()
  val height = size.height.roundToInt()
  if (width <= 0 || height <= 0) return
  val bw = max(1, image.width)
  val bh = max(1, image.height)
  val scale = max(width.toFloat() / bw, height.toFloat() / bh)
  val srcWidth = (width / scale).roundToInt().coerceIn(1, bw)
  val srcHeight = (height / scale).roundToInt().coerceIn(1, bh)
  drawImage(
    image = image,
    srcOffset = IntOffset((bw - srcWidth) / 2, (bh - srcHeight) / 2),
    srcSize = IntSize(srcWidth, srcHeight),
    dstSize = IntSize(width, height),
    alpha = alpha,
  )
}

/** Wave A1: il pennello del ritaglio di una bitmap, tenuto finche' non cambiano la bitmap o la misura. */
private class CropBrushCache {
  private var image: ImageBitmap? = null
  private var size: Size = Size.Unspecified
  private var brush: ShaderBrush? = null

  fun brushFor(image: ImageBitmap, size: Size): ShaderBrush {
    val cached = brush
    if (cached != null && image === this.image && size == this.size) return cached
    return cropBrush(image, size).also {
      this.image = image
      this.size = size
      brush = it
    }
  }

  fun clear() {
    image = null
    brush = null
  }
}

/** Una pillola di badge, gia' misurata: dove sta, quanto e' grande, cosa contiene. */
private class Pill(
  val left: Float,
  val top: Float,
  val size: Size,
  val outline: Outline,
  val text: TextLayoutResult? = null,
  val glyphs: List<VectorPainter> = emptyList(),
  val glyphsWidth: Float = 0f,
  /** Il segno "copie" (D36), dopo i glifi del contenuto: il glifo e, accanto, il numero. */
  val copies: TextLayoutResult? = null,
)

private class BadgeLayout(val start: Pill?, val end: Pill?, val presence: Pill?)

/** Le misure dei segni di una cella, in pixel. */
@Immutable
internal data class BadgeMetrics(
  val badgeHeight: Float,
  val glyph: Float,
  val inset: Float,
  val iconPadding: Float,
  val labeledPadding: Float,
  val glyphGap: Float,
  val clusterGap: Float,
  val rowGap: Float,
  val indicator: Float,
  val presenceDisc: Float,
  val presenceGlyph: Float,
  val quietDisc: Float,
  val quietGlyph: Float,
  val minSide: Float,
)

/** Le misure dei segni di una cella a una densita' (pixel): quelle dello stile, e dei test della disposizione. */
internal fun badgeMetrics(density: Density): BadgeMetrics = with(density) {
  BadgeMetrics(
    badgeHeight = GalleryDimens.BadgeHeight.toPx(),
    glyph = GalleryDimens.BadgeGlyph.toPx(),
    inset = GalleryDimens.BadgeInset.toPx(),
    iconPadding = BadgeIconPadding.toPx(),
    labeledPadding = BadgeLabeledPadding.toPx(),
    glyphGap = BadgeGlyphGap.toPx(),
    clusterGap = BadgeClusterGap.toPx(),
    rowGap = BadgeRowGap.toPx(),
    indicator = GalleryDimens.SelectionIndicator.toPx(),
    presenceDisc = GalleryDimens.BadgeHeight.toPx(),
    presenceGlyph = GalleryDimens.BadgeGlyph.toPx(),
    quietDisc = QuietPresenceDisc.toPx(),
    quietGlyph = QuietPresenceGlyph.toPx(),
    minSide = BadgesMinCell.toPx(),
  )
}

/** Dove stanno i segni di una cella: rettangoli in pixel della cella, null dove il segno non c'e' (o non ci sta). */
@Immutable
internal data class BadgeSlots(
  /** I segni del contenuto (preferito, modificata), in basso a sinistra. */
  val start: Rect?,
  /** La durata di un video, in basso a destra. */
  val end: Rect?,
  /** La presenza, in alto a destra. */
  val presence: Rect?,
  /** Il cerchio della selezione, in alto a sinistra: c'e' sempre, la selezione puo' cominciare in ogni momento. */
  val indicator: Rect,
)

/**
 * La **gerarchia** dei segni di una cella (G2, `docs/grafica-progetto.md` §12), in un posto solo e senza disegnare niente
 * (la verifica `GalleryCellBadgesTest`, il test dei bordi della cella):
 *  - in alto a sinistra il cerchio della selezione: e' un controllo, vince su tutto;
 *  - in basso a destra la **durata** di un video, che in basso ha la precedenza;
 *  - in basso a sinistra i segni del contenuto (preferito, modificata), solo se ci stanno per intero accanto alla durata;
 *  - in alto a destra la **presenza** (disco intero o piccolo, [GalleryPresence.prominent]), solo se resta staccata dal
 *    cerchio della selezione e dalla fila in basso.
 * Sotto [BadgeMetrics.minSide] di lato corto (il livello Anni) nessun segno, come prima della G2.
 */
internal fun badgeSlots(
  width: Float,
  height: Float,
  m: BadgeMetrics,
  contentGlyphs: Int,
  durationTextWidth: Float?,
  presence: GalleryPresence?,
  copiesTextWidth: Float? = null,
): BadgeSlots {
  val indicator = Rect(m.inset, m.inset, m.inset + m.indicator, m.inset + m.indicator)
  if (min(width, height) < m.minSide) return BadgeSlots(null, null, null, indicator)
  val rowWidth = width - 2 * m.inset
  val top = height - m.inset - m.badgeHeight
  var end: Rect? = null
  if (durationTextWidth != null) {
    val pillWidth = max(m.badgeHeight, min(rowWidth, m.labeledPadding * 2 + m.glyph + m.glyphGap + durationTextWidth))
    end = Rect(width - m.inset - pillWidth, top, width - m.inset, top + m.badgeHeight)
  }
  var start: Rect? = null
  if (contentGlyphs > 0 || copiesTextWidth != null) {
    val pillWidth = max(m.badgeHeight, startContentWidth(m, contentGlyphs, copiesTextWidth) + 2 * startPadding(m, copiesTextWidth))
    val room = rowWidth - (end?.let { it.width + m.rowGap } ?: 0f)
    if (pillWidth <= room) start = Rect(m.inset, top, m.inset + pillWidth, top + m.badgeHeight)
  }
  var disc: Rect? = null
  if (presence != null) {
    val side = if (presence.prominent) m.presenceDisc else m.quietDisc
    val candidate = Rect(width - m.inset - side, m.inset, width - m.inset, m.inset + side)
    val clearOfIndicator = candidate.left >= indicator.right + m.rowGap
    val clearOfRow = candidate.bottom + m.rowGap <= top
    if (clearOfIndicator && clearOfRow) disc = candidate
  }
  return BadgeSlots(start, end, disc, indicator)
}

/**
 * La larghezza di cio' che sta nella pillola in basso a sinistra: i glifi del contenuto (preferito, modificata) e, se la cella e' una
 * pila di copie simili (D36), il glifo "copie" con il numero accanto.
 */
private fun startContentWidth(m: BadgeMetrics, contentGlyphs: Int, copiesTextWidth: Float?): Float {
  val glyphs = if (contentGlyphs > 0) contentGlyphs * m.glyph + (contentGlyphs - 1) * m.clusterGap else 0f
  if (copiesTextWidth == null) return glyphs
  return glyphs + (if (contentGlyphs > 0) m.clusterGap else 0f) + m.glyph + m.glyphGap + copiesTextWidth
}

/** Col numero delle copie la pillola ha l'imbottitura di quelle con il testo (come la durata), senza solo i glifi quella stretta. */
private fun startPadding(m: BadgeMetrics, copiesTextWidth: Float?): Float = if (copiesTextWidth != null) m.labeledPadding else m.iconPadding

/** Il numero delle copie come si scrive nella cella: da 2 a 99, poi "99+". */
private fun copiesLabel(copies: Int): String = if (copies > MaxCopiesShown) "$MaxCopiesShown+" else copies.toString()

/**
 * I segni della cella, misurati e messi al loro posto da [badgeSlots]. [presence] e' il disco che si vede adesso (Wave 3: quello dei segni,
 * filtrato da [GalleryPresence.shownIn]), non quello dei segni cosi' com'e'.
 */
private fun CacheDrawScope.layoutBadges(s: GalleryGridCellStyle, badges: GalleryGridCellBadges, presence: GalleryPresence?, size: Size): BadgeLayout? {
  val glyphs = buildList {
    if (badges.favorite) add(s.favorite)
    if (badges.edited) add(s.edited)
  }
  val showCopies = badges.copies > 1
  if (glyphs.isEmpty() && badges.duration == null && presence == null && !showCopies) return null
  val text = badges.duration?.let { s.textMeasurer.measure(it, s.badgeText, maxLines = 1) }
  val copiesText = if (showCopies) s.textMeasurer.measure(copiesLabel(badges.copies), s.badgeText, maxLines = 1) else null
  val slots = badgeSlots(size.width, size.height, s.metrics, glyphs.size, text?.size?.width?.toFloat(), presence, copiesText?.size?.width?.toFloat())
  fun pill(
    rect: Rect,
    text: TextLayoutResult? = null,
    glyphs: List<VectorPainter> = emptyList(),
    glyphsWidth: Float = 0f,
    copies: TextLayoutResult? = null,
  ): Pill {
    val pillSize = Size(rect.width, rect.height)
    return Pill(rect.left, rect.top, pillSize, s.capsule(pillSize), text, glyphs, glyphsWidth, copies)
  }
  val end = slots.end?.let { pill(it, text = text) }
  val start = slots.start?.let {
    pill(it, glyphs = glyphs, glyphsWidth = startContentWidth(s.metrics, glyphs.size, copiesText?.size?.width?.toFloat()), copies = copiesText)
  }
  val disc = presence?.let { p ->
    slots.presence?.let { rect ->
      pill(rect, glyphs = listOf(s.presenceGlyphs[p.ordinal]), glyphsWidth = if (p.prominent) s.metrics.presenceGlyph else s.metrics.quietGlyph)
    }
  }
  return BadgeLayout(start, end, disc)
}

/** Il glifo di uno stato di presenza: gli stessi di `GalleryBadge` per telefono, NAS e al sicuro. */
internal val GalleryPresence.glyph: ImageVector
  get() = when (this) {
    GalleryPresence.PhoneOnly -> FluidIcons.PhoneAndroid
    GalleryPresence.NasOnly -> FluidIcons.Cloud
    GalleryPresence.ToVerify -> FluidIcons.HourglassTop
    GalleryPresence.Both -> FluidIcons.CloudDone
    GalleryPresence.Safe -> FluidIcons.VerifiedUser
    GalleryPresence.Problem -> FluidIcons.PriorityHigh
  }

/** Un pennello che disegna [image] ritagliata al centro dentro [size] (come `ContentScale.Crop`), filtrata. */
private fun cropBrush(image: ImageBitmap, size: Size): ShaderBrush {
  val bitmap = image.asAndroidBitmap()
  val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
  val scale = max(size.width / max(1, bitmap.width), size.height / max(1, bitmap.height))
  val matrix = Matrix()
  matrix.setScale(scale, scale)
  matrix.postTranslate((size.width - bitmap.width * scale) / 2f, (size.height - bitmap.height * scale) / 2f)
  shader.setLocalMatrix(matrix)
  return ShaderBrush(shader)
}

private val BadgeIconPadding = 4.dp
private val BadgeLabeledPadding = 7.dp
private val BadgeGlyphGap = 3.dp
private val BadgeClusterGap = 4.dp
private val BadgeRowGap = 4.dp
private val BadgeHairline = 0.5.dp
private val SelectionRing = 1.75.dp
private val SelectionCheck = 14.dp
private val BrokenGlyph = 24.dp

/** Sotto questo lato i badge non ci stanno con garbo (il livello Anni): la cella resta pulita, come in Foto. */
private val BadgesMinCell = 64.dp

/** Il disco piccolo della presenza di tutti i giorni (sul telefono e sul NAS, al sicuro) e il suo glifo. */
private val QuietPresenceDisc = 18.dp
private val QuietPresenceGlyph = 12.dp

/** Il lato a cui la cella prende tutto il raggio di `FluidRadius.Small`; sotto, il raggio scala col lato. */
private val CornerReferenceCell = 100.dp
private const val MinCornerShare = 0.45f
private const val MaxCachedOutlines = 64
private const val MaxCopiesShown = 99
private const val PressedDimAlpha = 0.16f
private const val HairlineAlpha = 0.28f
private const val RingFillAlpha = 0.28f
private const val PlaceholderAccentShare = 0.14f
private const val TextCacheSize = 64
