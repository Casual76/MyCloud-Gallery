package dev.pampa.mycloudgallery.ai

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.integration.Attese
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Test

/**
 * Cantiere 5B: il turno delle inferenze pesanti (`cpuIntensive`). Il calcolo AI (440M) e quello dei volti (YuNet, SFace) non girano **mai** insieme:
 * chi arriva secondo aspetta al piu' l'attesa data e poi rinuncia senza eseguire niente; il turno si lascia sempre (anche con un errore).
 */
class CpuIntensiveTest {

  @Test
  fun dueLavoriPesantiNonGiranoMaiInsieme() = runBlocking {
    val turns = CpuTurns()
    val inside = AtomicInteger()
    val maxInside = AtomicInteger()
    val ran = AtomicInteger()
    // Su thread veri: 16 richieste da AI e volti che si contendono il turno.
    List(16) { n ->
      async(Dispatchers.Default) {
        val owner = if (n % 2 == 0) CpuTurns.AI else CpuTurns.FACES
        turns.withTurn(owner, 30.seconds) {
          val now = inside.incrementAndGet()
          maxInside.accumulateAndGet(now) { a, b -> maxOf(a, b) }
          assertThat(turns.holder).isEqualTo(owner)
          delay(5)
          yield()
          inside.decrementAndGet()
          ran.incrementAndGet()
        }
      }
    }.awaitAll()
    assertThat(maxInside.get()).isEqualTo(1)
    assertThat(ran.get()).isEqualTo(16)
    assertThat(turns.busy).isFalse()
    assertThat(turns.holder).isNull()
  }

  @Test
  fun chiTrovaIlTurnoOccupatoOltreLAttesaRinunciaSenzaEseguire() = runTest {
    val turns = CpuTurns()
    val holding = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val ai = launch { turns.withTurn(CpuTurns.AI, Duration.ZERO) { holding.complete(Unit); release.await() } }
    holding.await()
    var facesRan = false
    val faces = turns.withTurn(CpuTurns.FACES, 20.seconds) { facesRan = true }
    assertThat(faces).isEqualTo(Turn.Busy)
    assertThat(facesRan).isFalse()
    assertThat(turns.holder).isEqualTo(CpuTurns.AI)
    // Senza attesa: subito occupato.
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { 1 }).isEqualTo(Turn.Busy)
    release.complete(Unit)
    ai.join()
    // Libero: il turno passa.
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { 7 }).isEqualTo(Turn.Ran(7))
  }

  @Test
  fun chiAspettaDentroLAttesaPrendeIlTurnoAppenaSiLibera() = runTest {
    val turns = CpuTurns()
    val holding = CompletableDeferred<Unit>()
    val ai = launch {
      turns.withTurn(CpuTurns.AI, Duration.ZERO) {
        holding.complete(Unit)
        delay(5.seconds)
      }
    }
    holding.await()
    val faces = turns.withTurn(CpuTurns.FACES, CpuTurns.BACKGROUND_WAIT) { "volti" }
    assertThat(faces).isEqualTo(Turn.Ran("volti"))
    ai.join()
  }

  /**
   * Review Wave 2 (M8): chi ha rinunciato (attesa finita, riprova fra 2 minuti) trova il turno libero al giro dopo: l'altro lavoro, alla sua tappa
   * successiva, glielo cede **una volta**. Prima chi finiva una tappa ripartiva subito e l'altro trovava quasi sempre il turno occupato.
   */
  @Test
  fun chiHaRinunciatoTrovaIlTurnoAlGiroDopo_lAltroGlieloCedeUnaVolta() = runTest {
    val turns = CpuTurns()
    val holding = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val faces = launch { turns.withTurn(CpuTurns.FACES, Duration.ZERO) { holding.complete(Unit); release.await() } }
    holding.await()
    assertThat(turns.withTurn(CpuTurns.AI, CpuTurns.BACKGROUND_WAIT) { 1 }).isEqualTo(Turn.Busy)
    release.complete(Unit)
    faces.join()
    // La tappa dopo dei Volti cede il turno all'AI, senza eseguire niente.
    var facesRan = false
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { facesRan = true }).isEqualTo(Turn.Busy)
    assertThat(facesRan).isFalse()
    // L'AI, quando riprova, lo trova libero; poi i Volti ripartono (ceduto una volta sola).
    assertThat(turns.withTurn(CpuTurns.AI, Duration.ZERO) { 3 }).isEqualTo(Turn.Ran(3))
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { 4 }).isEqualTo(Turn.Ran(4))
  }

  /** M8: se chi ha rinunciato non torna (lavoro spento), l'altro perde una sola tappa: il segno si toglie quando cede. */
  @Test
  fun seChiHaRinunciatoNonTornaSiCedeUnaVoltaSola() = runTest {
    val turns = CpuTurns()
    val holding = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val faces = launch { turns.withTurn(CpuTurns.FACES, Duration.ZERO) { holding.complete(Unit); release.await() } }
    holding.await()
    assertThat(turns.withTurn(CpuTurns.AI, Duration.ZERO) { 1 }).isEqualTo(Turn.Busy)
    release.complete(Unit)
    faces.join()
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { 2 }).isEqualTo(Turn.Busy)
    assertThat(turns.withTurn(CpuTurns.FACES, Duration.ZERO) { 3 }).isEqualTo(Turn.Ran(3))
  }

  @Test
  fun ilTurnoSiLasciaAncheConUnErroreOUnAnnullamento() = runBlocking {
    val turns = CpuTurns()
    val failure = runCatching { turns.withTurn(CpuTurns.AI, Duration.ZERO) { error("guasto del motore") } }
    assertThat(failure.isFailure).isTrue()
    assertThat(turns.busy).isFalse()

    val started = CompletableDeferred<Unit>()
    val job = launch(Dispatchers.Default) { turns.withTurn(CpuTurns.FACES, Duration.ZERO) { started.complete(Unit); delay(60_000) } }
    started.await()
    job.cancel()
    job.join()
    assertThat(turns.busy).isFalse()
    assertThat(withTimeout(Attese.TETTO) { turns.withTurn(CpuTurns.AI, 100.milliseconds) { true } }).isEqualTo(Turn.Ran(true))
  }

  @Test
  fun leRichiesteDellUtenteAspettanoDiPiu_maSempreDentroLaFinestraDiAndroid() {
    assertThat(CpuTurns.waitFor(user = true)).isGreaterThan(CpuTurns.waitFor(user = false))
    // La tappa dura 8 minuti e la finestra di un lavoro circa 10: l'attesa piu' lunga sta nei 2 minuti che restano.
    assertThat(CpuTurns.USER_WAIT).isAtMost(2.minutes)
  }

  @Test
  fun ilTurnoDelProcessoEUnoSolo() {
    assertThat(CpuIntensive).isSameInstanceAs(CpuIntensive)
  }

}
