package dev.pampa.mycloudgallery.hidden

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.pampa.mycloudgallery.core.library.visibility.CatalogHiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.quick.InMemoryShareTargetStore
import dev.pampa.mycloudgallery.feature.integrations.quick.QuickShareChoice
import dev.pampa.mycloudgallery.feature.integrations.quick.RecentShareTargets
import dev.pampa.mycloudgallery.feature.integrations.quick.ShareTarget
import dev.pampa.mycloudgallery.feature.integrations.share.ShareHolder
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.SharedFile
import dev.pampa.mycloudgallery.integration.Attese
import dev.pampa.mycloudgallery.integrations.AppShares
import dev.pampa.mycloudgallery.integrations.ShareLaunch
import dev.pampa.mycloudgallery.integrations.SharePick
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeout

/**
 * Wave 3 (Cantiere 8, decisione di Alessio del 9/12): l'invio rapido sotto «Condividi» ([AppShares]). La superficie e' il foglio con le ultime app
 * scelte, che a copie pronte compare prima della scelta di sistema; la regola e' **mai dai Nascosti**: con un nascosto fra gli elementi (o un membro
 * del suo gruppo, o un «ultimo nascosto»: la maschera del catalogo, il filtro finale) niente foglio e la scelta di sistema **senza** il ritorno
 * dell'app scelta, cosi' una condivisione dai Nascosti non insegna niente all'invio rapido.
 *
 * La sonda condivide **ogni** media del mondo da solo, dal viewer, con la maschera vera del catalogo e un'app gia' scelta in passato: il foglio deve
 * comparire esattamente per i media che si mostrano, e ogni altra condivisione deve andare alla scelta senza ritorno. Alla fine le app recenti sono
 * quelle di prima (la sonda non sceglie niente).
 */
internal object RealQuickShareProbes {

  private const val WITH_RETURN = "con ritorno"
  private const val WITHOUT_RETURN = "senza ritorno"
  private val RECENT = ShareTarget("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker")

  private fun titleOf(intent: Intent): String? = intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()

  val quickShare = SurfaceProbe { w ->
    val context = ApplicationProvider.getApplicationContext<Application>()
    val dir = Files.createTempDirectory("invio-rapido-sonda").toFile()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val targets = RecentShareTargets(InMemoryShareTargetStore(), context.packageName).apply { record(RECENT) }
    var copies = 0
    val shares = AppShares(
      context = context,
      prepare = { _, _, _ ->
        val root = File(dir, "copia-${++copies}").apply { mkdirs() }
        val file = File(root, "copia.jpg").apply { writeBytes(ByteArray(8)) }
        val uri = Uri.parse("content://test.share/${root.name}")
        SharePreparation.Ready(listOf(SharedFile(uri, "image/jpeg", file.length(), file)), ShareLease(listOf(uri), listOf(root), { }, null), stripped = 1)
      },
      removeLocation = MutableStateFlow(true),
      holder = ShareHolder(scope),
      scope = scope,
      chooser = { Intent.createChooser(it, WITH_RETURN) },
      recentTargets = targets,
      quickChoices = { _ -> targets.recent().map { QuickShareChoice(it, it.packageName, null) } },
      hidden = CatalogHiddenMask(w.db),
      plainChooser = { Intent.createChooser(it, WITHOUT_RETURN) },
    )
    val shown = LinkedHashSet<MediaId>()
    val problems = ArrayList<String>()
    try {
      for (id in w.ids) {
        shares.viewer.start(listOf(id))
        val outcome = withTimeout(Attese.TETTO) { merge(shares.picks.filterNotNull(), shares.launches.filterNotNull()).first() }
        when (outcome) {
          is SharePick -> {
            shown += id
            if (outcome.choices.map { it.target } != listOf(RECENT)) problems += "il foglio non offre le app recenti"
            // Chiuso senza scegliere: le copie si tolgono, e nessuna app torna in testa.
            shares.dismissPick(outcome)
          }
          is ShareLaunch -> {
            if (titleOf(outcome.intent) != WITHOUT_RETURN) problems += "senza il foglio la scelta dell'app non e' quella senza ritorno"
            // Non partita: le copie si tolgono subito (niente custode che resta acceso dopo la sonda).
            shares.launched(outcome, ok = false)
          }
        }
      }
      if (targets.recent() != listOf(RECENT)) problems += "le app recenti sono cambiate durante la sonda"
      Probed(shown = shown, expected = w.liveShowable, problems = problems.distinct())
    } finally {
      shares.releaseAll()
      scope.cancel()
      dir.deleteRecursively()
    }
  }
}
