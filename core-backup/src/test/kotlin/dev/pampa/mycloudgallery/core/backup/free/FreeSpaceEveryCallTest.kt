package dev.pampa.mycloudgallery.core.backup.free

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.free.testing.InMemoryFreeSpaceCatalog
import dev.pampa.mycloudgallery.core.backup.testing.BackupDeath
import dev.pampa.mycloudgallery.core.backup.testing.ProcessDeath
import dev.pampa.mycloudgallery.core.model.LocationId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.nas.testing.FaultPhase
import dev.pampa.mycloudgallery.core.nas.testing.FaultPlan
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.nas.testing.SimFault
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * P9, §4.3 ("ogni passo in piu' tappe ha il test 'guasto a ogni chiamata' piu' la morte del processo a ogni scrittura del diario") e
 * invariante 14 del §5.4, per "Libera spazio" sul NAS finto e sul telefono finto:
 * - un guasto (`FaultPlan`, connessione che cade) **prima e dopo** che il NAS abbia risposto a **ogni** chiamata del giro (riletture, timbri);
 * - la **morte del processo** prima e dopo **ogni** scrittura del diario di "Libera spazio" e del catalogo, anche fra il dialogo di sistema e
 *   la registrazione della risposta; e dopo, la ripresa nello stesso avvio, oppure dopo un riavvio del telefono.
 * Il caso: tre media al sicuro (un video), uno con due versioni, uno con la sola copia comune (guardiano) e uno con la copia privata
 * **rovinata conservando il timbro** (solo la rilettura lo vede). Dopo ogni interruzione: (a) ogni lotto che esce, anche dalla ripresa a
 * meta', contiene solo righe con le copie integre adesso (verita' del NAS finto); (b) nessuna riga tolta dal telefono perde la traccia nel
 * diario, nessuna riga e' data per liberata senza esserlo; (c) alla fine tutto cio' che e' al sicuro e' liberato, quella rovinata no.
 *
 * Correzioni 5B ("Libera spazio", 20/10): (d) LS-13, un media diventa al sicuro **dopo** il foglio (il primo backup lavora): non entra mai nel
 * giro confermato (ogni lotto contiene solo righe del piano che l'utente ha visto) e si libera con il giro dopo; (e) LS-2, la ripresa passa da
 * `active()`, il giro rimasto aperto come lo ritrovano la pagina e il lavoro avviato dall'utente dopo la morte del processo.
 *
 * Cantiere 4 (decisione A2): tutto vale in **due modi**. Il giro normale ([Mode.TRASH], cestino di Android) si fida della verifica del backup con il
 * timbro invariato: la copia rovinata e' quella che il PC ha riscritto (timbro nuovo), che la verifica leggera vede e rilegge. "Libera subito"
 * ([Mode.NOW]) rilegge ogni copia per intero: la copia rovinata conserva dimensione, data e `fileId`. Nessun limite di 6 ore: dopo un riavvio il
 * giro riprende.
 */
class FreeSpaceEveryCallTest {

  /** A2: il giro normale (cestino di Android, verifica leggera) o "Libera subito" (definitivo, rilettura completa). */
  private enum class Mode { TRASH, NOW }

  private class Case(val freeable: List<FreeSpaceBench.Made>, val tampered: FreeSpaceBench.Made)

  private class Stats(var rounds: Int = 0, var interruptions: Int = 0, var batches: Int = 0)

  private suspend fun setup(b: FreeSpaceBench, mode: Mode): Case {
    val good = listOf(b.safe(), b.safe(), b.safe(kind = MediaKind.VIDEO, size = 9_000), b.edited(), b.safe(privateCopy = false, commonCopy = true))
    val tampered = b.safe()
    val path = tampered.privatePaths.getValue(tampered.current)
    if (mode == Mode.NOW) {
      // Un byte cambiato sul posto conservando dimensione, data e fileId: il timbro non lo vede, la rilettura completa si'.
      val stamp = (b.nas.reader.stat(FreeSpaceBench.PRIVATE, FreeSpaceBench.pathOf(path), Purpose.BACKGROUND) as NasResult.Ok).value!!
      val bytes = b.nas.bytes(FreeSpaceBench.PRIVATE, path)!!.also { it[7] = (it[7] + 1).toByte() }
      b.nas.modify(FreeSpaceBench.PRIVATE, path, NasContent.of(bytes), modifiedAt = stamp.modifiedAt)
    } else {
      // A2: il PC riscrive un byte (timbro nuovo): la verifica leggera vede il timbro cambiato e rilegge per intero.
      b.corruptOnNas(FreeSpaceBench.PRIVATE, path)
    }
    return Case(good, tampered)
  }

  /**
   * Un "processo": piano, conferma, verifica a tappe, lotti fino in fondo; ogni lotto controllato quando esce. [afterConfirm] succede fra il
   * tocco e la verifica (LS-13: un media che diventa al sicuro mentre il foglio e' aperto).
   */
  private suspend fun flow(
    b: FreeSpaceBench,
    space: SafeFreeSpace,
    stats: Stats,
    mode: Mode,
    budget: Duration = 1.hours,
    afterConfirm: (suspend () -> Unit)? = null,
  ) {
    val plan = space.plan(dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter(), permanent = mode == Mode.NOW)
    val confirmation = dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations.confirm(plan, b.clock.monotonicMs())
    b.confirmedPhones[plan.hash] = plan.items.mapTo(HashSet()) { it.phone }
    afterConfirm?.invoke()
    batches(b, space, space.verify(plan, confirmation, budget), stats, budget)
  }

  private suspend fun batches(b: FreeSpaceBench, space: SafeFreeSpace, start: FreeSpaceRun, stats: Stats, budget: Duration = 1.hours) {
    var run = start
    var stages = 0
    while (run.isActive && run.state != FreeSpaceRunState.READY && stages++ < 10) run = space.resume(run, budget)
    while (true) {
      val batch = space.nextBatch(run) ?: return
      stats.batches++
      assertWithMessage("lotto ${batch.index}: invariante 14").that(b.batchViolations(batch)).isEmpty()
      // LS-13: solo righe del piano che l'utente ha confermato per questo giro, mai una in piu'.
      val confirmed = b.confirmedPhones[run.planHash]
      assertWithMessage("lotto ${batch.index}: il piano confermato e' noto").that(confirmed).isNotNull()
      assertWithMessage("lotto ${batch.index}: solo righe confermate").that(confirmed!!).containsAtLeastElementsIn(batch.items.map { it.phone })
      run = space.recordOutcome(batch, b.dialog(batch))
    }
  }

  /** La ripresa dopo l'interruzione: un processo nuovo riprende il giro di prima (se c'e'), risolve gli esiti in dubbio e ne fa uno nuovo. */
  private suspend fun recover(b: FreeSpaceBench, stats: Stats, reboot: Boolean, mode: Mode) {
    if (reboot) {
      b.bootCount = b.bootCount!! + 1
      b.clock.monotonic = 2_000
    }
    b.restart()
    assertWithMessage("traccia a meta'").that(b.trackingViolations(settled = false)).isEmpty()
    // LS-2: il giro rimasto aperto si ritrova come lo ritrovano la pagina e il lavoro avviato dall'utente. A2: anche dopo un riavvio.
    val resumed = b.space.active()
    if (resumed != null) batches(b, b.space, resumed, stats)
    b.space.settle()
    flow(b, b.space, stats, mode)
  }

  /** LS-13: il media che diventa al sicuro mentre il foglio del primo "processo" e' aperto. */
  private class Late(var made: FreeSpaceBench.Made? = null) {
    val phoneId: Long get() = checkNotNull(made?.phoneId) { "Il media arrivato dopo il foglio non c'e'." }
  }

  private suspend fun finalChecks(b: FreeSpaceBench, case: Case, label: String, late: Late? = null) {
    assertWithMessage("$label: traccia").that(b.trackingViolations(settled = true)).isEmpty()
    assertWithMessage("$label: la copia rovinata non si libera").that(b.phone.ref(case.tampered.phoneId!!)).isNotNull()
    assertWithMessage("$label: il telefono ha ancora i suoi byte").that(b.phone.sha256(case.tampered.phoneId!!))
      .isEqualTo(Sha256.of(case.tampered.data.getValue(case.tampered.current)))
    val expected = case.freeable.map { it.phoneId } + listOfNotNull(late?.phoneId)
    assertWithMessage("$label: tutto il resto liberato").that(b.removed.map { it.mediaStoreId }).containsExactlyElementsIn(expected)
    val tamperedItems = b.diary.everything().map { it.second }.filter { it.mediaId == case.tampered.id }
    assertWithMessage("$label: mai consegnata ad Android").that(tamperedItems.filter { it.state.handedToAndroid }).isEmpty()
  }

  @Test
  fun unGuastoDelNasPrimaEDopoOgniChiamata() = runTest { faults(Mode.TRASH) }

  @Test
  fun unGuastoDelNasPrimaEDopoOgniChiamata_liberaSubito() = runTest { faults(Mode.NOW) }

  private suspend fun faults(mode: Mode) {
    val stats = Stats()
    val clean = FreeSpaceBench()
    val cleanCase = setup(clean, mode)
    val counter = FaultPlan()
    clean.nas.readFaults = counter
    val cleanLate = Late()
    flow(clean, clean.space, stats, mode, afterConfirm = { cleanLate.made = clean.safe() })
    clean.nas.readFaults = null
    // Il media arrivato dopo il foglio si libera con il giro dopo.
    flow(clean, clean.space, stats, mode)
    finalChecks(clean, cleanCase, "pulito", cleanLate)
    val total = counter.operations
    // A2: il giro normale chiede al NAS solo i timbri (in blocco per cartella) e rilegge poche copie: meno chiamate di "Libera subito".
    assertWithMessage("chiamate contate").that(total).isAtLeast(if (mode == Mode.NOW) 20 else 5)
    for (n in 1..total) {
      for (phase in FaultPhase.entries) {
        val b = FreeSpaceBench()
        val case = setup(b, mode)
        val fault = FaultPlan().at(n, phase, SimFault.DropConnection)
        b.nas.readFaults = fault
        val late = Late()
        flow(b, b.space, stats, mode, afterConfirm = { late.made = b.safe() })
        b.nas.readFaults = null
        val label = "${mode.name}: guasto alla chiamata $n/$total $phase"
        assertWithMessage("$label: il guasto e' scattato").that(fault.fired).hasSize(1)
        stats.interruptions++
        recover(b, stats, reboot = false, mode = mode)
        stats.rounds++
        finalChecks(b, case, label, late)
      }
    }
    assertThat(stats.interruptions).isEqualTo(2 * total)
    assertThat(stats.batches).isAtLeast(stats.rounds)
    println("Libera spazio (${mode.name}), guasti: $total chiamate, ${stats.interruptions} interruzioni, ${stats.rounds} riprese, ${stats.batches} lotti controllati")
  }

  @Test
  fun laMorteDelProcessoPrimaEDopoOgniScrittura_ripresaNelloStessoAvvio() = runTest { deaths(reboot = false, mode = Mode.TRASH) }

  @Test
  fun laMorteDelProcessoPrimaEDopoOgniScrittura_ripresaDopoUnRiavvio() = runTest { deaths(reboot = true, mode = Mode.TRASH) }

  @Test
  fun laMorteDelProcessoPrimaEDopoOgniScrittura_liberaSubito_ripresaNelloStessoAvvio() = runTest { deaths(reboot = false, mode = Mode.NOW) }

  @Test
  fun laMorteDelProcessoPrimaEDopoOgniScrittura_liberaSubito_ripresaDopoUnRiavvio() = runTest { deaths(reboot = true, mode = Mode.NOW) }

  private suspend fun deaths(reboot: Boolean, mode: Mode) {
    val stats = Stats()
    val clean = FreeSpaceBench()
    val cleanCase = setup(clean, mode)
    val counter = BackupDeath()
    val cleanLate = Late()
    flow(clean, dying(clean, counter), stats, mode, afterConfirm = { cleanLate.made = clean.safe() })
    flow(clean, clean.space, stats, mode)
    finalChecks(clean, cleanCase, "pulito", cleanLate)
    val total = counter.steps
    assertWithMessage("scritture contate").that(total).isAtLeast(10)
    for (n in 1..total) {
      for (after in listOf(false, true)) {
        val b = FreeSpaceBench()
        val case = setup(b, mode)
        val death = BackupDeath(n, after)
        val late = Late()
        try {
          flow(b, dying(b, death), stats, mode, afterConfirm = { late.made = b.safe() })
        } catch (_: ProcessDeath) {
          // il processo e' morto: si butta cio' che sta in memoria e si riparte dal diario
        }
        val label = "${mode.name}: morte alla scrittura $n/$total ${if (after) "dopo" else "prima"}${if (reboot) " e riavvio" else ""}"
        assertWithMessage("$label: la morte e' avvenuta").that(death.died).isTrue()
        stats.interruptions++
        recover(b, stats, reboot, mode)
        stats.rounds++
        finalChecks(b, case, label, late)
      }
    }
    assertThat(stats.interruptions).isEqualTo(2 * total)
    println("Libera spazio (${mode.name}), morti${if (reboot) " con riavvio" else ""}: $total scritture, ${stats.interruptions} interruzioni, ${stats.rounds} riprese, ${stats.batches} lotti controllati")
  }

  /** Un motore sopra un diario e un catalogo che "muoiono" alla scrittura scelta da [death]. */
  private fun dying(b: FreeSpaceBench, death: BackupDeath): SafeFreeSpace =
    b.engine(diary = DyingFreeSpaceDiary(b.diary, death), catalog = DyingFreeSpaceCatalog(b.catalog, death))

  @Test
  fun unDiarioCheNonConservaICampiFacoltativi_nelloStessoProcessoVaTutto() = runTest {
    // L'adattatore Room senza colonne nuove (P14): niente validita', niente riga del telefono, solo la copia della versione del telefono.
    // Nello stesso processo il motore ricorda per intero cio' che ha scritto.
    val b = FreeSpaceBench()
    val case = setup(b, Mode.TRASH)
    flow(b, b.engine(diary = LossyFreeSpaceDiary(b.diary)), Stats(), Mode.TRASH)
    finalChecks(b, case, "diario incompleto, stesso processo")
  }

  @Test
  fun unDiarioIncompleto_dopoLaMorteDelProcessoNienteVaAvanti_eLaTracciaResta() = runTest {
    val b = FreeSpaceBench()
    val case = setup(b, Mode.TRASH)
    val lossy = LossyFreeSpaceDiary(b.diary)
    val first = b.engine(diary = lossy)
    val plan = first.plan(dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter())
    val run = first.verify(plan, dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations.confirm(plan, b.clock.monotonicMs()), 1.hours)
    assertThat(run.state).isEqualTo(FreeSpaceRunState.READY)
    val batch = first.nextBatch(run)!!
    assertThat(b.batchViolations(batch)).isEmpty()
    // L'utente conferma nel dialogo di sistema; il processo muore prima della risposta.
    b.dialog(batch)
    val second = b.engine(diary = lossy)
    val resumed = second.resume(run, 1.hours)
    // Il diario non sa la riga del telefono: nessuna prova possibile, quindi "in dubbio", mai "liberato" ne' riproposto.
    assertThat(resumed.isActive).isFalse()
    assertThat(resumed.freedItems).isEqualTo(0)
    assertThat(second.nextBatch(resumed)).isNull()
    assertThat(b.diary.everything().map { it.second }.filter { it.state.handedToAndroid }.map { it.state }.toSet()).containsExactly(FreeItemState.IN_DOUBT)
    assertThat(b.trackingViolations(settled = true)).isEmpty()
    finalChecks(b, case, "diario incompleto dopo la morte")
  }

  @Test
  fun unDiarioIncompleto_unGiroAMetaNonRiprendeDopoLaMorteDelProcesso() = runTest {
    val b = FreeSpaceBench()
    setup(b, Mode.TRASH)
    val lossy = LossyFreeSpaceDiary(b.diary)
    val first = b.engine(diary = lossy)
    val plan = first.plan(dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter())
    val run = first.verify(plan, dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations.confirm(plan, b.clock.monotonicMs()), Duration.ZERO)
    assertThat(run.isActive).isTrue()
    // Stesso avvio: ma la riga del telefono dei suoi elementi non e' nel diario, quindi nessuno potrebbe passare il controllo finale e il giro si
    // chiude (si rifa' dal piano, istantaneo).
    val resumed = b.engine(diary = lossy).resume(run, 1.hours)
    assertThat(resumed.state).isEqualTo(FreeSpaceRunState.EXPIRED)
    assertThat(b.removed).isEmpty()
  }
}

/** Il diario che muore: le scritture contano come passi (le letture no). */
internal class DyingFreeSpaceDiary(private val inner: FreeSpaceDiary, private val death: BackupDeath) : FreeSpaceDiary by inner {
  override suspend fun create(run: NewFreeRun, items: List<FreeItemRecord>): FreeRunRecord = death.around { inner.create(run, items) }

  override suspend fun update(run: FreeRunRecord, items: List<FreeItemRecord>) = death.around { inner.update(run, items) }
}

/** Il catalogo che muore: le sue scritture (la verifica, le copie liberate) contano come passi. */
internal class DyingFreeSpaceCatalog(private val inner: InMemoryFreeSpaceCatalog, private val death: BackupDeath) : FreeSpaceCatalog by inner {
  override suspend fun markVerified(location: LocationId, readBack: Sha256, atMillis: Long): Boolean =
    death.around { inner.markVerified(location, readBack, atMillis) }

  override suspend fun freedFromPhone(locations: List<LocationId>) = death.around { inner.freedFromPhone(locations) }
}

/**
 * Un diario che conserva solo cio' che le colonne v4 di `free_space_run`/`free_space_item` sanno tenere (come un adattatore Room senza
 * migrazione): niente validita', niente riga del telefono ne' timbro, solo la prima copia verificata. Il motore deve fallire chiuso.
 */
internal class LossyFreeSpaceDiary(private val inner: FreeSpaceDiary) : FreeSpaceDiary by inner {
  override suspend fun run(id: dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunId): FreeRunRecord? = inner.run(id)?.copy(validity = null, blocked = null)

  override suspend fun runs(): List<FreeRunRecord> = inner.runs().map { it.copy(validity = null, blocked = null) }

  override suspend fun items(id: dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunId): List<FreeItemRecord> =
    inner.items(id).map { it.copy(phone = null, phoneStamp = null, mime = null, checks = it.checks?.take(1)) }

  override suspend fun create(run: NewFreeRun, items: List<FreeItemRecord>): FreeRunRecord = inner.create(run, items).copy(validity = null, blocked = null)

  override suspend fun update(run: FreeRunRecord, items: List<FreeItemRecord>) {
    // Le colonne che non ci sono non si scrivono: cio' che si legge torna senza.
    val stored = inner.run(run.id)!!
    val old = inner.items(run.id).associateBy { it.index }
    inner.update(run.copy(validity = stored.validity), items.map { item ->
      val o = old.getValue(item.index)
      item.copy(phone = o.phone, phoneStamp = o.phoneStamp, mime = o.mime, checks = item.checks?.take(1))
    })
  }
}
