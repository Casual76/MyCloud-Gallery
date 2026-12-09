package dev.pampa.mycloudgallery.core.library.data

import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.common.perf.AvvioTrace
import dev.pampa.mycloudgallery.core.database.CatalogChange
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.contract.TimelineRepository
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.index.TimelinePatcher
import dev.pampa.mycloudgallery.core.library.noop.EmptyTimelineView
import dev.pampa.mycloudgallery.core.library.store.SnapshotStore
import dev.pampa.mycloudgallery.core.library.store.SnapshotWriter
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Il repository della timeline (D2, §1.2): un indice a colonne in memoria, sempre allineato al catalogo.
 *
 * **Avvio** ([start]): ci si iscrive subito ai cambiamenti (cosi' nessuno va perso), si legge l'istantanea su file e la
 * si pubblica (il primo fotogramma, con i segnaposto ThumbHash e i riferimenti ai byte gia' pronti), poi si legge il
 * `change_seq` del catalogo: se e' lo stesso del file l'indice e' gia' giusto, altrimenti si ricostruisce. [start]
 * ritorna appena c'e' un indice da mostrare; la riconciliazione continua in [scope] ([reconciled]).
 *
 * **Aggiornamenti**: i cambiamenti arrivano in fila; quelli gia' in coda si accorpano in una patch sola
 * ([TimelinePatcher]). Un salto di `seq` (cambiamenti persi dal flusso) o un errore porta a una ricostruzione.
 *
 * **Istantanea su file**: riscritta al piu' ogni 5 s ([SnapshotWriter]); **subito** se l'indice ha perso elementi, e
 * **prima** di nascondere ([forget]), cosi' un nascosto non resta sul disco (E-H1).
 *
 * Le viste ([view]) per lo stesso filtro sono condivise e seguono l'indice: ogni nuovo indice produce nuove viste,
 * con la mappa del filtro calcolata da chi la legge per primo (di norma il calcolo dei layout).
 *
 * **Solo flag** (Cantiere 5B, audit 4): durante il backup il catalogo annuncia a raffica cambiamenti che toccano soltanto i flag
 * di una cella (`SAFE`, preferito, presenza sul NAS). Se le righe rilette coincidono con l'indice in tutto tranne i flag
 * ([TimelineFlagPatch]), il nuovo indice **condivide** tutte le colonne di quello di prima e ricopia solo l'array dei flag: niente
 * fusione di tutte le colonne, e la griglia riconosce che i layout restano validi ([TimelineFlagsOnly.sameLayout]).
 *
 * **Zero stalli**: il ciclo che applica i cambiamenti non eredita gli elementi di thread dello scope (la priorita' del lavoro
 * pesante di fondo, `YieldToApp`, OB-3): l'indice e' cio' che l'utente sta guardando, e con l'app in uso abbassarne la priorita'
 * lo metteva in coda dietro al backup (la griglia restava indietro e si aggiornava a scatti mentre si scorreva).
 */
class CatalogTimelineRepository(
  private val source: TimelineSource,
  private val store: SnapshotStore?,
  private val scope: CoroutineScope,
  private val worker: CoroutineDispatcher = Dispatchers.Default,
  writeDelayMs: Long = SnapshotWriter.DEFAULT_DELAY_MS,
  /** Finestra di accorpamento scelta dall'app; zero = nessuna attesa (secondo piano). */
  private val publicationWindowMs: () -> Long = { 0L },
) : TimelineRepository {

  private sealed interface Message {
    class Change(val change: CatalogChange) : Message

    data object Rebuild : Message
  }

  private val snapshotFlow = MutableStateFlow<TimelineSnapshot?>(null)
  override val snapshot: StateFlow<TimelineSnapshot?> = snapshotFlow.asStateFlow()

  private val reconciledFlow = MutableStateFlow(false)

  /** Vero quando l'indice e' stato confrontato con il catalogo (dopo l'istantanea su file). */
  val reconciled: StateFlow<Boolean> = reconciledFlow.asStateFlow()

  private val views = ConcurrentHashMap<LibraryFilter, MutableStateFlow<TimelineView>>()
  private val inbox = Channel<Message>(Channel.UNLIMITED)
  private val started = AtomicBoolean(false)
  private val firstSnapshot = CompletableDeferred<Unit>()
  private val lock = Mutex()
  private val writer: SnapshotWriter? = store?.let { SnapshotWriter(it, scope, writeDelayMs) }
  private val recentRefs = object : LinkedHashMap<MediaId, MediaRef>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MediaId, MediaRef>?): Boolean = size > RECENT_REFS
  }

  private val rebuildCount = AtomicInteger()
  private val patchCount = AtomicInteger()
  private val flagPatchCount = AtomicInteger()

  /** Quante ricostruzioni complete e quante patch (test, Diagnostica). */
  val rebuilds: Int get() = rebuildCount.get()
  val patches: Int get() = patchCount.get()

  /** Quante delle [patches] hanno cambiato solo i flag (colonne condivise, solo l'array dei flag ricopiato). */
  val flagPatches: Int get() = flagPatchCount.get()

  /**
   * Lo scope del ciclo dell'indice: quello ricevuto **senza** i suoi elementi di thread ([ThreadContextElement], di norma il `YieldToApp`
   * che `GalleryGraph` mette allo scope della galleria). Stesso Job (si ferma con lo scope), stesso gestore degli errori e stesso nome:
   * cambia solo che i thread su cui gira il ciclo non scendono di priorita' con l'app in uso. Lo [SnapshotWriter] resta su [scope]: la
   * scrittura del file puo' farsi da parte.
   */
  private val loopScope: CoroutineScope = CoroutineScope(withoutThreadElements(scope.coroutineContext))

  /** Solo per i test: il contesto in cui gira il ciclo dell'indice. */
  internal val loopContext: CoroutineContext get() = loopScope.coroutineContext

  /** Le scritture dell'istantanea arrivate al disco. */
  val snapshotWrites: Int get() = writer?.writes ?: 0

  /** L'istantanea letta in anticipo da [preload], che [run] usa invece di rileggere il file. */
  private val preloaded = CompletableDeferred<SnapshotStore.Loaded?>()
  private val preloadStarted = AtomicBoolean(false)

  /**
   * **Avvio istantaneo** (28/10): legge l'istantanea su file e la pubblica **subito**, senza aspettare il catalogo (che serve solo a
   * riconciliarla, in [start]): la Libreria disegna l'ultima volta mentre il database si apre. Si chiama una volta, dall'avvio del processo;
   * [start] poi riusa la lettura (niente doppio I/O) e riconcilia come sempre. Il file non contiene mai un nascosto (E-H1): mostrarlo prima
   * non mostra niente che la Libreria non avrebbe mostrato un istante dopo.
   */
  suspend fun preload() {
    if (!preloadStarted.compareAndSet(false, true)) return
    val loaded = try {
      store?.read()
    } catch (e: CancellationException) {
      preloaded.complete(null)
      throw e
    } catch (e: Exception) {
      null
    }
    lock.withLock {
      // Se qualcosa e' gia' stato pubblicato (un [forget], la riconciliazione) quello e' piu' nuovo: l'istantanea letta non lo copre.
      if (loaded != null && snapshotFlow.value == null) publish(loaded.snapshot)
    }
    preloaded.complete(loaded)
    AvvioTrace.mark(AvvioTrace.SNAPSHOT_READ)
  }

  override suspend fun start() {
    if (started.compareAndSet(false, true)) {
      // Iscritti prima di leggere il seq: un cambiamento fra la lettura e l'iscrizione non va perso.
      loopScope.launch(start = CoroutineStart.UNDISPATCHED) { source.changes.collect { inbox.send(Message.Change(it)) } }
      loopScope.launch(worker) { run() }
    }
    firstSnapshot.await()
  }

  /**
   * Solo per i test: gira fra la lettura dell'indice e l'iscrizione della vista nuova in [view], cioe' dove un indice nuovo puo' arrivare
   * senza che [publish] veda ancora la vista.
   */
  internal var viewRegistrationHook: (() -> Unit)? = null

  /**
   * La vista per [f]. La prima richiesta la crea; **dopo** averla iscritta la riallinea all'indice di adesso: [publish] aggiorna solo le
   * viste che gia' conosce, e un indice pubblicato fra la lettura e l'iscrizione le sfuggiva (la vista restava sull'indice vecchio fino al
   * cambiamento successivo: una Libreria vuota, o un test fermo per 20 secondi, senza che nessun altro lo notasse).
   */
  override fun view(f: LibraryFilter): StateFlow<TimelineView> {
    views[f]?.let { return it }
    val created = MutableStateFlow<TimelineView>(snapshotFlow.value?.let { FilteredTimelineView(it, f) } ?: EmptyTimelineView(f))
    viewRegistrationHook?.invoke()
    val flow = views.putIfAbsent(f, created) ?: created
    if (flow === created) {
      // L'indice si rilegge dentro l'aggiornamento: un `publish` che arriva adesso scrive uno piu' nuovo e questo non lo riporta indietro.
      created.update { current ->
        val latest = snapshotFlow.value
        if (latest == null || current.snapshot === latest) current else FilteredTimelineView(latest, f)
      }
    }
    return flow
  }

  /** Aspetta che l'indice abbia almeno la sequenza [seq] (dopo una scrittura del catalogo). */
  suspend fun awaitSeq(seq: Long) {
    snapshotFlow.first { it != null && it.seq >= seq }
  }

  /**
   * Il riferimento ai byte di [id]: dall'indice, o dai riferimenti degli elementi appena usciti (il viewer che li
   * mostra ancora per un istante, E-V6). Null se il telefono non ne ha uno leggibile adesso.
   */
  fun refOf(id: MediaId): MediaRef.Phone? {
    val s = snapshotFlow.value as? ColumnarTimelineSnapshot
    if (s != null) {
      val i = s.indexOf(id)
      if (i >= 0) return s.refAt(i)
    }
    return synchronized(recentRefs) { recentRefs[id] as? MediaRef.Phone }
  }

  /**
   * Come [refOf], ma con il riferimento che serve alla griglia e al viewer (Fase 4, D18): la copia del telefono se
   * c'e', altrimenti quella del NAS (media solo-NAS, o copia del telefono non leggibile adesso). Null se non c'e' un
   * riferimento di nessuno dei due: la cella resta sul segnaposto e il viewer lo dice.
   */
  fun mediaRefOf(id: MediaId): MediaRef? {
    val s = snapshotFlow.value as? ColumnarTimelineSnapshot
    if (s != null) {
      val i = s.indexOf(id)
      if (i >= 0) return s.thumbRefAt(i)
    }
    return synchronized(recentRefs) { recentRefs[id] }
  }

  /**
   * Toglie subito [ids] dall'indice e dall'istantanea su file, **prima** che il catalogo li nasconda (E-H1): se il
   * processo muore fra le due scritture, sul disco non resta il nascosto. Il file si marca provvisorio (al prossimo
   * avvio si ricostruisce comunque). Senza un indice in memoria il file si cancella.
   */
  suspend fun forget(ids: Collection<MediaId>) {
    if (ids.isEmpty()) return
    lock.withLock {
      val current = snapshotFlow.value as? ColumnarTimelineSnapshot
      if (current == null) {
        dropStored()
        return
      }
      val next = TimelinePatcher.remove(current, ids)
      if (next === current) return
      publish(next)
      if (writer?.writeNow(next, provisional = true, sensitive = true) == false) dropStored()
    }
  }

  /**
   * Il file dell'istantanea ha ancora un elemento appena nascosto e non si riesce a riscriverlo: lo si toglie; se nemmeno quello riesce lo si
   * **sostituisce** con un'istantanea vuota e provvisoria, perche' al riavvio la prima immagine della Libreria viene proprio dal file (R11, E-H1).
   */
  private suspend fun dropStored() {
    val store = store ?: return
    if (store.delete()) return
    if (!store.write(ColumnarTimelineSnapshot.EMPTY, provisional = true)) {
      GalleryLog.w(TAG) { "Istantanea con un elemento nascosto: non si toglie ne' si sostituisce." }
    }
  }

  /** Il catalogo non ha applicato cio' che ci si aspettava (scrittura fallita dopo [forget]): si ricostruisce. */
  fun requestRebuild() {
    inbox.trySend(Message.Rebuild)
  }

  /** Scrive subito l'istantanea in attesa (alla chiusura del processo, `onTrimMemory`). */
  suspend fun flush() {
    writer?.flush()
  }

  // --- Ciclo ----------------------------------------------------------------------------------------------------

  private suspend fun run() {
    try {
      // Avvio istantaneo: se [preload] e' partito, la sua lettura (anche a meta': la si aspetta) vale anche qui.
      val loaded = if (preloadStarted.get()) {
        preloaded.await()
      } else {
        try {
          store?.read()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          null
        }.also { AvvioTrace.mark(AvvioTrace.SNAPSHOT_READ) }
      }
      lock.withLock {
        // Gia' pubblicata da [preload] (o superata da un [forget]): non si ripubblica, le viste restano le stesse (niente layout rifatti).
        if (loaded != null && snapshotFlow.value == null) publish(loaded.snapshot)
        val seq = source.changeSeq()
        if (loaded == null || loaded.provisional || loaded.snapshot.seq != seq) rebuild()
      }
      reconciledFlow.value = true
      AvvioTrace.markOnce(AvvioTrace.LIBRARY_LIVE)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.e(TAG, e) { "Indice della timeline non letto: si riprova." }
      retryLater()
    } finally {
      firstSnapshot.complete(Unit)
    }
    for (first in inbox) {
      // HR: accumula i lotti prima di costruire/pubblicare l'indice. Non debounce:
      // una scansione continua deve avanzare anche senza una pausa fra le scritture.
      // Fuori dal primo piano la finestra vale zero; forget resta immediato.
      val window = publicationWindowMs().coerceAtLeast(0L)
      if (window > 0L) delay(window)
      val batch = ArrayList<Message>()
      batch += first
      while (true) batch += inbox.tryReceive().getOrNull() ?: break
      try {
        lock.withLock { apply(batch) }
        failures = 0
        reconciledFlow.value = true
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        GalleryLog.e(TAG, e) { "Aggiornamento dell'indice fallito: si ricostruira'." }
        retryLater()
      }
    }
  }

  private var failures = 0

  /** Una ricostruzione piu' tardi, con un'attesa che cresce (un database rotto non deve girare a vuoto). */
  private fun retryLater() {
    failures++
    val wait = (RETRY_BASE_MS shl minOf(failures - 1, 6)).coerceAtMost(RETRY_MAX_MS)
    loopScope.launch(worker) {
      delay(wait)
      inbox.trySend(Message.Rebuild)
    }
  }

  private suspend fun apply(batch: List<Message>) {
    if (snapshotFlow.value !is ColumnarTimelineSnapshot || batch.any { it is Message.Rebuild }) rebuild()
    var pending = batch.filterIsInstance<Message.Change>().map { it.change }.sortedBy { it.seq }
    var rebuildsLeft = MAX_REBUILDS_PER_BATCH
    while (true) {
      val base = snapshotFlow.value as? ColumnarTimelineSnapshot ?: return
      val baseSeq = base.seq
      pending = pending.filter { it.seq > baseSeq }
      if (pending.isEmpty()) return
      // I cambiamenti contigui da baseSeq + 1 si accorpano in una patch; un buco vuol dire cambiamenti persi.
      var expected = baseSeq + 1
      val ids = LinkedHashSet<MediaId>()
      var structural = false
      var taken = 0
      for (c in pending) {
        if (c.seq < expected) {
          taken++
          continue
        }
        if (c.seq != expected) break
        ids += c.ids
        structural = structural || c.structural
        expected++
        taken++
      }
      if (expected == baseSeq + 1) {
        if (rebuildsLeft-- <= 0) return
        rebuild()
        continue
      }
      patch(base, ids, structural, expected - 1)
      pending = pending.drop(taken)
    }
  }

  private suspend fun patch(current: ColumnarTimelineSnapshot, ids: Set<MediaId>, structural: Boolean, seq: Long) {
    val rows = if (ids.isEmpty()) emptyList() else source.indexRows(ids)
    val refs = if (rows.isEmpty()) emptyMap() else source.phoneRefs(rows.map { MediaId(it.mediaId) })
    // Fase 4: il NAS solo per le righe sul NAS senza una copia leggibile sul telefono (per le altre vale il telefono).
    val onlyNas = rows.filter { CellFlags.has(it.cellFlags, CellFlags.ON_NAS) && it.mediaId !in refs }
    val nasRefs = if (onlyNas.isEmpty()) emptyMap() else source.nasRefs(onlyNas.map { MediaId(it.mediaId) })
    val touchesGroups = rows.any { it.groupId != null } || ids.any { id -> current.indexOf(id).let { it >= 0 && current.groupSizeAt(it) > 1 } }
    val sizes = if (structural || touchesGroups) source.groupSizes() else null
    if (!structural && sizes == null) {
      // Solo i flag (SAFE durante il backup, preferito, presenza): le colonne restano quelle di prima, si ricopia solo l'array dei flag.
      val flagsOnly = TimelineFlagPatch.apply(current, ids, rows, refs, nasRefs, seq)
      if (flagsOnly != null) {
        patchCount.incrementAndGet()
        flagPatchCount.incrementAndGet()
        publish(flagsOnly)
        // Nessun elemento e' uscito dall'indice: l'istantanea su file puo' aspettare la scrittura accorpata.
        writer?.schedule(flagsOnly)
        return
      }
    }
    val result = TimelinePatcher.patch(current, ids, rows, refs, sizes, seq, nasRefs)
    if (result.droppedRefs.isNotEmpty() || result.droppedNasRefs.isNotEmpty()) {
      synchronized(recentRefs) {
        recentRefs.putAll(result.droppedNasRefs)
        recentRefs.putAll(result.droppedRefs)
      }
    }
    patchCount.incrementAndGet()
    publish(result.snapshot)
    if (result.removed > 0) writer?.writeNow(result.snapshot) else writer?.schedule(result.snapshot)
  }

  private suspend fun rebuild() {
    val built = source.buildIndex()
    rebuildCount.incrementAndGet()
    publish(built)
    // Dopo una ricostruzione il file puo' contenere elementi usciti dall'indice: si riscrive subito.
    writer?.writeNow(built)
  }

  private fun publish(s: ColumnarTimelineSnapshot) {
    snapshotFlow.value = s
    for ((filter, flow) in views) flow.value = FilteredTimelineView(s, filter)
    firstSnapshot.complete(Unit)
  }

  internal companion object {
    private const val TAG = "Library"
    private const val RECENT_REFS = 256
    private const val MAX_REBUILDS_PER_BATCH = 3
    private const val RETRY_BASE_MS = 1_000L
    private const val RETRY_MAX_MS = 60_000L

    /** [context] senza gli elementi che cambiano il thread su cui la coroutine riprende (la priorita' del lavoro di fondo, OB-3). */
    internal fun withoutThreadElements(context: CoroutineContext): CoroutineContext =
      context.fold(EmptyCoroutineContext as CoroutineContext) { acc, element -> if (element is ThreadContextElement<*>) acc else acc + element }
  }
}
