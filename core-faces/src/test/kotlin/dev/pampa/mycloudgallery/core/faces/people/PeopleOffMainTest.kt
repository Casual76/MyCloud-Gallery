package dev.pampa.mycloudgallery.core.faces.people

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.faces.contract.PeopleCells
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
 * Il nome del thread di adesso, senza il suffisso che `kotlinx.coroutines` aggiunge in modalita' debug (` @coroutine#N`, attiva con le asserzioni della
 * JVM, come sotto Gradle): la prova confronta il thread, non la coroutine.
 */
private fun threadName(): String = Thread.currentThread().name.substringBefore(" @coroutine#")
