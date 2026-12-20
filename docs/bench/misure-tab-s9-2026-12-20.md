# Galaxy Tab S9 · 20/12/2026 · Libreria, uscita dalla selezione (R11 e R12)

**Esito: M `9ac8cc18d` passa.** Nelle quattro uscite di R12 tutti i criteri sono rispettati, nessuno «al limite», e nessuno dei due osservatori vede una nuvola tagliata.
**Sulla fluidità non dice niente:** P non è stata installata, e il confronto è a parte ([copione](copione-confronto-r13.md)).

## Condizioni

- Tab S9 in verticale, Android 17, Libreria sintetica, debug M = `9ac8cc18d` (engine R38, `2f13ea06`). APK `c23c51db…`.
- R12: via alle 13:25, tablet libero alle 13:35:31. 26,1–26,5 °C, stato termico 0, batteria 89%, permessi 4 negati su 4. Runner mai fermato.
- Video, fotogrammi e rapporto sul PC, fuori dal repository. I numeri li ha misurati l'operatore con l'analisi approvata prima di registrare; qui sono stati riletti nelle
  uscite dello script. Ogni lettura è incerta di due fotogrammi.
- Notifiche e finestre estranee cercate in un fotogramma ogni 2,5 s, non in tutti: nessuna.

| Video | Fotogrammi | SHA-256 |
|---|---:|---|
| R12 chiaro | 2339 | `664bc4ee902656e21cdd8938e920a20dd3c7c2fc53565bf6c7e3e852f8ba7837` |
| R12 scuro | 2350 | `5f8d31de32d977ece85c94a0043ea167454289d33de8c05b1cda124a89b73f5e` |

## Le quattro uscite di R12

Tempi in ms da quando «Fine» comincia a svanire. Nell'ultima colonna la M del [19/12](misure-tab-s9-2026-12-19.md), `add0a9ad0`.

| | Chiaro 1 | Chiaro 2 | Scuro 1 | Scuro 2 | 19/12 |
|---|---:|---:|---:|---:|---:|
| «⋯» visibile | 16 | 9 | 17 | 16 | 83–100 |
| Spunta visibile | 134 | 150 | 142 | 142 | 375–400 |
| Nuvola visibile | 316 | 300 | 308 | 316 | 375–400 |
| Tasto staccato | 775 | 784 | 800 | 800 | 758–767 (solo chiaro) |

| Criterio, fissato prima | Chiaro 1 | Chiaro 2 | Scuro 1 | Scuro 2 |
|---|---:|---:|---:|---:|
| Capsula del tutto vuota, fotogrammi (massimo 2) | 0 | 0 | 0 | 0 |
| Spunta dopo il vetro, ms (0–100) | 26 | 33 | 34 | 17 |
| Nuvola dopo il vetro, ms (0–100) | 49 | 41 | 33 | 49 |
| Nuvola-bordo, px (minimo 5) | 13 | 14 | 12 | 13 |
| Larghezza della nuvola, px (46–57) | 51 | 50 | 51 | 51 |
| Terzo sinistro rispetto al resto (minimo 60%) | 100% | 98% | 97% | 97% |
| Riattacchi del tasto (0) | 0 | 0 | 0 | 0 |
| Calo massimo del collo, righe (massimo 45) | 20 | 21 | 25 | 23 |

## I fotogrammi guardati a occhio

Tredici, in ordine casuale: uno fra il 10% e il 25% del contrasto finale, più i tre prima di ogni nuvola. Operatore ed engine li hanno guardati senza conoscere l'uno il parere
dell'altro.

- **Nel fotogramma com'è** nessuno dei due vede una nuvola a cui manca un pezzo. In quattro la nuvola è tenue e intera; negli altri nove c'è solo una traccia appena percettibile.
- **Solo col contrasto aumentato** manca o si perde il lato sinistro: netto in uno (Chiaro 2, n. 1527), meno in altri due o tre. Per la regola fissata prima si scrive e non boccia.
- È la traccia all'1% che le icone tengono apposta per TalkBack prima che arrivi il vetro (`PresentAlpha`). Compare anche qualche fotogramma prima dei tredici.

## R11, la mattina: incompleto

Registrato solo il chiaro: il kit si è fermato dopo il primo video per un suo difetto (le righe `\r\n` di `adb shell` su Windows). Le due uscite rispettavano tutti i criteri:
«⋯» a 8–9 ms, spunta a 142, nuvola a 308–309, tasto staccato a 758–767. Non entrano nell'esito.

## Da sapere

- Per 1–2 fotogrammi «Fine» che svanisce e «⋯» sono sovrapposti, in tutte le uscite. Fuori dai criteri.
- I giudizi a occhio sono su fotogrammi fermi e ingranditi, non sul movimento a velocità reale.
- Il video va rifatto quando si adotta la R39: l'orologio delle icone ricalca quello dell'engine.
