package dev.pampa.mycloudgallery.core.search.contract

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Wave A4 (Audit P4 1.1-1.3): il segno di una **ricerca di prova** (gli esempi della barra di Cerca, le anteprime delle recenti), non chiesta dall'utente.
 * Una prova usa il motore delle query **solo se e' gia' caldo**: non lo carica mai (il 270M costa secondi di CPU e centinaia di MB). Il motore lo carica
 * soltanto l'apertura vera di Cerca (`SearchEngine.warmUp`) o una ricerca dell'utente. Viaggia nel contesto della coroutine, quindi attraversa il motore
 * (anche i suoi `withContext`) senza cambiare [SearchRequest] ne' i contratti; un motore che non lo conosce lo ignora (risponde come sempre).
 */
class SearchProbe private constructor() : AbstractCoroutineContextElement(Key) {
  companion object Key : CoroutineContext.Key<SearchProbe> {
    /** L'unico segno (l'elemento da mettere nel contesto). */
    val Element: SearchProbe = SearchProbe()

    /** Vero se la coroutine di adesso e' una ricerca di prova. */
    suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
  }

  override fun toString(): String = "SearchProbe"
}

/** [block] come ricerca di prova ([SearchProbe]): il motore delle query non si carica per lei. */
suspend fun <T> asSearchProbe(block: suspend () -> T): T = withContext(SearchProbe.Element) { block() }
