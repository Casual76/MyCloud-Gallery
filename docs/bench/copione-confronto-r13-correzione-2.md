# R13 · Seconda correzione del copione, prima del cancello nuovo

**Scritta il 20/12/2026 nel pomeriggio, ancora senza nessun dato e senza che lo strumento sia mai partito.** Completa `copione-confronto-r13.md` (`bd257140…448f`),
l'aggiunta (`ba63752c…d158`) e la prima correzione (`0397312f5288117b808bd886f194cd3941d541bbd941cc82922033961f785efe`), che restano come sono. Dove dicono cose diverse vale questa. Dopo il prossimo via
dell'engine non cambia più niente.

Nasce dalla tabella dell'operatore, che confronta ogni valore preteso dai runner con una lettura vera del tablet.

## 1. Taratura: almeno 120 fotogrammi, non 200

- **Da dove veniva 200:** lo strumento rifiuta un `minimo` sotto 100, e `minimo` è la metà della taratura. Non era una soglia di qualità.
- **Perché cambia:** il 17/12 una serie su 192 ne aveva 199, ed era una prima andata di M, proprio il gesto della taratura. Il cancello deve provare lo strumento. Non deve fermarsi
  perché M disegna pochi fotogrammi: quella è la cosa da misurare.
- **Perché 120:** è la metà dei fotogrammi che lo schermo può mostrare nel gesto più corto ammesso (2 s a 120 Hz).
- **`minimo`:** il più piccolo dei due `fotogrammi`, diviso 2, arrotondato per difetto alla decina, **e mai sotto 100**. Da 200 in su il risultato è quello di prima.
- Durata fra 2000 e 5000 ms e ritardo fino a 50 ms non cambiano.

## 2. Alla fine della prima finestra, una prova delle installazioni

Il comando `install -r` e la build P non si sono mai visti coi controlli di questi runner. Senza questa prova si scoprirebbe un valore sbagliato solo nella finestra lunga.

- **Quando:** solo a cancello passato, con `minimo.json` già salvato, e solo se resta il tempo per il ripristino.
- **Che cosa:** `install -r` di P sopra M, poi di M sopra P. Dopo ognuna si leggono `Success`, byte, stato e motivo della compilazione, i 4 permessi e i marcatori; si apre l'app e si
  controlla che davanti ci sia la Libreria.
- **Nessun gesto, nessuna lettura di fluidità, nessuno strumento:** su P e su M non si impara niente che riguardi l'esito.
- **Non fa parte del cancello.** Se un valore è diverso si salva e si va al ripristino. Il cancello resta passato, e i runner si correggono prima della seconda finestra, con impronte
  nuove e un nuovo sì dell'engine.

## 3. Seconda finestra: fino a 90 minuti, se Alessio dice di sì

Durata prevista 45 minuti. La stima prudente, con un blocco rifatto, è 73:36; con una sola attesa per la memoria passa i 75, e una finestra chiusa a metà vale «non misurabile».
Il limite è 90 minuti se Alessio li concede, altrimenti restano 75. Lo porta il via dell'engine, che può dire solo 75 o 90, e dopo il via non si cambia.

Tutto il resto non cambia.
