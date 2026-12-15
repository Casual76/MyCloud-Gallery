package dev.pampa.mycloudgallery.feature.memories

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.memories.contract.Memories
import dev.pampa.mycloudgallery.core.memories.contract.MemoryId
import dev.pampa.mycloudgallery.core.memories.contract.MemoryView
import dev.pampa.mycloudgallery.feature.memories.contract.AllMemoriesUi
import dev.pampa.mycloudgallery.feature.memories.contract.MemoriesListState
import dev.pampa.mycloudgallery.feature.memories.contract.NoMemoryPlaceNames
import dev.pampa.mycloudgallery.feature.memories.list.AllMemoriesController
import dev.pampa.mycloudgallery.feature.memories.ui.FinalFilter
import dev.pampa.mycloudgallery.feature.memories.ui.MemoryNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave A4: il filtro finale dei Ricordi fra le superfici che filtrano lo stesso scaffale nello stesso istante (le viste si leggono una volta sola), mai un
 * risultato vecchio, e "Tutti i ricordi" senza il lampo delle copertine a ogni emissione dello scaffale (ma via le copertine appena una cambia).
 * WA-Fix-1 (B3): la risposta dei nascosti non si condivide mai: ciascuno la chiede per se', dopo aver avuto le viste.
 */
class MemoriesRefineWaveA4Test {

  /** Il servizio dei ricordi con le viste contate e trattenute da [gate] (quando c'e'): chi legge le viste aspetta li'. */
  private class WatchedMemories(private val base: Memories) : Memories by base {
    var reads = 0
    var stopped = 0
    var gate: CompletableDeferred<Unit>? = null

    override fun memory(id: MemoryId): Flow<MemoryView?> = flow {
      gate?.let { waiting ->
        try {
          waiting.await()
        } catch (e: CancellationException) {
          stopped++
          throw e
        }
      }
      reads++
      emitAll(base.memory(id))
    }
  }

  @Test
  fun dueSuperficiSulloStessoScaffale_leVisteUnaVoltaSola_iNascostiCiascunoPerSe_eMaiUnRisultatoVecchio() = runTest {
    val rig = MemoriesRig().also { it.refresh() }
    val cards = rig.cards()
    val watched = WatchedMemories(rig.memories).apply { gate = CompletableDeferred() }
    var calls = 0
    val mask = HiddenMask { ids ->
      calls++
      rig.lib.visibility.hiddenAmong(ids)
    }
    // Due istanze (la sezione delle Raccolte e le schermate dei ricordi ne hanno una ciascuna) sulla stessa maschera.
    val section = FinalFilter(mask)
    val list = FinalFilter(mask)
    val a = async { section.refine(watched, cards) }
    val b = async { list.refine(watched, cards.toList()) }
    runCurrent()
    assertThat(calls).isEqualTo(0)
    watched.gate!!.complete(Unit)
    assertThat(a.await()).isEqualTo(b.await())
    assertThat(a.await().map { it.id }).containsExactlyElementsIn(cards.map { it.id }).inOrder()
    // Le viste si leggono una volta sola per tutti e due; la domanda ai nascosti la fa ciascuno per se' (WA-Fix-1, B3).
    assertThat(watched.reads).isEqualTo(cards.size)
    assertThat(calls).isEqualTo(2)
    // Finito il filtro non resta niente: la domanda dopo rilegge le viste e richiede i nascosti.
    section.refine(watched, cards)
    assertThat(watched.reads).isEqualTo(cards.size * 2)
    assertThat(calls).isEqualTo(3)
  }

