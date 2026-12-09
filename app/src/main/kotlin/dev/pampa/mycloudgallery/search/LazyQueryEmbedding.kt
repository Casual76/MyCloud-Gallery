package dev.pampa.mycloudgallery.search

import dev.pampa.mycloudgallery.core.ai.contract.AiEngineError
import dev.pampa.mycloudgallery.core.ai.contract.AiEngineException
import dev.pampa.mycloudgallery.core.ai.contract.TextEmbedder
import dev.pampa.mycloudgallery.core.ai.contract.WarmUpResult
import dev.pampa.mycloudgallery.core.model.SpaceCode
import dev.pampa.mycloudgallery.core.search.contract.SearchReadiness
import dev.pampa.mycloudgallery.core.search.engine.QueryEmbedding
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Il motore delle query (270M su CPU, D3) visto dalla ricerca, **caricato al bisogno e rilasciato** (D35): si carica all'apertura di Cerca
 * ([preload], CE-9) o, al piu' tardi, alla prima query (stato `PreparingContent` mentre si apre: 0,4-0,5 s a caldo sull'S25, P4), si rilascia
 * [idle] dopo l'ultima (3 minuti) e subito a memoria bassa ([release], da `onTrimMemory`). Senza il modello verificato ([modelReady] falso) niente
 * motore: solo filtri e testo (E-Q11), e la pagina dice "modello assente".
 *
 * **Una ricerca non aspetta il caricamento** ([vectorIfLoaded]): a motore freddo risponde subito (filtri e testo) e il contenuto si aggiunge quando il
 * motore e' pronto (`readiness` torna `Ready` e Cerca rifa' la ricerca).
 *
 * Un vettore di un altro spazio, non finito o della dimensione sbagliata non si usa mai; un guasto del motore spegne la ricerca per
 * contenuto di questa query (`FiltersAndTextOnly`) e il motore si chiude: la prossima query riprova da capo.
 *
 * Wave 2C, **la memoria delle ultime domande** ([CACHE_SIZE] voci, la meno usata esce per prima): riscrivere o ritoccare la stessa domanda (una lettera
 * tolta e rimessa, la ricerca rifatta da sola perche' e' arrivato contenuto nuovo, gli esempi provati di nuovo) non rifa' il calcolo del motore. La chiave
 * e' il testo della domanda cosi' com'e' arrivato al motore; i vettori restano solo in memoria (mai su disco, mai nei log) e si buttano quando il motore si
 * chiude (rilascio, memoria bassa, guasto, azzeramento): un motore nuovo puo' essere un modello nuovo.
 */
