# Galaxy Tab S9 · 18/12/2026 · Libreria a griglia ferma

**Esito: non misurabile in questa finestra.** I 96 gesti sono validi, ma solo una coppia su tre supera
il controllo sulla pressione di memoria. Non si può concludere che la nuova versione sia più fluida.

## Condizioni

- Tab S9 verticale, 1600 × 2560, 340 dpi, 120 Hz, testo 1×, da sinistra a destra. Libreria sintetica:
  100.000 elementi, Giorni, Tutto, Quadrata. Dati grezzi, video e rapporto sul PC, fuori dal repository.
- Debug R38, compilazione riportata come `verify` in tutti i blocchi. P = `33a1c7e6c`, tasto nella capsula;
  M = `60ccd3afc`, tasto staccato a griglia ferma. Ordine M1 P1 · P2 M2 · M3 P3.
- Per blocco un riscaldamento scartato, poi otto andate (quattro strisciate) e otto ritorni (cinque).
  Per ogni gesto `gfxinfo` comprende **anche i tre secondi successivi**: la nascita avviene lì.
  Non confrontare le percentuali con quelle del [17/12](misure-tab-s9-2026-12-17.md).
- Regole fissate prima: 2–5 s per gesto, memoria disponibile almeno 1 GiB prima e dopo, stato termico 0,
  almeno 5 giri validi su 8 per gesto. Esclusione della coppia se, sulle mediane dei delta in andata,
  uno dei due contatori di memoria supera il doppio dell'altro blocco **e** lo scarto supera 500.
  Almeno due coppie valide, stesso segno e mediana degli scarti di almeno 5 punti in andata per decidere.

## Mediane per blocco

| Blocco | Nascita % in ritardo | p90 ms | p99 ms | Rientro % in ritardo | p90 ms | p99 ms | Δ pswpin | Δ pgmajfault |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| M1 | 24,47 | 24 | 44 | 22,83 | 27 | 44 | 1231,5 | 1287 |
| P1 | 40,04 | 29 | 59 | 29,67 | 28,5 | 50,5 | 532 | 583 |
| P2 | 38,31 | 28,5 | 61 | 28,47 | 29 | 50,5 | 350 | 417,5 |
| M2 | 26,60 | 24,5 | 52,5 | 23,93 | 28 | 48 | 183 | 180,5 |
| M3 | 27,31 | 25 | 50,5 | 24,91 | 29 | 50,5 | 1166 | 1294,5 |
| P3 | 39,68 | 30,5 | 61 | 30,06 | 29,5 | 48 | 196,5 | 205,5 |

Escluse M1/P1 e M3/P3 per entrambi i contatori. Memoria minima 1.074.112 kB, stato termico 0,
gesti da 2.413 a 3.294 ms. Nessun arresto imprevisto. Rimossa solo la debug, verificati i pacchetti finali.

## Cosa mostrano i video di M

Il tasto si stacca dopo l'arresto della griglia e si riunisce alla capsula. Entrando in selezione
scorre accanto a «Fine» senza perdere il collegamento. Non ci sono lampi di tono o sovrapposizioni fra
«Fine» e i tre puntini. **Uscendo** resta una capsula vuota per circa 0,2 s e poi la nuvola si vede
sul bordo del vetro non ancora aperto: a 17,203 e 17,219 s nel chiaro; a 16,619, 16,636, 16,652 e
16,661 s nello scuro. Nel prossimo collaudo controllare questi due difetti prima di interpretare i tempi.