  @Test
  fun unNascostoMentreUnoFiltraNonArrivaAChiChiedeDopo() = runTest {
    val rig = MemoriesRig().also { it.refresh() }
    val cards = rig.cards()
    val target = cards.first().cover
    val before = cards.associate { it.id to rig.members(it.id) }
    val holding = before.filterValues { target in it }.keys
    assertThat(holding).isNotEmpty()
    // La maschera risponde con i nascosti del momento in cui la si chiede; la prima domanda poi resta ferma (un filtro lento).
    val slow = CompletableDeferred<Unit>()
    var calls = 0
    val mask = HiddenMask { ids ->
      calls++
      val answer = rig.lib.visibility.hiddenAmong(ids)
      if (calls == 1) slow.await()
      answer
    }
    val section = FinalFilter(mask)
    val list = FinalFilter(mask)

    val first = async { section.refine(rig.memories, cards) }
    runCurrent()
    assertThat(calls).isEqualTo(1)
    // Mentre la prima superficie filtra, la foto si nasconde; poi arriva la seconda con le stesse voci.
    rig.lib.hide(target)
    val second = async { list.refine(rig.memories, cards.toList()) }
    runCurrent()
    // La seconda non riceve mai l'esito della prima (chiesto prima del «Nascondi»): ha chiesto per se', adesso.
    assertThat(second.isCompleted).isTrue()
    val shown = second.await()
    assertThat(calls).isEqualTo(2)
    assertThat(shown.none { it.cover == target }).isTrue()
    for (card in shown) {
      val expected = before.getValue(card.id).size - if (card.id in holding) 1 else 0
      assertThat(card.count).isEqualTo(expected)
    }
    slow.complete(Unit)
    first.await()
  }

  @Test
  fun chiSmetteDiAspettareNonFermaLAltro_eSeSmettonoTuttiLaLetturaSiFerma() = runTest {
    val rig = MemoriesRig().also { it.refresh() }
    val cards = rig.cards()
    val watched = WatchedMemories(rig.memories).apply { gate = CompletableDeferred() }
    val filter = FinalFilter(rig.lib.visibility)
    val leaving = async { filter.refine(watched, cards) }
    val staying = async { filter.refine(watched, cards) }
    runCurrent()
    leaving.cancel()
    runCurrent()
    // La lettura condivisa delle viste continua per chi resta.
    assertThat(watched.stopped).isEqualTo(0)
    watched.gate!!.complete(Unit)
    assertThat(staying.await()).hasSize(cards.size)

    watched.gate = CompletableDeferred()
    val alone = async { filter.refine(watched, cards) }
    runCurrent()
    alone.cancel()
    runCurrent()
    // L'ultimo che aspettava se n'e' andato: la lettura a meta' si ferma.
    assertThat(watched.stopped).isEqualTo(1)
  }

  @Test
  fun tuttiIRicordi_unoScaffaleCheTieneLeCopertine_nonLeSpegne_unoCheLeCambiaSi() = runTest {
    val rig = MemoriesRig().also { it.refresh() }
    val all = AllMemoriesController(rig.memories, MemoryNames(rig.people, NoMemoryPlaceNames), FinalFilter(rig.lib.visibility), backgroundScope)
    val seen = ArrayList<AllMemoriesUi>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { all.ui.collect { seen += it } }
    runCurrent()
    assertThat(all.ui.value.snapshot).isNotNull()
    val cards = rig.cards()
    assertThat(cards.size).isAtLeast(2)

    // "Visto": lo scaffale cambia (il segno "nuovo"), le copertine no. Prima la schermata tornava per un attimo senza copertine.
    seen.clear()
    rig.memories.markSeen(cards.first().id)
    runCurrent()
    assertThat(seen).isNotEmpty()
    assertThat(seen.none { it.snapshot == null }).isTrue()
    val after = (all.ui.value.state as MemoriesListState.Ready).byMonth.flatMap { it.cards }
    assertThat(after.first { it.id == cards.first().id }.isNew).isFalse()

    // Una voce che esce ("Non mostrare"): una copertina mostrata non c'e' piu', quindi via le copertine subito, come prima, finche' il filtro non ha rifatto tutto.
    seen.clear()
    rig.memories.dismiss(cards.last().id)
    runCurrent()
    assertThat(seen.first().snapshot).isNull()
    assertThat(all.ui.value.snapshot).isNotNull()
    assertThat((all.ui.value.state as MemoriesListState.Ready).byMonth.flatMap { it.cards }.map { it.id }).doesNotContain(cards.last().id)
  }
}
