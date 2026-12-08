package dev.pampa.mycloudgallery.feature.nas.operations

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferDirection
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferFailure
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferState
import dev.pampa.mycloudgallery.core.nasops.contract.DoneSummary
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.core.nasops.contract.OpErrorCode
import dev.pampa.mycloudgallery.core.nasops.contract.OpId
import dev.pampa.mycloudgallery.core.nasops.contract.OpKind
import dev.pampa.mycloudgallery.core.nasops.contract.PauseReason
import dev.pampa.mycloudgallery.feature.nas.NasFixtures
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TDD per [NasOperationsTransferAdapter]: verifica tutti gli stati di [NasOperationState], i versi F8.36,
 * `canPause = false` (R9 della 4B), stato [FluidTransferState.Review] per salto dell'ora / esiti parziali (F8.111)
 * e assenza totale di percorsi o share nei testi esposti.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "it")
class NasOperationsTransferAdapterTest {

  private val resources get() = ApplicationProvider.getApplicationContext<Application>().resources

  @Test
  fun tuttiGliStatiSiMappanoCorrettamenteESenzaPausaUtente() {
    val mapped = NasFixtures.operations().map { NasOperationsTransferAdapter.toTransferItem(it, resources) }
    assertThat(mapped).hasSize(8)
    for (item in mapped) {
      assertThat(item.canPause).isFalse()
      assertThat(item.id).startsWith(NasOperationsTransferAdapter.DEFAULT_ID_PREFIX)
    }

    // Running (opId 1: MOVE 128/312, 1.64GB/4.1GB)
    assertThat(mapped[0].direction).isEqualTo(FluidTransferDirection.Move)
    assertThat(mapped[0].state).isEqualTo(FluidTransferState.Running)
    assertThat(mapped[0].filesDone).isEqualTo(128)
    assertThat(mapped[0].filesTotal).isEqualTo(312)
    assertThat(mapped[0].bytesDone).isEqualTo(1_640_000_000L)
    assertThat(mapped[0].bytesTotal).isEqualTo(4_100_000_000L)
    assertThat(mapped[0].canCancel).isTrue()

    // Paused NAS_UNREACHABLE -> Waiting con waitingPhrase
    assertThat(mapped[1].direction).isEqualTo(FluidTransferDirection.Trash)
    assertThat(mapped[1].state).isEqualTo(FluidTransferState.Waiting)
    assertThat(mapped[1].waitingPhrase).isNotEmpty()

    // WaitingLocked -> Waiting con conteggio file bloccati
    assertThat(mapped[2].state).isEqualTo(FluidTransferState.Waiting)
    assertThat(mapped[2].waitingPhrase).contains("2")

    // Planned -> Queued
    assertThat(mapped[3].direction).isEqualTo(FluidTransferDirection.Restore)
    assertThat(mapped[3].state).isEqualTo(FluidTransferState.Queued)

    // Done con failed > 0 -> Review (F8.111: attenzione richiesta, mai Completed)
    assertThat(mapped[4].state).isEqualTo(FluidTransferState.Review)
    assertThat(mapped[4].failure?.phrase).isNotEmpty()
    assertThat(mapped[4].canCancel).isFalse()

    // Done senza errori -> Completed
    assertThat(mapped[5].state).isEqualTo(FluidTransferState.Completed)

    // Failed NO_SPACE -> Review (nessun retry automatico per operazioni NAS: offre «Controlla», mai un «Riprova» morto) con genere Storage e frase localizzata
    assertThat(mapped[6].state).isEqualTo(FluidTransferState.Review)
    assertThat(mapped[6].failure?.kind).isEqualTo(FluidTransferFailure.Storage)
    assertThat(mapped[6].failure?.phrase).isNotEmpty()

    // Cancelled -> Cancelled con direzione EmptyTrash
    assertThat(mapped[7].direction).isEqualTo(FluidTransferDirection.EmptyTrash)
    assertThat(mapped[7].state).isEqualTo(FluidTransferState.Cancelled)
  }

  @Test
  fun clockJumpVaInReviewENonInPausa() {
    val op = NasOperationState.Paused(NasFixtures.opId(10), OpKind.TRASH, PauseReason.CLOCK_JUMP, done = 1, total = 5)
    val item = NasOperationsTransferAdapter.toTransferItem(op, resources)
    assertThat(item.state).isEqualTo(FluidTransferState.Review)
    assertThat(item.state.attention).isTrue()
    assertThat(item.failure?.kind).isEqualTo(FluidTransferFailure.Changed)
    assertThat(item.failure?.phrase).isNotEmpty()
    assertThat(item.canPause).isFalse()
  }

  @Test
  fun operazioniCustomF836EPrivacyZeroPercorsi() {
    val ops = NasOperationsTransferAdapter.customOperations()
    assertThat(ops.map { it.direction }).containsExactly(
      NasOperationsTransferAdapter.DirectionCreateFolder,
      NasOperationsTransferAdapter.DirectionRename,
    )
    val plannedWithSecretShare = NasOperationState.Planned(
      id = NasFixtures.opId(11),
      kind = OpKind.MOVE,
      summary = NasFixtures.summary(OpKind.MOVE, 12, 50_000_000L, destShare = "share-privata-segreta", destFolder = "Viaggi/Segreto"),
    )
    val item = NasOperationsTransferAdapter.toTransferItem(plannedWithSecretShare, resources)
    assertThat(item.title).doesNotContain("share-privata-segreta")
    assertThat(item.title).doesNotContain("Viaggi/Segreto")
    assertThat(item.subtitle).isNull()
  }

  @Test
  fun doneConErroriESkipRiportaEntrambiInFrase() {
    val op = NasOperationState.Done(NasFixtures.opId(12), OpKind.RENAME, DoneSummary(done = 5, failed = 2, skipped = 1, bytes = 0L))
    val item = NasOperationsTransferAdapter.toTransferItem(op, resources)
    assertThat(item.direction).isEqualTo(NasOperationsTransferAdapter.DirectionRename)
    assertThat(item.state).isEqualTo(FluidTransferState.Review)
    assertThat(item.failure?.phrase).contains("2")
    assertThat(item.failure?.phrase).contains("1")
  }
}
