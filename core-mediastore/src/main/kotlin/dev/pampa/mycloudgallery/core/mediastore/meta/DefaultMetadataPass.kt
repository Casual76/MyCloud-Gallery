package dev.pampa.mycloudgallery.core.mediastore.meta

import dev.pampa.mycloudgallery.core.common.coroutines.DefaultDispatcherProvider
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.database.MetadataWrite
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreSource
import dev.pampa.mycloudgallery.core.mediastore.contract.MetaPriority
import dev.pampa.mycloudgallery.core.mediastore.contract.MetadataPass
import dev.pampa.mycloudgallery.core.mediastore.contract.PauseReason
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccessReader
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.contract.RunResult
import dev.pampa.mycloudgallery.core.mediastore.sync.MediaStoreRowLookup
import dev.pampa.mycloudgallery.core.mediastore.sync.OriginalBytesUnavailableException
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneCatalogReads
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneLibraryStats
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneSyncConfig
import dev.pampa.mycloudgallery.core.metadata.contract.Extraction
import dev.pampa.mycloudgallery.core.metadata.contract.GroupCandidate
import dev.pampa.mycloudgallery.core.metadata.contract.GroupingRules
import dev.pampa.mycloudgallery.core.metadata.contract.MetadataExtractor
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.Media
import dev.pampa.mycloudgallery.core.model.MediaLocation
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.model.WorkErrorCode
import dev.pampa.mycloudgallery.core.model.WorkStage
import dev.pampa.mycloudgallery.core.model.WorkState
import dev.pampa.mycloudgallery.core.model.WorkStatus
import dev.pampa.mycloudgallery.core.model.domain.WorkRules
import java.io.IOException
import java.time.ZoneId
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * La fase META per i media del telefono gia' nel catalogo (docs/fase3-progetto.md §2.1 "Dopo il commit", §2.2, D11):
 * metadati, luogo, tipo definitivo, ThumbHash (tutto dall'estrattore di `core-metadata`) e gruppi proposti. **Prima i
 * visibili** ([MetaPriority]), poi i piu' recenti, poi i falliti da riprovare.
 *
 * **Si leggono solo i byte della versione corrente.** La riga del MediaStore si rilegge per `_ID` ([MediaStoreRowLookup])
 * e deve avere lo stesso posto e lo stesso timbro della posizione nel catalogo: se il file e' cambiato, prima la
 * sincronizzazione crea la versione nuova, poi META la legge. Un `_ID` di un'altra versione del MediaStore non si usa.
 *
 * **Le foto aspettano il permesso della posizione** (D9, E-P21): senza, l'EXIF arriva oscurato e il luogo sarebbe
 * sbagliato. I video proseguono.
 *
 * Esiti: letto → metadati e tipo nel catalogo, fase fatta; corrotto → tentativo fallito (dopo 5 la cella e' "non
 * leggibile", E-M10); non un media → arreso subito (E-M12); formato non supportato → "non supportato".
 */
class DefaultMetadataPass(
  private val source: MediaStoreSource,
  private val lookup: MediaStoreRowLookup,
  private val access: PhoneAccessReader,
  private val catalog: MediaCatalog,
  private val reads: PhoneCatalogReads,
  private val extractor: MetadataExtractor,
  private val zone: () -> ZoneId = ZoneId::systemDefault,
  private val clock: () -> Long = System::currentTimeMillis,
  private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
  private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
  private val config: PhoneSyncConfig = PhoneSyncConfig(),
  private val stats: PhoneLibraryStats? = null,
  /**
   * Wave A3 (P1-2): l'utente sta toccando o scorrendo adesso (`UiWorkActivity.budget.busy` in :app). Prima di ogni file META aspetta un poco
   * (al piu' [UI_BUSY_MAX_WAIT_MS] per file): niente decodifiche ne' scritture del catalogo sotto il dito. Di serie mai.
   */
  private val isUiBusy: () -> Boolean = { false },
) : MetadataPass {

  private val lock = Mutex()

  override suspend fun run(budget: Duration, priority: MetaPriority): RunResult = lock.withLock {
    val deadline = monotonicMs() + budget.inWholeMilliseconds
    withContext(dispatchers.io) { Pass(deadline, priority).execute() }
  }

  private enum class Outcome { DONE, SKIPPED }

  private inner class Pass(private val deadline: Long, private val priority: MetaPriority) {
    private val tried = HashSet<MediaId>()
    private val groupCandidates = ArrayList<GroupCandidate>()
    private val storeVersions = HashMap<String, String?>()
    private var mediaLocation = false
    private var waitingForLocation = 0
    private var done = 0L
    private var failed = 0L

    /** Wave A3 (P0-3): gli esiti del lotto in corso, scritti insieme in una transazione ([flush]). */
    private val writes = ArrayList<MetadataWrite>()

    /** B5: i candidati ai gruppi dei file letti nel lotto in corso: entrano in [groupCandidates] solo se il catalogo ne scrive l'esito ([flush]). */
    private val batchCandidates = ArrayList<GroupCandidate>()

    suspend fun execute(): RunResult {
      access.refresh()
      val now = access.state.value
      if (now.media == MediaAccess.NONE) return RunResult.Paused(PauseReason.NO_PERMISSION)
      mediaLocation = now.mediaLocation
      try {
        while (true) {
          if (overBudget()) return finish(RunResult.BudgetExhausted(remaining = null))
          val next = nextBatch()
          if (next.isEmpty()) break
          processBatch(next)
          if (tried.size >= config.metaMaxSkips + done + failed) break
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: SecurityException) {
        return finish(RunResult.Paused(PauseReason.NO_PERMISSION))
      }
      return finish(if (waitingForLocation > 0) RunResult.Paused(PauseReason.MEDIA_LOCATION_DENIED) else RunResult.Done)
    }

    private suspend fun finish(result: RunResult): RunResult {
      proposeGroups()
      stats?.update { s ->
        s.copy(metaDone = s.metaDone + done, metaFailed = s.metaFailed + failed, metaWaitingForLocation = waitingForLocation)
      }
      return result
    }

    /**
     * Prima i visibili, poi la coda dai piu' recenti, poi i falliti da riprovare. Mai due volte lo stesso in un giro. Wave A3 (P0-3): lo stato dei
     * visibili in una lettura, e la coda solo se c'e' qualcosa in attesa ([PhoneCatalogReads.hasPendingMeta]).
     */
    private suspend fun nextBatch(): List<MediaId> {
      val candidates = priority.visible.value.filter { it !in tried }
      if (candidates.isNotEmpty()) {
        val states = catalog.workStatesOf(candidates, WorkStage.META)
        val visible = ArrayList<MediaId>()
        for (id in candidates) {
          if (visible.size >= config.metaBatch) break
          if (isMetaToDo(states[id])) visible += id
        }
        if (visible.isNotEmpty()) return visible
      }
      val limit = tried.size + config.metaBatch
      if (reads.hasPendingMeta()) {
        val pending = reads.pendingMeta(limit).filter { it !in tried }.take(config.metaBatch)
        if (pending.isNotEmpty()) return pending
      }
      val retryBefore = clock() - config.metaRetryAfter.inWholeMilliseconds
      return reads.retryableMeta(retryBefore, limit).filter { it !in tried }.take(config.metaBatch)
    }

    private fun isMetaToDo(state: WorkState?): Boolean {
      state ?: return false
      return state.status == WorkStatus.PENDING || state.status == WorkStatus.IN_PROGRESS ||
        (state.status == WorkStatus.FAILED && state.updatedAtMillis <= clock() - config.metaRetryAfter.inWholeMilliseconds)
    }

    /** Un media del lotto pronto da leggere: il grafo, lo stato della fase, la posizione del telefono con l'`_ID` della versione attuale. */
    private inner class Prepared(val media: Media, val state: WorkState, val known: MediaLocation, val phone: Location.Phone, val msVersion: String)

    /**
     * Wave A3 (P0-3): un lotto (fino a [PhoneSyncConfig.metaBatch] media) con **una** lettura dei grafi e degli stati, **una** chiamata
     * `rowsById` per volume, la lettura dei byte e l'estrazione fuori da ogni transazione, e gli esiti scritti insieme in **una** transazione
     * del catalogo ([flush]). Le regole di ogni file sono quelle di prima ([processOne]).
     */
    private suspend fun processBatch(ids: List<MediaId>) {
      val medias = catalog.mediaOf(ids)
      val states = catalog.workStatesOf(medias.values.mapTo(LinkedHashSet()) { it.id }, WorkStage.META)
      val prepared = HashMap<MediaId, Prepared>()
      val seenResolved = HashSet<MediaId>()
      for (id in ids) {
        val media = medias[id] ?: continue
        // B5: un'unione fra selezione e preparazione puo' far risolvere due id allo stesso sopravvissuto: si prepara e conta una volta sola.
        if (!seenResolved.add(media.id)) continue
        val state = states[media.id] ?: continue
        if (state.status == WorkStatus.DONE || state.status == WorkStatus.UNSUPPORTED || state.status == WorkStatus.GAVE_UP) continue
        val version = media.currentVersion
        val known = media.locations.firstOrNull {
          it.versionId == version.id && it.isPresent && (it.location as? Location.Phone)?.mediaStoreId != null
        } ?: continue
        val phone = known.location as Location.Phone
        val current = storeVersions.getOrPut(phone.volume) { catalog.mediaStoreCursor(phone.volume)?.msVersion }
        // Un _ID letto con un'altra versione del MediaStore puo' essere di un altro file (E-P22).
        if (current == null || phone.mediaStoreVersion != current) continue
        prepared[id] = Prepared(media, state, known, phone, current)
      }
      // Le righe del MediaStore del lotto: una chiamata per volume (di solito uno), non una per file.
      val rows = HashMap<Pair<String, Long>, MediaStoreRow>()
      for ((volume, onVolume) in prepared.values.groupBy { it.phone.volume }) {
        val wanted = onVolume.mapTo(LinkedHashSet()) { checkNotNull(it.phone.mediaStoreId) }
        for (row in lookup.rowsById(volume, wanted)) rows[volume to row.id] = row
      }
      for (id in ids) {
        // Prima la mano ferma, poi il budget: un'attesa che lo ha finito non legge un file in piu'.
        awaitUiQuiet()
        if (overBudget()) break
        tried += id
        val ready = prepared[id] ?: continue
        val row = rows[ready.phone.volume to checkNotNull(ready.phone.mediaStoreId)] ?: continue
        processOne(ready, row)
      }
      flush()
    }

    /** Wave A3 (P1-2): mentre l'utente interagisce si aspetta un poco prima del file dopo (al piu' [UI_BUSY_MAX_WAIT_MS], mai oltre il budget). */
    private suspend fun awaitUiQuiet() {
      var waited = 0L
      while (waited < UI_BUSY_MAX_WAIT_MS && !overBudget() && isUiBusy()) {
        delay(UI_BUSY_PAUSE_MS)
        waited += UI_BUSY_PAUSE_MS
      }
    }

    /**
     * Gli esiti del lotto in una transazione del catalogo (metadati e stato della fase insieme). B5: il catalogo scarta gli esiti superati nel
     * frattempo (versione nuova, media unito o cancellato, fase chiusa da un altro: `MediaCatalog.recordMetadataBatch`); fatti, falliti e
     * candidati ai gruppi contano solo per gli esiti scritti.
     */
    private suspend fun flush() {
      if (writes.isEmpty()) {
        batchCandidates.clear()
        return
      }
      val batch = writes.toList()
      val candidates = batchCandidates.toList()
      writes.clear()
      batchCandidates.clear()
      val recorded = catalog.recordMetadataBatch(batch).recorded
      val counted = HashSet<MediaId>()
      for (w in batch) {
        if (w.mediaId !in recorded || !counted.add(w.mediaId)) continue
        when (w.work.status) {
          WorkStatus.DONE -> done++
          WorkStatus.FAILED, WorkStatus.GAVE_UP -> failed++
          else -> Unit
        }
      }
      val addedCandidates = HashSet<MediaId>()
      for (c in candidates) {
        if (c.id in recorded && addedCandidates.add(c.id)) groupCandidates += c
      }
    }

    private suspend fun processOne(ready: Prepared, row: MediaStoreRow): Outcome {
      val media = ready.media
      val state = ready.state
      val version = media.currentVersion
      val known = ready.known
      val phone = ready.phone
      val rowLocation = try {
        row.phoneLocation(ready.msVersion)
      } catch (e: IllegalArgumentException) {
        return Outcome.SKIPPED
      }
      // Stesso posto e stessi byte della versione: altrimenti prima la sincronizzazione crea la versione nuova.
      if (rowLocation.key != phone.key || !row.stamp().looksUnchangedFrom(known.stamp)) return Outcome.SKIPPED
      if (row.type == RowType.IMAGE && !mediaLocation) {
        waitingForLocation++
        return Outcome.SKIPPED
      }
      val bytes = try {
        source.open(row)
      } catch (e: OriginalBytesUnavailableException) {
        mediaLocation = false
        waitingForLocation++
        return Outcome.SKIPPED
      } catch (e: IOException) {
        fail(media.id, state, version.id, READ_FAILED)
        return Outcome.DONE
      }
      val extraction = try {
        extractor.extract(bytes, row.toExtractHints(zone()))
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        null
      } finally {
        try {
          (bytes as? AutoCloseable)?.close()
        } catch (_: Exception) {
          // ignorata: la lettura e' finita
        }
      }
      val now = clock()
      when (extraction) {
        null -> fail(media.id, state, version.id, READ_FAILED)
        is Extraction.Read -> {
          writes += MetadataWrite(media.id, WorkRules.succeeded(state, version.id, now), version.id, extraction.metadata, extraction.kind)
          batchCandidates += GroupCandidate(
            id = media.id,
            folderKey = phone.folderKey,
            displayName = phone.displayName,
            mime = extraction.metadata.mimeType ?: row.mime,
            kind = extraction.kind,
            takenAtMs = extraction.metadata.captureTime?.utcMillis ?: row.dateTakenMs ?: row.dateModifiedMs,
            hint = extraction.groupHint,
          )
        }
        is Extraction.NotMedia -> {
          // Non e' un media (E-M12): inutile riprovare.
          writes += MetadataWrite(
            media.id,
            state.copy(
              status = WorkStatus.GAVE_UP,
              versionId = version.id,
              attempts = WorkRules.MAX_ATTEMPTS,
              lastError = WorkErrorCode(extraction.code.name),
              updatedAtMillis = now,
            ),
          )
        }
        is Extraction.Corrupt -> fail(media.id, state, version.id, extraction.code.name)
        is Extraction.Unsupported -> writes += MetadataWrite(media.id, WorkRules.unsupported(state.copy(versionId = version.id), now))
      }
      return Outcome.DONE
    }

    private fun fail(id: MediaId, state: WorkState, versionId: VersionId, code: String) {
      writes += MetadataWrite(id, WorkRules.failed(state.copy(versionId = versionId), WorkErrorCode(code), clock()))
    }

    /** Raffiche e RAW+JPEG fra i media letti in questo giro (D20: nel dubbio non si raggruppa). */
    private suspend fun proposeGroups() {
      if (groupCandidates.size < 2) return
      val proposals = GroupingRules.propose(groupCandidates.toList())
      groupCandidates.clear()
      for (proposal in proposals) {
        val alreadyGrouped = proposal.members.any { catalog.media(it)?.groupId != null }
        if (alreadyGrouped) continue
        try {
          catalog.group(proposal.kind, proposal.members, proposal.cover)
        } catch (e: IllegalArgumentException) {
          GalleryLog.w(TAG) { "gruppo proposto non valido" }
        } catch (e: IllegalStateException) {
          GalleryLog.w(TAG) { "gruppo proposto su un media sparito" }
        }
      }
    }

    private fun overBudget(): Boolean = monotonicMs() >= deadline
  }

  private companion object {
    const val TAG = "PhoneMeta"
    const val READ_FAILED = "READ_FAILED"

    /** Wave A3: la pausa fra due controlli della mano ferma. */
    const val UI_BUSY_PAUSE_MS: Long = 100L

    /** Wave A3: l'attesa massima per file mentre l'utente interagisce (poi si procede comunque, piano). */
    const val UI_BUSY_MAX_WAIT_MS: Long = 2_000L
  }
}
