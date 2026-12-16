package dev.pampa.mycloudgallery.ai.bridge

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antigravity.fluidengine.ai.bridge.BridgeProtocol
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.ai.provider.ContentPart
import dev.antigravity.fluidengine.ai.tools.ToolOutcome
import dev.antigravity.fluidengine.ai.tools.ToolOutput
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaRequest
import dev.antigravity.fluidengine.search.FluidSearchBridge
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbContext
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbResult
import dev.pampa.mycloudgallery.core.imaging.contract.ThumbnailSource
import dev.pampa.mycloudgallery.core.library.contract.HiddenMask
import dev.pampa.mycloudgallery.core.library.contract.TimelineView
import dev.pampa.mycloudgallery.core.library.contract.ViewerItems
import dev.pampa.mycloudgallery.core.library.noop.EmptyTimelineView
import dev.pampa.mycloudgallery.core.model.MediaId
import dev.pampa.mycloudgallery.core.model.MediaRef
import dev.pampa.mycloudgallery.core.search.contract.SearchHitSource
import dev.pampa.mycloudgallery.feature.integrations.contract.EntryDecision
import dev.pampa.mycloudgallery.feature.integrations.share.IntegrationFileProvider
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Osserva le risorse vere create da FileProvider prima del secondo controllo. */
internal class ObservedIntegrationProvider : IntegrationFileProvider() {
  lateinit var descriptor: java.io.FileDescriptor
  lateinit var cursor: android.database.Cursor

  override fun openBackingFile(uri: Uri, mode: String) = super.openBackingFile(uri, mode).also {
    descriptor = checkNotNull(it).fileDescriptor
    check(descriptor.valid())
  }

  override fun queryBackingFile(
    uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?,
  ) = super.queryBackingFile(uri, projection, selection, selectionArgs, sortOrder).also {
    cursor = it
    check(!cursor.isClosed)
  }
}

/** Un chiamante firmato da altri (l'engine fa sostituire il confronto delle firme: il `PackageManager` di Robolectric dice sempre «uguali»). */
internal class ForeignSignerProvider : GalleryAiToolHostProvider() {
  override fun compareSignatures(callingUid: Int, ownUid: Int): Int = PackageManager.SIGNATURE_NO_MATCH
}

/** Un chiamante firmato come l'app (PampAI vera). */
internal class SameSignerProvider : GalleryAiToolHostProvider() {
  override fun compareSignatures(callingUid: Int, ownUid: Int): Int = PackageManager.SIGNATURE_MATCH
}

/** Ferma A sul filo di export e completa B mentre A ha gia' autorizzato la sua foto. */
internal class OverlappingProvider : GalleryAiToolHostProvider() {
  override fun compareSignatures(callingUid: Int, ownUid: Int) = PackageManager.SIGNATURE_MATCH
  var beforeAuthority: () -> Unit = {}
  var afterAuthority: () -> Unit = {}

  override fun partsAuthority(): String? {
    beforeAuthority()
    return super.partsAuthority().also { afterAuthority() }
  }
}

/** Wave B (M2): PampAI che risponde subito dalla pagina (protocollo 3), per provare il rilascio di «Chiedi ad Aria». */
private object QuietPampai : AskAriaPampai {
  override suspend fun check(): AiAssistStatus = AiAssistStatus(
    ready = true,
    tools = true,
    page = true,
    appConsent = AiAssistConsentState.Allowed,
    pageConsent = AiAssistConsentState.Allowed,
  )

  override fun ask(request: AiAssistRequest): Flow<AiAssistProgress> = flowOf(AiAssistProgress(text = "Dalla pagina.", done = true))

  override fun consentIntent(): Intent? = null

  override fun actionIntent(action: String): Intent? = null
}

