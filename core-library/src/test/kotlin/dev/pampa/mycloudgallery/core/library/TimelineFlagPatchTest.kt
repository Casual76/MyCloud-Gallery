package dev.pampa.mycloudgallery.core.library

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.library.contract.LibraryFilter
import dev.pampa.mycloudgallery.core.library.data.CatalogTimelineRepository
import dev.pampa.mycloudgallery.core.library.data.TimelineFlagPatch
import dev.pampa.mycloudgallery.core.library.data.TimelineFlagsOnly
import dev.pampa.mycloudgallery.core.library.index.ColumnarTimelineSnapshot
import dev.pampa.mycloudgallery.core.library.index.FilteredTimelineView
import dev.pampa.mycloudgallery.core.library.index.TimelinePatcher
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

/**
 * Cantiere 5B (audit 4): l'aggiornamento **solo flag** della timeline. Un cambiamento che tocca solo i flag (il segno "al sicuro" del backup,
 * un preferito, la presenza sul NAS) da' un indice che condivide tutte le colonne di prima e ricopia solo quella dei flag, uguale colonna
 * per colonna a cio' che danno la patch completa e la ricostruzione; qualunque altra differenza ripassa dal percorso normale. Il ciclo del
 * repository non eredita gli elementi di thread dello scope (la priorita' del lavoro di fondo, `YieldToApp`).
 */
class TimelineFlagPatchTest {

  private fun model(n: Int, seed: Int = 7): ModelSource {
    val r = Random(seed)
    return ModelSource().apply {
      repeat(n) { k ->
        val id = UUID(r.nextLong(), r.nextLong()).toString()
        media[id] = ModelSource.Media(
          indexRow(
            id, sortTime = 1_700_000_000_000L - k * 60_000L, localDay = 20231114 - k / 100,
            kind = if (k % 7 == 0) "video" else "photo", duration = if (k % 7 == 0) 1_000L else null,
            thumb = byteArrayOf(k.toByte(), (k shr 8).toByte(), 3, 4, 5),
          ),
          ref = MediaRef.Phone("external_primary", 1L + k, "image/jpeg"),
        )
      }
    }
  }

  /** Il cambiamento come lo vede il repository: le righe rilette e i loro riferimenti, poi il fast-path. */
  private fun flagPatch(source: ModelSource, current: ColumnarTimelineSnapshot, ids: Collection<String>): ColumnarTimelineSnapshot? = runBlocking {
    val mediaIds = ids.map { MediaId(it) }
    val rows = source.indexRows(mediaIds)
    TimelineFlagPatch.apply(current, mediaIds, rows, source.phoneRefs(mediaIds), source.nasRefs(mediaIds), source.seq)
  }

  private fun fullPatch(source: ModelSource, current: ColumnarTimelineSnapshot, ids: Collection<String>): ColumnarTimelineSnapshot = runBlocking {
    val mediaIds = ids.map { MediaId(it) }
    val rows = source.indexRows(mediaIds)
    TimelinePatcher.patch(current, mediaIds, rows, source.phoneRefs(mediaIds), null, source.seq, source.nasRefs(mediaIds)).snapshot
  }

  private fun ModelSource.setFlags(id: String, flags: Int) {
    val m = media.getValue(id)
    m.row = m.row.copy(cellFlags = flags)
  }

  @Test
  fun soloIFlag_condivideTutteLeColonne_ricopiaSoloIFlag_eDaLoStessoIndiceDellaPatchCompleta() {
    val source = model(500)
    val current = source.expected()
    val flagsBefore = current.flags.copyOf()
    val ids = source.media.keys.drop(10).take(40)
    ids.forEachIndexed { k, id -> source.setFlags(id, CellFlags.SAFE or CellFlags.ON_NAS or (if (k % 2 == 0) CellFlags.FAVORITE else 0)) }
    source.commit(ids, structural = false)

    val next = flagPatch(source, current, ids)!!

    assertThat(next.seq).isEqualTo(source.seq)
    assertThat(next.flags).isNotSameInstanceAs(current.flags)
    // L'indice di prima e' immutabile: i suoi flag non si toccano.
    assertThat(current.flags).isEqualTo(flagsBefore)
    for ((name, a, b) in listOf(
      Triple("idMsb", next.idMsb, current.idMsb), Triple("idLsb", next.idLsb, current.idLsb),
      Triple("sortTime", next.sortTime, current.sortTime), Triple("localDay", next.localDay, current.localDay),
      Triple("kind", next.kind, current.kind), Triple("source", next.source, current.source), Triple("aspect", next.aspect, current.aspect),
      Triple("duration", next.duration, current.duration), Triple("place", next.place, current.place),
      Triple("groupSize", next.groupSize, current.groupSize), Triple("thumbOffsets", next.thumbOffsets, current.thumbOffsets),
      Triple("thumbBytes", next.thumbBytes, current.thumbBytes), Triple("refId", next.refId, current.refId),
      Triple("refVolume", next.refVolume, current.refVolume), Triple("refMime", next.refMime, current.refMime),
      Triple("contentKey", next.contentKey, current.contentKey), Triple("volumes", next.volumes, current.volumes),
      Triple("groupIndex", next.groupIndex, current.groupIndex),
    )) {
      assertWithMessage(name).that(a).isSameInstanceAs(b)
    }
    for (id in ids) assertThat(CellFlags.has(next.flagsAt(next.indexOf(MediaId(id))), CellFlags.SAFE)).isTrue()
    // Colonna per colonna: lo stesso indice della patch completa e della ricostruzione.
    assertSameIndex(next, fullPatch(source, current, ids))
    assertSameIndex(next, source.expected())
    assertThat(next.countFlag(CellFlags.FAVORITE)).isEqualTo(20)
  }

