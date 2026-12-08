package dev.pampa.mycloudgallery.core.backup.free

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupDiaryCounts
import dev.pampa.mycloudgallery.core.backup.contract.BackupItem
import dev.pampa.mycloudgallery.core.backup.contract.BackupStore
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceBlock
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.NewBackupItem
import dev.pampa.mycloudgallery.core.backup.contract.UploadKind
import dev.pampa.mycloudgallery.core.backup.testing.FakeBackupClock
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.core.nas.contract.NasError
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.nas.testing.InMemoryNasMedia
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Cantiere 4, decisione A2 di Alessio ("Libera spazio" istantaneo): il piano nasce **subito** (una domanda al diario del backup, non una per
 * versione; "oggi" approssimato se l'ora del NAS non e' ancora nota, cosi' la pagina non appare vuota), la verifica guarda i **timbri in blocco
 * per cartella** ([FolderStamps]) e rilegge per intero solo cio' che serve, e niente scade piu'.
 */
class Cantiere4LiberaSpazioTest {

  private val bench = FreeSpaceBench()

  /** Il diario del backup che conta le domande: il piano non ne fa una per versione di ogni media (N+1). */
  private class CountingStore(private val inner: BackupStore) : BackupStore by inner {
    var openForCalls = 0
    var countsCalls = 0

    override suspend fun openFor(versionId: VersionId): BackupItem? {
      openForCalls++
      return inner.openFor(versionId)
    }

    override suspend fun counts(): BackupDiaryCounts {
      countsCalls++
      return inner.counts()
    }
  }

  // --- Il piano istantaneo ---------------------------------------------------------------------------------------------------

  @Test
  fun pianoIstantaneo_senzaElementiApertiNessunaDomandaPerVersione() = runTest {
    repeat(20) { bench.safe() }
    val counting = CountingStore(bench.store)
    val plan = bench.engine(backupStore = counting).plan(FreeSpaceFilter())
    assertThat(plan.itemCount).isEqualTo(20)
    assertThat(counting.countsCalls).isEqualTo(1)
    assertThat(counting.openForCalls).isEqualTo(0)
  }

  @Test
  fun pianoIstantaneo_conUnCaricamentoInCorso_siChiedeVersionePerVersione_eNienteSfugge() = runTest {
    val made = (1..5).map { bench.safe() }
    val uploading = made.first()
    bench.store.create(
      listOf(
        NewBackupItem(
          UploadKind.NEW_COPY, uploading.id, uploading.current, 4_096, uploading.phoneRef, null, FreeSpaceBench.PRIVATE,
          SharePath.parse("Backup/x.jpg"),
        ),
      ),
    )
    val counting = CountingStore(bench.store)
    val plan = bench.engine(backupStore = counting).plan(FreeSpaceFilter())
    assertThat(plan.itemCount).isEqualTo(4)
    assertThat(plan.excluded).containsExactly(FreeSpaceExclusion.IN_PROGRESS_OR_ERROR, 1)
    assertThat(counting.openForCalls).isAtLeast(5)
  }

  @Test
  fun senzaLOraDelNas_ilPianoUsaLUltimaVerificaDelBackup_nonUnPianoVuoto() = runTest {
    repeat(3) { bench.safe(localDay = 20_240_101) }
    // Nessuna sessione ancora in questo processo: l'ora del NAS non c'e'. Prima ogni media datato contava come "recente" (piano vuoto).
    bench.today = null
    bench.clock.nasNow = null
    val plan = bench.space.plan(FreeSpaceFilter())
    assertThat(plan.itemCount).isEqualTo(3)
    assertThat(plan.excluded).doesNotContainKey(FreeSpaceExclusion.RECENT)
  }

  @Test
  fun lOraApprossimataDecideSoloIFiltriDiComodo_maiLaVerifica() = runTest {
    // Sei giorni prima dell'ultima verifica del backup (16/10/2026), e uno di due anni prima.
    bench.safe(localDay = 20_261_010)
    bench.safe(localDay = 20_240_101)
    bench.today = null
    bench.clock.nasNow = null
    // Senza l'ora di `:app`: "oggi" e' l'ultima verifica del backup, un po' indietro. Quello di sei giorni prima resta sul telefono.
    assertThat(bench.space.plan(FreeSpaceFilter()).excluded).containsExactly(FreeSpaceExclusion.RECENT, 1)
    // Con l'ora approssimata di `:app` (due mesi dopo) non e' piu' recente.
    bench.approxNasNowMs = { FakeBackupClock.DEFAULT_NAS_NOW + 60L * 86_400_000 }
    assertThat(bench.space.plan(FreeSpaceFilter()).itemCount).isEqualTo(2)
    // La verifica pero' vuole l'ora vera del NAS: senza, il giro non parte (E-B9) e niente esce dal telefono.
    val run = bench.start()
    assertThat(run.state).isEqualTo(FreeSpaceRunState.BLOCKED)
    assertThat(run.blocked).isEqualTo(FreeSpaceBlock.NAS_UNREACHABLE)
    assertThat(bench.removed).isEmpty()
  }

  // --- La verifica leggera ---------------------------------------------------------------------------------------------------

  @Test
  fun laVerificaLeggera_unaCopiaTolta_eUnaCambiata_restanoSulTelefono() = runTest {
    val good = (1..4).map { bench.safe() }
    val gone = bench.safe()
    val changed = bench.safe()
    val (plan, confirmation) = bench.confirmed()
    bench.nas.delete(FreeSpaceBench.PRIVATE, gone.privatePaths.getValue(gone.current))
    bench.corruptOnNas(FreeSpaceBench.PRIVATE, changed.privatePaths.getValue(changed.current))
    val run = bench.space.verify(plan, confirmation, 1.hours)
    // La copia tolta non c'e' nell'elenco (e uno stat lo conferma); quella cambiata ha un timbro nuovo, si rilegge e non torna.
    assertThat(run.dropped).containsExactly(FreeSpaceExclusion.NOT_VERIFIED, 2)
    val done = bench.freeAll(run)
    assertThat(bench.removed.map { it.mediaStoreId }).containsExactlyElementsIn(good.map { it.phoneId })
    assertThat(done.freedItems).isEqualTo(4)
    assertThat(bench.phone.ref(gone.phoneId!!)).isNotNull()
    assertThat(bench.phone.ref(changed.phoneId!!)).isNotNull()
  }

  @Test
  fun laCopiaDelGuardiano_siRileggeSemprePerIntero() = runTest {
    bench.safe(privateCopy = false, commonCopy = true)
    val opens = bench.nas.opens.get()
    val done = bench.freeAll(bench.start())
    // La copia appena fatta dal guardiano non e' mai passata dalla verifica del backup: la verifica del giro la rilegge.
    assertThat(bench.nas.opens.get() - opens).isAtLeast(1)
    assertThat(done.freedItems).isEqualTo(1)
  }

  // --- I timbri in blocco per cartella ---------------------------------------------------------------------------------------

  private val nas = InMemoryNasMedia(nasNow = { FakeBackupClock.DEFAULT_NAS_NOW }).apply { addShare(SHARE) }

  private fun put(path: String): FolderStamps.Copy {
    nas.putFile(SHARE, path, NasContent.of(ByteArray(64) { it.toByte() }))
    return FolderStamps.Copy(SHARE, SharePath.parse(path))
  }

  @Test
  fun folderStamps_moltiFileNellaStessaCartella_unElencoSolo() = runTest {
    val copies = (1..6).map { put("Backup/S25/2024/01/IMG_$it.jpg") }
    val missing = FolderStamps.Copy(SHARE, SharePath.parse("Backup/S25/2024/01/IMG_99.jpg"))
    val lists = nas.listCalls.get()
    val stats = nas.statCalls.get()
    val stamps = FolderStamps(nas.reader, Purpose.BACKGROUND).stampsOf(copies + missing)!!
    assertThat(nas.listCalls.get() - lists).isEqualTo(1)
    // Solo il nome che l'elenco non riporta si chiede con uno stat (mai dato per assente a occhio).
    assertThat(nas.statCalls.get() - stats).isEqualTo(1)
    assertThat(copies.all { stamps[it] != null && stamps.getValue(it)!!.size == 64L }).isTrue()
    assertThat(stamps.containsKey(missing)).isTrue()
    assertThat(stamps[missing]).isNull()
  }

  @Test
  fun folderStamps_pochiFile_unoStatPerFile_eLaCartellaSparitaEAssente() = runTest {
    val a = put("Backup/S25/2024/02/IMG_1.jpg")
    val b = put("Backup/S25/2024/02/IMG_2.jpg")
    val elsewhere = (1..5).map { FolderStamps.Copy(SHARE, SharePath.parse("Backup/Vecchio/IMG_$it.jpg")) }
    val lists = nas.listCalls.get()
    val stamps = FolderStamps(nas.reader, Purpose.BACKGROUND).stampsOf(listOf(a, b) + elsewhere)!!
    // Due file: due stat. Cinque file in una cartella che non c'e': un elenco, tutti assenti (mai "NAS irraggiungibile").
    assertThat(nas.listCalls.get() - lists).isEqualTo(1)
    assertThat(stamps[a]).isNotNull()
    assertThat(stamps[b]).isNotNull()
    assertThat(elsewhere.map { stamps.containsKey(it) && stamps[it] == null }.toSet()).containsExactly(true)
  }

  @Test
  fun folderStamps_ilNasNonRisponde_nessunaDecisione() = runTest {
    val copies = (1..5).map { put("Backup/S25/2024/03/IMG_$it.jpg") }
    nas.failWith = NasError.Timeout
    assertThat(FolderStamps(nas.reader, Purpose.BACKGROUND).stampsOf(copies)).isNull()
    assertThat(FolderStamps(nas.reader, Purpose.BACKGROUND).stampsOf(copies.take(1))).isNull()
  }

  private companion object {
    const val SHARE: String = "test"
  }
}
