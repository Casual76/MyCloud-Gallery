package dev.pampa.mycloudgallery.core.places

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.places.dataset.Mcgp1
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Wave A4: la ricerca dei nomi confronta i byte UTF-8 dentro il file, senza copiarli in un `ByteArray` ne' farne una `String` per ogni luogo. Stesse risposte del
 * confronto di prima (sulla `String` decodificata) anche con accenti, apostrofi tipografici, ideogrammi e caratteri fuori dal piano di base, e nessuna allocazione
 * che cresca col numero dei nomi.
 */
class Mcgp1Utf8MatchTest {

  private val names = listOf(
    "Firenze", "Reykjavík", "Saint-Étienne", "L'Aquila", "Città di Castello", "Sant’Anna di Stazzema", "Łódź", "東京", "São Paulo",
    "Ærøskøbing", "İstanbul", "𝔸lpha 😀 Beta", "Ünye-Ordu", "a", "Ville d'Avray", "Nové Město na Moravě", "Ελλάδα", "Москва",
  )

  private val queries = listOf(
    "f", "fir", "firenze", "firenzex", "rey", "reykjavik", "etienne", "saint", "aquila", "l'aq", "castello", "di", "anna", "stazzema", "lodz", "東", "京", "sao",
    "paulo", "aeroskobing", "rosk", "istanbul", "i", "beta", "😀", "\uD83D", "𝔸", "ordu", "a", "avray", "mesto", "morave", "ελλ", "москва", "x", "z",
  ).map { Mcgp1.fold(it) }

  @Test
  fun stesseRisposteDelConfrontoSullaStringa() {
    val places = names.mapIndexed { i, name -> TestData.place(100 + i, 40.0 + i * 0.3, 8.0 + i * 0.3, name, cls = 2) }
    val file = TestData.open(TestData.bytes(places))
    var checked = 0
    for (p in places) {
      val index = file.indexOfPlaceId(p.id)
      val cell = file.cellOfRecord(index)
      val name = file.nameOf(index, cell)
      for (q in queries) {
        for (wordStart in listOf(false, true)) {
          assertWithMessage("$name / $q / $wordStart").that(file.nameOfStartsWith(index, cell, q, wordStart)).isEqualTo(reference(name, q, wordStart))
          checked++
        }
      }
    }
    assertThat(checked).isEqualTo(names.size * queries.size * 2)
    // Qualche risposta nota, perche' anche il riferimento potrebbe sbagliare.
    val sant = file.indexOfPlaceId(105)
    assertThat(file.nameOfStartsWith(sant, file.cellOfRecord(sant), "anna", wordStart = true)).isTrue()
    val emoji = file.indexOfPlaceId(111)
    assertThat(file.nameOfStartsWith(emoji, file.cellOfRecord(emoji), Mcgp1.fold("😀"), wordStart = true)).isTrue()
    assertThat(file.nameOfStartsWith(emoji, file.cellOfRecord(emoji), Mcgp1.fold("beta"), wordStart = true)).isTrue()
    assertThat(file.nameOfStartsWith(emoji, file.cellOfRecord(emoji), Mcgp1.fold("beta"), wordStart = false)).isFalse()
  }

  @Test
  fun laRicercaSuTuttiINomiNonAllocaPerNome() {
    val alloc = threadAllocator()
    assumeTrue(alloc != null)
    val readAlloc = alloc!!
    val small = TestData.open(TestData.bytes(placesNamed(200)))
    val large = TestData.open(TestData.bytes(placesNamed(20_000)))
    val miss = Mcgp1.fold("zzqq")
    // Riscaldamento: la prima volta carica classi e compila.
    repeat(5) {
      small.searchNames(miss, 8)
      large.searchNames(miss, 8)
    }
    val smallBytes = allocated(readAlloc) { small.searchNames(miss, 8) }
    val largeBytes = allocated(readAlloc) { large.searchNames(miss, 8) }
    // Prima: un ByteArray e una String per nome (due volte), cioe' megabyte per 20.000 nomi. Ora un costo fisso, uguale per 200 e per 20.000 nomi.
    assertThat(largeBytes).isLessThan(16L * 1024)
    assertThat(largeBytes - smallBytes).isLessThan(4L * 1024)
    assertThat(large.searchNames(Mcgp1.fold("citta"), 8)).isNotEmpty()
  }

  private fun placesNamed(count: Int) = (0 until count).map { i ->
    val name = when (i % 4) {
      0 -> "Città $i"
      1 -> "Sant’Elia $i"
      2 -> "Saint-Étienne $i"
      else -> "Łódź-Bałuty $i"
    }
    TestData.place(1 + i, -60.0 + (i % 400) * 0.3, -170.0 + (i / 400) * 0.5, name, cls = 1)
  }

  @Suppress("DEPRECATION")
  private fun threadAllocator(): (() -> Long)? = runCatching {
    val factory = Class.forName("java.lang.management.ManagementFactory")
    val bean = factory.getMethod("getThreadMXBean").invoke(null) ?: return null
    val sunIface = Class.forName("com.sun.management.ThreadMXBean")
    if (!sunIface.isInstance(bean)) return null
    val supported = sunIface.getMethod("isThreadAllocatedMemorySupported").invoke(bean) as Boolean
    if (!supported) return null
    sunIface.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(bean, true)
    val getBytes = sunIface.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    val tid = Thread.currentThread().id
    ({ getBytes.invoke(bean, tid) as Long })
  }.getOrNull()

  private inline fun allocated(readBytes: () -> Long, block: () -> Unit): Long {
    val before = readBytes()
    block()
    return readBytes() - before
  }

  /** Il confronto di prima, sulla `String` decodificata (copiato com'era). */
  private fun reference(text: String, folded: String, wordStart: Boolean): Boolean {
    if (!wordStart) return foldedStartsWith(text, 0, folded)
    for (i in 1 until text.length) {
      val previous = text[i - 1]
      if ((previous == ' ' || previous == '-' || previous == '\'' || previous == '’') && foldedStartsWith(text, i, folded)) return true
    }
    return false
  }

  private fun foldedStartsWith(text: String, from: Int, folded: String): Boolean {
    if (text.length - from < folded.length) return false
    for (k in folded.indices) if (Mcgp1.fold(text[from + k]) != folded[k]) return false
    return true
  }
}
