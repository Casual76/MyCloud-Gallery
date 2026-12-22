package dev.pampa.mycloudgallery.gallery

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.backup.PhoneTrashRequest
import dev.pampa.mycloudgallery.core.mediastore.android.AndroidPhoneMediaIntents
import dev.pampa.mycloudgallery.core.mediastore.contract.MediaAccess
import dev.pampa.mycloudgallery.core.mediastore.contract.PhoneMediaIntents
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMediaActions
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuAction
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupMenuCapabilities
import dev.pampa.mycloudgallery.integration.GalleryRig
import dev.pampa.mycloudgallery.main.settleSelectionAfterTrash
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Revisione di sicurezza della Fase 3, I8: condividere o cestinare una selezione molto grande non fallisce in silenzio.
 * Oltre il tetto (le transazioni Binder portano gli URI tre volte; `createTrashRequest` ne accetta al massimo 2.000) i
 * comandi dicono di no **senza provarci** e la Libreria avvisa ("Puoi condividere al massimo 500 elementi alla volta");
 * se Android rifiuta comunque l'avvio (`TransactionTooLargeException`, rilanciata come `RuntimeException`) la risposta e'
 * falso e la Libreria lo dice. L'avviso a schermo e' provato in `LibraryActionNoticeTest` di `:feature-library`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppLibraryCommandsTest {

  @get:Rule
  val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val rigs = mutableListOf<GalleryRig>()

  /** Le azioni di sistema registrate: la condivisione e il cestino, con un `IntentSender` vero (Robolectric). */
  private inner class RecordingIntents : PhoneMediaIntents {
    val shared = mutableListOf<List<MediaRef.Phone>>()
    val trashed = mutableListOf<List<MediaRef.Phone>>()

    override val canTrash: Boolean = true

    override fun uriOf(ref: MediaRef.Phone): Uri = Uri.parse("content://media/${ref.volume}/${ref.mediaStoreId}")

    override fun share(refs: List<MediaRef.Phone>): Intent? {
      shared += refs
      return Intent(Intent.ACTION_SEND_MULTIPLE)
    }

    override fun trashRequest(refs: List<MediaRef.Phone>, trash: Boolean): IntentSender? {
      trashed += refs
      return PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE).intentSender
    }

    // Fase 5B (P0-B): le due richieste nuove di sistema non servono ai comandi della Libreria; qui non si fanno mai.
    override fun deleteRequest(refs: List<MediaRef.Phone>): IntentSender? = null

    override fun writeRequest(refs: List<MediaRef.Phone>): IntentSender? = null
  }

  private class RecordingHost(var accepts: Boolean = true) : LibraryCommandHost {
    var choosers = 0
    var trashRequests = 0

    override fun requestMediaAccess() = Unit

    override fun requestMediaLocation() = Unit

    override fun startChooser(intent: Intent): Boolean {
      choosers++
      return accepts
    }

    override fun launchTrashRequest(sender: IntentSender): Boolean {
      trashRequests++
      return accepts
    }
  }

  private val intents = RecordingIntents()
  private val host = RecordingHost()

  private fun ids(count: Int): Set<MediaId> = (1..count).map { MediaId(String.format("00000000-0000-4000-8000-%012d", it)) }.toSet()

  private fun commands(): AppLibraryCommands = commandsWith { id -> MediaRef.Phone(GalleryRig.PRIMARY, id.value.takeLast(12).toLong(), "image/jpeg") }

  private fun commandsWith(refOf: (MediaId) -> MediaRef?): AppLibraryCommands {
    // Ogni galleria ha la sua cartella. Due gallerie sullo stesso file delle preferenze sono due DataStore attivi sullo stesso file: la seconda
    // perde un'eccezione in una coroutine, e kotlinx-coroutines-test la consegna al primo `runTest` che parte dopo, in un'altra classe
    // (`GalleryIntegrationTest`, `UncaughtExceptionsBeforeTest`: caduta due volte nel `check.ps1` intero del 09-10/11).
    val home = File(temp.root, "galleria-${rigs.size}").apply { mkdirs() }
    val rig = GalleryRig(
      app = app,
      replica = File(home, "replica"),
      preferences = File(home, "library.preferences_pb"),
      store = GalleryRig.newStore(),
      access = GalleryRig.accessOf(MediaAccess.FULL),
      intents = intents,
    ).also { rigs += it }
    return AppLibraryCommands(rig.gallery, refOf).also { it.host = host }
  }

  @After
  fun tearDown() {
    rigs.forEach { it.close() }
  }

  // --- GA-8: i media solo-NAS non risultano "condivisi" o "eliminati" ---------------------------------------------------------

  /** Gli id dispari hanno anche una copia sul telefono; i pari sono solo sul NAS. */
  private fun mixed(): AppLibraryCommands = commandsWith { id ->
    val n = id.value.takeLast(12).toLong()
    if (n % 2 == 1L) MediaRef.Phone(GalleryRig.PRIMARY, n, "image/jpeg") else MediaRef.Nas(locationId = n, contentKey = n, mime = "image/jpeg")
  }

  @Test
  fun ga8_onPhoneDiceQualiMediaHannoUnaCopiaSulTelefono() {
    val commands = mixed()

    val onPhone = commands.onPhone(ids(6))

    assertThat(onPhone).hasSize(3)
    assertThat(commands.onPhone(emptySet())).isEmpty()
  }

  @Test
  fun ga8_condividereSoloMediaDelNasDiceNoENonApreIlSelettore() {
    val commands = mixed()
    val nasOnly = ids(6).filter { it !in commands.onPhone(ids(6)) }.toSet()

    // Prima rispondeva "fatto" senza aver fatto niente.
    assertThat(commands.share(nasOnly)).isFalse()

    assertThat(host.choosers).isEqualTo(0)
    assertThat(intents.shared).isEmpty()
  }

  @Test
  fun ga8_eliminareSoloMediaDelNasDiceNoENonChiedeIlCestino() {
    val commands = mixed()
    val nasOnly = ids(6).filter { it !in commands.onPhone(ids(6)) }.toSet()

    assertThat(commands.deleteFromPhone(nasOnly)).isFalse()

    assertThat(host.trashRequests).isEqualTo(0)
    assertThat(intents.trashed).isEmpty()
  }

  @Test
  fun ga8_unaSelezioneMistaTocca_soloQuelliDelTelefono() {
    val commands = mixed()
    val onPhone = commands.onPhone(ids(6))

    assertThat(commands.share(onPhone)).isTrue()
    assertThat(commands.deleteFromPhone(onPhone)).isTrue()

    assertThat(intents.shared.single()).hasSize(3)
    assertThat(intents.trashed.single()).hasSize(3)
  }

  @Test
  fun iTettiSonoQuelliDichiarati() {
    val commands = commands()

    assertThat(commands.shareLimit).isEqualTo(500)
    assertThat(commands.deleteLimit).isEqualTo(AndroidPhoneMediaIntents.MAX_TRASH_URIS)
  }

  @Test
  fun unaCondivisioneDentroIlTettoParte() {
    val commands = commands()

    assertThat(commands.share(ids(commands.shareLimit))).isTrue()

    assertThat(host.choosers).isEqualTo(1)
    assertThat(intents.shared.single()).hasSize(500)
  }

  @Test
  fun unaCondivisioneOltreIlTettoNonProvaNemmeno() {
    val commands = commands()

    assertThat(commands.share(ids(commands.shareLimit + 1))).isFalse()

    assertThat(host.choosers).isEqualTo(0)
    assertThat(intents.shared).isEmpty()
  }

  @Test
  fun seAndroidRifiutaIlSelettoreLaRispostaEFalso() {
    host.accepts = false
    val commands = commands()

    assertThat(commands.share(ids(3))).isFalse()
    assertThat(host.choosers).isEqualTo(1)
  }

  @Test
  fun senzaUnaSchermataCheLoOspitiNonParteEDiceDiNo() {
    val commands = commands()
    commands.host = null

    assertThat(commands.share(ids(3))).isFalse()
    assertThat(commands.deleteFromPhone(ids(3))).isFalse()
  }

  @Test
  fun unaRichiestaDiCestinoDentroIlTettoParte() {
    val commands = commands()

    assertThat(commands.deleteFromPhone(ids(commands.deleteLimit))).isTrue()

    assertThat(host.trashRequests).isEqualTo(1)
    assertThat(intents.trashed.single()).hasSize(2_000)
  }

  @Test
  fun unaRichiestaDiCestinoOltreIlTettoNonProvaNemmeno() {
    val commands = commands()

    assertThat(commands.deleteFromPhone(ids(commands.deleteLimit + 1))).isFalse()

    assertThat(host.trashRequests).isEqualTo(0)
    assertThat(intents.trashed).isEmpty()
  }

  @Test
  fun seIlDialogoDiSistemaNonParteLaRispostaEFalso() {
    host.accepts = false
    val commands = commands()

    assertThat(commands.deleteFromPhone(ids(5))).isFalse()
  }

  // --- 5B I3 (G2): con il backup attivo "Elimina dal telefono" della selezione passa dal foglio "Prima mettilo al sicuro" ------------

  private val safely = mutableListOf<Set<MediaId>>()

  private fun withFiveB(
    commands: AppLibraryCommands,
    active: Boolean,
    proceeded: Flow<Unit> = emptyFlow(),
  ): AppLibraryCommands = commands.also {
    rigs.last().gallery.fiveB = GalleryGraph.FiveBHooks(
      mediaActions = object : BackupMediaActions {
        override val capabilities = BackupMenuCapabilities(phoneOnlyDelete = true)

        override fun perform(action: BackupMenuAction, id: MediaId) = Unit
      },
      freeSpace = {},
      backupActive = { active },
      deleteFromPhoneSafely = { ids -> safely += ids },
      phoneSheetProceeded = proceeded,
    )
  }

  @Test
  fun i3_conIlBackupAttivoLaSelezionePassaDalFoglioDellaQuintaB_soloIMediaSulTelefono() {
    val commands = withFiveB(mixed(), active = true)

    assertThat(commands.deletesThroughSafeSheet).isTrue()
    commands.deleteFromPhoneSafely(ids(4))

    // Solo i media con una copia sul telefono (i dispari); niente cestino diretto.
    assertThat(safely.single().map { it.value.takeLast(12).toLong() }).containsExactly(1L, 3L)
    assertThat(intents.trashed).isEmpty()
  }

  @Test
  fun i3_conIlBackupSpentoONonLegatoRestaIlFoglioDiSempre() {
    // Una galleria sola: prima senza la 5B legata, poi con la 5B legata e il backup spento.
    val commands = commands()
    assertThat(commands.deletesThroughSafeSheet).isFalse()
    assertThat(commands.canUseSafeSheet).isFalse()
    assertThat(withFiveB(commands, active = false).deletesThroughSafeSheet).isFalse()
    // Per un media segnato "al sicuro" il foglio che rilegge c'e' lo stesso (revisione del 22/12).
    assertThat(commands.canUseSafeSheet).isTrue()
  }

  // --- FAB-7: la selezione si chiude alla risposta positiva, non quando si apre il dialogo o il foglio --------------------------

  @Test
  fun fab7_soloLaRispostaPositivaDelCestinoChiudeLaSelezione() = runBlocking {
    val commands = commands()
    commands.selectionSettled.test {
      // Annullato nel dialogo di sistema: la selezione resta, niente da dire.
      commands.onTrashResult(confirmed = false)
      expectNoEvents()
      // Confermato: la Libreria chiude la selezione.
      commands.onTrashResult(confirmed = true)
      assertThat(awaitItem()).isEqualTo(Unit)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun fab7_ilFoglioDellaQuintaBChiudeLaSelezioneSoloSeSiVaAvanti() = runBlocking {
    val proceeded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val commands = withFiveB(commands(), active = true, proceeded = proceeded)
    commands.selectionSettled.test {
      // Il foglio si apre ("Elimina dal telefono" dalla selezione): niente si chiude. Se l'utente preme "Chiudi" non arriva niente.
      commands.deleteFromPhoneSafely(ids(2))
      expectNoEvents()
      // "Continua" (o il cestino dopo l'avviso): `:app` lo dice e la selezione si chiude.
      proceeded.tryEmit(Unit)
      assertThat(awaitItem()).isEqualTo(Unit)
      cancelAndIgnoreRemainingEvents()
    }
  }

  // --- FAB-12: il cestino scelto dal foglio "Prima mettilo al sicuro" chiude la selezione solo alla risposta positiva del dialogo -------

  private fun trashRequest(fromSelection: Boolean): PhoneTrashRequest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val sender = PendingIntent.getBroadcast(app, 0, Intent("k3b.trash"), PendingIntent.FLAG_IMMUTABLE).intentSender
    return PhoneTrashRequest(sender, serial = 1, fromSelection = fromSelection)
  }

  @Test
  fun fab12_ilCestinoDalFoglioDellaQuintaBChiudeLaSelezioneSoloSeIlDialogoEConfermato() = runBlocking {
    val proceeded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val commands = withFiveB(commands(), active = true, proceeded = proceeded)
    commands.selectionSettled.test {
      val request = trashRequest(fromSelection = true)
      // L'utente annulla il dialogo di sistema: la selezione resta com'era (prima si chiudeva appena si toccava "Elimina dal telefono").
      settleSelectionAfterTrash(request, confirmed = false) { proceeded.tryEmit(Unit) }
      expectNoEvents()
      // Conferma: si chiude.
      settleSelectionAfterTrash(request, confirmed = true) { proceeded.tryEmit(Unit) }
      assertThat(awaitItem()).isEqualTo(Unit)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun fab12_unCestinoChiestoDalViewerONessunaRichiestaNonChiudonoLaSelezione() = runBlocking {
    val proceeded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val commands = withFiveB(commands(), active = true, proceeded = proceeded)
    commands.selectionSettled.test {
      settleSelectionAfterTrash(trashRequest(fromSelection = false), confirmed = true) { proceeded.tryEmit(Unit) }
      settleSelectionAfterTrash(null, confirmed = true) { proceeded.tryEmit(Unit) }
      expectNoEvents()
      cancelAndIgnoreRemainingEvents()
    }
  }
}

