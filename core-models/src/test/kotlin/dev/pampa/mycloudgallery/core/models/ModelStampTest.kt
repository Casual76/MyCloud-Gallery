package dev.pampa.mycloudgallery.core.models

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.models.contract.FileStat
import dev.pampa.mycloudgallery.core.models.contract.FileStatReader
import dev.pampa.mycloudgallery.core.models.contract.ModelCounters
import dev.pampa.mycloudgallery.core.models.contract.ModelFailCode
import dev.pampa.mycloudgallery.core.models.contract.ModelSpec
import dev.pampa.mycloudgallery.core.models.contract.ModelState
import dev.pampa.mycloudgallery.core.models.download.FileDigest
import dev.pampa.mycloudgallery.core.models.store.ModelStore
import dev.pampa.mycloudgallery.core.models.support.TestModels
import dev.pampa.mycloudgallery.core.models.verify.ModelVerifier
import dev.pampa.mycloudgallery.core.models.verify.PortableFileStat
import dev.pampa.mycloudgallery.core.models.verify.StampStat
import dev.pampa.mycloudgallery.core.models.verify.VerifiedStamps
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * Cantiere 5B: la verifica istantanea dei modelli col registro dei timbri `stat` ([VerifiedStamps]). Un timbro che combacia in ogni campo
 * consegna il modello senza rileggerlo; qualunque differenza (dimensione, `mtime`, `ctime`, inode, dispositivo, sorgente dello `stat`), un timbro
 * mancante, rovinato o a rischio, un file scrivibile: verifica SHA-256 completa, come prima (D16 intatto). Dopo ogni lettura completa le pagine
 * escono dalla cache del kernel.
 */
class ModelStampTest {

  /** Un modello su disco, con uno `stat` finto che il test cambia quando "tocca" il file (la JVM non ha `fstat`). */
  private class Rig(size: Int = 4096) {
    val bytes = TestModels.bytes(size, seed = 11)
    val spec: ModelSpec = TestModels.spec(bytes)
    val dir: File = TestModels.tempDir("mcg-stamps")
    val file = File(dir, spec.sha256.hex).apply { writeBytes(bytes); setReadOnly() }

    /** Una `ctime` di molto prima del timbro: il timbro non e' a rischio. */
    var stat = FileStat(device = 7, inode = 42, size = bytes.size.toLong(), ctimeSeconds = 1_000, ctimeNanos = 1, mtimeSeconds = 1_000, mtimeNanos = 2)
    var hashes = 0
    val dropped = ArrayList<FileDescriptor>()
    val counters = ModelCounters()
    val store = ModelStore(dir, listOf(spec), { 1L }, counters)

    /** Un verificatore nuovo, come un processo nuovo: nessuna memoria se non il timbro su disco (lo stato e' quello di [store]). */
    fun verifier(reader: FileStatReader = FileStatReader { stat }) = ModelVerifier(
      store,
      reader,
      digest = { channel, size -> hashes++; FileDigest.sha256(channel, size) },
      dropPages = { dropped += it },
    )

    fun open(reader: FileStatReader = FileStatReader { stat }): ModelVerifier.Opened = runBlocking {
      val opened = verifier(reader).openVerified(spec)
      if (opened is ModelVerifier.Opened.Verified) {
        // Il descrittore consegnato e' quello giusto: i byte si leggono dall'inizio.
        val read = ByteArray(bytes.size)
        opened.model.channel!!.read(java.nio.ByteBuffer.wrap(read), 0)
        assertThat(read).isEqualTo(bytes)
        opened.model.close()
      }
      opened
    }

    val stampFile: File get() = store.stampFile(spec)
  }

  @Test
  fun laSecondaAperturaColTimbroUgualeNonRileggeIlModello() {
    val rig = Rig()
    assertThat(rig.open()).isInstanceOf(ModelVerifier.Opened.Verified::class.java)
    assertThat(rig.hashes).isEqualTo(1)
    assertThat(rig.stampFile.isFile).isTrue()
    repeat(3) { assertThat(rig.open()).isInstanceOf(ModelVerifier.Opened.Verified::class.java) }
    assertThat(rig.hashes).isEqualTo(1)
  }

