package dev.pampa.mycloudgallery.feature.nas.operations

import android.content.res.Resources
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferDirection
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferFailure
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferItem
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferOperationLabels
import dev.antigravity.fluidengine.foundation.transfer.FluidTransferState
import dev.antigravity.fluidengine.ui.fluid.icons.Edit
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Folder
import dev.antigravity.fluidengine.ui.fluid.transfer.FluidTransferOperation
import dev.pampa.mycloudgallery.core.library.text.GalleryNumbers
import dev.pampa.mycloudgallery.core.nasops.contract.NasOperationState
import dev.pampa.mycloudgallery.core.nasops.contract.OpErrorCode
import dev.pampa.mycloudgallery.core.nasops.contract.OpKind
import dev.pampa.mycloudgallery.core.nasops.contract.PauseReason
import dev.pampa.mycloudgallery.feature.nas.R
import dev.pampa.mycloudgallery.feature.nas.ui.opErrorRes
import dev.pampa.mycloudgallery.feature.nas.ui.pauseReasonRes

/**
 * Adattatore puro tra le operazioni sul NAS ([NasOperationState]) e il modello del Centro Trasferimenti
 * di Fluid Engine 4.0 (`F8.20` / `F8.33` / `F8.36` / `F8.111`).
 *
 * Rispetta tutti i vincoli di sicurezza e dominio:
 * - Nessun nome di file, cartella o share: solo tipi e conteggi numerici localizzati;
 * - `canPause = false` sempre (R9 della 4B: fermare un'operazione sul NAS la annulla, non la mette in pausa);
 * - `PauseReason.CLOCK_JUMP` e `Done(failed > 0)` vanno in [FluidTransferState.Review] (`F8.111`: attenzione
 *   richiesta all'utente, mai camuffata da pausa).
 */
object NasOperationsTransferAdapter {

  /** Verso stabile (`F8.36`) per la creazione di una cartella sul NAS. */
  val DirectionCreateFolder: FluidTransferDirection = FluidTransferDirection.custom("gallery.crea_cartella")

  /** Verso stabile (`F8.36`) per la rinomina di elementi sul NAS. */
  val DirectionRename: FluidTransferDirection = FluidTransferDirection.custom("gallery.rinomina")

  /** Operazioni custom dell'app da registrare in `FluidTransferLabels.operations` (`F8.36`). */
  fun customOperations(): List<FluidTransferOperation> = listOf(
    FluidTransferOperation(
      direction = DirectionCreateFolder,
      icon = FluidIcons.Folder,
      labels = FluidTransferOperationLabels(
        name = "Nuova cartella",
        running = "Creazione cartella in corso",
        completed = "Cartella creata",
        failed = "Creazione cartella non riuscita",
        cancelled = "Creazione cartella annullata",
        spoken = "Creazione cartella sul NAS",
      ),
    ),
    FluidTransferOperation(
      direction = DirectionRename,
      icon = FluidIcons.Edit,
      labels = FluidTransferOperationLabels(
        name = "Rinomina",
        running = "Rinomina in corso",
        completed = "Rinomina completata",
        failed = "Rinomina non riuscita",
        cancelled = "Rinomina annullata",
        spoken = "Rinomina sul NAS",
      ),
    ),
  )

  /** Mappa [OpKind] sul verso del Centro Trasferimenti (`F8.36`). */
  fun directionOf(kind: OpKind): FluidTransferDirection = when (kind) {
    OpKind.CREATE_FOLDER -> DirectionCreateFolder
    OpKind.RENAME -> DirectionRename
    OpKind.MOVE -> FluidTransferDirection.Move
    OpKind.TRASH -> FluidTransferDirection.Trash
    OpKind.RESTORE -> FluidTransferDirection.Restore
    OpKind.PURGE_NOW -> FluidTransferDirection.EmptyTrash
  }

