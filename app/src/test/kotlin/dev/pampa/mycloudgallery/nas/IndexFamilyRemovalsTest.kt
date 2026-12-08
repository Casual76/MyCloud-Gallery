package dev.pampa.mycloudgallery.nas

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.index.replica.PathKeys
import dev.pampa.mycloudgallery.core.index.replica.store.MemoryReplicaStore
import dev.pampa.mycloudgallery.core.index.replica.store.RecordRow
import dev.pampa.mycloudgallery.core.model.NasPath
import dev.pampa.mycloudgallery.core.trust.data.MetaRecord
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * Le eliminazioni degli altri dispositivi della famiglia per il congelamento (feedback di Alessio, 08/12/2026; docs/decisioni.md): un percorso il cui
 * record corrente di **un altro** dispositivo, nella replica dell'indice firmato, e' una lapide (`MetaRecord.Gone`) non e' "sparito" per il freeze. Le
 * lapidi di questo dispositivo non contano (le sue rimozioni le dice il diario, `OwnRemovals`). Sola lettura.
 */
class IndexFamilyRemovalsTest {

  private val share = "alessio"

  private fun gone(device: String, path: String, seq: Long = 5): RecordRow {
    val sharePath = SharePath.parse(path)
    return RecordRow(device, RecordRow.LOCAL_SEGMENT, PathKeys.of(sharePath), MetaRecord.Gone(sharePath, seq))
  }

  @Test
  fun leLapidiDegliAltriDispositiviSiRiconosconoLeMieNo() = runBlocking<Unit> {
    val store = MemoryReplicaStore()
    store.putLocalRecords(PathKeys.share(share), listOf(gone("MAMMA", "Foto/a.jpg"), gone("IO", "Foto/b.jpg")))
    val removals = IndexFamilyRemovals(store) { "IO" }
    val asked = listOf("Foto/a.jpg", "Foto/b.jpg", "Foto/c.jpg").map { NasPath.of(it) }
    assertThat(removals.removed("Alessio", asked)).containsExactly(NasPath.of("Foto/a.jpg"))
  }

  @Test
  fun leChiaviNonDistinguonoLeMaiuscoleComeSamba() = runBlocking<Unit> {
    val store = MemoryReplicaStore()
    store.putLocalRecords(PathKeys.share(share), listOf(gone("PAPA", "foto/vacanze/x.jpg")))
    val removals = IndexFamilyRemovals(store) { "IO" }
    // Restituisce il percorso com'e' nel catalogo di questo telefono, non quello del record.
    assertThat(removals.removed("ALESSIO", listOf(NasPath.of("Foto/Vacanze/X.jpg")))).containsExactly(NasPath.of("Foto/Vacanze/X.jpg"))
  }

  @Test
  fun senzaLapidiOSenzaPercorsiNienteFranchigia() = runBlocking<Unit> {
    val store = MemoryReplicaStore()
    val removals = IndexFamilyRemovals(store) { "IO" }
    assertThat(removals.removed(share, emptyList())).isEmpty()
    assertThat(removals.removed(share, listOf(NasPath.of("Foto/a.jpg")))).isEmpty()
    // Un dispositivo che non sa il proprio id (non ancora approvato): contano tutte le lapidi degli altri, mai un errore.
    store.putLocalRecords(PathKeys.share(share), listOf(gone("MAMMA", "Foto/a.jpg")))
    assertThat(IndexFamilyRemovals(store) { null }.removed(share, listOf(NasPath.of("Foto/a.jpg")))).hasSize(1)
  }
}
