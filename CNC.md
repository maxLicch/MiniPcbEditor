# Modulo CNC (GRBL 1.1f)

Si apre dal menu `Azioni → CNC → Pannello CNC...`.

## Uso

1. **Connessione**: scegli cavo USB o rete e premi Connetti. L'esito resta sempre visibile, con la cronologia sotto.
   - *Cavo USB*: il computer vede la CNC come porta seriale (COMx, 115200 baud). `SIMULATOR` prova tutto senza macchina.
   - *Rete*: indirizzo, porta e codice di accesso sono quelli mostrati da CNCBridge.
2. **Lavorazione**: imposta punto zero, quote e i parametri di Tracce, Foratura e Taglio. Di ogni lavorazione si
   indica la percentuale del mandrino; i giri massimi sono letti dalla macchina (`$30`).
3. Controlla l'anteprima e gli avvisi; il cursore mostra l'avanzamento.
4. Scegli il job da eseguire: lo zero Z vale per la sua punta.
5. **Macchina**: con il jog porta la punta sul punto zero, azzera X, Y e Z e premi Avvia. A ogni cambio punta porta la nuova punta a contatto e
   premi **solo** Z=0: appoggiarla non basta. Senza, l'avvio è bloccato (vedi sotto).

I job sono tre: **incisione, foratura, taglio**, in quest'ordine. La foratura ha una fase per ogni diametro: a fine
fase la macchina si ferma, permette jog e zero, e riparte solo con Continua (in rete, con Avvia fase su CNCBridge).

## Scelte tecniche

- **Diametro punta a V** = larghezza in punta + 2 · discesa · tan(angolo / 2), limitato al diametro del gambo.
- **Percentuale**: righe confermate dalla CNC sul totale del job. È un'indicazione, non un tempo.
- **Riga inviata**: GRBL tiene alcuni movimenti in memoria, quindi la punta è qualche riga più indietro.
- **Coordinate**: come nell'export Gerber, X verso destra e Y verso l'alto; zero predefinito in basso a sinistra.
- **Negativo (NOT)**: ignorato, si incide sempre l'isolamento del disegno in positivo.
- **Stop** frena e poi resetta, mantenendo lo zero. **RESET** è immediato: in movimento fa perdere la posizione.
  Nessuno dei due sostituisce il pulsante di emergenza della macchina.
- **Zero Z per punta**: la Z sicura si misura dallo zero Z. Con una punta più sporgente di quella azzerata, la quota
  "sicura" sarebbe dentro la piastra. Perciò lo zero Z vale solo per la lavorazione e la punta scelte quando si azzera, e va
  rifatto anche dopo un collegamento, un allarme, un RESET o un job interrotto.
- **Laser mode** (`$32=1`): l'avvio è bloccato, perché il mandrino si fermerebbe nei rapidi.
- **Rete caduta**: il job prosegue su CNCBridge e l'editor si ricollega da solo.
- Impostazioni, codice di accesso compreso, in `~/.minipcbeditor/cnc.properties`.

## Testi incisi

- Fanno parte del job di incisione, con la stessa punta, dopo le piste.
- Il centro punta segue il contorno delle lettere: il solco le allarga di mezza punta per parte.
- "Fresa anche dentro" aggiunge passate interne distanti al massimo mezza punta, così non resta rame.
- Avvisi: punta più larga dei tratti, testo sopra piste o piazzole (il rame verrebbe asportato), testo fuori dalla scheda.
- I caratteri sono in `resources/.../fonts/engraving.txt` (contorni DejaVu), uguali su ogni computer.
- Gerber: file separato `<nome>-engraving.gbr`; il rame non cambia.

## Codice (`it.maxdev.pcbminieditor.cnc`)

| Classe | Ruolo |
|---|---|
| `ToolpathGenerator`, `GCodeWriter`, `CncProgram`, `CncJob` | dal disegno ai job, con anteprima e avvisi |
| `CncMachine` | macchina comandabile, locale o in rete |
| `GrblController` | protocollo GRBL sulla porta locale |
| `RemoteMachine` | client di rete verso CNCBridge |
| `BridgeConnection`, `BridgeProtocol`, `JobSpec` | protocollo di rete e job |
| `SerialLink`, `SerialPorts`, `GrblSimulator` | porta seriale o simulatore |
| `CncWindow`, `CncPreviewPanel` | interfaccia |

Le classi condivise con CNCBridge sono copiate in quel progetto: l'elenco è nel suo README.
