package dev.pampa.mycloudgallery.feature.memories.ui

import dev.pampa.mycloudgallery.core.memories.contract.MemoryCard
import dev.pampa.mycloudgallery.core.memories.contract.MemoryId
import dev.pampa.mycloudgallery.core.model.MediaId

/**
 * Wave A4: le copertine che una superficie dei ricordi mostra dopo il filtro finale ([FinalFilter.refine]), per decidere se a un nuovo scaffale serve il passo
 * "scaffale com'e', senza filtro" (che in "Tutti i ricordi" toglie tutte le copertine e nella sezione rimette le voci non filtrate: il lampo a ogni emissione).
 *
 * **Si salta solo se nessuna copertina mostrata cambia**: ogni voce mostrata c'e' ancora nel nuovo scaffale con **la stessa** copertina. Il nuovo scaffale e'
 * fatto sull'ultima istantanea della Libreria, che i nascosti non li ha: un media nascosto un attimo fa non e' piu' la copertina di nessuna voce, quindi una sua
 * copertina mostrata fa tornare il passo senza filtro (e le copertine spariscono subito, come prima) finche' il filtro finale non ha rifatto tutto. Le voci nuove
 * compaiono solo dopo il filtro.
 */
internal class ShownCovers private constructor(private val covers: Map<MemoryId, MediaId>) {

  /** Le copertine mostrate restano tutte le copertine di [next]? */
  fun keptBy(next: List<MemoryCard>): Boolean {
    if (covers.isEmpty()) return false
    val nextCovers = HashMap<MemoryId, MediaId>(next.size * 2)
    for (card in next) nextCovers[card.id] = card.cover
    for ((id, cover) in covers) if (nextCovers[id] != cover) return false
    return true
  }

  companion object {
    /** Le copertine delle voci [cards] (filtrate) che la superficie sta per mostrare. */
    fun of(cards: List<MemoryCard>): ShownCovers = ShownCovers(cards.associate { it.id to it.cover })
  }
}
