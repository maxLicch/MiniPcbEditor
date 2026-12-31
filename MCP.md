# MiniPcbEditor come server MCP

MiniPcbEditor incorpora un server **MCP** (Model Context Protocol) che espone l'editor come
insieme di tool: un assistente come Claude Code può leggere il disegno, crearlo e modificarlo,
pilotare vista e strumenti, salvare ed esportare, e *vedere* il risultato tramite screenshot.

Il server è scritto senza dipendenze aggiuntive (usa `com.sun.net.httpserver` del JDK e un
parser JSON interno) e ascolta **solo su 127.0.0.1**.

## Avvio

**Dal menu**: `Azioni → MCP → Avvia server MCP`. La porta si cambia con `Azioni → MCP → Porta del server...`
(0 = porta libera assegnata dal sistema). `Azioni → MCP → Informazioni di connessione...` mostra
l'endpoint e il comando pronto da incollare. Quando il server è attivo, la barra di stato
lo segnala in verde a destra.

**Da riga di comando**:

```bash
java -jar MiniPcbEditor.jar --mcp-port=8765
```

| Argomento | Effetto |
|---|---|
| `--mcp` | avvia il server sulla porta predefinita (8765) |
| `--mcp-port=N` | avvia il server sulla porta N (0 = automatica) |
| `--mcp-token=XYZ` | richiede `Authorization: Bearer XYZ` su ogni richiesta |

## Collegare Claude Code

Con l'editor già in esecuzione e il server avviato:

```bash
claude mcp add --transport http minipcb http://127.0.0.1:8765/mcp
```

Con token:

```bash
claude mcp add --transport http minipcb http://127.0.0.1:8765/mcp --header "Authorization: Bearer XYZ"
```

Il transport è **Streamable HTTP** (JSON-RPC 2.0 su `POST /mcp`), protocol version `2025-06-18`.

## Tool disponibili (61)

**Ispezione** — `get_state`, `get_status`, `get_bounds`, `screenshot`, `hit_test`,
`find_objects`, `measure`

**Creazione** — `add_pad`, `add_hole`, `add_track`, `add_text`

**Modifica** — `update_pad`, `update_track`, `update_hole`, `update_text`, `delete_objects`, `move_objects`,
`clone_pad`, `add_track_bend`, `clear_track_bends`, `attach_track_to_pad`,
`detach_track_anchor`, `undo`

**Area PCB e trasformazioni** — `set_board_area`, `clear_board_area`, `board_area_mode`,
`set_negative`, `mirror`

**Selezione** — `select`, `select_all`, `clear_selection`, `select_in_rect`, `delete_selected`,
`move_selected`, `get_selection`

**Strumenti e vista** — `set_tool_mode`, `set_zoom`, `fit_view`, `pan_view`, `set_grid`,
`set_snap`

**File ed export** — `new_project`, `clear_all`, `open_project`, `save_project`, `export_svg`,
`export_gerber`

**CNC** — `cnc_get_settings`, `cnc_set_settings`, `cnc_generate`, `cnc_preview`,
`cnc_export_gcode`, `cnc_status`

**CNC, macchina** — `cnc_list_ports`, `cnc_connect`, `cnc_disconnect`, `cnc_jog`, `cnc_zero`,
`cnc_move`, `cnc_start`, `cnc_probe`, `cnc_home`, `cnc_control`

I comandi alla macchina funzionano solo con il pannello CNC aperto e l'opzione
**L'AI può muovere la macchina** attiva (spenta a ogni avvio e alla chiusura del pannello). Valgono allo stesso modo
con il cavo USB e in rete tramite CNCBridge: il collegamento lo sceglie l'utente nella scheda Connessione.

| Comandi | Comportamento |
|---|---|
| connessione, jog, zero, spostamenti, ripresa | diretti; jog massimo 100 mm in X/Y e 10 mm in Z per chiamata |
| avvio job, sonda, homing | conferma a schermo entro 2 minuti |
| pausa, stop, reset | sempre permessi, anche con l'opzione spenta |

`cnc_generate` restituisce tre job (incisione, foratura, taglio), ciascuno con una fase per punta; `cnc_start` riceve
l'indice del job. Il via alle fasi dopo un cambio punta, lo sblocco di un allarme e la disattivazione del laser mode
restano sempre a una persona.

## Risorse

| URI | Contenuto |
|---|---|
| `pcb://project/state` | stato completo del disegno in JSON |
| `pcb://project/xml` | serializzazione XML nativa |
| `pcb://project/svg` | render SVG del disegno corrente |

## Convenzioni

- Tutte le coordinate e le dimensioni sono in **millimetri**; l'asse Y cresce verso il basso.
- Ogni oggetto ha un **id numerico stabile**; pad, track e hole hanno contatori separati.
- Le tracce possono essere ancorate al centro di una piazzola (`PAD_CENTER`): spostando la
  piazzola l'estremo agganciato la segue automaticamente.
- Ogni tool che modifica il disegno registra uno snapshot di undo, recuperabile con `undo`.
- I tool si eseguono sull'Event Dispatch Thread: la GUI resta coerente e ridisegnata.

## Esempio

```jsonc
// crea la basetta
{"name":"set_board_area","arguments":{"x":0,"y":0,"width":40,"height":25}}
// due piazzole
{"name":"add_pad","arguments":{"x":10,"y":10,"shape":"RECTANGULAR","name":"IN"}}
{"name":"add_pad","arguments":{"x":30,"y":18,"name":"OUT"}}
// una pista che le collega, con una piega
{"name":"add_track","arguments":{"startPadId":1,"endPadId":2,"width":1.0,
                                 "bends":[{"x":20,"y":10}]}}
// verifica visiva
{"name":"screenshot","arguments":{"fitFirst":true}}
```

## Note di sicurezza

Il server accetta connessioni solo da `127.0.0.1`. I tool `open_project`, `save_project`,
`export_svg` ed `export_gerber` leggono e scrivono percorsi arbitrari del filesystem con i
permessi dell'utente che esegue l'editor: usare `--mcp-token` se sulla macchina girano
processi non fidati.
