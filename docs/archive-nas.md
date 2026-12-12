# G-1 v1 — Importare una cartella NAS in Pampa Archive

Accordo D-78/Q-23 del 12 dicembre 2026. Gallery offre ad Archive i dati per **precompilare** la configurazione SMB.
Non apre connessioni al NAS per questa richiesta. L’utente sceglie in Archive se importare una cartella, può
correggere il nome utente e deve fornire la password. Archive controlla da sé la rete di casa e l’identità del server.

## Varianti e autorizzazione

| Variante | G (Gallery) | Unico client ammesso |
|---|---|---|
| Release | `dev.pampa.mycloudgallery` | `dev.pampa.archive` |
| Debug | `dev.pampa.mycloudgallery.debug` | `dev.pampa.archive.debug` |

- Autorità: `<G>.archive.nas`. Permesso dichiarato da Gallery: `<G>.permission.READ_NAS_CONFIGURATION`, livello `signature`.
  Archive dichiara `uses-permission` e la visibilità del solo pacchetto G per la propria variante.
- Il client verifica l’identità del provider prima della query. Il provider controlla a ogni lettura il pacchetto,
  l’UID Binder esclusivo e dello stesso utente Android, il permesso e il singolo certificato di firma attuale.
  Anche in debug serve la stessa firma. Nessuna variante incrociata, delega URI, scrittura o operazione su file.
- Gallery non aggiunge una ricerca di pacchetti: [Android rende visibile il client che accede al provider](https://developer.android.com/training/package-visibility/automatic).
- Si tratta di un’eccezione circoscritta a D32, non di un accesso per le altre app della famiglia Pampa.

## Lettura

Solo dal comando esplicito di importazione in Archive, fuori dal thread principale. Nessuna lettura all’avvio,
in background periodico o per decidere se mostrare il comando. Usare `ContentResolver.query` sull’URI esatto
`content://<G>.archive.nas/v1/shares`. Proiezione nulla oppure le quattro colonne seguenti in ordine.
Nessuna selezione, ordinamento, argomento, parametro URI o frammento. Chiudere il cursore subito dopo la lettura.

| Colonna TEXT | Contenuto |
|---|---|
| `server_name` | Nome informativo facoltativo, anche nullo. Non risolverlo come host. |
| `address` | IP letterale corrente, senza schema o porta. Solo SMB su porta 445. |
| `share` | Nome della singola condivisione, mai un percorso interno. |
| `username` | Utente NAS del profilo attivo. |

Una riga per share distinta, prima la privata e poi la comune se presenti. Nessun identificativo aggiuntivo.
I nomi delle share sono confrontati senza distinguere maiuscole e minuscole. Solo dati in memoria, mai
password, token, riferimenti al deposito delle credenziali, GUID del server, identificativi di famiglia o impronte di rete.

- **Cursore vuoto:** nessuna configurazione importabile, ad esempio nessuna share o porta non standard.
- **Non disponibile:** cursore nullo, provider assente, errore, chiamante non autorizzato, versione incompatibile,
  Gallery bloccata o non pronta, account non ancora leggibile, profilo incoerente o cambiato durante la lettura. Non proporre dati precedenti.
  Offrire l’inserimento manuale o un nuovo tentativo esplicito. Non aprire Gallery automaticamente.
- **Compatibilità:** modifiche incompatibili richiedono un nuovo percorso versionato. Nessun ripiego tra varianti.
  La beta privata `1.2.0-beta.01` preparata prima di G-1 non contiene questo provider.

Il tocco è responsabilità del client. Gallery non può verificare il gesto né ritirare una copia già consegnata.
Non registrare i valori nei log o nella diagnostica. Per le prove usare solo configurazioni sintetiche.
