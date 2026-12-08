# Piano di Migrazione e Rinnovamento — MyCloud Gallery su Fluid Engine 4.0 (R35)

**Ramo di lavoro:** `t3/fluid-engine-r35-migration`
**Stato:** **Piano approvato da Alessio (2026-12-07)** — Fase 0 avviata. Tutte le decisioni `D-R35-1`..`D-R35-7` confermate (§ 5).
**Engine target:** Fluid Engine `4.0.0-dev` **R35** — commit [`5616b73c29e1872aaee6a30436ce9ab4d1bf52db`](https://github.com/Casual76/fluid-engine/commit/5616b73c29e1872aaee6a30436ce9ab4d1bf52db) su `origin/t3/liquid-glass-engine`.
**Versione attuale app:** `1.1.0` (`versionCode = 4`, `dev.pampa.mycloudgallery`, GPL-3.0, Engine `3.0.4`).

---

## 1. Sintesi dell'Audit Tecnico

### 1.1 Punti di forza architetturali da preservare rigorosamente
MyCloud Gallery ha una base ingegneristica molto solida e disciplinata che **non va degradata** durante la migrazione:
- **Architettura modulare blindata:** 46 moduli galleria (`:app`, 29 `core-*`, 15 `feature-*`, `:benchmark`) senza cicli e protetti da **11 suite `*ArchitectureTest*.kt`**, **1.978 file unit test (16.144 `@Test`)**, **127 suite Roborazzi**, **17 suite accessibilità ATF (`checkRoboAccessibility`)**, **37 test instrumented** e **35 Macrobenchmark**.
- **Design system già pulito sulla 3.0:** **0** `RoundedCornerShape`, **0** `NavHost` legacy (100% `FluidNavHost`), **0** componenti deprecati 2.x/3.x (`FluidTabBar`, `FluidRouteMotionHost`, `FluidQuickAction`, `FluidHeroCard`, `FluidSheet`), **0** `ContentInset` hardcoded (`76.dp`) e **0** altezze fisse `42.dp` su `FluidButton`.
- **Motori di dominio superiori ai componenti generici per scala 100k+ foto:**
  - `MediaGrid` + `ColumnarTimelineSnapshot` (~80 B/item, layout `JUSTIFIED`/`SQUARE` precomputato off-main, `newestAtBottom`, chrome adattivo da ThumbHash senza GPU readback).
  - `ViewerOverlay` (Telephoto `0.19.0` 200 MP EXIF-aware + Media3 `1.11.1` su `SurfaceView` HDR + `RangeDataSource` Motion Photo + MagicTouch Cutout + streaming SMB).
  - `SafeUploadEngine` + `NasOpsEngine` (SMB 3.1.1 cifrato, append-only read-back SHA-256, UIDT Android 14+ senza cap 6h `dataSync`, journal Room).
  - `core-map` + `feature-map` (indice Morton 100k+, `TilePolicy` fail-closed su solo `tiles.openfreemap.org`, mappa mondiale 100% offline, regioni offline, `MiniMap` zero-rete solo RAM).
  - `core-security` (`AppLockGate` che smonta la composizione, multi-finestra, entry-point grace, `OverlayShield` `HIDE_OVERLAY_WINDOWS` + `filterTouchesWhenObscured`, `CredentialVault`/`FacesKeyStore` con `allowSoftwareKey = false`, regola E-S4 niente PIN app).
- **Toolchain 100% allineata a R35:** AGP `8.13.2`, Kotlin `2.2.20`, Compose BOM `2026.03.00`, Material 3 `1.5.0-alpha16`, `bcprov-jdk18on:1.85.2` (identico fra `smbj` ed `engine-account`, zero conflitti JCA), `maplibre:13.7.1`, `litertlm:0.18.1`, `media3:1.11.1`, `zxing:3.5.4`.

### 1.2 Bloccanti tecnici immediati dell'upgrade `3.0.4 → 4.0 R35`
Verificati direttamente sui sorgenti con `engine/` portato a `5616b73c`:

| # | Severità | Bloccante | File / Riferimento esatto | Rimedio pianificato |
|---|---|---|---|---|
| **B1** | **BLOCCANTE** | Checksum mancanti in `gradle/verification-metadata.xml` (`<verify-metadata>true</verify-metadata>`) | `engine-ui` aggiunge `androidx.webkit:webkit:1.14.0` e `androidx.startup:startup-runtime:1.2.0` (`engine-net` aggiunge `mockwebserver:4.12.0` test; `engine-widget` `glance-appwidget-testing:1.1.1` test) | Rigenerare i checksum SHA-256 solo per i nuovi artefatti (ispezionando il diff) |
| **B2** | **BLOCCANTE** | `Phase6ArchitectureTest` fallisce su `engine-ui` 4.0 (`FluidWeb*.kt` usa `WebView`/`android.webkit.*`) e ha `engineModules` hardcoded a 5 moduli | [Phase6ArchitectureTest.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/core-common/src/test/kotlin/dev/pampa/mycloudgallery/core/common/architecture/Phase6ArchitectureTest.kt#L172-L250) + [check.ps1](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/tools/check.ps1#L1740) | Consentire `engine/engine-ui/.../web/` nel sorgente (senza mai chiamare `FluidWebContent` nell'app, così R8 lo elimina dal DEX release) e aggiornare la lista `engineModules` ai moduli approvati |
| **B3** | **BLOCCANTE** | `FluidShareFileProvider` (e `GlassStartup`) in `engine-ui/AndroidManifest.xml` non sono nella whitelist `releaseManifestPolicy` | [verify-release-manifest.gradle](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/gradle/verify-release-manifest.gradle#L179-L220) | Rimuovere `FluidShareFileProvider` in `droppedLibraryComponents` (se continuiamo a usare `IntegrationFileProvider`) oppure ammetterlo in `allowedThirdPartyComponents` + [docs/sicurezza.md](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/docs/sicurezza.md) §4-bis; verificare `GlassStartup` |
| **B4** | **BLOCCANTE** | `engine.properties` fermo a `3.0.4` (senza `engine.commit`) → `engine-doctor.ps1` fallisce | [engine.properties](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/engine.properties) | Aggiornare a `engine.version=4.0.0-dev`, `engine.commit=5616b73c29e1872aaee6a30436ce9ab4d1bf52db` e lista `engine.modules` (F8.40) |
| **B5** | **CRITICO (Sicurezza)** | **Vulnerabilità Confused Deputy in `ShareReceiverActivity`** | [ShareReceiverActivity.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/feature-integrations/src/main/kotlin/dev/pampa/mycloudgallery/feature/integrations/receive/ShareReceiverActivity.kt), [IncomingOrigins.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/feature-integrations/src/main/kotlin/dev/pampa/mycloudgallery/feature/integrations/receive/IncomingOrigins.kt), [IncomingStager.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/feature-integrations/src/main/kotlin/dev/pampa/mycloudgallery/feature/integrations/receive/IncomingStager.kt) | Adottare `:engine-share-in` (`F8.154`/`F8.156` SEC-33): `ComponentCaller.checkContentUriPermission` fail-closed API 35+, `launchedFromUid` API 34, `ClipData`+grant <34, fix `onNewIntent`, `openAssetFileDescriptor`+`checkError()`, filtro BiDi `U+202E`, `copiesToReview` |
| **B6** | **ALTO (Bug R35)** | `AdminRecoveryScreen.kt:222` usa `SecureInput.hidden` senza `secret = true` né `showClearButton = false` → con R35 mostrerebbe la goccia `×` su un campo password | [AdminRecoveryScreen.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/feature-settings/src/main/kotlin/dev/pampa/mycloudgallery/feature/settings/family/AdminRecoveryScreen.kt#L222-L229) | Impostare `secret = true` (o `showClearButton = false`) |
| **B7** | **ALTO (Regola 4.0)** | Manca `window.isNavigationBarContrastEnforced = false` dopo `enableEdgeToEdge()` su API 29+ | [MainActivity.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/app/src/main/kotlin/dev/pampa/mycloudgallery/MainActivity.kt#L143), `PickerActivity.kt`, `ShareReceiverActivity.kt` | Impostarlo su tutte e 3 le Activity (evita fascia scura sotto la pillola e i fogli con navigazione a 3 tasti) |
| **B8** | **ALTO (Lingua F8.53/F8.119)** | Risorse app 100% italiano in `values/` (nessun `values-it/`), `LocalFluidLabels` non fornito → su telefoni non IT i controlli `engine-ui` 4.0 uscirebbero in inglese | [GalleryTheme.kt](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/core-designsystem/src/main/kotlin/dev/pampa/mycloudgallery/core/designsystem/theme/GalleryTheme.kt) | Fornire `LocalFluidLabels provides FluidLabels()` (italiano coerente) finché l'app resta solo IT |
| **B9** | **MEDIO** | `FluidButtonSize.Medium` passa da 42 dp a 48 dp (R6-C4b) su 11 call site; `FluidScreenDefaults.GlassFadeTail` deprecato in `GalleryTopBar.kt:262`; `engine-widget` porta `ui-test-manifest` in debug; `core-common/build.gradle` esclude `engine/**` dagli input cache Gradle; `manifest.json:30` mojibake UTF-8 | `GalleryGridChrome.kt`, `GalleryTopBar.kt`, `core-common/build.gradle`, `manifest.json` | Verificare i 11 layout, rimuovere deprecati, includere `engine/engine-*/src/main` negli input dei test architetturali, sanare mojibake |

### 1.3 Debito tecnico residuo da tenere in vista (non bloccante ma da coordinare)
- `AboutScreen.kt` itera manualmente `FluidEngineLicenses` (policy D18/D24: zero link cliccabili / nessun browser) — va verificato che le 3 nuove licenze R35 (`Material Symbols`, `Haze`, `ThumbHash`) + eventuali nuovi moduli compaiano correttamente senza aprire URL.
- `DialogsUseTest.kt` oggi vieta `FluidAlert` fuori da `GalleryDialog.kt`: va aggiornato in modo controllato consentendo `FluidAlert(..., inHost = true)` / `FluidConfirmationDialog` dentro `FluidGlassModalHost` e mantenendo `OverlayShield` + `filterTouchesWhenObscured` sulle conferme critiche.
- Debiti post-1.1.0 da `docs/decisioni.md`: indagine ANR S22, esportazione diagnostica vuota, diagnostica "giorni senza lettura manifest", decisione `5B I3` (avviso "Prima mettilo al sicuro" da selezione multipla).

---

## 2. Matrice di Adozione dei Moduli Ecosistema Pampa

| Modulo / Famiglia | Decisione proposta | Perché | Vincoli / Impatto |
|---|---|---|---|
| **`:engine-foundation` + `:engine-ui` 4.0 R35** *(già inclusi)* | **SÌ — Core (Fasi 0–2)** | Porta tutto Liquid Glass 4.0 (`Liquid`, vetro adattivo, `FluidScrollEdge`, `toolbar { }`, Salto Estetico R35 completo), **`FluidTransfersPage` (`failureAction` F8.121)**, **`FluidTransferActivity` (F8.111)**, **`FluidStories` (F8.99)** per Ricordi, **`FluidBeforeAfter`** per «Vedi originale», **`FluidFastScroller`**, **`FluidGlassSheet`** per Mappa | Checksum `webkit:1.14.0` + `startup-runtime:1.2.0`; fix `Phase6ArchitectureTest`; whitelist `FluidShareFileProvider` |
| **`:engine-widget` 4.0** *(già incluso)* | **SÌ — Fase 2** | **`FluidWidgetShowcase` (F8.25)** (anteprima reale per taglia 2×2/4×2/4×4 + «Aggiungi alla Home» in Impostazioni → Widget) + layout `fontScale`/`stacked` | Rispettare `Phase10ArchitectureTest`: esporre lo slot da `:feature-widget` via `:app`, usando frame sintetici senza foto reali |
| **`:engine-net` + `:engine-update` 4.0** *(già inclusi)* | **SÌ — Fase 0** | Upgrade in-place mantenendo `GuardedUpdateHttp`/`GuardedUpdateInstaller`; chiamare `EngineConditions.install(context)` per adattamento termico/risparmio degli effetti UI (senza sostituire `core-network`/`core-rules`) | Zero nuovi permessi |
| **`:engine-share-in` (`F8.154`/`F8.156`)** *(nuovo)* | **SÌ — Priorità Critica (Fase 3)** | Chiude la vulnerabilità **Confused Deputy (SEC-33)** su `ShareReceiverActivity` (`ComponentCaller` fail-closed API 35+) + `openAssetFileDescriptor`/`checkError` + filtro BiDi + `copiesToReview` + `retry()`, preservando `IncomingMime`, `ImageBounds` e dedup SHA-256 | Zero nuove librerie terze; zero nuovi permessi |
| **`:engine-media` (`F8.14`/`F8.147`)** *(nuovo)* | **SÌ — Alta Priorità (Fase 3)** | 1) **`FluidDeliveryThumbnailEffect` (`F8.147`)** su media solo-NAS in scaricamento + upgrade `PickerScreen` con `FluidPreviewGrid` (scelta numerata, drag-select, anteprima long-press). 2) **`FluidMediaSourceProvider`** (`dev.pampa.mycloudgallery.fluidmedia`, previsto in F12 dell'engine!): espone foto NAS + ricerca semantica alle altre app Pampa | Zero librerie terze; se attiviamo `FluidMediaSourceProvider`, aggiunge 1 `<provider exported="true">` same-signature → aggiornamento `releaseManifestPolicy`, `Phase5BArchitectureTest` e deroga mirata a D32 (**Domanda D-R35-3**) |
| **`:engine-editor` (`F8.15`/`F8.147`) + `:engine-ink` (`F8.16`)** *(nuovi)* | **SÌ — Alta Priorità (Fase 4)** | **Primo editor foto integrato non-distruttivo** (14 regolazioni AGSL + Auto + ritaglio/raddrizzamento + **`cropOnly` F8.147** che chiude anche `VE-4` rotazione HEIC/RAW) con ricetta `FluidImageEdit.encode()` integrata in `VersionKind.EDITED` / `Versioni/` + Markup (`engine-ink`, preservando EXIF di scatto) | `engine-editor`: zero librerie/permessi (avviso SDR su Ultra HDR). `engine-ink`: aggiunge `androidx.ink:1.0.0` (~1,3 MB arm64) → checksum + licenza Apache-2.0 (**Domanda D-R35-2**) |
| **`:engine-viewer-graphics` (+ `:engine-viewer`)** *(nuovi)* | **SÌ — Media-Alta (Fase 4)** | Decoder per RAW (CR2/CR3/NEF/ARW), TIFF multipagina, PSD/PSB, SVG/SVGZ in `core-imaging`/`feature-viewer`, **senza** sostituire `ViewerOverlay` (Telephoto + Media3 SurfaceView HDR + Motion Photo) | ~186 KB DEX, AndroidSVG Apache-2.0; zero permessi |
| **`:engine-viewer-ocr` (+ `:engine-scan-core`)** *(nuovi)* | **DA CONFERMARE (Fase 5 — D-R35-1)** | Sostituisce ML Kit OCR con Tesseract 5 100% locale: **elimina Google/Firebase `DataTransport`**, disclaimer privacy e bonifica DB; aggiunge `SheetReading` (raddrizzamento fogli, errore 21,7% → 2,1%) + UX Live Text (velo, ricerca in-foto, data-detector) | Trade-off: +~14 MB in `arm64-v8a` (+2–4 MB con `eng.traineddata` per `ita+eng`), solo 64-bit (ok: release è già solo `arm64-v8a`), più lento in batch su 50k foto e leggermente meno preciso su insegne curve |
| **`:engine-ai-bridge` (+ `:engine-ai` + `:engine-search`)** *(nuovi)* | **DA CONFERMARE (Fase 5 — D-R35-3)** | 1) `GalleryAiToolHostProvider`: espone `cerca_in_pampa` (ricerca semantica + FTS4, mai Nascosti, `AppLockGate` prima/dopo) e **`vettori_del_testo`** sul modello `QUERY_270M` già presente (stesso identico SHA-256 `2d079ee2…` → risparmia 164 MB alle altre app Pampa!; normalizzando Space ID `_`/`-`). 2) Opzionale «Chiedi ad Aria» (`AiAssistClient`: `dev.pampa.mycloudgallery` è già in `AiAssistPolicy` con `Answering`; per inviare foto dal visore servirebbe `ScopeFile` da `[Fluid engine v4]`) | Deroga mirata a D32 (same-signature inter-app Pampa) + `releaseManifestPolicy` + deep link `MainActivity` |
| **`:engine-account` + `:engine-account-ui`** *(nuovi)* | **DA CONFERMARE (Fase 6 — D-R35-4)** | `dev.pampa.mycloudgallery` è già in `AppPolicy` con `emptyMap()` e `Places.NEVER` (zero cloud sync, zero luoghi condivisi): servirebbe per **tema condiviso Pampa Store (F10.8)**, pagina **Aspetto** e riga **Account Pampa** in Impostazioni | `PampaAccountChangedReceiver` (`exported="true"` senza permesso) in `releaseManifestPolicy`; riconciliare `AppIconSwitcher` (3 alias) vs `PampaAppIcons`; deroga D32; i familiari senza Store restano indipendenti |
| **`:engine-notify`** *(nuovo)* | **DA CONFERMARE (Fase 6 — D-R35-5)** | Live Updates promossi Android 16 (chip in barra di stato) per Backup / Operazioni NAS / Libera spazio UIDT con titoli **solo numerici** | Aggiunge permesso `POST_PROMOTED_NOTIFICATIONS` + 2 receiver non esportati in `releaseManifestPolicy` + verifica C17 (zero extras sensibili) |
| **`:engine-feedback`** *(nuovo, standalone)* | **OPZIONALE (Fase 6 — D-R35-5)** | «Segnala un problema» in Impostazioni → Diagnostica (ZIP WhatsApp / GitHub Issue precompilata) iniettando l'output sanificato di `DiagnosticsExporter`, senza `engine-diagnostics` (F8.69) | Solo `<queries>` WhatsApp, zero HTTP, zero permessi |
| **`:engine-vault` / `:engine-security`** *(nuovi)* | **SOLO SELETTIVO / D-R35-6** | **NON sostituire** `AppLockController` (E-S4 no PIN app, smontaggio UI, multi-finestra, entry-point grace, `OverlayShield`) né `CredentialVault`/`FacesKeyStore` (`allowSoftwareKey = false`). Valutabile solo per estetica `FluidLockedContent` o *nuova* cache cifrata locale per miniature Nascosti (AppFuse) | Evita regressioni di sicurezza E-S4 e multi-finestra |
| **`:engine-transfer`, `:engine-sync`, `:engine-revisions`, `:engine-map`, `:engine-diagnostics`, `:engine-qr`, `:engine-scan`, `:engine-viewer-{office,archive,data,3d,ar,pdf}`** | **SCARTATI** | • `engine-transfer`: solo HTTP/FGS 6h (usiamo solo la sua **UI** da `engine-ui`!).<br>• `engine-sync`/`-revisions`: cloud relay negato da `AppPolicy` + diff testo.<br>• `engine-map`: bypassa `TilePolicy`, salva 240 snapshot su disco, no mappa offline/regioni/100k Morton (usiamo solo `FluidGlassSheet` da `engine-ui`!).<br>• `engine-diagnostics`: contiene `HttpURLConnection` (viola `Phase6ArchitectureTest`).<br>• `engine-qr`: solo encode (manca camera).<br>• `engine-scan`: CameraX `1.6.2` confligge con Hilt `2.58` (Dagger `2.59`). | Zero bloat, zero regressioni di privacy/sicurezza |

---

## 3. Piano Dettagliato a Fasi

### Regole trasversali obbligatorie per OGNI fase
- **Gradle & VM:** **sempre** tramite `gradle-slots` MCP (`gradle_prepare`), `--max-workers=2`, `-Pkotlin.daemon.jvmargs=-Xmx4096m`, `JAVA_TOOL_OPTIONS="-Duser.language=it -Duser.country=IT"`, max 1–2 lotti concorrenti.
- **TDD obbligatorio:** prima test rossi (unit / UI / architettura / sicurezza), poi implementazione verde, poi verifica completa (`galleryTest`, ATF `checkRoboAccessibility`, Roborazzi).
- **Accessibilità & qualità:** 200% font scale, RTL, chiaro/scuro, contrasto AAA/4,5:1, movimento ridotto, TalkBack.
- **Sicurezza & segreti:** verifica `SECRET_HITS=0` sul diff prima di ogni commit/push; mai committare `local.properties` o keystore; ogni modifica a `releaseManifestPolicy` va documentata in `docs/sicurezza.md` §4-bis.
- **Review indipendente obbligatoria a fine fase:** un agente fresco di **modello diverso dall'autore** (rotazione tra **Claude Opus 5.5** primario, **GPT-6.2 Sol `xhigh`** e **Gemini 4 Neon `xhigh`**).
- **Bug dell'engine:** mai patchare `engine/` di nascosto; coordinare su `[Fluid engine v4](t3-thread://v2/0c1f503b-15df-4bc4-b7b1-2a6da10718fe/de03f6aa-4554-40f4-8fd1-abdcf2ed6bd5)`.

---

### Fase 0 — Fondamenta R35, Build Verde e Compatibilità (Zero cambi prodotto)
**Obiettivo:** portare il repository a compilare e passare tutta la suite `galleryTest` + `assembleDebug` + `assembleRelease` su Fluid Engine `4.0.0-dev` R35 (`5616b73c`) senza regressioni.
- **Attività:**
  1. Normalizzazione LF `gradlew` + verifica `.gitattributes` (`gradlew text eol=lf` già presente) + sanare mojibake `manifest.json:30`.
  2. Aggiornare `engine.properties` a `engine.version=4.0.0-dev` + `engine.commit=5616b73c29e1872aaee6a30436ce9ab4d1bf52db` (F8.40).
  3. Aggiornare `gradle/verification-metadata.xml` aggiungendo i checksum verificati di `androidx.webkit:1.14.0`, `androidx.startup:startup-runtime:1.2.0` (e transitive test necessarie), ispezionando riga per riga il diff.
  4. Aggiornare `Phase6ArchitectureTest.kt` (consentire `engine/engine-ui/.../web/` solo nel sorgente, verificare che R8 rimuova `WebView` dal DEX release) e `core-common/build.gradle` (includere sorgenti `engine/` negli input dei test architetturali).
  5. Aggiornare `gradle/verify-release-manifest.gradle` + `docs/sicurezza.md` §4-bis per `FluidShareFileProvider` (rimosso in `droppedLibraryComponents` se non usato, oppure whitelisted) e `GlassStartup` (Startup `InitializationProvider`); verificare `ui-test-manifest` da `engine-widget` in debug.
  6. **3 fix immediati R35:**
     - `window.isNavigationBarContrastEnforced = false` (API 29+) dopo `enableEdgeToEdge()` in `MainActivity`, `PickerActivity`, `ShareReceiverActivity`.
     - `LocalFluidLabels provides FluidLabels()` in `MyCloudGalleryTheme` (`GalleryTheme.kt`).
     - `secret = true` / `showClearButton = false` sul campo password in `AdminRecoveryScreen.kt:222`.
     - Sostituire `FluidScreenDefaults.GlassFadeTail` deprecato in `GalleryTopBar.kt:262`; chiamare `EngineConditions.install(context)` all'avvio; verificare i 11 `FluidButtonSize.Medium` (42 → 48 dp) e `AboutScreenTest` con le 3 nuove licenze in `FluidEngineLicenses`.
- **Verifica & Review:** `assembleDebug`, `assembleRelease` (con `verifyReleaseManifest`), `galleryTest` (inclusi tutti gli `*ArchitectureTest*` e i 17 test ATF), verifica DEX assenza `WebView`/`testing`. Review indipendente di modello diverso.

---

### Fase 1 — Core Design System & Salto Estetico R35 (Ondata Fondamenta)
**Obiettivo:** rinnovare `core-designsystem` e le superfici comuni dell'app con il linguaggio Liquid Glass 4.0 + Salto Estetico R35, massimizzando il ROI trasversale su tutte le 69 schermate.
- **Attività:**
  1. **Popover `MORPH` (F8.140):** abilitare su `GalleryMenuButton`, `GalleryViewerMenuButton` (rimuovendo il codice morto `ViewerDropletMenu = false` / `FluidMorphMenu*`), `GalleryChromePopoverAnchor`, `GalleryFilterMenu`.
  2. **`FluidIcons` peso 500:** migrare il vocabolario di `core-designsystem` (`GalleryTabBar` con `FluidIcons.Filled.*`, `GalleryIcons`, `GalleryTopBar`, `GalleryGlassButtons`, `GalleryActionBar`, `GalleryMenu`, `GalleryBadge`), correggere i 2 `Icons.Outlined.Info` (`GalleryInfo.kt:63`, `LibraryCloud.kt:532`), e generare eventuali glifi di dominio mancanti allo stesso peso 500 via `engine/tools/icons/gen_fluid_icons.py` (evitando il mix visivo tra peso 500 e Material Rounded).
  3. **`FluidGlassButtonGroup` (F8.137):** adottare in `GalleryActionBar` (viewer), `GalleryTopChrome` (`GalleryChromeCapsule`), `GalleryChromeActionBar` (verificando contrasto adattivo su foto chiare/scure) e nelle barre multi-tasto (`AlbumList`, `AlbumsTab`, `PeopleList`, `MapScreen`).
  4. **`FluidGlassTabs` (F8.135):** sostituire il tab strip custom `DuplicatesTabs.kt` (`Identici | Simili`) e aggiornare i 3 `FluidSegmentedControl` (`GalleryGridLevelBar` `Anni · Mesi · Giorni · Tutte`, `ApprovalScreen` `Codice | Scansiona QR`, `LocalSteps` qualità anteprime).
  5. **`FluidAlert` / `FluidConfirmationDialog` concentrici (F8.136):** eliminare l'unico `AlertDialog` + `OutlinedTextField` Material rimasto (`NasUnfreezeDialog.kt`) migrando a `FluidAlert(inHost = true)` + `FluidTextField`; aggiornare `DialogsUseTest.kt` garantendo `inHost = true` (stessa finestra protetta) e conservando `GalleryConfirmSheet` + `OverlayShield` + `filterTouchesWhenObscured` sulle 4 conferme distruttive/critiche.
  6. **`FluidNotificationHost` (F8.106/F8.120/F8.131):** montare in `GalleryRoot` per gli avvisi con «Annulla» in basso vicino al pollice (evitando overlap su tab bar, barra selezione e tastiera).
  7. **`FluidFastScroller` (F7.25):** adapter `MediaGridFastScrollTarget` su `MediaGridState` al posto di `GalleryScrubber` (lente `GlassDrop`, zero jank primo frame).
- **Verifica & Review:** unit test + test UI chiaro/scuro/200%/RTL + 17 test ATF + aggiornamento controllato baseline Roborazzi + verifica assenza `AlertDialog`/`OutlinedTextField` Material. Review indipendente di modello diverso.

---

### Fase 2 — Rinnovamento Feature R35 (Toolbar 4.0, Trasferimenti UI, Ricordi `FluidStories`, Widget Showcase, Mappa)
**Obiettivo:** completare il Salto Estetico su tutti i moduli `feature-*` e adottare i grandi componenti già inclusi in `engine-ui`/`engine-widget` 4.0 (zero nuovi moduli!).
- **Attività:**
  1. **`FluidScreen` 4.0 `toolbar { }` dichiarativa + `FluidSelectionToolbar`:** migrare tutte le 11 schermate con `actions = { }` (`CollectionsTab`, `AlbumsTab`, `AlbumList`, `AlbumPage`, `Suggestions`, `MemoryPage`, `PeopleList`, `Others`, `PersonPage`, `FaceReview`, `EmptyTab`), adottando `FluidSelectionToolbar` su `PeopleList`/`Others`/`FaceReview`/`CollectionsTab`.
  2. **Controlli Salto Estetico per-feature:**
     - `FluidCheckbox` (F8.135): `MergeSheet`, `SimilarSection`, `FaceGrid`, `PeoplePickerSheet`, checklist router FRITZ!Box (`ClosingScreens`).
     - `FluidSelect` GOOEY (F8.145): `SmartEditorParts`, `WidgetSettingsScreen`, `SecurityScreen`, `RulesScreen`, `FreeSpaceSummary`, `AlbumListScreen`.
     - `FluidDropletActionButton` (F8.143): `UpdatePanel`, `TripsScreen`, `NasAddressScreen`/`AccountScreen`, `ApprovalScreen`, `BackupHero`.
     - `FluidGlassBadge` (F8.145): `MotionBadge` (viewer), badge «Nuovo» su copertine Ricordi/Raccolte, `DiagnosticsScreen` (mai sulle celle 100k della griglia).
     - `FluidSweep` / `FluidFullScreenConfirmation` (F8.146): fine onboarding (`SummaryScreen`), `FreeSpaceScreen` (`Done`), `ApprovalScreen`, `FirstBackupSheet`.
     - `FluidExpandableSearch` (F8.142): ricerche locali (`PeoplePickerSheet`, `RegionsScreen`); per `GallerySearchBar` principale (CG-2 ottimizzato), allineamento goccia `×` e verifica costo GPU prima di qualsiasi riscrittura.
     - `FluidIcons` peso 500 progressivo su tutte le schermate `feature-*`.
  3. **Centro Trasferimenti UI (da `engine-ui` + `engine-foundation` 4.0, senza coda HTTP):**
     - Adattatore UI `FluidTransfersPage` (con `failureAction` `F8.121` e direzioni file `F8.36`) per `NasOperationsScreen`, coda `Backup`, `Incoming` e `PendingTasks` (agganciando `ClockJumpSheet` a `Review`/`failureAction`).
     - Pillola globale `FluidTransferActivity` (`F8.111`, «Serve una scelta» vs «In pausa», spunta solo sul lavoro mostrato) in `FluidActivityHost` alla radice.
  4. **Ricordi → `FluidStories` (F8.99):** migrare `PlayerScreen` su `FluidStories` ospitando `PlayerStage` (Ken Burns + clip video) nello slot `background`, `PlayerEndCard` in chiusura, «Tempo per agire», TalkBack, preservando rigorosamente `FinalFilter.hiddenAmong` reattivo e gestione `AudioFocus` musica.
  5. **Widget → `FluidWidgetShowcase` (F8.25):** esporre lo slot vetrina (anteprima reale 2×2/4×2/4×4 con frame sintetici senza foto utente + «Aggiungi alla Home») da `:feature-widget` e collegarlo a `WidgetSettingsScreen` via `:app` (rispettando `Phase10ArchitectureTest`).
  6. **Mappa (`feature-map`) → `FluidGlassSheet`:** adottare il foglio a 3 detent con stato salvabile (`FluidSheetDetent.Saver`) dentro `feature-map`, mantenendo `MapLibreInit`, `TilePolicy`, `GeoPointIndex`, `SurfaceView` e `MiniMap` 100% intatti.
  7. **Confronto «Vedi originale» → `FluidBeforeAfter`:** integrare la tendina prima/dopo in `feature-viewer` (`BackupActions.kt`) per confrontare `ORIGINAL` vs `EDITED`.
- **Verifica & Review:** test TDD di ogni adapter (`TransfersUiAdapter`, `MemoriesStories`, `WidgetShowcase`, `ViewerBeforeAfter`), ATF, Roborazzi, 200%, RTL, chiaro/scuro. Review indipendente di modello diverso.

---

### Fase 3 — Sicurezza Share-In (`engine-share-in`) & Ecosistema Media (`engine-media`)
**Obiettivo:** chiudere la vulnerabilità critica Confused Deputy SEC-33 in `ShareReceiverActivity` e collegare MyCloud Gallery al contratto media dell'ecosistema Pampa (`F8.14`/`F8.147`).
- **Attività:**
  1. **`:engine-share-in` (`F8.154`/`F8.156`):**
     - Includere `:engine-share-in` in `settings.gradle` + aggiornare `Phase6ArchitectureTest` e `engine.properties`.
     - Migrare `ShareReceiverActivity` + `ReceiveRequest` + `IncomingStager` su `FluidShareIn.read` (cattura sincrona di `ComponentCaller` in `onCreate`/`onNewIntent` API 35+, `launchedFromUid` API 34, `ClipData`+grant <34, origin resolution via `PackageManager`) e `FluidShareInCopy` su `noBackupFilesDir/incoming/`.
     - Preservare i layer di valore di Gallery: `FluidShareInPolicy` (2 GiB/file, 4 GiB/share, 500 file, 1 GiB margine libero), sniffing `IncomingMime`, anti-decompression-bomb `ImageBounds`, deduplica SHA-256.
     - Esporre `copiesToReview` (`F8.154`) e `retry()` nella UI di `ShareReceiverActivity`.
     - Test avversariali TDD dedicati: URI MediaStore senza grant da app non privilegiata (`UnsafeUri`), `onNewIntent` API 35, `U+202E` BiDi spoofing, pipe troncata (`checkError`), recovery dopo morte processo (`copiesToReview`).
  2. **`:engine-media` (`F8.14`/`F8.147`):**
     - Includere `:engine-media` in `settings.gradle`.
     - **`FluidDeliveryThumbnailEffect` (`F8.147`)**: applicare ai media solo-NAS in scaricamento in `PickerScreen`, Libreria (`PhoneDownload`), Visore (`OriginalProgress.Reading`, `LibraryShare.Preparing`).
     - **Upgrade `PickerScreen`**: passare a `FluidPreviewGrid` con selezione ordinata numerata (`numbered = true`), drag-select, ricerca/album e anteprima long-press.
     - *(Se confermato in D-R35-3)* **`FluidMediaSourceProvider` (`dev.pampa.mycloudgallery.fluidmedia`)**: esporre la Libreria (vista corrente, ricerca semantica con `interpretation`, album, solo-NAS, `removeLocation`, `unlockPendingIntent` → `PickerActivity.ACTION_UNLOCK`, mai Nascosti) tramite URI opachi con TTL di `MediaDocumentsProvider`; aggiornare `releaseManifestPolicy`, `Phase5BArchitectureTest` e `docs/sicurezza.md` §4-bis.
- **Verifica & Review:** suite `feature-integrations`, test sicurezza Confused Deputy + contract test `FluidMediaSourceProvider`, `verifyReleaseManifest`, ATF. Review indipendente di modello diverso.

---

### Fase 4 — Editor Foto Non-Distruttivo (`engine-editor`), Markup (`engine-ink`) & Decoder RAW/PSD/SVG (`engine-viewer-graphics`)
**Obiettivo:** dare a MyCloud Gallery un editor foto nativo Liquid Glass completo, integrato nel sistema di versioni del NAS, più la lettura dei formati grafici avanzati.
- **Attività:**
  1. **`:engine-editor` (`F8.15` + `cropOnly` `F8.147`):**
     - Includere `:engine-editor` (zero nuove librerie, zero permessi).
     - Aggiungere azione «Modifica» nella barra inferiore di `ViewerOverlay` (lasciando «Modifica con…» nel menu ⋮ per editor esterni).
     - Integrare la ricetta `FluidImageEdit.encode()` nel versionamento `VersionKind.EDITED` / `Versioni/` (con schema migration Room v7 → v8 testata con schema JSON esportato, zero `fallbackToDestructiveMigration`), così riaprendo «Modifica» si riparte sempre dai byte `ORIGINAL` + ricetta precedente, e «Ripristina originale» azzera tutto.
     - Sfruttare `cropOnly` (`rememberFluidImageCropperState`) per ritaglio rapido, copertine album e per risolvere il bug **`VE-4`** (rotazione HEIC/RAW).
     - Mostrare avviso chiaro SDR prima del salvataggio su foto Ultra HDR (mantenendo l'originale Ultra HDR intatto in `Versioni/`).
     - Su media solo-NAS, scaricare prima l'originale con `FluidDeliveryThumbnailEffect`.
  2. *(Se confermato in D-R35-2)* **`:engine-ink` (`F8.16`):**
     - Includere `:engine-ink` (`androidx.ink:1.0.0`, checksum in `verification-metadata.xml`, licenza in `AboutScreen`).
     - Collegare tasto `onMarkup` di `FluidImageEditor` (PNG temporaneo in cache → `FluidInkEditor` → salvataggio come `VersionKind.EDITED` o copia **re-iniettando gli EXIF di scatto** dall'originale per non perdere la data in timeline!).
  3. **`:engine-viewer-graphics` (+ `:engine-viewer`):**
     - Includere `:engine-viewer` + `:engine-viewer-graphics` (checksum AndroidSVG, licenze in `AboutScreen`).
     - Integrare i decoder per RAW (CR2/CR3/NEF/ARW), TIFF multipagina, PSD/PSB e SVG/SVGZ dentro `core-imaging` e `ViewerPage`, senza sostituire Telephoto né Media3 `SurfaceView`.
- **Verifica & Review:** test migrazione Room v7 → v8, test round-trip ricetta `FluidImageEdit`, test preservazione EXIF/GPS (rispettando consenso posizione) su editor e Markup, test ultra-HDR warning, test decoder RAW/PSD/SVG, ATF, Roborazzi. Review indipendente di modello diverso.

---

### Fase 5 — OCR 100% Locale (`engine-viewer-ocr`) & Ponte PampAI / Aria (`engine-ai-bridge`) *(condizionale a D-R35-1 e D-R35-3)*
**Obiettivo:** eliminare l'ultima dipendenza Google/telemetria (ML Kit) e/o integrare la ricerca semantica di MyCloud Gallery nell'ecosistema PampAI / Aria.
- **5A — Migrazione OCR a `:engine-viewer-ocr` (se D-R35-1 = Sì):**
  1. Includere `:engine-viewer-ocr` (+ `:engine-scan-core`, checksum bytedeco 1.5.14 con `.so` allineati a 16 KB, packaging excludes, `eng.traineddata` aggiuntivo per `"ita+eng"`).
  2. Implementare `TesseractTextReader : TextReader` in `core-ai` sfruttando `SheetReading` (raddrizzamento fogli) e riproiezione quad.
  3. Rimuovere `com.google.mlkit:text-recognition`, `MlKitBootstrap`, `TextReadingCleanup`, disclaimer telemetria Google e voci ML Kit/`DataTransport` da manifest, `verification-metadata.xml` e `tools/check.ps1`; rendere OCR attivo di default (rispettando il budget CPU/batteria).
  4. Adottare i miglioramenti UX di `FluidLiveTextOverlay` (velo scuro, ricerca in-foto, data-detector telefoni/URL/email/IBAN) in `feature-viewer/livetext/`.
- **5B — Ponte PampAI / Aria & «Cerca in Pampa» (se D-R35-3 = Sì):**
  1. Includere `:engine-ai`, `:engine-ai-bridge`, `:engine-search` (senza `:engine-search-semantic`).
  2. Implementare `GalleryAiToolHostProvider` (`<applicationId>.ai.tools`, `exported="true"` same-signature, zero `android:permission`) in `:app` (mantenendo `:core-search` puro):
     - Tool `cerca_in_pampa`: delega a `LocalSearchEngine` iniettando il vettore `meaning` precalcolato, normalizzando lo Space ID **`embeddinggemma2-float-v1` ↔ `embeddinggemma2_float_v1`**, escludendo sempre i Nascosti e verificando `AppLockGate` prima **e dopo** la query.
     - Tool `vettori_del_testo`: riusa `LiteRtLmTextEmbedder` (`QUERY_270M`, SHA-256 `2d079ee2…`) così le altre app Pampa non scaricano 164 MB duplicati.
  3. Aggiungere deep link protetto `mycloudgallery://media/<id>` in `MainActivity` (con controllo `AppLockGate` ed esclusione Nascosti).
  4. *(Opzionale)* Integrare client «Chiedi ad Aria» (`AiAssistClient`) con consenso opt-in; se richiesto invio foto dal visore, aprire richiesta `ScopeFile` verso `[Fluid engine v4]`.
  5. Aggiornare `releaseManifestPolicy`, `Phase5B`/`6`/`10ArchitectureTest` e `docs/sicurezza.md` §4-bis.
- **Verifica & Review:** test OCR offline su documenti inclinati + zero connessioni/DataTransport; test `AiToolHostProvider` (blocco app, Nascosti mai esposti, normalizzazione Space ID, firma diversa → `SecurityException`, `vettori_del_testo` limiti 32 testi / 4096 char). Review indipendente di modello diverso.

---

### Fase 6 — Integrazioni Ecosistema Opzionali: Account Pampa (F10.8), Live Updates (`engine-notify`), Feedback (`engine-feedback`), Cassaforte/Estetica Blocco *(condizionale a D-R35-4/5/6)*
- **6A — Account Pampa & Tema Condiviso (`engine-account` + `engine-account-ui`, se D-R35-4 = Sì):**
  - Aggiungere schermata **Aspetto** (`fluidAppearanceSection` + eccezione locale `F8.78`) e riga `PampaAccountRow` in `feature-settings`.
  - Applicare tema comune `F10.8` manualmente via `PampaAccount.appearance` → `PampaAppearance.layerOf` (senza `ServiceLoader`), gestendo fallback pulito `NoStore` per i familiari senza Pampa Store.
  - Riconciliare `AppIconSwitcher` (3 alias fissi) con `PampaAppIcons` (lasciare i 3 alias di Gallery o estendere a `ICON_SET`), aggiornare `releaseManifestPolicy` per `PampaAccountChangedReceiver` e `docs/sicurezza.md`.
- **6B — Live Updates Android 16 (`engine-notify`, se D-R35-5 = Sì):**
  - Collegare `toLiveUpdate` (`engine-foundation` F8.46) ai job UIDT `BackupJobService`, `NasOpsJobService` e verifica Libera spazio, imponendo titoli **solo numerici** (zero nomi file/cartelle/share) e verificando C17 (`PendingIntent` senza extras sensibili).
  - Aggiungere `POST_PROMOTED_NOTIFICATIONS` + 2 receiver non esportati in `releaseManifestPolicy` e `docs/sicurezza.md` §4-bis.
- **6C — «Segnala un problema» (`engine-feedback` standalone, se D-R35-5 = Sì):**
  - Aggiungere voce in Impostazioni → Diagnostica alimentando `FluidReportSections` con l'output sanificato di `DiagnosticsExporter.render()` (zero PII, zero HTTP).
- **6D — Estetica schermata blocco / Cassaforte locale (se D-R35-6):**
  - Rinnovare `LockedScreen.kt` e `HiddenClosedPage` con estetica Liquid Glass (`FluidLockedContent`) mantenendo al 100% `AppLockController` (E-S4 no PIN app, smontaggio UI, multi-finestra, `OverlayShield`); eventuale prototipo cache cifrata miniature Nascosti su `engine-vault` solo se richiesto.
- **Verifica & Review:** test privacy notifiche (zero nomi file), test `NoStore` fallback, test `verifyReleaseManifest`, ATF, Roborazzi. Review indipendente di modello diverso.

---

### Fase 7 — Verifica Finale, Dispositivo Reale Tab S9 (`R52X50DKRBW`), Video README e Chiusura
**Obiettivo:** collaudo end-to-end su hardware reale, validazione fotogramma-per-fotogramma del vetro e delle animazioni, aggiornamento documentazione e video README.
- **Attività:**
  1. **Suite completa VM:** `galleryTest`, `galleryLint`, `assembleDebug`, `assembleRelease` (`verifyReleaseManifest`), 17 suite ATF, controllo DEX (nessun `testing`, nessun `WebView`, nessun `DebugBackupFence`/`ShareFence`, allineamento ELF 16 KB su tutte le `.so` in `arm64-v8a`), `SECRET_HITS=0`.
  2. **Prenotazione finestra Tab S9 (`R52X50DKRBW`):** coordinamento su `[Fluid engine v4](t3-thread://v2/0c1f503b-15df-4bc4-b7b1-2a6da10718fe/de03f6aa-4554-40f4-8fd1-abdcf2ed6bd5)` per la finestra di collaudo.
  3. **Delega su PC locale (`environmentId: "0c1f503b-15df-4bc4-b7b1-2a6da10718fe"`) con GPT-6.2 Sol `xhigh`:**
     - Pre/post-check in sola lettura sul dispositivo, **mai toccare `OctarineActivity`**.
     - Verifica sul Tab S9 (chiaro/scuro, 200%, RTL, 3 tasti e gesti, orientamento ritratto e paesaggio): `FluidScreen` + `FluidScrollEdge`, Popover `MORPH`, `FluidGlassTabs`, `FluidGlassButtonGroup`, `FluidCheckbox`, `FluidSelect`, `FluidDropletActionButton`, `FluidFullScreenConfirmation`, `FluidStories`, `FluidTransfersPage` + pillola, `FluidImageEditor`, `FluidWidgetShowcase`, `ShareReceiverActivity` e `PickerScreen`.
     - Controllo `adb logcat -s FluidGlass FluidPhysics`: zero shader rifiutati, zero lampi di 1 fotogramma, cadenza 120 Hz fluida.
     - Registrazioni video (`screenrecord`) per il nuovo `README.md`, ispezionate tramite `google/gemini-4-neon` su OpenRouter (e con `-fps_mode passthrough` per la verifica animazioni).
  4. **Documentazione finale:** aggiornamento `README.md`, `CHANGELOG.md` + `feature-settings/src/main/res/raw/changelog.md` (tenuti identici per `ReleaseNotesTest`), `docs/sicurezza.md` §4-bis, `STATO.md`.
  5. **Review finale indipendente** (modello diverso) su diff completo e checklist pre-merge/pre-release.

---

## 4. Schema Modelli & Review Indipendenti (Direttive di Alessio)

| Ruolo | Provider / Modello | Impostazioni |
|---|---|---|
| Orchestratore (questo thread) | Antigravity — **Gemini 4 Neon** | `thought_level: "xhigh"` |
| Implementazione / Review (rotazione) | Claude primario — **Claude Opus 5.5** (`claudeAgent`) | account primario, mai secondari/terziari |
| Implementazione / Review / Tab S9 locale | Codex — **GPT-6.2 Sol** | `reasoningEffort: "xhigh"` |
| Ispezione video Tab S9 | OpenRouter — `google/gemini-4-neon` | solo ispezione video sul PC locale |

Regola fissa: **nessuna fase è chiusa senza una review indipendente eseguita da un modello diverso dall'autore** (es. codice scritto da Opus 5.5 → review di GPT-6.2 Sol `xhigh` o Gemini 4 Neon `xhigh`, e viceversa). Se un provider fallisce, **fermarsi e segnalare ad Alessio** senza mai cambiare provider autonomamente.

---

## 5. Decisioni Confermate da Alessio (2026-12-07)

| ID | Decisione approvata |
|---|---|
| **`D-R35-1`** | **SÌ — `engine-viewer-ocr` (Tesseract 5 offline `ita+eng`)**: sostituisce ML Kit OCR, elimina Google/Firebase `DataTransport` e disclaimer privacy, abilita OCR di default, attiva `SheetReading` e UX Live Text. |
| **`D-R35-2`** | **SÌ — Tutti e tre**: `engine-editor` (+ `cropOnly`, ricetta su `VersionKind.EDITED`, chiude `VE-4`), `engine-ink` (Markup con ripristino EXIF di scatto) e `engine-viewer-graphics` (RAW/TIFF/PSD/SVG). |
| **`D-R35-3`** | **SÌ — Tutti e quattro** (deroga mirata a D32 same-signature): (a) `FluidMediaSourceProvider` (`engine-media`, F12), (b) `GalleryAiToolHostProvider` (`cerca_in_pampa` + `vettori_del_testo`), (c) «Chiedi ad Aria» opt-in in-app (`AiAssistClient`), (d) «Chiedi ad Aria» anche su una foto nel visore (**richiesta `ScopeFile` aperta su `Fluid engine v4`**). |
| **`D-R35-4`** | **SÌ — Pagina Aspetto locale + `engine-account` / `engine-account-ui`**: tema condiviso `F10.8` e riga Account Pampa con fallback `NoStore`; **mantenere i 3 alias icona attuali** (`LauncherAuto`/`LauncherLight`/`LauncherDark`). |
| **`D-R35-5`** | **SÌ — Entrambi**: `engine-notify` (Live Updates Android 16 solo numerici per Backup/Operazioni NAS/Libera spazio) + `engine-feedback` standalone sopra `DiagnosticsExporter`. |
| **`D-R35-6`** | **Mantieni `AppLockController` e `CredentialVault` invariati**: porta solo l'estetica Liquid Glass (`FluidLockedContent`) su blocco e Nascosti (nessuna cache `engine-vault` aggiuntiva). |
| **`D-R35-7`** | **Mantieni app 100% italiano**: fissa `LocalFluidLabels provides FluidLabels()` in `MyCloudGalleryTheme`. |