class LazyQueryEmbedding(
  private val scope: CoroutineScope,
  private val modelReady: suspend () -> Boolean,
  private val factory: () -> TextEmbedder,
  private val idle: Duration = 3.minutes,
  private val space: SpaceCode = SpaceCode.CURRENT,
) : QueryEmbedding {

  override val readiness = MutableStateFlow<SearchReadiness>(SearchReadiness.Ready)

  private val mutex = Mutex()

  @Volatile private var engine: TextEmbedder? = null

  /** Il motore e' caricato **e** ha risposto (o si e' scaldato): una ricerca puo' usarlo senza aspettare. */
  @Volatile private var warm = false
  private var releaseJob: Job? = null

  @Volatile private var loading: Job? = null

  @Volatile private var stopped = false

  /** Vero se adesso il motore e' in memoria (per i test e per la Diagnostica). */
  val loaded: Boolean get() = engine != null

  /** Wave 2C: le ultime domande e i loro vettori, in ordine d'uso (sotto [mutex]). */
  private val recent = object : LinkedHashMap<String, FloatArray>(CACHE_SIZE * 2, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean = size > CACHE_SIZE
  }

  /** Quante domande ha nella memoria adesso (per i test e la Diagnostica: solo un numero). */
  val cachedQueries: Int get() = synchronized(recent) { recent.size }

  override suspend fun vector(text: String): FloatArray? {
    if (stopped) return null
    if (!modelReady()) {
      readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = true)
      return null
    }
    return mutex.withLock {
      releaseJob?.cancel()
      try {
        // Wave 2C: la stessa domanda di poco fa (con lo stesso motore): il vettore c'e' gia'.
        cachedLocked(text)?.let { return@withLock it }
        val current = engine ?: run {
          readiness.value = SearchReadiness.PreparingContent
          factory().also { engine = it }
        }
        val v = current.embed(text)
        val values = v.values
        if (v.space != space.space || values.size != space.space.dimension || values.any { !it.isFinite() }) {
          null
        } else {
          warm = true
          readiness.value = SearchReadiness.Ready
          synchronized(recent) { recent[text] = values.copyOf() }
          values
        }
      } catch (e: AiEngineException) {
        readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = e.error == AiEngineError.MODEL_UNAVAILABLE)
        closeLocked()
        null
      } finally {
        scheduleRelease()
      }
    }
  }

  /**
   * CE-9, E-Q11: se il motore e' pronto risponde come [vector]; altrimenti **non aspetta**. Comincia a caricarlo ([preload]) e risponde null subito, con
   * `readiness` su `PreparingContent` (o su "modello assente" se il modello non c'e'): filtri e testo escono senza i secondi di un avvio a freddo.
   */
  override suspend fun vectorIfLoaded(text: String): FloatArray? {
    if (stopped) return null
    if (warm && engine != null) return vector(text)
    if (!modelReady()) {
      readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = true)
      return null
    }
    readiness.value = SearchReadiness.PreparingContent
    preload()
    return null
  }

  /** Carica e scalda il motore in un lavoro a parte (all'apertura di Cerca, D35): niente aspetta. Idempotente mentre il lavoro gira o il motore c'e'. */
  override fun preload() {
    if (stopped || warm) return
    if (loading?.isActive == true) return
    loading = scope.launch { load() }
  }

  private suspend fun load() {
    if (!modelReady()) {
      readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = true)
      return
    }
    mutex.withLock {
      if (stopped) return
      releaseJob?.cancel()
      try {
        if (warm && engine != null) return
        readiness.value = SearchReadiness.PreparingContent
        val current = engine ?: factory().also { engine = it }
        when (val result = current.warmUp()) {
          is WarmUpResult.Ready -> {
            warm = true
            readiness.value = SearchReadiness.Ready
          }
          is WarmUpResult.Failed -> {
            readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = result.error == AiEngineError.MODEL_UNAVAILABLE)
            closeLocked()
          }
        }
      } catch (e: AiEngineException) {
        readiness.value = SearchReadiness.FiltersAndTextOnly(modelMissing = e.error == AiEngineError.MODEL_UNAVAILABLE)
        closeLocked()
      } finally {
        scheduleRelease()
      }
    }
  }

  /** Rilascia subito il motore (memoria bassa, azzeramento). */
  suspend fun release() = mutex.withLock {
    releaseJob?.cancel()
    closeLocked()
  }

  /** Per sempre in questo processo (azzeramento). */
  suspend fun stop() {
    stopped = true
    release()
  }

  private fun scheduleRelease() {
    if (engine == null) return
    releaseJob = scope.launch {
      delay(idle)
      mutex.withLock { closeLocked() }
    }
  }

  /** Il vettore di [text] dalla memoria delle ultime domande (una copia: chi lo usa non tocca quello tenuto), solo con il motore che l'ha calcolato. */
  private fun cachedLocked(text: String): FloatArray? {
    if (engine == null) return null
    return synchronized(recent) { recent[text] }?.copyOf()
  }

  private suspend fun closeLocked() {
    // I vettori tenuti valgono per il motore che li ha calcolati: chiuso lui, via anche loro (il prossimo puo' essere un modello nuovo).
    synchronized(recent) { recent.clear() }
    val current = engine ?: return
    engine = null
    warm = false
    withContext(NonCancellable) { runCatching { current.release() } }
  }

  companion object {
    /** Quante domande recenti si tengono con il loro vettore (768 float ciascuna: circa 50 KB in tutto). */
    const val CACHE_SIZE: Int = 16
  }
}
