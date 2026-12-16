package dev.pampa.mycloudgallery.editor

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import dev.antigravity.fluidengine.editor.FluidImageEdit
import dev.pampa.mycloudgallery.ai.bridge.GalleryAiBridgePorts
import dev.pampa.mycloudgallery.backup.FiveBGraph
import dev.pampa.mycloudgallery.backup.LocalFileBytes
import dev.pampa.mycloudgallery.core.common.coroutines.DispatcherProvider
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.database.MediaCatalog
import dev.pampa.mycloudgallery.core.imaging.decode.GraphicFormatDecoder
import dev.pampa.mycloudgallery.core.imaging.decode.ImageSniffer
import dev.pampa.mycloudgallery.core.imaging.viewer.OriginalFetch
import dev.pampa.mycloudgallery.core.imaging.viewer.OriginalFetcher
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaIntents
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaWriter
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneSaveSource
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveRequest
import dev.pampa.mycloudgallery.core.mediastore.contract.SaveResult
import dev.pampa.mycloudgallery.core.metadata.contract.ExtractHints
import dev.pampa.mycloudgallery.core.metadata.contract.Extraction
import dev.pampa.mycloudgallery.core.metadata.contract.MetadataExtractor
import dev.pampa.mycloudgallery.core.metadata.write.ShotExifPreserver
import dev.pampa.mycloudgallery.core.model.AccountId
import dev.pampa.mycloudgallery.core.model.ContentKey
import dev.pampa.mycloudgallery.core.model.FileStamp
import dev.pampa.mycloudgallery.core.model.Location
import dev.pampa.mycloudgallery.core.model.LocationState
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.core.model.MediaMetadata
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.model.MediaTrait
import dev.pampa.mycloudgallery.core.model.MediaVersion
import dev.pampa.mycloudgallery.core.model.Sha256
import dev.pampa.mycloudgallery.core.model.VersionId
import dev.pampa.mycloudgallery.feature.viewer.editor.PrepareEditResult
import dev.pampa.mycloudgallery.feature.viewer.editor.PreparedEditTarget
import dev.pampa.mycloudgallery.feature.viewer.editor.SaveEditResult
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerAiEditPort
import dev.pampa.mycloudgallery.feature.viewer.editor.ViewerEditorPort
import dev.pampa.mycloudgallery.imaging.RawFullPreviewDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * Implementazione applicativa di [ViewerEditorPort] (Fase 4 R35):
 * - risolve la sorgente locale (`Location.Phone` con `MediaStore.setRequireOriginal` D9 per non perdere il GPS,
 *   oppure `OriginalFetcher` per i media solo-NAS);
 * - legge `media_version.edit_recipe` (Room v8) e riapre dall'`ORIGINAL` quando la ricetta e' valida, tracciando
 *   [PreparedEditTarget.baseIsOriginal] (A1) cosi' la ricetta si persiste SOLO quando la base e' davvero l'`ORIGINAL`;
 * - decodifica i formati grafici estesi (RAW CR2/CR3/NEF/ARW, TIFF, SVG) a piena risoluzione (fino a 4096 px / 16 MP, B1)
 *   e non offre modifiche distruttive sui file Photoshop PSD/PSB a livelli;
 * - re-inietta obbligatoriamente gli EXIF di scatto ([ShotExifPreserver], compresi blocchi `CMT1`/`CMT2`/`CMT4` CR3 e
 *   fallback valido del catalogo se il GPS risultasse oscurato, A3);
 * - registra versione, ricetta, copia MediaStore e metadati in **una sola transazione Room** ([MediaCatalog.addEditedVersionWithCopy])
 *   protetta da [NonCancellable] (A2);
 * - non scrive MAI un media nascosto nel MediaStore pubblico (E-H1 / E-S5).
 */
