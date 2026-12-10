package dev.pampa.mycloudgallery.integrations

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.feature.integrations.quick.InMemoryShareTargetStore
import dev.pampa.mycloudgallery.feature.integrations.quick.QuickShareChoice
import dev.pampa.mycloudgallery.feature.integrations.quick.RecentShareTargets
import dev.pampa.mycloudgallery.feature.integrations.quick.ShareTarget
import dev.pampa.mycloudgallery.feature.integrations.share.ShareHolder
import dev.pampa.mycloudgallery.feature.integrations.share.ShareLease
import dev.pampa.mycloudgallery.feature.integrations.share.SharePreparation
import dev.pampa.mycloudgallery.feature.integrations.share.SharedFile
import dev.pampa.mycloudgallery.feature.integrations.share.testing.RecordingUriRevoker
import dev.pampa.mycloudgallery.feature.viewer.menu.BackupShareUi
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wave 3 (decisione di Alessio del 9/12): l'invio rapido sotto «Condividi» in [AppShares], per il viewer e la selezione della Libreria.
 *  - con app recenti, a copie pronte c'e' il foglio ([AppShares.picks]) e non la scelta di sistema; un'app del foglio riceve le **stesse** copie con un
 *    intento esplicito, «Altre app…» apre la scelta di sempre con le stesse copie, chiudere il foglio toglie le copie;
 *  - **senza app recenti si va dritti alla scelta di sistema** (nessun tocco in piu');
 *  - con «Rimuovi la posizione» le copie sono quelle preparate senza posizione (una preparazione sola) e il foglio lo dice;
 *  - **mai dai Nascosti**: con un nascosto, o se la maschera non risponde (fallisce chiuso), niente foglio e la scelta di sistema senza ritorno, che non
 *    insegna niente all'invio rapido.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class QuickShareAppSharesTest {

  @get:Rule val temp = TemporaryFolder()

  private val app: Application = ApplicationProvider.getApplicationContext()
  private val whatsapp = ShareTarget("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker")
  private val telegram = ShareTarget("org.telegram.messenger", "org.telegram.ui.LaunchActivity")

  private var prepared = 0
  private val removed = mutableListOf<Boolean>()

  private fun preparedCopy(): SharePreparation.Ready {
    val dir = File(temp.root, "share/${++prepared}").apply { mkdirs() }
    val file = File(dir, "copia.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val uri = Uri.parse("content://prova/${dir.name}")
    return SharePreparation.Ready(listOf(SharedFile(uri, "image/jpeg", 3, file)), ShareLease(listOf(uri), listOf(dir), RecordingUriRevoker(), null), 1)
  }

  private fun TestScope.shares(
    recent: List<ShareTarget>,
    hidden: HiddenMask?,
    removeLocation: Boolean = false,
    scope: CoroutineScope = backgroundScope,
    gone: suspend (ShareTarget) -> Boolean = { true },
  ): Pair<AppShares, RecentShareTargets> {
    val targets = RecentShareTargets(InMemoryShareTargetStore(), app.packageName)
    recent.asReversed().forEach(targets::record)
    val shares = AppShares(
      context = app,
      prepare = { _, remove, _ ->
        removed += remove
        preparedCopy()
      },
      removeLocation = MutableStateFlow(removeLocation),
      holder = ShareHolder(scope, StandardTestDispatcher(testScheduler)),
      scope = scope,
      chooser = { Intent.createChooser(it, "con ritorno") },
      recentTargets = targets,
      quickChoices = { _ -> targets.recent().map { QuickShareChoice(it, it.packageName, null) } },
      hidden = hidden,
      plainChooser = { Intent.createChooser(it, "senza ritorno") },
      targetGone = gone,
    )
    return shares to targets
  }

  private val noneHidden = HiddenMask { emptySet() }

  @Suppress("DEPRECATION")
  private fun chooserTitle(intent: Intent): String? = intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()

  @Suppress("DEPRECATION")
  private fun streamOf(intent: Intent): Uri? {
    val send = if (intent.action == Intent.ACTION_CHOOSER) intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) else intent
    return send?.getParcelableExtra(Intent.EXTRA_STREAM)
  }

  @Test
  fun conAppRecentiCeIlFoglioEUnAppRiceveLeStesseCopie() = runTest {
    val (shares, targets) = shares(recent = listOf(whatsapp, telegram), hidden = noneHidden)
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    // Niente scelta di sistema: il foglio con le ultime app, nell'ordine.
    assertThat(shares.launches.value).isNull()
    val pick = checkNotNull(shares.picks.value)
    assertThat(pick.origin).isEqualTo(ShareOrigin.VIEWER)
    assertThat(pick.choices.map { it.target }).containsExactly(whatsapp, telegram).inOrder()
    assertThat(pick.summary.count).isEqualTo(1)
    assertThat(shares.viewer.state.value).isInstanceOf(BackupShareUi.Ready::class.java)

    shares.pickTarget(pick, telegram)
    assertThat(shares.picks.value).isNull()
    // N8: al tocco i Nascosti si ricontrollano, poi la consegna.
    runCurrent()
    val launch = checkNotNull(shares.launches.value)
    assertThat(launch.intent.action).isEqualTo(Intent.ACTION_SEND)
    assertThat(launch.intent.component).isEqualTo(telegram.component)
    assertThat(launch.intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
    assertThat(streamOf(launch.intent)).isEqualTo(Uri.parse("content://prova/1"))
    // Una sola preparazione: le copie del foglio sono quelle che partono.
    assertThat(prepared).isEqualTo(1)
    shares.launched(launch, ok = true)
    assertThat(targets.recent().first()).isEqualTo(telegram)
    shares.releaseAll()
  }

  @Test
  fun altreAppApreLaSceltaDiSempreConLeStesseCopie_EChiudereToglieLeCopie() = runTest {
    val (shares, _) = shares(recent = listOf(whatsapp), hidden = noneHidden)
    shares.library.start(listOf(MediaId.random(), MediaId.random()))
    runCurrent()
    val pick = checkNotNull(shares.picks.value)
    assertThat(pick.origin).isEqualTo(ShareOrigin.LIBRARY)
    shares.pickMore(pick)
    runCurrent()
    val chooser = checkNotNull(shares.launches.value)
    assertThat(chooser.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    assertThat(chooserTitle(chooser.intent)).isEqualTo("con ritorno")
    assertThat(streamOf(chooser.intent)).isEqualTo(Uri.parse("content://prova/1"))
    shares.launched(chooser, ok = true)

    // Un'altra condivisione: il foglio si chiude senza scegliere, le copie si tolgono e la condivisione finisce.
    shares.library.start(listOf(MediaId.random()))
    runCurrent()
    val second = checkNotNull(shares.picks.value)
    shares.dismissPick(second)
    assertThat(shares.picks.value).isNull()
    assertThat(shares.launches.value).isNull()
    assertThat(File(temp.root, "share/2").exists()).isFalse()
    assertThat(shares.library.state.value).isEqualTo(BackupShareUi.Idle)
    // Un tocco arrivato tardi (il foglio che esce) non lancia niente.
    shares.pickTarget(second, whatsapp)
    runCurrent()
    assertThat(shares.launches.value).isNull()
    shares.releaseAll()
  }

  @Test
  fun senzaAppRecentiSiVaDrittiAllaSceltaDiSistema() = runTest {
    val (shares, _) = shares(recent = emptyList(), hidden = noneHidden)
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(shares.picks.value).isNull()
    val chooser = checkNotNull(shares.launches.value)
    assertThat(chooser.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    assertThat(chooserTitle(chooser.intent)).isEqualTo("con ritorno")
    shares.launched(chooser, ok = true)
    shares.releaseAll()
  }

  @Test
  fun conRimuoviLaPosizioneSiMandanoLeCopiePreparateEIlFoglioLoDice() = runTest {
    val (shares, _) = shares(recent = listOf(whatsapp), hidden = noneHidden, removeLocation = true)
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(removed).containsExactly(true)
    val pick = checkNotNull(shares.picks.value)
    assertThat(pick.summary.withoutLocation).isTrue()
    shares.pickTarget(pick, whatsapp)
    runCurrent()
    val launch = checkNotNull(shares.launches.value)
    assertThat(streamOf(launch.intent)).isEqualTo(Uri.parse("content://prova/1"))
    assertThat(prepared).isEqualTo(1)
    shares.launched(launch, ok = true)
    shares.releaseAll()
  }

  @Test
  fun maiDaiNascosti_NienteFoglioELaSceltaSenzaRitorno() = runTest {
    val hiddenId = MediaId.random()
    val (shares, targets) = shares(recent = listOf(whatsapp), hidden = HiddenMask { ids -> ids.filter { it == hiddenId }.toSet() })
    shares.viewer.start(listOf(MediaId.random(), hiddenId))
    runCurrent()
    assertThat(shares.picks.value).isNull()
    val chooser = checkNotNull(shares.launches.value)
    assertThat(chooser.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    assertThat(chooserTitle(chooser.intent)).isEqualTo("senza ritorno")
    shares.launched(chooser, ok = true)
    // La condivisione dai Nascosti non tocca le app recenti.
    assertThat(targets.recent()).containsExactly(whatsapp)

    // L'invio diretto a un'app (startTo) con un nascosto passa anche lui dalla scelta senza ritorno.
    shares.viewer.startTo(listOf(hiddenId), whatsapp)
    runCurrent()
    val direct = checkNotNull(shares.launches.value)
    assertThat(direct.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    assertThat(chooserTitle(direct.intent)).isEqualTo("senza ritorno")
    shares.launched(direct, ok = true)
    shares.releaseAll()
  }

  @Test
  fun unaMascheraCheNonRispondeOAssenteFallisceChiusa() = runTest {
    val (broken, _) = shares(recent = listOf(whatsapp), hidden = HiddenMask { error("catalogo non leggibile") })
    broken.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(broken.picks.value).isNull()
    assertThat(chooserTitle(checkNotNull(broken.launches.value).intent)).isEqualTo("senza ritorno")
    broken.releaseAll()

    val (absent, _) = shares(recent = listOf(whatsapp), hidden = null)
    absent.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(absent.picks.value).isNull()
    assertThat(chooserTitle(checkNotNull(absent.launches.value).intent)).isEqualTo("senza ritorno")
    absent.releaseAll()
  }

  /**
   * Revisione della Wave 3 (M3): fra «Pronta» e la consegna la condivisione aspetta i Nascosti e le app del foglio. Se in quel momento si annulla (il
   * viewer chiuso, l'azzeramento), le copie si tolgono subito e non restano in cache fino al prossimo avvio.
   */
  @Test
  fun annullataFraProntaELaConsegna_LeCopieSiTolgono() = runTest {
    val gate = CompletableDeferred<Unit>()
    val (shares, _) = shares(recent = listOf(whatsapp), hidden = HiddenMask { gate.await(); emptySet() })
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(shares.viewer.state.value).isInstanceOf(BackupShareUi.Ready::class.java)
    assertThat(File(temp.root, "share/1").exists()).isTrue()
    shares.viewer.cancel()
    runCurrent()
    assertThat(File(temp.root, "share/1").exists()).isFalse()
    assertThat(shares.picks.value).isNull()
    assertThat(shares.launches.value).isNull()

    // Lo stesso con l'azzeramento.
    shares.library.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(File(temp.root, "share/2").exists()).isTrue()
    shares.releaseAll()
    runCurrent()
    assertThat(File(temp.root, "share/2").exists()).isFalse()
  }

  /** Revisione della Wave 3 (M3): un foglio aperto che un altro prende il posto (dall'altro canale) si chiude e le sue copie si tolgono. */
  @Test
  fun unFoglioSostituitoToglieLeSueCopie() = runTest {
    val (shares, _) = shares(recent = listOf(whatsapp), hidden = noneHidden)
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    val first = checkNotNull(shares.picks.value)
    assertThat(first.origin).isEqualTo(ShareOrigin.VIEWER)
    shares.library.start(listOf(MediaId.random()))
    runCurrent()
    val second = checkNotNull(shares.picks.value)
    assertThat(second.origin).isEqualTo(ShareOrigin.LIBRARY)
    assertThat(File(temp.root, "share/1").exists()).isFalse()
    assertThat(shares.viewer.state.value).isEqualTo(BackupShareUi.Idle)
    assertThat(File(temp.root, "share/2").exists()).isTrue()
    shares.dismissPick(second)
    shares.releaseAll()
  }

  /**
   * Revisione della Wave 3 (N8): fra il foglio e il tocco un elemento diventa nascosto (da un'altra finestra). Al tocco i Nascosti si ricontrollano: niente
   * invio diretto all'app, la scelta di sistema **senza** ritorno, e l'invio rapido non impara niente. Una maschera che non risponde fa lo stesso.
   */
  @Test
  fun alToccoINascostiSiRicontrollano() = runTest {
    val nowHidden = mutableSetOf<MediaId>()
    var broken = false
    val (shares, targets) = shares(
      recent = listOf(whatsapp, telegram),
      hidden = HiddenMask { ids -> if (broken) error("catalogo non leggibile") else ids.filter { it in nowHidden }.toSet() },
    )
    val id = MediaId.random()
    shares.viewer.start(listOf(id))
    runCurrent()
    val pick = checkNotNull(shares.picks.value)
    nowHidden += id
    shares.pickTarget(pick, telegram)
    runCurrent()
    val launch = checkNotNull(shares.launches.value)
    assertThat(launch.intent.action).isEqualTo(Intent.ACTION_CHOOSER)
    assertThat(chooserTitle(launch.intent)).isEqualTo("senza ritorno")
    assertThat(launch.intent.component).isNull()
    shares.launched(launch, ok = true)
    runCurrent()
    assertThat(targets.recent()).containsExactly(whatsapp, telegram).inOrder()

    // «Altre app…» con la maschera che non risponde: la scelta senza ritorno (fallisce chiuso).
    nowHidden.clear()
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    val second = checkNotNull(shares.picks.value)
    broken = true
    shares.pickMore(second)
    runCurrent()
    assertThat(chooserTitle(checkNotNull(shares.launches.value).intent)).isEqualTo("senza ritorno")
    shares.launched(checkNotNull(shares.launches.value), ok = true)
    shares.releaseAll()
  }

  /**
   * Revisione della Wave 3 (M4): un'app che c'e' ma non ha accettato l'invio (il lancio fallisce) resta fra le recenti; solo un'app che non c'e' piu'
   * si dimentica. Il foglio riceve l'invio vero (azione e tipo), non solo il tipo.
   */
  @Test
  fun unLancioFallitoDimenticaSoloUnAppCheNonCePiu() = runTest {
    val seen = mutableListOf<Intent>()
    val stillThere = setOf(telegram)
    val targets = RecentShareTargets(InMemoryShareTargetStore(), app.packageName)
    listOf(whatsapp, telegram).asReversed().forEach(targets::record)
    val shares = AppShares(
      context = app,
      prepare = { _, _, _ -> preparedCopy() },
      removeLocation = MutableStateFlow(false),
      holder = ShareHolder(backgroundScope, StandardTestDispatcher(testScheduler)),
      scope = backgroundScope,
      chooser = { Intent.createChooser(it, "con ritorno") },
      recentTargets = targets,
      quickChoices = { send ->
        seen += send
        targets.recent().map { QuickShareChoice(it, it.packageName, null) }
      },
      hidden = noneHidden,
      plainChooser = { Intent.createChooser(it, "senza ritorno") },
      targetGone = { it !in stillThere },
    )
    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    assertThat(seen.single().action).isEqualTo(Intent.ACTION_SEND)
    assertThat(seen.single().type).isEqualTo("image/*")
    shares.pickTarget(checkNotNull(shares.picks.value), telegram)
    runCurrent()
    shares.launched(checkNotNull(shares.launches.value), ok = false)
    runCurrent()
    assertThat(File(temp.root, "share/1").exists()).isFalse()
    assertWithMessage("Telegram c'e' ancora: non si dimentica").that(targets.recent()).containsExactly(whatsapp, telegram).inOrder()

    shares.viewer.start(listOf(MediaId.random()))
    runCurrent()
    shares.pickTarget(checkNotNull(shares.picks.value), whatsapp)
    runCurrent()
    shares.launched(checkNotNull(shares.launches.value), ok = false)
    runCurrent()
    assertWithMessage("WhatsApp non c'e' piu': si dimentica").that(targets.recent()).containsExactly(telegram)
    shares.releaseAll()
  }
}