/**
 * Fase 5B (R35): il ponte AI della galleria verso PampAI e «Cerca in Pampa». Chi puo' chiamare (la firma), il cancello d'ingresso **prima, dopo il
 * vettore e dopo la ricerca**, i Nascosti con il filtro finale che **fallisce chiuso**, le due forme dell'id dello spazio, l'indirizzo dei media, i
 * vettori prestati (tetti dell'engine), i dettagli puliti (mai percorsi o coordinate) e le foto JPEG senza EXIF, al piu' tre.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class GalleryAiToolHostProviderTest {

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
    forgetFileProviderRoots()
  }

  /**
   * `FileProvider` tiene le radici di ogni autorita' in una cache statica, costruita col `cacheDir` della prima prova che la usa; Robolectric da'
   * a ogni prova una cartella nuova, e la prova dopo non troverebbe piu' i suoi file (`getUriForFile` fallisce, nessuna revoca). Si svuota dopo
   * ogni prova, cosi' l'ordine delle prove non conta.
   */
  private fun forgetFileProviderRoots() {
    runCatching {
      val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
      val cache = field.get(null) as MutableMap<*, *>
      synchronized(cache) { cache.clear() }
    }
  }

  private fun <T : GalleryAiToolHostProvider> provider(type: Class<T>): T {
    val info = ProviderInfo().apply {
      authority = context.packageName + BridgeProtocol.AUTHORITY_SUFFIX
      packageName = context.packageName
      exported = true
    }
    return Robolectric.buildContentProvider(type).create(info).get()
  }

  private fun call(provider: GalleryAiToolHostProvider, method: String, json: JsonObject? = null): JsonObject {
    val extras = Bundle().apply { json?.let { putString(BridgeProtocol.KEY_JSON, it.toString()) } }
    val out = provider.call(method, null, extras)
    return BridgeProtocol.json.parseToJsonElement(checkNotNull(out.getString(BridgeProtocol.KEY_JSON))).jsonObject
  }

  private fun run(tool: String, args: JsonObject): ToolOutput = runBlocking {
    val found = checkNotNull(GalleryAiTools.registry.find(tool)) { "manca il tool $tool" }
    found.run(args, TestContext)
  }

  private fun search(query: String = "firenze", extra: JsonObject.() -> JsonObject = { this }): ToolOutput =
    run(FluidSearchBridge.ToolName, buildJsonObject { put("query", query) }.extra())

  private fun ToolOutput.data(): JsonObject = checkNotNull(result?.data) { "manca il risultato tipizzato" }

  private fun JsonObject.hitIds(): List<String> = this["hits"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }

  private fun JsonObject.locked(): Boolean = this["locked"]!!.jsonPrimitive.booleanOrNull == true

  private fun JsonObject.withArg(key: String, value: String): JsonObject = JsonObject(this + (key to JsonPrimitive(value)))

  // --- Chi puo' chiamare ----------------------------------------------------------------------------------------------------------------

  @Test
  fun unChiamanteConUnAltraFirmaRiceveSecurityException() {
    val foreign = provider(ForeignSignerProvider::class.java)
    for (method in listOf(BridgeProtocol.METHOD_CATALOG, BridgeProtocol.METHOD_READY, BridgeProtocol.METHOD_RUN, BridgeProtocol.METHOD_NEGOTIATE)) {
      assertThrows(SecurityException::class.java) { foreign.call(method, null, Bundle()) }
      assertThrows(SecurityException::class.java) { foreign.call(context.packageName + BridgeProtocol.AUTHORITY_SUFFIX, method, null, Bundle()) }
    }
    // Nessun tool e' partito: il motore di ricerca non e' stato toccato.
    assertThat(rig.engine.calls).isEqualTo(0)
  }

  @Test
  fun ilCatalogoEspostoHaIQuattroToolInSolaLetturaColDominioDellaGalleria() {
    val catalog = call(provider(SameSignerProvider::class.java), BridgeProtocol.METHOD_CATALOG)
    assertThat(catalog["domain"]!!.jsonPrimitive.content).isEqualTo("galleria")
    // Nessun vocabolario: nomi di persone e luoghi non escono per la voce.
    assertThat(catalog["vocabulary"]!!.jsonArray).isEmpty()
    val tools = catalog["tools"]!!.jsonArray.map { it.jsonObject }
    assertThat(tools.map { it["name"]!!.jsonPrimitive.content })
      .containsExactly(FluidSearchBridge.ToolName, FluidSearchBridge.EmbedToolName, GalleryAiTools.DetailsToolName, GalleryAiTools.LookToolName)
    for (tool in tools) {
      assertThat(tool["action"]!!.jsonPrimitive.booleanOrNull).isFalse()
      assertThat(tool["needsConfirmation"]!!.jsonPrimitive.booleanOrNull).isFalse()
    }
  }

  @Test
  fun conLAppBloccataLOspiteEProntoEIToolDiconoBloccata() {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val ready = call(provider(SameSignerProvider::class.java), BridgeProtocol.METHOD_READY)
    assertThat(ready["ready"]!!.jsonPrimitive.booleanOrNull).isTrue()
    // Senza il ponte installato (azzeramento, processo che parte) invece no.
    GalleryAiBridgePorts.reset()
    val notInstalled = call(provider(SameSignerProvider::class.java), BridgeProtocol.METHOD_READY)
    assertThat(notInstalled["ready"]!!.jsonPrimitive.booleanOrNull).isFalse()
  }

  @Test
  fun laRicercaPassaDalProviderConIRisultatiTipizzatiDelProtocollo2() {
    val request = JsonObject(
      BridgeProtocol.runRequest(FluidSearchBridge.ToolName, buildJsonObject { put("query", "firenze") }, confirmed = false, requestId = "r1", language = "it") +
        mapOf("protocol" to JsonPrimitive("2"), "capabilities" to JsonArray(listOf(JsonPrimitive(BridgeProtocol.CAP_TYPED_RESULTS)))),
    )
    val response = call(provider(SameSignerProvider::class.java), BridgeProtocol.METHOD_RUN, request)
    assertThat(response["error"]).isNull()
    assertThat(response["text"]!!.jsonPrimitive.content).contains("risultati")
    assertThat(response["result"]).isNotNull()
    // Il nascosto non c'e' nemmeno nel testo per il modello.
    assertThat(response.toString()).doesNotContain(Ids.HIDDEN.value)
  }

  // --- cerca_in_pampa: il cancello -------------------------------------------------------------------------------------------------------

  @Test
  fun bloccataPrimaDiTuttoRispondeLockedSenzaCercare() {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val out = search()
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.COMPLETED)
    assertThat(out.data().locked()).isTrue()
    assertThat(out.data().hitIds()).isEmpty()
    assertThat(out.data()["total"]!!.jsonPrimitive.intOrNull).isEqualTo(0)
    assertThat(rig.engine.calls).isEqualTo(0)
    assertThat(out.text).isEqualTo(AppGalleryAiHost.LOCKED_TEXT)
  }

  @Test
  fun bloccataDopoIlVettoreNonCerca() {
    // Il primo sguardo lascia passare; il secondo (dopo il vettore della domanda) trova l'app bloccata.
    rig.gate.script = ArrayDeque(listOf(EntryDecision.ALLOWED, EntryDecision.NEEDS_UNLOCK))
    val vector = GalleryAiSpace.encode(FloatArray(GalleryAiSpace.Dimensions) { 0.5f })
    val out = search { withArg("meaning", vector).withArg("space", "embeddinggemma2-float-v1") }
    assertThat(out.data().locked()).isTrue()
    assertThat(out.data().hitIds()).isEmpty()
    assertThat(rig.engine.calls).isEqualTo(0)
  }

  @Test
  fun bloccataDuranteLaRicercaNonRestituisceRisultati() {
    rig.engine.onSearch = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    val out = search()
    assertThat(rig.engine.calls).isEqualTo(1)
    assertThat(out.data().locked()).isTrue()
    assertThat(out.data().hitIds()).isEmpty()
    assertThat(out.text).doesNotContain(Ids.PHOTO.value)
  }

  @Test
  fun nonProntaOFermataNonRispondeConIDatiNeDiceBloccata() {
    for (decision in listOf(EntryDecision.NOT_READY, EntryDecision.STOPPED, EntryDecision.LOADING)) {
      rig.gate.decision = decision
      val out = search()
      assertThat(out.data().locked()).isFalse()
      assertThat(out.data().hitIds()).isEmpty()
    }
    assertThat(rig.engine.calls).isEqualTo(0)
  }

  // --- cerca_in_pampa: i Nascosti -------------------------------------------------------------------------------------------------------

  @Test
  fun unNascostoNonEsceMaiNemmenoSeLaRicercaLoRestituisce() {
    val out = search()
    val ids = out.data().hitIds()
    assertThat(ids).containsExactly(Ids.PHOTO.value, Ids.VIDEO.value, Ids.NAS_ONLY.value).inOrder()
    assertThat(out.data().toString()).doesNotContain(Ids.HIDDEN.value)
    assertThat(out.text).doesNotContain(Ids.HIDDEN.value)
    // Il filtro finale e' stato chiesto davvero.
    assertThat(rig.visibility.maskCalls).isGreaterThan(0)
  }

  @Test
  fun seIlFiltroDeiNascostiSiRompeNonEsceNiente() {
    rig.mask = BrokenMask
    val out = search()
    assertThat(out.data().hitIds()).isEmpty()
    assertThat(out.data()["total"]!!.jsonPrimitive.intOrNull).isEqualTo(0)
    assertThat(out.text).doesNotContain(Ids.PHOTO.value)
  }

  @Test
  fun unRisultatoFuoriDallaLibreriaVisibileNonEsce() {
    rig.engine.hits = listOf(Ids.UNKNOWN, Ids.PHOTO)
    assertThat(search().data().hitIds()).containsExactly(Ids.PHOTO.value)
  }

  @Test
  fun iTipiChiestiFiltranoIRisultati() {
    val videos = search { JsonObject(this + ("kinds" to JsonArray(listOf(JsonPrimitive("video"))))) }
    assertThat(videos.data().hitIds()).containsExactly(Ids.VIDEO.value)
    val unknownKind = search { JsonObject(this + ("kinds" to JsonArray(listOf(JsonPrimitive("note"))))) }
    assertThat(unknownKind.data().hitIds()).isEmpty()
    assertThat(rig.engine.calls).isEqualTo(1)
  }

  // --- cerca_in_pampa: lo spazio e il vettore --------------------------------------------------------------------------------------------

  @Test
  fun leDueFormeDellIdDelloSpazioUsanoIlVettoreDelChiamante() {
    val vector = FloatArray(GalleryAiSpace.Dimensions) { it / 1000f }
    val expectedUnit = checkNotNull(GalleryAiSpace.unit(vector))
    val encoded = GalleryAiSpace.encode(vector)
    for (space in listOf("embeddinggemma2-float-v1", "embeddinggemma2_float_v1", "embeddinggemma2-float-v1/768", " EMBEDDINGGEMMA2_FLOAT_V1/768 ")) {
      val before = rig.engine.vectorCalls
      val out = search { withArg("meaning", encoded).withArg("space", space) }
      assertThat(rig.engine.vectorCalls).isEqualTo(before + 1)
      assertThat(rig.engine.lastVector?.toList()).isEqualTo(expectedUnit.toList())
      assertThat(out.data()["meaning"]!!.jsonPrimitive.booleanOrNull).isTrue()
    }
    assertThat(rig.engine.plainCalls).isEqualTo(0)
  }

  @Test
  fun unVettoreDiUnAltroSpazioODiUnAltraMisuraNonSiUsa() {
    val good = GalleryAiSpace.encode(FloatArray(GalleryAiSpace.Dimensions) { 0.1f })
    val short = GalleryAiSpace.encode(FloatArray(256) { 0.1f })
    val notFinite = GalleryAiSpace.encode(FloatArray(GalleryAiSpace.Dimensions) { if (it == 3) Float.NaN else 0.1f })
    val allZero = GalleryAiSpace.encode(FloatArray(GalleryAiSpace.Dimensions))
    val cases = listOf(
      good to "altro-modello-v1",
      good to "embeddinggemma2-float-v1/256",
      good to "",
      short to "embeddinggemma2-float-v1",
      notFinite to "embeddinggemma2-float-v1",
      allZero to "embeddinggemma2-float-v1",
      "non e' base64!!" to "embeddinggemma2-float-v1",
    )
    for ((meaning, space) in cases) {
      val out = search { withArg("meaning", meaning).withArg("space", space) }
      assertThat(out.data()["meaning"]!!.jsonPrimitive.booleanOrNull).isFalse()
    }
    // Senza spazio dichiarato il vettore non si usa.
    val noSpace = search { withArg("meaning", good) }
    assertThat(noSpace.data()["meaning"]!!.jsonPrimitive.booleanOrNull).isFalse()
    assertThat(rig.engine.vectorCalls).isEqualTo(0)
    assertThat(rig.engine.plainCalls).isEqualTo(cases.size + 1)
  }

  @Test
  fun iFlagByWordsEByMeaningRiflettonoIContributiRealiDellaRicerca() {
    rig.engine.usedMeaningOverride = true
    rig.engine.hitSources = mapOf(
      Ids.PHOTO to SearchHitSource(byWords = false, byMeaning = true),
      Ids.VIDEO to SearchHitSource(byWords = true, byMeaning = false),
      Ids.NAS_ONLY to SearchHitSource(byWords = true, byMeaning = true),
    )
    val data = search().data()
    assertThat(data["meaning"]!!.jsonPrimitive.booleanOrNull).isTrue()
    val byId = data["hits"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject }
    assertThat(byId[Ids.PHOTO.value]!!["byWords"]!!.jsonPrimitive.booleanOrNull).isFalse()
    assertThat(byId[Ids.PHOTO.value]!!["byMeaning"]!!.jsonPrimitive.booleanOrNull).isTrue()
    assertThat(byId[Ids.VIDEO.value]!!["byWords"]!!.jsonPrimitive.booleanOrNull).isTrue()
    assertThat(byId[Ids.VIDEO.value]!!["byMeaning"]!!.jsonPrimitive.booleanOrNull).isFalse()
    assertThat(byId[Ids.NAS_ONLY.value]!!["byWords"]!!.jsonPrimitive.booleanOrNull).isTrue()
    assertThat(byId[Ids.NAS_ONLY.value]!!["byMeaning"]!!.jsonPrimitive.booleanOrNull).isTrue()
  }

  // --- cerca_in_pampa: il formato e l'indirizzo ------------------------------------------------------------------------------------------

  @Test
  fun ogniRisultatoHaLIndirizzoDelMediaENienteDiSensibile() {
    val data = search().data()
    assertThat(data["format"]!!.jsonPrimitive.intOrNull).isEqualTo(1)
    val hits = data["hits"]!!.jsonArray.map { it.jsonObject }
    for (hit in hits) {
      val id = hit["id"]!!.jsonPrimitive.content
      assertThat(hit["link"]!!.jsonPrimitive.content).isEqualTo("mycloudgallery://media/$id")
      assertThat(MediaLinkUri.parse(hit["link"]!!.jsonPrimitive.content)).isEqualTo(MediaId(id))
    }
    val photo = hits.first { it["id"]!!.jsonPrimitive.content == Ids.PHOTO.value }
    assertThat(photo["kind"]!!.jsonPrimitive.content).isEqualTo("photo")
    assertThat(photo["title"]!!.jsonPrimitive.content).isEqualTo("12 marzo 2024")
    assertThat(photo["snippet"]!!.jsonPrimitive.content).contains("Firenze")
    val video = hits.first { it["id"]!!.jsonPrimitive.content == Ids.VIDEO.value }
    assertThat(video["kind"]!!.jsonPrimitive.content).isEqualTo("video")
    assertThat(video["snippet"]!!.jsonPrimitive.content).contains("0:32")
    assertNothingSensitive(data.toString())
  }

  @Test
  fun unaDomandaVuotaNonCerca() {
    val out = search(query = "   ")
    assertThat(out.data().hitIds()).isEmpty()
    assertThat(rig.engine.calls).isEqualTo(0)
  }

  // --- vettori_del_testo -----------------------------------------------------------------------------------------------------------------

  @Test
  fun iVettoriDelTestoSonoDelloSpazioDellEngineANorma1() {
    val out = run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { add(JsonPrimitive("il mare")); add(JsonPrimitive("la montagna")) } })
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.COMPLETED)
    val data = out.data()
    assertThat(data["space"]!!.jsonPrimitive.content).isEqualTo("embeddinggemma2-float-v1")
    assertThat(data["dimensions"]!!.jsonPrimitive.intOrNull).isEqualTo(768)
    val vectors = data["vectors"]!!.jsonArray.map { checkNotNull(GalleryAiSpace.decode(it.jsonPrimitive.content)) }
    assertThat(vectors).hasSize(2)
    for (v in vectors) {
      val norm = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() })
      assertThat(norm).isWithin(1e-4).of(1.0)
    }
  }

  @Test
  fun iVettoriRispettanoITettiDellEngine() {
    // Al piu' 32 testi: con di piu' nessun vettore e nessun calcolo.
    val tooMany = run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { repeat(FluidSearchBridge.MaxEmbedTexts + 1) { add(JsonPrimitive("t$it")) } } })
    assertThat(tooMany.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(rig.embedding.lengths).isEmpty()
    // Un testo oltre 4096 caratteri arriva al modello tagliato.
    val long = "a".repeat(5_000)
    val clipped = run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { add(JsonPrimitive(long)) } })
    assertThat(clipped.result?.outcome).isEqualTo(ToolOutcome.COMPLETED)
    assertThat(rig.embedding.lengths).containsExactly(4_096)
    // Esattamente 32 testi passano.
    val ok = run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { repeat(FluidSearchBridge.MaxEmbedTexts) { add(JsonPrimitive("t$it")) } } })
    assertThat(ok.data()["vectors"]!!.jsonArray).hasSize(FluidSearchBridge.MaxEmbedTexts)
  }

  @Test
  fun senzaModelloIVettoriFallisconoSenzaInventareNiente() {
    rig.embedding.available = false
    val out = runCatching { run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { add(JsonPrimitive("il mare")) } }) }
    // L'ospite trasforma l'eccezione in «ha fallito» (`AiToolHostProvider.execute`): qui arriva l'eccezione, mai un vettore.
    assertThat(out.isFailure || out.getOrNull()?.result?.outcome == ToolOutcome.ERROR).isTrue()
  }

  @Test
  fun vettoriDelTestoRifiutaConAppLockPrimaEDuranteIlBatch() {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val before = runCatching { run(FluidSearchBridge.EmbedToolName, buildJsonObject { putJsonArray("texts") { add(JsonPrimitive("il mare")) } }) }
    assertThat(before.isFailure).isTrue()
    assertThat(rig.embedding.lengths).isEmpty()

    rig.gate.decision = EntryDecision.ALLOWED
    rig.embedding.onVector = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    val midBatch = runCatching {
      run(
        FluidSearchBridge.EmbedToolName,
        buildJsonObject { putJsonArray("texts") { add(JsonPrimitive("primo")); add(JsonPrimitive("secondo")) } },
      )
    }
    assertThat(midBatch.isFailure).isTrue()
    // Il blocco scatta dopo il primo testo: il secondo non viene calcolato e l'intero batch viene scartato.
    assertThat(rig.embedding.lengths).containsExactly("primo".length)
  }

  // --- dettagli_media --------------------------------------------------------------------------------------------------------------------

  private fun details(id: String): ToolOutput = run(GalleryAiTools.DetailsToolName, buildJsonObject { put("mediaId", id) })

  @Test
  fun iDettagliSonoPulitiConIlTestoLettoMarcatoNonFidato() {
    val out = details(Ids.PHOTO.value)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.COMPLETED)
    val data = out.data()
    assertThat(data["kind"]!!.jsonPrimitive.content).isEqualTo("photo")
    assertThat(data["date"]!!.jsonPrimitive.content).isEqualTo("12 marzo 2024")
    assertThat(data["time"]!!.jsonPrimitive.content).isEqualTo("14:05")
    assertThat(data["place"]!!.jsonPrimitive.content).isEqualTo("Firenze")
    assertThat(data["people"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly("Anna")
    // Il carattere di controllo se n'e' andato, gli spazi si sono compattati; il testo e' marcato come contenuto della foto, non fidato.
    assertThat(data["text"]!!.jsonPrimitive.content).isEqualTo("Scontrino TOTALE 12,50")
    assertThat(data["textUntrusted"]!!.jsonPrimitive.booleanOrNull).isTrue()
    assertThat(data["link"]!!.jsonPrimitive.content).isEqualTo(MediaLinkUri.of(Ids.PHOTO))
    assertThat(out.text).contains(AppGalleryAiHost.UNTRUSTED_TEXT_HEADER)
    assertNothingSensitive(out.text + data.toString())
  }

  @Test
  fun iDettagliAccettanoAncheLIndirizzoELeMaiuscole() {
    assertThat(details(MediaLinkUri.of(Ids.VIDEO)).data()["kind"]!!.jsonPrimitive.content).isEqualTo("video")
    assertThat(details(Ids.PHOTO.value.uppercase()).data()["id"]!!.jsonPrimitive.content).isEqualTo(Ids.PHOTO.value)
  }

  @Test
  fun iDettagliSonoBloccatiConLAppBloccata() {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val out = details(Ids.PHOTO.value)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(out.result?.error?.code).isEqualTo("locked")
    assertThat(out.text).doesNotContain("Firenze")
    assertThat(rig.people.calls).isEqualTo(0)
    assertThat(rig.texts.calls).isEqualTo(0)
  }

  @Test
  fun bloccataDuranteLaLetturaDeiDettagliNonEsceNiente() {
    // Blocco durante people.names(): l'OCR non parte nemmeno e nessun dato esce.
    rig.people.onNames = { rig.gate.decision = EntryDecision.NEEDS_UNLOCK }
    val out = details(Ids.PHOTO.value)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(out.result?.error?.code).isEqualTo("locked")
    assertThat(rig.texts.calls).isEqualTo(0)
    assertThat(out.text).doesNotContain("Scontrino")
    assertThat(out.text).doesNotContain("Anna")
  }

  @Test
  fun bloccataDuranteIlFiltroFinaleDeiNascostiNonRestituisceNomiNeOcr() {
    // Blocco che scatta durante l'ULTIMA chiamata sospensiva a HiddenMask in describe().
    var maskCalls = 0
    rig.mask = HiddenMask { _ ->
      maskCalls++
      if (maskCalls == 2) rig.gate.decision = EntryDecision.NEEDS_UNLOCK
      emptySet()
    }
    val out = details(Ids.PHOTO.value)
    assertThat(maskCalls).isEqualTo(2)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(out.result?.error?.code).isEqualTo("locked")
    assertThat(out.text).doesNotContain("Scontrino")
    assertThat(out.text).doesNotContain("Anna")
    assertThat(out.text).doesNotContain("Firenze")
  }

  @Test
  fun unNascostoOUnFiltroRottoNonHannoDettagliENonSiDicePerche() {
    val hidden = details(Ids.HIDDEN.value)
    assertThat(hidden.result?.error?.code).isEqualTo("not_found")
    rig.mask = BrokenMask
    val broken = details(Ids.PHOTO.value)
    assertThat(broken.result?.error?.code).isEqualTo("not_found")
    assertThat(broken.text).doesNotContain("Firenze")
    val unknown = details(Ids.UNKNOWN.value)
    assertThat(unknown.result?.error?.code).isEqualTo("not_found")
    // Stessa risposta per «nascosto» e «non c'e'».
    assertThat(hidden.text).isEqualTo(unknown.text)
  }

  @Test
  fun unIdNonValidoNonArrivaAllaGalleria() {
    for (bad in listOf("../../etc/passwd", "1111", "mycloudgallery://media/../x", "content://media/external/images/1", "")) {
      assertThat(details(bad).result?.outcome).isEqualTo(ToolOutcome.ERROR)
    }
    assertThat(rig.people.calls).isEqualTo(0)
  }

  // --- guarda_foto -----------------------------------------------------------------------------------------------------------------------

  private fun look(vararg ids: String): ToolOutput =
    run(GalleryAiTools.LookToolName, buildJsonObject { putJsonArray("mediaIds") { ids.forEach { add(JsonPrimitive(it)) } } })

  @Test
  fun guardaFotoDaUnJpegRidottoSenzaExif() {
    val out = look(Ids.PHOTO.value)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.COMPLETED)
    val image = out.parts.single() as ContentPart.Image
    assertThat(image.mime).isEqualTo("image/jpeg")
    val bytes = image.bytes
    // L'inizio di un JPEG, e nessun blocco APP1 «Exif»: niente posizione, data originale o telefono.
    assertThat(bytes[0]).isEqualTo(0xFF.toByte())
    assertThat(bytes[1]).isEqualTo(0xD8.toByte())
    assertThat(indexOf(bytes, "Exif".toByteArray() + byteArrayOf(0, 0))).isEqualTo(-1)
    assertThat(indexOf(bytes, byteArrayOf(0xFF.toByte(), 0xE1.toByte()))).isEqualTo(-1)
    val decoded = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    assertThat(maxOf(decoded.width, decoded.height)).isEqualTo(AppGalleryAiHost.MAX_SIDE)
    assertThat(decoded.width).isEqualTo(1_280)
    assertThat(decoded.height).isEqualTo(960)
  }

  @Test
  fun guardaFotoNonLeggeUnByteDiUnNascostoODiUnMediaSconosciuto() {
    val out = look(Ids.PHOTO.value, Ids.HIDDEN.value, Ids.UNKNOWN.value)
    assertThat(out.parts).hasSize(1)
    assertThat(rig.frames.asked).containsExactly(Ids.PHOTO)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.PARTIAL)
    val results = out.data()["photos"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["result"]!!.jsonPrimitive.content }
    assertThat(results[Ids.HIDDEN.value]).isEqualTo(AppGalleryAiHost.OUTCOME_NOT_AVAILABLE)
    assertThat(results[Ids.UNKNOWN.value]).isEqualTo(AppGalleryAiHost.OUTCOME_NOT_AVAILABLE)
  }

  @Test
  fun conIlFiltroRottoNessunaFotoSiLegge() {
    rig.mask = BrokenMask
    val out = look(Ids.PHOTO.value, Ids.VIDEO.value)
    assertThat(out.parts).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
  }

  @Test
  fun unNascostoNelFrattempoPerdeLaSuaImmagine() {
    // Il media e' visibile al primo filtro e viene nascosto mentre si decodifica: il secondo filtro lo toglie.
    var first = true
    rig.mask = HiddenMask { ids ->
      if (first) {
        first = false
        emptySet()
      } else {
        ids.filter { it == Ids.PHOTO }.toSet()
      }
    }
    val out = look(Ids.PHOTO.value)
    assertThat(out.parts).isEmpty()
    assertThat(rig.frames.asked).containsExactly(Ids.PHOTO)
  }

  @Test
  fun b3_guardaFotoConSoloForgetLiveDuranteLaDecodifica_nonRestituisceIlJpeg() {
    // Sequenza reale di «Nascondi»: l'istantanea viva perde la foto prima del catalogo; maschera e Libreria visibile la mostrano ancora.
    rig.frames.onFrame = { rig.forgetLive(Ids.PHOTO) }
    val out = look(Ids.PHOTO.value)
    assertThat(rig.frames.asked).containsExactly(Ids.PHOTO)
    assertThat(out.parts).isEmpty()
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    val results = out.data()["photos"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["result"]!!.jsonPrimitive.content }
    assertThat(results[Ids.PHOTO.value]).isEqualTo(AppGalleryAiHost.OUTCOME_NOT_AVAILABLE)
  }

  @Test
  fun guardaFotoConLAppBloccataNonLeggeNiente() {
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    val out = look(Ids.PHOTO.value)
    assertThat(out.parts).isEmpty()
    assertThat(out.result?.error?.code).isEqualTo("locked")
    assertThat(rig.frames.asked).isEmpty()
  }

  @Test
  fun guardaFotoRispettaIlTettoDiTreFoto() {
    val out = look(Ids.PHOTO.value, Ids.VIDEO.value, Ids.NAS_ONLY.value, Ids.UNKNOWN.value)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(out.parts).isEmpty()
    assertThat(rig.frames.asked).isEmpty()
  }

  @Test
  fun unSoloNasIrraggiungibileSiDiceSenzaRompereLaRisposta() {
    val out = look(Ids.PHOTO.value, Ids.VIDEO.value, Ids.NAS_ONLY.value)
    assertThat(out.parts).hasSize(2)
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.PARTIAL)
    val results = out.data()["photos"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["result"]!!.jsonPrimitive.content }
    assertThat(results[Ids.NAS_ONLY.value]).isEqualTo(AppGalleryAiHost.OUTCOME_UNREADABLE)
    assertThat(out.text).contains("non leggibile")
  }

  @Test
  fun guardaFotoAccettaAncheUnSoloMediaId() {
    val out = run(GalleryAiTools.LookToolName, buildJsonObject { put("mediaId", Ids.VIDEO.value) })
    assertThat(out.parts).hasSize(1)
  }

  @Test
  fun frameOfUsaSempreThumbContextAheadENonApreOriginaliNas(): Unit = runBlocking {
    val seenContexts = mutableListOf<Boolean>()
    val nasRef = MediaRef.Nas(locationId = 1L, contentKey = 42L, mime = "image/jpeg")
    val items = object : ViewerItems {
      override val view: StateFlow<TimelineView> = MutableStateFlow(EmptyTimelineView())
      override fun ref(id: MediaId): MediaRef = nasRef
      override fun refOrNull(id: MediaId): MediaRef? = if (id == Ids.NAS_ONLY) nasRef else null
    }
    val source = object : ThumbnailSource {
      override suspend fun load(ref: MediaRef, px: Int, cancel: CancellationSignal): Bitmap? {
        error("frameOf non deve chiamare load() con ThumbContext.Visible")
      }

      override suspend fun loadResult(ref: MediaRef, px: Int, cancel: CancellationSignal, context: ThumbContext): ThumbResult? {
        seenContexts += context.isVisible()
        return ThumbResult.Deferred
      }
    }
    val bmp = GalleryAiBridgeWiring.frameOf(items, source, Ids.NAS_ONLY, AppGalleryAiHost.MAX_SIDE)
    assertThat(bmp).isNull()
    assertThat(seenContexts).containsExactly(false)
  }

  @Test
  fun revocaEBloccoRevocanoIGrantUriECancellanoICacheFileEBloccanoPartsAuthority() {
    val revoked = mutableListOf<Pair<Uri, Int>>()
    GalleryAiBridgePorts.uriRevokerForTest = { _, uri, flags -> revoked += uri to flags }

    val partDir = File(File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR), "req-1").apply { mkdirs() }
    val partFile = File(partDir, "immagine-0.jpg").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) }
    assertThat(partFile.exists()).isTrue()

    // onLocked(): revoca il grant URI e cancella il file; se il cancello e' chiuso anche partsAuthority() diventa null.
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    GalleryAiBridgePorts.onLocked()
    assertThat(partFile.exists()).isFalse()
    assertThat(partDir.exists()).isFalse()
    assertThat(revoked).hasSize(1)
    assertThat(revoked.single().second).isEqualTo(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    assertThat(provider(SameSignerProvider::class.java).partsAuthority()).isNull()

    // Se revoke() scatta durante la decodifica in guarda_foto, LookTool scarta le parti prima di export().
    rig.gate.decision = EntryDecision.ALLOWED
    GalleryAiBridgePorts.install(context, rig.host)
    rig.frames.onFrame = { GalleryAiBridgePorts.revoke() }
    val out = look(Ids.PHOTO.value)
    assertThat(out.parts).isEmpty()
    assertThat(out.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(provider(SameSignerProvider::class.java).partsAuthority()).isNull()
  }

  private fun export(host: GalleryAiToolHostProvider, id: MediaId, requestId: String): List<Uri> {
    val request = BridgeProtocol.runRequest(
      GalleryAiTools.LookToolName, buildJsonObject { put("mediaId", id.value) }, confirmed = false, requestId = requestId, language = "it",
    )
    val extras = Bundle().apply { putString(BridgeProtocol.KEY_JSON, request.toString()) }
    val result = host.call(context.packageName + BridgeProtocol.AUTHORITY_SUFFIX, BridgeProtocol.METHOD_RUN, null, extras)
    val json = checkNotNull(BridgeProtocol.parse(result.getString(BridgeProtocol.KEY_JSON)))
    return json.getValue("parts").jsonArray.map { Uri.parse(it.jsonObject.getValue("uri").jsonPrimitive.content) }
  }

  @Test
  fun dueExportSovrappostiConIdUgualiONormalizzatiNonScambianoFotoEVideo() {
    val host = provider(OverlappingProvider::class.java)
    for (second in listOf("a/b", "a?b")) {
      rig.live.value = rig.snapshot
      lateinit var video: Uri
      host.afterAuthority = {
        host.afterAuthority = {}
        video = export(host, Ids.VIDEO, second).single()
        rig.forgetLive(Ids.PHOTO)
      }
      // A scrive in ritardo, dopo B. L'autorizzazione di B non deve aprire il file di A.
      val photo = export(host, Ids.PHOTO, "a/b").single()
      assertThat(photo).isNotEqualTo(video)
      assertThat(GalleryAiBridgePorts.allowAiBridgeUri(photo)).isFalse()
      assertThat(GalleryAiBridgePorts.allowAiBridgeUri(video)).isTrue()
    }
  }

  @Test
  fun unAltroExportValidoNonAutorizzaIlJpegRevocatoPrimaDiPartsAuthority() {
    val host = provider(OverlappingProvider::class.java)
    val video = export(host, Ids.VIDEO, "video").single()
    host.beforeAuthority = { rig.forgetLive(Ids.PHOTO) }
    assertThat(export(host, Ids.PHOTO, "foto")).isEmpty()
    assertThat(GalleryAiBridgePorts.allowAiBridgeUri(video)).isTrue()
    assertThat(host.partsAuthority()).isNull()
  }

  @Test
  fun neLaVisibilitaNeLaRevocaDeiGrantTrattengonoIlLucchettoDelleAutorizzazioni() {
    val lock = GalleryAiBridgePorts::class.java.getDeclaredField("partsLock").apply { isAccessible = true }.get(GalleryAiBridgePorts)
    val checks = mutableListOf<Boolean>()
    rig.signal.onResolve = { checks += Thread.holdsLock(lock) }
    assertThat(look(Ids.PHOTO.value).parts).hasSize(1)
    assertThat(GalleryAiBridgePorts.isExportAllowed(TestContext.call.requestId)).isTrue()
    assertThat(checks).isNotEmpty()
    assertThat(checks).doesNotContain(true)
    val grants = mutableListOf<Boolean>()
    GalleryAiBridgePorts.uriRevokerForTest = { _, _, _ -> grants += Thread.holdsLock(lock) }
    File(context.cacheDir, "ai-bridge/prova/immagine-0.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
    GalleryAiBridgePorts.onLocked()
    assertThat(grants).containsExactly(false)
  }

  @Test
  fun unBloccoDuranteLaRisoluzioneDellaVisibilitaAnnullaIlPermessoGiaLetto() {
    assertThat(look(Ids.PHOTO.value).parts).hasSize(1)
    rig.signal.onResolve = { GalleryAiBridgePorts.onLocked() }
    assertThat(GalleryAiBridgePorts.isExportAllowed(TestContext.call.requestId)).isFalse()
  }

  @Test
  fun ancheUnaConsegnaSenzaCartellaScade() {
    assertThat(look(Ids.PHOTO.value).parts).hasSize(1)
    val uri = Uri.parse("content://${context.packageName}.integrations.files/ai-bridge/prova/immagine-0.jpg")
    assertThat(GalleryAiBridgePorts.allowAiBridgeUri(uri)).isTrue()
    val now = System.currentTimeMillis()
    GalleryAiBridgePorts.releaseExpiredParts(now + GalleryAiBridgePorts.PARTS_KEEP_MS + 1L)
    assertThat(GalleryAiBridgePorts.allowAiBridgeUri(uri)).isFalse()
  }

  @Test
  fun unaRevocaTraControlloEAperturaNegaFileCursoreETipo() {
    val authority = context.packageName + GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX
    val fp = Robolectric.buildContentProvider(ObservedIntegrationProvider::class.java).create(ProviderInfo().apply {
      this.authority = authority
      packageName = context.packageName
      grantUriPermissions = true
    }).get()
    val file = File(context.cacheDir, "ai-bridge/prova/immagine-0.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
    val uri = FileProvider.getUriForFile(context, authority, file)
    var checks = 0
    var denied = 0
    IntegrationFileProvider.onAiBridgeDenied = { denied++ }
    IntegrationFileProvider.aiBridgeGate = dev.pampa.mycloudgallery.feature.integrations.share.AiBridgeUriGate { ++checks == 1 }
    assertThrows(SecurityException::class.java) { fp.openFile(uri, "r") }
    assertThat(fp.descriptor.valid()).isFalse()
    checks = 0
    assertThrows(SecurityException::class.java) { fp.query(uri, null, null, null, null) }
    assertThat(fp.cursor.isClosed).isTrue()
    checks = 0
    assertThat(fp.getType(uri)).isNull()
    assertThat(denied).isEqualTo(3)
  }

  @Test
  fun raceDuranteExportVieneBloccataDaIntegrationFileProviderAncheDopoLoSblocco() {
    val fpInfo = ProviderInfo().apply {
      authority = context.packageName + GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX
      packageName = context.packageName
      exported = false
      grantUriPermissions = true
    }
    val fileProvider = Robolectric.buildContentProvider(IntegrationFileProvider::class.java).create(fpInfo).get()
    val authority = context.packageName + GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX

    // 1. Consegna autorizzata nella sessione corrente: IntegrationFileProvider serve l'URI finche' la sessione e' aperta.
    val lookOut = look(Ids.PHOTO.value)
    assertThat(lookOut.parts).hasSize(1)
    assertThat(GalleryAiBridgePorts.isExportAllowed(TestContext.call.requestId)).isTrue()
    val dir = File(File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR), TestContext.call.requestId).apply { mkdirs() }
    val file = File(dir, "immagine-0.jpg").apply { writeBytes((lookOut.parts.single() as ContentPart.Image).bytes) }
    val uri = FileProvider.getUriForFile(context, authority, file)
    assertThat(fileProvider.getType(uri)).isEqualTo("image/jpeg")
    checkNotNull(fileProvider.openFile(uri, "r")).use { pfd -> assertThat(pfd.statSize).isGreaterThan(0L) }

    // 2. Simula la race peggiore: AppLock/onLocked() completa PRIMA che export() finisca di scrivere il file su disco.
    rig.gate.decision = EntryDecision.NEEDS_UNLOCK
    GalleryAiBridgePorts.onLocked()
    // export() in-flight arriva tardi e ricrea il file dopo lo sweep di onLocked().
    dir.mkdirs()
    file.writeBytes((lookOut.parts.single() as ContentPart.Image).bytes)
    assertThat(file.exists()).isTrue()

    // Mentre bloccata: openFile/query lanciano SecurityException, getType e' null, e il file orfano viene rimosso subito.
    assertThrows(SecurityException::class.java) { fileProvider.openFile(uri, "r") }
    assertThat(file.exists()).isFalse()

    // Anche se un file orfano di quella vecchia generazione venisse scritto dopo e l'utente poi sbloccasse l'app,
    // la vecchia consegna non torna MAI leggibile (generazione invalidata).
    dir.mkdirs()
    file.writeBytes((lookOut.parts.single() as ContentPart.Image).bytes)
    rig.gate.decision = EntryDecision.ALLOWED
    assertThrows(SecurityException::class.java) { fileProvider.openFile(uri, "r") }
    assertThrows(SecurityException::class.java) { fileProvider.query(uri, null, null, null, null) }
    assertThat(fileProvider.getType(uri)).isNull()
    assertThat(file.exists()).isFalse()

    // I file normali in cacheDir/share/ non sono bloccati dal gate ai-bridge.
    val shareFile = File(File(context.cacheDir, "share").apply { mkdirs() }, "ok.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val shareUri = FileProvider.getUriForFile(context, authority, shareFile)
    checkNotNull(fileProvider.openFile(shareUri, "r")).use { pfd -> assertThat(pfd.statSize).isEqualTo(3L) }
    shareFile.delete()
  }

  /**
   * Wave B (B3) · P0-1: la consegna di `guarda_foto` e' legata ai media esportati. Un media nascosto **dopo** l'autorizzazione (anche solo il primo
   * passo di «Nascondi», `forgetLive`, senza avvisi) chiude la consegna fin dalla **prima** apertura di `IntegrationFileProvider`, anche per il
   * fotogramma di un video; la cartella si spazza e non torna leggibile.
   */
  @Test
  fun b3_unMediaNascostoDopoGuardaFotoNonEsceNemmenoAllaPrimaAperturaDiIntegrationFileProvider() {
    val fpInfo = ProviderInfo().apply {
      authority = context.packageName + GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX
      packageName = context.packageName
      exported = false
      grantUriPermissions = true
    }
    val fileProvider = Robolectric.buildContentProvider(IntegrationFileProvider::class.java).create(fpInfo).get()
    val authority = context.packageName + GalleryAiToolHostProvider.PARTS_AUTHORITY_SUFFIX
    val dir = File(File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR), TestContext.call.requestId)

    /** `guarda_foto` autorizzato e poi `export()` dell'engine che scrive i JPEG: gli URI, nessuno ancora aperto. */
    fun lookAndExport(vararg ids: String): List<Uri> {
      val out = look(*ids)
      assertThat(out.parts).hasSize(ids.size)
      assertThat(GalleryAiBridgePorts.isExportAllowed(TestContext.call.requestId)).isTrue()
      dir.mkdirs()
      return out.parts.mapIndexed { i, part ->
        val file = File(dir, "immagine-$i.jpg").apply { writeBytes((part as ContentPart.Image).bytes) }
        FileProvider.getUriForFile(context, authority, file).also { assertThat(GalleryAiBridgePorts.allowAiBridgeUri(it)).isTrue() }
      }
    }

    // 1. Solo il primo passo di «Nascondi» (l'istantanea viva perde la foto), senza avvisi: la prima apertura fallisce e la cartella si spazza.
    val photo = lookAndExport(Ids.PHOTO.value).single()
    rig.forgetLive(Ids.PHOTO)
    assertThat(GalleryAiBridgePorts.isExportAllowed(TestContext.call.requestId)).isFalse()
    assertThrows(SecurityException::class.java) { fileProvider.openFile(photo, "r") }
    assertThat(dir.exists()).isFalse()
    // Anche se la foto tornasse nell'istantanea viva, quella consegna resta chiusa.
    rig.live.value = rig.snapshot
    assertThat(GalleryAiBridgePorts.allowAiBridgeUri(photo)).isFalse()

    // 2. Una transizione in corso (il confine che non sa rispondere): nel dubbio, no.
    val during = lookAndExport(Ids.PHOTO.value).single()
    rig.signal.resolvable = false
    assertThat(fileProvider.getType(during)).isNull()
    assertThat(dir.exists()).isFalse()
    rig.signal.resolvable = true

    // 3. Il fotogramma di un video, nella stessa consegna di una foto: «Nascondi» il video chiude l'intera consegna, foto compresa.
    val (still, frame) = lookAndExport(Ids.PHOTO.value, Ids.VIDEO.value)
    rig.hide(Ids.VIDEO)
    assertThrows(SecurityException::class.java) { fileProvider.openFile(still, "r") }
    assertThrows(SecurityException::class.java) { fileProvider.query(frame, null, null, null, null) }
    assertThat(dir.exists()).isFalse()
    assertThat(provider(SameSignerProvider::class.java).partsAuthority()).isNull()
  }

  @Test
  fun bloccataConSnapshotAssenteRispondeLockedENonVuoto() {
    rig.timeline.value = null
    // decision() passa (ALLOWED), poi al controllo subito dopo snapshot() il cancello e' NEEDS_UNLOCK.
    rig.gate.script = ArrayDeque(listOf(EntryDecision.ALLOWED, EntryDecision.ALLOWED, EntryDecision.NEEDS_UNLOCK))
    val det = details(Ids.PHOTO.value)
    assertThat(det.result?.error?.code).isEqualTo("locked")

    rig.gate.script = ArrayDeque(listOf(EntryDecision.ALLOWED, EntryDecision.ALLOWED, EntryDecision.ALLOWED, EntryDecision.NEEDS_UNLOCK))
    val srch = search()
    assertThat(srch.data().locked()).isTrue()
    assertThat(srch.data().hitIds()).isEmpty()
  }

  @Test
  fun unaRevocaDuranteRicercaODettagliScartaLaRispostaELaScheda() {
    // Wave B (M3): come `guarda_foto`, la sessione che cambia durante la lettura (il blocco scatta e il cancello riapre subito) invalida la risposta
    // della sessione vecchia: niente risultati, niente `ToolCard`.
    rig.engine.onSearch = { GalleryAiBridgePorts.onLocked() }
    val srch = search()
    assertThat(srch.data().hitIds()).isEmpty()
    assertThat(srch.result?.card).isNull()
    rig.engine.onSearch = {}
    // Controprova: nella sessione nuova la ricerca risponde.
    assertThat(search().data().hitIds()).contains(Ids.PHOTO.value)

    rig.people.onNames = { GalleryAiBridgePorts.onLocked() }
    val det = details(Ids.PHOTO.value)
    assertThat(det.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(det.result?.card).isNull()
    assertThat(det.result?.data?.get("date")).isNull()
    assertNothingSensitive(det.text)

    // Il ponte revocato durante i dettagli: «non installato», nessun dato.
    rig.people.onNames = { GalleryAiBridgePorts.revoke() }
    val gone = details(Ids.PHOTO.value)
    assertThat(gone.result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(gone.result?.card).isNull()
    rig.people.onNames = {}
  }

  @Test
  fun ilRilascioDiAriaTogliesoloLeConsegneScaduteEIlBloccoTutte() = runTest {
    // Wave B (M2): chiudere Aria (viewer chiuso, «Ferma», la X, close) non deve cancellare le consegne fresche di `guarda_foto` di altre domande.
    GalleryAiBridgePorts.uriRevokerForTest = { _, _, _ -> }
    val root = File(context.cacheDir, GalleryAiBridgePorts.PARTS_DIR)
    val freshDir = File(root, "req-fresca").apply { mkdirs() }
    val fresh = File(freshDir, "immagine-0.jpg").apply { writeBytes(byteArrayOf(1)) }
    val oldDir = File(root, "req-scaduta").apply { mkdirs() }
    File(oldDir, "immagine-0.jpg").writeBytes(byteArrayOf(2))
    assertThat(oldDir.setLastModified(System.currentTimeMillis() - GalleryAiBridgePorts.PARTS_KEEP_MS - 60_000L)).isTrue()

    val aria = GalleryAskAria(
      QuietPampai,
      describe = { ids, chars -> rig.host.describe(ids, chars) },
      scope = TestScope(StandardTestDispatcher(testScheduler)),
      now = { 0L },
      onRelease = GalleryAiBridgeWiring::releaseAskAria,
    )
    aria.askAboutMedia(Ids.PHOTO)
    aria.send(FluidAskAriaRequest("q1", "Cosa si vede?"))
    advanceUntilIdle()
    aria.stop()
    aria.askAboutMedia(Ids.PHOTO)
    aria.forget()
    aria.askAboutMedia(Ids.PHOTO)
    aria.onViewerClosed()
    aria.close()
    advanceUntilIdle()
    assertThat(oldDir.exists()).isFalse()
    assertThat(fresh.exists()).isTrue()

    // Il blocco (e la revoca) restano la pulizia completa.
    GalleryAiBridgePorts.onLocked()
    assertThat(fresh.exists()).isFalse()
    assertThat(freshDir.exists()).isFalse()
  }

  // --- Senza il ponte -------------------------------------------------------------------------------------------------------------------

  @Test
  fun senzaIlPonteInstallatoOgniToolRifiuta() {
    GalleryAiBridgePorts.reset()
    assertThat(search().result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(details(Ids.PHOTO.value).result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(look(Ids.PHOTO.value).result?.outcome).isEqualTo(ToolOutcome.ERROR)
    assertThat(rig.engine.calls).isEqualTo(0)
    assertThat(rig.frames.asked).isEmpty()
  }

  // --- Aiuti ---------------------------------------------------------------------------------------------------------------------------

  private fun assertNothingSensitive(text: String) {
    for (forbidden in listOf("/storage", "/sdcard", "smb://", "content://", "file://", "latitude", "longitude", "\"lat\"", "\"lon\"", ".jpg", ".mp4", "DCIM")) {
      assertThat(text).doesNotContain(forbidden)
    }
  }

  private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
    outer@ for (i in 0..haystack.size - needle.size) {
      for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
      return i
    }
    return -1
  }

}
