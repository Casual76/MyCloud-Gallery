# Misure sul Galaxy Tab S9 — 16/12/2026 (Wave C: scorrimento, tre build a confronto)

> Dispositivo: Galaxy Tab S9 in verticale (1600 × 2560), 120 Hz durante il gesto. Variante **debug** (compilazione `verify`
> in tutti i blocchi), Libreria sintetica da 100.000 elementi, Giorni / Quadrata / Tutto. Solo `adb`, senza scrcpy.
> Metrica: `dumpsys gfxinfo`, non `actual_frame_timeline_slice`: i numeri valgono **solo per il confronto fra queste
> build** e non si confrontano con le misure Macrobenchmark (`README.md` §2-bis).
> Righe grezze del giro normale: `misure-tab-s9-2026-12-16.csv`. Framestats e catture restano fuori dal repository.

## 1. Le build

| Sigla | Commit | Engine | Che cos'è |
|---|---|---|---|
| A | `9d6c7cfd` (10/12) | R36 | il riferimento |
| C | `fed32007e` | R38 | Wave A |
| B | `b6a6b1e0` | R38 | Wave C, con la ricerca ripetuta corretta |
| R | `0eb2925f` | R38 | Wave B, prima della correzione |

A → C contiene **sia** il passaggio dell'engine da R36 a R38 **sia** la nostra Wave A: i due effetti non si separano.

## 2. Metodo

- Ordine A C B · B C A · A C B, stesso gesto in pixel e in durata (6 scorrimenti da 450 ms), tre giri misurati per blocco
  dopo il riscaldamento. In coda una sola coppia R → B.
- **Criterio scritto prima delle misure:** due build sono diverse se la differenza di «Janky frames» ha lo stesso segno in
  tutte e tre le terne **e** la mediana delle tre differenze è di almeno 5 punti.
- Giro non valido con `MemAvailable` sotto 1,5 GiB prima o dopo, o con stato termico ≥ 1.
- **Regole aggiunte a sessione iniziata**, dopo aver visto i numeri di A1–A2 e prima delle ripetizioni: ogni blocco caduto per
  memoria si rifà una volta sola; si parte da almeno 1.800.000 kB, uguale per tutte le build. È servito solo per A2 (A2r).

## 3. Giro normale

| «Janky frames» | Terna 1 | Terna 2 | Terna 3 | Mediana |
|---|---|---|---|---|
| C − A | +4,56 | +2,54 | +2,17 | +2,54 |
| **B − A** | **+4,46** | **+5,06** | **+3,41** | **+4,46** |
| B − C | −0,10 | +2,52 | +1,24 | +1,24 |

Mediane per build: A 34,81%, C 38,84%, B 39,27%. P90: 26, 25 e 26 ms. Non validi 4 giri su 36, tutti per memoria.

**Esito secondo il criterio: B non si distingue da A.** Wave C si chiude.

## 4. Che cosa il criterio non dice

- **B − A ha sempre lo stesso segno** e sta 0,54 punti sotto la soglia. «Non distinguibili» non vuol dire uguali.
- **Il thread dell'interfaccia è più lento in C e in B.** Fotogrammi con «Slow UI thread»: A 26,1%, C 38,8%, B 38,8%;
  B − A +13,3 / +12,6 / +11,6. Anche «Janky frames (legacy)» va nella stessa direzione (B − A +10,6 / +10,0 / +11,7). Sono
  letture fatte **dopo**, fuori dal criterio: indicano un costo vero nato fra il 10/12 e la Wave A, non lo quantificano per
  l'app pubblicata. B e C sono pari, quindi Wave B e Wave C non ne aggiungono altro.
- **Il lavoro sembra in buona parte spostato, più che aggiunto.** Mediane di tutti i 9 giri per build (A2r al posto di A2):

  | | A | C | B |
  |---|---|---|---|
  | Slow UI thread | 26,1% | 38,8% | 38,7% |
  | Slow issue draw commands (*) | 21,6% | 3,6% | 3,6% |
  | p50 / p90 / p95 / p99 (ms) | 18 / 26 / 31 / 48 | 18 / 25 / 30 / 44 | 18 / 26 / 32 / 46 |
  | Fotogrammi disegnati | 474 | 451 | 448 |
  | Vsync persi | 64 | 78 | 81 |

  (*) Riga calcolata dal thread dell'engine sui file grezzi, che stanno solo sul PC; le altre sono ricalcolate dal CSV.

  La durata dei fotogrammi è la stessa: meno lavoro sul thread di disegno, di più su quello dell'interfaccia. **Non è però del
  tutto neutro:** con lo stesso gesto C e B disegnano circa il 5% di fotogrammi in meno e perdono più vsync. Anche questa
  è una lettura fatta dopo: la causa la cerca l'engine con la sua app di esempio in release.
- **La correzione della ricerca ripetuta non si vede nei fotogrammi:** R → B 41,25% → 41,50%, «Slow UI thread» 41,1% → 41,0%.
  È una coppia sola. La correzione resta giusta per il lavoro risparmiato, ma non è lei ad aver cambiato i numeri.
- **Il 49% del collaudo di oggi non si ripete.** La stessa build, stasera, dà il 41,25%. A pranzo c'erano 366 MB liberi e scrcpy
  acceso: buona parte di quel peggioramento veniva dalle condizioni.
- **A contro il 10/12:** 34,81% contro 26,6%. Il tablet di stasera era più lento di quello del 10/12.

## 5. Maniglia dello scorrimento rapido

Nessuna conclusione: 21 giri su 23 non validi per memoria, e in 8 il gesto non ha preso la maniglia perché dopo un salto la
griglia non tornava del tutto ai più recenti. Per rifarla servono più memoria libera e un ritorno certo all'inizio.

## 6. Da fare

- **La parte dell'engine ha già risposta** (misura del thread dell'engine, 16/12 22:18–22:33, app di esempio ottimizzata sullo
  stesso tablet, criterio scritto prima, 30 corse valide su 30): la R38 non costa più della R36.1. Scorrimento di foto,
  R36.1 → R38: «Slow UI thread» 2,40% → 2,46%, fotogrammi 894 → 893. Le sue scene non sono la nostra griglia e il nostro
  riferimento A usa la R36, non la R36.1.
- Restano quindi due spiegazioni: la build **debug** oppure la **nostra Wave A**.
- Dopo l'adozione della R39, misurare A e la build corrente in `benchmarkRelease` con Macrobenchmark: dice se il costo del
  thread dell'interfaccia resta nell'app vera. Se resta, si guarda prima la Wave A.
