package dev.pampa.mycloudgallery.core.mediastore.meta

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.PauseReason
import dev.pampa.mycloudgallery.core.mediastore.contract.RunResult
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.noop.NoMetaPriority
import dev.pampa.mycloudgallery.core.mediastore.sync.InlineDispatchers
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneLibraryStats
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneSyncTestBase
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMetaPriority
import dev.pampa.mycloudgallery.core.metadata.contract.ExtractCode
import dev.pampa.mycloudgallery.core.metadata.contract.ExtractHints
import dev.pampa.mycloudgallery.core.metadata.contract.Extraction
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.metadata.contract.MetadataExtractor
import dev.pampa.mycloudgallery.core.model.CaptureTime
import dev.pampa.mycloudgallery.core.model.CaptureTimeConfidence
import dev.pampa.mycloudgallery.core.model.CaptureTimeSource
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaMetadata
import dev.pampa.mycloudgallery.core.model.WorkStage
import dev.pampa.mycloudgallery.core.model.WorkState
import dev.pampa.mycloudgallery.core.model.WorkStatus
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** La fase META dopo il commit (§2.1, D11): prima i visibili, solo i byte della versione corrente, foto con il permesso. */
@RunWith(AndroidJUnit4::class)
class MetadataPassTest : PhoneSyncTestBase() {

  /**
   * Un estrattore a copione che ricorda l'ordine dei file letti (solo nel test: i nomi non escono mai). [onExtract] gira dopo la lettura dei byte
   * di un file e prima del suo esito: la barriera del test B5.
   */
  private class RecordingExtractor(var byName: Map<String, Extraction> = emptyMap()) : MetadataExtractor {
    val names = mutableListOf<String>()
    var onExtract: (suspend (String) -> Unit)? = null

    override suspend fun extract(bytes: MediaBytes, hints: ExtractHints): Extraction {
      names += hints.displayName
      bytes.read(0L until minOf(bytes.size, 64L))
      onExtract?.invoke(hints.displayName)
      return byName[hints.displayName] ?: read(MediaKind.PHOTO, PhoneSyncTestBase.T0)
    }
  }

  private val extractor = RecordingExtractor()
  private val stats = PhoneLibraryStats()

  private fun pass(
    monotonic: () -> Long = { mono },
    uiBusy: () -> Boolean = { false },
    readsOverride: dev.pampa.mycloudgallery.core.mediastore.sync.PhoneCatalogReads = reads,
  ) = DefaultMetadataPass(
    source = store, lookup = store, access = access, catalog = catalog, reads = readsOverride, extractor = extractor,
    zone = { ROME }, clock = { now }, monotonicMs = monotonic, dispatchers = InlineDispatchers, config = config, stats = stats,
    isUiBusy = uiBusy,
  )

  private suspend fun meta(id: MediaId): WorkState = catalog.workStates(id).first { it.stage == WorkStage.META }

