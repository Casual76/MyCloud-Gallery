# Misure sul Galaxy Tab S9 — 17/12/2026 (il tasto dei recenti nasce dalla capsula)

> Dispositivo: Galaxy Tab S9 in verticale (1600 × 2560), 120 Hz. Variante **debug** (compilazione `verify` in tutti i blocchi), engine R38,
> Libreria sintetica da 100.000 elementi, Giorni / Quadrata / Tutto. Solo `adb`. Metrica: `dumpsys gfxinfo`: i numeri valgono **solo per il
> confronto fra queste due build**. Righe grezze, framestats e video restano fuori dal repository.

## 1. Le build e il metodo

| Sigla | Commit | Che cos'è |
|---|---|---|
| P | `33a1c7e6c` | il tasto si apre dentro la capsula |
| M | `2cb3146c5` | il tasto nasce dalla capsula col vetro dell'engine, **mentre la griglia scorre** |

- Ordine M1 P1 · P2 M2 · M3 P3. Per blocco 8 andate (`nascita`: 4 scorrimenti da 450 ms più 1,2 s) e 8 ritorni (`rientro`).
- **Criteri scritti prima delle misure:** differenza vera con lo stesso segno in tutte le coppie valide **e** mediana di almeno 5 punti di «Janky
  frames» in `nascita`. Giro non valido con `MemAvailable` sotto 1,0 GiB o stato termico ≥ 1. Coppia non valida se la mediana per giro di `pswpin` o
  `pgmajfault` è oltre il doppio fra P e M e la distanza supera 500. Almeno 2 coppie valide.

## 2. Risultati (mediane di 8 giri su 8)

| Blocco | nascita % | p90 ms | p99 ms | rientro % | p90 ms | p99 ms | Δ`pswpin` | Δ`pgmajfault` |
|---|---|---|---|---|---|---|---|---|
| M1 | 49,50 | 33 | 61 | 34,92 | 32 | 53 | 97,5 | 100,5 |
| P1 | 42,11 | 30 | 53 | 31,25 | 30 | 50,5 | 170 | 177 |
| P2 | 42,91 | 30,5 | 53 | 30,09 | 29 | 53 | 102 | 104,5 |
| M2 | 45,80 | 33 | 65 | 34,20 | 32 | 48 | **697** | **849** |
| M3 | 47,78 | 34 | 59 | 33,68 | 31 | 53 | 111,5 | 122 |
| P3 | 43,99 | 31,5 | 59 | 30,96 | 29,5 | 50,5 | 296 | 301,5 |

| M − P | Coppia 1 | Coppia 2 (esclusa) | Coppia 3 | Coppie valide | Tutte e tre |
|---|---|---|---|---|---|
| nascita, punti | +7,39 | +2,89 | +3,79 | **+5,59** | +3,79 |
| rientro, punti | +3,67 | +4,11 | +2,72 | +3,19 | +3,67 |

- **Lettura:** la regola dice differenza vera, quindi la nascita durante lo scorrimento si cambia. Il margine è stretto (0,59 punti sopra la soglia,
  col minimo di coppie): con tutte e tre sarebbe «non distinguibili». Il segno è lo stesso in tutte e tre, nei due gesti.
- **Coppia 2 esclusa** per pressione di memoria in M2. Durante M2 è anche arrivata una notifica.
- **Condizioni:** termico 0, 25,7–26,8 °C, `MemAvailable` minima 1,05 GiB, 96 giri validi su 96.
- **Primo M1 nullo** e rifatto da capo: un errore nel lancio impediva agli scorrimenti di arrivare all'app (0 fotogrammi). La colonna dei millisecondi
  si riavvolgeva (la shell del tablet conta a 32 bit): corretta in una copia dello script, la stessa per tutti i blocchi.

## 3. Che cosa si vede nei video (solo M, chiaro e scuro)

- Il tasto esce col collo di vetro e rientra allo stesso modo; scorrendo, le altre icone restano ferme; niente lampi di tono; il testo a sinistra non lo
  tocca. Entrando in selezione rientra dopo 0,41–0,43 s senza mai staccarsi dalla capsula; la capsula rimbalza al massimo di 8 dp a destra.
- **Difetto, corretto dopo:** uscendo dalla selezione le icone compaiono tagliate dal bordo della capsula (16,74–16,96 s nel chiaro, 17,12–17,32
  nello scuro) e «Fine» si sovrappone ai tre puntini.
- Nel chiaro il vetro va verso il bianco a ogni viaggio: è la «luce del viaggio» dell'engine, voluta.
- **Non visto:** titoli più lunghi e foto quasi bianche o quasi nere (le foto finte hanno toni medi).
