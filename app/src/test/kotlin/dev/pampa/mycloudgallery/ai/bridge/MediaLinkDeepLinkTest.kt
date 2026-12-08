package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.MainActivity
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineSnapshot
import dev.pampa.mycloudgallery.core.memories.contract.NotifyRules
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.widget.contract.WidgetTapUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fase 5B (R35): l'indirizzo di un media, `mycloudgallery://media/<uuid>`. Il parser accetta **solo** quella forma; la `MainActivity` ne legge il solo
 * id mentre butta l'intent (extra, dati, categorie, flag e componenti ostili spariscono); l'evento interno si serve una volta; e la decisione di aprire
 * il viewer non apre **mai** un nascosto, ne' un media quando il filtro dei nascosti non sa rispondere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaLinkDeepLinkTest {

  private val app: Application get() = ApplicationProvider.getApplicationContext()
  private val id = "123e4567-e89b-42d3-a456-426614174000"
  private val link = "mycloudgallery://media/$id"

  // --- Il parser ------------------------------------------------------------------------------------------------------------------------

  @Test
  fun ilParserAccettaSoloLIndirizzoCanonico() {
    assertThat(MediaLinkUri.parse(link)).isEqualTo(MediaId(id))
    // Le cifre maiuscole si normalizzano.
    assertThat(MediaLinkUri.parse("mycloudgallery://media/${id.uppercase()}")).isEqualTo(MediaId(id))
    assertThat(MediaLinkUri.of(MediaId(id))).isEqualTo(link)
    assertThat(MediaLinkUri.parse(MediaLinkUri.of(Ids.PHOTO))).isEqualTo(Ids.PHOTO)
  }

  @Test
  fun ilParserRifiutaOgniAltraForma() {
    val forged = listOf(
      null, "", " ", link + " ", " $link", "$link\n", "$link/", "$link/x", "$link?x=1", "$link#f", "$link?", "$link#",
      // Percorsi e traversate.
      "mycloudgallery://media/../$id", "mycloudgallery://media/./$id", "mycloudgallery://media//$id", "mycloudgallery://media/x/$id",
      "mycloudgallery://media/%2e%2e/$id", "mycloudgallery://media/${id.replace("-", "%2D")}",
      // Schema, host, utente, porta.
      "MYCLOUDGALLERY://media/$id", "mycloudgallery://MEDIA/$id", "https://media/$id", "mycloudgallery://memory/$id", "mycloudgallery://widget/$id",
      "mycloudgallery://user@media/$id", "mycloudgallery://media:80/$id", "mycloudgallery:media/$id", "mycloudgallery:///media/$id", "mycloudgallery:/media/$id",
      "content://dev.pampa.mycloudgallery.docs/document/$id", "file:///data/data/x/$id", "intent://media/$id#Intent;end",
      // Non e' un UUID canonico.
      "mycloudgallery://media/${id.replace("-", "")}", "mycloudgallery://media/{$id}", "mycloudgallery://media/${id.dropLast(1)}", "mycloudgallery://media/${id}0",
      "mycloudgallery://media/${id.replace('a', 'g')}", "mycloudgallery://media/12345", "mycloudgallery://media/", "mycloudgallery://media",
      "mycloudgallery://media/$id\u0000", "mycloudgallery://media/$id‮", "mycloudgallery://media/" + "a".repeat(200),
    )
    for (raw in forged) {
      assertWithMessage("un indirizzo inventato ($raw) non deve portare un media").that(MediaLinkUri.parse(raw)).isNull()
    }
  }

  @Test
  fun iToolAccettanoLIdNudoOLIndirizzoMaNientAltro() {
    assertThat(MediaLinkUri.parseIdOrLink(id)).isEqualTo(MediaId(id))
    assertThat(MediaLinkUri.parseIdOrLink(" $id ")).isEqualTo(MediaId(id))
    assertThat(MediaLinkUri.parseIdOrLink(link)).isEqualTo(MediaId(id))
    for (bad in listOf("../$id", "$id/..", "$id?x", "mycloudgallery://media/$id?x", "/storage/emulated/0/DCIM/$id.jpg", "")) {
      assertThat(MediaLinkUri.parseIdOrLink(bad)).isNull()
    }
  }

  // --- La MainActivity ------------------------------------------------------------------------------------------------------------------

  /** Un intent ostile: l'azione e l'URI scelti, con deep link interni di Navigation, un altro id negli extra, categorie, flag e un componente altrui. */
  private fun hostile(action: String?, uri: String?): Intent = Intent().apply {
    this.action = action
    putExtra("android-support-nav:controller:deepLinkIds", intArrayOf(1, 2, 3))
    putExtra("android-support-nav:controller:deepLinkArgs", Bundle().apply { putString("code", "ABCD-EFGH-JKMN-PQRS") })
    putExtra("mediaId", Ids.HIDDEN.value)
    putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/external/images/media/1"))
    data = uri?.let(Uri::parse)
    addCategory(Intent.CATEGORY_BROWSABLE)
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    setClassName("com.altra.app", "com.altra.app.Qualcosa")
  }

  private fun assertClean(clean: Intent) {
    assertThat(clean.action).isEqualTo(Intent.ACTION_MAIN)
    assertThat(clean.categories).containsExactly(Intent.CATEGORY_LAUNCHER)
    assertThat(clean.component?.className).isEqualTo(MainActivity::class.java.name)
    assertThat(clean.extras).isNull()
    assertThat(clean.data).isNull()
    assertThat(clean.type).isNull()
    assertThat(clean.flags).isEqualTo(0)
  }

  @Test
  fun entryOfEstraeIlSoloMediaIdEButtaTuttoIlResto() {
    for (incoming in listOf(Intent(Intent.ACTION_VIEW, Uri.parse(link)), hostile(Intent.ACTION_VIEW, link))) {
      val entry = MainActivity.entryOf(app, incoming)
      assertThat(entry.mediaLink).isEqualTo(MediaId(id))
      // L'id degli extra (un nascosto) non conta: conta solo l'indirizzo.
      assertThat(entry.mediaLink).isNotEqualTo(Ids.HIDDEN)
      assertThat(entry.opensMemories).isFalse()
      assertThat(entry.widgetTap).isNull()
      // La serve la finestra principale, come i Ricordi e il widget.
      assertThat(entry.needsPrimaryWindow).isTrue()
      assertClean(entry.clean)
    }
  }

  @Test
  fun soloViewConLIndirizzoEsattoPortaUnMedia() {
    val actions = listOf(
      null, "", Intent.ACTION_MAIN, Intent.ACTION_SEND, Intent.ACTION_VIEW + " ", Intent.ACTION_VIEW.lowercase(), Intent.ACTION_VIEW + ".x", NotifyRules.OPEN_ACTION,
      WidgetTapUri.ACTION, "com.altra.app.action.VIEW",
    )
    for (action in actions) {
      val entry = MainActivity.entryOf(app, hostile(action, link))
      assertWithMessage("l'azione $action non deve portare un media").that(entry.mediaLink).isNull()
      assertClean(entry.clean)
    }
    for (uri in listOf(null, "mycloudgallery://media/../$id", "$link?x=1", "mycloudgallery://memory/$id", "https://evil.example/media/$id")) {
      val entry = MainActivity.entryOf(app, hostile(Intent.ACTION_VIEW, uri))
      assertWithMessage("l'URI $uri non deve portare un media").that(entry.mediaLink).isNull()
      assertThat(entry.needsPrimaryWindow).isFalse()
      assertClean(entry.clean)
    }
    assertThat(MainActivity.entryOf(app, null).mediaLink).isNull()
    assertThat(MainActivity.entryOf(app, MainActivity.launcherIntent(app)).mediaLink).isNull()
  }

  @Test
  fun iRicordiEIlWidgetNonPortanoMaiUnMedia() {
    assertThat(MainActivity.entryOf(app, hostile(NotifyRules.OPEN_ACTION, link)).mediaLink).isNull()
    assertThat(MainActivity.entryOf(app, hostile(WidgetTapUri.ACTION, link)).mediaLink).isNull()
  }

  // --- L'evento interno -----------------------------------------------------------------------------------------------------------------

  @Test
  fun lIndirizzoEUnEventoInternoCheSiServeUnaVolta() {
    val requests = OpenMediaLinkRequests()
    assertThat(requests.pending.value).isNull()
    requests.post(Ids.PHOTO)
    requests.post(Ids.VIDEO)
    // Conta l'ultimo: due indirizzi prima dello sblocco non aprono due viewer.
    assertThat(requests.pending.value).isEqualTo(Ids.VIDEO)
    assertThat(requests.consume(Ids.PHOTO)).isFalse()
    assertThat(requests.consume(Ids.VIDEO)).isTrue()
    assertThat(requests.consume(Ids.VIDEO)).isFalse()
    assertThat(requests.pending.value).isNull()
    requests.post(Ids.PHOTO)
    requests.clear()
    assertThat(requests.consume(Ids.PHOTO)).isFalse()
  }

  // --- Aprire o no --------------------------------------------------------------------------------------------------------------------

  private val rig = BridgeRig()

  @Test
  fun unMediaVisibileSiApre() = runTest {
    val found = resolveMediaLink(rig.timeline, rig.visibility, Ids.PHOTO)
    assertThat(found).isInstanceOf(LinkedMedia.Found::class.java)
    val view = (found as LinkedMedia.Found).view
    assertThat(view.size).isEqualTo(1)
    assertThat(view.snapshot.idAt(view.snapshotIndex(0))).isEqualTo(Ids.PHOTO)
    assertThat(rig.visibility.maskCalls).isEqualTo(1)
  }

  @Test
  fun unNascostoNonSiApreMai() = runTest {
    // Ancora nell'istantanea (nascosto un attimo fa), ma il filtro finale lo vede.
    assertThat(resolveMediaLink(rig.timeline, rig.visibility, Ids.HIDDEN)).isEqualTo(LinkedMedia.Gone)
  }

  @Test
  fun seIlFiltroDeiNascostiSiRompeNonSiApreNiente() = runTest {
    assertThat(resolveMediaLink(rig.timeline, BrokenMask, Ids.PHOTO)).isEqualTo(LinkedMedia.Gone)
    val alwaysHidden = HiddenMask { ids -> ids.toSet() }
    assertThat(resolveMediaLink(rig.timeline, alwaysHidden, Ids.PHOTO)).isEqualTo(LinkedMedia.Gone)
  }

  @Test
  fun unMediaCheNonCeNonSiApreESenzaChiedereAlFiltro() = runTest {
    assertThat(resolveMediaLink(rig.timeline, rig.visibility, Ids.UNKNOWN)).isEqualTo(LinkedMedia.Gone)
    assertThat(rig.visibility.maskCalls).isEqualTo(0)
  }

  @Test
  fun aFreddoSiAspettaLIstantaneaPoiLaLibreriaSenzaAvviso() = runTest {
    val cold = MutableStateFlow<TimelineSnapshot?>(null)
    assertThat(resolveMediaLink(cold, rig.visibility, Ids.PHOTO, waitMs = MEDIA_LINK_SNAPSHOT_WAIT_MS)).isEqualTo(LinkedMedia.NotReady)
    // L'istantanea arriva: il media si apre.
    cold.value = rig.snapshot
    assertThat(resolveMediaLink(cold, rig.visibility, Ids.PHOTO)).isInstanceOf(LinkedMedia.Found::class.java)
  }
}
