package dev.pampa.mycloudgallery.feature.viewer

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.imaging.contract.ViewerImageState
import dev.pampa.mycloudgallery.core.model.MediaId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 5A (Wave 2A): le immagini delle pagine in una **LRU a budget di memoria** con un holder osservabile per pagina.
 *  - escono le pagine meno usate quando si supera il budget (o il numero massimo di pagine), mai la corrente e le vicine protette;
 *  - una pagina che esce libera le sue bitmap;
 *  - l'avanzamento di una pagina non tocca lo stato che un'altra pagina legge (ricomposizioni isolate);
 *  - la nitida dello stesso caricamento non si ridecodifica ([PageImage.isSharpFor]);
 *  - il budget: circa quattro schermate, 48-64 MiB (16-32 MiB in fascia bassa).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class ViewerImageCacheTest {

  private fun id(n: Int) = MediaId("00000000-0000-4000-8000-%012x".format(n))

  /** 100 x 100 ARGB: 40 000 byte. */
  private fun bitmap(): ImageBitmap = ImageBitmap(100, 100)

  private val pageBytes = 40_000L

  private fun sharpPage() = PageImage().reduce(ViewerImageState.Sharp(bitmap(), hdr = false, colorSpace = null))

  // --- LRU a budget ---------------------------------------------------------------------------------------------------

  @Test
  fun oltreIlBudgetEsceLaPaginaMenoUsataDiRecente() {
    val cache = ViewerImageCache(budgetBytes = pageBytes * 3)

    cache[id(1)] = sharpPage()
    cache[id(2)] = sharpPage()
    cache[id(3)] = sharpPage()
    // La 1 torna in uso: adesso la meno recente e' la 2.
    cache.update(id(1)) { it.reduce(ViewerImageState.Loading(0.5f)) }
    cache[id(4)] = sharpPage()

    assertThat(id(2) in cache).isFalse()
    assertThat(cache[id(2)]).isNull()
    assertThat(id(1) in cache).isTrue()
    assertThat(id(3) in cache).isTrue()
    assertThat(id(4) in cache).isTrue()
    assertThat(cache.totalBytes).isAtMost(pageBytes * 3)
    assertThat(cache.evictions).isEqualTo(1)
  }

  @Test
  fun laPaginaCorrenteELeVicineProtetteNonEsconoMai() {
    val cache = ViewerImageCache(budgetBytes = pageBytes * 2)
    cache.protect(listOf(id(1), id(2), id(3)))
    cache[id(1)] = sharpPage()
    cache[id(2)] = sharpPage()
    cache[id(3)] = sharpPage()

    // Oltre il budget, ma tutte protette: restano tutte e tre ("dove possibile").
    cache[id(2)] = sharpPage()
    assertThat(cache.size).isEqualTo(3)

    // Una pagina nuova non protetta: la prima a uscire e' lei stessa, la piu' vecchia fra le non protette.
    cache[id(9)] = sharpPage()
    assertThat(id(9) in cache).isFalse()
    assertThat(listOf(id(1), id(2), id(3)).all { it in cache }).isTrue()

    // Il pager va avanti: la 1 non e' piu' protetta ed e' la prima a uscire.
    cache.protect(listOf(id(2), id(3), id(4)))
    cache[id(4)] = sharpPage()
    assertThat(id(1) in cache).isFalse()
    assertThat(listOf(id(2), id(3), id(4)).all { it in cache }).isTrue()
  }

  @Test
  fun ancheLePaginePiccoleHannoUnNumeroMassimo() {
    val cache = ViewerImageCache(budgetBytes = Long.MAX_VALUE, maxPages = 4)
    for (n in 1..10) cache.update(id(n)) { it.reduce(ViewerImageState.Loading(null)) }

    assertThat(cache.size).isEqualTo(4)
    assertThat((7..10).all { id(it) in cache }).isTrue()
  }

  @Test
  fun unaPaginaCheEsceLiberaLeSueBitmap() {
    val cache = ViewerImageCache(budgetBytes = pageBytes)
    cache[id(1)] = sharpPage()
    val holder = cache.holder(id(1))!!
    assertThat(holder.value.sharp).isNotNull()

    cache[id(2)] = sharpPage()

    // Chi teneva l'holder (una pagina composta un attimo prima) vede la pagina vuota: nessun riferimento alla bitmap resta.
    assertThat(holder.value.sharp).isNull()
    assertThat(holder.value.bytes).isEqualTo(0)
  }

  @Test
  fun abbassareIlBudgetRifaSubitoIlConto() {
    val cache = ViewerImageCache(budgetBytes = pageBytes * 10)
    for (n in 1..5) cache[id(n)] = sharpPage()

    cache.budgetBytes = pageBytes * 2

    assertThat(cache.size).isEqualTo(2)
    assertThat(id(4) in cache && id(5) in cache).isTrue()
  }

  @Test
  fun iByteContanoAnteprimaENitidaSecondoIlFormato() {
    val preview = ImageBitmap(10, 10)
    val sharp = ImageBitmap(20, 10)
    val page = PageImage(preview = preview, sharp = sharp)

    assertThat(page.bytes).isEqualTo(10L * 10 * 4 + 20L * 10 * 4)
    assertThat(PageImage().bytes).isEqualTo(0)
    assertThat(bitmapBytes(null)).isEqualTo(0)
  }

  // --- Ricomposizioni isolate -----------------------------------------------------------------------------------------

  @Test
  fun lAvanzamentoDiUnaPaginaNonTocca_LoStatoCheUnAltraPaginaLegge() {
    val cache = ViewerImageCache(budgetBytes = Long.MAX_VALUE)
    cache.update(id(1)) { it.reduce(ViewerImageState.Loading(0.1f)) }
    cache.update(id(2)) { it.reduce(ViewerImageState.Loading(0.1f)) }
    Snapshot.sendApplyNotifications()

    // Gli stati che la pagina 1 legge (la struttura della mappa e il suo holder).
    val readByPage1 = HashSet<Any>()
    Snapshot.observe(readObserver = { readByPage1.add(it) }) { cache[id(1)] }
    assertThat(readByPage1).isNotEmpty()

    val changed = HashSet<Any>()
    val handle = Snapshot.registerApplyObserver { written, _ -> changed.addAll(written) }
    try {
      // L'originale della pagina 2 avanza: 1%, 2%, ... nessuno stato letto dalla pagina 1 cambia.
      for (step in 1..20) {
        cache.update(id(2)) { it.reduce(ViewerImageState.Loading(step / 20f)) }
        Snapshot.sendApplyNotifications()
      }
      assertThat(changed.intersect(readByPage1)).isEmpty()

      // La pagina 1 cambia: chi la legge se ne accorge.
      cache.update(id(1)) { it.reduce(ViewerImageState.Loading(0.9f)) }
      Snapshot.sendApplyNotifications()
      assertThat(changed.intersect(readByPage1)).isNotEmpty()
    } finally {
      handle.dispose()
    }
  }

  // --- Niente ridecodifica --------------------------------------------------------------------------------------------

  @Test
  fun laNitidaDelloStessoCaricamentoNonSiRidecodifica() {
    val key = PageLoadKey(IntSize(1080, 2400), retry = 0)
    val page = PageImage().reduce(ViewerImageState.Preview(bitmap()), key).reduce(ViewerImageState.Sharp(bitmap(), hdr = false, colorSpace = null), key)

    assertThat(page.isSharpFor(key)).isTrue()
    // Lo schermo ruotato o un "Riprova" sono un altro caricamento: si rifa.
    assertThat(page.isSharpFor(key.copy(screen = IntSize(2400, 1080)))).isFalse()
    assertThat(page.isSharpFor(key.copy(retry = 1))).isFalse()
    // Senza nitida (solo l'anteprima, o un errore) non c'e' niente da tenere.
    assertThat(PageImage().reduce(ViewerImageState.Preview(bitmap()), key).isSharpFor(key)).isFalse()
    // Una nitida scritta da fuori senza chiave non vale per nessun caricamento.
    assertThat(sharpPage().isSharpFor(key)).isFalse()
  }

  // --- Il budget --------------------------------------------------------------------------------------------------------

  @Test
  fun ilBudgetECircaQuattroSchermateFra48E64MiB() {
    val mib = 1024L * 1024L
    // Un 1080 x 2400: quattro schermate fanno ~40 MiB, sotto il pavimento.
    assertThat(ViewerImageBudget.bytesFor(IntSize(1080, 2400), lowMemory = false)).isEqualTo(48 * mib)
    // Un 1440 x 3120: ~69 MiB, sopra il tetto.
    assertThat(ViewerImageBudget.bytesFor(IntSize(1440, 3120), lowMemory = false)).isEqualTo(64 * mib)
    // Un 1200 x 2670: dentro, quattro schermate esatte.
    assertThat(ViewerImageBudget.bytesFor(IntSize(1200, 2670), lowMemory = false)).isEqualTo(1200L * 2670 * 4 * ViewerImageBudget.SCREENS)
  }

  @Test
  fun inFasciaBassaIlBudgetEPiuPiccolo() {
    val mib = 1024L * 1024L
    val low = ViewerImageBudget.bytesFor(IntSize(720, 1600), lowMemory = true)
    assertThat(low).isEqualTo(720L * 1600 * 4 * ViewerImageBudget.SCREENS)
    assertThat(low).isAtMost(32 * mib)
    assertThat(ViewerImageBudget.bytesFor(IntSize(1440, 3120), lowMemory = true)).isEqualTo(32 * mib)
    assertThat(ViewerImageBudget.bytesFor(IntSize(0, 0), lowMemory = true)).isEqualTo(16 * mib)
    assertThat(ViewerImageBudget.lowMemory(totalRamBytes = 3_800L * mib, lowRamDevice = false)).isTrue()
    assertThat(ViewerImageBudget.lowMemory(totalRamBytes = 8_000L * mib, lowRamDevice = false)).isFalse()
    assertThat(ViewerImageBudget.lowMemory(totalRamBytes = 8_000L * mib, lowRamDevice = true)).isTrue()
    assertThat(ViewerImageBudget.lowMemory(totalRamBytes = 0, lowRamDevice = false)).isFalse()
  }

  @Test
  fun lePagineProtetteSonoLaCorrenteQuellaVersoCuiSiVaELeLoroVicine() {
    val fixture = ViewerFixture(count = 10)
    val view = fixture.library.view()

    val ids = protectedPages(view, 4, 4)
    assertThat(ids).containsExactly(view.snapshot.idAt(view.snapshotIndex(3)), view.snapshot.idAt(view.snapshotIndex(4)), view.snapshot.idAt(view.snapshotIndex(5)))

    // Ai bordi non si esce dalla vista; due pagine diverse (si sta andando dalla 0 alla 2) proteggono entrambe le finestre.
    assertThat(protectedPages(view, 0, 0)).hasSize(2)
    assertThat(protectedPages(view, 2, 0)).hasSize(4)
  }
}
