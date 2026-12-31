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

import com.formdev.flatlaf.FlatLightLaf;
import it.maxdev.pcbminieditor.controller.*;
import it.maxdev.pcbminieditor.model.*;
import it.maxdev.pcbminieditor.ui.*;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Point2D;

public class MiniPcbEditor extends JFrame implements EditorUiCallbacks {

    static { NativeProfile.openLog(); setUpNativeExe(); Messages.applyToJava(); installFlatLaf(); }

    /** Solo per l'eseguibile nativo: java.home non esiste, ma AWT cerca i font in java.home/lib: vale la cartella dell'exe. */
    private static void setUpNativeExe() {
        if (System.getProperty("java.home") != null) return;
        // Java lo attiva da solo unicamente se avviato da java.exe: senza, Windows sfoca la finestra con lo zoom dello schermo
        if (System.getProperty("sun.java2d.dpiaware") == null) System.setProperty("sun.java2d.dpiaware", "true");
        System.setProperty("java.home", ProcessHandle.current().info().command()
                .map(c -> java.nio.file.Path.of(c).toAbsolutePath().getParent().toString()).orElse("."));
    }

    private static void installFlatLaf() {
        try {
            FlatLightLaf.setup();
            UIManager.put("Button.arc", 14);
            UIManager.put("Component.arc", 10);
            UIManager.put("TextComponent.arc", 8);
            UIManager.put("CheckBox.arc", 8);
            UIManager.put("ComboBox.selectionArc", 8);
            UIManager.put("Button.margin", new Insets(8, 14, 8, 14));
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    // ===== Controllers =====
    final EditorState      state = new EditorState();
    EditorController       ctrl;
    MouseInputHandler      mouseHandler;
    PropertiesController   propsCtrl;
    FileController         fileCtrl;

    // ===== UI components =====
    final DrawPanel paintArea = new DrawPanel(this);

    private final JPanel             propertiesPanel   = new JPanel(new BorderLayout());
    private final PropertyTableModel propertyTableModel;
    private final JTable             propertyTable;
    private final JLabel posXValue = new JLabel("-");
    private final JLabel posYValue = new JLabel("-");
    private final JLabel posWValue = new JLabel("-");
    private final JLabel posHValue = new JLabel("-");
    private JMenuItem undoMenuItem;

    private final JButton btnSelect   = new JButton(Messages.get("btn.select"));
    private final JButton btnRoundPad = new JButton(Messages.get("btn.roundPad"));
    private final JButton btnRectPad  = new JButton(Messages.get("btn.rectPad"));
    private final JButton btnTrack    = new JButton(Messages.get("btn.track"));
    private final JButton btnBoardArea = new JButton(Messages.get("btn.boardArea"));
    private final JButton btnHole      = new JButton(Messages.get("btn.hole"));
    private final JButton btnText      = new JButton(Messages.get("btn.text"));
    private final JToggleButton btnMirrorV = new JToggleButton();
    private final JToggleButton btnMirrorH = new JToggleButton();
    private final JToggleButton btnNot     = new JToggleButton();
    private final JToggleButton btnDistances = new JToggleButton();
    private final JButton btnCnc = new JButton();

    final JTextField     edtGridMm = new JTextField("1.27");
    final JCheckBox      chkSnap   = new JCheckBox(Messages.get("chk.snap"), true);
    final JComboBox<String> cmbZoom = new JComboBox<>(new String[]{
            "50%", "75%", "100%", "150%", "200%", "300%", "400%", "500%"
    });
    private final java.util.Map<String, JRadioButtonMenuItem> zoomMenuItems = new java.util.HashMap<>();
    private final JLabel lblInfo = new JLabel("");

    private final JTextField edtUserObjName      = new JTextField();
    private final JTextField edtSpecificValue    = new JTextField();
    private final JTextField edtBoardHeightValue = new JTextField();
    private final JCheckBox  chkShowName         = new JCheckBox(Messages.get("chk.showName"));

    private final JPopupMenu popupObject          = new JPopupMenu();
    private final JMenuItem  menuCloneObject      = new JMenuItem();
    private final JMenuItem  menuDeleteObject     = new JMenuItem();
    private final JMenuItem  menuAddTrackBend     = new JMenuItem();
    private final JMenuItem  menuAttachTrackToPad = new JMenuItem();
    private final JMenuItem  menuClearTrackBends  = new JMenuItem();

    private javax.swing.Timer padFlashTimer = null;

    // ===== MCP =====
    private it.maxdev.pcbminieditor.mcp.McpHttpServer mcpServer = null;
    private int       mcpPort  = it.maxdev.pcbminieditor.mcp.McpHttpServer.DEFAULT_PORT;
    private String    mcpToken = null;
    private JMenuItem mcpStartItem;
    private JMenuItem mcpStopItem;
    private JLabel    mcpStatusIndicator;

    // ===== CNC =====
    private it.maxdev.pcbminieditor.cnc.CncWindow cncWindow = null;

    // ===== Constructor =====
    public MiniPcbEditor() {
        super(Messages.get("window.title"));
        it.maxdev.pcbminieditor.util.AppIcons.install(this);
        propertyTableModel = new PropertyTableModel(this::applyPropertyTableEdit);
        propertyTable      = new JTable(propertyTableModel);

        state.defaults = ComponentDefaults.load(ComponentDefaults.defaultFile());
        ctrl         = new EditorController(state, this, chkSnap, edtGridMm);
        mouseHandler = new MouseInputHandler(state, ctrl, this);
        propsCtrl    = new PropertiesController(state, ctrl, this, propertyTableModel, propertyTable,
                posXValue, posYValue, posWValue, posHValue,
                edtUserObjName, edtSpecificValue, edtBoardHeightValue, chkShowName);
        fileCtrl     = new FileController(state, ctrl, this, this, cmbZoom, edtGridMm);

        cmbZoom.setSelectedItem("100%");
        buildUi();
        setMode(ToolMode.SELECT);
        updateInfo();
        propsCtrl.updatePropertiesPanel();
    }

    // ===== EditorUiCallbacks impl =====

    @Override public void repaintCanvas()           { paintArea.repaint(); }
    @Override public void onEditorStateChanged()    { updateInfo(); paintArea.repaint(); }
    @Override public void onUndoStackChanged()      { updateUndoButtonState(); }
    @Override public void setStatusText(String t)   { lblInfo.setText(t); }
    @Override public void onFileChanged() {
        String app = Messages.get("window.title");
        setTitle(state.currentXmlFile == null ? app : app + " - " + state.currentXmlFile.getName());
    }

    @Override public void startPadFlashTimer(int delayMs, Runnable onDone) {
        if (padFlashTimer != null) padFlashTimer.stop();
        padFlashTimer = new javax.swing.Timer(delayMs, ev -> { if (onDone != null) onDone.run(); });
        padFlashTimer.setRepeats(false);
        padFlashTimer.start();
    }
    @Override public void stopPadFlashTimer() {
        if (padFlashTimer != null) { padFlashTimer.stop(); padFlashTimer = null; }
    }

    @Override public void showContextMenu(MouseEvent e, HitInfo hit) {
        boolean isTrack = hit.type == ObjectType.TRACK, isPad = hit.type == ObjectType.PAD;
        menuCloneObject.setVisible(isPad);
        menuAddTrackBend.setVisible(isTrack);
        menuClearTrackBends.setVisible(isTrack);
        menuAttachTrackToPad.setVisible(isTrack);
        if (isTrack) menuAttachTrackToPad.setEnabled(ctrl.trackHasEndNotAttachedToPad(state.tracks.get(hit.index)));
        popupObject.show(paintArea, e.getX(), e.getY());
    }

    @Override public void onBoardDrawingFinished() {
        btnBoardArea.setFont(btnBoardArea.getFont().deriveFont(Font.PLAIN));
        SwingUtilities.invokeLater(this::fitAllToView);
    }

    @Override public void setToolModeSelect() { setMode(ToolMode.SELECT); }
    @Override public void setNegativeSelected(boolean selected) { btnNot.setSelected(selected); }
    @Override public void setMirrorSelected(boolean vertical, boolean horizontal) {
        btnMirrorV.setSelected(vertical);
        btnMirrorH.setSelected(horizontal);
    }
    @Override public void setCanvasCursor(Cursor cursor) { paintArea.setCursor(cursor); }
    @Override public String askEngravingText() {
        String s = (String) JOptionPane.showInputDialog(this, Messages.get("dialog.text.prompt"),
                Messages.get("dialog.text.title"), JOptionPane.PLAIN_MESSAGE, null, null, "");
        s = it.maxdev.pcbminieditor.util.TextOutlines.clean(s);
        return s.isEmpty() ? null : s;
    }

    // ===== Undo =====
    private void updateUndoButtonState() { undoMenuItem.setEnabled(!state.undoStack.isEmpty()); }

    // ===== Mode =====
    public void setMode(ToolMode mode) {
        state.toolMode = mode;
        state.boardMode = false;
        state.pendingTrack = false;
        state.pendingTrackStartAnchor = new AnchorRef();
        state.draggingSelection = false;
        state.draggingTrackBend = false;
        state.panningView = false;
        state.dragTrackIndex = -1;
        state.dragBendIndex  = -1;
        state.connectedStartPadId = -1;
        state.flashingPadId = -1;
        stopPadFlashTimer();

        btnSelect.setFont(btnSelect.getFont().deriveFont(Font.PLAIN));
        btnRoundPad.setFont(btnRoundPad.getFont().deriveFont(Font.PLAIN));
        btnRectPad.setFont(btnRectPad.getFont().deriveFont(Font.PLAIN));
        btnTrack.setFont(btnTrack.getFont().deriveFont(Font.PLAIN));
        btnBoardArea.setFont(btnBoardArea.getFont().deriveFont(Font.PLAIN));
        btnHole.setFont(btnHole.getFont().deriveFont(Font.PLAIN));
        btnText.setFont(btnText.getFont().deriveFont(Font.PLAIN));
        switch (mode) {
            case SELECT        -> btnSelect.setFont(btnSelect.getFont().deriveFont(Font.BOLD));
            case ADD_ROUND_PAD -> btnRoundPad.setFont(btnRoundPad.getFont().deriveFont(Font.BOLD));
            case ADD_RECT_PAD  -> btnRectPad.setFont(btnRectPad.getFont().deriveFont(Font.BOLD));
            case ADD_TRACK     -> btnTrack.setFont(btnTrack.getFont().deriveFont(Font.BOLD));
            case ADD_HOLE      -> btnHole.setFont(btnHole.getFont().deriveFont(Font.BOLD));
            case ADD_TEXT      -> btnText.setFont(btnText.getFont().deriveFont(Font.BOLD));
        }
        updateInfo();
        paintArea.repaint();
    }

    public void activateBoardAreaMode() {
        setMode(ToolMode.SELECT);
        state.boardMode = true;
        state.pendingTrack = false;
        state.drawingBoard = false;
        ctrl.clearSelection();
        btnBoardArea.setFont(btnBoardArea.getFont().deriveFont(Font.BOLD));
        updateInfo();
        paintArea.repaint();
    }

    // ===== Fit to view =====
    public void fitAllToView() { fitAllToView(Double.MAX_VALUE); }

    /**
     * Adatta zoom e posizione per mostrare l'intero disegno, centrato.
     * Sceglie il livello più grande che lo contiene, ma non oltre {@code maxZoom};
     * se nemmeno il livello minimo basta, usa il livello minimo.
     */
    @Override
    public void fitAllToView(double maxZoom) {
        double[] b = ctrl.getDrawingBounds();
        boolean empty = b[0] >= Double.MAX_VALUE / 2;
        final double minX = empty ? 0 : b[0];
        final double minY = empty ? 0 : b[1];
        final double maxX = empty ? 50 : b[2];
        final double maxY = empty ? 50 : b[3];
        final double margin = 5.0;
        final double contentW = maxX - minX + margin * 2;
        final double contentH = maxY - minY + margin * 2;

        java.awt.Container vp = paintArea.getParent();
        int vpW = (vp != null && vp.getWidth() > 10) ? vp.getWidth()  : Math.max(400, getWidth()  - 360);
        int vpH = (vp != null && vp.getHeight() > 10) ? vp.getHeight() : Math.max(300, getHeight() - 120);

        double idealZoom = Math.min(maxZoom, Math.min(
                vpW / (EditorController.BASE_PIXELS_PER_MM * contentW),
                vpH / (EditorController.BASE_PIXELS_PER_MM * contentH)));

        double[] levels = {0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0, 5.0};
        String[] labels = {"50%", "75%", "100%", "150%", "200%", "300%", "400%", "500%"};
        String best = labels[0];
        for (int i = 0; i < levels.length; i++) {
            if (levels[i] <= idealZoom) best = labels[i];
        }
        if (!best.equals(cmbZoom.getSelectedItem())) {
            cmbZoom.setSelectedItem(best);
        }

        double ppm = ctrl.getPixelsPerMm();
        state.viewOffsetXPx = vpW / 2.0 - ppm * (minX + maxX) / 2.0;
        state.viewOffsetYPx = vpH / 2.0 - ppm * (minY + maxY) / 2.0;

        if (vp instanceof javax.swing.JViewport jvp) {
            jvp.setViewPosition(new java.awt.Point(0, 0));
        }
        updateInfo();
        paintArea.repaint();
    }

    // ===== Zoom =====
    public void cmbZoomChange() {
        Object item = cmbZoom.getSelectedItem();
        if (item == null) return;
        String selectedZoom = item.toString();
        double val = NumberUtils.parseInvariantFloatDef(selectedZoom.replace("%", ""), 100.0) / 100.0;
        if (val <= 0.0) val = 1.0;
        JRadioButtonMenuItem menuItem = zoomMenuItems.get(selectedZoom);
        if (menuItem != null && !menuItem.isSelected()) menuItem.setSelected(true);

        // Mantieni il punto del mondo al centro del viewport durante il cambio zoom
        double oldPpm = ctrl.getPixelsPerMm();
        java.awt.Container vp = paintArea.getParent();
        double vpW = (vp != null && vp.getWidth() > 10)  ? vp.getWidth()  : Math.max(400, getWidth()  - 360);
        double vpH = (vp != null && vp.getHeight() > 10) ? vp.getHeight() : Math.max(300, getHeight() - 120);
        int scrollX = 0, scrollY = 0;
        if (vp instanceof javax.swing.JViewport jvp) {
            scrollX = jvp.getViewPosition().x;
            scrollY = jvp.getViewPosition().y;
        }
        double centerWorldX = (scrollX + vpW / 2.0 - state.viewOffsetXPx) / oldPpm;
        double centerWorldY = (scrollY + vpH / 2.0 - state.viewOffsetYPx) / oldPpm;

        state.zoomFactor = val;
        double newPpm = ctrl.getPixelsPerMm();
        state.viewOffsetXPx = scrollX + vpW / 2.0 - newPpm * centerWorldX;
        state.viewOffsetYPx = scrollY + vpH / 2.0 - newPpm * centerWorldY;

        updateInfo();
        paintArea.repaint();
    }

    // ===== Status bar =====
    public void updateInfo() {
        String modeText = switch (state.toolMode) {
            case SELECT        -> Messages.get("status.mode.select");
            case ADD_ROUND_PAD -> Messages.get("status.mode.roundPad");
            case ADD_RECT_PAD  -> Messages.get("status.mode.rectPad");
            case ADD_TRACK     -> state.pendingTrack
                    ? Messages.get("status.mode.trackClickEnd")
                    : Messages.get("status.mode.trackClickStart");
            case ADD_HOLE      -> Messages.get("status.mode.hole");
            case ADD_TEXT      -> Messages.get("status.mode.text");
        };
        Point2D.Double[] centers = new Point2D.Double[2];
        if (ctrl.selectedPadsCount() == 2 && ctrl.getSelectedPadCenters(centers)) {
            double dx = Math.abs(centers[1].x - centers[0].x);
            double dy = Math.abs(centers[1].y - centers[0].y);
            modeText += Messages.get("status.padDistance") + " "
                    + NumberUtils.floatInvariant(centers[0].distance(centers[1]), 3)
                    + Messages.get("status.unit.mm");
            modeText += Messages.get("status.padDistanceDx") + " "
                    + NumberUtils.floatInvariant(dx, 3)
                    + Messages.get("status.unit.mm");
            modeText += Messages.get("status.padDistanceDy") + " "
                    + NumberUtils.floatInvariant(dy, 3)
                    + Messages.get("status.unit.mm");
        }
        modeText += Messages.get("status.zoom") + " " + NumberUtils.floatInvariant(state.zoomFactor * 100.0, 0) + "%";
        modeText += Messages.get("status.hint");
        modeText += Messages.get("status.pads") + " " + state.pads.size()
                  + Messages.get("status.tracks") + " " + state.tracks.size();
        if (state.negative) modeText += Messages.get("status.negative");
        lblInfo.setText(modeText);
        propsCtrl.updatePropertiesPanel();
    }

    private void applyPropertyTableEdit(String name, Object value) {
        propsCtrl.applyPropertyTableEdit(name, value);
    }

    // ===== UI construction =====
    private void buildUi() {
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                propsCtrl.commitPropertyEdit();
                if (cncWindow != null && !cncWindow.confirmClose()) return;   // lavorazione in corso
                fileCtrl.confirmSaveAndExit();
            }
        });
        setMinimumSize(new Dimension(760, 560));
        setLayout(new BorderLayout());