  @Test
  fun ilVerificatoreContaLeAperturaIstantaneeELeVerificheComplete() = runBlocking {
    val rig = Rig()
    val verifier = rig.verifier()
    verifier.openVerified(rig.spec).let { (it as ModelVerifier.Opened.Verified).model.close() }
    verifier.openVerified(rig.spec).let { (it as ModelVerifier.Opened.Verified).model.close() }
    assertThat(verifier.fullVerifications).isEqualTo(1)
    assertThat(verifier.stampHits).isEqualTo(1)
  }

  @Test
  fun ilModelloConsegnatoColTimbroPortaLoStatDelDescrittoreEDiceProntoLoStato() = runBlocking {
    val rig = Rig()
    rig.open()
    val store = ModelStore(rig.dir, listOf(rig.spec), { 5L }, rig.counters)
    val verifier = ModelVerifier(store, FileStatReader { rig.stat }, digest = { c, s -> rig.hashes++; FileDigest.sha256(c, s) }, dropPages = {})
    val model = (verifier.openVerified(rig.spec) as ModelVerifier.Opened.Verified).model
    model.use {
      assertThat(it.stat).isEqualTo(rig.stat)
      assertThat(it.descriptor!!.valid()).isTrue()
    }
    assertThat(store.stateOf(rig.spec.id)).isInstanceOf(ModelState.Ready::class.java)
    assertThat(rig.hashes).isEqualTo(1)
  }

  @Test
  fun qualunqueCampoDiversoDelTimbroPortaAllaVerificaCompleta() {
    val changes: List<(FileStat) -> FileStat> = listOf(
      { it.copy(size = it.size + 1) },
      { it.copy(mtimeSeconds = it.mtimeSeconds + 1) },
      { it.copy(mtimeNanos = it.mtimeNanos + 1) },
      { it.copy(ctimeSeconds = it.ctimeSeconds + 1) },
      { it.copy(ctimeNanos = it.ctimeNanos + 1) },
      { it.copy(inode = it.inode + 1) },
      { it.copy(device = it.device + 1) },
    )
    for ((n, change) in changes.withIndex()) {
      val rig = Rig()
      rig.open()
      assertThat(rig.hashes).isEqualTo(1)
      rig.stat = change(rig.stat)
      // Lo `stat` cambiato non tocca i byte: il file torna (verificato per intero).
      assertThat(rig.open()).isInstanceOf(ModelVerifier.Opened.Verified::class.java)
      assertWithMessage("campo $n").that(rig.hashes).isEqualTo(2)
      // ...e col timbro nuovo l'apertura dopo e' di nuovo istantanea (non per una dimensione che non e' quella del catalogo: mai un timbro).
      rig.open()
      assertWithMessage("campo $n").that(rig.hashes).isEqualTo(if (n == 0) 3 else 2)
    }
  }

  @Test
  fun unFileRiscrittoSulloStessoInodeConLaStessaDimensioneSiScopreESiToglie() {
    val rig = Rig()
    rig.open()
    // Un byte cambia (stesso inode, stessa dimensione): la `ctime` e la `mtime` cambiano, come sempre per una scrittura.
    rig.file.setWritable(true)
    RandomAccessFile(rig.file, "rw").use { it.seek(100); it.write(rig.bytes[100].toInt() xor 0x01) }
    rig.file.setReadOnly()
    rig.stat = rig.stat.copy(ctimeSeconds = 2_000, mtimeSeconds = 2_000)
    assertThat(rig.open()).isEqualTo(ModelVerifier.Opened.Rejected)
    assertThat(rig.hashes).isEqualTo(2)
    assertThat(rig.file.exists()).isFalse()
    assertThat(rig.stampFile.exists()).isFalse()
    assertThat(rig.counters.verifyFailed).isEqualTo(1)
    assertThat(rig.store.stateOf(rig.spec.id)).isEqualTo(ModelState.Failed(ModelFailCode.VERIFY_FAILED))
  }

  @Test
  fun unFileSostituitoConUnAltroInodeSiVerificaPerIntero() {
    val rig = Rig()
    rig.open()
    rig.file.setWritable(true)
    rig.file.delete()
    rig.file.writeBytes(TestModels.flipped(rig.bytes, 7))
    rig.file.setReadOnly()
    // Stessa dimensione, stessi tempi (un attaccante che li rimette), ma un altro inode.
    rig.stat = rig.stat.copy(inode = 43)
    assertThat(rig.open()).isEqualTo(ModelVerifier.Opened.Rejected)
    assertThat(rig.hashes).isEqualTo(2)
  }

