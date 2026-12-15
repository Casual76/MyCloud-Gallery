package dev.pampa.mycloudgallery.feature.diagnostics.ui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.antigravity.fluidengine.ui.fluid.fluidGlassGroupsIndexed
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidStatusBadge
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagAction
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagItem
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSection
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagSeverity
import dev.pampa.mycloudgallery.core.common.diagnostics.DiagText
import dev.pampa.mycloudgallery.core.common.diagnostics.ExportValue
import dev.pampa.mycloudgallery.feature.diagnostics.R
import dev.pampa.mycloudgallery.feature.diagnostics.actions.DiagnosticsActions
import dev.pampa.mycloudgallery.feature.diagnostics.catalog.DiagCatalog
import dev.pampa.mycloudgallery.feature.diagnostics.catalog.DiagCodes
import dev.pampa.mycloudgallery.feature.diagnostics.contributors.RecentEventsContributor
import dev.antigravity.fluidengine.ui.fluid.icons.AutoAwesome
import dev.antigravity.fluidengine.ui.fluid.icons.CheckCircle
import dev.antigravity.fluidengine.ui.fluid.icons.Dns
import dev.antigravity.fluidengine.ui.fluid.icons.Error
import dev.antigravity.fluidengine.ui.fluid.icons.Face
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Group
import dev.antigravity.fluidengine.ui.fluid.icons.History
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.Map
import dev.antigravity.fluidengine.ui.fluid.icons.OpenInNew
import dev.antigravity.fluidengine.ui.fluid.icons.PhoneAndroid
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoAlbum
import dev.antigravity.fluidengine.ui.fluid.icons.PhotoLibrary
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidengine.ui.fluid.icons.Search
import dev.antigravity.fluidengine.ui.fluid.icons.Warning
import dev.antigravity.fluidengine.ui.fluid.icons.Widgets
import dev.antigravity.fluidengine.ui.fluid.icons.Wifi
import dev.pampa.mycloudgallery.core.designsystem.icons.Backup
import dev.pampa.mycloudgallery.core.designsystem.icons.DataUsage
import dev.pampa.mycloudgallery.core.designsystem.icons.NetworkCheck
import dev.pampa.mycloudgallery.core.designsystem.icons.NewReleases
import dev.pampa.mycloudgallery.core.designsystem.icons.VerifiedUser

/** La chiave con cui una fase del test porta il suo tempo (`ConnectionTestRunner.toItems`). */
internal const val ELAPSED_KEY = "elapsed"

/**
 * Quali azioni si possono proporre in questa schermata: quelle che il modulo esegue da solo, piu' quelle che `:app`
 * ha dichiarato di eseguire. «Apri WireGuard» solo se WireGuard c'e': un tasto che non fa niente e' peggio di
 * nessun tasto.
 */
class DiagActionPolicy(
  private val appActions: Set<DiagAction> = emptySet(),
  private val wireGuardAvailable: Boolean = false,
) {
  fun canShow(action: DiagAction): Boolean =
    DiagnosticsActions.isAvailable(action, appActions) && (action != DiagAction.OPEN_WIREGUARD || wireGuardAvailable)
}

internal fun DiagSeverity.tone(): FluidTone = when (this) {
  DiagSeverity.OK -> FluidTone.Success
  DiagSeverity.INFO -> FluidTone.Info
  DiagSeverity.WARNING -> FluidTone.Warning
  DiagSeverity.ERROR -> FluidTone.Danger
}

internal fun DiagSeverity.icon(): ImageVector = when (this) {
  DiagSeverity.OK -> FluidIcons.Filled.CheckCircle
  DiagSeverity.INFO -> FluidIcons.Info
  DiagSeverity.WARNING -> FluidIcons.Warning
  DiagSeverity.ERROR -> FluidIcons.Error
}

