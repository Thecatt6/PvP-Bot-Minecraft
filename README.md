# Auto Attacco + Bot che gioca come te (mod Fabric, lato client)

| Tasto | Funzione |
|---|---|
| **K** | Auto attacco semplice: colpisce il mob più vicino a portata |
| **J** | Avvia/ferma la **registrazione** di come giochi |
| **B** | Accende/spegne il **bot**: una rete neurale allenata sulle tue registrazioni gioca al posto tuo |

I tasti si cambiano in Opzioni > Controlli > Auto Attacco.

**PvP solo in locale.** Il bot attacca i giocatori solo in singleplayer, in LAN o su un server
con indirizzo locale (localhost, 127.x, 192.168.x, 10.x, 172.16-31.x); altrove attacca solo i mob.
Non colpisce mai
compagni di squadra, i tuoi animali, villager, mob con targhetta. Un blocco di sicurezza
annulla qualsiasi attacco del bot verso chi non è un bersaglio permesso.

---

## 1. Compilare la mod

Ti serve **Java 25 (JDK)** (es. https://adoptium.net).

1. Apri un terminale in questa cartella.
2. Windows: `gradlew.bat build` — Mac/Linux: `./gradlew build`
3. Copia `build/libs/autoattacco-1.0.0.jar` in `.minecraft/mods`, insieme a **Fabric API**.

Il progetto è per **Minecraft 26.3**. Per 26.1/26.2 cambia `minecraft_version` e
`fabric_api_version` in `gradle.properties` (valori su https://fabricmc.net/develop).

## 2. Registrare come giochi (funziona su qualsiasi server)

Premi **J**, gioca, premi **J** di nuovo. I file vanno in `.minecraft/autoattacco/dati/`
e restano solo sul tuo PC. Menu aperti, morte e modalità spettatore non vengono registrati.
I tick controllati dal bot sono esclusi da `dati`; con **G** registri invece le tue correzioni manuali.

**Cosa viene registrato, 20 volte al secondo:**
- tasti: WASD, salto, scatto, accovacciarsi;
- **ogni clic** sinistro e destro, anche a vuoto e più clic nello stesso tick (quindi i CPS veri);
- quando **tieni premuto** sinistro (scavare) e destro (mangiare, scudo, arco, piazzare in serie);
- lo **slot** della hotbar scelto (e quindi ogni cambio di oggetto) e **che tipo di oggetto** c'è in
  ogni slot e in mano (spada, ascia, canna, arco, perla, pozione, cibo, scudo, blocchi...),
  così il bot impara "prendo la canna" anche se la sposti di slot;
- lo stato degli oggetti: canna lanciata, avversario agganciato, distanza dell'amo, arco teso
  o cibo/scudo in uso e da quanti tick;
- il movimento del mouse;
- ogni **colpo a segno**, su mob o giocatore, e a che altezza lo hai colpito;
- la situazione: vita, mob e **avversari** vicini (posizione, velocità, vita, se ti guardano,
  se stanno usando un oggetto, se sono stati appena colpiti), il bersaglio più vicino al mirino,
  i blocchi attorno, cosa hai in mano;
- la **memoria corta**: le tue ultime 5 azioni e da quanti tick hai colpito o sei stato colpito
  (così la rete vede i ritmi: strafe, combo, W-tap, jump reset).

Nella sottocartella `dati/fotogrammi/` viene creato anche un CSV per sessione, con una riga per ogni
chiamata di aggiornamento del mouse: tick associato, indice del fotogramma, tempo trascorso in
nanosecondi e delta di yaw/pitch. Sono inclusi anche i fotogrammi senza movimento. Il CSV principale
resta invariato e continua a essere quello usato dai trainer esistenti.

**Consigli:** per il PvP registra contro avversari diversi, non sempre lo stesso.
Tieni gli oggetti sempre negli stessi slot (spada in 1, blocchi in 2–3...).
Con 3 ore di PvP la rete ha abbastanza dati per somigliarti davvero.

## 3. Allenare la rete (sul PC, con Python 3.11+)

```
cd allenamento
python -m pip install -r requirements.txt
python allena.py --dati "PERCORSO/.minecraft/autoattacco/dati" --uscita "PERCORSO/.minecraft/autoattacco/modello.json"
```

Su Windows `PERCORSO/.minecraft` di solito è `%APPDATA%\.minecraft`.
Le registrazioni fatte con una versione diversa della mod vengono saltate.

I trainer riservano le sessioni più recenti per la validazione, senza dividere lo stesso incontro
fra allenamento e validazione. Con una sola sessione usano la coda e lasciano un margine di cinque tick.
Per misurare il risultato finale, tieni altre due o tre registrazioni fuori da `dati` dall'inizio.

Puoi allenare anche la rete dedicata alla mira, da mettere accanto a `modello.json`:

```bash
python allena_mira.py --dati "PERCORSO/.minecraft/autoattacco/dati" --uscita "PERCORSO/.minecraft/autoattacco/mira.json"
```

Se le registrazioni includono i CSV in `dati/fotogrammi/`, l'allenamento salva anche una curva temporale
per yaw e pitch: il bot distribuisce i passi del mouse nei fotogrammi seguendo il tuo ritmo in
combattimento. Le registrazioni distinguono Smooth Camera; servono almeno 20 tick con movimento per asse
e modalità. Se i campioni specifici sono pochi, usa il profilo generico o la distribuzione lineare.

Alla fine vedi:
- quanto spesso fai ogni azione vs quanto la sceglie la rete;
- CPS medi in combattimento, colpi a segno, cambi di slot al minuto;
- due **profili di mira**, uno **contro i mob** e uno **PvP**: quanto correggi la mira a ogni tick,
  quanto veloce giri al massimo (picchi da teletrasporto esclusi) e a che altezza colpisci.
  Il bersaglio usato è quello **più vicino al mirino**, non l'ultimo colpito.
  Servono almeno ~200 tick (10 secondi) di combattimento per tipo.

Opzioni utili: `--epoche 80` (allena più a lungo), `--nascosti 512` (rete più grande, se hai molte ore di dati).

### Rete con memoria (GRU)

Di base `allena.py` allena una **GRU**: una rete che si porta dietro una memoria da un tick all'altro,
invece di vedere solo le ultime 5 azioni. Così può imparare ritmi più lunghi (combo, strafe che durano
secondi, come si muove l'avversario da un po'). Com'è fatta: strato denso → GRU → strato denso che
guarda insieme l'istante attuale e la memoria → uscite (le stesse di prima, mira MDN compresa).

- Si allena su finestre di `--sequenza 64` tick consecutivi (3,2 s); i primi `--riscaldamento 16`
  servono solo a riempire la memoria e non contano nell'errore.
- È più lenta da allenare della rete densa (qualche minuto per epoca su CPU, molto meno con una GPU).
- In gioco la memoria si azzera quando accendi il bot e quando muori. Il messaggio di accensione
  dice "rete GRU" se il modello ha la memoria.
- `--rete densa` allena la rete di prima. La mod legge tutti e due i tipi; le versioni vecchie della mod
  non leggono i modelli GRU e lo dicono all'accensione.
- `valuta.py` funziona con tutti e due i tipi.

### Perché la rete non vede i tuoi ultimi tasti né la tua velocità

Di base `allena.py` nasconde alla rete i tasti, i clic e gli slot dei 5 tick prima, e anche la tua velocità,
lo scatto e l'accovacciato (`ingressi_nascosti` nel modello: la mod e `valuta.py` li mettono al valore medio).
Sono tutti "effetti" di quello che hai appena fatto. Se la rete li vede impara la scorciatoia "rifaccio quello che
ho appena fatto", che nelle tue registrazioni indovina quasi sempre perché tieni i tasti a lungo. In partita però il
bot si blocca su quello che ha iniziato: nelle prove andava indietro il 91% del tempo fra 3 e 12 blocchi, faceva strafe
quasi solo a sinistra e smetteva di cliccare se una raffica non partiva. La fluidità dei tasti tenuti la danno la
persistenza calibrata da `valuta.py --calibra-tasti` e la memoria della GRU.

- `--nascondi-azioni 0 --vedi-velocita` torna al comportamento vecchio.
- Le registrazioni restano compatibili: cambiano solo l'allenamento e il modello.
- Dopo aver riallenato rilancia sempre le calibrazioni di `valuta.py` (vedi sotto): quelle vecchie non valgono più.

### Regole di tattica PvP 1.8 (RegolePvP.java)

Con un avversario permesso (PvP solo in locale) visibile entro 12 blocchi, tasti, clic e slot li decidono delle
regole con i numeri misurati sulle tue partite (`allenamento/misura_stile.py` e `misura_ritmi.py`); la **mira resta
alla rete** (il tuo stile di mouse). Oltre i 12 blocchi, o senza avversario, decide tutto la rete come prima.

- Canna: la lancia tra 5,3 e 8,6 blocchi (tua mediana 6,8) se sta guardando l'avversario, la ritira dopo 8-12 tick,
  non la rilancia prima di 11-25 tick, poi torna alla spada.
- Clic: a raffica ogni 3-4 tick (come te) con l'avversario entro 3,4-4,8 blocchi e la spada in mano.
- Strafe (entro 6 blocchi): tratti di 4-16 tick, alternando i lati con qualche pausa, un po' più a sinistra,
  quasi sempre con W. Scatto tenuto il 93% del tempo.
- W-tap: dopo il 12% dei colpi lascia W 3 tick dopo, per 5 tick.
- Mangiare, salto, protezione da lava/burroni e mira restano come prima.

Dal **menu (shift destro)** scegli: bot acceso/spento, modalità "Rete + regole" o "Solo rete" (come prima delle
regole), e combattimento "1.8" (clic a raffica) o "moderno" (clic solo con la ricarica dell'attacco quasi piena).
Le scelte restano salvate in `.minecraft/autoattacco/impostazioni.properties`. Per provarlo in locale con il combattimento 1.8 serve un server o
un mondo con le regole di combattimento del 1.8 (per esempio una mod o un plugin che toglie la ricarica).

### Hotbar mescolata: la rete sceglie l'oggetto, non il numero dello slot

Se in tutte le tue registrazioni la canna sta nello slot 3, la rete impara "per la canna premo il 3": spostandola
in un altro slot il bot non la prendeva più. Per questo `allena.py` in allenamento scambia a caso l'ordine degli
slot (contenuto, slot in mano e slot scelto si spostano insieme), e così la rete impara a cercare la canna, la
spada o il cibo ovunque siano. `--hotbar-fissa` torna al comportamento vecchio. Serve riallenare il modello.

Per provare una variante che **non vede lo slot attualmente selezionato né l'oggetto in mano**, aggiungi
`--nascondi-hotbar-attuale` ad `allena.py`: la rete deve basarsi sul contenuto dei singoli slot. È sperimentale;
con le registrazioni disponibili ha migliorato le scelte della canna, ma ha ridotto precisione di mira e frequenza
dei clic nella prova su sessioni escluse dall'allenamento. Tieni il modello normale come riferimento e confrontali
con `-PconfrontoArena=hotbar` prima di usare la variante.

### Clic a vuoto

Senza nessun bersaglio entro 6 blocchi e con il mirino sul nulla, il bot lascia passare solo il 5% dei clic
sinistri che vuole la rete (`CLIC_A_VUOTO` in `BotNeurale.java`, uguale in `valuta.py`). Tu il 95% dei clic li fai
con l'avversario entro 6 blocchi; la rete da 6 a 12 blocchi cliccava 15-20 volte più di te.

### Valutare e calibrare con il simulatore

Per misurare un modello già allenato, usa le registrazioni tenute da parte senza opzioni di calibrazione:

```bash
python valuta.py --modello modello.json --sessione test/A.csv test/B.csv
```

Il simulatore riproduce le osservazioni registrate e confronta mira, pause e frequenza dei comandi.
Lo slot corrente e l'oggetto in mano seguono le scelte del bot. Per i tasti opposti applica la stessa precedenza del client.
Il riepilogo della hotbar distingue il passaggio alla canna, il ritorno a un altro oggetto e il ritorno allo slot precedente dopo un solo tick.
Per verificare le reazioni di Minecraft, il movimento e i risultati del combattimento serve l'arena locale.

Se vuoi calibrare, usa un gruppo di registrazioni distinto da quello di prova. Le opzioni di
calibrazione scrivono direttamente nel modello:

```
python valuta.py --modello modello.json --sessione A.csv B.csv C.csv --calibra --calibra-tasti --calibra-clic --calibra-mira
```

- `--calibra`: la "mano" (variazione dei movimenti e quanto spesso il mouse resta fermo). Di base il bot copia anche
  le tue pause col mouse in combattimento (`MAI_FERMO_IN_COMBATTIMENTO = false` in `BotNeurale.java`, `MAI_FERMO` in
  `valuta.py`: tienili uguali). Con `true` il "mouse fermo" si calibra solo fuori dal combattimento, perché prima la
  calibrazione compensava fermando il mouse da lontano, e il bot da lontano si girava poco.
- `--calibra-tasti`: per ogni tasto tenuto, e ora anche per lo **slot**, quanto resta com'era da un tick all'altro.
- `--calibra-clic`: quanto clicca col sinistro in combattimento. Ogni allenamento della GRU esce un po' diverso
  e alcune reti cliccano molto meno di te (in una prova 69 clic al minuto contro 105).
- `--calibra-mira`: la spinta verso il bersaglio (sotto) e, a parte, quella verso l'avversario **oltre 6 blocchi**
  (`correzione_mira_lontano`): senza, da lontano il bot non teneva l'avversario nel mirino e quindi non usava la canna.
  Vale solo verso bersagli permessi. `valuta.py` ora stampa anche una sezione "DA LONTANO".

### Mele d'oro

`allena.py` misura con quanta vita mangi (`profilo_mangiare`), contando solo le mangiate finite: spesso inizi a
vita piena e smetti dopo pochi tick, e il bot copiava anche quello. Il bot non prende e non mangia cibo sopra il
65° percentile della vita delle tue mangiate finite (circa 14/20 nei tuoi dati: un quarto delle mangiate che
finisci le inizi a vita piena, e con un percentile più alto il limite sparirebbe) (salvo fame così bassa da non poter scattare). Prima mangiava
le mele quasi a vita piena. `--mangia-sotto 50` lo fa mangiare solo quando è più ferito, `--mangia-sotto 100` toglie il limite. Quando la rete sceglierebbe la mela ma non è il momento, prende lo slot migliore senza cibo.

### Correzione della mira

Da sola la rete tende a restare indietro rispetto all'avversario, sempre dallo stesso lato. Con
`python valuta.py --modello modello.json --sessione ... --calibra-mira` il simulatore cerca, per asse,
la piccola spinta verso il bersaglio con cui il bot sbaglia **quanto sbagli tu** (non meno), e la salva nel
modello (`correzione_mira_oriz`, `correzione_mira_vert`). Vale solo quando mira la rete, non con arco,
lanci o spleef; nel diario quei tick hanno `fonte_mira` con "+correzione". Il diario ora ha anche
`errore_oriz`, `errore_vert`, `gira_oriz`, `gira_vert`, per controllare la mira in partita.

Il **GCD fix** converte yaw e pitch in passi interi del mouse secondo la sensibilità di Minecraft.
Anche con la rotazione fluida ogni fotogramma applica passi interi. Le correzioni inferiori a un passo
si accumulano tra i tick. Con **Smooth Camera** i delta del bot passano nel filtro `SmoothDouble` di Minecraft,
insieme all'eventuale movimento manuale; il bot compensa il filtro per conservare la curva temporale pianificata.
Poi ripristina lo stato del filtro calcolato dal solo input manuale, così il movimento del bot non riappare
nei fotogrammi successivi come inerzia artificiale.
Senza Smooth Camera, quando usi un mirino in prima persona applica il GCD ridotto previsto dal gioco.
A contatto con il mob bersaglio, il bot tiene la direzione se il raggio del
mirino attraversa la hitbox. Se la perde, corregge verso un punto vicino al mirino dentro la hitbox.
Una sovrapposizione laterale dei corpi non blocca il riaggancio; lo yaw resta fermo solo quando gli occhi
sono sopra l'impronta orizzontale del mob, dove la direzione orizzontale è ambigua.

**Mira stabile** è disattivata di base. Nei confronti in arena il filtro riduce alcuni picchi per fotogramma,
ma non ha ancora dimostrato un vantaggio costante su vittorie e danno; anche i tick col bersaglio nel mirino
cambiano tra i blocchi di semi. Limita la partenza e le inversioni dei giri decisi dalla rete; resta disponibile
dal menu del bot o impostando `mira_stabile=true` in `regole_ottimali.properties`. Se hai già un file di
configurazione, il suo valore salvato prevale sul nuovo valore iniziale: imposta `mira_stabile=false` per
provare il comportamento predefinito aggiornato.

### Allenare sulla GPU

Se hai una scheda NVIDIA, `allena.py` la usa da solo (all'inizio scrive "Alleno sulla GPU: ...").
Serve PyTorch con CUDA, perché `pip install torch` su Windows installa la versione solo CPU:

```
pip install torch --index-url https://download.pytorch.org/whl/cu128
python -c "import torch; print(torch.cuda.is_available())"
```

L'ultimo comando deve stampare `True`. Con la GPU puoi permetterti reti e sequenze più grandi,
per esempio `--nascosti 512 --sequenza 128 --riscaldamento 32`, e lotti più grandi (`--lotto 2048`).
`--dispositivo cpu` forza la CPU. I dati stanno tutti nella memoria della scheda:
circa 0,5 GB ogni 100 minuti di registrazioni.

## 4. Far giocare il bot

Premi **B**. Il messaggio di accensione dice "PvP attivo (server locale)" oppure "solo mob (server non locale)".

- Clic e tenute passano dagli stessi tasti del gioco, quindi Minecraft li tratta come clic veri:
  ricarica dell'attacco, colpi a vuoto, piazzare, mangiare, scudo.
- Vicino a un bersaglio, con spada/ascia/mano vuota, mira con il tuo profilo (PvP se è un giocatore,
  mob altrimenti); con canna, arco, perle ecc. mira come ha imparato la rete;
  lontano gira la visuale come ha imparato la rete.
- Non cammina verso lava o burroni (salvo accovacciato, per i ponti). Con `FERMATI_A_VITA_BASSA = true`
  si ferma anche sotto 3 cuori (di base è spento).

Mentre gioca, il bot salva le sue partite in `.minecraft/autoattacco/dati_bot/`, nello stesso formato
delle tue registrazioni (osservazioni, azioni, colpi). `allena.py` non legge quella cartella: serve a
capire in quali situazioni il bot si comporta diversamente da te. Si spegne con `REGISTRA_PARTITE_BOT`.

Le regole sono in cima a `BotNeurale.java` (`CAMPIONA`, `VITA_MINIMA`, `MIRA_DA_PROFILO`,
`PROTEZIONE_LAVA_E_BURRONI`...).

## 5. Correggere il bot (tasto G)

Il bot ha imparato dalle tue partite, quindi conosce solo le situazioni in cui ti trovi tu. Quando sbaglia
finisce in situazioni che non ha mai visto e lì sbaglia ancora di più. Le correzioni gli insegnano cosa
fare proprio in quei momenti.

1. Accendi il bot con **B**.
2. Quando fa qualcosa di sbagliato, **premi G una volta**: il bot molla tasti e mouse e giochi tu.
   I tasti che stavi già tenendo premuti vanno ripremuti.
3. Correggi per qualche secondo e **premi di nuovo G**: il bot riprende da lì. A schermo vedi quante
   correzioni hai fatto e quanti secondi in tutto. Se muori la correzione si chiude e il bot riprende da solo;
   se apri un menu (inventario) resti in controllo e la correzione riparte quando lo chiudi.

Ogni correzione finisce in `.minecraft/autoattacco/correzioni/`: i 3 secondi prima di G (giocava il
bot, servono solo come contesto) e i tick in cui hai giocato tu. Il blocco di sicurezza resta attivo
anche mentre correggi.

Consigli: intervieni appena vedi che sta andando nella direzione sbagliata; correzioni brevi (2–5 s);
correggi solo gli errori chiari; gioca come giochi davvero.

Per usarle, copia la cartella `correzioni` accanto a `dati` (o passa `--correzioni CARTELLA`) e riallena:
`allena.py` le trova da solo e scrive quante ne ha caricate. Un tick di correzione conta 3 volte un tick
normale (`--peso-correzioni`). Conviene lavorare a giri: 20–30 minuti di correzioni, riallenamento,
di nuovo correzioni con il bot nuovo (che sbaglia in modo diverso).

## PvP stile 1.8 sul client Fabric 26.3

Nel menu con **Shift destro** scegli **Regole ottimali** e **Combattimento 1.8**. Usa **Hit select** per aspettare che il bersaglio sia di nuovo vulnerabile. Nel mondo singleplayer privato, quando il bot è acceso, il server integrato rende istantanea la ricarica dell'arma per tutti i duellanti. La modifica è temporanea e viene tolta quando spegni il bot o passi a Moderno.

| Tecnica | Comportamento del preset |
|---|---|
| Mira, primo colpo e distanza | La rete segue il bersaglio. Il bot attacca con l'arma selezionata e il mirino sul giocatore. Con Hit select attivo, usa il timer del danno come indicazione della prossima finestra. |
| Strafe e combo | Il bot recupera distanza e direzione prima di spostarsi di lato. Conserva spazio quando il rivale è ancora nella finestra di danno. |
| W-tap e S-tap | Il reset di scatto parte dopo un colpo del bot confermato dal server, finché il rivale resta in portata. L'S-tap può arretrare quando i giocatori sono molto vicini. |
| Jump reset | L'opzione di salto reattivo interviene quando il bot viene colpito a terra. |
| Canna, proiettili e cure | Le regole esistenti gestiscono canna e cibo in base al kit. L'amo usa la fisica di Minecraft 26.3. |
| Blockhit e critici | 1.8 aveva la parata con spada. Una caduta utile può portare il bot a tentare un colpo critico. Il motore 26.3 calcola il danno, il rinculo e l’esito di questi colpi. |

Con **Spazio nel duello classico**, il bot smette di avanzare quando è molto vicino all'avversario
e fa un passo indietro se gli finisce addosso. La regola si applica ai duelli classici nel mondo
singleplayer privato.

Con **Mira in apertura**, le modalità Regole ottimali e Rete + ottimali aiutano la rete a portare il mirino
sull'avversario nei duelli classici privati. L'aiuto termina al primo colpo a segno oppure dopo
18 tick dall'acquisizione del bersaglio. Il tempo di reazione e le condizioni del clic restano quelli
del preset. L'opzione è attiva di base e si può spegnere dal menu o con `mira_apertura=false`.

In **Regole ottimali**, **Clic sincronizzato** ricontrolla il bersaglio del duello privato quando
Minecraft legge i tasti. Scarta l'intenzione se il mirino si è spostato e dà precedenza ai clic
manuali, al cambio di slot e ai comandi del bot. Per spegnerlo usa il menu o `clic_sincrono=false`.

La ricarica dell'arma e la finestra di immunità dopo un danno sono due meccaniche distinte. La ricarica è arrivata con 1.9. Dopo un colpo, la finestra di danno può ancora accettare parte di un colpo più forte. [Note di Mojang sulla Combat Update](https://bugs.mojang.com/api/issue-attachment-get?attachmentId=248394) · [Danno in 1.8](https://rocco.dev/blog/minecraft-pvp-damage/) · [Parata con spada](https://minecraft.wiki/w/Sword_blocking) · [Storia del rinculo](https://minecraft.wiki/w/Knockback_(mechanic)) · [Tecniche PvP](https://minecraftpvpwiki.com/wiki/pvp-techniques)

Per il confronto in arena lancia questo comando dalla cartella `codice`. Usa il modello e le regole del pacchetto, gli stessi tre avversari automatici per entrambe le versioni e la salute calcolata dal server. Il terminale indica il percorso di `arena-duelli-classico.csv` nella riga `ARENA_REPORT`.

```bash
bash gradlew runClientGameTest -PcoppieArena=12
```

Il CSV riporta le rotazioni per tick e per fotogramma. Il test usa tre stili automatici non reattivi e la
modalità Solo regole: è un confronto di regressione, non una stima del risultato contro persone o di altri
profili di gioco. Le metriche `*_gradi_tick` descrivono i cambi di direzione fra tick; quelle `*_frame`
descrivono gli scatti fra fotogrammi. `frame_in_movimento_percento`
conta i fotogrammi con una rotazione del bot, mentre i percentili `frame_nonzero` considerano solo i
fotogrammi in cui quell'asse si è mosso. Leggile insieme alla quota di tick con l'avversario nel mirino
e al danno inflitto: una mira più fluida deve mantenere o migliorare la precisione.

Per confrontare **Mira stabile** con la mira originale mantenendo la stessa tattica, aggiungi
`-PconfrontoMiraArena=true`. Trovi i risultati in `arena-confronto-mira.csv`, con il 95° percentile
della variazione della rotazione fra tick consecutivi per ciascun asse.

Per confrontare **Spazio nel duello classico**, usa `-PconfrontoDistanzaArena=true`. Il report
`arena-confronto-distanza.csv` include il tick del primo danno inflitto e ricevuto, e i tick
entro 1,4 blocchi dagli occhi del bot alla hitbox avversaria.

Per confrontare **Mira in apertura**, usa `-PconfrontoArena=apertura`. Il report
`arena-confronto-apertura.csv` include anche il primo tick del client con l'avversario nel mirino.

Per confrontare **Clic sincronizzato**, usa `-PconfrontoArena=clic`. In
`arena-confronto-clic.csv` trovi le intenzioni, i clic inviati e i tentativi scartati al controllo del
mirino. Puoi cambiare il seme delle decisioni del bot con `-PsemeArena=20261220`. Ogni coppia usa
lo stesso seme per entrambe le versioni.

Per confrontare la **hotbar di due reti** in modalità **Solo rete**, indica una cartella locale con
`modello.json` come riferimento, `modello-candidato.json` come candidato e i file condivisi
`mira.json` e `regole_ottimali.properties`.

```bash
bash gradlew runClientGameTest -PconfrontoArena=hotbar -PmodelliArena=/percorso/modelli -PcoppieArena=6
```

Il bot parte con la spada nello slot 1 e la canna nello slot 2. Il report `arena-confronto-hotbar.csv`
include i cambi di slot, i tick con la canna in mano e i lanci della canna rilevati dal server.

## Limiti onesti

- La mira copia le tue **statistiche** (velocità, precisione, tremolio, altezza), non la tua mano
  movimento per movimento.
- La rete vede l'istante attuale più 5 tick di memoria e i blocchi vicini, non lo schermo:
  copia abitudini e ritmi, non strategie lunghe né costruzioni intere.
- Le vecchie registrazioni di PrismaAC non sono nel formato della mod: servono registrazioni nuove con J.

## Licenza

MIT, vedi il file `LICENSE`.

## Impostazioni della mira

Apri Shift destro e seleziona Mira. Aiuti alla mira controlla le correzioni automatiche. Fluidità tra tick regola il filtro della rotazione. Ripristina applica i valori aggiornati della scheda.

Per confrontare il movimento con un CSV locale di U, esegui il test con `-Pinseguimento=true -PtracciaArena=/percorso/duello.csv -PmodelliArena=/percorso/modelli`. La cartella deve contenere i modelli e `prima.properties`. Il replay usa il movimento orizzontale relativo e omette attacchi, dislivelli e rinculo.
