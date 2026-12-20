# R13 · Confronto di fluidità P/M sulla Libreria, coi gesti fatti dal tablet

**Scritto il 20/12/2026, prima di qualunque dato; seconda stesura dopo le obiezioni dell'engine, ancora senza dati.** Dopo il via dell'engine qui non
cambia più niente: se serve cambiare, si ferma tutto e si riscrive.

- **Domanda:** il tasto che si stacca dalla capsula (M) costa fluidità rispetto al tasto che si apre dentro la capsula (P)?
- **Dove:** Galaxy Tab S9 in verticale, solo `dev.pampa.mycloudgallery.debug`, utente 0, dati sintetici. MyCloud vero non si tocca.
- **Due finestre separate, ognuna col suo via scritto dell'engine:** prima il cancello (`ENGINE-2012-R13-CANCELLO`, circa 15 minuti), poi i sei blocchi
  (`ENGINE-2012-R13-CONFRONTO`), solo se il cancello passa. In mezzo il tablet torna libero. Niente parte senza le impronte approvate da MyCloud Gallery.
- **Sì di Alessio allo strumento dei gesti (20/12):** vale perché i video di M sono passati, dopo che l'engine ha letto tutto, solo sulla Gallery di prova,
  con lo strumento disinstallato alla fine.

## 1. I file

| File | Byte | SHA-256 |
|---|---:|---|
| P, `mg-P-33a1c7e6c.apk` | 342269718 | `aee5b7bacb120ea5ba7cd9375b41da11a2014f51bcc2d4d0bdc077a16bc314ee` |
| M, `mg-M-9ac8cc18d.apk` | 364150605 | `c23c51dbdde5549e6dc15afcd3dcd286ba4b549f7519976f8f0d9634eb559af5` |
| Strumento, `gesti.apk` (sorgenti al commit `a3daa0624`) | 20883 | `56a20df19e3f672382e8a1910675436504a376f7feaf6fa12b0259f5583b884c` |

Lo strumento `0f8d1d96…` (commit `e472549f8`) **non si usa**: si fermerebbe alla prima guardia, perché in `dumpsys input` Samsung aggiunge tre campi che non
conosceva. Ha lo stesso numero di byte di quello nuovo: si distinguono solo dall'impronta.

Tutti con il certificato di debug `f95bf6c3858e4730f4fe9d46a0958a4c3083d568ab67bc5c649d5336277ed1fe`. Le M di prima hanno lo stesso numero di byte: si riconoscono solo
dall'impronta, quindi **l'impronta dell'APK si controlla sul PC prima di ogni installazione**.

L'esito lo calcola `tools/bench/gesti/confronto.py`, con le regole del punto 5. Nessuno legge le percentuali prima che i sei blocchi siano finiti.

## 2. Prima di cominciare

Vale per tutte e due le finestre.

1. **Il PC può lavorare.** I gesti nascono sul tablet, i tempi e i fotogrammi li conta il tablet, e un gesto in ritardo di oltre 50 ms si scarta da solo: dal PC
   passa solo testo. Nessuno però usa `adb` verso questo tablet o riavvia il server `adb` fino alla fine.
2. Tablet libero, nessuno lo usa fino alla fine. Batteria sopra il 30%, stato termico 0.
3. «Non disturbare» acceso per tutta la durata. Il sì dato per R12 non vale qui: lo chiede l'engine ad Alessio.
4. Si leggono e si salvano `settings get system accelerometer_rotation` e `user_rotation`, e da `dumpsys input` le righe sui tocchi in corso dello schermo 0.
5. Guardie, memoria e stato iniziale come in R12.
6. **Istantanee solo col comando `screenshot` di agent-device.** `device_screenshot` accende una trasmissione che poi codifica lo schermo durante i blocchi.

## 3. Prima finestra, il cancello: solo M, circa 15 minuti

1. Si installa M. Permessi negati, Libreria sintetica da 100.000 elementi, Giorni, Tutto, Quadrata, come nei confronti del 17 e del 18/12.
2. Si installa lo strumento (`adb install --user 0 gesti.apk`).
3. Si controlla con un'istantanea che davanti ci sia la Libreria della debug, poi **`prova`**, che non tocca lo schermo:

   ```bash
   G=dev.pampa.mycloudgallery.debug.test/dev.pampa.mycloudgallery.gesti.Gesti
   adb -s R52X50DKRBW shell am instrument -w -r --user 0 -e byte 364150605 -e modo prova $G > prova.txt
   ```

   Deve finire con `INSTRUMENTATION_RESULT: esito=FINITO`. Con `FERMO …` si va al ripristino: è la prima volta che lo strumento gira su un tablet vero, e una
   lettura di Android 17 potrebbe avere una forma diversa da quella attesa. Il messaggio dice quale.
4. **`taratura`**, che tocca lo schermo:

   ```bash
   adb -s R52X50DKRBW shell am instrument -w -r --user 0 -e byte 364150605 -e modo taratura $G > taratura.txt
   ```

   Passa solo se finisce con `FINITO` e, in **tutte e due** le righe `TARATURA`: `durata_ms` fra 2000 e 5000, `ritardo_evento_max_ms` fino a 50, `fotogrammi` almeno
   200. Poi un'istantanea: davanti c'è ancora la Libreria.
