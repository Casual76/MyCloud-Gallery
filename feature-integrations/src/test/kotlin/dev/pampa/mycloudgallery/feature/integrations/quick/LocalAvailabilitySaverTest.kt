package dev.pampa.mycloudgallery.feature.integrations.quick

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.mediastore.testing.FakePhoneMediaWriter
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.provider.NasReach
import dev.pampa.mycloudgallery.feature.integrations.provider.NasUnreachableReason
import dev.pampa.mycloudgallery.feature.integrations.query.IntegrationQuery
import dev.pampa.mycloudgallery.feature.integrations.query.OneMonthLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cantiere 7 (Wave 2D): "Rendi disponibile sul telefono" su piu' media. Solo i solo-NAS si salvano (in `Pictures/MyCloud Gallery/`, collegati al catalogo
 * prima di diventare visibili); cio' che e' gia' sul telefono, o gia' salvato da qui, non si salva di nuovo; un nascosto non arriva mai nella galleria del
 * telefono (nemmeno se lo si nasconde mentre si scarica); il blocco e il NAS spento fermano tutto.
 */
@RunWith(AndroidJUnit4::class)
class LocalAvailabilitySaverTest {

  private val library = OneMonthLibrary(20)
  private val hidden = LinkedHashSet<MediaId>()
  private var decision = EntryDecision.ALLOWED
  private val writer = FakePhoneMediaWriter()
  private var dopoCollegamento: () -> Unit = {}
  private val links = ArrayList<Pair<MediaId, MediaRef.Nas>>()
  private val onPhoneInCatalog = HashSet<MediaId>()

  private fun <T> run(block: suspend () -> T): T = runBlocking { block() }

  private fun saver(mask: HiddenMask = HiddenMask { ids -> ids.filterTo(HashSet()) { it in hidden } }) = LocalAvailabilitySaver(
    gate = { decision },
    query = IntegrationQuery(library, mask) { decision },
    library = library,
    writer = writer,
    linker = LocalCopyLinker { id, ref ->
      { _, commit ->
        links += id to ref
        dopoCollegamento()
        decision == EntryDecision.ALLOWED && id !in hidden && commit()
      }
    },
    phoneCopies = PhoneCopies { ids -> ids.filterTo(HashSet()) { it in onPhoneInCatalog } },
  )

  private val ids get() = library.ids

  @Test
  fun siSalvanoSoloISoloNas_CollegatiAlCatalogo() {
    val report = run { saver().save(listOf(ids[0], ids[1], ids[2], ids[3], ids[5])) }
    // ids[3] e' un video solo-NAS: si salva anche lui (la galleria del telefono mostra anche i video).
    assertThat(report).isEqualTo(LocalSaveReport(saved = 3, alreadyOnPhone = 2))
    assertThat(writer.visible.keys).containsExactly("IMG_00001.jpg", "IMG_00003.mp4", "IMG_00005.jpg")
    assertThat(writer.pendingLeft).isEqualTo(0)
    assertThat(links.map { it.first }).containsExactly(ids[1], ids[3], ids[5]).inOrder()
    assertThat(links.map { it.second.locationId }).containsExactly(2L, 4L, 6L).inOrder()
  }

  @Test
  fun nienteDoppioni_NeDelCatalogoNeDiQuelliGiaSalvati() {
    val saver = saver()
    run { saver.save(listOf(ids[1])) }
    onPhoneInCatalog += ids[7]
    val again = run { saver.save(listOf(ids[1], ids[7], ids[9])) }
    assertThat(again).isEqualTo(LocalSaveReport(saved = 1, alreadyOnPhone = 2))
    assertThat(writer.visible).hasSize(2)
  }

