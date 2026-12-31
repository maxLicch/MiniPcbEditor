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
package it.maxdev.pcbminieditor.cnc;

import it.maxdev.pcbminieditor.controller.EditorState;
import it.maxdev.pcbminieditor.util.AppIcons;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/** Finestra CNC: connessione, jog, zero pezzo, impostazioni delle lavorazioni, anteprima ed esecuzione. */
public final class CncWindow extends JFrame {

    private final EditorState    editor;
    private final CncSettings    settings;
    private final GrblController local  = new GrblController();     // cavo USB
    private final RemoteMachine  remote = new RemoteMachine();      // CNCBridge
    private CncMachine grbl;                                        // quella scelta nella scheda Connessione
    private final CncPreviewPanel preview = new CncPreviewPanel();

    // Generazione in background: vale solo il risultato della richiesta più recente
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cnc-toolpath");
        t.setDaemon(true);
        return t;
    });
    private final Timer debounce;
    private int         requestId;
    private boolean     upToDate;
    private PcbSnapshot generatedFrom;
    private CncJob      job;
    private boolean     loadingUi;

    // Macchina
    private final JComboBox<Object> cmbPort = new JComboBox<>();
    private final JComboBox<Integer> cmbBaud = new JComboBox<>(new Integer[]{115200, 250000, 57600, 38400, 9600});
    private final JButton btnConnect = new JButton(CncText.get("btn.connect"));
    private final JButton btnRefresh = new JButton("⟳");
    private final JRadioButton rdoUsb = new JRadioButton(CncText.get("conn.usb")), rdoNet = new JRadioButton(CncText.get("conn.net"));
    private final JTextField txtHost = new JTextField(), txtToken = new JTextField();
    private final JSpinner spnNetPort = new JSpinner(new SpinnerNumberModel(BridgeProtocol.DEFAULT_PORT, 1, 65535, 1));
    private final JButton btnCnc = new JButton(CncText.get("btn.connectCnc"));
    private final JTextArea lblOutcome = new JTextArea(CncText.get("conn.none"));
    private final JTextArea connLog = new JTextArea();
    private final MessageBar messages = new MessageBar();
    private final JLabel  lblState   = new JLabel(CncText.get("state.off"), SwingConstants.CENTER);
    private final JLabel[] work = new JLabel[3], machine = new JLabel[3];
    private final JLabel  lblFeed = new JLabel("-");
    private final List<JComponent> idleOnly = new ArrayList<>(), connectedOnly = new ArrayList<>(),
            jogOnly = new ArrayList<>();
    private final ButtonGroup stepGroup = new ButtonGroup();
    private double  jogStep = 1;             // 0 = continuo
    private final JCheckBox chkKeys = new JCheckBox(CncText.get("jog.keys"));
    private int     jogKey;                  // tasto che tiene attivo il jog continuo

    // Lavorazione
    private final Map<OperationType, JLabel> diameterLabels = new java.util.EnumMap<>(OperationType.class);
    private final Map<OperationType, JLabel> rpmLabels = new java.util.EnumMap<>(OperationType.class);
    private JSpinner spnMaxRpm;

    // Comandi di movimento dall'AI (MCP): spenti a ogni avvio, li abilita solo l'utente
    private static final int REMOTE_CONFIRM_SEC = 120;
    private static final double REMOTE_MAX_XY = 100, REMOTE_MAX_Z = 10;
    private final JCheckBox chkRemote = new JCheckBox(CncText.get("remote.enable"));
    private String remoteRequest;           // conferma a schermo in attesa di risposta
    private String remoteOutcome = "";
    private final JComboBox<String> cmbProgram = new JComboBox<>();
    private final JTextArea txtWarnings = new JTextArea();
    private final JLabel lblInfo = new JLabel(" ");
    private final JSlider slider = new JSlider(0, 1000, 1000);
    private final JProgressBar progress = new JProgressBar();
    private final JButton btnStart  = new JButton(CncText.get("btn.start"));
    private final JButton btnPause  = new JButton(CncText.get("btn.pause"));
    private final JButton btnStop   = new JButton(CncText.get("btn.stop"));
    private final JButton btnReset  = new JButton(CncText.get("btn.reset"));
    private final JButton btnExport = new JButton(CncText.get("btn.export"));
    private final JLabel  lblLine = new JLabel(" ");
    private CncJob.Plan running;            // job caricato, in attesa o in corso
    private String      runningId = "";
    private boolean     opening;

    private static final Color COLOR_OK = new Color(40, 130, 80), COLOR_ERROR = new Color(190, 40, 40),
            COLOR_BUSY = new Color(100, 110, 125), COLOR_WAIT = new Color(200, 120, 0);

    private final JTextArea console = new JTextArea();
    private final JTextField txtCommand = new JTextField();

    public CncWindow(EditorState editor) {
        super(CncText.get("window.title"));
        this.editor = editor;
        this.settings = CncSettings.load(CncSettings.defaultFile());
        this.grbl = settings.network ? remote : local;
        AppIcons.install(this);
        debounce = new Timer(250, e -> requestGeneration());
        debounce.setRepeats(false);
        wireControls();
        buildUi();
        messages.info(CncText.get("conn.none"));
        refreshPorts();
        local.addListener(new Events(local));
        remote.addListener(new Events(remote));
        new Timer(100, e -> flushConsole()).start();
        updateEnabled();

        // Segue il disegno dell'editor: si rigenera quando la geometria cambia
        Timer watch = new Timer(700, e -> {
            if (isShowing() && running == null && !debounce.isRunning() && !PcbSnapshot.of(editor).equals(generatedFrom))
                requestGeneration();
        });
        watch.start();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this::onKey);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { if (confirmClose()) { chkRemote.setSelected(false); setVisible(false); } }
            @Override public void windowDeactivated(WindowEvent e) { jogKey = 0; grbl.jogStop(); }
        });
        setMinimumSize(new Dimension(1120, 720));
        setSize(1320, 860);
    }

    public CncSettings    getSettings()   { return settings; }
    public CncMachine     getController() { return grbl; }
    /** Esito dell'ultimo comando inviato alla macchina. */
    public String         lastReply()     { return lastReply; }

    /** Da chiamare prima di chiudere la finestra o l'applicazione; false se l'utente preferisce restare. */
    public boolean confirmClose() {
        // In rete il job vive su CNCBridge: si può uscire, ma va detto chiaramente
        if (!jobOpen() || grbl == remote && confirm(CncText.get("dlg.leaveRunning"))) {
            grbl.disconnect();
            saveSettings();
            return true;
        }
        if (grbl == local)
            JOptionPane.showMessageDialog(this, CncText.get("dlg.closeRunning"), getTitle(), JOptionPane.WARNING_MESSAGE);
        return false;
    }

    private boolean jobOpen() { CncMachine.Job j = grbl.job(); return j.active() || j.waiting(); }

    /** Ricarica nei controlli le impostazioni modificate dall'esterno (MCP) e rigenera. */
    public void settingsChangedExternally() {
        getContentPane().removeAll();
        idleOnly.clear(); connectedOnly.clear(); jogOnly.clear(); diameterLabels.clear(); rpmLabels.clear();
        buildUi();
        refreshPorts();
        updateEnabled();
        revalidate();
        saveSettings();
        requestGeneration();
    }

    // ===== Costruzione dell'interfaccia =====

    /** Azioni dei controlli persistenti: una volta sola, perché buildUi può essere ripetuto. */
    private void wireControls() {
        btnRefresh.addActionListener(e -> refreshPorts());
        btnConnect.addActionListener(e -> toggleConnection());
        btnCnc.addActionListener(e -> run(remote::connectCnc));
        ButtonGroup g = new ButtonGroup();
        g.add(rdoUsb); g.add(rdoNet);
        btnExport.addActionListener(e -> exportGcode());
        btnStart.addActionListener(e -> startSelected());
        btnPause.addActionListener(e -> togglePause());
        btnStop.addActionListener(e -> grbl.stop(CncText.get("job.userStop")));
        btnReset.addActionListener(e -> grbl.emergencyReset());
        cmbProgram.addActionListener(e -> { if (!loadingUi) programSelected(); });
        slider.addChangeListener(e -> { if (running == null) preview.setProgress(slider.getValue() / 1000.0); });
        txtCommand.addActionListener(e -> {
            String cmd = txtCommand.getText();
            run(() -> { grbl.command(cmd); txtCommand.setText(""); });
        });
    }

    private void buildUi() {
        loadingUi = true;
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(CncText.get("tab.connection"), connectionPanel());
        tabs.addTab(CncText.get("tab.machine"), scroll(machinePanel()));
        tabs.addTab(CncText.get("tab.job"), scroll(jobPanel()));
        tabs.addTab(CncText.get("tab.console"), consolePanel());
        tabs.setPreferredSize(new Dimension(410, 700));
        JPanel left = new JPanel(new BorderLayout(0, 6));
        left.setBorder(new EmptyBorder(8, 8, 8, 0));
        lblState.setOpaque(true);
        lblState.setFont(lblState.getFont().deriveFont(Font.BOLD, 15f));
        lblState.setBorder(new EmptyBorder(7, 8, 7, 8));
        left.add(lblState, BorderLayout.NORTH);
        left.add(tabs, BorderLayout.CENTER);

        setLayout(new BorderLayout(8, 0));
        add(left, BorderLayout.WEST);
        add(previewPanel(), BorderLayout.CENTER);
        add(messages, BorderLayout.SOUTH);
        loadingUi = false;
        updateDiameterLabels();
        showLink();
    }

    private static JScrollPane scroll(JComponent c) {
        JPanel top = new JPanel(new BorderLayout());
        top.add(c, BorderLayout.NORTH);
        JScrollPane s = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        s.setBorder(null);
        s.getVerticalScrollBar().setUnitIncrement(16);
        return s;
    }

    private static JPanel section(String title, LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title), new EmptyBorder(2, 6, 6, 6)));
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    private static JPanel column() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(new EmptyBorder(6, 4, 6, 4));
        return p;
    }

    private static JButton compact(String text, Runnable action) {
        JButton b = new JButton(text);
        b.setMargin(new Insets(4, 6, 4, 6));
        b.setFocusPainted(false);
        if (action != null) b.addActionListener(e -> action.run());
        return b;
    }

    private JButton idle(JButton b)      { idleOnly.add(b); return b; }
    private JButton connected(JButton b) { connectedOnly.add(b); return b; }

    /** Cavo o rete, con l'esito sempre visibile. */
    private JPanel connectionPanel() {
        JPanel col = column();
        JPanel mode = section(CncText.get("sec.connection"), new GridLayout(2, 1, 0, 2));
        mode.add(rdoUsb); mode.add(rdoNet);
        col.add(mode);

        CardLayout cards = new CardLayout();
        JPanel params = new JPanel(cards);
        params.setAlignmentX(LEFT_ALIGNMENT);
        JPanel usb = section(CncText.get("sec.usb"), new GridBagLayout());
        JPanel portRow = new JPanel(new BorderLayout(4, 0));
        cmbPort.setPreferredSize(new Dimension(180, 30));
        btnRefresh.setMargin(new Insets(4, 6, 4, 6));
        btnRefresh.setToolTipText(CncText.get("tip.refresh"));
        portRow.add(cmbPort, BorderLayout.CENTER); portRow.add(btnRefresh, BorderLayout.EAST);
        row(usb, 0, CncText.get("lbl.port"), portRow);
        cmbBaud.setSelectedItem(settings.baud);
        row(usb, 1, CncText.get("lbl.baud"), cmbBaud);
        JPanel net = section(CncText.get("sec.net"), new GridBagLayout());
        txtHost.setText(settings.host);
        txtHost.putClientProperty("JTextField.placeholderText", CncText.get("hint.host"));
        spnNetPort.setEditor(new JSpinner.NumberEditor(spnNetPort, "0"));
        spnNetPort.setValue(settings.netPort);
        txtToken.setText(settings.token);
        txtToken.putClientProperty("JTextField.placeholderText", CncText.get("hint.token"));
        row(net, 0, CncText.get("lbl.host"), txtHost);
        row(net, 1, CncText.get("lbl.netPort"), spnNetPort);
        row(net, 2, CncText.get("lbl.token"), txtToken);
        params.add(usb, "usb"); params.add(net, "net");
        col.add(params);
        (settings.network ? rdoNet : rdoUsb).setSelected(true);
        cards.show(params, settings.network ? "net" : "usb");
        for (var l : rdoUsb.getItemListeners()) rdoUsb.removeItemListener(l);
        rdoUsb.addItemListener(e -> {
            settings.network = rdoNet.isSelected() || !rdoUsb.isSelected();
            grbl = settings.network ? remote : local;
            cards.show(params, settings.network ? "net" : "usb");
            showLink();
        });

        JPanel buttons = new JPanel(new GridLayout(1, 2, 6, 0));
        buttons.setBorder(new EmptyBorder(6, 6, 6, 6));
        buttons.setAlignmentX(LEFT_ALIGNMENT);
        buttons.add(btnConnect); buttons.add(btnCnc);
        btnCnc.setToolTipText(CncText.get("tip.connectCnc"));
        col.add(buttons);

        lblOutcome.setEditable(false); lblOutcome.setLineWrap(true); lblOutcome.setWrapStyleWord(true);
        lblOutcome.setFont(lblOutcome.getFont().deriveFont(Font.BOLD, 13f));
        lblOutcome.setBorder(new EmptyBorder(8, 10, 8, 10));
        lblOutcome.setRows(3);
        lblOutcome.setAlignmentX(LEFT_ALIGNMENT);
        col.add(lblOutcome);

        connLog.setEditable(false); connLog.setLineWrap(true); connLog.setWrapStyleWord(true);
        JScrollPane log = new JScrollPane(connLog);
        log.setBorder(BorderFactory.createTitledBorder(CncText.get("sec.connLog")));
        JPanel p = new JPanel(new BorderLayout());
        p.add(col, BorderLayout.NORTH);
        p.add(log, BorderLayout.CENTER);
        return p;
    }

    private void outcome(String text, Color color) {
        lblOutcome.setText(text);
        lblOutcome.setBackground(color);
        lblOutcome.setForeground(Color.WHITE);
        if (color == COLOR_ERROR || color == COLOR_WAIT) messages.error(text);
        else if (color == COLOR_OK) messages.ok(text);
        else messages.info(text);
        connLog.append(java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + "  " + text + "\n");
        connLog.setCaretPosition(connLog.getDocument().getLength());
    }

    private JPanel machinePanel() {
        JPanel col = column();

        JPanel dro = section(CncText.get("sec.position"), new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(1, 4, 1, 4); c.fill = GridBagConstraints.HORIZONTAL;
        c.gridy = 0; c.gridx = 1; c.weightx = 1; dro.add(new JLabel(CncText.get("lbl.work"), SwingConstants.RIGHT), c);
        c.gridx = 2; dro.add(new JLabel(CncText.get("lbl.machine"), SwingConstants.RIGHT), c);
        String[] axes = {"X", "Y", "Z"};
        for (int i = 0; i < 3; i++) {
            final String axis = axes[i];
            work[i] = new JLabel("-", SwingConstants.RIGHT);
            work[i].setFont(new Font(Font.MONOSPACED, Font.BOLD, 20));
            machine[i] = new JLabel("-", SwingConstants.RIGHT);
            machine[i].setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            JLabel name = new JLabel(axis);
            name.setFont(name.getFont().deriveFont(Font.BOLD, 16f));
            c.gridy = i + 1; c.gridx = 0; c.weightx = 0; dro.add(name, c);
            c.gridx = 1; c.weightx = 1; dro.add(work[i], c);
            c.gridx = 2; dro.add(machine[i], c);
            c.gridx = 3; c.weightx = 0;
            dro.add(idle(compact(CncText.get("btn.zeroAxis", axis), () -> run(() -> zero(axis, selectedPlan())))), c);
        }
        c.gridy = 4; c.gridx = 0; c.gridwidth = 4; dro.add(lblFeed, c);
        JPanel zero = new JPanel(new GridLayout(2, 2, 4, 4));
        zero.add(idle(compact(CncText.get("btn.zeroXY"), () -> run(() -> zero("XY", selectedPlan())))));
        zero.add(idle(compact(CncText.get("btn.zeroXYZ"), () -> run(() -> zero("XYZ", selectedPlan())))));
        zero.add(idle(compact(CncText.get("btn.gotoXY"), this::goToZero)));
        zero.add(idle(compact(CncText.get("btn.raiseZ"), this::raiseZ)));
        c.gridy = 5; c.insets = new Insets(6, 4, 1, 4); dro.add(zero, c);
        col.add(dro);

        col.add(jogPanel());

        // È un dato della macchina, non della lavorazione: la percentuale si imposta in ogni lavorazione
        JPanel spindle = section(CncText.get("sec.spindle"), new GridBagLayout());
        spnMaxRpm = spinner(settings.maxRpm, 1, 100000, 500, v -> settings.maxRpm = v, true);
        spnMaxRpm.setToolTipText(CncText.get("tip.maxRpm"));
        row(spindle, 0, CncText.get("lbl.maxRpm"), spnMaxRpm);
        JPanel remote = section(CncText.get("sec.remote"), new BorderLayout());
        chkRemote.setToolTipText(CncText.get("remote.tip"));
        remote.add(chkRemote, BorderLayout.CENTER);

        JPanel probe = section(CncText.get("sec.probe"), new GridBagLayout());
        int r = 0;
        row(probe, r++, CncText.get("lbl.probePlate"), spinner(settings.probePlateMm, 0, 50, 0.01, v -> settings.probePlateMm = v, false));
        row(probe, r++, CncText.get("lbl.probeMax"), spinner(settings.probeMaxMm, 0.5, 60, 1, v -> settings.probeMaxMm = v, false));
        c = new GridBagConstraints();
        c.gridy = r; c.gridwidth = 2; c.fill = GridBagConstraints.HORIZONTAL;
        probe.add(idle(compact(CncText.get("btn.probe"), this::probe)), c);
        col.add(probe);
        col.add(spindle);
        col.add(remote);

        JPanel ovr = section(CncText.get("sec.override"), new GridLayout(2, 4, 4, 4));
        overrideRow(ovr, CncText.get("lbl.ovrFeed"), 0x92, 0x90, 0x91);
        overrideRow(ovr, CncText.get("lbl.ovrSpindle"), 0x9B, 0x99, 0x9A);
        col.add(ovr);

        JPanel misc = new JPanel(new GridLayout(1, 2, 4, 4));
        misc.setBorder(new EmptyBorder(6, 6, 0, 6));
        misc.setAlignmentX(LEFT_ALIGNMENT);
        misc.add(connected(compact(CncText.get("btn.unlock"), () -> run(() -> grbl.command("$X")))));
        misc.add(connected(compact(CncText.get("btn.home"), this::home)));
        col.add(misc);
        return col;
    }

    private void overrideRow(JPanel p, String label, int minus, int reset, int plus) {
        p.add(new JLabel(label));
        p.add(connected(compact("−10%", () -> grbl.realtime(minus))));
        p.add(connected(compact("100%", () -> grbl.realtime(reset))));
        p.add(connected(compact("+10%", () -> grbl.realtime(plus))));
    }

    private JPanel jogPanel() {
        JPanel box = section(CncText.get("sec.jog"), new BorderLayout(0, 6));
        JPanel steps = new JPanel(new GridLayout(1, 5, 3, 0));
        for (double v : new double[]{0.01, 0.1, 1, 10, 0}) {
            JToggleButton b = new JToggleButton(v == 0 ? CncText.get("jog.continuous") : CncText.n(v));
            b.setMargin(new Insets(4, 2, 4, 2));
            b.setFocusPainted(false);
            b.setSelected(v == jogStep);
            b.addActionListener(e -> jogStep = v);
            stepGroup.add(b);
            steps.add(b);
        }
        box.add(steps, BorderLayout.NORTH);

        JPanel pad = new JPanel(new GridLayout(3, 4, 4, 4));
        pad.add(jogButton("↖", -1, 1, 0));  pad.add(jogButton("Y+", 0, 1, 0));
        pad.add(jogButton("↗", 1, 1, 0));   pad.add(jogButton("Z+", 0, 0, 1));
        pad.add(jogButton("X−", -1, 0, 0));
        JButton stop = connected(compact(CncText.get("jog.stop"), () -> grbl.jogStop()));
        stop.setForeground(new Color(190, 30, 30));
        pad.add(stop);
        pad.add(jogButton("X+", 1, 0, 0));  pad.add(new JLabel());
        pad.add(jogButton("↙", -1, -1, 0)); pad.add(jogButton("Y−", 0, -1, 0));
        pad.add(jogButton("↘", 1, -1, 0));  pad.add(jogButton("Z−", 0, 0, -1));
        pad.setPreferredSize(new Dimension(340, 126));
        box.add(pad, BorderLayout.CENTER);

        JPanel south = new JPanel(new GridBagLayout());
        row(south, 0, CncText.get("lbl.jogFeedXy"), spinner(settings.jogFeedXy, 1, 20000, 50, v -> settings.jogFeedXy = v, false));
        row(south, 1, CncText.get("lbl.jogFeedZ"), spinner(settings.jogFeedZ, 1, 5000, 10, v -> settings.jogFeedZ = v, false));
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = 2; c.gridwidth = 2; c.anchor = GridBagConstraints.WEST;
        chkKeys.setToolTipText(CncText.get("jog.keys.tip"));
        south.add(chkKeys, c);
        box.add(south, BorderLayout.SOUTH);
        return box;
    }

    private JButton jogButton(String text, int dx, int dy, int dz) {
        JButton b = compact(text, null);
        jogOnly.add(b);
        b.setFont(b.getFont().deriveFont(Font.BOLD, 14f));
        b.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e)  {
                if (b.isEnabled() && SwingUtilities.isLeftMouseButton(e)) jog(dx, dy, dz);
            }
            @Override public void mouseReleased(MouseEvent e) { if (jogStep == 0) grbl.jogStop(); }
        });
        return b;
    }

    private void jog(int dx, int dy, int dz) {
        double feed = dz != 0 ? settings.jogFeedZ : settings.jogFeedXy;
        run(() -> {
            if (jogStep == 0) grbl.jogStart(dx, dy, dz, feed);
            else grbl.jogStep(dx * jogStep, dy * jogStep, dz * jogStep, feed);
        });
    }

    /** Jog da tastiera: frecce per X/Y, PagSu/PagGiù per Z. Attivo solo con l'opzione spuntata. */
    private boolean onKey(KeyEvent e) {
        if (!chkKeys.isSelected() || !isActive()) return false;
        if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner()
                instanceof javax.swing.text.JTextComponent) return false;
        int dx = 0, dy = 0, dz = 0;
        switch (e.getKeyCode()) {
            case KeyEvent.VK_LEFT -> dx = -1;  case KeyEvent.VK_RIGHT -> dx = 1;
            case KeyEvent.VK_UP -> dy = 1;     case KeyEvent.VK_DOWN -> dy = -1;
            case KeyEvent.VK_PAGE_UP -> dz = 1; case KeyEvent.VK_PAGE_DOWN -> dz = -1;
            default -> { return false; }
        }
        if (e.getID() == KeyEvent.KEY_PRESSED && jogKey == 0) {     // ignora la ripetizione automatica
            jogKey = e.getKeyCode();
            if (grbl.link() == CncMachine.Link.CONNECTED && !grbl.jobActive()) jog(dx, dy, dz);
        } else if (e.getID() == KeyEvent.KEY_RELEASED && e.getKeyCode() == jogKey) {
            jogKey = 0;
            if (jogStep == 0) grbl.jogStop();
        }
        return true;
    }

    private JPanel jobPanel() {
        JPanel col = column();
        JPanel g = section(CncText.get("sec.general"), new GridBagLayout());
        JComboBox<String> origin = new JComboBox<>();
        for (OriginMode m : OriginMode.values()) origin.addItem(CncText.get("origin." + m.name()));
        origin.setSelectedIndex(settings.origin.ordinal());
        origin.addActionListener(e -> { settings.origin = OriginMode.values()[origin.getSelectedIndex()]; changed(); });
        int r = 0;
        row(g, r++, CncText.get("lbl.origin"), origin);
        row(g, r++, CncText.get("lbl.safeZ"), spinner(settings.safeZMm, 0.1, 50, 0.5, v -> settings.safeZMm = v, true));
        row(g, r++, CncText.get("lbl.endZ"), spinner(settings.endZMm, 0.1, 100, 1, v -> settings.endZMm = v, true));
        row(g, r, CncText.get("lbl.spinUp"), spinner(settings.spinUpSec, 0, 60, 1, v -> settings.spinUpSec = v, true));
        col.add(g);

        JTabbedPane ops = new JTabbedPane();
        ops.setAlignmentX(LEFT_ALIGNMENT);
        for (OperationType t : OperationType.values()) ops.addTab(CncText.get("op.short." + t.key), opPanel(t));
        col.add(ops);
        return col;
    }

    private JPanel opPanel(OperationType type) {
        OperationSettings o = settings.op(type);
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(new EmptyBorder(8, 8, 8, 8));
        int r = 0;
        JCheckBox on = new JCheckBox(CncText.get("lbl.enabled"), o.enabled);
        on.addActionListener(e -> { o.enabled = on.isSelected(); changed(); });
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r++; c.gridwidth = 2; c.anchor = GridBagConstraints.WEST;
        p.add(on, c);

        JComboBox<String> tool = new JComboBox<>(new String[]{CncText.get("tool.type.v"), CncText.get("tool.type.cyl")});
        tool.setSelectedIndex(o.toolType.ordinal());
        row(p, r++, CncText.get("lbl.toolType"), tool);
        JLabel lDia = new JLabel();
        JSpinner dia = spinner(o.diameterMm, 0.01, 30, 0.1, v -> o.diameterMm = v, true);
        row(p, r++, lDia, dia);
        JLabel lAngle = new JLabel(CncText.get("lbl.angle")), lTip = new JLabel(CncText.get("lbl.tip"));
        JSpinner angle = spinner(o.angleDeg, 1, 179, 5, v -> o.angleDeg = v, true);
        JSpinner tip = spinner(o.tipMm, 0, 10, 0.05, v -> o.tipMm = v, true);
        row(p, r++, lAngle, angle);
        row(p, r++, lTip, tip);
        JLabel eff = new JLabel();
        eff.setFont(eff.getFont().deriveFont(Font.BOLD));
        diameterLabels.put(type, eff);
        JLabel lEff = new JLabel(CncText.get("lbl.effective"));
        row(p, r++, lEff, eff);
        row(p, r++, CncText.get("lbl.spindle"), spinner(o.spindlePct, 1, 100, 5, v -> o.spindlePct = v, true));
        JLabel rpm = new JLabel();
        rpmLabels.put(type, rpm);
        row(p, r++, CncText.get("lbl.rpm"), rpm);
        row(p, r++, CncText.get("lbl.depth"), spinner(o.depthMm, 0.005, 50, type == OperationType.ENGRAVE ? 0.01 : 0.1,
                v -> o.depthMm = v, true));
        row(p, r++, CncText.get("lbl.step"), spinner(o.stepMm, 0.005, 50, type == OperationType.ENGRAVE ? 0.01 : 0.1,
                v -> o.stepMm = v, true));
        if (type != OperationType.DRILL)
            row(p, r++, CncText.get("lbl.feed"), spinner(o.feedMmMin, 1, 10000, 10, v -> o.feedMmMin = v, true));
        row(p, r++, CncText.get("lbl.plunge"), spinner(o.plungeMmMin, 1, 5000, 10, v -> o.plungeMmMin = v, true));

        switch (type) {
            case ENGRAVE -> {
                row(p, r++, CncText.get("lbl.passes"), intSpinner(settings.passes, 1, 50, 1, v -> settings.passes = v));
                row(p, r, CncText.get("lbl.overlap"), spinner(settings.overlapPct, 0, 90, 5, v -> settings.overlapPct = v, true));
            }
            case DRILL -> {
                JCheckBox single = new JCheckBox(CncText.get("lbl.singleDrill"), settings.singleDrill);
                single.setToolTipText(CncText.get("tip.singleDrill"));
                c = new GridBagConstraints();
                c.gridy = r; c.gridwidth = 2; c.anchor = GridBagConstraints.WEST;
                p.add(single, c);
                Runnable sync = () -> { dia.setEnabled(settings.singleDrill); tool.setEnabled(settings.singleDrill); };
                single.addActionListener(e -> { settings.singleDrill = single.isSelected(); sync.run(); changed(); });
                sync.run();
            }
            case CUT -> {
                row(p, r++, CncText.get("lbl.tabs"), intSpinner(settings.tabs, 0, 16, 2, v -> settings.tabs = v));
                row(p, r++, CncText.get("lbl.tabWidth"), spinner(settings.tabWidthMm, 0.1, 30, 0.5, v -> settings.tabWidthMm = v, true));
                row(p, r, CncText.get("lbl.tabHeight"), spinner(settings.tabHeightMm, 0.05, 20, 0.1, v -> settings.tabHeightMm = v, true));
            }
        }
        Runnable syncTool = () -> {
            boolean v = o.toolType == ToolType.V_BIT;
            for (JComponent x : new JComponent[]{lAngle, angle, lTip, tip, lEff, eff}) x.setVisible(v);
            lDia.setText(CncText.get(v ? "lbl.shank" : "lbl.diameter"));
        };
        tool.addActionListener(e -> { o.toolType = ToolType.values()[tool.getSelectedIndex()]; syncTool.run(); changed(); });
        syncTool.run();
        JPanel top = new JPanel(new BorderLayout());
        top.add(p, BorderLayout.NORTH);
        return top;
    }

    private JPanel consolePanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(new EmptyBorder(6, 4, 6, 4));
        console.setEditable(false);
        console.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        p.add(new JScrollPane(console), BorderLayout.CENTER);
        txtCommand.putClientProperty("JTextField.placeholderText", CncText.get("console.hint"));
        p.add(txtCommand, BorderLayout.SOUTH);
        return p;
    }

    private JPanel previewPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(new EmptyBorder(8, 0, 8, 8));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        cmbProgram.setPreferredSize(new Dimension(300, 32));
        opts.add(new JLabel(CncText.get("lbl.program")));
        opts.add(cmbProgram);
        JCheckBox paths = new JCheckBox(CncText.get("chk.paths"), true), rapids = new JCheckBox(CncText.get("chk.rapids"));
        paths.addActionListener(e -> preview.setShowPaths(paths.isSelected()));
        rapids.addActionListener(e -> preview.setShowRapids(rapids.isSelected()));
        preview.setShowPaths(true); preview.setShowRapids(false);
        opts.add(paths); opts.add(rapids);
        opts.add(compact(CncText.get("btn.fit"), preview::fit));
        top.add(opts, BorderLayout.WEST);
        p.add(top, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout());
        center.add(preview, BorderLayout.CENTER);
        slider.setToolTipText(CncText.get("tip.slider"));
        center.add(slider, BorderLayout.SOUTH);
        p.add(center, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 6));
        south.add(lblInfo, BorderLayout.NORTH);
        txtWarnings.setEditable(false);
        txtWarnings.setLineWrap(true); txtWarnings.setWrapStyleWord(true);
        JScrollPane ws = new JScrollPane(txtWarnings);
        ws.setPreferredSize(new Dimension(300, 74));
        south.add(ws, BorderLayout.CENTER);
        JPanel run = new JPanel(new BorderLayout(0, 6));
        JPanel buttons = new JPanel(new GridLayout(1, 5, 6, 0));
        btnStop.setToolTipText(CncText.get("tip.stop"));
        btnReset.setToolTipText(CncText.get("tip.reset"));
        btnReset.setBackground(new Color(200, 40, 40)); btnReset.setForeground(Color.WHITE);
        btnStart.setFont(btnStart.getFont().deriveFont(Font.BOLD));
        for (JButton b : new JButton[]{btnExport, btnStart, btnPause, btnStop, btnReset}) {
            b.setMargin(new Insets(8, 6, 8, 6));
            buttons.add(b);
        }
        run.add(buttons, BorderLayout.CENTER);
        progress.setStringPainted(true);
        progress.setPreferredSize(new Dimension(200, 24));
        lblLine.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JPanel below = new JPanel(new BorderLayout(0, 2));
        below.add(progress, BorderLayout.NORTH);
        below.add(lblLine, BorderLayout.SOUTH);
        run.add(below, BorderLayout.SOUTH);
        south.add(run, BorderLayout.SOUTH);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private static void row(JPanel p, int y, String label, JComponent field) { row(p, y, new JLabel(label), field); }

    private static void row(JPanel p, int y, JLabel label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y; c.gridx = 0; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(2, 2, 2, 8);
        p.add(label, c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.insets = new Insets(2, 0, 2, 2);
        p.add(field, c);
    }

    private JSpinner spinner(double value, double min, double max, double step, DoubleConsumer set, boolean affectsJob) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, value)), min, max, step));
        s.setEditor(new JSpinner.NumberEditor(s, "0.###"));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(7);
        s.addChangeListener(e -> {
            set.accept(((Number) s.getValue()).doubleValue());
            if (affectsJob) changed();
        });
        return s;
    }

    private JSpinner intSpinner(int value, int min, int max, int step, Consumer<Integer> set) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, value)), min, max, step));
        s.addChangeListener(e -> { set.accept((Integer) s.getValue()); changed(); });
        return s;
    }

    // ===== Generazione =====

    private void changed() {
        if (loadingUi) return;
        updateDiameterLabels();
        upToDate = false;
        updateEnabled();
        debounce.restart();
    }

    private void updateDiameterLabels() {
        diameterLabels.forEach((t, l) -> l.setText(CncText.n(settings.op(t).effectiveDiameter()) + " mm"));
        rpmLabels.forEach((t, l) -> l.setText(CncText.get("info.rpm",
                String.valueOf(Math.round(settings.maxRpm * settings.op(t).spindlePct / 100)))));
    }

    private void requestGeneration() {
        if (running != null) return;            // a lavorazione in corso il programma non cambia
        debounce.stop();
        upToDate = false;
        updateEnabled();
        PcbSnapshot pcb = PcbSnapshot.of(editor);
        CncSettings copy = settings.copy();
        generatedFrom = pcb;
        int id = ++requestId;
        worker.submit(() -> {
            CncJob result;
            try { result = ToolpathGenerator.generate(pcb, copy); }
            catch (RuntimeException ex) {
                ex.printStackTrace();
                result = null;
            }
            CncJob r = result;
            SwingUtilities.invokeLater(() -> { if (id == requestId) showJob(r); });
        });
    }

    private void showJob(CncJob j) {
        if (j == null) {
            job = null;
            txtWarnings.setText(CncText.get("err.internal"));
            updateEnabled();
            return;
        }
        int sel = cmbProgram.getSelectedIndex();
        String name = sel > 0 ? cmbProgram.getItemAt(sel) : null;
        job = j;
        loadingUi = true;
        cmbProgram.removeAllItems();
        cmbProgram.addItem(CncText.get("prog.all"));
        int again = 0;
        for (CncJob.Plan p : j.plans()) {
            String item = p.name() + " · " + p.tools();
            cmbProgram.addItem(item);
            if (name != null && name.split(" · ")[0].equals(p.name())) again = cmbProgram.getItemCount() - 1;
        }
        cmbProgram.setSelectedIndex(again);
        loadingUi = false;
        List<String> notes = new ArrayList<>();
        for (String e : j.errors)   notes.add("✖ " + e);
        for (String w : j.warnings) notes.add("⚠ " + w);
        txtWarnings.setText(notes.isEmpty() ? CncText.get("warn.none") : String.join("\n", notes));
        txtWarnings.setForeground(notes.isEmpty() ? new Color(30, 110, 60) : new Color(165, 60, 0));
        txtWarnings.setCaretPosition(0);
        preview.setJob(j);
        upToDate = true;
        programSelected();
    }

    private CncJob.Plan selectedPlan() {
        int i = cmbProgram.getSelectedIndex() - 1;
        if (job == null || i < 0) return null;
        List<CncJob.Plan> plans = job.plans();
        return i >= plans.size() ? null : plans.get(i);
    }

    private void programSelected() {
        slider.setValue(1000);
        preview.setProgress(1);     // se il cursore era già a fine corsa setValue non genera eventi
        CncJob.Plan p = selectedPlan();
        if (p != null) {
            preview.setSelected(p.first(), p.first() + p.programs().size());
            OperationSettings o = p.programs().get(0).settings;
            lblInfo.setText(CncText.get("info.program",
                    String.valueOf(p.programs().stream().mapToInt(x -> x.lines.size()).sum()),
                    CncText.n(p.programs().stream().mapToDouble(x -> x.cutLengthMm).sum() / 1000), time(p.seconds()),
                    CncText.n(o.spindlePct), String.valueOf(Math.round(settings.maxRpm * o.spindlePct / 100)),
                    CncText.n(o.depthMm)));
        } else {
            preview.selectAll();
            lblInfo.setText(job == null || job.programs.isEmpty() ? " " : CncText.get("info.select"));
        }
        updateEnabled();
    }

    private static String time(double sec) {
        long s = Math.round(sec);
        return s >= 3600 ? String.format("%d:%02d:%02d h", s / 3600, s / 60 % 60, s % 60)
                         : String.format("%d:%02d min", s / 60, s % 60);
    }

    private void saveSettings() {
        try { settings.save(CncSettings.defaultFile()); }
        catch (IOException ex) { appendConsole("! " + ex.getMessage()); }
    }

    // ===== Azioni =====

    private interface Action { void run() throws IOException; }

    private void run(Action a) {
        try { a.run(); }
        catch (IOException ex) { error(ex.getMessage()); }
    }

    /** Problemi e rifiuti vanno nella barra in basso: nessuna finestra da chiudere. */
    private void error(String message) {
        messages.error(message);
        appendConsole("✖ " + message);
    }

    private boolean confirm(String message) {
        return JOptionPane.showConfirmDialog(this, message, getTitle(),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private void refreshPorts() {
        Object current = cmbPort.getSelectedItem();
        String want = current instanceof SerialPorts.Info i ? i.name() : settings.port;
        cmbPort.removeAllItems();
        for (SerialPorts.Info i : SerialPorts.list()) {
            cmbPort.addItem(i);
            if (i.name().equals(want)) cmbPort.setSelectedItem(i);
        }
    }

    private void toggleConnection() {
        if (grbl.link() != CncMachine.Link.DISCONNECTED) {
            if (grbl == local && jobOpen()) { error(CncText.get("dlg.closeRunning")); return; }
            if (jobOpen() && !confirm(CncText.get("dlg.leaveRunning"))) return;
            grbl.disconnect();
            return;
        }
        CncMachine m = grbl;
        Action open;
        if (settings.network) {
            settings.host = txtHost.getText().trim();
            settings.netPort = (Integer) spnNetPort.getValue();
            settings.token = txtToken.getText().trim();
            if (settings.host.isEmpty() || settings.token.isEmpty()) {
                outcome(CncText.get("err.netFields"), COLOR_ERROR);
                return;
            }
            open = () -> remote.connect(settings.host, settings.netPort, settings.token);
        } else {
            if (!(cmbPort.getSelectedItem() instanceof SerialPorts.Info port)) return;
            settings.port = port.name();
            settings.baud = (Integer) cmbBaud.getSelectedItem();
            open = () -> local.connect(SerialPorts.create(settings.port, settings.baud));
        }
        saveSettings();
        // L'apertura può durare qualche secondo: fuori dall'EDT
        opening = true;
        showLink();
        if (m == local) outcome(CncText.get("conn.usbOpening", settings.port), COLOR_BUSY);
        Thread t = new Thread(() -> {
            String err = null;
            try { open.run(); }
            catch (IOException ex) { err = ex.getMessage(); }
            String e = err;
            SwingUtilities.invokeLater(() -> {
                opening = false;
                showLink();
                if (e != null && m == local) outcome(e, COLOR_ERROR);     // in rete l'esito arriva già da onLink
            });
        }, "cnc-connect");
        t.setDaemon(true);
        t.start();
    }

    private void goToZero() { run(() -> grbl.goToZero(settings.safeZMm)); }

    private void raiseZ()   { run(() -> grbl.raiseZ(settings.safeZMm)); }

    private void home() {
        Double homing = grbl.settings().get(22);
        if (homing == null || homing == 0) { error(CncText.get("err.noHoming")); return; }
        if (confirm(CncText.get("dlg.home"))) run(() -> grbl.command("$H"));
    }

    private void probe() {
        run(() -> {
            String zeroFor = zeroFor(selectedPlan());
            if (confirm(CncText.get("dlg.probe", CncText.n(settings.probeMaxMm), CncText.n(settings.probePlateMm))))
                grbl.probeZ(settings.probeMaxMm, settings.probePlateMm, zeroFor);
        });
    }

    private void zero(String axes, CncJob.Plan plan) throws IOException {
        grbl.zero(axes, axes.contains("Z") ? zeroFor(plan) : "");
    }

    /** Punta a cui legare lo zero Z: la prima del job scelto. Senza un job scelto non si saprebbe quale punta è montata. */
    private String zeroFor(CncJob.Plan plan) throws IOException {
        if (grbl.job().waiting()) return "";            // la punta è quella della fase in attesa
        if (plan != null) return CncMachine.toolKey(plan.name(), plan.programs().get(0).toolLabel);
        if (job != null && !job.plans().isEmpty()) throw new IOException(CncText.get("err.zeroJob"));
        return "";                                      // disegno vuoto: nulla da avviare
    }

    /** Pulsante Avvia: carica il job scelto oppure, a job in attesa, dà il via alla fase successiva. */
    private void startSelected() {
        CncMachine.Job j = grbl.job();
        if (j.waiting()) { continuePhase(j); return; }
        CncJob.Plan p = selectedPlan();
        if (p == null || !upToDate) return;
        if (!PcbSnapshot.of(editor).equals(generatedFrom)) { requestGeneration(); error(CncText.get("err.stale")); return; }
        if (grbl.settings().getOrDefault(32, 0.0) != 0) {
            if (confirm(CncText.get("dlg.laser"))) run(() -> grbl.command("$32=0"));
            return;
        }
        CncProgram first = p.programs().get(0);
        if (!grbl.zeroZReady(p.name(), first.toolLabel)) { error(CncText.get("err.zeroZ", first.toolLabel)); return; }
        if (confirm(startMessage(p))) run(() -> launch(p));
    }

    private void continuePhase(CncMachine.Job j) {
        if (!grbl.canContinue()) return;
        if (!j.zeroZDone()) { error(CncText.get("err.zeroZ", j.tool())); return; }
        if (confirm(CncText.get("dlg.phase", j.phaseName(), j.tool()))) run(grbl::continueJob);
    }

    private String startMessage(CncJob.Plan plan) {
        Map<Integer, Double> g = grbl.settings();
        double[] b = plan.programs().get(0).bounds.clone();
        for (CncProgram p : plan.programs()) {
            b[0] = Math.min(b[0], p.bounds[0]); b[1] = Math.min(b[1], p.bounds[1]);
            b[2] = Math.max(b[2], p.bounds[2]); b[3] = Math.max(b[3], p.bounds[3]);
        }
        CncProgram first = plan.programs().get(0);
        StringBuilder msg = new StringBuilder(CncText.get("dlg.start", plan.name(), first.toolLabel,
                CncText.n(first.settings.spindlePct), String.valueOf(Math.round(settings.maxRpm * first.settings.spindlePct / 100)),
                CncText.n(first.settings.depthMm), CncText.n(b[0]) + " … " + CncText.n(b[2]),
                CncText.n(b[1]) + " … " + CncText.n(b[3]), time(plan.seconds())));
        if (plan.programs().size() > 1)
            msg.append("\n\n").append(CncText.get("dlg.phases", String.valueOf(plan.programs().size()), plan.tools()));
        if (!grbl.canContinue()) msg.append("\n\n").append(CncText.get("dlg.onBridge"));
        if (b[2] - b[0] > g.getOrDefault(130, 1e9) || b[3] - b[1] > g.getOrDefault(131, 1e9))
            msg.append("\n\n⚠ ").append(CncText.get("warn.travel"));
        if (plan.type() == OperationType.ENGRAVE && !job.conflicts.isEmpty())
            msg.append("\n\n⚠ ").append(CncText.get("warn.conflictStart", String.valueOf(job.conflicts.size())));
        msg.append("\n\n").append(CncText.get("dlg.disclaimer"));
        return msg.toString();
    }

    private void launch(CncJob.Plan p) throws IOException {
        saveSettings();
        JobSpec spec = p.toSpec();
        running = p;
        runningId = spec.id();
        boolean direct = grbl.canContinue();
        try {
            grbl.requireIdle();
            grbl.loadJob(spec);
            if (direct) grbl.continueJob();     // altrimenti il via si dà da CNCBridge, davanti alla macchina
        } catch (IOException ex) {
            running = null;
            if (grbl.job().waiting()) grbl.stop(ex.getMessage());
            throw ex;
        } finally { updateEnabled(); }
    }

    // ===== Comandi dall'AI (tool MCP), sull'EDT =====

    public boolean remoteEnabled()   { return chkRemote.isSelected() && isShowing(); }
    /** Descrizione della conferma in attesa, oppure null. */
    public String  remotePending()   { return remoteRequest; }
    /** Esito dell'ultima conferma richiesta: "", "confirmed", "denied", "expired" o "failed: ...". */
    public String  remoteOutcome()   { return remoteOutcome; }

    private void requireRemote() throws IOException {
        if (!remoteEnabled()) throw new IOException(CncText.get("err.remoteOff"));
        if (remoteRequest != null) throw new IOException(CncText.get("err.remotePending", remoteRequest));
    }

    private void requireRemoteReady() throws IOException {
        requireRemote();
        grbl.requireIdle();
        if (!grbl.isSettled()) throw new IOException(CncText.get("err.notSettled"));
    }

    /** Collega con le impostazioni della scheda Connessione; port è ammessa solo con il cavo USB. */
    public void remoteConnect(String port, int baud) throws IOException {
        requireRemote();
        if (grbl.link() != CncMachine.Link.DISCONNECTED) throw new IOException(CncText.get("err.alreadyConnected"));
        if (settings.network) {
            if (port != null) throw new IOException(CncText.get("err.portInNetwork"));
            toggleConnection();
            return;
        }
        String want = port == null ? settings.port : SerialPorts.canonical(port);
        int speed = baud > 0 ? baud : settings.baud;
        refreshPorts();
        for (int i = 0; i < cmbPort.getItemCount(); i++) {
            if (!(cmbPort.getItemAt(i) instanceof SerialPorts.Info info) || !info.name().equals(want)) continue;
            cmbPort.setSelectedIndex(i);
            cmbBaud.setSelectedItem(speed);
            if (!Integer.valueOf(speed).equals(cmbBaud.getSelectedItem())) throw new IOException(CncText.get("err.baud"));
            toggleConnection();
            return;
        }
        throw new IOException(CncText.get("err.portOpen", want));
    }

    public void remoteDisconnect() throws IOException {
        requireRemote();
        if (grbl.jobActive()) throw new IOException(CncText.get("dlg.closeRunning"));
        grbl.disconnect();
    }

    /** Jog incrementale; la corsa per chiamata è limitata e la velocità non supera quella del pannello. */
    public void remoteJog(double dx, double dy, double dz, double feed) throws IOException {
        requireRemoteReady();
        if (!(Math.hypot(dx, dy) <= REMOTE_MAX_XY) || !(Math.abs(dz) <= REMOTE_MAX_Z))
            throw new IOException(CncText.get("err.remoteJog", CncText.n(REMOTE_MAX_XY), CncText.n(REMOTE_MAX_Z)));
        if (Math.abs(dx) < 0.001 && Math.abs(dy) < 0.001 && Math.abs(dz) < 0.001) throw new IOException(CncText.get("err.jogZero"));
        double max = dz != 0 ? Math.min(settings.jogFeedZ, settings.jogFeedXy) : settings.jogFeedXy;
        grbl.jogStep(dx, dy, dz, feed > 0 ? Math.min(feed, max) : max);
    }

    /** @param index job di cnc_generate per cui vale lo zero Z, oppure -1 per quello scelto nel pannello */
    public void remoteZero(String axes, int index) throws IOException {
        requireRemoteReady();
        if (!axes.matches("X?Y?Z?") || axes.isEmpty()) throw new IOException(CncText.get("err.axes"));
        zero(axes, remotePlan(index));
    }

    private CncJob.Plan remotePlan(int index) throws IOException {
        if (index < 0) return selectedPlan();
        if (job == null || index >= job.plans().size()) throw new IOException(CncText.get("err.noProgram", String.valueOf(index)));
        return job.plans().get(index);
    }

    public void remoteRaiseZ() throws IOException   { requireRemoteReady(); grbl.raiseZ(settings.safeZMm); }

    public void remoteGoToZero() throws IOException { requireRemoteReady(); grbl.goToZero(settings.safeZMm); }

    public void remoteResume() throws IOException   { requireRemote(); grbl.resume(); }

    public void remoteProbe(int index) throws IOException {
        requireRemoteReady();
        String zeroFor = zeroFor(remotePlan(index));
        double max = settings.probeMaxMm, plate = settings.probePlateMm;
        askRemote(CncText.get("btn.probe"), CncText.get("dlg.probe", CncText.n(max), CncText.n(plate)),
                () -> grbl.probeZ(max, plate, zeroFor));
    }

    public void remoteHome() throws IOException {
        requireRemoteReady();
        if (grbl.settings().getOrDefault(22, 0.0) == 0) throw new IOException(CncText.get("err.noHoming"));
        askRemote(CncText.get("btn.home"), CncText.get("dlg.home"), () -> { grbl.requireIdle(); grbl.command("$H"); });
    }

    /** Chiede a schermo l'avvio del programma indicato (indice di cnc_generate). */
    public CncJob.Plan remoteStart(int index) throws IOException {
        requireRemoteReady();
        if (grbl.job().waiting()) throw new IOException(CncText.get("err.jobActive"));
        if (!upToDate || !PcbSnapshot.of(editor).equals(generatedFrom)) {
            if (!debounce.isRunning()) requestGeneration();
            throw new IOException(CncText.get("err.updating"));
        }
        if (job == null || index < 0 || index >= job.plans().size())
            throw new IOException(CncText.get("err.noProgram", String.valueOf(index)));
        if (grbl.settings().getOrDefault(32, 0.0) != 0) throw new IOException(CncText.get("err.laserMode"));
        CncJob.Plan p = job.plans().get(index);
        String tool = p.programs().get(0).toolLabel;
        if (!grbl.zeroZReady(p.name(), tool)) throw new IOException(CncText.get("err.zeroZ", tool));
        cmbProgram.setSelectedIndex(index + 1);     // l'utente vede in anteprima ciò che sta per confermare
        askRemote(p.name(), startMessage(p), () -> launch(p));
        return p;
    }

    /**
     * Mostra la richiesta dell'AI senza bloccare la chiamata MCP. Il pulsante predefinito è Annulla e senza risposta
     * la richiesta scade: nessun movimento può partire molto dopo essere stato chiesto.
     */
    private void askRemote(String what, String message, Action action) {
        remoteRequest = what;
        remoteOutcome = "";
        SwingUtilities.invokeLater(() -> {
            String yes = CncText.get("remote.yes"), no = CncText.get("remote.no");
            JOptionPane pane = new JOptionPane(CncText.get("remote.asks") + "\n\n" + message, JOptionPane.WARNING_MESSAGE,
                    JOptionPane.YES_NO_OPTION, null, new Object[]{yes, no}, no);
            JDialog dialog = pane.createDialog(this, CncText.get("remote.title"));
            boolean[] expired = {false};
            Timer timeout = new Timer(REMOTE_CONFIRM_SEC * 1000, e -> { expired[0] = true; dialog.dispose(); });
            timeout.setRepeats(false);
            timeout.start();
            toFront();
            Toolkit.getDefaultToolkit().beep();
            dialog.setVisible(true);
            timeout.stop();
            dialog.dispose();
            remoteRequest = null;
            if (expired[0]) remoteOutcome = "expired";
            else if (!yes.equals(pane.getValue()) || !remoteEnabled()) remoteOutcome = "denied";
            else {
                try { action.run(); remoteOutcome = "confirmed"; }
                catch (IOException ex) { remoteOutcome = "failed: " + ex.getMessage(); error(ex.getMessage()); }
            }
        });
    }

    private void togglePause() {
        CncMachine.Status s = grbl.status();
        if (s != null && s.is("Hold")) grbl.resume(); else grbl.pause();
    }

    private void exportGcode() {
        if (job == null || job.programs.isEmpty() || !upToDate) return;
        JFileChooser fc = new JFileChooser(editor.currentXmlFile == null ? null : editor.currentXmlFile.getParentFile());
        fc.setFileFilter(new FileNameExtensionFilter("G-code (*.nc)", "nc"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        run(() -> {
            List<File> files = export(fc.getSelectedFile(), selectedPlan() == null ? job.programs : selectedPlan().programs());
            StringBuilder sb = new StringBuilder(CncText.get("dlg.exported"));
            for (File f : files) sb.append('\n').append(f.getName());
            JOptionPane.showMessageDialog(this, sb.toString(), getTitle(), JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /** Un file per programma: {@code base_1_nome.nc}, {@code base_2_...}. */
    public static List<File> export(File base, List<CncProgram> programs) throws IOException {
        String name = base.getName().replaceAll("(?i)\\.nc$", "");
        List<File> out = new ArrayList<>();
        int i = 0;
        for (CncProgram p : programs) {
            i++;
            String suffix = p.name.toLowerCase().replaceAll("[^a-z0-9.]+", "-").replaceAll("^-|-$", "");
            File f = new File(base.getAbsoluteFile().getParentFile(), name + "_" + i + "_" + suffix + ".nc");
            Files.writeString(f.toPath(), String.join("\n", p.lines) + "\n", StandardCharsets.US_ASCII);
            out.add(f);
        }
        return out;
    }

    // ===== Eventi dalla macchina (thread interni -> EDT) =====

    private final class Events implements CncMachine.Listener {
        private final CncMachine source;
        Events(CncMachine source) { this.source = source; }

        /** Ignora la macchina non selezionata. */
        private void ui(Runnable r) { SwingUtilities.invokeLater(() -> { if (source == grbl) r.run(); }); }

        @Override public void onLink(CncMachine.Link link, String detail) {
            ui(() -> {
                showLink();
                switch (link) {
                    case CONNECTED    -> outcome(source == local ? CncText.get("conn.usbOk", settings.port, detail) : detail, COLOR_OK);
                    case CONNECTING   -> { if (!detail.isEmpty()) outcome(detail, source == remote && !opening ? COLOR_WAIT : COLOR_BUSY); }
                    case DISCONNECTED -> outcome(detail.isEmpty() ? CncText.get("conn.closed") : detail,
                            detail.isEmpty() ? COLOR_BUSY : COLOR_ERROR);
                }
            });
        }
        @Override public void onStatus(CncMachine.Status s) { ui(() -> showStatus(s)); }
        @Override public void onConsole(String text, boolean sent) {
            queueConsole((sent ? "> " : "  ") + text);
            if (!sent && text.startsWith("ALARM")) ui(() -> messages.error(GrblController.describe(text)));
        }
        @Override public void onReply(String text, boolean error) {
            // Con il cavo USB la console riporta già il comando e l'eventuale errore
            if (source == remote) queueConsole((error ? "✖ " : "✔ ") + text);
            lastReply = text;
            ui(() -> { if (error) messages.error(text); else messages.ok(text); });
        }
        @Override public void onJobLine(int number, String text) {
            queueConsole("> N" + number + "  " + text);
            lastLine = CncText.get("job.line", String.valueOf(number), text);
        }
        @Override public void onSettings(Map<Integer, Double> g) {
            ui(() -> {
                Double max = g.get(30);
                if (max != null && max > 0 && max != settings.maxRpm) spnMaxRpm.setValue(max);   // rigenera i valori S
            });
        }
        @Override public void onJob(CncMachine.Job j) { ui(() -> showJobState(j)); }
    }

    // Durante un job arrivano molte righe: si mostrano a gruppi, dieci volte al secondo
    private final StringBuffer consoleQueue = new StringBuffer();
    private volatile String lastLine = " ", lastReply = "";

    private void queueConsole(String line) { consoleQueue.append(line).append('\n'); }

    private void flushConsole() {
        if (!lblLine.getText().equals(lastLine)) lblLine.setText(lastLine);
        String t;
        synchronized (consoleQueue) { t = consoleQueue.toString(); consoleQueue.setLength(0); }
        if (!t.isEmpty()) appendConsole(t.substring(0, t.length() - 1));
    }

    private void showLink() {
        CncMachine.Link link = grbl.link();
        boolean off = link == CncMachine.Link.DISCONNECTED;
        btnConnect.setText(CncText.get(off ? "btn.connect" : "btn.disconnect"));
        btnConnect.setEnabled(!opening);
        for (JComponent c : new JComponent[]{cmbPort, cmbBaud, btnRefresh, rdoUsb, rdoNet, txtHost, txtToken, spnNetPort})
            c.setEnabled(off && !opening);
        btnCnc.setVisible(settings.network);
        btnCnc.setEnabled(link == CncMachine.Link.CONNECTING && !opening);
        if (off) {
            for (int i = 0; i < 3; i++) if (work[i] != null) { work[i].setText("-"); machine[i].setText("-"); }
            lblFeed.setText(" ");
            preview.setTool(null);
        }
        if (link != CncMachine.Link.CONNECTED || grbl.status() == null)
            state(CncText.get(off ? "state.off" : grbl == remote ? "state.waitCnc" : "state.connecting"), COLOR_BUSY);
        updateEnabled();
    }

    private void state(String text, Color bg) { lblState.setText(text); lblState.setBackground(bg); lblState.setForeground(Color.WHITE); }

    private void showStatus(CncMachine.Status s) {
        if (grbl.link() != CncMachine.Link.CONNECTED) return;
        for (int i = 0; i < 3; i++) {
            work[i].setText(String.format("%.3f", s.work()[i]));
            machine[i].setText(String.format("%.3f", s.machine()[i]));
        }
        lblFeed.setText(CncText.get("info.live", CncText.n(s.feed()), String.valueOf(Math.round(s.rpm())),
                String.valueOf(s.feedOvr()), String.valueOf(s.spindleOvr())) + (s.pins().isEmpty() ? "" : "  Pn:" + s.pins()));
        preview.setTool(s.work());
        Color c = switch (s.state()) {
            case "Idle" -> new Color(40, 130, 80);
            case "Run", "Jog", "Home" -> new Color(30, 105, 190);
            case "Hold", "Door" -> new Color(200, 130, 0);
            case "Alarm" -> new Color(200, 40, 40);
            default -> new Color(120, 128, 140);
        };
        String t = CncText.get("state." + s.state());
        CncMachine.Job j = grbl.job();
        if (j.waiting() && s.is("Idle"))
            state(CncText.get(grbl.canContinue() ? "state.phase" : "state.phaseBridge", j.phaseName()), COLOR_WAIT);
        else state(t.startsWith("!") ? s.state() : t, c);
        btnPause.setText(CncText.get(s.is("Hold") ? "btn.resume" : "btn.pause"));
        updateEnabled();
    }

    private void showJobState(CncMachine.Job j) {
        progress.setMaximum(100);
        progress.setValue(j.percent());
        String phase = j.phases() > 1 ? CncText.get("job.phase", String.valueOf(j.phase() + 1), String.valueOf(j.phases())) : "";
        progress.setString(CncText.get("job.state." + j.state(), j.name() + phase, j.percent() + "%", j.detail()));
        boolean ours = running != null && j.id().equals(runningId);
        if (ours && j.phase() < running.programs().size()) {
            // Righe confermate: qualche movimento è ancora nel planner, l'anteprima lo anticipa di poco
            int n = 0;
            for (int i = 0; i < j.phase(); i++) n += running.programs().get(i).moves.size();
            for (CncProgram.Move m : running.programs().get(j.phase()).moves) {
                if (m.line() >= j.phaseDone()) break;
                n++;
            }
            double done = running.moves() == 0 ? 1 : n / (double) running.moves();
            preview.setProgress(done);
            slider.setValue((int) Math.round(done * 1000));     // resta coerente anche se il job viene interrotto
        }
        if (j.state() == CncMachine.JobState.FINISHED || j.state() == CncMachine.JobState.ABORTED) {
            lastLine = " ";
            if (ours) running = null;
            if (!upToDate) requestGeneration();     // impostazioni cambiate durante la lavorazione
            updateEnabled();
            if (ours && j.state() == CncMachine.JobState.ABORTED)
                JOptionPane.showMessageDialog(this, CncText.get("dlg.aborted", j.detail()), getTitle(), JOptionPane.WARNING_MESSAGE);
            else if (ours) JOptionPane.showMessageDialog(this, CncText.get("dlg.finished", j.name()), getTitle(), JOptionPane.INFORMATION_MESSAGE);
        } else updateEnabled();
    }

    private void updateEnabled() {
        CncMachine.Job j = grbl.job();
        boolean on = grbl.link() == CncMachine.Link.CONNECTED, active = j.active(), waiting = j.waiting();
        boolean busy = active || waiting || running != null;
        CncMachine.Status s = grbl.status();
        // In attesa di una fase la macchina è libera: servono jog e zero per la nuova punta
        boolean idle = on && !active && s != null && s.is("Idle");
        for (JComponent c : idleOnly) c.setEnabled(idle);
        for (JComponent c : connectedOnly) c.setEnabled(on);
        for (JComponent c : jogOnly) c.setEnabled(idle || on && !active && s != null && s.is("Jog"));
        txtCommand.setEnabled(on && !active);
        btnStart.setText(CncText.get(waiting ? "btn.continue" : "btn.start"));
        btnStart.setEnabled(idle && (waiting ? grbl.canContinue() : running == null && upToDate && selectedPlan() != null));
        btnExport.setEnabled(upToDate && job != null && !job.programs.isEmpty());
        btnPause.setEnabled(on && active); btnStop.setEnabled(on); btnReset.setEnabled(on);
        cmbProgram.setEnabled(!busy); slider.setEnabled(!busy);
    }

    private void appendConsole(String line) {
        console.append(line + "\n");
        if (console.getLineCount() > 2000) {
            try { console.replaceRange("", 0, console.getLineEndOffset(500)); }
            catch (javax.swing.text.BadLocationException ignored) { /* il testo è appena stato misurato */ }
        }
        console.setCaretPosition(console.getDocument().getLength());
    }
}