  @Test
  fun unFileTrovatoScrivibileNonUsaMaiIlTimbro() {
    val rig = Rig()
    rig.open()
    // Lo `stat` finto non cambia (il caso peggiore), ma il file e' scrivibile: qualcuno puo' averlo toccato.
    rig.file.setWritable(true)
    assertThat(rig.open()).isInstanceOf(ModelVerifier.Opened.Verified::class.java)
    assertThat(rig.hashes).isEqualTo(2)
    assertThat(rig.file.canWrite()).isFalse()
  }

  @Test
  fun unTimbroMancanteRovinatoODiUnAltroFormatoVuoleLaVerificaCompleta() {
    val damages: List<(File) -> Unit> = listOf(
      { it.delete() },
      { it.writeText("spazzatura") },
      { it.writeText("") },
      { it.writeText(it.readText().replace("v2 ", "v1 ")) },
      { it.writeText(it.readText().replace(" F ", " P ")) },
      { it.writeText(it.readText() + " 9") },
      { it.writeText(it.readText().substringBeforeLast(' ')) },
      { it.writeText(it.readText().replace(Regex(" \\d+$"), " x")) },
      { it.writeText("x".repeat(4096)) },
    )
    for ((n, damage) in damages.withIndex()) {
      val rig = Rig()
      rig.open()
      // Il timbro rovinato e' scritto molto dopo la `ctime` finta: non e' "a rischio", e' il contenuto a decidere.
      damage(rig.stampFile)
      assertThat(rig.open()).isInstanceOf(ModelVerifier.Opened.Verified::class.java)
      assertWithMessage("danno $n").that(rig.hashes).isEqualTo(2)
      // Il timbro e' stato riscritto bene: la prossima apertura e' istantanea.
      rig.open()
      assertWithMessage("danno $n").that(rig.hashes).isEqualTo(2)
    }
  }

  @Test
  fun unTimbroScrittoTroppoVicinoAllaCtimeEAdRischio_siVerificaPerInteroESiRiscrive() {
    val rig = Rig()
    rig.open()
    // La `ctime` registrata e' "adesso" (lo stesso tic del timbro): una modifica nello stesso tic potrebbe non aver cambiato i tempi.
    val stampAt = rig.stampFile.lastModified()
    rig.stat = rig.stat.copy(ctimeSeconds = stampAt / 1000, ctimeNanos = (stampAt % 1000) * 1_000_000)
    rig.open() // timbro nuovo, ma a rischio
    assertThat(rig.hashes).isEqualTo(2)
    rig.open()
    assertThat(rig.hashes).isEqualTo(3)
    // Passato il tempo di rischio (qui: il timbro riscritto piu' tardi), il timbro vale.
    rig.stampFile.setLastModified(stampAt + VerifiedStamps.RACY_WINDOW_MS + 1_000)
    rig.open()
    assertThat(rig.hashes).isEqualTo(3)
  }

  @Test
  fun senzaUnLettoreDiStatSuAndroidNonSiUsaIlPercorso() {
    val rig = Rig()
    // Un lettore vero che non riesce (`fstat` fallito): nessun timbro, nemmeno quello del percorso.
    val failing = FileStatReader { null }
    rig.open(failing)
    rig.open(failing)
    assertThat(rig.hashes).isEqualTo(2)
    assertThat(rig.stampFile.exists()).isFalse()
  }

  @Test
  fun leLettureCompleteTolgonoLePagineDallaCache_leAperturaIstantaneeNo() {
    val rig = Rig()
    rig.open()
    assertThat(rig.dropped).hasSize(1)
    rig.open()
    assertThat(rig.dropped).hasSize(1)
    // Anche la verifica di un parziale completo (prima della promozione).
    val partial = File(rig.dir, "parziale").apply { writeBytes(rig.bytes) }
    assertThat(runBlocking { rig.verifier().matches(rig.spec, partial) }).isTrue()
    assertThat(rig.dropped).hasSize(2)
  }

  @Test
  fun ilTimbroVaViaColModelloEQuandoUnFileNuovoNePrendeIlPosto() {
    val rig = Rig()
    rig.open()
    assertThat(rig.stampFile.isFile).isTrue()
    rig.store.deleteVerified(rig.spec)
    assertThat(rig.stampFile.exists()).isFalse()

    val again = Rig()
    again.open()
    val partial = again.store.partialFile(again.spec).apply { parentFile.mkdirs(); writeBytes(again.bytes) }
    assertThat(partial.isFile).isTrue()
    again.store.promote(again.spec)
    assertThat(again.stampFile.exists()).isFalse()
  }

