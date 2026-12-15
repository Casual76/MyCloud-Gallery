package dev.pampa.mycloudgallery.feature.diagnostics.feedback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import dev.antigravity.fluidengine.diagnostics.FluidReportSections
import dev.antigravity.fluidengine.feedback.FluidFeedbackConfig
import dev.antigravity.fluidengine.feedback.FluidFeedbackHost
import dev.antigravity.fluidengine.feedback.LocalFluidFeedback
import dev.antigravity.fluidengine.feedback.rememberFluidFeedbackState
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.fluidGlassModalObscured
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.pampa.mycloudgallery.feature.diagnostics.export.DiagnosticsExporter
import dev.pampa.mycloudgallery.feature.diagnostics.export.ExportDocument

// «SEGNALA UN PROBLEMA» (Fase 6C, D-R35-5; F8.24 dell'engine). La riga sta in Impostazioni › Diagnostica, accanto a «Esporta la diagnostica»: il foglio
// di `engine-feedback` (la frase «Cosa non va?», lo screenshot da segnare col dito, «Cosa parte» con tutto in vista) e **una strada sola**: il file ZIP
// da mandare con WhatsApp o con un'altra app scelta dall'utente (il foglio Condividi dell'engine). Niente issue su GitHub: nessun indirizzo web, nessun
// browser (D18, D24), **nessuna rete** dall'app. `engine-feedback` e' usato **da solo**, senza `engine-diagnostics` (che puo' parlare HTTP: F8.69, e
// Phase6ArchitectureTest lo tiene fuori): niente registro circolare e niente arresti dell'engine nel file.
//
// Il testo diagnostico che parte e' **l'esportazione gia' ripulita** della Diagnostica (`DiagnosticsExporter.render`): solo codici del catalogo, numeri,
// si'/no, durate, costanti e impronte, **mai** un nome, un indirizzo, un utente, una password o un percorso (le tre difese dell'esportazione, rilette qui
// con `DiagnosticsExporter.conforms` prima di darle). Sopra, l'engine ci passa comunque il suo filtro (`FluidPrivacyScrubber`). Lo screenshot non si
// puo' filtrare: il foglio dice di coprire col pennarello cio' che e' personale (in una galleria, le foto).

/** La configurazione e la sezione della galleria in «Segnala un problema». */
internal object ProblemReport {

  /** La chiave della sezione dell'app (il nome del file nello ZIP: `sezione-diagnostica.txt`). */
  const val SECTION_KEY: String = "diagnostica"

  /** Il nome della sezione nel foglio e nel file (l'app e' solo in italiano, D-R35-7: lo stesso nome in tutte e due le lingue dell'engine). */
  const val SECTION_TITLE: String = "Diagnostica di MyCloud Gallery"

  /** Solo il file (nessun `github`): nessun indirizzo web, nessun browser, nessuna rete. */
  val Config: FluidFeedbackConfig = FluidFeedbackConfig(appName = "MyCloud Gallery")

  /** L'ultima esportazione vista dalla pagina della Diagnostica (gia' scritta e ricontrollata da `DiagnosticsExporter.render`). */
  @Volatile
  var latest: ExportDocument? = null

  /**
   * Wave A4: chi scrive l'esportazione **quando serve** (la Diagnostica aperta): si chiama solo quando parte una segnalazione, in sottofondo, invece di
   * riscrivere l'esportazione a ogni lettura della Diagnostica. Conta se non c'e' [latest].
   */
  @Volatile
  var source: (() -> ExportDocument?)? = null

  /** Wave A4: la Diagnostica [owner] se ne va: la sua ultima esportazione resta in [latest] (come prima), senza tenere la Diagnostica in memoria. */
  fun release(owner: () -> ExportDocument?) {
    if (source !== owner) return
    source = null
    if (latest == null) latest = try {
      owner()
    } catch (_: RuntimeException) {
      null
    }
  }

  /**
   * Il testo della sezione: l'esportazione ripulita, **solo** se rispetta ancora la grammatica dell'esportazione (`DiagnosticsExporter.conforms`);
   * altrimenti niente (la segnalazione parte lo stesso, senza la sezione). Vuoto finche' la Diagnostica non ha letto niente.
   */
  fun sectionText(document: ExportDocument?): String = document?.text?.takeIf(DiagnosticsExporter::conforms).orEmpty()

  /**
   * Registra la sezione (una volta per processo: registrarla di nuovo la sostituisce). La funzione si chiama solo quando l'utente tocca «Manda un file»,
   * in sottofondo, e legge [latest]: niente ViewModel dentro, niente lavoro a vuoto.
   */
  fun install() {
    FluidReportSections.add(SECTION_KEY, title = SECTION_TITLE, titleItalian = SECTION_TITLE) { sectionText(latest ?: source?.invoke()) }
  }
}

/**
 * L'ospite di «Segnala un problema» attorno alla Diagnostica. Se l'app ne ha gia' uno alla radice (`LocalFluidFeedback`, da mettere in `AppRoot` sotto il
 * blocco app: raccordo della Wave 3) usa quello; se no ne mette uno qui, con il suo `FluidGlassModalHost` se manca (i fogli dell'engine sono portali).
 * Con l'ospite qui, «Cattura» fotografa le pagine della Diagnostica; «Dalle foto» sceglie un'immagine qualunque.
 *
 * Sta **sotto** il blocco app (`AppLockGate`): con l'app bloccata il foglio, la bozza e lo screenshot non sono in composizione (D-R35-6).
 */
@Composable
internal fun ProblemReportHost(
  document: ExportDocument?,
  /** Wave A4: chi scrive l'esportazione solo quando parte una segnalazione ([ProblemReport.source]); null: vale [document]. */
  source: (() -> ExportDocument?)? = null,
  content: @Composable () -> Unit,
) {
  SideEffect {
    ProblemReport.latest = document
    ProblemReport.source = source
  }
  LaunchedEffect(Unit) { ProblemReport.install() }
  if (LocalFluidFeedback.current != null) {
    content()
    return
  }
  WithModalHost {
    val state = rememberFluidFeedbackState(ProblemReport.Config)
    FluidFeedbackHost(state = state, content = content)
  }
}

/** Un `FluidGlassModalHost` per i fogli, se nello scope non ce n'e' gia' uno (come `SettingsHost` delle Impostazioni). */
@Composable
private fun WithModalHost(content: @Composable () -> Unit) {
  if (LocalFluidGlassModalHostState.current != null) {
    content()
    return
  }
  val host = rememberFluidGlassModalHostState()
  val backdrop = rememberGlassBackdrop()
  CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
    Box(modifier = Modifier.fillMaxSize()) {
      Box(modifier = Modifier.fillMaxSize().glassBackdropSource(backdrop).fluidGlassModalObscured()) {
        content()
      }
      FluidGlassModalHost(state = host, backdrop = backdrop)
    }
  }
}
