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
package it.maxdev.pcbminieditor.controller;

import it.maxdev.pcbminieditor.model.*;

import it.maxdev.pcbminieditor.util.TextOutlines;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Calcola l'isolamento (distanza bordo-bordo) fra un oggetto e gli oggetti vicini.
 * <p>
 * Ogni oggetto viene scomposto in primitive geometriche esatte, nelle stesse forme usate dall'hit-test:
 * <ul>
 *   <li>piazzola tonda e foro: cerchio, cioè una "capsula" di lunghezza zero;</li>
 *   <li>piazzola rettangolare: rettangolo allineato agli assi;</li>
 *   <li>traccia: una capsula (segmento con raggio = larghezza/2) per ogni tratto della polilinea;</li>
 *   <li>scritta da incidere: i segmenti del contorno delle lettere, senza spessore.</li>
 * </ul>
 * La distanza fra due oggetti è il minimo fra tutte le coppie di primitive; il risultato contiene anche
 * i due punti più vicini sui contorni, usati per disegnare la freccia.
 * Vengono esclusi:
 * <ul>
 *   <li>gli oggetti che si toccano o si sovrappongono al riferimento (es. traccia agganciata alla piazzola);</li>
 *   <li>gli oggetti "coperti": quelli la cui freccia attraversa un altro componente. Così restano solo i vicini
 *       diretti, e sparisce in particolare ogni oggetto interamente contenuto in un altro (es. foro dentro una piazzola),
 *       perché qualunque freccia per raggiungerlo deve attraversare l'oggetto che lo contiene.</li>
 * </ul>
 */
public final class ClearanceCalculator {

    /** Oltre questo isolamento un oggetto non è considerato "vicino". */
    public static final double NEAR_RADIUS_MM = 10.0;
    /** Numero massimo di misure mostrate (le più piccole), per non coprire il disegno di frecce. */
    public static final int    MAX_MEASURES   = 12;

    private static final double EPS  = 1e-6;
    /** Penetrazione minima perché un componente "copra" una freccia: una freccia che lo sfiora soltanto resta visibile. */
    private static final double OCCLUSION_EPS = 1e-4;
    private static final double EPS2 = 1e-12;

    /** Misura fra l'oggetto di riferimento e un vicino: {@code from} sta sul contorno del riferimento, {@code to} sul vicino. */
    public record Measure(ObjectType type, int id, Point2D.Double from, Point2D.Double to, double clearanceMm) {}

    private sealed interface Prim permits Capsule, Box {}
    private record Capsule(double ax, double ay, double bx, double by, double r) implements Prim {}
    private record Box(double minX, double minY, double maxX, double maxY) implements Prim {}

    /** Distanza contorno-contorno (≤ 0 se si toccano/sovrappongono) e punti più vicini: p sul primo, q sul secondo. */
    private record Closest(double dist, double px, double py, double qx, double qy) {
        static final Closest TOUCHING = new Closest(0, 0, 0, 0, 0);
        Closest swap() { return new Closest(dist, qx, qy, px, py); }
        double clearance() { return dist; }
    }

    private ClearanceCalculator() {}

    // ===== API =====

    /** Oggetto scomposto in primitive, con il rettangolo d'ingombro per gli scarti rapidi. */
    private record Obj(ObjectType type, int id, List<Prim> prims, Rectangle2D.Double box) {
        boolean is(ObjectType t, int i) { return type == t && id == i; }
    }

    /** Misure dall'oggetto (tipo + id) verso i vicini diretti, ordinate per isolamento crescente. */
    public static List<Measure> measure(EditorState s, ObjectType type, int id) {
        List<Obj> all = collect(s);
        Obj focus = null;
        for (Obj o : all) if (o.is(type, id)) { focus = o; break; }
        if (focus == null) return List.of();

        List<Measure> out = new ArrayList<>();
        for (Obj o : all) {
            if (o == focus) continue;
            Measure m = closestMeasure(focus, o);
            if (m != null && !isOccluded(m, all, focus, o)) out.add(m);
        }
        out.sort(Comparator.comparingDouble(Measure::clearanceMm));
        return out.size() > MAX_MEASURES ? List.copyOf(out.subList(0, MAX_MEASURES)) : out;
    }

