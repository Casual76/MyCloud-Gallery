package dev.pampa.mycloudgallery.core.rules

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * La prima scrittura di un archivio non fa cadere chi lo legge in quel momento (DataStore 1.1.1: `FileNotFoundException`, circa una volta su tre in questa prova). Le regole, i
 * consumi e l'account si leggono a ogni giro senza una rete: li' l'app si chiudeva. La prova tiene ferma la versione della libreria.
 */
class PrimaScritturaTest {

  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun chiLeggeDuranteLaPrimaScritturaNonCade() = runBlocking<Unit> {
    val failures = AtomicInteger()
    val key = stringPreferencesKey("chiave")
    repeat(300) { n ->
      val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
      val store = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "archivio-$n.preferences_pb") }
      store.data.first()
      val go = CompletableDeferred<Unit>()
      val readers = List(6) {
        scope.async {
          go.await()
          repeat(20) {
            try {
              store.data.first()
            } catch (_: IOException) {
              failures.incrementAndGet()
            }
          }
        }
      }
      val writer = scope.async {
        go.await()
        store.edit { it[key] = "valore" }
      }
      go.complete(Unit)
      writer.await()
      readers.awaitAll()
      assertWithMessage("giro $n").that(store.data.first()[key]).isEqualTo("valore")
      scope.cancel()
    }
    assertWithMessage("letture cadute durante la prima scrittura").that(failures.get()).isEqualTo(0)
  }
}
