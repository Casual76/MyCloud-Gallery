package dev.pampa.mycloudgallery.feature.library.grid

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.GridLayout
import dev.pampa.mycloudgallery.core.library.contract.GridLevel
import dev.pampa.mycloudgallery.core.library.contract.GridSpec
import dev.pampa.mycloudgallery.core.library.contract.GridStyle
import dev.pampa.mycloudgallery.core.library.contract.RowKind
import dev.pampa.mycloudgallery.core.library.layout.TimelineLayoutEngine
import dev.pampa.mycloudgallery.core.model.MediaId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave A1: la finestra delle miniature chiede le righe fuori dallo schermo **dalla piu' vicina al bordo**. Scorrendo verso l'alto le righe in
 * arrivo sono sopra lo schermo: prima si chiedevano dall'alto (la piu' lontana per prima) e il caricatore, che serve in ordine, decodificava per
 * ultima la riga che stava per entrare.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GridThumbWindowOrderTest {

  private val grid = syntheticGrid(count = 600).first
  private val layout: GridLayout = TimelineLayoutEngine().layout(
    grid.view,
    GridSpec(level = GridLevel.DAYS, style = GridStyle.SQUARE, columns = 4, widthPx = 1_080, gapPx = 4, densityDp = 2.75f),
  )

  /** I media delle righe di celle di [rows], riga per riga nell'ordine dato, cella per cella da sinistra. */
  private fun idsOf(rows: IntProgression): List<MediaId> = buildList {
    val view = grid.view
    for (row in rows) {
      if (layout.rowKind(row) != RowKind.CELLS) continue
      val first = layout.firstItemIn(row)
      for (position in first until first + layout.itemCountIn(row)) add(view.snapshot.idAt(view.snapshotIndex(layout.viewIndexAt(position))))
    }
  }

  private fun plan(direction: Int, visible: IntRange, ahead: IntRange, behind: IntRange): ThumbWindowPlan =
    GridThumbWindow(grid).plan(ThumbWindowRows(layout, grid.view, visible, ahead, behind, direction))

  @Test
  fun versoLAlto_leRigheInArrivoSiChiedonoDalBasso() {
    val plan = plan(direction = -1, visible = 40..49, ahead = 30..39, behind = 50..52)
    // Prima le righe sopra lo schermo dalla piu' vicina (39) alla piu' lontana (30), poi quelle alle spalle dal bordo basso in giu'.
    assertThat(plan.ahead.map { it.key.mediaId }).containsExactlyElementsIn(idsOf(39 downTo 30) + idsOf(50..52)).inOrder()
    assertThat(plan.visible.map { it.key.mediaId }).containsExactlyElementsIn(idsOf(40..49)).inOrder()
  }

  @Test
  fun versoIlFondo_leRigheInArrivoSiChiedonoDallAlto_eQuelleAlleSpalleDalBordoAlto() {
    val plan = plan(direction = 1, visible = 40..49, ahead = 50..59, behind = 37..39)
    assertThat(plan.ahead.map { it.key.mediaId }).containsExactlyElementsIn(idsOf(50..59) + idsOf(39 downTo 37)).inOrder()
  }

  @Test
  fun lePosizioniDellaFinestraDicono_laDirezione() {
    val rows = GridThumbWindow.rows(grid, layout, grid.view, direction = -5)
    assertThat(rows.direction).isEqualTo(-1)
    assertThat(GridThumbWindow.rows(grid, layout, grid.view, direction = 3).direction).isEqualTo(1)
  }
}
