# Stato Migrazione — MyCloud Gallery → Fluid Engine 4.0 (R35)

**Ultimo aggiornamento:** 2026-12-08
**Ramo:** `t3/fluid-engine-r35-migration`
**Submodule `engine/`:** aggiornato al commit R35 `5616b73c29e1872aaee6a30436ce9ab4d1bf52db` (`origin/t3/liquid-glass-engine`).
**`gradlew`:** verificato e normalizzato LF (`chmod +x`); `.gitattributes` contiene già `gradlew text eol=lf`.
**`engine.properties`:** allineato a `4.0.0-dev` (`engine.commit=5616b73c29e1872aaee6a30436ce9ab4d1bf52db`, `engine.updatedAt=2026-12-07`).

---

## Avanzamento Fasi

| Fase | Titolo | Stato | Autore | Review indipendente | Note |
|---|---|---|---|---|---|
| **Audit** | Ispezione repo, update `engine/` R35, lettura `SKILL.md`/`CHANGELOG.md`, audit completo e stesura piano | **Completata** | Gemini 4 Neon (`xhigh`) + 4 audit paralleli | — | Piano approvato da Alessio (`D-R35-1`..`D-R35-7`) |
| **Fase 0** | Fondamenta R35, checksum, `Phase6ArchitectureTest`, manifest policy, fix critici R35, build verde | **Completata** | Gemini 4 Neon (`xhigh`) | Codex GPT-6.2 Sol (`xhigh`) — **Approvato** | `galleryTest` integrale (48 moduli) + `assembleRelease` + `verifyReleaseManifest` verdi; `WEBVIEW=0`, `SECRET_HITS=0` |
| **Fase 1** | `core-designsystem` & Salto Estetico R35 (Popover MORPH, `FluidIcons`, `ButtonGroup`, `GlassTabs`, `FluidAlert`, `NotificationHost`, `FastScroller`) | **Completata** | Gemini 4 Neon (`xhigh`) | Claude Opus 5.5 (`xhigh`) — **Approvato** | Tutti i 7 pilastri + tutti i fix di review (ALTO/MEDIO/BASSO) verificati verdi; `MG-04` accodato in R36 |
| **Fase 2** | Feature R35 (`toolbar {}`, `Checkbox`, `Select`, `DropletAction`, `GlassBadge`, `Sweep`, `FluidTransfersPage` UI, `FluidStories`, `FluidWidgetShowcase`, `FluidGlassSheet`, `FluidBeforeAfter`) | **Completata** | Gemini 4 Neon (`xhigh`) | Codex GPT-6.2 Sol (`xhigh`) — **Approvato** | Zero nuovi moduli; tutti i 5 blocchi + 15 rilievi di review chiusi; `assembleRelease` + `verifyReleaseManifest` verdi, `WEBVIEW=0`, `SECRET_HITS=0`; `MG-05`/`MG-06` accodate in R36 |
| **Fase 3** | Sicurezza `engine-share-in` (fix SEC-33 Confused Deputy + `copiesToReview`) & `engine-media` (`F8.147` + Picker + `FluidMediaSourceProvider` F12) | **In corso** | Gemini 4 Neon (`xhigh`) | In attesa | **Fix sicurezza critico** su `ShareReceiverActivity` + deroga mirata D32 (`D-R35-3`) |
| **Fase 4** | `engine-editor` (`cropOnly` + ricetta su `VersionKind.EDITED`), `engine-ink` (Markup + EXIF) e `engine-viewer-graphics` (RAW/TIFF/PSD/SVG) | Da iniziare | — | — | Chiude anche bug `VE-4` (rotazione HEIC/RAW) |
| **Fase 5** | OCR locale `engine-viewer-ocr` (`ita+eng`) & ponte PampAI / Aria (`engine-ai-bridge` + `engine-search` + «Chiedi ad Aria» anche su foto) | Da iniziare | — | — | **`MG-01` registrato in R36** da `Fluid engine v4` (`Answering + ScopeFile`) |
| **Fase 6** | Ecosistema: Account Pampa (`F10.8`, 3 alias icona invariati), Live Updates (`engine-notify`), `engine-feedback`, estetica blocco `FluidLockedContent` | Da iniziare | — | — | — |
| **Fase 7** | Verifica finale completa, collaudo Tab S9 (`R52X50DKRBW`) via PC locale (GPT-6.2 Sol `xhigh`), video README, chiusura | Da iniziare | — | — | Richiede prenotazione Tab S9 su thread `Fluid engine v4` |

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

### 2026-12-08 — Fase 3 (In corso)
- Avviata Fase 3: Sicurezza `:engine-share-in` (SEC-33 Confused Deputy) & Ecosistema `:engine-media` (`F8.147`, `PickerScreen`, `FluidMediaSourceProvider` F12).
