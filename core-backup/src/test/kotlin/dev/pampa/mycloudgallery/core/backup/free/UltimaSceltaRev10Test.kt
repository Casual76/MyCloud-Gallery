package dev.pampa.mycloudgallery.core.backup.free

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceExclusion
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceFilter
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRun
import dev.pampa.mycloudgallery.core.backup.contract.FreeSpaceRunState
import dev.pampa.mycloudgallery.core.backup.contract.PhoneBytes
import dev.pampa.mycloudgallery.core.backup.contract.PhoneDenied
import dev.pampa.mycloudgallery.core.backup.contract.PhoneFile
import dev.pampa.mycloudgallery.core.backup.contract.PhoneOpen
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.metadata.contract.MediaBytes
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.nas.contract.NasEntry
import dev.pampa.mycloudgallery.core.nas.contract.NasMediaReader
import dev.pampa.mycloudgallery.core.nas.contract.NasResult
import dev.pampa.mycloudgallery.core.nas.contract.Purpose
import dev.pampa.mycloudgallery.core.nas.testing.NasContent
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test

/**
 * Revisione del 23/12 sulla 1.1.1: i modi in cui "Libera spazio" poteva ancora togliere il file sbagliato. L'ultimo sguardo al telefono viene dopo tutte le
 * attese sul NAS; "Annulla" chiude il giro subito, anche con una rilettura in corso; un giro di un'altra scelta non si ripresenta; un file che non e' la
 * copia del NAS esce da "al sicuro".
 */
class UltimaSceltaRev10Test {

  private val bench = FreeSpaceBench()

  private fun only(made: FreeSpaceBench.Made) = FreeSpaceFilter(selection = setOf(made.id), excludeRecentDays = 0)

  // --- 1. Il file cambia mentre il NAS risponde --------------------------------------------------------------------------------------

  /** Il motore con un NAS che, alla domanda numero [at] del controllo finale, fa in tempo a far cambiare il telefono. */
  private fun engineWhereNasIsSlow(at: Int, change: () -> Unit): SafeFreeSpace {
    val nas = bench.nas.reader
    var asked = 0
    return bench.engine(
      reader = object : NasMediaReader by nas {
        override suspend fun stat(share: String, path: SharePath, purpose: Purpose): NasResult<NasEntry?> {
          if (++asked == at) change()
          return nas.stat(share, path, purpose)
        }
      },
    )
  }

  @Test
  fun unFileSalvatoMentreIlNasRisponde_nonArrivaAlDialogo() = runTest {
    for (permanent in listOf(false, true)) {
      val made = List(3) { bench.safe(kind = MediaKind.VIDEO) }
      val run = bench.start(permanent = permanent)
      // Il primo file guardato cambia mentre si aspetta il NAS per l'ultimo.
      val first = bench.diary.items(run.id).first()
      val space = engineWhereNasIsSlow(at = 3) { bench.phone.rewrite(first.phone!!.mediaStoreId, NasContent.of(ByteArray(5_000) { 6 }), 3_000L) }
      val batch = checkNotNull(space.nextBatch(run))
      assertWithMessage("definitivo=$permanent").that(batch.items.map { it.phone }).doesNotContain(first.phone)
      assertThat(batch.items).hasSize(2)
      val done = space.recordOutcome(batch, bench.dialog(batch))
      // Lo si dice: due liberati, uno rimasto con il suo motivo.
      assertThat(done.freedItems).isEqualTo(2)
      assertThat(done.dropped).containsExactly(FreeSpaceExclusion.NOT_VERIFIED, 1)
      assertThat(bench.phone.ref(first.phone!!.mediaStoreId)).isNotNull()
      bench.phone.delete(first.phone!!.mediaStoreId)
      made.forEach { m -> bench.catalog.change(m.id) { it.copy(locations = it.locations.filterNot { l -> l.isPhone }) } }
    }
  }

  @Test
  fun unSoloFileSalvatoMentreIlNasRisponde_nessunDialogo() = runTest {
    val video = bench.safe(kind = MediaKind.VIDEO)
    val run = bench.start(permanent = true)
    val space = engineWhereNasIsSlow(at = 1) { bench.phone.rewrite(video.phoneId!!, NasContent.of(ByteArray(5_000) { 6 }), 3_000L) }
    assertThat(space.nextBatch(run)).isNull()
    assertThat(space.resume(run, Duration.ZERO).dropped).containsExactly(FreeSpaceExclusion.NOT_VERIFIED, 1)
    assertThat(bench.phone.ref(video.phoneId!!)).isNotNull()
  }

  // --- 2. "Annulla" e un'altra scelta -------------------------------------------------------------------------------------------------

