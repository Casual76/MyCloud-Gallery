package dev.pampa.mycloudgallery.core.search.engine

import dev.pampa.mycloudgallery.core.ai.contract.AiEngineException
import dev.pampa.mycloudgallery.core.ai.contract.TextEmbedder
import dev.pampa.mycloudgallery.core.model.SpaceCode
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Il motore delle query visto dalla ricerca (D35, E-Q11): il vettore della query o null se adesso non c'e' (modello assente, in
 * caricamento, guasto). Filtri e testo non lo aspettano mai. :app lo lega al 270M (caricato all'apertura di Cerca, rilasciato 3
 * minuti dopo l'uscita); lo stato "in caricamento" lo dice [readiness].
 */
interface QueryEmbedding {
  val readiness: StateFlow<SearchReadiness>

  suspend fun vector(text: String): FloatArray?

  /**
   * Come [vector], ma **senza aspettare** che il motore si carichi (CE-9, E-Q11): se non e' ancora in memoria comincia a caricarlo e risponde
   * null subito ([readiness] dice `PreparingContent`), cosi' filtri e testo rispondono senza aspettare i secondi di un avvio a freddo e il
   * contenuto arriva alla ricerca dopo. Di serie aspetta, come [vector] (i motori che non si caricano al bisogno).
   */
  suspend fun vectorIfLoaded(text: String): FloatArray? = vector(text)

  /** Comincia a caricare il motore senza aspettarlo (all'apertura di Cerca, D35). Di serie niente. */
  fun preload() {}
}

/**
 * La [QueryEmbedding] sopra un [TextEmbedder] (o nessuno: modello assente). Un errore del motore spegne la ricerca per contenuto per
 * questa query e lo dice ([SearchReadiness.FiltersAndTextOnly]); un vettore di un altro spazio o non finito non si usa mai.
 */
class EmbedderQueryEmbedding(
  private val embedder: TextEmbedder?,
  private val space: SpaceCode = SpaceCode.CURRENT,
) : QueryEmbedding {

  override val readiness: MutableStateFlow<SearchReadiness> =
    MutableStateFlow(if (embedder == null) SearchReadiness.FiltersAndTextOnly(modelMissing = true) else SearchReadiness.Ready)

  override suspend fun vector(text: String): FloatArray? {
    val engine = embedder ?: return null
    return try {
      val v = engine.embed(text)
      val values = v.values
      if (v.space != space.space || values.size != space.space.dimension || values.any { !it.isFinite() }) return null
      readiness.value = SearchReadiness.Ready
      values
    } catch (e: AiEngineException) {
      readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = false)
      null
    }
  }
}

/**
 * D-R35-3: il vettore di una query calcolato da chi chiama (`SearchEngine.searchWithVector`), reso usabile dal motore. Si lavora su una
 * **copia** (l'array di chi chiama non si tocca mai, nemmeno se cambia mentre lo si legge): [dimension] valori tutti finiti, norma L2 oltre
 * [MIN_NORM], portata a 1 (come i vettori dell'indice: il coseno e' un prodotto scalare). Null se non si puo' usare (dimensione diversa,
 * NaN o infiniti, vettore nullo): chi chiama ripiega sulla ricerca di sempre. Il vettore non va mai nei log ne' nei messaggi.
 */
internal object QueryVectors {
  /** Sotto questa norma il vettore e' "nullo": la direzione non dice niente. */
  const val MIN_NORM: Float = 1e-6f

  fun unit(vector: FloatArray, dimension: Int): FloatArray? {
    val copy = vector.copyOf()
    if (dimension <= 0 || copy.size != dimension) return null
    var sum = 0.0
    for (v in copy) {
      if (!v.isFinite()) return null
      sum += v.toDouble() * v.toDouble()
    }
    // In doppia precisione: componenti enormi (ma finite) non traboccano e quelle minuscole non si perdono.
    val norm = sqrt(sum)
    if (!(norm > MIN_NORM)) return null
    return FloatArray(copy.size) { (copy[it] / norm).toFloat() }
  }
}
