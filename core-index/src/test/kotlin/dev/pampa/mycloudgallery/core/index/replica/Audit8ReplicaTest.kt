package dev.pampa.mycloudgallery.core.index.replica

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.index.replica.pack.PackDirectory
import dev.pampa.mycloudgallery.core.index.replica.store.IdentityOutcome
import dev.pampa.mycloudgallery.core.index.replica.store.MemoryReplicaStore
import dev.pampa.mycloudgallery.core.index.replica.store.MergedFile
import dev.pampa.mycloudgallery.core.index.replica.store.RecordRow
import dev.pampa.mycloudgallery.core.index.replica.store.ReplicaCatalog
import dev.pampa.mycloudgallery.core.index.sync.Fx
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.VersionKind
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * **Audit 8, Cantiere 2 (versioni mai doppie sugli altri dispositivi)** nella replica:
 * - l'identita' fusa porta anche tipo e genitore della versione (`vkind`, `parent`) del record da cui viene;
 * - le copie archiviate in `Versioni/` si applicano al catalogo **dopo** i file dei loro media, anche quando la chiave le mette prima.
 */
class Audit8ReplicaTest {

  @get:Rule
  val tmp = TemporaryFolder()

  /** Un catalogo che ricorda in che ordine (e in quali lotti) la replica gli applica i percorsi. */
  private class RecordingCatalog : ReplicaCatalog {
    val batches = ArrayList<List<String>>()
    val merged = ArrayList<MergedFile>()

    override suspend fun listingStamps(share: String, pathKeys: Collection<String>): Map<String, NasStamp> = emptyMap()

    override suspend fun applyMerged(share: String, files: List<MergedFile>): List<IdentityOutcome> {
      batches += files.map { it.pathKey }
      merged += files
      return files.map { IdentityOutcome.ADOPTED }
    }

    override suspend fun dropShare(share: String) = Unit
  }

  @Test
  fun lIdentitaFusaPortaTipoEGenitoreDellaVersione() {
    val path = "Versioni/Foto/IMG_1 (originale).jpg"
    val key = PathKeys.of(Fx.path(path))
    val edited = Fx.file(1).copy(versionKind = VersionKind.EDITED, parentVersionId = Fx.versionId(9))
    val merged = Fusion.merge(key, listOf(RecordRow("a", "s1", key, Fx.put(path, 1, edited))), listing = null)
    assertThat(merged.identity!!.versionKind).isEqualTo(VersionKind.EDITED)
    assertThat(merged.identity!!.parentVersionId).isEqualTo(Fx.versionId(9))

    // Un record di sempre (originale, senza genitore) da' l'identita' di sempre.
    val plain = Fusion.merge(key, listOf(RecordRow("a", "s1", key, Fx.put(path, 2, Fx.file(1)))), listing = null)
    assertThat(plain.identity!!.versionKind).isEqualTo(VersionKind.ORIGINAL)
    assertThat(plain.identity!!.parentVersionId).isNull()
  }

  @Test
  fun leCopieInVersioniSiApplicanoDopoIFileDeiLoroMedia() = runTest {
    val catalog = RecordingCatalog()
    val replica = LocalReplica(MemoryReplicaStore(), PackDirectory(File(tmp.root, "packs")), catalog, "a")
    // In ordine di chiave `versioni/...` viene prima di `whatsapp/...`: l'innesto non troverebbe ancora il media.
    replica.applyOwn(
      "test",
      listOf(
        Fx.put("Versioni/WhatsApp/IMG_1 (originale).jpg", 1, Fx.file(1)),
        Fx.put("WhatsApp/IMG_1.jpg", 2, Fx.file(2)),
        Fx.put("Foto/IMG_3.jpg", 3, Fx.file(3)),
      ),
      emptyList(),
    )
    assertThat(catalog.batches).containsExactly(
      listOf("foto/img_3.jpg", "whatsapp/img_1.jpg"),
      listOf("versioni/whatsapp/img_1 (originale).jpg"),
    ).inOrder()
  }

  @Test
  fun leChiaviDiVersioniSonoQuelleDellaCartellaAllaRadice() {
    assertThat(LocalReplica.isArchivedVersionKey("versioni/foto/a.jpg")).isTrue()
    assertThat(LocalReplica.isArchivedVersionKey("mcg-prove/versioni/backup/a.jpg")).isTrue()
    assertThat(LocalReplica.isArchivedVersionKey("foto/versioni/a.jpg")).isFalse()
    assertThat(LocalReplica.isArchivedVersionKey("versioni")).isFalse()
    assertThat(LocalReplica.isArchivedVersionKey("versioni.jpg")).isFalse()
    assertThat(LocalReplica.isArchivedVersionKey("")).isFalse()
    assertThat(LocalReplica.isArchivedVersionKey("../versioni/a.jpg")).isFalse()
  }
}