class AppViewerEditor(
  context: Context,
  private val catalogProvider: suspend () -> MediaCatalog?,
  private val intents: PhoneMediaIntents,
  private val phoneWriter: PhoneMediaWriter,
  private val extractor: () -> MetadataExtractor,
  private val graphicDecoder: GraphicFormatDecoder,
  private val originals: () -> OriginalFetcher?,
  private val fiveB: () -> FiveBGraph?,
  private val account: () -> AccountId?,
  private val dispatchers: DispatcherProvider,
) : ViewerEditorPort {

  private val appContext: Context = context.applicationContext

  /** R38 · P-32 · «Modifica con Aria»: creata alla prima richiesta dell'editor (niente cliente PampAI finche' non serve). */
  private val aiEditPort: ViewerAiEditPort by lazy { AppViewerAiEdit.create(appContext, canEdit = { id -> canEdit(id) }) }

  override fun aiEdit(): ViewerAiEditPort? = aiEditPort

  override suspend fun canEdit(id: MediaId): Boolean = withContext(dispatchers.io) {
    val cat = catalogProvider() ?: return@withContext false
    if (cat.hiddenAmong(listOf(id)).isNotEmpty()) return@withContext false
    val media = cat.media(id) ?: return@withContext false
    if (media.kind == MediaKind.VIDEO) return@withContext false
    val me = account()
    if (media.owner != null && me != null && media.owner != me) return@withContext false
    val mime = cat.versionMetadata(media.currentVersionId)?.mimeType
    // B1: i file PSD/PSB a livelli non si appiattiscono ne' si degradano in editor.
    if (isUnsupportedForEdit(mime)) return@withContext false
    // MC-4: per un media solo-NAS (nessuna copia telefono valida) serve che il backup 5B possa pianificare la versione.
    val hasLocalPhone = hasValidPhoneCopy(cat, media.locations, media.currentVersion)
    if (!hasLocalPhone) {
      val fb = fiveB()
      if (fb != null && !fb.editVersionReady(id)) return@withContext false
    }
    true
  }

  override suspend fun prepare(
    id: MediaId,
    preferOriginalForRecipe: Boolean,
    hintUltraHdr: Boolean,
  ): PrepareEditResult = prepareInternal(
    id = id,
    preferOriginalForRecipe = preferOriginalForRecipe,
    hintUltraHdr = hintUltraHdr,
    skipRemoteRaw = false,
  )

  /**
   * Variante per il ritaglio copertina album (`cropOnly = true`): evita di scaricare interi RAW da decine di MB
   * dal NAS solo per produrre una copertina quadrata da 512 px.
   */
  suspend fun prepareForCoverCrop(id: MediaId): PrepareEditResult = prepareInternal(
    id = id,
    preferOriginalForRecipe = false,
    hintUltraHdr = false,
    skipRemoteRaw = true,
  )

  private suspend fun prepareInternal(
    id: MediaId,
    preferOriginalForRecipe: Boolean,
    hintUltraHdr: Boolean,
    skipRemoteRaw: Boolean,
  ): PrepareEditResult = withContext(dispatchers.io) {
    val session = BridgeAriaEditGate.session()
    val cat = catalogProvider() ?: return@withContext PrepareEditResult.Unavailable
    if (cat.hiddenAmong(listOf(id)).isNotEmpty()) return@withContext PrepareEditResult.Unavailable
    val media = cat.media(id) ?: return@withContext PrepareEditResult.Unavailable
    if (media.kind == MediaKind.VIDEO) return@withContext PrepareEditResult.Unavailable
    val me = account()
    if (media.owner != null && me != null && media.owner != me) return@withContext PrepareEditResult.Unavailable

    val currentVersion = media.currentVersion
    val currentMeta = cat.versionMetadata(currentVersion.id)
    if (isUnsupportedForEdit(currentMeta?.mimeType)) return@withContext PrepareEditResult.Unavailable

    val storedRecipe = if (preferOriginalForRecipe) cat.editRecipe(currentVersion.id) else null
    val validRecipe = storedRecipe?.takeIf { FluidImageEdit.decode(it) != null }

    // A1: tracciamo esplicitamente se la sorgente aperta coincide davvero con l'`ORIGINAL`.
    val originalVersion = media.originalVersion
    val isCurrentOriginal = originalVersion.id == currentVersion.id
    var chosenVersion: MediaVersion = currentVersion
    var activeRecipe: String? = null
    var baseIsOriginal = false
    var resolvedUri: Uri? = null

    if (preferOriginalForRecipe && validRecipe != null && !isCurrentOriginal) {
      val origUri = resolveVersionUri(cat, media.locations, originalVersion, skipRemoteRaw = skipRemoteRaw)
      if (origUri != null) {
        chosenVersion = originalVersion
        activeRecipe = validRecipe
        baseIsOriginal = true
        resolvedUri = origUri
      }
    }
    if (resolvedUri == null) {
      resolvedUri = resolveVersionUri(cat, media.locations, currentVersion, skipRemoteRaw = skipRemoteRaw)
        ?: return@withContext PrepareEditResult.Unavailable
      chosenVersion = currentVersion
      baseIsOriginal = isCurrentOriginal
      activeRecipe = if (isCurrentOriginal) validRecipe else null
    }

    val chosenMeta = cat.versionMetadata(chosenVersion.id)
    val mime = chosenMeta?.mimeType ?: currentMeta?.mimeType
    if (isUnsupportedForEdit(mime)) return@withContext PrepareEditResult.Unavailable

    val preferPng = mime.equals("image/png", ignoreCase = true) ||
      mime.equals("image/svg+xml", ignoreCase = true) ||
      mime.equals("image/svg+xml-compressed", ignoreCase = true)

    // Formati grafici non letti direttamente da `FluidEditorSource.uri` (CR2/CR3/NEF/ARW/TIFF/SVG):
    // decodifichiamo a piena risoluzione (fino a 4096 px / 16 MP, B1), mantenendo `exifSourceUri` per ShotExifPreserver.
    val needsBitmapFallback = needsGraphicFallback(mime)
    val fallbackBitmap = if (needsBitmapFallback) {
      val cancel = CancellationSignal()
      graphicDecoder.decodeUri(resolvedUri, mime, MAX_EDITOR_FALLBACK_SIDE, cancel)
        ?: return@withContext PrepareEditResult.Unavailable
    } else {
      null
    }

    val isUltraHdr = hintUltraHdr ||
      (MediaTrait.ULTRA_HDR in currentMeta?.traits.orEmpty()) ||
      (MediaTrait.ULTRA_HDR in chosenMeta?.traits.orEmpty()) ||
      (!needsBitmapFallback && mayCarryGainmap(mime) && detectGainmap(resolvedUri))

    PrepareEditResult.Ready(
      PreparedEditTarget(
        mediaId = id,
        parentVersionId = currentVersion.id,
        sourceUri = if (fallbackBitmap == null) resolvedUri else null,
        fallbackBitmap = fallbackBitmap,
        exifSourceUri = resolvedUri,
        savedRecipe = activeRecipe,
        baseIsOriginal = baseIsOriginal,
        isUltraHdr = isUltraHdr,
        preferPng = preferPng,
        publicationAllowed = { BridgeAriaEditGate.isOpen(session) },
      ),
    )
  }

  override suspend fun saveEdited(
    target: PreparedEditTarget,
    exportedFile: File,
    mimeType: String,
    editRecipe: String?,
    widthPx: Int,
    heightPx: Int,
  ): SaveEditResult = withContext(dispatchers.io + NonCancellable) {
    var visibility: AutoCloseable? = null
    try {
      val attempt = GalleryAiBridgePorts.current()?.publication(target.mediaId, BridgeAriaEditGate.session(), photoOnly = true)
        ?: return@withContext SaveEditResult.Failed
      visibility = attempt
      val cat = catalogProvider() ?: return@withContext SaveEditResult.Failed
      suspend fun failure(): SaveEditResult = if (
        target.canPublish() && attempt.canRetry() && cat.hiddenAmong(listOf(target.mediaId)).isEmpty() &&
        cat.media(target.mediaId)?.currentVersionId == target.parentVersionId && attempt.canRetry() && target.canPublish()
      ) SaveEditResult.Withdrawn else SaveEditResult.Failed
      val allowed = { target.canPublish() && attempt.refresh() }
      if (!exportedFile.isFile || exportedFile.length() <= 0L) return@withContext SaveEditResult.Failed
      if (!allowed()) return@withContext failure()
      // Difesa in profondita': un media nascosto non si scrive MAI nel MediaStore pubblico (E-H1 / E-S5).
      if (cat.hiddenAmong(listOf(target.mediaId)).isNotEmpty()) return@withContext SaveEditResult.Failed
      val media = cat.media(target.mediaId) ?: return@withContext SaveEditResult.Failed
      if (media.kind == MediaKind.VIDEO || media.currentVersionId != target.parentVersionId) return@withContext SaveEditResult.Failed
      val parentMeta = cat.versionMetadata(target.parentVersionId) ?: cat.versionMetadata(media.originalVersion.id)

      // A1 (difesa in profondita'): la ricetta non distruttiva si salva SOLO se la base aperta era l'`ORIGINAL`.
      val effectiveRecipe = if (target.baseIsOriginal) editRecipe else null

      // 1. Re-iniezione obbligatoria degli EXIF di scatto (data, fotocamera, GPS, Orientation = NORMAL).
      // Per Canon CR3 estraiamo anche i blocchi CMT1/CMT2/CMT4 cosi' marca, modello, data e GPS si preservano.
      val exifStream = target.exifSourceUri?.let { openUriStream(it) }
      val cr3Extras = target.exifSourceUri?.let { extractCr3ExifExtras(it, parentMeta?.mimeType) }.orEmpty()
      val exifPreserved = ShotExifPreserver.preserve(
        source = exifStream,
        target = exportedFile,
        keepLocation = true,
        fallback = parentMeta.toFallbackShotMeta(),
        widthPx = widthPx,
        heightPx = heightPx,
        extraSources = cr3Extras,
      )
      if (!exifPreserved) {
        GalleryLog.w(TAG) { "EXIF di scatto non riscritto sul file esportato; applico i metadati del catalogo" }
      }

      // 2. I byte definitivi (EXIF gia' scritto) si leggono UNA sola volta, mentre vanno al MediaStore: lo SHA-256 lo calcola
      // il writer sugli stessi byte che scrive (e ne verifica la lunghezza), il QuickHash nasce da testa e coda trasmesse.
      val exportedSize = exportedFile.length()
      val quickTap = QuickHashTap(exportedSize)
      val displayName = buildDisplayName(media, mimeType)

      // 3. Estrazione metadati freschi, preservando comunque data/luogo del genitore se la riscrittura EXIF non fosse riuscita.
      val extracted = extractMetadata(exportedFile, displayName, mimeType, widthPx, heightPx)
      val effectiveMetadata = mergePreservedMetadata(extracted?.metadata, parentMeta, exifPreserved, mimeType, widthPx, heightPx)

      // 4. La copia resta privata fino al commit. Due letture di Room circondano l'update
      // IS_PENDING = 0, che resta fuori dalla transazione, protetto dalla prenotazione per media.
      var createdVersionId: VersionId? = null
      val saveResult = phoneWriter.saveToPictures(
        request = SaveRequest(displayName = displayName, mime = mimeType, size = exportedSize) { pending, publish ->
          val version = createdVersionId ?: return@SaveRequest false
          cat.publishEditedCopy(target.mediaId, version, pending.location, media.kind, allowed, publish::withdraw) {
            attempt.publish(publish::invoke)
          }
        },
        source = PhoneSaveSource { sink ->
          quickTap.reset()
          FileInputStream(exportedFile).use { input ->
            val buf = ByteArray(COPY_BUF_BYTES)
            while (true) {
              val n = input.read(buf)
              if (n < 0) break
              if (n > 0) {
                quickTap.update(buf, n)
                sink(buf, n)
              }
            }
          }
        },
        // Nessun secondo giro di SHA prima della copia: il file e' privato (`cacheDir/editor-tmp`) e non cambia sotto di noi.
        expectedSha256 = null,
        beforePublish = { pending ->
          if (pending.size != exportedSize) throw IOException("Copia di lunghezza inattesa.")
          val quickHash = quickTap.result() ?: quickHashOfFile(exportedFile, exportedSize)
          val versionId = attempt.register { check ->
            cat.addEditedVersionWithCopy(
              into = target.mediaId,
              parent = target.parentVersionId,
              sha256 = pending.sha256,
              quickHash = quickHash,
              size = pending.size,
              location = pending.location,
              stamp = FileStamp(pending.size, System.currentTimeMillis()),
              verifiedAtMillis = null,
              metadata = effectiveMetadata,
              kind = extracted?.kind,
              editRecipe = effectiveRecipe,
              stillAllowed = { target.canPublish() && check() },
            )
          } ?: throw IOException("Impossibile registrare la versione modificata nel catalogo.")
          createdVersionId = versionId
        },
      )

      val savedCopy = (saveResult as? SaveResult.Saved)?.copy ?: return@withContext failure()
      val savedVersion = createdVersionId ?: return@withContext SaveEditResult.Failed

      // 5. Se il backup 5B e' attivo e il media ha un percorso proprio sul NAS, prepara e pianifica subito il lavoro `VERSION`.
      scheduleNasVersionUpload(target.mediaId, savedVersion, exportedFile, savedCopy.sha256, savedCopy.size)

      SaveEditResult.Saved(savedVersion)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      GalleryLog.w(TAG) { "salvataggio modifica non riuscito (${e.javaClass.simpleName})" }
      SaveEditResult.Failed
    } finally {
      runCatching { visibility?.close() }
      target.finishPublication()
      exportedFile.delete()
    }
  }

  private fun mergePreservedMetadata(
    extracted: MediaMetadata?,
    parentMeta: MediaMetadata?,
    exifPreserved: Boolean,
    mimeType: String,
    widthPx: Int,
    heightPx: Int,
  ): MediaMetadata? {
    if (extracted != null) {
      val keepCapture = extracted.captureTime ?: parentMeta?.captureTime
      val keepLocation = extracted.location ?: if (!exifPreserved) parentMeta?.location else null
      val keepPlace = extracted.place ?: if (keepLocation != null) parentMeta?.place else null
      return extracted.copy(captureTime = keepCapture, location = keepLocation, place = keepPlace)
    }
    if (parentMeta == null) return null
    return MediaMetadata(
      mimeType = mimeType,
      width = widthPx.takeIf { it > 0 },
      height = heightPx.takeIf { it > 0 },
      orientationDegrees = 0,
      captureTime = parentMeta.captureTime,
      location = parentMeta.location,
      place = parentMeta.place,
    )
  }

  private suspend fun scheduleNasVersionUpload(
    mediaId: MediaId,
    versionId: VersionId,
    exportedFile: File,
    sha256: Sha256,
    size: Long,
  ) {
    val fb = fiveB() ?: return
    if (!fb.editVersionReady(mediaId)) return
    val work = fb.staged.newWorkFile()
    try {
      // Il file esportato e' privato e verrebbe cancellato subito dopo: si sposta (stesso volume interno, una rinomina) invece
      // di ricopiarlo; su volumi diversi si ripiega sulla copia. I byte restano quelli appena pubblicati (stesso SHA-256).
      if (!exportedFile.renameTo(work)) {
        exportedFile.inputStream().use { input -> work.outputStream().use { out -> input.copyTo(out) } }
      }
      fb.staged.keep(work, sha256, mediaId)
      fb.planStaged(mediaId, versionId, sha256, size)
    } catch (e: CancellationException) {
      work.delete()
      throw e
    } catch (e: Exception) {
      work.delete()
      GalleryLog.d(TAG) { "pianificazione versione NAS rimandata al prossimo giro (${e.javaClass.simpleName})" }
    }
  }

  private suspend fun hasValidPhoneCopy(
    cat: MediaCatalog,
    locations: List<dev.pampa.mycloudgallery.core.model.MediaLocation>,
    version: MediaVersion,
  ): Boolean {
    for (copy in locations) {
      if (copy.versionId != version.id || copy.state != LocationState.PRESENT) continue
      val phone = copy.location as? Location.Phone ?: continue
      if (phone.mediaStoreId == null) continue
      val cursorVersion = cat.mediaStoreCursor(phone.volume)?.msVersion
      if (cursorVersion == null || phone.mediaStoreVersion == cursorVersion) return true
    }
    return false
  }

  private suspend fun resolveVersionUri(
    cat: MediaCatalog,
    locations: List<dev.pampa.mycloudgallery.core.model.MediaLocation>,
    version: MediaVersion,
    skipRemoteRaw: Boolean,
  ): Uri? {
    val mime = cat.versionMetadata(version.id)?.mimeType
    val copies = locations.filter { it.versionId == version.id && it.state.exists }
    for (copy in copies) {
      val phone = copy.location as? Location.Phone ?: continue
      if (copy.state != LocationState.PRESENT) continue
      val msId = phone.mediaStoreId ?: continue
      val cursorVersion = cat.mediaStoreCursor(phone.volume)?.msVersion
      if (cursorVersion == null || phone.mediaStoreVersion == cursorVersion) {
        val baseUri = intents.uriOf(MediaRef.Phone(phone.volume, msId, mime))
        // A3 (D9): chiediamo i byte originali non oscurati per preservare il GPS (sia in engine-editor sia in ShotExifPreserver).
        return requireOriginalIfPermitted(baseUri)
      }
    }
    val nasCopy = copies
      .filter { it.location is Location.Nas }
      .minWithOrNull(compareBy({ if (it.state == LocationState.PRESENT) 0 else 1 }, { it.id.value }))
      ?: return null
    val fetcher = originals() ?: return null
    val key = ContentKey.of(version.fingerprint.quickHash, version.fingerprint.size).short
    val nasRef = MediaRef.Nas(nasCopy.id.value, key, mime)
    fetcher.localFile(nasRef)?.takeIf { it.isFile && it.length() > 0L }?.let { return Uri.fromFile(it) }
    if (skipRemoteRaw && (isRawMime(mime) || version.fingerprint.size > MAX_COVER_REMOTE_BYTES)) {
      return null
    }
    val ready = fetcher.fetch(nasRef).firstOrNull {
      it is OriginalFetch.Ready || it is OriginalFetch.Blocked || it is OriginalFetch.Missing || it is OriginalFetch.Failed
    }
    val file = (ready as? OriginalFetch.Ready)?.file ?: return null
    return Uri.fromFile(file)
  }

  /** A3 (D9): applica `MediaStore.setRequireOriginal` sui `content://` del MediaStore quando `ACCESS_MEDIA_LOCATION` e' concesso. */
  internal fun requireOriginalIfPermitted(uri: Uri): Uri {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return uri
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return uri
    val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
      PackageManager.PERMISSION_GRANTED
    if (!granted) return uri
    return try {
      MediaStore.setRequireOriginal(uri)
    } catch (_: UnsupportedOperationException) {
      uri
    } catch (_: IllegalArgumentException) {
      uri
    }
  }

  private fun isUnsupportedForEdit(mime: String?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return norm in PSD_MIMES
  }

  private fun isRawMime(mime: String?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return norm in RAW_MIMES
  }

  private fun needsGraphicFallback(mime: String?): Boolean {
    val norm = mime?.substringBefore(';')?.trim()?.lowercase() ?: return false
    // DNG su Android 10+ e' letto da ImageDecoder; CR2/CR3/NEF/ARW/TIFF/SVG passano da FluidGraphicFormatDecoder a piena risoluzione.
    return norm != "image/x-adobe-dng" && norm != "image/dng" && norm !in PSD_MIMES && ImageSniffer.isExtendedGraphicMime(norm)
  }

  private fun detectGainmap(uri: Uri): Boolean {
    // Prima la scansione XMP (128 KiB, nessuna decodifica): basta per quasi tutti i JPEG Ultra HDR, anche sotto API 34 e per
    // quelli scaricati dal NAS. La decodifica di prova della piattaforma resta per le gainmap senza XMP (HEIF/AVIF ISO 21496-1).
    if (detectGainmapXmp(uri)) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val platformHas = try {
        val source = if (uri.scheme == "file") {
          ImageDecoder.createSource(File(requireNotNull(uri.path)))
        } else {
          ImageDecoder.createSource(appContext.contentResolver, uri)
        }
        val sample = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          val w = info.size.width.coerceAtLeast(1)
          val h = info.size.height.coerceAtLeast(1)
          val longSide = maxOf(w, h)
          if (longSide > 128) {
            val scale = 128.0 / longSide
            decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
          }
        }
        val has = sample.hasGainmap()
        sample.recycle()
        has
      } catch (_: Exception) {
        false
      }
      return platformHas
    }
    return false
  }

  private fun detectGainmapXmp(uri: Uri): Boolean {
    val head = openUriStream(uri)?.use { stream ->
      val buf = ByteArray(GAINMAP_SCAN_BYTES)
      var total = 0
      while (total < buf.size) {
        val n = stream.read(buf, total, buf.size - total)
        if (n <= 0) break
        total += n
      }
      if (total > 0) String(buf, 0, total, Charsets.ISO_8859_1) else null
    } ?: return false
    return head.contains("hdrgm:Version") || head.contains("Semantic=\"GainMap\"") || head.contains("Semantic='GainMap'")
  }

  private fun extractCr3ExifExtras(uri: Uri, mime: String?): List<InputStream> {
    val isCr3Mime = mime?.substringBefore(';')?.trim()?.equals("image/x-canon-cr3", ignoreCase = true) == true
    val stream = openUriStream(uri) ?: return emptyList()
    return stream.use { input ->
      val head = ByteArray(16)
      var n = 0
      while (n < head.size) {
        val r = input.read(head, n, head.size - n)
        if (r <= 0) break
        n += r
      }
      if (n < 12 || (!isCr3Mime && !RawFullPreviewDecoder.looksLikeCr3(head))) return emptyList()
      val out = ByteArrayOutputStream()
      out.write(head, 0, n)
      val buf = ByteArray(64 * 1024)
      var total = n.toLong()
      // I box `moov`/`CMT1..4` di un CR3 stanno all'inizio del file (entro i primi 8 MiB).
      while (total < MAX_CR3_EXIF_SCAN_BYTES) {
        val read = input.read(buf, 0, minOf(buf.size.toLong(), MAX_CR3_EXIF_SCAN_BYTES - total).toInt())
        if (read <= 0) break
        out.write(buf, 0, read)
        total += read
      }
      RawFullPreviewDecoder.extractCr3ExifStreams(out.toByteArray())
    }
  }

  private fun openUriStream(uri: Uri): InputStream? = try {
    if (uri.scheme == "file") {
      uri.path?.let { File(it) }?.takeIf { it.isFile }?.inputStream()
    } else {
      try {
        appContext.contentResolver.openInputStream(uri)
      } catch (_: UnsupportedOperationException) {
        // Se `setRequireOriginal` fallisce su un provider personalizzato, ripiega sull'URI senza parametro.
        val plain = stripRequireOriginal(uri)
        if (plain != uri) appContext.contentResolver.openInputStream(plain) else null
      } catch (_: SecurityException) {
        val plain = stripRequireOriginal(uri)
        if (plain != uri) appContext.contentResolver.openInputStream(plain) else null
      }
    }
  } catch (_: Exception) {
    null
  }

  private fun stripRequireOriginal(uri: Uri): Uri {
    if (uri.getQueryParameter("requireOriginal") == null) return uri
    val builder = uri.buildUpon().clearQuery()
    for (name in uri.queryParameterNames) {
      if (name == "requireOriginal") continue
      for (value in uri.getQueryParameters(name)) {
        builder.appendQueryParameter(name, value)
      }
    }
    return builder.build()
  }

  private suspend fun extractMetadata(
    file: File,
    displayName: String,
    mimeType: String,
    widthPx: Int,
    heightPx: Int,
  ): Extraction.Read? = try {
    LocalFileBytes(file).use { bytes ->
      val hints = ExtractHints(
        mime = mimeType,
        displayName = displayName,
        relativePath = "Pictures/MyCloud Gallery/",
        scanZone = ZoneId.systemDefault(),
        width = widthPx.takeIf { it > 0 },
        height = heightPx.takeIf { it > 0 },
        orientation = 0,
      )
      extractor().extract(bytes, hints) as? Extraction.Read
    }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    null
  }

  private fun MediaMetadata?.toFallbackShotMeta(): ShotExifPreserver.FallbackShotMeta? {
    if (this == null) return null
    val ct = captureTime
    val loc = location
    if (ct == null && loc == null) return null
    return ShotExifPreserver.FallbackShotMeta(
      takenAtUtcMillis = ct?.utcMillis,
      offsetMinutes = ct?.offsetMinutes,
      latitude = loc?.latitude,
      longitude = loc?.longitude,
      altitudeMeters = loc?.altitudeMeters,
    )
  }

  private fun buildDisplayName(
    media: dev.pampa.mycloudgallery.core.model.Media,
    mimeType: String,
  ): String {
    val existingName = media.locations
      .firstOrNull { it.versionId == media.originalVersion.id }
      ?.let { loc ->
        when (val l = loc.location) {
          is Location.Phone -> l.displayName
          is Location.Nas -> l.path.value.substringAfterLast('/')
        }
      }
      ?.substringBeforeLast('.')
      ?.takeIf { it.isNotBlank() }
      ?: "IMG"
    val safeBase = existingName.replace(Regex("""[^\p{L}\p{N}_\- ]"""), "_").take(48).ifBlank { "IMG" }
    val ext = when (mimeType.lowercase()) {
      "image/png" -> "png"
      "image/webp" -> "webp"
      else -> "jpg"
    }
    val nextNum = media.versions.size + 1
    return "${safeBase}_v${nextNum}.$ext"
  }

  companion object {
    private const val TAG = "AppViewerEditor"
    private const val COPY_BUF_BYTES = 64 * 1024
    private const val MAX_EDITOR_FALLBACK_SIDE = 4096
    private const val GAINMAP_SCAN_BYTES = 128 * 1024
    private const val MAX_CR3_EXIF_SCAN_BYTES = 8L * 1024 * 1024
    private const val MAX_COVER_REMOTE_BYTES = 10L * 1024 * 1024
    internal const val EDITOR_TMP_DIR = "editor-tmp"

    private val PSD_MIMES = setOf(
      "image/vnd.adobe.photoshop",
      "image/x-photoshop",
      "image/psd",
    )

    private val RAW_MIMES = setOf(
      "image/x-adobe-dng",
      "image/dng",
      "image/x-canon-cr2",
      "image/x-canon-cr3",
      "image/x-nikon-nef",
      "image/x-sony-arw",
    )

    /** Pulizia all'avvio della cartella temporanea dedicata all'editor (`cacheDir/editor-tmp/`), separata da `ShareCache`. */
    fun sweepTempDir(cacheDir: File) {
      val dir = File(cacheDir, EDITOR_TMP_DIR)
      if (!dir.isDirectory) return
      dir.listFiles()?.forEach { file -> runCatching { file.deleteRecursively() } }
    }
  }
}
