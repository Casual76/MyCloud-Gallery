package dev.pampa.mycloudgallery.feature.library.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.FluidReorderStrings
import dev.antigravity.fluidengine.ui.fluid.FluidToggleRow
import dev.antigravity.fluidengine.ui.fluid.fluidMoved
import dev.antigravity.fluidengine.ui.fluid.fluidReorderable
import dev.antigravity.fluidengine.ui.fluid.icons.DragHandle
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.rememberFluidReorderState
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.feature.library.R

// "Modifica Raccolte" (Fase 7, P11, D33, §2.7): l'elenco delle sezioni da riordinare e da mostrare o nascondere, fatto solo con i
// componenti dell'engine. Ogni riga e' UN controllo per chi usa TalkBack: l'interruttore "Mostra" con il nome della sezione, la sua
// posizione e le azioni "Sposta su" e "Sposta giu'" (solo quelle possibili). Bersagli da 48 dp: la riga e la maniglia.
//
// Wave B (Fluid Engine 4.0 R38, «il vetro ma soprattutto le funzioni»): il riordino e' quello nativo dell'engine (`fluidReorderable` su
// `rememberFluidReorderState`): si tiene premuta una riga (o la sua maniglia) e la si trascina; la riga si solleva come una goccia di vetro
// sopra la lavata della pagina (dove il vetro non c'e', cresce e proietta l'ombra di piattaforma dell'engine), i vicini scalano con
// `FluidMotion`, un colpo d'aptica per ogni posto passato, la posa segue la velocita' del dito. Niente piu' `Modifier.shadow` scritto a
// mano e niente piu' gesto della maniglia fatto in casa. L'interruttore "Mostra" e' `FluidToggleRow` (il pomello si trascina, una
// vibrazione per cambio, un nodo solo per TalkBack).

/** Il segno di una maniglia nei test e negli strumenti di prova: `collections-handle-<codice>`. */
internal fun handleTag(code: String): String = "collections-handle-$code"

/**
 * Il tetto, in pixel, dell'elenco delle sezioni dentro la pagina. L'elenco e' una lista pigra (il riordino dell'engine legge le righe dalla
 * sua disposizione) annidata nella lista della pagina, che le da' un'altezza infinita: una lista pigra vuole un'altezza finita. Non scorre
 * mai da se' (le sezioni sono una decina) e si misura alta quanto le sue righe: il tetto serve solo a renderla misurabile.
 */
private const val EditListMaxHeightPx: Int = 1 shl 17

/** Le voci della schermata "Modifica Raccolte" nella lista della pagina: una frase, l'avviso se un salvataggio e' fallito, le righe, la nota. */
internal fun LazyListScope.collectionsEditItems(
  state: CollectionsLayoutState,
  onReorder: (List<String>) -> Unit,
  onSetShown: (String, Boolean) -> Unit,
) {
  item(key = "edit-intro") { EditNote(stringResource(R.string.collections_edit_intro)) }
  if (state.saveFailed) {
    item(key = "edit-failed") { EditNote(stringResource(R.string.collections_edit_save_failed), warning = true) }
  }
  item(key = "edit-rows") { EditableSections(state.sections, onReorder, onSetShown, rejections = state.saveFailures) }
  item(key = "edit-note") { EditNote(stringResource(R.string.collections_edit_note)) }
}

