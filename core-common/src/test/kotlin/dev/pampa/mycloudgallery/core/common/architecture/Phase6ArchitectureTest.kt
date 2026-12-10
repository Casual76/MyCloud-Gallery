package dev.pampa.mycloudgallery.core.common.architecture

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.pampa.mycloudgallery.core.common.testing.NoNetworkSources
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.w3c.dom.Element

/**
 * I test di architettura della Fase 6 (`docs/fase6-progetto.md` §1.1, §4.3, §6.3, §6.4, D2, D33, D38, D41; riga P0 del §4.4). Come
 * [Phase5ArchitectureTest] leggono `settings.gradle`, i `build.gradle`, i manifest e i sorgenti di tutti i moduli (ingressi dei test
 * dichiarati in `core-common/build.gradle`). Le regole delle fasi precedenti restano in vigore per i moduli nuovi.
 *
 * Cosa vietano:
 * 1. `litertlm`, `litert` (anche l'API `org.tensorflow.lite`) o `:engine-viewer-ocr` (Migrazione R35, Fase 5, D-R35-1: l'OCR offline con
 *    Tesseract 5) fuori da `core-ai`, nel `build.gradle` o nei sorgenti;
 * 2. dalla Fase 5 della migrazione R35 (D-R35-1) **ML Kit, DataTransport e `MlKit.initialize` in qualunque modulo**, `core-ai` e `:app`
 *    compresi (`build.gradle` di ogni configurazione, sorgenti di produzione della galleria e dell'engine): l'OCR e' Tesseract, ML Kit non deve
 *    poter rientrare; il pacchetto `viewer.ocr` dell'engine nei sorgenti di produzione fuori da `core-ai/.../ocr/` (e nei test fuori da
 *    `core-ai`); LiteRT fuori da `core-ai/.../cutout/` (e, dalla Fase 8, da `core-ai/.../faces/FaceLiteRtSessions.kt`: Phase8ArchitectureTest);
 * 3. (Fase 5 R35) un modulo della galleria (`:app`, `core-*`, `feature-*`, ogni insieme di sorgenti) che nomina il trasporto o i fornitori di
 *    `engine-ai` (`ai.net`, `ai.orchestrator`, `ai.keys`, `ai.speech`, `ai.provider` salvo `ContentPart` per `guarda_foto`): del ponte con
 *    PampAI si usano solo `tools.*`, il ponte e `ContentPart`, cosi' R8 toglie `AiHttp` dal DEX di release (`tools/check.ps1` passo 7e);
 * 4. un `TextReadingConsent` costruito fuori dalla pagina di attivazione di `feature-search` (`TextReadingActivation*.kt`);
 * 5. codice HTTP/TLS (`javax.net.ssl`, `java.net.URL`, `URLConnection`, `SSLSocket`, `android.net.http`, librerie; I3 della revisione:
 *    anche `Network.openConnection`, `DownloadManager`, `WebView`, `HttpEngine`, `java.net.http`) fuori da
 *    `core-models/.../download/https/`, (Fase 9, D23: la seconda eccezione dichiarata) da `feature-map/.../net/` e (pacchetto U, 12/11/2026, decisione
 *    dell'utente: la terza) da `feature-update/.../net/` con il client dell'engine che avvolge (`engine-net/.../net/`), **nei moduli dell'engine
 *    compresi** (`engine-foundation`, `engine-ui`: l'APK li contiene ma `settings.gradle` li include con un ciclo); dalla Fase 5 R35 esenti per
 *    nome **solo** i due file di `engine-ai/.../ai/net/` (`AiHttp.kt`, `AiErrorMapper.kt`), che nessun modulo della galleria raggiunge (regola 3) e
 *    che R8 toglie; un altro modulo che nomina il pacchetto dei modelli; una classe non `internal` in uno dei due pacchetti; un'eccezione a
 *    `NoNetworkSources` usata da altri moduli o diversa da quelle due (le regole della mappa in piu': Phase9ArchitectureTest);
 * 6. `core-search` che vede `core-models`, `core-index`, `core-nas` (o `core-prepare`, `core-nasops`, `core-backup`), anche solo
 *    nominandone i pacchetti; di `core-ai` solo i contratti; `feature-search` che vede `core-nas`, `core-index`, `core-nasops` o
 *    `core-backup`, o nomina il codice dei motori e dello scaricamento;
 * 7. `feature-viewer` che vede `core-ai` o `core-search` (o `core-models`), nemmeno per inferenza;
 * 8. chi legge il NAS o mostra la Libreria che raggiunge `core-ai`, `core-models` o `core-search`;
 * 9. dipendenze dei moduli nuovi oltre il §1.1; chi dipende dai moduli nuovi oltre un elenco chiuso; moduli nuovi senza
 *    `contract`/`noop`/`testing` o senza i test di guardia; `core-*` nuovi con Hilt; manifest con componenti o permessi (core-ai: solo
 *    le due `uses-native-library` e le rimozioni di cio' che porta LiteRT; dalla Fase 5 R35 nessun riferimento a ML Kit);
 * 10. `-Xskip-metadata-version-check` fuori da `core-ai`; l'API degli strumenti di LiteRT-LM (che usa kotlin-reflect, tolto) e
 *    `AiPackModelProvider` di LiteRT (che usa Play AI Delivery, tolto) nei sorgenti; le due esclusioni tolte da core-ai/build.gradle;
 * 11. `VerifiedModel` costruito fuori da `core-models` (il verificatore, D16);
 * 12. (Migrazione R35, Fase 6: D-R35-4, D-R35-5, D-R35-6) i moduli dell'engine della Fase 6 fuori dal loro posto: `engine-account(-ui)` solo in
 *    `feature-settings` e `:app`, e mai `EngineSettingsStore`/`EngineSharedAppearance` (il tema comune si legge a mano, senza `ServiceLoader`);
 *    `engine-feedback` solo in `feature-diagnostics` e `:app`, senza GitHub; `engine-diagnostics` in nessun build (puo' parlare HTTP); `engine-notify`
 *    solo in `:app`; di `engine-security` solo l'aspetto (`FluidLockedContent`) e solo in `core-security/.../lock/LockedLook.kt` (E-S4: mai il PIN
 *    dell'app, mai `FluidAppLock`, mai la cassaforte);
 * 13. (Fase 6) i componenti dei moduli nuovi dell'engine diversi da quelli ammessi, e la policy di release o il documento di sicurezza che non li
 *    dicono (l'avviso di Pampa Store ammesso per nome e per forma, i ricevitori di `engine-notify` non esportati, il permesso dei Live Updates, le
 *    `<queries>` di WhatsApp).
 *
 * Ogni regola e' stata provata reintroducendo la violazione (il test fallisce) e togliendola (P0 della Fase 6, docs/decisioni.md).
 */
class Phase6ArchitectureTest {

  private val root: File = generateSequence(File(".").absoluteFile) { it.parentFile }
    .firstOrNull { File(it, "settings.gradle").isFile && File(it, "core-common").isDirectory }
    ?: error("Non trovo la radice del progetto (settings.gradle) sopra ${File(".").absolutePath}")

  private val modules: List<String> = File(root, "settings.gradle").readLines()
    .mapNotNull { INCLUDE.find(it.substringBefore("//"))?.groupValues?.get(1) }

  private class Edge(val to: String, val api: Boolean)

  private val graph: Map<String, List<Edge>> by lazy {
    modules.associateWith { module ->
      val build = File(root, "$module/build.gradle")
      if (!build.isFile) return@associateWith emptyList()
      NoNetworkSources.stripComments(build.readText()).lineSequence().mapNotNull { line ->
        val m = PROJECT_DEP.find(line) ?: return@mapNotNull null
        val kind = PRODUCTION_CONFIG.matchEntire(m.groupValues[1]) ?: return@mapNotNull null
        val prefix = kind.groupValues[1]
        if (prefix.startsWith("test") || prefix.startsWith("androidTest")) return@mapNotNull null
        Edge(m.groupValues[2], api = kind.groupValues[2].equals("api", ignoreCase = true))
      }.toList()
    }
  }

  private fun direct(module: String): Set<String> = graph[module].orEmpty().map { it.to }.toSet()

  private fun closure(module: String): Set<String> {
    val seen = LinkedHashSet<String>()
    val queue = ArrayDeque(direct(module))
    while (queue.isNotEmpty()) {
      val next = queue.removeFirst()
      if (seen.add(next)) queue.addAll(direct(next))
    }
    return seen
  }

  private fun compileVisible(module: String): Set<String> {
    val seen = LinkedHashSet<String>()
    val queue = ArrayDeque(direct(module))
    while (queue.isNotEmpty()) {
      val next = queue.removeFirst()
      if (seen.add(next)) queue.addAll(graph[next].orEmpty().filter { it.api }.map { it.to })
    }
    return seen
  }