internal fun DiagSection.icon(): ImageVector = when (this) {
  DiagSection.NETWORK_AND_NAS -> FluidIcons.Wifi
  DiagSection.CONNECTION_TEST -> FluidIcons.NetworkCheck
  DiagSection.ACTIVITIES -> FluidIcons.Schedule
  DiagSection.RECENT_EVENTS -> FluidIcons.History
  DiagSection.PHONE_LIBRARY -> FluidIcons.PhotoLibrary
  DiagSection.NAS_LIBRARY -> FluidIcons.Dns
  DiagSection.BACKUP -> FluidIcons.Backup
  DiagSection.SEARCH -> FluidIcons.Search
  DiagSection.ALBUMS -> FluidIcons.PhotoAlbum
  DiagSection.PEOPLE -> FluidIcons.Face
  DiagSection.MEMORIES -> FluidIcons.AutoAwesome
  DiagSection.MAP -> FluidIcons.Map
  DiagSection.WIDGET -> FluidIcons.Widgets
  DiagSection.RELEASE -> FluidIcons.NewReleases
  DiagSection.STORAGE -> FluidIcons.Dns
  DiagSection.MONTHLY_TRAFFIC -> FluidIcons.DataUsage
  DiagSection.ANDROID_WARNINGS -> FluidIcons.PhoneAndroid
  DiagSection.TRUST -> FluidIcons.VerifiedUser
  DiagSection.PROFILES -> FluidIcons.Group
}

internal fun DiagSection.titleRes(): Int = when (this) {
  DiagSection.NETWORK_AND_NAS -> R.string.diagnostics_section_network
  DiagSection.CONNECTION_TEST -> R.string.diagnostics_section_connection_test
  DiagSection.ACTIVITIES -> R.string.diagnostics_section_activities
  DiagSection.RECENT_EVENTS -> R.string.diagnostics_section_recent
  DiagSection.PHONE_LIBRARY -> R.string.diagnostics_section_phone_library
  DiagSection.NAS_LIBRARY -> R.string.diagnostics_section_nas_library
  DiagSection.BACKUP -> R.string.diagnostics_section_backup
  DiagSection.SEARCH -> R.string.diagnostics_section_search
  DiagSection.ALBUMS -> R.string.diagnostics_section_albums
  DiagSection.PEOPLE -> R.string.diagnostics_section_people
  DiagSection.MEMORIES -> R.string.diagnostics_section_memories
  DiagSection.MAP -> R.string.diagnostics_section_map
  DiagSection.WIDGET -> R.string.diagnostics_section_widget
  DiagSection.RELEASE -> R.string.diagnostics_section_release
  DiagSection.STORAGE -> R.string.diagnostics_section_storage
  DiagSection.MONTHLY_TRAFFIC -> R.string.diagnostics_section_traffic
  DiagSection.ANDROID_WARNINGS -> R.string.diagnostics_section_android
  DiagSection.TRUST -> R.string.diagnostics_section_trust
  DiagSection.PROFILES -> R.string.diagnostics_section_profiles
}

internal fun DiagSection.hintRes(): Int = when (this) {
  DiagSection.NETWORK_AND_NAS -> R.string.diagnostics_hint_network
  DiagSection.CONNECTION_TEST -> R.string.diagnostics_hint_connection_test
  DiagSection.ACTIVITIES -> R.string.diagnostics_hint_activities
  DiagSection.RECENT_EVENTS -> R.string.diagnostics_hint_recent
  DiagSection.PHONE_LIBRARY -> R.string.diagnostics_hint_phone_library
  DiagSection.NAS_LIBRARY -> R.string.diagnostics_hint_nas_library
  DiagSection.BACKUP -> R.string.diagnostics_hint_backup
  DiagSection.SEARCH -> R.string.diagnostics_hint_search
  DiagSection.ALBUMS -> R.string.diagnostics_hint_albums
  DiagSection.PEOPLE -> R.string.diagnostics_hint_people
  DiagSection.MEMORIES -> R.string.diagnostics_hint_memories
  DiagSection.MAP -> R.string.diagnostics_hint_map
  DiagSection.WIDGET -> R.string.diagnostics_hint_widget
  DiagSection.RELEASE -> R.string.diagnostics_hint_release
  DiagSection.STORAGE -> R.string.diagnostics_hint_storage
  DiagSection.MONTHLY_TRAFFIC -> R.string.diagnostics_hint_traffic
  DiagSection.ANDROID_WARNINGS -> R.string.diagnostics_hint_android
  DiagSection.TRUST -> R.string.diagnostics_hint_trust
  DiagSection.PROFILES -> R.string.diagnostics_hint_profiles
}

