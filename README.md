# Trova Telefono

App Android personale per ritrovare i propri dispositivi: tutti i telefoni e tablet dello
stesso **proprietario** condividono in background posizione, batteria e rete, e ognuno può
far **squillare** gli altri.

## Come funziona

- **Proprietario.** Sul primo dispositivo si crea un nuovo proprietario: l'app genera un
  segreto casuale (le "credenziali"), che identifica il gruppo e cifra tutti i dati.
- **Registrazione solo da vicino.** Un nuovo dispositivo entra nel gruppo solo se è sulla
  stessa rete locale di uno già registrato: su quest'ultimo si tocca **+**, compare un PIN di
  6 cifre, lo si digita sul nuovo. I due si trovano da soli (mDNS) e si scambiano le credenziali
  su un canale cifrato (ECDH P-256 + PIN). Con un PIN sbagliato la sessione si chiude.
  Va bene anche l'hotspot di uno dei due telefoni.
- **Sempre attivo.** Un servizio in primo piano (notifica fissa) parte all'avvio del telefono,
  invia lo stato ogni 2 minuti (configurabile) e resta in ascolto dei comandi. Un controllo
  periodico lo riavvia se il sistema lo chiude.
- **Posizione.** GPS/rete quando la localizzazione è accesa; se è spenta, posizione
  approssimata (città) dall'indirizzo IP pubblico. Ogni dispositivo indica la fonte e la precisione.
- **Squillo remoto.** Suona a tutto volume sul canale sveglia (anche in silenzioso) per un
  minuto, con pulsante **Ferma** nella notifica o **Stop** dall'altro dispositivo.
- **Privacy.** Il server (Firebase Realtime Database) vede solo testo cifrato con AES-256-GCM:
  nomi, posizioni e comandi sono leggibili solo dai dispositivi del proprietario.

## Scaricare l'APK

Ogni modifica viene compilata da GitHub Actions: scheda **Actions** › ultima esecuzione di
*Build APK* › artefatto **TrovaTelefono-apk** (contiene `TrovaTelefono.apk`). Va consentita
l'installazione da origini sconosciute.

## Preparare il server (una volta sola, gratis)

L'app usa un progetto Firebase tuo, sul piano gratuito Spark.

1. Vai su <https://console.firebase.google.com> e crea un progetto (Analytics non serve).
2. **Authentication** › Inizia › Metodo di accesso › **Anonimo** › Abilita.
3. **Realtime Database** › Crea database (es. regione Europa) › modalità bloccata. Nella
   scheda **Regole** incolla il contenuto di [`firebase/database.rules.json`](firebase/database.rules.json) e pubblica.
4. **Impostazioni progetto** › Le tue app › Aggiungi app **Android** con nome pacchetto
   `com.trovatelefono` › scarica **google-services.json** e copialo sul primo telefono.
5. Sul primo telefono: *Crea un nuovo proprietario* › *Carica google-services.json*.

Gli altri dispositivi ricevono la configurazione del server durante la registrazione: non serve
ripetere il passo 5. In alternativa si possono salvare i quattro valori come secret del
repository (`FIREBASE_API_KEY`, `FIREBASE_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_DB_URL`) e
l'APK nascerà già configurato.

## Primo avvio su ogni dispositivo

Concedi posizione **"Consenti sempre"**, notifiche e togli le limitazioni della batteria: la
schermata principale mostra cosa manca. Su Xiaomi, Huawei, Oppo, Samsung ecc. conviene anche
attivare l'avvio automatico e bloccare l'app tra le recenti, perché questi sistemi chiudono le
app in background in modo aggressivo.

## Limiti attuali

- A telefono **spento** nessuna app può funzionare: resta visibile l'ultima posizione inviata.
- La registrazione oggi avviene via **rete locale**; il Bluetooth è previsto come aggiunta.
- Con la localizzazione spenta, Android non permette di usare Wi-Fi o celle per la posizione:
  resta solo l'IP, preciso al livello di città (o meno, con la rete mobile).
- Chi ottiene le credenziali (es. un telefono registrato rubato) vede il gruppo: in quel caso si
  crea un nuovo proprietario e si registrano di nuovo i propri dispositivi.

## Struttura del codice

- `crypto/` segreto del proprietario, id del gruppo e cifratura AES-GCM
- `pairing/` protocollo di registrazione (logica pura, con test) e trasporto su rete locale (NSD + TCP)
- `backend/` modelli dei dati e sincronizzazione su Firebase Realtime Database
- `location/` lettura di posizione (GPS/rete/IP), batteria e rete
- `service/` servizio in primo piano, squillo, avvio automatico e watchdog
- `ui/` interfaccia in Jetpack Compose
