package dev.pampa.mycloudgallery.feature.onboarding.steps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import dev.antigravity.fluidengine.ui.fluid.FluidSectionFootnote
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.pampa.mycloudgallery.core.designsystem.a11y.GallerySectionHeader
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconFamily
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTile
import dev.pampa.mycloudgallery.core.designsystem.icon.GalleryIconTileDefaults
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustration
import dev.pampa.mycloudgallery.core.designsystem.state.GalleryIllustrationTone
import dev.pampa.mycloudgallery.core.family.contract.OnboardingPath
import dev.pampa.mycloudgallery.core.family.contract.OnboardingProblem
import dev.pampa.mycloudgallery.core.family.contract.OnboardingStep
import dev.pampa.mycloudgallery.feature.onboarding.R
import dev.pampa.mycloudgallery.feature.onboarding.ui.NoticeCard
import dev.pampa.mycloudgallery.feature.onboarding.ui.NoticeTone
import dev.pampa.mycloudgallery.feature.onboarding.ui.OnboardingDimens
import dev.pampa.mycloudgallery.feature.onboarding.ui.ProblemAction
import dev.pampa.mycloudgallery.feature.onboarding.ui.ProblemPanel
import dev.pampa.mycloudgallery.feature.onboarding.ui.StepChrome
import dev.pampa.mycloudgallery.feature.onboarding.ui.StepScaffold
import dev.pampa.mycloudgallery.feature.onboarding.ui.stepAmbient
import dev.antigravity.fluidengine.ui.fluid.icons.CloudOff
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.Edit
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.Key
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.QrCodeScanner
import dev.antigravity.fluidengine.ui.fluid.icons.VisibilityOff
import dev.pampa.mycloudgallery.core.designsystem.icons.AdminPanelSettings
import dev.pampa.mycloudgallery.core.designsystem.icons.TabletAndroid

/**
 * Passo 1: benvenuto e privacy, e la scelta del percorso (§2.1).
 *
 * Niente barra dei tasti: la scelta e' la pagina. Il percorso piu' comune (creare la famiglia) apre il
 * gruppo, gli altri sono raggruppati per quello che l'utente sta cercando di fare (entrare, recuperare).
 * Con un profilo secondario del tablet (E-P19) una scheda spiega che ogni profilo e' un dispositivo a se'.
 */
@Composable
internal fun WelcomeScreen(
  chrome: StepChrome,
  isSystemUser: Boolean,
  busy: Boolean,
  problem: OnboardingProblem?,
  onChoose: (OnboardingPath) -> Unit,
  onProblemAction: (ProblemAction) -> Unit,
  modifier: Modifier = Modifier,
) {
  fun choose(path: OnboardingPath): (() -> Unit)? = if (busy) null else ({ onChoose(path) })
  StepScaffold(
    title = stringResource(R.string.welcome_title),
    subtitle = stringResource(R.string.welcome_subtitle),
    chrome = chrome,
    ambient = stepAmbient(OnboardingStep.WELCOME),
    modifier = modifier,
  ) {
    item(key = "hero") {
      Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = OnboardingDimens.CardGap),
        contentAlignment = Alignment.Center,
      ) {
        GalleryIllustration(icon = FluidIcons.PhotoLibrary, tone = GalleryIllustrationTone.Brand)
      }
    }
    // I4 (fase I, «l'app parla troppo»): le tre promesse sono tre segni con due parole sotto, in fila; la frase intera la dice TalkBack.
    item(key = "promises") {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Promise(FluidIcons.VisibilityOff, GalleryIconFamily.Security, R.string.welcome_promise_telemetry, R.string.welcome_promise_telemetry_detail, Modifier.weight(1f))
        Promise(FluidIcons.CloudOff, GalleryIconFamily.Network, R.string.welcome_promise_cloud, R.string.welcome_promise_cloud_detail, Modifier.weight(1f))
        Promise(FluidIcons.Dns, GalleryIconFamily.Backup, R.string.welcome_promise_home, R.string.welcome_promise_home_detail, Modifier.weight(1f))
      }
    }
    if (!isSystemUser) {
      item(key = "profile") {
        NoticeCard(
          tone = NoticeTone.Info,
          icon = FluidIcons.TabletAndroid,
          title = stringResource(R.string.welcome_profile_title),
          bodyBehindInfo = true,
          body = stringResource(R.string.welcome_profile_detail),
        )
      }
    }
    if (problem != null) {
      item(key = "problem") { ProblemPanel(problem = problem, onAction = onProblemAction) }
    }
    item(key = "header-start") { GallerySectionHeader(title = stringResource(R.string.welcome_section_start)) }
    item(key = "found") {
      FluidListGroup {
        PathRow(FluidIcons.Group, GalleryIconFamily.People, R.string.welcome_path_found, R.string.welcome_path_found_detail, choose(OnboardingPath.FOUND_FAMILY))
      }
    }
    item(key = "header-join") { GallerySectionHeader(title = stringResource(R.string.welcome_section_join)) }
    item(key = "join") {
      FluidListGroup {
        PathRow(FluidIcons.QrCodeScanner, GalleryIconFamily.People, R.string.welcome_path_join_qr, R.string.welcome_path_join_qr_detail, choose(OnboardingPath.JOIN_QR))
        FluidListDivider()
        PathRow(FluidIcons.Edit, GalleryIconFamily.People, R.string.welcome_path_join_manual, R.string.welcome_path_join_manual_detail, choose(OnboardingPath.JOIN_MANUAL))
      }
    }
    item(key = "header-admin") { GallerySectionHeader(title = stringResource(R.string.welcome_section_admin)) }
    item(key = "admin") {
      FluidListGroup {
        PathRow(FluidIcons.Key, GalleryIconFamily.Security, R.string.welcome_path_recover, R.string.welcome_path_recover_detail, choose(OnboardingPath.RECOVER_ADMIN))
        FluidListDivider()
        PathRow(FluidIcons.AdminPanelSettings, GalleryIconFamily.Security, R.string.welcome_path_second_admin, R.string.welcome_path_second_admin_detail, choose(OnboardingPath.SECOND_ADMIN))
      }
    }
    item(key = "footnote") { FluidSectionFootnote(text = stringResource(R.string.welcome_footnote)) }
  }
}

/** Una promessa: la piastrella colorata e due parole sotto. TalkBack dice anche la frase che spiega. */
@Composable
private fun Promise(icon: ImageVector, family: GalleryIconFamily, title: Int, detail: Int, modifier: Modifier = Modifier) {
  val spoken = stringResource(title) + ". " + stringResource(detail)
  Column(
    modifier = modifier.padding(horizontal = PromiseGap).clearAndSetSemantics { contentDescription = spoken },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(PromiseGap),
  ) {
    GalleryIconTile(icon = icon, family = family, size = GalleryIconTileDefaults.Medium)
    Text(
      text = stringResource(title),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
  }
}

/** Un percorso: la piastrella colorata e il titolo. La frase che lo spiega la dice TalkBack dopo il titolo. */
@Composable
private fun PathRow(icon: ImageVector, family: GalleryIconFamily, title: Int, detail: Int, onClick: (() -> Unit)?) {
  val spoken = stringResource(detail)
  FluidListRow(
    title = stringResource(title),
    subtitle = "",
    leading = { GalleryIconTile(icon = icon, family = family) },
    leadingTile = false,
    onClick = onClick,
    modifier = Modifier.semantics { stateDescription = spoken },
  )
}

private val PromiseGap = OnboardingDimens.DockGap
