# Stato Migrazione — MyCloud Gallery → Fluid Engine 4.0 (R38)

**Ultimo aggiornamento:** 2026-12-17
**Ramo:** `t3/fluid-engine-r35-migration`
**Submodule `engine/`:** aggiornato al commit **R38** `2f13ea06dbc5c6c8df4698e2e7cc7b3566fdca45` (`v4.0.0-r38`, 14/12; prima R36 `9ef28de4`, R35 `5616b73c`).
**`gradlew`:** verificato e normalizzato LF (`chmod +x`); `.gitattributes` contiene già `gradlew text eol=lf`.
**`engine.properties`:** allineato a `4.0.0-dev` (`engine.commit=2f13ea06dbc5c6c8df4698e2e7cc7b3566fdca45`, `engine.updatedAt=2026-12-14`).

---

## Avanzamento Fasi

| Fase | Titolo | Stato | Autore | Review indipendente | Note |
|---|---|---|---|---|---|
| **Audit** | Ispezione repo, update `engine/` R35, lettura `SKILL.md`/`CHANGELOG.md`, audit completo e stesura piano | **Completata** | Gemini 4 Neon (`xhigh`) + 4 audit paralleli | — | Piano approvato da Alessio (`D-R35-1`..`D-R35-7`) |
| **Fase 0** | Fondamenta R35, checksum, `Phase6ArchitectureTest`, manifest policy, fix critici R35, build verde | **Completata** | Gemini 4 Neon (`xhigh`) | Codex GPT-6.2 Sol (`xhigh`) — **Approvato** | `galleryTest` integrale (48 moduli) + `assembleRelease` + `verifyReleaseManifest` verdi; `WEBVIEW=0`, `SECRET_HITS=0` |
| **Fase 1** | `core-designsystem` & Salto Estetico R35 (Popover MORPH, `FluidIcons`, `ButtonGroup`, `GlassTabs`, `FluidAlert`, `NotificationHost`, `FastScroller`) | **Completata** | Gemini 4 Neon (`xhigh`) | Claude Opus 5.5 (`xhigh`) — **Approvato** | Tutti i 7 pilastri + tutti i fix di review (ALTO/MEDIO/BASSO) verificati verdi; `MG-04` accodato in R36 |
| **Fase 2** | Feature R35 (`toolbar {}`, `Checkbox`, `Select`, `DropletAction`, `GlassBadge`, `Sweep`, `FluidTransfersPage` UI, `FluidStories`, `FluidWidgetShowcase`, `FluidGlassSheet`, `FluidBeforeAfter`) | **Completata** | Gemini 4 Neon (`xhigh`) | Codex GPT-6.2 Sol (`xhigh`) — **Approvato** | Zero nuovi moduli; tutti i 5 blocchi + 15 rilievi di review chiusi; `assembleRelease` + `verifyReleaseManifest` verdi, `WEBVIEW=0`, `SECRET_HITS=0`; `MG-05`/`MG-06` accodate in R36 |
| **Fase 3** | Sicurezza `engine-share-in` (fix SEC-33 Confused Deputy + `copiesToReview`) & `engine-media` (`F8.147` + Picker + `FluidMediaSourceProvider` F12) | **Completata** | Gemini 4 Neon (`xhigh`) | Claude Opus 5.5 (`xhigh`) — **Approvato** | `:engine-share-in` + `:engine-media`, 7 cancelli verdi, 686+ test integrazioni + `HiddenSurfaces` + `assembleRelease`/`verifyReleaseManifest` verdi, `WEBVIEW=0`, `SECRET_HITS=0`; `MG-07` accodata in R36 |
| **Fase 4** | `engine-editor` (`cropOnly` + ricetta su `VersionKind.EDITED`), `engine-ink` (Markup + EXIF) e `engine-viewer-graphics` (RAW/TIFF/PSD/SVG) | **Completata** | Gemini 4 Neon (`xhigh`) | Claude Opus 5.5 (`xhigh`) — **Approvato** | Room v7→v8 (`edit_recipe`), piena risoluzione RAW/TIFF/SVG, `ShotExifPreserver` (D9 + CR3 `CMT1..4`), chiusura `VE-4`, `cropOnly` copertine album, `16KB_BAD=0`, `WEBVIEW=0`, `SECRET_HITS=0` |
| **Fase 5** | OCR locale `engine-viewer-ocr` (`ita+eng`) & ponte PampAI / Aria (`engine-ai-bridge` + `engine-search` + «Chiedi ad Aria» anche su foto) | **Completata** | Claude Opus 5.5 (`xhigh`) + Gemini 4 Neon (`xhigh`) | Codex GPT-6.2 Sol (`xhigh`) + Claude Opus 5.5 (`xhigh`) — **Approvato** | Tesseract 5 `ita+eng` + `SheetReading`, ML Kit/DataTransport azzerati (`MLKIT=0`, `DATATRANSPORT=0`), 4 tool PampAI (`cerca_in_pampa`, `vettori_del_testo`, `dettagli_media`, `guarda_foto`), `IntegrationFileProvider` fail-closed, deep link `mycloudgallery://media/<id>`, «Chiedi ad Aria» (`FluidAskAria`), recupero OCR pre-R35, `16KB_BAD=0`, `SECRET_HITS=0`; `MG-01`/`MG-08`/`MG-09` in R36 |
| **Wave 1** | Cantieri 1–4 + Feedback Alessio (Fast-path MediaStore, Pull-to-Refresh, Multi-Device/Zero Doppioni, Backup fascia bassa/video grandi, Libera spazio istantaneo/`MANAGE_MEDIA`, Zero spam `BackupLost`, Freeze anti-falsi-allarmi & Sblocco 1-tocco) | **Completata** | Claude Opus 5.5 (`xhigh`) + Gemini 4 Neon (`xhigh`) | Gemini 4 Neon (`xhigh`) + Claude Opus 5.5 (`xhigh`) — **Approvato** | 14 moduli core+feature + `:app:testDebugUnitTest` (2.064 test) + `:app:verifyReleaseManifest` verdi; chiusi tutti i 4 bloccanti e 4 migliorabili di review; Room v8 invariato, `SECRET_HITS=0` |
| **Wave 2** | Cantieri 5A/5B/6/7 (Viewer zero-spinner/Media3, Prestazioni fascia bassa 3–4 GB, Ricerca cross-device live, Picker/SAF/Clipboard app terze) | **Completata** | Claude Opus 5.5 (`xhigh`, 4 cantieri + raccordi del coordinatore) | Claude Opus 5.5 (`xhigh`), scelta di Alessio — **Approvato con osservazioni** (0 bloccanti; M2–M8 chiusi, M1 deciso da Alessio) | Tutte le suite dei moduli toccati + `:app:testDebugUnitTest` (2.083) + `:app:verifyReleaseManifest` verdi; `SECRET_HITS=0` |
| **Bump R36** | `engine/` a R36 `9ef28de4` (0 breaking): MG-08 (rilascio di Tesseract sotto pressione), MG-06 (`FluidStories onFinished`), MG-02 (prova ripristinata), MG-03 (automatico) | **Completato** | Claude Opus 5.5 (`xhigh`) | — (nessun codice nuovo di rilievo: adozione di API dell'engine) | `galleryTest` (48 moduli) + `:app:assembleRelease` + `verifyReleaseManifest` + `lintVitalRelease` verdi, `16KB_BAD=0`, `SECRET_HITS=0`; MG-04/05/07 alla Wave 3, MG-01 con la R37 (decisione di Alessio) |
| **Wave 3 + Fase 6** | Cantiere 8 (icone `FluidIcons`, griglia senza «cruscotto», `FluidFastScroller` 48 dp e `FluidPreviewGrid` (MG-04), consegna animata (MG-07), testate di Ricordo/Persona/Album, Aspetto/OLED, invio rapido) + Fase 6 (Account Pampa `F10.8`, Live Updates `engine-notify`, «Segnala un problema» `engine-feedback`, `FluidLockedContent`) | **Completata** | Claude Opus 5.5 (`xhigh`, 4 cantieri 3A–3D + correzioni) | Claude Opus 5.5 (`xhigh`), scelta di Alessio — bloccante B1 chiuso, **approvabile con osservazioni** | Moduli toccati + `:app` (2.119) + `assembleRelease` + `verifyReleaseManifest` + `lintVitalRelease` verdi, `16KB_BAD=0`, `SECRET_HITS=0`; eccezioni di accessibilità per limiti dell'engine (MG-10/11/12, R38) documentate nei test |
| **Fase 7** | Verifica finale, collaudo e video README | **Verificata per il ramo** | Collaudo PC concluso il 10/12; correzioni su VM con Codex GPT-6.3 Astra | Tre revisioni indipendenti Astra; ultimo rilievo corretto e provato sulla VM | `galleryTest`, `galleryLint`, debug, release e manifest verdi. Limiti del collaudo e prove mancanti prima del rilascio nel diario. |
| **Wave A** | Bump R36 → **R38** `2f13ea06` + prestazioni su librerie da 13.500+ elementi (griglia a 120 Hz, cache su disco delle miniature, niente tempeste di lavoro in background) | **Completata** (`fed32007`) | Cantieri delegati (coordinatore Gemini 4 Neon) | Codex GPT-6.3 Astra (`xhigh`) — **Approvato** (0 bloccanti residui) | Moduli toccati + `:app` (2.181/2.181) + `verifyReleaseManifest` verdi, `SECRET_HITS=0`, `engine/` fermo a `2f13ea06` |
| **Wave B** | «Il vetro ma soprattutto le funzioni» (R38): `FluidTabPages`, menu e contenitori di vetro, molle, Live Text e Aria di seconda generazione (MG-01 `ScopeFile`, MG-09 `ToolCard`, «Modifica con Aria»), condivisione e ricezione di vetro, `fluidReorderable`, `FluidAmbient` | **Completata** (commit locale del 16/12) | Claude Opus 5.5 (`xhigh`, cantieri WB-1/2/3 e correzioni dei giri 1–4) + Codex GPT-6.3 Astra (`xhigh`, correzioni dei giri 5–7) | Codex GPT-6.3 Astra (`xhigh`) sul lavoro di Claude, Claude Opus 5.5 (`xhigh`) sul lavoro di Astra — 8 giri, **Approvato** (nessun P0/P1) | `galleryTest` (48 moduli, 23.325 test, 0 falliti) + `assembleDebug`/`assembleRelease` + `verifyReleaseManifest` + `lintVitalRelease` verdi, `16KB_BAD=0`, `WEBVIEW=0` in release, `SECRET_HITS=0`; limiti L617–L620; MG-25/MG-26 in R39 |
| **Wave C** | Correzioni dopo il collaudo sul Tab S9 (griglia senza ricerche ripetute, Raccolte, filtri, testo grande) e A/B dello scorrimento | **Completata** (`b6a6b1e03` e correzioni del 17/12, commit locali) | Codex GPT-6.3 Astra; correzioni della revisione critica: coordinatore Claude Opus 5.5 | Claude Opus 5.5 (`xhigh`): approvata, poi revisione critica **da correggere** (0 P0/P1; tre P2 corretti) ; tre ricontrolli; i difetti rari dei primi due corretti, l'ultimo **approvato** (0 P0/P1) | 23.368 test, 0 falliti; release, manifest e lint verdi. Limiti noti nel diario |

---

## Decisioni Confermate da Alessio (`PIANO.md` §5)

| ID | Tema | Esito |
|---|---|---|
| `D-R35-1` | Migrazione OCR da ML Kit a `engine-viewer-ocr` (Tesseract 5 offline `ita+eng`) | **Approvata (Sì)** |
| `D-R35-2` | Adozione `engine-editor` + `engine-ink` + `engine-viewer-graphics` | **Approvata (Tutti e tre)** |
| `D-R35-3` | Deroga mirata D32: `FluidMediaSourceProvider` (F12) + `GalleryAiToolHostProvider` (`cerca_in_pampa` + `vettori_del_testo`) + «Chiedi ad Aria» testo/pagina + foto (`ScopeFile`) | **Approvata (Tutti e quattro)** |
| `D-R35-4` | Pagina Aspetto locale + `engine-account` / `engine-account-ui` (tema `F10.8`, riga Account Pampa, 3 alias icona invariati) | **Approvata** |
| `D-R35-5` | `engine-notify` (Live Updates Android 16 solo numerici) + `engine-feedback` standalone | **Approvata (Entrambi)** |
| `D-R35-6` | Mantieni `AppLockController` e `CredentialVault` invariati; solo estetica `FluidLockedContent` | **Approvata** |
| `D-R35-7` | App 100% italiano + `LocalFluidLabels` fissato in italiano | **Approvata** |

---

## Diario Sessioni

### 2026-12-07 — Avvio & Audit Completo
- Aggiornato submodule `engine/` da `2acfb656` (3.0.4) a `5616b73c` (R35 `4.0.0-dev`).
- Verificato `gradlew` (LF + eseguibile) e `.gitattributes` (`gradlew text eol=lf` già presente).
- Lette integralmente `engine/skill/fluid-engine/SKILL.md`, `engine/CHANGELOG.md` (sezione `4.0.0` fino a `F8.157`), `regole.md`, `mappa.md`, `ADOZIONE.md` e le schede modulo (`media`, `editor`, `share-in`, `transfer`, `vault`, `security`, `ai-bridge`, `account`, `viewer-famiglie`, `map`, `widget`).
- Eseguito audit parallelo completo su tutti i 46 moduli galleria (architettura/sicurezza/checksum/manifest, design system/UI/navigazione/Roborazzi/ATF, griglia/visore/integrazioni/AI/OCR/ricerca, backup/NAS/mappa/ricordi/widget/account).
- Rilevata vulnerabilità di sicurezza **Confused Deputy (SEC-33)** su `ShareReceiverActivity` e censiti tutti i 9 bloccanti/fix immediati `B1`–`B9`.
- Redatti [PIANO.md](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/PIANO.md) e [STATO.md](file:///home/builder/.t3/worktrees/MyCloud-Gallery/t3-9a8a0d36-422741c90f99d685/STATO.md). Tutte le decisioni `D-R35-1`..`D-R35-7` approvate da Alessio.
- Coordinamento [Fluid engine v4](t3-thread://v2/0c1f503b-15df-4bc4-b7b1-2a6da10718fe/de03f6aa-4554-40f4-8fd1-abdcf2ed6bd5): tutte e tre le segnalazioni confermate e accodate in **R36**:
  - **`MG-01`:** `ScopeFile` per `dev.pampa.mycloudgallery` in `AiAssistPolicy.DEFAULT` (con avviso a PampAI al rilascio).
  - **`MG-02`:** fix `FluidEdgeOverscrollState` (`offsetPx` bloccato su `ScrollByOffset` / TalkBack / `performScrollToNode` senza `onPostFling`).
  - **`MG-03`:** confinamento `ui-test-manifest` fuori dal manifest debug di `engine-widget`.

### 2026-12-07 / 2026-12-08 — Fase 0 (Completata e approvata)
- Applicati tutti i fix fondativi R35: `engine.properties`, `manifest.json` UTF-8, `core-common/build.gradle` inputs (tutti i source set di produzione engine allineati a `TEST_ONLY_SETS`), `Phase6ArchitectureTest` (esenzione mirata `FluidWebClosedView`/`FluidWebPlatform` + guardia `(?:remember)?FluidWeb*` + verifica scansione `devSignals`/`productionSignals`), `verify-release-manifest.gradle` (`FluidShareFileProvider`, rimozione `<queries>` `*/*` di `engine-ui` e `ComponentActivity` debug `MG-03`, elenco chiuso `<queries>` in release), `docs/sicurezza.md` §4-bis, `optimization.keepRules.ignoreFrom 'androidx.webkit:webkit'` in `app/build.gradle`, `EngineConditions.install(this)` in `MyCloudGalleryApp`, `isNavigationBarContrastEnforced = false` in `MainActivity`/`PickerActivity`/`ShareReceiverActivity`, `LocalFluidLanguage`/`LocalFluidLabels` + `fluidAccentPresetsOf(Italian)` in `GalleryTheme`, `FluidDefaultBrand.resolve(dark)` in `GalleryIconTile`, `ClassicFadeTail` in `GalleryTopBar`, `showClearButton = false` in `AdminRecoveryScreen`.
- Risolti bug reali scoperti dai test su Linux/R35 e dalla review indipendente di Codex (`gpt-6.2-sol`, `xhigh`):
  - `StateFiles.mark()`: `LinkOption.NOFOLLOW_LINKS` (rifiuta directory e symlink su POSIX) + guardia `windows` in `StateFilesTest`.
  - `DefaultBackupSettings` + `BackupGraph`: `SourcesSelection` con revisione monotona (`0` a freddo CA-1, `>0` su `setSources`) + barriera Dekker `afterReadPending`/`partsFlow` + test isolato di avvio a freddo.
  - `GalleryAccessibility.kt` / `A11yAssertions.kt`: chiave esplicita `GalleryFieldLabelKey` per `SecretFieldLabel` oltre il guscio `graphicsLayer` R35 + test negativo su titolo di sezione estraneo.
  - `FacesActivationScreen` / `FacesActivationScreenTest`: paragrafi in `itemsIndexed`, verifica fondo → consenso con swipe reale (`TODO(R36, MG-02)` per `performScrollToNode`).
  - `ReceivedScreenTest`: `h3200dp` confinato al solo test geometrico, `ComposeBackupTallTest` riportato a `h2600dp`, nuova prova scorrimento a `h915dp`.
- Verifiche finali sullo stato identico prima del commit: `galleryTest` integrale (48 moduli, exit 0), `:app:assembleDebug`, `:app:assembleRelease` (`verifyReleaseManifest`, `lintVitalRelease`, R8), audit DEX/APK (`WEBVIEW_OR_FLUIDWEB_HITS=0`, `FORBIDDEN_CLASS_HITS=0`, `<queries>` solo `com.wireguard.android`, debug `ComponentActivity=0`), `SECRET_HITS=0`.
- Review indipendente **Codex (`gpt-6.2-sol`, `xhigh`)**: **APPROVATO CON OSSERVAZIONI** (zero blocchi).

### 2026-12-08 — Fase 1 (Completata e approvata)
- **Icone `FluidIcons` peso 500:** azzerati tutti gli `androidx.compose.material.icons` in `core-designsystem/src/main` e gli ultimi 2 `Icons.Outlined.Info`; generato set di dominio da 20 icone + 1 piena (`AutoAwesomeMosaic`) via `gen_fluid_icons.py --app` (`gallery-fluid-icons.txt` + `.cache.json` + `FluidIconsOutline.kt`/`FluidIconsFilled.kt`, `--check` verde); tab bar con `selectedIcon` outline → pieno.
- **Popover `MORPH` (`F8.140`):** migrati `GalleryMenuButton`, `GalleryViewerMenuButton` (rimosso codice morto `ViewerDropletMenu`/`DropletMenuButton`/`FluidMorphMenu*`/`GalleryViewerMenuHost`), `GalleryChromePopoverAnchor` e `GalleryFilterMenu`; testato su telefono `412 dp` (Popover ancorato < 85% larghezza schermo e due menu indipendenti sulla stessa pagina).
- **`FluidGlassButtonGroup` (`F8.137`):** migrata `GalleryActionBar` in taglia `Large` (52 dp) con ripiego `Filled` per `solidSurfaces`. Fix review ALTO: su vetro vivo sopra foto (`onPhoto && !solid`), "Elimina" segue il patto dell'inchiostro adattivo `GlassInkContent` (`F2.3`) invece del rosso fisso `scheme.error`; su `solidSurfaces`, rosso distruttivo calcolato con `GalleryChromeStyles.legibleTowards(..., 4.5f)` su `solidFill` + test `GalleryActionBarContrastTest`.
- **`FluidGlassTabs` (`F8.135`):** migrati `DuplicatesTabs` (`Large`, centrato, verificato layout track >= 48 dp + zero `A11yRule.OVERLAP`), `GalleryGridLevelBar` (`Large`, con pavimento `.gallerySolidSurface` quando `solidSurfaces` è attivo), `ApprovalScreen` (`Large`, centrato) e `LocalSteps` (centrato). Fix review MEDIO: `GalleryAccessibilityScope` propaga `prefs.solidSurfaces` a `LocalFluidReduceTransparency` per tutti i controlli nativi dell'engine.
- **WCAG 1.4.1 `GalleryInfoGlyph`:** stato aperto distinto per forma (disco pieno `FluidCapsuleShape` con icona invertita `onTone`, non solo colore) verificato sui pixel in `highContrast` e con `tint` esplicito.
- **`GalleryFluidAlert` (`F8.136`, C439-safe) & `NasUnfreezeDialog`:** eliminato l'ultimo `AlertDialog` + `OutlinedTextField` Material; `GalleryAccessibilityDataSensitive` via `ModifierNodeElement` + `CompositionLocalConsumerModifierNode`; `DialogsUseTest` esteso anche a `FluidConfirmationDialog`, `FluidPromptAlert`, `rememberFluidPermission`, `FluidSyncDetailsSheet`, `FluidSelect`, `FluidColorEyedropper`, `FluidPagesPreset`.
- **`FluidNotificationHost` & `MediaGridFastScrollTarget`:** montato `FluidNotificationHost` in `GalleryRoot` (zero layer extra a riposo); implementato `MediaGridFastScrollTarget` (`F7.25`) con esclusione esplicita di `FooterKey` da `visibleItems`/`fractionalFirstIndex` e `TODO(R36, MG-04)` sul passaggio a `FluidFastScroller` (`MG-04` confermata in coda R36 da `[Fluid engine v4]`: `AccessibilityStrip` 24 dp → 48 dp).
- Review indipendente **Claude Opus 5.5 (`effort: xhigh`)**: **APPROVATO CON OSSERVAZIONI** (0 blocchi, C439 pulito). Tutti i rilievi (1 ALTO, 2 MEDIO, 5 BASSO, 2 OSSERVAZIONI) chiusi e verificati verdi (`:core-designsystem` 405/405, `:feature-onboarding`, `:feature-library`, `:feature-viewer`, `:feature-settings`, `:app`, `:app:assembleRelease`, `SECRET_HITS=0`).

### 2026-12-08 — Fase 2 (Completata e approvata)
- **Blocco 2A — `FluidScreen` 4.0 `toolbar { }` e selezione:** migrate tutte le 11 schermate con `actions = { }` (`CollectionsTab`, `AlbumsTab`, `AlbumList`, `AlbumPage`, `Suggestions`, `MemoryPage`, `PeopleList`, `Others`, `PersonPage`, `FaceReview`, `EmptyTab`), adottando il DSL `selection` su `PeopleList`/`Others`/`FaceReview`/`CollectionsTab` (mantenendo `GridSelectionBar` sulla Libreria) e `TODO(R36, MG-05)` per il titolo compatto a `fontScale = 2.0f` (`MG-05` confermata in coda R36 da `[Fluid engine v4]`).
- **Blocco 2B — Controlli Salto Estetico per-feature:** adottati `FluidCheckbox` (`MergeSheet`, `SimilarSection`, `FaceGrid`, `PeoplePickerSheet`, checklist router `ClosingScreens`), `FluidSelect` GOOEY (`SmartEditorParts`, `WidgetSettingsScreen`, `SecurityScreen`, `RulesScreen`, `FreeSpaceSummary`, `AlbumListScreen`), `FluidDropletActionButton` (`UpdatePanel`, `TripsScreen`, `NasAddressScreen`, `AccountScreen`, `ApprovalScreen`, `BackupHero`), `FluidGlassBadge` (`MotionBadge`, copertine Ricordi/Raccolte, `DiagnosticsScreen`), `FluidExpandableSearch` (`PeoplePickerSheet`, `RegionsScreen`) e `FluidSweepHost`/`FluidFullScreenConfirmation` (`SummaryScreen`, `FreeSpaceScreen`, `ApprovalScreen`, primo backup in `BackupPageScreen` guidato da `BackupActions.firstBackupAccepted: StateFlow<Boolean?>` consumato atomicamente via `consumeFirstBackupAccepted()` solo in `Lifecycle.State.RESUMED`, evitando sia successi anticipati prima della conferma dati mobili sia gare tra `BackupPageViewModel` nello stack e perdite su `ON_PAUSE`).
- **Blocco 2C — Centro Trasferimenti UI (`FluidTransfersPage` + `FluidTransferActivity`):** creato `TransfersHubAdapter` + `TransfersRoute` + `TransfersActivityEffect` + `TransfersAcknowledgementStore` (`@Singleton`) + `NasOperationsTransferAdapter` (aggregando Operazioni NAS, Backup, Ricevuti e Da decidere senza nomi file/cartelle, con `ClockJumpSheet` su `Review`, scarto ricevuti mai one-tap ma verso la schermata con conferma, retry con esito su `FluidNotificationHost`, accesso dalla pillola live, dal menu Libreria e dalle Impostazioni).
- **Blocco 2D — Ricordi → `FluidStories` (`F8.99`):** migrato `PlayerScreen` su `FluidStories` con orologio unico (`externalClock`), `vettedIds` per non esporre mai immagini/descrizioni TalkBack prima di `FinalFilter.hiddenAmong` (D31/E-H8), loop `advance()` oltre i primi 3 elementi con timeout fail-closed monotono (`filterTimedOut` che blocca sia `reconcile()`/`restart()` sia il riavvio dopo `gone()`), riallineamento via `navigationRevision` su «Precedente» in pausa durante filtro lento, `setHeld` senza pausa musica, e `TODO(R36, MG-06)` (`MG-06` confermata in coda R36 da `[Fluid engine v4]`: `onFinished` distinto da `onDismissRequest` + omissione Pausa/Riproduci con TalkBack).
- **Blocco 2E — Widget, Mappa e Visore:** `GalleryWidgetShowcase` (`FluidWidgetShowcase` + `FluidWidgetPreview.Glance` su frame sintetici senza foto reali, esposto da `:feature-widget` via `:app` rispettando `Phase10ArchitectureTest` e `NoHandWrittenStyleTest`), `MapZoneGlassSheet` (`FluidGlassSheet` 3 detent `Peek`/`Medium`/`Large` con `FluidSheetDetent.Saver` e sospensione via `LocalViewerActive` sotto il viewer), e `ViewerBeforeAfterOverlay` (`FluidBeforeAfter` per «Vedi originale» con messaggi distinti se fallisce l'originale o la versione attuale).
- **Verifiche & Review:** tutte le suite unitarie/Compose/architettura dei moduli toccati verdi (`mcg-f2-fixes-1..5`, `mcg-f2-round2-1`, `mcg-f2-round3-4`, `mcg-f2-round4-1`), `:app:assembleRelease :app:verifyReleaseManifest` + `lintVitalRelease` verdi (`mcg-f2-release-final3`), `WEBVIEW=0`, `SECRET_HITS=0`. Review indipendente **Codex (`gpt-6.2-sol`, `xhigh`)**: **APPROVATO** definitivo (chiusi tutti i 15 rilievi applicativi; restano tracciati `MG-05`/`MG-06` in R36 e il limite `#6` di `FluidTransfersPage.kt:631` a monte).

### 2026-12-08 — Fase 3 (Completata e approvata)
- **Blocco 3A — `:engine-share-in` (SEC-33 / F8.154 / F8.156):**
  - Inclusi `:engine-share-in` e `:engine-media` in `settings.gradle`, `engine.properties` e `Phase6ArchitectureTest`.
  - Chiusa la vulnerabilità **Confused Deputy (SEC-33)** su `ShareReceiverActivity` / `IncomingShareInBridge` / `IncomingOrigins` (`userId@` + `PackageManager.resolveContentProvider` su `Dispatchers.IO`, cattura sincrona `ComponentCaller` API 35+ senza trattenere l'Activity su IO, `setIntent(intent, currentCaller)` in `onNewIntent`, `fluidLaunchedFromUid` API 34, fallback `ClipData`+grant <34, rischio residuo API < 35 / API 34 documentato in `docs/sicurezza.md` §4-bis).
  - Collegata `FluidShareIn.copy` in produzione su `noBackupFilesDir/incoming/.share-in/<sessione>/` (file-per-file annullabile con watchdog di stallo, zero `runBlocking`, `openAssetFileDescriptor` + `checkError()` + `declaredLength`, `FluidShareInFiles.release`, spostamento zero-copia `MovableFileInputStream` → `renameTo` in `IncomingStager`, `FluidShareInFiles.dropNow`, metadati con limiti P11 su `BlockingGuard` e zero fallback `lastPathSegment`).
  - Recupero `copiesToReview` (`F8.154`, `ShareInReviewStore`) e «Riprova lettura» (`stageMore`) sicuri: unione con la condivisione corrente in `READY`, scarto solo delle copie realmente accettate (SHA-256 presente + `roots.isNotEmpty()`), rifiuto copie troncate (`bytes < expectedBytes`), `retryStaging` sui soli indici `UNREADABLE` preservando i file già copiati, sanitizzazione BiDi `U+202E`/C1.
- **Blocco 3B — `:engine-media` (`F8.147`) + `PickerScreen` R35 + `FluidMediaSourceProvider` (`F12`, `D-R35-3`):**
  - `PickerScreen` R35: selezione ordinata numerata (`FluidSelectionMark(number)` + risorsa `cell_selected_numbered`), `fluidDragSelection` con preservazione ordine e tetti (`MAX_PICKED_ITEMS`, `MAX_NAS_ONLY_ITEMS`, conteggio unico per gesto), anteprima long-press `PickerPreviewDialog` (`OverlayShield.protect` in `SideEffect`, zero nomi file, solo toggle R8), guardie temporanee `TODO(R36, MG-04)` (`FluidPreviewGrid` / `FluidFastScroller` 24 dp) e `TODO(R36, MG-07)` (`FluidDeliveryClock` idling: **`MG-07` confermata in coda R36** da `[Fluid engine v4]`).
  - `GalleryMediaSourceProvider` (`${applicationId}.fluidmedia`, `exported="true"` same-signature, delega dinamica a `MediaSourcePorts` fail-closed) + `AppFluidMediaSource` (`EntryGate` live con `PendingIntent` `FLAG_IMMUTABLE` su `PickerActivity.ACTION_UNLOCK`, `HiddenMask` live fail-closed O(pageSize) sulle librerie grandi > 500, album virtuali e utente, ricerca semantica con `interpretation`, consegna nell'ordine scelto tramite token opachi TTL di `MediaDocumentsProvider`, `removeLocation` fail-closed con rollback atomico post-emissione).
  - Tutti i 7 cancelli allineati (`AndroidManifest.xml`, `ManifestComponentsTest`, `Phase5BArchitectureTest`, `Phase6ArchitectureTest`, `verify-release-manifest.gradle` con filtro `<queries>` `SOURCE`, `tools/check.ps1`, `docs/sicurezza.md` §4-bis, `HiddenSurfaces` + `RealFluidMediaSourceProbes` prima di `memories-notify`).
- **Verifiche & Review:** 686/686 test `:feature-integrations` (inclusi `ShareInSecurityTest`, `PickerR35UpgradeTest`, `GalleryMediaSourceProviderTest`, `ShareReceiverActivityTest`, `PickerAccessibilityTest`), `:core-common`, `:core-backup`, `:feature-viewer`, `:feature-library`, `:app` (`HiddenSurfaces*`, `AppFluidMediaSourceTest`, `IntegrationsCountersExportTest`), `:app:assembleRelease :app:verifyReleaseManifest` + `lintVitalRelease` verdi, `WEBVIEW=0`, `SECRET_HITS=0`. Review indipendente + conferma finale **Claude Opus 5.5 (`effort: xhigh`)**: **APPROVATO CON OSSERVAZIONI** (tutti i 13 rilievi + le 3 rifiniture finali chiusi e verificati).

### 2026-12-08 — Fase 4 (Completata e approvata)
- **Blocco 4A — Moduli, checksum, licenze e Room v7 → v8:** inclusi `:engine-editor`, `:engine-ink`, `:engine-viewer`, `:engine-viewer-graphics` (`settings.gradle`, `engine.properties`, `Phase6ArchitectureTest`); checksum `androidx.ink:*:1.0.0`, `input-motionprediction:1.0.1`, `graphics-core`, `androidsvg-aar:1.4`, `media3-common:1.5.1` in `gradle/verification-metadata.xml`; licenze Apache-2.0 senza URL in `AboutLibraries.kt`; migrazione non distruttiva Room `Migration7To8` (`media_version.edit_recipe`), schema esportato `8.json`, `MediaCatalog.addEditedVersionWithCopy` atomico in una sola transazione, `ExportedSchemaTest` e `FacesSchemaTest` verdi (296/296).
- **Blocco 4B — `:engine-viewer-graphics` (RAW CR2/CR3/NEF/ARW/DNG, TIFF multipagina, PSD/PSB, SVG/SVGZ):** sniffing `CR3` (solo marchio principale `ftypcrx `), `PSD`, `SVG` in `ImageFormat.kt`; `GraphicFormatDecoder` / `FluidGraphicFormatDecoder` + `RawFullPreviewDecoder` (anteprime JPEG RAW e SVG/TIFF fino a 4096 px / 16 MP senza cap a 1024 px, fallback OOM sul visore, `.use {}` sugli stream); guardia D17 in `NasOriginalThumbnails` (mai download/decodifica RAW su NAS per miniature griglia, neppure con MIME assente); `GraphicsDocumentView` / `ViewerPage` per TIFF multipagina (pillola accessibile «Pagina X di N» con `rememberSaveable`, `stateDescription` sempre presente e dimensioni per pagina), SVG vettoriale e PSD trasparente con chiusura leak-proof (`AtomicReference` + `finally`) e RAW decodificati una sola volta dalla pipeline (nessuna doppia decodifica da 64 MB).
- **Blocco 4C — `:engine-editor` + `:engine-ink` + `ShotExifPreserver` + chiusura `VE-4` + copertine album `cropOnly`:**
  - `ShotExifPreserver` (`core-metadata`): preserva data/fuso/subsec, fotocamera, esposizione, GPS validato (rifiutando `(0.0, 0.0)` oscurato da MediaProvider con ripiego catalogo), blocchi Canon CR3 `CMT1`/`CMT2`/`CMT4` (`extraSources`), forza `Orientation = NORMAL` e verifica `LocationTraces.clean` con `keepLocation = false`.
  - `AppViewerEditor` + `ViewerNativeEditorOverlay`: difesa Nascosti su 3 livelli (`canEdit`/`prepare`/`saveEdited` + esclusione da `request.secure`), riapertura non distruttiva dall'`ORIGINAL` con `baseIsOriginal` (`false` di default; ricetta salvata solo se base originale), `MediaStore.setRequireOriginal` (D9), rilevamento gainmap Ultra HDR (API 34+ `hasGainmap()` + scansione XMP `hdrgm:Version`/`GainMap` sotto API 34) con `FluidAlert` SDR in italiano, `addEditedVersionWithCopy` atomico + `NonCancellable` + blocco tocchi e `BackHandler` dentro `EditorBusyOverlay`, cartella `cacheDir/editor-tmp/` separata da `ShareCache`, controllo `MC-4` (`editVersionReady`) su solo-NAS, esclusione PSD/PSB dall'editor, chiusura `VE-4` (rotazione HEIC/RAW via `cropOnly`, mai fallback su EXIF).
  - Ritaglio copertina album (`cropOnly = true`): `AlbumCoverCropStore` (512 px, cache limitata a 12 MiB / 16 voci senza thrash su eviction, incluso in `AppLocalDataEraser.MEDIA_DIRS`, pulizia su eliminazione/chiusura/abbandono/rimozione/reset copertina/nascondimento) + `AlbumCoverCropOverlay` in `Dialog` modale a schermo intero con annullamento su cambio rotta.
- **Verifiche & Review:** tutte le suite unitarie/Compose/architettura verdi (`:core-common`, `:core-database`, `:core-metadata`, `:core-imaging`, `:feature-settings`, `:feature-albums`, `:feature-viewer` 1184/1184, `:app` incl. `AppViewerEditorTest` con test reali su NEF 2400×1600, CR3 `CMT1`+`PRVW` 1600×1200, SVG 2400×1600, `A1`–`A3`, `M1`–`M5`); `:app:assembleRelease :app:verifyReleaseManifest` + `lintVitalRelease` verdi, `16KB_BAD=0` su tutte le 11 `.so` `arm64-v8a` (inclusa `libink.so`), `WEBVIEW=0`, `SECRET_HITS=0`. Review indipendente + ri-verifica **Claude Opus 5.5 (`effort: xhigh`)**: **APPROVATO CON OSSERVAZIONI** (tutti i rilievi `B1`, `A1`–`A3`, `M1`–`M6` e le 6 rifiniture finali chiusi e verificati).

### 2026-12-08 — Fase 5 (Completata e approvata)
- **Blocco 5A — `:engine-viewer-ocr` (`D-R35-1`, Tesseract 5 offline `ita+eng`, rimozione totale ML Kit / Play Services / DataTransport):**
  - Migrato l'OCR da ML Kit a `:engine-viewer-ocr` (Tesseract 5 LSTM `fast` `ita+eng` + raddrizzamento fogli `SheetReading` via `TesseractTextReader`), con rimozione completa di ML Kit, Play Services e DataTransport dal grafo dipendenze, dal manifest fuso e dal DEX release (`MLKIT=0`, `DATATRANSPORT=0`, `GMS_VISION=0`, `WEBVIEW=0`, `AIHTTP=0`); regole R8 dead-code in `core-ai/consumer-rules.pro` e tutti i classifier host (`linux-x86_64`, `linux-arm64`, `macosx-x86_64`, `macosx-arm64`, `windows-x86_64`) verificati in `gradle/verification-metadata.xml`.
  - OCR locale attivo di default su installazione nuova (`TextReadingChoice.DEFAULT`, `TextReadingMemory` v3) preservando `Off` sui file legacy v1/v2 con `version == 0` e fallendo chiuso (`failClosedOff()`) su file esistenti corrotti/tronchi/illeggibili.
  - UX Live Text in `feature-viewer/livetext/` con data detectors (link, email, telefoni, IBAN con taglio alla lunghezza del paese prima di Mod-97 anche se seguito da valuta `EUR`), copia tramite `SensitiveClipboard`.
  - Isolamento privacy cache OCR (`TesseractTextReader`: percorso diretto no-cache per `findSheet = false`, `liveTextMutex` + chiave UUID opaca + `withContext(NonCancellable) { FluidLiveText.clearCache() }`).
- **Blocco 5B — Ponte PampAI / Aria (`D-R35-3`), Deep Link `mycloudgallery://media/<id>`, «Chiedi ad Aria» (`:engine-ai-ui`) e recupero cross-versione OCR:**
  - `GalleryAiToolHostProvider` (`${applicationId}.ai.tools`, `exported="true"` senza `android:permission`, verifica firma same-signature di `AiToolHostProvider`, meta-data `TOOL_HOST`, intent-filter `SEARCH`) con **4 tool di sola lettura**: `cerca_in_pampa` (con `SearchEngine.searchWithVector`, flag reali `usedMeaning`/`byWords`/`byMeaning` da `LocalSearchEngine`/`SearchCore`, rifiuto vettori zero/sub-epsilon), `vettori_del_testo` (`GalleryFluidEmbedder` protetto da `EntryGate` prima e dopo ogni `vector()`), `dettagli_media` (OCR pulito marcato non fidato, ricontrollo `EntryGate` dopo ogni sospensione e dopo il filtro finale `HiddenMask`), `guarda_foto` (1–3 JPEG ≤ 1280 px senza EXIF via `ThumbContext.Ahead`, mai rete/SMB).
  - Cancello live fail-closed `AiBridgeUriGate` in `IntegrationFileProvider` (`openFile`/`query`/`getType` per `ai-bridge/`, senza toccare `share/`/`edit/`) coordinato con `GalleryAiBridgePorts` (`partsLock`, generazioni atomiche per `requestId`, revoca esplicita `FLAG_GRANT_READ_URI_PERMISSION`, `onLocked()` su `AppLockState.LOCKED` / `revoke()`, pulizia immediata di eventuali file orfani anche su race durante `export()`).
  - Deep link protetto `mycloudgallery://media/<id>` (dietro `EntryGate` + `HiddenMask`), «Chiedi ad Aria» nativo (`FluidAskAria`/`FluidAskAriaHome` su viewer e ricerca, protocollo 3 `caller_only` + `untrusted = true`, reset completo di `surface`/`draft`/`pending`/`accepted` su `close()`), `HiddenSurfacesRegistryTest` con `RealAiBridgeProbes`, allineamento di `verify-release-manifest.gradle`, `Phase6ArchitectureTest`, `tools/check.ps1` e `docs/sicurezza.md`.
  - Resilienza cross-versione `AiShareSync` / `AiStores`: `SegmentState.UNSUPPORTED` con `readLevel` + migrazione one-shot dei segmenti OCR legacy pre-R35 (`REJECTED`, `entries == 0`) marcando i davvero corrotti con `entries = -level` (nessun loop, schema Room v5 invariato).
  - Coordinamento con `[Fluid engine v4]` e `[PampAI]`: oltre a `MG-01..07`, inseriti direttamente in **R36** anche **`MG-08`** (`FluidTesseractRecognizer.release()`/`AutoCloseable`) e **`MG-09`** (`ToolCard` dominio `gallery/media` → `mycloudgallery://media/<id>`); proposta congiunta `assist_image_edit` / `ScopeImageEdit` registrata per post-R36 (R37).
- **Verifiche & Review:** tutte le suite unitarie/architettura dei 12 moduli toccati verdi (inclusi Tesseract reale su `foto-lettera.jpg`, `AiNewerFormatTest`, `SearchWithVectorTest`, `LiveTextDetectorsTest`, `GalleryAiToolHostProviderTest` con simulazione race `export()`, `GalleryAskAriaTest`, `TextReadingVersionTest`, `HiddenSurfacesRegistryTest`, `Phase5B/6ArchitectureTest`); `:app:assembleRelease :app:verifyReleaseManifest :app:lintVitalRelease` verdi (`app-release-unsigned.apk`, `zipalign -P 16`, `16KB_BAD=0` su tutte le 15 `.so` `arm64-v8a`, `MLKIT=0`, `DATATRANSPORT=0`, `GMS_VISION=0`, `WEBVIEW=0`, `AIHTTP=0`, `ita.traineddata` 2,58 MiB + `eng.traineddata` 3,92 MiB, `SECRET_HITS=0`). Review indipendente **Codex GPT-6.2 Sol (`xhigh`)** + re-verifica indipendente finale **Claude Opus 5.5 (`effort: xhigh`)**: **APPROVATO** (0 blocchi).

### 2026-12-08 — Wave 1 (Cantieri 1–4 + Feedback Reale di Alessio — Completata e approvata)
- **Cantiere 1 — Fast-path MediaStore & Pull-to-Refresh reale:**
  - `DefaultPhoneLibrarySync`: leading-edge `liveChanges()` + `rowsById` + `serveLive` tra lotti e ogni N righe, `deferredFullHashMinBytes = 0`, `RedactionProbe` D9 fail-closed (screenshot/download/foto senza GPS entrano subito senza `ACCESS_MEDIA_LOCATION`; bloccati fail-closed `TAG_GPS_IFD`, `TAG_XMP` `0x02BC`, `TAG_SUB_IFD` `0x014A`, IFD troncati/>2 IFD, XMP luogo/MotionPhoto/MicroVideo e JPEG non terminati da EOI `FF D9`).
  - `LibraryRefresh` con esito reale (telefono + catena Head-First NAS in parallelo, `STILL_RUNNING` senza cancellazione), pull-to-refresh reale in Libreria (bordo alto, basso, stato vuoto) e scheda Album (`AlbumsTabRefresh`, disattivato se `!refreshAvailable`), `AiGraph.runStage` sync deterministico di `liveFlow` (`UNDISPATCHED` + `finally`).
- **Cantiere 2 — Multi-device rock-solid & Zero Doppioni:**
  - `MediaCatalog`: `attachInTransaction` + `settleDisplaced` + `absorbOrphan` (fusione atomica al posto di media orfani), `graftVersion` per `Versioni/`, `PROBABLE_DUPLICATE` immediato per `fingerprintAdopted` e NAS↔NAS, `FULL_HASH` sotto 64 MiB, WAL esplicito (`JournalMode.WRITE_AHEAD_LOGGING`), schema Room v8 invariato.
  - `SafeUploadEngine`, `BackupPrivateCopyGuardian`, `NasVersionEngine`: `syncedIdentity` dopo `recordFullHash` e `attach*` (con controllo `attachVerifiedCopies > 0` nel guardiano) per seguire il `media_id`/`version_id` sopravvissuto dopo fusioni atomiche.
  - `PersonalProjection`: `HIDDEN` fail-closed. `NasWork` / `NasGraph`: catena Head-First (`HEAD_NOW_WORK`), lapidi `MetaChange.Remove` su assenze confermate, retry su `TooSoon`, `PersonalSyncWorker` durevole.
- **Cantiere 3 — Backup affidabile Android 10–13 / fascia bassa 3–4 GB RAM / video grandi > 1 GB:**
  - `ResumableSha256` (FIPS 180-4) + `ResumableNasVerifier` (checkpoint ogni 64 MiB in `noBackupFilesDir/backup-verify/`, `Locale.ROOT`, pulizia in `LocalData.kt`), planner SQL bounded (`maxOpenPerKind = 150`, `itemsToResumeVideos`/`Photos`, `openVersionsAmong`), `MemoryBudget` (0 byte in RAM ≤ 4 GiB, mai video in RAM, fallback OOM streaming, `trimMemory`), retry transitori `transientRetries = 3` (2/4/8 s).
  - `UserBackupWorker` foreground `dataSync` + `BackupForeground`, ciclo foto+video bilanciato 2/3, `AWAIT_NETWORK`, `ExistingPeriodicWorkPolicy.UPDATE`, `QuickPhotoWorker` `awaitNasReady`, `BackupJobEnd.NAS_DOWN` separato da `RESCHEDULE` con backoff 15 → 30 → 60 min (anche in `UserResumeWorker` tramite `KEY_NAS_ATTEMPT`), regola smart `SmartPowerSaver` (risparmio energetico ignorato solo in carica su Wi-Fi di casa, coerente anche in `BackupGraph.waitReason()`).
- **Cantiere 4 — «Libera spazio» istantaneo, zero doppi prompt & `MANAGE_MEDIA` opzionale:**
  - `SafeFreeSpace` + `FolderStamps`: verifica leggera per cartella su `ANDROID_TRASH` (fiducia in `verified_at` finché il timbro sul NAS è invariato, senza scadenza 6 h né reset al riavvio); `DELETE_NOW` (definitivo) mantiene rilettura completa SHA-256 e guardia scadenza 6 h / stesso avvio; `QuickFree` 1-passo «Solo dal telefono».
  - Rimozione blocco silenzioso 600 ms (`ConfirmTaps`, `CleanupSheetUi`, `PurgeNowSheet`) mantenendo protezione doppio tocco (`SentOnce`); «Elimina» immediato + «Annulla» nel viewer (con `lastUndo` osservabile + `undoToken` per eliminazioni rapide consecutive) e su Nascondi; `MANAGE_MEDIA` opzionale (`ManageMediaAccess`, nessun `MANAGE_EXTERNAL_STORAGE`).
- **Feedback Reale di Alessio (W1-E):**
  - Stop definitivo spam notifiche «N foto eliminate prima del backup» (`Problem.BackupLost` rimosso da `NasDailySummary`/`AppNotifications`) + tasto persistente «Ho capito» (`backup-lost-seen`) nella pagina Backup.
  - `MassChangeGuard` anti-falsi-allarmi: `FreezeReason.VANISHED` non blocca mai il backup (`RuleEvaluator`/`AppBackupGate`), eliminazioni familiari da lapidi firmate escluse (`IndexFamilyRemovals`), soglie realistiche su `VANISHED` (≥90% <200 file con ≥10 file; `max(200, 25%)` cap 90% su grandi) lasciando intatta la difesa ransomware (`NOT_MEDIA`/`CHANGED`).
  - Sblocco e riavvio backup a 1 tocco davanti agli occhi (`NasUnfreezeDialog` senza campo numerico, pulsante diretto in cima alla pagina Backup, apertura diretta dal popup nuvola in Libreria).
- **Verifiche & Review:** tutti i 14 moduli core+feature + `:app:testDebugUnitTest` (2.064 test) + `:app:verifyReleaseManifest` verdi (`mg-w1-core-feature-unit`, `mg-w1-fix13-verify`, `mg-w1-app-unit-manifest`, `mg-w1-app-fix8-verify`, `mg-w1-revfix-verify`, `mg-w1-revfix-app2`), `SECRET_HITS=0`. Review indipendente **Gemini 4 Neon (`xhigh`)** (4 bloccanti + 4 migliorabili tutti chiusi) + re-verifica finale **Claude Opus 5.5 (`effort: xhigh`)**: **APPROVATO** (0 blocchi).

### 2026-12-09 — Wave 2 (Cantieri 5A, 5B, 6, 7 — Completata e approvata)
- **Esecuzione:** i 4 cantieri sono partiti l'8/12 su Claude Opus 5.5 `xhigh` (account primario) con perimetri disgiunti, senza Gradle; fermati dal limite settimanale del primario (8/12 sera) e poi del secondario (9/12 mattina), sono ripresi e finiti sull'account terziario (direttiva di Alessio del 9/12). Il coordinatore ha integrato i 4 cantieri e verificato tutto su `gradle-slots`.
- **Cantiere 5A — Viewer fluido:** cache immagini a budget (~4 schermate, 48–64 MiB; 16–32 MiB sui telefoni con poca RAM; corrente e vicine mai scartate, nessuna ridecodifica della nitida); avvisi di caricamento solo dopo 450 ms; NAS senza doppi download (vicine solo anteprima, originale solo per la corrente o allo zoom, `originalReady` rifà solo misure e tasselli); Media3 `DefaultLoadControl` (avvio con 0,4 s di buffer), `NasVideoHandles` (riuso dell'handle SMB + cache testa/`moov`); `ViewerLoadGate` con priorita' alla pagina corrente; battito video da 250 ms isolato in `ViewerVideoBar`; menu ⋮ costruito dopo 250 ms. **Variante rispetto al piano:** i tasselli si accendono dopo 500 ms di pagina ferma a 1× (non allo zoom), perche' accenderli a foto ingrandita faceva saltare la vista e mostrava un fotogramma nero con le foto vere (orientamento EXIF).
- **Cantiere 5B — Fascia bassa:** verifica istantanea dei modelli con timbro `stat` (dispositivo, inode, dimensione, `ctime`, `mtime`; timbri "a rischio" entro 2 s rifatti; D16 intatto) + `posix_fadvise(DONTNEED)`; `AiDeviceMemory` (≤ 4 GiB: niente 440M su GPU in primo piano, controllo memoria per lotto e per media, `AiStop.MEMORY_LOW`); turno unico `CpuIntensive` fra calcolo AI e Volti; timeline "solo flag" (`TimelineFlagPatch`, layout riusati) e limite sincrono adattivo; cella della griglia che invalida il disegno solo sui cambi reali; bucket miniature 240 px + `RGB_565` per le opache su fascia bassa; Live Text configurato fuori dal thread principale, mappa creata dopo il primo disegno, `onTrimMemory`/`onLowMemory` svuotano la cache di Live Text.
- **Cantiere 6 — Ricerca e fluidita':** `SearchData.contentVersion` + `LiveResults.live` (risultati che si aggiornano da soli all'arrivo di media, OCR e vettori, con accorpamento); `SearchGraph.ready()` senza attesa della riconciliazione OCR (in sottofondo, a blocchi); cache LRU 16 di `LazyQueryEmbedding`; `CancelCheck`/`ensureActive` nei cicli pesanti; pausa degli esempi di Cerca mentre si digita; dizionario dei luoghi invalidato al cambio del geocoder; `ArchivePeople` e `CatalogAlbums` fuori dal thread principale; `MapController` con `collectLatest`; Ricordi con un solo `hiddenAmong` (D31/E-H8 intatti); "Aggiungi ad album" a prova di doppio tocco (nessun doppio album, nessun ascolto dimenticato, scelta e titolo conservati). Il recupero degli OCR Tesseract 5 fra versioni era gia' fatto in Fase 5 (`AiFormatSupport`).
- **Cantiere 7 — App terze:** nucleo unico `IntegrationQuery` (schede Recenti/Album/Preferiti/Video/Solo sul NAS, anno e mese, ricerca con chip, filtro finale dei nascosti a lotti) per selettore, provider SAF e sorgente media Pampa; selettore con ricerca e schede; SAF con ricerca (`FLAG_SUPPORTS_SEARCH` solo ad app sbloccata), miniature dalla sola cache locale senza EXIF, cartelle Anno › Mese/Album/Preferiti/Video/Solo sul NAS a parti da 500; `MediaClipboard` (anche solo-NAS, senza posizione con l'impostazione accesa, ritirata al blocco/Nascondi/15 min); `LocalAvailabilitySaver` ("Rendi disponibile sul telefono", `IS_PENDING`, niente doppioni, mai un nascosto); `RecentShareTargets` + `QuickShareChips` (pronti, non ancora mostrati); scorciatoia dinamica «Cerca foto». Zero modifiche al manifest.
- **Raccordi del coordinatore:** «Cerca foto» servita dopo il blocco app e solo dalla finestra principale (`MainActivity.Entry.opensSearch`, `SearchShortcutToMainEffect`, `ServeSearchShortcutRequests`, prova in `EntryHardeningTest`); "Rendi disponibile sul telefono" nella selezione della Libreria (`LibraryCommands.canMakeAvailableOnPhone`, avviso `AlreadyOnPhone`, `AppQuickActions`); "Copia" del viewer anche per le foto solo sul NAS e senza posizione (`ViewerServices.imageClipboard`, messaggio `CopyFailed`; mai dai Nascosti); registro `HiddenSurfaces` aggiornato (selettore, nucleo `IntegrationQuery`, `PickerPorts` fra i legami); C439: `ViewerNativeEditorOverlay`, `PickerScreen` e `AlbumCoverCropOverlay` passano da `GalleryFluidAlert`/`GalleryDialog` (violazioni gia' presenti dalle Fasi 1–4); prove con nomi di thread rese indipendenti dalla modalita' debug delle coroutine; `CpuIntensiveTest` senza attese scritte a mano; `ve10`/`planStaged` di `Correzioni5BVersioniAppTest` resi deterministici (gara gia' presente prima della Wave 2).
- **Rimandato:** invio rapido sotto «Condividi» (cambia il flusso di Condividi: **Wave 3 con il Cantiere 8**, decisione di Alessio del 9/12); ponte dei preferiti ottimistici griglia/viewer (con la timeline "solo flag" la griglia si aggiorna gia' subito); `FluidScrubber` con `buffered` in `GalleryVideoBar` (core-designsystem, Wave 3); `FluidLiveTextControls` (fuori dal pacchetto ammesso da `Phase6ArchitectureTest`).
- **Verifiche (`gradle-slots`):** `mg-w2b-unit` (`core-models`, `core-ai`, `core-library`, `core-imaging` verdi; 3 fallimenti corretti), `mg-w2cd-unit` (`core-common`, `core-search`, `feature-search`, `core-faces`, `core-albums`, `feature-albums`, `feature-map`, `feature-memories`, `feature-integrations` verdi; 2 corretti), `mg-w2-viewer-app` (`feature-viewer` 1.232, `feature-library` 1.501, `core-imaging/viewer` 78, `DialogsUseTest`, `:app:verifyReleaseManifest` verdi), `mg-w2-app-unit2` (`:app` 2.083 test, 1 gara preesistente corretta), `mg-w2-app-fix` (prove corrette verdi). La suite di `:app` sotto carico supera i 20 minuti del limite di serie: usare `-PmcgTestTimeoutMinutes=50`. `SECRET_HITS=0`.
- **Review indipendente** (un agente nuovo Claude Opus 5.5 `xhigh`, scelta di Alessio del 9/12): **APPROVATO CON OSSERVAZIONI**, 0 bloccanti; verificati senza difetti i filtri dei Nascosti di tutte le superfici nuove, il blocco app, i log e il timbro `stat`.
  - **M1** («Rendi disponibile sul telefono» salva l'originale con la posizione anche con «Rimuovi la posizione» acceso): **decisione di Alessio: resta così** (toglierla romperebbe il collegamento anti-doppioni).
  - **M2/M3** «Copia» del viewer: con «Rimuovi la posizione» acceso c'è come «Copia senza posizione» (passa dagli appunti, che la tolgono); dai Nascosti non compare per i solo-NAS (`ViewerCapabilities.of(..., secure)`, `copiesThroughClipboard`); foto del telefono con l'impostazione spenta sulla copia di sempre (N3); solo tipi che le chat incollano (N9); un solo avviso se fallisce (N5); `ViewerImageClipboardTest`.
  - **M4** registro `HiddenSurfaces`: superfici `clipboard` e `local-availability` con sonde sul mondo casuale (`RealQuickProbes`).
  - **M5** `NasVideoHandles`: generazione delle aperture, un caricamento chiuso dopo il rilascio del lettore chiude l'handle SMB invece di parcheggiarlo (prova in `NasVideoHandlesTest`).
  - **M6** attesa della memoria **per lotto** (non per media) in `ComputeSession`.
  - **M7** provider SAF: prima le cartelle del NAS, poi le virtuali con tetto di 2 000 cartelle e 3 s, album non aperti, annullamento a ogni cartella.
  - **M8** `CpuTurns`: chi ha rinunciato trova il turno al giro dopo (l'altro glielo cede una volta).
  - **N6** titolo dei chip del selettore «Ricerca per:»; avviso se «Rendi disponibile» è già in corso.
  - Note aperte per dopo: N1 riverifica periodica completa dei modelli, N2 HDR delle foto solo-NAS solo riaprendo, N4 scadenza degli appunti legata al blocco app, N7 miniature SAF via pipe, N8 conteggi di anni/mesi/album prima del filtro finale.
- **Verifica delle correzioni** (`mg-w2-revfix`): `core-ai` 389, `feature-integrations` 758, `feature-viewer` 1.236, `:app` mirati 48 (registro e sonde dei Nascosti compresi), tutti verdi; `SECRET_HITS=0`.
- **Prossimo passo:** bump di `engine/` a R36 (`9ef28de4`) e chiusura dei `TODO(R36, MG-0x)`.

### 2026-12-09 — Bump Fluid Engine 4.0 R36 (Completato)
- `engine/` da R35 `5616b73c` a **R36 `9ef28de4`** (0 voci BREAKING); `engine.properties` aggiornato.
- **Adottato:** MG-08 (`TesseractTextReader.nativeRelease` legato a `FluidTesseractRecognizer.release()` in `configureLiveTextAtStartup`: sotto pressione di memoria si libera anche il motore nativo, la lettura dopo lo ricarica); MG-06 (Ricordi: «Chiudi» esce, la fine dell'ultima foto arriva su `onFinished` e apre sempre la scheda finale; con TalkBack niente Pausa/Riproduci, prova aggiornata); MG-02 (ritorno con `performScrollToNode` ripristinato in `FacesActivationScreenTest`); MG-03 (`ui-test-manifest` solo nei test dell'engine).
- **Rimandato:** MG-04 (`FluidFastScroller` 48 dp in griglia e `FluidPreviewGrid` nel selettore), MG-05 (pulizia della regola del sottotitolo, R36 fa gia' lo stesso), MG-07 (consegna animata nel viewer, nel selettore e nella condivisione della Libreria) → Wave 3 con il Cantiere 8; **MG-01** (foto come `AiAssistFile` in «Chiedi ad Aria») → con la R37 insieme a «Modifica con Aria» (decisione di Alessio del 9/12). I segni nel codice sono `TODO(Wave 3, MG-0x)` e `TODO(R37, MG-01)`.
- **Verifiche (`gradle-slots`):** `mg-r36-full` (`galleryTest` su tutti i moduli: 3 fallimenti, 1 vero in `MemoriesFluidStoriesTest` per MG-06 corretto, 2 dovuti al carico) + `mg-r36-release` (`:app:assembleRelease`, `verifyReleaseManifest`, `lintVitalRelease` con `-Dorg.gradle.jvmargs=-Xmx6144m`, le tre prove ripassate) verdi; `zipalign -P 16`: `16KB_BAD=0` sulle 15 `.so` `arm64-v8a`; `SECRET_HITS=0`. Nota: con i 3 GB di serie di `gradle-slots` R8 e lint vanno in `OutOfMemoryError`, serve `-Dorg.gradle.jvmargs=-Xmx6144m`.

### 2026-12-10 — Wave 3 + Fase 6 (Cantiere 8 e integrazioni dell'ecosistema — Completata)
- **Esecuzione:** 4 cantieri in parallelo sull'account terziario (scelta di Alessio), Claude Opus 5.5 `xhigh`, senza Gradle; test, correzioni dei test e della review con un agente alla volta su `gradle-slots`.
- **Icone:** 144 icone generate con `engine/tools/icons/gen_fluid_icons.py --app` in `core-designsystem/.../designsystem/icons/` (`core-designsystem/icons/`: elenco, cache, `corrispondenza-galleria.csv` per tutte le 319 icone Material usate prima, README); tutte le icone convertite in ~230 file; in ogni modulo una regola che vieta le icone Material nel codice di produzione.
- **3A Libreria e sistema grafico:** dischi di presenza `Both`/`Safe` mai a riposo, «solo telefono/NAS» solo in selezione o con filtro (`GalleryPresence.shownIn`); `GalleryConnectionCapsule`; `MediaGridScrubber` su `FluidFastScroller` (MG-04); MG-05 semplificato (R36 lo fa in `FluidScreen`); `GalleryVideoBar` su `FluidScrubber` con `buffered`; consegna animata in `LibraryShare` (MG-07).
- **3B Viewer e pagine:** pannello Info con Backup/Analisi in fondo; testate `MemoryHero` (copertina e «Riproduci» di vetro), `PersonPageScreen` (volto grande, azioni nel menu ⋯), `AlbumHero` (copertina, date, `FluidSkeletonTile`), membri dei condivisi con `FluidAvatarStack` (`AlbumMembers.participants`, `AppAlbumMembers`), `FluidAvatar` unico; consegna animata nel viewer (`ViewerDelivery`, MG-07); parte caricata dei video NAS nella barra.
- **3C Impostazioni e Fase 6:** moduli `engine-account`, `engine-account-ui`, `engine-feedback`, `engine-notify`, `engine-storage`, `engine-security`; pagina **Aspetto** (tema, Nero assoluto, accento, aptica, cursore del vetro, F8.78) applicata alla radice e, dopo la review, anche a selettore, ricezione e widget (`GalleryAppearance`); sezioni Backup → Foto → Aspetto → Privacy → Famiglia → NAS → Avanzate; `PampaAccountRow` solo con Pampa Store (decisione di Alessio); IP senza `FluidHero`; «Segnala un problema» solo come ZIP, testo ripulito e ricontrollato; schermata di blocco con `FluidLockedContent` (`LockedLook`), blocco invariato. Manifest: `PampaAccountChangedReceiver` ammesso per nome e forma (`pampaAccountReceiverPolicy`, anche in `tools/check.ps1` e `tools/release`), ricevitori di engine-notify non esportati (`disabledByDefault`), `POST_PROMOTED_NOTIFICATIONS`, `<queries>` WhatsApp; `docs/sicurezza.md` §4-bis.
- **3D Backup, NAS, selettore:** Live Updates Android 16 (`LiveJobUpdates`) per backup, ricevuti, operazioni NAS e verifica di «Libera spazio», titoli solo numerici, `PendingIntent` puliti, canale dell'engine «Attività in corso» (decisione di Alessio); 6 schermate Backup su `FluidScreen`; `PickerGrid` su `FluidPreviewGrid` (MG-04) con consegna animata (MG-07); invio rapido sotto «Condividi» (`QuickShareSheet`, al più 4 app recenti compatibili, dritti al selettore di sistema senza recenti, mai dai Nascosti).
- **Raccordo del coordinatore:** Raccolte senza riga di stato quando il NAS e' raggiungibile; con un problema resta la riga di stato con il suo tocco (WireGuard, password, Diagnostica): la capsula oggi non si mostra (rilievo M5, decisione del coordinatore per non perdere le azioni).
- **Decisioni di Alessio (10/12):** scroller a ogni scorrimento; il filtro ricordato mostra i dischi; riga Account Pampa solo con lo Store; Live Update sul canale dell'engine.
- **Review indipendente** (Claude Opus 5.5 `xhigh`): BLOCCANTE solo per B1 (`tools/check.ps1` e il ricevitore di Pampa Store), chiuso; M1 tema ovunque, M2 Live Update orfano, M3 copie della condivisione annullata, M4 app recenti compatibili, M8 parte caricata solo per i video NAS, M9 blocco con TalkBack, M10 eccezioni strette nei test, N1 `docs/sicurezza.md`, N8 Nascosti ricontrollati al tocco, N9 pulizie: tutti chiusi con le loro prove.
- **Richieste all'engine:** MG-10 (riga della barra di `FluidScreen` a 48 dp), MG-11 (`Role.Checkbox` nelle celle di `FluidPreviewGrid`), MG-12 (capsula di rete a 48 dp) pianificate in R38; MG-13 (`FluidPreviewGrid` pigra con librerie grandi), MG-14 (`engine-notify` senza canali Promemoria/Riepilogo), MG-15 (`FluidLockedContent` con `enabled`/`loading`) in coda.
- **Note aperte:** `GalleryIntegrationTest.ca4` intermittente (gara nella prova, preesistente); `pwsh` assente sulla VM: `check.ps1`/`test-release.ps1` provati solo con una replica in Python sull'`xmltree` vero (da rieseguire sul PC in Fase 7); rimandati `FluidFloatingTabBar` e `FluidLiveTextControls`; pulizia del vecchio pacchetto `designsystem/icon/fluid` (19 nomi doppi).
- **Verifiche (`gradle-slots`):** `mg-w3ab-unit`, `mg-w3cd-unit`, correzioni (`mg-w3-fix-*`), `mg-w3-release`, correzioni della review e `mg-w3-final` (`assembleRelease`, `verifyReleaseManifest`, `lintVitalRelease`, moduli restanti) verdi; `16KB_BAD=0`; `SECRET_HITS=0`.
- **Prossimo passo:** Fase 7 (verifica finale completa, collaudo sul Tab S9 dal PC locale, video del README).

### 2026-12-10 / 11 — Fase 7: verifiche e collaudo

- **Build e dipendenze:** `2ef215a0` completa le impronte di `kotlin-bom:1.8.0`, `activity-ktx:1.7.0`, `runtime-android:1.9.2` e `ui-android:1.9.2`. Verifica rigorosa riuscita da cache vuota (`mg-f7-strict-fresh`). Dopo gli errori del lint generale, `mg-f7-lint3` ha verificato il modulo corretto. I 22 test di Aspetto e del tema passano (`mg-f7-ametista`). D1 e D9 sono corretti; l’Ametista doppia era stata osservata sull’emulatore, non sul tablet.
- **Tab S9, 10/12, 14:45–15:10:** debug da `9d6c7cfd` con verifica permissiva solo sul PC prima di D1. Permesso foto negato, libreria sintetica, nessun accesso alle foto personali. Prove su griglia e visore, tema, testo al 200%, entrambi gli orientamenti, gesti e tre tasti, widget, selettore, trasferimenti a riposo e blocco. Nessun crash dell’app o shader rifiutato. Debug rimossa, impostazioni e schermata iniziale ripristinate. B1 ha incluso le prove previste per B2. Finestre chiuse; nessun nuovo accesso autorizzato.
- **Solo emulatore PC:** condivisioni, invio rapido, copia, fornitore documenti con ricerca e miniature, editor, TalkBack attivo sul blocco e disposizione RTL con sistema `ar-SA`. La sola lingua per app non ha riprodotto il cambio di direzione. L’app resta in italiano. Popover verificato con GPU host.
- **Non coperti dal collaudo:** aggiornamento su una debug preesistente, NAS reale, notifiche in corso, Ricordi e testate di Album e Persona, conferme a tutto schermo, download sul dispositivo, pillola dei trasferimenti e selezione nei fogli che richiedono il NAS. Nessuna verifica su hardware del codice successivo a `9d6c7cfd`.
- **Fluidità:** con 100.000 elementi sul tablet, fotogrammi in ritardo al 26,6% nello scorrimento normale (p90 23 ms) e al 41,6% nel trascinamento rapido (p90 150 ms). Non è un risultato a 120 Hz stabili. In carico al motore per R38: titolo invisibile al cambio tema (D3, MG-16), scorrimento rapido e sovrapposizione delle testate (D2/D8, MG-17), stato selezionabile dei comandi Annulla/Ripristina (parte di D6, MG-18), allineamento del titolo grande RTL (parte di D11, MG-19).
- **Scelte confermate:** mantenere la tinta di `FluidAmbient` sopra il nero OLED (D5, decisione di Alessio). Il widget mostra l’intera foto, con bande quando le proporzioni differiscono, e propone di aprire l’app se è vuoto (D12).
- **Video:** le [quattro clip nel README](README.md#video) sono nel commit `13886c5b` (tre dal tablet e una dall’emulatore). Solo i tagli già esaminati con Gemini 4 Neon: H.264, senza audio, impronte SHA-256 verificate anche sulla VM. Escluse le registrazioni grezze. Senza NAS non è stato possibile registrare Ricordi e copertina Album.
- **Ripresa dell’11/12:** solo Codex GPT-6.3 Astra per i nuovi incarichi, inclusa la revisione indipendente. Il motore resta a R36 durante questa verifica; MG-01 e il passaggio a R37 sono successivi alla Fase 7.

### 2026-12-11 — Correzioni dopo il collaudo

- **D4/D10/D16:** i valori di stato delle voci in Impostazioni usano lo spazio disponibile accanto al titolo o passano sotto. Verifiche sulla disposizione effettiva del testo su tablet a 800 dp, anche al 200%. Testata senza riferimenti al telefono; diciture neutre nella ricezione e apostrofi uniformati nei messaggi di aggiornamento e qualità.
- **D6/D7:** quando il visore copre la Libreria, TalkBack non raggiunge più la griglia né la navigazione sottostante. I pannelli affiancati restano accessibili entrambi. A permesso negato «Vista» mantiene Impostazioni e, se presente, Trasferimenti; non offre i comandi della griglia.
- **D11/D13/D14/D15:** ordine sinistra-destra per versione e dimensione dell’aggiornamento anche in RTL; singolari e plurali distinti per i rifiuti nelle condivisioni; niente nastro vuoto nella pagina Backup; sfondo continuo dietro «Scegli» nel selettore, con verifica dei pixel su telefono e tablet. Il controllo RTL automatico verifica l’ordine dei caratteri: non sostituisce una nuova prova su Android in arabo.
- **D17:** la scorciatoia «Cerca foto» chiude la selezione dopo lo sblocco. Il ripristino tardivo non la riattiva e i fogli della selezione si chiudono senza eseguire operazioni. Il foglio di eliminazione del visore è distinto da quello della selezione.
- **D18:** nessuna perdita del lavoro originale. Con due richieste concorrenti WorkManager può scrivere «Prerequisite … doesn't exist» per il secondo accodamento scartato da `KEEP`. La catena valida conserva indice e dati personali con gli stessi identificativi. Scartato in revisione il controllo asincrono prima dell’accodamento, perché interferiva con l’azzeramento. Accodamento diretto invariato; prove aggiunte per cancellazione e ripartenza a scritture ancora in coda.
- **D19 (solo debug):** il numero di file elencati arrivava a 14.500 all’inizio della cartella Camera e restava invariato durante l’elaborazione. Nella riproduzione il catalogo cresceva e la scansione arrivava a fine giro. Il contatore ora segue i rilevamenti per lotto e somma le due aree: 19.000 foto, escluse 750 tracce e 250 copertine. Il marcatore del dataset continua a contare i 20.000 file fisici.
- **Documentazione:** note della prossima versione in bozza, fuori dalle sezioni delle versioni pubblicate. Nessuna modifica al registro dei rilasci.

### 2026-12-11 — Verifica del ramo, non di una nuova versione pubblicata

- **Revisione:** rimosso il precontrollo di WorkManager (D18). Per D17 il ripristino attende i dati prima di consumare la selezione, anche se una Raccolta sostituisce la griglia vuota. Chiudere il visore annulla anche la riapertura pendente. Il foglio di eliminazione della selezione ha una richiesta distinta per finestra: l’host ne controlla il `taskId`, la chiusura controlla anche la revisione. Prove con due identificativi di finestra, non su due finestre fisiche. Il filtro sull’host, ultimo rilievo del riesame, è stato verificato dai test, senza un ulteriore verdetto del revisore.
- **Prove stabilizzate:** `FieldProbeCorrezioni5BTest` usa l’applicazione di test per la sola copia in modifica, senza la pulizia concorrente della cache al vero avvio. `GalleryIntegrationTest.ca4` aspetta il completamento di `startWhenReady` prima di simulare il primo piano, non la sola disponibilità del catalogo. Il timeout di `Phase9ScreenshotTest.laMappaConLaCartaFinta` in chiaro è ricomparso una volta ed è passato al giro successivo senza modifiche.
- **Lotto finale `mg-f7-verifica11` su `gradle-slots`:** verifica rigorosa, `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest`, `galleryLint` e `galleryTest` riusciti. Rapporti dei 48 moduli: 22.736 test superati, 65 saltati, nessun errore o fallimento. Gradle ha riusato i risultati aggiornati di 47 moduli e rieseguito i 2.128 test di `:app`. Lint: 268 avvisi, 4 suggerimenti, nessun errore.
- **APK di release non firmato:** 15 librerie native `arm64-v8a` allineate a 16 KB (ZIP ed ELF), modelli OCR italiano e inglese presenti. Nei tre DEX nessuna classe di test o recinzione debug cercata, nessun riferimento a WebView. Copie del changelog identiche e collegamenti del README verificati.
- **Prima di un rilascio:** restano le prove legate al NAS e ai media reali, il riscontro su hardware delle ultime correzioni e della fluidità e i controlli PowerShell non eseguiti sulla VM. Per dispositivi reali serve un nuovo via. Nessuna pubblicazione sullo Store, PR o modifica a `main`.

### 2026-12-12 — G-1: configurazione NAS per Pampa Archive

- **D-78/Q-23:** concordato il [contratto v1](docs/archive-nas.md). Alessio ha autorizzato unicamente la deroga D32 per questa lettura e un commit locale, senza push. La beta privata `1.2.0-beta.01` precedente non comprende il provider.
- **Confine:** `ArchiveNasProvider` accetta solo il client Archive della stessa variante, con UID esclusivo dello stesso utente Android, permesso di firma e certificato attuale identico. Nessuna scrittura, concessione URI, lettura all’avvio aggiuntiva o richiesta al NAS. Profilo in memoria e blocco ricontrollati prima della risposta. Il tocco esplicito, la password e la verifica indipendente della rete e del server competono ad Archive.
- **Revisione indipendente (Astra):** account temporaneamente assente distinto dal cursore vuoto, unicità dell’autorità verificata anche in Gradle e deduplicazione delle share con confronto Unicode senza distinzione di maiuscole. Prove soltanto con dati sintetici, nessun dispositivo o credenziale reale.
- **Verifica VM:** con `gradle-slots` e dipendenze in modalità rigorosa, 199 test di `:core-common` e 115 mirati di `:app` superati, tra cui 14 specifici per G-1. Build debug e release, `verifyReleaseManifest`, lint di `:app` e controllo diretto di entrambi gli APK (DEX, autorità, permesso, assenza di grant). Nessun cambiamento a versione, motore o APK già consegnati.
- **Controlli di rilascio:** PowerShell 7 portatile su Linux, funzioni di verifica del manifest su APK reale di release e manifest sintetici compilati con `aapt2` 35, 36 e 37. Per ogni versione: un caso valido accettato, 29 APK non conformi e tre policy errate rifiutati. Non eseguita la catena completa di pubblicazione Windows né una prova tra app su dispositivo.


### 2026-12-14 / 15 — Wave A: R38 e prestazioni (Completata, `fed32007`)

- **Motore:** `engine/` da R36 `9ef28de4` a **R38 `2f13ea06`** (`v4.0.0-r38`); `engine.properties` aggiornato (`engine.updatedAt=2026-12-14`).
- **Griglia a 120 Hz:** ThumbHash asincrono, `LocalFluidGlassQuality` con sorgente del vetro ferma, `GalleryTopChrome` senza ricomposizioni, `requestScrollToItem` (MG-17), prelettura anche verso l'alto, `GridLayoutStore` pigro, fogli chiusi protetti.
- **Immagini, visore ed editor:** `PhoneThumbDiskCache` fail-closed (`ThumbDiskGate`, sfratto dei gemelli locali e remoti, `rearmEpoch`), `RGB_565` con budget di RAM 160–256 MB, posti video isolati, visore con 1–2 IPC, griglia in pausa quando è nascosta, ripresa dell'editor R37 corretta.
- **Dati, sincronizzazione, avvio:** `DefaultMetadataPass` a lotti, `BackupGraph` ed `ExistingCopyCensus` in cache, arretrato di `AiGraph` accorpato, geometria della timeline riusata, `DiskAiBuffer` e proposte di `ArchivePeople` fuori dal filo principale, `TesseractTextReader.release()` (MG-08).
- **Ricerca, album, mappa, ricordi, selettore, impostazioni:** modelli e `SearchExamples` pigri, filigrana versionata di `LocalAiIndex`, filtro finale ricontrollato dal vivo, proiezioni della mappa senza allocazioni, MG-14 `liveOnly`, MG-15 `LockedLook`.
- **Verifiche:** moduli toccati, `:app` 2.181/2.181 e `verifyReleaseManifest` verdi; `SECRET_HITS=0`. Sign-off di Codex GPT-6.3 Astra (`xhigh`): **approvato**, 0 bloccanti residui. Commit locale `fed32007`, senza push.

### 2026-12-15 / 16 — Wave B: «Il vetro ma soprattutto le funzioni» (R38, Completata)

- **WB-1 Spazialità e vetro:** `FluidTabPages` in `MainScaffold` (miniature solo per la pagina davanti, `LocalFluidRouteFront`), menu e contenitori di vetro, `fluidContextMenu` in griglia (`GridCellMenu`), `FluidFilterChips`, `BackupChrome`, vetro nella Mappa.
- **WB-2 Visore e Aria:**
  - quattro molle fisiche in `GalleryMotion`;
  - menu ⋮ di vetro e `FluidLiveTextControls`; Live Text dei Nascosti solo in RAM (`readInMemory`);
  - **MG-01** `ScopeFile` in «Chiedi ad Aria»: la foto parte senza EXIF né GPS e mai dai Nascosti o con l'app bloccata;
  - **MG-09** `ToolCard` `gallery/media` con `mycloudgallery://media/<id>`;
  - «Modifica con Aria» (R38 `assist_image_edit` + `FluidEditorMode.Select`): bozza non distruttiva, consenso `image_edit` al primo uso, maschera solo in RAM, chiusura su blocco, indietro e `ON_STOP`.
- **WB-3 Condivisione e rifiniture:** `ReceiveScreen` su foglio di vetro (SEC-33 e blocco invariati), `QuickShareSheet` allineato a `FluidShareSheet`, `CollectionsEditList` con `fluidReorderable` e `FluidToggleRow` (tolto l'ultimo `Modifier.shadow`), `FluidAmbient` al posto di `FluidHeroMotif` in 20 file, ultimi `Surface` M3 opachi sostituiti da `FluidCard`.
- **Manifest:** `AiAssistAttachmentProvider` ammesso in `verifyReleaseManifest` e in `docs/sicurezza.md`. Il meta-data `TOOL_HOST` di `GalleryAiToolHostProvider` vale `"1"` (gli assistenti leggono `getInt(…) == 1`), con un controllo in `verifyReleaseManifest` e il test `ToolHostManifestTest`.
- **Review indipendente (Codex GPT-6.3 Astra `xhigh`), per giri:**
  - **Giro 1:** 8 bloccanti (B1–B8) e 6 migliorabili (M1–M6). Tra questi: richiesta MG-01 con pagina e file insieme, foto nascosta durante la decodifica, originali grandi dei Nascosti riversati su disco, consenso mancante, maschera su disco, finestra delle miniature sottratta da pagine dietro, menu della cella che sopravvive alla revoca.
  - **Giro 2:** 7 residui e un P2 di M6.
  - **Giro 3:** 2 P0, 2 P1, 1 P2: revoca dentro l'ultimo `canEdit`, `forgetLive` durante la decodifica, prima finestra mandata da una griglia dietro, cella revocata ridisegnata con librerie grandi, conferma di una sezione che copriva l'errore di un'altra.
  - **Giro 4:** 7 percorsi paralleli, corretti da due agenti Claude Opus 5.5 su perimetri disgiunti.
    - Ponte AI: export URI legato agli id dei media; pagina di «Chiedi ad Aria» sorvegliata fino alla fine del turno; copia e consegna della bozza ricontrollate in modo sincrono.
    - Griglia: esclusione dei revocati, ripiego della selezione, piano in volo dopo che la pagina passa dietro.
  - Tutto è fail-closed su Nascosti, blocco e video.
  - **Giro 5** (Astra): sul ponte AI 4 P0 e 3 P1:
    - export di `guarda_foto` con identità propria per ogni chiamata;
    - controllo ripetuto dopo l'apertura in `IntegrationFileProvider`;
    - MG-25 più ampio del previsto (produttore `ATOMIC`);
    - salvataggio pubblico dopo un «Nascondi» (preesistente, esteso ad Aria e «Annota»);
    - ricerca vuota e risposte dei tool ricontrollate alla consegna;
    - revoca della bozza continua fino alla presa in carico;
    - controllo subito prima della copia del risultato.

    Sulla griglia 5 P1:
    - selezione per intervalli e sezioni;
    - Invio e Canc;
    - piano delle miniature in volo;
    - revoche ritardate dalla dose D3;
    - trascinamento verso altre app.

    Tutto corretto da GPT-6.3 Astra (`xhigh`), con A/B reale sulla griglia.
  - **Giro 6** (Claude Opus `xhigh`, revisore di modello diverso):
    - griglia **approvata**; i P2 sono chiusi: luoghi delle intestazioni, indici preparati fuori dal thread principale, selezione a trascinamento non interrotta, celle vuote uniformi, Ctrl+A, Raccolte, foglio «Elimina», `thumbKey`, `savePosition`;
    - sul ponte AI un P1: il salvataggio dell'editor dipendeva da `canResolve()` dell'analisi, chiuso a ogni avviso del MediaStore e sempre con l'accesso parziale di Android 14. Corretto con un controllo di pubblicazione distinto (sessione, foto viva, selezione parziale, tipo, revoche per transizione).
    - Chiusi anche: MediaStore fuori dalla transazione Room, ripristino con le chiavi esterne, fasi del genitore, ascolto dopo `emit`, `.part` dell'engine.
    - Trovata e chiusa una fuga nel download dal NAS.
  - **Giro 7** (Claude Opus): **approvato**. Quattro P2 chiusi prima del commit:
    - «Rendi disponibile sul telefono» con la pubblicazione protetta;
    - compensazione nell'ordine giusto: prima il ritiro dal MediaStore, poi lo scollegamento dal catalogo;
    - spostamenti nell'istantanea non più scambiati per revoche;
    - editor recuperabile con l'esito `Withdrawn`.

    Chiusi anche la pagina del piano di backup, la prova strumentata del ritiro (solo compilata) e la prova sull'accesso parziale.
  - **Giro 8** (Claude Opus): verifica mirata degli ultimi P2, **approvato**, nessun P0 né P1.
- **Limiti dichiarati** (`docs/sicurezza.md` L617–L620):
  - **L617.** Il ritaglio «Salva come nuova foto» pubblica senza ricontrollo per media. È preesistente (invariato dalla Fase 6). È un seguito tracciato: propagare id e sessione e togliere il default insicuro di `SaveRequest.publish`.
  - **L618.** Restano le finestre MG-25 e MG-26 di R38, chiuse con la R39.
  - **L619.** Il ritiro di una copia già pubblicata lascia un attimo di visibilità.
  - **L620.** Un trascinamento verso un'altra app già avviato non si annulla, e un descrittore già consegnato a PampAI resta leggibile.
- **Da provare su dispositivo:**
  - `MediaStorePhoneMediaWriterDeviceTest`, la rimessa in attesa sul MediaProvider vero;
  - la fluidità a 120 Hz;
  - il salvataggio con accesso parziale;
  - «Nascondi» durante selezione e trascinamento.
- **Richieste all'engine:** MG-20…MG-24 registrate per R39; **MG-25** (`beforeSend` sincrono in `AiAssistClient.ask/start` prima di `METHOD_ASK`) inviata il 15/12 e accolta dall'engine nella R39 (pacchetto R39-T «ponte-aria», con `AiAssistError.Withdrawn`; nello stesso pacchetto P-96 accetta `TOOL_HOST` anche come `true`). **MG-26** (`beforeOpen` sincrono in `AiAssistResultReader.copyTo` subito prima di `openInputStream`) accolta nella R39 (pacchetto R39-W «ponte-aria-2»): all'adozione della R39 si toglie il `ContextWrapper` provvisorio di `AppViewerAiEdit` e si passano `beforeSend`/`beforeOpen`. Fino ad allora resta una finestra dentro le chiamate binder bloccanti: la pagina, se è già partita, viene annullata subito in PampAI.
- **Prove instabili note, non legate a Wave B:**
  - `MemoriesGraphCorrectionsTest`: lo scaffale è pubblicato prima dell'incremento di `rounds`;
  - `NoHiddenLeakTest`: un id visibile del seme 7, nessuna fuga;
  - `ViewerAriaEditTest.laFotoEsceSenzaExif`: attesa di 5 s con la macchina carica;
  - `AnalysisVisibilityIntegrationTest`: `first()` prima che il raccoglitore scriva.

  Ognuna è passata al giro successivo senza modifiche.
- **Verifica finale** (`mg-waveb-final-02`, 16/12; il primo tentativo `-01` è rimasto bloccato per il fermo notturno della VM e la finestra del Tab S9 del 16/12 mattina è saltata):
  - `galleryTest` su tutti i 48 moduli: 23.325 test, 0 falliti, 65 saltati;
  - `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest` e `:app:lintVitalRelease` verdi;
  - APK di release (non firmato): `16KB_BAD=0` sulle 15 `.so` `arm64-v8a`, `WEBVIEW=0`;
  - `git diff --check` pulito, `SECRET_HITS=0`, `engine/` pulito a `2f13ea06`.
- **Commit locale**, senza push.
- **Prossimo passo (Wave C):**
  - sessione sul Tab S9 con il `.debug` isolato (`dev.pampa.mycloudgallery.debug`), dopo il VIA dell'engine e con i suoi paletti (libreria sintetica, PampAI di Alessio mai aperto, testo e RTL ripristinati);
  - poi adozione della R39 (MG-25 `beforeSend`, MG-26 `beforeOpen`, togliere il `ContextWrapper`) e seguito L617 sul ritaglio.

### 2026-12-16 — Wave C: collaudo sul Tab S9 (`.debug` di `0eb2925f`)

- **Sessione:** 13:30–13:55, operatore Claude Opus 5.5 primario sul PC.
  - Pre-check e post-check dell'engine: PASS.
  - APK trasferito con una bozza di release, cancellata dopo lo scaricamento; nessun tag rimasto.
  - Solo il pacchetto `dev.pampa.mycloudgallery.debug`, con la Libreria sintetica da 100.000 elementi e senza permesso sulle foto, disinstallato alla fine.
  - Il MyCloud vero di Alessio (1.2.0-beta.01) e PampAI non sono stati aperti; impostazioni ripristinate.
  - Nessun crash né ANR.
- **OK:**
  - avvio;
  - cambio di scheda con `FluidTabPages` (7,1% di fotogrammi in ritardo, p90 16 ms);
  - menu di vetro, filtri, menu della cella;
  - «Nascondi» e azione sulla selezione: la foto nascosta non riappare e non riceve l'azione;
  - RTL di chrome e menu;
  - tema scuro dall'app.
- **KO:**
  - **Fluidità dello scorrimento:**
    - scorrimento normale al 49% di fotogrammi in ritardo (p90 25 ms), contro il 26,6% del 10/12;
    - 63,7% subito dopo il riempimento della sintetica;
    - scroller al 65,5% (p90 121 ms), contro il 41,6% (p90 150 ms) del 10/12.

    Tutti i ritardi sono del thread UI. Condizioni di disturbo: 366 MB di RAM liberi con 5,9 GB di swap, scrcpy acceso, iniezione dei tocchi in ritardo. A/B da rifare nella stessa sessione.
  - **Testo al 200%:** parole spezzate nelle tessere Utility delle Raccolte.
- **Anomalie da correggere:**
  - chip dei filtri sopra l'intestazione di data;
  - contatori rimescolati in RTL;
  - pillola che resta ripiegata dopo «Torna ai più recenti»;
  - cuore incoerente fra il menu ⋮ e la barra del visore;
  - macchia sotto la maniglia dello scroller.
- **Comportamenti confermati, non difetti** (già scelti in `docs/decisioni.md`): la scheda Ricerca apre subito la tastiera; in selezione la pressione lunga su una cella selezionata avvia il trascinamento.
- **Non provati sul tablet:**
  - editor, Live Text e tasti di Aria (la sintetica non li offre);
  - salvataggio e accesso parziale (scriverebbero nel MediaStore o esporrebbero le foto vere di Alessio);
  - `MediaStorePhoneMediaWriterDeviceTest` (no dell'engine sul tablet: da fare sull'emulatore).

### 2026-12-16 — Wave C: correzioni dopo il collaudo (Astra; review Opus: approvata)

- **Fluidità della griglia.** Trovata una ricerca ripetuta nel codice di Wave B: la semantica di ogni cella cercava la posizione della foto tre volte, e ogni ricerca creava un array.
  - Ora la ricerca è una sola e non alloca. Su 100.000 elementi: 32 passi da 32 px da 258 a 86 ricerche, 10 salti da 80 righe da 2.529 a 843, come in Wave A.
  - `GridSemanticsWorkTest` conta le ricerche. La prima versione non vedeva quelle che passano da `snapshot.indexOf`: completato dopo la revisione critica (sotto).
  - Nei fotogrammi la correzione **non si vede** (41,25% → 41,50%, una sola coppia): vedi l'A/B qui sotto.
- **Interfaccia:** tessere delle Raccolte al 200% senza parole spezzate, data sotto i chip dei filtri, contatori in RTL, pillola riaperta da «Torna ai più recenti», cuore coerente nel visore, avviso al trascinamento nella Libreria sintetica.
- **Non toccati:** disposizione della griglia in RTL (D11) e macchia sotto la maniglia dello scroller, che l'app non disegna (da riguardare sul tablet, poi eventuale richiesta all'engine).
- **Review indipendente** (Claude Opus 5.5 xhigh, terziario): **approvata**, nessun P0/P1. La regola sulle foto nascoste regge. Sei P2, cinque corretti:
  - **Raccolte:** una sezione appena nascosta poteva riapparire per un istante alla consegna della scelta. Ora `order` e `hidden` rileggono i valori dentro la `combine`. `allaConsegnaLaSezioneNascostaNonRiappareMai` (400 giri) fallisce sul codice di prima e passa su quello nuovo;
  - **griglia:** l'azione «Preferito» della cella riceve la posizione già trovata e legge il cuore dalla vista autorizzata, senza altre ricerche;
  - **tessere:** il numero delle operazioni sta sull'icona, così sul telefono non cambia il numero di colonne;
  - **Raccolte:** cuori pieno e vuoto erano scambiati nell'azione sulla selezione;
  - **RTL:** `italianPhrase` isola le frasi italiane anche in NAS, Cestino e risultati della Ricerca. L'effetto **non è dimostrato** sugli stili veri (P3-5 della revisione critica): da guardare sul tablet.
- **Rischi noti, non corretti:**
  - il trascinamento dal visore nella Libreria sintetica (solo debug) non mostra l'avviso (`ViewerPage.kt`);
  - altri testi con `pluralStringResource` diretto non sono isolati in RTL; l'app è solo in italiano;
  - all'avvio a freddo, finché il registro del NAS non è agganciato, le sezioni nascoste possono vedersi in Raccolte;
  - secondo il revisore la correzione da sola difficilmente spiega i 22 punti di fotogrammi in ritardo: l'A/B sul Tab S9 confronta quindi tre build (10/12, Wave A, corretta).
- **Verifica finale** (`mg-wavec-final-02`, 16/12):
  - `galleryTest` su tutti i 48 moduli: 23.342 test, 0 falliti, 65 saltati;
  - `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest` e `:app:lintVitalRelease` verdi;
  - APK di release (non firmato): `16KB_BAD=0` sulle `.so` `arm64-v8a`;
  - `git diff --check` pulito, `SECRET_HITS=0`, `engine/` pulito a `2f13ea06`.
- **Commit locale**, senza push.

### 2026-12-16 — A/B dello scorrimento sul Tab S9 ([verbale](docs/bench/misure-tab-s9-2026-12-16.md))

- **Sessione:** 20:17–21:19, operatore Claude Opus 5.5 (terziario) sul PC, solo `adb`. Debug disinstallata alla fine, pacchetti come prima, nessuna chiusura dell'app.
- **Esito secondo il criterio scritto prima:** la build corretta **non si distingue** da quella del 10/12 (39,3% contro 34,8%, mediana delle differenze +4,46 punti, soglia 5). **Wave C si chiude.**
- **Da tenere d'occhio:**
  - la differenza ha lo stesso segno in tutte e tre le terne;
  - i fotogrammi con il thread dell'interfaccia lento passano dal 26% del 10/12 al 39% già con la Wave A (R36 → R38 e codice nostro insieme). Lettura fatta dopo, fuori dal criterio;
  - Wave B e Wave C non aggiungono altro.
- **Il 49% del collaudo di oggi** veniva in buona parte dalle condizioni (poca memoria, scrcpy acceso): la stessa build, stasera, dà il 41%.
- **Maniglia dello scorrimento rapido:** nessuna conclusione, giri non validi per memoria.
- **Prossimi passi:**
  - revisione di `0eb2925f3..b6a6b1e03` con le regole nuove: fatta, vedi sotto;
  - costo sul thread dell'interfaccia: **l'engine è escluso** nelle sue scene (app di esempio ottimizzata, la R38 vale la R36.1). Resta la build debug oppure la nostra Wave A;
  - misura nostra in `benchmarkRelease`, A contro la build corrente, **dopo** l'adozione della R39;
  - adozione della R39 quando esce.

### 2026-12-16 — Revisione critica di Wave C (`b6a6b1e03`) e correzioni

- **Revisore:** Claude Opus 5.5 xhigh (terziario), agente nuovo, con il mandato di rompere. Esito **da correggere**: nessun P0/P1, la regola sulle foto nascoste regge.
- **Corretti** (i test più severi sono arrivati con il ricontrollo, sotto):
  - **P2-1, Raccolte:** la consegna delle scelte in attesa poteva ricoprire nel registro una scelta più nuova, su tutti i dispositivi. Ora scrive una sola strada alla volta, e ogni scelta in attesa si rilegge appena prima di scriverla;
  - **P2-2, Raccolte:** dopo una consegna fallita, un ordine nuovo lasciava vedere per un attimo quello vecchio. La scelta in attesa cede il posto solo quando il registro ha riletto quella nuova;
  - **P2-3, Raccolte:** nascondendo due sezioni di fila la seconda riappariva per un attimo, e due riordini rimbalzavano. La scheda si riallinea solo quando l'ultima scelta ha finito;
  - **P3-1 e P3-3, Libreria:** mancavano i test sull'intestazione della griglia sotto i chip dei filtri e sul mese con cui si apre il calendario;
  - **P3-2, griglia:** `GridSemanticsWorkTest` ora conta anche `snapshot.indexOf`.
- **Accettati come limiti noti:**
  - **P3-4:** a 220 dp di larghezza e testo al 200% alcune parole si spezzano e il numero «1.240» è tagliato;
  - **P3-5:** in RTL il conteggio isolato si allinea a destra mentre il titolo, non isolato, resta a sinistra (da guardare sul tablet; l'app è solo in italiano);
  - all'avvio a freddo, o con il registro del NAS sganciato, le sezioni nascoste possono vedersi in Raccolte: riguarda le **sezioni**, non le foto nascoste;
  - alcune protezioni ridondanti della griglia non hanno un test proprio.
- **Prova dei test nuovi:** rimesso il codice di prima, falliscono tutti, ciascuno per il suo motivo; con le correzioni passano. Passano anche i due test del revisore sul deposito delle Raccolte, che prima fallivano.
- **Verifica finale** (`mg-wcr-final-01`, 17/12):
  - `galleryTest` su tutti i 48 moduli: 23.348 test, 0 falliti, 65 saltati (in 41 moduli senza cambiamenti Gradle ha riusato l'esito già valido);
  - `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest` e `:app:lintVitalRelease` verdi;
  - APK di release (non firmato): `16KB_BAD=0` sulle 15 `.so` `arm64-v8a`;
  - `git diff --check` pulito, `SECRET_HITS=0`, `engine/` pulito a `2f13ea06`.
- **Commit locale** `0ced8ffee`, senza push.

### 2026-12-17 — Ricontrollo delle correzioni (`0ced8ffee`)

- **Revisore:** un altro agente nuovo (Claude Opus 5.5 xhigh, terziario). Esito **da correggere**: nessun P0/P1, i difetti di partenza sono chiusi.
- **Corretti in `51b2278d9`:**
  - **schermo fermo sull'ordine vecchio (P2):** un collettore in ritardo non vedeva che la scelta vecchia era stata superata. Era il motivo per cui un test nuovo si bloccava 3 volte su 123; il difetto c'era già prima, e valeva anche per le sezioni nascoste. Le scelte in attesa stanno ora in un solo valore che cambia a ogni passo;
  - **lucchetto delle scelte dirette senza un test affidabile (P2):** due prove senza caso, una per l'ordine e una per la visibilità;
  - **ordine di un altro dispositivo coperto durante il salvataggio (P3, nostra regressione):** finita l'ultima scelta la scheda mostra ciò che dice il deposito;
  - **scheda chiusa subito dopo la scrittura (P3, nostra regressione):** scrittura e passaggio di consegne arrivano comunque in fondo.
- **`CollectionsLayoutStoreRaceTest`** riproduce ogni corsa in tempo virtuale. Tolta una protezione alla volta (lucchetto, attesa finale con e senza registro, rilettura del registro), ogni volta fallisce il test giusto.
- **Prove del revisore** rifatte sul codice corretto: 50.000 giri senza stalli e 2.100 giri casuali con guasti e altri dispositivi, 0 errori.
- **Accettati come limiti noti (P3):**
  - se il registro non rilegge la scelta (un altro dispositivo la supera nello stesso istante), le scelte successive entrano nel registro dopo 3–6 secondi. Lo schermo non si blocca;
  - una scelta ancora in coda si perde se la scheda si chiude (c'era già);
  - la sonda delle intestazioni costa un controllo di null a ogni aggiornamento del livello, come quelle che c'erano già.
- **Verifica finale** (`mg-wcr-final-02`, 17/12):
  - `galleryTest` su tutti i 48 moduli: 23.357 test, 0 falliti, 65 saltati (in 41 moduli senza cambiamenti Gradle ha riusato l'esito già valido);
  - `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest` e `:app:lintVitalRelease` verdi;
  - APK di release (non firmato): `16KB_BAD=0` sulle 15 `.so` `arm64-v8a`;
  - `git diff --check` pulito, `SECRET_HITS=0`, `engine/` pulito a `2f13ea06`.
- **Commit locale** `51b2278d9`, senza push.

### 2026-12-17 — Ricontrollo di `51b2278d9` e stato unico delle Raccolte

- **Revisore:** un altro agente nuovo (Claude Opus 5.5 xhigh, terziario). Esito **da correggere**: un solo P2, raro. Se un altro dispositivo rimetteva il valore di prima nello stesso istante del salvataggio, lo schermo restava sulla scelta locale.
- **Correzione:** invece di un'altra pezza, `AppCollectionsLayoutStore` è riscritto intorno a **un solo stato** (registro e scelte in attesa insieme), con una sola strada di consegna. Lo stesso difetto c'era, da prima, nel controllore della scheda: corretto anche lì. Chiusi nello stesso passo due limiti del giro precedente: la strada di consegna senza test e il «dopo 20 tentativi non si ritenta».
- **Prove:**
  - `CollectionsLayoutStoreRaceTest` ha 16 casi in tempo virtuale; tolte le protezioni principali una alla volta, fallisce il test giusto (non per tutte: vedi il ricontrollo finale), e il codice di prima non li passa;
  - le campagne dei due revisori, rifatte sul codice nuovo: 8.000 giri per scenario e 24.000 su thread veri, 0 errori, 0 scelte perse. Restano lampi momentanei solo forzando la scadenza dell'attesa di 3 secondi;
- **Limiti noti (P3):** con il telefono bloccato per più di 3 secondi durante un salvataggio si può vedere un lampo del valore vecchio; con il registro sganciato si vede l'ultimo ordine locale.
- **Difetti trovati dalla verifica completa, che c'erano già prima di questo lavoro:**
  - **configurazione iniziale:** una rilettura del file in ritardo poteva rimettere lo stato del passo prima, e il passo dell'indirizzo rispondeva «non sei sul Wi-Fi». `DataStoreOnboardingStateStore` adesso rilegge il valore corrente;
  - **stato del backup:** il primo calcolo partiva a metà costruzione di `GalleryGraph`, trovava un campo vuoto e falliva in silenzio; se restava l'unico, lo stato non si aggiornava fino all'evento dopo. Adesso `BackupGraph` aspetta la galleria costruita;
  - entrambi hanno un test che fallisce senza la correzione.
- **Test instabili sistemati, senza togliere controlli:** `LibraryTabTest` e `Phase9ScreenshotTest` leggevano un dato asincrono senza aspettarlo.
- **Verifica finale** (`mg-wcr-final-05`, 17/12; `-03` e `-04` erano fallite, due test ciascuna, per i motivi qui sopra):
  - `galleryTest` su tutti i 48 moduli: 23.368 test, 0 falliti, 65 saltati (in 43 moduli senza cambiamenti Gradle ha riusato l'esito già valido);
  - `:app:assembleDebug`, `:app:assembleRelease`, `:app:verifyReleaseManifest` e `:app:lintVitalRelease` verdi;
  - APK di release (non firmato): `16KB_BAD=0` sulle 15 `.so` `arm64-v8a`;
  - `git diff --check` pulito, `SECRET_HITS=0`, `engine/` pulito a `2f13ea06`.
- **Commit locali** `95704b0c0` (Raccolte) e `a6d747d69` (configurazione e backup).

### 2026-12-17 — Ricontrollo finale di `51b2278d9..a6d747d69`: approvato

- **Decisione di Alessio (17/12):** bloccano la pubblicazione solo i difetti gravi (perdita di dati, foto nascoste visibili, crash, funzioni rotte). Quelli rari si scrivono qui e si correggono più avanti. Push del ramo autorizzato dopo questo ricontrollo, senza PR.
- **Revisore:** un agente nuovo (Claude Opus 5.5 xhigh, terziario). Esito **approvato**: nessun P0/P1, e il diff non introduce difetti nel comportamento dell'app. Ha provato 24.000 sequenze casuali sulle Raccolte, 25 mutazioni, 1.500 scritture e 500 azzeramenti della configurazione, e i test nuovi 12 volte su 2 CPU.
- **Difetti rari da correggere più avanti (c'erano già):**
  - **P2, Raccolte:** con il registro lento, la seconda di due scelte fatte di fila si perde se l'app si chiude mentre aspetta il suo turno. Vale per la visibilità (`CollectionsLayoutViewModel.kt:180`) e per l'ordine (`:201`). Probabilità molto bassa;
  - **P3, Raccolte:** con il registro sganciato si torna all'ordine locale, e una scelta uguale a quella vecchia in attesa può sparire. Oggi non succede: il registro si sgancia solo nell'azzeramento.
- **Protezioni senza un test proprio:** il revisore ne ha trovate alcune. Aggiunti i test per le due che contano: la rilettura della configurazione sotto lucchetto e la rilettura dell'ordine delle Raccolte in fila dietro a una scelta nuova. Falliscono senza la protezione e passano con il codice vero (`mg-wcr10`); il codice dell'app non è cambiato dopo `mg-wcr-final-05`. Restano scoperti i confronti che contano solo con lo sgancio del registro e il secondo `assembled()` di `BackupGraph`, ridondante.

### 2026-12-17 — I tasti si trasformano: la Libreria (richiesta di Alessio)

- **Richiesta:** usare la trasformazione dei tasti dell'engine quando un tasto si aggiunge, si toglie o si mette in risalto, «al posto di fare roba semplice e brutta come un tasto che arriva dal niente». Scelta di Alessio: **prima la Libreria**; le altre pagine dopo che l'ha vista.
- **Fatto:** «Torna ai più recenti» è un tasto a sé che nasce dalla capsula dei comandi e ci rientra; in selezione la stessa capsula diventa «Fine». Regola e casi senza il piano in `docs/grafica-progetto.md` §12.2; codice in `GalleryChromePlane.kt`.
- **Prima revisione** (`225d71b1c`, agente nuovo Claude Opus 5.5 xhigh, terziario): **da correggere**, un difetto bloccante. Corretti:
  - la capsula scivolava di lato da 60 a 145 dp a ogni cambio, perché il contenitore del vetro si spostava con la sua larghezza. Adesso è largo sempre uguale e fermo contro il bordo destro;
  - con quella correzione il tasto svaniva sul posto entrando in selezione: ora ha il suo turno, 400 ms dopo la capsula (provato con due, tre e quattro icone);
  - l'inchiostro poteva cambiare prima della pellicola per 848 ms (fino a 1,11:1 sulle foto miste): ora aspetta l'arrivo del vetro;
  - le animazioni ridotte accese a pagina aperta ricreavano i comandi; col testo oltre 1,3x su un telefono il tasto staccato toglieva spazio alla data.
- **Ricontrollo** (`8dfc3611e`, un altro agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**; chiuso il difetto bloccante. Corretti anche i suoi rilievi:
  - **P2:** un doppio tocco su «Seleziona» portava la griglia in fondo, perché nel suo turno il tasto che rientra sta sotto il dito. Ora non prende tocchi e TalkBack non lo trova;
  - inchiostro e pellicola si separavano se il tono cambiava nello stesso fotogramma in cui nasce il tasto (240 ms sotto 3:1), e per un fotogramma a ogni cambio di tono. Resta scoperto un altro fotogramma, vedi sotto;
  - a 360 dp con un'attività in corso (cinque tasti) l'etichetta era 12 dp più stretta di prima: in quel caso il tasto resta nella capsula;
  - aggiunte le prove che mancavano: scrittura da destra, animazioni rallentate, tocco durante il turno. Le 51 sonde del revisore passano tutte (`mcg-morph-10` e `-13`).
- **Ricontrollo finale** (`2cb3146c5`, un altro agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**, il P2 è chiuso. Cinque sequenze casuali (circa 82.000 fotogrammi) senza coppie vecchie o stati appesi.
- **Sul Tab S9** (17/12, 20:18–20:50, [verbale](docs/bench/misure-tab-s9-2026-12-17.md)): video in chiaro e scuro riusciti, il tasto nasce e rientra col collo di vetro. La nascita **durante lo scorrimento** costa 5,6 punti di fotogrammi in ritardo sulle due coppie valide (3,8 su tutte e tre), oltre il limite di 5 fissato prima: si cambia.
- **Ritocchi dopo il video:**
  - il tasto nasce e rientra a griglia ferma, da 120 ms;
  - uscendo dalla selezione le icone erano già piene mentre il vetro doveva ancora scoprire il loro posto (fra 225 e 335 ms), e il bordo le tagliava: ora i tasti di prima se ne vanno in 90 ms e i nuovi aspettano il vetro. «Fine» e i tre puntini non si sovrappongono più;
  - un'attività che comincia o finisce in selezione non sposta più il tasto; con la capsula piena il tasto si stacca da 411 dp (era 400);
  - «Invio», o il dito già appoggiato sul tasto quando comincia la selezione, non portano più in fondo;
  - prove aggiunte: scorrimento col dito giù, attività in corso nella Libreria, inchiostro un fotogramma dopo la pellicola.
- **Revisione dei ritocchi** (`9702835c3`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**, due P2 e otto P3. Corretti:
  - **P2:** la dissolvenza nuova stava fuori da `GalleryMotion.kt`, e il test che lo vieta (`NoHandWrittenStyleTest`) era rosso: prima della revisione avevo rifatto solo i test della capsula. Ora si rifanno i moduli interi. Spostata in `GalleryMotion.chromeUncoveredSpec`, è l'**unica eccezione** alla regola «nessuna dissolvenza scritta a mano» (`GalleryMotionSpringsTest` la nomina): l'engine ne ha una simile, `shapeFirstFadeIn`, ma con l'attesa fissa a 90 ms e la sua durata. Da chiedere per la R40;
  - **P2:** dopo «Fine», una strisciata entro 400 ms faceva nascere il tasto mentre si scorreva. Ora il turno aspetta anche la griglia ferma;
  - un'attività o la nuvola che cominciano o finiscono durante lo scorrimento muovevano la capsula: aspettano anche loro;
  - con tre e quattro icone la più a sinistra era ancora tagliata: compare fra 270 e 380 ms, quando il vetro l'ha scoperta;
  - chiudendo la ricerca il tasto mancava e poi rinasceva: ora è già al suo posto;
  - un livello scelto da «Vista» e interrotto dalla selezione lasciava la griglia a metà scala, e il tasto non nasceva più: il salto ora arriva in fondo;
  - scegliendo entro 120 ms dall'arrivo in fondo il tasto svaniva sul posto: ora rientra al suo turno;
  - per TalkBack la capsula restava senza comandi per 80 ms: ora i tasti in arrivo si trovano subito.
- **Ricontrollo** (`7a1de9136`, un altro agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**. Su cinque sequenze casuali (circa 46.000 fotogrammi) i viaggi del vetro a griglia in moto passano da 47 a 2, i tasti che compaiono o svaniscono dal niente da 8 a 2. Corretti anche i suoi rilievi:
  - **P2, c'era già:** tornando in fondo mentre un'attività o la nuvola cambiano, il tasto partiva un fotogramma prima che la capsula si stringesse, e svaniva sul posto. Ora, se la capsula cambia con lui, aspetta il suo turno come in selezione;
  - a 360 dp un'attività che comincia lontano dai recenti fa entrare il tasto nella capsula: compariva subito, fuori dal vetro. Ora arriva come le altre icone;
  - il tasto di un'attività finita mentre si scorreva apriva ancora l'attività: ora porta ai Trasferimenti;
  - prove aggiunte per la nuvola, per le due dita dopo «Fine», per le animazioni rallentate e per tasto e capsula che cambiano insieme;
  - le sue sequenze casuali hanno trovato un difetto vero: dopo il turno della capsula il tasto restava a volte bloccato (la fine dell'attesa non faceva ridisegnare il comando). Succedeva quando la capsula cambiava senza cambiare misura, e nessun viaggio del vetro ridisegnava i comandi. Corretto, con una prova fissa per quel caso; nelle otto sequenze non resta più nessun tasto bloccato;
  - dopo «Fine», se la capsula cambia durante il turno il tasto aspetta anche lei, e se intanto un dito tocca la griglia ricontrolla che sia di nuovo ferma prima di nascere.
- **Ricontrollo** (`dba5140ab`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**. Correzioni verificate (nessun tasto appeso in otto sequenze casuali, circa 74.000 fotogrammi). L'attesa nuova aveva però cinque casi rari (P3), tutti corretti:
  - a 360 dp con un'attività il tasto sta dentro la capsula: se l'attività finiva tornando in fondo, il tasto usciva e rientrava. Ora dentro la capsula non aspetta, e cambia con lei in un viaggio solo (prima la capsula si stringeva in due tempi);
  - finita l'attesa della capsula il tasto partiva anche se un dito aveva ripreso a scorrere: ora aspetta la pagina ferma;
  - «Seleziona» durante l'attesa: il tasto nasceva già in selezione e rientrava subito, o svaniva sul posto. Ora in selezione resta com'era quando è cominciata;
  - dopo «Fine» il tasto nasceva 160 ms dopo la fine del turno della capsula: ora insieme;
  - le sue sonde (14 + 25) passano tutte; nelle sequenze casuali le partenze a griglia in moto scendono da 7 a 5 (partono pochi fotogrammi prima di un dito nuovo). Le mutazioni che sopravvivevano ai test sono ora prese, tranne il collegamento che fa arrivare il tasto quando entra nella capsula a 360 dp (Robolectric non sa disegnare il vetro dell'engine; la prova guarda il tasto da solo, il revisore lo misura dai layer).
- **Ricontrollo** (`9b5566403`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**, le cinque correzioni funzionano (14 sequenze casuali, circa 128.000 fotogrammi, nessun tasto appeso). Tre rilievi P3, già presenti prima, corretti:
  - a 360 dp anche il tasto che **entra** nella capsula (un'attività che comincia tornando in fondo, o andando lontano) la aspettava: ricompariva dentro di lei o la faceva allargare due volte. Ora aspetta solo un tasto staccato prima e dopo;
  - «Seleziona» e subito «Fine» durante l'attesa facevano nascere il tasto dal niente mentre la capsula tornava da «Fine». Ora anche l'uscita dalla selezione è un turno della capsula, e l'attesa ha un numero per turno (ogni attesa cominciata finisce);
  - prove per le due mutazioni che i test non prendevano (la capsula ricordata anche col tasto dentro, il tasto fermo in selezione mentre i comandi si ridisegnano).
- **Ricontrollo** (`ffb4ca51c`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**, R1–R3 funzionano (11 sequenze casuali nuove a 360, 412
  e 800 dp, nessun tasto appeso). Corretti:
  - **regressione P3 di `ffb4ca51c`:** a 360 dp, se un'attività cominciava nel turno dell'uscita dalla selezione, il tasto entrava nella capsula com'era
    all'inizio della selezione: tornati in fondo la capsula gli faceva posto (invisibile, ma trovabile da TalkBack) e si allargava per niente; andati
    lontano arrivava 288 ms dopo l'attività. Ora dentro la capsula il tasto non aspetta mai, neanche un'attesa cominciata quand'era staccato;
  - la stessa correzione chiude un caso che c'era già: un'attività che comincia durante l'attesa della nuvola (la capsula si allargava due volte);
  - test per le tre mutazioni visibili che passavano (all'uscita da una selezione breve il tasto svaniva sul posto o nasceva dal niente; l'uscita
    aspettava anche col tasto dentro). Avevo scritto che una di queste non si vedeva: vale solo per una selezione lunga. Sul codice corretto i test
    nuovi prendono tutte e sette le mutazioni provate, comprese le due righe della correzione una per una (la seconda l'ha poi tolta `60ccd3afc`: con
    l'uscita nell'attesa gestita a parte non serve più, i percorsi sono equivalenti).
  Delle sonde dei ricontrolli restano rosse cinque misure: quattro sono inaffidabili (opacità del pezzo staccato, il registro di `b7`, lo stesso Merge
  contato due volte, la ripartenza dell'engine), la quinta (`b8`) è il P3 già scritto qui sotto. Da guardare sul Tab S9: in `b7` l'engine registra la
  rinascita del tasto dopo «Fine» come uno scivolamento (`staccato->staccato Matched`); Robolectric non sa dire che cosa si vede.
- **Ricontrollo** (`18edcbb7f`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**, ma solo sul codice: il blocco della VM (18/12, 03:40–06:55 UTC)
  ha annullato il suo lotto prima che partisse. Le sue sonde le ho fatte girare io sulla correzione. Corretto:
  - il test nuovo accettava che il tasto uscisse dalla capsula **comparendo dal niente** durante l'attesa della nuvola, e ne dava come causa un limite
    dell'engine: la causa era l'attesa (la capsula viaggiava ancora). Ora il tasto che esce dalla capsula durante un'attesa se ne va col vetro che si
    stringe e nasce da lei a fine attesa (o non nasce, se intanto si è tornati in fondo). Sonde `k2*` verdi;
  - frase di STATO sbagliata sulle attività brevi (qui sotto, corretta).
  Sonde di tutti i ricontrolli: restano rosse le cinque misure note (sopra) e `h7` (lo stesso registro di `b7`), più due casi P3 qui sotto. Test: 64 della
  barra, 18 della Libreria.
- **Resta (P3, c'era già):** a 360 dp un'attività che finisce e ricomincia entro circa 250 ms fa uscire il tasto dalla capsula e lo fa svanire sul posto mentre rientra.
- **Ricontrollo** (`60ccd3afc`, diff da `ffb4ca51c`, agente nuovo Claude Opus 5.5 xhigh, terziario): **non blocca**. Le correzioni di `18edcbb7f` e
  `60ccd3afc` reggono (393 dp, RTL, 2x e 0,25x, dito giù, TalkBack; sequenze casuali coi ritmi della Libreria senza tasti appesi). Rilievi P3, da decidere
  **dopo** la misura sul Tab S9 (lì il tasto non sta mai dentro la capsula):
  - **nostro, non dell'engine:** a 360 dp, cinque eventi in circa 400 ms (attesa della nuvola, un trasferimento che comincia, «Seleziona», il trasferimento
    che finisce in selezione, «Fine»): il tasto esce dalla capsula a «Fine» e nasce alla fine dell'attesa di prima, mentre la capsula torna ancora da
    «Fine»: compare dal niente (sonde `m10*`, `k4c`). Su `18edcbb7f` era pulito, su `ffb4ca51c` uguale. Correzione proposta e provata dal revisore
    (l'attesa ricomincia dall'uscita), con un costo: uscendo per la fine di un'attività durante un'attesa il tasto nasce circa 220 ms più tardi;
  - X4 (`held && exits` → `exits`) passa i test: sposta la nascita di un fotogramma, senza effetti misurati.
- **Restano (P3, c'erano già), dell'engine:** a 360 dp, a capsula ferma, un'attività di 144 ms o meno che comincia **insieme** al tasto che va lontano
  (prima il tasto non c'era) lo fa riuscire **dal niente** (sonde `m8a`, `m8b`; a 160 ms è pulito). Se il tasto c'era già e ci rientra è pulito: l'engine lo
  ritrova. Nella Libreria serve che la griglia si fermi lontano appena comincia un trasferimento, e che il trasferimento sparisca 120–144 ms dopo
  (annullato: uno finito resta 1,6 s con la spunta). Lo stesso con un'attività di 128–160 ms che finisce insieme al «lontano», uguale su tutte le versioni.
- **Restano (P3), rari:** con un'attività in corso, quando arriva la nuvola l'icona dell'attività salta a sinistra e resta fuori dal vetro per circa 200 ms (c'era già); scegliendo «Seleziona» mentre il tasto sta già rientrando (fra 120 e 320 ms dopo l'arrivo in fondo, o dopo l'attesa della capsula) svanisce sul posto (il vetro in viaggio è dell'engine); con la maniglia dello scorrimento rapido tenuta ferma per più di 370 ms il tasto nasce col dito ancora giù (la griglia è ferma, non costa fotogrammi). Per i cinque comandi e il doppio tocco su «Fine» vedi l'aggiornamento del 19/12.
- **Resta (P3), lo chiude MG-31:** tema scuro, se il tono cambia **due** fotogrammi prima che il tasto nasca o rientri (uno in selezione), la pellicola si mescola poco a poco e l'inchiostro cambia subito: fino a 1,11:1 per 224 ms. Raro: in pratica il tono gira una volta per apertura della pagina.
- **Voluto dall'engine:** nel tema chiaro il vetro va verso il bianco durante il viaggio («luce del viaggio», F3.9). Uscendo dalla selezione dura il doppio, perché i viaggi sono due di fila; con MG-30 il turno si toglie e torna uno.
- **Limiti noti (P3):**
  - se la GPU rifiuta gli shader su Android 13 o successivi, il tasto compare staccato senza viaggio. Funziona; l'engine non dà ancora un segnale pubblico da osservare;
  - se durante il movimento sotto i comandi arriva una foto di tono opposto, il contrasto scende a 3,36:1 fino all'arrivo: circa 1,2 s quando il tasto nasce, 1,6 s in selezione, il doppio con le animazioni a 2x, di più se il tasto continua ad andare e venire. Resta sopra la soglia delle icone (3:1) ma sotto quella del testo («Fine», 4,5:1);
  - a 360 dp con cinque tasti finiscono coi puntini le date più lunghe («29/11/12»), alcuni mesi («2/2013») e tutte quelle provate col testo a 1,3x (c'era già);
  - l'etichetta a sinistra passa ancora in dissolvenza incrociata («Seleziona elementi» e la data si sovrappongono per un attimo): c'era già, fuori dal piano di vetro.
- **Verifica completa** (`mcg-morph-full-2` su `2cb3146c5`): 23.394 test sui 48 moduli, 65 saltati, uno fallito a macchina carica (`FacesStorePerformanceTest`, 53 ms contro 50, modulo non toccato) e passato rifacendolo (28 ms, `mcg-morph-faces`). `assembleDebug`, `assembleRelease`, `verifyReleaseManifest` e `lintVitalRelease` verdi; release `16KB_BAD=0` sulle 15 `.so`; `SECRET_HITS=0`; `engine/` pulito. Delle 15 rotture fatte apposta nelle correzioni i test le scoprono tutte. Dopo quella verifica il codice del piano è cambiato in sei commit (`9702835c3`…`18edcbb7f`); verifica completa su `ffb4ca51c` (`mcg-morph-full-5`): verde. Verifica completa su `60ccd3afc` (`mcg-morph-full-8`): verde, 13.840 test rifatti nei 19 moduli toccati, 0 falliti; `assembleDebug`, `assembleRelease`, `verifyReleaseManifest` e `lintVitalRelease` verdi. APK di prova `mg-M-60ccd3afc.apk` (364.150.605 byte, SHA-256 `3aa52822…0738023`): rispetto a P cambiano solo i dex.
- **Richieste all'engine, registrate per la R40:** **MG-28** (una pagina senza `FluidScreen` può dare le azioni di selezione alla barra delle schede) e **MG-29** (un contenitore che resta sul lato del tema, senza sonda né dissolvenza del contenuto).
  - Il 17/12 sera l'engine ha registrato per la R40 anche **MG-30** (un tasto che parte da lontano si fonde lo stesso, misurando dalla partenza o da un arrivo dichiarato), **MG-31** (la tinta del vetro cambia in viaggio, o un segnale pubblico d'arrivo) e **MG-32** (un segnale pubblico quando lo shader viene rifiutato). Lo scivolamento del contenitore è **CV-20**, aperto da ClasseViva con lo stesso difetto.
  - Il 18/12 l'engine ha registrato per la R40 **MG-33** (va con MG-30): un'attesa regolabile per `shapeFirstFadeIn` (oggi 90 ms fissi), così le icone che il vetro scopre usano la dissolvenza dell'engine e non quella nostra in `GalleryMotion`.

### 2026-12-18 / 19 — Libreria: uscita dalla selezione

- **Tab S9, 18/12** ([verbale](docs/bench/misure-tab-s9-2026-12-18.md), M `60ccd3afc`): il tasto compare solo a griglia ferma.
  La capsula però resta vuota per circa 0,2 s dopo «Fine» e il bordo taglia la nuvola in entrambi i temi.
  96 gesti validi; due coppie escluse per pressione di memoria. **Non misurabile**, nessuna conclusione sulla fluidità.
- **Correzione nella sola Libreria:** «Vista» usa il bordo già coperto appena «Fine» scompare (inizia a 90 ms; non c'è un blocco
  contro il doppio tocco). All'uscita da una selezione stabilizzata la nuvola e gli altri comandi
  attendono il turno del vetro, senza spostare i bersagli. A 360 dp se un trasferimento finisce durante una selezione breve,
  il tasto dei recenti nasce dalla capsula riaperta; se non c'è selezione non paga un altro turno di attesa.
- **Revisione indipendente:** riprodotto il lampo segnalato dal revisore interrompendo la riapertura con «Seleziona».
  Ora la dissolvenza inversa ha un'opacità finale esplicita e la riga in uscita non riceve tocchi né resta disponibile a TalkBack.
  Aggiunte le prove dell'inversione a 320 e 384 ms, dei comandi che restano visibili e della durata dell'attesa semplice.
- **Prove sulla VM:** riprodotti prima della correzione il vuoto, la comparsa dal niente a 360 dp e, alla prima revisione,
  il lampo. In `mcg-cloud-probe3-19` passano 128 test del repository e 37 sonde esterne. Otto sonde confrontano per fotogramma
  l'opacità delle icone con i bordi del vetro, anche a 753 dp, in RTL, con testo al 200% e durata doppia. Corretto anche il
  taglio dei recenti a cinque comandi. Resta il caso artificiale di un'attività di 80 ms (`m1e`, già rosso su `60ccd3afc`,
  riprodotto in `mcg-cloud-probe-19`, escluso dalle 37 sonde): la Libreria distanzia i cambi di almeno 120 ms.
- **Ricontrollo indipendente:** nessun P1/P2. **P3 preesistente:** se «Fine» segue «Seleziona» entro circa 310 ms (620 ms a 2×),
  Compose può riutilizzare la riga precedente ancora in uscita, senza attendere la riapertura del vetro. In `m10c` il tasto nasce
  dalla capsula come atteso, ma la nuvola è visibile sul bordo. Le sonde `m10` verificano l'origine del tasto, non il ritaglio.
  In RTL la sonda `m10h` indica anche una possibile scopertura dei tasti in uscita: da confermare, non è una misura sul dispositivo.
- **Verifica completa** (`mcg-cloud-full-19`, dipendenze in modalità rigorosa): 48 moduli, 23.457 test nei rapporti,
  65 saltati, nessun errore o fallimento. Gradle ha rieseguito 19 moduli (13.845 test inclusi 43 saltati).
  Verdi `assembleDebug`, `assembleRelease` (non firmata), `verifyReleaseManifest` e `lintVitalRelease`.
  La debug di prova ha lo stesso certificato e gli stessi contenuti della P fuori dai DEX.
- **Tab S9, 19/12:** P `33a1c7e6c`, M `add0a9ad0`, debug R38, APK verificati anche sul PC. Il primo controllo R2 si è
  fermato prima dell'installazione: l'awk del tablet non accettava il confronto con `[/]`. In R3, corretto il confronto
  con `index`, M si è avviata senza permessi per foto, video e notifiche. Fermo al controllo successivo, prima dei file
  sintetici: il segnale aggregato non distingue utente, blocco e primo piano. Debug rimossa, ripristino confermato.
- **R4, solo diagnostica e video di M, con nuovo via:** verificati i due file di prova, il rilancio e il controllo prima
  della prima richiesta di acquisizione. Subito dopo (01:42:56 CET) il controllo separato ha confermato solo l'utente 0,
  non lo stato di blocco né il primo piano. Non dimostra che lo schermo si sia bloccato, che sia cambiata l'app o che la
  richiesta di acquisizione sia la causa. Immagine scartata senza visualizzarla, nessun gesto e nessuna altra acquisizione.
  Alle 01:43 l'operatore ha verificato la rimozione della sola debug e dei file di prova e ha chiuso la propria sessione.
- **Restituzione confermata alle 01:44 CET:** a sessione chiusa il coordinatore ha rilevato due occorrenze sia del campo
  del primo piano sia di quello del blocco con il server di acquisizione residuo. Dopo la chiusura del solo server della
  prova è tornata un'occorrenza per campo. La duplicazione riproduce lo stop del controllo, non ricostruisce il primo piano
  al momento dell'acquisizione. Nessun server, registrazione, marcatore o pacchetto di prova rimasto.
- **Esito sul dispositivo:** nessun video, gesto non verificato, **nessuna misura di fluidità**. Zero coppie,
  nessuna conclusione sulle prestazioni. Prima di un nuovo collaudo occorre identificare univocamente il display
  autorizzato per blocco, primo piano e ripresa, mantenendo lo stop su dati ambigui. I gesti passano ora dalla
  sessione vincolata di `agent-device`: non unire misure future a quelle del 17 o del 18.
  Nessuna estensione alle altre pagine o pubblicazione di una versione.
- **R5, 19/12 alle 13:48 CET** (stessi P e M): la guardia legge solo lo schermo 0 ed è rimasta verde anche con la trasmissione attiva,
  dove R4 si era fermata. La trasmissione nasce con il primo `device_screenshot`, non con `device_open`. Fermo alle 13:52:00, prima dei
  video: memoria disponibile 920.116 kB e, dopo l'unica attesa prevista di 120 s, 986.748 kB, sotto il minimo di 1 GiB. **Nessun video,
  nessuna misura, zero coppie.** Debug e file di prova rimossi. La chiusura del kit pretendeva un file che T3 cancella con la sessione,
  quindi il server di trasmissione della prova l'ha fermato l'engine alle 13:53, dopo averne riletto l'identità; controllo del tablet superato.
- **R6, pronto solo a tavolino dal 19/12 alle 13:57** (`D:\mycloud-qa\morph-1912\r6` sul PC fisso): la chiusura funziona anche a sessione
  chiusa e la memoria si legge una volta sulla Home, prima di installare; sotto 1.350.000 kB ci si ferma. Il minimo di 1 GiB resta per scena,
  video e misure, come tutti gli altri criteri. Con la batteria al 20% o meno non si apre una coppia.
  Kit approvato il 19/12 dopo la lettura del diff (copione `e4b30282…`, runner `3f17c823…`, test `6e105076…`). **Si aspetta il VIA dell'engine**,
  con batteria almeno al 50%, 1.350.000 kB liberi sulla Home e PC tranquillo. Alle 18:09 il tablet era al 2%.
- **R7, approvato a tavolino il 19/12 alle 18:55, per il Galaxy S25** (Alessio l'ha collegato per questa prova). R6 resta congelato per
  il Tab S9. Due finestre separate, ognuna con il suo VIA: prima i due video di M, poi il confronto P/M con gli stessi criteri di R6.
  Solo debug e dati sintetici, nessuna impostazione cambiata. A 411 dp il tasto si stacca dalla capsula; col testo oltre 1,3x no, e la prova si ferma.
  **Che cosa decide, fissato prima di vedere dati:** un difetto nei video rimanda indietro la correzione; video puliti valgono per il telefono
  e quello sul Tab S9 resta da fare. M peggiore di P di almeno 5 punti boccia M; «migliore» o «non distinguibili» vale solo per il telefono,
  e prima di estendere o pubblicare serve ancora il Tab S9. Nessun confronto con i numeri del Tab S9 o con le misure S25 di ottobre.
  Impronte: copione `d0e79066…`, runner `f0383a88…`, test `e51c7a85…`, durata `a506f5d4…`; 65 prove su 65 riferite dall'operatore. Soglia di
  calore dell'S25 38,0 °C con termico 0, fissata prima di qualunque dato e uguale per P e M (33,0 °C resta per il Tab S9). Una pausa per schermo
  spento fra i due blocchi esclude la coppia. Unica eccezione di rete: il controllo aggiornamenti che la debug fa all'avvio, sempre «Dopo».
  Finestra video aperta alle 18:57 e chiusa alle 18:58:59 in pausa, **prima di installare**: nessun tocco, nessuna cattura, nessun dato.
  Su Android 17 `dumpsys power` scrive lo stato dello schermo due volte e `dumpsys package` ripete «User 0:» sotto «Queries:».
- **R8, approvato a tavolino il 19/12 dopo le 19:00, per il Galaxy S25:** è R7 con le sole due letture corrette. Criteri, gesti, soglie e decisioni
  fissate restano quelli di R7. Impronte: copione `b41dd971…`, runner `5404647b…`, test `aa0b3d9b…`, durata `a506f5d4…`; 67 prove su 67 riferite
  dall'operatore. I due filtri corretti provati anche sulla VM su 20 testi sintetici e tre versioni di awk: 60 esiti su 60 giusti.
  Finestra video fermata alle 19:11:53 al **primo avvio della debug**: `open` di agent-device ha superato i 10 s concessi dal kit (circa 14,
  stima), a PC saturo. Nessun video, nessun dato. Debug disinstallata, telefono libero alle 19:12:13 e ricontrollato dall'engine.
  Provati davvero sull'S25: schermo acceso, guardia, memoria, idoneità (411 dp, testo 1x), installazione. Non ancora: permessi dopo l'avvio.
  Correzione dell'operatore, 20:40: lo «zero permessi concessi» riferito per questa finestra contava solo i concessi, quindi poteva essere una
  lettura vuota e non vale come prova. La debug è stata comunque rimossa.
- **R9, approvato a tavolino il 19/12 in serata, per il Galaxy S25:** limiti di tempo più larghi per i comandi **fuori dai giri** (45 s per
  `open`, tocchi, strisciate singole e `record start`; 60 s per `record stop`), scelti sui registri del PC. Dopo un `open` non concluso il
  kit ne rifiuta un secondo. Giri, gesti, criteri e decisioni fissate sono quelli di R7. Impronte: copione `440792d4…`, runner `79f84d20…`,
  test `b8860e34…`, durata `72d0ab8f…`; 70 prove su 70 riferite dall'operatore. PC fermo per tutte e due le finestre.
  Non usato: alle 20:36 Alessio ha scollegato l'S25, ricollegato il Tab S9 e dato il via alla prova sul tablet. R9 resta pronto.
- **R10, approvato a tavolino il 19/12 poco dopo le 20:36, per il Tab S9:** è R6 con i soli limiti di tempo di R9, finestra unica con video e
  confronto. Criteri, soglie (33,0 °C, 1.350.000 kB sulla Home, 1 GiB nei giri), gesti e ordine sono quelli di R6. Qui «migliore», «peggiore» o
  «non distinguibili» vale per il tablet e chiude la domanda sulla fluidità; un difetto nei video rimanda indietro la correzione.
  Impronte: copione `86f14c9a…`, runner `d87b8a01…`, test `6e81c7c8…`, durata `0d4a28dd…`; 48 prove su 48 riferite dall'operatore.
  VIA dell'engine alle 20:39, fermo alle 20:39:30 **prima di aprire la debug**: subito dopo l'installazione di M la lettura dei quattro permessi
  non ha restituito righe. Nessun video, nessuna misura. Debug disinstallata, tablet libero alle 20:40:02 e ricontrollato dall'engine. Causa non
  accertata; ipotesi: Android non aveva ancora pubblicato i dati dell'app appena installata.
- **R10, seconda finestra (`r10b`):** stessi quattro file e stesse impronte, nuovo VIA dell'engine con ora 20:42, 85 minuti, tablet restituito entro
  le 22:07. Unica eccezione alla regola «nessun secondo tentativo», approvata da engine e coordinatore prima di qualunque dato: se la lettura
  dei permessi è **vuota** si ripete ogni 2 s per 20 s al massimo, sempre prima di aprire la debug e, nel confronto, prima della preparazione uguale
  per tutti i blocchi. Si prosegue solo con 4 negati su 4; un permesso concesso o un numero di righe diverso ferma la prova. Il blocco che ha
  aspettato e i secondi vanno nel rapporto. Criteri, soglie, gesti e ordine non cambiano.
- **Esito di `r10b`** ([verbale](docs/bench/misure-tab-s9-2026-12-19.md)), tablet libero alle 20:54:03: i due video di M (`add0a9ad0`) ci sono, il
  confronto no. **La nuvola non è più tagliata, ma la capsula resta vuota** in tutte e quattro le uscite: 66–75 ms senza niente, poi circa 300 coi soli
  tre puntini. M torna in lavorazione, come fissato prima dei dati. **Nessuna conclusione sulla fluidità:** taratura 6,125 e 7,250 s contro i 2–5 s
  ammessi, zero giri. Allargare la finestra cambierebbe il gesto (la griglia può fermarsi a metà), quindi non si fa.
- **Correzione della capsula vuota, 19/12 sera** (engine R38 invariato; l'engine ha letto il codice e concorda che il difetto era nostro):
  - Ogni icona arriva quando il vetro ha coperto **il suo** posto, non più tutte dopo 400 ms (`GalleryChromeWidening`). Con tre icone, sulla VM, la spunta
    comincia dopo ~150 ms e la nuvola dopo ~320. «Fine» e i tre puntini si danno il cambio a 45 ms invece che a 90.
  - I tempi vengono dalla posizione dell'icona; `GalleryChromeWideningTest` li confronta col bordo vero dell'engine, fotogramma per fotogramma, da 2 a 5
    icone, col testo al 200%, da destra a sinistra e con le animazioni a 0,5× e 2×. La tabella si toglie quando l'engine darà il bordo (MG-31, MG-33).
  - Chiuso anche un difetto vecchio: scrivendo da destra a sinistra i tasti della capsula non saltano dalla parte opposta (`AnimatedContent` ignora
    la direzione di scrittura).
  - Il primo riesame indipendente (`f7f68283d`) ha trovato un P2: con un buco di 60–90 ms subito dopo «Fine» le icone si vedevano tagliate, perché il
    vetro perde quel tempo e il loro orologio no. Ora le icone contano i fotogrammi come l'engine, con lo stesso tetto sui primi passi, e ogni «Fine»
    ha un orologio nuovo: chiusi anche i tagli coi tocchi rapidi («Seleziona» e «Fine» entro 0,1 s, «Fine»–«Seleziona»–«Fine» entro 1 s).
  - Il secondo riesame (`abef95dbf`, circa 950 scenari: 24–144 Hz, 2–5 icone, due versi, quattro densità, testo 0,85–2×, buchi doppi, pausa, rotazione)
    non ha trovato P1 né P2 nuovi. Chiuso il caso che restava, tre tocchi con gli ultimi due a un fotogramma, e aggiunte le prove che mancavano: un tasto
    che arriva durante la riapertura, e le icone vere con le animazioni da 0,25× a 5×.
  - **P2 noto, c'era già prima di questo lavoro, non corretto:** se arriva la nuvola mentre c'è un'attività in corso, l'icona dell'attività salta a sinistra
    prima del vetro e sparisce per circa 0,2 s. «Fine» non c'entra. Da risolvere dopo la misura, o col bordo dell'engine (MG-31).
  - `GalleryChromeWideningTest` legge ora anche l'opacità delle icone vere contro il bordo vero, coi buchi di 34, 60 e 90 ms e coi tocchi rapidi.
  - **P3 noti, non corretti:** i recenti dentro la capsula (solo telefoni stretti) compaiono 80–160 ms dopo il vetro, come prima; se un'attività o la
    nuvola finisce mentre la capsula si riapre, l'icona più a sinistra può tardare fino a 176 ms; dopo un «Seleziona» e «Fine» entro 0,1 s le icone
    spariscono e tornano col vetro in circa 0,4 s; con due sole icone e il testo a 1,3–1,5× la spunta arriva ~150 ms dopo il vetro; un buco di 90 ms
    proprio al settimo fotogramma fa tardare la nuvola di ~115 ms. Questi ritardano, non tagliano. Tagliano ancora, per 2–4 fotogrammi e fino a 5 dp,
    un'attività che comincia durante la riapertura con un buco di 90 ms subito dopo, e la durata delle animazioni cambiata a metà viaggio.
  - **Criteri dei prossimi video, fissati prima di registrarli** (icona visibile = 10% del contrasto finale, letture incerte di due fotogrammi):
    capsula del tutto vuota per non più di due fotogrammi di fila; spunta e nuvola mai prima che il vetro ne copra il posto e non oltre 100 ms dopo;
    nuvola mai tagliata; collo e stacco continui come oggi.
- **R11, kit dei soli video della M nuova (`9ac8cc18d`), 19/12 tarda sera, per il Tab S9:** niente confronto, finestra proposta di 35 minuti, 8 dei quali di
  ripristino. Non parte senza l'impronta approvata dell'APK. Regole aggiunte **prima di registrare**:
  - un'icona si giudica da sola dal 25% del contrasto finale in su; fra il 10% e il 25% il fotogramma si guarda a occhio, e un taglio visibile conta;
  - un «mancato» fa fallire il video; «al limite» sullo stesso criterio in almeno 3 uscite su 4 vale come «mancato», meno spesso passa ma va scritto;
  - nuvola tagliata: meno di 5 px dal bordo, terzo sinistro sotto il 60% del resto, o larghezza fuori da 46–57 px;
  - collo: un solo distacco, nessun riattacco, al massimo 45 righe di pixel perse fra due fotogrammi.
  Con questi criteri i video di `r10b` falliscono, come devono: capsula vuota per 5 fotogrammi, spunta in ritardo di 266–275 ms, nuvola di 124–142.
  Impronte: copione `7b1f9188…`, runner `92eba717…`, analisi `026df527…`, prove `c1255a41…`, durata `4ecd6de5…`;
  58 prove su 58 riferite dall'operatore. I fotogrammi da guardare li vedono l'operatore e il thread dell'engine, senza scambiarsi il parere, compresi i tre
  prima che l'analisi riconosca la nuvola (un taglio oltre i tre quarti potrebbe non riconoscerlo).
- **Verifica completa di `9ac8cc18d`:** PASS, exit 0, 2186 s (`mcg-vetro-full-24`: `galleryTest`, debug, release, manifest, lint), 0 prove fallite.
  APK debug di 364.150.605 byte, come le M precedenti: si riconosce solo dall'impronta `c23c51db…`. Branch pubblicato.
- **Trasferimento della M nuova, 19/12 sera:** bozza di release con il solo APK, cancellata dopo la verifica sul PC (0 bozze, nessun tag). `M.json` approvato:
  151 byte, `19e27079…`. Finestra dei video il 20/12, insieme alle prove in mano della R39: l'ora la decide l'engine con Alessio. `chiusura` del kit si lancia
  solo con un server scrcpy nuovo, uno solo, e una lettura sotto 1 s; altrimenti non si ferma niente e si chiede all'engine.
- **Strumento dei gesti per il confronto** (`tools/bench/gesti/`, [README §12](docs/bench/README.md)), proposto dall'engine: un APK a parte che fa le strisciate dal
  tablet a tempi fissi, senza permessi e senza toccare l'app misurata. **Mai provato su un dispositivo.**
  - Il primo riesame ha trovato cinque P1 (fra cui: misura presa dallo schermo della trasmissione, zero fotogrammi scritti come giro perfetto, tocco su un'altra app
    con lo schermo diviso); il secondo nessun P1 e due P2 (fermo a torto già alla prima guardia, un solo dito lento che buttava tutto il blocco). Tutti corretti.
  - 73 prove sulle letture e 232 sui gesti, con un Android finto e il registro completo di comandi, strisciate e pause; 108 errori introdotti apposta, 108 presi.
  - APK di 20.883 byte, `0f8d1d96…`, stessa impronta a ogni costruzione, firma di debug come P e M. Tocca lo schermo fuori dal canale di T3, quindi serviva il
    sì esplicito di Alessio: **«Si» il 20/12** (riferito dall'engine), a quattro condizioni: solo se i video passano, dopo che l'engine l'ha letto tutto, solo
    sulla Gallery di prova, disinstallato alla fine. Fino al via a parte dell'engine non si installa e non si lancia, nemmeno `prova`.
- **Prossimo confronto di fluidità, solo se i video passano:** P resta `33a1c7e6c`, M è `9ac8cc18d`, con i criteri del 17/12 e la finestra di 2–5 s. Prima `prova` (nessun
  tocco), poi la taratura, da cui si fissa il minimo di fotogrammi uguale per tutti i blocchi, poi M1 P1 P2 M2 M3 P3. I numeri non si confrontano con quelli del
  17–18/12, presi con un altro modo di fare le strisciate.
- **R11, 20/12, 11:47–11:54: esito INCOMPLETO.** Registrato il video chiaro (due uscite), non lo scuro. Il runner si è fermato da solo dopo il primo video: su Windows
  `adb shell` chiude le righe con `\r\n` e il controllo del file di servizio rifiutava l'impronta per il `\r` in coda. Difetto del kit, non dell'app. Tablet ripristinato;
  il file di servizio rimasto l'ha tolto l'engine, con una copia sul PC.
  - **Chiaro, due uscite: tutti i criteri rispettati, nessun «al limite».** Da quando «Fine» comincia a svanire: «⋯» a 8–9 ms (`r10b` 83), spunta a 142 (375–383), nuvola a
    308–309 (375–383), tasto staccato a 758–767 (uguale). Capsula mai vuota; spunta 33–42 ms e nuvola 34–50 ms dopo il vetro; nuvola larga 50 px e mai a meno di 13 px dal
    bordo; un solo stacco, al massimo 22 righe perse. Fuori dai criteri: per 1–2 fotogrammi «Fine» che svanisce e «⋯» sono sovrapposti.
  - **Sei fotogrammi a occhio, pareri separati di operatore ed engine:** nel fotogramma com'è nessuno dei due vede un taglio. Col contrasto aumentato l'engine vede mancare il
    lobo sinistro in tre (contrasto 0,9–1,1%), l'operatore ha un dubbio solo su uno. È la traccia all'1% che le icone tengono apposta per TalkBack prima che arrivi il vetro
    (`PresentAlpha`, `GalleryChromeWidening.kt`): molto sotto il 10% che definisce un'icona visibile, quindi **non conta come taglio**.
- **R12, regole fissate il 20/12 prima di registrare:** R11 con una sola riga cambiata nel runner (`\r\n` → `\n` nelle uscite di testo di ADB) e le prove rifatte con una shell che
  risponde come quella vera. Si rifanno **tutti e due** i video: contano le quattro uscite di R12, con gli stessi criteri. Il chiaro di R11 resta nel rapporto comunque vada, ma non
  compensa un «mancato» di R12. Un taglio visibile nei fotogrammi di R11 riporta la correzione in lavorazione senza registrare R12. Non si mettono insieme uscite di giri diversi.
  Precisazione scritta dopo aver visto R11 e prima di registrare R12: anche sotto il 10% un pezzo mancante conta, se uno dei due lo vede nel fotogramma com'è; se si vede solo col
  contrasto aumentato si scrive nel rapporto e non boccia.
  - **Kit approvato il 20/12**, codice `ENGINE-2012-R12-VIDEO`, 35 minuti: copione `3ae24763…`, runner `d9fa6bc4…`, prove `21fd84b6…`; analisi, durata, `M.json` e APK identici a R11.
    63 prove su 63 riferite dall'operatore, con comandi e uscite riletti qui; il runner di R11 fallisce la prova nuova con l'errore del mattino. Parte solo col via scritto dell'engine.
  - Regola per l'operatore: 10 s di attesa fra la fine di ogni video e il controllo del file di servizio. La cancellazione di quel file dal runner non è mai girata intera sul
    tablet: se un controllo non torna si ferma, e l'esito resta INCOMPLETO.
- **R12, 20/12, 13:25–13:35: M `9ac8cc18d` PASSA** ([verbale](docs/bench/misure-tab-s9-2026-12-20.md)). Quattro uscite su quattro con tutti i criteri rispettati, nessuno «al
  limite»; runner mai fermato, tablet ripristinato. Tredici fotogrammi guardati da operatore ed engine senza conoscersi il parere: nel fotogramma com'è nessun pezzo mancante.
  Dopo «Fine», i tre puntini arrivano in 9–17 ms (prima 83–100), la spunta in 134–150 e la nuvola in 300–316 (prima 375–400).
- **R13, confronto di fluidità P/M, preparato il 20/12 prima dei dati** ([copione](docs/bench/copione-confronto-r13.md)): un cancello di circa 15 minuti con la sola M (`prova`, poi taratura), da
  cui il minimo di fotogrammi esce con una formula fissa, poi M1 P1 · P2 M2 · M3 P3 con 90 s di riposo prima di ogni blocco. L'esito lo calcola `tools/bench/gesti/confronto.py`, che ritrova
  gli esiti già pubblicati del 17/12 (M peggiore, +5,59) e del 18/12 (non misurabile).
  - **L'engine ha letto tutto lo strumento (20/12): disegno sì, APK `0f8d1d96…` no.** Sul Tab S9 si sarebbe fermato alla prima guardia: in `dumpsys input` Samsung aggiunge
    `samsungFlags`, `pTouchableRegion` e `1HXY`. Corretto con le righe vere fra le prove (81 + 232, la prima rossa sul codice di prima); `pTouchableRegion` passa solo vuota.
    L'engine ha poi letto col codice corretto tutte le forme vere del tablet: nessun'altra da cambiare. APK nuovo `56a20df1…`, 20.883 byte, uguale in due costruzioni.
  - **Copione riscritto, ancora senza dati:** due finestre separate (cancello, poi i sei blocchi), `install -r` prima di ogni blocco, istantanee solo con agent-device e zero
    server di trasmissione, PC libero di lavorare, nessun gesto da `adb` se cade il cavo. Approvato dall'engine, che chiede ad Alessio «Non disturbare» per il cancello.
  - **Cancello del 20/12, 14:40–14:42: fermo prima di `prova`, nessun dato.** M risultava `run-from-apk` e il copione chiede `verify`: errore del copione, che il 17 e il 18/12 otteneva
    `verify` con `cmd package compile`. Tablet ripristinato, strumento mai lanciato. [Correzione](docs/bench/copione-confronto-r13-correzione.md), d'accordo con l'engine: niente comando, lo
    stato `run-from-apk` dev'essere uguale in tutti i blocchi, letto prima e dopo; un solo cancello nuovo. Servono kit nuovi e un via nuovo.
  - **[Seconda correzione](docs/bench/copione-confronto-r13-correzione-2.md), ancora senza dati,** dalla tabella che confronta ogni valore preteso con una lettura vera: taratura da 120
    fotogrammi invece di 200 (una serie vera di M ne aveva 199), prova di `install -r` e di P in coda al cancello, fino a 90 minuti per i sei blocchi se Alessio dice di sì.
  - **Cancello nuovo, 20/12, 15:57–16:02: PASSATO**, `minimo` 140 ([verbale](docs/bench/r13-cancello-2026-12-20.md)). Dice solo che lo strumento funziona sul tablet vero. Mancano i sei
    blocchi: via a parte dell'engine, dopo le 17:00 o un altro giorno.
  - **Sei blocchi, 20/12, 17:10–17:45: M migliore di P con le regole fissate, −14,49 punti, tre coppie concordi** ([rapporto](docs/bench/misure-tab-s9-2026-12-20-r13.md)). M resta la forma
    della Libreria. **Non dimostra che scorra più liscia:** i fotogrammi in ritardo sono alla pari (circa 115 contro 117 in andata, 112 contro 108 al rientro). M ne disegna di più, almeno in
    parte perché il tasto si stacca a griglia ferma, dentro i 3 s di coda contati. Portarla su altre schermate lo decide Alessio.
- **Difetto trovato durante il cancello, da correggere sul ramo R39:** chiuso l'avviso «Nuova versione», la Libreria tiene circa 340 px vuoti in fondo fino al riavvio
  (`MainScaffold.kt`, `onSizeChanged` sul modificatore di un `AnimatedVisibility`, che a uscita finita non c'è più e non dice mai zero).

### 2026-12-20 — R39 pubblicata: piano di adozione (solo lettura, niente ancora cambiato)

Tag `v4.0.0-r39`, commit `d5aacc8df8acfa4e3b3a0679392ced97e6c1f5e4`. Si adotta **su un ramo a parte, dopo l'esito dei video di `9ac8cc18d`**: fino ad allora
submodule, M, APK e kit restano fermi. Letti changelog e sorgenti al tag; nessuna build fatta.

1. **Submodule ed `engine.properties`** (`engine.commit`) insieme, poi compilazione e prove. `ChatDelta`, l'unica rottura nel sorgente, qui non si usa.
2. **Modifica con Aria, prima di tutto il resto: si rischia di pagare due volte.** Con la R39 PampAI può rispondere `timeout` con motivo `delivery_timeout`: la foto è
   già pagata e può ancora arrivare. Oggi il `finally` di `produceEdit` (`AppViewerAiEdit.kt:480-490`) annulla e rilascia sempre, quindi la butterebbe.
   - In quel caso si tiene l'`opId`, si rilegge `imageEditStatus` e non si propone un nuovo invio (`AiAssistImageEdit.actionFor` dà `null`); si rilascia solo dopo
     la copia, o quando la persona scarta il risultato a lavoro finito.
   - «Nascondi», blocco e chiusura di sessione continuano ad annullare e rilasciare subito: la riservatezza viene prima della foto pagata.
   - Conferma del costo: `confirmUri` e `openImageEditConfirmation`, una volta sola, dal thread principale e con l'Activity davanti; se dà `false` resta la notifica.
   - La maschera è già a posto: PNG in scala di grigi senza alfa, soglia 128 (`FluidSelectionMask.encodePng`).
   - **PampAI, MyCloud e Fluid Keyboard si aggiornano insieme:** un client R38 non conosce `delivery_timeout` e propone ancora «Riprova».
3. **MG-25**, i tre `TODO(R39, MG-25)` in `GalleryAskAria.kt`: `beforeSend` in `ask` e in `start`, e `AiAssistError.Withdrawn` trattato come pagina revocata. Chiude la prima parte di L618.
4. **MG-26**, `beforeOpen` in `copyAriaResult`: si toglie il `ContextWrapper` provvisorio; i ricontrolli dopo la copia restano. Chiude L618.
5. **MG-20**, `MediaGridFastScrollTarget` diventa un `ImmediateFluidFastScrollTarget` (`scrollKey`, `requestScrollToIndex`): il salto segue il dito nello stesso fotogramma.
   Vanno tenuti `userScrolled` e `fastScrollRequests`.
6. **MG-22**, `copyMetadata` in `FluidImageExport.export`: scelta esplicita a ogni esportazione. `FluidImageEditorState.export` non ha ancora il parametro.
   **MG-21, MG-23, MG-24:** nessun uso diretto trovato finora; si ricontrolla sul ramo, a partire dal menu del visore.
7. **Da guardare, perché cambia l'aspetto:** menu, fogli e avvisi più smerigliati, fogli quasi pieni sopra una pagina intera, colore del testo preso da ciò che sta sotto,
   icona predefinita negli avvisi, «In corso» letto da TalkBack, rotelle nel foglio di data e ora, vetro e titoli fermi ai ritorni e ai cambi di scheda.
8. **Chiusura:** prove nuove su consegna in ritardo, conferma, revoca prima dell'invio e prima della copia; riesame indipendente; verifica completa; di nuovo il video della
   Libreria, perché l'orologio delle icone ricalca quello dell'engine; infine la misura in `benchmarkRelease` (A contro la build corrente).

Fuori dalla R39: MG-28…MG-33 e la provvisoria MG-34 sono chieste per la R40, senza data. Un difetto dell'engine si manda al suo thread con sigla, passi e prova rossa.