  @Test
  fun unNascostoNonArrivaMaiNellaGalleriaDelTelefono() {
    hidden += ids[1]
    val report = run { saver().save(listOf(ids[1], ids[3], MediaId.random())) }
    assertThat(report.saved).isEqualTo(1)
    assertThat(report.unavailable).isEqualTo(2)
    assertThat(writer.visible.keys).containsExactly("IMG_00003.mp4")
    assertThat(links.map { it.first }).doesNotContain(ids[1])

    // Un filtro dei nascosti che non risponde: niente si salva.
    val broken = run { saver(HiddenMask { throw IllegalStateException("catalogo") }).save(listOf(ids[5], ids[7])) }
    assertThat(broken.saved).isEqualTo(0)
    assertThat(broken.unavailable).isEqualTo(2)
    assertThat(writer.visible).hasSize(1)
  }

  @Test
  fun nascostoMentreSiScarica_LaCopiaNonDiventaVisibile() {
    val report = run {
      saver().save(listOf(ids[1], ids[3])) { progress ->
        // Mentre arriva il primo, l'utente lo nasconde da un altro dispositivo.
        if (progress.done == 0 && progress.bytesDone > 0) hidden += ids[1]
      }
    }
    assertThat(report.saved).isEqualTo(1)
    assertThat(report.unavailable).isEqualTo(1)
    assertThat(writer.visible.keys).containsExactly("IMG_00003.mp4")
    assertThat(links.map { it.first }).containsExactly(ids[3])
  }

  @Test
  fun bloccoFraCollegamentoEPubblicazione_ritiraLaCopiaLocale() {
    dopoCollegamento = { decision = EntryDecision.NEEDS_UNLOCK }
    val report = run { saver().save(listOf(ids[1])) }
    assertThat(links).hasSize(1)
    assertThat(report.saved).isEqualTo(0)
    assertThat(report.stop).isEqualTo(LocalSaveStop.LOCKED)
    assertThat(writer.visible).isEmpty()
    assertThat(writer.pendingLeft).isEqualTo(0)
  }

  @Test
  fun ilBloccoFermaTutto_AncheAMeta() {
    decision = EntryDecision.NEEDS_UNLOCK
    assertThat(run { saver().save(listOf(ids[1])) }).isEqualTo(LocalSaveReport(stop = LocalSaveStop.LOCKED))
    assertThat(writer.visible).isEmpty()

    decision = EntryDecision.ALLOWED
    val report = run {
      saver().save(listOf(ids[1], ids[3], ids[5])) { progress ->
        if (progress.done == 1 && progress.bytesDone == 0L) decision = EntryDecision.NEEDS_UNLOCK
      }
    }
    assertThat(report.saved).isEqualTo(1)
    assertThat(report.stop).isEqualTo(LocalSaveStop.LOCKED)
    assertThat(writer.visible.keys).containsExactly("IMG_00001.jpg")
  }

  @Test
  fun ilNasSpentoOTroppiInsiemeNonScrivonoNiente() {
    library.reach = NasReach.Unreachable(NasUnreachableReason.OFFLINE)
    assertThat(run { saver().save(listOf(ids[0], ids[1])) }).isEqualTo(LocalSaveReport(alreadyOnPhone = 1, stop = LocalSaveStop.NAS_UNREACHABLE))
    library.reach = NasReach.Reachable
    val many = (0 until LocalAvailabilitySaver.MAX_ITEMS + 1).map { MediaId.random() }
    assertThat(run { saver().save(many) }.stop).isEqualTo(LocalSaveStop.TOO_MANY)
    assertThat(writer.visible).isEmpty()
    assertThat(library.nasOpens.get()).isEqualTo(0)
  }

  @Test
  fun leFrasiPerLUtenteDiconoSoloNumeri() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    assertThat(localSaveText(context, LocalSaveReport(saved = 2, alreadyOnPhone = 1))).isEqualTo("2 elementi sono ora sul telefono. 1 era già sul telefono.")
    assertThat(localSaveText(context, LocalSaveReport(stop = LocalSaveStop.LOCKED))).contains("Sblocca")
    assertThat(localSaveText(context, LocalSaveReport())).isNull()
  }
}
