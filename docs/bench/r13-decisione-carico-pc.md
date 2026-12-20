# R13 · Il PC ha lavorato durante i sei blocchi: decisione presa al buio

**Scritta il 20/12/2026 alle 17:36, a finestra ancora aperta.** Nessuno ha letto percentuali: né MyCloud Gallery, né l'engine, né l'operatore, che lancia `esito` solo a tablet
libero. Dopo questa riga la decisione non cambia, qualunque sia l'esito.

## Il fatto

Durante la finestra, sul PC di Alessio hanno girato prove Gradle di un'altra app (Fluidify), che non era stata avvisata. Ora locale del PC e picco di memoria:
17:07:29–17:10:17 (2,2 GB), 17:10:37–17:12:54 (2,2), 17:21:15–17:23:58 (2,2), 17:24:14–17:25:36 (2,0), 17:25:37–17:29:10 (2,4), 17:29:37–17:34:01 (2,9). Al massimo due processi di
lavoro per corsa. Nessun comando `adb` e niente sul tablet. Ferme dalle 17:34:01.

## La decisione

**I blocchi restano tutti validi. Non si esclude niente.**

1. **Il copione lo permetteva già, prima dei dati** (punto 2.1): «Il PC può lavorare. I gesti nascono sul tablet, i tempi e i fotogrammi li conta il tablet».
2. **Il tempo del PC non entra in nessun numero dell'esito.** Riletto il codice (`Gesti.java`): durante una serie di gesti lo strumento non scrive righe e non aspetta il PC. Gesti,
   `gfxinfo`, memoria, temperatura e ritardi nascono e si leggono sul tablet. Al PC arriva solo testo, fra un giro e l'altro.
3. **Dove il PC può arrivare:** installazioni, istantanee e attese più lunghe, quindi qualche secondo di riposo in più prima di un blocco. Se questo cambiasse memoria, temperatura o
   ritardi, lo vedrebbero le regole che ci sono già, uguali per P e per M: memoria almeno 1 GiB, termico 0, ritardo fino a 50 ms, coppia esclusa per `pswpin` e `pgmajfault`.

## Che cosa non si farà

- Nessun ricalcolo senza i blocchi coperti da quelle corse, nemmeno «per vedere»: scegliere un sottoinsieme dopo i dati è proprio ciò che il copione vieta.
- Se la finestra si è chiusa prima dei sei blocchi, anche per colpa di installazioni lente, l'esito è «non misurabile».

Nel rapporto vanno gli orari qui sopra, accanto a quelli dei blocchi.
