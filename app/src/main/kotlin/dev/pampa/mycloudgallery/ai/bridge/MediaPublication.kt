package dev.pampa.mycloudgallery.ai.bridge

import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.gallery.AnalysisVisibilityBoundary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow

/** Un singolo tentativo di pubblicazione. Un ritiro resta valido anche dopo «Mostra».
 * Una nuova operazione risolve da capo la posizione e apre un ascolto nuovo. */
internal class MediaPublication(
  private val id: MediaId,
  private val photoOnly: Boolean,
  private val live: StateFlow<TimelineSnapshot?>,
  private val boundary: AnalysisVisibilityBoundary,
  private val draftOnly: Boolean,
  private val sessionOpen: () -> Boolean,
) : AutoCloseable {
  val withdrawn = CompletableDeferred<Unit>()
  private var position = -1
  private val registration = boundary.register {
    if (!authorized()) withdrawn.complete(Unit)
  }

  private fun authorized(): Boolean = runCatching {
    sessionOpen() && (if (draftOnly) boundary.canKeepDraft(id) else boundary.canPublish(id))
  }.getOrDefault(false)

  private fun matches(snapshot: TimelineSnapshot): Boolean =
    position in 0 until snapshot.size && snapshot.idAt(position) == id

  /** Su IO o Default. Se un arrivo ha spostato la cella si risolve di nuovo l'id.
   * In caso di cambi continui il tentativo si ritira e si puo' riprovare. */
  private fun present(): Boolean = runCatching {
    repeat(3) {
      val snapshot = live.value ?: return false
      val found = matches(snapshot) || run {
        position = snapshot.indexOf(id)
        matches(snapshot)
      }
      val allowed = found && (!photoOnly || snapshot.kindAt(position) != MediaKind.VIDEO)
      if (live.value === snapshot) return allowed
    }
    false
  }.getOrDefault(false)

  fun refresh(): Boolean {
    if (!withdrawn.isCompleted && authorized() && present() && authorized() && !withdrawn.isCompleted) return true
    withdrawn.complete(Unit)
    return false
  }

  /** Si puo' conservare la modifica in memoria. Per pubblicarla occorre un altro «Fine». */
  fun canRetry(): Boolean = withdrawn.isCompleted && present() && boundary.canKeepDraft(id) && sessionOpen()

  // In Room solo colonne puntuali. Una posizione dubbia annulla la transazione,
  // poi la risoluzione e l'eventuale ripetizione avvengono fuori dal lucchetto.
  private class PositionChanged : RuntimeException()

  suspend fun <T> register(block: suspend (stillAllowed: () -> Boolean) -> T?): T? {
    repeat(3) {
      if (!refresh()) return null
      try {
        return block {
          val snapshot = live.value
          if (snapshot == null || withdrawn.isCompleted || !authorized()) {
            withdrawn.complete(Unit)
            false
          } else {
            if (!matches(snapshot)) throw PositionChanged()
            val photo = !photoOnly || snapshot.kindAt(position) != MediaKind.VIDEO
            if (live.value !== snapshot) throw PositionChanged()
            photo && !withdrawn.isCompleted
          }
        }
      } catch (_: PositionChanged) {
        // La transazione precedente e' stata annullata.
      }
    }
    withdrawn.complete(Unit)
    return null
  }

  fun publish(update: () -> Boolean): Boolean {
    if (draftOnly) return false
    var started = false
    val published = boundary.publish(id) {
      started = true
      refresh() && update() && refresh()
    }
    if (!started) withdrawn.complete(Unit)
    return published
  }

  override fun close() {
    withdrawn.complete(Unit)
    registration.close()
  }
}
