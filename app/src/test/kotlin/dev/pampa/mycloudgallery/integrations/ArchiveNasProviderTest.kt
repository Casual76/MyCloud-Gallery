package dev.pampa.mycloudgallery.integrations

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.pampa.mycloudgallery.core.family.onboarding.NasFacts
import dev.pampa.mycloudgallery.core.family.onboarding.OnboardingSnapshot
import dev.pampa.mycloudgallery.core.family.onboarding.StoreState
import dev.pampa.mycloudgallery.core.nas.contract.NasAccount
import dev.pampa.mycloudgallery.core.network.contract.NasAddress
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ArchiveNasProviderTest {
  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val manager = shadowOf(app.packageManager)
  private val columns = arrayOf("server_name", "address", "share", "username")
  private val original = NasAccount(NasAddress("192.0.2.17", "nas.example"), "profilo-test", "slot-fittizio", "id-fittizio")
  private val profile = OnboardingSnapshot.EMPTY.copy(
    finished = true,
    nas = NasFacts("192.0.2.9", "precedente.example", 445, "id-fittizio"),
    nasUser = "profilo-test",
    privateShare = "PrivataTest",
    commonShare = "ComuneTest",
  )
  private val account = MutableStateFlow<NasAccount?>(original)
  private val store = MutableStateFlow<StoreState>(StoreState.Ready(profile))
  private var decision = EntryDecision.ALLOWED
  private var source = ArchiveNasSource(EntryGate { decision }, account, store)
  private var reads = 0

  @After fun resetCaller() = ShadowBinder.reset()

  private fun install(name: String, uid: Int, signature: String?, permission: String?, shared: Boolean = false) {
    manager.installPackage(PackageInfo().apply {
      packageName = name
      applicationInfo = ApplicationInfo().apply {
        packageName = name
        this.uid = uid
      }
      if (shared) sharedUserId = "uid.condiviso"
      if (signature != null) {
        val certs = arrayOf(Signature(signature))
        signingInfo = SigningInfo().also { shadowOf(it).setSignatures(certs) }
      }
      if (permission != null) {
        requestedPermissions = arrayOf(permission)
        requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
      }
    })
    manager.setPackagesForUid(uid, name)
  }

  private fun provider(
    gallery: String = GALLERY,
    client: String = ARCHIVE,
    signature: String? = "abc123",
    withPermission: Boolean = true,
    shared: Boolean = false,
    uid: Int = CLIENT_UID,
  ): ArchiveNasProvider {
    val context = object : ContextWrapper(app) {
      override fun getPackageName() = gallery
    }
    val permission = "$gallery.permission.READ_NAS_CONFIGURATION"
    install(gallery, Process.myUid(), "abc123", null)
    install(client, uid, signature, permission.takeIf { withPermission }, shared)
    val target = ArchiveNasProvider { reads++; source }
    target.attachInfo(context, ProviderInfo().apply {
      packageName = gallery
      authority = "$gallery.archive.nas"
      readPermission = permission
      writePermission = permission
      exported = true
    })
    ShadowBinder.setCallingUid(uid)
    shadowOf(target).setCallingPackage(client)
    return target
  }

  private fun endpoint(gallery: String = GALLERY) = Uri.parse("content://$gallery.archive.nas/v1/shares")
  private fun ArchiveNasProvider.read() = query(endpoint(), null, null, null, null)

  @Test fun ilManifestFusoProteggeEntrambeLeDirezioniEScludeIGrant() {
    val permission = "${app.packageName}.permission.READ_NAS_CONFIGURATION"
    val declared = app.packageManager.getPermissionInfo(permission, 0)
    assertThat(declared.protection).isEqualTo(PermissionInfo.PROTECTION_SIGNATURE)
    assertThat(declared.protectionFlags).isEqualTo(0)
    val info = checkNotNull(app.packageManager.resolveContentProvider("${app.packageName}.archive.nas", 0))
    assertThat(info.name).isEqualTo(ArchiveNasProvider::class.java.name)
    assertThat(info.exported).isTrue()
    assertThat(info.readPermission).isEqualTo(permission)
    assertThat(info.writePermission).isEqualTo(permission)
    assertThat(info.grantUriPermissions).isFalse()
    assertThat(info.pathPermissions).isNull()
    assertThat(info.uriPermissionPatterns).isNull()
  }

  @Test fun soloLeQuattroColonneConIndirizzoAttualeUnaRigaPerShare() {
    val target = provider()
    assertThat(reads).isEqualTo(0)
    checkNotNull(target.read()).use { cursor ->
      assertThat(cursor.columnNames.asList()).containsExactlyElementsIn(columns.asList()).inOrder()
      assertThat(cursor.count).isEqualTo(2)
      assertThat(cursor.extras.isEmpty).isTrue()
      for (share in listOf("PrivataTest", "ComuneTest")) {
        assertThat(cursor.moveToNext()).isTrue()
        assertThat(columns.indices.map(cursor::getString)).containsExactly("nas.example", "192.0.2.17", share, "profilo-test").inOrder()
      }
    }
    account.value = original.copy(address = NasAddress("2001:db8::17"))
    store.value = StoreState.Ready(profile.copy(privateShare = "comunetest"))
    checkNotNull(target.query(endpoint(), columns, Bundle.EMPTY, null)).use {
      assertThat(it.count).isEqualTo(1)
      assertThat(it.moveToFirst()).isTrue()
      assertThat(it.isNull(0)).isTrue()
      assertThat(it.getString(1)).isEqualTo("2001:db8::17")
    }
  }

  @Test fun debugAccettaSoloIlClientDebugConLaStessaFirma() {
    val target = provider("$GALLERY.debug", "$ARCHIVE.debug")
    checkNotNull(target.query(endpoint("$GALLERY.debug"), columns, null, null, null)).use { assertThat(it.count).isEqualTo(2) }
    assertThrows(SecurityException::class.java) {
      provider("$GALLERY.debug", ARCHIVE).query(endpoint("$GALLERY.debug"), null, null, null, null)
    }
  }

  @Test fun firmaDaSolaNonBastaEIlChiamanteNonSceglieLaVariante() {
    for (client in listOf("dev.pampa.altro", "$ARCHIVE.debug", "$ARCHIVE.extra")) {
      assertThrows(SecurityException::class.java) { provider(client = client).read() }
    }
    assertThrows(SecurityException::class.java) { provider(gallery = "$GALLERY.bench").read() }
    assertThrows(SecurityException::class.java) { provider(signature = "deadbeef").read() }
    assertThrows(SecurityException::class.java) { provider(signature = null).read() }
    assertThrows(SecurityException::class.java) { provider(withPermission = false).read() }
    assertThrows(SecurityException::class.java) { provider(shared = true).read() }
    assertThrows(SecurityException::class.java) { provider(uid = CLIENT_UID + 100_000).read() }
    assertThat(reads).isEqualTo(0)
  }

  @Test fun unUidAmbiguoOSenzaCorrispondenzaNonLeggeNulla() {
    val target = provider()
    manager.setPackagesForUid(CLIENT_UID, ARCHIVE, "dev.pampa.altro")
    assertThrows(SecurityException::class.java) { target.read() }
    manager.setPackagesForUid(CLIENT_UID, "dev.pampa.altro")
    assertThrows(SecurityException::class.java) { target.read() }
    manager.setPackagesForUid(CLIENT_UID, ARCHIVE)
    shadowOf(target).setCallingPackage("dev.pampa.altro")
    assertThrows(SecurityException::class.java) { target.read() }
    assertThat(reads).isEqualTo(0)
  }

  @Test fun endpointVersionatoEProiezioneChiusaSenzaFiltri() {
    val target = provider()
    for (suffix in listOf("/v2/shares", "/v1/shares/", "/v1/shares?x=1", "/v1/shares#extra", "/v1/%73hares")) {
      val uri = Uri.parse("content://$GALLERY.archive.nas$suffix")
      assertThrows(IllegalArgumentException::class.java) { target.query(uri, null, null, null, null) }
    }
    assertThrows(IllegalArgumentException::class.java) { target.query(endpoint("$GALLERY.debug"), null, null, null, null) }
    for (projection in listOf(arrayOf("password"), arrayOf("address"), columns.reversedArray(), emptyArray())) {
      assertThrows(IllegalArgumentException::class.java) { target.query(endpoint(), projection, null, null, null) }
    }
    assertThrows(IllegalArgumentException::class.java) { target.query(endpoint(), columns, "x", null, null) }
    assertThrows(IllegalArgumentException::class.java) { target.query(endpoint(), columns, null, arrayOf("x"), null) }
    assertThrows(IllegalArgumentException::class.java) { target.query(endpoint(), columns, null, null, "x") }
    assertThrows(IllegalArgumentException::class.java) { target.query(endpoint(), columns, Bundle().apply { putInt("x", 1) }, null) }
    assertThrows(OperationCanceledException::class.java) {
      target.query(endpoint(), columns, null, null, null, CancellationSignal().apply { cancel() })
    }
    assertThat(reads).isEqualTo(0)
  }

  @Test fun nessunaScritturaChiamataOBatch() {
    val target = provider()
    val uri = endpoint()
    assertThrows(UnsupportedOperationException::class.java) { target.insert(uri, ContentValues()) }
    assertThrows(UnsupportedOperationException::class.java) { target.update(uri, ContentValues(), null, null) }
    assertThrows(UnsupportedOperationException::class.java) { target.delete(uri, null, null) }
    assertThrows(UnsupportedOperationException::class.java) { target.bulkInsert(uri, emptyArray()) }
    assertThrows(UnsupportedOperationException::class.java) { target.applyBatch(arrayListOf()) }
    assertThrows(UnsupportedOperationException::class.java) { target.call("read", null, null) }
    assertThat(target.getType(uri)).isNull()
    assertThat(reads).isEqualTo(0)
  }

  @Test fun nessunDatoSeBloccataNonProntaFermataORevocataAncheDuranteLaLettura() {
    val target = provider()
    for (state in EntryDecision.entries - EntryDecision.ALLOWED) {
      decision = state
      assertThat(target.read()).isNull()
    }
    var checks = 0
    source = ArchiveNasSource(EntryGate { if (++checks == 1) EntryDecision.ALLOWED else EntryDecision.NEEDS_UNLOCK }, account, store)
    assertThat(target.read()).isNull()
    decision = EntryDecision.ALLOWED
    source = ArchiveNasSource(EntryGate { decision }, account, store)
    source.close()
    assertThat(target.read()).isNull()
  }

  @Test fun nonMescolaDatiDiProfiliDiversiONonDisponibili() {
    val target = provider()
    for (state in listOf(StoreState.Loading, StoreState.Unavailable)) {
      store.value = state
      assertThat(target.read()).isNull()
    }
    for (changed in listOf(profile.copy(finished = false), profile.copy(nasUser = "altro"), profile.copy(nas = null))) {
      store.value = StoreState.Ready(changed)
      assertThat(target.read()).isNull()
    }
    store.value = StoreState.Ready(profile)
    account.value = original.copy(pinnedGuid = "altro-id")
    assertThat(target.read()).isNull()
    account.value = original.copy(address = NasAddress("192.0.2.32", port = 1445))
    checkNotNull(target.read()).use { assertThat(it.count).isEqualTo(0) }
    account.value = original
    store.value = StoreState.Ready(profile.copy(commonShare = null, privateShare = null))
    checkNotNull(target.read()).use { assertThat(it.count).isEqualTo(0) }
    store.value = StoreState.Ready(profile.copy(privateShare = "cartella/sotto"))
    assertThat(target.read()).isNull()
  }

  @Test fun ilProfiloConfiguratoSenzaAccountDisponibileRichiedeUnNuovoTentativo() {
    val target = provider()
    account.value = null
    assertThat(target.read()).isNull()
    account.value = original
    checkNotNull(target.read()).use { assertThat(it.count).isEqualTo(2) }
  }

  @Test fun shareUnicodeEquivalentiLascianoSoloLaPrivata() {
    val target = provider()
    store.value = StoreState.Ready(profile.copy(privateShare = "FotoΣTest", commonShare = "fotoςtest"))
    checkNotNull(target.read()).use {
      assertThat(it.count).isEqualTo(1)
      assertThat(it.moveToFirst()).isTrue()
      assertThat(it.getString(2)).isEqualTo("FotoΣTest")
    }
  }

  @Test fun aFreddoAspettaIlCancelloSoloFuoriDalThreadPrincipale() {
    decision = EntryDecision.LOADING
    val cold = ArchiveNasSource(object : EntryGate {
      override fun decide() = decision
      override suspend fun decideAfterLoading(timeoutMs: Long): EntryDecision {
        assertThat(timeoutMs).isIn(1L..2_000L)
        decision = EntryDecision.ALLOWED
        return decision
      }
    }, account, store)
    assertThat(cold.query(null)).isNull()
    assertThat(decision).isEqualTo(EntryDecision.LOADING)
    runBlocking(Dispatchers.IO) {
      checkNotNull(cold.query(null)).use { assertThat(it.count).isEqualTo(2) }
    }
  }

  @Test fun ilCambioDiProfiloDuranteLaQueryInvalidaAncheLeRigheGiaPronte() {
    val target = provider()
    var checks = 0
    source = ArchiveNasSource(EntryGate {
      if (++checks == 2) store.value = StoreState.Ready(profile.copy(commonShare = "AltraTest"))
      EntryDecision.ALLOWED
    }, account, store)
    assertThat(target.read()).isNull()
    assertThat(checks).isEqualTo(2)
    checkNotNull(target.read()).use {
      assertThat(it.moveToLast()).isTrue()
      assertThat(it.getString(2)).isEqualTo("AltraTest")
    }
  }

  @Test fun unaShareAssenteNonNascondeQuellaDisponibile() {
    val target = provider()
    store.value = StoreState.Ready(profile.copy(privateShare = null))
    checkNotNull(target.read()).use {
      assertThat(it.count).isEqualTo(1)
      assertThat(it.moveToFirst()).isTrue()
      assertThat(it.getString(2)).isEqualTo("ComuneTest")
    }
    account.value = original.copy(address = NasAddress("192.0.2.17", "dato@non-valido"))
    checkNotNull(target.read()).use {
      assertThat(it.moveToFirst()).isTrue()
      assertThat(it.isNull(0)).isTrue()
    }
  }

  private companion object {
    const val GALLERY = "dev.pampa.mycloudgallery"
    const val ARCHIVE = "dev.pampa.archive"
    const val CLIENT_UID = 12345
  }
}
