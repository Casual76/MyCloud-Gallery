package dev.pampa.mycloudgallery.feature.integrations.quick

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.fluidPressable
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Share
import dev.pampa.mycloudgallery.core.designsystem.theme.GalleryDimens
import dev.pampa.mycloudgallery.feature.integrations.R

// Cantiere 7 (Wave 2D): le scorciatoie dell'invio rapido ("Invia a WhatsApp", "Invia a Telegram", "Altre app…") sotto il "Condividi" del viewer e della
// selezione della Libreria. Le schermate le compongono con [QuickShareChips]; le app vengono da [QuickShareChoices.resolve]: le ultime scelte dall'utente
// ([RecentShareTargets]) e, se non bastano, le app di messaggi piu' comuni **solo se** il sistema le lascia vedere senza `<queries>` (di norma no: allora non
// compaiono). Ogni scorciatoia e' alta almeno 48 dp, ha il ruolo di pulsante e un nome ("Invia a WhatsApp"); vanno a capo, mai mezze fuori dallo schermo.

/** Una scorciatoia pronta: l'app, il suo nome (dal sistema) e la sua icona. */
@Immutable
class QuickShareChoice(val target: ShareTarget, val label: String, val icon: ImageBitmap?) {
  override fun toString(): String = "QuickShareChoice"
}

object QuickShareChoices {

  /** Le app di messaggi piu' comuni, da proporre solo se il sistema le lascia vedere (senza `<queries>` di norma non le vede). */
  val KNOWN_PACKAGES: List<String> = listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.instagram.android")

  private const val ICON_PX = 96

  /**
   * Le scorciatoie per un invio di [mime]: prima [recent] (che si possono ancora avviare e di cui il sistema dice il nome), poi le app note visibili, al piu'
   * [max]. Legge il `PackageManager`: mai sul thread principale in un elenco lungo (qui sono al piu' una decina di letture).
   *
   * Wave 3: con [known] falso solo le app scelte dall'utente (il foglio dell'invio rapido sotto «Condividi» propone le ultime scelte, mai app che l'utente
   * non ha usato da qui).
   */
  fun resolve(context: Context, recent: List<ShareTarget>, mime: String = "image/*", max: Int = 3, known: Boolean = true): List<QuickShareChoice> {
    val pm = context.packageManager
    val out = ArrayList<QuickShareChoice>(max)
    val seen = HashSet<String>()
    for (target in recent) {
      if (out.size >= max) break
      if (target.packageName == context.packageName || !seen.add(target.packageName)) continue
      choiceOf(pm, target)?.let(out::add)
    }
    for (pkg in KNOWN_PACKAGES) {
      if (!known || out.size >= max) break
      if (pkg in seen) continue
      val activity = try {
        pm.queryIntentActivities(Intent(Intent.ACTION_SEND).setType(mime).setPackage(pkg), 0).firstOrNull()?.activityInfo
      } catch (_: RuntimeException) {
        null
      } ?: continue
      val target = ShareTarget.of(activity.packageName, activity.name) ?: continue
      seen += pkg
      choiceOf(pm, target)?.let(out::add)
    }
    return out
  }

  /**
   * Revisione della Wave 3 (M4): il foglio dell'invio rapido sotto «Condividi». Solo le ultime app scelte dall'utente ([recent], mai app suggerite) che
   * accettano **questo** invio ([send]: la sua azione, `ACTION_SEND` o `ACTION_SEND_MULTIPLE`, e il suo tipo): un editor che prende una foto sola non
   * compare per tre video. Una scorciatoia per app, al piu' [max]. Legge il `PackageManager`: mai sul thread principale.
   */
  fun forSend(context: Context, recent: List<ShareTarget>, send: Intent, max: Int = RecentShareTargets.MAX): List<QuickShareChoice> {
    val pm = context.packageManager
    val out = ArrayList<QuickShareChoice>(max)
    val seen = HashSet<String>()
    for (target in recent) {
      if (out.size >= max) break
      if (target.packageName == context.packageName || target.packageName in seen) continue
      if (!accepts(pm, target, send)) continue
      val choice = choiceOf(pm, target) ?: continue
      seen += target.packageName
      out += choice
    }
    return out
  }

