# Revisione grafica della Libreria (G1): diagnosi, principi, tre direzioni

> Tappa G1 del filone grafico (`docs/decisioni.md`, "Revisione grafica della Libreria", 13/10). Non è la riscrittura
> finale: sono **tre prototipi veri**, selezionabili in debug, fotografati sull'emulatore e misurati, perché l'utente
> scelga guardandoli.
>
> - Prototipi: menu della vista della Libreria → "Prototipo grafico: attuale / A / B / C" (solo debug, accanto a
>   "Sintetica: 100.000"), oppure da `adb` scrivendo `A`, `B`, `C` o `attuale` in
>   `/sdcard/Android/data/dev.pampa.mycloudgallery.debug/files/g1-design` (il file deve esistere già: lo crea l'app al
>   primo avvio). Valgono sulla Libreria vera e su quella sintetica. **Il default resta la Libreria attuale**, e in
>   release i prototipi non sono raggiungibili (le manopole di debug sono nulle).
> - Screenshot: `docs/screenshots/G1/` (locali: sei campagne con il dump di accessibilità accanto a ogni scatto e
>   `contrasti.json`, più `sintetica/` sulla Libreria sintetica), selezione di 18 in `docs/screenshots/selezione/G1/`,
>   pagina di confronto `docs/screenshots/selezione/G1/confronto.html`.
> - Strumenti, nel repository in `docs/screenshots/G1/strumenti/` (gli scatti restano locali, vedi il `.gitignore` della
>   cartella): `genera-media.py` (il contenuto peggiore, solo per l'emulatore), `campagna.py` (gli scatti),
>   `misura-contrasto.py` (il contrasto vero sui pixel), `gfxinfo.py`.
> - Fluid Engine 2.13.0. Nessuna modifica all'engine: quello che servirebbe è nel §7, come proposta.
>
> **G2 (14/10): la direzione C è la Libreria.** I prototipi, la Libreria della Fase 3 e la voce "Prototipo grafico" non
> ci sono più; le indicazioni qui sopra su come provarli valgono per la storia di G1. Cosa è stato fatto, le misure finali,
> i badge di presenza, il piede del NAS e le nuove proposte per l'engine: §12. Pagina di confronto G1-C → G2:
> `docs/screenshots/selezione/G2/confronto.html`.

## 0. In breve

Le quattro osservazioni dell'utente hanno **una causa comune**: la Libreria ha preso la grammatica di una pagina di
impostazioni (una barra di vetro a tutta larghezza, il testo del tema sopra) e l'ha messa sopra **foto**, che non
seguono il tema e possono essere bianche, nere o sature. In più ha impilato quattro strati flottanti (barra,
intestazione agganciata in vetro, segmenti, pillola, più "Oggi" e lo scrubber) che si toccano.

Misurato sui pixel dell'emulatore, con contenuto peggiore generato apposta (§1.5): nella Libreria attuale **nessuna
scritta sopra il vetro arriva a 4,5:1 nel caso peggiore**. La data agganciata, i segmenti e le etichette della pillola
scendono sotto 1,35:1 (il glifo non si distingue dal fondo), il titolo "Libreria" a 3,7:1 in chiaro e 1,9:1 in scuro, le
icone viola sulle lenti a 1,4:1. Nelle tre direzioni **tutto** il testo misurato è sopra 4,5:1 e ogni icona sopra 3:1,
in chiaro e in scuro (§5).

Le tre direzioni hanno in comune la struttura che risolve i problemi 1 e 2:

- **in alto una sola riga di chrome**: la data della sezione in vista *è* l'intestazione agganciata (niente seconda
  fascia di vetro), a destra "vai a oggi", "seleziona" e il menu della vista, che ora porta anche i **livelli**;
- **in basso solo la pillola**; in selezione la barra delle azioni prende **il suo posto**, alla stessa altezza, e la
  griglia non si sposta;
- **un fondale di vetro a schermo intero in meno** (lo scrubber è disegnato fuori dal fondale della pagina, la griglia
  non registra più il suo);
- nessun controllo tocca un altro e ogni bersaglio è di 48 dp (test dei bordi, §3).

E differiscono nel trattamento del vetro e del testo:

| | Idea | Contrasto peggiore misurato (chiaro / scuro) |
|---|---|---|
| **A, sopra le foto** | La chrome di un visore: sfumatura nera in alto e testo bianco, in chiaro e in scuro; capsula di vetro scuro; parete di foto squadrata | titolo 5,5 / 5,6 · comandi 12,1 / 12,1 · azioni 3,3 / 14,1 · pillola 12,2 / 4,7 |
| **B, barra solida** | Una barra opaca del colore della pagina, con "Libreria", il livello come etichetta e la data agganciata nella barra; la pillola posa su una fascia opaca. Il vetro resta solo alla pillola | titolo 16,5 / 17,2 · data 4,9 / 8,3 · comandi 15,9 / 12,7 · azioni 4,6 / 5,0 · pillola 12,3 / 11,2 |
| **C, vetro adattivo** | Due oggetti di vetro (la data, i comandi) su una sfumatura leggera del colore della pagina; pellicola e inchiostro **scelti dal contenuto che passa sotto**, con l'opacità minima che tiene 4,5:1 | titolo 5,6 / 5,9 · comandi 5,6 / 5,1 · azioni 10,5 / 14,3 · pillola 8,9 / 6,8 |

**Raccomandazione: A** come base, con due prestiti (§8). È la più vicina a Foto (che l'utente cita), quella con il
contrasto più stabile fra le due con il vetro (la chrome in alto non dipende dalla foto che passa), la più economica per
la GPU dopo B, e l'unica in cui la grafica "sa" di galleria e non di impostazioni. B è la scelta sicura se l'utente vuole il massimo della leggibilità e il minimo del vetro; C è la più
"Liquid Glass", ma il suo vetro cambia colore mentre si scorre ed è quella con più cose da tarare.

## 1. Diagnosi

### 1.1 I segmenti sopra la pillola sono di troppo

- **Dove**: `LibraryTab.kt` (`LibraryBottomChrome`, con `TodaySlot` sopra i segmenti) e `GalleryGridLevelBar` in
  `core-designsystem/.../grid/GalleryGridChrome.kt`; la pillola è in `app/.../main/MainScaffold.kt`.
- **Perché succede**: il §2.4 della Fase 3 voleva i segmenti come "alternativa al pinch" sempre a portata di pollice. Il
  risultato è una pila di tre oggetti flottanti in basso: "Oggi" (40 dp), i segmenti (56 dp), la pillola (60 dp), più
  gli spazi: circa 190 dp di chrome sopra le foto su 915, cioè un quinto dello schermo, quasi tutto vetro.
- **Il comando non è frequente**: si cambia livello di rado e il pinch lo fa meglio. Le gallerie di riferimento (§2) lo
  tengono in un menu o in un controllo compatto, non sopra la navigazione.

### 1.2 I pulsanti che si compenetrano

| Cosa | Dove | Perché |
|---|---|---|
| L'intestazione agganciata dentro la barra | `LibraryTab.kt`: `controlsBottom = barHeight - FluidScreenDefaults.GlassFadeTail` e `stickyTop = controlsBottom` | La barra finisce con una coda di vetro di 34 dp (`GlassFalloff.FadeDown`), e l'intestazione agganciata, che è un'altra fascia di vetro `GlassRole.Bar` (`MediaGrid.kt`, `StickyHeader`), parte **dentro** quella coda. Due vetri sovrapposti per 34 dp: si vede la riga doppia e, sotto la coda, il testo della lista "fantasma" (screenshot `selezione/3-P10/preferiti-selezione-chiaro-telefono.png`, "Roma" sotto la barra) |
| La maniglia dello scrubber sopra "Oggi" | `LibraryTab.kt`: `bottomPadding = pillInset + ChromeGap + bottomBarHeight + ChromeGap`, con `bottomBarHeight` misurato sui soli segmenti | "Oggi" sta sopra i segmenti ma fuori dalla misura: lo scrubber corre fino ai segmenti e passa sopra "Oggi" (già nei dubbi grafici di P11) |
| La barra delle azioni e la pillola | `MainScaffold.kt`: in selezione la pillola sfuma via (`AnimatedVisibility`) e `pillPadding` cambia; la barra delle azioni entra con un'altra dissolvenza in un altro punto (`LibraryBottomChrome`) | Per tutta la transizione ci sono due capsule di vetro una sopra l'altra; il margine in fondo cambia e **la griglia si sposta** entrando in selezione (dubbio grafico di P11). Nelle Raccolte (P10) la barra delle azioni sta sopra il posto della pillola |
| Le capsule di vetro della barra sopra la foto | `GalleryTopBar.kt`: tasti `glassControlSurface` da 44 dp dentro una barra di vetro | Vetro su vetro su foto: con la 2.13.0 il tasto campiona la barra, ma resta un terzo strato che si vede come un bottone incollato (P10, la "x" sopra una foto) |

### 1.3 Le scritte sotto il vetro si leggono a malapena

La causa è aritmetica. Il testo usa le coppie del tema (`onSurface`, `onSurfaceVariant`, `primary`), che sono garantite
**sulla superficie del tema**; sopra una foto la superficie è la pellicola del vetro composta con la foto, e la pellicola
è leggera apposta (il vetro deve trasmettere):

| Pezzo | Pellicola (engine 2.13.0) | Inchiostro | Caso peggiore, calcolato |
|---|---|---|---|
| Barra (`GalleryTopBar`) e data agganciata (`GalleryTimelineHeader(stuck = true)`) | `barTint()`: film chiaro al 44% (scuro: grigio `#4A4A4E` al 40%) | `onSurface`, luogo `onSurfaceVariant` | chiaro, sopra il nero: 3,4:1 il titolo, 1,9:1 il luogo; scuro, sopra il bianco: 1,6:1 |
| Segmenti (`GalleryGridLevelBar`) | `floatingTint()` al 52% (48%) | etichette `onSurface`, scelta in `primary` (lilla) | il lilla sulla lente chiara: sotto 1,5:1 già su fondo neutro |
| Pillola (engine) | `floatingTint()` | `onSurface` | scuro, sopra il bianco: circa 1,8:1 |
| "Oggi", icone della barra, azioni | `floatingTint()` / lente di controllo | `primary` | il viola su una lente che lascia passare una foto rossa o nera: 1,1–2,5:1 |

Tre aggravanti: il secondo rigo è **grigio** (`onSurfaceVariant`), cioè parte già più vicino al fondo; il viola
dell'accento è un colore medio, che sta male sia sul chiaro sia sullo scuro; la sfocatura di base è piccola (2,5 dp,
`regole.md`: "il vetro si tara con la lente, non con la sfocatura"), quindi sotto una barra il contenuto passa quasi
nitido, comprese le righe di testo di uno screenshot.

### 1.4 Il vetro "poco pensato"

- **Il vetro è stato usato come colore di pagina.** Barra, intestazione, segmenti, "Oggi", pillola, scrubber, avvisi:
  sette superfici di vetro sopra una griglia di foto, quando il vetro dovrebbe stare solo dove *galleggia* qualcosa.
