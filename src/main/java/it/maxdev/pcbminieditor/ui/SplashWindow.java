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
package it.maxdev.pcbminieditor.ui;

import it.maxdev.pcbminieditor.util.AppInfo;
import it.maxdev.pcbminieditor.util.Messages;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JWindow;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Schermata iniziale animata: dal chip escono segnali che accendono le piste e, all'arrivo, le piazzole.
 * L'animazione parte quando l'editor è pronto; un clic la salta. Va usata solo sull'EDT.
 */
public final class SplashWindow extends JWindow {

    private static final String IMAGE = "/it/maxdev/pcbminieditor/splash/splash.png";
    private static final int WIDTH = 640, HEIGHT = 360, MARGIN = 28;
    private static final String TRACES = "/it/maxdev/pcbminieditor/splash/traces.txt";
    private static final int DURATION_MS = 2800, LAST_START_MS = 1150;
    /** Velocità del segnale e lunghezza della testa luminosa, in pixel. */
    private static final double SPEED = 0.42, HEAD = 46;

    private final BufferedImage image = loadImage();
    private final List<Trace> traces = new ArrayList<>();
    private final Path2D.Double chip = new Path2D.Double();
    private final Timer clock = new Timer(16, e -> tick());
    private BufferedImage scaled;            // sfondo già alla misura dello schermo: ridurlo a ogni fotogramma costa
    private long     startedAt;
    private double   elapsed;                // millisecondi di animazione
    private Runnable onDone;
    private boolean  skipped;
    private static SplashWindow about;       // finestra Informazioni aperta, se c'è
    private final boolean withLibraries;     // vero solo in Informazioni
    private final KeyEventDispatcher escape = this::onKey;

    public SplashWindow() { this(null); }