  /** Una rilettura del telefono che non sente l'annullamento (un disco lento): finisce solo quando la si lascia finire. */
  private class SlowRead(bench: FreeSpaceBench) {
    val started = CompletableDeferred<Unit>()
    val finish = CompletableDeferred<Unit>()

    /** Le prove che non tornano non restano appese: la lettura si lascia finire comunque. */
    suspend fun <T> whileReading(block: suspend () -> T): T = try {
      block()
    } finally {
      finish.complete(Unit)
    }

    init {
      var first = true
      bench.phoneBytes = { real ->
        object : PhoneBytes by real {
          override suspend fun open(ref: PhoneRef): PhoneOpen {
            if (first) {
              first = false
              started.complete(Unit)
              withContext(NonCancellable) { finish.await() }
            }
            return real.open(ref)
          }
        }
      }
      bench.restart()
    }
  }

  @Test
  fun annullaChiudeIlGiroSubito_eLaLetturaCheFinisceDopoNonLoRiapre() = runTest {
    repeat(2) { bench.safe(kind = MediaKind.VIDEO) }
    val slow = SlowRead(bench)
    val (plan, tap) = bench.confirmed(permanent = true)
    val work = async { bench.space.verify(plan, tap, 1.hours) }
    slow.started.await()
    val id = bench.diary.runs().single().id

    slow.whileReading {
      // La lettura e' ancora ferma a meta': il giro e' gia' chiuso, nel diario.
      val closed = withTimeoutOrNull(5.seconds) { bench.space.abandon(id) }
      assertWithMessage("Annulla aspetta la rilettura").that(closed?.state).isEqualTo(FreeSpaceRunState.CANCELLED)
      assertThat(bench.diary.run(id)!!.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    }

    // La lettura finisce (nessuno l'ha fermata) e trova tutto chiuso: niente di pronto, nessun altro file letto.
    val end = work.await()
    assertThat(end.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(bench.diary.run(id)!!.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(bench.diary.items(id).map { it.state }.toSet()).containsExactly(FreeItemState.PLANNED)
    assertThat(bench.space.nextBatch(end)).isNull()
    assertThat(bench.space.active()).isNull()
    bench.restart()
    assertThat(bench.space.active()).isNull()
  }

  /** Chi annulla nei primi istanti non sa ancora il numero del giro: si chiude quello aperto. */
  @Test
  fun annullaDuranteLaPrimaLettura_senzaSapereQualeGiro() = runTest {
    bench.safe(kind = MediaKind.VIDEO)
    val slow = SlowRead(bench)
    val (plan, tap) = bench.confirmed()
    val work = async { bench.space.verify(plan, tap, 1.hours) }
    slow.started.await()
    slow.whileReading {
      assertThat(bench.space.abandon()?.state).isEqualTo(FreeSpaceRunState.CANCELLED)
      // La pagina che si riapre lo sa subito, senza aspettare la lettura.
      assertThat(withTimeoutOrNull(5.seconds) { bench.space.active(); true }).isTrue()
    }
    assertThat(work.await().state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(bench.space.abandon()).isNull()
  }

  /** Annullato mentre il lotto si ricontrolla sul NAS: il lotto non esce. */
  @Test
  fun annullatoDuranteLUltimoControllo_ilLottoNonEsce() = runTest {
    val video = bench.safe(kind = MediaKind.VIDEO)
    val run = bench.start(permanent = true)
    lateinit var space: SafeFreeSpace
    val nas = bench.nas.reader
    space = bench.engine(
      reader = object : NasMediaReader by nas {
        override suspend fun stat(share: String, path: SharePath, purpose: Purpose): NasResult<NasEntry?> {
          space.abandon()
          return nas.stat(share, path, purpose)
        }
      },
    )
    assertThat(space.nextBatch(run)).isNull()
    assertThat(bench.diary.items(run.id).single().state).isEqualTo(FreeItemState.VERIFIED)
    assertThat(bench.phone.ref(video.phoneId!!)).isNotNull()
  }

  /** Un lotto gia' nel dialogo quando il giro si chiude: la risposta di Android si registra lo stesso, il giro resta chiuso. */
  @Test
  fun laRispostaDiUnLottoGiaNelDialogoSiRegistraAncheAGiroChiuso() = runTest {
    bench.safe(kind = MediaKind.VIDEO)
    val run = bench.start()
    val batch = checkNotNull(bench.space.nextBatch(run))
    bench.space.abandon()
    val done = bench.space.recordOutcome(batch, bench.dialog(batch))
    assertThat(done.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(done.freedItems).isEqualTo(1)
    assertThat(bench.trackingViolations(settled = true)).isEmpty()
  }

  private suspend fun ready(made: FreeSpaceBench.Made): FreeSpaceRun =
    bench.start(only(made), permanent = true).also { assertThat(it.state).isEqualTo(FreeSpaceRunState.READY) }

  @Test
  fun unAltraSceltaChiudeIlGiroRimastoPronto() = runTest {
    val a = bench.safe(kind = MediaKind.VIDEO)
    val b = bench.safe()
    val run = ready(a)
    // La stessa scelta lo ritrova.
    assertThat(bench.space.closeOthers(setOf(a.id))).isNull()
    assertThat(bench.space.active()?.id).isEqualTo(run.id)
    // Un'altra lo chiude.
    assertThat(bench.space.closeOthers(setOf(b.id))?.state).isEqualTo(FreeSpaceRunState.CANCELLED)
    assertThat(bench.space.active()).isNull()
    assertThat(bench.space.nextBatch(run)).isNull()
  }

  /** Dopo la morte del processo la selezione non si sa piu': contano le copie del giro. */
  @Test
  fun dopoLaMorteDelProcessoUnAltraSceltaChiudeIlGiroRimastoPronto() = runTest {
    val a = bench.safe(kind = MediaKind.VIDEO)
    val b = bench.safe()
    val run = ready(a)
    bench.restart()
    assertThat(bench.space.closeOthers(setOf(a.id))).isNull()
    assertThat(bench.space.active()?.id).isEqualTo(run.id)
    // Scegliere A e B e' un'altra scelta: il giro della sola A non la rappresenta.
    assertThat(bench.space.closeOthers(setOf(a.id, b.id))?.id).isEqualTo(run.id)
    assertThat(bench.space.active()).isNull()
    assertThat(bench.space.nextBatch(run)).isNull()
  }

  /** Un giro lasciato pronto dalla 1.1.0 (che non rileggeva il telefono) per A, e poi la scelta di B. */
  @Test
  fun unGiroProntoDella110NonSiRipresentaAlPostoDiUnAltraScelta() = runTest {
    val a = bench.safe(kind = MediaKind.VIDEO)
    val b = bench.safe()
    val old = ready(a)
    bench.diary.update(bench.diary.run(old.id)!!, bench.diary.items(old.id).map { it.copy(phoneRead = false) })
    bench.restart()
    bench.space.closeOthers(setOf(b.id))
    assertThat(bench.space.active()).isNull()
    val batch = checkNotNull(bench.space.nextBatch(ready(b)))
    assertThat(batch.items.map { it.mediaId }).containsExactly(b.id)
  }

  // --- 3. "Al sicuro" dopo una differenza trovata -------------------------------------------------------------------------------------

  @Test
  fun ilCatalogoVieneASapereCheCosaHaDettoLaRilettura() = runTest {
    val different = bench.safe(kind = MediaKind.VIDEO)
    bench.phone.growSilently(different.phoneId!!, NasContent.of(ByteArray(4_096) { 9 }))
    val same = bench.safe(kind = MediaKind.VIDEO)
    bench.start()
    assertThat(bench.catalog.phoneCopies).containsExactly(different.phoneLocation to false, same.phoneLocation to true)
    // Il piano dopo non lo propone piu' come cosa da liberare.
    assertThat(bench.space.plan(FreeSpaceFilter()).items.map { it.mediaId }).containsExactly(same.id)
  }

  @Test
  fun ancheUnFileCheNonSiLegge() = runTest {
    val video = bench.safe(kind = MediaKind.VIDEO)
    bench.phoneBytes = { real ->
      object : PhoneBytes by real {
        override suspend fun open(ref: PhoneRef): PhoneOpen = when (val opened = real.open(ref)) {
          is PhoneOpen.Opened -> PhoneOpen.Opened(PhoneFile(Broken(opened.file.bytes), opened.file.stamp))
          else -> opened
        }
      }
    }
    bench.restart()
    bench.start()
    assertThat(bench.catalog.phoneCopies).containsExactly(video.phoneLocation to null)
  }

  /** Revisione 17: un permesso che manca non dice niente del file. Non si tocca il segno, e il file resta sul telefono. */
  @Test
  fun unPermessoCheMancaNonDiceNienteDelFile() = runTest {
    bench.safe(kind = MediaKind.VIDEO)
    bench.safe()
    for (reason in PhoneDenied.entries) {
      bench.phoneBytes = { real ->
        object : PhoneBytes by real {
          override suspend fun open(ref: PhoneRef): PhoneOpen = PhoneOpen.Denied(reason)
        }
      }
      bench.restart()
      val run = bench.start()
      assertThat(run.dropped).containsExactly(FreeSpaceExclusion.PHONE_NOT_READ, 2)
      assertThat(bench.space.nextBatch(run)).isNull()
      assertThat(bench.catalog.phoneCopies).isEmpty()
    }
  }

  private class Broken(private val real: MediaBytes) : MediaBytes by real {
    override suspend fun read(range: LongRange): ByteArray = throw IOException("memoria rovinata")
  }
}