    private static List<Obj> collect(EditorState s) {
        List<Obj> all = new ArrayList<>(s.pads.size() + s.tracks.size() + s.holes.size());
        for (Pad p : s.pads)     addObj(all, ObjectType.PAD,   p.id, primitives(p));
        for (Track t : s.tracks) addObj(all, ObjectType.TRACK, t.id, primitives(t));
        for (Hole h : s.holes)   addObj(all, ObjectType.HOLE,  h.id, primitives(h));
        for (PcbText t : s.texts) addObj(all, ObjectType.TEXT, t.id, primitives(t));
        return all;
    }

    private static void addObj(List<Obj> all, ObjectType type, int id, List<Prim> prims) {
        if (!prims.isEmpty()) all.add(new Obj(type, id, prims, bounds(prims)));
    }

    /** Misura fra i contorni più vicini; null se gli oggetti si toccano o sono oltre il raggio. */
    private static Measure closestMeasure(Obj focus, Obj other) {
        // Scarto rapido: se già i rettangoli d'ingombro distano più del raggio, l'oggetto non è vicino.
        if (boxGap(focus.box, other.box) > NEAR_RADIUS_MM) return null;
        Closest best = null;
        // Una scritta ha centinaia di segmenti: gli ingombri evitano quasi tutti i confronti esatti
        List<Rectangle2D.Double> boxes = new ArrayList<>(other.prims.size());
        for (Prim b : other.prims) boxes.add(bounds(List.of(b)));
        for (Prim a : focus.prims) {
            Rectangle2D.Double box = bounds(List.of(a));
            double limit = best == null ? NEAR_RADIUS_MM : best.dist;
            if (boxGap(box, other.box) > limit) continue;
            for (int i = 0; i < boxes.size(); i++) {
                if (boxGap(box, boxes.get(i)) > limit) continue;
                Closest c = closest(a, other.prims.get(i));
                if (best == null || c.dist < best.dist) { best = c; limit = Math.min(limit, c.dist); }
                if (best.dist <= EPS) return null;   // si toccano: connessi o sovrapposti, nessuna freccia
            }
        }
        if (best == null || best.dist > NEAR_RADIUS_MM) return null;
        return new Measure(other.type, other.id, new Point2D.Double(best.px, best.py),
                new Point2D.Double(best.qx, best.qy), best.clearance());
    }

    /** True se la freccia della misura attraversa un componente diverso dal riferimento e dal bersaglio. */
    private static boolean isOccluded(Measure m, List<Obj> all, Obj focus, Obj target) {
        double x1 = m.from().x, y1 = m.from().y, x2 = m.to().x, y2 = m.to().y;
        Rectangle2D.Double segBox = new Rectangle2D.Double(Math.min(x1, x2), Math.min(y1, y2),
                Math.abs(x2 - x1), Math.abs(y2 - y1));
        for (Obj o : all) {
            if (o == focus || o == target) continue;
            if (o.type == ObjectType.TEXT) continue;     // una scritta non è rame: non nasconde l'isolamento fra gli altri
            if (boxGap(segBox, o.box) > 0) continue;
            for (Prim p : o.prims) if (segmentPenetrates(p, x1, y1, x2, y2)) return true;
        }
        return false;
    }

    private static boolean segmentPenetrates(Prim p, double x1, double y1, double x2, double y2) {
        if (p instanceof Capsule c) {
            double[] cl = segmentClosest(x1, y1, x2, y2, c.ax, c.ay, c.bx, c.by);
            return cl[4] < c.r - OCCLUSION_EPS;
        }
        Box b = (Box) p;
        double w = b.maxX - b.minX - 2 * OCCLUSION_EPS, h = b.maxY - b.minY - 2 * OCCLUSION_EPS;
        if (w <= 0 || h <= 0) return false;
        return new Rectangle2D.Double(b.minX + OCCLUSION_EPS, b.minY + OCCLUSION_EPS, w, h)
                .intersectsLine(x1, y1, x2, y2);
    }

    // ===== Scomposizione in primitive =====

