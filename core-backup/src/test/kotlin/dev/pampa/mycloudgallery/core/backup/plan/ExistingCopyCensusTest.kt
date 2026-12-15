package dev.pampa.mycloudgallery.core.backup.plan

import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.BackupCandidate
import dev.pampa.mycloudgallery.core.backup.contract.BackupCatalog
import dev.pampa.mycloudgallery.core.backup.contract.BackupSource
import dev.pampa.mycloudgallery.core.backup.contract.MediaSafety
import dev.pampa.mycloudgallery.core.backup.contract.NasCopyRef
import dev.pampa.mycloudgallery.core.backup.contract.PhoneRef
import dev.pampa.mycloudgallery.core.backup.testing.InMemoryBackupCatalog
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.NasStamp
import dev.pampa.mycloudgallery.core.model.QuickHash
import dev.pampa.mycloudgallery.core.model.SafetyStatus
import dev.pampa.mycloudgallery.core.trust.nas.SharePath
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * Wave A3 (5.1): il censimento delle copie gia' sul NAS del primo backup a lotti. Stesse classi di prima (identica, area comune, simile, nuova)
 * con **una** domanda per le copie identiche di tutti i candidati e **una** per lo stato di sicurezza dei soli non identici, mai una per candidato.
 */
class ExistingCopyCensusTest {

  /** Il catalogo in memoria che conta le domande: quelle per candidato e quelle a lotti. */
  private class Counting(private val inner: BackupCatalog) : BackupCatalog by inner {
    var perPair = 0
    var perMedia = 0
    var copyBatches = 0
    val safetyBatches = ArrayList<Set<MediaId>>()

    override suspend fun privateCopies(share: String, size: Long, quickHash: QuickHash?, limit: Int): List<NasCopyRef> {
      perPair++
      return inner.privateCopies(share, size, quickHash, limit)
    }

    override suspend fun mediaSafety(mediaId: MediaId): MediaSafety? {
      perMedia++
      return inner.mediaSafety(mediaId)
    }

    override suspend fun privateCopiesAmong(share: String, wanted: Collection<Pair<Long, QuickHash>>): Set<Pair<Long, QuickHash>> {
      copyBatches++
      return inner.privateCopiesAmong(share, wanted)
    }

    override suspend fun safetyStatusOf(ids: Collection<MediaId>): Map<MediaId, SafetyStatus> {
      safetyBatches += ids.toSet()
      return inner.safetyStatusOf(ids)
    }
  }

  private fun cand(n: Int, size: Long = 4_000_000L, quickHash: QuickHash? = null) = BackupCandidate(
    mediaId = mid(n),
    versionId = vid(n),
    phone = PhoneRef("external_primary", n + 1L, "v1"),
    stamp = FileStamp(size, 1),
    size = size,
    kind = MediaKind.PHOTO,
    source = BackupSource.Camera,
    localDay = 20261012,
    dateEstimated = false,
    fileName = "IMG_$n.jpg",
    sortTime = n.toLong(),
    quickHash = quickHash,
  )

  @Test
  fun leClassiSonoQuelleDiPrimaConDueDomandeALotti() = runBlocking<Unit> {
    val memory = InMemoryBackupCatalog(PRIVATE, COMMON)
    // 1: un vecchio backup nell'area privata con la stessa dimensione e la stessa impronta rapida.
    memory.put(phoneMedia(1, size = 1_000L, quickHash = qh('a')))
    val old = phoneMedia(101, size = 1_000L, quickHash = qh('a'), mine = false)
    memory.put(old)
    memory.putCopy(old.mediaId, old.versionId, PRIVATE, SharePath.parse("Backup telefono 2023/IMG_101.jpg"), NasStamp(1_000L, 1, 101))
    // 2: la sola copia sul NAS e' nell'area comune.
    val common = phoneMedia(2)
    memory.put(common)
    memory.putCopy(common.mediaId, common.versionId, COMMON, SharePath.parse("Foto di famiglia/IMG_2.jpg"), NasStamp(common.size, 1, 2))
    // 3: una copia simile sul NAS (dal confronto delle copie simili). 4 e 5: niente sul NAS (con e senza impronta rapida).
    listOf(phoneMedia(3), phoneMedia(4, quickHash = qh('b')), phoneMedia(5)).forEach { memory.put(it) }
    val catalog = Counting(memory)
    val census = CatalogExistingCopyCensus(catalog, SimilarCopyLookup { setOf(mid(3)) })

    val classes = census.classify(
      listOf(cand(1, size = 1_000L, quickHash = qh('a')), cand(2), cand(3), cand(4, quickHash = qh('b')), cand(5)),
      PRIVATE,
    )

    assertThat(classes).containsExactly(
      ExistingCopyClass.IDENTICAL,
      ExistingCopyClass.COMMON_AREA,
      ExistingCopyClass.SIMILAR,
      ExistingCopyClass.FRESH,
      ExistingCopyClass.FRESH,
    ).inOrder()
    // Una domanda per le copie identiche, una per lo stato dei soli non identici; nessuna per candidato.
    assertThat(catalog.copyBatches).isEqualTo(1)
    assertThat(catalog.safetyBatches).containsExactly(setOf(mid(2), mid(3), mid(4), mid(5)))
    assertThat(catalog.perPair).isEqualTo(0)
    assertThat(catalog.perMedia).isEqualTo(0)
  }

  @Test
  fun senzaImpronteRapideNonSiChiedonoCopieIdenticheETuttiIdentici() = runBlocking<Unit> {
    val memory = InMemoryBackupCatalog(PRIVATE, COMMON)
    listOf(phoneMedia(1), phoneMedia(2)).forEach { memory.put(it) }
    val catalog = Counting(memory)

    // Senza impronte rapide nessuna copia identica possibile: la domanda delle copie non parte.
    assertThat(CatalogExistingCopyCensus(catalog).classify(listOf(cand(1), cand(2)), PRIVATE))
      .containsExactly(ExistingCopyClass.FRESH, ExistingCopyClass.FRESH)
    assertThat(catalog.copyBatches).isEqualTo(0)
    assertThat(catalog.safetyBatches).hasSize(1)

    // Tutti identici: lo stato di sicurezza non serve a nessuno.
    val twin = phoneMedia(102, size = 2_000L, quickHash = qh('c'), mine = false)
    listOf(phoneMedia(3, size = 2_000L, quickHash = qh('c')), twin).forEach { memory.put(it) }
    memory.putCopy(twin.mediaId, twin.versionId, PRIVATE, SharePath.parse("Backup telefono 2023/IMG_102.jpg"), NasStamp(2_000L, 1, 102))
    catalog.safetyBatches.clear()
    assertThat(CatalogExistingCopyCensus(catalog).classify(listOf(cand(3, size = 2_000L, quickHash = qh('c'))), PRIVATE))
      .containsExactly(ExistingCopyClass.IDENTICAL)
    assertThat(catalog.safetyBatches).isEmpty()
  }
}
