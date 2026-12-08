package dev.pampa.mycloudgallery.core.metadata.write

import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.metadata.strip.LocationTraces
import java.io.File
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShotExifPreserverTest {

  @get:Rule
  val tmp = TemporaryFolder()

  private fun newJpeg(name: String, w: Int = 32, h: Int = 24): File {
    val file = tmp.newFile(name)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    bmp.recycle()
    return file
  }

  private fun newPng(name: String, w: Int = 32, h: Int = 24): File {
    val file = tmp.newFile(name)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bmp.recycle()
    return file
  }

  @Test
  fun reIniettaDataFotocameraGpsEForzaOrientamentoNormaleSuOutputPrivoDiExif() {
    val src = newJpeg("src.jpg")
    ExifInterface(src).apply {
      setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:08:15 18:42:10")
      setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+02:00")
      setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, "456")
      setAttribute(ExifInterface.TAG_MAKE, "Samsung")
      setAttribute(ExifInterface.TAG_MODEL, "SM-S938B")
      setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
      setLatLong(45.4642, 9.1900)
      saveAttributes()
    }
    // Simula l'output di `FluidInkExport.image` o `FluidEditorSource.bitmap`: nessun tag EXIF.
    val dst = newJpeg("annotated.jpg", w = 24, h = 32)
    assertThat(ExifInterface(dst).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isNull()

    val ok = ShotExifPreserver.preserve(
      source = src.inputStream(),
      target = dst,
      keepLocation = true,
      widthPx = 24,
      heightPx = 32,
    )
    assertThat(ok).isTrue()

    val out = ExifInterface(dst)
    assertThat(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2024:08:15 18:42:10")
    assertThat(out.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)).isEqualTo("+02:00")
    assertThat(out.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL)).isEqualTo("456")
    assertThat(out.getAttribute(ExifInterface.TAG_MAKE)).isEqualTo("Samsung")
    assertThat(out.getAttribute(ExifInterface.TAG_MODEL)).isEqualTo("SM-S938B")
    // I pixel sono gia' dritti: l'orientamento EXIF e' sempre NORMAL (mai doppia rotazione).
    assertThat(out.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED))
      .isEqualTo(ExifInterface.ORIENTATION_NORMAL)
    val latLong = out.latLong
    assertThat(latLong).isNotNull()
    assertThat(latLong!![0]).isWithin(1e-4).of(45.4642)
    assertThat(latLong[1]).isWithin(1e-4).of(9.1900)
  }

  @Test
  fun conKeepLocationFalseConservaDataEFotocameraMaToglieOgniTracciaGps() {
    val src = newJpeg("src_gps.jpg")
    ExifInterface(src).apply {
      setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:03:01 10:15:00")
      setAttribute(ExifInterface.TAG_MAKE, "Canon")
      setLatLong(41.9028, 12.4964)
      saveAttributes()
    }
    val dst = newJpeg("noloc.jpg")
    val ok = ShotExifPreserver.preserve(source = src.inputStream(), target = dst, keepLocation = false)
    assertThat(ok).isTrue()

    val out = ExifInterface(dst)
    assertThat(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2025:03:01 10:15:00")
    assertThat(out.getAttribute(ExifInterface.TAG_MAKE)).isEqualTo("Canon")
    assertThat(out.latLong).isNull()
    assertThat(LocationTraces.scan(dst).clean).isTrue()
  }

  @Test
  fun usaFallbackDelCatalogoQuandoLaSorgenteNonHaExifEfunzionaSuPng() {
    val dst = newPng("from_svg.png")
    val taken = Instant.parse("2023-07-20T12:30:45.123Z").toEpochMilli()
    val ok = ShotExifPreserver.preserve(
      source = null,
      target = dst,
      keepLocation = true,
      fallback = ShotExifPreserver.FallbackShotMeta(
        takenAtUtcMillis = taken,
        offsetMinutes = 120,
        latitude = 44.4949,
        longitude = 11.3426,
      ),
    )
    assertThat(ok).isTrue()

    val out = ExifInterface(dst)
    assertThat(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2023:07:20 14:30:45")
    assertThat(out.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)).isEqualTo("+02:00")
    assertThat(out.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL)).isEqualTo("123")
    val latLong = out.latLong
    assertThat(latLong).isNotNull()
    assertThat(latLong!![0]).isWithin(1e-4).of(44.4949)
  }

  @Test
  fun conGpsOscuratoAZeroDaMediaProviderUsaIlRipiegoDelCatalogo() {
    // A3: MediaProvider senza ACCESS_MEDIA_LOCATION lascia i tag GPS ma azzera i valori a (0.0, 0.0).
    val src = newJpeg("redacted_gps.jpg")
    ExifInterface(src).apply {
      setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:05:01 09:00:00")
      setAttribute(ExifInterface.TAG_GPS_LATITUDE, "0/1,0/1,0/1")
      setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
      setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "0/1,0/1,0/1")
      setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
      saveAttributes()
    }
    val dst = newJpeg("out_with_fallback_gps.jpg")
    val ok = ShotExifPreserver.preserve(
      source = src.inputStream(),
      target = dst,
      keepLocation = true,
      fallback = ShotExifPreserver.FallbackShotMeta(
        latitude = 45.4642,
        longitude = 9.1900,
        altitudeMeters = 122.0,
      ),
    )
    assertThat(ok).isTrue()
    val out = ExifInterface(dst)
    assertThat(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2025:05:01 09:00:00")
    val latLong = out.latLong
    assertThat(latLong).isNotNull()
    assertThat(latLong!![0]).isWithin(1e-4).of(45.4642)
    assertThat(latLong[1]).isWithin(1e-4).of(9.1900)
  }

  @Test
  fun unisceMetadatiDaPiuBlocchiExifComeCmtDiCanonCr3() {
    val cmt1 = newJpeg("cmt1.jpg")
    ExifInterface(cmt1).apply {
      setAttribute(ExifInterface.TAG_MAKE, "Canon")
      setAttribute(ExifInterface.TAG_MODEL, "Canon EOS R5")
      saveAttributes()
    }
    val cmt2 = newJpeg("cmt2.jpg")
    ExifInterface(cmt2).apply {
      setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:06:10 14:20:00")
      setAttribute(ExifInterface.TAG_F_NUMBER, "2.8")
      saveAttributes()
    }
    val cmt4 = newJpeg("cmt4.jpg")
    ExifInterface(cmt4).apply {
      setLatLong(41.9028, 12.4964)
      saveAttributes()
    }
    val dst = newJpeg("from_cr3.jpg")
    val ok = ShotExifPreserver.preserve(
      source = null,
      target = dst,
      keepLocation = true,
      extraSources = listOf(cmt1.inputStream(), cmt2.inputStream(), cmt4.inputStream()),
    )
    assertThat(ok).isTrue()
    val out = ExifInterface(dst)
    assertThat(out.getAttribute(ExifInterface.TAG_MAKE)).isEqualTo("Canon")
    assertThat(out.getAttribute(ExifInterface.TAG_MODEL)).isEqualTo("Canon EOS R5")
    assertThat(out.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)).isEqualTo("2025:06:10 14:20:00")
    val latLong = out.latLong
    assertThat(latLong).isNotNull()
    assertThat(latLong!![0]).isWithin(1e-4).of(41.9028)
    assertThat(latLong[1]).isWithin(1e-4).of(12.4964)
  }
}