  @Test
  fun scriveMetadatiETipoEContaGliEsiti() = runBlocking<Unit> {
    val motion = store.put(photo(1, taken = T0 + 3 * MINUTE, name = "MOTION.jpg"))
    val clip = store.put(video(2, taken = T0 + 2 * MINUTE))
    val broken = store.put(photo(3, taken = T0 + MINUTE, name = "ROTTA.jpg"))
    val fake = store.put(photo(4, taken = T0, name = "FALSA.jpg"))
    newSync().syncNow(SyncReason.APP_START)
    extractor.byName = mapOf(
      "MOTION.jpg" to read(MediaKind.MOTION_PHOTO, T0 + 3 * MINUTE),
      clip.displayName to read(MediaKind.VIDEO, T0 + 2 * MINUTE),
      "ROTTA.jpg" to Extraction.Corrupt(ExtractCode.DECODE_FAILED),
      "FALSA.jpg" to Extraction.NotMedia(ExtractCode.NOT_A_MEDIA_FILE),
    )

    val result = pass().run(5.minutes, NoMetaPriority)

    assertThat(result).isEqualTo(RunResult.Done)
    // Dal piu' recente.
    assertThat(extractor.names).containsExactly("MOTION.jpg", clip.displayName, "ROTTA.jpg", "FALSA.jpg").inOrder()
    val motionId = mediaAt(motion)!!
    assertThat(meta(motionId).status).isEqualTo(WorkStatus.DONE)
    assertThat(db.mediaDao().get(motionId.value)!!.kind).isEqualTo(MediaKind.MOTION_PHOTO.code)
    val version = catalog.media(motionId)!!.currentVersionId
    assertThat(db.versionDao().metadata(version.value)!!.takenAtUtc).isEqualTo(T0 + 3 * MINUTE)
    assertThat(meta(mediaAt(clip)!!).status).isEqualTo(WorkStatus.DONE)
    val brokenState = meta(mediaAt(broken)!!)
    assertThat(brokenState.status).isEqualTo(WorkStatus.FAILED)
    assertThat(brokenState.attempts).isEqualTo(1)
    assertThat(brokenState.lastError!!.value).isEqualTo("DECODE_FAILED")
    assertThat(meta(mediaAt(fake)!!).status).isEqualTo(WorkStatus.GAVE_UP)
    assertThat(stats.snapshot.value.metaDone).isEqualTo(2L)
    assertThat(stats.snapshot.value.metaFailed).isEqualTo(2L)

    // Un secondo giro non rilegge nulla (il fallito si riprova solo dopo un'ora).
    extractor.names.clear()
    assertThat(pass().run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)
    assertThat(extractor.names).isEmpty()
    now += 2 * 60 * MINUTE
    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).containsExactly("ROTTA.jpg")
  }

  @Test
  fun primaIVisibili() = runBlocking<Unit> {
    (1L..4L).forEach { store.put(photo(it, taken = T0 + it * MINUTE)) }
    newSync().syncNow(SyncReason.APP_START)
    val oldest = mediaAt(photo(1, taken = T0 + MINUTE))!!

    pass().run(5.minutes, FakeMetaPriority(listOf(oldest)))

    assertThat(extractor.names.first()).isEqualTo("IMG_1.jpg")
    assertThat(extractor.names).hasSize(4)
  }

  @Test
  fun leFotoAspettanoIlPermessoDellaPosizioneIVideoNo() = runBlocking<Unit> {
    val still = store.put(photo(1, taken = T0))
    val clip = store.put(video(2, taken = T0 + MINUTE))
    newSync().syncNow(SyncReason.APP_START)

    setAccess(MediaAccess.FULL, mediaLocation = false)
    val result = pass().run(5.minutes, NoMetaPriority)

    assertThat(result).isEqualTo(RunResult.Paused(PauseReason.MEDIA_LOCATION_DENIED))
    assertThat(extractor.names).containsExactly(clip.displayName)
    assertThat(meta(mediaAt(still)!!).status).isEqualTo(WorkStatus.PENDING)
    assertThat(store.redactedOpenAttempts).isEqualTo(0)
    assertThat(stats.snapshot.value.metaWaitingForLocation).isEqualTo(1)
  }

  @Test
  fun unFileCambiatoDopoLaLetturaAspettaLaVersioneNuova() = runBlocking<Unit> {
    val row = store.put(photo(1, taken = T0))
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    val id = mediaAt(row)!!

    // Modificato fuori dall'app, prima che la sincronizzazione lo veda: META non legge byte di un'altra versione.
    store.put(edited(row))
    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).isEmpty()
    assertThat(meta(id).status).isEqualTo(WorkStatus.PENDING)

    sync.syncNow(SyncReason.CONTENT_CHANGE)
    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).containsExactly(row.displayName)
    assertThat(meta(id).versionId).isEqualTo(catalog.media(id)!!.currentVersionId)
  }

  @Test
  fun unIdLettoConUnAltraVersioneDelMediaStoreNonSiUsa() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    store.put(photo(2, taken = T0 + MINUTE))
    newSync().syncNow(SyncReason.APP_START)

    // Il MediaStore si e' ricostruito con gli _ID scambiati e la sincronizzazione non e' ancora passata.
    store.bumpVersion(PRIMARY, "v2", renumber = mapOf(1L to 2L, 2L to 1L))
    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).isEmpty()
  }

  @Test
  fun ilBudgetFermaMeta() = runBlocking<Unit> {
    (1L..6L).forEach { store.put(photo(it, taken = T0 + it * MINUTE)) }
    newSync().syncNow(SyncReason.APP_START)
    var clock = 0L
    val result = pass(monotonic = { clock.also { clock += MINUTE } }).run(3.minutes, NoMetaPriority)
    assertThat(result).isEqualTo(RunResult.BudgetExhausted(remaining = null))
    assertThat(extractor.names.size).isLessThan(6)
  }

  /** Wave A3 (P0-3): gli esiti di un lotto si scrivono in **una** transazione del catalogo (un solo cambiamento annunciato), non due per file. */
  @Test
  fun gliEsitiDiUnLottoSiScrivonoInUnaSolaTransazione() = runBlocking<Unit> {
    val rows = (1L..3L).map { store.put(photo(it, taken = T0 + it * 30 * MINUTE)) }
    val broken = store.put(photo(4, taken = T0 + 4 * 30 * MINUTE, name = "ROTTA.jpg"))
    newSync().syncNow(SyncReason.APP_START)
    // Ore diverse: nessuna raffica da proporre, cosi' l'unica scrittura del giro e' quella degli esiti.
    extractor.byName = rows.mapIndexed { i, row -> row.displayName to read(MediaKind.PHOTO, T0 + (i + 1) * 30 * MINUTE) }.toMap() +
      ("ROTTA.jpg" to Extraction.Corrupt(ExtractCode.DECODE_FAILED))
    val before = catalog.changeSeq()

    assertThat(pass().run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)

    assertThat(extractor.names).hasSize(4)
    assertThat(catalog.changeSeq() - before).isEqualTo(1L)
    for (row in rows) {
      val id = mediaAt(row)!!
      assertThat(meta(id).status).isEqualTo(WorkStatus.DONE)
      // Metadati e stato della fase insieme: chi vede la fase fatta vede anche i metadati.
      assertThat(db.versionDao().metadata(catalog.media(id)!!.currentVersionId.value)).isNotNull()
    }
    assertThat(meta(mediaAt(broken)!!).status).isEqualTo(WorkStatus.FAILED)
    assertThat(stats.snapshot.value.metaDone).isEqualTo(3L)
    assertThat(stats.snapshot.value.metaFailed).isEqualTo(1L)
  }

  /** Wave A3 (P0-3): la coda di META si chiede solo se c'e' qualcosa in attesa; i falliti da riprovare si ritrovano lo stesso. */
  @Test
  fun laCodaSiLeggeSoloConQualcosaInAttesa() = runBlocking<Unit> {
    assertThat(reads.hasPendingMeta()).isFalse()
    store.put(photo(1, taken = T0, name = "ROTTA.jpg"))
    store.put(photo(2, taken = T0 + MINUTE))
    newSync().syncNow(SyncReason.APP_START)
    assertThat(reads.hasPendingMeta()).isTrue()
    extractor.byName = mapOf("ROTTA.jpg" to Extraction.Corrupt(ExtractCode.DECODE_FAILED))

    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).containsExactly("IMG_2.jpg", "ROTTA.jpg").inOrder()
    // Niente piu' in attesa: il fallito aspetta l'ora dei tentativi, non la coda.
    assertThat(reads.hasPendingMeta()).isFalse()

    extractor.names.clear()
    now += 2 * 60 * MINUTE
    pass().run(5.minutes, NoMetaPriority)
    assertThat(extractor.names).containsExactly("ROTTA.jpg")
  }

  /** Wave A3 (P1-2): con la mano sullo schermo META aspetta prima di ogni file, poi legge tutto quando l'utente si ferma. */
  @Test
  fun conLUtenteCheInteragisceMetaAspettaPrimaDiOgniFile() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    store.put(photo(2, taken = T0 + 30 * MINUTE))
    newSync().syncNow(SyncReason.APP_START)
    var checks = 0
    var busyChecks = 3
    val busy = {
      checks++
      busyChecks-- > 0
    }

    assertThat(pass(uiBusy = busy).run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)

    assertThat(extractor.names).hasSize(2)
    // Tre controlli "occupato" prima del primo file, poi uno "libero" per ciascuno dei due file.
    assertThat(checks).isEqualTo(5)
  }

  /** Wave A3 (P1-2): un'attesa che finisce il budget non legge nessun file in piu': META si ferma e riprende al giro dopo. */
  @Test
  fun lAttesaDellaManoFermaRispettaIlBudget() = runBlocking<Unit> {
    store.put(photo(1, taken = T0))
    newSync().syncNow(SyncReason.APP_START)
    var clock = 0L

    val result = pass(monotonic = { clock.also { clock += MINUTE } }, uiBusy = { true }).run(3.minutes, NoMetaPriority)

    assertThat(result).isEqualTo(RunResult.BudgetExhausted(remaining = null))
    assertThat(extractor.names).isEmpty()
    assertThat(reads.hasPendingMeta()).isTrue()
  }

  /**
   * B5 (revisione di Wave A): la barriera fra le letture META del lotto e il suo commit. Mentre il lotto e' fermo (a) un editor salva sopra un file
   * letto e la sincronizzazione registra la versione nuova (META `PENDING` su V2), (b) la copia salvata da un editor di un'altra foto diventa una
   * sua versione e il media letto se ne va (alias). Al commit il `PENDING` di V2 resta (niente `DONE` di V1), il media sparito non fa fallire il
   * lotto, l'elemento sano e' fatto, e contano solo gli esiti scritti. Poi META legge le versioni correnti.
   */
  @Test
  fun b5_gliEsitiSuperatiMentreIlLottoEFermoSiScartanoEIlLottoNonFallisce() = runBlocking<Unit> {
    // La foto che ricevera' la copia dell'editor: gia' letta in un giro prima.
    val baseRow = store.put(photo(9, taken = T0 - 120 * MINUTE, name = "BASE.jpg"))
    val sync = newSync()
    sync.syncNow(SyncReason.APP_START)
    assertThat(pass().run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)
    val base = mediaAt(baseRow)!!
    assertThat(meta(base).status).isEqualTo(WorkStatus.DONE)

    val editedRow = store.put(photo(1, taken = T0 + 90 * MINUTE, name = "MODIFICATA.jpg"))
    val copyRow = store.put(photo(2, taken = T0 + 60 * MINUTE, name = "COPIA.jpg"))
    val healthyRow = store.put(photo(3, taken = T0 + 30 * MINUTE, name = "SANA.jpg"))
    sync.syncNow(SyncReason.CONTENT_CHANGE)
    val modified = mediaAt(editedRow)!!
    val copy = mediaAt(copyRow)!!
    val healthy = mediaAt(healthyRow)!!
    val v1 = catalog.media(modified)!!.currentVersionId
    val copyVersion = catalog.media(copy)!!.currentVersionId
    extractor.names.clear()
    val doneBefore = stats.snapshot.value.metaDone
    extractor.byName = mapOf(
      "MODIFICATA.jpg" to read(MediaKind.MOTION_PHOTO, T0 + 90 * MINUTE),
      "COPIA.jpg" to read(MediaKind.MOTION_PHOTO, T0 + 60 * MINUTE),
      "SANA.jpg" to read(MediaKind.MOTION_PHOTO, T0 + 30 * MINUTE),
    )
    // La barriera: l'ultimo file del lotto (il piu' vecchio) si ferma dopo le letture degli altri due, prima del commit.
    val reached = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    extractor.onExtract = { name ->
      if (name == "SANA.jpg") {
        reached.complete(Unit)
        release.await()
      }
    }

    val run = async { pass().run(5.minutes, NoMetaPriority) }
    reached.await()
    assertThat(extractor.names).containsExactly("MODIFICATA.jpg", "COPIA.jpg", "SANA.jpg").inOrder()
    // (a) Un editor salva sopra MODIFICATA.jpg e la sincronizzazione registra la versione nuova.
    store.put(edited(editedRow))
    sync.syncNow(SyncReason.CONTENT_CHANGE)
    val v2 = catalog.media(modified)!!.currentVersionId
    assertThat(v2).isNotEqualTo(v1)
    assertThat(meta(modified).status).isEqualTo(WorkStatus.PENDING)
    assertThat(meta(modified).versionId).isEqualTo(v2)
    // (b) COPIA.jpg era la copia salvata da un editor di BASE.jpg: diventa una sua versione e il suo media se ne va.
    assertThat(catalog.linkCopyAsVersion(into = base, copy = copy, parent = catalog.media(base)!!.currentVersionId)).isEqualTo(copyVersion)
    assertThat(db.mediaDao().get(copy.value)).isNull()
    release.complete(Unit)

    assertThat(run.await()).isEqualTo(RunResult.Done)

    // (a) V2 resta da leggere: lo stato non e' diventato DONE(V1) e il tipo non viene dai byte di V1.
    val editedMeta = meta(modified)
    assertThat(editedMeta.status).isEqualTo(WorkStatus.PENDING)
    assertThat(editedMeta.versionId).isEqualTo(v2)
    assertThat(db.mediaDao().get(modified.value)!!.kind).isEqualTo(MediaKind.PHOTO.code)
    // (b) Il lotto non e' fallito per il media sparito (la sua riga della fase avrebbe violato la chiave esterna differita: giro in errore). Nel
    // lotto dopo dello stesso giro META ha letto da capo BASE.jpg, che ora ha come corrente la versione della copia (COPIA.jpg di nuovo).
    assertThat(extractor.names).containsExactly("MODIFICATA.jpg", "COPIA.jpg", "SANA.jpg", "COPIA.jpg").inOrder()
    assertThat(meta(base).status).isEqualTo(WorkStatus.DONE)
    assertThat(meta(base).versionId).isEqualTo(copyVersion)
    // L'elemento sano del primo lotto e' fatto, con metadati e tipo. I contatori contano solo gli esiti scritti: SANA.jpg e la rilettura di
    // BASE.jpg, non i due scartati.
    assertThat(meta(healthy).status).isEqualTo(WorkStatus.DONE)
    assertThat(db.mediaDao().get(healthy.value)!!.kind).isEqualTo(MediaKind.MOTION_PHOTO.code)
    assertThat(db.versionDao().metadata(catalog.media(healthy)!!.currentVersionId.value)!!.takenAtUtc).isEqualTo(T0 + 30 * MINUTE)
    assertThat(stats.snapshot.value.metaDone - doneBefore).isEqualTo(2L)

    // Al giro dopo META legge la versione nuova di MODIFICATA.jpg: niente resta indietro.
    extractor.onExtract = null
    extractor.names.clear()
    assertThat(pass().run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)
    assertThat(extractor.names).containsExactly("MODIFICATA.jpg")
    assertThat(meta(modified).status).isEqualTo(WorkStatus.DONE)
    assertThat(meta(modified).versionId).isEqualTo(v2)
    assertThat(db.mediaDao().get(modified.value)!!.kind).isEqualTo(MediaKind.MOTION_PHOTO.code)
  }

  @Test
  fun b5_dueIdUnitiNelloStessoLottoSiEstraggonoEContanoUnaVoltaSola() = runBlocking<Unit> {
    val rowA = store.put(photo(1, taken = T0 + 60 * MINUTE, name = "A.jpg"))
    val rowB = store.put(photo(2, taken = T0 + 30 * MINUTE, name = "B.jpg"))
    newSync().syncNow(SyncReason.APP_START)
    val a = mediaAt(rowA)!!
    val b = mediaAt(rowB)!!
    val fullHash = dev.pampa.mycloudgallery.core.model.Sha256("a".repeat(64))
    catalog.recordFullHash(a, catalog.media(a)!!.currentVersionId, fullHash)
    catalog.recordFullHash(b, catalog.media(b)!!.currentVersionId, fullHash)
    var survivor: MediaId? = null
    // L'unione avviene esattamente fra la selezione del lotto (`nextBatch` -> `pendingMeta` che restituisce entrambi) e la
    // preparazione (`processBatch` -> `catalog.mediaOf(ids)` che risolve l'alias sullo stesso sopravvissuto).
    val mergeBetweenSelectAndPrepare = object : dev.pampa.mycloudgallery.core.mediastore.sync.PhoneCatalogReads by reads {
      override suspend fun pendingMeta(limit: Int): List<MediaId> {
        val selected = reads.pendingMeta(limit)
        if (survivor == null && a in selected && b in selected) {
          val outcome = catalog.merge(a, b)
          survivor = (outcome as dev.pampa.mycloudgallery.core.database.MediaCatalog.MergeOutcome.Merged).survivor
        }
        return selected
      }
    }
    extractor.names.clear()
    val doneBefore = stats.snapshot.value.metaDone
    assertThat(pass(readsOverride = mergeBetweenSelectAndPrepare).run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Done)
    assertThat(survivor).isNotNull()
    // Estratto e contato una volta sola, mai doppio per l'alias arrivato nello stesso lotto di `processBatch`.
    assertThat(extractor.names).hasSize(1)
    assertThat(stats.snapshot.value.metaDone - doneBefore).isEqualTo(1L)
    assertThat(meta(survivor!!).status).isEqualTo(WorkStatus.DONE)
  }

  @Test
  fun senzaAccessoMetaEInPausa() = runBlocking<Unit> {
    setAccess(MediaAccess.NONE)
    assertThat(pass().run(5.minutes, NoMetaPriority)).isEqualTo(RunResult.Paused(PauseReason.NO_PERMISSION))
  }

  private companion object {
    fun read(kind: MediaKind, taken: Long) = Extraction.Read(
      metadata = MediaMetadata(
        mimeType = if (kind == MediaKind.VIDEO) "video/mp4" else "image/jpeg",
        width = 4_000,
        height = 3_000,
        captureTime = CaptureTime(taken, 120, CaptureTimeConfidence.EXACT, CaptureTimeSource.EXIF_WITH_OFFSET),
      ),
      kind = kind,
    )
  }
}