  /** I sorgenti Kotlin/Java di [module] negli insiemi [sets] (`main`, `test`, `androidTest`, `debug`...). */
  /**
   * I3: i moduli dell'engine che entrano nell'APK, come percorsi dalla radice (`engine/engine-ui`). `settings.gradle` li include con un
   * ciclo (`include ":$name"`), quindi [modules] non li vede: si leggono dal blocco "fluid-engine".
   */
  private val engineModules: List<String> by lazy {
    val text = File(root, "settings.gradle").readText()
    val block = text.substringAfter("fluid-engine (inizio)", "").substringBefore("fluid-engine (fine)")
    ENGINE_NAME.findAll(block).map { "engine/${it.groupValues[1]}" }.toList()
  }

  private fun productionSetDirs(module: String): Sequence<File> =
    File(root, "$module/src").listFiles()?.asSequence()
      ?.filter { it.isDirectory && it.name !in TEST_ONLY_SETS }
      ?: emptySequence()

  private fun sources(module: String, sets: List<String>): Sequence<File> {
    val dirs = if (sets === PRODUCTION_SETS) productionSetDirs(module) else sets.asSequence().map { File(root, "$module/src/$it") }.filter { it.isDirectory }
    return dirs.flatMap { dir -> dir.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") } }
  }

  private fun rel(file: File): String = file.relativeTo(root).invariantSeparatorsPath

  private fun code(file: File): String = NoNetworkSources.stripComments(file.readText())

  /** I file di produzione (tutti i moduli, `main` e le varianti) che contengono [pattern], come percorsi dalla radice. */
  private fun productionMentions(pattern: Regex, sets: List<String> = PRODUCTION_SETS): List<String> =
    (modules + engineModules).flatMap { module -> sources(module, sets).filter { pattern.containsMatchIn(code(it)) }.map { rel(it) }.toList() }

  private fun buildText(module: String): String {
    val file = File(root, "$module/build.gradle")
    return if (file.isFile) NoNetworkSources.stripComments(file.readText()) else ""
  }

  @Test
  fun ilControlloVedeIModuliDellaFase6() {
    assertThat(modules).containsAtLeast(MODELS, AI, SEARCH, FEATURE_SEARCH, "core-library", "feature-viewer")
    assertThat(direct(AI)).contains(MODELS)
    assertThat(direct(SEARCH)).contains(AI)
    assertThat(File(root, "$AI/src/main/AndroidManifest.xml").isFile).isTrue()
  }

  /**
   * 1. D2, D44 e Migrazione R35 Fase 5 (D-R35-1): le due librerie dei motori (LiteRT-LM, LiteRT) e l'OCR offline dell'engine
   * (`:engine-viewer-ocr`, Tesseract 5) solo in core-ai, nel build.gradle e nei sorgenti.
   */
  @Test
  fun leLibrerieDeiMotoriStannoSoloInCoreAi() {
    val libs = modules.filter { it != AI && ENGINE_LIBS_IN_BUILD.containsMatchIn(buildText(it)) }
    assertWithMessage("build.gradle che nominano litertlm o litert fuori da core-ai").that(libs).isEmpty()
    assertWithMessage("core-ai non dichiara le due librerie dei motori").that(ENGINE_LIBS_IN_BUILD.findAll(buildText(AI)).count()).isAtLeast(2)
    val ocr = modules.filter { VIEWER_OCR_IN_BUILD.containsMatchIn(buildText(it)) }
    assertWithMessage("build.gradle che dichiarano :engine-viewer-ocr (solo core-ai)").that(ocr).containsExactly(AI)
    assertWithMessage("core-ai non dipende da :engine-viewer-ocr").that(direct(AI)).contains(VIEWER_OCR)
    val outside = modules.filter { it != AI }.flatMap { module ->
      sources(module, ALL_SETS).filter { ENGINE_PACKAGES.containsMatchIn(code(it)) || VIEWER_OCR_PACKAGE.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    }
    assertWithMessage("sorgenti fuori da core-ai che nominano litertlm, litert o l'OCR dell'engine").that(outside).isEmpty()
  }

  /**
   * 2. Migrazione R35 Fase 5 (D-R35-1): ML Kit e DataTransport non ci sono piu' e non possono rientrare, in nessun modulo (core-ai e :app
   * compresi): ne' nei `build.gradle` (ogni configurazione, anche dei test), ne' nei sorgenti di produzione della galleria e dell'engine.
   */
  @Test
  fun mlKitEDataTransportNonCiSonoPiuInNessunModulo() {
    val builds = modules.filter { GOOGLE_OCR_IN_BUILD.containsMatchIn(buildText(it)) }
    assertWithMessage("build.gradle che nominano ML Kit, DataTransport o i Play services di ML Kit").that(builds).isEmpty()
    val named = productionMentions(GOOGLE_OCR_PACKAGES)
    assertWithMessage("sorgenti di produzione che nominano ML Kit o DataTransport").that(named).isEmpty()
    // Il manifest di core-ai non toglie piu' `MlKitInitProvider` (non c'e'): nessun riferimento resta nemmeno li'.
    val manifest = File(root, "$AI/src/main/AndroidManifest.xml").readText().replace(Regex("""<!--[\s\S]*?-->"""), "")
    assertWithMessage("il manifest di core-ai nomina ancora ML Kit").that(GOOGLE_OCR_PACKAGES.containsMatchIn(manifest)).isFalse()
  }

  /**
   * 2. D-R35-1: l'OCR dell'engine (il pacchetto `viewer.ocr`) solo in core-ai/.../ocr/ (produzione); LiteRT solo in
   * core-ai/.../cutout/ (§6.4) e nelle sessioni dei volti (Fase 8, D2).
   */
  @Test
  fun ocrOfflineSoloNelPacchettoOcrELiteRtSoloNelPacchettoCutout() {
    val ocr = modules.flatMap { module -> sources(module, PRODUCTION_SETS).filter { VIEWER_OCR_PACKAGE.containsMatchIn(code(it)) }.map { rel(it) }.toList() }
      .filter { !it.startsWith("$AI/src/main/kotlin/$AI_PATH/ocr/") }
    assertWithMessage("l'OCR dell'engine fuori da core-ai/.../ocr/").that(ocr).isEmpty()
    val litert = productionMentions(LITERT_PACKAGE).filter {
      !it.startsWith("$AI/src/main/kotlin/$AI_PATH/cutout/") && it != "$AI/src/main/kotlin/$AI_PATH/faces/FaceLiteRtSessions.kt"
    }
    assertWithMessage("LiteRT fuori da core-ai/.../cutout/ e da core-ai/.../faces/FaceLiteRtSessions.kt").that(litert).isEmpty()
  }

  /** 2. D-R35-1: nessuno avvia ML Kit (il cancello `MlKitBootstrap` non c'e' piu'), nemmeno per nome. */
  @Test
  fun mlKitInitializeNonCompareDaNessunaParte() {
    val calls = productionMentions(MLKIT_INITIALIZE)
    assertWithMessage("MlKit.initialize nei sorgenti di produzione").that(calls).isEmpty()
  }

  /** 2. Le regole di ML Kit e dell'OCR riconoscono i nomi che devono, e non toccano quelli innocui (il codice del formato `mlkit_v2_latin`). */
  @Test
  fun iNomiDiMlKitEDellOcrVietatiCopronoLeFormeNote() {
    val banned = listOf(
      "implementation 'com.google.ml" + "kit:text-recognition:16.0.1'",
      "implementation appDeps.ml" + "kitTextRecognition",
      "implementation 'com.google.android.gms:play-services-ml" + "kit-text-recognition:19.0.1'",
      "implementation 'com.google.android.data" + "transport:transport-runtime:4.0.0'",
    )
    for (line in banned) assertWithMessage(line).that(GOOGLE_OCR_IN_BUILD.containsMatchIn(line)).isTrue()
    assertThat(GOOGLE_OCR_PACKAGES.containsMatchIn("import com.google.ml" + "kit.vision.text.TextRecognition")).isTrue()
    assertThat(GOOGLE_OCR_PACKAGES.containsMatchIn("import com.google.android.data" + "transport.runtime.TransportRuntime")).isTrue()
    assertThat(GOOGLE_OCR_PACKAGES.containsMatchIn("MLKIT_V2_LATIN(1, \"mlkit_v2_latin\")")).isFalse()
    assertThat(VIEWER_OCR_IN_BUILD.containsMatchIn("implementation project(':engine-viewer-" + "ocr')")).isTrue()
    assertThat(VIEWER_OCR_IN_BUILD.containsMatchIn("implementation project(':engine-viewer-" + "graphics')")).isFalse()
    assertThat(VIEWER_OCR_PACKAGE.containsMatchIn("import dev.antigravity.fluidengine.viewer.o" + "cr.FluidLiveText")).isTrue()
    assertThat(VIEWER_OCR_PACKAGE.containsMatchIn("import dev.antigravity.fluidengine.viewer.graphics.FluidRawDecoder")).isFalse()
  }

  /** 4. D41: il consenso alla lettura del testo lo costruisce solo la pagina di attivazione (e i fake dei test). */
  @Test
  fun ilConsensoSiCostruisceSoloNellaPaginaDiAttivazione() {
    val outside = modules.flatMap { module ->
      sources(module, PRODUCTION_SETS)
        .filter { file -> code(file).lineSequence().any { CONSENT_BUILT.containsMatchIn(it) && !CONSENT_DECLARED.containsMatchIn(it) } }
        .map { rel(it) }
        .filter { path -> "/testing/" !in path && !CONSENT_PAGE.matches(path) }
        .toList()
    }
    assertWithMessage("TextReadingConsent costruito fuori dalla pagina di attivazione").that(outside).isEmpty()
  }

  /** I3: il controllo vede i moduli dell'engine (un controllo che non li legge non prova niente su di loro). */
  @Test
  fun ilControlloHttpsVedeAncheLEngine() {
    // Fase 10 (P3): con il widget entra anche `engine-widget` (engine.properties e settings.gradle); come gli altri, e' codice dell'engine letto dal controllo, non rete.
    // Pacchetto U (12/11/2026): entrano `engine-net` (il client HTTP dell'engine, ammesso solo nel suo pacchetto: regola 5) ed `engine-update`.
    // Migrazione R35 (Fase 3): entrano `engine-share-in` (SEC-33) ed `engine-media` (F8.147 / F12), entrambi senza rete.
    // Migrazione R35 (Fase 4): entrano `engine-editor`, `engine-ink`, `engine-viewer`, `engine-viewer-graphics`, tutti senza rete.
    // Migrazione R35 (Fase 5, D-R35-1 e D-R35-3): entrano l'OCR offline (`engine-scan-core`, `engine-viewer-ocr`), la cassaforte
    // (`engine-vault`) e il ponte con PampAI (`engine-ai`, `engine-ai-bridge`, `engine-ai-ui`, `engine-search`). Senza rete, salvo i due file
    // di `engine-ai/.../ai/net/` esenti per nome (regola 5), che nessun modulo della galleria raggiunge (regola 3) e che R8 toglie.
    assertThat(engineModules).containsExactly(
      "engine/engine-foundation",
      "engine/engine-ui",
      "engine/engine-net",
      "engine/engine-update",
      "engine/engine-widget",
      "engine/engine-share-in",
      "engine/engine-media",
      "engine/engine-editor",
      "engine/engine-ink",
      "engine/engine-viewer",
      "engine/engine-viewer-graphics",
      "engine/engine-scan-core",
      "engine/engine-viewer-ocr",
      "engine/engine-vault",
      "engine/engine-ai",
      "engine/engine-ai-bridge",
      "engine/engine-ai-ui",
      "engine/engine-search",
      // Migrazione R35, Fase 6 (Wave 3; D-R35-4, D-R35-5, D-R35-6): l'Account Pampa (con `engine-storage`), «Segnala un problema», i Live Updates e
      // l'aspetto della porta chiusa. Senza rete: la scansione qui sotto li legge come gli altri.
      "engine/engine-storage",
      "engine/engine-account",
      "engine/engine-account-ui",
      "engine/engine-feedback",
      "engine/engine-notify",
      "engine/engine-security",
    )
    for (module in engineModules) {
      assertWithMessage("$module senza sorgenti").that(sources(module, PRODUCTION_SETS).count()).isGreaterThan(0)
    }
    // Il difetto di prima: un file dell'engine che apriva una connessione non era controllato da nessuno. Ora un suo file e' tra quelli letti.
    val file = sources("engine/engine-ui", PRODUCTION_SETS).first()
    assertThat(productionMentions(Regex("""\bpackage\b"""))).contains(rel(file))
  }

  /** I3: i nomi del client HTTPS vietati fuori dal pacchetto ammesso coprono i buchi della revisione, e non toccano i nomi innocui. */
  @Test
  fun iNomiDelClientHttpsVietatiCoprono_IBuchiDellaRevisione() {
    val banned = listOf(
      "URL(url).open" + "Connection()",
      "val c = u as javax.net.s" + "sl.HttpsURLConnection",
      "java.net.U" + "RL(u).openStream()",
      "import java.net.URL" + "Connection",
      "network.open" + "Connection(url)",
      "getSystemService(Download" + "Manager::class.java)",
      "Web" + "View(context).loadUrl(u)",
      "import android.net.ht" + "tp.HttpEngine",
      "import android.web" + "kit.Web" + "View",
      "import java.net.ht" + "tp.HttpClient",
      "okht" + "tp3.OkHttpClient()",
      "val s: SSL" + "Socket",
    )
    for (line in banned) assertWithMessage(line).that(HTTP_CLIENT.containsMatchIn(line)).isTrue()
    // I nomi di casa (un `openStream` di una sorgente di byte nostra, MimeTypeMap, i socket del NAS) non si toccano.
    val harmless = listOf(
      "image.openStream().use { }",
      "import android.webkit.MimeTypeMap",
      "network.socketFactory.createSocket()",
      "val s = Socket()",
      "val openConnectionState = 1",
    )
    for (line in harmless) assertWithMessage(line).that(HTTP_CLIENT.containsMatchIn(line)).isFalse()
  }

  /**
   * 5. D33: il codice HTTPS sta in core-models/.../download/https/ e, dalla Fase 9 (D23), in feature-map/.../net/ (il client delle tessere della
   * mappa): due pacchetti, elencati, con classi `internal`; nessuno nomina da fuori il pacchetto dei modelli.
   */
  @Test
  fun ilCodiceHttpsStaSoloNelPacchettoAmmesso() {
    val http = productionMentions(HTTP_CLIENT).filter { path ->
      HTTP_DIRS.none { path.startsWith(it) } &&
        path !in HTTP_RULE_DEFINITIONS &&
        path !in ENGINE_UI_CLOSED_WEB_FILES &&
        path !in ENGINE_AI_NET_FILES
    }
    assertWithMessage("codice HTTP/TLS fuori da core-models/.../download/https/ e feature-map/.../net/").that(http).isEmpty()
    // Migrazione R35 (Fase 5, D-R35-3): l'esenzione di engine-ai e' per NOME, due file verificati. Se spariscono o cambiano nome l'elenco va
    // rivisto (un'esenzione senza file non prova niente); un terzo file HTTP di engine-ai cade nel controllo qui sopra.
    for (file in ENGINE_AI_NET_FILES) {
      assertWithMessage("file esente di engine-ai che non esiste piu': $file").that(File(root, file).isFile).isTrue()
      assertWithMessage("file esente di engine-ai senza codice HTTP: $file").that(HTTP_CLIENT.containsMatchIn(code(File(root, file)))).isTrue()
    }
    // Verifica che la scansione di produzione dei moduli engine copra davvero anche i source set di variante compilati in R35
    // (`devSignals` in debug e `productionSignals` in release di `engine-ui`), allineati agli input di `core-common/build.gradle`.
    val engineUiScanned = sources("engine/engine-ui", PRODUCTION_SETS).map { rel(it) }.toList()
    assertWithMessage("engine-ui/src/devSignals deve essere scansionato").that(engineUiScanned.any { "/src/devSignals/" in it }).isTrue()
    assertWithMessage("engine-ui/src/productionSignals deve essere scansionato").that(engineUiScanned.any { "/src/productionSignals/" in it }).isTrue()
    // Fluid Engine 4.0 R35 (Fase 0): engine-ui contiene il contenitore web chiuso (senza rete, mai usato da MyCloud Gallery).
    // Verifichiamo che nessun modulo della galleria lo nomini mai (e che la guardia riconosca tutte le API pubbliche FluidWeb*),
    // cosi' R8 lo elimina dal DEX di release (`tools/check.ps1` passo 7e).
    for (sample in listOf("Fluid" + "WebContent", "Fluid" + "WebRequest", "Fluid" + "WebResponse", "rememberFluid" + "WebContentState")) {
      assertWithMessage("ENGINE_UI_WEB_API deve riconoscere $sample").that(ENGINE_UI_WEB_API.containsMatchIn(sample)).isTrue()
    }
    val fluidWebUsers = modules.flatMap { module ->
      sources(module, ALL_SETS).filter { ENGINE_UI_WEB_API.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    }
    assertWithMessage("moduli della galleria che nominano le API web chiuse di engine-ui").that(fluidWebUsers).isEmpty()
    val users = productionMentions(DOWNLOAD_PACKAGE, ALL_SETS).filter { !it.startsWith("$MODELS/") }
    assertWithMessage("moduli che nominano il pacchetto download di core-models").that(users).isEmpty()
    // Le classi `internal` si pretendono nei pacchetti NOSTRI; il client dell'engine (`EngineHttp`) e' pubblico e `open` apposta (lo avvolge feature-update).
    val httpsFiles = OWN_HTTP_DIRS.flatMap { dir ->
      File(root, dir).takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile && it.extension == "kt" }?.toList().orEmpty()
    }
    for (file in httpsFiles) {
      val declarations = TOP_LEVEL_DECLARATION.findAll(code(file)).map { it.value.trim() }.toList()
      val public = declarations.filter { !it.startsWith("internal") && !it.startsWith("private") }
      assertWithMessage("dichiarazioni non internal in ${rel(file)}").that(public).isEmpty()
    }
    // L'eccezione di NoNetworkSources: solo il NoNetworkSourcesTest di core-models (e la prova della regola in core-common), solo su
    // quel pacchetto.
    val exceptions = modules.flatMap { module ->
      sources(module, ALL_SETS).filter { NETWORK_EXCEPTION.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    }
    assertWithMessage("eccezioni a NoNetworkSources fuori dai test di core-models, feature-map e feature-update").that(exceptions - NETWORK_EXCEPTION_USERS).isEmpty()
    val modelsTest = File(root, "$MODELS/src/test/kotlin/dev/pampa/mycloudgallery/core/models/NoNetworkSourcesTest.kt").readText()
    assertThat(modelsTest).contains("\"kotlin/dev/pampa/mycloudgallery/core/models/download/https/\"")
    // Fase 9 (D23): la seconda eccezione e' esattamente il pacchetto net/ di feature-map, e nient'altro.
    val mapTest = code(File(root, "feature-map/src/test/kotlin/dev/pampa/mycloudgallery/feature/map/NoNetworkSourcesTest.kt"))
    val allowed = Regex("""listOf\(([^)]*)\)""").find(mapTest.substringAfter(NETWORK_EXCEPTION_NAME))?.groupValues?.get(1)?.trim()
    assertThat(allowed).isEqualTo("\"kotlin/dev/pampa/mycloudgallery/feature/map/net/\"")
    // Pacchetto U (12/11/2026, decisione dell'utente): la terza eccezione e' esattamente il pacchetto net/ di feature-update, e nient'altro.
    val updateTest = code(File(root, "feature-update/src/test/kotlin/dev/pampa/mycloudgallery/feature/update/NoNetworkSourcesTest.kt"))
    val updateAllowed = Regex("""listOf\(([^)]*)\)""").find(updateTest.substringAfter(NETWORK_EXCEPTION_NAME))?.groupValues?.get(1)?.trim()
    assertThat(updateAllowed).isEqualTo("\"kotlin/dev/pampa/mycloudgallery/feature/update/net/\"")
    // Il pacchetto net/ dell'aggiornamento non lo nomina nessun altro modulo (il client si ottiene con `UpdateHttp.create`).
    val updateNetUsers = productionMentions(UPDATE_NET_PACKAGE, ALL_SETS).filter { !it.startsWith("feature-update/") }
    assertWithMessage("moduli che nominano il pacchetto net/ di feature-update").that(updateNetUsers).isEmpty()
  }

  /**
   * 3. Migrazione R35 (Fase 5, D-R35-3): il ponte con PampAI non trascina il trasporto ne' i fornitori di engine-ai. Nessun modulo della
   * galleria (`:app`, `core-*`, `feature-*`, ogni insieme di sorgenti, test compresi) nomina `ai.net` (`AiHttp`, `AiErrorMapper`),
   * `ai.orchestrator`, `ai.keys`, `ai.speech` o `ai.provider` (salvo `ContentPart`, la parte immagine di `guarda_foto`): bastano
   * `ai.tools`, il ponte (`ai.bridge`) e `ContentPart`. Cosi' nessuna classe HTTP di engine-ai e' raggiungibile e R8 la toglie
   * (`tools/check.ps1` passo 7e: `AiHttp` assente dal DEX di release).
   */
  @Test
  fun laGalleriaNonNominaIlTrasportoNeIFornitoriDiEngineAi() {
    val users = modules.flatMap { module ->
      sources(module, ALL_SETS).filter { ENGINE_AI_TRANSPORT.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    }
    assertWithMessage("moduli della galleria che nominano ai.net, ai.orchestrator, ai.keys, ai.speech o ai.provider (salvo ContentPart) di engine-ai")
      .that(users).isEmpty()
    // Nemmeno nei build.gradle: i moduli dell'engine fuori dal perimetro della Fase 5 non entrano nell'APK (`engine-ai-mcp` parla HTTP con i
    // server MCP; `engine-search-semantic` porterebbe un secondo LiteRT-LM, mentre `vettori_del_testo` riusa EmbeddingGemma 2 di core-ai).
    val builds = modules.filter { ENGINE_OUT_OF_SCOPE_IN_BUILD.containsMatchIn(buildText(it)) }
    assertWithMessage("build.gradle che dichiarano engine-ai-mcp o engine-search-semantic").that(builds).isEmpty()
  }

  /** 3. La regola sul trasporto di engine-ai riconosce le forme vietate e lascia passare `ContentPart`, `tools.*` e il ponte. */
  @Test
  fun iNomiDelTrasportoDiEngineAiVietatiCopronoLeFormeNote() {
    val banned = listOf(
      "import dev.antigravity.fluidengine.ai.n" + "et.AiHttp",
      "import dev.antigravity.fluidengine.ai.n" + "et.AiErrorMapper",
      "import dev.antigravity.fluidengine.ai.n" + "et.*",
      "import dev.antigravity.fluidengine.ai.orches" + "trator.AiOrchestrator",
      "import dev.antigravity.fluidengine.ai.ke" + "ys.ApiKeyStore",
      "import dev.antigravity.fluidengine.ai.spe" + "ech.AndroidPcmSource",
      "import dev.antigravity.fluidengine.ai.pro" + "vider.GeminiProvider",
      "import dev.antigravity.fluidengine.ai.pro" + "vider.ContentPartFactory",
      "import dev.antigravity.fluidengine.ai.pro" + "vider.*",
      "val p = dev.antigravity.fluidengine.ai.pro" + "vider.ProviderFactory.create(x)",
    )
    for (line in banned) assertWithMessage(line).that(ENGINE_AI_TRANSPORT.containsMatchIn(line)).isTrue()
    val allowed = listOf(
      "import dev.antigravity.fluidengine.ai.provider.ContentPart",
      "import dev.antigravity.fluidengine.ai.tools.AiTool",
      "import dev.antigravity.fluidengine.ai.tools.*",
      "import dev.antigravity.fluidengine.ai.bridge.AiToolHostProvider",
      "import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistClient",
      "val network = 1",
    )
    for (line in allowed) assertWithMessage(line).that(ENGINE_AI_TRANSPORT.containsMatchIn(line)).isFalse()
  }

  /** 6. D33: core-search non vede ne' rete ne' NAS ne' i modelli; di core-ai solo i contratti. */
  @Test
  fun coreSearchNonVedeReteNasNeModelli() {
    val visible = compileVisible(SEARCH)
    for (forbidden in SEARCH_NEVER_SEES) assertWithMessage("core-search vede $forbidden").that(visible).doesNotContain(forbidden)
    assertWithMessage("core-search dipende direttamente da moduli vietati").that(direct(SEARCH) intersect SEARCH_NEVER_SEES.toSet()).isEmpty()
    val named = sources(SEARCH, ALL_SETS).filter { SEARCH_FORBIDDEN_PACKAGES.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    assertWithMessage("core-search nomina pacchetti di moduli vietati").that(named).isEmpty()
    val aiOutsideContracts = sources(SEARCH, listOf("main")).filter { file ->
      val testing = "/testing/" in rel(file)
      AI_IMPORT.findAll(code(file)).any { m -> m.groupValues[1] != "contract" && !(testing && m.groupValues[1] == "testing") }
    }.map { rel(it) }.toList()
    assertWithMessage("core-search usa di core-ai qualcosa che non e' un contratto").that(aiOutsideContracts).isEmpty()
    // Migrazione R35 (Fase 5, D-R35-3): core-search resta puro. Il ponte con PampAI (`cerca_in_pampa`) sta in :app, che lo lega a
    // `LocalSearchEngine`: core-search non nomina ne' l'IA ne' la ricerca ne' la cassaforte dell'engine.
    val engine = sources(SEARCH, ALL_SETS).filter { SEARCH_FORBIDDEN_ENGINE_PACKAGES.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    assertWithMessage("core-search nomina engine-ai, engine-search o engine-vault").that(engine).isEmpty()
  }

  /** 6. §1.1: feature-search e' cieca a core-nas, core-index, core-nasops e core-backup (miniature solo locali, D28). */
  @Test
  fun featureSearchNonVedeIlNas() {
    val visible = compileVisible(FEATURE_SEARCH)
    for (forbidden in listOf("core-nas", "core-index", "core-nasops", "core-backup")) {
      assertWithMessage("feature-search vede $forbidden").that(visible).doesNotContain(forbidden)
    }
    val reach = closure(FEATURE_SEARCH)
    for (forbidden in listOf("core-nasops", "core-backup")) assertWithMessage("feature-search raggiunge $forbidden").that(reach).doesNotContain(forbidden)
    val named = sources(FEATURE_SEARCH, ALL_SETS).filter { FEATURE_SEARCH_FORBIDDEN_PACKAGES.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    assertWithMessage("feature-search nomina pacchetti del NAS o dei motori").that(named).isEmpty()
  }

  /** 7. §1.1: feature-viewer non vede core-ai, core-search ne' core-models (testo dal vivo e ritaglio passano da porte sue). */
  @Test
  fun featureViewerNonVedeIMotoriNeLaRicerca() {
    val reach = closure("feature-viewer")
    for (forbidden in listOf(AI, SEARCH, MODELS)) assertWithMessage("feature-viewer raggiunge $forbidden").that(reach).doesNotContain(forbidden)
  }

  /** 8. §1.1: chi legge il NAS o mostra la Libreria non raggiunge i moduli della ricerca (nessun ciclo). */
  @Test
  fun chiLeggeIlNasOMostraLaLibreriaNonVedeLaRicerca() {
    for (module in NEVER_SEE_SEARCH) {
      if (module !in modules) continue
      val reach = closure(module)
      for (forbidden in listOf(AI, MODELS, SEARCH)) assertWithMessage("$module raggiunge $forbidden").that(reach).doesNotContain(forbidden)
    }
  }

  /** 9. §1.1: dipendenze dei moduli nuovi e chi dipende da loro. */
  @Test
  fun iModuliDellaFase6DipendonoSoloDaCioCheIlProgettoPermette() {
    for ((module, allowed) in ALLOWED_DEPS) {
      assertWithMessage("$module manca in settings.gradle").that(modules).contains(module)
      assertWithMessage("$module dipende da moduli fuori dal §1.1").that(direct(module) - allowed).isEmpty()
    }
    for ((module, allowed) in ALLOWED_DEPENDENTS) {
      val dependents = modules.filter { module in direct(it) }
      assertWithMessage("chi dipende da $module").that(dependents - allowed).isEmpty()
    }
    // core-models e core-ai non vedono le primitive del NAS che scrivono o tolgono (Fasi 4 e 5).
    for (module in listOf(MODELS, AI)) {
      val reach = closure(module)
      assertWithMessage("$module raggiunge core-nasops").that(reach).doesNotContain("core-nasops")
      assertWithMessage("$module raggiunge core-backup").that(reach).doesNotContain("core-backup")
    }
  }

  /** 9. Le regole dei moduli: pacchetti fissi, test di guardia, niente Hilt nei core, manifest senza componenti ne' permessi. */
  @Test
  fun iModuliDellaFase6RispettanoLeRegoleDeiModuli() {
    for (module in NEW_MODULES) {
      val main = File(root, "$module/src/main/kotlin")
      for (pkg in listOf("contract", "noop", "testing")) {
        val found = main.walkTopDown().any { it.isDirectory && it.name == pkg && (it.listFiles()?.any { f -> f.extension == "kt" } == true) }
        assertWithMessage("$module senza il package $pkg").that(found).isTrue()
      }
      val tests = sources(module, listOf("test")).map { it.nameWithoutExtension }.toSet()
      assertWithMessage("$module senza NoNetworkSourcesTest").that(tests).contains("NoNetworkSourcesTest")
      assertWithMessage("$module senza NoWallClockSourcesTest").that(tests).contains("NoWallClockSourcesTest")
      if (module.startsWith("core-")) {
        assertWithMessage("$module usa Hilt (i core-* no)").that(Regex("""hilt|dagger|kapt""").containsMatchIn(buildText(module))).isFalse()
      }
      val manifest = File(root, "$module/src/main/AndroidManifest.xml").readText().replace(Regex("""<!--[\s\S]*?-->"""), "")
      val elements = Regex("""<(uses-permission|permission|activity|activity-alias|service|receiver|provider|uses-native-library|uses-feature)\b[^>]*>""")
        .findAll(manifest).map { it.value.replace(Regex("""\s+"""), " ") }.toList()
      if (module == AI) {
        // Solo rimozioni (`tools:node="remove"`) e le due librerie native facoltative della GPU (D3, D38).
        val declared = elements.filter { "tools:node=\"remove\"" !in it }
        assertWithMessage("core-ai dichiara qualcosa oltre le due uses-native-library").that(
          declared.map { NAME.find(it)?.groupValues?.get(1) },
        ).containsExactly("libOpenCL.so", "libvndksupport.so")
        assertWithMessage("le uses-native-library di core-ai devono essere facoltative").that(declared.all { "android:required=\"false\"" in it }).isTrue()
        // Migrazione R35 (Fase 5, D-R35-1): ML Kit non c'e' piu', quindi nemmeno la rimozione di `MlKitInitProvider` (resta vietato per nome in
        // `releaseManifestPolicy.forbiddenComponents`, difesa in profondita'). Cantiere 3: `FOREGROUND_SERVICE_DATA_SYNC` ora lo dichiara `:app`
        // per il backup in primo piano (`UserBackupWorker`, Android 14+); in `core-ai` resta la rimozione di `android.hardware.npu` portata da LiteRT.
        val removed = elements.filter { "tools:node=\"remove\"" in it }.map { NAME.find(it)?.groupValues?.get(1) }
        assertWithMessage("core-ai toglie componenti di ML Kit: la libreria non c'e' piu'").that(removed.filter { it != null && GOOGLE_OCR_PACKAGES.containsMatchIn(it) }).isEmpty()
        assertWithMessage("core-ai non toglie piu' cio' che porta LiteRT").that(removed).contains("android.hardware.npu")
      } else {
        assertWithMessage("$module dichiara permessi o componenti").that(elements).isEmpty()
      }
    }
  }

  /** 10. D2: il salto dei metadati di Kotlin solo in core-ai; niente API degli strumenti ne' AI pack; le esclusioni restano. */
  @Test
  fun leEccezioniDiKotlinEDelleDipendenzeRestanoInCoreAi() {
    val skip = modules.filter { it != AI && SKIP_METADATA.containsMatchIn(buildText(it)) }
    assertWithMessage("-Xskip-metadata-version-check fuori da core-ai").that(skip).isEmpty()
    val ai = buildText(AI)
    assertWithMessage("core-ai non toglie kotlin-reflect da litertlm-android").that(ai).contains("module: 'kotlin-reflect'")
    assertWithMessage("core-ai non ferma le coroutines di litertlm-android").that(ai).contains("exclude group: 'org.jetbrains.kotlinx'")
    assertWithMessage("core-ai non toglie Play AI Delivery da litert").that(ai).contains("module: 'ai-delivery'")
    val tools = productionMentions(UNSUPPORTED_ENGINE_API, ALL_SETS)
    assertWithMessage("API degli strumenti di LiteRT-LM o AI pack di LiteRT nei sorgenti (dipendenze tolte)").that(tools).isEmpty()
  }

  /** 11. D16: un modello verificato lo costruisce solo il verificatore di core-models. */
  @Test
  fun unModelloVerificatoNasceSoloInCoreModels() {
    val outside = productionMentions(VERIFIED_MODEL_BUILT, ALL_SETS).filter { !it.startsWith("$MODELS/") }
    assertWithMessage("VerifiedModel costruito fuori da core-models").that(outside).isEmpty()
  }

  /**
   * 12. Migrazione R35, Fase 6 (D-R35-4, D-R35-5, D-R35-6): ogni modulo dell'engine della Fase 6 sta dove serve e solo li'. Il tema comune di Pampa Store
   * si legge a mano (mai `EngineSettingsStore` ne' `EngineSharedAppearance`: niente `ServiceLoader`); «Segnala un problema» senza GitHub e senza
   * `engine-diagnostics`; di `engine-security` solo l'aspetto della porta chiusa, in un file solo.
   */
  @Test
  fun iModuliDellEngineDellaFase6StannoSoloDoveServono() {
    fun builds(pattern: Regex) = modules.filter { pattern.containsMatchIn(buildText(it)) }
    assertWithMessage("build.gradle che dichiarano engine-account o engine-account-ui").that(builds(ACCOUNT_IN_BUILD).toSet())
      .containsExactly("feature-settings", "app")
    assertWithMessage("build.gradle che dichiarano engine-feedback").that(builds(FEEDBACK_IN_BUILD).toSet()).containsExactly("feature-diagnostics", "app")
    assertWithMessage("build.gradle che dichiarano engine-notify").that(builds(NOTIFY_IN_BUILD)).containsExactly("app")
    assertWithMessage("build.gradle che dichiarano engine-security").that(builds(SECURITY_IN_BUILD)).containsExactly("core-security")
    assertWithMessage("build.gradle che dichiarano engine-diagnostics (puo' parlare HTTP: F8.69)").that(builds(DIAGNOSTICS_IN_BUILD)).isEmpty()
    assertWithMessage("engine-diagnostics nel build dell'app").that(engineModules).doesNotContain("engine/engine-diagnostics")

    fun named(pattern: Regex, sets: List<String> = ALL_SETS) = modules.flatMap { module ->
      sources(module, sets).filter { pattern.containsMatchIn(code(it)) }.map { rel(it) }.toList()
    }
    assertWithMessage("sorgenti che nominano lo store delle impostazioni dell'engine o la sua sorgente dell'aspetto comune (il tema comune si legge a mano, senza ServiceLoader)")
      .that(named(SERVICE_LOADER_APPEARANCE)).isEmpty()
    assertWithMessage("sorgenti di produzione che nominano engine-account fuori da feature-settings")
      .that(named(ACCOUNT_PACKAGE, PRODUCTION_SETS).filter { !it.startsWith("feature-settings/") }).isEmpty()
    assertWithMessage("sorgenti di produzione che nominano engine-feedback fuori da feature-diagnostics")
      .that(named(FEEDBACK_PACKAGE, PRODUCTION_SETS).filter { !it.startsWith("feature-diagnostics/") }).isEmpty()
    assertWithMessage("sorgenti che nominano la issue su GitHub di engine-feedback (niente browser, D18 e D24)").that(named(FEEDBACK_GITHUB)).isEmpty()
    // E-S4 e D-R35-6: di engine-security solo l'aspetto, in un file solo; mai il blocco dell'engine, il PIN o la cassaforte.
    val security = named(SECURITY_PACKAGE, PRODUCTION_SETS)
    assertWithMessage("sorgenti di produzione che nominano engine-security").that(security).containsExactly(LOCKED_LOOK)
    val imported = SECURITY_IMPORT.findAll(code(File(root, LOCKED_LOOK))).map { it.groupValues[1] }.toSet()
    assertWithMessage("di engine-security solo FluidLockedContent e le sue parole").that(imported - SECURITY_ALLOWED).isEmpty()
    assertWithMessage("sorgenti che nominano il blocco, il PIN o la cassaforte di engine-security (E-S4, D-R35-6)").that(named(SECURITY_FORBIDDEN)).isEmpty()
  }

  /** 12. Le regole della Fase 6 riconoscono le forme vietate e lasciano passare quelle ammesse. */
  @Test
  fun leRegoleDellaFase6CopronoLeFormeNote() {
    assertThat(SERVICE_LOADER_APPEARANCE.containsMatchIn("val store = Engine" + "SettingsStore(context)")).isTrue()
    assertThat(SERVICE_LOADER_APPEARANCE.containsMatchIn("EngineShared" + "Appearance.install(null)")).isTrue()
    assertThat(SERVICE_LOADER_APPEARANCE.containsMatchIn("import dev.antigravity.fluidengine.storage.EngineLocalAppearance")).isFalse()
    assertThat(FEEDBACK_GITHUB.containsMatchIn("FluidFeedbackConfig(\"x\", git" + "hub = FluidFeedback" + "GitHub(\"a\", \"b\"))")).isTrue()
    assertThat(FEEDBACK_GITHUB.containsMatchIn("FluidFeedbackConfig(appName = \"MyCloud Gallery\")")).isFalse()
    assertThat(SECURITY_FORBIDDEN.containsMatchIn("val lock = Fluid" + "AppLock.create(context)")).isTrue()
    assertThat(SECURITY_FORBIDDEN.containsMatchIn("FluidVault" + "Content(section, \"Nascosti\") { }")).isTrue()
    assertThat(SECURITY_FORBIDDEN.containsMatchIn("FluidLockedContent(unlocked = false, title = t, onView = {}) { }")).isFalse()
    assertThat(DIAGNOSTICS_IN_BUILD.containsMatchIn("implementation project(':engine-dia" + "gnostics')")).isTrue()
    assertThat(ACCOUNT_IN_BUILD.containsMatchIn("api project(':engine-account-ui')")).isTrue()
    assertThat(ACCOUNT_IN_BUILD.containsMatchIn("implementation project(':engine-account')")).isTrue()
  }

  /**
   * 13. Fase 6 (D-R35-4, D-R35-5): i componenti che i moduli nuovi dell'engine portano nel manifest sono quelli ammessi, e la policy di release e il
   * documento di sicurezza dicono la stessa cosa. Un engine nuovo che cambia un componente fa cadere questa prova prima del build di release.
   */
  @Test
  fun iComponentiDellaFase6SonoQuelliAmmessiDallaPolicyEDalDocumento() {
    val receiver = manifestOf("engine/engine-account").components("receiver").single()
    assertThat(receiver.attr("name")).isEqualTo(PAMPA_RECEIVER)
    assertThat(receiver.attr("exported")).isEqualTo("true")
    assertThat(receiver.components("intent-filter").single().components("action").map { it.attr("name") }).containsExactly(PAMPA_ACTION)
    for (module in listOf("engine/engine-account-ui", "engine/engine-feedback", "engine/engine-storage", "engine/engine-security")) {
      if (!File(root, "$module/src/main/AndroidManifest.xml").isFile) continue
      assertWithMessage("$module dichiara componenti").that(COMPONENT_TAGS.flatMap { manifestOf(module).components(it) }).isEmpty()
    }
    val notify = manifestOf("engine/engine-notify").components("receiver").associateBy { it.attr("name") }
    assertThat(notify.keys).containsExactly(NOTIFY_RECEIVER, NOTIFY_RESTORE_RECEIVER)
    assertThat(notify.values.map { it.attr("exported") }).containsExactly("false", "false")
    assertThat(notify.getValue(NOTIFY_RESTORE_RECEIVER).attr("enabled")).isEqualTo("false")
    val feedbackQueries = manifestOf("engine/engine-feedback").components("package").map { it.attr("name") }
    assertThat(feedbackQueries).containsExactly("com.whatsapp", "com.whatsapp.w4b")

    val policy = NoNetworkSources.stripComments(File(root, "gradle/verify-release-manifest.gradle").readText())
    fun block(name: String): String = Regex(name + POLICY_BLOCK).find(policy)?.groupValues?.get(1) ?: error("manca $name nella policy")
    fun quoted(text: String): List<String> = QUOTED.findAll(text).map { it.groupValues[1] }.toList()
    assertThat(quoted(block("allowedPermissions"))).contains("android.permission.POST_PROMOTED_NOTIFICATIONS")
    assertThat(quoted(block("allowedThirdPartyComponents"))).containsAtLeast(PAMPA_RECEIVER, NOTIFY_RECEIVER, NOTIFY_RESTORE_RECEIVER)
    assertWithMessage("l'avviso di Pampa Store si ammette per forma, non in allowedExported").that(quoted(block("allowedExported"))).doesNotContain(PAMPA_RECEIVER)
    assertThat(quoted(block("pampaAccountReceiverPolicy"))).containsAtLeast(PAMPA_RECEIVER, PAMPA_ACTION)
    assertThat(quoted(block("disabledByDefault"))).containsExactly(NOTIFY_RESTORE_RECEIVER)
    assertThat(quoted(block("allowedQueryPackages"))).containsAtLeast("com.whatsapp", "com.whatsapp.w4b", "com.pampa.store", "com.pampa.store.debug")
    assertThat(policy).contains("verifyPampaAccountReceiver(application, pampaAccountReceiverPolicy.get())")

    // Revisione della Wave 3 (B1): anche i controlli sull'APK vero (`tools/check.ps1`, passi «APK di release» e 7e, e `release.ps1`) ammettono l'avviso
    // per nome e per forma da `pampaAccountReceiverPolicy` (mai da `allowedExported`) e pretendono spenti i componenti di `disabledByDefault`.
    fun psCode(path: String): String = File(root, path).readLines().filterNot { it.trimStart().startsWith("#") }.joinToString("\n")
    for (script in listOf("tools/check.ps1", "tools/release/release-lib-verify.ps1")) {
      val code = psCode(script)
      for (needle in listOf("\"pampaAccountReceiverPolicy\"", "\"disabledByDefault\"", "Test-PampaAccountReceiverName", "Test-ApkPampaAccountReceiver")) {
        assertWithMessage("$script non usa $needle").that(code).contains(needle)
      }
    }
    assertThat(psCode("tools/check.ps1")).contains("release-lib-account.ps1")
    assertThat(psCode("tools/release/release.ps1")).contains("release-lib-account.ps1")
    val accountLib = psCode("tools/release/release-lib-account.ps1")
    for (needle in listOf("una volta sola", "un solo intent-filter", "la sola azione", "categorie ne' dati", "ascolta", "deve essere spento")) {
      assertWithMessage("release-lib-account.ps1 non controlla «$needle»").that(accountLib).contains(needle)
    }

    val security = File(root, "docs/sicurezza.md").readText()
    val section = security.substring(security.indexOf("### 4-bis"), security.indexOf("## 5. Stato attuale"))
    for (name in listOf(
      "PampaAccountChangedReceiver", "POST_PROMOTED_NOTIFICATIONS", "FluidNotifyReceiver", "FluidNotifyRestoreReceiver", "com.whatsapp",
      "pampaAccountReceiverPolicy", "disabledByDefault", "FluidLockedContent",
    )) {
      assertWithMessage("docs/sicurezza.md §4-bis non nomina $name").that(section).contains(name)
    }
  }

  private fun manifestOf(module: String): Element =
    DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
      .parse(File(root, "$module/src/main/AndroidManifest.xml")).documentElement

  private fun Element.components(tag: String): List<Element> =
    (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }

  private fun Element.attr(name: String): String? = if (hasAttributeNS(ANDROID_NS, name)) getAttributeNS(ANDROID_NS, name) else null

  private companion object {
    val ENGINE_NAME = Regex("""'(engine-[a-z\-]+)'""")
    val INCLUDE = Regex("""^\s*include\s+['"]:([A-Za-z0-9\-]+)['"]""")
    val PROJECT_DEP = Regex("""^\s*(\w+)\s*\(?\s*project\(\s*['"]:([A-Za-z0-9\-]+)['"]\s*\)""")
    val PRODUCTION_CONFIG = Regex("""^(\w*?)(api|Api|implementation|Implementation|compileOnly|CompileOnly|runtimeOnly|RuntimeOnly)$""")
    val NAME = Regex("""android:name="([^"]+)"""")

    const val MODELS = "core-models"
    const val AI = "core-ai"
    const val SEARCH = "core-search"
    const val FEATURE_SEARCH = "feature-search"
    const val AI_PATH = "dev/pampa/mycloudgallery/core/ai"
    const val HTTPS_DIR = "core-models/src/main/kotlin/dev/pampa/mycloudgallery/core/models/download/https/"

    /** Fase 9 (D23): il client delle tessere della mappa, la seconda eccezione dichiarata. */
    const val MAP_NET_DIR = "feature-map/src/main/kotlin/dev/pampa/mycloudgallery/feature/map/net/"

    /**
     * Pacchetto U (12/11/2026, decisione dell'utente; supera D33 per questa sola funzione): l'aggiornamento dentro l'app, la terza eccezione dichiarata, e il
     * client dell'engine che avvolge (`EngineHttp`, i cui due metodi di rete il client avvolto riscrive: host ammessi a ogni salto).
     */
    const val UPDATE_NET_DIR = "feature-update/src/main/kotlin/dev/pampa/mycloudgallery/feature/update/net/"
    const val ENGINE_NET_DIR = "engine/engine-net/src/main/kotlin/dev/antigravity/fluidengine/net/"
    val UPDATE_NET_PACKAGE = Regex("""\bdev\.pampa\.mycloudgallery\.feature\.update\.n""" + """et\b""")
    val HTTP_DIRS = listOf(HTTPS_DIR, MAP_NET_DIR, UPDATE_NET_DIR, ENGINE_NET_DIR)
    val OWN_HTTP_DIRS = listOf(HTTPS_DIR, MAP_NET_DIR, UPDATE_NET_DIR)

    val NEW_MODULES = listOf(MODELS, AI, SEARCH, FEATURE_SEARCH)
    val PRODUCTION_SETS = listOf("main", "debug", "release", "benchmarkRelease")
    /** Cartelle sotto `src/` che non entrano mai nell'APK (solo test): allineate a `engineProductionSources` in `core-common/build.gradle`. */
    val TEST_ONLY_SETS = setOf("test", "androidTest", "testDebug", "testRelease", "testFixtures", "sharedTest", "robustness")
    val ALL_SETS = listOf("main", "debug", "release", "benchmarkRelease", "test", "androidTest", "testDebug")

    // I nomi vietati sono scritti in due pezzi: questo file non contiene mai il nome intero, cosi' non si segnala da solo.

    /** Le due librerie dei motori (coordinate o chiavi di appDeps) in un build.gradle: LiteRT-LM e LiteRT. */
    val ENGINE_LIBS_IN_BUILD = Regex("""\bcom\.google\.ai\.edge\.lite""" + """rt|\bappDeps\.(lite""" + """rtlmAndroid|lite""" + """rt)\b""")

    /** I pacchetti delle due librerie dei motori nei sorgenti. */
    val ENGINE_PACKAGES = Regex("""\bcom\.google\.ai\.edge\.lite""" + """rt|\borg\.tensorflow\.li""" + """te\b""")

    /** Migrazione R35 (Fase 5, D-R35-1): l'OCR offline dell'engine (Tesseract 5), modulo e pacchetto. */
    const val VIEWER_OCR = "engine-viewer-" + "ocr"
    val VIEWER_OCR_IN_BUILD = Regex("""project\(\s*['"]:engine-viewer-""" + """ocr['"]\s*\)""")
    val VIEWER_OCR_PACKAGE = Regex("""\bdev\.antigravity\.fluidengine\.viewer\.o""" + """cr\b""")

    /**
     * Migrazione R35 (Fase 5, D-R35-1): ML Kit, le sue statistiche (DataTransport), la chiave di appDeps di prima e i Play services di ML Kit,
     * vietati in ogni build.gradle; i due pacchetti, vietati nei sorgenti di produzione e nei manifest.
     */
    val GOOGLE_OCR_IN_BUILD = Regex(
      """\bcom\.google\.ml""" + """kit\b|\bcom\.google\.android\.data""" + """transport\b|\bappDeps\.ml""" + """kit\w*|\bplay-services-ml""" + """kit""",
    )
    val GOOGLE_OCR_PACKAGES = Regex("""\bcom\.google\.ml""" + """kit\b|\bcom\.google\.android\.data""" + """transport\b""")

    /**
     * Migrazione R35 (Fase 5, D-R35-3): il trasporto e i fornitori di engine-ai che la galleria non nomina mai (regola 3). Di `ai.provider` e'
     * ammesso solo `ContentPart` (la parte immagine di `guarda_foto`); `ai.tools`, `ai.bridge` e il resto restano liberi.
     */
    val ENGINE_AI_TRANSPORT = Regex(
      """\bdev\.antigravity\.fluidengine\.ai\.(?:n""" + """et|orches""" + """trator|ke""" + """ys|spe""" + """ech)\b|""" +
        """\bdev\.antigravity\.fluidengine\.ai\.pro""" + """vider\.(?!ContentPart\b)[\w*]""",
    )

    /** Migrazione R35 (Fase 5): moduli dell'engine fuori dal perimetro (HTTP verso i server MCP; un secondo LiteRT-LM). */
    val ENGINE_OUT_OF_SCOPE_IN_BUILD = Regex("""['"]:engine-(?:ai-m""" + """cp|search-sem""" + """antic)['"]""")

    /** I due soli file di engine-ai con codice HTTP, esenti per nome dalla regola 5 (mai raggiunti dalla galleria, tolti da R8). */
    val ENGINE_AI_NET_FILES = setOf(
      "engine/engine-ai/src/main/kotlin/dev/antigravity/fluidengine/ai/net/AiHttp.kt",
      "engine/engine-ai/src/main/kotlin/dev/antigravity/fluidengine/ai/net/AiErrorMapper.kt",
    )

    val LITERT_PACKAGE = Regex("""\bcom\.google\.ai\.edge\.lite""" + """rt\.|\borg\.tensorflow\.li""" + """te\b""")

    val MLKIT_INITIALIZE = Regex("""\bMl""" + """Kit\s*\.\s*initialize\b""")

    val CONSENT_BUILT = Regex("""\bTextReading""" + """Consent\s*\(""")
    val CONSENT_DECLARED = Regex("""\bclass\s+TextReading""" + """Consent\b""")
    val CONSENT_PAGE = Regex("""^feature-search/src/main/kotlin/dev/pampa/mycloudgallery/feature/search/(.+/)?TextReading""" + """Activation\w*\.kt$""")

    /** Client HTTP/TLS: cio' che serve per parlare con un server web (i socket di core-network e core-nas restano permessi). */
    val HTTP_CLIENT = Regex(
      """\bjavax\.net\.s""" + """sl\b|\bjava\.net\.U""" + """RL\b|\b(Http|Https)?URL""" + """Connection\b|\bSSL""" + """Socket\w*\b|\bandroid\.net\.ht""" + """tp\b|\bokht""" + """tp3\b|\bretro""" + """fit2\b|\bio\.kt""" + """or\b|\bCro""" + """net\w*\b""" +
        // I3 (revisione di Fase 6): `Network.openConnection` (la rete scelta dal sistema, senza `java.net.URL` in vista), il gestore dei
        // download di sistema, le pagine web, `HttpEngine` per nome e il client di `java.net.http`. `openStream` da solo non si vieta: e' il
        // nome di una nostra sorgente di byte (core-imaging); chi apre un URL deve comunque nominare `java.net.URL`, gia' vietato.
        """|\.open""" + """Connection\s*\(|\bDownload""" + """Manager\b|\bWeb""" + """View\w*\b|\bandroid\.web""" + """kit\.Web\w*|\bHttp""" + """Engine\b|\bjava\.net\.ht""" + """tp\b|\bUrl""" + """Request\b""",
    )

    /** Il file che DEFINISCE la regola "nessuna rete" (le stringhe con i nomi vietati sono il suo contenuto). */
    val HTTP_RULE_DEFINITIONS = setOf("core-common/src/main/kotlin/dev/pampa/mycloudgallery/core/common/testing/NoNetworkSources.kt")

    /**
     * Fluid Engine 4.0 R35: `engine-ui` porta il contenitore web chiuso `FluidWebContent` (senza rete, JS spento) in due file di
     * piattaforma. MyCloud Gallery non lo usa mai (verificato sopra): in release R8 rimuove ogni riferimento a WebView dal DEX.
     */
    val ENGINE_UI_CLOSED_WEB_FILES = setOf(
      "engine/engine-ui/src/main/kotlin/dev/antigravity/fluidengine/ui/fluid/Fluid" + "WebClosedView.kt",
      "engine/engine-ui/src/main/kotlin/dev/antigravity/fluidengine/ui/fluid/Fluid" + "WebPlatform.kt",
    )
    val ENGINE_UI_WEB_API = Regex("""\b(?:remember)?Fluid""" + """Web[A-Za-z0-9_]*\b""")

    /** Chi usa l'eccezione di `NoNetworkSources` (la funzione con un pacchetto ammesso). */
    const val NETWORK_EXCEPTION_NAME = "violations" + "Except"
    val NETWORK_EXCEPTION = Regex("""\bviolations""" + """Except\b""")
    val NETWORK_EXCEPTION_USERS = setOf(
      "feature-update/src/test/kotlin/dev/pampa/mycloudgallery/feature/update/NoNetworkSourcesTest.kt",
      "core-models/src/test/kotlin/dev/pampa/mycloudgallery/core/models/NoNetworkSourcesTest.kt",
      "feature-map/src/test/kotlin/dev/pampa/mycloudgallery/feature/map/NoNetworkSourcesTest.kt",
      "core-common/src/test/kotlin/dev/pampa/mycloudgallery/core/common/testing/NoNetworkSourcesTest.kt",
      "core-common/src/main/kotlin/dev/pampa/mycloudgallery/core/common/testing/NoNetworkSources.kt",
    )

    val DOWNLOAD_PACKAGE = Regex("""\bdev\.pampa\.mycloudgallery\.core\.models\.down""" + """load\b""")

    val TOP_LEVEL_DECLARATION = Regex("""(?m)^(?:(?:public|internal|private|data|sealed|abstract|open|enum|fun|value|annotation|inline)\s+)*(?:class|interface|object|fun|val|var|typealias)\b""")

    /** core-search non vede questi moduli, nemmeno nei sorgenti (pacchetti). */
    val SEARCH_NEVER_SEES = listOf(MODELS, "core-index", "core-nas", "core-prepare", "core-nasops", "core-backup")
    val SEARCH_FORBIDDEN_PACKAGES = Regex(
      """\bdev\.pampa\.mycloudgallery\.core\.(mod""" + """els|in""" + """dex|na""" + """s|pre""" + """pare|naso""" + """ps|back""" + """up)\.""",
    )
    val AI_IMPORT = Regex("""\bdev\.pampa\.mycloudgallery\.core\.ai\.(\w+)""")

    /** Migrazione R35 (Fase 5, D-R35-3): core-search resta puro, cieco all'IA, alla ricerca e alla cassaforte dell'engine. */
    val SEARCH_FORBIDDEN_ENGINE_PACKAGES = Regex("""\bdev\.antigravity\.fluidengine\.(ai|sea""" + """rch|va""" + """ult)\b""")

    /** feature-search: niente NAS, niente indice, e dei motori e dei modelli solo contratti (e i fake nei test). */
    val FEATURE_SEARCH_FORBIDDEN_PACKAGES = Regex(
      """\bdev\.pampa\.mycloudgallery\.core\.(na""" + """s|in""" + """dex|naso""" + """ps|back""" + """up)\.|\bdev\.pampa\.mycloudgallery\.core\.(ai|models)\.(runtime|ocr|cutout|compute|down""" + """load|verify|source|shelf)\b""",
    )

    /** Chi legge il NAS, prepara o mostra la Libreria (e le loro fondamenta): non arriva mai alla ricerca. */
    val NEVER_SEE_SEARCH = listOf(
      "core-index", "core-nasmedia", "core-prepare", "core-library", "core-imaging", "core-nas", "core-trust", "core-model",
      "core-database", "core-mediastore", "core-metadata", "core-places", "core-rules", "core-nasops", "core-backup", "core-personal",
      "core-family", "feature-library", "feature-nas", "feature-viewer", "feature-backup", "feature-integrations",
    )

    /** §1.1 (+ Migrazione R35 Fase 5, D-R35-1: core-ai legge il testo con `:engine-viewer-ocr`). */
    val ALLOWED_DEPS: Map<String, Set<String>> = mapOf(
      MODELS to setOf("core-common", "core-model", "core-trust", "core-nas", "core-rules"),
      AI to setOf("core-common", "core-model", "core-trust", "core-index", "core-prepare", MODELS, "core-rules", VIEWER_OCR),
      SEARCH to setOf("core-common", "core-model", "core-database", "core-library", "core-places", AI),
      FEATURE_SEARCH to setOf(SEARCH, "core-library", "core-imaging", "core-designsystem", AI, MODELS, "core-common", "core-model", "core-describe"),
    )

    /** Chi puo' dipendere dai moduli nuovi (elenco chiuso). */
    val ALLOWED_DEPENDENTS: Map<String, Set<String>> = mapOf(
      // Fase 8 (P0): core-faces usa i soli contratti di core-ai e core-models (motori e catalogo dei volti); Phase8ArchitectureTest.
      MODELS to setOf(AI, FEATURE_SEARCH, "app", "core-faces"),
      AI to setOf(SEARCH, FEATURE_SEARCH, "app", "core-faces"),
      // Fase 7 (P0): core-albums usa i soli contratti di core-search (QueryParser, SearchEngine, Today); Phase7ArchitectureTest.
      SEARCH to setOf(FEATURE_SEARCH, "app", "core-albums"),
      FEATURE_SEARCH to setOf("app"),
    )

    val SKIP_METADATA = Regex("""Xskip-meta""" + """data-version-check""")

    /** L'API degli strumenti di LiteRT-LM (kotlin-reflect) e le AI pack di LiteRT (Play AI Delivery): dipendenze tolte. */
    val UNSUPPORTED_ENGINE_API = Regex(
      """\bcom\.google\.ai\.edge\.lite""" + """rtlm\.(Tool|ToolKt|ReflectionTool|ToolSet|ToolProvider|ToolManager|OpenApiTool|tool)\b|\bAiPack""" + """ModelProvider\b|\bcom\.google\.android\.play\.core\.ai""" + """packs\b""",
    )

    val VERIFIED_MODEL_BUILT = Regex("""\bVerified""" + """Model\s*\(""")

    // --- Migrazione R35, Fase 6 (regole 12 e 13) -----------------------------------------------------------------------------------------------
    const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    val COMPONENT_TAGS = listOf("activity", "activity-alias", "service", "receiver", "provider")
    const val PAMPA_RECEIVER = "dev.antigravity.fluidengine.account.PampaAccountChangedReceiver"
    const val PAMPA_ACTION = "dev.pampa.account.CHANGED"
    const val NOTIFY_RECEIVER = "dev.antigravity.fluidengine.notify.FluidNotifyReceiver"
    const val NOTIFY_RESTORE_RECEIVER = "dev.antigravity.fluidengine.notify.FluidNotifyRestoreReceiver"
    const val LOCKED_LOOK = "core-security/src/main/kotlin/dev/pampa/mycloudgallery/core/security/lock/LockedLook.kt"
    const val POLICY_BLOCK = """\s*:\s*\[([\s\S]*?)\n\s*\]"""
    val QUOTED = Regex("""'([^']+)'""")

    // Le virgolette nelle classi di caratteri sono scritte `\"`: la regex non cambia (`\"` e' `"`), e la pulizia dei commenti
    // (`NoNetworkSources.stripComments`, che non conosce le stringhe grezze) non scambia piu' il resto del file per una stringa e i commenti
    // che seguono per codice (la regola 12 trovava se stessa nella riga qui sotto).
    val ACCOUNT_IN_BUILD = Regex("""project\(\s*['\"]:engine-acc""" + """ount(-ui)?['\"]\s*\)""")
    val FEEDBACK_IN_BUILD = Regex("""project\(\s*['\"]:engine-feed""" + """back['\"]\s*\)""")
    val NOTIFY_IN_BUILD = Regex("""project\(\s*['\"]:engine-noti""" + """fy['\"]\s*\)""")
    val SECURITY_IN_BUILD = Regex("""project\(\s*['\"]:engine-secu""" + """rity['\"]\s*\)""")
    val DIAGNOSTICS_IN_BUILD = Regex("""['\"]:engine-dia""" + """gnostics['\"]""")

    /** Il tema comune con `ServiceLoader`: `EngineSettingsStore` (che lo cerca) e la sorgente stessa. */
    val SERVICE_LOADER_APPEARANCE = Regex("""\bEngine""" + """SettingsStore\b|\bEngineShared""" + """Appearance\b""")
    val ACCOUNT_PACKAGE = Regex("""\bdev\.antigravity\.fluidengine\.acc""" + """ount\b""")
    val FEEDBACK_PACKAGE = Regex("""\bdev\.antigravity\.fluidengine\.feed""" + """back\b""")
    val FEEDBACK_GITHUB = Regex("""\bFluidFeedback""" + """GitHub\b|\bgithub\s*=""")
    val SECURITY_PACKAGE = Regex("""\bdev\.antigravity\.fluidengine\.secu""" + """rity\b""")
    val SECURITY_IMPORT = Regex("""import\s+dev\.antigravity\.fluidengine\.secu""" + """rity\.(\w+)""")
    val SECURITY_ALLOWED = setOf("FluidLockedContent", "LocalFluidSecurityLabels", "FluidSecurityLabels", "FluidLockedContentTags")

    /** Il blocco dell'engine, il PIN dell'app, la cassaforte e il cancello biometrico di engine-security: mai nella galleria (E-S4, D-R35-6). */
    val SECURITY_FORBIDDEN = Regex(
      """\bFluid""" + """AppLock\w*\b|\bFluidVault""" + """Content\b|\brememberFluidBiometric""" + """Gate\b|\bFluidSystem""" + """Authenticator\b""" +
        """|\bFluidLock""" + """Authenticator\b""",
    )
  }
}
