package dev.pampa.mycloudgallery.core.search.engine

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.testing.SyntheticLibrary
import dev.pampa.mycloudgallery.core.search.contract.PlaceLookup
import dev.pampa.mycloudgallery.core.search.contract.PlaceName
import org.junit.Test

class LibraryPlacesCacheTest {
  private val base = SyntheticLibrary(seed = 7, count = 4).snapshot
  private fun snapshot(vararg ids: Int) = object : TimelineSnapshot by base {
    override val size = ids.size
    override fun placeAt(i: Int) = ids[i]
  }

  @Test fun unaNuovaIstantaneaConGliStessiLuoghiRiusaDizionarioETop() {
    var lookups = 0
    val places = LibraryPlaces(PlaceLookup { id -> lookups++; PlaceName("Luogo $id", "Regione", "Italia") })
    val first = snapshot(1, 2, 1, 0)
    val dictionary = places.dictionary(first)
    val top = places.top(first)
    val calls = lookups
    // Ordine e metadati diversi, stessi conteggi dei luoghi visibili.
    val second = snapshot(0, 1, 2, 1)
    assertThat(places.dictionary(second)).isSameInstanceAs(dictionary)
    assertThat(places.top(second)).isEqualTo(top)
    assertThat(lookups).isEqualTo(calls)
  }

  @Test fun ilCambioDeiConteggiONascondereLultimaFotoInvalidaLaCache() {
    val places = LibraryPlaces(PlaceLookup { id -> PlaceName("Luogo $id", null, "Italia") })
    val first = places.dictionary(snapshot(1, 1, 2))
    val changed = snapshot(1, 2, 2)
    assertThat(places.dictionary(changed)).isNotSameInstanceAs(first)
    assertThat(places.top(changed).first().ids).containsExactly(2)
    val removed = snapshot(1, 0)
    assertThat(places.dictionary(removed).entries.flatMap { it.option.ids }).doesNotContain(2)
    assertThat(places.top(removed).single().ids).containsExactly(1)
  }

  /**
   * Wave 2C: il dataset dei luoghi si apre dopo l'avvio (`LazyPlaces`: prima nessun nome). Il dizionario fatto senza nomi non resta vuoto per sempre: con la
   * generazione dei nomi cambiata si rifa' anche sulla **stessa** istantanea, e i luoghi diventano cercabili senza riavviare l'app.
   */
  @Test fun ilDatasetCheSiApreDopoRendeCercabiliILuoghiSenzaRiavviare() {
    var open = false
    val lookup = object : PlaceLookup {
      override fun place(id: Int) = if (open) PlaceName("Luogo $id", "Regione", "Italia") else null
      override val generation: Int get() = if (open) 7 else 0
    }
    val places = LibraryPlaces(lookup)
    val same = snapshot(1, 2, 1)
    assertThat(places.dictionary(same).entries).isEmpty()
    assertThat(places.top(same)).isEmpty()
    open = true
    assertThat(places.dictionary(same).entries.flatMap { it.option.ids }).containsAtLeast(1, 2)
    assertThat(places.top(same).first().ids).containsExactly(1)
    // Un'edizione nuova del dataset (nomi corretti) vale lo stesso.
    val renamed = object : PlaceLookup {
      var edition = 1
      override fun place(id: Int) = PlaceName(if (edition == 1) "Vecchio $id" else "Nuovo $id", null, "Italia")
      override val generation: Int get() = edition
    }
    val byEdition = LibraryPlaces(renamed)
    assertThat(byEdition.top(same).first().label).isEqualTo("Vecchio 1")
    renamed.edition = 2
    assertThat(byEdition.top(same).first().label).isEqualTo("Nuovo 1")
  }

  /** Wave 2C: anche una porta che non dice la generazione (di serie fissa) guarisce da sola appena un luogo senza nome ne ha uno. */
  @Test fun unLuogoSenzaNomeCheOraNeHaUnoRifaIlDizionario() {
    var known = setOf(1)
    val places = LibraryPlaces(PlaceLookup { id -> if (id in known) PlaceName("Luogo $id", null, "Italia") else null })
    val same = snapshot(1, 2, 2)
    assertThat(places.top(same).map { it.ids }).containsExactly(setOf(1))
    known = setOf(1, 2)
    assertThat(places.top(same).map { it.ids }).containsExactly(setOf(2), setOf(1)).inOrder()
  }

  /** Wave 2C: [LibraryPlaces.invalidate] butta il dizionario: la prossima lettura lo rifa' con i nomi di adesso. */
  @Test fun invalidareRifaIlDizionario() {
    var label = "Prima"
    val places = LibraryPlaces(PlaceLookup { PlaceName(label, null, "Italia") })
    val same = snapshot(1)
    val first = places.dictionary(same)
    label = "Dopo"
    assertThat(places.dictionary(same)).isSameInstanceAs(first)
    places.invalidate()
    assertThat(places.top(same).single().label).isEqualTo("Dopo")
  }
}