  /**
   * Vero se l'activity di [target] dichiara di accettare [send] (azione e tipo, come li guarda Android 14+ per un intento esplicito verso un'activity
   * esportata). Una lettura che non riesce vale «no»: l'app non compare nel foglio.
   */
  internal fun accepts(pm: PackageManager, target: ShareTarget, send: Intent): Boolean {
    val action = send.action ?: return false
    val probe = Intent(action).setPackage(target.packageName)
    send.type?.let(probe::setType)
    return try {
      pm.queryIntentActivities(probe, 0).any { it.activityInfo?.name == target.className }
    } catch (_: RuntimeException) {
      false
    }
  }

  /**
   * Revisione della Wave 3 (M4): vero se [target] non si puo' piu' avviare (l'app non c'e' piu', o l'activity e' spenta o non esportata). Solo allora un
   * lancio fallito la toglie dalle app recenti: un'app che c'e' ma ha rifiutato un invio (un tipo che non prende) resta. Legge il `PackageManager`.
   */
  fun isGone(context: Context, target: ShareTarget): Boolean = try {
    @Suppress("DEPRECATION")
    val info = context.packageManager.getActivityInfo(target.component, 0)
    !info.enabled || !info.exported
  } catch (_: PackageManager.NameNotFoundException) {
    true
  } catch (_: RuntimeException) {
    false
  }

  private fun choiceOf(pm: PackageManager, target: ShareTarget): QuickShareChoice? = try {
    @Suppress("DEPRECATION")
    val info = pm.getActivityInfo(target.component, 0)
    if (!info.enabled || !info.exported) {
      null
    } else {
      val label = info.applicationInfo.loadLabel(pm).toString().trim()
      val icon = runCatching { info.loadIcon(pm).toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull()
      if (label.isEmpty()) null else QuickShareChoice(target, label, icon)
    }
  } catch (_: PackageManager.NameNotFoundException) {
    null
  } catch (_: RuntimeException) {
    null
  }
}

/** Le scorciatoie dell'invio rapido e "Altre app…" (la scelta dell'app di sistema). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickShareChips(
  choices: List<QuickShareChoice>,
  onShare: (ShareTarget) -> Unit,
  onMore: () -> Unit,
  modifier: Modifier = Modifier,
) {
  FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    for (choice in choices) {
      val name = stringResource(R.string.integrations_quick_share_to, choice.label)
      QuickChip(name = name, label = choice.label, onClick = { onShare(choice.target) }) {
        choice.icon?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.size(22.dp)) }
      }
    }
    val more = stringResource(R.string.integrations_quick_share_more)
    QuickChip(name = more, label = more, onClick = onMore) {
      Icon(imageVector = FluidIcons.Share, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

@Composable
private fun QuickChip(name: String, label: String, onClick: () -> Unit, leading: @Composable () -> Unit) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .heightIn(min = GalleryDimens.MinTouchTarget)
      .widthIn(min = GalleryDimens.MinTouchTarget)
      .semantics { contentDescription = name }
      .fluidPressable(onClick = onClick, role = Role.Button, focusShape = FluidCapsuleShape)
      .padding(vertical = 4.dp)
      .background(scheme.surfaceContainerHigh, FluidCapsuleShape)
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    leading()
    Spacer(modifier = Modifier.width(8.dp))
    // Il nome lo dice gia' la scorciatoia ("Invia a WhatsApp"): l'etichetta e' solo da vedere.
    Text(
      text = label,
      modifier = Modifier.clearAndSetSemantics {},
      style = MaterialTheme.typography.labelLarge,
      color = scheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
