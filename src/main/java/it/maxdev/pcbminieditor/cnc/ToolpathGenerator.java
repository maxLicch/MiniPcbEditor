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

import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.util.TextOutlines;

import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Converte il disegno in percorsi utensile.
 * <p>
 * Ogni oggetto di rame è l'inviluppo convesso di alcuni vertici "ingrossati" di un raggio (piazzola tonda = 1 vertice,
 * tratto di pista = 2, piazzola rettangolare = 4). L'offset dell'unione è uguale all'unione degli offset, quindi il
 * percorso di isolamento si ottiene aumentando il raggio di ogni oggetto e unendo: il centro punta resta sempre ad
 * almeno mezzo diametro dal rame da conservare, senza bisogno di una libreria di offset di poligoni.
 */
public final class ToolpathGenerator {

    /** Scostamento massimo fra gli archi ideali e i segmenti generati (sempre verso l'esterno del rame). */
    private static final double ARC_TOL_MM = 0.005;
    private static final double SIMPLIFY_TOL_MM = 0.002;
    private static final double SAME_MM = 1e-6;
    /** Gioco ammesso fra punta e foro prima di considerarli di diametro diverso. */
    private static final double FIT_TOL_MM = 0.05;

    private record Pt(double x, double y) {}
    private record Prim(String name, List<Pt> v, double r) {}

    private final PcbSnapshot pcb;
    private final CncSettings s;
    private final List<String> warnings = new ArrayList<>();
    private final List<CncJob.Conflict> conflicts = new ArrayList<>();
    private double ox, oy;   // origine pezzo nelle coordinate dell'editor

    private ToolpathGenerator(PcbSnapshot pcb, CncSettings s) { this.pcb = pcb; this.s = s; }

    public static CncJob generate(PcbSnapshot pcb, CncSettings settings) {
        return new ToolpathGenerator(pcb, settings.copy()).run();
    }

    private CncJob run() {
        List<String> errors = new ArrayList<>(s.validate());
        double[] ext = extents();
        setOrigin(ext);
        List<Prim> prims = copperPrims();
        Area copper = union(prims, 0);
        Rectangle2D board = pcb.boardDefined()
                ? new Rectangle2D.Double(pcb.bx() - ox, oy - pcb.by() - pcb.bh(), pcb.bw(), pcb.bh()) : null;
        List<CncJob.HoleMark> marks = new ArrayList<>();
        for (PcbSnapshot.PadGeo p : pcb.pads())
            if (p.drill() > 0) marks.add(new CncJob.HoleMark(p.x() - ox, oy - p.y(), p.drill()));
        for (PcbSnapshot.HoleGeo h : pcb.holes())
            marks.add(new CncJob.HoleMark(h.x() - ox, oy - h.y(), h.radius() * 2));

        List<CncProgram> programs = new ArrayList<>();
        if (pcb.isEmpty()) errors.add(CncText.get("err.empty"));
        if (errors.isEmpty()) {
            if (pcb.negative()) warnings.add(CncText.get("warn.negative"));
            if (s.engrave.enabled) engrave(prims, board, programs);
            if (s.drill.enabled)   drill(programs);
            if (s.cut.enabled)     cut(board, programs);
        }
        return new CncJob(programs, new Path2D.Double(copper), board, marks, conflicts, errors, warnings);
    }

    // ===== Geometria di partenza =====

    /** Con l'Area PCB lo zero è sulla scheda; senza, sull'ingombro con 2 mm di margine (come l'export Gerber). */
    private double[] extents() {
        if (pcb.boardDefined())
            return new double[]{pcb.bx(), pcb.by(), pcb.bx() + pcb.bw(), pcb.by() + pcb.bh()};
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (PcbSnapshot.PadGeo p : pcb.pads()) grow(b, p.x(), p.y(), p.w() / 2, p.h() / 2);
        for (PcbSnapshot.TrackGeo t : pcb.tracks())
            for (Point2D.Double q : t.points()) grow(b, q.x, q.y, t.width() / 2, t.width() / 2);
        for (PcbSnapshot.HoleGeo h : pcb.holes()) grow(b, h.x(), h.y(), h.radius(), h.radius());
        for (PcbSnapshot.TextGeo t : pcb.texts()) {
            Rectangle2D r = TextOutlines.bounds(t.toText());
            grow(b, r.getCenterX(), r.getCenterY(), r.getWidth() / 2, r.getHeight() / 2);
        }
        if (b[0] > b[2]) return new double[]{0, 0, 0, 0};
        return new double[]{b[0] - 2, b[1] - 2, b[2] + 2, b[3] + 2};
    }

