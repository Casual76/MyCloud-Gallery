package dev.pampa.mycloudgallery.backup

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupSource
import dev.pampa.mycloudgallery.core.backup.contract.SourceStatus
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * «Ho capito» sulle foto cancellate dal telefono prima del backup (feedback di Alessio, 08/12/2026; docs/decisioni.md): eliminare una foto venuta male
 * prima del backup e' normale. Un tocco e la riga sparisce dalla pagina Backup (anche dopo un riavvio: il numero visto sta in `noBackupFilesDir`);
 * torna solo quando ne spariscono **altre**. Il catalogo non si tocca: i segni dei media restano.
 */
class LostAcknowledgementTest {

  @get:Rule
  val folder = TemporaryFolder()

  private val lost = BackupProblemCode.LOST_BEFORE_BACKUP

  private fun rows(camera: Int, folder: Int, verifyFailed: Int = 0) = listOf(
    SourceStatus(BackupSource.Camera, active = true, media = 40, safe = 40, queued = 0, problems = buildMap {
      if (camera > 0) put(lost, camera)
      if (verifyFailed > 0) put(BackupProblemCode.VERIFY_FAILED, verifyFailed)
    }),
    SourceStatus(BackupSource.Folder("external_primary", "Pictures/WhatsApp/"), active = true, media = 10, safe = 10, queued = 0,
      problems = if (folder > 0) mapOf(lost to folder) else emptyMap()),
  )

  @Test
  fun ilTotaleSommaLeRigheDiTutteLeSorgenti() {
    assertThat(BackupStatusReducers.lostTotal(rows(camera = 2, folder = 3))).isEqualTo(5)
    assertThat(BackupStatusReducers.lostTotal(rows(camera = 0, folder = 0))).isEqualTo(0)
  }

  @Test
  fun dopoHoCapitoLaRigaSparisceEGliAltriProblemiRestano() {
    val ack = BackupStatusReducers.acknowledgeLost(rows(camera = 2, folder = 3, verifyFailed = 1), seen = 5)
    assertThat(BackupStatusReducers.lostTotal(ack.rows)).isEqualTo(0)
    assertThat(ack.rows.first().problems).containsExactly(BackupProblemCode.VERIFY_FAILED, 1)
    assertThat(ack.seen).isEqualTo(5)
  }

  @Test
  fun unaFotoPersaDopoIlToccoFaTornareLaRigaConIlNumeroIntero() {
    val ack = BackupStatusReducers.acknowledgeLost(rows(camera = 3, folder = 3), seen = 5)
    assertThat(BackupStatusReducers.lostTotal(ack.rows)).isEqualTo(6)
    // La soglia resta quella vista: il prossimo «Ho capito» la porta a 6.
    assertThat(ack.seen).isEqualTo(5)
  }

  @Test
  fun quandoIlNumeroScendeLaSogliaLoSegue() {
    // Due foto ricomparse sul telefono (o righe pulite dopo 60 giorni): 3 su 5 viste. Nascoste, e la soglia scende a 3...
    val down = BackupStatusReducers.acknowledgeLost(rows(camera = 0, folder = 3), seen = 5)
    assertThat(BackupStatusReducers.lostTotal(down.rows)).isEqualTo(0)
    assertThat(down.seen).isEqualTo(3)
    // ...cosi' una foto persa domani (4 > 3) si vede subito.
    val tomorrow = BackupStatusReducers.acknowledgeLost(rows(camera = 1, folder = 3), seen = down.seen)
    assertThat(BackupStatusReducers.lostTotal(tomorrow.rows)).isEqualTo(4)
  }

  @Test
  fun ilNumeroVistoReggeAlRiavvioESiCancellaConLAzzeramento() = runBlocking<Unit> {
    val memory = BackupRunMemory(folder.root)
    assertThat(memory.lostSeen()).isNull()
    assertThat(memory.setLostSeen(7)).isTrue()
    // Un processo nuovo: il numero visto c'e' ancora.
    assertThat(BackupRunMemory(folder.root).lostSeen()).isEqualTo(7)
    // Solo un numero, mai nomi o percorsi; l'azzeramento lo toglie con gli altri file della memoria del backup.
    assertThat(File(folder.root, "backup-lost-seen").readText().trim()).isEqualTo("7")
    assertThat(BackupRunMemory.FILES).contains("backup-lost-seen")
    assertThat(memory.setLostSeen(null)).isTrue()
    assertThat(BackupRunMemory(folder.root).lostSeen()).isNull()
  }
}
