package dev.pampa.mycloudgallery.editor

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.editor.FluidAdjustment
import dev.antigravity.fluidengine.editor.FluidImageEdit
import dev.pampa.mycloudgallery.ai.bridge.snapshotOf
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.ai.bridge.BridgeRig
import dev.pampa.mycloudgallery.ai.bridge.Cell
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.albums.AlbumCoverCropStore
import dev.pampa.mycloudgallery.core.common.coroutines.DefaultDispatcherProvider
import dev.pampa.mycloudgallery.core.database.GalleryDatabase
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.imaging.decode.ImageFormat
import dev.pampa.mycloudgallery.core.imaging.decode.NoGraphicFormatDecoder
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.PhonePublication
import dev.pampa.mycloudgallery.core.mediastore.contract.PendingCopy
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaIntents
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaWriter
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneSaveSource
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveRequest
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveResult
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaIntents
import dev.pampa.mycloudgallery.core.metadata.noop.NoMetadataExtractor
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.AlbumId
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Fingerprint
import dev.pampa.mycloudgallery.core.model.GeoPoint
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaMetadata
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.MediaSource
import dev.pampa.mycloudgallery.core.model.PersonalFlags
import dev.pampa.mycloudgallery.core.model.QuickHashAlgorithm
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.model.VersionKind
import dev.pampa.mycloudgallery.core.model.domain.Observation
import dev.pampa.mycloudgallery.feature.viewer.editor.PrepareEditResult
import dev.pampa.mycloudgallery.feature.viewer.editor.PreparedEditTarget
import dev.pampa.mycloudgallery.feature.viewer.editor.SaveEditResult
import dev.pampa.mycloudgallery.gallery.allowsLocalPublication
import dev.pampa.mycloudgallery.gallery.AnalysisVisibilityBoundary
import dev.pampa.mycloudgallery.graph.AppLocalDataEraser
import dev.pampa.mycloudgallery.imaging.FluidGraphicFormatDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class AppViewerEditorTest {

  @get:Rule
  val tmp = TemporaryFolder()

  private val app: Application get() = ApplicationProvider.getApplicationContext()

  private fun writeJpeg(name: String, color: Int, w: Int = 32, h: Int = 24): File {
    val file = tmp.newFile(name)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    bmp.recycle()
    return file
  }

  /** Costruisce un file RAW TIFF-based (NEF/CR2) con anteprima JPEG incorporata a piena risoluzione (tags 513/514). */
  private fun writeSyntheticRawWithPreview(name: String, previewW: Int, previewH: Int): File {
    val jpegOut = ByteArrayOutputStream()
    val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 200)) }
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, jpegOut)
    bmp.recycle()
    val jpeg = jpegOut.toByteArray()

    // Header TIFF LE (8) + IFD0 con 2 voci (2 + 2*12 + 4 = 30) -> payload JPEG a offset 38.
    val jpegOffset = 38
    val buf = ByteBuffer.allocate(jpegOffset + jpeg.size).order(ByteOrder.LITTLE_ENDIAN)
    buf.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
    buf.putShort(2) // 2 IFD entries
    // Tag 513 (JPEGInterchangeFormat), type 4 (LONG), count 1, value = jpegOffset
    buf.putShort(513).putShort(4).putInt(1).putInt(jpegOffset)
    // Tag 514 (JPEGInterchangeFormatLength), type 4 (LONG), count 1, value = jpeg.size
    buf.putShort(514).putShort(4).putInt(1).putInt(jpeg.size)
    buf.putInt(0) // next IFD = 0
    buf.put(jpeg)
    return tmp.newFile(name).apply { writeBytes(buf.array()) }
  }

  private fun sha256Of(bytes: ByteArray): Sha256 =
    Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })

  private class RecordingPhoneWriter(
    val outDir: File,
    private val filesById: MutableMap<Long, File>,
    var failAfterBeforePublish: Boolean = false,
  ) : PhoneMediaWriter {
    var afterCopy: suspend () -> Unit = {}
    var afterLink: suspend () -> Unit = {}
    var savedCount = 0
    var lastWrittenFile: File? = null
    private var nextId = 500L

    override suspend fun saveToPictures(
      request: SaveRequest,
      source: PhoneSaveSource,
      expectedSha256: Sha256?,
      progress: (Long) -> Unit,
      beforePublish: suspend (PendingCopy) -> Unit,
    ): SaveResult {
      val buf = ByteArrayOutputStream()
      source.copyTo { chunk, len -> buf.write(chunk, 0, len) }
      val bytes = buf.toByteArray()
      val sha = Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
      val id = ++nextId
      val file = File(outDir, "ms_${id}_${request.displayName}").apply { writeBytes(bytes) }
      val location = Location.Phone(
        volume = "external_primary",
        relativePath = "Pictures/MyCloud Gallery/",
        displayName = request.displayName,
        mediaStoreId = id,
        mediaStoreVersion = "v1",
      )
      val pending = PendingCopy(location, sha, bytes.size.toLong())
      if (failAfterBeforePublish) {
        file.delete()
        return SaveResult.Failed("errore simulato MediaStore")
      }
      try {
        afterCopy()
        beforePublish(pending)
        afterLink()
        val published = request.publish(pending, PhonePublication({
          filesById[id] = file
          lastWrittenFile = file
          savedCount++
          true
        }) {
          if (filesById.remove(id) != null) savedCount--
          file.delete()
        })
        return if (published) SaveResult.Saved(pending) else SaveResult.Failed("revocata")
      } finally {
        if (id !in filesById) file.delete()
      }
    }
  }

  @Test
  fun b1_graphicDecoderDecodificaRawESvgAPienaRisoluzioneOltre1024Px() = runBlocking {
    val decoder = FluidGraphicFormatDecoder(app)

    // 1. RAW (NEF) con anteprima incorporata 2400x1600 -> deve uscire 2400x1600 (NON 1024x683!).
    val rawFile = writeSyntheticRawWithPreview("photo.nef", previewW = 2400, previewH = 1600)
    val rawBitmap = decoder.decodeUri(Uri.fromFile(rawFile), "image/x-nikon-nef", maxSidePx = 4096, cancel = CancellationSignal())
    assertThat(rawBitmap).isNotNull()
    assertThat(rawBitmap!!.width).isEqualTo(2400)
    assertThat(rawBitmap.height).isEqualTo(1600)
    rawBitmap.recycle()

    // 2. SVG 2400x1600 -> deve rasterizzarsi a 2400x1600 (NON 1024 px!).
    val svgFile = tmp.newFile("vector.svg").apply {
      writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="2400" height="1600"><rect width="2400" height="1600" fill="#123456"/></svg>""")
    }
    val svgBitmap = decoder.decodeUri(Uri.fromFile(svgFile), "image/svg+xml", maxSidePx = 4096, cancel = CancellationSignal())
    assertThat(svgBitmap).isNotNull()
    assertThat(svgBitmap!!.width).isEqualTo(2400)
    assertThat(svgBitmap.height).isEqualTo(1600)
    svgBitmap.recycle()

    // 3. Mappatura estensioni intatta.
    assertThat(FluidGraphicFormatDecoder.syntheticNameFor("image/x-canon-cr3", null)).isEqualTo("media.cr3")
    assertThat(FluidGraphicFormatDecoder.syntheticNameFor(null, ImageFormat.PSD)).isEqualTo("media.psd")

    // 4. Parsing reale di un contenitore Canon CR3 (`ftypcrx ` + `uuid` Canon meta `CMT1` + `uuid` Preview `PRVW` 1600x1200).
    val cr3File = writeSyntheticCr3("photo.cr3", previewW = 1600, previewH = 1200, make = "Canon")
    val cr3Bitmap = decoder.decodeUri(Uri.fromFile(cr3File), "image/x-canon-cr3", maxSidePx = 4096, cancel = CancellationSignal())
    assertThat(cr3Bitmap).isNotNull()
    assertThat(cr3Bitmap!!.width).isEqualTo(1600)
    assertThat(cr3Bitmap.height).isEqualTo(1200)
    cr3Bitmap.recycle()
    val cmtStreams = dev.pampa.mycloudgallery.imaging.RawFullPreviewDecoder.extractCr3ExifStreams(cr3File.readBytes())
    assertThat(cmtStreams).hasSize(1)
    val cmtExif = cmtStreams.single().use { ExifInterface(it) }
    assertThat(cmtExif.getAttribute(ExifInterface.TAG_MAKE)).isEqualTo("Canon")
  }

  private fun writeSyntheticCr3(name: String, previewW: Int, previewH: Int, make: String): File {
    fun box(type: String, payload: ByteArray): ByteArray =
      ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        .putInt(8 + payload.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()

    // Mini-TIFF CMT1 con tag 271 (Make).
    val makeBytes = (make + "\u0000").toByteArray(Charsets.US_ASCII)
    val makeOffset = 8 + 2 + 12 + 4
    val cmt1 = ByteBuffer.allocate(makeOffset + makeBytes.size).order(ByteOrder.LITTLE_ENDIAN)
      .put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
      .putShort(1)
      .putShort(271).putShort(2).putInt(makeBytes.size).putInt(makeOffset)
      .putInt(0)
      .put(makeBytes)
      .array()

    val metaUuid = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
      .putLong(0x85c0b687820f11e0UL.toLong()).putLong(0x8111f4ce462b6a48UL.toLong()).array()
    val cmt1Box = box("CMT1", cmt1)
    val metaBox = box("uuid", metaUuid + cmt1Box)
    val moov = box("moov", metaBox)

    val jpegOut = ByteArrayOutputStream()
    val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(10, 80, 160)) }
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, jpegOut)
    bmp.recycle()
    val jpeg = jpegOut.toByteArray()

    val prvwPayload = ByteBuffer.allocate(16 + jpeg.size).order(ByteOrder.BIG_ENDIAN)
      .putInt(0).putInt(0).putInt(0).putInt(jpeg.size).put(jpeg).array()
    val prvwBox = box("PRVW", prvwPayload)
    val previewUuid = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
      .putLong(0xeaf42b5e1c984b88UL.toLong()).putLong(0xb9fbb7dc406e4d16UL.toLong()).putLong(0L).array()
    val previewBox = box("uuid", previewUuid + prvwBox)

    val ftyp = box("ftyp", "crx \u0000\u0000\u0000\u0000crx isom".toByteArray(Charsets.ISO_8859_1))
    return tmp.newFile(name).apply { writeBytes(ftyp + moov + previewBox) }
  }

  @Test
  fun m4_m5_albumCoverCropStoreRispettaBudgetMemoriaSiPulisceSuEliminaResetNascondiEAzzeraConLocalData() = runBlocking {
    // M4: `album-covers` e' incluso in AppLocalDataEraser.MEDIA_DIRS.
    assertThat(AppLocalDataEraser.MEDIA_DIRS).contains(AlbumCoverCropStore.DIR_NAME)

    val store = AlbumCoverCropStore(app, maxCacheBytes = 20_000L, maxEntries = 2)
    store.clearAll()
    val album1 = AlbumId.random()
    val album2 = AlbumId.random()
    val album3 = AlbumId.random()
    val media1 = MediaId.random()
    val media2 = MediaId.random()
    val media3 = MediaId.random()

    val bmp1 = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
    val bmp2 = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
    val bmp3 = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
    try {
      // M3: il chiamante ricicla subito `bmp1`, ma l'immagine in cache resta valida e non riciclata.
      assertThat(store.save(album1, media1, bmp1)).isTrue()
      bmp1.recycle()
      val state1 = store.imageOf(album1, media1)
      assertThat(state1.value).isNotNull()

      // M5: salvare una 2a e 3a copertina mantiene la cache entro `maxCacheBytes` / `maxEntries`.
      assertThat(store.save(album2, media2, bmp2)).isTrue()
      assertThat(store.save(album3, media3, bmp3)).isTrue()
      assertThat(store.cachedCount).isAtMost(2)
      assertThat(store.cachedBytes).isAtMost(20_000L)

      // M4: nascondere `media2` cancella disco e stato in memoria.
      store.clearMedia(media2)
      assertThat(store.imageOf(album2, media2).value).isNull()

      // M4: ripristinare copertina automatica (`clearAlbum`) su `album3` cancella disco e stato in memoria.
      store.clearAlbum(album3)
      assertThat(store.imageOf(album3, media3).value).isNull()
    } finally {
      if (!bmp1.isRecycled) bmp1.recycle()
      bmp2.recycle()
      bmp3.recycle()
      store.clearAll()
    }
  }

  private fun conFoto(
    parziale: Boolean = false,
    selezione: MutableSet<MediaId> = mutableSetOf(),
    prova: suspend (AppViewerEditor, RecordingPhoneWriter, MediaCatalog, MediaId, BridgeRig, AnalysisVisibilityBoundary) -> Unit,
  ) = runBlocking<Unit> {
    val db = GalleryDatabase.build(app, name = null)
    try {
      val me = AccountId.of("alessio")
      val catalog = MediaCatalog(db, me)
      val original = writeJpeg("iniziale.jpg", Color.RED)
      val bytes = original.readBytes()
      val id = catalog.record(
        Observation(
          location = Location.Phone("external_primary", "DCIM/", "iniziale.jpg", mediaStoreId = 10L),
          stamp = FileStamp(bytes.size.toLong(), 1_700_000_000_000L),
          fingerprint = Fingerprint(bytes.size.toLong(), QuickHashAlgorithm.ofContent(bytes), sha256Of(bytes)),
          kind = MediaKind.PHOTO, source = MediaSource.CAMERA,
        ),
      ).mediaId!!
      lateinit var rig: BridgeRig
      val chosen = if (parziale) selezione.apply { add(id) } else null
      val access = if (parziale) MediaAccess.PARTIAL else MediaAccess.FULL
      val boundary = AnalysisVisibilityBoundary(
        authorized = { access == MediaAccess.FULL && chosen == null }, snapshot = { rig.timeline.value },
        publicationAccess = { media -> allowsLocalPublication(media, access, access, chosen) },
      )
      rig = BridgeRig(listOf(Cell(id)), boundary = boundary)
      if (parziale) rig.timeline.value = null
      GalleryAiBridgePorts.install(app, rig.host)
      val dir = tmp.newFolder("copie")
      val writer = RecordingPhoneWriter(dir, mutableMapOf())
      val editor = AppViewerEditor(
        app, { catalog }, object : PhoneMediaIntents by FakePhoneMediaIntents() {
          override fun uriOf(ref: MediaRef.Phone): Uri = Uri.fromFile(original)
        }, writer, { NoMetadataExtractor }, NoGraphicFormatDecoder, { null }, { null }, { me }, DefaultDispatcherProvider,
      )
      prova(editor, writer, catalog, id, rig, boundary)
    } finally {
      GalleryAiBridgePorts.reset()
      db.close()
    }
  }

  @Test
  fun accessoParziale_senzaLaFotoNellaSelezioneNonSiPubblica() {
    val selezione = mutableSetOf<MediaId>()
    conFoto(parziale = true, selezione = selezione) { editor, writer, _, id, rig, boundary ->
      val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
      assertThat(boundary.canPublish(id)).isTrue()
      selezione.remove(id)
      boundary.changed()
      assertThat(target.canPublish()).isTrue()
      assertThat(boundary.canPublish(id)).isFalse()
      assertThat(rig.live.value!!.indexOf(id)).isAtLeast(0)
      assertThat(editor.saveEdited(target, writeJpeg("esclusa.jpg", Color.BLUE), "image/jpeg", null, 32, 24))
        .isEqualTo(SaveEditResult.Failed)
      assertThat(writer.savedCount).isEqualTo(0)
    }
  }

  @Test
  fun unArrivoInTestaDuranteFine_nonRitiraLaModifica() = conFoto { editor, writer, _, id, rig, _ ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    val nuova = snapshotOf(Cell(MediaId.random()), Cell(id))
    writer.afterLink = {
      // Cambio reale tra la risoluzione e la verifica della posizione.
      rig.live.value = object : TimelineSnapshot by rig.snapshot {
        override fun indexOf(id: MediaId): Int = rig.snapshot.indexOf(id).also { rig.live.value = nuova }
        override fun idAt(i: Int): MediaId = rig.snapshot.idAt(i).also { rig.live.value = nuova }
      }
    }
    val result = editor.saveEdited(target, writeJpeg("spostata.jpg", Color.BLUE), "image/jpeg", null, 32, 24)
    assertThat(rig.live.value).isSameInstanceAs(nuova)
    assertThat(result).isInstanceOf(SaveEditResult.Saved::class.java)
    assertThat(writer.savedCount).isEqualTo(1)
  }

  @Test
  fun seLaFotoSiSpostaDuranteLaRegistrazioneSiRiprovaFuoriDaRoom() = conFoto { editor, writer, catalog, id, rig, _ ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    val nuova = snapshotOf(Cell(MediaId.random()), Cell(id))
    writer.afterCopy = {
      rig.live.value = object : TimelineSnapshot by rig.snapshot {
        private var letture = 0
        override fun kindAt(i: Int): MediaKind {
          // Il primo controllo e' quello prima della transazione. Il secondo
          // precede il controllo finale di Room, che deve annullare e ritentare.
          if (++letture == 2) rig.live.value = nuova
          return rig.snapshot.kindAt(i)
        }
      }
    }
    val result = editor.saveEdited(target, writeJpeg("durante.jpg", Color.BLUE), "image/jpeg", null, 32, 24)
    assertThat(rig.live.value).isSameInstanceAs(nuova)
    assertThat(result).isInstanceOf(SaveEditResult.Saved::class.java)
    assertThat(writer.savedCount).isEqualTo(1)
    assertThat(catalog.media(id)!!.versions).hasSize(2)
  }

  @Test
  fun unaPrenotazioneOccupataRitiraSoloIlTentativo_eFineRiprova() = conFoto { editor, writer, catalog, id, _, boundary ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    var result: SaveEditResult? = null
    boundary.publish(id) {
      result = runBlocking { editor.saveEdited(target, writeJpeg("occupata.jpg", Color.BLUE), "image/jpeg", null, 32, 24) }
      true
    }
    assertThat(result).isEqualTo(SaveEditResult.Withdrawn)
    assertThat(writer.savedCount).isEqualTo(0)
    assertThat(catalog.media(id)!!.versions).hasSize(1)
    assertThat(editor.saveEdited(target, writeJpeg("ritenta.jpg", Color.BLUE), "image/jpeg", null, 32, 24))
      .isInstanceOf(SaveEditResult.Saved::class.java)
  }

  @Test
  fun nascondiSuUnAltraFoto_ritiraSoloLaPubblicazioneEPermetteDiRiprovare() = conFoto { editor, writer, _, id, _, boundary ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    writer.afterLink = { boundary.transitionFor(setOf(MediaId.random())) {} }
    assertThat(editor.saveEdited(target, writeJpeg("altra.jpg", Color.BLUE), "image/jpeg", null, 32, 24))
      .isEqualTo(SaveEditResult.Withdrawn)
    assertThat(writer.savedCount).isEqualTo(0)
    writer.afterLink = {}
    assertThat(editor.saveEdited(target, writeJpeg("ancora.jpg", Color.BLUE), "image/jpeg", null, 32, 24))
      .isInstanceOf(SaveEditResult.Saved::class.java)
  }

  @Test
  fun avvisoMediaStoreDellaPropriaCopia_nonRevocaFine() = conFoto { editor, writer, _, id, _, boundary ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    writer.afterCopy = { boundary.contentChanged() }
    val saved = editor.saveEdited(target, writeJpeg("avviso.jpg", Color.BLUE), "image/jpeg", null, 32, 24)
    assertThat(boundary.canResolve()).isFalse()
    assertThat(saved).isInstanceOf(SaveEditResult.Saved::class.java)
    assertThat(writer.savedCount).isEqualTo(1)
    assertThat(boundary.listenerCount).isEqualTo(0)
  }

  @Test
  fun avvisoDiUnAltraAppPrimaDiFine_nonRevocaLaFoto() = conFoto { editor, writer, _, id, _, boundary ->
    val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
    boundary.contentChanged()
    assertThat(editor.saveEdited(target, writeJpeg("avviso-esterno.jpg", Color.BLUE), "image/jpeg", "v1", 32, 24))
      .isInstanceOf(SaveEditResult.Saved::class.java)
    assertThat(writer.savedCount).isEqualTo(1)
  }

  @Test
  fun accessoParziale_laFotoSceltaSiSalvaAncheSenzaIstantaneaCompleta() =
    conFoto(parziale = true) { editor, writer, _, id, rig, boundary ->
      val target = (editor.prepare(id, false, false) as PrepareEditResult.Ready).target
      assertThat(rig.timeline.value).isNull()
      assertThat(boundary.canResolve()).isFalse()
      assertThat(editor.saveEdited(target, writeJpeg("annota.jpg", Color.BLUE), "image/jpeg", null, 32, 24))
        .isInstanceOf(SaveEditResult.Saved::class.java)
      assertThat(writer.savedCount).isEqualTo(1)
    }

  @Test
  fun nascondiDuranteLaCopia_bloccaQuelTentativoEMostraConsenteUnNuovoFine() =
    conFoto { editor, writer, catalog, id, rig, boundary ->
      val target = (editor.prepare(id, true, false) as PrepareEditResult.Ready).target
      writer.afterCopy = {
        boundary.transition {
          rig.forgetLive(id)
          catalog.setPersonalFlags(id, PersonalFlags(hidden = true))
        }
      }
      val out = writeJpeg("ritirata.jpg", Color.BLUE)
      assertThat(editor.saveEdited(target, out, "image/jpeg", null, 32, 24)).isEqualTo(SaveEditResult.Failed)
      assertThat(writer.savedCount).isEqualTo(0)
      assertThat(catalog.media(id)!!.versions).hasSize(1)
      assertThat(out.exists()).isFalse()
      boundary.transition {
        catalog.setPersonalFlags(id, PersonalFlags(hidden = false))
        rig.live.value = rig.snapshot
      }
      writer.afterCopy = {}
      assertThat(editor.saveEdited(target, writeJpeg("ripresa.jpg", Color.GREEN), "image/jpeg", null, 32, 24))
        .isInstanceOf(SaveEditResult.Saved::class.java)
      assertThat(writer.savedCount).isEqualTo(1)
    }

  @Test
  fun nascondiDuranteLaCopiaODopoIlCommit_nonPubblicaModificaAriaOAnnota() =
    conFoto { editor, writer, catalog, id, rig, _ ->
      val parent = catalog.media(id)!!.currentVersionId
      for (mode in listOf("modifica", "aria", "annota")) {
        for (whenHidden in listOf("copia", "commit", "istantanea", "blocco")) {
          val target = (editor.prepare(id, mode != "annota", false) as PrepareEditResult.Ready).target
          val out = writeJpeg("$mode-$whenHidden.jpg", Color.BLUE)
          var registered = false
          writer.afterCopy = {
            if (whenHidden == "copia") catalog.setPersonalFlags(id, PersonalFlags(hidden = true))
          }
          writer.afterLink = {
            registered = catalog.media(id)!!.currentVersionId != parent
            when (whenHidden) {
              "commit" -> catalog.setPersonalFlags(id, PersonalFlags(hidden = true))
              "istantanea" -> rig.forgetLive(id)
              "blocco" -> GalleryAiBridgePorts.onLocked()
            }
          }
          val recipe = if (mode == "modifica") "v1" else null
          assertThat(editor.saveEdited(target, out, "image/jpeg", recipe, 32, 24)).isEqualTo(SaveEditResult.Failed)
          assertThat(registered).isEqualTo(whenHidden != "copia")
          assertThat(out.exists()).isFalse()
          assertThat(writer.outDir.listFiles().orEmpty()).isEmpty()
          assertThat(writer.savedCount).isEqualTo(0)
          assertThat(catalog.media(id)!!.versions).hasSize(1)
          assertThat(catalog.media(id)!!.currentVersionId).isEqualTo(parent)
          assertThat(catalog.media(id)!!.locations).hasSize(1)
          target.cleanup()
          rig.live.value = rig.snapshot
          catalog.setPersonalFlags(id, PersonalFlags(hidden = false))
        }
      }
    }

  @Test
  fun a1_a2_a3_b1_cicloCompletoConUriDistintiAnnotaPoiModificaRollbackAtomicoEGpsOscurato() = runBlocking {
    val db = GalleryDatabase.build(app, name = null)
    try {
      val me = AccountId.of("alessio")
      val catalog = MediaCatalog(db, me)
      val origFile = writeJpeg("orig.jpg", Color.RED)
      // A3: simula sorgente con tag GPS oscurati a (0,0) e coordinate vere nel catalogo.
      ExifInterface(origFile).apply {
        setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:09:10 11:22:33")
        setAttribute(ExifInterface.TAG_MAKE, "Samsung")
        setAttribute(ExifInterface.TAG_GPS_LATITUDE, "0/1,0/1,0/1")
        setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
        setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "0/1,0/1,0/1")
        setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
        setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        saveAttributes()
      }
      val origBytes = origFile.readBytes()
      val origFp = Fingerprint(origBytes.size.toLong(), QuickHashAlgorithm.ofContent(origBytes), sha256Of(origBytes))

      val visibleId = catalog.record(
        Observation(
          location = Location.Phone("external_primary", "DCIM/Camera/", "IMG_1.jpg", mediaStoreId = 10L, mediaStoreVersion = "v1"),
          stamp = FileStamp(origBytes.size.toLong(), 1_700_000_000_000L),
          fingerprint = origFp,
          kind = MediaKind.PHOTO,
          source = MediaSource.CAMERA,
        ),
      ).mediaId!!
      GalleryAiBridgePorts.install(app, BridgeRig(listOf(Cell(visibleId))).host)
      val origVersionId = catalog.media(visibleId)!!.currentVersionId
      catalog.updateMetadata(
        origVersionId,
        MediaMetadata(mimeType = "image/jpeg", width = 32, height = 24, location = GeoPoint(45.4642, 9.1900)),
      )

      // File PSD: non modificabile (B1).
      val psdBytes = "8BPS_fake_psd_bytes".toByteArray()
      val psdId = catalog.record(
        Observation(
          location = Location.Phone("external_primary", "Download/", "layers.psd", mediaStoreId = 12L, mediaStoreVersion = "v1"),
          stamp = FileStamp(psdBytes.size.toLong(), 1_700_000_000_000L),
          fingerprint = Fingerprint(psdBytes.size.toLong(), QuickHashAlgorithm.ofContent(psdBytes), sha256Of(psdBytes)),
          kind = MediaKind.PHOTO,
          source = MediaSource.OTHER,
        ),
      ).mediaId!!
      catalog.updateMetadata(catalog.media(psdId)!!.currentVersionId, MediaMetadata(mimeType = "image/vnd.adobe.photoshop"))

      // File nascosto: sempre rifiutato (E-H1).
      val hiddenBytes = origBytes + byteArrayOf(1)
      val hiddenId = catalog.record(
        Observation(
          location = Location.Phone("external_primary", "DCIM/Camera/", "IMG_HIDDEN.jpg", mediaStoreId = 11L, mediaStoreVersion = "v1"),
          stamp = FileStamp(hiddenBytes.size.toLong(), 1_700_000_000_000L),
          fingerprint = Fingerprint(hiddenBytes.size.toLong(), QuickHashAlgorithm.ofContent(hiddenBytes), sha256Of(hiddenBytes)),
          kind = MediaKind.PHOTO,
          source = MediaSource.CAMERA,
        ),
        hidden = true,
      ).mediaId!!
      val hiddenVersionId = catalog.media(hiddenId)!!.currentVersionId
      catalog.updateMetadata(hiddenVersionId, MediaMetadata(mimeType = "image/jpeg", width = 32, height = 24))

      val filesById = mutableMapOf(10L to origFile)
      val writer = RecordingPhoneWriter(tmp.newFolder("mediastore"), filesById)
      val intents = object : PhoneMediaIntents by FakePhoneMediaIntents() {
        override fun uriOf(ref: MediaRef.Phone): Uri =
          Uri.fromFile(requireNotNull(filesById[ref.mediaStoreId]) { "File mancante per id=${ref.mediaStoreId}" })
      }
      val editor = AppViewerEditor(
        context = app,
        catalogProvider = { catalog },
        intents = intents,
        phoneWriter = writer,
        extractor = { NoMetadataExtractor },
        graphicDecoder = NoGraphicFormatDecoder,
        originals = { null },
        fiveB = { null },
        account = { me },
        dispatchers = DefaultDispatcherProvider,
      )

      // A3: verifica `setRequireOriginal` con ACCESS_MEDIA_LOCATION concesso.
      Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
      val msUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI.buildUpon().appendPath("42").build()
      val reqOrig = editor.requireOriginalIfPermitted(msUri)
      assertThat(reqOrig.toString()).contains("requireOriginal=1")

      // B1: PSD non e' modificabile.
      assertThat(editor.canEdit(psdId)).isFalse()
      assertThat(editor.prepare(psdId, preferOriginalForRecipe = true, hintUltraHdr = false))
        .isEqualTo(PrepareEditResult.Unavailable)

      // E-H1: Nascosto rifiutato su canEdit, prepare e saveEdited.
      assertThat(editor.canEdit(hiddenId)).isFalse()
      assertThat(editor.prepare(hiddenId, preferOriginalForRecipe = true, hintUltraHdr = false))
        .isEqualTo(PrepareEditResult.Unavailable)
      val hiddenExport = writeJpeg("hidden_out.jpg", Color.BLACK)
      assertThat(
        editor.saveEdited(
          target = PreparedEditTarget(hiddenId, hiddenVersionId, Uri.fromFile(origFile), null, Uri.fromFile(origFile), null, true, false, false),
          exportedFile = hiddenExport,
          mimeType = "image/jpeg",
          editRecipe = null,
          widthPx = 32,
          heightPx = 24,
        ),
      ).isEqualTo(SaveEditResult.Failed)
      assertThat(writer.savedCount).isEqualTo(0)
      assertThat(hiddenExport.exists()).isFalse()

      // A2: errore nel writer -> nessuna versione orfana in Room.
      writer.failAfterBeforePublish = true
      val failedExport = writeJpeg("fail_out.jpg", Color.GRAY)
      val prepFail = editor.prepare(visibleId, preferOriginalForRecipe = true, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(
        editor.saveEdited(prepFail.target, failedExport, "image/jpeg", editRecipe = null, widthPx = 32, heightPx = 24),
      ).isEqualTo(SaveEditResult.Failed)
      assertThat(catalog.media(visibleId)!!.versions).hasSize(1)
      assertThat(catalog.media(visibleId)!!.currentVersionId).isEqualTo(origVersionId)
      writer.failAfterBeforePublish = false

      // 1. Modifica v0 (ORIGINAL) -> v1 con ricetta R1 + GPS recuperato dal catalogo (A3).
      val prep0 = editor.prepare(visibleId, preferOriginalForRecipe = true, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(prep0.target.baseIsOriginal).isTrue()
      assertThat(prep0.target.sourceUri).isEqualTo(Uri.fromFile(origFile))
      val recipe1 = FluidImageEdit.Original.with(FluidAdjustment.Exposure, 0.3f).encode()
      val v1Saved = editor.saveEdited(
        prep0.target,
        writeJpeg("v1_out.jpg", Color.BLUE, w = 24, h = 32),
        "image/jpeg",
        recipe1,
        24,
        32,
      ) as SaveEditResult.Saved
      val v1File = writer.lastWrittenFile!!
      val v1Exif = ExifInterface(v1File)
      assertThat(v1Exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2024:09:10 11:22:33")
      assertThat(v1Exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1)).isEqualTo(ExifInterface.ORIENTATION_NORMAL)
      val coords = FloatArray(2)
      @Suppress("DEPRECATION")
      assertThat(v1Exif.getLatLong(coords)).isTrue()
      assertThat(coords[0].toDouble()).isWithin(1e-3).of(45.4642)
      assertThat(coords[1].toDouble()).isWithin(1e-3).of(9.1900)
      assertThat(catalog.media(visibleId)!!.currentVersion.kind).isEqualTo(VersionKind.EDITED)
      assertThat(catalog.editRecipe(v1Saved.versionId)).isEqualTo(recipe1)

      // 2. Riaprendo Modifica su v1 (ha ricetta R1): riapre davvero `origFile` (NON `v1File`) con `baseIsOriginal = true`!
      val prepReopen = editor.prepare(visibleId, preferOriginalForRecipe = true, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(prepReopen.target.sourceUri).isEqualTo(Uri.fromFile(origFile))
      assertThat(prepReopen.target.baseIsOriginal).isTrue()
      assertThat(prepReopen.target.savedRecipe).isEqualTo(recipe1)

      // 3. A1: Annota su v1 -> apre `v1File` (`preferOriginalForRecipe = false`), salva v2 SENZA ricetta.
      val prepMarkup = editor.prepare(visibleId, preferOriginalForRecipe = false, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(prepMarkup.target.sourceUri).isEqualTo(Uri.fromFile(v1File))
      assertThat(prepMarkup.target.baseIsOriginal).isFalse()
      val v2Saved = editor.saveEdited(
        prepMarkup.target,
        writeJpeg("v2_markup.jpg", Color.GREEN, w = 24, h = 32),
        "image/jpeg",
        editRecipe = null,
        widthPx = 24,
        heightPx = 32,
      ) as SaveEditResult.Saved
      val v2File = writer.lastWrittenFile!!
      assertThat(catalog.editRecipe(v2Saved.versionId)).isNull()

      // 4. A1: Modifica su v2 (annotata) -> DEVE aprire `v2File` con `baseIsOriginal = false` e NON persistere ricetta!
      val prepAfterMarkup = editor.prepare(visibleId, preferOriginalForRecipe = true, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(prepAfterMarkup.target.sourceUri).isEqualTo(Uri.fromFile(v2File))
      assertThat(prepAfterMarkup.target.baseIsOriginal).isFalse()
      assertThat(prepAfterMarkup.target.savedRecipe).isNull()
      val recipe2 = FluidImageEdit.Original.with(FluidAdjustment.Contrast, 0.4f).encode()
      val v3Saved = editor.saveEdited(
        prepAfterMarkup.target,
        writeJpeg("v3_after_markup.jpg", Color.DKGRAY, w = 24, h = 32),
        "image/jpeg",
        editRecipe = recipe2, // anche se passata, difesa in profondita' la azzera perche' baseIsOriginal == false
        widthPx = 24,
        heightPx = 32,
      ) as SaveEditResult.Saved
      val v3File = writer.lastWrittenFile!!
      assertThat(catalog.editRecipe(v3Saved.versionId)).isNull()

      // 5. A1: Riaprendo Modifica su v3 -> apre `v3File`, MAI `origFile` (l'annotazione non sparisce!).
      val prepAfterV3 = editor.prepare(visibleId, preferOriginalForRecipe = true, hintUltraHdr = false) as PrepareEditResult.Ready
      assertThat(prepAfterV3.target.sourceUri).isEqualTo(Uri.fromFile(v3File))
      assertThat(prepAfterV3.target.baseIsOriginal).isFalse()
    } finally {
      GalleryAiBridgePorts.reset()
      db.close()
    }
  }
}
