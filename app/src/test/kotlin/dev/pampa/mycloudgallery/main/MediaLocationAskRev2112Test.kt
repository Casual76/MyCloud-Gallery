package dev.pampa.mycloudgallery.main

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Revisione del 21/12, punto 4: a chi ha gia' dato foto e video la posizione si chiede da sola, una volta, e mai piu' se la persona rifiuta. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MediaLocationAskRev2112Test {

  private val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  private val app: Application get() = ApplicationProvider.getApplicationContext()
  private val launched = ArrayList<List<String>>()
  private val location = Manifest.permission.ACCESS_MEDIA_LOCATION

  @Before
  fun clean() {
    app.getSharedPreferences("permission_asks", Context.MODE_PRIVATE).edit().clear().commit()
    shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, location)
  }

  private fun show() {
    compose.setContent { MediaLocationAskEffect(PermissionAsks(app)) { launched += it.toList() } }
    settle()
  }

  /** Il file dei ricordi si apre su un thread di lavoro: si aspetta che la richiesta sia partita, o che non parta. */
  private fun settle() {
    repeat(5) {
      compose.waitForIdle()
      Thread.sleep(30)
    }
  }

  private fun backAndForth() {
    compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
    settle()
    compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    settle()
  }

  @Test
  fun conLeFotoESenzaLaPosizioneSiChiedeUnaVoltaSola() {
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    show()
    assertThat(launched).containsExactly(listOf(location))
    // La persona rifiuta (il permesso manca ancora): ne' un ritorno in primo piano ne' un processo nuovo la richiedono.
    backAndForth()
    assertThat(launched).hasSize(1)
    assertThat(PermissionAsks(app).asked(location)).isTrue()
  }

  @Test
  fun chiHaGiaRifiutatoNonLaRivede() {
    PermissionAsks(app).markAsked(listOf(location))
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    show()
    assertThat(launched).isEmpty()
  }

  @Test
  fun senzaLeFotoOConLeSoleSceltePerOraNonSiChiedeNiente() {
    show()
    assertThat(launched).isEmpty()
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    backAndForth()
    assertThat(launched).isEmpty()
    // Con l'accesso completo dato dalle Impostazioni, al ritorno nell'app.
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    backAndForth()
    assertThat(launched).containsExactly(listOf(location))
  }

  @Test
  fun conLaPosizioneGiaConcessaNonSiChiede() {
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, location)
    show()
    assertThat(launched).isEmpty()
  }
}
