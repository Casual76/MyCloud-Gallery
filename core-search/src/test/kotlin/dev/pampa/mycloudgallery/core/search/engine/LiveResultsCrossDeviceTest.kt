package dev.pampa.mycloudgallery.core.search.engine

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.IndexOrderedTimelineView
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.search.contract.ResultOrder
import dev.pampa.mycloudgallery.core.search.contract.SearchCoverage
import dev.pampa.mycloudgallery.core.search.contract.SearchResults
import dev.pampa.mycloudgallery.core.search.engine.LiveResults.coalesced
import dev.pampa.mycloudgallery.core.search.testing.FakeSearchData
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave 2C — LA RICERCA VIVA FRA I DISPOSITIVI ([LiveResults.live]): i risultati in vista si rifanno da soli quando arrivano media nuovi (un'istantanea con
 * una sequenza nuova: il NAS, un altro dispositivo, il backup) o testo letto e vettori nuovi ([dev.pampa.mycloudgallery.core.search.contract.SearchData.contentVersion]),
 * accorpati; una risposta uguale non esce (niente ricomposizioni); i nascosti mai, nemmeno nella risposta rifatta. Tempo virtuale: nessun orologio.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveResultsCrossDeviceTest {

  private val lib = SyntheticLibrary(seed = 21, count = 40)
  private val base = lib.snapshot

  private fun results(snapshot: TimelineSnapshot, vararg positions: Int, coverage: SearchCoverage = SearchCoverage.Complete) = SearchResults(
    chips = emptyList(),
    confident = IndexOrderedTimelineView(snapshot, positions),
    likely = IndexOrderedTimelineView(snapshot, IntArray(0)),
    coverage = coverage,
    notices = emptyList(),
    order = ResultOrder.RELEVANT,
  )

  private fun ids(r: SearchResults): List<MediaId> = (0 until r.confident.size).map { r.confident.snapshot.idAt(r.confident.snapshotIndex(it)) }

  /** Un'istantanea nuova della Libreria (stessi media, sequenza nuova): come un lotto arrivato dal NAS. */
  private fun newer(snapshot: TimelineSnapshot = base, by: Long = 1): TimelineSnapshot = object : TimelineSnapshot by snapshot {
    override val seq: Long = snapshot.seq + by
  }

  private class Rig(val data: FakeSearchData, var answer: () -> SearchResults?) {
    var reruns = 0
    val seen = ArrayList<SearchResults>()
  }

  private fun TestScope.rig(start: SearchResults, data: FakeSearchData = FakeSearchData(base), since: Long? = null): Rig {
    val rig = Rig(data) { start }
    backgroundScope.launch {
      LiveResults.live(start, data, since, quietMillis = QUIET, maxWaitMillis = MAX_WAIT) {
        rig.reruns++
        rig.answer()
      }.collect { rig.seen += it }
    }
    runCurrent()
    return rig
  }

  @Test
  fun ilTestoLettoArrivatoDalNasRifaLaRicercaDaSola_SenzaRiscriverla() = runTest {
    val start = results(base, 0, 1, 2)
    val rig = rig(start)
    assertThat(rig.seen).isEmpty()

    // Il NAS consegna il testo letto di un'altra foto: la stessa domanda adesso la trova.
    rig.answer = { results(base, 0, 1, 2, 7) }
    rig.data.contentVersion.value = 1
    runCurrent()
    // Si aspetta la calma: nessuna ricerca a ogni arrivo.
    assertThat(rig.reruns).isEqualTo(0)
    advanceTimeBy(QUIET + 1)
    runCurrent()

    assertThat(rig.reruns).isEqualTo(1)
    assertThat(ids(rig.seen.last())).containsExactly(base.idAt(0), base.idAt(1), base.idAt(2), base.idAt(7)).inOrder()
  }

  @Test
  fun unaRispostaUgualeNonEsce_NienteRicomposizioniNeGiriAVuoto() = runTest {
    val start = results(base, 3, 4)
    val rig = rig(start)
    // Contenuto nuovo che non cambia questi risultati (un'altra foto, un'altra parola).
    rig.answer = { results(base, 3, 4) }
    rig.data.contentVersion.value = 1
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(rig.seen).isEmpty()
    // E senza arrivi non si rifa' niente, per quanto tempo passi (nessun giro che si rialimenta da solo).
    advanceTimeBy(60_000)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(rig.seen).isEmpty()
  }

  @Test
  fun unaRafficaDiArriviFaUnaRicercaSola() = runTest {
    val rig = rig(results(base, 0))
    rig.answer = { results(base, 0, 5) }
    // Un giro della replica: dieci consegne a poca distanza l'una dall'altra.
    repeat(10) {
      rig.data.contentVersion.value = it + 1L
      advanceTimeBy(QUIET / 10)
      runCurrent()
    }
    assertThat(rig.reruns).isEqualTo(0)
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(rig.seen).hasSize(1)
  }

  @Test
  fun arriviCheNonSmettonoRifannoLaRicercaComunqueEntroIlTetto() = runTest {
    val rig = rig(results(base, 0))
    rig.answer = { results(base, 0, 6) }
    // Una sincronizzazione lunga: un arrivo ogni mezza calma, per molto piu' del tetto.
    var elapsed = 0L
    var version = 0L
    while (elapsed < MAX_WAIT + QUIET && rig.reruns == 0) {
      rig.data.contentVersion.value = ++version
      advanceTimeBy(QUIET / 2)
      runCurrent()
      elapsed += QUIET / 2
    }
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(elapsed).isAtMost(MAX_WAIT)
  }

  @Test
  fun mediaNuoviDaUnAltroDispositivo_UnaNuovaIstantaneaRifaLaRicerca() = runTest {
    val start = results(base, 0, 1)
    val rig = rig(start)
    val arrived = newer()
    rig.answer = { results(arrived, 0, 1, 9) }
    rig.data.snapshot.value = arrived
    runCurrent()
    // La vista segue subito l'istantanea (stessi media), la ricerca si rifa' dopo la calma.
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(ids(rig.seen.last())).contains(base.idAt(9))
    assertThat(rig.seen.last().confident.snapshot).isSameInstanceAs(arrived)
  }

  @Test
  fun laStessaIstantaneaRiemessaNonRifaNiente() = runTest {
    val rig = rig(results(base, 0, 1))
    rig.data.snapshot.value = base
    rig.data.contentVersion.value = 0
    advanceTimeBy(QUIET * 10)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(0)
    assertThat(rig.seen).isEmpty()
  }

  @Test
  fun nascostiMai_AncheLaRispostaRifattaPassaDalFiltroFinale_D29() = runTest {
    val data = FakeSearchData(base)
    val rig = rig(results(base, 0, 1), data)
    // Il motore (per un istante) risponde con un media appena nascosto altrove: non deve comparire nemmeno per un fotogramma.
    data.hiddenIds += base.idAt(8)
    rig.answer = { results(base, 0, 1, 8, 9) }
    data.contentVersion.value = 1
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.seen).hasSize(1)
    assertThat(ids(rig.seen.single())).containsExactly(base.idAt(0), base.idAt(1), base.idAt(9)).inOrder()
    rig.seen.forEach { assertThat(ids(it)).doesNotContain(base.idAt(8)) }
  }

  @Test
  fun unNascostoAltroveEsceSubitoSenzaAspettareLaCalma_EQ13() = runTest {
    val data = FakeSearchData(base)
    val rig = rig(results(base, 0, 1, 2), data)
    data.hiddenIds += base.idAt(1)
    data.snapshot.value = newer()
    runCurrent()
    // Nessuna attesa: la vista si rifa' subito senza il nascosto.
    assertThat(rig.seen).hasSize(1)
    assertThat(ids(rig.seen.single())).containsExactly(base.idAt(0), base.idAt(2)).inOrder()
  }

  @Test
  fun unArrivoDuranteLaRicercaIniziale_NonSiPerde() = runTest {
    val data = FakeSearchData(base)
    // La versione letta prima della ricerca era 0; mentre il motore lavorava e' arrivato del testo (1).
    data.contentVersion.value = 1
    val rig = rig(results(base, 0), data, since = 0)
    rig.answer = { results(base, 0, 4) }
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(ids(rig.seen.single())).containsExactly(base.idAt(0), base.idAt(4)).inOrder()
  }

  @Test
  fun unaRicercaRifattaCheFallisceLasciaCioCheCera() = runTest {
    val rig = rig(results(base, 0, 1))
    rig.answer = { throw IllegalStateException("motore fermo") }
    rig.data.contentVersion.value = 1
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(rig.reruns).isEqualTo(1)
    assertThat(rig.seen).isEmpty()
    // E il prossimo arrivo riprova.
    rig.answer = { results(base, 0, 1, 3) }
    rig.data.contentVersion.value = 2
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(ids(rig.seen.single())).contains(base.idAt(3))
  }

  @Test
  fun laCoperturaCheCresceSiPubblica_IMediaUgualiSuUnaNuovaIstantaneaNo() {
    val a = results(base, 0, 1)
    val sameOnNewer = results(newer(), 0, 1)
    assertThat(LiveResults.sameContent(a, sameOnNewer)).isTrue()
    assertThat(LiveResults.sameContent(a, results(base, 1, 0))).isFalse()
    assertThat(LiveResults.sameContent(a, results(base, 0, 1, coverage = SearchCoverage.Updating(40)))).isFalse()
  }

  @Test
  fun lAccorpamentoDaUnSegnalePerRaffica() = runTest {
    val source = MutableSharedFlow<Int>(extraBufferCapacity = 64)
    val out = ArrayList<Unit>()
    backgroundScope.launch { source.coalesced(QUIET, MAX_WAIT).collect { out += it } }
    runCurrent()
    repeat(5) { source.emit(it) }
    runCurrent()
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(out).hasSize(1)
    source.emit(99)
    advanceTimeBy(QUIET + 1)
    runCurrent()
    assertThat(out).hasSize(2)
  }

  private companion object {
    const val QUIET = 500L
    const val MAX_WAIT = 2_000L
  }
}
