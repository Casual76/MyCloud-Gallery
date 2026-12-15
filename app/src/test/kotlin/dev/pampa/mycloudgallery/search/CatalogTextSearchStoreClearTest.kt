package dev.pampa.mycloudgallery.search

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * B6: senza catalogo disponibile, [CatalogTextRowStore.clear] fallisce chiuso con [IOException] (come `replace` e `remove`),
 * cosi' `LocalAiIndex.finishResetLocked()` non rimuove mai il segno durevole `reset-pending` senza aver svuotato le righe SQL.
 */
class CatalogTextSearchStoreClearTest {

  @Test
  fun clearSenzaCatalogoLanciaIoException() = runBlocking<Unit> {
    val store = CatalogTextRowStore(catalog = { null })
    val error = runCatching { store.clear() }.exceptionOrNull()
    assertThat(error).isInstanceOf(IOException::class.java)
  }
}