    private static List<Prim> primitives(Pad p) {
        if (p.shape == PadShape.ROUND)   // come hitTestPad: raggio = larghezza / 2
            return List.of(new Capsule(p.xMm, p.yMm, p.xMm, p.yMm, p.widthMm / 2.0));
        return List.of(new Box(p.xMm - p.widthMm / 2.0, p.yMm - p.heightMm / 2.0,
                               p.xMm + p.widthMm / 2.0, p.yMm + p.heightMm / 2.0));
    }

    private static List<Prim> primitives(Track t) {
        List<Point2D.Double> pts = t.buildPolyline();
        double r = t.widthMm / 2.0;
        List<Prim> list = new ArrayList<>(Math.max(1, pts.size() - 1));
        for (int i = 0; i < pts.size() - 1; i++) {
            Point2D.Double a = pts.get(i), b = pts.get(i + 1);
            list.add(new Capsule(a.x, a.y, b.x, b.y, r));
        }
        if (list.isEmpty() && !pts.isEmpty()) list.add(new Capsule(pts.get(0).x, pts.get(0).y, pts.get(0).x, pts.get(0).y, r));
        return list;
    }

    private static List<Prim> primitives(Hole h) {
        return List.of(new Capsule(h.xMm, h.yMm, h.xMm, h.yMm, h.radiusMm));
    }

    private static List<Prim> primitives(PcbText t) {
        List<Prim> list = new ArrayList<>();
        double[] c = new double[6];
        for (Path2D.Double letter : TextOutlines.letters(t)) {
            double sx = 0, sy = 0, x = 0, y = 0;
            for (PathIterator it = letter.getPathIterator(null, 0.01); !it.isDone(); it.next()) {
                int type = it.currentSegment(c);
                if (type == PathIterator.SEG_MOVETO) { sx = x = c[0]; sy = y = c[1]; continue; }
                double nx = type == PathIterator.SEG_CLOSE ? sx : c[0], ny = type == PathIterator.SEG_CLOSE ? sy : c[1];
                if (nx != x || ny != y) list.add(new Capsule(x, y, nx, ny, 0));
                x = nx; y = ny;
            }
        }
        return list;
    }

