package dev.pampa.mycloudgallery.feature.integrations.provider

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.media.FluidFakeMediaSource
import dev.antigravity.fluidengine.media.FluidMediaAccess
import dev.antigravity.fluidengine.media.FluidMediaItem
import dev.antigravity.fluidengine.media.FluidMediaKind
import dev.antigravity.fluidengine.media.FluidMediaQuery
import dev.antigravity.fluidengine.media.FluidMediaSourceContract
import dev.antigravity.fluidengine.media.FluidMediaSources
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBinder
import org.robolectric.util.ReflectionHelpers

/**
 * Fase 3 (F12, D-R35-3): test di contratto e sicurezza per `GalleryMediaSourceProvider`:
 * - fail-closed prima di `MediaSourcePorts.install` e subito dopo `reset()`;
 * - verifica same-signature (`isCallerAllowed`): app con firma diversa respinta con `SecurityException` sia su `call()`
 *   sia su `openTypedAssetFile()`, app con la stessa firma ammessa;
 * - round-trip completo tramite `FluidMediaSources.connect` (`FluidRemoteMediaSource`) su `ContentResolver` reale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class GalleryMediaSourceProviderTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private lateinit var authority: String
  private lateinit var provider: GalleryMediaSourceProvider

  @Before
  fun setUp() {
    MediaSourcePorts.reset()
    authority = FluidMediaAuthority.of(context)
    val info = ProviderInfo().apply {
      this.authority = this@GalleryMediaSourceProviderTest.authority
      packageName = context.packageName
      exported = true
    }
    provider = Robolectric.buildContentProvider(GalleryMediaSourceProvider::class.java).create(info).get()
  }

  @After
  fun tearDown() {
    MediaSourcePorts.reset()
  }

  @Test
  fun senzaPortaInstallataFallisceChiusoSuTuttiIMetodiEMiniature() = runBlocking<Unit> {
    val remote = checkNotNull(FluidMediaSources.connect(context, authority))
    assertThat(remote.access).isEqualTo(FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY))
    assertThat(remote.albums()).isEmpty()
    assertThat(remote.page(FluidMediaQuery(), cursor = null, limit = 20).items).isEmpty()
    val thumbUri = FluidMediaSourceContract.thumbnailUri(authority, FluidMediaItem(remote.id, "any-id", FluidMediaKind.Photo))
    assertThrows(FileNotFoundException::class.java) {
      provider.openTypedAssetFile(thumbUri, "image/jpeg", null, null)
    }
  }

  @Test
  fun appConFirmaDiversaRespintaConSecurityExceptionSuCallEMiniature_stessaFirmaAmmessa() {
    MediaSourcePorts.install(FluidFakeMediaSource.sample(count = 5))
    val pm = shadowOf(context.packageManager)
    val ownSig = Signature("0102030405060708")
    val foreignSig = Signature("deadbeefcafebabe")
    val pampaMailUid = 10201
    val evilUid = 10202
    @Suppress("DEPRECATION")
    pm.installPackage(
      PackageInfo().apply {
        packageName = context.packageName
        applicationInfo = ApplicationInfo().apply { packageName = context.packageName; uid = android.os.Process.myUid() }
        signatures = arrayOf(ownSig)
      },
    )
    @Suppress("DEPRECATION")
    pm.installPackage(
      PackageInfo().apply {
        packageName = "dev.pampa.mail"
        applicationInfo = ApplicationInfo().apply { packageName = "dev.pampa.mail"; uid = pampaMailUid }
        signatures = arrayOf(ownSig)
      },
    )
    @Suppress("DEPRECATION")
    pm.installPackage(
      PackageInfo().apply {
        packageName = "com.evil.scraper"
        applicationInfo = ApplicationInfo().apply { packageName = "com.evil.scraper"; uid = evilUid }
        signatures = arrayOf(foreignSig)
      },
    )

    // 1) App esterna con firma diversa -> SecurityException su call() e su openTypedAssetFile().
    withCallingPackage(provider, "com.evil.scraper", evilUid) {
      assertThrows(SecurityException::class.java) {
        provider.call(FluidMediaSourceContract.METHOD_INFO, null, null)
      }
      assertThrows(SecurityException::class.java) {
        provider.call(FluidMediaSourceContract.METHOD_PAGE, null, Bundle())
      }
      assertThrows(SecurityException::class.java) {
        provider.call(FluidMediaSourceContract.METHOD_DELIVER, null, Bundle())
      }
      val thumbUri = FluidMediaSourceContract.thumbnailUri(authority, FluidMediaItem("mycloud", "1", FluidMediaKind.Photo))
      assertThrows(SecurityException::class.java) {
        provider.openTypedAssetFile(thumbUri, "image/jpeg", null, null)
      }
    }

    // 2) App Pampa firmata con la stessa chiave -> ammessa.
    withCallingPackage(provider, "dev.pampa.mail", pampaMailUid) {
      val info = provider.call(FluidMediaSourceContract.METHOD_INFO, null, null)
      assertThat(info).isNotNull()
      assertThat(info!!.getString("access")).isEqualTo("full")
    }
  }

  @Test
  fun delegaDinamicaRifletteInstallEResetAncheDopoPrimaChiamata() = runBlocking<Unit> {
    // Prima chiamata prima di install() -> inizializza il `by lazy source` interno di FluidMediaSourceProvider.
    val remoteBefore = checkNotNull(FluidMediaSources.connect(context, authority))
    assertThat(remoteBefore.access).isEqualTo(FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY))

    // Installa una sorgente vera: deve diventare subito attiva senza ricreare il provider.
    MediaSourcePorts.install(FluidFakeMediaSource.sample(count = 6))
    val remoteInstalled = checkNotNull(FluidMediaSources.connect(context, authority))
    assertThat(remoteInstalled.access).isEqualTo(FluidMediaAccess.Full)
    val page = remoteInstalled.page(FluidMediaQuery(), cursor = null, limit = 10)
    assertThat(page.items).hasSize(6)

    // Reset (`revokeAll`): torna immediatamente chiuso.
    MediaSourcePorts.reset()
    val remoteAfterReset = checkNotNull(FluidMediaSources.connect(context, authority))
    assertThat(remoteAfterReset.access).isEqualTo(FluidMediaAccess.Unavailable(FluidMediaSourceContract.UNAVAILABLE_NOT_READY))
    assertThat(remoteAfterReset.page(FluidMediaQuery(), cursor = null, limit = 10).items).isEmpty()
  }

  private fun withCallingPackage(target: GalleryMediaSourceProvider, pkg: String, uid: Int, block: () -> Unit) {
    val prevUid = android.os.Binder.getCallingUid()
    ShadowBinder.setCallingUid(uid)
    val previous = ReflectionHelpers.callInstanceMethod<android.content.AttributionSource?>(
      target,
      "setCallingAttributionSource",
      ReflectionHelpers.ClassParameter.from(
        android.content.AttributionSource::class.java,
        android.content.AttributionSource.Builder(uid).setPackageName(pkg).build(),
      ),
    )
    try {
      block()
    } finally {
      ReflectionHelpers.callInstanceMethod<android.content.AttributionSource?>(
        target,
        "setCallingAttributionSource",
        ReflectionHelpers.ClassParameter.from(android.content.AttributionSource::class.java, previous),
      )
      ShadowBinder.setCallingUid(prevUid)
    }
  }
}
