package dev.pampa.mycloudgallery.core.faces.people

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.faces.contract.PeopleCells
import dev.pampa.mycloudgallery.core.faces.contract.PeopleWorld
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.library.testing.InMemoryTimelineSnapshot
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaSource
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * WA-Fix-1 (B4): le risposte delle persone che vengono da un calcolo di prima non valgono piu' quando la Libreria e' cambiata.
 *  - Il dizionario della ricerca: una persona la cui ultima foto mostrabile e' stata nascosta un attimo fa (prima che l'elenco si rifaccia, nei 250 ms
 *    dopo il «Nascondi») non c'e', ne' col filtro finale sull'elenco di prima ne' con un'istantanea nuova.
 *  - Il percorso rapido del cancello dei ritagli ([ArchivePeople.stillShown]) non ignora il volto: valgono solo le celle che contengono ancora il suo
 *    contenuto, e le celle del contenuto si rileggono quando l'istantanea cambia (un raggruppamento nuovo).
 */
@RunWith(AndroidJUnit4::class)
class PeopleFreshnessTest {
  @get:Rule
  val folder = TemporaryFolder()

  private fun snapshotOf(cells: Collection<MediaId>, seq: Long): TimelineSnapshot {
    val n = cells.size
    val uuids = cells.map { UUID.fromString(it.value) }
    return InMemoryTimelineSnapshot(
      seq = seq,
      idMsb = LongArray(n) { uuids[it].mostSignificantBits },
      idLsb = LongArray(n) { uuids[it].leastSignificantBits },
      sortTime = LongArray(n) { 1_700_000_000_000L - it * 60_000L },
      localDay = IntArray(n) { 20_250_101 },
      kinds = ByteArray(n) { MediaKind.PHOTO.ordinal.toByte() },
      sources = ByteArray(n) { MediaSource.CAMERA.ordinal.toByte() },
      flags = IntArray(n),
      aspectMilli = IntArray(n) { 1_000 },
      durationMs = LongArray(n),
      place = IntArray(n),
      groupSize = IntArray(n) { 1 },
    )
  }

  @Test
  fun ilDizionario_unaPersonaConLUltimaFotoNascostaUnAttimoFa_nonCe() {
    PeopleRig(folder.newFolder()).use { rig ->
      val world = rig.world
      runBlocking {
        rig.people.rename(world.a, "Marco")
        rig.people.rename(world.b, "Bea")
      }
      assertThat(runBlocking { rig.people.dictionary() }.map { it.id }).containsExactly(world.b, world.a).inOrder()
      // Le foto ancora mostrabili di Marco si nascondono: il filtro finale lo sa subito, l'istantanea e l'elenco non ancora.
      val marco = world.facesOf(world.a).map { world.media.getValue(it.ref.contentKey) }
      world.visibility.hidden += marco
      val dictionary = runBlocking { rig.people.dictionary() }
      assertThat(dictionary.map { it.id }).containsExactly(world.b)
      assertThat(dictionary.single().visibleMedia).isEqualTo(5)
    }
  }

  @Test
  fun ilDizionario_conUnIstantaneaNuovaSiRifaSullaVisibilitaDiAdesso() {
    PeopleRig(folder.newFolder()).use { rig ->
      val world = rig.world
      runBlocking {
        rig.people.rename(world.a, "Marco")
        rig.people.rename(world.b, "Bea")
      }
      val before = runBlocking { rig.people.dictionary() }
      assertThat(before.first { it.id == world.a }.visibleMedia).isEqualTo(4)
      // «Nascondi» di una foto di Marco: la Libreria pubblica subito un'istantanea senza quella foto; l'elenco si rifara' fra 250 ms.
      val one = world.media.getValue(world.facesOf(world.a).first().ref.contentKey)
      world.visibility.hidden += one
      world.visibility.snapshot.value = snapshotOf(world.media.values.filter { it !in world.visibility.hidden }, seq = 2)
      val after = runBlocking { rig.people.dictionary() }
      assertThat(after.first { it.id == world.a }.visibleMedia).isEqualTo(3)
      assertThat(after.first { it.id == world.b }.visibleMedia).isEqualTo(5)
    }
  }

