package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.Context
import android.content.pm.ProviderInfo
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ai.bridge.BridgeProtocol
import dev.antigravity.fluidengine.ai.tools.ToolCard
import dev.antigravity.fluidengine.ai.tools.ToolOutput
import dev.antigravity.fluidengine.search.FluidSearchBridge
import dev.pampa.mycloudgallery.core.model.CellFlags
import dev.pampa.mycloudgallery.core.model.MediaKind
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R38 · MG-09 · Le schede `gallery/media` di `cerca_in_pampa` e `dettagli_media`: cliccabili verso `mycloudgallery://media/<id>`, valide per
 * `ToolCard.validated()`, coi soli fatti puliti del risultato. **Mai** per un Nascosto, con il filtro rotto, o con l'app bloccata / non pronta
 * (prima, durante o dopo le letture).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GalleryAiToolCardTest {

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private lateinit var rig: BridgeRig

  @Before
  fun setUp() {
    GalleryAiBridgePorts.reset()
    rig = BridgeRig()
    GalleryAiBridgePorts.install(context, rig.host)
  }

  @After
  fun tearDown() {
    GalleryAiBridgePorts.reset()
  }

  private fun run(tool: String, args: JsonObject): ToolOutput = runBlocking {
    checkNotNull(GalleryAiTools.registry.find(tool)) { "manca il tool $tool" }.run(args, TestContext)
  }

  private fun search(query: String = "firenze"): ToolOutput = run(FluidSearchBridge.ToolName, buildJsonObject { put("query", query) })

  private fun details(id: String): ToolOutput = run(GalleryAiTools.DetailsToolName, buildJsonObject { put("mediaId", id) })

  private fun ToolOutput.card(): ToolCard? = result?.card

  // --- La forma ---------------------------------------------------------------------------------------------------------------------------

  @Test
  fun lEngineAmmetteLaSchedaDellaGalleriaConLIndirizzoDeiMedia() {
    assertThat(AppGalleryAiHost.cardsSupported()).isTrue()
    assertThat(ToolCard.supportedCapabilities.supportsOpen("gallery", "media", MediaLinkUri.PREFIX)).isTrue()
  }

  @Test
  fun laRicercaProponeLaSchedaDelPrimoRisultatoCliccabile() {
    val card = checkNotNull(search().card()) { "manca la scheda" }
    assertThat(card.domain).isEqualTo("gallery")
    assertThat(card.view).isEqualTo("media")
    assertThat(card.version).isEqualTo(1)
    assertThat(card.open).isEqualTo(MediaLinkUri.of(Ids.PHOTO))
    assertThat(MediaLinkUri.parse(card.open)).isEqualTo(Ids.PHOTO)
    assertThat(card.validate()).isTrue()
    assertThat(card.validated()).isEqualTo(card)
    assertThat(card.fields["kind"]!!.jsonPrimitive.content).isEqualTo("photo")
    assertThat(card.fields["name"]!!.jsonPrimitive.content).isEqualTo("Foto del 12 marzo 2024")
    assertThat(card.fields["takenAt"]!!.jsonPrimitive.content).isEqualTo("2024-03-12T14:05:00Z")
    assertThat(card.fields["place"]!!.jsonPrimitive.content).isEqualTo("Firenze")
    assertThat(card.fields["favorite"]!!.jsonPrimitive.booleanOrNull).isFalse()
  }

  @Test
  fun iDettagliDiUnVideoHannoLaSchedaConLaDurata() {
    val card = checkNotNull(details(Ids.VIDEO.value).card())
    assertThat(card.open).isEqualTo(MediaLinkUri.of(Ids.VIDEO))
    assertThat(card.fields["kind"]!!.jsonPrimitive.content).isEqualTo("video")
    assertThat(card.fields["durationMs"]!!.jsonPrimitive.longOrNull).isEqualTo(32_000L)
    assertThat(card.validate()).isTrue()
  }

  @Test
  fun laSchedaNonPortaMaiTestoLettoPersoneOPercorsi() {
    val card = checkNotNull(details(Ids.PHOTO.value).card())
    val wire = card.fields.toString() + card.open
    for (forbidden in listOf("Scontrino", "Anna", "/storage", "content://", "file://", "smb://", ".jpg", "latitude", "longitude")) {
      assertThat(wire).doesNotContain(forbidden)
    }
    // Solo le chiavi ammesse da gallery/media.
    assertThat(card.fields.keys).containsNoneOf("text", "people", "uri", "path")
  }

  @Test
  fun unaDataStimataNonInventaUnOraNellaScheda() {
    rig = BridgeRig(cells = listOf(Cell(Ids.PHOTO, flags = CellFlags.ON_PHONE or CellFlags.DATE_ESTIMATED)), hidden = emptySet())
    GalleryAiBridgePorts.reset()
    GalleryAiBridgePorts.install(context, rig.host)
    val card = checkNotNull(details(Ids.PHOTO.value).card())
    assertThat(card.fields.containsKey("takenAt")).isFalse()
    assertThat(card.validate()).isTrue()
  }

  @Test
  fun laSchedaArrivaSulFiloDelProtocollo2() {
    val info = ProviderInfo().apply {
      authority = context.packageName + BridgeProtocol.AUTHORITY_SUFFIX
      packageName = context.packageName
      exported = true
    }
    val provider = Robolectric.buildContentProvider(SameSignerProvider::class.java).create(info).get()
    val request = JsonObject(
      BridgeProtocol.runRequest(FluidSearchBridge.ToolName, buildJsonObject { put("query", "firenze") }, confirmed = false, requestId = "r1", language = "it") +
        mapOf("protocol" to JsonPrimitive("2"), "capabilities" to JsonArray(listOf(JsonPrimitive(BridgeProtocol.CAP_TYPED_RESULTS)))),
    )
    val extras = Bundle().apply { putString(BridgeProtocol.KEY_JSON, request.toString()) }
    val out = provider.call(BridgeProtocol.METHOD_RUN, null, extras)
    val response = BridgeProtocol.json.parseToJsonElement(checkNotNull(out.getString(BridgeProtocol.KEY_JSON))).jsonObject
    val card = response["result"]!!.jsonObject["card"]!!.jsonObject
    assertThat(card["domain"]!!.jsonPrimitive.content).isEqualTo("gallery")
    assertThat(card["view"]!!.jsonPrimitive.content).isEqualTo("media")
    assertThat(card["open"]!!.jsonPrimitive.content).isEqualTo(MediaLinkUri.of(Ids.PHOTO))
    assertThat(response.toString()).doesNotContain(Ids.HIDDEN.value)
  }

  // --- I Nascosti -------------------------------------------------------------------------------------------------------------------------

  @Test
  fun unMediaDiventatoVideoSoloNellaLibreriaVivaNonPuoUscireComeFoto() {
    rig.live.value = snapshotOf(Cell(Ids.PHOTO, kind = MediaKind.VIDEO))
    assertThat(rig.host.isPhotoAllowedNow(Ids.PHOTO)).isFalse()
    assertThat(rig.host.isMediaAllowedNow(Ids.PHOTO)).isTrue()
  }

  @Test
  fun nascostaMentreSiComponeLaRisposta_sparisceDaTestoEntitaEScheda() {
    rig.onFreshness = { rig.forgetLive(Ids.PHOTO) }
    val found = search()
    assertThat(found.text).doesNotContain(Ids.PHOTO.value)
    assertThat(found.result?.data.toString()).doesNotContain(Ids.PHOTO.value)
    assertThat(found.result?.entities?.map { it.id }).containsExactly(Ids.VIDEO.value, Ids.NAS_ONLY.value).inOrder()
    assertThat(found.card()?.open).isEqualTo(MediaLinkUri.of(Ids.VIDEO))

    rig.live.value = rig.snapshot
    val detail = details(Ids.PHOTO.value)
    assertThat(detail.text).doesNotContain("Scontrino")
    assertThat(detail.text).doesNotContain(Ids.PHOTO.value)
    assertThat(detail.result?.data?.get("date")).isNull()
    assertThat(detail.result?.entities.orEmpty()).isEmpty()
    assertThat(detail.card()).isNull()
  }

  @Test
  fun unNascostoPrimoNellaRicercaNonDiventaMaiLaScheda() {
    rig.engine.hits = listOf(Ids.HIDDEN, Ids.VIDEO)
    val out = search()
    val card = checkNotNull(out.card())
    assertThat(card.open).isEqualTo(MediaLinkUri.of(Ids.VIDEO))
    assertThat(card.toString()).doesNotContain(Ids.HIDDEN.value)
  }

  @Test
  fun soloNascostiNellaRicercaNessunaScheda() {
    rig.engine.hits = listOf(Ids.HIDDEN)
    assertThat(search().card()).isNull()
  }

  @Test
  fun iDettagliDiUnNascostoNonHannoScheda() {
    assertThat(details(Ids.HIDDEN.value).card()).isNull()
    assertThat(details(Ids.UNKNOWN.value).card()).isNull()
  }

  @Test
  fun conIlFiltroDeiNascostiRottoNessunaScheda() {
    rig.mask = BrokenMask
    assertThat(search().card()).isNull()
    assertThat(details(Ids.PHOTO.value).card()).isNull()
  }

  // --- Il cancello --------------------------------------------------------------------------------------------------------------------------

  @Test
  fun conLAppBloccataONonProntaNessunaScheda() {
    for (decision in listOf(EntryDecision.NEEDS_UNLOCK, EntryDecision.NOT_READY, EntryDecision.STOPPED, EntryDecision.LOADING)) {
      rig.gate.decision = decision
      assertThat(search().card()).isNull()
      assertThat(details(Ids.PHOTO.value).card()).isNull()
    }
  }

  @Test
  fun bloccataDuranteLaRicercaNessunaScheda() {
    rig.engine.onSearch = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    assertThat(search().card()).isNull()
  }

  @Test
  fun bloccataDuranteIDettagliNessunaScheda() {
    rig.people.onNames = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    assertThat(details(Ids.PHOTO.value).card()).isNull()
  }

  @Test
  fun laSchedaSiRifiutaSeIlCancelloSiChiudeAlMomentoDiCostruirla() {
    val media = runBlocking { rig.host.describe(listOf(Ids.PHOTO), 0) }!!.single()
    assertThat(rig.host.cardOf(media)).isNotNull()
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    assertThat(rig.host.cardOf(media)).isNull()
  }

  @Test
  fun unVideoSenzaDurataOUnaFotoNonPortanoDurationMs() {
    rig = BridgeRig(
      cells = listOf(Cell(Ids.PHOTO), Cell(Ids.VIDEO, kind = MediaKind.VIDEO, durationMs = 0L)),
      hidden = emptySet(),
    )
    GalleryAiBridgePorts.reset()
    GalleryAiBridgePorts.install(context, rig.host)
    assertThat(details(Ids.PHOTO.value).card()!!.fields.containsKey("durationMs")).isFalse()
    val video = checkNotNull(details(Ids.VIDEO.value).card())
    assertThat(video.fields.containsKey("durationMs")).isFalse()
    assertThat(video.validate()).isTrue()
  }
}
