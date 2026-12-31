/*
 * Copyright 2027 Massimiliano Licchiello
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package it.maxdev.pcbminieditor;

import it.maxdev.pcbminieditor.cnc.CncMachine;
import it.maxdev.pcbminieditor.cnc.CncText;
import it.maxdev.pcbminieditor.cnc.CncWindow;
import it.maxdev.pcbminieditor.cnc.SerialPorts;
import it.maxdev.pcbminieditor.controller.EditorState;
import it.maxdev.pcbminieditor.controller.FileController;
import it.maxdev.pcbminieditor.model.HitInfo;
import it.maxdev.pcbminieditor.model.ObjectType;
import it.maxdev.pcbminieditor.ui.SplashWindow;
import it.maxdev.pcbminieditor.util.AppIcons;
import it.maxdev.pcbminieditor.util.AppInfo;
import it.maxdev.pcbminieditor.util.Messages;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseEvent;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Giro automatico dell'applicazione ({@code --profile}): splash, editor, menu, finestre di dialogo, file, server MCP e
 * pannello CNC con il simulatore. Serve due volte alla build nativa: con l'agente GraalVM registra ciò che l'eseguibile
 * deve includere, sull'eseguibile finito ne verifica il funzionamento.
 * Usa una cartella utente temporanea: non tocca impostazioni, progetti recenti né porte USB reali.
 */
final class NativeProfile {

    private static Path folder;

    private NativeProfile() {}

    /**
     * Scrive messaggi ed errori nel file indicato da build-exe.cmd: l'eseguibile Windows non ha console e andrebbero persi.
     * Usa una variabile d'ambiente perché serve prima di main, quando gli argomenti non sono ancora disponibili.
     */
    static void openLog() {
        String file = System.getenv("MINIPCBEDITOR_PROFILE_LOG");
        if (file == null || file.isBlank()) return;
        try {
            PrintStream log = new PrintStream(new FileOutputStream(file), true, StandardCharsets.UTF_8);
            System.setOut(log);
            System.setErr(log);
        } catch (IOException ex) { Runtime.getRuntime().halt(3); }
    }

