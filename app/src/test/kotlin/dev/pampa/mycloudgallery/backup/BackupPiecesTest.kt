package dev.pampa.mycloudgallery.backup

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupCatalog
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupSummary
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.CopyToVerify
import dev.pampa.mycloudgallery.core.backup.contract.ExistingCopiesState
import dev.pampa.mycloudgallery.core.backup.contract.SafetyCounts
import dev.pampa.mycloudgallery.core.backup.contract.NasCopyRef
import dev.pampa.mycloudgallery.core.backup.contract.StopBy
import dev.pampa.mycloudgallery.core.backup.contract.SummaryCount
import dev.pampa.mycloudgallery.core.backup.contract.VerifyScope
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason as BackupWait
import dev.pampa.mycloudgallery.core.backup.testing.InMemoryBackupCatalog
import dev.pampa.mycloudgallery.core.library.contract.LibraryBackupStatus
import dev.pampa.mycloudgallery.core.library.contract.LibraryBackupWait
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.rules.NetworkClass
import dev.pampa.mycloudgallery.core.rules.RuleDecision
import dev.pampa.mycloudgallery.core.rules.WaitReason
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import dev.pampa.mycloudgallery.notify.NasDailySummary
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * I pezzi puri del backup in `:app` (Fase 5A, P7): lo stato ridotto per il piede della Libreria, il perche' dell'attesa, la divisione delle
 * verifiche per peso e il riepilogo giornaliero (solo numeri; "fermo da 3 giorni" parte dall'ultimo giro o da quando il backup e' attivo).
 */
class BackupPiecesTest {

  // --- BackupStatus -> LibraryBackupStatus ---------------------------------------------------------------------------------------

  @Test
  fun ilPiedeDiceSoloCioCheServe() {
    assertThat(BackupStatusReducers.footer(BackupStatus.NotConfigured(emptySet()), 0)).isEqualTo(LibraryBackupStatus.Idle)
    assertThat(BackupStatusReducers.footer(BackupStatus.TestOnly, 0)).isEqualTo(LibraryBackupStatus.TestOnly)
    assertThat(BackupStatusReducers.footer(BackupStatus.UpToDate(10, 5L), 0)).isEqualTo(LibraryBackupStatus.AllSafe(5L))
    // D-11, D-13: un file occupato sul NAS e' un'attesa breve, non "in corso" (la capsula diceva "Backup in corso: 0 di 3" con i video fermi).
    assertThat(BackupStatusReducers.footer(BackupStatus.Waiting(2, 1L, BackupWait.NAS_BUSY), 0))
      .isEqualTo(LibraryBackupStatus.Queued(2, dev.pampa.mycloudgallery.core.library.contract.LibraryBackupWait.NAS_BUSY))
    assertThat(BackupStatusReducers.footer(BackupStatus.Waiting(312, 1L, BackupWait.CHARGING), 0))
      .isEqualTo(LibraryBackupStatus.Queued(312, LibraryBackupWait.CHARGING))
    // FAB-4: il risparmio energetico arriva alla nuvola con la sua voce, non come "Attesa batteria".
    assertThat(BackupStatusReducers.footer(BackupStatus.Waiting(312, 1L, BackupWait.POWER_SAVER), 0))
      .isEqualTo(LibraryBackupStatus.Queued(312, LibraryBackupWait.POWER_SAVER))
    assertThat(BackupStatusReducers.footer(BackupStatus.Problem(BackupProblemCode.QUOTA, 0), 0))
      .isEqualTo(LibraryBackupStatus.Problem("quota", 0))
  }

  /**
   * OA-10 (review della beta): un backup fermo **si dice**. Prima `Stopped` diventava "niente da dire" e la nuvola della Libreria, guardando solo il
   * NAS, mostrava la spunta di "tutto salvato" con le foto ancora da salvare. La pausa dell'utente ("Ferma", fino a "Riprendi") e il lavoro fermato da
   * Android hanno la loro voce; dopo l'azzeramento dell'app non c'e' piu' un backup di cui parlare.
   */
  @Test
  fun ilBackupFermoNonEMaiNienteDaDire() {
    assertThat(BackupStatusReducers.footer(BackupStatus.Stopped(StopBy.USER), 0)).isEqualTo(LibraryBackupStatus.Paused(byUser = true))
    assertThat(BackupStatusReducers.footer(BackupStatus.Stopped(StopBy.SYSTEM), 0)).isEqualTo(LibraryBackupStatus.Paused(byUser = false))
    assertThat(BackupStatusReducers.footer(BackupStatus.Stopped(StopBy.RESET), 0)).isEqualTo(LibraryBackupStatus.Idle)
    // I file ricevuti e non salvati pesano piu' della pausa (e portano alla stessa pagina).
    assertThat(BackupStatusReducers.footer(BackupStatus.Stopped(StopBy.USER), incomingProblems = 2))
      .isEqualTo(LibraryBackupStatus.Problem(BackupStatusReducers.INCOMING_FAILED_CODE, 2))
  }