5. **`minimo`** si calcola così, senza scegliere: il più piccolo dei due `fotogrammi`, diviso 2, arrotondato per difetto alla decina. Vale per tutti e sei i blocchi,
   anche se si fanno un altro giorno.
6. Ripristino (punto 6) e rapporto, comunque sia andata.

Se il cancello non passa non c'è un secondo tentativo, e la seconda finestra non si apre.

## 4. Seconda finestra, i sei blocchi

**Preparazione.** Si installano M e lo strumento e si mette la Libreria nello stato del punto 3.1. Questa installazione non conta per nessun blocco. Poi una `prova`, che
deve finire con `FINITO`. La taratura non si rifà.

Ordine fisso: **M1 P1 · P2 M2 · M3 P3.** Per ogni blocco:

1. **Si reinstalla la build, prima di tutti e sei i blocchi**, M1 compreso e anche se è la stessa di prima, sempre con lo stesso comando:

   ```bash
   adb -s R52X50DKRBW install -r --user 0 <apk della build>
   ```

   `-r` tiene dati, permessi e Libreria, e dà a ogni blocco un APK appena scritto: così nessuno dei sei parte a caldo. Mai disinstallare fra un blocco e l'altro. Si
   rileggono dimensione installata e compilazione (`verify`, uguale in tutti).
2. App aperta sulla Libreria, stato del punto 3.1, poi **90 s di riposo** senza letture: il 18/12 due coppie su tre sono saltate per la memoria.
3. Istantanea: davanti c'è la Libreria. Memoria disponibile almeno 1 GiB, termico 0, **zero server di trasmissione sul tablet** (`scrcpy`). Se ce n'è uno aperto da noi
   si ferma e si ricomincia dal punto 2; se è di altri non si tocca e si chiude la finestra.
4. Il blocco, senza leggere altro dal tablet finché non finisce:

   ```bash
   adb -s R52X50DKRBW shell am instrument -w -r --user 0 -e byte <byte della build> -e modo blocco -e nome <M1…P3> -e minimo <minimo> $G > <M1…P3>.txt
   ```

5. Istantanea: davanti c'è ancora la Libreria.

**Un blocco che non finisce** (`FERMO …`, oppure niente `esito=`) non vale. **In tutta la finestra se ne può rifare uno solo, una volta**, da capo e senza guardare i
numeri; l'uscita fermata si tiene come `<nome>-nullo.txt`. Al secondo, si chiude. Un blocco finito non si rifà mai, qualunque cosa dica.

**Si ferma tutto subito** con: notifica, chiamata o un'altra app davanti; batteria al 20%; termico diverso da 0 due volte di fila; tempo finito.

**Se cadono cavo o `adb` durante un blocco**, il dito può restare giù per il sistema. Nessun gesto da `adb`: è fuori dal sì di Alessio. Si disinstallano strumento e
debug (tolta la finestra, sotto quel dito non c'è più niente) e si rileggono in `dumpsys input` le righe salvate al punto 2.4. Se resta un tocco si scrive
all'engine e non si fa altro.

## 5. Le regole dell'esito

Sono quelle del 18/12, dentro `confronto.py`:

- **Giro buono:** gesto fra 2 e 5 s, memoria almeno 1 GiB prima e dopo, termico 0, nessun evento in ritardo di oltre 50 ms, fotogrammi da `minimo` in su.
- **Blocco buono:** almeno 5 giri buoni su 8 in andata e 5 in ritorno.
- **Coppia esclusa:** sulle mediane dell'andata, `pswpin` o `pgmajfault` di una build supera il doppio dell'altra **e** lo scarto supera 500.
- **Servono almeno 2 coppie valide**, altrimenti «non misurabile».
- **Differenza vera:** stesso segno in tutte le coppie valide **e** mediana degli scarti di almeno 5 punti di «Janky frames» in andata. Altrimenti «non distinguibili».

| Esito | Che cosa succede |
|---|---|
| M migliore, o non distinguibili | M resta la forma della Libreria. Se portarla su altre schermate lo decide Alessio |
| M peggiore | La forma torna in lavorazione e non si estende |
| Non misurabile | Nessuna conclusione. Un'altra finestra solo se Alessio ridà il tablet |

I numeri valgono solo fra questi sei blocchi: build di debug, e strisciate diverse da quelle del 17 e del 18/12.

## 6. Ripristino

1. Si disinstallano **tutti e due**, `dev.pampa.mycloudgallery.debug.test` e `dev.pampa.mycloudgallery.debug`, e si verifica che pacchetti e cartelle non ci siano più.
2. Si rileggono `accelerometer_rotation` e `user_rotation`: se sono cambiati si scrive all'engine, non si correggono a mano.
3. Chiusura della sessione e del server come in R12.

## 7. Che cosa arriva a MyCloud Gallery

`prova.txt`, `taratura.txt`, i sei file dei blocchi (e quello nullo, se c'è) con le loro impronte, l'uscita di `confronto.py`, e le condizioni: orari, temperatura, memoria,
batteria, righe `ATTESE`, fermi e notifiche.