    /** @param owner null all'avvio; altrimenti la finestra da cui si apre Informazioni */
    private SplashWindow(Window owner) {
        super(owner);
        withLibraries = owner != null;
        if (withLibraries) KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escape);
        loadTraces();
        Canvas canvas = new Canvas();
        canvas.setPreferredSize(new Dimension(WIDTH, HEIGHT + (withLibraries ? librariesHeight() : 0)));
        canvas.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { if (withLibraries) dispose(); else { skipped = true; finish(); } }
        });
        setContentPane(canvas);
        pack();
        setLocationRelativeTo(null);
    }

    /** Mostra la finestra e la disegna subito, prima che l'EDT sia occupato a costruire l'editor. */
    public void open() {
        setVisible(true);
        JComponent c = (JComponent) getContentPane();
        c.paintImmediately(0, 0, c.getWidth(), c.getHeight());
        Toolkit.getDefaultToolkit().sync();
    }

    /** L'editor è pronto: finita l'animazione (o al clic) esegue {@code action} e chiude la splash. */
    public void closeWhenReady(Runnable action) {
        onDone = action;
        if (skipped) { finish(); return; }
        startedAt = System.nanoTime();
        clock.start();
    }

    private void tick() {
        elapsed = Math.min(DURATION_MS, (System.nanoTime() - startedAt) / 1e6);
        getContentPane().repaint();
        if (elapsed >= DURATION_MS) { clock.stop(); finish(); }
    }

    private void finish() {
        if (onDone == null) return;          // clic arrivato prima che l'editor sia pronto, o già chiusa
        Runnable action = onDone;
        onDone = null;
        clock.stop();
        try { action.run(); } finally { dispose(); }
    }

    // ===== Informazioni (menu Aiuto) =====

    /** Mostra la splash con in basso le librerie; resta aperta fino a un clic o a Esc e non blocca le altre finestre. */
    public static void showAbout(Window owner) {
        if (about != null) { about.toFront(); return; }
        about = new SplashWindow(owner);
        about.open();
        about.startedAt = System.nanoTime();
        about.clock.start();
    }

    public static void closeAbout() { if (about != null) about.dispose(); }

    @Override public void dispose() {
        clock.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(escape);
        if (about == this) about = null;
        super.dispose();
    }

    /** Titolo più una riga per componente. */
    private static int librariesHeight() { return 41 + 17 * AppInfo.libraries().size(); }

    private boolean onKey(KeyEvent e) {
        if (e.getID() != KeyEvent.KEY_PRESSED || e.getKeyCode() != KeyEvent.VK_ESCAPE) return false;
        dispose();
        return true;
    }

    private static BufferedImage loadImage() {
        try (InputStream in = SplashWindow.class.getResourceAsStream(IMAGE)) {
            if (in != null) return ImageIO.read(in);
            System.err.println("[SplashWindow] missing resource " + IMAGE);
        } catch (Exception ex) {
            System.err.println("[SplashWindow] image not loaded: " + ex.getMessage());
        }
        return null;
    }

    /** Senza il file delle piste la splash resta valida: immagine ferma. */
    private void loadTraces() {
        Random random = new Random(7);       // stesso ordine a ogni avvio
        try (InputStream in = SplashWindow.class.getResourceAsStream(TRACES)) {
            if (in == null) { System.err.println("[SplashWindow] missing resource " + TRACES); return; }
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] t = line.trim().split(" +");
                double[] v = new double[t.length - 1];
                for (int i = 0; i < v.length; i++) v[i] = Double.parseDouble(t[i + 1]);
                if (t[0].equals("C")) {
                    chip.moveTo(v[0], v[1]);
                    for (int i = 2; i < v.length; i += 2) chip.lineTo(v[i], v[i + 1]);
                    chip.closePath();
                } else traces.add(new Trace(v, t[0].equals("V"), random.nextDouble() * LAST_START_MS));
            }
        } catch (IOException | RuntimeException ex) {
            System.err.println("[SplashWindow] traces not loaded: " + ex.getMessage());
            traces.clear();
        }
    }

    /** Una pista: vertici x, y, larghezza dal chip verso l'esterno, e l'istante in cui parte il suo segnale. */
    private static final class Trace {
        private final double[] v;
        private final boolean  via;
        private final double   start, length;

        Trace(double[] v, boolean via, double start) {
            this.v = v; this.via = via; this.start = start;
            double l = 0;
            for (int i = 3; i < v.length; i += 3) l += Math.hypot(v[i] - v[i - 3], v[i + 1] - v[i - 2]);
            length = l;
        }

        void draw(Graphics2D g, double elapsed) {
            double front = (elapsed - start) * SPEED;
            if (front <= 0) return;
            piece(g, 0, Math.min(front, length), 4.2, new Color(255, 150, 40, 28));
            piece(g, 0, Math.min(front, length), 2.3, new Color(255, 165, 60, 56));
            piece(g, 0, Math.min(front, length), 1.0, new Color(255, 196, 96));
            piece(g, 0, Math.min(front, length), 0.4, new Color(255, 240, 205));
            for (int i = 0; i < 5; i++) {                 // testa del segnale: sempre più chiara verso la punta
                double from = front - HEAD * (5 - i) / 5, to = Math.min(front, length);
                if (from >= length) continue;
                piece(g, Math.max(0, from), to, 1.1, new Color(255, 250, 235, 80));
            }
            if (front < length) spot(g, front);
            if (via && front >= length) {                 // piazzola raggiunta: lampo che si allarga e poi resta accesa
                int n = v.length;
                double x = v[n - 3], y = v[n - 2], w = v[n - 1], age = Math.min(1, (front - length) / 130);
                ring(g, x, y, w * (1.2 + 3.2 * age), w * 0.8, new Color(255, 215, 140, (int) (190 * (1 - age))));
                ring(g, x, y, w * 1.15, w * 2.2, new Color(255, 170, 60, 80));
                ring(g, x, y, w * 1.15, w * 0.8, new Color(255, 228, 165));
            }
        }

        /** Punto di luce sulla punta del segnale. */
        private void spot(Graphics2D g, double front) {
            double at = 0;
            for (int i = 3; i < v.length; i += 3) {
                double dx = v[i] - v[i - 3], dy = v[i + 1] - v[i - 2], l = Math.hypot(dx, dy);
                if (at + l >= front) {
                    double k = (front - at) / l, x = v[i - 3] + dx * k, y = v[i - 2] + dy * k, radius = 4.2 * (v[i - 1] + (v[i + 2] - v[i - 1]) * k);
                    g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) radius, new float[]{0, 0.22f, 1},
                            new Color[]{new Color(255, 255, 250), new Color(255, 222, 150, 170), new Color(255, 170, 60, 0)}));
                    g.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
                    return;
                }
                at += l;
            }
        }

        /** Tratto da {@code from} a {@code to}, largo {@code k} volte la pista, che si assottiglia in lontananza. */
        private void piece(Graphics2D g, double from, double to, double k, Color color) {
            if (to <= from) return;
            Path2D.Double path = new Path2D.Double();
            double at = 0, width = 0;
            int points = 0;
            for (int i = 3; i < v.length && at < to; i += 3) {
                double dx = v[i] - v[i - 3], dy = v[i + 1] - v[i - 2], l = Math.hypot(dx, dy);
                if (at + l > from) {
                    double a = Math.max(0, (from - at) / l), b = Math.min(1, (to - at) / l);
                    if (points == 0) { path.moveTo(v[i - 3] + dx * a, v[i - 2] + dy * a); width += v[i - 1]; points++; }
                    path.lineTo(v[i - 3] + dx * b, v[i - 2] + dy * b);
                    width += v[i + 2]; points++;
                }
                at += l;
            }
            if (points == 0) return;
            g.setColor(color);
            g.setStroke(new BasicStroke((float) (k * width / points), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
            g.draw(path);
        }

        private static void ring(Graphics2D g, double x, double y, double radius, double width, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke((float) width));
            g.draw(new Ellipse2D.Double(x - radius, y - radius * 0.8, radius * 2, radius * 1.6));
        }
    }

    private final class Canvas extends JComponent {
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = SplashWindow.WIDTH, h = SplashWindow.HEIGHT;      // senza prefisso sarebbero le costanti di ImageObserver
            g.setColor(new Color(0x052318));
            g.fillRect(0, 0, w, h);
            if (image != null) drawBackground(g, w, h);
            drawSignals(g, w, h);
            // Fondo scuro sotto i testi, sopra le piste accese
            g.setPaint(new LinearGradientPaint(0, h * 0.38f, 0, h * 0.76f, new float[]{0, 1},
                    new Color[]{new Color(2, 14, 10, 0), new Color(2, 14, 10, 238)}));
            g.fillRect(0, (int) (h * 0.38), w, h);

            Font base = UIManager.getFont("Label.font");
            if (base == null) base = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
            g.setFont(base.deriveFont(Font.BOLD, 38f));
            g.setColor(Color.WHITE);
            g.drawString(AppInfo.name(), MARGIN, h - 82);

            g.setFont(base.deriveFont(Font.PLAIN, 12f));
            g.setColor(new Color(0xFFCF7D));
            g.drawString(AppInfo.copyright(), MARGIN + 1, h - 58);

            g.setFont(base.deriveFont(Font.PLAIN, 13f));
            g.setColor(new Color(0xD5E6DC));
            String v = AppInfo.hasBuild() ? Messages.get("splash.version", AppInfo.version(), AppInfo.build())
                                       : Messages.get("splash.versionNoBuild", AppInfo.version());
            g.drawString(v, w - MARGIN - g.getFontMetrics().stringWidth(v), h - 76);

            g.setFont(base.deriveFont(Font.PLAIN, 12f));
            g.setColor(new Color(0xA9C2B4));
            String l = AppInfo.license();
            g.drawString(l, w - MARGIN - g.getFontMetrics().stringWidth(l), h - 58);

            g.setFont(base.deriveFont(Font.PLAIN, 11f));
            g.setColor(new Color(0xD5E6DC));
            int y = h - 33;
            for (String line : Messages.get("splash.disclaimer").split("\n")) { g.drawString(line, MARGIN + 1, y); y += 15; }

            g.setColor(new Color(0xD98F2B));
            g.fillRect(0, h - 4, w, 4);
            if (withLibraries) drawLibraries(g, base);
            g.dispose();
        }

        /** Fascia sotto la splash, solo in Informazioni. */
        private void drawLibraries(Graphics2D g, Font base) {
            g.setColor(new Color(0x03170F));
            g.fillRect(0, SplashWindow.HEIGHT, SplashWindow.WIDTH, librariesHeight());
            g.setFont(base.deriveFont(Font.BOLD, 12f));
            g.setColor(new Color(0xFFCF7D));
            g.drawString(Messages.get("about.libraries"), MARGIN + 1, SplashWindow.HEIGHT + 22);
            g.setFont(base.deriveFont(Font.PLAIN, 12f));
            String close = Messages.get("about.close");
            g.setColor(new Color(0xA9C2B4));
            g.drawString(close, SplashWindow.WIDTH - MARGIN - g.getFontMetrics().stringWidth(close), SplashWindow.HEIGHT + 22);
            int row = SplashWindow.HEIGHT + 42;
            for (AppInfo.Library l : AppInfo.libraries()) {
                g.setColor(Color.WHITE);
                g.drawString(l.name(), MARGIN + 1, row);
                g.setColor(new Color(0xD5E6DC));
                g.drawString(l.license(), MARGIN + 180, row);
                g.setColor(new Color(0xA9C2B4));
                g.drawString(l.site(), SplashWindow.WIDTH - MARGIN - g.getFontMetrics().stringWidth(l.site()), row);
                row += 17;
            }
        }

        /** L'immagine è al doppio della misura: resta nitida anche con lo scaling di Windows al 200%. */
        private void drawBackground(Graphics2D g, int w, int h) {
            int pw = (int) Math.round(w * g.getTransform().getScaleX()), ph = (int) Math.round(h * g.getTransform().getScaleY());
            if (scaled == null || scaled.getWidth() != pw || scaled.getHeight() != ph) {
                scaled = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_RGB);
                Graphics2D s = scaled.createGraphics();
                s.setRenderingHints(g.getRenderingHints());
                s.drawImage(image, 0, 0, pw, ph, null);
                s.dispose();
            }
            g.drawImage(scaled, 0, 0, w, h, null);
        }

        private void drawSignals(Graphics2D g, int w, int h) {
            if (traces.isEmpty()) return;
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            double t = elapsed / DURATION_MS;
            g.setColor(new Color(0, 8, 5, (int) (120 - 60 * t)));      // scheda in penombra, che si rischiara
            g.fillRect(0, 0, w, h);
            for (Trace trace : traces) trace.draw(g, elapsed);
            // Il chip pulsa mentre invia i segnali
            double beat = 0.5 - 0.5 * Math.cos(elapsed / 380 * 2 * Math.PI), power = Math.min(1, elapsed / 200) * (0.55 + 0.45 * beat);
            Rectangle2D b = chip.getBounds2D();
            g.setPaint(new RadialGradientPaint(new Point2D.Double(b.getCenterX(), b.getCenterY()), (float) (b.getWidth() * 0.42), new float[]{0, 1},
                    new Color[]{new Color(255, 190, 90, (int) (120 * power)), new Color(255, 150, 40, 0)}));
            g.fill(chip);
            g.setColor(new Color(255, 196, 96, (int) (60 * power)));
            g.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(chip);
            g.setColor(new Color(255, 226, 165, (int) (220 * power)));
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(chip);
        }
    }
}