@Composable
private fun EditNote(text: String, warning: Boolean = false) {
  Text(
    text = text,
    modifier = Modifier.fillMaxWidth().padding(horizontal = CollectionsDimens.NoteInset, vertical = CollectionsDimens.NoteGap),
    style = MaterialTheme.typography.bodyMedium,
    color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

/**
 * L'ordine delle sezioni mentre si modifica. Segue quello salvato quando cambia (salvato qui, o su un altro dispositivo) e mai sotto il dito;
 * il trascinamento lo cambia a ogni posto passato **senza salvare**, e il rilascio (o un'azione di TalkBack) lo salva una volta.
 *
 * Dopo un salvataggio l'ordine mostrato resta quello nuovo finche' quello salvato non arriva: la riga posata non torna indietro di un
 * fotogramma mentre il deposito scrive.
 *
 * M6 (revisione Wave B): se il deposito **rifiuta** l'ordine, l'attesa finisce. Il controllore riporta indietro l'ordine salvato e conta il rifiuto
 * ([CollectionsLayoutState.saveFailures], qui [follow] `rejections`): un conteggio nuovo lascia l'ordine che si aspettava e torna a quello salvato,
 * anche quando il ritorno e' arrivato prima che la composizione vedesse l'ordine nuovo (l'ordine salvato e' identico a quello gia' visto) o quando il
 * salvataggio era gia' fallito una volta. Prima l'ordine rifiutato restava sullo schermo come se fosse salvato.
 */
@Stable
internal class EditOrder(initial: List<String>, rejections: Int = 0, private val commit: (List<String>) -> Unit) {

  /** L'ordine mostrato adesso. */
  var order: List<String> by mutableStateOf(initial)
    private set

  private var seen: List<String> = initial
  private var pending: List<String>? = null

  /** I rifiuti del deposito: l'ultimo conteggio ricevuto e quello gia' considerato (M6). */
  private var rejections: Int = rejections
  private var handled: Int = rejections

  /**
   * L'ordine salvato e' [external]: lo si segue se e' cambiato, mai mentre il dito tiene una riga ([dragging]). M6: [rejections] e' quante scelte il
   * deposito ha rifiutato finora; un conteggio nuovo (fuori dal trascinamento) riporta all'ordine salvato e chiude l'attesa.
   */
  fun follow(external: List<String>, dragging: Boolean, rejections: Int = this.rejections) {
    this.rejections = rejections
    if (dragging) return
    if (rejections != handled) {
      handled = rejections
      seen = external
      pending = null
      if (order != external) order = external
      return
    }
    if (external != seen) {
      seen = external
      pending = null
      if (order != external) order = external
    } else if (pending == null && order != external) {
      order = external
    }
  }

  /** Il dito ha portato la riga del posto [from] al posto [to] (fra le righe mostrate): si vede subito, si salva al rilascio. */
  fun move(from: Int, to: Int) {
    if (from !in order.indices || to !in order.indices) return
    order = order.fluidMoved(from, to)
  }

  /** Il dito si e' sollevato: l'ordine mostrato si salva. Un rifiuto arrivato mentre il dito teneva la riga e' superato da questa scelta (M6). */
  fun save() {
    if (order == seen) return
    handled = rejections
    pending = order
    commit(order)
  }

  /** "Sposta su" (-1) e "Sposta giu'" (+1): il nuovo ordine (gia' salvato), o null se la riga e' gia' in cima o in fondo. */
  fun moveBy(code: String, delta: Int): List<String>? {
    val next = CollectionsLayout.moved(order, code, delta) ?: return null
    order = next
    handled = rejections
    pending = next
    commit(next)
    return next
  }
}

/** Le sezioni che ci sono adesso, nell'ordine scelto, tutte (anche le nascoste): riordinabili e con l'interruttore "Mostra". */
@Composable
internal fun EditableSections(
  sections: List<CollectionsSection>,
  onReorder: (List<String>) -> Unit,
  onSetShown: (String, Boolean) -> Unit,
  /** M6: quante scelte il deposito ha rifiutato finora ([CollectionsLayoutState.saveFailures]). */
  rejections: Int = 0,
) {
  val byCode = sections.associateBy { it.code }
  val commit by rememberUpdatedState(onReorder)
  val edit = remember { EditOrder(sections.map { it.code }, rejections) { commit(it) } }
  val listState = rememberLazyListState()
  val reorder = rememberFluidReorderState(
    listState = listState,
    onMove = { from, to -> edit.move(from, to) },
    onDragEnd = { edit.save() },
  )
  edit.follow(sections.map { it.code }, dragging = reorder.isDragging, rejections = rejections)
  val announce = rememberAnnouncer()
  val movedTemplate = stringResource(R.string.collections_edit_moved)
  val up = stringResource(R.string.collections_edit_move_up)
  val down = stringResource(R.string.collections_edit_move_down)
  // Le parole del riordino dell'engine sono le stesse delle azioni della riga ("Sposta su", "Sposta giu'").
  val strings = remember(up, down) { FluidReorderStrings(moveBefore = up, moveAfter = down) }
  val order = edit.order.filter { it in byCode }
  FluidListGroup {
    LazyColumn(
      state = listState,
      // La lista non scorre da se': le sue righe stanno tutte nella pagina, che scorre per lei.
      userScrollEnabled = false,
      modifier = Modifier.fillMaxWidth().boundedHeight(),
    ) {
      itemsIndexed(order, key = { _, code -> code }) { index, code ->
        val section = byCode.getValue(code)
        val title = section.title.resolve()
        val lifted = reorder.draggingKey == code
        val state = rowState(section, index, order.size)
        val subtitle = rowSubtitle(section)
        Column(
          // Un nodo solo per TalkBack, come prima del riordino dell'engine: il nome (e la riga sotto), l'interruttore, lo stato con la
          // posizione e le azioni "Sposta su" e "Sposta giu'" (solo quelle possibili, e dicono a voce dove e' finita la riga). Il riordino
          // dell'engine offrirebbe sempre tutte e due le sue azioni su un nodo suo, e l'interruttore della riga sarebbe un secondo nodo:
          // qui la riga intera e' un controllo, e il trascinamento resta quello dell'engine.
          modifier = Modifier
            .clearAndSetSemantics {
              this[SemanticsProperties.Text] = listOfNotNull(AnnotatedString(title), subtitle.takeIf { it.isNotEmpty() }?.let(::AnnotatedString))
              stateDescription = state
              if (section.hideable) {
                role = Role.Switch
                toggleableState = ToggleableState(section.shown)
                onClick {
                  onSetShown(code, !section.shown)
                  true
                }
              }
              customActions = buildList {
                val onMove = { delta: Int ->
                  val next = edit.moveBy(code, delta)
                  if (next != null) {
                    announce(String.format(movedTemplate, title, GalleryNumbers.format(next.indexOf(code) + 1), GalleryNumbers.format(next.size)))
                  }
                  next != null
                }
                if (index > 0) add(CustomAccessibilityAction(up) { onMove(-1) })
                if (index < order.size - 1) add(CustomAccessibilityAction(down) { onMove(1) })
              }
            }
            .then(fluidReorderable(reorder, key = code, shape = ContinuousCornerShape(FluidRadius.Card), strings = strings))
            // Sollevata, la riga porta con se' il fondo del gruppo: sotto la goccia (o sopra l'ombra) si legge come una riga, non come
            // del testo che galleggia sulle altre.
            .then(
              if (lifted) {
                Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, ContinuousCornerShape(FluidRadius.Card))
              } else {
                Modifier
              },
            ),
        ) {
          if (index > 0) {
            // Il separatore della riga sollevata non la segue: sparisce mentre e' in mano, e torna al suo posto alla posa.
            FluidListDivider(Modifier.graphicsLayer { alpha = if (lifted) 0f else 1f })
          }
          EditRow(section = section, title = title, subtitle = subtitle, onSetShown = { onSetShown(code, it) })
        }
      }
    }
  }
}

/** Lo stato della riga per TalkBack: "Mostrata", "Nascosta" o "Sempre visibile", e la posizione ("posizione 2 di 6"). */
@Composable
private fun rowState(section: CollectionsSection, position: Int, count: Int): String =
  "${stringResource(statusOf(section))}, " +
    stringResource(R.string.collections_edit_position, GalleryNumbers.format(position + 1), GalleryNumbers.format(count))

private fun statusOf(section: CollectionsSection): Int = when {
  !section.hideable -> R.string.collections_edit_always
  section.shown -> R.string.collections_edit_shown
  else -> R.string.collections_edit_hidden
}

/**
 * Sotto il nome solo cio' che serve: una sezione mostrata si vede dall'interruttore, e la riga resta bassa. "Sempre visibile" spiega perche'
 * una sezione non ha l'interruttore; "Nascosta" (e la frase della sezione, se ne ha una) compare quando l'hai appena spenta.
 */
@Composable
private fun rowSubtitle(section: CollectionsSection): String {
  val status = stringResource(statusOf(section))
  val hint = section.hint?.resolve()
  return when {
    !section.hideable -> status
    section.shown -> ""
    hint == null -> status
    else -> "$status · $hint"
  }
}

/** La riga da vedere: l'interruttore "Mostra" (o il nome solo, per una sezione sempre visibile) e la maniglia. La semantica e' dell'elemento. */
@Composable
private fun EditRow(
  section: CollectionsSection,
  title: String,
  subtitle: String,
  onSetShown: (Boolean) -> Unit,
) {
  val code = section.code
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    if (section.hideable) {
      FluidToggleRow(
        title = title,
        checked = section.shown,
        onCheckedChange = onSetShown,
        subtitle = subtitle,
        modifier = Modifier.weight(1f),
      )
    } else {
      FluidListRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.weight(1f),
        disclosure = false,
        onClick = null,
      )
    }
    // La maniglia sta fuori dalla riga: un tocco sulla maniglia non e' un interruttore. Tenuta premuta, solleva la riga come il resto della
    // riga (il gesto e' quello dell'engine, su tutta la riga): e' il segno di cio' che si puo' trascinare, e non compare a TalkBack.
    Box(
      modifier = Modifier
        .size(GalleryDimens.MinTouchTarget)
        .clearAndSetSemantics { testTag = handleTag(code) },
      contentAlignment = Alignment.Center,
    ) {
      Icon(imageVector = FluidIcons.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** Una lista pigra dentro una lista che le da' un'altezza infinita: la si misura con un tetto finito ([EditListMaxHeightPx]). */
private fun Modifier.boundedHeight(): Modifier = layout { measurable, constraints ->
  val bounded = if (constraints.hasBoundedHeight) {
    constraints
  } else {
    Constraints(constraints.minWidth, constraints.maxWidth, constraints.minHeight, EditListMaxHeightPx)
  }
  val placeable = measurable.measure(bounded)
  layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Dice a voce (TalkBack) cio' che e' successo dopo un'azione che non cambia il testo che il servizio sta leggendo. */
@Composable
private fun rememberAnnouncer(): (String) -> Unit {
  val view = LocalView.current
  return { text -> view.announceForAccessibility(text) }
}
