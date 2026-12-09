package dev.pampa.mycloudgallery.feature.memories

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.memories.contract.Memories
import dev.pampa.mycloudgallery.core.memories.contract.MemoryId
import dev.pampa.mycloudgallery.core.memories.contract.MemoryIds
import dev.pampa.mycloudgallery.core.memories.contract.MemoryKey
import dev.pampa.mycloudgallery.core.memories.contract.MemoryView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.memories.ui.FinalFilter
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Wave 2C, il filtro finale dei Ricordi con **una domanda sola** ai nascosti per tutto lo scaffale (prima una per voce), senza cedere niente di D31/E-H8:
 * la domanda arriva dopo aver letto tutte le viste, un nascosto esce da ogni voce che lo contiene (anche dalla copertina), e un guasto della maschera
 * ("tutti nascosti") non lascia passare nessuna voce.
 */
class FinalFilterOneQueryTest {

  private suspend fun seeded(): MemoriesRig = MemoriesRig().also { it.refresh() }

  @Test
  fun tuttoLoScaffaleChiedeAiNascostiUnaVoltaSolaConLUnioneDeiMedia() = runTest {
    val rig = seeded()
    val cards = rig.cards()
    assertThat(cards.size).isAtLeast(2)
    val asked = ArrayList<List<MediaId>>()
    val mask = HiddenMask { ids ->
      asked += ids.toList()
      rig.lib.visibility.hiddenAmong(ids)
    }

    val refined = FinalFilter(mask).refine(rig.memories, cards)

    assertThat(asked).hasSize(1)
    // Ogni media una volta sola, anche se sta in piu' ricordi.
    assertThat(asked.single()).containsNoDuplicates()
    assertThat(asked.single().toSet()).isEqualTo(cards.flatMap { rig.members(it.id) }.toSet())
    // Niente di nascosto: lo scaffale resta com'e', nello stesso ordine.
    assertThat(refined.map { it.id }).containsExactlyElementsIn(cards.map { it.id }).inOrder()
  }

  @Test
  fun unNascostoEsceDaOgniVoceCheLoContieneCopertinaCompresa() = runTest {
    val rig = seeded()
    val cards = rig.cards()
    val target = cards.first().cover
    val holding = cards.filter { target in rig.members(it.id) }.map { it.id }.toSet()
    assertThat(holding).isNotEmpty()

    // Nascosto un attimo fa: il servizio dei ricordi non lo sa ancora (scaffale e viste lo contengono), la maschera si'.
    val refined = FinalFilter(HiddenMask { ids -> ids.filter { it == target }.toSet() }).refine(rig.memories, cards)

    assertThat(refined.none { it.cover == target }).isTrue()
    for (card in refined) {
      val before = cards.first { it.id == card.id }
      if (card.id in holding) {
        assertThat(card.count).isEqualTo(rig.members(card.id).size - 1)
      } else {
        assertThat(card.count).isEqualTo(before.count)
      }
    }
  }

  @Test
  fun unGuastoDellaMascheraFallisceChiusoENonPassaNessunaVoce() = runTest {
    val rig = seeded()
    // `HiddenMask.hiddenAmong` con un guasto di lettura vale "tutti nascosti".
    val broken = HiddenMask { ids -> ids.toSet() }
    assertThat(FinalFilter(broken).refine(rig.memories, rig.cards())).isEmpty()
  }

  @Test
  fun laDomandaAiNascostiArrivaDopoAverLettoTutteLeViste() = runTest {
    val rig = seeded()
    val events = ArrayList<String>()
    val watched = object : Memories by rig.memories {
      override fun memory(id: MemoryId): Flow<MemoryView?> = rig.memories.memory(id).onEach { events += "vista" }
    }
    val mask = HiddenMask { ids ->
      events += "nascosti"
      rig.lib.visibility.hiddenAmong(ids)
    }

    FinalFilter(mask).refine(watched, rig.cards())

    // D31: la domanda non e' mai piu' vecchia delle viste che filtra.
    assertThat(events.count { it == "nascosti" }).isEqualTo(1)
    assertThat(events.last()).isEqualTo("nascosti")
    assertThat(events.count { it == "vista" }).isEqualTo(rig.cards().size)
  }

  @Test
  fun unaVoceCheIlServizioNonConoscePiuNonCEENonDisturbaLeAltre() = runTest {
    val rig = seeded()
    val cards = rig.cards()
    // Un id ben formato che il servizio non conosce (un "oggi di N anni fa" del 1901: nessuna foto della libreria di prova).
    val ghost = cards.first().copy(id = MemoryIds.of(MemoryKey.OnThisDay(LocalDate.of(1901, 1, 1))))
    var calls = 0
    val mask = HiddenMask { ids ->
      calls++
      rig.lib.visibility.hiddenAmong(ids)
    }

    val refined = FinalFilter(mask).refine(rig.memories, listOf(ghost) + cards)

    assertThat(calls).isEqualTo(1)
    assertThat(refined.map { it.id }).containsExactlyElementsIn(cards.map { it.id }).inOrder()
    // Solo voci sconosciute: nessuna domanda e nessuna voce.
    calls = 0
    assertThat(FinalFilter(mask).refine(rig.memories, listOf(ghost))).isEmpty()
    assertThat(calls).isEqualTo(0)
  }

  @Test
  fun unNascostoDellaLibreriaNonCompareNemmenoSeLoScaffaleNonESiRifatto() = runTest {
    val rig = seeded()
    val cards = rig.cards()
    val target = rig.members(cards.first().id).first()
    rig.lib.hide(target)

    val refined = FinalFilter(rig.lib.visibility).refine(rig.memories, cards)

    assertThat(refined.none { it.cover == target }).isTrue()
    for (card in refined) assertThat(FinalFilter(rig.lib.visibility).shown(rig.memories.memoryView(card.id))).doesNotContain(target)
  }

  private suspend fun Memories.memoryView(id: MemoryId) = checkNotNull(memory(id).firstOrNull()).view
}