  /**
   * Converte una singola [NasOperationState] in [FluidTransferItem].
   * [idPrefix] consente al Centro Trasferimenti unificato di distinguere le code senza collisioni.
   */
  fun toTransferItem(
    op: NasOperationState,
    resources: Resources,
    idPrefix: String = DEFAULT_ID_PREFIX,
  ): FluidTransferItem {
    val id = "$idPrefix${op.id.value}"
    val title = titleOf(op, resources)
    val direction = directionOf(op.kind)
    return when (op) {
      is NasOperationState.Planned -> FluidTransferItem(
        id = id,
        title = title,
        direction = direction,
        state = FluidTransferState.Queued,
        bytesDone = 0L,
        bytesTotal = op.summary.totalBytes.takeIf { it > 0L } ?: -1L,
        filesDone = 0,
        filesTotal = op.summary.itemCount,
        resumable = false,
        canPause = false,
        canCancel = true,
      )
      is NasOperationState.Running -> FluidTransferItem(
        id = id,
        title = title,
        direction = direction,
        state = FluidTransferState.Running,
        bytesDone = op.bytesDone.coerceAtLeast(0L),
        bytesTotal = op.bytesTotal.takeIf { it > 0L } ?: -1L,
        filesDone = op.done,
        filesTotal = op.total,
        resumable = false,
        canPause = false,
        canCancel = true,
      )
      is NasOperationState.Paused -> when (op.reason) {
        PauseReason.CLOCK_JUMP -> FluidTransferItem(
          id = id,
          title = title,
          direction = direction,
          state = FluidTransferState.Review,
          failure = FluidTransferFailure.changed(phrase = resources.getString(pauseReasonRes(op.reason))),
          filesDone = op.done,
          filesTotal = op.total,
          resumable = false,
          canPause = false,
          canCancel = true,
        )
        PauseReason.USER -> FluidTransferItem(
          id = id,
          title = title,
          direction = direction,
          state = FluidTransferState.Waiting,
          waitingPhrase = resources.getString(pauseReasonRes(op.reason)),
          filesDone = op.done,
          filesTotal = op.total,
          resumable = false,
          canPause = false,
          canCancel = true,
        )
        else -> FluidTransferItem(
          id = id,
          title = title,
          direction = direction,
          state = FluidTransferState.Waiting,
          waitingPhrase = resources.getString(pauseReasonRes(op.reason)),
          filesDone = op.done,
          filesTotal = op.total,
          resumable = false,
          canPause = false,
          canCancel = true,
        )
      }
      is NasOperationState.WaitingLocked -> FluidTransferItem(
        id = id,
        title = title,
        direction = direction,
        state = FluidTransferState.Waiting,
        waitingPhrase = resources.getQuantityString(
          R.plurals.nas_ops_detail_locked,
          op.lockedCount,
          GalleryNumbers.format(op.lockedCount),
        ),
        filesDone = op.done,
        filesTotal = op.total,
        resumable = false,
        canPause = false,
        canCancel = true,
      )
      is NasOperationState.Done -> if (op.summary.failed > 0) {
        val reason = listOfNotNull(
          resources.getQuantityString(R.plurals.nas_ops_detail_failed, op.summary.failed, GalleryNumbers.format(op.summary.failed)),
          op.summary.skipped.takeIf { it > 0 }?.let {
            resources.getQuantityString(R.plurals.nas_ops_detail_skipped, it, GalleryNumbers.format(it))
          },
        ).joinToString(" ")
        FluidTransferItem(
          id = id,
          title = title,
          direction = direction,
          state = FluidTransferState.Review,
          failure = FluidTransferFailure.unknown().withPhrase(reason),
          bytesDone = op.summary.bytes.coerceAtLeast(0L),
          bytesTotal = op.summary.bytes.takeIf { it > 0L } ?: -1L,
          filesDone = op.summary.done,
          filesTotal = op.summary.done + op.summary.failed,
          resumable = false,
          canPause = false,
          canCancel = false,
        )
      } else {
        FluidTransferItem(
          id = id,
          title = title,
          direction = direction,
          state = FluidTransferState.Completed,
          bytesDone = op.summary.bytes.coerceAtLeast(0L),
          bytesTotal = op.summary.bytes.takeIf { it > 0L } ?: -1L,
          filesDone = op.summary.done,
          filesTotal = op.summary.done,
          resumable = false,
          canPause = false,
          canCancel = false,
        )
      }
      is NasOperationState.Failed -> FluidTransferItem(
        id = id,
        title = title,
        direction = direction,
        // Nessun contratto `retry` per le operazioni NAS: esponiamo `Review` (con «Controlla» -> Operazioni NAS) invece di `Failed` con «Riprova» inattivo.
        state = FluidTransferState.Review,
        failure = failureOf(op.code, resources.getString(opErrorRes(op.code))),
        filesDone = op.done,
        filesTotal = op.total,
        resumable = false,
        canPause = false,
        canCancel = false,
      )
      is NasOperationState.Cancelled -> FluidTransferItem(
        id = id,
        title = title,
        direction = direction,
        state = FluidTransferState.Cancelled,
        filesDone = op.done,
        filesTotal = op.total,
        resumable = false,
        canPause = false,
        canCancel = false,
      )
    }
  }