@Composable
internal fun severityLabel(severity: DiagSeverity): String = stringResource(
  when (severity) {
    DiagSeverity.OK -> R.string.diagnostics_severity_ok
    DiagSeverity.INFO -> R.string.diagnostics_severity_info
    DiagSeverity.WARNING -> R.string.diagnostics_severity_warning
    DiagSeverity.ERROR -> R.string.diagnostics_severity_error
  },
)

/** Il testo di uno [DiagText] (risorsa piu' argomenti), vuoto se la risorsa e' 0. Solo per lo schermo. */
@Composable
internal fun DiagText.resolve(): String =
  if (resId == 0) "" else stringResource(resId, *args.toTypedArray())

/** «adesso», «5 min fa», «3 h fa», «2 g fa». */
@Composable
internal fun ageText(millis: Long): String {
  val minutes = millis / MINUTE_MS
  return when {
    minutes < 1 -> stringResource(R.string.diagnostics_age_now)
    minutes < MINUTES_PER_HOUR -> stringResource(R.string.diagnostics_age_minutes, minutes)
    minutes < MINUTES_PER_DAY -> stringResource(R.string.diagnostics_age_hours, minutes / MINUTES_PER_HOUR)
    else -> stringResource(R.string.diagnostics_age_days, minutes / MINUTES_PER_DAY)
  }
}

/**
 * GF-21: il punto del codice di un errore registrato («LibraryViewModel$load$1.invokeSuspend (LibraryViewModel.kt:120)») e' una parola sola piu' larga della riga a 360 dp e
 * si spezzava a meta' («invokeS/uspend»). Prima di un `$` e dopo un punto fra due nomi si mette un'opportunita' di andare a capo invisibile (U+200B): il nome si spezza
 * fra i suoi pezzi, non dentro una parola. Le frasi, i numeri decimali e le date non cambiano (il punto di «1,2 s» o di «Mer. 3» non e' fra due nomi).
 * Il nome di un file non si separa dalla sua estensione (GF-31: «AppRoot. / kt:45»): dopo il punto di «AppRoot.kt:45» non c'e' opportunita'.
 */
internal fun String.withBreakOpportunities(): String =
  replace(BREAK_BEFORE_DOLLAR) { "${BREAK_OPPORTUNITY}${it.value}" }.replace(BREAK_AFTER_DOT) { "${it.value}${BREAK_OPPORTUNITY}" }

private const val BREAK_OPPORTUNITY = '\u200B'
private val BREAK_BEFORE_DOLLAR = Regex("(?<=[A-Za-z0-9])[$]")
// Dopo un punto fra due nomi, ma non davanti a un'estensione seguita dal numero di riga («.kt:120», «.java:45»).
private val BREAK_AFTER_DOT = Regex("(?<=[A-Za-z0-9])[.](?=[A-Za-z])(?![A-Za-z]{1,5}:[0-9])")

/** «41 ms», «1,2 s»: la durata di una fase del test. */
@Composable
internal fun durationText(millis: Long): String =
  if (millis < SECOND_MS) {
    stringResource(R.string.diagnostics_duration_ms, millis)
  } else {
    stringResource(R.string.diagnostics_duration_seconds, String.format(java.util.Locale.ITALIAN, "%.1f", millis / SECOND_MS.toDouble()))
  }

private const val SECOND_MS = 1_000L
private const val MINUTE_MS = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 1_440L

/**
 * Le righe delle voci di una sezione in pannelli di vetro (`fluidGlassGroupsIndexed`): per ogni voce una riga con il tono sulla
 * piastrella dell'icona (mai sullo sfondo della riga: regole Fluid) e, per un avviso o un errore, il «cosa fare»
 * del catalogo; se la voce ha un'azione disponibile, subito sotto la sua riga-tasto.
 *
 * Il codice della voce sta sempre in piccolo sotto il testo: aiuta a riconoscere una voce in un'esportazione o a
 * dirla a chi ti aiuta. E' un identificativo scritto nel sorgente, non un dato.
 */
