package dev.pampa.mycloudgallery.integration

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.backup.BackupGraph
import dev.pampa.mycloudgallery.backup.FiveBInputs
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupProblemCode
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.RunStop
import dev.pampa.mycloudgallery.core.backup.testing.TestConfirmations
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaRewriter
import dev.pampa.mycloudgallery.core.metadata.write.WrittenCheck
import dev.pampa.mycloudgallery.core.metadata.write.WrittenFileCheck
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 1.1.1, sul grafo vero dell'app: senza `ACCESS_MEDIA_LOCATION` Android consegna i video senza il luogo. Un video non si salva mai cosi': aspetta, la pagina
 * lo dice, e con il permesso si salva intero. Senza il permesso "Libera spazio" non propone niente.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class VideoSenzaPosizioneAppTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val time = TestTime()
  private val devices = mutableListOf<TestDevice>()
  private val rigs = mutableListOf<BackupRig>()

  @After
  fun tearDown() {
    rigs.forEach { runBlocking { it.gallery.shutdown() } }
    devices.forEach { it.close() }
  }

  /** Un telefono con una foto vecchia gia' al sicuro sul NAS: la coda e' vuota e la pagina dice «Al sicuro». */
  private suspend fun safeRig(): BackupRig {
    val device = TestDevice(app, File(temp.root, "telefono-${devices.size}"), TestPlatform(time, TestNas.backend(time))).also { devices += it }
    device.graph.start()
    device.graph.foundFamily()
    val rig = BackupRig(
      app = app,
      device = device,
      account = TestNas.ADMIN_USER,
      fiveB = { store ->
        FiveBInputs(
          intents = FakePhoneMediaIntents(canTrash = true),
          rewriter = { FakePhoneMediaRewriter(store) },
          fileCheck = { WrittenFileCheck { _, _, _ -> WrittenCheck.VALID } },
          bootCounter = { 1L },
          rowFolders = null,
        )
      },
    ).also { rigs += it }
    BackupRig.photo(rig.store, id = 1, bytes = BackupRig.jpeg(tone = 31), takenAt = time.now() - 60 * 24 * HOUR)
    rig.open()
    rig.chooseFolder("Pixel di prova")
    assertThat(checkNotNull(rig.round()).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
    return rig
  }

  private fun video(rig: BackupRig, id: Long): MediaStoreRow {
    val bytes = FakeMediaContent.mp4(9_000, seed = id)
    val taken = time.now() - HOUR
    return rig.store.put(
      MediaStoreRow(
        volume = BackupRig.PRIMARY, id = id, type = RowType.VIDEO, displayName = "VID_$id.mp4", relativePath = "DCIM/Camera/", mime = "video/mp4",
        size = bytes.size.toLong(), dateModifiedMs = taken + 1_000, dateTakenMs = taken, durationMs = 3_000,
      ),
      bytes,
    )
  }

  private fun location(rig: BackupRig, granted: Boolean) {
    rig.store.mediaLocationGranted = granted
    rig.access.set(PhoneAccess(MediaAccess.FULL, granted, setOf(BackupRig.PRIMARY)))
  }

  private suspend fun BackupGraph.await(predicate: (BackupStatus) -> Boolean): BackupStatus = withTimeout(Attese.TETTO) { status.first(predicate) }

  /** Un video gia' nel catalogo e ancora da salvare: non si carica, e la pagina dice perche'. Con il permesso si salva. */
  @Test
  fun unVideoInCodaAspettaIlPermessoELaPaginaDicePerche() = runBlocking<Unit> {
    val rig = safeRig()
    video(rig, id = 2)
    rig.readPhone()
    location(rig, granted = false)

    val stopped = checkNotNull(rig.round(BackupKind.VIDEOS)) { "il giro non e' partito" }
    assertThat(stopped.last?.done).isEqualTo(0)
    assertThat(stopped.last?.stoppedBy).isEqualTo(RunStop.PHONE)
    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.MEDIA_LOCATION, 0) }

    location(rig, granted = true)
    assertThat(checkNotNull(rig.round(BackupKind.VIDEOS)).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
  }

  /** Un video nuovo non entra nel catalogo: la pagina non dice «Al sicuro» e dice quanti ne aspettano. Con il permesso si salva. */
  @Test
  fun unVideoNuovoSiDiceInAttesaEPoiSiSalva() = runBlocking<Unit> {
    val rig = safeRig()
    location(rig, granted = false)
    video(rig, id = 2)
    rig.readPhone()

    rig.backup.await { it == BackupStatus.Problem(BackupProblemCode.MEDIA_LOCATION, 1) }
    assertThat(rig.store.redactedOpenAttempts).isEqualTo(0)

    // Il permesso c'e', la lettura del telefono non ancora: non e' «Al sicuro».
    location(rig, granted = true)
    rig.backup.await { it is BackupStatus.Waiting && it.items == 1 }
    rig.readPhone()
    assertThat(checkNotNull(rig.round(BackupKind.VIDEOS)).last?.done).isEqualTo(1)
    rig.backup.await { it is BackupStatus.UpToDate }
  }

  /** Senza il permesso il file del telefono non si puo' rileggere: resta dov'e', anche con la copia sul NAS in ordine. */
  @Test
  fun senzaIlPermessoLiberaSpazioNonProponeNiente() = runBlocking<Unit> {
    val rig = safeRig()
    location(rig, granted = false)
    val free = rig.backup.fiveB.freeSpace
    val plan = free.plan(FreeSpaceFilter(excludeRecentDays = 0), false)
    assertThat(plan.itemCount).isEqualTo(1)

    val run = free.verify(plan, TestConfirmations.confirm(plan, rig.backup.clock.monotonicMs()), 5.minutes)

    assertThat(run.dropped.mapKeys { it.key.code }).containsExactly("phone_not_read", 1)
    assertThat(free.nextBatch(run)).isNull()
  }

  private companion object {
    const val HOUR = 3_600_000L
  }
}
