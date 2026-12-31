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

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.List;

/**
 * Anteprima della scheda lavorata: il materiale asportato è disegnato con la larghezza reale della punta alla
 * profondità di ogni movimento. Coordinate pezzo in mm, Y verso l'alto.
 */
public final class CncPreviewPanel extends JPanel {

    private static final Color BACKGROUND  = new Color(58, 64, 74);
    private static final Color COPPER_REST = new Color(196, 137, 88);
    private static final Color COPPER_NET  = new Color(236, 180, 112);
    private static final Color SUBSTRATE   = new Color(74, 96, 72);
    private static final Color THROUGH     = new Color(24, 27, 32);
    private static final Color TOOLPATH    = new Color(255, 255, 255, 190);
    private static final Color RAPID       = new Color(110, 200, 255, 170);
    private static final Color CONFLICT    = new Color(255, 40, 40);
    private static final Color TOOL        = new Color(255, 60, 160);
    private static final double BLANK_MM   = 4;

    private CncJob job;
    private int selFrom = 0, selTo = Integer.MAX_VALUE;     // programmi mostrati: [selFrom, selTo)
    private double progress = 1.0;          // frazione dei movimenti disegnati
    private boolean showPaths = true, showRapids = false;
    private double[] tool;                  // posizione viva della punta, null se scollegata

    private double scale = 10, tx, ty;
    private boolean fitPending = true;
    private Point drag;

