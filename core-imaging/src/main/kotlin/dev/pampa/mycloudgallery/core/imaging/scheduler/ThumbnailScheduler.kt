package dev.pampa.mycloudgallery.core.imaging.scheduler

import dev.pampa.mycloudgallery.core.imaging.contract.ThumbKey
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbRequest
import dev.pampa.mycloudgallery.core.model.MediaRef
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * L'esito di un caricamento, per il pianificatore: serve solo a decidere se e quando riprovare.
 *
 * [DEFERRED] (Fase 4, P7): non c'e' niente da dare **adesso** e non per un errore (il contenuto del NAS non e'
 * preparato e non e' visibile, quindi l'originale non si legge). Non e' un fallimento (non consuma i tentativi) e non si
 * riprova da solo: si riprova alla prossima finestra, quando la richiesta puo' essere diventata visibile.
 */
internal enum class LoadResult { LOADED, FAILED, DEFERRED }

/** Dopo quanti tentativi e con quali attese si riprova una miniatura che non e' arrivata (file corrotto, E-M10). */
data class RetryPolicy(
  val maxAttempts: Int = 3,
  val backoffMs: List<Long> = listOf(1_000L, 15_000L),
) {
  init {
    require(maxAttempts >= 1 && backoffMs.isNotEmpty()) { "Politica di nuovi tentativi non valida." }
  }

  /** L'attesa prima del tentativo successivo, dopo [attempts] tentativi falliti. */
  fun delayAfter(attempts: Int): Long = backoffMs[(attempts - 1).coerceIn(0, backoffMs.lastIndex)]
}

/** I contatori del pianificatore (D5, E-V5): solo numeri. */
internal data class SchedulerCounters(
  val started: Long = 0,
  /** Lavori partiti e poi annullati perche' la richiesta e' uscita dalla finestra. */
  val cancelled: Long = 0,
  val failed: Long = 0,
  /** Lavori in volo adesso (compresi quelli annullati che si stanno ancora chiudendo). */
  val inFlight: Int = 0,
  /** Il massimo di lavori in volo osservato. */
  val peakInFlight: Int = 0,
)

/**
 * Il pianificatore delle miniature (D5, `docs/fase3-progetto.md` §1.2): decide **quali** richieste girano, **in che
 * ordine** e **quante insieme**, e annulla cio' che l'utente non vede piu'. Non sa niente di bitmap, cache o
 * Android: riceve la finestra ([update]) e un `execute` che fa il lavoro vero. Per questo si prova interamente con il
 * tempo virtuale (`TestScope`).
 *
 * Regole:
 * - **Finestra.** [update] sostituisce l'insieme voluto: prima le richieste *visibili* (nell'ordine ricevuto), poi
 *   quelle *in arrivo* ([LookAhead] le ordina nella direzione dello scorrimento). Una chiave presente in entrambe e'
 *   visibile.
 * - **Annullamento.** Un lavoro in volo la cui chiave e' uscita dalla finestra si annulla subito (il `Job`; chi
 *   esegue lo traduce in `CancellationSignal`); una richiesta in coda che esce dalla finestra non parte mai.
 * - **Concorrenza.** Al massimo [maxConcurrent] lavori **attivi** insieme (il collo di bottiglia e' il MediaProvider: il
 *   tetto e' anche una contropressione). Con piu' di uno, **uno slot e' riservato** alle richieste visibili: quelle in
 *   arrivo ne usano al massimo `maxConcurrent - 1`, cosi' una cella visibile non aspetta mai dietro a lavoro speculativo.
 * - **Chiusura senza blocchi (Wave A2, P2-2).** Un lavoro annullato che si sta ancora chiudendo (il provider deve vedere il
 *   `CancellationSignal`) non occupa piu' uno slot attivo: in uno scorrimento veloce le celle nuove partono subito invece di
 *   aspettare la chiusura di quelle uscite. Il totale dei lavori in volo, chiusure comprese, resta sotto un tetto morbido
 *   (`maxConcurrent + 4`): la contropressione sul provider non sparisce.
 * - **Video (Wave A2, P0-2).** Le miniature dei **video** del telefono (il provider estrae un fotogramma col decoder video:
 *   100-400 ms invece di 15-40) occupano al massimo [maxVideoConcurrent] slot, contando anche quelle che si stanno chiudendo
 *   (il decoder e' una risorsa scarsa); **almeno uno slot resta sempre alle foto**. Una richiesta video che non trova posto
 *   si salta, e le foto dopo di lei partono.
 * - **Pausa (Wave A2, P0-3).** [setPaused]: finche' un proprietario (il viewer a schermo intero, a riposo) tiene la pausa,
 *   non parte nessun lavoro nuovo (quelli in volo finiscono). Alla ripresa la finestra ricordata riparte da sola.
 * - **Priorita'.** Si parte sempre dalla prima richiesta visibile non ancora in cache; le richieste in arrivo
 *   partono solo quando non ce n'e' una visibile in attesa.
 * - **Fallimenti.** Una miniatura che non arriva si riprova con [RetryPolicy] (attese crescenti, poi basta): la cella
 *   resta sul segnaposto e il pianificatore non martella un file corrotto a ogni scorrimento. Il fallimento e' per
 *   chiave: una versione nuova del file ha una chiave nuova e riparte.
 *
 * Thread-safety: [update] arriva dal thread principale, i completamenti dai thread di lavoro; lo stato sta sotto un
 * lock e nessun lavoro parte mentre lo si tiene.
 */
