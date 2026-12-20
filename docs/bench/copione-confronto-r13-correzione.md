# R13 · Correzione del copione dopo il primo cancello

**Scritta il 20/12/2026, dopo il cancello delle 14:40 e ancora senza nessun dato.** Completa `copione-confronto-r13.md`
(`bd257140b74d4b7ade4d9cd69afd45fec641cb93242c98c588435e61e425448f`) e la sua aggiunta
(`ba63752c4bbeb4473f7c77f86176bc3740f727a7d12eca46f6e856ced061d158`), che restano come sono. Dove dicono cose diverse vale questa. Dopo il prossimo via
dell'engine non cambia più niente.

## Che cosa è successo

Il cancello si è fermato alle 14:42, prima di `prova`: M risultava compilata `run-from-apk`, il copione chiede `verify`. **Errore del copione, non di M né dello
strumento.** Il 17 e il 18/12 `verify` compariva solo perché dopo ogni installazione si lanciava `cmd package compile -m speed -f`. Il copione di R13 non ha più quel
comando, ma ne pretendeva ancora l'effetto.

Sul Tab S9 una build di debug appena installata resta `run-from-apk`, motivo `unknown`: M alle 14:42, le preparazioni del 17 e del 18/12, e un'altra app di prova riletta
dall'engine dopo più di tre ore. Aspettare non serve.

Lo strumento dei gesti è stato installato e tolto, mai lanciato. Nessuno ha visto numeri, quindi questa correzione non può favorire né P né M.

## Che cosa cambia

1. **Compilazione: conta che sia uguale, non che sia `verify`.** Niente `cmd package compile`, in nessuna delle due finestre.
   - **Cancello:** M deve risultare `run-from-apk`, motivo `unknown`. Si rilegge dopo la taratura e dev'essere ancora così. Un altro stato, prima o dopo, ferma il cancello.
   - **Sei blocchi:** lo stesso stato e lo stesso motivo si pretendono da P e da M in tutti e sei, letti **prima** di aprire l'app e riletti **dopo** la fine del blocco.
     Se prima è diverso il blocco non parte e la finestra si chiude. Se è cambiato durante, il blocco non vale e segue la regola dei blocchi non finiti.
   - Nessuna lettura durante un blocco, come sempre.
2. **Un cancello nuovo, uno solo.** Il punto 3 esclude un secondo tentativo per non poter riprovare finché va bene. Qui lo strumento non è mai partito, quindi non c'è un
   esito da migliorare. Il cancello nuovo vale come il primo: se non passa, per qualunque motivo, la seconda finestra non si apre. Un altro tentativo lo decide solo Alessio.
3. **Prima del prossimo via, ogni guardia va confrontata con una lettura vera.** Per ogni valore che i runner pretendono dal tablet si indica il file già sul PC in cui quel
   valore si è visto, nella stessa condizione. Dove non c'è si scrive «mai visto». Finora tre fermi su tre (`\r\n`, campi Samsung, `verify`) venivano da un valore
   preteso e mai confrontato.

## Che cosa va scritto nel rapporto

- I numeri **non si confrontano** con quelli del 17 e del 18/12, anche per lo stato di compilazione, oltre che per le strisciate diverse.
- Con `run-from-apk` le classi si verificano la prima volta che servono, quindi il primo giro di ogni blocco può essere più lento. Vale per P e per M, e l'esito usa le
  mediane su otto giri; resta una condizione della build di debug.

Tutto il resto non cambia: file, ordine dei blocchi, regole dell'esito, `minimo`, 75 minuti per la seconda finestra, ripristino.