    private static void grow(double[] b, double x, double y, double hx, double hy) {
        b[0] = Math.min(b[0], x - hx); b[1] = Math.min(b[1], y - hy);
        b[2] = Math.max(b[2], x + hx); b[3] = Math.max(b[3], y + hy);
    }

    /** L'editor ha la Y verso il basso, la CNC verso l'alto: x' = x - ox, y' = oy - y. */
    private void setOrigin(double[] e) {
        ox = switch (s.origin) {
            case BOTTOM_LEFT, TOP_LEFT -> e[0];
            case BOTTOM_RIGHT, TOP_RIGHT -> e[2];
            case CENTER -> (e[0] + e[2]) / 2;
        };
        oy = switch (s.origin) {
            case BOTTOM_LEFT, BOTTOM_RIGHT -> e[3];
            case TOP_LEFT, TOP_RIGHT -> e[1];
            case CENTER -> (e[1] + e[3]) / 2;
        };
    }

    private Pt map(double x, double y) { return new Pt(x - ox, oy - y); }

    private List<Prim> copperPrims() {
        List<Prim> out = new ArrayList<>();
        for (PcbSnapshot.PadGeo p : pcb.pads()) {
            double hw = p.w() / 2, hh = p.h() / 2;
            if (hw <= 0 || hh <= 0) continue;
            if (p.round() && Math.abs(hw - hh) < 1e-9) {
                out.add(new Prim(p.name(), List.of(map(p.x(), p.y())), hw));
            } else if (p.round()) {                       // tonda con lati diversi: ellisse, come sul canvas
                List<Pt> v = new ArrayList<>();
                for (int i = 0; i < 72; i++) {
                    double a = Math.PI * 2 * i / 72;
                    v.add(map(p.x() + hw * Math.cos(a), p.y() + hh * Math.sin(a)));
                }
                out.add(new Prim(p.name(), v, 0));
            } else {
                out.add(new Prim(p.name(), List.of(map(p.x() - hw, p.y() - hh), map(p.x() + hw, p.y() - hh),
                        map(p.x() + hw, p.y() + hh), map(p.x() - hw, p.y() + hh)), 0));
            }
        }
        for (PcbSnapshot.TrackGeo t : pcb.tracks()) {
            List<Point2D.Double> q = t.points();
            for (int i = 0; i + 1 < q.size(); i++)
                out.add(new Prim(t.name(), List.of(map(q.get(i).x, q.get(i).y), map(q.get(i + 1).x, q.get(i + 1).y)),
                        t.width() / 2));
        }
        return out;
    }

    // ===== Incisione delle piste =====

    private void engrave(List<Prim> prims, Rectangle2D board, List<CncProgram> programs) {
        if (prims.isEmpty() && pcb.texts().isEmpty()) return;
        OperationSettings op = s.engrave;
        double d = op.effectiveDiameter();
        if (op.toolType == ToolType.V_BIT && d >= op.diameterMm - 1e-9)
            warnings.add(CncText.get("warn.vbitShank", CncText.n(op.diameterMm)));
        findConflicts(prims, d);

        GCodeWriter w = new GCodeWriter(s, op);
        double pitch = d * (1 - s.overlapPct / 100.0);
        for (int pass = 0; pass < s.passes; pass++) {
            List<List<Pt>> loops = loops(union(prims, d / 2 + pass * pitch));
            millLoops(w, loops, depths(op));
        }
        for (PcbSnapshot.TextGeo t : pcb.texts()) engraveText(w, t, prims, board, d, pitch);
        programs.add(w.finish(OperationType.ENGRAVE, CncText.opName(OperationType.ENGRAVE), toolLabel(op, d)));
    }

