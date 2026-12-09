# Piano Maestro Unificato — Feeling «Google Foto», Prestazioni Low-End, Multi-Device, Aria, App Terze & Fluid Engine v4

Sintesi definitiva degli **11 audit paralleli in sola lettura** (6× Claude Opus 5.5 `high`, 2× Claude Opus 5.5 `xhigh`, 2× GPT-6.2 Astra `high`, 1× Gemini 4 Neon `high`) + **coordinamento diretto con [PampAI · Aria al centro col nuovo engine](t3-thread://v2/0c1f503b-15df-4bc4-b7b1-2a6da10718fe/mcp:b2baa476-2290-4273-bd30-ff7656eab772)**.

Ogni intervento è mirato a **problemi grandi, tangibili nell'uso quotidiano** e all'**integrazione organica di Fluid Engine 4.0 R35** — zero micro-patch cosmetiche.

---

## Cantiere 1 — Nuove foto istantanee & Pull-to-Refresh reale (Audit 7 · Astra)
- **Cause radice:**
  - `GridPullRefresh.kt:99` (soglia 76 dp) ascolta **solo lo swipe verso l'alto oltre il fondo** — il normale tiro verso il basso è ignorato! Su libreria vuota, Album e Ricerca non è neppure montato.
  - `LibraryRefresh.kt:34` scarta la richiesta se `Scanning` è in corso, accoda con `KEEP` la catena lenta `NasScan → Index → Personal`, e lo spinner si spegne dopo 2,5 s senza esito reale.
  - `AndroidMediaStoreSource.kt:265,623` butta via URI/ID dal `ContentObserver` e aspetta **1.500 ms** + **250 ms** in `GalleryGraph.kt:539` (**≥ 1,75 s** prima ancora di I/O e render); durante scan massivi la nuova foto resta bloccata dietro lotti da 500; senza `ACCESS_MEDIA_LOCATION` resta trattenuta (`DefaultPhoneLibrarySync.kt:1002`).
- **Piano:**
  - Fast-path MediaStore leading-edge (`rowsById` sull'URI/ID del callback → primo evento immediato < 250 ms, coalesce solo sulle raffiche, priorità tra micro-lotti); visibilità immediata anche senza `ACCESS_MEDIA_LOCATION`.
  - Pull-to-refresh funzionante **sia tirando giù al bordo superiore sia al fondo**, anche a griglia vuota e nella scheda Album, eseguendo subito delta MediaStore (con rilettura garantita) + **sync Head-First delle teste NAS** (`< 3 s`) con stato reale esplicito.

---

## Cantiere 2 — Multi-Device rock-solid & Zero Doppioni (Audit 8 · Neon)
- **6 cause strutturali scoperte:**
  1. `fingerprintAdopted = true` (`CatalogNasPorts.kt:225`, `MediaCatalog.kt:2184,2388`) disabilita per sempre linking e `PROBABLE_DUPLICATE` tra telefono e NAS.
  2. `PROBABLE_DUPLICATE` bloccato a vita su **tutte le foto ≤ 64 MiB** perché `MediaDaos.kt:305` / `PhoneSyncConfig.kt:48` calcola `FULL_HASH` telefono solo per file `> 64 MiB`!
  3. `Versioni/` non è esclusa da `DefaultNasScanner` (`Exclusions.kt:73`) e `parentVersionId`/`versionKind` sono scartati in replica (`CatalogNasPorts.kt:210`): ogni foto modificata da Device A compare **doppia** su Device B.
  4. `attachInTransaction` (`MediaCatalog.kt:841`) ruba la `media_location` NAS senza `merge`, lasciando `Media` orfani e facendo divergere i `MediaId` tra device — rompendo preferiti, album e persino `HIDDEN` (per `.singleOrNull()` in `PersonalProjection.kt:224`).
  5. Ordine invertito in `NasWork.kt:142` (SMB scan lento prima di `IndexSync`), **zero lapidi `MetaChange.Remove`** sulle eliminazioni, `TooSoon` (5 min) scartato senza retry (`NasGraph.kt:860`, `NasOrganizer.kt:588`), e chiusura app entro 30 s perde il sync personale (`NasOrganizer.kt:619`).
  6. Duplicati NAS↔NAS esclusi da `groupProbableDuplicates` (`MediaCatalog.kt:2229`) e relegati alla manutenzione notturna.
- **Piano:**
  - `attachInTransaction` esegue sempre `mergeInTransaction` atomico + convergenza canonica `MediaId` (con `media_alias`).
  - Collasso visivo immediato per `(size, quickHash)` anche su `fingerprintAdopted = true` e NAS↔NAS + micro-worker `FULL_HASH` immediato su entrambi i lati (senza soglia 64 MiB!).
  - Esclusione `Versioni/` come media top-level nello scanner + replica multi-versione (`parentVersionId`/`versionKind`) + anteprima versioni nel viewer.
  - Catena **Head-First** (`IndexSync + PersonalSync` in 1–3 s, `NasScan` dopo in bassa priorità), lapidi reali `MetaChange.Remove`, retry schedulato su `TooSoon`, `PersonalSyncWorker` sempre accodato, `PersonalProjection` fail-closed su `HIDDEN`, pre-deduplica upload cross-device, sync `metadata_correction` / `edit_recipe`, hardening `ClockJumpGuard`.

---

## Cantiere 3 — Backup sempre affidabile su fascia bassa e video grandi (Audit 1 · Claude)
- **4 bug critici + 6 alti:**
  - **C1 (Android 10–13):** senza UIDT gira 1 fetta foto poi `jobFinished(true)` → backoff esponenziale fino a 5 ore, video saltati, `AWAIT_NETWORK` spento, ucciso dagli OEM → **fix:** `CoroutineWorker` con foreground `dataSync` su API < 34 (e video > 1 GB) + fix ciclo foto/video e `AWAIT_NETWORK`.
  - **C2 (Video grandi in loop):** rilettura SHA-256 `readAll` non riprendibile uccisa al limite 10 min di WorkManager → **fix:** SHA-256 riprendibile con stato salvato in `backup_item` ogni 64 MiB + promozione `setForeground(dataSync)` per video grandi.
  - **C3 (Esplosione O(N)):** `plan()` accoda fino a 10k righe aperte → 20k query/fetta e video tagliati fuori → **fix:** cap a ~150 aperti per tipo, `NOT EXISTS` in SQL, `itemsToResume` per tipo.
  - **C4 (OOM crash loop su 3–4 GB):** `keepInMemory` fino a 64 MiB (anche video!) mai svuotato a fine giro (~192 MiB bloccati) → **fix:** `inMemoryMaxBytes` dinamico da RAM (0 su low-RAM, mai video), clear in `finally`/`onTrimMemory`, scrittura con offset senza `copyOfRange`, catch OOM con fallback streaming.
  - **Alti (A1–A6, M1–M3):** retry transitori di rete nello stesso giro senza errore rosso persistente; `awaitNasReady` in `QuickPhotoWorker`; follow-up 15–60 min se NAS non risponde; «Fai ora» schedula subito con fallback expedited; `ExistingPeriodicWorkPolicy.UPDATE`; ricalcolo stato solo con osservatori attivi; durata tappa `< 9 min`; WAL esplicito su `GalleryDatabase`; I/O su `Dispatchers.IO`; opzione/regola risparmio energetico quando in carica su Wi-Fi di casa.

---

## Cantiere 4 — «Libera spazio» istantaneo + Riduzione radicale conferme (Audit 2 & 5 · Claude)
- **Pulizia memoria istantanea:**
  - Piano in **millisecondi** da query SQL/tabella candidati in Room (via N+1, con ora NAS approssimata così non è mai vuoto all'apertura).
  - Verifica leggera **in blocco per cartella (`QUERY_DIRECTORY`)** confrontando i `NasStamp` già salvati al backup + rilettura completa **solo** per copie mai verificate, timbro cambiato, oltre soglia freschezza (es. 90 gg) e campione casuale anti-corruzione (es. 1% / min 3 file) — **secondi invece di ore/giorni**, zero scadenza distruttiva a 6 ore, guardiano eseguito in coda al backup, verifica non-verificate prioritaria sotto carica/Wi-Fi.
  - «Solo dal telefono» sul singolo media già al sicuro: diretto al dialogo senza passare per la pagina «Libera spazio» (da 6 tocchi → 1 passo!).
- **Riduzione conferme e double-check:**
  - Via il blocco silenzioso dei **600 ms** dai fogli a un tocco (`ConfirmTaps`, `CleanupSheetUi`, `PurgeNowSheet`).
  - **Azioni reversibili immediate + snackbar «Annulla»** (riusando `actionLabel`/`onAction` già presenti in `GalleryViewerNotice` e `GalleryGridChrome`!): cestino, nascondi gruppo, elimina album personale, non mostrare album condiviso, separa copia simile, apri in Mappe, ruota foto, sposta/cestino NAS 30 gg, rimuovi modello/zona mappa, disattiva OCR, scarica zona Wi-Fi, backup «Fai ora» su dati mobili già consentiti.
  - Valutazione permesso opzionale **`MANAGE_MEDIA`** (D29) per eliminare anche i doppi prompt di Android in stile Google Foto.
  - Conferma singola pulita solo per azioni davvero irreversibili (elimina definitivamente «Ovunque», svuota cestino, reset famiglia, dispositivo perso).

---

## Cantiere 5 — Viewer fluido zero-spinner & Prestazioni Low-End (Audit 3 & 4 · Claude)
- **Viewer senza caricamenti visibili né OOM:**
  - **LRU a budget** su `ViewerState.images` (3–4 schermate, via mappa infinita) + nessuna ridecodifica se `sharp` già presente.
  - Ritardo **400–600 ms** su «Loading» e «VideoLoading» (per foto locali sparisce quasi del tutto: resta visibile subito la miniatura `peek`).
  - **NAS fluido:** mai doppio download originale (anteprima + nitida), niente download originali su pagine ±1, `DefaultLoadControl` Media3 (250–500 ms startup) + riuso handle SMB + cache `moov` e preload ±1, zoom su NAS aggiorna solo `facts`/tasselli senza rifare la pipeline.
  - Holder `PageImage` isolato per pagina (zero ricomposizioni globali a ogni 1% NAS!), priorità assoluta alla pagina corrente su `loadGate`, anteprima/nitida in parallelo, tasselli telephoto attivati solo allo zoom, bind menu ⋮ rinviato di 250 ms, ticker video 250 ms isolato nella sola barra video.
- **Fascia bassa (3–4 GB RAM, SoC entry, GPU low):**
  - Verifica modelli 270M/440M (157–370 MiB) con **timbro `stat` (size/mtime/ctime/inode)** + `posix_fadvise(DONTNEED)` invece di ri-hashare centinaia di MB a ogni apertura!
  - Fascia dispositivo da `totalMem` (≤ 4 GiB): niente 440M su GPU in foreground, controllo `busy` **per singolo media**, controllo `ActivityManager.MemoryInfo` tra lotti, mutex tra worker `cpuIntensive` (AI + Volti), rilascio sessione Tesseract sotto pressione.
  - Timeline fast-path «solo flag» (zero copia colonne / zero ricalcolo 4 layout durante il backup!), `SyncLimit` adattivo (sincrono solo livello visibile), via `YieldToApp` dal repository timeline, `GalleryGridCellNode` invalida draw cache solo su cambi reali, bucket miniatura 240 px + `RGB_565` opaco su low-RAM, deferimento grafi non essenziali dopo il primo frame (`Application.onCreate` + `TesseractTextReader.configureLiveText` off-main-thread).

---

## Cantiere 6 — Ricerca Cross-Device istantanea & Integrazione Profonda Aria / PampAI (Audit 6 & 9 + PampAI + Fase 5B R35)
- **Ricerca cross-device stile Google Foto:**
  - `LiveResults` si aggiorna in tempo reale quando arrivano foto/OCR/vettori dal NAS (senza ridigitare).
  - Ricerca progressiva: date, tipi («Video di agosto»), luoghi e FTS rispondono **subito** senza bloccarsi nella riconciliazione OCR di `SearchGraph.ready()`; i vettori semantici si aggiungono appena pronti.
  - Fix cross-versione `AiShareSync` per `OcrEngineCode = 2` (Tesseract 5): distingue motore sconosciuto da dati corrotti così i device aggiornati recuperano gli OCR v2.
  - Cache LRU (16) su `LazyQueryEmbedding`, `ensureActive()` nei cicli di `LocalSearchEngine`/`CellMap`, sospensione delle 16 ricerche di `SearchExamples` appena l'utente digita, invalidazione dizionario `LazyPlaces` all'apertura geocoder.
  - Preferiti ottimistici condivisi griglia/viewer; fix `ArchivePeople` e `CatalogAlbums` sul main thread (`flowOn(Default)` + `mapLatest`), `collectLatest` su `MapController`, pre-filtro `hiddenAmong` unico in `Memories`, fix `AddToAlbumController` doppi album / leak / selezione persa.
- **Ecosistema Aria / PampAI (confermato con `[PampAI · Aria al centro col nuovo engine]` — funziona GIÀ su R35!):**
  - `GalleryAiToolHostProvider` (`${applicationId}.ai.tools`) con **4 tool di sola lettura** + `partsAuthority()` (FileProvider temporaneo read-only, AppLock `locked = true`, `HiddenMask` fail-closed):
    1. `cerca_in_pampa` (ricerca unificata + deep link protetto `mycloudgallery://media/<id>`)
    2. `vettori_del_testo` (`EmbeddingGemma2` 768-dim)
    3. **`dettagli_media`** (OCR completo + data/luogo/persone/metadati puliti)
    4. **`guarda_foto`** (`ContentPart.Image` JPEG ≤ 1280–1600 px per 1–3 `mediaId`, così Aria *vede* davvero scontrini, garanzie e foto con visione multimodale!)
  - **«Chiedi ad Aria» integrato nativamente con `engine-ai-ui` (`FluidAskAria`, `FluidAskAriaHome`, `FluidAriaMark`)**:
    - Nella **Ricerca**: protocollo 3 (`tools = "caller_only"`, `untrusted = true`) + `AiAssistPage` con i top 3–5 risultati + Aria chiama autonomamente `guarda_foto` quando serve guardare le foto!
    - Nel **Viewer**: pronto con `AiAssistFile` (si abilita appena `[Fluid engine v4]` aggiunge `ScopeFile` in R36, già in coda come `MG-01`).
  - *(Proposta roadmap congiunta opzionale)*: **Modifica foto con AI (`assist_image_edit` / `ScopeImageEdit`)** delegata a PampAI, da concordare con `[Fluid engine v4]` + `[PampAI]`.

---

## Cantiere 7 — Foto & Ricerca dentro App Terze (WhatsApp, Telegram, Instagram, Browser) (Audit 10 · Claude xhigh)
*(Zero modifiche al manifest — 100% compatibile coi gate di sicurezza!)*
1. **Selettore `PickerActivity` potenziato (`GET_CONTENT`/`PICK`):** aggiungere barra di ricerca `SearchEngine` + chip interpretati + schede **Recenti · Album · Preferiti · Video · Solo sul NAS** riusando un nucleo unico `IntegrationQuery` (stesso filtro `HiddenMask` fail-closed di `FluidMediaSourceProvider`).
2. **`MediaDocumentsProvider` (SAF) con miniature, ricerca e tutta la Libreria:** attivare `openDocumentThumbnail` (JPEG senza EXIF dalla cache locale, zero download originali), `querySearchDocuments` collegato a `SearchEngine` (`Root.FLAG_SUPPORTS_SEARCH`), e cartelle **Anno › Mese, Album, Preferiti, Video, Solo sul NAS** (superando il tetto di 500 elementi).
3. **Flussi istantanei per le gallerie chiuse (WhatsApp / Instagram / Telegram):**
   - **«Copia immagine» universale (`MediaClipboard`)**: generalizzare `CutoutClipboard` così funziona anche su **foto solo-NAS** e anche con «Rimuovi la posizione» acceso (per incollare subito in chat dalla tastiera!).
   - **«Cerca → 1 tocco → WhatsApp / Telegram / Instagram»**: chip di invio rapido sulle ultime app usate (`EXTRA_CHOSEN_COMPONENT`) + scorciatoia dinamica «Cerca foto».
   - **«Rendi disponibile sul telefono»** multi-selezione (`saveToPictures`, senza doppioni) per far apparire media solo-NAS nella galleria interna di Instagram/WhatsApp.
- *(Nota: `CloudMediaProvider` escluso perché bloccato da allowlist OEM/Google solo su Google Foto).*

---

## Cantiere 8 — Salto Grafico & Integrazione Organica Fluid Engine v4 (Audit 11 · Claude xhigh + Fase 6 R35)
1. **Unificazione totale a `FluidIcons`** (sostituire i 1.405 `Icons.Rounded.*` vecchi con `gen_fluid_icons.py --app` + `corrispondenza.csv` + regola in `NoHandWrittenStyleTest`).
2. **Pulizia del «cruscotto tecnico» dal contenuto:** nascondere i dischi di presenza `Both`/`Safe` (e `PhoneOnly`/`NasOnly` fuori selezione/filtro) sulle celle griglia; usare `FluidConnectionCapsule` nelle Raccolte (nascosta quando connesso); spostare Backup/Analisi in fondo al pannello Info (dopo Persone e Scatto); togliere `FluidHero` dall'IP in Impostazioni.
3. **Aperture fotografiche flagship:** copertina full-bleed + glass Play button in **Ricordo**; volto grande + azioni pulite nel menu ⋯ in **Persona**; testata fotografica + date + `FluidSkeletonTile` shimmer in **Album**; `FluidAvatarStack` sugli album condivisi e `FluidAvatar` unificato.
4. **Sezione Impostazioni › Aspetto (`fluidAppearanceSection`) + Fase 6 R35:** Tema, **Nero assoluto OLED**, accenti, aptica, **cursore del vetro** (utile anche su fascia bassa!), riordino sezioni Impostazioni (Backup → Foto → Aspetto → Privacy → Famiglia → NAS → Avanzate), Account Pampa (`F10.8`), `:engine-notify` Live Updates solo-numerici, `:engine-feedback`, `FluidLockedContent`.
5. **Componenti nativi Fluid Engine v4:** le 6 schermate Backup su `FluidScreen`, tab bar nativa `FluidFloatingTabBar(searchMode, inlineAccessory)` (previa verifica salita tastiera), `FluidScrubber(buffered)` sul video player, `FluidLiveTextControls` sulla foto, `FluidAskAria` (`engine-ai-ui`).