        initModernUiDefaults();
        setJMenuBar(createModernMenuBar());
        JPanel toolbar = createModernToolbar();
        int toolbarWidth = toolbar.getPreferredSize().width;      // tutta su una riga: non è ancora dentro la finestra
        add(toolbar, BorderLayout.NORTH);
        add(createModernMainArea(), BorderLayout.CENTER);
        add(createStatusBar(), BorderLayout.SOUTH);
        fitWindowToToolbar(toolbarWidth);

        menuCloneObject.setText(Messages.get("popup.clone"));
        menuDeleteObject.setText(Messages.get("popup.delete"));
        menuAddTrackBend.setText(Messages.get("popup.addBend"));
        menuAttachTrackToPad.setText(Messages.get("popup.attachTrack"));
        menuClearTrackBends.setText(Messages.get("popup.clearBends"));
        popupObject.add(menuCloneObject);
        popupObject.add(menuAttachTrackToPad);
        popupObject.add(menuAddTrackBend);
        popupObject.add(menuClearTrackBends);
        popupObject.add(menuDeleteObject);

        btnSelect.addActionListener(e -> setMode(ToolMode.SELECT));
        btnRoundPad.addActionListener(e -> setMode(ToolMode.ADD_ROUND_PAD));
        btnRectPad.addActionListener(e -> setMode(ToolMode.ADD_RECT_PAD));
        btnTrack.addActionListener(e -> setMode(ToolMode.ADD_TRACK));
        btnBoardArea.addActionListener(e -> activateBoardAreaMode());
        btnHole.addActionListener(e -> setMode(ToolMode.ADD_HOLE));
        btnText.addActionListener(e -> setMode(ToolMode.ADD_TEXT));
        btnMirrorV.addActionListener(e -> ctrl.applyMirrorAction(true,  btnMirrorV, btnMirrorH));
        btnMirrorH.addActionListener(e -> ctrl.applyMirrorAction(false, btnMirrorV, btnMirrorH));
        btnNot.addActionListener(e -> ctrl.applyNegativeAction(btnNot));
        btnDistances.addActionListener(e -> mouseHandler.setShowDistances(btnDistances.isSelected()));
        btnCnc.addActionListener(e -> openCncWindow());
        cmbZoom.addActionListener(e -> cmbZoomChange());

