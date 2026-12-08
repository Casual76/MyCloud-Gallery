package dev.pampa.mycloudgallery.core.mediastore.android

import android.content.ContentUris
import android.content.Context
import android.content.pm.ProviderInfo
import android.provider.MediaStore
import android.system.ErrnoException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.mediastore.contract.ChangedRow
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreChange
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.RowType
import dev.pampa.mycloudgallery.core.mediastore.contract.SyncReason
import dev.pampa.mycloudgallery.core.mediastore.sync.DefaultPhoneLibrarySync
import dev.pampa.mycloudgallery.core.mediastore.sync.InlineDispatchers
import dev.pampa.mycloudgallery.core.mediastore.sync.OriginalBytesUnavailableException
import dev.pampa.mycloudgallery.core.mediastore.sync.PhonePlace
import dev.pampa.mycloudgallery.core.mediastore.sync.PhoneSyncConfig
import dev.pampa.mycloudgallery.core.mediastore.sync.RoomPhoneCatalogReads
import dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaContent
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneAccessReader
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationState
import java.io.IOException
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric

/**
 * L'adattatore vero sul MediaStore, su Robolectric con un provider `media` finto (docs/fase3-progetto.md §4.3, P2):
 * query con `Bundle` (selezione, ordine, limite, `QUERY_ARG_MATCH_*`), `call` per versione e generazione, `openFile` con
 * `setRequireOriginal`, `deleted_files` e cestino di sistema. Il SQL che l'adattatore scrive gira su un SQLite vero.
 */
@RunWith(AndroidJUnit4::class)
class AndroidMediaStoreSourceTest {

  private lateinit var provider: FakeMediaProvider
  private var location = true
  private var deletedFiles = true
  private lateinit var source: AndroidMediaStoreSource
  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Before
  fun register() {
    provider = registerMediaProvider()
    provider.versions["external_primary"] = "v1"
    provider.generations["external_primary"] = 40
    source = newSource()
  }

  private fun newSource() = AndroidMediaStoreSource(
    context = context,
    volumeNames = { setOf("external_primary", "NON VALIDO") },
    deletedFilesSupported = { deletedFiles },
    hasMediaLocation = { location },
    changeWindow = 1_500.milliseconds,
  )

  /** Tutte le righe, una alla volta, con la ripresa dopo l'ultima data: [fresh] rifa' la sorgente a ogni pagina (processo nuovo). */
  private suspend fun pagesOfOne(fresh: Boolean): List<Long> {
    val seen = ArrayList<Long>()
    var after: Long? = null
    repeat(20) {
      val page = (if (fresh) newSource() else source).query("external_primary", sinceGeneration = null, afterId = after, limit = 1)
      if (page.isEmpty()) return seen
      seen += page.map { it.id }
      after = page.last().id
    }
    error("la ripresa non finisce: $seen")
  }

  /**
   * GA-5: `datetaken` 0 e NULL sono due cose diverse per la ripresa (0 viene prima dei NULL nell'ordine decrescente), ma la riga
   * le fa diventare tutte e due "senza data". La sorgente ricordava il null e riprendeva con `IS NULL AND _id < ?`: le righe con 0
   * rimaste e i NULL a id piu' alto erano saltati, e la scansione li dava per assenti.
   */
  @Test
  fun ga5_leRigheConDataDiScattoZeroNonSiSaltanoNellaRipresa() = runBlocking<Unit> {
    provider.insertRow(1, taken = 0)
    provider.insertRow(2, taken = 0)
    provider.insertRow(3, taken = 0)
    provider.insertRow(4, taken = null, name = "senza data.png", mime = "image/png")
    provider.insertRow(5, taken = 5_000)

    // Dalle piu' recenti: la datata, poi gli zeri (_id decrescente), in fondo la riga senza data.
    val expected = listOf(5L, 3L, 2L, 1L, 4L)
    assertThat(pagesOfOne(fresh = false)).containsExactlyElementsIn(expected).inOrder()
    assertThat(pagesOfOne(fresh = true)).containsExactlyElementsIn(expected).inOrder()
  }