    public CncPreviewPanel() {
        setBackground(BACKGROUND);
        setPreferredSize(new Dimension(700, 600));
        MouseAdapter m = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e)  { drag = e.getPoint(); }
            @Override public void mouseReleased(MouseEvent e) { drag = null; }
            @Override public void mouseDragged(MouseEvent e) {
                if (drag == null) return;
                tx += e.getX() - drag.x; ty += e.getY() - drag.y;
                drag = e.getPoint();
                repaint();
            }
            @Override public void mouseClicked(MouseEvent e) { if (e.getClickCount() == 2) fit(); }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                double k = Math.pow(1.15, -e.getPreciseWheelRotation());
                double ns = Math.max(0.5, Math.min(2000, scale * k));
                k = ns / scale;
                tx = e.getX() - (e.getX() - tx) * k;
                ty = e.getY() - (e.getY() - ty) * k;
                scale = ns;
                repaint();
            }
        };
        addMouseListener(m); addMouseMotionListener(m); addMouseWheelListener(m);
    }

    public void setJob(CncJob j) {
        Rectangle2D before = job == null ? null : extent();
        job = j;
        if (before == null || !before.equals(extent())) fitPending = true;
        repaint();
    }
    /** Mostra solo i programmi da {@code from} (compreso) a {@code to} (escluso). */
    public void setSelected(int from, int to) { selFrom = from; selTo = to; repaint(); }
    public void selectAll()                   { setSelected(0, Integer.MAX_VALUE); }
    public void setProgress(double fraction)  { progress = Math.max(0, Math.min(1, fraction)); repaint(); }
    public void setShowPaths(boolean on)      { showPaths = on; repaint(); }
    public void setShowRapids(boolean on)     { showRapids = on; repaint(); }
    public void setTool(double[] position)    { tool = position; repaint(); }
    public void fit()                         { fitPending = true; repaint(); }

    /** Movimenti da disegnare per il programma indicato: l'avanzamento scorre in sequenza quelli selezionati. */
    private int visibleMoves(int index) {
        if (index < selFrom || index >= selTo) return 0;
        int total = 0, before = 0;
        for (int i = selFrom; i < Math.min(selTo, job.programs.size()); i++) {
            if (i < index) before += job.programs.get(i).moves.size();
            total += job.programs.get(i).moves.size();
        }
        return Math.max(0, Math.min(job.programs.get(index).moves.size(), (int) Math.round(total * progress) - before));
    }

    private Rectangle2D extent() {
        Rectangle2D r = job.board != null ? (Rectangle2D) job.board.clone() : job.copper.getBounds2D();
        for (CncJob.HoleMark h : job.holes) r.add(h.x(), h.y());
        r.add(0, 0);
        return new Rectangle2D.Double(r.getX() - BLANK_MM, r.getY() - BLANK_MM,
                r.getWidth() + 2 * BLANK_MM, r.getHeight() + 2 * BLANK_MM);
    }

    @Override protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (job == null) return;
        if (fitPending && getWidth() > 20 && getHeight() > 20) {
            Rectangle2D r = extent();
            scale = Math.min((getWidth() - 40) / r.getWidth(), (getHeight() - 40) / r.getHeight());
            tx = getWidth() / 2.0 - scale * r.getCenterX();
            ty = getHeight() / 2.0 + scale * r.getCenterY();
            fitPending = false;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        AffineTransform at = new AffineTransform(scale, 0, 0, -scale, tx, ty);

        // Basetta: rame grezzo, con in evidenza quello che deve restare
        g2.setColor(COPPER_REST);
        g2.fill(at.createTransformedShape(extent()));
        g2.setColor(COPPER_NET);
        g2.fill(at.createTransformedShape(job.copper));

        for (int i = 0; i < job.programs.size(); i++) paintRemoved(g2, at, job.programs.get(i), visibleMoves(i));
        if (job.board != null) {
            g2.setColor(new Color(255, 255, 255, 120));
            g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{5, 4}, 0));
            g2.draw(at.createTransformedShape(job.board));
        }
        g2.setStroke(new BasicStroke(1));
        g2.setColor(new Color(255, 255, 255, 120));
        for (CncJob.HoleMark h : job.holes) g2.draw(circle(at, h.x(), h.y(), h.diameterMm()));
        for (int i = 0; i < job.programs.size(); i++) paintPaths(g2, at, job.programs.get(i), visibleMoves(i));
        paintConflicts(g2, at);
        paintOrigin(g2, at);
        paintTool(g2, at);
        paintScaleBar(g2);
        g2.dispose();
    }

    /**
     * Asportazione: tratti consecutivi alla stessa larghezza formano un unico tracciato con estremi tondi.
     * Nel taglio si disegnano prima le parti non passanti (passate intermedie e ponticelli), poi quelle passanti.
     */
    private void paintRemoved(Graphics2D g, AffineTransform at, CncProgram p, int count) {
        if (p.type == OperationType.CUT) {
            g.setColor(SUBSTRATE);
            paintRemoved(g, at, p, count, false);
        }
        g.setColor(p.type == OperationType.ENGRAVE ? SUBSTRATE : THROUGH);
        paintRemoved(g, at, p, count, true);
    }

    private void paintRemoved(Graphics2D g, AffineTransform at, CncProgram p, int count, boolean through) {
        Path2D.Double path = null;
        double width = 0;
        for (int i = 0; i < count; i++) {
            CncProgram.Move m = p.moves.get(i);
            boolean cutting = !m.rapid() && m.z1() < 0 && isPartial(p, m) != through;
            boolean flat = cutting && (m.x0() != m.x1() || m.y0() != m.y1());
            double w = cutting ? p.settings.diameterAt(-m.z1()) : 0;
            if (path != null && (!flat || Math.abs(w - width) > 1e-9)) {
                stroke(g, at, path, width);
                path = null;
            }
            if (!cutting) continue;
            if (!flat) { g.fill(circle(at, m.x1(), m.y1(), w)); continue; }
            if (path == null) {
                path = new Path2D.Double();
                path.moveTo(m.x0(), m.y0());
                width = w;
            }
            path.lineTo(m.x1(), m.y1());
        }
        if (path != null) stroke(g, at, path, width);
    }

    /** Movimento di taglio che non attraversa la scheda. */
    private static boolean isPartial(CncProgram p, CncProgram.Move m) {
        return p.type == OperationType.CUT && m.z1() > -p.settings.depthMm + 1e-6;
    }

    private void stroke(Graphics2D g, AffineTransform at, Path2D path, double widthMm) {
        g.setStroke(new BasicStroke((float) Math.max(0.5, widthMm * scale), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(at.createTransformedShape(path));
    }

    private void paintPaths(Graphics2D g, AffineTransform at, CncProgram p, int count) {
        if (!showPaths && !showRapids) return;
        Path2D.Double cut = new Path2D.Double(), rapid = new Path2D.Double();
        for (int i = 0; i < count; i++) {
            CncProgram.Move m = p.moves.get(i);
            if (m.x0() == m.x1() && m.y0() == m.y1()) continue;
            Path2D.Double t = m.rapid() ? rapid : cut;
            Point2D c = t.getCurrentPoint();
            if (c == null || c.getX() != m.x0() || c.getY() != m.y0()) t.moveTo(m.x0(), m.y0());
            t.lineTo(m.x1(), m.y1());
        }
        if (showPaths) {
            g.setColor(TOOLPATH);
            g.setStroke(new BasicStroke(1));
            g.draw(at.createTransformedShape(cut));
        }
        if (showRapids) {
            g.setColor(RAPID);
            g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 1, new float[]{4, 4}, 0));
            g.draw(at.createTransformedShape(rapid));
        }
    }

    private void paintConflicts(Graphics2D g, AffineTransform at) {
        g.setColor(CONFLICT);
        g.setStroke(new BasicStroke(2));
        for (CncJob.Conflict c : job.conflicts) {
            Point2D p = at.transform(new Point2D.Double((c.x1() + c.x2()) / 2, (c.y1() + c.y2()) / 2), null);
            double r = Math.max(9, scale * 0.8);
            g.draw(new Ellipse2D.Double(p.getX() - r, p.getY() - r, 2 * r, 2 * r));
        }
    }

    private void paintOrigin(Graphics2D g, AffineTransform at) {
        Point2D o = at.transform(new Point2D.Double(0, 0), null);
        g.setStroke(new BasicStroke(2));
        g.setFont(getFont().deriveFont(Font.BOLD, 11f));
        g.setColor(new Color(255, 90, 90));
        g.draw(new Line2D.Double(o.getX(), o.getY(), o.getX() + 32, o.getY()));
        g.drawString("X", (float) o.getX() + 35, (float) o.getY() + 4);
        g.setColor(new Color(110, 235, 120));
        g.draw(new Line2D.Double(o.getX(), o.getY(), o.getX(), o.getY() - 32));
        g.drawString("Y", (float) o.getX() - 4, (float) o.getY() - 36);
        g.setColor(Color.WHITE);
        g.fill(new Ellipse2D.Double(o.getX() - 3, o.getY() - 3, 6, 6));
    }

    private void paintTool(Graphics2D g, AffineTransform at) {
        if (tool == null) return;
        Point2D p = at.transform(new Point2D.Double(tool[0], tool[1]), null);
        g.setColor(TOOL);
        g.setStroke(new BasicStroke(2));
        g.draw(new Ellipse2D.Double(p.getX() - 7, p.getY() - 7, 14, 14));
        g.draw(new Line2D.Double(p.getX() - 12, p.getY(), p.getX() + 12, p.getY()));
        g.draw(new Line2D.Double(p.getX(), p.getY() - 12, p.getX(), p.getY() + 12));
    }

    private void paintScaleBar(Graphics2D g) {
        double mm = Math.pow(10, Math.floor(Math.log10(120 / scale)));
        if (mm * scale < 30) mm *= 2.5;
        if (mm * scale < 60) mm *= 2;
        double y = getHeight() - 14, x = 14, w = mm * scale;
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2));
        g.draw(new Line2D.Double(x, y, x + w, y));
        g.setFont(getFont().deriveFont(11f));
        g.drawString(CncText.n(mm) + " mm", (float) x, (float) y - 5);
    }

    private static Shape circle(AffineTransform at, double x, double y, double d) {
        return at.createTransformedShape(new Ellipse2D.Double(x - d / 2, y - d / 2, d, d));
    }
}