  @Test
  fun unCambiamentoSenzaFlagDiversi_condivideAncheIFlag() {
    val source = model(50)
    val current = source.expected()
    val ids = source.media.keys.take(3)
    source.commit(ids, structural = false)
    val next = flagPatch(source, current, ids)!!
    assertThat(next.flags).isSameInstanceAs(current.flags)
    assertThat(next.seq).isEqualTo(source.seq)
  }

  @Test
  fun qualunqueAltraDifferenza_ripassaDalPercorsoNormale() {
    // Proporzione, istante (cambia l'ordine), giorno, segnaposto, durata, luogo, riferimento ai byte.
    val changes: List<Pair<String, (ModelSource, String) -> Unit>> = listOf(
      "proporzione" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(aspectMilli = 1_777) } },
      "istante" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(sortTime = 1_800_000_000_000L) } },
      "giorno" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(localDay = 20250101) } },
      "segnaposto" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(thumbHash = byteArrayOf(9, 9, 9)) } },
      "durata" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(durationMs = 42L) } },
      "luogo" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(placeId = 17) } },
      "riferimento" to { s, id -> s.media.getValue(id).ref = MediaRef.Phone("external_primary", 99_999L, "image/jpeg") },
    )
    for ((what, change) in changes) {
      val source = model(100)
      val current = source.expected()
      val id = source.media.keys.drop(5).first()
      source.setFlags(id, CellFlags.SAFE)
      change(source, id)
      source.commit(listOf(id), structural = false)
      assertWithMessage(what).that(flagPatch(source, current, listOf(id))).isNull()
    }
  }

  @Test
  fun unElementoCheEsceOEntra_oUnGruppo_nonESoloFlag() {
    // Esce (nascosto): l'id annunciato non ha piu' la sua riga.
    run {
      val source = model(60)
      val current = source.expected()
      val id = source.media.keys.first()
      source.media.getValue(id).hidden = true
      source.commit(listOf(id), structural = true)
      assertThat(flagPatch(source, current, listOf(id))).isNull()
    }
    // Entra: la riga non e' nell'indice di prima.
    run {
      val source = model(60)
      val current = source.expected()
      val id = UUID(1, 2).toString()
      source.media[id] = ModelSource.Media(indexRow(id, sortTime = 1_650_000_000_000L))
      source.commit(listOf(id), structural = true)
      assertThat(flagPatch(source, current, listOf(id))).isNull()
    }
    // Un gruppo: la riga ha un gruppo (i numeri sono da ricalcolare).
    run {
      val source = model(60)
      val group = UUID(5, 5).toString()
      val (a, b) = source.media.keys.take(2)
      source.media.getValue(a).group = group
      source.media.getValue(b).group = group
      source.commit(listOf(a, b), structural = true)
      val current = source.expected()
      source.setFlags(a, CellFlags.SAFE)
      source.commit(listOf(a), structural = false)
      val announced = source.indexed().filter { it.groupId == group }.map { it.mediaId }
      assertThat(flagPatch(source, current, announced)).isNull()
    }
  }

  // --- Le viste e i layout -----------------------------------------------------------------------------------------------

  @Test
  fun sameLayout_veroPerUnaVistaCheCambiaSoloIFlag_falsoSeCambiaLaMappaOAltro() {
    val source = model(300)
    val current = source.expected()
    val ids = source.media.keys.drop(20).take(5)
    ids.forEach { source.setFlags(it, CellFlags.FAVORITE) }
    source.commit(ids, structural = false)
    val next = flagPatch(source, current, ids)!!

    // Tutte le celle: O(1), stesso layout.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(next, LibraryFilter.ALL))).isTrue()
    // I video: il filtro non guarda i flag, la mappa e' la stessa.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.VIDEOS), FilteredTimelineView(next, LibraryFilter.VIDEOS))).isTrue()
    // I preferiti: cinque celle in piu', la mappa cambia.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.FAVORITES), FilteredTimelineView(next, LibraryFilter.FAVORITES))).isFalse()
    // Filtri diversi.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(next, LibraryFilter.VIDEOS))).isFalse()
    // Wave A3 (P1-5): una patch completa o una ricostruzione (colonne nuove con la stessa geometria) tengono il layout.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(fullPatch(source, current, ids), LibraryFilter.ALL)))
      .isTrue()
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(source.expected(), LibraryFilter.ALL))).isTrue()
    // Ma la mappa dei preferiti cambia comunque.
    assertThat(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.FAVORITES), FilteredTimelineView(source.expected(), LibraryFilter.FAVORITES)))
      .isFalse()
  }

  /**
   * Wave A3 (P1-5): un indice ricostruito per un ThumbHash arrivato (META) o un riferimento cambiato tiene i layout; un cambiamento di cio' che
   * il motore dei layout legge (quali media e quanti, giorni, proporzioni, luoghi delle intestazioni, gruppi) li rifa'.
   */
  @Test
  fun sameLayout_veroSeCambianoSoloSegnapostiORiferimenti_falsoSeCambiaLaGeometria() {
    val keeps: List<Pair<String, (ModelSource, String) -> Unit>> = listOf(
      "segnaposto" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(thumbHash = byteArrayOf(9, 9, 9)) } },
      "segnaposto tolto" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(thumbHash = null) } },
      "riferimento" to { s, id -> s.media.getValue(id).ref = MediaRef.Phone("external_primary", 99_999L, "image/png") },
      "riferimento tolto" to { s, id -> s.media.getValue(id).ref = null },
      "durata" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(durationMs = 42L) } },
    )
    for ((what, change) in keeps) {
      val source = model(120)
      val current = source.expected()
      val id = source.media.keys.drop(7).first()
      change(source, id)
      source.commit(listOf(id), structural = false)
      val rebuilt = source.expected()
      // La ricostruzione ha colonne nuove: vale il confronto della geometria, non l'identita' degli array.
      assertWithMessage(what).that(TimelineFlagsOnly.sharesAllButFlags(current, rebuilt)).isFalse()
      for (next in listOf(fullPatch(source, current, listOf(id)), rebuilt)) {
        assertWithMessage(what).that(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(next, LibraryFilter.ALL)))
          .isTrue()
        assertWithMessage(what)
          .that(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.VIDEOS), FilteredTimelineView(next, LibraryFilter.VIDEOS)))
          .isTrue()
      }
    }
    val redoes: List<Pair<String, (ModelSource, String) -> Unit>> = listOf(
      "proporzione" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(aspectMilli = 1_777) } },
      "giorno" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(localDay = 20250101) } },
      "istante (ordine)" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(sortTime = 1_800_000_000_000L) } },
      "luogo" to { s, id -> s.media.getValue(id).let { it.row = it.row.copy(placeId = 17) } },
      "nascosto (quanti)" to { s, id -> s.media.getValue(id).hidden = true },
      "nuovo (quanti)" to { s, _ -> UUID(3, 4).toString().let { n -> s.media[n] = ModelSource.Media(indexRow(n, sortTime = 1_650_000_000_000L)) } },
      "gruppo" to { s, id ->
        val other = s.media.keys.first { it != id }
        s.media.getValue(id).group = UUID(8, 8).toString()
        s.media.getValue(other).group = UUID(8, 8).toString()
      },
    )
    for ((what, change) in redoes) {
      val source = model(120)
      val current = source.expected()
      val id = source.media.keys.drop(7).first()
      change(source, id)
      source.commit(listOf(id), structural = true)
      assertWithMessage(what)
        .that(TimelineFlagsOnly.sameLayout(FilteredTimelineView(current, LibraryFilter.ALL), FilteredTimelineView(source.expected(), LibraryFilter.ALL)))
        .isFalse()
    }
  }

  // --- Il repository ------------------------------------------------------------------------------------------------------

  @Test
  fun ilRepository_usaIlFastPathPerIFlagEIlPercorsoNormalePerIlResto() = runBlocking<Unit> {
    val source = model(400)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repo = CatalogTimelineRepository(source, null, scope)
      repo.start()
      val all = repo.view(LibraryFilter.ALL)
      val before = repo.snapshot.value as ColumnarTimelineSnapshot
      val viewBefore = all.value

      // Il backup mette al sicuro tre file: solo flag.
      val safe = source.media.keys.take(3)
      safe.forEach { source.setFlags(it, CellFlags.SAFE or CellFlags.ON_NAS) }
      source.commit(safe, structural = false)
      // La vista si aggiorna subito dopo l'indice: si aspetta lei.
      val viewAfter = withTimeout(10_000) { all.first { it.snapshot.seq >= source.seq } }
      val after = repo.snapshot.value as ColumnarTimelineSnapshot
      assertThat(repo.flagPatches).isEqualTo(1)
      assertThat(after.idMsb).isSameInstanceAs(before.idMsb)
      assertThat(after.sortTime).isSameInstanceAs(before.sortTime)
      assertSameIndex(after, source.expected())
      assertThat(TimelineFlagsOnly.sameLayout(viewBefore, viewAfter)).isTrue()

      // Una proporzione cambiata: il percorso normale.
      val m = source.media.keys.drop(50).first()
      source.media.getValue(m).let { it.row = it.row.copy(aspectMilli = 1_500) }
      source.commit(listOf(m), structural = false)
      withTimeout(10_000) { repo.awaitSeq(source.seq) }
      assertThat(repo.flagPatches).isEqualTo(1)
      assertThat((repo.snapshot.value as ColumnarTimelineSnapshot).idMsb).isNotSameInstanceAs(before.idMsb)
      assertSameIndex(repo.snapshot.value!!, source.expected())
    } finally {
      scope.cancel()
    }
  }

  /** Un elemento di thread che conta le riprese su cui agisce (come `YieldToApp`, che abbassa la priorita' del thread). */
  private class CountingThreadElement : ThreadContextElement<Unit>, AbstractCoroutineContextElement(Key) {
    val updates = AtomicInteger()

    override fun updateThreadContext(context: CoroutineContext) {
      updates.incrementAndGet()
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: Unit) = Unit

    companion object Key : CoroutineContext.Key<CountingThreadElement>
  }

  @Test
  fun ilCicloDellIndiceNonEreditaGliElementiDiThreadDelloScope() = runBlocking<Unit> {
    val element = CountingThreadElement()
    val job = SupervisorJob()
    val handler = CoroutineExceptionHandler { _, _ -> }
    val scope = CoroutineScope(job + Dispatchers.Default + element + CoroutineName("galleria") + handler)
    try {
      // L'elemento finto funziona: una coroutine dello scope lo applica.
      scope.launch { }.join()
      assertThat(element.updates.get()).isGreaterThan(0)
      element.updates.set(0)

      val source = model(200)
      val repo = CatalogTimelineRepository(source, null, scope)
      assertThat(repo.loopContext[CountingThreadElement]).isNull()
      assertThat(repo.loopContext[Job]).isSameInstanceAs(job)
      assertThat(repo.loopContext[CoroutineName]).isEqualTo(CoroutineName("galleria"))
      assertThat(repo.loopContext[CoroutineExceptionHandler]).isSameInstanceAs(handler)

      repo.start()
      val ids = source.media.keys.take(4)
      ids.forEach { source.setFlags(it, CellFlags.SAFE) }
      source.commit(ids, structural = false)
      withTimeout(10_000) { repo.awaitSeq(source.seq) }
      assertThat(repo.flagPatches).isEqualTo(1)
      // Avvio, lettura dei cambiamenti e patch: nessuna ripresa del ciclo e' passata dall'elemento.
      assertThat(element.updates.get()).isEqualTo(0)
      // Il ciclo e' figlio dello scope: si ferma con lui.
      assertThat(job.children.count()).isGreaterThan(0)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun withoutThreadElements_togliSoloGliElementiDiThread() {
    val element = CountingThreadElement()
    val job = Job()
    val context = job + Dispatchers.IO + element + CoroutineName("x")
    val stripped = CatalogTimelineRepository.withoutThreadElements(context)
    assertThat(stripped[CountingThreadElement]).isNull()
    assertThat(stripped[Job]).isSameInstanceAs(job)
    assertThat(stripped[CoroutineName]).isEqualTo(CoroutineName("x"))
    assertThat(stripped[kotlin.coroutines.ContinuationInterceptor]).isSameInstanceAs(Dispatchers.IO)
  }
}
