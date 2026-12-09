package dev.pampa.mycloudgallery.feature.integrations.provider

import android.app.AuthenticationRequiredException
import android.graphics.Bitmap
import android.graphics.Point
import android.os.Bundle
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.IntegrationPorts
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.query.FakeIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.testing.FakeEntryGate
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.Random
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 7 (Wave 2D): la radice "MyCloud Gallery" nei selettori di documenti annuncia la ricerca solo con l'app sbloccata e una porta che sa cercare;
 * `querySearchDocuments` e `openDocumentThumbnail` sono solo del sistema, chiedono lo sblocco come lo sfoglio, non mostrano mai un nascosto, e la miniatura
 * e' un JPEG senza metadati (niente EXIF, niente GPS).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaDocumentsProviderSearchThumbnailTest {

  private val library = FakeIntegrationLibrary()
  private val labels = DocumentLabels("MyCloud Gallery", "Recenti", "Cartelle NAS")
  private val table = DocumentIdTable(random = Random(21))
  private val hidden = LinkedHashSet<MediaId>()
  private val search = FakeIntegrationSearch(ids = library.visibleIds.take(6))
  private val documents = LibraryMediaDocuments(
    library,
    labels,
    table,
    hiddenMask = HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } },
    search = search,
    thumbnails = DocumentThumbnailSource { _, _ -> Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888) },
  )
  private val gate = FakeEntryGate(EntryDecision.ALLOWED)
  private val caller = ScriptedCaller()

  @Before
  fun setUp() {
    IntegrationCounters.reset()
    IntegrationPorts.install(gate, documents)
    ProviderTuning.reset()
    ProviderTuning.callerChecks = { caller }
    caller.documentsUi()
  }

  @After
  fun tearDown() {
    IntegrationPorts.reset()
    ProviderTuning.reset()
    IntegrationCounters.reset()
  }

  private fun provider() = ProviderTestSupport.provider()

  private fun rootFlags(provider: MediaDocumentsProvider): Int =
    provider.query(ProviderTestSupport.rootsUri(), null, Bundle.EMPTY, null)!!.use { it.moveToFirst(); it.getInt(it.getColumnIndexOrThrow(Root.COLUMN_FLAGS)) }

  private fun rootDocumentId(provider: MediaDocumentsProvider): String =
    provider.query(ProviderTestSupport.rootsUri(), null, Bundle.EMPTY, null)!!.use { it.moveToFirst(); it.getString(it.getColumnIndexOrThrow(Root.COLUMN_DOCUMENT_ID)) }

  private fun recentIds(provider: MediaDocumentsProvider): List<Pair<String, Int>> {
    val recent = provider.queryChildDocuments(rootDocumentId(provider), null, null as String?).use { c ->
      buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)) to c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))) }
    }.first { it.second == "Recenti" }.first
    return provider.queryChildDocuments(recent, null, null as String?).use { c ->
      buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)) to c.getInt(c.getColumnIndexOrThrow(Document.COLUMN_FLAGS))) }
    }
  }

  @Test
  fun laRadiceAnnunciaLaRicercaSoloSbloccata_EIFileLaMiniatura() {
    val provider = provider()
    assertThat(rootFlags(provider) and Root.FLAG_SUPPORTS_SEARCH).isNotEqualTo(0)
    // Mai recenti di sistema, creazione o "locale".
    assertThat(rootFlags(provider) and (Root.FLAG_SUPPORTS_RECENTS or Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY)).isEqualTo(0)
    val files = recentIds(provider)
    assertThat(files).isNotEmpty()
    assertThat(files.all { (_, flags) -> flags and Document.FLAG_SUPPORTS_THUMBNAIL != 0 }).isTrue()
    // Mai flag di scrittura.
    val write = Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_MOVE
    assertThat(files.all { (_, flags) -> flags and write == 0 }).isTrue()
    gate.decision = EntryDecision.NEEDS_UNLOCK
    assertThat(rootFlags(provider) and Root.FLAG_SUPPORTS_SEARCH).isEqualTo(0)
  }

  @Test
  fun laRicercaRispondeSoloAlSistema_SenzaNascosti_EConLAppBloccataChiedeLoSblocco() {
    val provider = provider()
    hidden += library.visibleIds[1]
    val rows = provider.querySearchDocuments(LibraryMediaDocuments.ROOT_ID, "mare", null).use { c ->
      buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))) }
    }
    assertThat(rows).hasSize(5)
    assertThat(rows.all { it.startsWith("IMG_") }).isTrue()
    assertThat(search.asked).containsExactly("mare")
    // Una radice che non e' nostra: niente.
    assertThrows(FileNotFoundException::class.java) { provider.querySearchDocuments("altra-radice", "mare", null) }
    // Bloccata: lo sblocco, come lo sfoglio; il motore non si interroga.
    gate.decision = EntryDecision.NEEDS_UNLOCK
    assertThrows(AuthenticationRequiredException::class.java) { provider.querySearchDocuments(LibraryMediaDocuments.ROOT_ID, "mare", null) }
    gate.decision = EntryDecision.NOT_READY
    assertThrows(FileNotFoundException::class.java) { provider.querySearchDocuments(LibraryMediaDocuments.ROOT_ID, "mare", null) }
    assertThat(search.asked).hasSize(1)
    // Un'altra app: niente.
    gate.decision = EntryDecision.ALLOWED
    caller.stranger()
    assertThrows(SecurityException::class.java) { provider.querySearchDocuments(LibraryMediaDocuments.ROOT_ID, "mare", null) }
  }

  @Test
  fun laMiniaturaEUnJpegSenzaMetadati_MaiDiUnNascosto_MaiDaBloccata_MaiAUnEstraneo() {
    val provider = provider()
    val files = recentIds(provider)
    val afd = provider.openDocumentThumbnail(files[0].first, Point(160, 160), null)
    val bytes = afd.use { FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } }
    assertThat(bytes.size).isGreaterThan(4)
    assertThat(bytes[0]).isEqualTo(0xFF.toByte())
    assertThat(bytes[1]).isEqualTo(0xD8.toByte())
    assertThat(JpegMetadata.hasMetadata(bytes)).isFalse()
    // Il temporaneo non resta nella cache.
    val thumbs = java.io.File(ProviderTestSupport.context.cacheDir, "doc-thumbs")
    assertThat(thumbs.listFiles().orEmpty()).isEmpty()

    // Un nascosto un attimo fa: niente.
    val target = ((table.resolve(dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId(files[1].first)) as DocumentResolution.Found).target as DocumentTarget.Media).id
    hidden += target
    assertThrows(FileNotFoundException::class.java) { provider.openDocumentThumbnail(files[1].first, Point(160, 160), null) }
    // Bloccata: lo sblocco.
    gate.decision = EntryDecision.NEEDS_UNLOCK
    assertThrows(AuthenticationRequiredException::class.java) { provider.openDocumentThumbnail(files[2].first, Point(160, 160), null) }
    // Un'altra app senza permesso: niente.
    gate.decision = EntryDecision.ALLOWED
    caller.stranger()
    assertThrows(SecurityException::class.java) { provider.openDocumentThumbnail(files[2].first, Point(160, 160), null) }
  }

  @Test
  fun senzaUnaPortaCheSaDareMiniatureComePrima_UnsupportedOperation() {
    IntegrationPorts.install(gate, LibraryMediaDocuments(library, labels, DocumentIdTable(random = Random(22))))
    val provider = provider()
    val files = recentIds(provider)
    assertThat(files.all { (_, flags) -> flags and Document.FLAG_SUPPORTS_THUMBNAIL == 0 }).isTrue()
    assertThat(rootFlags(provider) and Root.FLAG_SUPPORTS_SEARCH).isEqualTo(0)
    assertThrows(UnsupportedOperationException::class.java) { provider.openDocumentThumbnail(files[0].first, Point(100, 100), null) }
  }
}