    /**
     * Incide una scritta. Il centro punta segue il contorno delle lettere, quindi il solco lo allarga di mezza punta per
     * parte: così anche i tratti più sottili della punta restano completi. Per fresare l'interno si aggiungono passate via
     * via più interne, distanti al massimo mezza punta: con un passo maggiore al centro dei tratti resterebbe del rame.
     */
    private void engraveText(GCodeWriter w, PcbSnapshot.TextGeo geo, List<Prim> prims, Rectangle2D board, double d, double pitch) {
        PcbText t = geo.toText();
        AffineTransform toWork = new AffineTransform(1, 0, 0, -1, -ox, oy);
        if (d > t.heightMm * TextOutlines.STROKE_RATIO + 1e-9)
            warnings.add(CncText.get("warn.textSmall", geo.name(), CncText.n(d),
                    CncText.n(Math.ceil(d / TextOutlines.STROKE_RATIO * 10) / 10)));

        java.util.Set<String> crossed = new java.util.LinkedHashSet<>();
        Rectangle2D extent = null;
        for (Path2D.Double letter : TextOutlines.letters(t)) {
            Path2D.Double flat = new Path2D.Double(Path2D.WIND_NON_ZERO);
            flat.append(letter.getPathIterator(toWork, ARC_TOL_MM), false);
            Area area = new Area(flat);
            Rectangle2D r = area.getBounds2D();
            if (extent == null) extent = r; else extent.add(r);
            for (Prim p : prims) {
                double[] b = box(p);
                if (crossed.contains(p.name) || !r.intersects(b[0] - d / 2, b[1] - d / 2, b[2] - b[0] + d, b[3] - b[1] + d)) continue;
                Area hit = union(List.of(p), d / 2);
                hit.intersect(area);
                if (!hit.isEmpty()) crossed.add(p.name);
            }
            List<List<Pt>> loops = new ArrayList<>(loops(area));
            if (t.millInside) {
                double step = Math.min(pitch, d / 2);
                for (int i = 1; ; i++) {
                    List<List<Pt>> inner = loops(inset(area, i * step));
                    if (inner.isEmpty()) break;
                    loops.addAll(inner);
                }
            }
            millLoops(w, loops, depths(s.engrave));
        }
        if (!crossed.isEmpty()) {
            List<String> names = new ArrayList<>(crossed);
            String list = String.join(", ", names.subList(0, Math.min(3, names.size()))) + (names.size() > 3 ? ", ..." : "");
            warnings.add(CncText.get("warn.textCopper", geo.name(), list));
        }
        if (board != null && extent != null && !board.contains(extent)) warnings.add(CncText.get("warn.textOutside", geo.name()));
    }

    /** Area ristretta di {@code delta} mm. In micron, perché BasicStroke approssima le curve in unità assolute. */
    private static Area inset(Area a, double delta) {
        double k = 1000;
        Area big = a.createTransformedArea(AffineTransform.getScaleInstance(k, k));
        java.awt.Shape edge = new java.awt.BasicStroke((float) (2 * delta * k), java.awt.BasicStroke.CAP_ROUND,
                java.awt.BasicStroke.JOIN_ROUND).createStrokedShape(big);
        Path2D.Double flat = new Path2D.Double(Path2D.WIND_NON_ZERO);
        flat.append(edge.getPathIterator(null, ARC_TOL_MM * k), false);
        big.subtract(new Area(flat));
        return big.createTransformedArea(AffineTransform.getScaleInstance(1 / k, 1 / k));
    }

