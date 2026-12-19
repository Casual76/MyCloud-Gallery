# Galaxy Tab S9 · 19/12/2026 · Libreria, uscita dalla selezione

**Esito dei video: la nuvola non è più tagliata, ma la capsula resta vuota dopo «Fine».** La correzione torna in lavorazione.
**Esito della fluidità: nessuno.** Il confronto non è cominciato, quindi non dice niente né su M né su P.

## Condizioni

- Tab S9, Libreria sintetica, debug M = `add0a9ad0` (engine R38, `2f13ea06`). P = `33a1c7e6c` non è mai stata installata.
- Kit R10 (cartella `r10b`), una finestra sola. Tablet libero dalle 20:54:03 CET, stato iniziale ripristinato.
- 25,5–25,8 °C, stato termico 0, memoria minima letta 1.304.480 kB (non letta durante i video). Trasmissione dello schermo attiva
  per tutta la prova. Permessi: 4 negati su 4 alla prima lettura.
- Video, fotogrammi e rapporto sul PC, fuori dal repository. I numeri qui sotto li ha misurati l'operatore sui fotogrammi.

## Cosa mostrano i video di M

Un'icona conta come visibile dal 10% del suo contrasto finale. Ogni estremo è incerto di uno o due fotogrammi.

| Uscita con «Fine» | Del tutto vuota | Poi solo «⋯» | Totale senza nuvola né spunta |
|---|---:|---:|---:|
| Chiaro 1 | 5 fotogrammi, 74 ms | 300 ms | 374 ms |
| Chiaro 2 | 5 fotogrammi, 75 ms | 292 ms | 367 ms |
| Scuro 1 | 5 fotogrammi, 75 ms | 301 ms | 376 ms |
| Scuro 2 | 5 fotogrammi, 66 ms | 300 ms | 366 ms |

La nuvola è intera in tutti i fotogrammi. Collo e stacco del tasto sono continui.

| Dal primo fotogramma in cui «Fine» svanisce | Chiaro 1 | Scuro 1 |
|---|---:|---:|
| «Fine» sotto il 10% | 9 ms | 25 ms |
| «⋯» sopra il 10% | 83 ms | 100 ms |
| Il vetro copre tutta la spunta | 117 ms | 126 ms |
| Il vetro copre tutta la nuvola | 259 ms | 258 ms |
| Spunta e nuvola sopra il 10% | 383 ms | 400 ms |

**Causa, nel nostro codice:** i comandi entrano tutti nella stessa composizione, ma `GalleryChromeSwap` teneva nascoste spunta e nuvola per 400 ms
fissi, qualunque fosse la loro posizione. Il vetro le copriva 124–270 ms prima. L'engine, letto il codice, concorda: non è un suo difetto.

## Perché il confronto non è partito

- **Taratura:** andata 6,125 s e ritorno 7,250 s, contro i 2–5 s fissati prima. Fuori dalla finestra il copione chiude, senza secondo tentativo.
- Il comando `batch` di agent-device allunga il gesto di 0,9–1,0 s in media per strisciata. Dove vada quel tempo non si sa: i totali sono
  l'unico dato salvato.
- **Allargare la finestra non basta.** Con una strisciata ogni 1,5 s circa la griglia può fermarsi in mezzo al gesto, e al tasto bastano
  166–200 ms di quiete per nascere. Sarebbe un gesto diverso da quello del 17 e del 18/12 (2,4–3,3 s). È una deduzione, non una misura.