    /** Termina il processo: 0 se tutto ha funzionato. */
    static void run() {
        System.out.println("PROFILE: Java " + System.getProperty("java.version") + ", " + System.getProperty("os.name")
                + ", java.home=" + System.getProperty("java.home"));
        // Un componente mancante potrebbe bloccare tutto invece di dare errore
        Thread guard = new Thread(() -> {
            try { Thread.sleep(120_000); } catch (InterruptedException ex) { return; }
            System.err.println("PROFILE: timed out");
            Runtime.getRuntime().halt(2);
        });
        guard.setDaemon(true);
        guard.start();
        Throwable[] failure = {null};
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> { ex.printStackTrace(); failure[0] = ex; });
        try {
            folder = Files.createTempDirectory("minipcbeditor-profile");
            System.setProperty("user.home", folder.toString());
            use("en");
            splash();
            MiniPcbEditor[] e = {null};
            SwingUtilities.invokeAndWait(() -> {
                e[0] = new MiniPcbEditor();
                shield(e[0]);
                e[0].setVisible(true);
            });
            if (AppIcons.all().size() != 9) throw new IllegalStateException("icons not readable");
            System.out.println("PROFILE: editor");
            mcp(e[0]);
            SwingUtilities.invokeAndWait(() -> properties(e[0]));
            SwingUtilities.invokeAndWait(() -> files(e[0]));
            SwingUtilities.invokeAndWait(() -> menus(e[0]));
            cnc(e[0]);
            SwingUtilities.invokeAndWait(() -> dialogs(e[0]));
            SwingUtilities.invokeAndWait(() -> languages(e[0]));
            SwingUtilities.invokeAndWait(NativeProfile::clipboard);
            Thread.sleep(500);
            if (failure[0] != null) throw new IllegalStateException(failure[0]);
            System.out.println("PROFILE: OK");
            Runtime.getRuntime().exit(0);
        } catch (Throwable ex) {
            ex.printStackTrace();
            System.err.println("PROFILE: FAILED");
            Runtime.getRuntime().exit(1);
        }
    }

    private interface Check { boolean ok(); }

    private static void waitFor(String what, Check c) throws Exception {
        for (int i = 0; i < 600; i++) { if (c.ok()) { System.out.println("PROFILE: " + what); return; } Thread.sleep(50); }
        throw new IllegalStateException("waiting for " + what);
    }

    private static void use(String language) {
        Messages.setLanguage(language);
        Messages.applyToJava();
        JComponent.setDefaultLocale(Locale.getDefault());
    }

    private static void splash() throws Exception {
        if (AppInfo.version().equals("?")) throw new IllegalStateException("version not readable from pom.xml");
        boolean[] closed = {false};
        SwingUtilities.invokeAndWait(() -> {
            SplashWindow s = new SplashWindow();
            s.open();
            s.closeWhenReady(() -> closed[0] = true);
        });
        waitFor("splash, version " + AppInfo.version() + (AppInfo.hasBuild() ? " build " + AppInfo.build() : ""), () -> closed[0]);
    }

    /** Clic e chiusura da parte dell'utente renderebbero il giro incompleto senza che si noti. */
    private static void shield(JFrame w) {
        w.setTitle("MiniPcbEditor - automatic check, do not touch");
        for (var l : w.getWindowListeners()) w.removeWindowListener(l);
        w.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                System.err.println("PROFILE: window closed before the end");
                Runtime.getRuntime().halt(5);
            }
        });
        JPanel glass = new JPanel();
        glass.setOpaque(false);
        glass.addMouseListener(new java.awt.event.MouseAdapter() { });
        w.setGlassPane(glass);
        glass.setVisible(true);
    }

    /** Disegna una scheda attraverso il server MCP vero, come farebbe un assistente AI. */
    private static void mcp(MiniPcbEditor e) throws Exception {
        SwingUtilities.invokeAndWait(() -> e.startMcpServer(0, "profile"));
        if (e.getMcpServer() == null) throw new IllegalStateException("MCP server not started");
        int port = e.getMcpServer().getPort();
        call(port, "initialize", "{}");
        call(port, "tools/list", "{}");
        call(port, "resources/list", "{}");
        tool(port, "set_board_area", "{\"x\":0,\"y\":0,\"width\":40,\"height\":30}");
        tool(port, "add_pad", "{\"x\":10,\"y\":10,\"width\":2.5,\"height\":2.5,\"drill\":0.8,\"showName\":true}");
        tool(port, "add_pad", "{\"x\":30,\"y\":10,\"shape\":\"RECTANGULAR\",\"width\":2.5,\"height\":2.5,\"drill\":0.8}");
        tool(port, "add_hole", "{\"x\":5,\"y\":25,\"radius\":1.5}");
        tool(port, "add_text", "{\"x\":8,\"y\":24,\"text\":\"PCB\"}");
        SwingUtilities.invokeAndWait(() -> e.getController().createTrack(10, 10, 30, 10, null, null, 0.8));
        tool(port, "get_state", "{}");
        String image = tool(port, "screenshot", "{\"fitFirst\":true}");
        if (!image.contains("image/png")) throw new IllegalStateException("MCP screenshot missing");
        tool(port, "cnc_generate", "{}");
        if (!tool(port, "cnc_preview", "{}").contains("image/png")) throw new IllegalStateException("CNC preview missing");
        SwingUtilities.invokeAndWait(e::stopMcpServer);
        System.out.println("PROFILE: MCP server");
    }

    private static String tool(int port, String name, String arguments) throws IOException {
        String answer = call(port, "tools/call", "{\"name\":\"" + name + "\",\"arguments\":" + arguments + "}");
        if (!answer.contains("\"isError\":false")) throw new IOException("MCP tool " + name + ": " + answer);
        return answer;
    }

    /** Richiesta HTTP scritta a mano: un client Java porterebbe nell'eseguibile classi che l'editor non usa. */
    private static String call(int port, String method, String params) throws IOException {
        byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}").getBytes(StandardCharsets.UTF_8);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(30_000);
            s.getOutputStream().write(("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer profile\r\n"
                    + "Content-Type: application/json\r\nConnection: close\r\nContent-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().write(body);
            s.getOutputStream().flush();
            String answer = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!answer.startsWith("HTTP/1.1 200") || !answer.contains("\"result\"")) throw new IOException("MCP " + method + ": " + answer);
            return answer;
        }
    }

    /** Pannello Proprietà: ogni tipo di oggetto ha i propri campi, da mostrare e da aprire in modifica. */
    private static void properties(MiniPcbEditor e) {
        JTable table = find(e, JTable.class);
        for (ObjectType type : List.of(ObjectType.PAD, ObjectType.TRACK, ObjectType.HOLE, ObjectType.TEXT)) {
            HitInfo hit = new HitInfo(type, 0);
            e.getController().selectSingleObject(hit);
            e.updateInfo();
            paint(e);
            for (int row = 0; row < table.getRowCount(); row++) {
                if (!table.editCellAt(row, 1)) continue;
                paint(table);
                table.getCellEditor().cancelCellEditing();
            }
            e.showContextMenu(new MouseEvent(e.paintArea, MouseEvent.MOUSE_PRESSED, 0, 0, 40, 40, 1, true), hit);
            javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath();
        }
        e.getController().clearSelection();
        System.out.println("PROFILE: properties");
    }

    private static void files(MiniPcbEditor e) {
        FileController f = e.getFileController();
        EditorState s = e.getEditorState();
        try {
            int pads = s.pads.size(), tracks = s.tracks.size(), texts = s.texts.size();
            java.io.File xml = f.saveXmlTo(folder.resolve("profile.xml").toFile());
            f.loadXmlFrom(xml);
            if (pads != 2 || s.pads.size() != pads || s.tracks.size() != tracks || s.texts.size() != texts)
                throw new IllegalStateException("project not reloaded correctly");
            f.exportSvgTo(folder.resolve("profile.svg").toFile(), true);
            f.exportGerberTo(folder.resolve("profile.gbr").toFile());
            if (f.recentFiles().list().size() != 1) throw new IllegalStateException("recent files not saved");
        } catch (Exception ex) { throw new IllegalStateException(ex); }
        e.mirrorDrawing(true);
        e.setNegativeMode(true);
        paint(e);
        System.out.println("PROFILE: files");
    }

    /** Menu e tendine, anche in una finestra propria: in Windows segue un percorso nativo diverso. */
    private static void menus(JFrame w) {
        for (boolean light : new boolean[]{true, false}) {
            for (int i = 0; w.getJMenuBar() != null && i < w.getJMenuBar().getMenuCount(); i++) menu(w.getJMenuBar().getMenu(i), light);
            combos(w, light);
        }
        System.out.println("PROFILE: menus");
    }

    private static void menu(JMenu m, boolean light) {
        m.getPopupMenu().setLightWeightPopupEnabled(light);
        m.setPopupMenuVisible(true);
        paint(m.getPopupMenu());
        for (Component c : m.getMenuComponents()) if (c instanceof JMenu sub) menu(sub, light);
        m.setPopupMenuVisible(false);
    }

    private static void combos(Container c, boolean light) {
        for (Component x : c.getComponents()) {
            if (x instanceof JComboBox<?> b && b.isShowing() && b.isEnabled()) {
                b.setLightWeightPopupEnabled(light);
                b.showPopup();
                paint(b);
                b.hidePopup();
            }
            if (x instanceof Container y) combos(y, light);
        }
    }

    /** Pannello CNC: tutte le schede, elenco porte e collegamento al simulatore. */
    private static void cnc(MiniPcbEditor e) throws Exception {
        CncWindow[] w = {null};
        SwingUtilities.invokeAndWait(() -> { w[0] = e.getCncWindow(); shield(w[0]); w[0].setVisible(true); });
        System.out.println("PROFILE: ports " + SerialPorts.list());
        SwingUtilities.invokeAndWait(() -> {
            tabs(w[0]);
            menus(w[0]);
            if (!chooseSimulator(w[0])) throw new IllegalStateException("simulator not listed");
            click(w[0], CncText.get("btn.connect"));
        });
        waitFor("CNC simulator", () -> w[0].getController().link() == CncMachine.Link.CONNECTED && w[0].getController().isSettled());
        SwingUtilities.invokeAndWait(() -> { w[0].getController().disconnect(); w[0].setVisible(false); });
    }

    private static void tabs(Container c) {
        for (Component x : c.getComponents()) {
            if (x instanceof JTabbedPane t)
                for (int i = 0; i < t.getTabCount(); i++) { t.setSelectedIndex(i); t.validate(); paint(t); }
            if (x instanceof Container y) tabs(y);
        }
    }

    private static boolean chooseSimulator(Container c) {
        for (Component x : c.getComponents()) {
            if (x instanceof JComboBox<?> b)
                for (int i = 0; i < b.getItemCount(); i++)
                    if (b.getItemAt(i) instanceof SerialPorts.Info p && p.name().equals(SerialPorts.SIMULATOR)) { b.setSelectedIndex(i); return true; }
            if (x instanceof Container y && chooseSimulator(y)) return true;
        }
        return false;
    }

    private static boolean click(Container c, String text) {
        for (Component x : c.getComponents()) {
            if (x instanceof JButton b && text.equals(b.getText())) { b.doClick(); return true; }
            if (x instanceof Container y && click(y, text)) return true;
        }
        return false;
    }

    /** Le finestre di dialogo si chiudono da sole: come se l'utente avesse annullato. */
    private static void dialogs(MiniPcbEditor e) {
        for (int type : new int[]{JOptionPane.INFORMATION_MESSAGE, JOptionPane.QUESTION_MESSAGE, JOptionPane.WARNING_MESSAGE, JOptionPane.ERROR_MESSAGE})
            closing(() -> JOptionPane.showConfirmDialog(e, "Check", "MiniPcbEditor", JOptionPane.YES_NO_CANCEL_OPTION, type));
        closing(e::askEngravingText);
        closing(() -> item(e, "menuItem.gridSize"));
        closing(() -> item(e, "menuItem.defaults"));
        closing(() -> item(e, "menuItem.mcpInfo"));
        closing(() -> item(e, "menuItem.exportSvg"));
        closing(() -> item(e, "menuItem.openXml"));
        closing(() -> item(e, "menuItem.saveXmlAs"));
        if (AppInfo.libraries().get(0).name().equals("FlatLaf")) throw new IllegalStateException("library versions not readable from pom.xml");
        item(e, "menuItem.about");
        boolean about = false;
        for (Window d : Window.getWindows()) about |= d instanceof SplashWindow && d.isVisible();
        SplashWindow.closeAbout();
        if (!about) throw new IllegalStateException("About not shown");
        System.out.println("PROFILE: dialogs");
    }

    private static void closing(Runnable open) {
        int[] shown = {0};
        Timer close = new Timer(900, x -> {
            for (Window d : Window.getWindows()) if (d instanceof JDialog && d.isVisible()) { shown[0]++; d.dispose(); }
        });
        close.start();
        open.run();
        close.stop();
        if (shown[0] == 0) throw new IllegalStateException("dialog not shown");
    }

    private static void item(MiniPcbEditor e, String key) {
        for (int i = 0; i < e.getJMenuBar().getMenuCount(); i++) if (item(e.getJMenuBar().getMenu(i), Messages.get(key))) return;
        throw new IllegalStateException("menu item not found: " + key);
    }

    private static boolean item(JMenu m, String text) {
        for (Component c : m.getMenuComponents()) {
            if (c instanceof JMenu sub) { if (item(sub, text)) return true; }
            else if (c instanceof javax.swing.JMenuItem i && text.equals(i.getText())) { i.doClick(0); return true; }
        }
        return false;
    }

    /** Ogni lingua, compresi i testi di Java: così l'eseguibile nativo le include tutte. */
    private static void languages(MiniPcbEditor e) {
        List<String> open = new ArrayList<>(), cancel = new ArrayList<>();
        for (String code : List.of("it", "es", "en")) {
            use(code);
            com.formdev.flatlaf.FlatLightLaf.setup();
            closing(() -> JOptionPane.showConfirmDialog(e, Messages.get("window.title"), "MiniPcbEditor", JOptionPane.OK_CANCEL_OPTION));
            open.add(Messages.get("menu.file"));
            cancel.add(String.valueOf(UIManager.getString("OptionPane.cancelButtonText", Locale.getDefault())));
        }
        System.out.println("PROFILE: languages " + open + " " + cancel);
        if (!open.equals(List.of("File", "Archivo", "File")) || !Messages.get("popup.delete").equals(deleteText("en")) || deleteText("it").equals(deleteText("en")))
            throw new IllegalStateException("missing language");
        // I testi di Java (Annulla, Sì/No) dipendono dal JDK: diverse distribuzioni di GraalVM non hanno italiano e spagnolo
        if (!cancel.equals(List.of("Annulla", "Cancelar", "Cancel")))
            System.out.println("PROFILE: note, this JDK does not translate the standard buttons");
    }

    private static String deleteText(String code) {
        String current = Messages.language();
        Messages.setLanguage(code);
        String text = Messages.get("popup.delete");
        Messages.setLanguage(current);
        return text;
    }

    /** Copia e rilegge, poi rimette il testo che c'era. Appunti occupati da altri: non è un difetto dell'eseguibile. */
    private static void clipboard() {
        try {
            var board = Toolkit.getDefaultToolkit().getSystemClipboard();
            if (board.getAvailableDataFlavors().length > 0 && !board.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                System.out.println("PROFILE: clipboard holds something that is not text, test skipped");
                return;
            }
            String before = board.isDataFlavorAvailable(DataFlavor.stringFlavor) ? (String) board.getData(DataFlavor.stringFlavor) : null;
            board.setContents(new StringSelection("MiniPcbEditor"), null);
            String copied = (String) board.getData(DataFlavor.stringFlavor);
            if (before != null) board.setContents(new StringSelection(before), null);
            System.out.println("PROFILE: clipboard " + ("MiniPcbEditor".equals(copied) ? "ok" : "changed by another program"));
        } catch (IllegalStateException | IOException | java.awt.datatransfer.UnsupportedFlavorException ex) {
            System.out.println("PROFILE: clipboard busy, test skipped: " + ex);
        }
    }

    private static void paint(Component c) {
        if (c instanceof JFrame f) c = f.getRootPane();
        if (c instanceof JComponent j && j.isShowing()) j.paintImmediately(0, 0, j.getWidth(), j.getHeight());
    }

    private static <T extends Component> T find(Container c, Class<T> type) {
        for (Component x : c.getComponents()) {
            if (type.isInstance(x)) return type.cast(x);
            T t = x instanceof Container y ? find(y, type) : null;
            if (t != null) return t;
        }
        return null;
    }
}
