package dev.pampa.mycloudgallery.feature.integrations.provider

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentEntry
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentId
import dev.pampa.mycloudgallery.feature.integrations.contract.DocumentIds
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.testing.FakeIntegrationLibrary
import dev.pampa.mycloudgallery.feature.integrations.query.FakeIntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.FakeIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbum
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbumKey
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.NoIntegrationAlbums
import dev.pampa.mycloudgallery.feature.integrations.query.NoIntegrationSearch
import dev.pampa.mycloudgallery.feature.integrations.query.OneMonthLibrary
import java.io.File
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Cantiere 7 (Wave 2D): il provider dei documenti offre **tutta la Libreria** in cartelle virtuali ("Per anno" › anno › mese, "Album", "Preferiti", "Video",
 * "Solo sul NAS"): ogni media della vista si raggiunge, nessuna cartella supera le 500 voci (le cartelle grandi si dividono in parti), gli id delle cartelle
 * sono stabili fra un avvio e l'altro, nessun nascosto compare mai (filtro finale che fallisce chiuso, porte che "sbagliano"), la ricerca e le miniature
 * (JPEG senza metadati) seguono le stesse regole.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryTreeDocumentsTest {

  private val months = listOf(
    "Gennaio", "Febbraio", "Marzo", "Aprile", "Maggio", "Giugno", "Luglio", "Agosto", "Settembre", "Ottobre", "Novembre", "Dicembre",
  )
  private val labels = DocumentLabels(
    root = "MyCloud Gallery",
    recent = "Recenti",
    nasFolders = "Cartelle NAS",
    byYear = "Per anno",
    albums = "Album",
    favorites = "Preferiti",
    videos = "Video",
    nasOnly = "Solo sul NAS",
    undated = "Senza data",
    months = months,
    part = { from, to -> "$from–$to" },
  )
  private val hidden = LinkedHashSet<MediaId>()
  private val mask = HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }
  private var decision = EntryDecision.ALLOWED

  private fun <T> run(block: suspend () -> T): T = runBlocking { block() }

  @Before
  fun reset() = IntegrationCounters.reset()

  @After
  fun cleanup() = IntegrationCounters.reset()

  private fun documents(
    library: IntegrationLibrary,
    table: DocumentIdTable = DocumentIdTable(random = Random(3)),
    albums: IntegrationAlbums = NoIntegrationAlbums,
    search: IntegrationSearch = NoIntegrationSearch,
    thumbnails: DocumentThumbnailSource? = null,
    hiddenMask: HiddenMask = mask,
  ) = LibraryMediaDocuments(library, labels, table, hiddenMask = hiddenMask, albums = albums, search = search, thumbnails = thumbnails, gate = { decision })

  private fun LibraryMediaDocuments.root(): DocumentId = runBlocking { roots().single().rootDocument }

  private fun LibraryMediaDocuments.folder(parent: DocumentId, name: String): DocumentEntry =
    runBlocking { children(parent, DocumentPolicy.MAX_CHILDREN) }.first { it.displayName == name && it.isFolder }

  /** Tutti i media raggiungibili da [folder], con la dimensione piu' grande di un elenco incontrato. */
  private fun LibraryMediaDocuments.walk(table: DocumentIdTable, folder: DocumentId, biggest: IntArray = IntArray(1)): List<MediaId> {
    val children = runBlocking { children(folder, DocumentPolicy.MAX_CHILDREN) }
    biggest[0] = maxOf(biggest[0], children.size)
    return children.flatMap { child ->
      if (child.isFolder) {
        walk(table, child.id, biggest)
      } else {
        listOf(((table.resolve(child.id) as DocumentResolution.Found).target as DocumentTarget.Media).id)
      }
    }
  }

  // --- La radice --------------------------------------------------------------------------------------------------------

  @Test
  fun laRadiceHaTutteLeCartelleDellaLibreria_ECartelleNasPerUltima() {
    val docs = documents(FakeIntegrationLibrary())
    val children = run { docs.children(docs.root(), 20) }
    assertThat(children.map { it.displayName })
      .containsExactly("Recenti", "Per anno", "Album", "Preferiti", "Video", "Solo sul NAS", "Cartelle NAS").inOrder()
    assertThat(children.all { it.isFolder }).isTrue()
    assertThat(children.map { it.id }.toSet()).hasSize(children.size)
    assertThat(children.all { DocumentIds.isOpaque(it.id.value) }).isTrue()
  }

  @Test
  fun conLeTreEtichetteDiPrimaLaRadiceEQuellaDiPrima() {
    val docs = LibraryMediaDocuments(FakeIntegrationLibrary(), DocumentLabels("MyCloud Gallery", "Recenti", "Cartelle NAS"))
    assertThat(run { docs.children(docs.root(), 10) }.map { it.displayName }).containsExactly("Recenti", "Cartelle NAS").inOrder()
    // Niente ricerca e niente miniature se non ci sono le porte.
    assertThat(docs.supportsSearch()).isFalse()
    assertThat(docs.supportsThumbnails()).isFalse()
  }

  @Test
  fun leEtichetteVengonoDalleStringheDelModulo() {
    val fromResources = DocumentLabels.from(ApplicationProvider.getApplicationContext())
    assertThat(fromResources.byYear).isEqualTo("Per anno")
    assertThat(fromResources.albums).isEqualTo("Album")
    assertThat(fromResources.favorites).isEqualTo("Preferiti")
    assertThat(fromResources.videos).isEqualTo("Video")
    assertThat(fromResources.nasOnly).isEqualTo("Solo sul NAS")
    assertThat(fromResources.months).hasSize(12)
    assertThat(fromResources.month(3)).isEqualTo("Marzo")
    assertThat(fromResources.part(1, 500)).isEqualTo("1–500")
    assertThat(fromResources.year(-1)).isEqualTo("Senza data")
  }

  // --- Tutta la Libreria ------------------------------------------------------------------------------------------------

  @Test
  fun perAnnoArrivaAOgniMediaDellaVista_PerAnnoEMese() {
    val library = FakeIntegrationLibrary()
    val table = DocumentIdTable(random = Random(4))
    val docs = documents(library, table)
    val byYear = docs.folder(docs.root(), "Per anno")
    val years = run { docs.children(byYear.id, 500) }
    assertThat(years).isNotEmpty()
    assertThat(years.all { it.isFolder && (it.displayName.matches(Regex("\\d{4}")) || it.displayName == "Senza data") }).isTrue()
    // Dentro un anno, i mesi per nome.
    val firstYear = years.first()
    val monthsOfYear = run { docs.children(firstYear.id, 500) }
    assertThat(monthsOfYear).isNotEmpty()
    assertThat(monthsOfYear.all { it.isFolder && it.displayName in months }).isTrue()

    val biggest = IntArray(1)
    val reached = docs.walk(table, byYear.id, biggest)
    assertThat(reached).hasSize(library.visibleIds.size)
    assertThat(reached.toSet()).containsExactlyElementsIn(library.visibleIds)
    assertThat(biggest[0]).isAtMost(DocumentPolicy.MAX_CHILDREN)
  }

  @Test
  fun unaCartellaOltre500VociSiDivideInParti_EOgniMediaSiRaggiunge() {
    val library = OneMonthLibrary(1_300)
    val table = DocumentIdTable(random = Random(5))
    val docs = documents(library, table)
    val march = docs.folder(docs.folder(docs.folder(docs.root(), "Per anno").id, "2024").id, "Marzo")
    val parts = run { docs.children(march.id, 500) }
    assertThat(parts.map { it.displayName }).containsExactly("1–500", "501–1000", "1001–1300").inOrder()
    assertThat(parts.all { it.isFolder }).isTrue()
    val biggest = IntArray(1)
    val reached = docs.walk(table, march.id, biggest)
    assertThat(reached).containsExactlyElementsIn(library.ids).inOrder()
    assertThat(biggest[0]).isEqualTo(DocumentPolicy.MAX_CHILDREN)
    // La descrizione di una parte ha il suo nome.
    assertThat(run { docs.entry(parts.last().id) }!!.displayName).isEqualTo("1001–1300")

    // "Solo sul NAS" (650): oltre 500, anno, mese, parti; dentro solo i solo-NAS.
    val nasOnly = docs.folder(docs.root(), "Solo sul NAS")
    val nasReached = docs.walk(table, nasOnly.id)
    assertThat(nasReached).hasSize(650)
    assertThat(nasReached.all { library.snapshot.nasOnly(library.snapshot.indexOf(it)) }).isTrue()

    // "Preferiti" (piccola) e' un elenco di file; "Video" solo video.
    val favorites = run { docs.children(docs.folder(docs.root(), "Preferiti").id, 500) }
    assertThat(favorites.none { it.isFolder }).isTrue()
    assertThat(favorites).hasSize((0 until 1_300).count { library.snapshot.hasFlag(it, CellFlags.FAVORITE) })
    val videos = docs.walk(table, docs.folder(docs.root(), "Video").id)
    assertThat(videos.all { library.snapshot.kindAt(library.snapshot.indexOf(it)) == MediaKind.VIDEO }).isTrue()
    assertThat(videos).hasSize(130)
  }

  @Test
  fun gliAlbumSiAprono_ConISoliMembriVisibili() {
    val library = FakeIntegrationLibrary()
    val table = DocumentIdTable(random = Random(6))
    val visible = library.visibleIds
    hidden += visible[5]
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000d4")
    val albums = FakeIntegrationAlbums(
      list = listOf(IntegrationAlbum(key, "Mare/2024", 4, visible[5])),
      members = mutableMapOf(key to listOf(visible[1], visible[5], library.hiddenIds.first(), visible[9])),
    )
    val docs = documents(library, table, albums = albums)
    val albumList = run { docs.children(docs.folder(docs.root(), "Album").id, 500) }
    // Il titolo e' un nome sicuro (nessun separatore di percorso).
    assertThat(albumList.map { it.displayName }).containsExactly("Mare_2024")
    val content = docs.walk(table, albumList.single().id)
    assertThat(content).containsExactly(visible[1], visible[9]).inOrder()
    assertThat(run { docs.entry(albumList.single().id) }!!.displayName).isEqualTo("Mare_2024")
  }

  // --- Id stabili (IN-2) ------------------------------------------------------------------------------------------------

  @Test
  fun leCartelleVirtualiHannoIdStabili_ESiRitrovanoDopoUnRiavvio() {
    val library = FakeIntegrationLibrary()
    val keyFile = File.createTempFile("doc-id", ".key").also { it.delete() }
    try {
      val clock = object : DocumentClock {
        var now = 0L
        override fun elapsedMs(): Long = now
      }
      fun process(seed: Long) = documents(library, DocumentIdTable(clock, Random(seed), idKey = FileDocumentIdKey(keyFile, Random(seed))))
      val before = process(1)
      val year = run { before.children(before.folder(before.root(), "Per anno").id, 500) }.first()
      val month = run { before.children(year.id, 500) }.first()
      val names = run { before.children(month.id, 500) }.map { it.displayName }

      // Un processo nuovo: la tabella e' vuota, ma l'id del mese che DocumentsUI ricorda si ritrova dalla Libreria.
      val after = process(2)
      clock.now += 60_000
      assertThat(run { after.entry(month.id) }!!.displayName).isEqualTo(month.displayName)
      assertThat(run { after.children(month.id, 500) }.map { it.displayName }).isEqualTo(names)
      // Un id inventato resta sconosciuto.
      clock.now += 60_000
      assertThat(run { after.children(DocumentId("inventatoXYZ12345"), 10) }).isEmpty()
    } finally {
      keyFile.delete()
    }
  }

  // --- Mai un nascosto --------------------------------------------------------------------------------------------------

  @Test
  fun nessunNascostoInNessunaCartella_NemmenoConLePorteCheSbagliano() {
    val library = FakeIntegrationLibrary()
    library.leakHidden = true
    val table = DocumentIdTable(random = Random(7))
    val visible = library.visibleIds
    // Un nascosto un attimo fa per ogni scheda (la vista lo ha ancora).
    val snapshot = library.items.view.value.snapshot
    hidden += visible.first { snapshot.hasFlag(snapshot.indexOf(it), CellFlags.FAVORITE) }
    hidden += visible.first { snapshot.kindAt(snapshot.indexOf(it)) == MediaKind.VIDEO }
    hidden += visible.first { library.isNasOnly(snapshot.indexOf(it)) }
    val key = IntegrationAlbumKey("00000000-0000-0000-0000-0000000000e5")
    val albums = FakeIntegrationAlbums(
      list = listOf(IntegrationAlbum(key, "Tutto", 10, library.hiddenIds.first())),
      members = mutableMapOf(key to library.hiddenIds + hidden.toList() + visible.take(3)),
    )
    val docs = documents(library, table, albums = albums)
    val everything = docs.walk(table, docs.root())
    assertThat(everything).isNotEmpty()
    assertThat(everything).containsNoneIn(hidden)
    assertThat(everything).containsNoneIn(library.hiddenIds)
  }

  @Test
  fun unErroreDelFiltroFinaleSvuotaLeCartelleVirtuali_SiFallisceChiusi() {
    val library = FakeIntegrationLibrary()
    val table = DocumentIdTable(random = Random(8))
    val docs = documents(library, table, hiddenMask = HiddenMask { throw IllegalStateException("catalogo") })
    val byYear = docs.folder(docs.root(), "Per anno")
    assertThat(docs.walk(table, byYear.id)).isEmpty()
    assertThat(docs.walk(table, docs.folder(docs.root(), "Preferiti").id)).isEmpty()
  }

  @Test
  fun conIlSecondoCancelloChiusoLeCartelleVirtualiSonoVuote() {
    val library = FakeIntegrationLibrary()
    val table = DocumentIdTable(random = Random(9))
    val docs = documents(library, table)
    val byYear = docs.folder(docs.root(), "Per anno")
    decision = EntryDecision.NEEDS_UNLOCK
    assertThat(run { docs.children(byYear.id, 500) }).isEmpty()
  }

  // --- Ricerca ----------------------------------------------------------------------------------------------------------

  @Test
  fun laRicercaDaSoloMediaVisibili_ESiAnnunciaSoloConIlMotore() {
    val library = FakeIntegrationLibrary()
    val visible = library.visibleIds
    hidden += visible[2]
    val search = FakeIntegrationSearch(ids = listOf(visible[4], visible[2], library.hiddenIds.first(), visible[0]))
    val docs = documents(library, search = search)
    assertThat(docs.supportsSearch()).isTrue()
    val found = run { docs.search("mare", 50) }
    assertThat(found.map { it.displayName }).hasSize(2)
    assertThat(found.all { !it.isFolder && it.displayName.startsWith("IMG_") }).isTrue()
    assertThat(run { docs.search("mare", 1) }).hasSize(1)
    assertThat(run { docs.search("   ", 50) }).isEmpty()
    decision = EntryDecision.NEEDS_UNLOCK
    assertThat(run { docs.search("mare", 50) }).isEmpty()
  }

  // --- Miniature --------------------------------------------------------------------------------------------------------

  @Test
  fun leMiniatureSonoJpegSenzaMetadati_EMaiDiUnNascostoODaBloccata() {
    val library = FakeIntegrationLibrary()
    val table = DocumentIdTable(random = Random(10))
    val asked = ArrayList<Int>()
    val docs = documents(library, table, thumbnails = DocumentThumbnailSource { _, px ->
      asked += px
      Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
    })
    assertThat(docs.supportsThumbnails()).isTrue()
    val files = run { docs.children(docs.folder(docs.root(), "Recenti").id, 10) }
    val jpeg = run { docs.thumbnail(files.first().id, 128) }!!
    assertThat(jpeg[0]).isEqualTo(0xFF.toByte())
    assertThat(jpeg[1]).isEqualTo(0xD8.toByte())
    assertThat(JpegMetadata.hasMetadata(jpeg)).isFalse()
    val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
    assertThat(maxOf(decoded.width, decoded.height)).isAtMost(128)
    assertThat(asked.single()).isEqualTo(128)

    // Nascosto adesso: nessuna miniatura, e l'id non vale piu'.
    val second = files[1]
    hidden += ((table.resolve(second.id) as DocumentResolution.Found).target as DocumentTarget.Media).id
    assertThat(run { docs.thumbnail(second.id, 128) }).isNull()
    assertThat(table.resolve(second.id)).isEqualTo(DocumentResolution.Unknown)

    // App bloccata: niente.
    decision = EntryDecision.NEEDS_UNLOCK
    assertThat(run { docs.thumbnail(files[2].id, 128) }).isNull()
    decision = EntryDecision.ALLOWED
    // Una cartella non ha miniatura.
    assertThat(run { docs.thumbnail(docs.root(), 128) }).isNull()
  }
}
