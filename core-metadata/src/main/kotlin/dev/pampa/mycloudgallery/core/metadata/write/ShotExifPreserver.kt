package dev.pampa.mycloudgallery.core.metadata.write

import androidx.exifinterface.media.ExifInterface
import dev.pampa.mycloudgallery.core.common.log.GalleryLog
import dev.pampa.mycloudgallery.core.metadata.format.ContainerType
import dev.pampa.mycloudgallery.core.metadata.format.Sniffer
import dev.pampa.mycloudgallery.core.metadata.strip.LocationTraces
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Preserva (o re-inietta) i metadati di scatto (data/ora/fuso/subsec, fotocamera, esposizione, obiettivo e,
 * se richiesto, GPS) nei file esportati da `:engine-editor` (soprattutto sorgenti bitmap come RAW/TIFF/PSD/SVG)
 * e da `:engine-ink` (che per progetto spoglia l'EXIF in uscita).
 *
 * - Forza sempre `Orientation = ORIENTATION_NORMAL` perche' i pixel esportati sono gia' dritti.
 * - Valida le coordinate GPS lette dalla sorgente (`latLong` finito, in scala e diverso da `(0, 0)`):
 *   se Android MediaProvider ha oscurato il GPS lasciando tag a zero, usa il ripiego del catalogo (A3).
 * - Se `keepLocation == false`, svuota tutte le etichette GPS + `MakerNote`, pulisce XMP/testi con [LocationClear]
 *   e verifica l'assenza di tracce con [LocationTraces].
 * - Nessun dato dell'utente (date, coordinate, nomi di file) nei log.
 */
object ShotExifPreserver {

  /** Metadati di scatto di ripiego (dal catalogo) quando la sorgente non ha blocco EXIF leggibile (es. SVG/PSD/PNG). */
  data class FallbackShotMeta(
    val takenAtUtcMillis: Long? = null,
    val offsetMinutes: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val make: String? = null,
    val model: String? = null,
  ) {
    override fun toString(): String = "FallbackShotMeta"
  }

  /**
   * Copia i metadati di scatto da [source] (e dagli eventuali blocchi aggiuntivi [extraSources], es. `CMT1`/`CMT2`/`CMT4`
   * di Canon CR3, oppure da [fallback]) dentro [target] (JPEG, PNG o WebP).
   * Chiude [source] e tutti gli stream di [extraSources] prima di tornare.
   * Restituisce `true` se gli attributi EXIF risultano salvati correttamente.
   */
  fun preserve(
    source: InputStream?,
    target: File,
    keepLocation: Boolean = true,
    fallback: FallbackShotMeta? = null,
    widthPx: Int? = null,
    heightPx: Int? = null,
    extraSources: List<InputStream> = emptyList(),
  ): Boolean {
    val allStreams = ArrayList<InputStream>(1 + extraSources.size).apply {
      if (source != null) add(source)
      addAll(extraSources)
    }
    val sourceExifs: List<ExifInterface> = allStreams.mapNotNull { stream ->
      stream.use { input ->
        try {
          ExifInterface(input)
        } catch (_: IOException) {
          null
        } catch (_: RuntimeException) {
          null
        }
      }
    }
    val type = sniff(target) ?: return false
    if (type !in WRITABLE_TYPES) return false
    val dst = try {
      ExifInterface(target)
    } catch (e: IOException) {
      GalleryLog.d(TAG) { "destinazione EXIF non apribile: ${e.javaClass.simpleName}" }
      return false
    } catch (e: RuntimeException) {
      GalleryLog.d(TAG) { "destinazione EXIF non valida: ${e.javaClass.simpleName}" }
      return false
    }

    for (sourceExif in sourceExifs) {
      for (tag in SHOT_TAGS) {
        if (dst.getAttribute(tag) != null) continue
        val value = sourceExif.getAttribute(tag)
        if (value != null) dst.setAttribute(tag, value)
      }
    }

    if (dst.getAttribute(ExifInterface.TAG_MAKE) == null && !fallback?.make.isNullOrBlank()) {
      dst.setAttribute(ExifInterface.TAG_MAKE, fallback!!.make)
    }
    if (dst.getAttribute(ExifInterface.TAG_MODEL) == null && !fallback?.model.isNullOrBlank()) {
      dst.setAttribute(ExifInterface.TAG_MODEL, fallback!!.model)
    }

    // Se la sorgente non aveva la data di scatto EXIF, usa quella nota nel catalogo cosi' la cronologia non si sposta a "oggi".
    if (dst.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null && fallback?.takenAtUtcMillis != null) {
      writeFallbackDate(dst, fallback.takenAtUtcMillis, fallback.offsetMinutes)
    }

    if (keepLocation) {
      var copiedGps = false
      for (sourceExif in sourceExifs) {
        val coords = sourceExif.latLong
        if (coords != null && coords.size >= 2 && isValidGps(coords[0], coords[1])) {
          for (tag in GPS_TAGS) {
            val value = sourceExif.getAttribute(tag)
            if (value != null) dst.setAttribute(tag, value)
          }
          copiedGps = true
          break
        }
      }
      if (!copiedGps) {
        // Svuota eventuali tag GPS a zero/oscurati da MediaProvider prima di scrivere il ripiego valido dal catalogo (A3).
        for (tag in GPS_TAGS) dst.setAttribute(tag, null)
        val lat = fallback?.latitude
        val lon = fallback?.longitude
        if (lat != null && lon != null && isValidGps(lat, lon)) {
          dst.setLatLong(lat, lon)
          if (fallback.altitudeMeters != null && fallback.altitudeMeters.isFinite()) {
            dst.setAltitude(fallback.altitudeMeters)
          }
        }
      }
    } else {
      for (tag in GPS_TAGS) dst.setAttribute(tag, null)
      dst.setAttribute(ExifInterface.TAG_MAKER_NOTE, null)
    }

    // I pixel esportati sono gia' dritti: l'orientamento deve essere sempre normale.
    dst.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
    if (widthPx != null && widthPx > 0 && heightPx != null && heightPx > 0) {
      dst.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, widthPx.toString())
      dst.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, heightPx.toString())
      dst.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, widthPx.toString())
      dst.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, heightPx.toString())
    }

    val saved = try {
      dst.saveAttributes()
      true
    } catch (e: IOException) {
      GalleryLog.d(TAG) { "salvataggio EXIF non riuscito: ${e.javaClass.simpleName}" }
      false
    } catch (e: RuntimeException) {
      GalleryLog.d(TAG) { "salvataggio EXIF non riuscito: ${e.javaClass.simpleName}" }
      false
    }
    if (!saved) return false

    if (!keepLocation) {
      if (!LocationClear.inPlace(target, type)) return false
      if (!LocationTraces.scan(target).clean) return false
    }
    return true
  }

  private fun isValidGps(latitude: Double, longitude: Double): Boolean =
    latitude.isFinite() &&
      longitude.isFinite() &&
      abs(latitude) <= 90.0 &&
      abs(longitude) <= 180.0 &&
      !(latitude == 0.0 && longitude == 0.0)

  private fun writeFallbackDate(dst: ExifInterface, utcMillis: Long, offsetMinutes: Int?) {
    val offset = offsetMinutes ?: 0
    val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(utcMillis), ZoneOffset.ofTotalSeconds(offset * 60))
    val date = EXIF_DATE.format(local)
    val offsetText = ExifMetadataWriter.formatOffset(offset)
    val subSec = "%03d".format(Locale.ROOT, Math.floorMod(utcMillis, 1000L))
    dst.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
    dst.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offsetText)
    dst.setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, subSec)
    dst.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, date)
    dst.setAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED, offsetText)
    dst.setAttribute(ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, subSec)
    if (dst.getAttribute(ExifInterface.TAG_DATETIME) == null) {
      dst.setAttribute(ExifInterface.TAG_DATETIME, date)
      dst.setAttribute(ExifInterface.TAG_OFFSET_TIME, offsetText)
    }
  }

  private fun sniff(file: File): ContainerType? = try {
    if (!file.isFile) {
      null
    } else {
      val head = ByteArray(HEAD_BYTES)
      val n = file.inputStream().use { input ->
        var total = 0
        while (total < head.size) {
          val read = input.read(head, total, head.size - total)
          if (read < 0) break
          total += read
        }
        total
      }
      Sniffer.sniff(head.copyOf(n), null).type
    }
  } catch (_: IOException) {
    null
  } catch (_: SecurityException) {
    null
  }

  private const val TAG = "ShotExifPreserver"
  private const val HEAD_BYTES = 64
  private val WRITABLE_TYPES = setOf(ContainerType.JPEG, ContainerType.PNG, ContainerType.WEBP)
  private val EXIF_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)

  private val SHOT_TAGS: List<String> = listOf(
    ExifInterface.TAG_DATETIME_ORIGINAL,
    ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
    ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
    ExifInterface.TAG_DATETIME_DIGITIZED,
    ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
    ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
    ExifInterface.TAG_DATETIME,
    ExifInterface.TAG_OFFSET_TIME,
    ExifInterface.TAG_SUBSEC_TIME,
    ExifInterface.TAG_MAKE,
    ExifInterface.TAG_MODEL,
    ExifInterface.TAG_LENS_MAKE,
    ExifInterface.TAG_LENS_MODEL,
    ExifInterface.TAG_LENS_SPECIFICATION,
    ExifInterface.TAG_EXPOSURE_TIME,
    ExifInterface.TAG_F_NUMBER,
    ExifInterface.TAG_APERTURE_VALUE,
    ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
    ExifInterface.TAG_FOCAL_LENGTH,
    ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
    ExifInterface.TAG_FLASH,
    ExifInterface.TAG_WHITE_BALANCE,
    ExifInterface.TAG_EXPOSURE_PROGRAM,
    ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
    ExifInterface.TAG_METERING_MODE,
    ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
    ExifInterface.TAG_ARTIST,
    ExifInterface.TAG_COPYRIGHT,
    ExifInterface.TAG_USER_COMMENT,
  )

  private val GPS_TAGS: List<String> = listOf(
    ExifInterface.TAG_GPS_VERSION_ID,
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
    ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_GPS_DOP,
    ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DIFFERENTIAL,
    ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_PROCESSING_METHOD,
    ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
    ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
    ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_BEARING_REF,
    ExifInterface.TAG_GPS_DEST_DISTANCE, ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
    ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
    ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF,
    ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_TRACK_REF,
    ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
  )
}
