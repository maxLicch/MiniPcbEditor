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

import it.maxdev.pcbminieditor.controller.ClearanceCalculator;
import it.maxdev.pcbminieditor.controller.EditorController;
import it.maxdev.pcbminieditor.controller.EditorState;
import it.maxdev.pcbminieditor.model.BoardEdge;
import it.maxdev.pcbminieditor.model.Hole;
import it.maxdev.pcbminieditor.model.ObjectType;
import it.maxdev.pcbminieditor.model.Pad;
import it.maxdev.pcbminieditor.model.PadShape;
import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.model.Track;
import it.maxdev.pcbminieditor.util.LabelFont;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.List;

class DrawPanel extends JPanel {

    private static final Color NEGATIVE_COPPER  = new Color(38, 46, 58);
    private static final Color NEGATIVE_OUTLINE = new Color(120, 145, 175);
    private static final Color NEGATIVE_LABEL   = new Color(90, 110, 135);

    private final MiniPcbEditor editor;

    DrawPanel(MiniPcbEditor editor) {
        this.editor = editor;

        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e)  { editor.mouseHandler.paintAreaMouseDown(e); }
            @Override public void mouseReleased(MouseEvent e) { editor.mouseHandler.paintAreaMouseUp(e); }
            @Override public void mouseExited(MouseEvent e)   { editor.mouseHandler.paintAreaMouseExit(); }
        });

        addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseDragged(MouseEvent e) { editor.mouseHandler.paintAreaMouseMove(e); }
            @Override public void mouseMoved(MouseEvent e)   { editor.mouseHandler.paintAreaMouseHover(e); }
        });

        addMouseWheelListener(e -> {
            int idx = editor.cmbZoom.getSelectedIndex();
            if (idx < 0) idx = 3;
            if (e.getWheelRotation() < 0 && idx < editor.cmbZoom.getItemCount() - 1) idx++;
            else if (e.getWheelRotation() > 0 && idx > 0) idx--;
            editor.cmbZoom.setSelectedIndex(idx);
            editor.cmbZoomChange();
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        EditorState      s    = editor.state;
        EditorController ctrl = editor.ctrl;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        drawGrid(g2, s, ctrl);
        g2.translate(s.viewOffsetXPx, s.viewOffsetYPx);
        if (s.negative && s.boardArea.defined) {
            drawNegativeCopper(g2, s, ctrl);
            drawBoard(g2, s, ctrl);
            drawNegativeOutlines(g2, s, ctrl);
        } else {
            drawBoard(g2, s, ctrl);
            drawTracks(g2, s, ctrl);
            drawPads(g2, s, ctrl);
        }
        drawTexts(g2, s, ctrl);
        drawHoles(g2, s, ctrl);
        drawBoardResizeOverlay(g2, s, ctrl);
        drawDistances(g2, s, ctrl);
        drawSelectionRectangle(g2, s, ctrl);
        g2.dispose();
    }

    private void drawGrid(Graphics2D g, EditorState s, EditorController ctrl) {
        double stepPx = ctrl.mmToPx(ctrl.getGridStepMm());
        if (stepPx < 6.0) return;

        Color minorGrid = new Color(235, 238, 242);
        Color majorGrid = new Color(215, 220, 228);
        g.setStroke(new BasicStroke(1));

        double startX = s.viewOffsetXPx % stepPx;
        double startY = s.viewOffsetYPx % stepPx;
        if (startX > 0) startX -= stepPx;
        if (startY > 0) startY -= stepPx;

        short cX = 0;
        for (double x = startX; x < getWidth(); x += stepPx) {
            g.setColor(++cX <= 5 ? minorGrid : majorGrid);
            if (cX > 5) cX = 1;
            g.draw(new Line2D.Double(x, 0, x, getHeight()));
        }
        short cY = 0;
        for (double y = startY; y < getHeight(); y += stepPx) {
            g.setColor(++cY <= 5 ? minorGrid : majorGrid);
            if (cY > 5) cY = 1;
            g.draw(new Line2D.Double(0, y, getWidth(), y));
        }
    }

    private void drawBoard(Graphics2D g, EditorState s, EditorController ctrl) {
        g.setColor(Color.GRAY);
        g.setStroke(new BasicStroke(2));

        if (s.boardArea.defined) {
            g.draw(new Rectangle2D.Double(
                    ctrl.mmToPx(s.boardArea.xMm), ctrl.mmToPx(s.boardArea.yMm),
                    ctrl.mmToPx(s.boardArea.widthMm), ctrl.mmToPx(s.boardArea.heightMm)));
        }

        if (s.drawingBoard) {
            double x = Math.min(s.boardStart.x, s.boardCurrent.x);
            double y = Math.min(s.boardStart.y, s.boardCurrent.y);
            double w = Math.abs(s.boardCurrent.x - s.boardStart.x);
            double h = Math.abs(s.boardCurrent.y - s.boardStart.y);
            Stroke old = g.getStroke();
            g.setStroke(new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6, 4}, 0));
            g.draw(new Rectangle2D.Double(ctrl.mmToPx(x), ctrl.mmToPx(y), ctrl.mmToPx(w), ctrl.mmToPx(h)));
            g.setStroke(old);
        }
    }

    private static final Color BOARD_EDGE_HIGHLIGHT = new Color(255, 140, 0);

    /** Evidenzia i lati agganciabili/in trascinamento e, durante il ridimensionamento, mostra le dimensioni. */
    private void drawBoardResizeOverlay(Graphics2D g, EditorState s, EditorController ctrl) {
        if (!s.boardArea.defined) return;
        int edges = s.resizingBoardEdges != BoardEdge.NONE ? s.resizingBoardEdges : s.hoverBoardEdges;
        if (edges == BoardEdge.NONE) return;

        double l = ctrl.mmToPx(s.boardArea.xMm), t = ctrl.mmToPx(s.boardArea.yMm);
        double r = l + ctrl.mmToPx(s.boardArea.widthMm), b = t + ctrl.mmToPx(s.boardArea.heightMm);
        Stroke oldStroke = g.getStroke();
        g.setColor(BOARD_EDGE_HIGHLIGHT);
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        if (BoardEdge.has(edges, BoardEdge.LEFT))   g.draw(new Line2D.Double(l, t, l, b));
        if (BoardEdge.has(edges, BoardEdge.RIGHT))  g.draw(new Line2D.Double(r, t, r, b));
        if (BoardEdge.has(edges, BoardEdge.TOP))    g.draw(new Line2D.Double(l, t, r, t));
        if (BoardEdge.has(edges, BoardEdge.BOTTOM)) g.draw(new Line2D.Double(l, b, r, b));
        g.setStroke(oldStroke);

        if (s.resizingBoardEdges != BoardEdge.NONE) {
            String text = NumberUtils.fmt(s.boardArea.widthMm) + " \u00D7 " + NumberUtils.fmt(s.boardArea.heightMm) + " mm";
            FontMetrics fm = g.getFontMetrics();
            int tw = fm.stringWidth(text), th = fm.getHeight();
            int tx = (int) Math.round((l + r) / 2.0 - tw / 2.0);
            int ty = (int) Math.round(t - 8);
            g.setColor(new Color(255, 255, 255, 220));
            g.fillRoundRect(tx - 4, ty - fm.getAscent() - 2, tw + 8, th + 2, 6, 6);
            g.setColor(Color.DARK_GRAY);
            g.drawString(text, tx, ty);
        }
    }

    // ===== Distanze =====

    // Inchiostro semitrasparente in contrasto con ciò che sta sotto: scuro sulle zone chiare, chiaro su quelle scure.
    // Il fondo dell'etichetta ha il tono della zona: attenua griglia e contorni senza nascondere il disegno.
    private static final Color INK_ON_LIGHT         = new Color(0, 45, 65, 190);
    private static final Color INK_ON_DARK          = new Color(255, 245, 150, 205);
    private static final Color LABEL_BG_ON_LIGHT    = new Color(255, 255, 255, 105);
    private static final Color LABEL_BG_ON_DARK     = new Color(0, 0, 40, 90);
    private static final Color TRACK_COLOR          = Color.BLUE.darker();
    private static final double ARROW_HEAD_PX       = 6.0;
    private static final double ARROW_SPREAD        = Math.toRadians(25);

    // --- Dissolvenza: le frecce entrano/escono gradualmente quando cambia l'oggetto sotto il mouse ---
    private static final int FADE_IN_MS   = 180;
    private static final int FADE_OUT_MS  = 260;
    private static final int FADE_TICK_MS = 15;     // ~60 fps

    /**
     * Strato di frecce. Quello corrente ricalcola le misure a ogni paint (seguono il trascinamento);
     * quelli in uscita restano con le ultime misure calcolate mentre svaniscono.
     */
    private static final class DistanceLayer {
        final ObjectType type;
        final int id;
        List<ClearanceCalculator.Measure> measures = List.of();
        double alpha = 0.0;   // avanzamento lineare 0..1; a schermo si applica l'easing

        DistanceLayer(ObjectType type, int id) { this.type = type; this.id = id; }
        boolean is(ObjectType t, int i) { return type == t && id == i; }
    }

    private transient DistanceLayer currentDistanceLayer = null;
    private final transient List<DistanceLayer> fadingOutLayers = new java.util.ArrayList<>();
    private final javax.swing.Timer fadeTimer = new javax.swing.Timer(FADE_TICK_MS, e -> onFadeTick());
    private long lastFadeTickNs;

    /** Frecce bidirezionali fra il contorno dell'oggetto sotto il mouse e quello dei vicini, con l'isolamento in mm. */
    private void drawDistances(Graphics2D g, EditorState s, EditorController ctrl) {
        syncDistanceFocus(s);
        List<DistanceLayer> layers = new java.util.ArrayList<>(fadingOutLayers);
        if (currentDistanceLayer != null) {
            currentDistanceLayer.measures =
                    ClearanceCalculator.measure(s, currentDistanceLayer.type, currentDistanceLayer.id);
            layers.add(0, currentDistanceLayer);
        }
        double k = distanceTextScale(s.zoomFactor);
        Font font = g.getFont().deriveFont(Font.BOLD, (float) (11 * k));
        FontMetrics fm = g.getFontMetrics(font);
        Rectangle2D visible = getVisibleRect();
        visible.setRect(visible.getX() - s.viewOffsetXPx, visible.getY() - s.viewOffsetYPx, visible.getWidth(), visible.getHeight());
        List<List<PlacedMeasure>> placed = new java.util.ArrayList<>();
        for (DistanceLayer layer : layers) placed.add(placeLabels(layer.measures, ctrl, fm, k, visible));
        mergeRepeated(layers, placed);
        Rectangle2D bounds = distanceBounds(placed);
        if (bounds == null) return;

        Area dark = darkRegion(s, ctrl, bounds), light = new Area(bounds);
        light.subtract(dark);
        Shape oldClip = g.getClip();
        for (boolean onDark : new boolean[]{false, true}) {
            Area zone = onDark ? dark : light;
            if (zone.isEmpty()) continue;
            g.clip(zone);
            for (int i = 0; i < layers.size(); i++)
                drawDistanceLayer(g, font, k, placed.get(i), easeInOut(layers.get(i).alpha), onDark);
            g.setClip(oldClip);
        }
    }

    /**
     * I numeri crescono con lo zoom come le etichette dei componenti, ma sotto lo zoom di riferimento non si riducono:
     * una misura che non si legge non serve.
     */
    private static double distanceTextScale(double zoom) { return Math.max(1, zoom / LabelFont.REFERENCE_ZOOM); }

    /** Freccia in pixel con la sua etichetta già collocata. {@code detached}: lontana, serve una linea di richiamo. */
    private record PlacedMeasure(Line2D.Double line, String text, Rectangle2D.Double label, boolean detached, double minOpacity) {
        PlacedMeasure withMinOpacity(double o) { return new PlacedMeasure(line, text, label, detached, Math.max(minOpacity, o)); }
    }

    /** Sotto questa distanza (pixel) fra gli estremi, due frecce con lo stesso valore a schermo sono la stessa. */
    private static final double SAME_ARROW_PX = 3.0;

    private static boolean sameArrow(Line2D a, Line2D b) {
        return a.getP1().distance(b.getP1()) < SAME_ARROW_PX && a.getP2().distance(b.getP2()) < SAME_ARROW_PX
            || a.getP1().distance(b.getP2()) < SAME_ARROW_PX && a.getP2().distance(b.getP1()) < SAME_ARROW_PX;
    }

    /**
     * Passando da un oggetto al suo vicino, la distanza fra i due sta sia nello strato che entra sia in quello che svanisce.
     * Si tiene una sola freccia, con l'opacità maggiore delle due: così non compare doppia e non lampeggia.
     */
    private static void mergeRepeated(List<DistanceLayer> layers, List<List<PlacedMeasure>> placed) {
        for (int i = 1; i < placed.size(); i++) {
            double opacity = easeInOut(layers.get(i).alpha);
            for (java.util.Iterator<PlacedMeasure> it = placed.get(i).iterator(); it.hasNext(); ) {
                PlacedMeasure m = it.next();
                boolean repeated = false;
                for (int j = 0; j < i && !repeated; j++) {
                    List<PlacedMeasure> kept = placed.get(j);
                    for (int k = 0; k < kept.size() && !repeated; k++) {
                        PlacedMeasure o = kept.get(k);
                        if (!o.text.equals(m.text) || !sameArrow(o.line, m.line)) continue;
                        kept.set(k, o.withMinOpacity(Math.max(opacity, m.minOpacity)));
                        repeated = true;
                    }
                }
                if (repeated) it.remove();
            }
        }
    }

    private static final double   LABEL_GAP_PX  = 5.0;
    private static final double[] LABEL_ALONG   = {0.5, 0.35, 0.65, 0.2, 0.8};
    private static final double[] LABEL_EXTRA   = {0, 5, 10, 16, 23, 31, 40, 52, 66};

    /**
     * Colloca i numeri senza sovrapporli fra loro né alle frecce. Le misure arrivano dalla più piccola: le frecce corte,
     * che hanno meno posto, scelgono per prime. Ogni numero prova i due lati della freccia e il prolungamento oltre il
     * vicino, e prende la posizione migliore più prossima a quella naturale (a metà freccia, di lato). Conta anche che
     * resti più vicino alla propria freccia che alle altre: una misura attribuita male è peggio di una scomoda.
     * Spazi e costi seguono la scala {@code k} dei numeri, così ingrandendo la disposizione resta la stessa.
     */
    private static List<PlacedMeasure> placeLabels(List<ClearanceCalculator.Measure> measures, EditorController ctrl,
                                                   FontMetrics fm, double k, Rectangle2D visible) {
        List<Line2D.Double> lines = new java.util.ArrayList<>();
        List<String> texts = new java.util.ArrayList<>();
        for (ClearanceCalculator.Measure m : measures) {
            Line2D.Double l = new Line2D.Double(ctrl.mmToPx(m.from().x), ctrl.mmToPx(m.from().y), ctrl.mmToPx(m.to().x), ctrl.mmToPx(m.to().y));
            String text = NumberUtils.fmt(m.clearanceMm());
            // Piste unite nello stesso punto: oggetti diversi ma stessa freccia e stesso valore, si scrive una volta sola
            boolean repeated = false;
            for (int i = 0; i < lines.size() && !repeated; i++) repeated = texts.get(i).equals(text) && sameArrow(lines.get(i), l);
            if (!repeated) { lines.add(l); texts.add(text); }
        }

        List<PlacedMeasure> out = new java.util.ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Line2D.Double line = lines.get(i);
            String text = texts.get(i);
            double w = fm.stringWidth(text) + 6 * k, h = fm.getAscent() + 4 * k;
            double dx = line.x2 - line.x1, dy = line.y2 - line.y1, len = Math.hypot(dx, dy);
            double nx = len > 1e-6 ? -dy / len : 0, ny = len > 1e-6 ? dx / len : -1;
            // Stesso lato qualunque sia il verso della freccia: il numero non salta passando da un oggetto all'altro
            if (dx < -1e-6 || Math.abs(dx) <= 1e-6 && dy < 0) { nx = -nx; ny = -ny; }
            double beside = Math.abs(nx) * w / 2 + Math.abs(ny) * h / 2 + (LABEL_GAP_PX - 2) * k;

            List<double[]> centers = new java.util.ArrayList<>();      // {x, y, costo, distacco}
            for (double extra : LABEL_EXTRA) {
                for (double along : LABEL_ALONG)
                    for (int side = 1; side >= -1; side -= 2) {
                        double off = side * (beside + extra * k);
                        centers.add(new double[]{line.x1 + dx * along + nx * off, line.y1 + dy * along + ny * off,
                                extra + Math.abs(along - 0.5) * Math.min(len / k, 40) * 0.5 + (side < 0 ? 1 : 0), extra});
                    }
                if (len > 1e-6) {
                    double beyond = Math.abs(dx / len) * w / 2 + Math.abs(dy / len) * h / 2 + (3 + extra) * k;
                    centers.add(new double[]{line.x2 + dx / len * beyond, line.y2 + dy / len * beyond, 12 + extra, extra});
                }
            }
            PlacedMeasure best = null;
            double bestCost = Double.MAX_VALUE;
            for (double[] c : centers) {
                Rectangle2D.Double box = new Rectangle2D.Double(c[0] - w / 2, c[1] - h / 2, w, h);
                double cost = c[2] + (visible.contains(box) ? 0 : 500);
                double own = line.ptSegDist(c[0], c[1]);
                boolean ambiguous = false;
                for (Line2D.Double l : lines) {
                    if (l.intersects(box)) cost += 200;
                    if (l != line && l.ptSegDist(c[0], c[1]) < own + 2 * k) ambiguous = true;
                }
                if (ambiguous) cost += 150;
                PlacedMeasure candidate = new PlacedMeasure(line, text, box, ambiguous || c[3] > 10, 0);
                Line2D leader = candidate.detached ? leader(candidate) : null;
                if (leader != null)
                    for (Line2D.Double l : lines) if (l != line && l.intersectsLine(leader)) cost += 150;
                for (PlacedMeasure p : out) {
                    Rectangle2D o = p.label.createIntersection(box);
                    double ow = o.getWidth() / k + 2, oh = o.getHeight() / k + 2;
                    if (ow > 0 && oh > 0) cost += 1000 + ow * oh;
                    if (leader != null && leader.intersects(p.label)) cost += 200;
                    Line2D other = p.detached ? leader(p) : null;
                    if (other != null && other.intersects(box)) cost += 200;
                }
                if (cost < bestCost) { bestCost = cost; best = candidate; }
            }
            out.add(best);
        }
        return out;
    }

    /** Rettangolo (pixel) che contiene frecce ed etichette, o null se non c'è nulla da disegnare. */
    private static Rectangle2D distanceBounds(List<List<PlacedMeasure>> layers) {
        Rectangle2D b = null;
        for (List<PlacedMeasure> layer : layers) {
            for (PlacedMeasure m : layer) {
                if (b == null) b = new Rectangle2D.Double(m.line.x1, m.line.y1, 0, 0);
                b.add(m.line.getP1()); b.add(m.line.getP2()); b.add(m.label);
            }
        }
        if (b == null) return null;
        double margin = 10;      // punte e spessore delle linee
        return new Rectangle2D.Double(b.getX() - margin, b.getY() - margin, b.getWidth() + 2 * margin, b.getHeight() + 2 * margin);
    }

    /** Zona scura sotto le frecce, seguendo l'ordine in cui gli oggetti vengono disegnati. */
    private Area darkRegion(EditorState s, EditorController ctrl, Rectangle2D bounds) {
        boolean negative = s.negative && s.boardArea.defined;
        Area dark = new Area();
        if (negative && isDark(NEGATIVE_COPPER)) {
            dark.add(new Area(bounds));
            dark.intersect(new Area(new Rectangle2D.Double(
                    ctrl.mmToPx(s.boardArea.xMm), ctrl.mmToPx(s.boardArea.yMm),
                    ctrl.mmToPx(s.boardArea.widthMm), ctrl.mmToPx(s.boardArea.heightMm))));
        }
        for (Track t : s.tracks) {
            Shape shape = trackOutlinePx(t, ctrl);
            if (!shape.intersects(bounds)) continue;
            // Una traccia selezionata (rossa) copre quelle sotto e vuole l'inchiostro scuro
            if (!negative && !t.selected && isDark(TRACK_COLOR)) dark.add(new Area(shape));
            else dark.subtract(new Area(shape));
        }
        // Piazzole e fori hanno sempre colori chiari
        for (Pad p : s.pads) {
            Shape shape = padShapePx(p, ctrl);
            if (shape.intersects(bounds)) dark.subtract(new Area(shape));
        }
        for (Hole h : s.holes) {
            Shape shape = circlePx(ctrl, h.xMm, h.yMm, h.radiusMm);
            if (shape.intersects(bounds)) dark.subtract(new Area(shape));
        }
        dark.intersect(new Area(bounds));
        return dark;
    }

    /** Vero se su questo colore si legge meglio un inchiostro chiaro (luminanza relativa WCAG). */
    private static boolean isDark(Color c) {
        double[] v = {c.getRed() / 255.0, c.getGreen() / 255.0, c.getBlue() / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= 0.04045 ? v[i] / 12.92 : Math.pow((v[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2] < 0.179;
    }

    /**
     * Allinea gli strati al riferimento corrente dello stato. Il cambio viene rilevato qui, in fase di disegno,
     * perché ogni variazione del riferimento (hover, uscita dal pannello, toggle spento) richiede già un repaint.
     */
    private void syncDistanceFocus(EditorState s) {
        ObjectType type = s.showDistances ? s.distanceFocusType : ObjectType.NONE;
        int id = s.distanceFocusId;
        boolean hasFocus = type != ObjectType.NONE;
        if (currentDistanceLayer != null && hasFocus && currentDistanceLayer.is(type, id)) return;
        if (currentDistanceLayer == null && !hasFocus) return;

        if (currentDistanceLayer != null && currentDistanceLayer.alpha > 0 && !currentDistanceLayer.measures.isEmpty())
            fadingOutLayers.add(currentDistanceLayer);
        currentDistanceLayer = null;
        if (hasFocus) {
            // Si torna su un oggetto che stava ancora svanendo: lo si recupera dall'opacità raggiunta, senza ripartire da zero.
            for (java.util.Iterator<DistanceLayer> it = fadingOutLayers.iterator(); it.hasNext(); ) {
                DistanceLayer l = it.next();
                if (l.is(type, id)) { it.remove(); currentDistanceLayer = l; break; }
            }
            if (currentDistanceLayer == null) currentDistanceLayer = new DistanceLayer(type, id);
        }
        if (!fadeTimer.isRunning()) { lastFadeTickNs = System.nanoTime(); fadeTimer.start(); }
    }

    private void onFadeTick() {
        long now = System.nanoTime();
        double dtMs = (now - lastFadeTickNs) / 1_000_000.0;
        lastFadeTickNs = now;
        boolean animating = false;
        if (currentDistanceLayer != null && currentDistanceLayer.alpha < 1.0) {
            currentDistanceLayer.alpha = Math.min(1.0, currentDistanceLayer.alpha + dtMs / FADE_IN_MS);
            animating = currentDistanceLayer.alpha < 1.0;
        }
        for (java.util.Iterator<DistanceLayer> it = fadingOutLayers.iterator(); it.hasNext(); ) {
            DistanceLayer l = it.next();
            l.alpha -= dtMs / FADE_OUT_MS;
            if (l.alpha <= 0) it.remove();
        }
        animating |= !fadingOutLayers.isEmpty();
        repaint();
        if (!animating) fadeTimer.stop();
    }

    private static double easeInOut(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);   // smoothstep
    }

    private void drawDistanceLayer(Graphics2D g, Font font, double k, List<PlacedMeasure> measures, double opacity, boolean onDark) {
        if (measures.isEmpty()) return;
        Composite oldComposite = g.getComposite();
        Stroke oldStroke = g.getStroke();
        Font oldFont = g.getFont();
        g.setFont(font);
        int ascent = g.getFontMetrics().getAscent();
        Color ink = onDark ? INK_ON_DARK : INK_ON_LIGHT, labelBg = onDark ? LABEL_BG_ON_DARK : LABEL_BG_ON_LIGHT;
        g.setColor(ink);
        for (PlacedMeasure m : measures) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.max(opacity, m.minOpacity)));
            double x1 = m.line.x1, y1 = m.line.y1, x2 = m.line.x2, y2 = m.line.y2;
            double len = Math.hypot(x2 - x1, y2 - y1);
            g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            boolean heads = len >= ARROW_HEAD_PX * 2.2;   // punte solo se c'è spazio, altrimenti resta la linea
            // La linea si ferma alla base delle punte: sovrapposte, in trasparenza si vedrebbe una macchia
            double cut = heads ? ARROW_HEAD_PX * Math.cos(ARROW_SPREAD) / len : 0;
            double dx = (x2 - x1) * cut, dy = (y2 - y1) * cut;
            g.draw(new Line2D.Double(x1 + dx, y1 + dy, x2 - dx, y2 - dy));
            if (heads) {
                drawArrowHead(g, x2, y2, x1, y1);      // punta verso il riferimento
                drawArrowHead(g, x1, y1, x2, y2);      // punta verso il vicino
            }
            Line2D leader = m.detached ? leader(m) : null;
            if (leader != null) {
                g.setStroke(new BasicStroke(0.9f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{2, 2}, 0));
                g.draw(leader);
            }
        }
        // I numeri dopo tutte le frecce, così nessuna linea ci passa sopra
        for (PlacedMeasure m : measures) {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) Math.max(opacity, m.minOpacity)));
            int x = (int) Math.round(m.label.x), y = (int) Math.round(m.label.y);
            g.setColor(labelBg);
            int arc = (int) Math.round(6 * k);
            g.fillRoundRect(x, y, (int) Math.round(m.label.width), (int) Math.round(m.label.height), arc, arc);
            g.setColor(ink);
            g.drawString(m.text, (float) (x + 3 * k), (float) (y + ascent + k));
        }
        g.setFont(oldFont);
        g.setStroke(oldStroke);
        g.setComposite(oldComposite);
    }

    /** Linea di richiamo dal bordo del numero al punto più vicino della sua freccia, o null se si toccano. */
    private static Line2D leader(PlacedMeasure m) {
        double cx = m.label.getCenterX(), cy = m.label.getCenterY();
        double dx = m.line.x2 - m.line.x1, dy = m.line.y2 - m.line.y1, len2 = dx * dx + dy * dy;
        double k = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((cx - m.line.x1) * dx + (cy - m.line.y1) * dy) / len2));
        double px = m.line.x1 + k * dx, py = m.line.y1 + k * dy;
        double vx = px - cx, vy = py - cy;
        double e = Math.min(vx == 0 ? 1 : m.label.width / 2 / Math.abs(vx), vy == 0 ? 1 : m.label.height / 2 / Math.abs(vy));
        return e >= 1 ? null : new Line2D.Double(cx + vx * e, cy + vy * e, px, py);
    }

    /** Punta di freccia piena in (tipX, tipY), orientata dal punto (fromX, fromY). */
    private void drawArrowHead(Graphics2D g, double tipX, double tipY, double fromX, double fromY) {
        double ang = Math.atan2(tipY - fromY, tipX - fromX), spread = ARROW_SPREAD;
        Path2D.Double head = new Path2D.Double();
        head.moveTo(tipX, tipY);
        head.lineTo(tipX - ARROW_HEAD_PX * Math.cos(ang - spread), tipY - ARROW_HEAD_PX * Math.sin(ang - spread));
        head.lineTo(tipX - ARROW_HEAD_PX * Math.cos(ang + spread), tipY - ARROW_HEAD_PX * Math.sin(ang + spread));
        head.closePath();
        g.fill(head);
    }

    /**
     * Etichetta di un componente. Normalmente (x, y) è l'inizio della riga di base; ribaltata in orizzontale il testo
     * finisce in x, ribaltata in verticale ha in y la cima delle maiuscole. Il testo segue lo zoom.
     */
    private static void drawLabel(Graphics2D g, EditorController ctrl, String text, double x, double y, boolean flipX, boolean flipY) {
        if (flipX) x -= ctrl.mmToPx(LabelFont.boundsMm(text, EditorController.BASE_PIXELS_PER_MM).getWidth());
        if (flipY) y += ctrl.mmToPx(LabelFont.capHeightMm(EditorController.BASE_PIXELS_PER_MM));
        Font old = g.getFont();
        g.setFont(LabelFont.at(ctrl.state.zoomFactor));
        Object metrics = g.getRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);   // stesse proporzioni a ogni zoom
        g.drawString(text, (float) x, (float) y);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, metrics);
        g.setFont(old);
    }

    private void drawTracks(Graphics2D g, EditorState s, EditorController ctrl) {
        for (Track t : s.tracks) {
            g.setColor(t.selected ? Color.RED : TRACK_COLOR);
            float penW = (float) Math.max(1.0, ctrl.mmToPx(t.widthMm));
            g.setStroke(new BasicStroke(penW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            List<Point2D.Double> pts = t.buildPolyline();
            for (int i = 0; i < pts.size() - 1; i++) {
                g.draw(new Line2D.Double(
                        ctrl.mmToPx(pts.get(i).x), ctrl.mmToPx(pts.get(i).y),
                        ctrl.mmToPx(pts.get(i + 1).x), ctrl.mmToPx(pts.get(i + 1).y)));
            }
            if (t.selected) {
                g.setStroke(new BasicStroke(1));
                g.setColor(Color.YELLOW);
                fillEllipse(g, ctrl, t.x1Mm, t.y1Mm, 3);
                fillEllipse(g, ctrl, t.x2Mm, t.y2Mm, 3);
                g.setColor(Color.GREEN);
                for (Point2D.Double bp : t.bendPoints) fillRectCenter(g, ctrl, bp.x, bp.y, 3);
            }
            if (t.showName && !t.userName.equals(t.appName)) {
                g.setColor(Color.BLACK);
                drawLabel(g, ctrl, t.userName, ctrl.mmToPx(t.labelXMm()), ctrl.mmToPx(t.labelYMm()), t.labelFlipX, t.labelFlipY);
            }
        }
        if (s.pendingTrack) {
            g.setColor(Color.RED);
            g.setStroke(new BasicStroke(1));
            fillEllipse(g, ctrl, s.trackStartMm.x, s.trackStartMm.y, 3);
        }
    }

    private void drawPads(Graphics2D g, EditorState s, EditorController ctrl) {
        for (Pad p : s.pads) {
            double left = ctrl.mmToPx(p.xMm - p.widthMm / 2.0);
            double top  = ctrl.mmToPx(p.yMm - p.heightMm / 2.0);
            double w    = ctrl.mmToPx(p.widthMm);
            double h    = ctrl.mmToPx(p.heightMm);

            Color padColor;
            if      (p.id == s.flashingPadId)         padColor = new Color(255, 140,   0);
            else if (p.id == s.connectedStartPadId)   padColor = new Color(255, 220,  60);
            else if (p.selected)                       padColor = new Color(128, 255, 128);
            else                                       padColor = new Color(176, 216, 255);

            g.setColor(padColor);
            Shape shape = p.shape == PadShape.ROUND
                    ? new Ellipse2D.Double(left, top, w, h)
                    : new Rectangle2D.Double(left, top, w, h);
            g.fill(shape);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(1));
            g.draw(shape);

            double drillR = ctrl.mmToPx(p.drillMm / 2.0);
            double cx = ctrl.mmToPx(p.xMm), cy = ctrl.mmToPx(p.yMm);
            Shape drill = new Ellipse2D.Double(cx - drillR, cy - drillR, drillR * 2, drillR * 2);
            g.setColor(Color.WHITE); g.fill(drill);
            g.setColor(Color.BLACK); g.draw(drill);

            if (p.showName && !p.userName.equals(p.appName)) {
                g.setColor(Color.BLACK);
                drawLabel(g, ctrl, p.userName, ctrl.mmToPx(p.labelXMm()), ctrl.mmToPx(p.labelYMm()), p.labelFlipX, p.labelFlipY);
            }
        }
    }

    // ===== Negativo =====

    /** Riempie l'Area PCB di rame e sottrae piazzole, tracce e fori: il risultato è l'immagine negativa. */
    private void drawNegativeCopper(Graphics2D g, EditorState s, EditorController ctrl) {
        Area copper = new Area(new Rectangle2D.Double(
                ctrl.mmToPx(s.boardArea.xMm), ctrl.mmToPx(s.boardArea.yMm),
                ctrl.mmToPx(s.boardArea.widthMm), ctrl.mmToPx(s.boardArea.heightMm)));
        for (Track t : s.tracks) copper.subtract(new Area(trackOutlinePx(t, ctrl)));
        for (Pad p   : s.pads)   copper.subtract(new Area(padShapePx(p, ctrl)));
        for (Hole h  : s.holes)  copper.subtract(new Area(circlePx(ctrl, h.xMm, h.yMm, h.radiusMm)));
        g.setColor(NEGATIVE_COPPER);
        g.fill(copper);
    }

    /** In negativo gli oggetti sono zone scoperte: se ne disegna solo il contorno per poterli selezionare. */
    private void drawNegativeOutlines(Graphics2D g, EditorState s, EditorController ctrl) {
        g.setStroke(new BasicStroke(1));
        for (Track t : s.tracks) {
            g.setColor(t.selected ? Color.RED : NEGATIVE_OUTLINE);
            g.draw(trackOutlinePx(t, ctrl));
            if (t.selected) {
                g.setColor(Color.YELLOW);
                fillEllipse(g, ctrl, t.x1Mm, t.y1Mm, 3);
                fillEllipse(g, ctrl, t.x2Mm, t.y2Mm, 3);
                g.setColor(Color.GREEN);
                for (Point2D.Double bp : t.bendPoints) fillRectCenter(g, ctrl, bp.x, bp.y, 3);
                g.setStroke(new BasicStroke(1));
            }
            if (t.showName && !t.userName.equals(t.appName)) {
                g.setColor(NEGATIVE_LABEL);
                drawLabel(g, ctrl, t.userName, ctrl.mmToPx(t.labelXMm()), ctrl.mmToPx(t.labelYMm()), t.labelFlipX, t.labelFlipY);
            }
        }
        for (Pad p : s.pads) {
            Color outline;
            if      (p.id == s.flashingPadId)       outline = new Color(255, 140,   0);
            else if (p.id == s.connectedStartPadId) outline = new Color(255, 220,  60);
            else if (p.selected)                    outline = Color.RED;
            else                                    outline = NEGATIVE_OUTLINE;
            g.setColor(outline);
            g.draw(padShapePx(p, ctrl));
            g.setColor(NEGATIVE_OUTLINE);
            g.draw(circlePx(ctrl, p.xMm, p.yMm, p.drillMm / 2.0));
            if (p.showName && !p.userName.equals(p.appName)) {
                g.setColor(NEGATIVE_LABEL);
                drawLabel(g, ctrl, p.userName, ctrl.mmToPx(p.labelXMm()), ctrl.mmToPx(p.labelYMm()), p.labelFlipX, p.labelFlipY);
            }
        }
    }

    private Shape trackOutlinePx(Track t, EditorController ctrl) {
        List<Point2D.Double> pts = t.buildPolyline();
        Path2D.Double path = new Path2D.Double();
        path.moveTo(ctrl.mmToPx(pts.get(0).x), ctrl.mmToPx(pts.get(0).y));
        for (int i = 1; i < pts.size(); i++) {
            path.lineTo(ctrl.mmToPx(pts.get(i).x), ctrl.mmToPx(pts.get(i).y));
        }
        float penW = (float) Math.max(1.0, ctrl.mmToPx(t.widthMm));
        return new BasicStroke(penW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(path);
    }

    private Shape padShapePx(Pad p, EditorController ctrl) {
        double left = ctrl.mmToPx(p.xMm - p.widthMm / 2.0);
        double top  = ctrl.mmToPx(p.yMm - p.heightMm / 2.0);
        double w    = ctrl.mmToPx(p.widthMm);
        double h    = ctrl.mmToPx(p.heightMm);
        return p.shape == PadShape.ROUND
                ? new Ellipse2D.Double(left, top, w, h)
                : new Rectangle2D.Double(left, top, w, h);
    }

    private Shape circlePx(EditorController ctrl, double xMm, double yMm, double radiusMm) {
        double cx = ctrl.mmToPx(xMm), cy = ctrl.mmToPx(yMm), r = ctrl.mmToPx(radiusMm);
        return new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2);
    }

    private static final Color ENGRAVING          = new Color(176, 88, 0);
    private static final Color ENGRAVING_NEGATIVE = new Color(255, 180, 90);

    /** Scritte da incidere: piene se si fresa anche l'interno, altrimenti il solo contorno. */
    private void drawTexts(Graphics2D g, EditorState s, EditorController ctrl) {
        double k = ctrl.mmToPx(1);
        for (PcbText t : s.texts) {
            Shape shape = TextOutlines.shape(t).createTransformedShape(AffineTransform.getScaleInstance(k, k));
            Color c = t.selected ? Color.RED : s.negative && s.boardArea.defined ? ENGRAVING_NEGATIVE : ENGRAVING;
            if (t.millInside) {
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 150));
                g.fill(shape);
            }
            g.setColor(c);
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(shape);
        }
    }

    private void drawHoles(Graphics2D g, EditorState s, EditorController ctrl) {
        for (Hole h : s.holes) {
            double cx = ctrl.mmToPx(h.xMm);
            double cy = ctrl.mmToPx(h.yMm);
            double r  = ctrl.mmToPx(h.radiusMm);
            Ellipse2D.Double circle = new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2);
            g.setColor(Color.WHITE);
            g.fill(circle);
            g.setColor(h.selected ? Color.RED : Color.DARK_GRAY);
            g.setStroke(new BasicStroke(h.selected ? 2.0f : 1.5f));
            g.draw(circle);
            // crosshair at center
            g.setStroke(new BasicStroke(1.0f));
            g.setColor(h.selected ? Color.RED : Color.GRAY);
            int cr = 4;
            g.drawLine((int)(cx - cr), (int)cy, (int)(cx + cr), (int)cy);
            g.drawLine((int)cx, (int)(cy - cr), (int)cx, (int)(cy + cr));
        }
    }

    private void drawSelectionRectangle(Graphics2D g, EditorState s, EditorController ctrl) {
        if (!s.selectingByRectangle && !s.possibleRectangleSelection) return;
        Rectangle2D.Double rect = ctrl.normalizedSelectionRectangle();
        if (rect.width < 0.001 && rect.height < 0.001) return;
        Stroke oldStroke = g.getStroke();
        Color  oldColor  = g.getColor();
        g.setColor(Color.DARK_GRAY);
        g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{4, 4}, 0));
        g.draw(new Rectangle2D.Double(
                ctrl.mmToPx(rect.x), ctrl.mmToPx(rect.y),
                ctrl.mmToPx(rect.width), ctrl.mmToPx(rect.height)));
        g.setStroke(oldStroke);
        g.setColor(oldColor);
    }

    private void fillEllipse(Graphics2D g, EditorController ctrl, double xMm, double yMm, int rPx) {
        int x = (int) Math.round(ctrl.mmToPx(xMm));
        int y = (int) Math.round(ctrl.mmToPx(yMm));
        g.fillOval(x - rPx, y - rPx, rPx * 2, rPx * 2);
        g.setColor(Color.BLACK);
        g.drawOval(x - rPx, y - rPx, rPx * 2, rPx * 2);
    }

    private void fillRectCenter(Graphics2D g, EditorController ctrl, double xMm, double yMm, int rPx) {
        int x = (int) Math.round(ctrl.mmToPx(xMm));
        int y = (int) Math.round(ctrl.mmToPx(yMm));
        g.fillRect(x - rPx, y - rPx, rPx * 2, rPx * 2);
        g.setColor(Color.BLACK);
        g.drawRect(x - rPx, y - rPx, rPx * 2, rPx * 2);
        g.setColor(Color.GREEN);
    }
}
