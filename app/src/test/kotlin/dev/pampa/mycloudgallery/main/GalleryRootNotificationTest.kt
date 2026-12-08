package dev.pampa.mycloudgallery.main

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivity
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHostState
import dev.antigravity.fluidengine.ui.fluid.activity.LocalFluidActivityHostState
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fluid Engine 4.0 R35 (`F8.106` / `F8.120` / `F8.131`): [GalleryRoot] fornisce [LocalFluidNotificationHostState]
 * e monta `FluidNotificationHost` alla radice cosi' ogni modulo puo' pubblicare notifiche in-app senza duplicare
 * l'host ne' aggiungere un layer fuori schermo del fondale a riposo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "it-w412dp-h915dp-xhdpi")
class GalleryRootNotificationTest {

  private val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule
  val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivity()).around(compose)

  private class RegisterComponentActivity : TestWatcher() {
    override fun starting(description: Description) {
      val app = ApplicationProvider.getApplicationContext<Application>()
      val info = ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = app.packageName
        flags = flags or ActivityInfo.FLAG_HARDWARE_ACCELERATED
      }
      shadowOf(app.packageManager).addOrUpdateActivity(info)
    }
  }

  @Test
  fun galleryRootFornisceLHostDelleNotificheEMostraGliAvvisiPubblicati() {
    var provided: FluidNotificationHostState? = null
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          val host = LocalFluidNotificationHostState.current
          provided = host
          LaunchedEffect(host) {
            host?.show(
              FluidNotification(
                id = "test-notif-1",
                title = "Backup pronto",
                message = "Le nuove foto sono al sicuro",
              ),
            )
          }
        }
      }
    }
    compose.waitUntil(5_000L) {
      compose.onAllNodesWithText("Le nuove foto sono al sicuro").fetchSemanticsNodes().isNotEmpty()
    }
    assertThat(provided).isNotNull()
    compose.onNodeWithText("Backup pronto").assertExists()
    compose.onNodeWithText("Le nuove foto sono al sicuro").assertExists()
  }

  @Test
  fun galleryRootFornisceLHostDelleAttivitaERegistraLeAttivitaPubblicate() {
    var hostState: FluidActivityHostState? = null
    compose.setContent {
      MyCloudGalleryTheme {
        GalleryRoot {
          val activities = LocalFluidActivityHostState.current
          hostState = activities
          LaunchedEffect(activities) {
            activities?.publish(
              FluidActivity.transfer(
                id = "test-transfer-1",
                progress = { 0.5f },
                title = "Backup sul NAS",
                upload = true,
              ),
            )
          }
        }
      }
    }
    compose.waitForIdle()
    assertThat(hostState).isNotNull()
    assertThat(hostState?.current?.id).isEqualTo("test-transfer-1")
    assertThat(hostState?.current?.title).isEqualTo("Backup sul NAS")
  }
}