  @Test
  fun stillShown_nonIgnoraIlVolto_celleDiUnAltroContenutoNonValgono() {
    PeopleRig(folder.newFolder()).use { rig ->
      val world = rig.world
      val face = world.facesOf(world.b).first()
      val own = world.media.getValue(face.ref.contentKey)
      val other = world.media.getValue(world.facesOf(world.b).last().ref.contentKey)
      runBlocking {
        assertThat(rig.people.stillShown(face.locator, setOf(own))).containsExactly(own)
        // Una cella mostrabile che non contiene questo volto non lo rende mostrabile.
        assertThat(rig.people.stillShown(face.locator, setOf(other))).isEmpty()
        assertThat(rig.people.stillShown(face.locator, setOf(own, other))).containsExactly(own)
      }
    }
  }

  @Test
  fun stillShown_unRaggruppamentoNuovoRileggeLeCelleDelContenuto() {
    val reads = AtomicInteger()
    val counting: (PeopleCells) -> PeopleCells = { inner ->
      object : PeopleCells {
        override suspend fun cellsWith(keys: Collection<ContentKey>): Map<ContentKey, Set<MediaId>> = inner.cellsWith(keys)

        override suspend fun keysOf(media: MediaId): Set<ContentKey> = inner.keysOf(media)

        override suspend fun cellsOwning(key: ContentKey, cells: Set<MediaId>): Set<MediaId> {
          reads.incrementAndGet()
          return inner.cellsOwning(key, cells)
        }
      }
    }
    PeopleRig(folder.newFolder(), cellsOf = counting).use { rig ->
      val world = rig.world
      val face = world.facesOf(world.b).first()
      val key = face.ref.contentKey
      val old = world.media.getValue(key)
      val moved = world.media.getValue(world.facesOf(world.b).last().ref.contentKey)
      runBlocking {
        reads.set(0)
        assertThat(rig.people.stillShown(face.locator, setOf(old))).containsExactly(old)
        assertThat(reads.get()).isEqualTo(1)
        // B4: anche PRIMA di una nuova istantanea, uno split che sposta il contenuto in un'altra cella revoca subito la vecchia copertina.
        world.media[key] = moved
        assertThat(rig.people.stillShown(face.locator, setOf(old))).isEmpty()
        assertThat(reads.get()).isEqualTo(2)
        // E anche con un'istantanea nuova vale solo la cella corrente.
        world.visibility.snapshot.value = snapshotOf(world.media.values.toSet().filter { it !in world.visibility.hidden }, seq = 2)
        assertThat(rig.people.stillShown(face.locator, setOf(old))).isEmpty()
        assertThat(rig.people.stillShown(face.locator, setOf(moved))).containsExactly(moved)
        assertThat(reads.get()).isEqualTo(4)
      }
    }
  }

  /**
   * B4: con `dictionaryMemo` e `proposalMemo` gia' popolati e l'istantanea della Libreria (`visibility.snapshot`) **invariata**, uno split
   * seguito da «Nascondi» del membro uscito (mentre la vecchia copertina resta pubblica) invalida subito sia `dictionary()` sia `proposals()`.
   */
  @Test
  fun conCachePopolataESnapshotInvariato_unoSplitSeguitoDaNascondiInvalidaDizionarioEProposte() {
    val world = PeopleWorld()
    val sharedCover = world.media.values.first()
    // Tutti i volti di Marco stanno inizialmente su `sharedCover` (una copertina pubblica condivisa con Bea).
    for (face in world.facesOf(world.a)) world.media[face.ref.contentKey] = sharedCover
    PeopleRig(folder.newFolder(), world, vectorOf = ArchivePeopleContractTest.nearerTo(world)).use { rig ->
      runBlocking {
        rig.people.rename(world.a, "Marco")
        rig.people.rename(world.b, "Bea")
        // Popola entrambe le cache (`dictionaryMemo` via `list`, `proposalMemo` via `proposals()`).
        assertThat(rig.people.dictionary().map { it.id }).containsExactly(world.b, world.a)
        assertThat(rig.people.proposals()).isNotEmpty()
        val snapshotBefore = world.visibility.snapshot.value

        // Split + «Nascondi»: i volti di Marco escono da `sharedCover` (che resta pubblica!) verso un media nascosto,
        // PRIMA che `visibility.snapshot` venga aggiornato.
        val splitHidden = MediaId(UUID(9L, 99L).toString())
        for (face in world.facesOf(world.a)) world.media[face.ref.contentKey] = splitHidden
        world.visibility.hidden += splitHidden
        assertThat(world.visibility.snapshot.value === snapshotBefore).isTrue()

        // Ne' il dizionario ne' le proposte riusano la cache con la vecchia copertina pubblica.
        assertThat(rig.people.dictionary().map { it.id }).containsExactly(world.b)
        assertThat(rig.people.proposals()).isEmpty()
      }
    }
  }
}
