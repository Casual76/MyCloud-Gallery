package dev.pampa.mycloudgallery.feature.integrations.quick

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.NasUnreachableReason
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.query.OneMonthLibrary
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharedFile
import dev.pampa.mycloudgallery.feature.integrations.share.ShareStop
import dev.pampa.mycloudgallery.feature.integrations.share.UriRevoker
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cantiere 7 (Wave 2D): "Copia" negli appunti per WhatsApp, Telegram, Instagram e il browser. Una foto del telefono e una solo sul NAS finiscono negli appunti
 * come **copia nostra** (mai l'indirizzo del MediaStore); con "Rimuovi la posizione" acceso solo la copia ripulita; mai un nascosto, mai con l'app bloccata
 * (nemmeno se il blocco o il "Nascondi" arrivano mentre si scarica); la copia si toglie (appunti, permesso, file) al blocco, alla copia dopo, a un "Nascondi" e
 * alla scadenza.
 */
@RunWith(AndroidJUnit4::class)
class MediaClipboardTest {

  private val library = OneMonthLibrary(40)
  private val hidden = LinkedHashSet<MediaId>()
  private var decision = EntryDecision.ALLOWED
  private var removeLocation = false
  private val root: File = Files.createTempDirectory("clip").toFile()

  @After
  fun cleanup() {
    root.deleteRecursively()
  }

  private class Sink : ClipboardSink {
    val put = ArrayList<Uri>()
    val cleared = ArrayList<Uri>()
    var current: Uri? = null

    override fun put(uri: Uri, mime: String, label: String) {
      put += uri
      current = uri
    }

    override fun clearIf(uri: Uri) {
      if (current == uri) {
        cleared += uri
        current = null
      }
    }
  }

  private class Revoker : UriRevoker {
    val revoked = ArrayList<Uri>()

    override fun revoke(uri: Uri) {
      revoked += uri
    }
  }

  /** La preparazione finta: una copia vera in una cartella sua, con il suo lease (permesso e file). */
  private inner class Preparer : ClipboardPreparer {
    val asked = ArrayList<Pair<MediaId, Boolean>>()
    val dirs = ArrayList<File>()
    val revoker = Revoker()
    var stop: ShareStop? = null
    var strippedOverride: Int? = null
    var hang = false
    var during: (() -> Unit)? = null

    override suspend fun prepare(id: MediaId, removeLocation: Boolean, onBytes: (Long, Long) -> Unit): SharePreparation {
      asked += id to removeLocation
      during?.invoke()
      if (hang) awaitCancellation()
      stop?.let { return SharePreparation.Stopped(it, 0) }
      val dir = File(root, "share-${dirs.size}").also { it.mkdirs() }
      dirs += dir
      val file = File(dir, "IMG.jpg").also { it.writeBytes(ByteArray(64)) }
      onBytes(64, 64)
      val uri = Uri.parse("content://test.integrations.files/share/${dir.name}/IMG.jpg")
      val lease = ShareLease(listOf(uri), listOf(dir), revoker, null)
      return SharePreparation.Ready(listOf(SharedFile(uri, "image/jpeg", 64, file)), lease, strippedOverride ?: if (removeLocation) 1 else 0)
    }
  }

  private class Rig(val clipboard: MediaClipboard, val sink: Sink, val preparer: Preparer)

  private fun TestScope.rig(): Rig {
    val query = IntegrationQuery(library, HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }) { decision }
    val sink = Sink()
    val preparer = Preparer()
    val clipboard = MediaClipboard(
      gate = { decision },
      query = query,
      library = library,
      preparer = preparer,
      removeLocation = { removeLocation },
      sink = sink,
      label = "Foto da MyCloud Gallery",
      scope = this,
    )
    return Rig(clipboard, sink, preparer)
  }

  private val phonePhoto: MediaId get() = library.ids[0]
  private val nasPhoto: MediaId get() = library.ids[1]
  private val video: MediaId get() = library.ids[3]

  @Test
  fun unaFotoDelTelefonoVaNegliAppuntiComeCopiaNostra() = runTest {
    val r = rig()
    val outcome = r.clipboard.copy(phonePhoto)
    assertThat(outcome).isEqualTo(ClipboardOutcome.Copied(withoutLocation = false))
    assertThat(r.preparer.asked).containsExactly(phonePhoto to false)
    assertThat(r.sink.put.single().authority).isEqualTo("test.integrations.files")
    assertThat(r.sink.put.single().toString()).doesNotContain("content://media")
    assertThat(r.clipboard.holding).isTrue()
    r.clipboard.release()
  }

  @Test
  fun unaFotoSoloSulNasSiScarica_ESeIlNasNonRispondeNienteParte() = runTest {
    val r = rig()
    assertThat(r.clipboard.copy(nasPhoto)).isEqualTo(ClipboardOutcome.Copied(withoutLocation = false))
    assertThat(r.preparer.asked.map { it.first }).containsExactly(nasPhoto)

    library.reach = NasReach.Unreachable(NasUnreachableReason.OFFLINE)
    val again = rig()
    assertThat(again.clipboard.copy(library.ids[5])).isEqualTo(ClipboardOutcome.NasUnreachable)
    assertThat(again.preparer.asked).isEmpty()
    assertThat(again.sink.put).isEmpty()
    r.clipboard.release()
  }

  @Test
  fun conRimuoviLaPosizioneSoloLaCopiaRipulita_EMaiLOriginalePerRipiego() = runTest {
    removeLocation = true
    val r = rig()
    assertThat(r.clipboard.copy(phonePhoto)).isEqualTo(ClipboardOutcome.Copied(withoutLocation = true))
    assertThat(r.preparer.asked.single().second).isTrue()

    // La posizione non si toglie: niente negli appunti.
    val refused = rig()
    refused.preparer.stop = ShareStop.CANNOT_REMOVE_LOCATION
    assertThat(refused.clipboard.copy(library.ids[2])).isEqualTo(ClipboardOutcome.Refused(ShareStop.CANNOT_REMOVE_LOCATION))
    assertThat(refused.sink.put).isEmpty()

    // Una copia "pronta" ma non ripulita (un preparatore che sbaglia): non esce, e la copia si toglie.
    val wrong = rig()
    wrong.preparer.strippedOverride = 0
    assertThat(wrong.clipboard.copy(library.ids[4])).isEqualTo(ClipboardOutcome.Refused(ShareStop.FAILED))
    assertThat(wrong.sink.put).isEmpty()
    assertThat(wrong.preparer.dirs.single().exists()).isFalse()
    assertThat(wrong.preparer.revoker.revoked).hasSize(1)
    r.clipboard.release()
  }

  @Test
  fun maiUnNascosto_MaiConLAppBloccata_MaiUnVideo() = runTest {
    val r = rig()
    hidden += phonePhoto
    assertThat(r.clipboard.copy(phonePhoto)).isEqualTo(ClipboardOutcome.Unavailable)
    assertThat(r.clipboard.copy(MediaId.random())).isEqualTo(ClipboardOutcome.Unavailable)
    assertThat(r.clipboard.copy(video)).isEqualTo(ClipboardOutcome.NotAPhoto)
    decision = EntryDecision.NEEDS_UNLOCK
    assertThat(r.clipboard.copy(library.ids[2])).isEqualTo(ClipboardOutcome.Locked)
    assertThat(r.preparer.asked).isEmpty()
    assertThat(r.sink.put).isEmpty()
  }

  @Test
  fun unNascondiOUnBloccoDuranteLoScaricamentoFermanoTutto_ELaCopiaSiToglie() = runTest {
    val r = rig()
    r.preparer.during = { hidden += nasPhoto }
    assertThat(r.clipboard.copy(nasPhoto)).isEqualTo(ClipboardOutcome.Unavailable)
    assertThat(r.sink.put).isEmpty()
    assertThat(r.preparer.dirs.single().exists()).isFalse()

    val locked = rig()
    locked.preparer.during = { decision = EntryDecision.NEEDS_UNLOCK }
    assertThat(locked.clipboard.copy(library.ids[2])).isEqualTo(ClipboardOutcome.Locked)
    assertThat(locked.sink.put).isEmpty()
    assertThat(locked.preparer.dirs.single().exists()).isFalse()
  }

  @Test
  fun laCopiaSiTogliAlBlocco_AllaCopiaDopo_AUnNascondi_EAllaScadenza() = runTest {
    val r = rig()
    r.clipboard.copy(phonePhoto)
    val first = r.preparer.dirs[0]
    // La copia dopo toglie quella prima.
    r.clipboard.copy(library.ids[2])
    assertThat(first.exists()).isFalse()
    assertThat(r.sink.put).hasSize(2)
    // Un "Nascondi" di un altro media non tocca la copia; del suo si'.
    r.clipboard.revokeMedia(listOf(phonePhoto))
    assertThat(r.clipboard.holding).isTrue()
    r.clipboard.revokeMedia(listOf(library.ids[2]))
    assertThat(r.clipboard.holding).isFalse()
    assertThat(r.sink.current).isNull()
    assertThat(r.preparer.dirs[1].exists()).isFalse()

    // Il blocco: appunti svuotati, permesso revocato, file tolto.
    r.clipboard.copy(library.ids[4])
    val uri = r.sink.put.last()
    r.clipboard.release()
    assertThat(r.sink.cleared).contains(uri)
    assertThat(r.preparer.revoker.revoked).contains(uri)
    assertThat(r.preparer.dirs[2].exists()).isFalse()

    // La scadenza.
    r.clipboard.copy(library.ids[6])
    advanceTimeBy(MediaClipboard.TTL_MS + 1)
    runCurrent()
    assertThat(r.clipboard.holding).isFalse()
    assertThat(r.preparer.dirs[3].exists()).isFalse()
  }

  @Test
  fun unoScaricamentoCheNonFinisceScade_ENonLasciaNiente() = runTest {
    val r = rig()
    r.preparer.hang = true
    assertThat(r.clipboard.copy(nasPhoto)).isEqualTo(ClipboardOutcome.TooSlow)
    assertThat(r.sink.put).isEmpty()
    assertThat(r.clipboard.holding).isFalse()
  }

  @Test
  fun leFrasiPerLUtenteSonoInItaliano_ESenzaNomi() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    assertThat(clipboardText(context, ClipboardOutcome.Copied(withoutLocation = true))).contains("senza posizione")
    assertThat(clipboardText(context, ClipboardOutcome.Locked)).contains("Sblocca")
    assertThat(clipboardText(context, ClipboardOutcome.NasUnreachable)).contains("NAS")
    assertThat(clipboardText(context, ClipboardOutcome.Refused(ShareStop.LOCATION_REMAINS))).contains("posizione")
  }
}
