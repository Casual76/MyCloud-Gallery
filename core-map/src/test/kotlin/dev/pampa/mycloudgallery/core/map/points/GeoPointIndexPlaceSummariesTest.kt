package dev.pampa.mycloudgallery.core.map.points

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.map.contract.GeoClusterIndex
import dev.pampa.mycloudgallery.core.map.contract.MapPoint
import dev.pampa.mycloudgallery.core.map.contract.PlaceSummaries
import dev.pampa.mycloudgallery.core.map.testing.ReferenceClusterIndex
import dev.pampa.mycloudgallery.core.model.MediaId
import java.util.Random
import java.util.UUID
import org.junit.Test

/**
 * Wave A4 (Audit P4 5.1): i luoghi dell'indice in un passaggio solo ([GeoPointIndex.placeSummaries]) danno **le stesse risposte** della strada di prima (le
 * bolle del livello piu' fine di tutto il mondo raggruppate per luogo) e del riferimento a forza bruta: stessi luoghi, stesso ordine, stessi conti, stessi
 * centri. Anche con piu' foto nello stesso punto e luoghi diversi (vince il piu' frequente della cella), foto senza luogo e doppioni.
 */
class GeoPointIndexPlaceSummariesTest {

  private fun point(n: Long, lat: Int, lon: Int, place: Int, day: Int = 20250101, score: Short = 0) =
    MapPoint(MediaId(UUID(7L, n).toString()), lat, lon, day, score, place)

  /** Punti attorno a qualche citta', alcuni nello stesso punto esatto con luoghi diversi, alcuni senza luogo. */
  private fun scene(seed: Long, n: Int): List<MapPoint> {
    val random = Random(seed)
    val cities = List(12) { (random.nextInt(140_000_000) - 70_000_000) to (random.nextInt(340_000_000) - 170_000_000) }
    val out = ArrayList<MapPoint>(n)
    var id = 0L
    while (out.size < n) {
      val (lat, lon) = cities[random.nextInt(cities.size)]
      val pLat = lat + random.nextInt(200_000) - 100_000
      val pLon = lon + random.nextInt(200_000) - 100_000
      val place = when (random.nextInt(10)) {
        0 -> 0
        else -> 1 + random.nextInt(30)
      }
      out += point(id++, pLat, pLon, place, day = 20200101 + random.nextInt(2000), score = random.nextInt(100).toShort())
      // A volte piu' foto nello stesso punto esatto, con luoghi diversi (la cella del livello piu' fine ne ha piu' d'una).
      if (random.nextInt(8) == 0) repeat(1 + random.nextInt(3)) { out += point(id++, pLat, pLon, if (random.nextBoolean()) place else 1 + random.nextInt(30)) }
    }
    return out
  }

  private fun assertSame(actual: PlaceSummaries, expected: PlaceSummaries) {
    assertThat(actual.size).isEqualTo(expected.size)
    for (i in 0 until expected.size) {
      assertWithMessage("luogo $i").that(actual.placeAt(i)).isEqualTo(expected.placeAt(i))
      assertWithMessage("conto $i").that(actual.countAt(i)).isEqualTo(expected.countAt(i))
      assertWithMessage("centro $i").that(actual.centerAt(i)).isEqualTo(expected.centerAt(i))
    }
  }

  @Test
  fun unPassaggioSolo_comeLeBolleDelLivelloPiuFine_eComeIlRiferimento() {
    for (seed in 1L..6L) {
      val points = scene(seed, 3_000)
      val index = GeoPointIndex.of(points)
      val fast = index.placeSummaries()
      assertThat(fast.size).isGreaterThan(0)
      assertSame(fast, PlaceSummaries.fromClusters(index))
      assertSame(fast, PlaceSummaries.fromClusters(ReferenceClusterIndex(points)))
    }
  }

  @Test
  fun dalPiuFotografato_aParitaLIdMinore_eSiRicorda() {
    val points = listOf(
      point(1, 45_000_000, 9_000_000, place = 20),
      point(2, 45_000_000, 9_000_000, place = 20),
      point(3, 41_000_000, 12_000_000, place = 7),
      point(4, 41_100_000, 12_100_000, place = 7),
      point(5, 40_000_000, 14_000_000, place = 3),
      point(6, 40_100_000, 14_000_000, place = 0),
    )
    val index = GeoPointIndex.of(points)
    val places = index.placeSummaries()
    assertThat((0 until places.size).map { places.placeAt(it) }).containsExactly(7, 20, 3).inOrder()
    assertThat((0 until places.size).map { places.countAt(it) }).containsExactly(2, 2, 1).inOrder()
    assertThat(places.indexOf(20)).isEqualTo(1)
    assertThat(places.indexOf(99)).isEqualTo(-1)
    assertThat(places.centers(setOf(3, 99)).keys).containsExactly(3)
    // L'indice e' immutabile: i luoghi si calcolano una volta.
    assertThat(index.placeSummaries()).isSameInstanceAs(places)
  }

  @Test
  fun unIndiceVuoto_nessunLuogo() {
    assertThat(GeoPointIndex.EMPTY.placeSummaries().size).isEqualTo(0)
    val noPlaces = GeoPointIndex.of(listOf(point(1, 45_000_000, 9_000_000, place = 0)))
    assertThat(noPlaces.placeSummaries().size).isEqualTo(0)
  }

  @Test
  fun ilDefaultDelContratto_perGliIndiciFinti() {
    val points = scene(42L, 500)
    val fake: GeoClusterIndex = ReferenceClusterIndex(points)
    assertSame(fake.placeSummaries(), GeoPointIndex.of(points).placeSummaries())
  }
}