  @Test
  fun ilTimbroSiScriveEsiRilegge_eNonValePerUnAltroModello() {
    val rig = Rig()
    val stamp = StampStat(StampStat.FSTAT, rig.stat)
    val text = VerifiedStamps.format(rig.spec, stamp)
    assertThat(VerifiedStamps.parse(text, rig.spec)).isEqualTo(stamp)
    val other = TestModels.spec(TestModels.bytes(4096, seed = 12))
    assertThat(VerifiedStamps.parse(text, other)).isNull()
    // Nessun dato dell'utente: solo versione, sorgente, impronta del catalogo, dimensione e numeri dello `stat`.
    assertThat(text.split(' ')).hasSize(11)
  }

  // --- Sulla JVM: lo `stat` portabile dal percorso (java.nio) ---------------------------------------------------------------------

  @Test
  fun loStatPortabileLeggeDimensioneETempiVeri() {
    val rig = Rig()
    val stat = PortableFileStat.read(rig.file)!!
    assertThat(stat.size).isEqualTo(rig.bytes.size.toLong())
    assertThat(stat.mtimeSeconds * 1000 + stat.mtimeNanos / 1_000_000).isEqualTo(rig.file.lastModified())
    assertThat(PortableFileStat.read(File(rig.dir, "manca"))).isNull()
  }

  @Test
  fun sullaJvmIlTimbroPortabileValeSoloQuandoNonEAdRischio_eUnaModificaSiScopre() {
    val rig = Rig()
    val none = FileStatReader.None
    rig.open(none)
    assertThat(rig.hashes).isEqualTo(1)
    // Il file e' appena stato scritto: il timbro e' a rischio e la seconda apertura rilegge (cosi' una modifica nello stesso tic si vede).
    rig.open(none)
    assertThat(rig.hashes).isEqualTo(2)
    // Un timbro scritto molto dopo l'ultima modifica vale: apertura istantanea.
    rig.stampFile.setLastModified(rig.file.lastModified() + VerifiedStamps.RACY_WINDOW_MS + 60_000)
    rig.open(none)
    assertThat(rig.hashes).isEqualTo(2)
    // Il file cambia (stesso inode, stessa dimensione): i tempi lo scoprono.
    Thread.sleep(30) // un altro tic dell'orologio dei file, anche dove e' grossolano
    rig.file.setWritable(true)
    RandomAccessFile(rig.file, "rw").use { it.seek(9); it.write(rig.bytes[9].toInt() xor 0x01) }
    rig.file.setReadOnly()
    assertThat(rig.open(none)).isEqualTo(ModelVerifier.Opened.Rejected)
    assertThat(rig.hashes).isEqualTo(3)
    assertThat(rig.store.stateOf(rig.spec.id)).isEqualTo(ModelState.Failed(ModelFailCode.VERIFY_FAILED))
  }

  @Test
  fun doveCeLaCtime_unaModificaConLaMtimeRimessaComePrimaSiScopreLostesso() {
    val rig = Rig()
    val unix = runCatching { java.nio.file.Files.readAttributes(rig.file.toPath(), "unix:ctime") }.isSuccess
    org.junit.Assume.assumeTrue("serve la vista unix di java.nio (Linux, macOS)", unix)
    val none = FileStatReader.None
    rig.open(none)
    rig.stampFile.setLastModified(rig.file.lastModified() + VerifiedStamps.RACY_WINDOW_MS + 60_000)
    rig.open(none)
    assertThat(rig.hashes).isEqualTo(1)
    // Un attaccante rimette la `mtime` di prima: la `ctime` (che un'app non puo' rimettere) cambia lo stesso.
    val mtime = rig.file.lastModified()
    Thread.sleep(30)
    rig.file.setWritable(true)
    RandomAccessFile(rig.file, "rw").use { it.seek(9); it.write(rig.bytes[9].toInt() xor 0x01) }
    rig.file.setLastModified(mtime)
    rig.file.setReadOnly()
    assertThat(rig.open(none)).isEqualTo(ModelVerifier.Opened.Rejected)
    assertThat(rig.hashes).isEqualTo(2)
  }
}
