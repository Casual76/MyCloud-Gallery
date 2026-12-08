package dev.pampa.mycloudgallery.feature.integrations.receive

import android.app.Application
import android.app.ComponentCaller
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.backup.contract.IncomingOrigin
import dev.pampa.mycloudgallery.core.backup.contract.IncomingReject
import dev.pampa.mycloudgallery.core.backup.contract.IncomingStream
import dev.pampa.mycloudgallery.core.backup.testing.FakeBackupClock
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.IntegrationPorts
import dev.pampa.mycloudgallery.feature.integrations.receive.testing.FakeIncomingDestinations
import dev.pampa.mycloudgallery.feature.integrations.receive.testing.FakeIncomingQueue
import dev.pampa.mycloudgallery.feature.integrations.testing.FakeEntryGate
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * Fase 3 (Blocco 3A — `:engine-share-in` SEC-33 / F8.154 / F8.156): test avversariali TDD.
 * Copre:
 * 1. Confused Deputy (MediaStore URI senza grant da app non privilegiata -> `NOT_GRANTED`, 0 aperture, 0 query);
 * 2. `onNewIntent` API 35 con `ComponentCaller`: sia diniego fail-closed sia accettazione con secondo mittente distinto autorizzato;
 * 3. Spoofing BiDi `U+202E` e caratteri C1/isolati nei nomi file;
 * 4. Pipe chiusa con errore (`checkError()`) e lunghezza troncata (`declaredLength`), inclusa pipeline reale `FluidShareIn.copy` + zero leak `lastPathSegment`;
 * 5. Timeout lettura metadati (`BlockingGuard` su provider ostile lento);
 * 6. Recupero `copiesToReview` (F8.154): unione con la condivisione corrente in READY, nessuna perdita su `NO_SPACE`/`noFolder`,
 *    rifiuto copie troncate (`bytes < expectedBytes`), chiusura `EntryGate` DOPO il caricamento;
 * 7. `retryStaging()` sui soli `UNREADABLE` preservando i file già copiati anche se il mittente revoca i primi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ShareInSecurityTest {

  @get:Rule val folder = TemporaryFolder()

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private val gate = FakeEntryGate(EntryDecision.ALLOWED)
  private val queue = FakeIncomingQueue()
  private val destinations = FakeIncomingDestinations()
  private val clock = FakeBackupClock()
  private lateinit var stager: IncomingStager
  private lateinit var uploads: DefaultIncomingUploads
  private val incoming: File get() = File(folder.root, "incoming")

  @Before
  fun setUp() {
    AdversarialProvider.reset()
    IntegrationPorts.reset()
    ReceivePorts.reset()
    Robolectric.setupContentProvider(AdversarialProvider::class.java, MEDIA_AUTHORITY)
    stager = IncomingStager(incoming, freeBytes = { 100L shl 30 }, bounds = ImageBoundsReader { null })
    uploads = DefaultIncomingUploads(stager, queue, clock)
    IntegrationPorts.install(gate, null)
    ReceivePorts.install(uploads, destinations, ReceiveUnlock { true })
  }

  @After
  fun tearDown() {
    IntegrationPorts.reset()
    ReceivePorts.reset()
    AdversarialProvider.reset()
  }

  @Test
  fun confusedDeputy_uriMediaStoreSenzaGrantDaAppNonPrivilegiataVieneRifiutatoSenzaAprireNeInterrogare() = runBlocking<Unit> {
    val victimUri = addFile("media_123.jpg", ReceiveSamples.jpeg(3_000, 1))
    val attack = Intent(Intent.ACTION_SEND)
      .setClass(context, ShareReceiverActivity::class.java)
      .setType("image/jpeg")
      .putExtra(Intent.EXTRA_STREAM, victimUri)
    val request = checkNotNull(ReceiveRequest.from(attack))

    val streamsUnknown = IncomingShareIn.readStreams(context, attack, request)
    assertThat(streamsUnknown).hasSize(1)
    assertThat(streamsUnknown.single().origin).isEqualTo(IncomingOrigin.NOT_GRANTED)

    val deniedContext = object : ContextWrapper(context) {
      override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int = PackageManager.PERMISSION_DENIED
    }
    val forgedWithClip = Intent(attack).apply {
      clipData = ClipData.newRawUri("", victimUri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val streamsDeniedUid = IncomingShareIn.readStreams(deniedContext, forgedWithClip, request, callerUid = 10999)
    assertThat(streamsDeniedUid).hasSize(1)
    assertThat(streamsDeniedUid.single().origin).isEqualTo(IncomingOrigin.NOT_GRANTED)

    val stage = stager.stage(streamsDeniedUid)
    assertThat(stage.accepted).isEmpty()
    assertThat(stage.rejected).containsExactly(IncomingReject.NOT_GRANTED, 1)
    assertThat(AdversarialProvider.queries.get()).isEqualTo(0)
    assertThat(AdversarialProvider.opens.get()).isEqualTo(0)
  }

  @Test
  @Config(sdk = [35], shadows = [ShareInCallerShadow::class])
  fun onNewIntentApi35_usaComponentCallerDelNuovoMittenteSiaSuDiniegoSiaSuSecondoMittenteAutorizzato() {
    val firstUri = addFile("ok.jpg", ReceiveSamples.jpeg(3_000, 1))
    val stolenUri = addFile("rubata.jpg", ReceiveSamples.jpeg(4_000, 2))
    val secondAllowedUri = addFile("seconda.jpg", ReceiveSamples.jpeg(2_500, 3))
    val initial = grantedSend(firstUri)
    val nextAttack = grantedSend(stolenUri)
    val nextAuthorized = grantedSend(secondAllowedUri)

    val controller = Robolectric.buildActivity(ShareReceiverActivity::class.java, initial)
    val activity = controller.get()
    val firstCaller = fakeCaller { uri, mode ->
      if (uri == firstUri && mode == Intent.FLAG_GRANT_READ_URI_PERMISSION) PackageManager.PERMISSION_GRANTED
      else PackageManager.PERMISSION_DENIED
    }
    ReflectionHelpers.setField(activity, "mInitialCaller", firstCaller)
    activity.setIntent(initial, firstCaller)
    controller.create().start().resume().visible()
    awaitState(activity) { it.screen == ReceiveScreenState.READY && it.bytes == 3_000L }
    val opensAfterFirst = AdversarialProvider.opens.get()
    assertThat(opensAfterFirst).isEqualTo(1)
    // Senza DISPLAY_NAME dal provider non finisce mai `lastPathSegment` ("ok.jpg") nel nome dell'elemento.
    assertThat(activity.receiveStateForTest()?.stage?.accepted?.single()?.displayName).isNull()

    // 1) Diniego su `onNewIntent`: mittente senza permesso -> rifiutato fail-closed senza aprire né interrogare.
    val badCaller = fakeCaller { _, _ -> PackageManager.PERMISSION_DENIED }
    ReflectionHelpers.setField(activity, "mCurrentCaller", badCaller)
    try {
      controller.newIntent(nextAttack)
    } finally {
      ReflectionHelpers.setField(activity, "mCurrentCaller", null)
    }
    awaitState(activity) { it.screen == ReceiveScreenState.NOTHING }
    val deniedUi = checkNotNull(activity.receiveStateForTest())
    assertThat(deniedUi.rejected).containsEntry(IncomingReject.NOT_GRANTED, 1)
    assertThat(AdversarialProvider.opens.get()).isEqualTo(opensAfterFirst)
    assertThat(AdversarialProvider.queries.get()).isEqualTo(1)

    // 2) Caso positivo reale su API 35: un SECONDO mittente distinto (`secondCaller`) autorizzato per `secondAllowedUri`
    //    (che `firstCaller` invece negherebbe!) arriva via `onNewIntent` -> accettato e copiato regolarmente.
    val secondCaller = fakeCaller { uri, mode ->
      if (uri == secondAllowedUri && mode == Intent.FLAG_GRANT_READ_URI_PERMISSION) PackageManager.PERMISSION_GRANTED
      else PackageManager.PERMISSION_DENIED
    }
    ReflectionHelpers.setField(activity, "mCurrentCaller", secondCaller)
    try {
      controller.newIntent(nextAuthorized)
    } finally {
      ReflectionHelpers.setField(activity, "mCurrentCaller", null)
    }
    awaitState(activity) { it.screen == ReceiveScreenState.READY && it.bytes == 2_500L }
    assertThat(AdversarialProvider.opens.get()).isEqualTo(opensAfterFirst + 1)
  }

  @Test
  fun providerLentoSullaQueryMetadatiScadeNelTimeoutECopiaComunqueSenzaPerdereLastPathSegment() = runBlocking<Unit> {
    val slowUri = addFile("1000012345.jpg", ReceiveSamples.jpeg(2_200, 5))
    AdversarialProvider.queryDelayMs = 1_500L
    val intent = grantedSend(slowUri)
    val request = checkNotNull(ReceiveRequest.from(intent))

    val startedAt = System.nanoTime()
    val streams = IncomingShareIn.readStreams(context, intent, request, infoStallMs = 150L)
    val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
    assertThat(elapsedMs).isLessThan(1_200L)

    val stage = stager.stage(streams)
    assertThat(stage.accepted).hasSize(1)
    assertThat(stage.accepted.single().size).isEqualTo(2_200L)
    // Mai `1000012345.jpg` (lastPathSegment) come nome quando la query non risponde o non dà DISPLAY_NAME.
    assertThat(stage.accepted.single().displayName).isNull()
  }

  @Test
  fun nomeConBiDiOverrideU202EeControlliC1VieneBonificatoPrimaDelloStaging() = runBlocking<Unit> {
    val spoofed = "vacanza\u202Egpj.exe\u2066\u0085\u0007/../../segreto"
    val sanitized = IncomingStager.sanitizeDisplayName(spoofed)
    assertThat(sanitized).isEqualTo("vacanzagpj.exe....segreto")
    assertThat(sanitized).doesNotContain("\u202E")
    assertThat(sanitized).doesNotContain("\u2066")
    assertThat(sanitized).doesNotContain("\u0085")
    assertThat(sanitized).doesNotContain("/")

    val stage = stager.stage(
      listOf(
        IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, spoofed, "image/jpeg", 2_000L) {
          ByteArrayInputStream(ReceiveSamples.jpeg(2_000, 7))
        },
      ),
    )
    assertThat(stage.accepted).hasSize(1)
    val item = stage.accepted.single()
    assertThat(item.displayName).doesNotContain("\u202E")
    assertThat(item.displayName).doesNotContain("/")
    assertThat(item.name).matches("^[0-9a-f]{64}$")
  }

  @Test
  fun pipeChiusaConErroreOTroncataVieneRifiutataSiaDaAssetStreamSiaDaFluidShareInCopy() = runBlocking<Unit> {
    val pipeUri = Uri.parse("content://$MEDIA_AUTHORITY/pipe_error.jpg")
    AdversarialProvider.pipeErrors[pipeUri.lastPathSegment!!] = ReceiveSamples.jpeg(2_000, 3)

    val stagePipe = stager.stage(IncomingShareIn.readStreams(context, grantedSend(pipeUri), checkNotNull(ReceiveRequest.from(grantedSend(pipeUri)))))
    assertThat(stagePipe.accepted).isEmpty()
    assertThat(stagePipe.rejected).containsExactly(IncomingReject.UNREADABLE, 1)

    val truncatedUri = Uri.parse("content://$MEDIA_AUTHORITY/truncated.jpg")
    val shortFile = File(folder.root, "truncated.jpg").apply { writeBytes(ReceiveSamples.jpeg(2_000, 4)) }
    AdversarialProvider.truncatedFiles[truncatedUri.lastPathSegment!!] = shortFile to 10_000L

    val stageTruncated = stager.stage(IncomingShareIn.readStreams(context, grantedSend(truncatedUri), checkNotNull(ReceiveRequest.from(grantedSend(truncatedUri)))))
    assertThat(stageTruncated.accepted).isEmpty()
    assertThat(stageTruncated.rejected).containsExactly(IncomingReject.UNREADABLE, 1)
  }

  @Test
  fun recuperoCopieInterrotte_preservaCondivisioneCorrenteNonPerdeSuFallimentoRifiutaTroncateENascondeSuBlocco() = runBlocking<Unit> {
    val shareInRoot = File(incoming, IncomingStager.SHARE_IN_REVIEW_DIR)
    val session = File(shareInRoot, "crashed-sess").apply { mkdirs() }
    val validBytes = ReceiveSamples.jpeg(3_500, 9)
    val validPart = File(session, ".fluid-share-in-part-0001").apply { writeBytes(validBytes) }
    val truncatedBytes = ReceiveSamples.jpeg(1_200, 10)
    val truncatedPart = File(session, ".fluid-share-in-part-0002").apply { writeBytes(truncatedBytes) }
    File(session, ".fluid-share-in-index").writeText(
      "fluid-share-in-index 3\n" +
        "0\tcontent%3A%2F%2Fsender%2Fphoto.jpg\t\t${validBytes.size}\t${validPart.name}\tw\t\tfoto.jpg\timage%2Fjpeg\n" +
        "1\tcontent%3A%2F%2Fsender%2Fcut.jpg\t\t9000\t${truncatedPart.name}\tw\t\tcut.jpg\timage%2Fjpeg\n",
    )

    // 1) `IncomingStager.sweep` preserva i pezzi in `.share-in/`. `FluidShareInFiles.copiesToReview` filtra già
    //    `truncatedPart` (`bytes < expectedBytes`), esponendo solo `validPart`.
    stager.sweep(keep = emptySet())
    assertThat(validPart.isFile).isTrue()
    val reviewStore = ShareInReviewStore(shareInRoot)
    val listed = reviewStore.list()
    assertThat(listed).hasSize(1)
    assertThat(listed.single().file).isEqualTo(validPart)
    assertThat(listed.single().truncated).isFalse()

    // 2) Se manca una cartella di destinazione (`noFolder`), il recupero NON scarta le copie da rivedere!
    val emptyDestinations = FakeIncomingDestinations(roots = emptyList())
    val vmNoFolder = ReceiveViewModel(
      streams = { listOf(IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, "bad.jpg", "image/jpeg", null) { throw IOException("err") }) },
      overflow = 0,
      gate = FakeEntryGate(EntryDecision.ALLOWED),
      uploads = uploads,
      destinations = emptyDestinations,
      monotonicMs = { 1_000L },
      reviewStore = reviewStore,
    )
    vmNoFolder.refreshGate()
    awaitVm(vmNoFolder) { it.screen == ReceiveScreenState.NOTHING && it.reviewCopies.size == 1 }
    vmNoFolder.recoverReviewCopies()
    awaitVm(vmNoFolder) { it.screen == ReceiveScreenState.NOTHING && it.noFolder }
    assertThat(validPart.isFile).isTrue() // MAI cancellata quando manca la cartella!
    assertThat(reviewStore.list()).hasSize(1)

    // 3) Difesa in profondità: anche se uno store restituisse una copia troncata (`bytes < expectedBytes`),
    //    `ReceiveViewModel.recoverReviewCopies()` non la carica mai come valida e preserva la condivisione corrente.
    val truncatedCopy = IncomingReviewCopy(session, truncatedPart, bytes = truncatedBytes.size.toLong(), expectedBytes = 9_000L, position = 1, displayName = "cut.jpg", mimeType = "image/jpeg")
    val mixedStore = object : IncomingReviewStore {
      override suspend fun list(): List<IncomingReviewCopy> = reviewStore.list() + truncatedCopy
      override suspend fun discardAll(copies: List<IncomingReviewCopy>) = reviewStore.discardAll(copies)
      override suspend fun discardAccepted(
        copies: List<IncomingReviewCopy>,
        acceptedSha256: Set<dev.pampa.mycloudgallery.core.model.Sha256>,
      ): List<IncomingReviewCopy> = reviewStore.discardAccepted(copies, acceptedSha256)
      override fun streamsOf(copies: List<IncomingReviewCopy>): List<IncomingStream> = reviewStore.streamsOf(copies)
    }

    val currentBytes = ReceiveSamples.jpeg(2_800, 11)
    val dynamicGate = FakeEntryGate(EntryDecision.ALLOWED)
    val vmReady = ReceiveViewModel(
      streams = {
        listOf(
          IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, "attuale.jpg", "image/jpeg", currentBytes.size.toLong()) {
            ByteArrayInputStream(currentBytes)
          },
        )
      },
      overflow = 0,
      gate = dynamicGate,
      uploads = uploads,
      destinations = destinations,
      monotonicMs = { 2_000L },
      reviewStore = mixedStore,
    )
    vmReady.refreshGate()
    awaitVm(vmReady) { it.screen == ReceiveScreenState.READY && it.reviewCopies.size == 2 }

    // 3a) Il blocco si chiude DOPO che `reviewCopies` erano già visibili -> nascoste subito!
    dynamicGate.decision = EntryDecision.NEEDS_UNLOCK
    vmReady.refreshGate()
    assertThat(vmReady.ui.value.screen).isEqualTo(ReceiveScreenState.LOCKED)
    assertThat(vmReady.ui.value.reviewCopies).isEmpty()

    // 3b) Riapertura del blocco -> torna READY con le 2 reviewCopies e la condivisione corrente intatta.
    dynamicGate.decision = EntryDecision.ALLOWED
    vmReady.refreshGate()
    assertThat(vmReady.ui.value.screen).isEqualTo(ReceiveScreenState.READY)
    assertThat(vmReady.ui.value.reviewCopies).hasSize(2)

    // 3c) «Recupera» in READY UNISCE la copia valida alla condivisione corrente (2 foto totali, nessuna persa!),
    //     rifiuta la copia troncata (UNREADABLE = 1, mai caricata!), e scarta solo la copia valida accettata.
    vmReady.recoverReviewCopies()
    awaitVm(vmReady) { it.screen == ReceiveScreenState.READY && it.photos == 2 }
    assertThat(vmReady.ui.value.bytes).isEqualTo(currentBytes.size.toLong() + validBytes.size.toLong())
    assertThat(vmReady.ui.value.rejected[IncomingReject.UNREADABLE]).isEqualTo(1)
    assertThat(validPart.exists()).isFalse()
    assertThat(reviewStore.list()).isEmpty()
  }

  @Test
  fun riprovaLetturaConservaIFileGiaCopiatiAncheSeIlMittenteLiRevocaPrimaDelNuovoTentativo() = runBlocking<Unit> {
    val firstBytes = ReceiveSamples.jpeg(2_400, 21)
    val secondBytes = ReceiveSamples.jpeg(3_100, 22)
    val firstRevoked = AtomicBoolean(false)
    val secondAvailable = AtomicBoolean(false)

    val vm = ReceiveViewModel(
      streams = {
        listOf(
          IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, "prima.jpg", "image/jpeg", firstBytes.size.toLong()) {
            if (firstRevoked.get()) throw IOException("permesso revocato dal mittente")
            ByteArrayInputStream(firstBytes)
          },
          IncomingStream(IncomingOrigin.CONTENT_OF_ANOTHER_APP, "seconda.jpg", "image/jpeg", secondBytes.size.toLong()) {
            if (!secondAvailable.get()) throw IOException("provider occupato")
            ByteArrayInputStream(secondBytes)
          },
        )
      },
      overflow = 0,
      gate = FakeEntryGate(EntryDecision.ALLOWED),
      uploads = uploads,
      destinations = destinations,
      monotonicMs = { 3_000L },
    )
    vm.refreshGate()
    awaitVm(vm) { it.screen == ReceiveScreenState.READY && it.photos == 1 }
    assertThat(vm.ui.value.canRetryStaging).isTrue()
    assertThat(vm.ui.value.rejected[IncomingReject.UNREADABLE]).isEqualTo(1)

    // Il mittente revoca il primo file (già copiato bene) e rende leggibile il secondo: «Riprova lettura» deve
    // riprovare SOLO il secondo e conservare il primo -> 2 foto pronte e 0 UNREADABLE!
    firstRevoked.set(true)
    secondAvailable.set(true)
    vm.retryStaging()
    awaitVm(vm) { it.screen == ReceiveScreenState.READY && it.photos == 2 }
    assertThat(vm.ui.value.bytes).isEqualTo(firstBytes.size.toLong() + secondBytes.size.toLong())
    assertThat(vm.ui.value.rejected[IncomingReject.UNREADABLE] ?: 0).isEqualTo(0)
    assertThat(vm.ui.value.canRetryStaging).isFalse()
  }

  private fun addFile(name: String, bytes: ByteArray): Uri {
    AdversarialProvider.files[name] = File(folder.root, name).apply { writeBytes(bytes) }
    return Uri.parse("content://$MEDIA_AUTHORITY/$name")
  }

  private fun grantedSend(uri: Uri): Intent = Intent(Intent.ACTION_SEND).apply {
    setClass(context, ShareReceiverActivity::class.java)
    type = "image/jpeg"
    putExtra(Intent.EXTRA_STREAM, uri)
    clipData = ClipData.newRawUri("", uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }

  private fun fakeCaller(check: (Uri, Int) -> Int): ComponentCaller {
    val caller = ReflectionHelpers.callConstructor(
      ComponentCaller::class.java,
      ClassParameter.from(IBinder::class.java, Binder()),
      ClassParameter.from(IBinder::class.java, Binder()),
    )
    Shadow.extract<ShareInCallerShadow>(caller).check = check
    return caller
  }

  private fun awaitState(activity: ShareReceiverActivity, condition: (ReceiveUi) -> Boolean) {
    val deadline = System.nanoTime() + 10_000_000_000L
    while (System.nanoTime() < deadline) {
      shadowOf(Looper.getMainLooper()).idle()
      val ui = activity.receiveStateForTest()
      if (ui != null && condition(ui)) return
      Thread.sleep(20)
    }
    throw AssertionError("Stato atteso non raggiunto: ${activity.receiveStateForTest()}")
  }

  private fun awaitVm(vm: ReceiveViewModel, condition: (ReceiveUi) -> Boolean) {
    val deadline = System.nanoTime() + 10_000_000_000L
    while (System.nanoTime() < deadline) {
      shadowOf(Looper.getMainLooper()).idle()
      if (condition(vm.ui.value)) return
      Thread.sleep(20)
    }
    throw AssertionError("Stato ViewModel non raggiunto: ${vm.ui.value}")
  }

  class AdversarialProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
      opens.incrementAndGet()
      val key = uri.lastPathSegment ?: return null
      pipeErrors[key]?.let { bytes ->
        val tmp = File.createTempFile("pipe-err-", ".jpg").apply {
          writeBytes(bytes)
          deleteOnExit()
        }
        val base = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
        val failingPfd = object : ParcelFileDescriptor(base) {
          override fun checkError() {
            throw IOException("connessione remota interrotta")
          }
        }
        return AssetFileDescriptor(failingPfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
      }
      truncatedFiles[key]?.let { (file, declared) ->
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, declared)
      }
      val file = files[key] ?: return null
      val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
      return AssetFileDescriptor(pfd, 0, file.length())
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
      queries.incrementAndGet()
      val delay = queryDelayMs
      if (delay > 0L) Thread.sleep(delay)
      return null
    }

    override fun getType(uri: Uri): String? = "image/jpeg"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
      val opens = AtomicInteger()
      val queries = AtomicInteger()
      @Volatile var queryDelayMs: Long = 0L
      val files = java.util.concurrent.ConcurrentHashMap<String, File>()
      val pipeErrors = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
      val truncatedFiles = java.util.concurrent.ConcurrentHashMap<String, Pair<File, Long>>()

      fun reset() {
        opens.set(0)
        queries.set(0)
        queryDelayMs = 0L
        files.clear()
        pipeErrors.clear()
        truncatedFiles.clear()
      }
    }
  }

  private companion object {
    const val MEDIA_AUTHORITY = "media"
  }
}

@Implements(ComponentCaller::class, minSdk = 35)
class ShareInCallerShadow {
  lateinit var check: (Uri, Int) -> Int

  @Implementation
  fun checkContentUriPermission(uri: Uri, modeFlags: Int): Int = check(uri, modeFlags)
}
