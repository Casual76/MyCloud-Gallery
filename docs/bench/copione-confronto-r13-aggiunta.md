# R13 · Aggiunta al punto 4, i sei blocchi

**Scritta il 20/12/2026, prima del cancello e di qualunque dato.** Completa `copione-confronto-r13.md`
(`bd257140b74d4b7ade4d9cd69afd45fec641cb93242c98c588435e61e425448f`), che resta com'è: il cancello non cambia. Vale per la sola seconda finestra e, come il
copione, dopo il via dell'engine non cambia più.

1. **Memoria sotto 1 GiB prima di un blocco.** Si aspetta **una volta sola 120 s**, senza letture, poi si rilegge. Se è ancora sotto, si chiude la finestra.
   Vale per ogni blocco e non conta come blocco rifatto: il blocco non è ancora partito e nessuno ha visto numeri.
2. **Servono tutti e sei i blocchi.** Se la finestra si chiude prima, l'esito è «non misurabile», anche con due coppie già finite: smettere prima o dopo non deve
   poter cambiare il risultato. `confronto.py` fa già così. I file dei blocchi finiti si tengono, ma non si uniscono a quelli di un altro giorno.
3. **Schermo.** Nei 90 s di riposo, e nei 120 s del punto 1, nessuno tocca il tablet. Prima della finestra l'engine legge `settings get system screen_off_timeout`.
   Sotto 180000 la finestra non si apre: come tenere acceso lo schermo lo decide Alessio. Il runner non cambia impostazioni. Se lo schermo si spegne lo stesso, la
   guardia ferma il blocco prima che parta e la finestra si chiude.