    private static Rectangle2D.Double bounds(List<Prim> prims) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Prim p : prims) {
            if (p instanceof Capsule c) {
                minX = Math.min(minX, Math.min(c.ax, c.bx) - c.r); maxX = Math.max(maxX, Math.max(c.ax, c.bx) + c.r);
                minY = Math.min(minY, Math.min(c.ay, c.by) - c.r); maxY = Math.max(maxY, Math.max(c.ay, c.by) + c.r);
            } else if (p instanceof Box b) {
                minX = Math.min(minX, b.minX); maxX = Math.max(maxX, b.maxX);
                minY = Math.min(minY, b.minY); maxY = Math.max(maxY, b.maxY);
            }
        }
        return new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    private static double boxGap(Rectangle2D.Double a, Rectangle2D.Double b) {
        double dx = Math.max(0, Math.max(b.x - (a.x + a.width),  a.x - (b.x + b.width)));
        double dy = Math.max(0, Math.max(b.y - (a.y + a.height), a.y - (b.y + b.height)));
        return Math.hypot(dx, dy);
    }

    // ===== Distanze fra primitive =====

    private static Closest closest(Prim a, Prim b) {
        if (a instanceof Capsule ca && b instanceof Capsule cb) return capsuleCapsule(ca, cb);
        if (a instanceof Box ba     && b instanceof Capsule cb) return boxCapsule(ba, cb);
        if (a instanceof Capsule ca && b instanceof Box bb)     return boxCapsule(bb, ca).swap();
        return boxBox((Box) a, (Box) b);
    }

    private static Closest capsuleCapsule(Capsule a, Capsule b) {
        double[] c = segmentClosest(a.ax, a.ay, a.bx, a.by, b.ax, b.ay, b.bx, b.by);
        double d = c[4], clearance = d - a.r - b.r;
        if (clearance <= EPS || d <= EPS) return Closest.TOUCHING;
        double ux = (c[2] - c[0]) / d, uy = (c[3] - c[1]) / d;
        return new Closest(clearance, c[0] + ux * a.r, c[1] + uy * a.r, c[2] - ux * b.r, c[3] - uy * b.r);
    }

    /** p sul contorno del rettangolo, q sul contorno della capsula. */
    private static Closest boxCapsule(Box box, Capsule cap) {
        Rectangle2D.Double rect = new Rectangle2D.Double(box.minX, box.minY, box.maxX - box.minX, box.maxY - box.minY);
        if (rect.intersectsLine(cap.ax, cap.ay, cap.bx, cap.by)) return Closest.TOUCHING;
        double[][] edges = {
                {box.minX, box.minY, box.maxX, box.minY}, {box.maxX, box.minY, box.maxX, box.maxY},
                {box.maxX, box.maxY, box.minX, box.maxY}, {box.minX, box.maxY, box.minX, box.minY}};
        double[] best = null;
        for (double[] e : edges) {
            double[] c = segmentClosest(e[0], e[1], e[2], e[3], cap.ax, cap.ay, cap.bx, cap.by);
            if (best == null || c[4] < best[4]) best = c;
        }
        double d = best[4], clearance = d - cap.r;
        if (clearance <= EPS || d <= EPS) return Closest.TOUCHING;
        double ux = (best[2] - best[0]) / d, uy = (best[3] - best[1]) / d;
        return new Closest(clearance, best[0], best[1], best[2] - ux * cap.r, best[3] - uy * cap.r);
    }

    /** Fra due rettangoli: freccia orizzontale/verticale al centro della sovrapposizione se si "guardano", altrimenti fra gli spigoli. */
    private static Closest boxBox(Box a, Box b) {
        double ox1 = Math.max(a.minX, b.minX), ox2 = Math.min(a.maxX, b.maxX);
        double oy1 = Math.max(a.minY, b.minY), oy2 = Math.min(a.maxY, b.maxY);
        double px, qx, py, qy;
        if (ox1 <= ox2)            { px = qx = (ox1 + ox2) / 2.0; }
        else if (a.maxX < b.minX)  { px = a.maxX; qx = b.minX; }
        else                       { px = a.minX; qx = b.maxX; }
        if (oy1 <= oy2)            { py = qy = (oy1 + oy2) / 2.0; }
        else if (a.maxY < b.minY)  { py = a.maxY; qy = b.minY; }
        else                       { py = a.minY; qy = b.maxY; }
        double d = Math.hypot(qx - px, qy - py);
        return d <= EPS ? Closest.TOUCHING : new Closest(d, px, py, qx, qy);
    }

    /**
     * Punti più vicini fra i segmenti P1Q1 e P2Q2 (Ericson, "Real-Time Collision Detection", §5.1.9).
     * Restituisce {c1x, c1y, c2x, c2y, distanza}; gestisce segmenti degeneri (punti).
     */
    static double[] segmentClosest(double p1x, double p1y, double q1x, double q1y,
                                   double p2x, double p2y, double q2x, double q2y) {
        double d1x = q1x - p1x, d1y = q1y - p1y, d2x = q2x - p2x, d2y = q2y - p2y;
        double rx = p1x - p2x, ry = p1y - p2y;
        double a = d1x * d1x + d1y * d1y, e = d2x * d2x + d2y * d2y, f = d2x * rx + d2y * ry;
        double s, t;
        if (a <= EPS2 && e <= EPS2) { s = 0; t = 0; }
        else if (a <= EPS2)         { s = 0; t = clamp01(f / e); }
        else {
            double c = d1x * rx + d1y * ry;
            if (e <= EPS2) { t = 0; s = clamp01(-c / a); }
            else {
                double b = d1x * d2x + d1y * d2y, denom = a * e - b * b;
                s = denom > EPS2 ? clamp01((b * f - c * e) / denom) : 0;
                t = (b * s + f) / e;
                if (t < 0)      { t = 0; s = clamp01(-c / a); }
                else if (t > 1) { t = 1; s = clamp01((b - c) / a); }
            }
        }
        double c1x = p1x + d1x * s, c1y = p1y + d1y * s, c2x = p2x + d2x * t, c2y = p2y + d2y * t;
        return new double[]{c1x, c1y, c2x, c2y, Math.hypot(c2x - c1x, c2y - c1y)};
    }

    private static double clamp01(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
}