- **Nessuno ha deciso chi garantisce il contrasto.** L'engine garantisce le coppie del tema sulla sua superficie; la
  galleria ha messo quelle coppie sopra le foto. L'unico punto che ci aveva pensato è `galleryTintOnPhoto` (il viewer).
- **Due fondali a schermo intero annidati**: `LibraryTab` registra la pagina (`glassBackdropSource(backdrop)`) e
  `MediaGrid` registra di nuovo la lista (`listBackdrop`) per l'intestazione agganciata e lo scrubber. Sull'S25 il collo di
  bottiglia del pinch e dello scorrimento è proprio il RenderThread, con 47 passate GPU e la memoria dei layer sotto
  pressione (`docs/bench/misure-s25-2026-10-13.md` §3.4–3.5).

### 1.5 Contrasto misurato: la Libreria attuale

Sull'emulatore `Medium_Phone` (dove il vetro sfoca davvero), con 186 immagini di prova di
`strumenti/genera-media.py`: giornate tutte bianche, tutte nere, screenshot di testo nero su bianco e bianco su nero,
colori saturi, righe sottili, misto; con data e luogo nell'EXIF. Per ogni direzione e tema: la Libreria a riposo, dodici
passi di scorrimento (sotto la chrome passano a turno tutte le giornate), lo scrubber, la selezione, il menu della vista.

