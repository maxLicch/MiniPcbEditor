# MiniPcbEditor

Editor per disegnare piccoli circuiti stampati e realizzarli con una fresa CNC (GRBL 1.1). Versione beta.

## ⚠️ Safety / Sicurezza

**English** — This is beta software and it moves a real machine. Use it at your own risk.

- **Never leave the machine unattended**: a person must watch every job from start to finish.
- The Stop, Pause and RESET buttons of the program **do not replace the physical emergency stop**. Keep it within reach.
- **Zero Z again after every tool change**: with a wrong zero, the "safe" height can be inside the material.
- Check the preview first and try the job with `SIMULATOR` or above the material.
- Wear eye protection, keep hands, hair and clothing away from the spindle, and extract the dust: FR4 dust contains glass fibre.
- Tested mainly with a milling cutter. It is not meant for laser machines.
- Use the network connection only on a trusted local network: traffic is not encrypted.
- An AI assistant can move the machine only if you turn that option on in the CNC panel. Stay at the machine while it is on.

**Italiano** — Questo è un software in versione beta e muove una macchina reale. Lo usi a tuo rischio.

- **Non lasciare mai la macchina incustodita**: una persona deve sorvegliare ogni lavorazione dall'inizio alla fine.
- I pulsanti Stop, Pausa e RESET del programma **non sostituiscono il pulsante fisico di emergenza**. Tienilo a portata di mano.
- **Azzera di nuovo Z dopo ogni cambio punta**: con uno zero sbagliato la quota "sicura" può trovarsi dentro il materiale.
- Controlla prima l'anteprima e prova il job con `SIMULATOR` o sopra il materiale.
- Usa occhiali protettivi, tieni mani, capelli e vestiti lontani dal mandrino e aspira la polvere: quella di FR4 contiene fibra di vetro.
- Testato principalmente con una fresa. Non è pensato per macchine laser.
- Usa il collegamento di rete solo in una rete locale fidata: il traffico non è cifrato.
- Un assistente AI può muovere la macchina solo se attivi l'opzione nel pannello CNC. Resta alla macchina finché è attiva.

## Cosa fa

- **Disegno**: piazzole tonde e rettangolari, tracce, fori, testi e area della scheda, con griglia, snap e misura delle distanze.
- **Specchio e negativo** del disegno.
- **Esportazione**: Gerber, foratura, contorno e SVG.
- **CNC**: dal disegno ai percorsi di incisione, foratura e taglio, con anteprima, jog e avvio. Vedi [CNC.md](CNC.md).
- **MCP**: un assistente AI può leggere e modificare il disegno. Vedi [MCP.md](MCP.md).

## Compilare e avviare

Servono Java 21, Maven e un ambiente grafico.

```bash
mvn package
java -jar target/MiniPcbEditor.jar
```

In IntelliJ: apri la cartella e avvia `it.maxdev.pcbminieditor.MiniPcbEditor`.

Su Linux, per usare la CNC via USB, l'utente deve poter usare la porta seriale: `sudo usermod -aG dialout $USER`, poi
rientra nella sessione.

## Eseguibile per Windows

L'eseguibile è solo per Windows (x64). Per Linux e macOS usa il JAR, come descritto sopra.

Con GraalVM 21 e Visual Studio 2022 (sviluppo desktop C++) lancia `crea-exe.cmd`. Lo script compila, registra con l'agente
GraalVM ciò che serve, crea l'eseguibile e lo verifica: MiniPcbEditor si apre e si chiude da solo due volte, non toccarlo.

Il risultato è `target/MiniPcbEditor-windows.zip`. Sul computer di destinazione non serve Java, ma va copiata **tutta la
cartella**: `MiniPcbEditor.exe` usa le DLL e la cartella `lib` che ha accanto.

## Primi passi

1. Scegli uno strumento dalla barra (Piazzola, Traccia, Foro, Area PCB, Testo) e disegna. Le misure sono in millimetri.
2. Con **Seleziona** scegli un oggetto e cambiane i valori nel pannello Proprietà.
3. Salva con `File → Salva XML`, esporta con `File → Esporta Gerber/Drill/Outline`.
4. Per fresare apri `Azioni → CNC → Pannello CNC...`. `SIMULATOR` permette di provare tutto senza macchina.

La CNC si collega con un cavo USB, oppure in rete tramite **CNCBridge**, il programma che gira sul computer accanto alla macchina.

## Lingua

Inglese (predefinito), italiano o spagnolo, dal menu **Language**. La scelta vale dal prossimo avvio.

## Versione e build

La versione sta solo in `pom.xml` (`<version>`) e il programma la legge da lì.

Il numero di build sta in `src/main/resources/it/maxdev/pcbminieditor/build.properties`. Quel file non è nel repository: in un clone la schermata iniziale mostra solo la versione. Dove il file esiste, Maven lo aumenta di 1 a ogni compilazione.

## Licenza

Copyright 2027 Massimiliano Licchiello. Apache License 2.0: vedi [LICENSE](LICENSE) e [NOTICE](NOTICE).
