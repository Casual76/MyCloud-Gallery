package dev.pampa.mycloudgallery.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.antigravity.fluidengine.account.AccountState
import dev.pampa.mycloudgallery.core.backup.contract.BackupKind
import dev.pampa.mycloudgallery.core.backup.contract.BackupStatus
import dev.pampa.mycloudgallery.core.backup.contract.BackupTrigger
import dev.pampa.mycloudgallery.core.backup.contract.WaitReason
import dev.pampa.mycloudgallery.core.designsystem.theme.MyCloudGalleryTheme
import dev.pampa.mycloudgallery.core.family.contract.TrustStatus
import dev.pampa.mycloudgallery.feature.settings.map.MapEntrySummary
import dev.pampa.mycloudgallery.feature.settings.memories.MemoriesEntrySummary
import dev.pampa.mycloudgallery.feature.settings.people.PeopleEntrySummary
import dev.pampa.mycloudgallery.feature.settings.search.SearchEntrySummary
import dev.pampa.mycloudgallery.feature.settings.update.UpdateEntrySummary
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetContent
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetEntrySummary
import dev.pampa.mycloudgallery.feature.settings.widget.WidgetRefresh
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Wave A4: lo stato del backup ticchetta a 1 Hz. Letto alla radice di `SettingsRoute` ricomponeva ogni secondo tutta la pagina; ora ogni valore
 * che cambia da solo si legge nella riga che lo mostra. La prova conta le letture: un tick rilegge lo stato del backup e NESSUN altro valore
 * (se la pagina o il gruppo si ricomponessero, si rileggerebbero anche gli altri).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w412dp-h1800dp-xhdpi")
class SettingsLiveRowsTest {

  @get:Rule
  val rule = createAndroidComposeRule<ComponentActivity>()

  private val state = SettingsUiState(TrustStatus.Approved(admin = false), deviceCount = 3, pendingRequests = 0, pendingSteps = emptyList())

  /** Un [SettingsLive] che conta quante volte la pagina legge ciascun valore. Solo lo stato del backup cambia. */
  private class CountingLive(initial: BackupStatus) : SettingsLive {
    val backup = mutableStateOf(initial)
    val reads = linkedMapOf<String, Int>()

    private fun <T> read(name: String, value: T): T {
      reads[name] = (reads[name] ?: 0) + 1
      return value
    }

    override val backupStatus: BackupStatus? get() = read("backup", backup.value)
    override val removeLocation: Boolean get() = read("sharing", false)
    override val motionAnimation: Boolean? get() = read("motion", true)
    override val searchSummary: SearchEntrySummary? get() = read("search", null)
    override val peopleSummary: PeopleEntrySummary? get() = read("people", null)
    override val memoriesSummary: MemoriesEntrySummary? get() = read("memories", null)
    override val mapSummary: MapEntrySummary? get() = read("map", null)
    override val widgetSummary: WidgetEntrySummary get() = read("widget", WidgetEntrySummary(WidgetContent.DEFAULT, WidgetRefresh.DEFAULT))
    override val appIcon: AppIconEntry? get() = read("appIcon", null)
    override val updateSummary: UpdateEntrySummary? get() = read("update", null)
    override val pampaAccount: AccountState? get() = read("pampa", null)
  }

  @Test
  fun unTickDelBackupRileggeSoloLoStatoDelBackup() {
    val live = CountingLive(BackupStatus.Waiting(312, 1_400_000_000, WaitReason.CHARGING))
    val links = SettingsLinks(
      openBackup = {},
      openSearch = {},
      openPeople = {},
      openMemories = {},
      openWidget = {},
      openMap = {},
      openSharing = {},
      openUpdates = {},
    )
    rule.setContent {
      MyCloudGalleryTheme {
        SettingsContent(
          state = state,
          onBack = {},
          openDiagnostics = {},
          resumeStep = {},
          developerSection = null,
          links = links,
          live = live,
          onMotionAnimation = {},
          onPampaAccount = {},
        )
      }
    }
    rule.waitForIdle()
    val before = live.reads.toMap()
    assertThat(before["backup"]).isAtLeast(1)
    // Le voci in cima (Foto) sono composte: la prova non e' vuota.
    assertThat(before["motion"]).isAtLeast(1)

    val ticks = listOf(
      BackupStatus.Running(BackupKind.PHOTOS, 1_240, 6_658, 2_100_000_000, 48_000_000_000, 4_800_000, BackupTrigger.FIRST_BACKUP),
      BackupStatus.Running(BackupKind.PHOTOS, 1_241, 6_658, 2_100_000_000, 48_000_000_000, 4_800_000, BackupTrigger.FIRST_BACKUP),
      BackupStatus.Running(BackupKind.PHOTOS, 1_242, 6_658, 2_100_000_000, 48_000_000_000, 4_800_000, BackupTrigger.FIRST_BACKUP),
    )
    for (tick in ticks) {
      rule.runOnIdle { live.backup.value = tick }
      rule.waitForIdle()
    }

    val after = live.reads.toMap()
    assertThat(after.getValue("backup")).isAtLeast(before.getValue("backup") + ticks.size)
    for (name in after.keys - "backup") {
      assertWithMessage("il valore «$name» e' stato riletto da un tick del backup").that(after[name]).isEqualTo(before[name])
    }
  }
}
