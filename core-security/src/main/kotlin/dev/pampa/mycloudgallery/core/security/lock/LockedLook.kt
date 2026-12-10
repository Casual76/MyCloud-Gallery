package dev.pampa.mycloudgallery.core.security.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import dev.antigravity.fluidengine.security.FluidLockedContent
import dev.antigravity.fluidengine.security.LocalFluidSecurityLabels
import dev.pampa.mycloudgallery.core.security.R

// L'ASPETTO DELLE SCHERMATE CHIUSE (Fase 6D, D-R35-6). **Solo estetica**: il lucchetto, il titolo, la frase e il tasto di vetro di `FluidLockedContent`
// (engine-security, F8.23), uguali nell'app bloccata e nelle pagine protette (i Nascosti). Il comportamento resta tutto di questo modulo e di chi lo usa:
// `AppLockController` decide se l'app e' bloccata, `AppLockGate` smonta il contenuto (non e' in composizione), lo sblocco e' la schermata di sistema
// (`BiometricPrompt` con la credenziale del telefono). **Nessun PIN dell'app** (E-S4): di engine-security si usa solo questo componente, mai `FluidAppLock`,
// il PIN, la cassaforte o il cancello delle sezioni (lo controlla `Phase6ArchitectureTest`).

/**
 * Una schermata chiusa nell'aspetto Liquid Glass: il lucchetto, [title] (un titolo per TalkBack), [subtitle] (o [message], in rosso, quando c'e' qualcosa
 * che non va: niente blocco schermo, troppi tentativi) e un tasto, [actionLabel]. Il contenuto protetto non c'e': questa e' solo la faccia della porta.
 *
 * [onAction] non arriva mentre [actionEnabled] e' falso (la schermata di sistema e' gia' aperta, in questa finestra o nell'altra): come il tasto spento di
 * prima, un tocco non ne apre una seconda.
 *
 * Revisione della Wave 3 (M9): in quel tempo anche TalkBack sa che il tasto non e' attivo. Il tasto di `FluidLockedContent` non si puo' spegnere da fuori
 * (all'engine si chiedono `enabled` e `loading`), quindi la porta chiusa diventa un nodo solo, con il titolo, la frase e il tasto, lo stato «In attesa dello
 * sblocco» e spento, senza azioni: niente da toccare due volte. Il comportamento del blocco non cambia.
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
  val described = message ?: subtitle
  val semantics = if (actionEnabled) {
    Modifier
  } else {
    Modifier.clearAndSetSemantics {
      contentDescription = "$title. $described. $actionLabel"
      stateDescription = waiting
      role = Role.Button
      disabled()
    }
  }
  FluidLockedContent(
    unlocked = false,
    title = title,
    onView = { if (actionEnabled) onAction() },
    modifier = modifier.then(semantics),
    message = message,
    labels = labels,
  ) {
    // Chiuso: il contenuto non c'e'.
  }
}

/** Il segnaposto da solo: il titolo che passa chi chiama, intero. */
private const val WHOLE_TITLE = "%1\$s"
