package dev.pampa.mycloudgallery.backup

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupSummary
import dev.pampa.mycloudgallery.core.backup.contract.ExistingCopiesState
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * P1 (revisione di Wave A): il percorso rapido del riepilogo del primo backup (`BackupGraph.firstBackupSummary`) rispetta BS3-1 come `summary`.
 * Generazione della cache e parti si leggono prima di `live` (che sospende: rilegge le regole) e si ricontrollano dopo ([refreshedIfUnchanged]):
 * se intanto `start` ha svuotato la cache o cambiato le parti, il riepilogo in cache e' di prima e non si restituisce.
 */
class CachedSummaryRecheckTest {

  private val minute = 60_000L
  private val cached = BackupSummary.EMPTY.copy(existing = ExistingCopiesState(privateAreaScanned = false, similarPending = 0))

  /** Le parti del backup: conta solo l'identita'. */
  private class Parts

  /** `live` fermo a una barriera: [entered] quando comincia, poi aspetta [release] e mette il motivo dell'attesa. */
  private class BarrierLive {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    suspend fun live(state: ExistingCopiesState): ExistingCopiesState {
      entered.complete(Unit)
      release.await()
      return state.copy(heldBy = WaitReason.NEXT_RUN)
    }
  }

  @Test
  fun senzaCambiamentiIlRiepilogoInCacheEsceConLeCopieDiAdesso() = runBlocking<Unit> {
    val cache = SummaryCache(minute)
    val parts = Parts()
    val result = refreshedIfUnchanged(cached, cache, cache.generation(), parts, partsNow = { parts }) { it.copy(heldBy = WaitReason.NEXT_RUN) }
    assertThat(result).isNotNull()
    assertThat(result!!.existing.heldBy).isEqualTo(WaitReason.NEXT_RUN)
  }

  @Test
  fun laCacheSvuotataMentreLiveSospendeNonDaIlRiepilogoDiPrima() = runBlocking<Unit> {
    val cache = SummaryCache(minute)
    cache.put("k", 0, cached)
    val parts = Parts()
    val generation = cache.generation()
    val live = BarrierLive()
    val pending = async(start = CoroutineStart.UNDISPATCHED) {
      refreshedIfUnchanged(cached, cache, generation, parts, partsNow = { parts }, live = live::live)
    }
    live.entered.await()
    // `start` svuota la cache (un'altra area, il NAS che va e viene) mentre `live` rilegge le regole.
    cache.clear()
    live.release.complete(Unit)
    assertThat(pending.await()).isNull()
  }

  @Test
  fun lePartiCambiateMentreLiveSospendeNonDannoIlRiepilogoDiPrima() = runBlocking<Unit> {
    val cache = SummaryCache(minute)
    val before = Parts()
    var current: Parts? = before
    val live = BarrierLive()
    val pending = async(start = CoroutineStart.UNDISPATCHED) {
      refreshedIfUnchanged(cached, cache, cache.generation(), before, partsNow = { current }, live = live::live)
    }
    live.entered.await()
    // `start` ricostruisce le parti (stessa generazione della cache: conta l'identita' delle parti).
    current = Parts()
    live.release.complete(Unit)
    assertThat(pending.await()).isNull()

    // E senza parti affatto (il NAS non c'e' piu'): niente riepilogo di prima nemmeno cosi'.
    current = before
    val gone = BarrierLive()
    val again = async(start = CoroutineStart.UNDISPATCHED) {
      refreshedIfUnchanged(cached, cache, cache.generation(), before, partsNow = { current }, live = gone::live)
    }
    gone.entered.await()
    current = null
    gone.release.complete(Unit)
    assertThat(again.await()).isNull()
  }
}