internal class ThumbnailScheduler(
  private val scope: CoroutineScope,
  private val maxConcurrent: Int,
  private val clockMs: () -> Long,
  /** Vero se la miniatura e' gia' in cache (e la tocca, cosi' la finestra protegge cio' che serve). */
  private val isCached: (ThumbKey) -> Boolean,
  /**
   * Falso quando la cache non puo' accogliere altro per quel tipo di richiesta (vero = visibile): non parte altro
   * lavoro finche' la finestra non cambia. Senza questo, una finestra piu' grande del budget girerebbe all'infinito.
   */
  private val hasRoom: (forVisible: Boolean) -> Boolean = { true },
  private val execute: suspend (ThumbRequest) -> LoadResult,
  private val retry: RetryPolicy = RetryPolicy(),
  /** Chiamata (fuori dal lock) quando i contatori cambiano: il caricatore ripubblica le statistiche. */
  private val onChanged: () -> Unit = {},
  /** Wave A2: quanti lavori di miniature **video** del telefono insieme (sempre meno di [maxConcurrent], se [maxConcurrent] > 1). */
  maxVideoConcurrent: Int = maxConcurrent,
) {

  init {
    require(maxConcurrent >= 1) { "Serve almeno un lavoro alla volta." }
    require(maxVideoConcurrent >= 1) { "Serve almeno un lavoro video alla volta." }
  }

  /** Il tetto dei video: lascia sempre almeno uno slot alle foto (con un solo slot, il video lo divide con le foto). */
  private val videoCap: Int = maxVideoConcurrent.coerceAtMost(maxOf(1, maxConcurrent - 1))

  /** Il tetto morbido dei lavori in volo, chiusure comprese. */
  private val softCap: Int = maxConcurrent + DRAIN_ALLOWANCE

  private enum class Priority { VISIBLE, AHEAD }

  private class Wanted(val request: ThumbRequest, val priority: Priority)

  private class Running(val job: Job, var priority: Priority, val video: Boolean) {
    var cancelRequested: Boolean = false

    @Volatile
    var result: LoadResult = LoadResult.FAILED
  }

  private class Failure(val attempts: Int, val lastAtMs: Long)

  private val lock = Any()
  private var wanted: LinkedHashMap<ThumbKey, Wanted> = LinkedHashMap()
  private val running = HashMap<ThumbKey, Running>()
  private val failures = object : LinkedHashMap<ThumbKey, Failure>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThumbKey, Failure>?): Boolean = size > MAX_FAILURES
  }

  /** Le richieste che hanno risposto [LoadResult.DEFERRED]: si saltano finche' la finestra non cambia. */
  private val deferred = HashSet<ThumbKey>()
  private var started = 0L
  private var cancelled = 0L
  private var failed = 0L
  private var peak = 0

  /** Wave A2: i proprietari che tengono la pausa ([setPaused]). */
  private val pausedBy = HashSet<String>()

  /**
   * La finestra nuova: [visible] sullo schermo, [ahead] in arrivo, entrambe nell'ordine di importanza. Annulla cio'
   * che e' uscito e fa partire cio' che manca, fino al tetto.
   */
  fun update(visible: List<ThumbRequest>, ahead: List<ThumbRequest>) {
    val toCancel = ArrayList<Job>()
    val toStart = synchronized(lock) {
      val next = LinkedHashMap<ThumbKey, Wanted>(visible.size + ahead.size)
      for (request in visible) {
        if (next.size >= MAX_VISIBLE) break
        next.putIfAbsent(request.key, Wanted(request, Priority.VISIBLE))
      }
      var aheadCount = 0
      for (request in ahead) {
        if (aheadCount >= MAX_AHEAD) break
        if (next.putIfAbsent(request.key, Wanted(request, Priority.AHEAD)) == null) aheadCount++
      }
      wanted = next
      deferred.clear()
      for ((key, run) in running) {
        val w = next[key]
        if (w == null) {
          if (!run.cancelRequested) {
            run.cancelRequested = true
            cancelled++
            toCancel += run.job
          }
        } else {
          run.priority = w.priority
        }
      }
      collectStartable()
    }
    // Fuori dal lock: annullare un lavoro che non e' ancora partito lo completa subito, e il suo gestore di
    // completamento rientra nello stato mentre lo si sta iterando.
    toCancel.forEach { it.cancel(CancellationException("Fuori dalla finestra.")) }
    toStart.forEach { it.start() }
    onChanged()
  }

  /**
   * Dimentica i fallimenti (dopo un `trim`, o quando la memoria e' tornata): le richieste in finestra riprovano. Con
   * [restart] falso non fa partire niente subito (l'app e' in secondo piano): le richieste riprovano alla prossima
   * finestra.
   */
  fun clearFailures(restart: Boolean = true) {
    val toStart = synchronized(lock) {
      failures.clear()
      deferred.clear()
      if (restart) collectStartable() else emptyList()
    }
    toStart.forEach { it.start() }
  }

  /**
   * Wave A2 (P0-3): [owner] mette in pausa ([paused] vero) o riprende i lavori nuovi. La pausa vale finche' almeno un proprietario la tiene;
   * alla ripresa dell'ultimo la finestra ricordata riparte da sola (niente da rimandare).
   */
  fun setPaused(owner: String, paused: Boolean) {
    val toStart = synchronized(lock) {
      val changed = if (paused) pausedBy.add(owner) else pausedBy.remove(owner)
      if (changed && pausedBy.isEmpty()) collectStartable() else emptyList()
    }
    toStart.forEach { it.start() }
  }

  /** Vero se qualcuno tiene la pausa. */
  fun isPaused(): Boolean = synchronized(lock) { pausedBy.isNotEmpty() }

  /** Riapplica la finestra corrente (dopo che la cache ha perso delle voci): fa ripartire cio' che manca. */
  fun repump() {
    val toStart = synchronized(lock) { collectStartable() }
    toStart.forEach { it.start() }
  }

  /** Vero se la miniatura di [key] ha esaurito i tentativi (la cella resta sul segnaposto). */
  fun hasGivenUp(key: ThumbKey): Boolean = synchronized(lock) {
    val failure = failures[key]
    failure != null && failure.attempts >= retry.maxAttempts
  }

  /**
   * Avvio istantaneo: vero se per [key] c'e' gia' stata una risposta che non e' una miniatura (un tentativo fallito, o "non adesso"): la cella
   * mostra il segnaposto finche' non riprova. Serve al segno del primo disegno utile, che non aspetta un nuovo tentativo di un secondo.
   */
  fun answeredWithout(key: ThumbKey): Boolean = synchronized(lock) { key in failures || key in deferred }

  fun counters(): SchedulerCounters = synchronized(lock) {
    SchedulerCounters(started, cancelled, failed, running.size, peak)
  }

  /** Wave A2: i lavori attivi (non annullati) adesso, e di questi quanti di video (per i test). */
  internal fun activeCounts(): Pair<Int, Int> = synchronized(lock) {
    val active = running.values.filter { !it.cancelRequested }
    active.size to active.count { it.video }
  }

  /** Annulla tutto (alla chiusura del caricatore). */
  fun cancelAll() {
    val toCancel = ArrayList<Job>()
    synchronized(lock) {
      wanted = LinkedHashMap()
      for (run in running.values) {
        if (!run.cancelRequested) {
          run.cancelRequested = true
          cancelled++
        }
        toCancel += run.job
      }
    }
    toCancel.forEach { it.cancel(CancellationException("Pianificatore chiuso.")) }
  }

  // --- Interni (sempre sotto lock) -------------------------------------------------------------------------

  /** Sceglie le richieste da avviare e le registra; i lavori partono dopo, fuori dal lock. */
  private fun collectStartable(): List<Job> {
    // Un ambito chiuso completa subito ogni lavoro nuovo, e il suo gestore tornerebbe qui: niente da avviare.
    if (!scope.isActive) return emptyList()
    // Wave A2: in pausa (il viewer a riposo) non parte niente.
    if (pausedBy.isNotEmpty() || wanted.isEmpty()) return emptyList()
    // Wave A2: chi si sta chiudendo non occupa uno slot attivo, ma conta nel tetto morbido del totale.
    val active = running.values.count { !it.cancelRequested }
    val slots = minOf(maxConcurrent - active, softCap - running.size)
    if (slots <= 0) return emptyList()
    val aheadCap = if (maxConcurrent > 1) maxConcurrent - 1 else 1
    var runningAhead = running.values.count { it.priority == Priority.AHEAD && !it.cancelRequested }
    // I video contano anche mentre si chiudono: il decoder video e' occupato finche' il provider non ha smesso.
    var runningVideo = running.values.count { it.video }
    var free = slots
    val toStart = ArrayList<Job>(free)
    val now = clockMs()
    for (w in wanted.values) {
      if (free <= 0) break
      val key = w.request.key
      if (running.containsKey(key)) continue
      if (isCached(key)) continue
      if (key in deferred) continue
      if (isBlocked(key, now)) continue
      // Niente posto per questa richiesta: ne' per le successive (le visibili vengono prima delle in arrivo).
      if (!hasRoom(w.priority == Priority.VISIBLE)) break
      val video = isVideo(w.request)
      // Un video senza posto si salta: le foto dopo di lui partono lo stesso.
      if (video && runningVideo >= videoCap) continue
      if (w.priority == Priority.AHEAD) {
        if (runningAhead >= aheadCap) break
        // Con un solo slot le richieste in arrivo partono solo se nessuna visibile e' in attesa: l'ordine
        // della finestra lo garantisce (le visibili vengono prima).
        runningAhead++
      }
      if (video) runningVideo++
      toStart += register(w, video)
      free--
    }
    return toStart
  }

  private fun isBlocked(key: ThumbKey, now: Long): Boolean {
    val failure = failures[key] ?: return false
    if (failure.attempts >= retry.maxAttempts) return true
    return now - failure.lastAtMs < retry.delayAfter(failure.attempts)
  }

  private fun isVideo(request: ThumbRequest): Boolean {
    val ref = request.ref
    return ref is MediaRef.Phone && ref.mime?.startsWith("video/") == true
  }

  private fun register(w: Wanted, video: Boolean): Job {
    val key = w.request.key
    lateinit var run: Running
    val job = scope.launch(start = CoroutineStart.LAZY) {
      try {
        run.result = execute(w.request)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        // Un errore di una miniatura non deve fermare le altre ne' il resto dell'app: e' un fallimento da riprovare.
        run.result = LoadResult.FAILED
      }
    }
    run = Running(job, w.priority, video)
    running[key] = run
    started++
    if (running.size > peak) peak = running.size
    job.invokeOnCompletion { cause -> finished(key, run, cause) }
    return job
  }

  private fun finished(key: ThumbKey, run: Running, cause: Throwable?) {
    var retryInMs = -1L
    val toStart = synchronized(lock) {
      if (running[key] === run) running.remove(key)
      val wasCancelled = cause is CancellationException
      if (!wasCancelled) {
        if (cause == null && run.result == LoadResult.LOADED) {
          failures.remove(key)
        } else if (cause == null && run.result == LoadResult.DEFERRED) {
          // Non e' un errore: non consuma i tentativi. Si riprova a ogni finestra, non da solo (niente giri a vuoto).
          deferred += key
        } else {
          failed++
          val attempts = (failures[key]?.attempts ?: 0) + 1
          failures[key] = Failure(attempts, clockMs())
          if (attempts < retry.maxAttempts && wanted.containsKey(key)) retryInMs = retry.delayAfter(attempts)
        }
      }
      collectStartable()
    }
    toStart.forEach { it.start() }
    if (retryInMs >= 0) scheduleRetry(retryInMs)
    onChanged()
  }

  /** Un solo risveglio dopo l'attesa: la finestra non cambia, ma il nuovo tentativo deve partire lo stesso. */
  private fun scheduleRetry(afterMs: Long) {
    scope.launch {
      delay(afterMs)
      val toStart = synchronized(lock) { collectStartable() }
      toStart.forEach { it.start() }
    }
  }

  companion object {
    private const val MAX_VISIBLE = 512
    private const val MAX_AHEAD = 256
    private const val MAX_FAILURES = 1024

    /** Wave A2: quante chiusure in corso si tollerano oltre [maxConcurrent] prima di fermare i lavori nuovi. */
    const val DRAIN_ALLOWANCE = 4
  }
}
