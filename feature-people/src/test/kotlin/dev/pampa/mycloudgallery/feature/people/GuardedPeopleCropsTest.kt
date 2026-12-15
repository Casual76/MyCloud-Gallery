package dev.pampa.mycloudgallery.feature.people

import android.app.Application
import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.faces.contract.FaceCropGate
import dev.pampa.mycloudgallery.core.model.FaceLocator
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.people.contract.PeopleCrops
import dev.pampa.mycloudgallery.feature.people.crops.ByteLru
import dev.pampa.mycloudgallery.feature.people.crops.GuardedPeopleCrops
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.google.common.truth.Truth.assertWithMessage

/**
 * I ritagli dei volti (Fase 8, P9; D25, D28, §2.6 "Copertine e ritagli", E-F38): il cancello prima di ogni ritaglio (un media nascosto un attimo fa non da' una
 * copertina, nemmeno dalla memoria) e la cache **solo in memoria** (LRU da 24 MB, 12 MB con poca memoria: Wave A4). `NoDiskSourcesTest` prova che non c'e' nessun file; qui si prova il
 * comportamento.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class GuardedPeopleCropsTest {

  private val faces: List<FaceLocator> = PeopleFixture().faces.map { it.locator }

  /** Il cancello che si apre e si chiude a comando, e quante volte e' stato chiesto. */
  private class Gate(@Volatile var open: Boolean = true) : FaceCropGate {
    val asked = AtomicInteger()

    override suspend fun mayShow(face: FaceLocator): Boolean {
      asked.incrementAndGet()
      return open
    }
  }

  private class Counting(private val bitmap: (Int) -> Bitmap?) : PeopleCrops {
    val calls = AtomicInteger()

    override suspend fun crop(face: FaceLocator, sizePx: Int): Bitmap? {
      calls.incrementAndGet()
      return bitmap(sizePx)
    }
  }

  private fun square(px: Int): Bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)

  @Test
  fun conIlCancelloChiuso_nonSiRitagliaNiente() = runBlocking {
    val gate = Gate(open = false)
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, gate)
    assertThat(crops.crop(faces[0], 96)).isNull()
    assertThat(source.calls.get()).isEqualTo(0) // il ritaglio non e' nemmeno cominciato
    assertThat(crops.cachedBytes).isEqualTo(0)
  }

  @Test
  fun conIlCancelloAperto_ilRitaglioSiFaUnaVoltaSola() = runBlocking {
    val gate = Gate()
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, gate)
    val first = crops.crop(faces[0], 96)!!
    val second = crops.crop(faces[0], 96)!!
    assertThat(second).isSameInstanceAs(first)
    assertThat(source.calls.get()).isEqualTo(1)
    // Il cancello si chiede prima del ritaglio, dopo la decodifica (WA-Fix-1, B4) e di nuovo con l'immagine in cache.
    assertThat(gate.asked.get()).isEqualTo(3)
    assertThat(crops.cachedBytes).isEqualTo(first.allocationByteCount.toLong())
  }

  /** D28: il media e' stato nascosto dopo il primo ritaglio; il ritaglio che e' in memoria non esce piu' e si toglie. */
  @Test
  fun unMediaNascostoDopo_ilRitaglioInMemoriaNonEsce() = runBlocking {
    val gate = Gate()
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, gate)
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    assertThat(crops.cachedBytes).isGreaterThan(0)
    gate.open = false
    assertThat(crops.crop(faces[0], 96)).isNull()
    assertThat(crops.cachedBytes).isEqualTo(0)
    gate.open = true // lo mostra di nuovo: si ritaglia da capo, non torna da dove non c'e'
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    assertThat(source.calls.get()).isEqualTo(2)
  }

  @Test
  fun misureDiverseSonoRitagliDiversi_eUnaFonteVuotaNonSiRicorda() = runBlocking {
    val source = Counting { if (it == 96) square(it) else null }
    val crops = GuardedPeopleCrops(source, Gate())
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    assertThat(crops.crop(faces[0], 192)).isNull()
    assertThat(crops.crop(faces[0], 192)).isNull()
    assertThat(source.calls.get()).isEqualTo(3) // il 96 una volta, il 192 due: il vuoto non entra in cache
  }

  @Test
  fun lacacheNonSuperaMaiIlTetto_eSiSvuota() = runBlocking {
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, Gate())
    // Wave A4: 384x384 e 512x512 a 4 byte = 576 KiB + 1 MiB: venti volti in due gradini sono circa 31 MiB, oltre il tetto di 24.
    for (face in faces) for (size in listOf(384, 512)) crops.crop(face, size)
    assertThat(faces.size * (384 * 384 + 512 * 512) * 4L).isGreaterThan(GuardedPeopleCrops.CACHE_BYTES)
    assertThat(crops.cachedBytes).isAtMost(GuardedPeopleCrops.CACHE_BYTES)
    assertThat(crops.cachedBytes).isGreaterThan(0)
    val before = crops.clears.value
    crops.clear()
    assertThat(crops.cachedBytes).isEqualTo(0)
    // CU-19 (fase H, giro 3): chi tiene una copia dei ritagli (le Raccolte) lo sa e la butta.
    assertThat(crops.clears.value).isEqualTo(before + 1)
  }

  /** La sorgente che si ferma dentro il ritaglio finche' la prova non la lascia andare. */
  private class Barrier(private val px: Int) : PeopleCrops {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val calls = AtomicInteger()

    override suspend fun crop(face: FaceLocator, sizePx: Int): Bitmap? {
      calls.incrementAndGet()
      entered.complete(Unit)
      release.await()
      return Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    }
  }

  /**
   * I6: svuotare per memoria non e' una revoca e non fa ritagliare nessuno: la cache si svuota, [GuardedPeopleCrops.clears] non cambia (le Raccolte
   * tengono i loro volti) e la sorgente non parte. Un ritaglio chiesto dopo si serve subito, come prima.
   */
  @Test
  fun svuotarePerMemoria_nonRevoca_eNonFaRitagliare() = runBlocking {
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, Gate())
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    val before = crops.clears.value
    crops.trim()
    crops.trim()
    assertThat(crops.cachedBytes).isEqualTo(0)
    assertThat(crops.clears.value).isEqualTo(before)
    assertWithMessage("lo svuotamento non fa partire la sorgente").that(crops.produced).isEqualTo(1)
    assertThat(source.calls.get()).isEqualTo(1)
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    assertThat(source.calls.get()).isEqualTo(2)
    assertThat(crops.produced).isEqualTo(2)
  }

  /**
   * CG-I1-02: uno svuotamento per memoria mentre la sorgente lavora (l'app va in secondo piano a meta' ritaglio). Il ritaglio torna a chi l'ha
   * chiesto (vale), ma non rientra nella cache liberata: la richiesta dopo lo rifa' dalla sorgente, e solo quella riempie la cache.
   */
  @Test
  fun unoSvuotamentoDuranteIlRitaglio_nonRiempieLaCache() = runTest {
    val source = Barrier(96)
    val crops = GuardedPeopleCrops(source, Gate())
    val before = crops.clears.value
    val job = async { crops.crop(faces[0], 96) }
    runCurrent()
    assertThat(source.entered.isCompleted).isTrue()
    crops.trim()
    source.release.complete(Unit)
    runCurrent()
    assertThat(job.await()).isNotNull()
    assertWithMessage("CG-I1-02: la cache liberata resta libera").that(crops.cachedBytes).isEqualTo(0)
    assertThat(crops.clears.value).isEqualTo(before)
    val next = async { crops.crop(faces[0], 96) }
    runCurrent()
    assertThat(next.await()).isNotNull()
    assertThat(source.calls.get()).isEqualTo(2)
    assertThat(crops.cachedBytes).isGreaterThan(0)
  }

  /**
   * CG-I1-02: una revoca vera (cancellazione, Persone spenta) mentre la sorgente lavora: il ritaglio non torna a nessuno e non entra in cache (la
   * privacy prima del segnaposto; CG-I1-05 resta un limite noto, docs/decisioni.md).
   */
  @Test
  fun unaRevocaDuranteIlRitaglio_nonTornaANessuno() = runTest {
    val source = Barrier(96)
    val crops = GuardedPeopleCrops(source, Gate())
    val job = async { crops.crop(faces[0], 96) }
    runCurrent()
    assertThat(source.entered.isCompleted).isTrue()
    crops.clear()
    source.release.complete(Unit)
    runCurrent()
    assertThat(job.await()).isNull()
    assertThat(crops.cachedBytes).isEqualTo(0)
  }

  @Test
  fun iLimitiDellaCacheSonoQuelliDelProgetto() {
    // Wave A4 (Audit P4 2.4): 24 MB, 12 MB sui telefoni con poca memoria.
    assertThat(GuardedPeopleCrops.CACHE_BYTES).isEqualTo(24L * 1024 * 1024)
    assertThat(GuardedPeopleCrops.CACHE_BYTES_LOW).isEqualTo(12L * 1024 * 1024)
    assertThat(GuardedPeopleCrops.cacheBytesFor(lowMemory = false)).isEqualTo(GuardedPeopleCrops.CACHE_BYTES)
    assertThat(GuardedPeopleCrops.cacheBytesFor(lowMemory = true)).isEqualTo(GuardedPeopleCrops.CACHE_BYTES_LOW)
  }

  @Test
  fun unTettoPiuBassoSiRispetta() = runBlocking {
    val crops = GuardedPeopleCrops(Counting { square(it) }, Gate(), cacheBytes = GuardedPeopleCrops.CACHE_BYTES_LOW)
    for (face in faces) for (size in listOf(384, 512)) crops.crop(face, size)
    assertThat(crops.cachedBytes).isAtMost(GuardedPeopleCrops.CACHE_BYTES_LOW)
    assertThat(crops.cachedBytes).isGreaterThan(0)
  }

  /** Wave A4: le taglie vanno a gradini; due avatar di poco diversi usano lo stesso ritaglio, e la sorgente lo fa alla taglia del gradino. */
  @Test
  fun taglieVicine_unSoloRitaglioAlGradino() = runBlocking {
    val asked = java.util.Collections.synchronizedList(ArrayList<Int>())
    val source = Counting { px -> asked += px; square(px) }
    val crops = GuardedPeopleCrops(source, Gate())
    val a = crops.crop(faces[0], 132)!!
    val b = crops.crop(faces[0], 144)!!
    assertThat(b).isSameInstanceAs(a)
    assertThat(asked).containsExactly(192)
    assertThat(a.width).isEqualTo(192)
    assertThat(GuardedPeopleCrops.bucketOf(1)).isEqualTo(64)
    assertThat(GuardedPeopleCrops.bucketOf(96)).isEqualTo(96)
    assertThat(GuardedPeopleCrops.bucketOf(97)).isEqualTo(128)
    assertThat(GuardedPeopleCrops.bucketOf(256)).isEqualTo(256)
    assertThat(GuardedPeopleCrops.bucketOf(384)).isEqualTo(384)
    assertThat(GuardedPeopleCrops.bucketOf(1025)).isEqualTo(1280)
    assertThat(crops.crop(faces[0], 0)).isNull()
  }

  /**
   * Un cancello con il percorso rapido, come quello vero: [cellsOf] e' il cancello intero (le letture delle celle del volto e della Libreria), [still]
   * il percorso rapido (l'istantanea in memoria e il filtro finale dei Nascosti) che dice quali celle note sono ancora mostrabili.
   */
  private class FastGate(var cellsOf: Set<MediaId>, var still: (Set<MediaId>) -> Set<MediaId>) : FaceCropGate {
    val full = AtomicInteger()
    val fast = AtomicInteger()

    override suspend fun mayShow(face: FaceLocator): Boolean = shownCells(face).isNotEmpty()

    override suspend fun shownCells(face: FaceLocator): Set<MediaId> {
      full.incrementAndGet()
      return cellsOf
    }

    override suspend fun stillShown(face: FaceLocator, cells: Set<MediaId>): Set<MediaId> {
      fast.incrementAndGet()
      return still(cells)
    }
  }

  /**
   * Wave A4 (Audit P4 2.4): un ritaglio in memoria non rifa' il cancello intero a ogni avatar: basta il percorso rapido con le celle note, e le celle
   * escono con il ritaglio (una sola passata per le Raccolte).
   */
  @Test
  fun inMemoria_bastaIlPercorsoRapido_eLeCelleEsconoColRitaglio() = runBlocking {
    val cell = MediaId("00000000-0000-4000-8000-000000000007")
    val gate = FastGate(setOf(cell)) { it }
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, gate)
    val first = crops.shown(faces[0], 96)!!
    assertThat(first.origins).containsExactly(cell)
    // Prima del ritaglio e dopo la decodifica (WA-Fix-1, B4).
    assertThat(gate.full.get()).isEqualTo(2)
    repeat(10) { assertThat(crops.crop(faces[0], 96)).isSameInstanceAs(first.bitmap) }
    assertWithMessage("il cancello intero non si rifa' per un ritaglio in memoria").that(gate.full.get()).isEqualTo(2)
    assertThat(gate.fast.get()).isEqualTo(10)
    assertThat(source.calls.get()).isEqualTo(1)
  }

  /**
   * D28 con il percorso rapido: il media e' stato nascosto (il filtro finale dei Nascosti lo toglie dalle celle note). Il percorso rapido non sa dire,
   * il cancello intero decide (rifiuta): il ritaglio in memoria non esce e si toglie. Mai servito dalla cache senza il filtro finale.
   */
  @Test
  fun inMemoria_unMediaNascostoNonEsce_neanchePerIlPercorsoRapido() = runBlocking {
    val cell = MediaId("00000000-0000-4000-8000-000000000007")
    val gate = FastGate(setOf(cell)) { it }
    val crops = GuardedPeopleCrops(Counting { square(it) }, gate)
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    gate.still = { emptySet() }
    gate.cellsOf = emptySet()
    assertThat(crops.crop(faces[0], 96)).isNull()
    assertThat(gate.full.get()).isEqualTo(3)
    assertThat(crops.cachedBytes).isEqualTo(0)
  }

  /** Le celle note escono dall'istantanea (un raggruppamento nuovo): il percorso rapido non sa dire, il cancello intero trova le celle nuove. */
  @Test
  fun inMemoria_celleCambiate_ilCancelloInteroLeRitrova() = runBlocking {
    val old = MediaId("00000000-0000-4000-8000-000000000007")
    val moved = MediaId("00000000-0000-4000-8000-000000000008")
    val gate = FastGate(setOf(old)) { known -> known.filterTo(HashSet()) { it == moved } }
    val source = Counting { square(it) }
    val crops = GuardedPeopleCrops(source, gate)
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    gate.cellsOf = setOf(moved)
    assertThat(crops.shown(faces[0], 96)!!.origins).containsExactly(moved)
    assertThat(gate.full.get()).isEqualTo(3)
    // Le celle nuove sono quelle che il percorso rapido ricontrolla da qui in poi.
    assertThat(crops.shown(faces[0], 96)!!.origins).containsExactly(moved)
    assertThat(gate.full.get()).isEqualTo(3)
    assertThat(source.calls.get()).isEqualTo(1)
  }

  /** Una revoca mentre il percorso rapido lavora: il ritaglio in memoria non torna. */
  @Test
  fun inMemoria_unaRevocaDuranteIlPercorsoRapido_nonTorna() = runBlocking {
    val cell = MediaId("00000000-0000-4000-8000-000000000007")
    lateinit var crops: GuardedPeopleCrops
    var revoke = false
    val gate = FastGate(setOf(cell)) { known -> if (revoke) crops.clear(); known }
    crops = GuardedPeopleCrops(Counting { square(it) }, gate)
    assertThat(crops.crop(faces[0], 96)).isNotNull()
    revoke = true
    assertThat(crops.crop(faces[0], 96)).isNull()
  }

  /**
   * WA-Fix-1 (B4): la foto si nasconde **mentre** la sorgente decodifica (l'originale del telefono e' lento). Il cancello si richiede dopo la decodifica:
   * il ritaglio non torna a chi l'aveva chiesto e non entra in cache; mostrata di nuovo, si ritaglia da capo.
   */
  @Test
  fun unaFotoNascostaDuranteUnaDecodificaLenta_nonEsceENonEntraInCache() = runTest {
    val gate = Gate()
    val source = Barrier(96)
    val crops = GuardedPeopleCrops(source, gate)
    val job = async { crops.crop(faces[0], 96) }
    runCurrent()
    assertThat(source.entered.isCompleted).isTrue()
    gate.open = false
    source.release.complete(Unit)
    runCurrent()
    assertThat(job.await()).isNull()
    assertThat(crops.cachedBytes).isEqualTo(0)
    gate.open = true
    val again = async { crops.crop(faces[0], 96) }
    runCurrent()
    assertThat(again.await()).isNotNull()
    assertThat(source.calls.get()).isEqualTo(2)
  }

  /** WA-Fix-1 (B4): dopo la decodifica valgono le celle di adesso (quelle che la cache ricordera'), non quelle di prima. */
  @Test
  fun dopoLaDecodificaValgonoLeCelleDiAdesso() = runTest {
    val before = MediaId("00000000-0000-4000-8000-000000000007")
    val now = MediaId("00000000-0000-4000-8000-000000000008")
    val gate = FastGate(setOf(before)) { it }
    val source = Barrier(96)
    val crops = GuardedPeopleCrops(source, gate)
    val job = async { crops.shown(faces[0], 96) }
    runCurrent()
    gate.cellsOf = setOf(now)
    source.release.complete(Unit)
    runCurrent()
    assertThat(job.await()!!.origins).containsExactly(now)
  }

  /** WA-Fix-1 (B4): un percorso rapido che dice celle **non note** non allarga il permesso: valgono solo quelle da cui il ritaglio era mostrabile. */
  @Test
  fun inMemoria_ilPercorsoRapidoNonAllargaLeCelle() = runBlocking {
    val known = MediaId("00000000-0000-4000-8000-000000000007")
    val stranger = MediaId("00000000-0000-4000-8000-000000000009")
    val gate = FastGate(setOf(known)) { setOf(stranger) }
    val crops = GuardedPeopleCrops(Counting { square(it) }, gate)
    assertThat(crops.shown(faces[0], 96)!!.origins).containsExactly(known)
    // Il percorso rapido risponde con una cella che non c'era: non vale, decide il cancello intero.
    assertThat(crops.shown(faces[0], 96)!!.origins).containsExactly(known)
    assertThat(gate.full.get()).isEqualTo(3)
  }

  @Test
  fun byteLru_togliePrimoIlMenoUsato() {
    val cache = ByteLru<String, String>(maxBytes = 10) { it.length }
    cache.put("a", "1234")
    cache.put("b", "1234")
    assertThat(cache.get("a")).isEqualTo("1234") // "a" e' ora il piu' usato
    cache.put("c", "1234") // 12 byte: esce "b"
    assertThat(cache.get("b")).isNull()
    assertThat(cache.get("a")).isNotNull()
    assertThat(cache.get("c")).isNotNull()
    assertThat(cache.weight).isEqualTo(8)
    assertThat(cache.size).isEqualTo(2)
  }

  @Test
  fun byteLru_unValorePiuGrossoDelTettoNonEntra_eSostituireNonDoppiaIlPeso() {
    val cache = ByteLru<String, String>(maxBytes = 10) { it.length }
    cache.put("big", "x".repeat(11))
    assertThat(cache.size).isEqualTo(0)
    cache.put("a", "12345")
    cache.put("a", "123") // sostituisce
    assertThat(cache.weight).isEqualTo(3)
    cache.put("a", "x".repeat(11)) // non entra, e il vecchio valore sotto la stessa chiave esce
    assertThat(cache.get("a")).isNull()
    assertThat(cache.weight).isEqualTo(0)
    cache.put("k", "12")
    assertThat(cache.remove("k")).isEqualTo("12")
    assertThat(cache.weight).isEqualTo(0)
    cache.put("z", "12")
    cache.clear()
    assertThat(cache.size).isEqualTo(0)
    assertThat(cache.weight).isEqualTo(0)
  }

  @Test
  fun byteLru_unTettoNonPositivoNonSiCrea() {
    assertThrows(IllegalArgumentException::class.java) { ByteLru<String, String>(0) { it.length } }
  }
}
