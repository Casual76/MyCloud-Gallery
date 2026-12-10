package dev.pampa.mycloudgallery.lock

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.pampa.mycloudgallery.R
import dev.pampa.mycloudgallery.core.security.lock.AuthAvailability
import dev.pampa.mycloudgallery.core.security.lock.AuthResult
import dev.pampa.mycloudgallery.core.security.lock.GalleryLockedContent
import dev.pampa.mycloudgallery.core.security.lock.LockedScreenState

/**
 * La schermata dell'app bloccata (AppLockGate di core-security, alla radice). Mentre e' visibile il
 * contenuto dell'app non e' nemmeno in composizione.
 *
 * Fail closed: senza un blocco schermo del telefono l'app resta chiusa e propone le impostazioni di
 * sicurezza; i tentativi sbagliati li conta e li limita il sistema (E-S4), qui si dice solo cosa succede.
 *
 * Fase 6D (D-R35-6): **solo l'aspetto** e' nuovo, quello Liquid Glass della porta chiusa (`GalleryLockedContent` sopra `FluidLockedContent`, lo stesso
 * delle pagine protette), centrato e su fondo pieno (nero vero col «Nero assoluto»). Che cosa fa ogni stato e' quello di prima ([lockedLook]): «Sblocca»
 * apre la schermata di sistema (mai due: mentre e' aperta il tasto non risponde), senza blocco schermo «Apri le impostazioni di sicurezza», e le frasi
 * dei tre casi da spiegare. Col testo grande la colonna scorre.
 */
@Composable
fun LockedScreen(state: LockedScreenState) {
  val look = lockedLook(state)
  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .windowInsetsPadding(WindowInsets.safeDrawing),
  ) {
    val visibleHeight = maxHeight
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
      Box(modifier = Modifier.fillMaxWidth().heightIn(min = visibleHeight), contentAlignment = Alignment.Center) {
        GalleryLockedContent(
          title = stringResource(R.string.locked_title),
          subtitle = stringResource(R.string.locked_subtitle),
          actionLabel = stringResource(look.action),
          onAction = if (look.opensSecuritySettings) state.onOpenSecuritySettings else state.onUnlock,
          message = look.message?.let { stringResource(it) },
          actionEnabled = look.actionEnabled,
        )
      }
    }
  }
}

/** Cosa dice e cosa fa la schermata di blocco in uno stato: il tasto, a cosa porta, se risponde, e la frase di un problema (o niente). */
internal class LockedLook(
  @StringRes val action: Int,
  val opensSecuritySettings: Boolean,
  val actionEnabled: Boolean,
  @StringRes val message: Int?,
)

/**
 * Le regole della schermata, le stesse di prima della Fase 6D: con lo sblocco disponibile «Sblocca» (fermo mentre la schermata di sistema e' aperta, in
 * questa finestra o nell'altra); senza blocco schermo (o senza modo di autenticare) le impostazioni di sicurezza; temporaneamente indisponibile «Sblocca»
 * sempre toccabile (il controller decide se parte). La frase: niente blocco schermo, indisponibile per ora, o troppi tentativi (lo dice il sistema).
 */
internal fun lockedLook(state: LockedScreenState): LockedLook {
  val noLock = state.availability == AuthAvailability.NO_SCREEN_LOCK || state.availability == AuthAvailability.UNSUPPORTED
  val message = when {
    noLock -> R.string.locked_no_screen_lock
    state.availability == AuthAvailability.TEMPORARILY_UNAVAILABLE -> R.string.locked_temporarily_unavailable
    state.lastResult is AuthResult.LockedOut -> R.string.locked_locked_out
    else -> null
  }
  return when {
    noLock -> LockedLook(R.string.locked_open_security_settings, opensSecuritySettings = true, actionEnabled = true, message = message)
    state.availability == AuthAvailability.AVAILABLE ->
      LockedLook(R.string.locked_unlock, opensSecuritySettings = false, actionEnabled = !state.isAuthenticating, message = message)
    else -> LockedLook(R.string.locked_unlock, opensSecuritySettings = false, actionEnabled = true, message = message)
  }
}