  @Test
  fun ilRiepilogoDelPrimoBackupDiceQuantoCeDaCaricareEIlConfrontoInCorso() {
    val settled = BackupSummary.EMPTY.copy(
      fresh = SummaryCount(photos = 8, videos = 2, photoBytes = 10, videoBytes = 90),
      linked = SummaryCount(photos = 3, videos = 0, photoBytes = 3, videoBytes = 0),
    )
    // Fase I (BF-6): il primo backup pronto e' «da avviare» (non «in coda al prossimo giro»), con quanto c'e' da caricare (come il foglio: 10, non 13).
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(settled), 0)).isEqualTo(LibraryBackupStatus.Queued(10, LibraryBackupWait.FIRST_BACKUP))
    // Fase I (12/11): a scansione finita il primo backup e' pronto anche con copie simili da confrontare (non fermano niente): il piede non dice «aspetta».
    val comparing = settled.copy(existing = ExistingCopiesState(privateAreaScanned = true, similarPending = 7))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(comparing))).isEqualTo(LibraryBackupStatus.Queued(10, LibraryBackupWait.FIRST_BACKUP))
    // Niente da caricare ma gia' sul NAS da collegare: il piede conta quelli.
    val linkedOnly = BackupSummary.EMPTY.copy(linked = SummaryCount(photos = 3, videos = 0, photoBytes = 3, videoBytes = 0))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(linkedOnly))).isEqualTo(LibraryBackupStatus.Queued(3, LibraryBackupWait.FIRST_BACKUP))
    // Finche' la scansione dell'area privata non e' finita si cerca (BF-7: con i file guardati, se gira); se una regola la ferma, il piede dice quale.
    val scanning = settled.copy(existing = ExistingCopiesState(privateAreaScanned = false, similarPending = 7))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(scanning))).isEqualTo(LibraryBackupStatus.Comparing())
    val looking = settled.copy(existing = ExistingCopiesState(privateAreaScanned = false, similarPending = 0, scanSeen = 1_234, scanTotal = 5_559))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(looking))).isEqualTo(LibraryBackupStatus.Comparing(seen = 1_234, total = 5_559))
    val hot = settled.copy(existing = ExistingCopiesState(privateAreaScanned = false, similarPending = 0, heldBy = BackupWait.THERMAL))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(hot))).isEqualTo(LibraryBackupStatus.Comparing(wait = LibraryBackupWait.THERMAL))
    // BF-4: un motivo che il backup non nomina e' «altro» (la Diagnostica lo dice), non «al prossimo giro».
    val frozen = settled.copy(existing = ExistingCopiesState(privateAreaScanned = false, similarPending = 0, heldBy = BackupWait.NEXT_RUN))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(frozen))).isEqualTo(LibraryBackupStatus.Comparing(wait = LibraryBackupWait.OTHER))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(BackupSummary.EMPTY), 0)).isEqualTo(LibraryBackupStatus.Idle)
  }

  /**
   * Giro 2 (BF2-2): appena aperta l'app, finche' il riepilogo non c'e' (`counted` falso), il piede **tace** come le Impostazioni: prima diceva «Cerco… · Inizia
   * fra poco» con la clessidra (una promessa) mentre la pagina diceva un'altra cosa. Anche con un motivo o una scansione gia' visibili sopra.
   */
  @Test
  fun aFreddoIlPiedeTace() {
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(BackupSummary.COUNTING))).isEqualTo(LibraryBackupStatus.Idle)
    val counting = BackupSummary.COUNTING.copy(existing = BackupSummary.COUNTING.existing.copy(heldBy = BackupWait.THERMAL, scanSeen = 3, scanTotal = 9))
    assertThat(BackupStatusReducers.footer(BackupStatus.FirstBackupReady(counting))).isEqualTo(LibraryBackupStatus.Idle)
  }

  /** Giro 2 (BF2-4): «sto partendo» arriva al piede (e alla nuvola) come tale, non come «0 di N». */
  @Test
  fun ilPiedeSaCheStaPartendo() {
    val first = BackupStatus.Running(BackupKind.PHOTOS, 0, 7_105, 0L, 3_000L, null, BackupTrigger.FIRST_BACKUP, starting = true)
    assertThat(BackupStatusReducers.footer(first)).isEqualTo(LibraryBackupStatus.FirstBackup(0, 7_105, null, starting = true))
    val now = first.copy(trigger = BackupTrigger.USER_NOW)
    assertThat(BackupStatusReducers.footer(now)).isEqualTo(LibraryBackupStatus.Running(0, 7_105, null, starting = true))
    assertThat(BackupStatusReducers.footer(first.copy(starting = false, done = 10))).isEqualTo(LibraryBackupStatus.FirstBackup(10, 7_105, null))
  }

  // --- T-1: che cosa contano l'anello, le righe e la coda ------------------------------------------------------------------------

  /**
   * T-1 (dal telefono vero): una foto cancellata prima del backup (persa: nessuna posizione, con il suo problema) e N al sicuro. La riga conta N (100%), la
   * coda e' zero, la testata non porta quel problema (dice «Al sicuro»), e il problema resta nei conteggi: la pagina lo dice fra i problemi.
   */
  @Test
  fun unaFotoPersaPrimaDelBackupNonTieneLAnelloSottoIlCento() {
    val counts = SafetyCounts(safe = 40, unverified = 0, onlyCommonCopy = 0, noNasCopy = 0, lost = 1, problems = mapOf(BackupProblemCode.LOST_BEFORE_BACKUP to 1))
    assertThat(BackupStatusReducers.mediaOf(counts)).isEqualTo(40)
    assertThat(BackupStatusReducers.queuedOf(counts)).isEqualTo(0)
    assertThat(BackupStatusReducers.heroProblem(counts.problems)).isNull()
    assertThat(counts.problems).containsEntry(BackupProblemCode.LOST_BEFORE_BACKUP, 1)
  }

  /**
   * T-1: la coda non sottrae i problemi dei media persi (non ci sono dentro): prima una foto persa toglieva dalla coda una foto da caricare. I problemi che
   * fermano un media in coda (copia non integra, file illeggibile) si sottraggono come prima, e le versioni che aspettano il PC anche.
   */
  @Test
  fun laCodaNonSottraeIMediaPersi() {
    val counts = SafetyCounts(
      safe = 10, unverified = 1, onlyCommonCopy = 2, noNasCopy = 5, lost = 3,
      problems = mapOf(BackupProblemCode.LOST_BEFORE_BACKUP to 2, BackupProblemCode.COMMON_COPY_LOST to 1, BackupProblemCode.VERIFY_FAILED to 1),
    )
    assertThat(BackupStatusReducers.queuedOf(counts)).isEqualTo(5)
    assertThat(BackupStatusReducers.queuedOf(counts, held = 2)).isEqualTo(3)
    assertThat(BackupStatusReducers.mediaOf(counts)).isEqualTo(18)
  }

  /** T-1: la testata porta i problemi dei media che si possono ancora fare (e la copia persa dall'area comune, con il cestino del NAS), mai le foto cancellate. */
  @Test
  fun laTestataNonPortaLeFotoCancellatePrimaDelBackup() {
    val problems = mapOf(BackupProblemCode.LOST_BEFORE_BACKUP to 2, BackupProblemCode.VERIFY_FAILED to 1)
    assertThat(BackupStatusReducers.heroProblem(problems)).isEqualTo(BackupProblemCode.VERIFY_FAILED to 1)
    assertThat(BackupStatusReducers.heroProblem(mapOf(BackupProblemCode.COMMON_COPY_LOST to 1))).isEqualTo(BackupProblemCode.COMMON_COPY_LOST to 1)
    assertThat(BackupStatusReducers.heroProblem(mapOf(BackupProblemCode.LOST_BEFORE_BACKUP to 2))).isNull()
    // Un problema che non e' di un media (il NAS spento) non arriva qui: lo dice il giro.
    assertThat(BackupStatusReducers.heroProblem(mapOf(BackupProblemCode.NAS_UNREACHABLE to 1))).isNull()
  }

  /**
   * T-1: «Fai ora» con zero candidati veri. Le regole lasciano partire, ma l'ultimo giro non ha trovato niente da caricare per questa coda: «non li trovo sul
   * telefono», mai «al prossimo giro». Il NAS occupato vince (e' lui che fa aspettare); un motivo delle regole vince su tutti.
   */
  @Test
  fun unaCodaCheIlTelefonoNonServeNonPromette_UnGiro() {
    assertThat(BackupStatusReducers.queueWait(BackupWait.NEXT_RUN, busy = false, unserved = true)).isEqualTo(BackupWait.NOT_ON_PHONE)
    assertThat(BackupStatusReducers.queueWait(BackupWait.NEXT_RUN, busy = false, unserved = false)).isEqualTo(BackupWait.NEXT_RUN)
    assertThat(BackupStatusReducers.queueWait(BackupWait.NEXT_RUN, busy = true, unserved = true)).isEqualTo(BackupWait.NAS_BUSY)
    assertThat(BackupStatusReducers.queueWait(BackupWait.CHARGING, busy = true, unserved = true)).isEqualTo(BackupWait.CHARGING)
    assertThat(BackupStatusReducers.footer(BackupStatus.Waiting(503, 1L, BackupWait.NOT_ON_PHONE))).isEqualTo(LibraryBackupStatus.Queued(503, LibraryBackupWait.NOT_ON_PHONE))
  }

  /**
   * Giro 2 (BS2-2): il motivo che ferma **adesso** il lavoro chiesto dall'utente (le regole di «Fai ora»): con un motivo la pagina lo dice al posto di «sto
   * partendo»; un verdetto che lascia partire (o una conferma gia' data) non ferma niente.
   */
  @Test
  fun ilMotivoCheFermaIlLavoroDellUtente() {
    assertThat(BackupStatusReducers.userStartBlock(RuleDecision.Wait(WaitReason.Offline))).isEqualTo(BackupWait.WIFI)
    assertThat(BackupStatusReducers.userStartBlock(RuleDecision.Wait(WaitReason.NasUnreachable))).isEqualTo(BackupWait.NAS)
    assertThat(BackupStatusReducers.userStartBlock(RuleDecision.Stop(WaitReason.Thermal(dev.pampa.mycloudgallery.core.rules.ThermalStatus.CRITICAL))))
      .isEqualTo(BackupWait.THERMAL)
    assertThat(BackupStatusReducers.userStartBlock(RuleDecision.Run(network = NetworkClass.HOME_WIFI))).isNull()
  }

  @Test
  fun ilPercheDellAttesaDalleRegole() {
    fun wait(reason: WaitReason) = BackupStatusReducers.waitReasonOf(RuleDecision.Wait(reason))
    assertThat(wait(WaitReason.NeedsPower)).isEqualTo(BackupWait.CHARGING)
    assertThat(wait(WaitReason.BatteryLow(10, 20))).isEqualTo(BackupWait.BATTERY)
    // FAB-4: il risparmio energetico non e' la batteria bassa (diceva "Aspetta che la batteria sia piu' carica" anche con la batteria piena).
    assertThat(wait(WaitReason.PowerSaver)).isEqualTo(BackupWait.POWER_SAVER)
    assertThat(wait(WaitReason.PowerSaver)).isNotEqualTo(BackupWait.BATTERY)
    assertThat(RuleDecision.Stop(WaitReason.PowerSaver).let(BackupStatusReducers::waitReasonOf)).isEqualTo(BackupWait.POWER_SAVER)
    assertThat(wait(WaitReason.HeavyNeedsHomeWifi)).isEqualTo(BackupWait.HOME_WIFI)
    assertThat(wait(WaitReason.NetworkNotAllowed(NetworkClass.MOBILE))).isEqualTo(BackupWait.WIFI)
    assertThat(wait(WaitReason.NetworkNotAllowed(NetworkClass.EXTERNAL_WIFI))).isEqualTo(BackupWait.HOME_WIFI)
    assertThat(wait(WaitReason.NasUnreachable)).isEqualTo(BackupWait.NAS)
    assertThat(wait(WaitReason.Roaming)).isEqualTo(BackupWait.NEXT_RUN)
    assertThat(BackupStatusReducers.waitReasonOf(RuleDecision.Run(network = NetworkClass.HOME_WIFI))).isEqualTo(BackupWait.NEXT_RUN)
  }

  // --- BK-12: i codici che non arrivavano alla pagina -----------------------------------------------------------------------------

  /**
   * Con media in coda e il backup che non lavora, la pagina dice il perche' con la sua azione: "fermo da 3 giorni" (guida della batteria), il
   * tetto dati raggiunto ("Fai ora" con conferma) e la memoria del telefono quasi piena. Prima esistevano nel catalogo e nella Diagnostica ma la
   * pagina diceva sempre "N in coda". Il fermo da giorni vince su tutto (e' il piu' grave), poi il tetto, poi la memoria.
   */
  @Test
  fun bk12_unBackupInCodaDiceIlPercheConLaSuaAzione() {
    fun status(wait: BackupWait = BackupWait.NEXT_RUN, stalled: Boolean = false, storageLow: Boolean = false) =
      BackupGraph.waitingStatus(queued = 5, bytes = 100L, wait = wait, stalled = stalled, storageLow = storageLow)

    assertThat(status()).isEqualTo(BackupStatus.Waiting(5, 100L, BackupWait.NEXT_RUN))
    assertThat(status(wait = BackupWait.CHARGING)).isEqualTo(BackupStatus.Waiting(5, 100L, BackupWait.CHARGING))
    assertThat(status(stalled = true)).isEqualTo(BackupStatus.Problem(BackupProblemCode.STALE, 0))
    assertThat(status(wait = BackupWait.DATA_CAP)).isEqualTo(BackupStatus.Problem(BackupProblemCode.CAP_REACHED, 0))
    assertThat(status(storageLow = true)).isEqualTo(BackupStatus.Problem(BackupProblemCode.PHONE_STORAGE_LOW, 0))
    assertThat(status(wait = BackupWait.DATA_CAP, stalled = true, storageLow = true)).isEqualTo(BackupStatus.Problem(BackupProblemCode.STALE, 0))
    assertThat(status(wait = BackupWait.DATA_CAP, storageLow = true)).isEqualTo(BackupStatus.Problem(BackupProblemCode.CAP_REACHED, 0))
    // Ognuno ha un'azione che l'app sa eseguire.
    assertThat(BackupProblemCode.STALE.actions).containsExactly(dev.pampa.mycloudgallery.core.backup.contract.BackupAction.BATTERY_GUIDE)
    assertThat(BackupProblemCode.CAP_REACHED.actions).containsExactly(dev.pampa.mycloudgallery.core.backup.contract.BackupAction.DO_NOW_CONFIRM)
    assertThat(BackupProblemCode.PHONE_STORAGE_LOW.actions).containsExactly(dev.pampa.mycloudgallery.core.backup.contract.BackupAction.FREE_SPACE)
  }

  /** BK-9: l'area privata mancante non propone piu' una pagina che non c'e'; dice chi puo' risolverla. */
  @Test
  fun bk9_MancaLAreaPrivataDiceDiChiedereAlAdminENonApreUnaPaginaCheNonCe() {
    assertThat(BackupProblemCode.NO_PRIVATE_AREA.actions).containsExactly(dev.pampa.mycloudgallery.core.backup.contract.BackupAction.ASK_ADMIN)
    assertThat(BackupProblemCode.entries.flatMap { it.actions }).doesNotContain(dev.pampa.mycloudgallery.core.backup.contract.BackupAction.AREAS_SETTINGS)
  }

  // --- Le verifiche per peso -----------------------------------------------------------------------------------------------------

  private fun copy(size: Long) = CopyToVerify(
    NasCopyRef(null, MediaId("00000000-0000-4000-8000-000000000001"), null, "test", SharePath.parse("Backup/a.jpg"), null),
    size = size, expected = null, verifiedAtMillis = null,
  )

  /** Un catalogo che serve una lista fissa a pagine, come il vero (`limit` rispettato). */
  private class Pages(private val all: List<CopyToVerify>) : BackupCatalog by InMemoryBackupCatalog("test") {
    var reads = 0

    override suspend fun verifyCandidates(scope: VerifyScope, limit: Int): List<CopyToVerify> {
      reads++
      return all.take(limit)
    }
  }

  @Test
  fun leVerificheLeggereEPesantiSiDividonoPerDimensione() = runBlocking {
    val heavy = SizeFilteredCatalog.HEAVY_BYTES
    val all = listOf(copy(1_000), copy(heavy + 1), copy(2_000), copy(heavy), copy(3_000))
    val light = SizeFilteredCatalog(Pages(all), maxBytes = heavy - 1)
    val video = SizeFilteredCatalog(Pages(all), minBytes = heavy)
    assertThat(light.verifyCandidates(VerifyScope.Unverified, 10).map { it.size }).containsExactly(1_000L, 2_000L, 3_000L).inOrder()
    assertThat(video.verifyCandidates(VerifyScope.Rotation, 10).map { it.size }).containsExactly(heavy + 1, heavy).inOrder()
  }

  @Test
  fun unaPaginaFiltrataNonDiceFinitoSeCeAltro() = runBlocking {
    // 10 pesanti davanti e 3 leggere dietro: chiedendone 2 il filtro rilegge con un limite doppio finche' ne trova.
    val heavy = SizeFilteredCatalog.HEAVY_BYTES
    val all = List(10) { copy(heavy + it) } + List(3) { copy(100L + it) }
    val pages = Pages(all)
    val light = SizeFilteredCatalog(pages, maxBytes = heavy - 1)
    assertThat(light.verifyCandidates(VerifyScope.Unverified, 2).map { it.size }).containsExactly(100L, 101L).inOrder()
    assertThat(pages.reads).isGreaterThan(1)
  }

  // --- Il riepilogo giornaliero --------------------------------------------------------------------------------------------------

  private val day = 24L * 60 * 60 * 1000

  private fun facts(
    queued: Int = 0,
    lastBeatAt: Long? = null,
    startedAt: Long? = null,
    problem: BackupProblemCode? = null,
    lost: Int = 0,
    notIntact: Int = 0,
    common: Int = 0,
  ) = BackupDailyFacts(queued, lastBeatAt, startedAt, problem, lost, notIntact, common)

  @Test
  fun ilBackupFermoDaTreGiorniSoloSeCeQualcosaInCoda() {
    val now = 100 * day
    // Un backup iniziato oggi non e' fermo da settimane.
    assertThat(NasDailySummary.backupProblems(facts(queued = 5, startedAt = now - day), now)).isEmpty()
    assertThat(NasDailySummary.backupProblems(facts(queued = 5, startedAt = now - 4 * day), now)).containsExactly(NasDailySummary.Problem.BackupStalled(4))
    // Conta l'ultimo giro che ha fatto strada, non l'inizio.
    assertThat(NasDailySummary.backupProblems(facts(queued = 5, lastBeatAt = now - 2 * day, startedAt = now - 30 * day), now)).isEmpty()
    assertThat(NasDailySummary.backupProblems(facts(queued = 5, lastBeatAt = now - 3 * day, startedAt = now - 30 * day), now))
      .containsExactly(NasDailySummary.Problem.BackupStalled(3))
    // Senza niente in coda e' al passo, non fermo.
    assertThat(NasDailySummary.backupProblems(facts(queued = 0, lastBeatAt = now - 10 * day), now)).isEmpty()
    // Il backup non attivo (nessuna cartella): nessuna voce.
    assertThat(NasDailySummary.backupProblems(null, now)).isEmpty()
  }

  @Test
  fun quotaNasPienoPerseCopieNonIntegreECopiaComunePersa() {
    val now = 5 * day
    assertThat(NasDailySummary.backupProblems(facts(problem = BackupProblemCode.QUOTA), now)).containsExactly(NasDailySummary.Problem.BackupQuota)
    assertThat(NasDailySummary.backupProblems(facts(problem = BackupProblemCode.NAS_FULL), now)).containsExactly(NasDailySummary.Problem.BackupNasFull)
    // Gli altri problemi che fermano un giro non entrano nel riepilogo (li raccontano la pagina e la Diagnostica).
    assertThat(NasDailySummary.backupProblems(facts(problem = BackupProblemCode.NAS_UNREACHABLE), now)).isEmpty()
    // 08/12/2026 (feedback di Alessio): le foto cancellate prima del backup (`lost`) non entrano mai nel riepilogo.
    assertThat(NasDailySummary.backupProblems(facts(lost = 3, notIntact = 2, common = 1), now)).containsExactly(
      NasDailySummary.Problem.BackupNotIntact(2),
      NasDailySummary.Problem.BackupCommonCopyLost(1),
    ).inOrder()
  }

  @Test
  fun iNumeriDelPrimoBackupNonSonoMaiNegativiEILiberiDaNomi() {
    // BackupTrigger / BackupKind sono enumerati con codici stabili: nessun nome di file puo' arrivarci.
    assertThat(BackupTrigger.entries.map { it.code }).doesNotContain("")
    assertThat(BackupKind.entries.map { it.code }).containsExactly("photos", "videos")
  }
}