        edtUserObjName.getDocument().addDocumentListener(new SimpleDocListener(propsCtrl::edtUserObjNameChange));
        edtSpecificValue.getDocument().addDocumentListener(new SimpleDocListener(propsCtrl::edtSpecificValueChange));
        edtBoardHeightValue.getDocument().addDocumentListener(new SimpleDocListener(propsCtrl::edtBoardHeightValueChange));
        chkShowName.addActionListener(e -> propsCtrl.chkShowNameClick());

        menuDeleteObject.addActionListener(e -> mouseHandler.menuDeleteObjectClick());
        menuCloneObject.addActionListener(e -> mouseHandler.menuCloneObjectClick());
        menuAttachTrackToPad.addActionListener(e -> mouseHandler.menuAttachTrackToPadClick());
        menuAddTrackBend.addActionListener(e -> mouseHandler.menuAddTrackBendClick());
        menuClearTrackBends.addActionListener(e -> mouseHandler.menuClearTrackBendsClick());

        setupUndoShortcut();
        setupGlobalDeleteKey();
        setupPropertyEditCommit();
        updateUndoButtonState();
        updateMcpMenuState();
    }

    /** Finestra larga quanto basta alla pulsantiera su una riga, al centro dello spazio libero dello schermo. */
    private void fitWindowToToolbar(int toolbarWidth) {
        pack();                                                   // solo ora si conoscono i bordi della finestra
        Insets in = getInsets();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int slack = 8;                                            // arrotondamenti con la scala dello schermo al 125% o 150%
        setSize(Math.min(toolbarWidth + slack + in.left + in.right, screen.width), Math.min(880, screen.height));
        setLocation(screen.x + (screen.width - getWidth()) / 2, screen.y + (screen.height - getHeight()) / 2);
    }

    private void initModernUiDefaults() {
        UIManager.put("Button.arc", 14);
        UIManager.put("Component.arc", 10);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("CheckBox.arc", 8);
        UIManager.put("ComboBox.selectionArc", 8);
        UIManager.put("Button.margin", new Insets(8, 14, 8, 14));
    }

    /** Ultimi progetti aperti: le voci si rileggono ogni volta che il sottomenu si apre. */
    private JMenu createRecentMenu() {
        JMenu menu = new JMenu(Messages.get("menu.recent"));
        menu.addMenuListener(new javax.swing.event.MenuListener() {
            @Override public void menuSelected(javax.swing.event.MenuEvent e)   { fillRecentMenu(menu); }
            @Override public void menuDeselected(javax.swing.event.MenuEvent e) { }
            @Override public void menuCanceled(javax.swing.event.MenuEvent e)   { }
        });
        fillRecentMenu(menu);
        return menu;
    }

    private void fillRecentMenu(JMenu menu) {
        menu.removeAll();
        int n = 0;
        for (java.io.File f : fileCtrl.recentFiles().list()) {
            n++;
            String folder = String.valueOf(f.getParent());
            if (folder.length() > 50) folder = folder.substring(0, 15) + "..." + folder.substring(folder.length() - 32);
            JMenuItem item = new JMenuItem(n + "  " + f.getName() + "   (" + folder + ")");
            item.setMnemonic('0' + n);
            item.setToolTipText(f.getPath());
            item.addActionListener(e -> fileCtrl.openRecent(f));
            menu.add(item);
        }
        if (n == 0) {
            JMenuItem none = new JMenuItem(Messages.get("menuItem.recentNone"));
            none.setEnabled(false);
            menu.add(none);
        }
    }

    private JMenuBar createModernMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        JMenu file = new JMenu(Messages.get("menu.file"));
        JMenuItem newXml     = new JMenuItem(Messages.get("menuItem.new"));
        JMenuItem openXml    = new JMenuItem(Messages.get("menuItem.openXml"));
        JMenuItem saveXml    = new JMenuItem(Messages.get("menuItem.saveXml"));
        JMenuItem saveXmlAs  = new JMenuItem(Messages.get("menuItem.saveXmlAs"));
        JMenuItem exportSvg  = new JMenuItem(Messages.get("menuItem.exportSvg"));
        JMenuItem exportGerber = new JMenuItem(Messages.get("menuItem.exportGerber"));
        newXml.addActionListener(e -> fileCtrl.newFileAction());
        openXml.addActionListener(e -> fileCtrl.loadXmlAction());
        saveXml.addActionListener(e -> fileCtrl.saveXmlAction());
        saveXmlAs.addActionListener(e -> fileCtrl.saveXmlAsAction());
        exportSvg.addActionListener(e -> fileCtrl.saveSvgAction());
        exportGerber.addActionListener(e -> fileCtrl.exportGerberAction());
        file.add(newXml); file.add(openXml); file.add(createRecentMenu()); file.add(saveXml); file.add(saveXmlAs);
        file.addSeparator(); file.add(exportSvg); file.add(exportGerber);

        JMenu edit = new JMenu(Messages.get("menu.edit"));
        undoMenuItem = new JMenuItem(Messages.get("menuItem.undo"));
        undoMenuItem.addActionListener(e -> ctrl.undoLastAction());
        JMenuItem clear    = new JMenuItem(Messages.get("menuItem.clear"));
        JMenuItem gridSize = new JMenuItem(Messages.get("menuItem.gridSize"));
        clear.addActionListener(e -> fileCtrl.clearAll());
        gridSize.addActionListener(e -> fileCtrl.showGridInputDialog());
        JCheckBoxMenuItem snapMenuItem = new JCheckBoxMenuItem(Messages.get("menuItem.snap"), true);
        snapMenuItem.addActionListener(e -> { chkSnap.setSelected(snapMenuItem.isSelected()); updateInfo(); });
        JMenu zoomMenu = new JMenu(Messages.get("menu.zoom"));
        ButtonGroup zoomGroup = new ButtonGroup();
        zoomMenuItems.clear();
        for (int i = 0; i < cmbZoom.getItemCount(); i++) {
            String value = cmbZoom.getItemAt(i);
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(value);
            item.setSelected(value.equals(cmbZoom.getSelectedItem()));
            final String zv = value;
            item.addActionListener(e -> { if (!zv.equals(cmbZoom.getSelectedItem())) cmbZoom.setSelectedItem(zv); });
            zoomMenuItems.put(value, item);
            zoomGroup.add(item); zoomMenu.add(item);
        }
        JMenuItem fitView = new JMenuItem(Messages.get("menuItem.fitView"));
        fitView.addActionListener(e -> fitAllToView());
        edit.add(undoMenuItem); edit.add(clear); edit.addSeparator();
        edit.add(fitView); edit.addSeparator();
        edit.add(gridSize); edit.add(snapMenuItem); edit.add(zoomMenu);
        JMenuItem defaultsItem = new JMenuItem(Messages.get("menuItem.defaults"));
        defaultsItem.addActionListener(e -> showDefaultsDialog());
        edit.addSeparator(); edit.add(defaultsItem);

        JMenu actions = new JMenu(Messages.get("menu.actions"));
        JMenuItem areaPcb  = new JMenuItem(Messages.get("menuItem.boardArea"));
        JMenuItem holeItem = new JMenuItem(Messages.get("menuItem.hole"));
        JMenuItem textItem = new JMenuItem(Messages.get("menuItem.text"));
        JMenuItem roundPad = new JMenuItem(Messages.get("menuItem.roundPad"));
        JMenuItem rectPad  = new JMenuItem(Messages.get("menuItem.rectPad"));
        JMenuItem track    = new JMenuItem(Messages.get("menuItem.track"));
        areaPcb.addActionListener(e -> activateBoardAreaMode());
        holeItem.addActionListener(e -> setMode(ToolMode.ADD_HOLE));
        textItem.addActionListener(e -> setMode(ToolMode.ADD_TEXT));
        roundPad.addActionListener(e -> setMode(ToolMode.ADD_ROUND_PAD));
        rectPad.addActionListener(e -> setMode(ToolMode.ADD_RECT_PAD));
        track.addActionListener(e -> setMode(ToolMode.ADD_TRACK));
        actions.add(areaPcb); actions.add(holeItem); actions.add(textItem);
        actions.addSeparator();
        actions.add(roundPad); actions.add(rectPad); actions.add(track);

        JMenu mcp = new JMenu(Messages.get("menu.mcp"));
        mcpStartItem = new JMenuItem(Messages.get("menuItem.mcpStart"));
        mcpStopItem  = new JMenuItem(Messages.get("menuItem.mcpStop"));
        JMenuItem mcpPortItem = new JMenuItem(Messages.get("menuItem.mcpPort"));
        JMenuItem mcpInfoItem = new JMenuItem(Messages.get("menuItem.mcpInfo"));
        mcpStartItem.addActionListener(e -> startMcpServer(mcpPort, mcpToken));
        mcpStopItem.addActionListener(e -> stopMcpServer());
        mcpPortItem.addActionListener(e -> showMcpPortDialog());
        mcpInfoItem.addActionListener(e -> showMcpInfoDialog());
        mcp.add(mcpStartItem); mcp.add(mcpStopItem);
        mcp.addSeparator();
        mcp.add(mcpPortItem); mcp.add(mcpInfoItem);

        // Azioni contiene i sottomenu CNC e MCP (non più menu di primo livello).
        actions.addSeparator();
        JMenu cnc = new JMenu(Messages.get("menu.cnc"));
        JMenuItem cncOpen = new JMenuItem(Messages.get("menuItem.cncOpen"));
        cncOpen.addActionListener(e -> openCncWindow());
        cnc.add(cncOpen);
        actions.add(cnc);
        actions.add(mcp);

        JMenu language = new JMenu(Messages.get("menu.language"));
        ButtonGroup langGroup = new ButtonGroup();
        for (String code : new String[] {"en", "it", "es"}) {
            JRadioButtonMenuItem langItem = new JRadioButtonMenuItem(Messages.get("language." + code));
            langItem.setSelected(code.equals(Messages.language()));
            langItem.addActionListener(e -> changeLanguage(code));
            langGroup.add(langItem);
            language.add(langItem);
        }

        menuBar.add(file); menuBar.add(edit); menuBar.add(actions); menuBar.add(language);
        JMenu help = new JMenu(Messages.get("menu.help"));
        JMenuItem about = new JMenuItem(Messages.get("menuItem.about"));
        about.addActionListener(e -> SplashWindow.showAbout(this));
        help.add(about);
        menuBar.add(help);
        return menuBar;
    }

    private void showDefaultsDialog() {
        new it.maxdev.pcbminieditor.ui.DefaultsDialog(this, state.defaults, ComponentDefaults.defaultFile(),
                d -> state.defaults = d).setVisible(true);
    }

    /** Salva la lingua scelta e la applica dal prossimo avvio: le finestre aperte non si ricostruiscono. */
    private void changeLanguage(String code) {
        if (code.equals(Messages.language())) return;
        Messages.saveLanguage(code);
        Messages.setLanguage(code);
        JOptionPane.showMessageDialog(this, Messages.get("lang.restart.body"),
                Messages.get("lang.restart.title"), JOptionPane.INFORMATION_MESSAGE);
    }

    private static final int TOOL_BUTTON_WIDTH = 82;

    private JPanel createModernToolbar() {
        JToolBar bar = new JToolBar();
        WrappingToolbarLayout layout = new WrappingToolbarLayout();
        bar.setLayout(layout);
        // L'altezza dipende dalla larghezza della finestra: se i pulsanti non ci stanno vanno su più righe
        JPanel wrapper = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                if (getParent() == null || getParent().getWidth() == 0) return super.getPreferredSize();
                Insets in = getInsets();
                int width = getParent().getWidth();
                return new Dimension(width, layout.heightFor(bar, width - in.left - in.right) + in.top + in.bottom);
            }
        };
        wrapper.setBorder(new EmptyBorder(10, 12, 10, 12));
        wrapper.setBackground(new Color(245, 247, 250));

        bar.setFloatable(false); bar.setRollover(true); bar.setOpaque(false);

        configureBigToolButton(btnSelect,    "⌖", Messages.get("btn.select"));
        configureBigToolButton(btnRoundPad,  "●", Messages.get("btn.roundPad"));
        configureBigToolButton(btnRectPad,   "▭", Messages.get("btn.rectPad"));
        configureBigToolButton(btnTrack,     "━", Messages.get("btn.track"));
        configureBigToolButton(btnBoardArea, "□", Messages.get("btn.boardArea"));
        configureBigToolButton(btnHole,      "⊙", Messages.get("btn.hole"));
        configureBigToolButton(btnText,      "T", Messages.get("btn.text"));
        btnText.setToolTipText(Messages.get("tooltip.text"));
        configureBigToggleButton(btnMirrorV, "↔", Messages.get("btn.mirrorV"));
        configureBigToggleButton(btnMirrorH, "↕", Messages.get("btn.mirrorH"));
        configureBigToggleButton(btnNot,     "◐", Messages.get("btn.not"));
        configureBigIconButton(btnDistances, new it.maxdev.pcbminieditor.util.RulerIcon(30, 20), Messages.get("btn.distances"));
        btnDistances.setToolTipText(Messages.get("tooltip.distances"));
        configureBigIconButton(btnCnc, new it.maxdev.pcbminieditor.util.CncIcon(30, 20), Messages.get("btn.cnc"));
        btnCnc.setToolTipText(Messages.get("tooltip.cnc"));
        equalizeToolButtons(btnSelect, btnRoundPad, btnRectPad, btnTrack, btnBoardArea, btnHole, btnText,
                btnMirrorV, btnMirrorH, btnNot, btnDistances, btnCnc);

        bar.add(btnSelect); bar.add(btnRoundPad); bar.add(btnRectPad); bar.add(btnTrack);
        bar.addSeparator(new Dimension(6, 1));
        JSeparator sepBoard = new JSeparator(SwingConstants.VERTICAL);
        sepBoard.setMaximumSize(new Dimension(6, 60)); sepBoard.setPreferredSize(new Dimension(6, 60));
        bar.add(sepBoard);
        bar.add(btnBoardArea); bar.add(btnHole); bar.add(btnText);
        bar.addSeparator(new Dimension(6, 1));
        JSeparator sep0 = new JSeparator(SwingConstants.VERTICAL);
        sep0.setMaximumSize(new Dimension(6, 60)); sep0.setPreferredSize(new Dimension(6, 60));
        bar.add(sep0);
        bar.add(btnMirrorV); bar.add(btnMirrorH); bar.add(btnNot);
        bar.addSeparator(new Dimension(6, 1));
        JSeparator sepDist = new JSeparator(SwingConstants.VERTICAL);
        sepDist.setMaximumSize(new Dimension(6, 60)); sepDist.setPreferredSize(new Dimension(6, 60));
        bar.add(sepDist);
        bar.add(btnDistances);
        bar.addSeparator(new Dimension(6, 1));
        JSeparator sepCnc = new JSeparator(SwingConstants.VERTICAL);
        sepCnc.setMaximumSize(new Dimension(6, 60)); sepCnc.setPreferredSize(new Dimension(6, 60));
        bar.add(sepCnc);
        bar.add(btnCnc);
        bar.addSeparator(new Dimension(10, 1));
        JSeparator sep1 = new JSeparator(SwingConstants.VERTICAL);
        sep1.setMaximumSize(new Dimension(10, 60)); sep1.setPreferredSize(new Dimension(10, 60));
        bar.add(sep1);
        edtGridMm.setPreferredSize(new Dimension(70, 30));
        chkSnap.setOpaque(false);
        bar.add(labelAbove("lbl.gridMm", edtGridMm, chkSnap));
        bar.addSeparator(new Dimension(10, 1));
        JSeparator sep2 = new JSeparator(SwingConstants.VERTICAL);
        sep2.setMaximumSize(new Dimension(10, 60)); sep2.setPreferredSize(new Dimension(10, 60));
        bar.add(sep2);
        cmbZoom.setPreferredSize(new Dimension(Math.min(90, cmbZoom.getPreferredSize().width), 30));
        bar.add(labelAbove("lbl.zoom", cmbZoom, null));

        wrapper.add(bar, BorderLayout.CENTER);
        return wrapper;
    }

    private JSplitPane createModernMainArea() {
        paintArea.setBackground(Color.WHITE);
        paintArea.setPreferredSize(new Dimension(2200, 1400));
        JScrollPane canvasScroll = new JScrollPane(paintArea);
        canvasScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 1, new Color(220, 225, 232)));
        canvasScroll.getViewport().setBackground(Color.WHITE);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, canvasScroll, createModernPropertiesPanel());
        split.setResizeWeight(1.0); split.setDividerSize(6); split.setBorder(null);
        SwingUtilities.invokeLater(() -> split.setDividerLocation(getWidth() - 350));
        return split;
    }

    private JPanel createModernPropertiesPanel() {
        propertiesPanel.setPreferredSize(new Dimension(360, 600));
        propertiesPanel.setBorder(new EmptyBorder(12, 12, 12, 12));
        propertiesPanel.setBackground(new Color(242, 245, 249));

        JLabel title = new JLabel(Messages.get("panel.properties.title"));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 14f));
        title.setBorder(new EmptyBorder(0, 0, 10, 0));

        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));

        propertyTable.setRowHeight(34);
        propertyTable.setShowHorizontalLines(true);
        propertyTable.setShowVerticalLines(true);
        propertyTable.setIntercellSpacing(new Dimension(1, 1));
        propertyTable.setGridColor(new Color(220, 225, 232));
        propertyTable.setTableHeader(null);
        propertyTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        propertyTable.setFillsViewportHeight(false);
        propertyTable.getColumnModel().getColumn(0).setPreferredWidth(145);
        propertyTable.getColumnModel().getColumn(1).setPreferredWidth(180);
        propertyTable.getColumnModel().getColumn(0).setCellRenderer(new PropertyNameRenderer());
        propertyTable.getColumnModel().getColumn(1).setCellRenderer(new PropertyValueRenderer());
        propertyTable.getColumnModel().getColumn(1).setCellEditor(new PropertyValueEditor());

        JScrollPane scroll = new JScrollPane(propertyTable);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(218, 224, 232)));
        scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        scroll.setPreferredSize(new Dimension(320, 276));
        scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 276));
        content.add(scroll);
        content.add(Box.createVerticalGlue());

        // Posizione e misure restano in fondo al pannello, vicino alla barra di stato
        JPanel position = new JPanel(new BorderLayout());
        position.setOpaque(false);
        position.setBorder(new EmptyBorder(14, 0, 0, 0));

        JLabel posTitle = new JLabel(Messages.get("panel.position.title"));
        posTitle.setFont(posTitle.getFont().deriveFont(Font.BOLD, 14f));
        posTitle.setForeground(new Color(40, 50, 65));
        posTitle.setBorder(new EmptyBorder(0, 2, 8, 2));
        position.add(posTitle, BorderLayout.NORTH);

        JPanel positionBox = new JPanel(new GridLayout(2, 2, 8, 8));
        positionBox.setOpaque(false);
        positionBox.setPreferredSize(new Dimension(320, 96));
        positionBox.add(createMiniInfoBox(Messages.get("lbl.posX"), posXValue));
        positionBox.add(createMiniInfoBox(Messages.get("lbl.posY"), posYValue));
        positionBox.add(createMiniInfoBox(Messages.get("lbl.posW"), posWValue));
        positionBox.add(createMiniInfoBox(Messages.get("lbl.posH"), posHValue));
        position.add(positionBox, BorderLayout.CENTER);

        propertiesPanel.add(title, BorderLayout.NORTH);
        propertiesPanel.add(content, BorderLayout.CENTER);
        propertiesPanel.add(position, BorderLayout.SOUTH);
        return propertiesPanel;
    }

    private JPanel createStatusBar() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(new EmptyBorder(7, 12, 7, 12));
        panel.setBackground(new Color(236, 239, 244));
        lblInfo.setFont(lblInfo.getFont().deriveFont(12f));
        panel.add(lblInfo, BorderLayout.CENTER);   // in una finestra stretta il testo si accorcia

        mcpStatusIndicator = new JLabel();
        mcpStatusIndicator.setFont(mcpStatusIndicator.getFont().deriveFont(Font.BOLD, 12f));
        mcpStatusIndicator.setForeground(new Color(24, 120, 72));
        mcpStatusIndicator.setVisible(false);
        panel.add(mcpStatusIndicator, BorderLayout.EAST);
        return panel;
    }

    private void configureBigToolButton(JButton button, String icon, String text) {
        button.setText("<html><center><div style='font-size:18px'>" + icon + "</div><div>" + text + "</div></center></html>");
        compactToolButton(button);
        button.setFocusPainted(false);
    }

    private void configureBigToggleButton(JToggleButton button, String icon, String text) {
        button.setText("<html><center><div style='font-size:18px'>" + icon + "</div><div>" + text + "</div></center></html>");
        compactToolButton(button);
        button.setFocusPainted(false);
    }

    /** Variante con icona disegnata (es. righello) al posto del glifo testuale: icona sopra, testo sotto. */
    private void configureBigIconButton(AbstractButton button, Icon icon, String text) {
        button.setIcon(icon);
        button.setText(text);
        button.setHorizontalTextPosition(SwingConstants.CENTER);
        button.setVerticalTextPosition(SwingConstants.BOTTOM);
        button.setIconTextGap(2);
        compactToolButton(button);
        button.setMargin(new Insets(8, 3, 0, 3));      // scritta alla stessa altezza degli altri pulsanti
        button.setFocusPainted(false);
    }

    /** Larghezza uniforme e margini stretti: la barra deve stare nella finestra iniziale, zoom compreso. */
    /** Scritta sopra il campo invece che a sinistra, per occupare meno larghezza; {@code beside} sta accanto al campo. */
    private JPanel labelAbove(String labelKey, JComponent field, JComponent beside) {
        JPanel panel = new JPanel(new BorderLayout(8, 2));
        panel.setOpaque(false);
        JLabel label = createSmallLabel(Messages.get(labelKey));
        label.setBorder(new EmptyBorder(0, 2, 0, 0));
        panel.add(label, BorderLayout.NORTH);
        panel.add(field, BorderLayout.CENTER);
        if (beside != null) panel.add(beside, BorderLayout.EAST);
        return panel;
    }

    /**
     * Stessa altezza per tutti e larghezza in base al testo: la stessa per tutti tranne che per le scritte più lunghe,
     * altrimenti basterebbe una parola lunga ad allargare l'intera pulsantiera.
     */
    private static void equalizeToolButtons(AbstractButton... buttons) {
        for (AbstractButton b : buttons) {
            Font font = b.getFont();
            b.setFont(font.deriveFont(Font.BOLD));       // il pulsante dello strumento attivo è in grassetto
            b.setPreferredSize(null);
            int width = b.getPreferredSize().width + 6;
            b.setFont(font);
            Dimension size = new Dimension(Math.max(TOOL_BUTTON_WIDTH, width), 58);
            b.setPreferredSize(size); b.setMinimumSize(size); b.setMaximumSize(size);
        }
    }

    private static void compactToolButton(AbstractButton button) {
        button.setMargin(new Insets(4, 3, 4, 3));
        button.setPreferredSize(null);
        button.setPreferredSize(new Dimension(Math.max(TOOL_BUTTON_WIDTH, button.getPreferredSize().width + 4), 58));
    }

    private JLabel createSmallLabel(String text) {
        JLabel label = new JLabel(text);
        label.setBorder(new EmptyBorder(0, 8, 0, 5));
        return label;
    }

    private JPanel createMiniInfoBox(String title, JLabel valueLabel) {
        JPanel box = new JPanel(new BorderLayout());
        box.setBackground(Color.WHITE);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(218, 224, 232)),
                new EmptyBorder(8, 10, 8, 10)));
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD, 11f));
        titleLabel.setForeground(new Color(95, 108, 125));
        valueLabel.setFont(valueLabel.getFont().deriveFont(Font.BOLD, 14f));
        valueLabel.setForeground(new Color(25, 32, 42));
        box.add(titleLabel, BorderLayout.NORTH);
        box.add(valueLabel, BorderLayout.CENTER);
        return box;
    }

    // ===== Shortcuts =====
    private void setupUndoShortcut() {
        KeyStroke undoKey = KeyStroke.getKeyStroke(KeyEvent.VK_Z, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(undoKey, "undo");
        getRootPane().getActionMap().put("undo", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { ctrl.undoLastAction(); }
        });
    }

    private void setupGlobalDeleteKey() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (e.getID() != KeyEvent.KEY_PRESSED) return false;
            if (e.getKeyCode() != KeyEvent.VK_DELETE) return false;
            // Canc premuto in un'altra finestra (es. pannello CNC) non deve toccare il disegno
            if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusedWindow() != this) return false;
            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (focusOwner instanceof JTextField && SwingUtilities.isDescendingFrom(focusOwner, propertyTable)) return false;
            if (focusOwner == edtGridMm) { ctrl.deleteSelectedObjects(); return true; }
            if (!(focusOwner instanceof javax.swing.text.JTextComponent)) { ctrl.deleteSelectedObjects(); return true; }
            return false;
        });
    }

    /** Una proprietà modificata viene accolta anche quando la cella perde il focus, non solo con Invio. */
    private void setupPropertyEditCommit() {
        propertyTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        // Disegno, pulsanti e menu non prendono il focus. Il listener viene chiamato prima che il clic abbia effetto:
        // il valore va al componente ancora selezionato, non a quello su cui si sta cliccando.
        Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e.getID() != MouseEvent.MOUSE_PRESSED || !propertyTable.isEditing()) return;
            Component editor = propertyTable.getEditorComponent();
            if (e.getSource() instanceof Component c && editor != null && SwingUtilities.isDescendingFrom(c, editor)) return;
            propsCtrl.commitPropertyEdit();
        }, AWTEvent.MOUSE_EVENT_MASK);
        MenuSelectionManager.defaultManager().addChangeListener(e -> propsCtrl.commitPropertyEdit());   // menu aperto da tastiera
        addWindowFocusListener(new java.awt.event.WindowAdapter() {
            @Override public void windowLostFocus(java.awt.event.WindowEvent e) { propsCtrl.commitPropertyEdit(); }
        });
    }

    // ===== API pubblica per l'automazione (server MCP) =====

    public EditorState          getEditorState()          { return state; }
    public EditorController     getController()           { return ctrl; }
    public FileController       getFileController()       { return fileCtrl; }
    public PropertiesController getPropertiesController() { return propsCtrl; }
    public MouseInputHandler    getMouseInputHandler()    { return mouseHandler; }
    public String               getStatusText()           { return lblInfo.getText(); }

    public java.util.List<String> getZoomLevels() {
        java.util.List<String> levels = new java.util.ArrayList<>();
        for (int i = 0; i < cmbZoom.getItemCount(); i++) levels.add(cmbZoom.getItemAt(i));
        return levels;
    }

    public String getZoomLabel() {
        Object item = cmbZoom.getSelectedItem();
        return item == null ? "100%" : item.toString();
    }

    /** Imposta lo zoom sul livello disponibile più vicino al valore percentuale richiesto. */
    public String applyZoomPercent(double percent) {
        String best = null;
        double bestDelta = Double.MAX_VALUE;
        for (String label : getZoomLevels()) {
            double value = NumberUtils.parseInvariantFloatDef(label.replace("%", ""), 100.0);
            double delta = Math.abs(value - percent);
            if (delta < bestDelta) { bestDelta = delta; best = label; }
        }
        if (best != null && !best.equals(cmbZoom.getSelectedItem())) cmbZoom.setSelectedItem(best);
        else cmbZoomChange();
        return getZoomLabel();
    }

    public double getGridMm()               { return ctrl.getGridStepMm(); }
    public void   setGridMm(double valueMm) {
        edtGridMm.setText(NumberUtils.floatInvariant(valueMm, 3));
        updateInfo(); paintArea.repaint();
    }

    public boolean isSnapEnabled()             { return chkSnap.isSelected(); }
    public void    setSnapEnabled(boolean on)  { chkSnap.setSelected(on); updateInfo(); paintArea.repaint(); }

    /** Specchia il disegno mantenendo allineati i toggle della toolbar. */
    public boolean mirrorDrawing(boolean vertical) {
        return ctrl.applyMirror(vertical);   // i toggle vengono riallineati da setMirrorSelected
    }

    public boolean setNegativeMode(boolean enabled) { return ctrl.setNegative(enabled); }

    public void panViewBy(double dxPx, double dyPx) {
        state.viewOffsetXPx += dxPx;
        state.viewOffsetYPx += dyPx;
        updateInfo(); paintArea.repaint();
    }

    /** Porta il punto indicato (in mm) al centro dell'area visibile. */
    public void centerViewOn(double xMm, double yMm) {
        double ppm = ctrl.getPixelsPerMm();
        java.awt.Container vp = paintArea.getParent();
        double vpW = (vp != null && vp.getWidth()  > 10) ? vp.getWidth()  : Math.max(400, getWidth()  - 360);
        double vpH = (vp != null && vp.getHeight() > 10) ? vp.getHeight() : Math.max(300, getHeight() - 120);
        int scrollX = 0, scrollY = 0;
        if (vp instanceof JViewport jvp) { scrollX = jvp.getViewPosition().x; scrollY = jvp.getViewPosition().y; }
        state.viewOffsetXPx = scrollX + vpW / 2.0 - ppm * xMm;
        state.viewOffsetYPx = scrollY + vpH / 2.0 - ppm * yMm;
        updateInfo(); paintArea.repaint();
    }

    /**
     * Rende il canvas in un'immagine.
     * @param fullCanvas true per l'intera area di disegno, false per la sola porzione visibile
     * @param maxWidthPx larghezza massima; l'immagine viene ridotta proporzionalmente (0 = nessun limite)
     */
    public java.awt.image.BufferedImage renderCanvasImage(boolean fullCanvas, int maxWidthPx) {
        if (paintArea.getWidth() <= 0 || paintArea.getHeight() <= 0) {
            paintArea.setSize(paintArea.getPreferredSize());
            paintArea.doLayout();
        }
        Rectangle rect;
        java.awt.Container vp = paintArea.getParent();
        if (!fullCanvas && vp instanceof JViewport jvp && jvp.getWidth() > 10 && jvp.getHeight() > 10) {
            rect = jvp.getViewRect();
        } else {
            rect = new Rectangle(0, 0, paintArea.getWidth(), paintArea.getHeight());
        }
        if (rect.width <= 0 || rect.height <= 0) rect = new Rectangle(0, 0, 1200, 800);

        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(rect.width, rect.height, java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(paintArea.getBackground() == null ? Color.WHITE : paintArea.getBackground());
        g.fillRect(0, 0, rect.width, rect.height);
        g.translate(-rect.x, -rect.y);
        paintArea.paint(g);
        g.dispose();

        if (maxWidthPx > 0 && image.getWidth() > maxWidthPx) {
            double scale = maxWidthPx / (double) image.getWidth();
            int w = Math.max(1, (int) Math.round(image.getWidth()  * scale));
            int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
            java.awt.image.BufferedImage scaled =
                    new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D gs = scaled.createGraphics();
            gs.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            gs.drawImage(image, 0, 0, w, h, null);
            gs.dispose();
            return scaled;
        }
        return image;
    }

    // ===== CNC =====

    /** Finestra CNC, creata al primo uso (non la rende visibile). */
    public it.maxdev.pcbminieditor.cnc.CncWindow getCncWindow() {
        if (cncWindow == null) {
            cncWindow = new it.maxdev.pcbminieditor.cnc.CncWindow(state);
            cncWindow.setLocationRelativeTo(this);
        }
        return cncWindow;
    }

    public void openCncWindow() {
        it.maxdev.pcbminieditor.cnc.CncWindow w = getCncWindow();
        w.setVisible(true);
        w.toFront();
    }

    // ===== Server MCP =====

    public it.maxdev.pcbminieditor.mcp.McpHttpServer getMcpServer() { return mcpServer; }

    private void updateMcpMenuState() {
        boolean running = mcpServer != null && mcpServer.isRunning();
        if (mcpStartItem != null) mcpStartItem.setEnabled(!running);
        if (mcpStopItem  != null) mcpStopItem.setEnabled(running);
        if (mcpStatusIndicator != null) {
            mcpStatusIndicator.setText(running
                    ? Messages.get("mcp.status.running", mcpServer.getEndpointUrl())
                    : Messages.get("mcp.status.stopped"));
            mcpStatusIndicator.setVisible(running);
        }
    }

    /** Avvia il server MCP sulla porta indicata (0 = porta libera automatica). */
    public void startMcpServer(int port, String token) {
        try {
            if (mcpServer != null && mcpServer.isRunning()) return;
            mcpServer = it.maxdev.pcbminieditor.mcp.EditorMcpTools.createServer(this, token);
            mcpServer.start(port);
            updateMcpMenuState();
            setStatusText(Messages.get("mcp.status.running", mcpServer.getEndpointUrl()));
        } catch (Exception ex) {
            mcpServer = null;
            updateMcpMenuState();
            JOptionPane.showMessageDialog(this, ex.getMessage(),
                    Messages.get("dialog.error.title"), JOptionPane.ERROR_MESSAGE);
        }
    }

    public void stopMcpServer() {
        if (mcpServer != null) mcpServer.stop();
        mcpServer = null;
        updateMcpMenuState();
        updateInfo();
    }

    private void showMcpInfoDialog() {
        boolean running = mcpServer != null && mcpServer.isRunning();
        String url = running ? mcpServer.getEndpointUrl() : "http://127.0.0.1:" + mcpPort + "/mcp";
        String cmd = "claude mcp add --transport http minipcb " + url
                + (mcpToken == null ? "" : " --header \"Authorization: Bearer " + mcpToken + "\"");
        JTextArea area = new JTextArea(Messages.get("mcp.info.body", url,
                running ? Messages.get("mcp.info.on") : Messages.get("mcp.info.off"), cmd));
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(560, 220));
        JOptionPane.showMessageDialog(this, scroll, Messages.get("mcp.info.title"),
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void showMcpPortDialog() {
        String value = JOptionPane.showInputDialog(this, Messages.get("mcp.port.prompt"), String.valueOf(mcpPort));
        if (value == null || value.isBlank()) return;
        try {
            int p = Integer.parseInt(value.trim());
            if (p < 0 || p > 65535) throw new NumberFormatException();
            mcpPort = p;
            if (mcpServer != null && mcpServer.isRunning()) { stopMcpServer(); startMcpServer(mcpPort, mcpToken); }
        } catch (NumberFormatException ex) {
            JOptionPane.showMessageDialog(this, Messages.get("mcp.port.invalid"),
                    Messages.get("dialog.error.title"), JOptionPane.WARNING_MESSAGE);
        }
    }

    // ===== Main =====
    public static void main(String[] args) {
        // Giro automatico usato da build-exe.cmd
        if (args.length > 0 && args[0].equals("--profile")) {
            NativeProfile.run();
            return;
        }
        installFlatLaf();
        int  port      = it.maxdev.pcbminieditor.mcp.McpHttpServer.DEFAULT_PORT;
        String token   = null;
        boolean autoMcp = false;
        for (String arg : args) {
            if (arg.startsWith("--mcp-port=")) {
                try { port = Integer.parseInt(arg.substring("--mcp-port=".length()).trim()); autoMcp = true; }
                catch (NumberFormatException ignored) { }
            } else if (arg.startsWith("--mcp-token=")) {
                token = arg.substring("--mcp-token=".length()).trim();
            } else if (arg.equals("--mcp")) {
                autoMcp = true;
            }
        }
        final int     startPort  = port;
        final String  startToken = token;
        final boolean startMcp   = autoMcp;
        SwingUtilities.invokeLater(() -> {
            SplashWindow splash = new SplashWindow();
            splash.open();
            // In un secondo evento, così la splash è già sullo schermo mentre si costruisce l'editor.
            SwingUtilities.invokeLater(() -> {
                try {
                    MiniPcbEditor frame = new MiniPcbEditor();
                    frame.mcpPort  = startPort;
                    frame.mcpToken = startToken;
                    SwingUtilities.updateComponentTreeUI(frame);
                    splash.closeWhenReady(() -> {
                        frame.setVisible(true);
                        if (startMcp) frame.startMcpServer(startPort, startToken);
                    });
                } catch (RuntimeException | Error ex) {
                    splash.dispose();       // altrimenti resterebbe aperta senza l'editor
                    throw ex;
                }
            });
        });
    }
}
