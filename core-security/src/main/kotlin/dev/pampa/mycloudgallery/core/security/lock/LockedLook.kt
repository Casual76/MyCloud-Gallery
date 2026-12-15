package dev.pampa.mycloudgallery.core.security.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.antigravity.fluidengine.security.FluidLockedContent
import dev.antigravity.fluidengine.security.LocalFluidSecurityLabels
import dev.pampa.mycloudgallery.core.security.R

// L'ASPETTO DELLE SCHERMATE CHIUSE (Fase 6D, D-R35-6; R38 MG-15). **Solo estetica**: il lucchetto, il titolo, la frase e il tasto di vetro di
// `FluidLockedContent` (engine-security, F8.23), uguali nell'app bloccata e nelle pagine protette (i Nascosti). Il comportamento resta tutto di questo modulo e
// di chi lo usa: `AppLockController` decide se l'app e' bloccata, `AppLockGate` smonta il contenuto (non e' in composizione), lo sblocco e' la schermata di
// sistema (`BiometricPrompt` con la credenziale del telefono). **Nessun PIN dell'app** (E-S4): di engine-security si usa solo questo componente, mai
// `FluidAppLock`, il PIN, la cassaforte o il cancello delle sezioni (lo controlla `Phase6ArchitectureTest`).

/**
 * Una schermata chiusa nell'aspetto Liquid Glass: il lucchetto, [title] (un titolo per TalkBack), [subtitle] (o [message], in rosso, quando c'e' qualcosa
 * che non va: niente blocco schermo, troppi tentativi) e un tasto, [actionLabel]. Il contenuto protetto non c'e': questa e' solo la faccia della porta.
 *
 * [onAction] non arriva mentre [actionEnabled] e' falso (la schermata di sistema e' gia' aperta, in questa finestra o nell'altra): con R38 MG-15 il tasto
 * nativo di `FluidLockedContent` riceve `enabled = false` e `loading = true` (spinner, disabilitato a tocchi/TalkBack e `ProgressBarRangeInfo.Indeterminate`).
 */
@Composable
fun GalleryLockedContent(
  title: String,
  subtitle: String,
  actionLabel: String,
  onAction: () -> Unit,
  modifier: Modifier = Modifier,
  message: String? = null,
  actionEnabled: Boolean = true,
) {
  val base = LocalFluidSecurityLabels.current
  // Il titolo intero viene da chi chiama (le sue parole): il modello «%1$s è bloccato» dell'engine diventa il solo segnaposto.
  val labels = remember(base, subtitle, actionLabel) {
    base.copy(contentLockedTitle = WHOLE_TITLE, contentLockedSubtitle = subtitle, contentView = actionLabel)
  }
  val waiting = stringResource(R.string.core_security_waiting_unlock)
  val waitingSemantics = if (actionEnabled) Modifier else Modifier.semantics { stateDescription = waiting }
  FluidLockedContent(
    unlocked = false,
    title = title,
    onView = { if (actionEnabled) onAction() },
    modifier = modifier.then(waitingSemantics),
    message = message,
    labels = labels,
    enabled = actionEnabled,
    loading = !actionEnabled,
  ) {
    // Chiuso: il contenuto non c'e'.
  }
}

/** Il segnaposto da solo: il titolo che passa chi chiama, intero. */
private const val WHOLE_TITLE = "%1\$s"