  private fun titleOf(op: NasOperationState, resources: Resources): String {
    val total = when (op) {
      is NasOperationState.Planned -> op.summary.itemCount
      is NasOperationState.Running -> op.total
      is NasOperationState.Paused -> op.total
      is NasOperationState.WaitingLocked -> op.total
      is NasOperationState.Failed -> op.total
      is NasOperationState.Cancelled -> op.total
      is NasOperationState.Done -> op.summary.done
    }
    val number = GalleryNumbers.format(total)
    val finished = op is NasOperationState.Done
    return when (op.kind) {
      OpKind.CREATE_FOLDER -> resources.getString(if (finished) R.string.nas_ops_done_create_folder else R.string.nas_ops_title_create_folder)
      OpKind.RENAME -> resources.getQuantityString(if (finished) R.plurals.nas_ops_done_rename else R.plurals.nas_ops_title_rename, total, number)
      OpKind.MOVE -> resources.getQuantityString(if (finished) R.plurals.nas_ops_done_move else R.plurals.nas_ops_title_move, total, number)
      OpKind.TRASH -> resources.getQuantityString(if (finished) R.plurals.nas_ops_done_trash else R.plurals.nas_ops_title_trash, total, number)
      OpKind.RESTORE -> resources.getQuantityString(if (finished) R.plurals.nas_ops_done_restore else R.plurals.nas_ops_title_restore, total, number)
      OpKind.PURGE_NOW -> resources.getQuantityString(if (finished) R.plurals.nas_ops_done_purge else R.plurals.nas_ops_title_purge, total, number)
    }
  }

  private fun failureOf(code: OpErrorCode, phrase: String): FluidTransferFailure = when (code) {
    OpErrorCode.UNREACHABLE -> FluidTransferFailure.network().withPhrase(phrase)
    OpErrorCode.NO_SPACE, OpErrorCode.QUOTA, OpErrorCode.READ_ONLY -> FluidTransferFailure.storage().withPhrase(phrase)
    OpErrorCode.PERMISSION_DENIED -> FluidTransferFailure.unauthorized().withPhrase(phrase)
    OpErrorCode.SOURCE_MISSING -> FluidTransferFailure.notFound().withPhrase(phrase)
    OpErrorCode.SOURCE_CHANGED -> FluidTransferFailure.changed(phrase = phrase)
    OpErrorCode.NAME_TAKEN -> FluidTransferFailure.conflict(phrase = phrase)
    OpErrorCode.VERIFY_FAILED -> FluidTransferFailure.integrity().withPhrase(phrase)
    OpErrorCode.INVALID_NAME, OpErrorCode.LOCKED, OpErrorCode.LOCKED_TOO_LONG,
    OpErrorCode.UNEXPECTED, OpErrorCode.STOPPED_BY_USER, OpErrorCode.CATALOG_PENDING,
    OpErrorCode.CATALOG_MISMATCH -> FluidTransferFailure.unknown().withPhrase(phrase)
  }

  const val DEFAULT_ID_PREFIX: String = "nas:"
}
