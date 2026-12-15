package dev.pampa.mycloudgallery.core.map.contract

// WAVE A4 (Audit P4 5.1): I LUOGHI DELL'INDICE IN UN PASSAGGIO SOLO. La sezione Luoghi (i piu' fotografati) e la sua anteprima (dove cade ciascuno) chiedevano
// all'indice tutte le celle del livello piu' fine del mondo (`clusters(mondo, 23, 1)`): una `GeoCluster` per punto, con la copertina costruita come UUID e testo,
// due volte. Qui le stesse risposte (stesse celle, stesso luogo piu' frequente per cella, stesso centro pesato) in colonne primitive: nessun oggetto per punto,
// nessun id. Nessun `toString()` mostra luoghi o coordinate.

/**
 * I luoghi dell'indice, dal piu' fotografato (a parita' di foto l'id minore): per ogni luogo quante foto (le celle piu' fini con quel luogo, ognuna con tutti i
 * suoi punti) e il centro (la media delle celle, in coordinate di Mercatore, pesata sul numero di foto). Immutabile.
 */
class PlaceSummaries private constructor(
  private val ids: IntArray,
  private val counts: IntArray,
  private val sumX: DoubleArray,
  private val sumY: DoubleArray,
) {
  /** Quanti luoghi. */
  val size: Int get() = ids.size

  /** L'id del luogo alla posizione [i] (dal piu' fotografato). */
  fun placeAt(i: Int): Int = ids[i]

  /** Quante foto ha il luogo alla posizione [i]. */
  fun countAt(i: Int): Int = counts[i]

  /** La posizione di [place], o -1. */
  fun indexOf(place: Int): Int {
    for (i in ids.indices) if (ids[i] == place) return i
    return -1
  }

  /** Il centro del luogo alla posizione [i]: la media delle sue celle pesata sul numero di foto (come `PlacesPreview.centers`). */
  fun centerAt(i: Int): GeoE6 {
    val x = sumX[i] / counts[i]
    val y = sumY[i] / counts[i]
    return GeoE6(GeoGrid.latE6(y.toLong()), GeoGrid.lonE6(x.toLong()))
  }

  /** I centri di [places] (quelli che l'indice ha). */
  fun centers(places: Set<Int>): Map<Int, GeoE6> {
    if (places.isEmpty()) return emptyMap()
    val out = HashMap<Int, GeoE6>()
    for (i in ids.indices) if (ids[i] in places) out[ids[i]] = centerAt(i)
    return out
  }

  override fun toString(): String = "PlaceSummaries($size)"

  /**
   * Chi costruisce i riassunti: una cella alla volta ([add], nell'ordine delle celle, perche' le somme in virgola mobile vengano uguali a quelle di
   * `PlacesPreview.centers`), poi [build]. Una tabella a indirizzamento aperto su colonne primitive: nessun `Int` inscatolato.
   */
  class Builder {
    private var keys = IntArray(INITIAL)
    private var slotCounts = IntArray(INITIAL)
    private var slotX = DoubleArray(INITIAL)
    private var slotY = DoubleArray(INITIAL)
    private var used = 0

    /** Una cella con [count] foto e il luogo [place] (> 0), centrata in ([x], [y]) di Mercatore. */
    fun add(place: Int, count: Int, x: Double, y: Double) {
      if (place <= 0 || count <= 0) return
      if ((used + 1) * 2 > keys.size) grow()
      var slot = mix(place) and (keys.size - 1)
      while (true) {
        val k = keys[slot]
        if (k == place) break
        if (k == 0) {
          keys[slot] = place
          used++
          break
        }
        slot = (slot + 1) and (keys.size - 1)
      }
      slotCounts[slot] += count
      slotX[slot] += x * count
      slotY[slot] += y * count
    }

    /** Come [add] da una bolla del livello piu' fine. */
    fun add(cluster: GeoCluster) {
      val place = cluster.placeId ?: return
      add(place, cluster.count, GeoGrid.x(cluster.center.lonE6).toDouble(), GeoGrid.y(cluster.center.latE6).toDouble())
    }

    fun build(): PlaceSummaries {
      val order = IntArray(used)
      var k = 0
      for (slot in keys.indices) if (keys[slot] != 0) order[k++] = slot
      // Dal piu' fotografato, a parita' l'id minore (l'ordine di `PlacesStates.topPlaces`).
      val sorted = order.sortedWith { a, b -> if (slotCounts[a] != slotCounts[b]) slotCounts[b].compareTo(slotCounts[a]) else keys[a].compareTo(keys[b]) }
      return PlaceSummaries(
        IntArray(used) { keys[sorted[it]] },
        IntArray(used) { slotCounts[sorted[it]] },
        DoubleArray(used) { slotX[sorted[it]] },
        DoubleArray(used) { slotY[sorted[it]] },
      )
    }

    private fun grow() {
      val oldKeys = keys
      val oldCounts = slotCounts
      val oldX = slotX
      val oldY = slotY
      keys = IntArray(oldKeys.size * 2)
      slotCounts = IntArray(keys.size)
      slotX = DoubleArray(keys.size)
      slotY = DoubleArray(keys.size)
      for (i in oldKeys.indices) {
        val place = oldKeys[i]
        if (place == 0) continue
        var slot = mix(place) and (keys.size - 1)
        while (keys[slot] != 0) slot = (slot + 1) and (keys.size - 1)
        keys[slot] = place
        slotCounts[slot] = oldCounts[i]
        slotX[slot] = oldX[i]
        slotY[slot] = oldY[i]
      }
    }

    private fun mix(place: Int): Int {
      var h = place * -0x61c88647
      h = h xor (h ushr 16)
      return h
    }

    private companion object {
      const val INITIAL = 64
    }
  }

  companion object {
    /** Nessun luogo. */
    val EMPTY: PlaceSummaries = Builder().build()

    /** Lo zoom a cui una cella dell'indice e' un punto (il livello piu' fine, `GeoGrid.MAX_LEVEL`, con celle da un pixel). */
    const val FINEST_ZOOM: Double = 23.0

    /** Tutto il mondo: la vista da cui si contano i luoghi (l'indice ha solo punti validi, entro +-85 gradi). */
    val WORLD: GeoBox = GeoBox(-GeoGrid.LON_E6, -GeoGrid.LAT_E6, GeoGrid.LON_E6, GeoGrid.LAT_E6)

    /** Dalle bolle del livello piu' fine di [index] (la strada lenta, per gli indici che non sanno fare di meglio: i finti delle prove). */
    fun fromClusters(index: GeoClusterIndex): PlaceSummaries {
      val builder = Builder()
      for (cluster in index.clusters(WORLD, FINEST_ZOOM, 1)) builder.add(cluster)
      return builder.build()
    }
  }
}