  /**
   * GA-5, il finto: le righe senza data (0 o NULL nel MediaStore vero, "senza data" per l'app) arrivano tutte anche a una alla volta. Lo
   * stesso scenario sul MediaStore vero e' `ga5_…` qui sopra; l'ordine fra le righe senza data puo' differire (il vero mette prima gli zeri
   * e poi i NULL, il finto per `_id`), la completezza no.
   */
  @Test
  fun ga5_ilMediaStoreFintoDaTutteLeRigheSenzaDataAncheUnaAllaVolta() = runBlocking<Unit> {
    val fake = dev.pampa.mycloudgallery.core.mediastore.testing.FakeMediaStore().apply { addVolume("external_primary") }
    fun row(id: Long, taken: Long?) = dev.pampa.mycloudgallery.core.mediastore.contract.MediaStoreRow(
      volume = "external_primary", id = id, type = RowType.IMAGE, displayName = "IMG_$id.jpg", relativePath = "DCIM/Camera/",
      mime = "image/jpeg", size = 4_000, dateModifiedMs = 1_760_000_000_000L + id, dateTakenMs = taken,
    )
    listOf(row(1, null), row(2, null), row(3, null), row(4, null), row(5, 5_000)).forEach { fake.put(it) }

    val seen = ArrayList<Long>()
    var after: Long? = null
    repeat(20) {
      val page = fake.query("external_primary", sinceGeneration = null, afterId = after, limit = 1)
      if (page.isEmpty()) return@repeat
      seen += page.map { it.id }
      after = page.last().id
    }

    assertThat(seen).containsExactly(1L, 2L, 3L, 4L, 5L)
  }

  @Test
  fun volumiVersioneEGenerazioneArrivanoDalMediaStore() = runBlocking<Unit> {
    assertThat(source.volumes()).containsExactly("external_primary")
    assertThat(source.version("external_primary")).isEqualTo("v1")
    assertThat(source.generation("external_primary")).isEqualTo(40L)
  }

