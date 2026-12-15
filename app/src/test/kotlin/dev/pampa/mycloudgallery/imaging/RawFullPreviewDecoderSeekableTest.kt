package dev.pampa.mycloudgallery.imaging

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.CancellationSignal
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class RawFullPreviewDecoderSeekableTest {

  @get:Rule val tmp = TemporaryFolder()

  /** Conta i byte letti: il RAW non si legge per intero. */
  private class CountingAccess(private val inner: RawRandomAccess) : RawRandomAccess {
    var bytesRead = 0L
    override val size: Long get() = inner.size
    override fun read(position: Long, dst: ByteArray, offset: Int, length: Int): Int =
      inner.read(position, dst, offset, length).also { if (it > 0) bytesRead += it }
  }

  private fun jpeg(w: Int, h: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 200)) }
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
    bmp.recycle()
    return out.toByteArray()
  }

  /**
   * RAW TIFF-based (NEF/CR2/ARW): IFD0 con orientamento opzionale e anteprima (513/514) dopo [padding] byte di "sensore",
   * cosi' il file e' molto piu' grande dell'anteprima.
   */
  private fun tiffRaw(name: String, previewW: Int, previewH: Int, padding: Int, orientation: Int? = null): Pair<File, Int> {
    val preview = jpeg(previewW, previewH)
    val entries = if (orientation != null) 3 else 2
    val ifdEnd = 8 + 2 + entries * 12 + 4
    val jpegOffset = ifdEnd + padding
    val buf = ByteBuffer.allocate(jpegOffset + preview.size).order(ByteOrder.LITTLE_ENDIAN)
    buf.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
    buf.putShort(entries.toShort())
    if (orientation != null) buf.putShort(274).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
    buf.putShort(513).putShort(4).putInt(1).putInt(jpegOffset)
    buf.putShort(514).putShort(4).putInt(1).putInt(preview.size)
    buf.putInt(0)
    buf.position(jpegOffset)
    buf.put(preview)
    return tmp.newFile(name).apply { writeBytes(buf.array()) } to preview.size
  }

  private fun <T> seekable(file: File, block: (CountingAccess) -> T): T =
    FileInputStream(file).use { input -> block(CountingAccess(ChannelRawAccess(input.channel))) }

  @Test
  fun unNefSiDecodificaLeggendoSoloLaStrutturaELAnteprima() = runBlocking {
    val (file, previewBytes) = tiffRaw("big.nef", previewW = 2400, previewH = 1600, padding = 6 * 1024 * 1024)
    seekable(file) { access ->
      val bitmap = runBlocking { RawFullPreviewDecoder.decodeSeekable(access, isCr3 = false, 4096, 16L * 1024 * 1024, CancellationSignal()) }
      assertThat(bitmap).isNotNull()
      assertThat(bitmap!!.width).isEqualTo(2400)
      assertThat(bitmap.height).isEqualTo(1600)
      // Intestazione + IFD + verifica SOI + anteprima: mai i 6 MiB di "sensore".
      assertThat(access.bytesRead).isLessThan(previewBytes + 4_096L)
      assertThat(access.bytesRead).isLessThan(file.length() / 4)
    }
  }

  @Test
  fun lOrientamentoDellIfd0RuotaLAnteprima_ComeIlPercorsoABytes() = runBlocking {
    val (file, _) = tiffRaw("rot.cr2", previewW = 1200, previewH = 800, padding = 1024, orientation = 6)
    val viaChannel = seekable(file) { access ->
      runBlocking { RawFullPreviewDecoder.decodeSeekable(access, isCr3 = false, 4096, 16L * 1024 * 1024, CancellationSignal()) }
    }
    assertThat(viaChannel).isNotNull()
    assertThat(viaChannel!!.width).isEqualTo(800)
    assertThat(viaChannel.height).isEqualTo(1200)
    val viaBytes = RawFullPreviewDecoder.decode(file.readBytes(), isCr3 = false, 4096, 16L * 1024 * 1024, CancellationSignal())
    assertThat(viaBytes!!.width).isEqualTo(viaChannel.width)
    assertThat(viaBytes.height).isEqualTo(viaChannel.height)
  }

  @Test
  fun unCr3SiDecodificaDalBoxPrvwSenzaLeggereIlResto() = runBlocking {
    fun box(type: String, payload: ByteArray): ByteArray =
      ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        .putInt(8 + payload.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()
    val preview = jpeg(1600, 1200)
    val prvw = box("PRVW", ByteBuffer.allocate(16 + preview.size).order(ByteOrder.BIG_ENDIAN).putInt(0).putInt(0).putInt(0).putInt(preview.size).put(preview).array())
    val uuid = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
      .putLong(0xeaf42b5e1c984b88UL.toLong()).putLong(0xb9fbb7dc406e4d16UL.toLong()).putLong(0L).array()
    val ftyp = box("ftyp", "crx \u0000\u0000\u0000\u0000crx isom".toByteArray(Charsets.ISO_8859_1))
    val mdat = box("mdat", ByteArray(4 * 1024 * 1024))
    val file = tmp.newFile("photo.cr3").apply { writeBytes(ftyp + box("uuid", uuid + prvw) + mdat) }
    seekable(file) { access ->
      val bitmap = runBlocking { RawFullPreviewDecoder.decodeSeekable(access, isCr3 = true, 4096, 16L * 1024 * 1024, CancellationSignal()) }
      assertThat(bitmap).isNotNull()
      assertThat(bitmap!!.width).isEqualTo(1600)
      assertThat(bitmap.height).isEqualTo(1200)
      assertThat(access.bytesRead).isLessThan(preview.size + 4_096L)
    }
  }

  @Test
  fun senzaAnteprimaDichiarataRestituisceNull_ilChiamanteRipiegaSulFileIntero() = runBlocking {
    // TIFF valido ma senza 513/514/273/279: nessuna anteprima dichiarata.
    val buf = ByteBuffer.allocate(8 + 2 + 12 + 4 + 64).order(ByteOrder.LITTLE_ENDIAN)
    buf.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
    buf.putShort(1).putShort(256).putShort(4).putInt(1).putInt(100).putInt(0)
    val file = tmp.newFile("nopreview.arw").apply { writeBytes(buf.array()) }
    val result = seekable(file) { access ->
      runBlocking { RawFullPreviewDecoder.decodeSeekable(access, isCr3 = false, 4096, 16L * 1024 * 1024, CancellationSignal()) }
    }
    assertThat(result).isNull()
    // Un file troncato o un offset fuori misura non lancia.
    val broken = tmp.newFile("broken.nef").apply { writeBytes(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 0x7F, 0x7F, 0x7F, 0x7F) + ByteArray(16)) }
    assertThat(seekable(broken) { runBlocking { RawFullPreviewDecoder.decodeSeekable(it, false, 4096, 1L shl 24, CancellationSignal()) } }).isNull()
  }
}