Il metodo (`misura-contrasto.py`): il dump di uiautomator dice dove sta ogni testo; nei pixel i glifi sono quelli più
scuri (o chiari) del loro fondo locale; il fondo è l'anello di pixel fra 3 e 14 px dai glifi; il **caso peggiore** è il
5% dell'anello più vicino all'inchiostro, il minimo su tutti gli scatti. Per le icone si guarda il 64% centrale del
bersaglio (all'orlo la lente rifrange il contenuto di fuori, che non è inchiostro). "< 1,35" vuol dire che il glifo non
si distingue dal fondo nemmeno di 1,35:1.

| Pezzo (Libreria attuale) | Chiaro, peggiore | Scuro, peggiore | Soglia |
|---|---|---|---|
| Titolo "Libreria" nella barra | 3,67 | 1,89 | 4,5 |
| Data e luogo agganciati | < 1,35 ("Oslo" sopra il nero) | < 1,35 ("Firenze" sopra il bianco) | 4,5 |
| Segmenti Anni / Mesi / Giorni / Tutte | < 1,35 | < 1,35 | 4,5 |
| Etichette della pillola | < 1,35 ("Libreria" sopra il nero) | < 1,35 | 4,5 |
| "Oggi" | 3,80 | 2,30 | 4,5 |
| Icone della barra (seleziona, vista, chiudi) | 1,39 | < 1,35 | 3 |
| Barra delle azioni | 1,12 | < 1,35 | 3 |
| Menu della vista (pop-up dell'engine) | 5,22 | 3,15 | 4,5 |

Il menu e la pillola sono componenti dell'engine: il loro limite in scuro sopra le foto chiare è nel §7.

## 2. Riferimenti

A memoria, senza scaricare niente: dove non sono sicuro lo dico.

**Foto di iOS (17, 18, 26).**
- La griglia è una parete di foto **quadrate con fessure di un punto**, senza angoli; le proporzioni originali sono
  un'opzione di vista.
- In cima alla griglia c'è la **data della zona in vista** (e il luogo), in bianco e grassetto su una sfumatura scura
  sopra le foto, non una barra; a destra "Seleziona" e un menu in capsule sfocate. È lo stesso trattamento in chiaro e
  in scuro: la chrome sopra le foto è quella di un visore.
- Il **pinch** cambia la scala ancorato al dito. Il comando esplicito Anni/Mesi/Tutte in iOS 17–18 era un controllo
  in basso; l'utente ricorda che Foto lo ha tolto: su questo dettaglio non ho certezza, e non cambia la proposta (il
  comando esplicito sale in alto, il pinch resta il gesto).
- In selezione il titolo diventa "N selezionati", in basso una barra con condividi, cuore, elimina al posto della
  navigazione. Ordinamento e filtri stanno in un menu.
- iOS 26: la navigazione torna a schede in una capsula di vetro che **si riduce scorrendo** e torna risalendo.

**Samsung Gallery (One UI 6–9).** Navigazione in basso (Immagini, Album, Storie, Menu); il titolo grande che si
richiude scorrendo; ricerca e ⋮ in alto, dove stanno selezione, filtri e impostazioni; pinch per la densità; una
maniglia di scorrimento rapido con la data; in selezione la barra in basso diventa quella delle azioni e in alto c'è
"N selezionati" con "Tutti". Le intestazioni di data sono testo sulla pagina, non fasce di vetro.

**Liquid Glass (Apple, iOS 26) e la leggibilità.**
- **Due strati**: i controlli sono uno strato funzionale *sopra* il contenuto; il vetro non va nel contenuto e non si
  impila su altro vetro.
- **Tinta adattiva**: gli elementi piccoli (barre, pulsanti) passano da un aspetto chiaro a uno scuro secondo la
  luminosità di ciò che hanno sotto; quelli grandi si adattano meno. La variante "trasparente" chiede uno strato di
  attenuazione sotto, quando il contenuto è chiaro.
- **Scroll edge effect**: dove il contenuto passa sotto le barre, una sfumatura (morbida di serie, netta per le barre con
  testo fitto) lo attenua, e i controlli flottanti si leggono sopra la sfumatura, non sopra la foto nuda.
- **Testo in vibrancy**: le etichette prendono colore dal contenuto ma con il contrasto spinto; l'ombra del vetro si fa
  più forte sopra il testo.
- **Tipografia**: pesi più forti e titoli allineati a sinistra nelle viste nuove; dimensioni piccole evitate sopra il
  vetro.

Quello che prendiamo: la data in alto al posto della barra (Foto), il comando di vista in un menu (Foto, Galleria),
la pillola che si riduce scorrendo (iOS 26), la sfumatura di bordo (Liquid Glass), la tinta adattiva come direzione C,
e la regola che il testo sopra il vetro deve avere un fondo garantito, non sperato.

## 3. Principi misurabili

| # | Principio | Come si verifica |
|---|---|---|
| P1 | Il testo sopra vetro o sfumatura regge **4,5:1**, le icone e il testo grande **3:1**, sul **caso peggiore** del contenuto sotto (bianco, nero, grigi, colori saturi, testo) | Per costruzione: `GalleryLegibilityTest` (A e C, foto peggiori una per una e tutte insieme). Sui pixel: `misura-contrasto.py` sulle campagne (§1.5, §5) |
| P2 | Nessun controllo si sovrappone a un altro: titolo, comandi, scrubber, barra delle azioni e pillola hanno bordi disgiunti, a riposo e in selezione, anche con il testo a 1,3x | `LibraryPrototypeLayoutTest` (test dei bordi, Robolectric) |
| P3 | Ogni bersaglio della chrome è di almeno **48 dp** | `LibraryPrototypeLayoutTest` |
| P4 | **Nessun fondale di vetro a schermo intero in più** rispetto a oggi | Nel codice: i prototipi hanno un solo `glassBackdropSource` (la pagina); oggi sono due. È uno in meno |
| P5 | Sopra la pillola **niente**: in basso c'è la pillola, o in selezione la barra delle azioni al suo posto | Il test dei bordi controlla che la barra finisca dove finiva la pillola e sia alta uguale |
| P6 | Entrare e uscire dalla selezione **non sposta la griglia** | `LibraryPrototypeLayoutTest` (prima riga visibile e scostamento uguali) |
| P7 | L'inchiostro non è mai traslucido: la gerarchia la fanno taglia e peso, non l'alfa | Revisione del codice: `GalleryChromeTitle` non ha alfa sul testo |
| P8 | Il testo non sta mai su vetro più grande di 64 dp di lato corto (la regola della taglia lo sfocherebbe fino alla media) | Le capsule G1 sono alte 48 dp, l'etichetta di C 52 dp; nessuna fascia di vetro a tutta larghezza |

## 4. Le tre direzioni

La struttura comune è nel §0. Codice: `feature-library/.../library/LibraryPrototype.kt` (la Libreria),
`LibraryDesign.kt` (la scelta), `grid/MediaGridChrome.kt` (sezione sotto la linea, scrubber esterno, contenuto sotto
un rettangolo), `core-designsystem/.../design/` (capsule, titolo, sfumature, barra delle azioni, l'aritmetica della
leggibilità). La Libreria attuale non è cambiata (`LibraryScreen`); i parametri nuovi di `MediaGrid`,
`GalleryScrubber`, `rememberGalleryGridCellStyle` hanno il default di prima.

### A, sopra le foto

- **In alto**: nessuna barra. Una sfumatura nera dalla barra di stato in giù (64% in cima, **almeno 58% sotto il
  testo**, poi a zero in 64 dp), disegnata dentro il fondale come un rettangolo con un gradiente. Sopra, a sinistra, la
  data della sezione in vista in **bianco grassetto** (17 sp) e il luogo (15 sp medio), con un'ombra leggera; a destra
  una capsula di **vetro scuro** (`darkFloatingTint`) con "vai a oggi" (solo lontano dai recenti), "seleziona" e il
  menu della vista (livelli, filtro, stile, Impostazioni). Le icone della barra di stato diventano chiare finché A è
  sullo schermo. In cima alla Libreria, dove non c'è ancora una sezione, il titolo è "Libreria" e il riepilogo.
- **Le intestazioni**: testo sulla pagina come oggi; salendo sotto la riga di chrome cedono il posto alla data in alto
  (stessa logica dell'intestazione agganciata, senza la fascia).
- **La griglia**: parete squadrata, fessura di 1 dp, angoli a zero (`cellCornerScale = 0`).
- **In basso**: solo la pillola, che si ripiega scorrendo verso i più vecchi e torna verso i recenti; dietro, una
  sfumatura del colore della pagina che le garantisce un fondo: al bordo della pillola l'opacità è **calcolata**
  (`GalleryLegibility.minimalUnderlayAlpha`: il minimo per cui le etichette dell'engine reggono 4,5:1 più un margine
  sopra il bianco e il nero), mai sotto 0,55, e arriva a 0,9 in fondo. Con 0,40 l'etichetta della scheda scelta, sul
  pomello tinto d'accento, si fermava a 3,7:1 (misurato).
- **Selezione**: in alto "N selezionati" in bianco e "Fine"; la barra delle azioni in vetro scuro nel posto della
  pillola, il rosso distruttivo schiarito quanto basta per 3:1.
- **Scrubber**: maniglia e bolla in vetro scuro con inchiostro bianco, fra la riga in alto e la pillola.
- **Scorrimento**: la chrome in alto resta ferma e cambia solo la data; la pillola si riduce.
- **Pro**: è la grammatica di Foto, coerente con il viewer; il testo bianco su nero al 58% regge su qualunque foto
  (5,3:1 sul bianco pieno, per costruzione); poca superficie di vetro e piccola.
- **Contro**: nel tema chiaro la cima dello schermo è scura (voluto, ma è una scelta); sopra una zona di pagina (fra due
  sezioni) la sfumatura si vede come un grigio; la parete squadrata cambia la Libreria più di quanto l'utente abbia
  chiesto (è un parametro: si può tenere l'angolo di oggi).
- **Costo GPU**: un fondale a schermo intero (uno in meno di oggi); vetro su una capsula di circa 150 × 48 dp, la pillola
  e lo scrubber quando c'è; due rettangoli sfumati. Niente fasce di vetro a tutta larghezza (oggi due).

### B, barra solida

- **In alto**: una barra **opaca** del colore della pagina con un filo sotto. Riga 1: "Libreria" (22 sp grassetto) a
  sinistra, a destra il livello come etichetta con la freccia ("Giorni ▾", apre i quattro livelli), "vai a oggi",
  "seleziona" e il menu della vista. Riga 2: la data agganciata e il luogo, nella barra. La griglia comincia sotto.
- **Le intestazioni**: testo sulla pagina; passano sotto la barra opaca e la riga 2 le sostituisce.
- **In basso**: la pillola posa su una **fascia opaca** del colore della pagina; la griglia finisce sopra.
- **Selezione**: "✕" e "N selezionati" nella barra; la barra delle azioni è una capsula opaca con ombra nel posto della
  pillola.
- **Scrubber**: capsula opaca con ombra.
- **Scorrimento**: niente si muove; cambia la riga 2.
- **Pro**: il contrasto è quello del tema e basta (16–17:1 il titolo, 4,9:1 il luogo in grigio); è la più economica;
  il livello è un comando visibile e diretto, come chiesto ("un comando in alto").
- **Contro**: niente vetro sopra la griglia vuol dire meno "Fluid"; la pillola sopra una fascia piatta perde la
  rifrazione (vetro sopra il grigio, `regole.md`); le due bande opache nascondono le foto che in A e C restano visibili
  sotto le sfumature (circa 90 dp in alto e 130 in basso, sul telefono).
- **Costo GPU**: il più basso. Un fondale (lo campiona solo la pillola), nessun vetro in alto, barra e fascia sono
  rettangoli pieni.

### C, vetro adattivo

- **In alto**: una sfumatura del **colore della pagina**, densa solo dietro la barra di stato (85% in cima, 55% al
  suo bordo, 15% dove finiscono i controlli, poi a zero): lo "scroll edge effect". Sopra, due oggetti di vetro: a sinistra
  un'etichetta con data e luogo (angoli `FluidRadius.Card`, 52 dp), a destra la capsula dei comandi. Con una sfumatura
  più forte (prima prova: 82–50%) la polarità seguiva sempre il tema e il vetro "adattivo" non adattava niente.
- **La tinta adattiva**: per ogni oggetto si leggono le celle che gli passano sotto (`contentUnder`: dai **ThumbHash**
  dell'indice, il colore medio e gli estremi di luminanza, senza leggere un pixel dalla GPU; le intestazioni e il
  riepilogo contano come pagina con testo), si compongono con la sfumatura alla quota del bordo basso, e
  `GalleryLegibility.adapt` sceglie la polarità (inchiostro quasi nero su pellicola bianca, o bianco su nera) e
  **l'opacità minima** della pellicola (fra 0,30 e 0,86) che porta il testo a 4,5:1 sul caso peggiore. Si ricalcola
  solo quando sotto entra o esce una riga; si cambia polarità solo se l'altra costa almeno 0,08 di pellicola in meno
  (isteresi); inchiostro e pellicola cambiano con la molla standard.
- **In basso**: la pillola (che si ripiega) sulla stessa sfumatura calcolata di A; la barra delle azioni è adattiva come
  la chrome in alto.
- **Scrubber**: la scelta adattiva per un contenuto qualunque (nero e bianco), nella polarità del tema.
- **Pro**: è il Liquid Glass come Apple lo descrive; il vetro resta trasparente dove può (foto uniformi) e si fa denso
  solo dove serve; il contrasto è garantito dal calcolo, non dalla taratura a occhio.
- **Contro**: le capsule cambiano opacità e polarità mentre si scorre (nel tema scuro, sopra le giornate chiare,
  sono passate a inchiostro scuro su pellicola chiara in 18 misure su 54; nel tema chiaro mai, perché sotto le capsule
  passa quasi sempre un'intestazione o il bordo della pagina e il calcolo resta prudente), e sopra i colori saturi il
  vetro si colora: è vetro, ma si nota; il ThumbHash è una stima a bassa risoluzione
  (le righe sottili e il testo degli screenshot li vede come un grigio medio: regge perché la sfocatura del vetro li media
  e perché il calcolo guarda gli estremi della luminanza, non la media); è la direzione con più parametri da tarare sul
  telefono e quella con il contrasto più vicino alla soglia (5,1:1 nel caso peggiore). Le fessure fra le celle non
  entrano nel calcolo: contate come pagina tiravano sempre la polarità verso il tema.
- **Costo GPU**: come A più un'etichetta di vetro (circa 200 × 52 dp); CPU: una ventina di toni letti dall'intestazione
  dei ThumbHash per ogni riga che entra o esce sotto una capsula, trascurabile; il cambio di tinta ricompone due nodi
  piccoli per la durata della molla.

### Cosa resta uguale in tutte

Il pinch e il suo ancoraggio, il viewer, le celle e i badge, il menu della vista (che in A e C ha i livelli in cima), gli
avvisi (sotto la riga di chrome), le Raccolte. In B i livelli stanno nell'etichetta, non nel menu.

## 5. Confronto misurato

Contrasto peggiore sui pixel, campagne del 14/10 (chiaro / scuro; soglia 4,5 per il testo, 3 per le icone):

| | Attuale | A | B | C |
|---|---|---|---|---|
| Titolo o data in alto | 3,67 / 1,89 | **5,51 / 5,60** | **16,51 / 17,22** | **5,57 / 5,94** |
| Data agganciata | < 1,35 / < 1,35 | (è il titolo) | **4,89 / 8,34** | (è il titolo) |
| Comandi in alto (icone e "Fine") | 1,39 / < 1,35 | **12,08 / 12,08** | **15,89 / 12,68** | **5,57 / 5,06** |
| Segmenti | < 1,35 / < 1,35 | (nel menu) | (l'etichetta del livello è fra i comandi) | (nel menu) |
| Barra delle azioni (icone) | 1,12 / < 1,35 | **3,34 / 14,08** | **4,57 / 5,02** | **10,53 / 14,28** |
| Pillola (etichette, aperta sopra le foto) | < 1,35 / < 1,35 | **12,22 / 4,65** | **12,34 / 11,23** | **8,89 / 6,76** |
| Menu della vista (pop-up) | 5,22 / 3,15 | **5,21 / 8,52** | **5,21 / 5,28** | **5,50 / 5,42** |

Il riassunto è in `docs/screenshots/G1/contrasti-finali.json`, il dettaglio di ogni scatto in
`docs/screenshots/G1/campagna-*/contrasti.json` (sei campagne: la prima completa, le altre dopo ogni correzione;
per ogni pezzo vale la campagna con il codice finale: B la 3, A la 4, C la 6). Il 3,34 di A in chiaro è il rosso di
"Elimina" schiarito sulla pellicola scura: per le icone la soglia è 3.

**Costo di disegno** (dal codice, durante uno scorrimento a "Giorni", senza selezione):

| | Fondali a schermo intero | Superfici di vetro che si ricatturano | Fasce di vetro a tutta larghezza |
|---|---|---|---|
| Attuale | 2 (pagina e lista, annidati) | barra, 2 tasti, intestazione agganciata, segmenti, pillola (pannello, riga nascosta, pomello), "Oggi" e scrubber quando ci sono: 8–10 | 2 |
| A | 1 | capsula, pillola (2–3), scrubber quando c'è: 3–5 | 0 |
| B | 1 | pillola (2–3) | 0 |
| C | 1 | etichetta, capsula, pillola (2–3), scrubber quando c'è: 4–6 | 0 |

`gfxinfo` sull'emulatore (`strumenti/gfxinfo.py`) non distingue le direzioni: la GPU del PC e il traduttore grafico
dell'emulatore coprono le differenze (percentili quasi uguali, e i percentili GPU fuori scala). La misura vera è
sull'S25 con Macrobenchmark, quando si sceglie (§9).

## 6. Le domande grafiche aperte dei pacchetti

| Domanda (P7/P8/P10/P11) | Risposta delle direzioni |
|---|---|
| Il pinch ancora la riga? | Sì, invariato (`GridAnchors`): l'elemento sotto il dito resta sotto il dito. Togliendo i segmenti il pinch diventa il gesto principale, come in Foto; il menu (o l'etichetta di B) resta per chi non può pizzicare e per TalkBack |
| I segmenti restano sempre visibili? | No: spariscono dal basso in tutte e tre. In A e C i livelli sono le prime quattro voci del menu della vista; in B un'etichetta "Giorni ▾" sempre visibile in alto |
| La barra delle azioni sopra la pillola? | No: **al posto** della pillola, stessa altezza (60 dp) e stesso fondo; la griglia non si sposta (P5, P6). Da portare anche nelle Raccolte quando si sceglie |
| Angoli e badge sotto i 64 dp | Proposta: sotto i 64 dp di lato (il livello Anni, 56 dp) angoli a zero e nessun badge tranne la durata dei video ridotta a un glifo. Oggi l'angolo scala già (`CornerReferenceCell`, minimo 45%) e i badge spariscono sotto 64 dp; in A gli angoli sono a zero a ogni livello |
| La maniglia dello scrubber sopra "Oggi" | Risolto dalla struttura: "vai a oggi" sale nella capsula in alto e lo scrubber corre fra la chrome in alto e la pillola |
| Il piede sotto i segmenti cambiando livello | Non c'è più niente sopra la pillola: il piede ha sempre lo stesso spazio |

## 7. Proposte per l'engine (non fatte: è un altro repository)

1. **`legibleInk` pubblico e generalizzato in una `FluidLegibility`.** Oggi è `internal` in `FluidFloatingTabBar.kt` e
   risolve solo l'inchiostro del pomello. Serve all'engine e alle app la stessa aritmetica che G1 ha scritto in
   `core-designsystem/.../design/GalleryLegibility.kt`: contrasto WCAG, `minimalFilmAlpha(ink, film, contenuto, soglia)`
   e la scelta di polarità con isteresi, con i test. Da lì `GlassDefaults.legibleTint(ink, worstUnder)`.
2. **La pellicola dei modali e della pillola calcolata sul caso peggiore.** Misurato in scuro sopra una foto bianca: il
   menu della vista (pop-up, `modalTint` grigio al 50% più lo scrim al 20%) tiene il testo a 3,15:1, le etichette della
   pillola scendono sotto 1,35:1. Proposta: nel tema scuro `modalTint` e `floatingTint` con l'opacità minima per 4,5:1
   sopra il bianco (circa 0,7 di film scuro), o un velo nel pannello. G1 lo fa da fuori nei prototipi:
   `GalleryChromeMenuAnchor` stende sotto le voci il velo minimo calcolato (menu da 3,15 a 5,2–8,5:1) e A e C stendono
   sotto la pillola la sfumatura calcolata. Il calcolo da solo non bastava, e il motivo va all'engine: la pellicola che
   si vede non è solo la tinta (lente, riflesso e vibrancy la cambiano), quindi un velo calcolato a 4,5 si fermava a
   4,4; G1 usa una soglia di 5,5 (`GalleryChromeDefaults.MeasuredTarget`).
3. **L'etichetta della scheda scelta sul pomello.** A riposo l'etichetta della scheda scelta sta sul pomello tinto
   d'accento: sopra una foto qualunque, con il velo che bastava alle altre etichette, misurata a 3,7:1 (chiaro) e 3,8:1
   (scuro). `legibleInk` oggi vale solo per il pomello premuto; va esteso al pomello a riposo.
4. **Una `FluidScrollEdge` (top/bottom, morbida o netta)**: la sfumatura di bordo come componente, disegnata dentro il
   fondale (così il vetro sopra la vede), con il colore della pagina o il nero "foto" e le tappe di opacità. In G1 è
   `GalleryEdgeScrim`.
5. **`FluidFloatingTabBar` con un fondo garantito**: un parametro `edge` che stende la sfumatura sotto la pillola, o un
   `tint` per la famiglia "sopra le foto" (`floatingTintOnPhoto`) con l'inchiostro che lo segue (oggi le etichette
   prendono `LocalContentColor`, quindi una pillola scura nel tema chiaro avrebbe il testo scuro).
6. **La tinta come lambda**: `glassSurface(tint = { … })` letto nella fase di disegno, così una tinta animata (il vetro
   adattivo) non ricompone il nodo a ogni fotogramma della molla.
7. **Una sonda di luminanza del fondale** (`GlassBackdropState.luminanceUnder(rect)`), facoltativa: dalla cattura già
   fatta, a bassissima risoluzione e non a ogni fotogramma. Per le app che, a differenza della galleria, non hanno un
   ThumbHash per ogni cosa che scorre.
8. **Uno stile di testo "sopra le foto"** in `FluidTextStyles` (bianco pieno, peso medio o grassetto, ombra corta), invece
   di costruirlo nelle app.

## 8. Raccomandazione

**A**, con due prestiti:

- dalla **B**, l'etichetta del livello: in A i livelli stanno nel menu, e l'utente ha chiesto "un comando di
  ordinamento o vista in alto". Un'etichetta "Giorni ▾" chiara sulla capsula scura lo rende visibile senza aggiungere una
  riga (va provato a occhio: la capsula si allarga di circa 90 dp e il titolo ne perde altrettanti);
- dalla **C**, il calcolo: la sfumatura e la capsula di A sono tarate con l'aritmetica di `GalleryLegibility` (0,58 sotto
  il testo è il minimo per 5,3:1 sul bianco), e le stesse funzioni vanno nell'engine (§7.1).

Perché A e non le altre:

- **è la grammatica di una galleria**, quella di Foto e del nostro viewer: le foto sono la pagina, la chrome è un velo
  sopra. B è una pagina di impostazioni ben fatta, C un esercizio di vetro;
- **il contrasto è garantito per costruzione e stabile**: il bianco su nero al 58% non dipende dalla foto (5,5–5,6:1
  misurato nel caso peggiore, in chiaro e in scuro), e la chrome non cambia colore mentre si scorre (in C sì);
- **è economica**: un fondale in meno di oggi, nessuna fascia di vetro, poca superficie di vetro e piccola; sulla carta
  vale meno passate GPU per fotogramma di C, ed è il RenderThread il collo di bottiglia misurato sull'S25;
- **toglie più cose**: nessuna barra, nessuna intestazione in vetro, niente sopra la pillola, che si riduce.

Se l'utente trova la cima scura troppo forte nel tema chiaro, la variante è C con la polarità bloccata sul tema (meno
cambi di colore, stesso calcolo); se vuole zero vetro sopra la griglia, B.

## 9. Come provare e cosa resta

- Debug: Libreria → menu della vista → "Prototipo grafico: …". Si passa da una all'altra senza riavviare; la scelta si
  ricorda. Con la Libreria sintetica (100.000) si prova lo scorrimento lungo.
- Test: `LibraryPrototypeLayoutTest` (bordi, bersagli, posto della pillola, griglia ferma, release invariata, il vetro
  adattivo sopra il vuoto), `GalleryLegibilityTest` (il contrasto per costruzione, il velo sotto la pillola),
  `ThumbHashTonesTest` (i toni del vetro adattivo).
- Provate anche sulla Libreria sintetica (2.000 elementi, `docs/screenshots/G1/sintetica/`). Lì è uscito un crash del
  vetro adattivo: un rettangolo sopra il vuoto di una riga incompleta dava un intervallo di contenuto vuoto. Corretto
  (sotto il vuoto c'è la pagina) e coperto da `cSottoUnaFessuraCeLaPagina`.
- **Da fare dopo la scelta**: misurare sull'S25 con gli scenari di P9 (scorrimento e pinch) la direzione scelta contro
  l'attuale; portare la barra delle azioni al posto della pillola anche nelle Raccolte e nei Nascosti; togliere il
  codice delle direzioni scartate e il secondo fondale anche dalla Libreria di sempre (diventa la nuova); decidere gli
  angoli sotto i 64 dp; tarare a occhio sul telefono le opacità (sono numeri di partenza, come i massimi della regola
  della taglia dell'engine).
- **Limiti**: la tinta adattiva di C stima il contenuto dai ThumbHash, non dai pixel; Robolectric non rende il vetro
  (i test controllano geometria e aritmetica, la leggibilità vera è sui pixel dell'emulatore); l'emulatore non misura il
  costo GPU (§5).

## 10. Domande per l'utente

1. **Quale direzione?** A (sopra le foto, consigliata), B (barra solida), C (vetro adattivo), oppure A con l'etichetta
   del livello presa da B.
2. **La cima scura nel tema chiaro (A)**: va bene come in Foto, oppure la vuoi del colore della pagina (diventa una
   via di mezzo fra A e C)?
3. **La griglia**: parete squadrata con fessura di 1 dp (A), oppure gli angoli continui di oggi?
4. **Il livello**: nel menu "⋯" (A, C), oppure sempre visibile in alto come "Giorni ▾" (B)?
5. **La pillola che si riduce scorrendo** (A, C): sì, oppure sempre aperta (B, e oggi)?
6. **Angoli e badge sotto i 64 dp**: angoli a zero e solo il glifo del video, oppure come oggi (angolo ridotto, nessun
   badge)?

## 11. Scelte dell'utente (14/10)
| # | Domanda | Risposta |
|---|---|---|
| 1 | Direzione | **C, vetro adattivo** (non la A consigliata) |
| 2 | Colore della cima (domanda nata per A) | **Del colore della pagina**: vale anche per C, la sfumatura in alto segue il tema, non è scura fissa |
| 3 | Griglia | **Parete squadrata** con fessura di 1 dp |
| 4 | Livello (Anni/Mesi/Giorni/Tutte) | **Nel menu della vista**, non sempre visibile |
| 5 | Pillola che si riduce scorrendo | **Sì** |
| 6 | Celle sotto i 64 dp (livello Anni) | **Come oggi** |

Prossimo passo: tappa G2, cioè la direzione C diventa la Libreria vera (non più prototipo), con i badge di presenza della Fase 4
(solo NAS, solo telefono, da verificare) e il piede del NAS disegnati nello stesso linguaggio, senza peggiorare le misure sull'S25.

Fatto nella tappa G2: §12.

## 12. G2: cosa è stato fatto (14/10)

La direzione C è **la Libreria**, e la stessa chrome vale per le griglie delle Raccolte. Non è più un prototipo: le
direzioni A e B, la Libreria della Fase 3 (barra di vetro, segmenti, "Oggi" in basso, intestazione agganciata in vetro) e
la voce di debug "Prototipo grafico" non ci sono più. I badge di presenza della Fase 4 e il piede del NAS sono disegnati.

### 12.1 Le sei scelte, applicate

| # | Scelta (§11) | Dove |
|---|---|---|
| 1 | C, vetro adattivo | `feature-library/.../grid/GridPageChrome.kt` (la riga in alto, lo stile adattivo, la barra delle azioni, lo scrubber), `library/LibraryScreen.kt` (era `LibraryPrototype.kt`) |
| 2 | La cima del colore della pagina | `GridTopEdgeScrim`: 85% sotto la barra di stato, 55% al suo bordo, 15% sotto i pezzi, poi a zero in 44 dp, dentro il fondale |
| 3 | Parete squadrata, fessura 1 dp | `GalleryWall` (`core-designsystem/.../grid/GalleryGridCell.kt`): il default di `MediaGrid`, quindi Libreria, Preferiti, Video, Screenshot, WhatsApp, Nascosti; gli Eliminati di recente (che hanno una griglia loro) con la stessa fessura e celle squadrate |
| 4 | Il livello nel menu della vista | le prime quattro voci di "Vista"; il pinch resta il gesto |
| 5 | La pillola si riduce scorrendo | `MainScaffold` attacca la connessione della pillola alla griglia (verso i più vecchi si ripiega, verso i recenti torna) |
| 6 | Celle sotto i 64 dp come oggi | nessun segno sotto i 64 dp di lato corto (il livello Anni); gli angoli sono a zero per la scelta 3 |

### 12.2 La struttura, e cosa è cambiato rispetto al prototipo

- **In alto una riga sola**: (indietro) · etichetta · capsula dei comandi. L'etichetta dice la sezione in vista (data e
  luogo), in cima "Libreria" e il riepilogo, in selezione "N selezionati"; un filtro attivo si dice davanti al luogo
  ("Video · Oslo"). Nelle Raccolte sotto la data c'è il nome della raccolta ("Preferiti · Firenze"), così si sa sempre
  dove si è; in cima, il nome e quanti sono.
- **I tasti si trasformano, non compaiono dal niente** (17/12/2026, richiesta di Alessio). I comandi stanno su un piano di vetro
  dell'engine (`GalleryChromeCommands`, `FluidGlassContainer`). Nella capsula restano uniti i comandi di sempre: l'attività in
  corso, la nuvola, «Seleziona», i tre puntini. Se ne stacca solo **«Torna ai più recenti»**, l'unico che va e viene: un tondo a 8 dp
  che esce dalla capsula col collo di vetro e ci rientra tornando in fondo o entrando in selezione. La capsula cambia **a griglia ferma**
  (da 120 ms): il tasto, l'attività in corso e la nuvola aspettano che lo scorrimento finisca, perché sul Tab S9 un viaggio del vetro
  mentre si scorre costava 5,6 punti di fotogrammi in ritardo, e un tasto per tornare serve quando ci si ferma. Fa eccezione la risposta a
  un tocco: «Seleziona» e «Fine» cambiano la capsula subito, anche durante un lancio. Se la capsula cambia insieme al tasto (la nuvola che va
  via mentre si torna in fondo), il tasto staccato aspetta il suo turno, e alla fine la pagina ferma; quando entra nella capsula o ci sta
  (un telefono stretto con un'attività) cambia con lei, in un viaggio solo, anche se un'attesa era già cominciata; quando ne esce cambia con lei,
  ma se un'attesa è in corso se ne va col vetro che si stringe e ne nasce alla fine. «Seleziona» durante quell'attesa lascia il tasto com'era.
  Se un trasferimento finisce durante la selezione e il tasto torna a staccarsi a «Fine», l'attesa riparte dalla riapertura della capsula;
  se invece il trasferimento finisce senza passare dalla selezione, il tasto mantiene la scadenza iniziale. In selezione la stessa
  capsula diventa «Fine» e il tasto ha il **suo turno**, 400 ms dopo: le scorre accanto e rientra quando lei è arrivata; uscendo lei
  si riapre e il tasto ne nasce. L'engine unisce solo vetri a 16 dp: nello stesso istante svanirebbe sul posto. Dentro il piano le misure scattano e la larghezza la porta il vetro, in un viaggio solo; i tasti che
  cambiano passano **in fila**. «Fine» e «Vista» condividono il bordo già coperto: l'uno comincia a 45 ms, quando dell'altro resta meno di un quinto, e la
  capsula non resta vuota. All'uscita da una selezione gli altri comandi arrivano **col vetro**, da destra a sinistra: ognuno compare quando il bordo ha
  coperto il suo posto (con tre icone la spunta dopo ~150 ms, la nuvola dopo ~320). I tempi vengono dalla posizione (`GalleryChromeWidening`) e una prova li
  confronta col bordo vero dell'engine. I recenti dentro la capsula, l'ultimo posto a sinistra, aspettano i 400 ms del turno. Se si seleziona di
  nuovo prima che il vetro si apra, le icone ancora nascoste non si riaccendono. L'aggiunta di un singolo tasto, senza cambio di selezione,
  conserva la dissolvenza fra 270 e 380 ms. Ogni «Fine» ha il suo orologio, anche quando Compose riprende una riga che stava uscendo: conta i
  fotogrammi come quello del vetro, con lo stesso tetto sui primi passi, così un buco di fotogrammi ferma tutti e due. Nei tocchi rapidi le icone
  aspettano il vetro per eccesso: possono tardare, non vedersi tagliate. I tempi indicati sono a scala normale. Senza il
  piano (Android 12 e prima, vetro di prima, superfici piene, animazioni ridotte) il tasto torna in testa alla capsula, com'era.
  Anche in una finestra sotto i 480 dp col testo oltre 1,3x, o sotto i 411 dp con la capsula piena (un'attività in corso), resta nella
  capsula: staccato occupa 12 dp in più, e lì servono alla data. Il contenitore del piano è **largo sempre uguale e fermo contro il bordo destro**: l'engine muove i vetri nelle sue
  coordinate, e un contenitore stretto sui comandi farebbe scivolare la capsula a ogni cambio. Mentre il vetro viaggia i comandi
  tengono la coppia pellicola e inchiostro della partenza (almeno 3:1); la coppia nuova arriva 0,2–0,3 s dopo di lui.
  Regola per i tasti nuovi: si stacca solo chi va e viene, e quello che cambia da solo lo fa a pagina ferma; chi serve sempre resta nella capsula. Per ora solo nella Libreria: le
  altre pagine hanno la capsula di sempre finché Alessio non l'ha vista.
- **Etichetta e capsula sono gemelle**: due capsule della stessa altezza (52 dp, o le due righe del testo grande), il
  titolo in 15 sp grassetto e il luogo in 13 sp medio (nel prototipo 15 e 15: la seconda riga pesava come la prima).
- **L'altezza della riga non si misura più**: `chromeRowHeight()` la calcola dalla tipografia. Nel prototipo la riga era
  misurata e cresceva quando la sezione aveva un luogo: con il testo a 1,3x la linea di lettura si spostava, un'altra
  sezione senza luogo la riportava indietro, e la composizione non si fermava più (trovato dal test dell'etichetta).
- **Le intestazioni della lista** sfumano salendo sopra la linea della chrome (20 dp), e l'etichetta legge la sezione
  dove sono già sparite: il testo passa dall'una all'altra senza doppioni. In cima alla Libreria la prima intestazione si
  vede.
- **Il menu della vista scorre** se non ci sta (in debug "Impostazioni" restava tagliata sotto il bordo del pop-up).
- **Le Raccolte** (`collections/CollectionGridPage.kt`): stessa riga in alto con l'indietro in una capsula, stessa barra
  delle azioni adattiva nel posto della pillola (a schermo intero la pillola non c'è: la barra sta dove starebbe; nel
  pannello di dettaglio del tablet sta sopra la pillola), la griglia ferma entrando in selezione. I Nascosti chiusi e gli
  Eliminati di recente hanno la stessa riga ("Seleziona tutto" e "Fine" nella capsula, "Ripristina" nel posto della
  pillola).
- **Il viewer non è cambiato** (G3).

### 12.3 La pellicola minima sale a 0,45

In G1 il vetro adattivo poteva scendere a 0,30 di pellicola. Sulle campagne della G2 (contenuto peggiore di G1 più i media
del benchmark) un'icona scura della capsula, nel tema scuro, sopra una fila di righe sottili bianche e nere, è scesa a
**2,85:1**, e un titolo a 4,48:1. Il motivo è quello già scritto nel §4: il calcolo stima il contenuto dai ThumbHash, che
non vedono le righe sottili né il testo degli screenshot, e la sfocatura del vetro (4,5 dp) non li media del tutto. La
pellicola minima è ora **0,45** (`GalleryChromeStyles`): passa più di metà della foto, e lo stesso caso misura 5,57:1. La
polarità e l'isteresi non sono cambiate.

### 12.4 I badge di presenza

Un disco in alto a destra, l'unico angolo libero (`GalleryPresence`, `badgeSlots` in `GalleryGridCell.kt`), con lo scrim
"sopra una foto" dei badge di sempre (nero al 60%, glifo bianco). La **gerarchia** dei segni di una cella:

| Posto | Segno | Perché lì |
|---|---|---|
| In alto a sinistra | il cerchio della selezione | è un controllo: vince su tutto |
| In basso a destra | la durata di un video | in basso ha la precedenza (come prima) |
| In basso a sinistra | preferito, modificata | solo se ci stanno per intero accanto alla durata (come prima) |
| In alto a destra | la presenza | solo se resta staccato dal cerchio e dalla fila in basso: dai 64 dp c'è sempre |

| Stato (`PresenceBadge`) | Glifo | Taglia | TalkBack (in fondo alla descrizione della cella) |
|---|---|---|---|
| Solo sul telefono | telefono | disco 22 dp, glifo 14 | "solo sul telefono" |
| Solo sul NAS | nuvola | 22 / 14 | "solo sul NAS" |
| Da verificare (D21) | clessidra | 22 / 14 | "copia sul NAS da verificare" |
| Sul telefono e sul NAS | nuvola con la spunta | **18 / 12** | "sul telefono e sul NAS" |
| Al sicuro | scudo con la spunta | **18 / 12** | "al sicuro sul NAS" |

La gerarchia la fa la taglia, non l'alfa: gli stati che chiedono attenzione hanno il disco intero, lo stato di tutti i
giorni il piccolo, così una Libreria tutta sul NAS non è una pioggia di segni. Finché nessuna cella è sul NAS l'indice
non dà "solo sul telefono" (D15, `ColumnarTimelineSnapshot.presenceAt`): senza NAS nessun segno. I segni restano in
selezione (servono a decidere cosa eliminare) e spariscono sotto i 64 dp. Glifi uguali a quelli di `GalleryBadge` del
catalogo per telefono, NAS e al sicuro.

### 12.5 Il piede

In fondo alla lista, sotto i più recenti e sopra la pillola (`library/LibraryStatusFooter.kt`,
`core-designsystem/.../design/GalleryFooterStatus.kt`): il riepilogo, poi **due voci una sotto l'altra**, la rete (da `:app`)
e il NAS (`LibraryTabState.nas`). Ogni voce è una capsula tonale con glifo e frase breve e, sotto, il dettaglio. **Non è
vetro**: sta nel contenuto, non galleggia (§1.4); della chrome prende la grammatica (capsule, inchiostro pieno, taglia e
peso), dell'indicatore di stato globale le coppie di colori dello schema, verificate su ogni accento
(`GalleryFooterStatusTest`). Toccare la voce del NAS apre la Diagnostica, dove sta "Ho controllato, continua".

| `LibraryNasStatus` | Capsula | Tono | Dettaglio |
|---|---|---|---|
| `Idle` | (niente) | | |
| `FirstScan` | "Sto leggendo il NAS…" con l'anello | lavoro | barra; "7.412 di 20.000 · circa 4 min" (senza totale: "1.200 file letti finora") |
| `Aligning` | "Allineo l'indice del NAS…" | lavoro | barra; "640 MB di 1,2 GB · circa 1 min" |
| `UpToDate` | "NAS aggiornato" | calmo | "Oggi alle 14:32" |
| `Frozen` | "Lavori fermi: cambiamenti anomali" | allarme | il perché (spariti, cambiati, non media) e "finché non controlli non si scrive e non si cancella niente" |
| `AreasUnavailable` | "Anteprime salvate" (o "Area comune/privata non raggiungibile") | attenzione | "Il NAS non risponde: vedi le anteprime salvate…" |
| `LocalOnly` | "Indice condiviso in prova" | attesa | le share di prova (D31) |

La rete usa la stessa voce: "Rete non riconosciuta" in capsula e "Nessuna connessione al NAS" sotto (la frase
dell'indicatore globale divisa al punto, TalkBack la dice intera), "NAS non raggiungibile", "A casa · NAS collegato" e gli
altri stati di `GlobalStatus`, con un glifo ciascuno. La stessa voce, allineata a sinistra, è in cima alle Raccolte e a
Cerca: prima era il `FluidStatusBadge` dell'engine, che nel tono di avviso del tema chiaro tiene il testo a **3,5:1** (§12.9).
Se il piede cresce mentre lo si guarda (arriva la voce del NAS), la lista lo segue: resta sopra la pillola.

### 12.6 Contrasti finali, caso peggiore

Sull'emulatore `Medium_Phone` (1080 × 2400, 4 GB), Libreria vera con il contenuto peggiore di G1 (186 immagini) e i 60
media di `tools/bench/seed-media.ps1`, più il NAS sintetico in "libreria mista" (20.000 file, Impostazioni → Sviluppo →
"NAS sintetico, libreria mista"): due campagne per tema (la Libreria: riposo con il piede, 24 passi di scorrimento
lento, scorsa a metà, pillola riaperta, scrubber, selezione, menu, Mesi, Raccolte, Preferiti in selezione; la libreria
mista: riposo, il piede in sette stati, tre passi, selezione, Mesi), 916 misure; più il tablet `Pampa_Tablet` (2560 ×
1600), 233 misure. Metodo di G1 (§1.5), strumenti in `docs/screenshots/G2/strumenti/`. Chiaro / scuro, soglia 4,5 per il
testo e 3 per le icone:

| Pezzo | G1-C (prototipo) | **G2** | Soglia |
|---|---|---|---|
| Etichetta in alto (data e luogo) | 5,57 / 5,94 | **7,30 / 5,48** | 4,5 |
| Comandi in alto (icone e "Fine") | 5,57 / 5,06 | **7,05 / 5,57** | 3 |
| Barra delle azioni (icone) | 10,53 / 14,28 | **8,21 / 13,75** | 3 |
| Pillola (etichette, aperta sopra le foto) | 8,89 / 6,76 | **9,19 / 4,86** | 4,5 |
| Menu della vista | 5,50 / 5,42 | **5,38 / 5,28** | 4,5 |
| Segni di presenza (glifo sul disco) | — | **8,50 / 8,50** | 3 |
| Piede: capsule della rete e del NAS | — | **14,15 / 10,25** | 4,5 |
| Piede: dettaglio sotto le capsule | — | **4,56 / 7,81** | 4,5 |

Sul tablet: etichetta 7,03 / 5,48, comandi 11,74 / 10,49, azioni 13,49 / 10,02, menu 5,72 / 5,28, pillola 8,48 / **4,51**,
piede 14,24 / 10,82. Tutto sopra soglia. Due numeri sono vicini alla soglia e vanno detti: la **pillola in scuro** (4,86 sul
telefono, 4,51 sul tablet) è la pillola dell'engine sopra la sfumatura calcolata di G1 (§7.2, §7.3: l'etichetta della
scheda scelta sul pomello tinto); il **dettaglio del piede in chiaro** (4,56) è `onSurfaceVariant` sulla pagina, la coppia
del tema (il test la verifica a 4,5 su ogni accento). Senza la pellicola minima a 0,45 (§12.3) i comandi in scuro
sarebbero a 2,85.

Il riassunto è in `docs/screenshots/G2/contrasti-finali.json`. Il dettaglio sotto le capsule del piede è
`onSurfaceVariant` sulla pagina: la coppia del tema, al limite in chiaro (misurato sui pixel; il test la verifica a 4,5
su ogni accento).

### 12.7 Costo di disegno

| | Fondali a schermo intero | Vetro che si ricattura | Fasce a tutta larghezza |
|---|---|---|---|
| Libreria G1-C | 1 | etichetta, capsula, pillola (2–3), scrubber quando c'è: 4–6 | 0 |
| **Libreria G2** | **1** | **uguale** (in selezione la barra delle azioni al posto della pillola) | **0** |
| Raccolte prima (Fase 3) | 2 (pagina e lista) | barra a tutta larghezza, 2 tasti, intestazione agganciata, scrubber | 2 |
| **Raccolte G2** | **1** | indietro, etichetta, capsula, scrubber quando c'è | **0** |

- I segni di presenza non aggiungono layer né vetro: sono disegnati nel nodo della cella (un contorno e un vettore in più,
  registrati una volta), come la durata.
- La tinta adattiva non legge pixel: ThumbHash delle celle sotto ogni pezzo, ricalcolati solo quando sotto entra o esce
  una riga (§4). Il piede è un `Column` di testo: niente vetro.
- La sfumatura delle intestazioni è l'alfa del layer che le righe avevano già.
- Il test `nessunFondaleASchermoInteroInPiu` (§12.8) conta le registrazioni nel codice. La misura vera del RenderThread
  resta quella dell'S25 (§9).

### 12.8 I principi verificati

| # | Principio | Test |
|---|---|---|
| P1 | 4,5:1 il testo, 3:1 le icone, sul caso peggiore | `GalleryLegibilityTest` (vetro adattivo con il nuovo minimo), `GalleryCellBadgesTest.ilGlifoSiLeggeSopraQualunqueFoto`, `GalleryFooterStatusTest` (ogni tono su ogni accento, il dettaglio sulla pagina); sui pixel §12.6 |
| P2 | Nessuna sovrapposizione | `LibraryChromeLayoutTest` (Libreria a 1x, a 1,3x e sul tablet, Preferiti; a riposo e in selezione); `GalleryCellBadgesTest.nessunSegnoNeToccaUnAltro` (i segni di una cella su 230 mila combinazioni di misure, testo, durata e presenza, a due densità) |
| P3 | Bersagli di 48 dp | `LibraryChromeLayoutTest` |
| P4 | Nessun fondale in più | `LibraryChromeLayoutTest.nessunFondaleASchermoInteroInPiu`: la griglia e la sua chrome nessuno, ogni pagina uno |
| P5, P6 | La barra al posto della pillola, la griglia ferma | `LibraryChromeLayoutTest` (Libreria e Preferiti) |
| — | L'etichetta dice la sezione e sta nella riga | `LibraryTabTest.lEtichettaInAltoDiceLaSezioneEStaNellaRigaMisurata` |
| — | Piede e TalkBack | `LibraryStatusFooterTest` (stati del NAS, tocco, descrizioni con la presenza) |
| — | Sotto i 64 dp nessun segno; la gerarchia è la taglia | `GalleryCellBadgesTest` |

### 12.9 Proposte per l'engine (in aggiunta al §7, che resta valido)

1. **`FluidStatusBadge` nel tono di avviso**: in chiaro `#E65100` su `#FFF3E0` fa 3,5:1, sotto il 4,5 del testo a 12 sp.
   Le coppie di `FluidTone` vanno portate a 4,5 (o calcolate), con il caso nel `FluidContrastTest`. La galleria ora usa le
   sue capsule tonali dallo schema.
2. **Una sonda del dettaglio fine nel vetro adattivo** (estende la §7.7): il ThumbHash non vede righe e testo; una
   misura economica della varianza ad alta frequenza (per esempio un byte calcolato quando si fa la miniatura) permetterebbe
   di tenere la pellicola a 0,30 dove il contenuto è liscio e alzarla solo dove serve.
3. **I pop-up che non ci stanno scorrono**: il pannello dentro `FluidGlassModalPortal(Popover)` non scorre da solo; la
   galleria lo fa da fuori (`verticalScroll` in `GalleryChromeMenuAnchor`).
4. **Un'altezza di riga dalla tipografia** (`FluidTextStyles.lineBlock(stili)` o simile): la chrome con testo a due righe ha
   bisogno di un'altezza che non dipenda dal contenuto, per non fare l'altalena con ciò che legge.
5. Restano: `legibleInk` pubblico (§7.1), la pellicola dei modali e della pillola sul caso peggiore (§7.2–7.3, il menu è a
   5,3–5,4:1 con il velo della galleria), `FluidScrollEdge` (§7.4: qui è `GridTopEdgeScrim`), la tinta come lambda (§7.6:
   le capsule adattive ricompongono due nodi per la durata della molla).

### 12.10 Benchmark, screenshot, cosa resta

- **Selettori del benchmark** (`benchmark/.../BenchUi.kt`, `BenchLabels`): i livelli si scelgono solo dal menu "Vista"
  (tag `chrome-vista`, poi la descrizione "Vista"), niente più segmenti né l'etichetta della direzione B; i pinch restano
  l'ultima strada. Smoke sull'emulatore (`benchSmoke=true`, Medium_Phone, dataset di 5.000 righe, 57% solo-NAS): le otto prove di scorrimento e il pinch girano tutte (9 su 9, nessun avviso "menu dei livelli non trovato": ogni livello è stato scelto dal menu, il pulsante trovato per tag `chrome-vista`); i numeri dell'emulatore non valgono.
- **Screenshot**: `docs/screenshots/G2/` (locali, `.gitignore` come in G1: campagne con i dump e `contrasti.json`), selezione
  in `docs/screenshots/selezione/G2/` con la pagina `confronto.html` (G1-C → G2). Strumenti: `campagna.py` (scenari
  `libreria` e `mista`), `apri-mista.py`, `misura-contrasto.py` (la G1 più il piede e i dischi di presenza).
- **Debug**: "NAS sintetico, libreria mista" in Impostazioni → Sviluppo (`MixedPresenceRepository`: presenza, preferiti e
  video assegnati sopra l'indice vero, solo per gli occhi) e lo stato del piede scelto da `adb` in `files/g2-nas-footer`
  (`lettura`, `allineo`, `aggiornato`, `fermo`, `irraggiungibile`, `comune`, `prova`).
- **Da fare**: misurare sull'S25 scorrimento e pinch della G2 contro il riferimento del 13/10 (§9, guardia della 4A);
  tarare a occhio sul telefono il minimo della pellicola (0,45) e il disco piccolo; `docs/bench/README.md` §6-ter descrive
  ancora i selettori di G1 (non è nel perimetro della G2); `GlobalStatusIndicator` di `:app` non ha più chiamanti
  (Libreria, Raccolte e Cerca usano la voce di stato della G2); `GalleryGridLevelBar` e `GalleryGridJumpButton` restano
  solo nel catalogo dei componenti.

### 12.11 Dubbi grafici della Fase 5 (16/10): da rifinire più avanti

La Fase 5 (`docs/fase5-progetto.md`, §1.5 e D30) consegna **stati e contratti** e schermate funzionali fatte **solo** con i
componenti G2 esistenti (chrome condivisa, capsule tonali del piede, `GalleryConfirmSheet` con lo scudo contro le
sovrapposizioni, bersagli da 48 dp, testo a 1,3x). Il filone grafico rifinisce **senza toccare la logica** né i contratti. Le
voci da rifinire, in ordine di arrivo:

| Voce | Cosa fa la Fase 5 | Da rifinire | Quando |
|---|---|---|---|
| **Terza voce del piede (Backup)** | `LibraryBackupStatus` (in `core-library`) come terza capsula sotto rete e NAS (§12.5), con i componenti esistenti: "Tutto al sicuro" · "Oggi alle 03:12"; "312 in coda" · "Attesa carica"; "Primo backup: 1.240 di 6.658" · "circa 1 h 20 min"; "Quota esaurita" · "Chiedi all'admin del NAS"; "Backup in prova". Il tocco apre la pagina Backup | tono e glifo di ogni caso (calmo, lavoro, attenzione, attesa); tre capsule una sotto l'altra, soprattutto con il testo a 1,3x e sul tablet; contrasti per ogni accento come in `GalleryFooterStatusTest` | 5A, P5 |
| **Pagina Backup** | una riga per sorgente (`SourceStatus`), il problema più grave in cima con la sua azione, "Fai ora", "Ferma", la cartella del dispositivo e le impostazioni; il foglio del primo backup (riepilogo, stima, "Stanotte" o "Inizia ora"); nella 5B la sezione "Da decidere" | gerarchia fra problema, azioni e righe; avanzamento del primo backup; come sta nel pannello di dettaglio del tablet | 5A, P5 (5B: P12) |
| **Foglio "Libera spazio" con l'avviso forte** | `GalleryConfirmSheet` con l'avviso "Il NAS non ha un backup esterno: dopo, l'unica copia sarà sul NAS" in evidenza, il riepilogo (numero e GB, filtri, esclusi per motivo) e, per "Libera subito", la seconda conferma con due gesti distinti a 600 ms | quanto deve pesare l'avviso (forte senza diventare rumore), la differenza visibile fra cestino di Android e "Libera subito", lo scudo contro le sovrapposizioni in ogni passo | 5B, P12 |
| **Segno `PROBLEM`** | nuovo valore di `PresenceBadge` (da `BACKUP_PROBLEM`, bit 14 di `CellFlags`) per un errore che chiede l'utente (illeggibile, verifica fallita tre volte, sparito prima del backup); solo il glifo nel catalogo di `core-designsystem` | glifo e colore; gerarchia con gli altri segni (§12.4: gli stati che chiedono attenzione hanno il disco intero); testo di TalkBack; si somma agli altri segni della cella e alla selezione | 5A, P5 |
| **Segno "copie" sulla cella** (D36) | la cella di un gruppo `SIMILAR_COPIES` mostra il numero delle copie, con un glifo nel catalogo G2 | in quale dei quattro posti della cella sta (§12.4), come convive con il disco di presenza e con la durata del video, sotto i 64 dp | 5A, P15 e P5 |
| **Striscia delle copie simili nel viewer** (G3) | il pannello info dice "2 copie"; una striscia per guardarle tutte (dove sta ognuna, risoluzione, dimensione, formato) con "Mostra questa come principale" e "Separa" | l'aspetto della striscia e dei due comandi; il viewer non è cambiato in G2 (§12.2), quindi va disegnato in G3 insieme alla riga "Backup" del pannello info | 5A, P15 (viewer: G3) |

Per le stesse voci la Fase 5 aggiunge solo i **glifi** `PROBLEM` e "copie" al catalogo dei componenti (P5); non cambia la
chrome, il vetro, la pillola né la cella. Screenshot di riferimento in `docs/screenshots/5-P5/` e, per la 5B, `5-P12/`.

### 12.12 Dubbi grafici della Fase 6 (21/10): da rifinire più avanti

La Fase 6 (`docs/fase6-progetto.md`, §1.5 e D36) consegna **stati e contratti** e schermate funzionali fatte **solo** con i
componenti G2 esistenti (chrome condivisa, capsule tonali, `GalleryConfirmSheet`, bersagli da 48 dp, testo a 1,3x). Il filone grafico
rifinisce **senza toccare la logica** né i contratti. Le voci da rifinire, in ordine di arrivo:

| Voce | Cosa fa la Fase 6 | Da rifinire | Quando |
|---|---|---|---|
| **Schermata Cerca** | `SearchScreenState` nella scheda Cerca: a riposo (ricerche recenti, luoghi, tipi), mentre si scrive (completamenti), risultati in due sezioni ("Risultati" e "Meno probabili"), nessun risultato, modello assente, copertura parziale, errore; ogni stato vuoto o d'errore ha un'azione | gerarchia fra barra di ricerca, chip, suggerimenti e sezioni; stati vuoti calmi e utili; la scheda con la tastiera aperta, sul tablet e a 1,3x | P8 |
| **Chip** | `SearchChip` sopra i risultati: data, luogo (con alternative e "Cerca come parola"), tipo, sorgente, presenza, "Simili a" con la miniatura, parola; ognuno si tocca per modificarlo e si toglie | forma e stato di un chip modificabile; riga che va a capo o scorre a 1,3x; lettura di TalkBack ("Filtro data: ieri, 20 ottobre. Tocca per modificare"); il chip "Simili a" con la miniatura | P8 |
| **Selettore dell'ordine "Recenti · Pertinenti"** | scelta sopra i risultati, ricordata e sincronizzata (D48); in "Recenti" le intestazioni di periodo | aspetto del selettore e posto rispetto ai chip; come convive con le intestazioni di periodo e con il conteggio dei risultati | P8 |
| **Avviso di copertura** | solo sotto il 98%: "La ricerca per contenuto copre 12.300 media su 15.000" · "Perché?"; altri avvisi sopra i risultati (`SearchNotice`) | tono (informare, non allarmare), posto, convivenza con più avvisi insieme ("Nessun dispositivo analizza l'area comune", refuso corretto) | P8 |
| **Pagina Ricerca e modelli** | Impostazioni → Ricerca e modelli: ruolo Indicizzatore con misura e stima, lettura del testo, stato del calcolo e "Indicizza ora", modelli (stato, dimensione, sorgente, "Scarica ora", "Rimuovi"), spazio, aree senza indicizzatori, "Cancella le ricerche recenti" | ordine e peso delle sezioni; avanzamento di scaricamento e calcolo; un colore e un glifo per ogni stato dei modelli (assente, in coda, in scaricamento, in verifica, pronto, errore); il pannello di dettaglio del tablet | P8 |
| **Pagina di attivazione della lettura del testo** | testo in frasi brevi (cosa manda ML Kit a Google, mai foto né testo), "Attiva" e "Non ora"; poi "Non su questo dispositivo" e "Spegni"; avviso una tantum sugli altri dispositivi dell'account | tono (dire cosa esce senza spaventare né nascondere); i due pulsanti con lo stesso peso (nessuna spinta verso «Attiva»: è un'eccezione alla «nessuna telemetria»); leggibilità a 1,3x | P8 |
| **Evidenziazione e maniglie del testo dal vivo** | velo leggero sulle righe lette, parola selezionata, due maniglie con bersagli da 48 dp, barra "Copia · Seleziona tutto · Condividi testo", pulsante "Testo" nella barra del viewer e foglio "Testo nella foto" (`LiveTextState`) | colore e opacità del velo e della selezione nei due temi; aspetto delle maniglie; dove sta la barra senza coprire il testo; righe inclinate e zoom; convivenza con i controlli del viewer e con TalkBack | P12, G3 |
| **Animazione del soggetto che si stacca** | pressione prolungata fuori dal testo: il soggetto si solleva con un contorno luminoso e il resto si attenua; barra "Copia · Condividi · Salva come nuova foto" e interruttore "Contorno" (adesivo con bordo bianco); vibrazione leggera se non c'è un soggetto (`CutoutState`) | durata e curva, intensità del contorno, quanto attenuare il resto; il velo pulsante mentre il modello lavora; con "Rimuovi animazioni" niente animazione | P13, G3 |
| **Badge "Movimento" e animazione d'apertura** | badge "Movimento" (icona e scritta) nella barra in alto del viewer: un tocco riproduce il video intero, con l'audio; all'apertura di una foto in movimento un breve tratto muto di circa 1,2 s si ferma sulla foto con una dissolvenza di circa 200 ms (`MotionState`) | aspetto del badge e dei suoi stati (in riproduzione, in caricamento, «non disponibile ora»); dissolvenza senza lampo né salto d'inquadratura, più lunga sulle foto Ultra HDR; convivenza con le barre e con i segni di presenza | P14, G3 |
| **Interruttore "Animazione delle foto in movimento"** | nelle Impostazioni della Libreria, acceso di default, sincronizzato fra i dispositivi dell'utente; si somma a "Rimuovi animazioni" e al risparmio energetico, il badge funziona sempre | posto nella pagina e testo di spiegazione (dice che il badge resta); screenshot chiaro e scuro, telefono e tablet, testo a 1,3x | P14, G2 |
| **Filtro "Documenti" e voci del menu ⋮** | chip "Documenti" nel filtro rapido della Libreria; nel viewer "Trova simili", "Testo nella foto", "Ritaglia il soggetto" e "Riproduci il movimento" come voci del menu | posto del chip fra i filtri; ordine e glifi delle voci; azioni di TalkBack equivalenti | P8, P12, P13, P14 |

Per le stesse voci la Fase 6 non aggiunge componenti al catalogo né cambia la chrome, il vetro, la pillola o la cella (D36). Screenshot
di riferimento in `docs/screenshots/6-P8/` (Cerca, Ricerca e modelli, pagina di attivazione), `6-P12/`, `6-P13/` e `6-P14/` (chiaro e
scuro, telefono e tablet, testo a 1,3x).

### 12.13 Dubbi grafici della Fase 7 (22/10): da rifinire più avanti

La Fase 7 (`docs/fase7-progetto.md`, §1.5 e D32) consegna **stati e contratti** (`feature-albums/contract/AlbumScreens.kt`) e schermate
funzionali fatte **solo** con i componenti G2 esistenti (`GalleryShareSheetContent` e `GalleryBadge.Shared` così come sono). Il filone
grafico rifinisce **senza toccare la logica** né i contratti. Le voci da rifinire:

| Voce | Cosa fa la Fase 7 | Da rifinire |
|---|---|---|
| **Elenco e pagina degli album** | Raccolte → Album (i miei e i condivisi insieme, badge "Condiviso" e creatore), "Tutti gli album", pagina con ordine, copertina, strisce "In arrivo", "Nuove", "N file nuovi nella cartella" | copertine, densità dell'elenco, intestazione della pagina |
| **Editor delle regole** | regole proposte dal nome (periodo, luogo con raggio, descrizione, foto d'esempio, sorgenti, tipi), anteprima, omonimi, serie di giorni, "troppo larghe" | disposizione delle regole, controllo del raggio, anteprima |
| **"Suggerite" e "Da condividere"** | dubbi da accettare o escludere; per uno smart condiviso le foto nuove da condividere con un tocco | come si distinguono dagli elementi |
| **Foglio di condivisione** | conteggi, cartella, livello, nascosti («Lascia fuori» preselezionata), dichiarazione "I permessi li fa rispettare l'app", "Arriva dopo le prove" (D30) | gerarchia del testo, scelta del livello |
| **Permessi e chiusura** | foglio "Permessi" con i tre livelli; foglio "Smetti di condividere"/"Elimina l'album" con la **scelta per gli altri** (sparisce o copia personale, Q5, nessuna preselezione) e "Riporta nelle mie cartelle" | come presentare la scelta di Q5 e l'avviso sulle copie |
| **Proposte di viaggio** | Raccolte → Viaggi: viaggi ed eventi dal più recente, "Crea album", "Non mi interessa", spiegazione senza GPS | schede delle proposte |
| **Doppioni e pulizia guidata** | due schede "Identici" e "Simili", preselezione, riepilogo con i cestini | confronto delle copie |
| **"Modifica Raccolte"** | trascinamento delle sezioni e interruttori, azioni di TalkBack "Sposta su/giù" | maniglie e stato "nascosta" |

Per le stesse voci la Fase 7 non aggiunge componenti al catalogo né cambia la chrome, il vetro, la pillola o la cella (D32). Screenshot di
riferimento in `docs/screenshots/7-P8/`, `7-P10/`, `7-P11/` (chiaro e scuro, telefono e tablet, testo a 1,3x).

### 12.14 Dubbi grafici della Fase 8 (27/10): da rifinire più avanti

La Fase 8 (`docs/fase8-progetto.md`, §1.5 e D38) consegna **stati e contratti** (`feature-people/contract/PeopleScreens.kt` e
`SwitchScreens.kt`, `ViewerFaceChip` di `feature-viewer`) e schermate funzionali fatte **solo** con i componenti G2 esistenti. Il filone
grafico rifinisce **senza toccare la logica** né i contratti; la Fase 8 non modifica `core-designsystem`. Le voci da rifinire:

| Voce | Cosa fa la Fase 8 | Da rifinire |
|---|---|---|
| **Sezione Persone e "Altri volti"** | Raccolte → Persone: fino a 8 persone **con un nome** e "Tutte le persone"; gli altri gruppi in "Altri volti", a un tocco (Q2 (b)); da spenta la riga "Attiva riconoscimento dei volti"; primo calcolo con la percentuale; nota della recinzione ("per ora restano su questo dispositivo") | forma e dimensione delle copertine dei volti (ritagliate al momento), densità della griglia, riga "Altri volti" |
| **Pagina persona** | nome (o "Aggiungi un nome"), numero di foto, foto in ordine di tempo, azioni (Rinomina, Unisci, Dividi, Controlla le foto, Copertina, Nascondi, Dimentica), "Forse è anche…", "Crea album smart" | intestazione con la copertina, menu delle azioni |
| **Revisione dei volti** | griglia di volti per "Controlla le foto", "Dividi" e "Altri volti", selezione multipla, "Applica" | ritagli dei volti in griglia, stato selezionato |
| **Fogli di unione e divisione** | scelta delle persone da unire, scelta del nome da tenere con due nomi, conferma; proposte "È la stessa persona?" con Sì e No | confronto delle due persone, gerarchia del testo |
| **Riga "Persone" nelle info del viewer** | chip per volto (con nome, senza nome, "1 volto non riconoscibile") con "Chi è?", "Non è …", "Ignora questo volto" (G3) | chip con il ritaglio, foglio "Chi è?" |
| **Pagina di attivazione e avviso** | testo versionato (cosa fa, dove restano i dati, come si cancella, amici e bambini, niente attributi, modelli e licenze), requisiti, "Attiva"; avviso una tantum sugli altri dispositivi | leggibilità del testo lungo, requisiti non soddisfatti |
| **Foglio "Disattiva e cancella"** | cosa si cancella (persone con nome, album smart con persone, cronologia), scelta per gli album (nessuna preselezione con album), conferma; poi lo stato per dispositivo (in locale, sul NAS, chi ha confermato, chi manca con l'ultimo contatto) | stato per dispositivo, attese lunghe |
| **Chip "Persona" in Cerca** | chip con l'alternativa ("Natale" persona o festa; dal luogo o dalla data si torna alla persona), suggerimenti "Persone" a riposo in pillole da 48 dp e i nomi mentre si scrive, avviso «Sto ancora riconoscendo i volti: 60%», bottone «Mostra anche risultati meno probabili» (P10, `8-P10/cerca-persona*`) | chip con la piccola copertina, forma dell'avviso e delle pillole |
| **Regola "Persone" nell'editor degli album smart** | sezione dopo "Luogo": una riga per persona (nome, segno di chiusura a destra), «Tutte queste persone» / «Almeno una di loro», «Aggiungi persone» che apre un foglio con un interruttore per persona (e un campo «Cerca per nome» da nove persone); una riga dice «Le persone non sono attive su questo dispositivo» quando i volti sono spenti; due strisce nella pagina dell'album (volti spenti, persona non più riconosciuta) (P10, `8-P10/albums-*`) | scelta delle persone con il ritaglio del volto accanto al nome (oggi un'icona), foglio di scelta più ricco, forma delle strisce nuove |

Per le stesse voci la Fase 8 non aggiunge componenti al catalogo né cambia la chrome, il vetro, la pillola o la cella (D38). Screenshot di
riferimento in `docs/screenshots/8-P7/`, `8-P8/`, `8-P9/`, `8-P10/` (chiaro e scuro, telefono e tablet, testo a 1,3x).

### 12.15 Dubbi grafici della Fase 9 (27/10): da rifinire più avanti

La Fase 9 (`docs/fase9-progetto.md`, D34) consegna **stati e contratti** (`feature-memories/contract/MemoriesScreens.kt` e `MemoriesActions.kt`,
`feature-map/contract/MapScreens.kt` e `MapActions.kt`, `ViewerPlaceMap` di `feature-viewer`) e schermate funzionali fatte **solo** con i
componenti G2 esistenti; la mappa la disegna MapLibre con uno stile nostro. Il filone grafico rifinisce **senza toccare la logica** né i
contratti; la Fase 9 non modifica `core-designsystem`. Le voci da rifinire:

| Voce | Cosa fa la Fase 9 | Da rifinire |
|---|---|---|
| **Sezioni Ricordi e Luoghi delle Raccolte** | Ricordi: fino a 6 copertine con il titolo, "Tutti i ricordi", stato vuoto con il motivo; Luoghi (subito dopo Ricordi): fino a 8 luoghi con il numero di foto e "Apri la mappa" (D14, D30) | forma e dimensione delle copertine, titolo sulla foto o sotto, densità |
| **Pagina del ricordo** | titolo e sottotitolo (anni fa, giorni, luoghi), griglia degli elementi, "Riproduci", menu con "Mostra meno", "Nascondi questo ricordo", "Salva come album" | intestazione con la copertina, menu |
| **Presentazione** | foto e video brevi in fila, movimento lento sulle foto, passaggi semplici, musica (nessuna, un brano proprio o un brano del pacchetto libero, Q3), carta finale con "Salva come album" e "Condividi" (D13) | movimento, passaggi, carta finale, comandi sopra la foto |
| **Fogli "Mostra meno"** | "Mostra meno con questa persona", "Mai con questa persona", "Mai questi giorni" (un intervallo fino a 366 giorni); elenco delle scelte con "Annulla" in Impostazioni (D11, Q6 (a): nessun filtro automatico) | gerarchia delle scelte, elenco delle scelte |
| **Impostazioni → Ricordi e notifiche** | ricordi con le persone (sì/no), notifiche (accese di base, ora a passi di 15 minuti, frequenza: poche a settimana, al più una al giorno, solo anniversari, Q4), schermata di blocco (generica o titolo e foto), musica e pacchetto dei brani liberi come lo scaffale dei modelli | densità delle righe, scelta dell'ora, scaffale dei brani |
| **Notifica** | titolo e testo dal catalogo, immagine solo con "titolo e foto"; generica sulla schermata di blocco di base (D16, C152) | testo e immagine grande |
| **Mappa** | bolle con il numero e la copertina, griglia della zona sotto una certa densità, pannello del luogo, "Solo sul Wi-Fi", carta di base offline sempre presente, mappa online accesa di base con l'interruttore in Impostazioni e la nota breve (Q1 (c)), attribuzioni (D22, D24, D25) | stile della carta (colori chiaro e scuro, etichette), bolle, griglia, nota sulla privacy |
| **Regioni offline** | elenco delle regioni con lo stato, foglio di conferma con la stima, seconda conferma sui dati mobili (D26) | forma della stima e dello stato |
| **Mini-mappa del viewer** | nel pannello info, solo offline (carta di base e regioni), "Mostra sulla mappa" (D29) | dimensione, angoli, segnaposto |

Per le stesse voci la Fase 9 non aggiunge componenti al catalogo né cambia la chrome, il vetro, la pillola o la cella (D34). Screenshot di
riferimento nelle cartelle `docs/screenshots/9-P*/` dei pacchetti (chiaro e scuro, telefono e tablet, testo a 1,3x).

### 12.16 Dubbi grafici della Fase 10 (31/10): da rifinire più avanti

La Fase 10 (`docs/fase10-progetto.md` D38, §1.5) consegna **stati sigillati e contratti** (`WidgetUiState` di `feature-widget/contract/`,
`GalleryWindow` e `GalleryPanes` di `core-designsystem/.../adaptive/`, gli stati dei pannelli, delle finestre, del trascinamento e del
rilascio) e schermate funzionali fatte **solo** con i componenti G2 e il kit Glance dell'engine (`engine-widget`); la Fase 10 aggiunge a
`core-designsystem` **solo** file nuovi in `adaptive/`. Il filone grafico rifinisce **senza toccare la logica** né i contratti. **Ordine
(Q5 (a))**: la fase grafica viene dopo la Fase 10 e prima che la famiglia riceva l'app.

| Voce | Cosa fa la Fase 10 | Da rifinire |
|---|---|---|
| **Widget nelle tre misure** | piccola 2×2 (una foto o la copertina del ricordo con il titolo), larga 4×2 (copertina più tre foto, o quattro foto), grande 4×4 (copertina e sei foto); palette e superfici del kit, il segno "video", "Apri MyCloud Gallery" e "Configura MyCloud Gallery" come righe; anteprima disegnata nel selettore (D3, D10, E-W18) | proporzioni delle celle, angoli, titolo sopra la copertina, anteprima |
| **Pannelli** | Raccolte, Impostazioni a elenco e dettaglio da 840 dp; mappa (60%) e griglia della zona (40%); Libreria e viewer affiancati da 1200 dp solo con "Affianca" (griglia 40%, viewer 60%) (D13) | proporzioni, divisore, passaggio animato fra uno e due pannelli |
| **"Affianca" del viewer** | voce del menu del viewer, "Schermo intero", Esc e Indietro per tornare a finestra intera; la scelta si ricorda per profilo | dove sta la voce, come si vede lo stato affiancato |
| **Superfici piene a contrasto alto o con meno trasparenza** | il vetro diventa una superficie piena quando il sistema chiede più contrasto o meno trasparenza, anche nel widget (D26, E-AC5) | colori delle superfici piene, bordi, ombre |
| **Stati del rilascio** | "Questa versione è stata fermata" (pagina con Diagnostica ed esportazione) e l'avviso "Aggiorna MyCloud Gallery dal Pampa Store" con il messaggio del catalogo chiuso (D29, `ReleaseUiState`) | forma della pagina e dell'avviso |
| **Elenco delle bolle per TalkBack** | "Elenco dei luoghi in vista" con le bolle in ordine di numero (D23) | aspetto dell'elenco quando è visibile |
| **Fuoco visibile in DeX** | stato evidenziato al passaggio del puntatore, fuoco da tastiera su ogni elemento attivo (D15, D27) | anello del fuoco, stato evidenziato |
| **Trascinamento** | ombra con la miniatura locale e il conteggio, "Preparo…" oltre 300 ms, destinazioni evidenziate (D20, D21) | ombra, conteggio, evidenziazione delle destinazioni |

**La regola di D38**: le prove di accessibilità della Fase 10 (test sui nodi, controllo ATF sugli screenshot, testo 2,0x, contrasto AA nel
caso peggiore con le superfici piene, bersagli da 48 dp, movimento ridotto) **entrano nel "Fatto quando" della fase grafica**: una rifinitura
che le rompe non si chiude. Screenshot di riferimento nelle cartelle `docs/screenshots/10-P*/` dei pacchetti (chiaro e scuro, telefono e
tablet, testo a 1,0, 1,3 e 2,0).