  @Test
  fun leRigheArrivanoDallePiuRecentiConLaRipresaAChiave() = runBlocking<Unit> {
    provider.insertRow(1, taken = 1_000)
    provider.insertRow(2, taken = 5_000)
    provider.insertRow(3, taken = 3_000, mediaType = 3, name = "VID.mp4")
    provider.insertRow(4, taken = null, name = "senza data.png", mime = "image/png")
    provider.insertRow(5, taken = 5_000)
    provider.insertRow(6, taken = 9_000, pending = true)
    provider.insertRow(7, taken = 8_000, trashed = true)

    val first = source.query("external_primary", sinceGeneration = null, afterId = null, limit = 2)
    assertThat(first.map { it.id }).containsExactly(5L, 2L).inOrder()
    val second = source.query("external_primary", null, afterId = 2, limit = 2)
    assertThat(second.map { it.id }).containsExactly(3L, 1L).inOrder()
    // Le righe senza data in fondo; pending e cestinate mai.
    val third = source.query("external_primary", null, afterId = 1, limit = 2)
    assertThat(third.map { it.id }).containsExactly(4L)
    assertThat(source.query("external_primary", null, afterId = 4, limit = 2)).isEmpty()

    val video = second.first()
    assertThat(video.type).isEqualTo(RowType.VIDEO)
    assertThat(video.durationMs).isEqualTo(5_000L)
    assertThat(video.dateModifiedMs).isEqualTo(1_760_000_000_000L)
    assertThat(video.relativePath).isEqualTo("DCIM/Camera/")
    assertThat(video.generationModified).isEqualTo(3L)
    assertThat(video.size).isEqualTo(16L)
    assertThat(third.single().dateTakenMs).isNull()

    // Il Bundle chiede esplicitamente di escludere pending e cestinate.
    val args = provider.queryArgs.first()
    assertThat(args.getInt(MediaStore.QUERY_ARG_MATCH_PENDING)).isEqualTo(MediaStore.MATCH_EXCLUDE)
    assertThat(args.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED)).isEqualTo(MediaStore.MATCH_EXCLUDE)
  }

  @Test
  fun laRipresaDopoUnRiavvioRileggeLaChiaveEDopoUnaRigaSparitaRicominciaDaCapo() = runBlocking<Unit> {
    provider.insertRow(1, taken = 1_000)
    provider.insertRow(2, taken = 2_000)
    provider.insertRow(3, taken = 3_000)
    // Processo nuovo: la chiave della riga 3 non e' in memoria, si chiede al MediaStore.
    assertThat(newSource().query("external_primary", null, afterId = 3, limit = 10).map { it.id }).containsExactly(2L, 1L).inOrder()
    // Riga di ripresa sparita del tutto: si riparte dall'inizio (la scorciatoia del timbro rende economico il ripasso).
    provider.deleteRow(3, generation = 50)
    assertThat(newSource().query("external_primary", null, afterId = 3, limit = 10).map { it.id }).containsExactly(2L, 1L).inOrder()
    assertThat(newSource().query("external_primary", null, afterId = 99, limit = 10).map { it.id }).containsExactly(2L, 1L).inOrder()
  }

  @Test
  fun incrementalePerGenerazione() = runBlocking<Unit> {
    provider.insertRow(1, generation = 10)
    provider.insertRow(2, generation = 20)
    provider.insertRow(3, generation = 30)
    assertThat(source.query("external_primary", sinceGeneration = 15, afterId = null, limit = 10).map { it.id }).containsExactly(3L, 2L)
  }

  @Test
  fun leCancellazioniUnisconoDeletedFilesECestinoDiSistema() = runBlocking<Unit> {
    provider.insertRow(1, generation = 10)
    provider.insertRow(2, generation = 11)
    provider.insertRow(3, generation = 12)
    provider.deleteRow(1, generation = 20)
    provider.deleteRow(9, generation = 5)
    provider.deleteRow(8, generation = 21, mediaType = 0)
    provider.trashRow(2, generation = 22)

    val gone = source.deletedSince("external_primary", 15)!!
    assertThat(gone.map { it.id to it.generationModified }).containsExactly(1L to 20L, 2L to 22L)

    // Senza l'estensione: solo il cestino di sistema.
    deletedFiles = false
    assertThat(source.deletedSince("external_primary", 15)!!.map { it.id }).containsExactly(2L)
    // Estensione dichiarata ma tabella rotta: non e' un errore del giro.
    deletedFiles = true
    provider.deletedFilesBroken = true
    assertThat(source.deletedSince("external_primary", 15)!!.map { it.id }).containsExactly(2L)
  }

  @Test
  fun allIdsERigheperIdEscludonoPendingECestinate() = runBlocking<Unit> {
    provider.insertRow(1)
    provider.insertRow(2, pending = true)
    provider.insertRow(3, trashed = true)
    provider.insertRow(4, mediaType = 3)
    assertThat(source.allIds("external_primary").toList()).containsExactly(1L, 4L)
    assertThat(source.rowsById("external_primary", listOf(1L, 2L, 3L, 4L, 5L)).map { it.id }).containsExactly(1L, 4L)
  }

  /** Pacchetto F (FS-1): il controllo puntuale prima di un'assenza vede anche le righe in scrittura, mai le cestinate, per _ID e per posto. */
  @Test
  fun ilControlloPuntualeVedeLeRigheInScritturaMaiLeCestinate() = runBlocking<Unit> {
    provider.insertRow(1)
    provider.insertRow(2, pending = true)
    provider.insertRow(3, trashed = true)
    provider.insertRow(4, name = "Screenshot_4.png", path = "DCIM/Screenshots/")
    provider.insertRow(5, name = "Screenshot_5.png", path = "DCIM/Screenshots/", pending = true)
    provider.insertRow(6, name = "Screenshot_6.png", path = "DCIM/Screenshots/", trashed = true)

    val byId = source.stillThere("external_primary", listOf(1L, 2L, 3L, 9L), emptyList())
    assertThat(byId.map { it.row.id to it.pending }).containsExactly(1L to false, 2L to true)

    val places = listOf("Screenshot_4.png", "Screenshot_5.png", "Screenshot_6.png", "Screenshot_9.png").map { PhonePlace("DCIM/Screenshots/", it) }
    val byPlace = source.stillThere("external_primary", emptyList(), places)
    assertThat(byPlace.map { it.row.id to it.pending }).containsExactly(4L to false, 5L to true)
    // Il percorso conta: lo stesso nome in un'altra cartella non e' quel posto.
    assertThat(source.stillThere("external_primary", emptyList(), listOf(PhonePlace("Pictures/", "Screenshot_4.png")))).isEmpty()
  }

  /**
   * Pacchetto F (FS3-1): la traduzione dell'esito di `stat`, la funzione pura che decide. Solo ENOENT (2) e ENOTDIR (20) dicono "non c'e'";
   * EACCES (13), EPERM (1), EIO (5) e ogni altra eccezione dicono "non so". Gli errno sono passati esplicitamente: in Robolectric non si puo'
   * provocare un EACCES vero di FUSE, e le costanti di `OsConstants` sono quelle del telefono.
   */
  @Test
  fun lEsitoDiStatSiTraduceSoloConENOENTInNonCE() {
    val missing = setOf(ENOENT, ENOTDIR)
    assertThat(AndroidMediaStoreSource.statOutcome(missing) { }).isTrue()
    assertThat(AndroidMediaStoreSource.statOutcome(missing) { throw ErrnoException("stat", ENOENT) }).isFalse()
    assertThat(AndroidMediaStoreSource.statOutcome(missing) { throw ErrnoException("stat", ENOTDIR) }).isFalse()
    for (errno in listOf(EACCES, EPERM, EIO)) {
      assertThat(AndroidMediaStoreSource.statOutcome(missing) { throw ErrnoException("stat", errno) }).isNull()
    }
    assertThat(AndroidMediaStoreSource.statOutcome(missing) { throw SecurityException("no") }).isNull()
    assertThat(AndroidMediaStoreSource.statOutcome(missing) { throw IllegalStateException("no") }).isNull()
  }

  /**
   * Pacchetto F (FS3-1, FS3-5): la prova sul disco con `stat` e il suo errno, non `File.exists`. Un "non c'e'" vale solo se la cartella visibile
   * piu' vicina lo conferma (anche risalendo) e la radice del volume risponde; un errno diverso (accesso negato) a qualunque livello e' "non so".
   */
  @Test
  fun laProvaSulDiscoDistingueCEDaNonCEDaNonSo() = runBlocking<Unit> {
    val root = java.nio.file.Files.createTempDirectory("volume").toFile()
    val denied = HashSet<String>()
    var broken = false
    try {
      java.io.File(root, "DCIM/Camera").mkdirs()
      java.io.File(root, "DCIM/Camera/IMG_1.jpg").writeBytes(byteArrayOf(1))
      java.io.File(root, "DCIM/Camera/IMG_3.jpg").writeBytes(byteArrayOf(3))
      val probe = AndroidMediaStoreSource(
        context = context,
        volumeNames = { setOf("external_primary") },
        volumeRoot = { if (it == "external_primary") root else null },
        statPath = { path ->
          if (broken) throw IllegalStateException("servizio di sistema")
          if (path in denied) throw ErrnoException("stat", EACCES)
          if (!java.io.File(path).exists()) throw ErrnoException("stat", ENOENT)
        },
        missingErrnos = setOf(ENOENT, ENOTDIR),
      )
      val camera = java.io.File(root, "DCIM/Camera").path
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_1.jpg"))).isTrue()
      // ENOENT con la cartella che si vede: non c'e'.
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_2.jpg"))).isFalse()
      // Accesso negato sul file: non so (File.exists direbbe "false").
      denied += java.io.File(camera, "IMG_3.jpg").path
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_3.jpg"))).isNull()
      // ENOENT sul file ma la cartella risponde con accesso negato: non so.
      denied += camera
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_2.jpg"))).isNull()
      denied.clear()
      // Una cartella intera che non c'e' piu', con la sua madre visibile: non c'e'.
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Vecchia/", "IMG_9.jpg"))).isFalse()
      // Posti non validi, volume senza radice, errori qualunque: non so.
      assertThat(probe.exists("1a2b-3c4d", PhonePlace("DCIM/Camera/", "IMG_1.jpg"))).isNull()
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/../../", "IMG_1.jpg"))).isNull()
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/", "Camera/IMG_1.jpg"))).isNull()
      broken = true
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_2.jpg"))).isNull()
      broken = false
      // Il volume tolto: la radice non risponde, non so (mai "non c'e'").
      root.deleteRecursively()
      assertThat(probe.exists("external_primary", PhonePlace("DCIM/Camera/", "IMG_1.jpg"))).isNull()
    } finally {
      root.deleteRecursively()
    }
  }

  /**
   * Pacchetto F (FS3-1, chiavi canoniche): la ricerca per posto del MediaStore vero trova lo stesso posto scritto in NFD o con il nome in
   * maiuscole/minuscole o con l'estensione diversa, e non lo stesso nome in un'altra cartella. La query gira su un SQLite vero (confronto esatto).
   */
  @Test
  fun ilControlloPuntualeTrovaLoStessoPostoConUnAltroSpelling() = runBlocking<Unit> {
    val nfc = "DCIM/Caf\u00e9/"
    val nfd = "DCIM/Cafe\u0301/"
    provider.insertRow(1, name = "IMG_1.JPG", path = nfd)
    provider.insertRow(2, name = "IMG_1.JPG", path = "Pictures/")
    provider.insertRow(3, name = "img_2.jpg", path = nfc)
    provider.insertRow(4, name = "Cr\u00e8me.jpg", path = "DCIM/Camera/")
    val places = listOf(
      PhonePlace(nfc, "IMG_1.jpg"),
      PhonePlace(nfd, "IMG_2.JPG"),
      PhonePlace("DCIM/Camera/", "Cre\u0300me.jpg"),
    )
    val found = source.stillThere("external_primary", emptyList(), places)
    assertThat(found.map { it.row.id }).containsExactly(1L, 3L, 4L)
  }

  @Test
  fun unCursoreNulloEUnErroreNonUnaLibreriaVuota() {
    provider.nullCursor = true
    assertThrows(IOException::class.java) { runBlocking { source.query("external_primary", null, null, 10) } }
    assertThrows(IOException::class.java) { runBlocking { source.allIds("external_primary") } }
  }

  @Test
  fun leFotoSiApronoSoloOriginaliEIVideoSempre() = runBlocking<Unit> {
    val content = FakeMediaContent.jpeg(200_000, seed = 5)
    provider.insertRow(1, content = content)
    provider.insertRow(2, mediaType = 3, content = FakeMediaContent.mp4(1_000, seed = 6))
    val photo = source.query("external_primary", null, null, 10).first { it.id == 1L }
    val video = source.query("external_primary", null, null, 10).first { it.id == 2L }

    // Con ACCESS_MEDIA_LOCATION: setRequireOriginal, letture a intervalli corrette.
    val bytes = source.open(photo)
    try {
      assertThat(bytes.size).isEqualTo(200_000L)
      assertThat(bytes.read(0L until 4L)).isEqualTo(content.copyOfRange(0, 4))
      assertThat(bytes.read(199_990L until 200_100L)).isEqualTo(content.copyOfRange(199_990, 200_000))
      assertThat(bytes.read(300_000L until 300_010L)).isEmpty()
    } finally {
      (bytes as AutoCloseable).close()
    }
    assertThat(MediaStore.getRequireOriginal(provider.openedUris.last())).isTrue()
    assertThat(provider.openedUris.last().pathSegments).contains("images")

    // Senza: la foto non si apre (D9) e il provider non e' nemmeno interpellato; il video si'.
    location = false
    val opened = provider.openedUris.size
    assertThrows(OriginalBytesUnavailableException::class.java) { runBlocking { source.open(photo) } }
    assertThat(provider.openedUris).hasSize(opened)
    (source.open(video) as AutoCloseable).close()
    assertThat(MediaStore.getRequireOriginal(provider.openedUris.last())).isFalse()
    assertThat(provider.openedUris.last().pathSegments).contains("video")

    // Permesso ritirato fra il controllo e l'apertura: e' "in attesa", non un errore di permessi.
    location = true
    provider.locationGranted = false
    assertThrows(OriginalBytesUnavailableException::class.java) { runBlocking { source.open(photo) } }
  }

  /**
   * R6 della revisione 5A: `size` e' la dimensione del momento dell'apertura, `currentSize()` e' un `fstat` di adesso. Un file che cresce
   * dopo l'apertura (e dopo l'ultima lettura del MediaStore) si vede solo da qui: il backup lo confronta con la dimensione del MediaStore
   * dopo aver letto, e una copia che sarebbe un prefisso non diventa mai "al sicuro".
   */
  @Test
  fun r6_laDimensioneDiAdessoVedeUnFileCheCresceDopoLApertura() = runBlocking<Unit> {
    provider.insertRow(1, mediaType = 3, content = FakeMediaContent.mp4(50_000, seed = 7))
    val video = source.query("external_primary", null, null, 10).first { it.id == 1L }
    val bytes = source.open(video) as ContentUriMediaBytes
    try {
      assertThat(bytes.size).isEqualTo(50_000L)
      assertThat(bytes.currentSize()).isEqualTo(50_000L)
      // Il file cresce di 3 KiB mentre e' aperto: la dimensione dell'apertura non cambia, quella di adesso si'.
      provider.fileOf(1L)!!.appendBytes(ByteArray(3_072) { 9 })
      assertThat(bytes.size).isEqualTo(50_000L)
      assertThat(bytes.currentSize()).isEqualTo(53_072L)
      // La lettura resta dentro la dimensione dell'apertura (contratto di `MediaBytes`): oltre, un intervallo vuoto.
      assertThat(bytes.read(50_000L until 50_001L)).isEmpty()
    } finally {
      bytes.close()
    }
  }

  @Test
  fun iCambiamentiSiAccorpano() = runTest {
    val emitted = mutableListOf<Unit>()
    val job = launch { source.changes().toList(emitted) }
    runCurrent()
    // MediaProvider notifica anche sull'alias `external`, con l'_ID in coda: l'osservatore guarda i discendenti.
    repeat(5) { i ->
      context.contentResolver.notifyChange(ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri("external"), i.toLong() + 1), null)
    }
    runCurrent()
    assertThat(emitted).isEmpty()
    advanceTimeBy(1_600)
    assertThat(emitted).hasSize(1)
    context.contentResolver.notifyChange(ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri("external"), 9), null)
    advanceTimeBy(1_600)
    assertThat(emitted).hasSize(2)
    job.cancel()
  }

  /**
   * Audit 7 (cantiere 1): l'URI dell'avviso non si butta. La riga indicata esce **subito** (fronte di salita, nessuna finestra da 1,5 s); gli avvisi
   * ravvicinati di una raffica escono insieme alla fine della finestra breve; un avviso senza riga (la collezione intera) qui non esce.
   */
  @Test
  fun gliAvvisiConLaRigaEsconoSubitoELeRafficheSiAccorpano() = runTest {
    val emitted = mutableListOf<MediaStoreChange>()
    val job = launch { source.liveChanges().toList(emitted) }
    runCurrent()

    // Come il MediaProvider, l'avviso arriva sull'alias `external` (l'osservatore guarda i discendenti): la riga vale per ogni volume esterno.
    context.contentResolver.notifyChange(ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri("external"), 7), null)
    runCurrent()
    assertThat(emitted).hasSize(1)
    assertThat(emitted[0].rows).containsExactly(ChangedRow(null, 7))

    // La pubblicazione dello scatto e un secondo scatto subito dopo: insieme, alla fine della finestra breve.
    context.contentResolver.notifyChange(ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri("external"), 6), null)
    context.contentResolver.notifyChange(ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri("external"), 8), null)
    context.contentResolver.notifyChange(MediaStore.Images.Media.getContentUri("external"), null)
    runCurrent()
    assertThat(emitted).hasSize(1)
    advanceTimeBy(300)
    assertThat(emitted).hasSize(2)
    assertThat(emitted[1].rows).containsExactly(ChangedRow(null, 6), ChangedRow(null, 8))
    job.cancel()
  }

  @Test
  fun laSincronizzazioneVeraSulMediaStoreFinto() = runBlocking<Unit> {
    val db = GalleryDatabase.build(context, name = null)
    try {
      var now = 1_760_000_000_000L
      val catalog = MediaCatalog(db, AccountId.of("alessio"), zone = { ZoneId.of("Europe/Rome") }) { now }
      val access = FakePhoneAccessReader(PhoneAccess(MediaAccess.FULL, mediaLocation = true, volumes = setOf("external_primary")))
      // Pacchetto F (FS3-1): il disco del telefono, perche' la cancellazione detta da deleted_files abbia la sua prova (ENOENT).
      val root = java.nio.file.Files.createTempDirectory("volume").toFile().apply { deleteOnExit() }
      val disk = AndroidMediaStoreSource(
        context = context,
        volumeNames = { setOf("external_primary") },
        deletedFilesSupported = { deletedFiles },
        hasMediaLocation = { location },
        volumeRoot = { root },
        statPath = { path -> if (!java.io.File(path).exists()) throw ErrnoException("stat", ENOENT) },
        missingErrnos = setOf(ENOENT, ENOTDIR),
      )
      val camera = java.io.File(root, "DCIM/Camera").apply { mkdirs() }
      (1L..6L).filter { it != 2L }.forEach { java.io.File(camera, "IMG_$it.jpg").writeBytes(byteArrayOf(1)) }
      val sync = DefaultPhoneLibrarySync(
        source = disk, access = access, catalog = catalog, reads = RoomPhoneCatalogReads(db), clock = { now },
        dispatchers = InlineDispatchers, config = PhoneSyncConfig(batchSize = 2),
      )
      (1L..5L).forEach { provider.insertRow(it, content = FakeMediaContent.jpeg(1_000, seed = it), generation = it) }
      provider.generations["external_primary"] = 5

      val first = sync.syncNow(SyncReason.APP_START)
      assertThat(first.added).isEqualTo(5)
      assertThat(db.mediaDao().count()).isEqualTo(5)

      // Una foto nuova e una cancellata: incrementale e deleted_files.
      provider.insertRow(6, content = FakeMediaContent.jpeg(1_000, seed = 6), generation = 6)
      provider.deleteRow(2, generation = 7)
      provider.generations["external_primary"] = 7
      now += 60_000
      val second = sync.syncNow(SyncReason.CONTENT_CHANGE)
      assertThat(second.fullScan).isFalse()
      assertThat(second.added).isEqualTo(1)
      assertThat(second.vanished).isEqualTo(1)
      val gone = Location.Phone("external_primary", "DCIM/Camera/", "IMG_2.jpg").key.value
      assertThat(db.locationDao().byKey(gone)!!.state).isEqualTo(LocationState.ABSENT.code)
    } finally {
      db.close()
    }
  }

  companion object {
    // Gli errno di Linux (gli stessi su ogni Android): le prove non dipendono da `OsConstants` in Robolectric.
    private const val EPERM = 1
    private const val ENOENT = 2
    private const val EIO = 5
    private const val EACCES = 13
    private const val ENOTDIR = 20

    /** Registra il provider finto per l'autorita' `media`. */
    fun registerMediaProvider(): FakeMediaProvider {
      val info = ProviderInfo().apply { authority = MediaStore.AUTHORITY }
      val controller = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create(info)
      return controller.get()
    }
  }
  @Test
  fun osservatoreAvvisaPrimaDellaFinestraDiAccorpamento() = runTest {
    var invalidations = 0
    var deliveries = 0
    val observed = AndroidMediaStoreSource(context, visibilityChanged = { invalidations++ })
    val job = launch { observed.changes().collect { deliveries++ } }
    runCurrent()
    context.contentResolver.notifyChange(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), null)
    assertThat(invalidations).isEqualTo(1)
    assertThat(deliveries).isEqualTo(0)
    job.cancel()
  }

}
