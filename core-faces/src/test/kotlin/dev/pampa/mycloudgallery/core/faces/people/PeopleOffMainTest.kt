package dev.pampa.mycloudgallery.core.faces.people

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.faces.contract.PeopleCells
import dev.pampa.mycloudgallery.core.faces.contract.PeopleWorld
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.MediaId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Wave 2C — PERSONE FUORI DAL THREAD PRINCIPALE: le viste (volti di un media, pagina di una persona, nascoste) e l'elenco si calcolano sul dispatcher di
 * calcolo, anche se chi le raccoglie (la schermata) e' su un altro thread. Prima `tick.mapLatest` girava nel contesto di chi raccoglieva: con Compose, il
 * thread principale (archivio, filtro dei nascosti e ordinamento a ogni cambio della Libreria).
 */
@RunWith(AndroidJUnit4::class)
class PeopleOffMainTest {
  @get:Rule
  val folder = TemporaryFolder()

  @Test
  fun visteEdElencoSiCalcolanoSulDispatcherDiCalcolo_NonSuQuelloDiChiRaccoglie() {
    val threads = CopyOnWriteArrayList<String>()
    val compute = Executors.newSingleThreadExecutor { Thread(it, "persone-calcolo") }.asCoroutineDispatcher()
    val recording: (PeopleCells) -> PeopleCells = { inner ->
      object : PeopleCells {
        override suspend fun cellsWith(keys: Collection<ContentKey>): Map<ContentKey, Set<MediaId>> {
          threads += threadName()
          return inner.cellsWith(keys)
        }

        override suspend fun keysOf(media: MediaId): Set<ContentKey> {
          threads += threadName()
          return inner.keysOf(media)
        }

        override suspend fun catalogVersion(): Long? = inner.catalogVersion()
      }
    }
    try {
      PeopleRig(folder.newFolder(), compute = compute, cellsOf = recording).use { rig ->
        val face = rig.world.facesOf(rig.world.a).first()
        val media = rig.world.mediaOf(face.ref.contentKey).single()
        val caller = threadName()

        threads.clear()
        val chips = runBlocking { rig.people.faces(media).first() }
        assertThat(chips).isNotEmpty()
        assertThat(threads).isNotEmpty()
        assertThat(threads.toSet()).containsExactly("persone-calcolo")

        threads.clear()
        val page = runBlocking { rig.people.person(rig.world.a).first() }
        assertThat(page).isNotNull()
        assertThat(threads.toSet()).containsExactly("persone-calcolo")

        // Anche l'elenco rifatto da un'azione chiamata dalla schermata.
        threads.clear()
        runBlocking { rig.people.refresh() }
        assertThat(threads).isNotEmpty()
        assertThat(threads).doesNotContain(caller)
        assertThat(threads.toSet()).containsExactly("persone-calcolo")
      }
    } finally {
      compute.close()
    }
  }
}

/**
 * Wave A4 (Audit P4 3.1, 3.2): le proposte "E' la stessa persona?" (archivio e raggruppamento) si calcolano sul dispatcher di calcolo anche quando le
 * chiede la schermata da un altro thread, e il dizionario della ricerca viene dall'elenco gia' calcolato (nessuna lettura delle celle, nessun archivio).
 */
@RunWith(AndroidJUnit4::class)
class PeopleOffMainWaveA4Test {
  @get:Rule
  val folder = TemporaryFolder()

  private fun recording(threads: MutableList<String>): (PeopleCells) -> PeopleCells = { inner ->
    object : PeopleCells {
      override suspend fun cellsWith(keys: Collection<ContentKey>): Map<ContentKey, Set<MediaId>> {
        threads += threadName()
        return inner.cellsWith(keys)
      }

      override suspend fun keysOf(media: MediaId): Set<ContentKey> {
        threads += threadName()
        return inner.keysOf(media)
      }

      override suspend fun catalogVersion(): Long? = inner.catalogVersion()
    }
  }

  @Test
  fun leProposteSiCalcolanoSulDispatcherDiCalcolo_ancheChiesteDaUnAltroThread() {
    val threads = CopyOnWriteArrayList<String>()
    val compute = Executors.newSingleThreadExecutor { Thread(it, "persone-calcolo") }.asCoroutineDispatcher()
    val world = PeopleWorld()
    try {
      PeopleRig(folder.newFolder(), world, compute = compute, cellsOf = recording(threads), vectorOf = ArchivePeopleContractTest.nearerTo(world)).use { rig ->
        val caller = threadName()
        threads.clear()
        val proposals = runBlocking { rig.people.proposals() }
        assertThat(proposals).isNotEmpty()
        assertThat(threads).isNotEmpty()
        assertThat(threads).doesNotContain(caller)
        assertThat(threads.toSet()).containsExactly("persone-calcolo")
      }
    } finally {
      compute.close()
    }
  }

  @Test
  fun ilDizionarioVieneDallElencoGiaCalcolato_senzaLetture() {
    val threads = CopyOnWriteArrayList<String>()
    PeopleRig(folder.newFolder(), cellsOf = recording(threads)).use { rig ->
      runBlocking { rig.people.rename(rig.world.a, "Marco") }
      val named = rig.people.list.value.named
      assertThat(named.map { it.id }).containsExactly(rig.world.a)
      threads.clear()
      val dictionary = runBlocking { rig.people.dictionary() }
      assertThat(dictionary.map { it.id }).containsExactly(rig.world.a)
      assertThat(dictionary.single().name).isEqualTo("Marco")
      assertThat(dictionary.single().visibleMedia).isEqualTo(named.single().photos)
      assertThat(threads).isEmpty()
      // Persone non attiva qui: nessun nome.
      rig.available.value = false
      assertThat(runBlocking { rig.people.dictionary() }).isEmpty()
    }
  }
}

/**
 * Il nome del thread di adesso, senza il suffisso che `kotlinx.coroutines` aggiunge in modalita' debug (` @coroutine#N`, attiva con le asserzioni della
 * JVM, come sotto Gradle): la prova confronta il thread, non la coroutine.
 */
private fun threadName(): String = Thread.currentThread().name.substringBefore(" @coroutine#")