    private static void millLoops(GCodeWriter w, List<List<Pt>> loops, List<Double> depths) {
        List<List<Pt>> left = new ArrayList<>(loops);
        while (!left.isEmpty()) {
            // Contorno più vicino alla posizione corrente, iniziando dal suo vertice più vicino
            int bestLoop = 0, bestV = 0;
            double best = Double.MAX_VALUE;
            for (int i = 0; i < left.size(); i++) {
                List<Pt> l = left.get(i);
                for (int j = 0; j < l.size(); j++) {
                    double dd = sq(l.get(j).x - w.x()) + sq(l.get(j).y - w.y());
                    if (dd < best) { best = dd; bestLoop = i; bestV = j; }
                }
            }
            List<Pt> l = left.remove(bestLoop);
            w.travelTo(l.get(bestV).x, l.get(bestV).y);
            for (double z : depths) {
                w.plunge(-z);
                for (int k = 1; k <= l.size(); k++) {
                    Pt p = l.get((bestV + k) % l.size());
                    w.cutTo(p.x, p.y);
                }
            }
        }
    }

    /**
     * Cerca parti di rame elettricamente separate ma più vicine del diametro della punta: lì i percorsi si fondono e
     * la separazione può non essere incisa (certo fra piste parallele, non sempre fra due punti isolati).
     * È l'errore più insidioso dell'isolamento, quindi va segnalato.
     */
    private void findConflicts(List<Prim> prims, double toolD) {
        int n = prims.size();
        int[] net = new int[n];
        for (int i = 0; i < n; i++) net[i] = i;
        double[][] box = new double[n][];
        for (int i = 0; i < n; i++) box[i] = box(prims.get(i));
        record Near(int a, int b, double gap, Pt p, Pt q) {}
        List<Near> near = new ArrayList<>();
        for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) {
            if (box[i][0] - box[j][2] > toolD || box[j][0] - box[i][2] > toolD
                    || box[i][1] - box[j][3] > toolD || box[j][1] - box[i][3] > toolD) continue;
            Pt[] pq = new Pt[2];
            double gap = coreDistance(prims.get(i).v, prims.get(j).v, pq) - prims.get(i).r - prims.get(j).r;
            if (gap <= SAME_MM) net[root(net, i)] = root(net, j);
            else if (gap < toolD - SAME_MM) near.add(new Near(i, j, gap, pq[0], pq[1]));
        }
        Map<Long, Near> worst = new LinkedHashMap<>();
        for (Near c : near) {
            int a = root(net, c.a), b = root(net, c.b);
            if (a == b) continue;
            worst.merge((long) Math.min(a, b) * n + Math.max(a, b), c, (u, v) -> u.gap <= v.gap ? u : v);
        }
        List<Near> list = new ArrayList<>(worst.values());
        list.sort(Comparator.comparingDouble(Near::gap));
        int shown = 0;
        for (Near c : list) {
            conflicts.add(new CncJob.Conflict(c.p.x, c.p.y, c.q.x, c.q.y, c.gap));
            if (++shown > 5) continue;
            String msg = CncText.get("warn.gap", prims.get(c.a).name, prims.get(c.b).name,
                    CncText.n(c.gap), CncText.n(toolD));
            // Arrotondata per difetto: la profondità suggerita deve davvero passare nello spazio disponibile
            double fit = Math.floor(s.engrave.depthForWidth(c.gap) * 1000) / 1000;
            if (fit > 0) msg += " " + CncText.get("warn.gapDepth", CncText.n(fit));
            warnings.add(msg);
        }
        if (list.size() > 5) warnings.add(CncText.get("warn.gapMore", String.valueOf(list.size() - 5)));
    }

    private static int root(int[] net, int i) {
        while (net[i] != i) { net[i] = net[net[i]]; i = net[i]; }
        return i;
    }

    // ===== Foratura =====

    private void drill(List<CncProgram> programs) {
        OperationSettings op = s.drill;
        Map<Long, List<Pt>> byDia = new TreeMap<>();
        for (PcbSnapshot.PadGeo p : pcb.pads())
            if (p.drill() > 0) byDia.computeIfAbsent(Math.round(p.drill() * 1000), k -> new ArrayList<>())
                    .add(map(p.x(), p.y()));
        if (byDia.isEmpty()) return;
        if (s.singleDrill) {
            double tool = op.effectiveDiameter();
            List<Pt> all = new ArrayList<>();
            for (Map.Entry<Long, List<Pt>> e : byDia.entrySet()) {
                all.addAll(e.getValue());
                double hole = e.getKey() / 1000.0;
                if (Math.abs(hole - tool) > FIT_TOL_MM)
                    warnings.add(CncText.get("warn.drillDia", String.valueOf(e.getValue().size()),
                            CncText.n(hole), CncText.n(tool)));
            }
            programs.add(drillProgram(all, op, tool));
        } else {
            for (Map.Entry<Long, List<Pt>> e : byDia.entrySet()) {
                OperationSettings o = op.copy();
                o.toolType = ToolType.CYLINDRICAL;
                o.diameterMm = e.getKey() / 1000.0;
                programs.add(drillProgram(e.getValue(), o, o.diameterMm));
            }
        }
    }

    private CncProgram drillProgram(List<Pt> pts, OperationSettings op, double dia) {
        GCodeWriter w = new GCodeWriter(s, op);
        List<Pt> left = new ArrayList<>(pts);
        while (!left.isEmpty()) {
            Pt p = Collections.min(left, Comparator.comparingDouble(q -> sq(q.x - w.x()) + sq(q.y - w.y())));
            left.remove(p);
            w.travelTo(p.x, p.y);
            double prev = 0;
            for (double z : depths(op)) {
                if (prev > 0) {                       // scarico truciolo: fuori dal foro e ritorno in rapido
                    w.rapidZ(Math.min(0.5, s.safeZMm));
                    w.rapidZ(-prev + 0.1);
                }
                w.plunge(-z);
                prev = z;
            }
        }
        return w.finish(OperationType.DRILL, CncText.get("prog.drill", CncText.n(dia)), toolLabel(op, dia));
    }

    // ===== Fori meccanici e contorno scheda =====

    private void cut(Rectangle2D board, List<CncProgram> programs) {
        OperationSettings op = s.cut;
        double d = op.effectiveDiameter();
        if (op.toolType == ToolType.V_BIT) warnings.add(CncText.get("warn.cutVbit"));
        GCodeWriter w = new GCodeWriter(s, op);
        boolean any = false;

        // Prima i fori: a contorno tagliato la scheda è trattenuta solo dai ponticelli
        List<PcbSnapshot.HoleGeo> left = new ArrayList<>(pcb.holes());
        while (!left.isEmpty()) {
            PcbSnapshot.HoleGeo h = Collections.min(left, Comparator.comparingDouble(
                    q -> sq(q.x() - ox - w.x()) + sq(oy - q.y() - w.y())));
            left.remove(h);
            Pt c = map(h.x(), h.y());
            double r = h.radius() - d / 2;
            if (r < -FIT_TOL_MM / 2) {
                warnings.add(CncText.get("warn.holeSmall", h.name(), CncText.n(h.radius() * 2), CncText.n(d)));
                continue;
            }
            any = true;
            if (r <= FIT_TOL_MM / 2) {
                w.travelTo(c.x, c.y);
                for (double z : depths(op)) w.plunge(-z);
            } else {
                // Poligono inscritto: il foro non risulta mai più grande del previsto
                int n = segments(r);
                List<Pt> loop = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    double a = 2 * Math.PI * i / n;
                    loop.add(new Pt(c.x + r * Math.cos(a), c.y + r * Math.sin(a)));
                }
                millLoops(w, List.of(loop), depths(op));
            }
        }

        if (board != null) {
            any = true;
            contour(w, board, d);
        } else {
            warnings.add(CncText.get("warn.noBoard"));
        }
        if (any) programs.add(w.finish(OperationType.CUT, CncText.opName(OperationType.CUT), toolLabel(op, d)));
    }

    /** Contorno esterno con ponticelli: sotto la loro quota la punta li scavalca. */
    private void contour(GCodeWriter w, Rectangle2D b, double d) {
        List<Pt> ring = new ArrayList<>(hull(List.of(new Pt(b.getMinX(), b.getMinY()), new Pt(b.getMaxX(), b.getMinY()),
                new Pt(b.getMaxX(), b.getMaxY()), new Pt(b.getMinX(), b.getMaxY())), d / 2));
        // Partenza dall'angolo in basso a sinistra, lontano dai ponticelli che stanno lungo i lati
        int start = 0;
        for (int i = 1; i < ring.size(); i++)
            if (ring.get(i).x + ring.get(i).y < ring.get(start).x + ring.get(start).y) start = i;
        Collections.rotate(ring, -start);
        ring.add(ring.get(0));
        double[] cum = new double[ring.size()];
        for (int i = 1; i < cum.length; i++) cum[i] = cum[i - 1] + dist(ring.get(i - 1), ring.get(i));

        List<double[]> tabs = tabIntervals(ring, cum, b, d);
        double tabZ = -(s.cut.depthMm - s.tabHeightMm);
        w.travelTo(ring.get(0).x, ring.get(0).y);
        for (double depth : depths(s.cut)) {
            double z = -depth;
            w.plunge(z);
            boolean lift = !tabs.isEmpty() && z < tabZ - 1e-9;
            int seg = 1, t = 0;
            while (lift && t < tabs.size()) {
                seg = runTo(w, ring, cum, seg, tabs.get(t)[0]);
                w.plunge(tabZ);
                seg = runTo(w, ring, cum, seg, tabs.get(t)[1]);
                w.plunge(z);
                t++;
            }
            runTo(w, ring, cum, seg, cum[cum.length - 1]);
        }
    }

    /** Avanza lungo l'anello fino all'ascissa curvilinea {@code to}; restituisce il prossimo vertice da raggiungere. */
    private static int runTo(GCodeWriter w, List<Pt> ring, double[] cum, int seg, double to) {
        while (seg < cum.length && cum[seg] <= to + 1e-9) { w.cutTo(ring.get(seg).x, ring.get(seg).y); seg++; }
        if (seg < cum.length && to > cum[seg - 1] + 1e-9) {
            double k = (to - cum[seg - 1]) / (cum[seg] - cum[seg - 1]);
            Pt a = ring.get(seg - 1), b = ring.get(seg);
            w.cutTo(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k);
        }
        return seg;
    }

    /** Ponticelli distribuiti a coppie: prima sui lati lunghi, poi sui corti. */
    private List<double[]> tabIntervals(List<Pt> ring, double[] cum, Rectangle2D b, double d) {
        int pairs = Math.max(0, s.tabs) / 2;
        int onLong = (pairs + 1) / 2, onShort = pairs / 2;
        boolean wide = b.getWidth() >= b.getHeight();
        int onX = wide ? onLong : onShort, onY = wide ? onShort : onLong;
        double half = (s.tabWidthMm + d) / 2;     // la punta "mangia" mezzo diametro per parte
        List<double[]> out = new ArrayList<>();
        for (int i = 1; i <= onX; i++) {
            double x = b.getMinX() + b.getWidth() * i / (onX + 1);
            addTab(out, ring, cum, new Pt(x, b.getMinY() - d / 2), half);
            addTab(out, ring, cum, new Pt(x, b.getMaxY() + d / 2), half);
        }
        for (int i = 1; i <= onY; i++) {
            double y = b.getMinY() + b.getHeight() * i / (onY + 1);
            addTab(out, ring, cum, new Pt(b.getMinX() - d / 2, y), half);
            addTab(out, ring, cum, new Pt(b.getMaxX() + d / 2, y), half);
        }
        out.sort(Comparator.comparingDouble(t -> t[0]));
        List<double[]> merged = new ArrayList<>();
        for (double[] t : out) {
            if (!merged.isEmpty() && t[0] <= merged.get(merged.size() - 1)[1])
                merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], t[1]);
            else merged.add(t);
        }
        return merged;
    }

    private static void addTab(List<double[]> out, List<Pt> ring, double[] cum, Pt c, double half) {
        double best = Double.MAX_VALUE, at = 0;
        for (int i = 1; i < ring.size(); i++) {
            Pt q = closest(c, ring.get(i - 1), ring.get(i));
            double dd = dist(c, q);
            if (dd < best) { best = dd; at = cum[i - 1] + dist(ring.get(i - 1), q); }
        }
        out.add(new double[]{Math.max(0, at - half), Math.min(cum[cum.length - 1], at + half)});
    }

    // ===== Utilità =====

    static List<Double> depths(OperationSettings op) {
        int n = Math.max(1, (int) Math.ceil(op.depthMm / op.stepMm - 1e-6));
        List<Double> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) out.add(i == n ? op.depthMm : i * op.stepMm);
        return out;
    }

    private static String toolLabel(OperationSettings op, double d) {
        return op.toolType == ToolType.V_BIT
                ? CncText.get("tool.v", CncText.n(op.angleDeg), CncText.n(op.tipMm), CncText.n(d))
                : CncText.get("tool.cyl", CncText.n(d));
    }

    private static int segments(double r) {
        if (r <= 0) return 4;
        int n = (int) Math.ceil(Math.PI / Math.acos(r / (r + ARC_TOL_MM)));
        return Math.max(12, (n + 3) / 4 * 4);
    }

    /** Inviluppo convesso dei vertici ingrossati di {@code r}; i cerchi sono circoscritti, quindi mai più piccoli del vero. */
    private static List<Pt> hull(List<Pt> v, double r) {
        List<Pt> pts = new ArrayList<>();
        if (r <= 0) pts.addAll(v);
        else {
            int n = segments(r);
            double rr = r / Math.cos(Math.PI / n);
            for (Pt c : v) for (int i = 0; i < n; i++) {
                double a = 2 * Math.PI * (i + 0.5) / n;    // facce parallele agli assi: i lati dritti restano esatti
                pts.add(new Pt(c.x + rr * Math.cos(a), c.y + rr * Math.sin(a)));
            }
        }
        pts.sort(Comparator.comparingDouble(Pt::x).thenComparingDouble(Pt::y));
        List<Pt> h = new ArrayList<>();
        for (int dir = 0; dir < 2; dir++) {
            int base = h.size();
            for (Pt p : pts) {
                while (h.size() >= base + 2 && cross(h.get(h.size() - 2), h.get(h.size() - 1), p) <= 1e-12)
                    h.remove(h.size() - 1);
                h.add(p);
            }
            h.remove(h.size() - 1);
            Collections.reverse(pts);
        }
        return h;
    }

    /** Unione bilanciata (a coppie): molto più rapida dell'accumulo in un'unica Area. */
    private static Area union(List<Prim> prims, double grow) {
        List<Area> level = new ArrayList<>();
        for (Prim p : prims) {
            if (p.r + grow <= 0 && p.v.size() < 3) continue;
            Path2D.Double path = new Path2D.Double();
            boolean first = true;
            for (Pt q : hull(p.v, p.r + grow)) {
                if (first) path.moveTo(q.x, q.y); else path.lineTo(q.x, q.y);
                first = false;
            }
            if (first) continue;
            path.closePath();
            level.add(new Area(path));
        }
        if (level.isEmpty()) return new Area();
        while (level.size() > 1) {
            List<Area> next = new ArrayList<>();
            for (int i = 0; i < level.size(); i += 2) {
                Area a = level.get(i);
                if (i + 1 < level.size()) a.add(level.get(i + 1));
                next.add(a);
            }
            level = next;
        }
        return level.get(0);
    }

    private static List<List<Pt>> loops(Area area) {
        List<List<Pt>> out = new ArrayList<>();
        List<Pt> cur = new ArrayList<>();
        double[] c = new double[6];
        for (PathIterator it = area.getPathIterator(null); !it.isDone(); it.next()) {
            switch (it.currentSegment(c)) {
                case PathIterator.SEG_MOVETO -> { cur = new ArrayList<>(); cur.add(new Pt(c[0], c[1])); }
                case PathIterator.SEG_LINETO -> cur.add(new Pt(c[0], c[1]));
                case PathIterator.SEG_CLOSE  -> {
                    List<Pt> l = simplify(cur);
                    if (l.size() >= 3 && Math.abs(signedArea(l)) > 1e-4) out.add(l);   // scarta le schegge numeriche
                }
                default -> throw new IllegalStateException("curve");
            }
        }
        return out;
    }

    /** Elimina vertici coincidenti o allineati entro la tolleranza. */
    private static List<Pt> simplify(List<Pt> in) {
        List<Pt> l = new ArrayList<>();
        for (Pt p : in) if (l.isEmpty() || dist(l.get(l.size() - 1), p) > SIMPLIFY_TOL_MM) l.add(p);
        while (l.size() > 1 && dist(l.get(0), l.get(l.size() - 1)) <= SIMPLIFY_TOL_MM) l.remove(l.size() - 1);
        for (int i = 0; i < l.size() && l.size() > 3; ) {
            Pt a = l.get((i + l.size() - 1) % l.size()), p = l.get(i), b = l.get((i + 1) % l.size());
            if (dist(p, closest(p, a, b)) < 1e-5) l.remove(i); else i++;
        }
        return l;
    }

    private static double signedArea(List<Pt> l) {
        double a = 0;
        for (int i = 0; i < l.size(); i++) {
            Pt p = l.get(i), q = l.get((i + 1) % l.size());
            a += p.x * q.y - q.x * p.y;
        }
        return a / 2;
    }

    private static double[] box(Prim p) {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Pt v : p.v) grow(b, v.x, v.y, p.r, p.r);
        return b;
    }

    /** Distanza fra due nuclei convessi (punto, segmento o poligono); 0 se si intersecano. */
    private static double coreDistance(List<Pt> a, List<Pt> b, Pt[] pq) {
        if (contains(a, b.get(0)) || contains(b, a.get(0))) return 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < Math.max(1, a.size() == 2 ? 1 : a.size()); i++) {
            Pt a0 = a.get(i), a1 = a.get((i + 1) % a.size());
            for (int j = 0; j < Math.max(1, b.size() == 2 ? 1 : b.size()); j++) {
                Pt b0 = b.get(j), b1 = b.get((j + 1) % b.size());
                if (properCross(a0, a1, b0, b1)) return 0;
                Pt[][] c = {{a0, closest(a0, b0, b1)}, {a1, closest(a1, b0, b1)},
                            {closest(b0, a0, a1), b0}, {closest(b1, a0, a1), b1}};
                for (Pt[] k : c) {
                    double d = dist(k[0], k[1]);
                    if (d < best) { best = d; pq[0] = k[0]; pq[1] = k[1]; }
                }
            }
        }
        return best;
    }

    private static boolean contains(List<Pt> poly, Pt p) {
        if (poly.size() < 3) return false;
        int sign = 0;
        for (int i = 0; i < poly.size(); i++) {
            double c = cross(poly.get(i), poly.get((i + 1) % poly.size()), p);
            if (c == 0) continue;
            int sg = c > 0 ? 1 : -1;
            if (sign == 0) sign = sg; else if (sign != sg) return false;
        }
        return true;
    }

    private static boolean properCross(Pt a, Pt b, Pt c, Pt d) {
        return cross(a, b, c) * cross(a, b, d) < 0 && cross(c, d, a) * cross(c, d, b) < 0;
    }

    private static double cross(Pt o, Pt a, Pt b) { return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x); }
    private static double sq(double v) { return v * v; }
    private static double dist(Pt a, Pt b) { return Math.hypot(a.x - b.x, a.y - b.y); }

    private static Pt closest(Pt p, Pt a, Pt b) {
        double dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2));
        return new Pt(a.x + t * dx, a.y + t * dy);
    }
}