internal fun LazyListScope.diagItemGroups(
  items: List<DiagItem>,
  key: String,
  actions: DiagActionPolicy,
  onAction: (DiagAction) -> Unit,
) {
  // Wave A4: i 50 «Ultimi esiti» erano UN solo item con 50 righe composte e misurate nello stesso fotogramma. Ora sono pannelli di
  // vetro da `FluidGlassGroupMaxRows` righe (il taglio non si vede): si compone solo il pannello che entra nello schermo.
  fluidGlassGroupsIndexed(items = items, key = key) { _, item ->
    DiagItemRow(item, actions, onAction)
  }
}

@Composable
private fun DiagItemRow(item: DiagItem, actions: DiagActionPolicy, onAction: (DiagAction) -> Unit) {
  val titleRes = item.titleRes.takeIf { it != 0 } ?: DiagCatalog.titleOf(item.code)
  val title = if (titleRes != 0) stringResource(titleRes) else stringResource(R.string.diagnostics_item_unknown)
  val detail = item.detail?.resolve()?.takeIf { it.isNotBlank() }?.withBreakOpportunities()
  val guideRes = if (item.severity >= DiagSeverity.WARNING) DiagCatalog.guideOf(item.code) else 0
  val guide = if (guideRes != 0) stringResource(guideRes) else null
  val age = (item.export[RecentEventsContributor.AGE_KEY] as? ExportValue.Dur)?.let { ageText(it.millis) }
  // Una fase saltata o non eseguita ha un tempo di zero: non si mostra.
  val elapsed = (item.export[ELAPSED_KEY] as? ExportValue.Dur)?.takeIf { it.millis > 0 }?.let { durationText(it.millis) }
  val label = severityLabel(item.severity)

  // Il dettaglio (numeri, motivo) viene prima; il «cosa fare» lo segue. Se il dettaglio manca, il «cosa fare»
  // e' la riga di sotto. Il codice e l'eta' chiudono la voce.
  // Il codice generico di una fase del test («TEST_STAGE») non dice niente: non si mostra.
  val code = item.code.id.takeUnless { item.code == DiagCodes.TEST_STAGE }
  val meta = buildList {
    if (detail != null && guide != null) add(guide)
    listOfNotNull(code, age, elapsed).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { add(it) }
  }.joinToString("\n")

  FluidListRow(
    title = title,
    subtitle = detail ?: guide.orEmpty(),
    meta = meta,
    tone = item.severity.tone(),
    leading = { Icon(imageVector = item.severity.icon(), contentDescription = label) },
    // GF-21: la pillola ("Attenzione", "Problema") in `labels`, non in `badge`: nel badge prendeva per prima la larghezza e il testo restava in una colonna di ~145 dp
    // (dieci righe per voce, il punto del codice spezzato). Ora il testo usa la larghezza della riga e la pillola va sotto il titolo se non c'e' posto.
    labels = if (item.severity >= DiagSeverity.WARNING) {
      { FluidStatusBadge(label = label, tone = item.severity.tone()) }
    } else {
      null
    },
  )

  val action = DiagCatalog.actionFor(item)?.takeIf { actions.canShow(it) }
  if (action != null) {
    FluidListDivider()
    FluidListRow(
      title = stringResource(DiagnosticsActions.labelRes(action)),
      // Fase 10 P8: l'azione che ferma o fa ripartire il lavoro sul NAS dice la sua conseguenza (e TalkBack la legge insieme al nome).
      subtitle = DiagnosticsActions.consequenceRes(action).let { if (it != 0) stringResource(it) else "" },
      tone = FluidTone.Primary,
      leading = { Icon(imageVector = FluidIcons.OpenInNew, contentDescription = null) },
      onClick = { onAction(action) },
    )
  }
}
