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
import it.maxdev.pcbminieditor.util.LabelFont;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import javax.swing.*;
import java.awt.Font;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.*;

public class EditorController {

    public static final double BASE_PIXELS_PER_MM       = 8.0;
    /** Distanza bordo-bordo minima fra una piazzola e il suo clone (evita il corto fra i rami). */
    static final double        CLONE_GAP_MM              = 0.50;
    /** Numero massimo di posizioni provate verso destra per collocare un clone. */
    private static final int   CLONE_MAX_ATTEMPTS        = 50;
    static final double        ANCHOR_HIT_TOLERANCE_MM   = 1.00;
    /** Tolleranza (in pixel schermo, indipendente dallo zoom) per agganciare un lato dell'Area PCB. */
    static final double        BOARD_EDGE_HIT_TOLERANCE_PX = 5.0;
    /** Dimensione minima di larghezza/altezza dell'Area PCB durante il ridimensionamento. */
    static final double        BOARD_MIN_SIZE_MM         = 0.50;
    private static final int   MAX_UNDO_STEPS            = 50;

    public  final EditorState      state;
    private final EditorUiCallbacks ui;
    private final JCheckBox        chkSnap;
    private final JTextField       edtGridMm;
    private boolean restoringUndo = false;

    public EditorController(EditorState state, EditorUiCallbacks ui,
                            JCheckBox chkSnap, JTextField edtGridMm) {
        this.state    = state;
        this.ui       = ui;
        this.chkSnap  = chkSnap;
        this.edtGridMm = edtGridMm;
    }

    // ===== Coordinate utils =====

    public JCheckBox chkSnap() { return chkSnap; }

    public double mmToPx(double valueMm) { return valueMm * getPixelsPerMm(); }

    public double pxToMm(double valuePx) {
        double ppm = getPixelsPerMm();
        return ppm <= 0.0 ? 0.0 : valuePx / ppm;
    }

    public double getPixelsPerMm() { return BASE_PIXELS_PER_MM * state.zoomFactor; }

    public double getGridStepMm() {
        double v = NumberUtils.parseInvariantFloatDef(edtGridMm.getText(), 1.27);
        return v <= 0.0 ? 1.27 : v;
    }

    public double snapValueMm(double v) {
        double step = getGridStepMm();
        return step <= 0.0 ? v : Math.round(v / step) * step;
    }

    public Point2D.Double snapPointMm(double x, double y) {
        return new Point2D.Double(snapValueMm(x), snapValueMm(y));
    }

    public Point2D.Double screenToWorldMm(int x, int y, boolean applySnap) {
        Point2D.Double pt = new Point2D.Double(
                pxToMm(x - state.viewOffsetXPx),
                pxToMm(y - state.viewOffsetYPx));
        if (applySnap && chkSnap.isSelected()) return snapPointMm(pt.x, pt.y);
        return pt;
    }

    public Rectangle2D.Double normalizedSelectionRectangle() {
        double x = Math.min(state.rectangleSelectionStartMm.x, state.rectangleSelectionCurrentMm.x);
        double y = Math.min(state.rectangleSelectionStartMm.y, state.rectangleSelectionCurrentMm.y);
        double w = Math.abs(state.rectangleSelectionCurrentMm.x - state.rectangleSelectionStartMm.x);
        double h = Math.abs(state.rectangleSelectionCurrentMm.y - state.rectangleSelectionStartMm.y);
        return new Rectangle2D.Double(x, y, w, h);
    }

    // ===== Geometry =====

    public Rectangle2D.Double padBounds(Pad p) {
        return new Rectangle2D.Double(
                p.xMm - p.widthMm / 2.0, p.yMm - p.heightMm / 2.0, p.widthMm, p.heightMm);
    }

    public boolean trackIntersectsRectangle(Track t, Rectangle2D.Double rect) {
        List<Point2D.Double> pts = t.buildPolyline();
        for (int i = 0; i < pts.size() - 1; i++) {
            Point2D.Double a = pts.get(i), b = pts.get(i + 1);
            if (rect.contains(a) || rect.contains(b) || rect.intersectsLine(a.x, a.y, b.x, b.y)) return true;
        }
        return false;
    }

    public Point2D.Double closestPointOnTrack(Track t, double xMm, double yMm, int[] segmentIndex) {
        List<Point2D.Double> pts = t.buildPolyline();
        double bestDist2 = 1e100;
        Point2D.Double best = new Point2D.Double(xMm, yMm);
        int bestSeg = -1;
        for (int i = 0; i < pts.size() - 1; i++) {
            Point2D.Double a = pts.get(i), b = pts.get(i + 1);
            double vx = b.x - a.x, vy = b.y - a.y;
            double wx = xMm - a.x, wy = yMm - a.y;
            double len2 = vx * vx + vy * vy;
            double tt = len2 > 1e-12 ? Math.max(0.0, Math.min(1.0, (wx * vx + wy * vy) / len2)) : 0.0;
            double px = a.x + tt * vx, py = a.y + tt * vy;
            double dx = xMm - px, dy = yMm - py, d2 = dx * dx + dy * dy;
            if (d2 < bestDist2) { bestDist2 = d2; best = new Point2D.Double(px, py); bestSeg = i; }
        }
        if (segmentIndex != null && segmentIndex.length > 0) segmentIndex[0] = bestSeg;
        return best;
    }

    public double[] getDrawingBounds() {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Pad p : state.pads) {
            minX = Math.min(minX, p.xMm - p.widthMm / 2.0); minY = Math.min(minY, p.yMm - p.heightMm / 2.0);
            maxX = Math.max(maxX, p.xMm + p.widthMm / 2.0); maxY = Math.max(maxY, p.yMm + p.heightMm / 2.0);
        }
        for (Track t : state.tracks) {
            for (Point2D.Double pt : t.buildPolyline()) {
                minX = Math.min(minX, pt.x); minY = Math.min(minY, pt.y);
                maxX = Math.max(maxX, pt.x); maxY = Math.max(maxY, pt.y);
            }
        }
        if (state.boardArea.defined) {
            minX = Math.min(minX, state.boardArea.xMm); minY = Math.min(minY, state.boardArea.yMm);
            maxX = Math.max(maxX, state.boardArea.xMm + state.boardArea.widthMm);
            maxY = Math.max(maxY, state.boardArea.yMm + state.boardArea.heightMm);
        }
        for (Hole h : state.holes) {
            minX = Math.min(minX, h.xMm - h.radiusMm); minY = Math.min(minY, h.yMm - h.radiusMm);
            maxX = Math.max(maxX, h.xMm + h.radiusMm); maxY = Math.max(maxY, h.yMm + h.radiusMm);
        }
        for (PcbText t : state.texts) {
            Rectangle2D b = TextOutlines.bounds(t);
            minX = Math.min(minX, b.getMinX()); minY = Math.min(minY, b.getMinY());
            maxX = Math.max(maxX, b.getMaxX()); maxY = Math.max(maxY, b.getMaxY());
        }
        return new double[]{minX, minY, maxX, maxY};
    }

    public double[] getSelectionBounds() {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Pad p : state.pads) {
            if (!p.selected) continue;
            minX = Math.min(minX, p.xMm - p.widthMm / 2.0); minY = Math.min(minY, p.yMm - p.heightMm / 2.0);
            maxX = Math.max(maxX, p.xMm + p.widthMm / 2.0); maxY = Math.max(maxY, p.yMm + p.heightMm / 2.0);
        }
        for (Track t : state.tracks) {
            if (!t.selected) continue;
            for (Point2D.Double pt : t.buildPolyline()) {
                minX = Math.min(minX, pt.x); minY = Math.min(minY, pt.y);
                maxX = Math.max(maxX, pt.x); maxY = Math.max(maxY, pt.y);
            }
        }
        for (Hole h : state.holes) {
            if (!h.selected) continue;
            minX = Math.min(minX, h.xMm - h.radiusMm); minY = Math.min(minY, h.yMm - h.radiusMm);
            maxX = Math.max(maxX, h.xMm + h.radiusMm); maxY = Math.max(maxY, h.yMm + h.radiusMm);
        }
        for (PcbText t : state.texts) {
            if (!t.selected) continue;
            Rectangle2D b = TextOutlines.bounds(t);
            minX = Math.min(minX, b.getMinX()); minY = Math.min(minY, b.getMinY());
            maxX = Math.max(maxX, b.getMaxX()); maxY = Math.max(maxY, b.getMaxY());
        }
        return new double[]{minX, minY, maxX, maxY};
    }

    // ===== Hit testing =====

    private boolean wouldOverlapExistingPad(double xMm, double yMm, double wMm, double hMm) {
        double nL = xMm - wMm / 2.0, nR = xMm + wMm / 2.0;
        double nT = yMm - hMm / 2.0, nB = yMm + hMm / 2.0;
        for (Pad p : state.pads) {
            double oL = p.xMm - p.widthMm / 2.0, oR = p.xMm + p.widthMm / 2.0;
            double oT = p.yMm - p.heightMm / 2.0, oB = p.yMm + p.heightMm / 2.0;
            if (nL < oR && nR > oL && nT < oB && nB > oT) return true;
        }
        return false;
    }

    public int hitTestPad(double xMm, double yMm) {
        for (int i = state.pads.size() - 1; i >= 0; i--) {
            Pad p = state.pads.get(i);
            double dx = xMm - p.xMm, dy = yMm - p.yMm;
            if (p.shape == PadShape.ROUND) {
                double r = p.widthMm / 2.0;
                if (dx * dx + dy * dy <= r * r) return i;
            } else {
                if (xMm >= p.xMm - p.widthMm / 2.0 && xMm <= p.xMm + p.widthMm / 2.0
                 && yMm >= p.yMm - p.heightMm / 2.0 && yMm <= p.yMm + p.heightMm / 2.0) return i;
            }
        }
        return -1;
    }

    private double distancePointToSegmentMm(double px, double py, Track t) {
        List<Point2D.Double> pts = t.buildPolyline();
        double best = 1e100;
        for (int i = 0; i < pts.size() - 1; i++) {
            Point2D.Double a = pts.get(i), b = pts.get(i + 1);
            double vx = b.x - a.x, vy = b.y - a.y;
            double wx = px - a.x, wy = py - a.y;
            double len2 = vx * vx + vy * vy;
            double dist;
            if (len2 <= 1e-7) {
                dist = Math.sqrt(wx * wx + wy * wy);
            } else {
                double tt = Math.max(0.0, Math.min(1.0, (wx * vx + wy * vy) / len2));
                double dx = px - (a.x + tt * vx), dy = py - (a.y + tt * vy);
                dist = Math.sqrt(dx * dx + dy * dy);
            }
            best = Math.min(best, dist);
        }
        return best;
    }

    public int hitTestTrack(double xMm, double yMm) {
        for (int i = state.tracks.size() - 1; i >= 0; i--) {
            Track t = state.tracks.get(i);
            double tol = Math.max(0.6, t.widthMm / 2.0 + 0.4);
            if (distancePointToSegmentMm(xMm, yMm, t) <= tol) return i;
        }
        return -1;
    }

    public int hitTestTrackBendPoint(double xMm, double yMm, int[] trackIndexOut) {
        trackIndexOut[0] = -1;
        double tol = Math.max(0.8, 6.0 / getPixelsPerMm());
        for (int ti = state.tracks.size() - 1; ti >= 0; ti--) {
            Track t = state.tracks.get(ti);
            for (int bi = 0; bi < t.bendPoints.size(); bi++) {
                Point2D.Double bp = t.bendPoints.get(bi);
                double dx = xMm - bp.x, dy = yMm - bp.y;
                if (dx * dx + dy * dy <= tol * tol) { trackIndexOut[0] = ti; return bi; }
            }
        }
        return -1;
    }

    private boolean pointInLabelBox(double xMm, double yMm, double lx, double ly, boolean flipX, boolean flipY, String text) {
        Rectangle2D b = LabelFont.boundsMm(text, BASE_PIXELS_PER_MM);
        double margin = 0.2;
        double dx = flipX ? lx - xMm : xMm - lx;                              // dal punto di aggancio lungo il testo
        double dy = flipY ? yMm - ly - LabelFont.capHeightMm(BASE_PIXELS_PER_MM) : yMm - ly;   // dalla riga di base, verso il basso
        return dx >= -margin && dx <= b.getWidth() + margin && dy >= b.getMinY() - margin && dy <= b.getMaxY() + margin;
    }

    public HitInfo hitTestLabel(double xMm, double yMm) {
        for (int i = state.pads.size() - 1; i >= 0; i--) {
            Pad p = state.pads.get(i);
            if (!p.showName || p.userName.equals(p.appName)) continue;
            if (pointInLabelBox(xMm, yMm, p.labelXMm(), p.labelYMm(), p.labelFlipX, p.labelFlipY, p.userName)) return new HitInfo(ObjectType.PAD, i);
        }
        for (int i = state.tracks.size() - 1; i >= 0; i--) {
            Track t = state.tracks.get(i);
            if (!t.showName || t.userName.equals(t.appName)) continue;
            if (pointInLabelBox(xMm, yMm, t.labelXMm(), t.labelYMm(), t.labelFlipX, t.labelFlipY, t.userName)) return new HitInfo(ObjectType.TRACK, i);
        }
        return new HitInfo();
    }

    public int hitTestHole(double xMm, double yMm) {
        for (int i = state.holes.size() - 1; i >= 0; i--) {
            Hole h = state.holes.get(i);
            double dx = xMm - h.xMm, dy = yMm - h.yMm;
            if (dx * dx + dy * dy <= h.radiusMm * h.radiusMm) return i;
        }
        return -1;
    }

    /** Una scritta si prende in qualunque punto del suo ingombro, non solo sui tratti. */
    public int hitTestText(double xMm, double yMm) {
        for (int i = state.texts.size() - 1; i >= 0; i--)
            if (TextOutlines.bounds(state.texts.get(i)).contains(xMm, yMm)) return i;
        return -1;
    }

    public HitInfo hitTestObject(double xMm, double yMm) {
        int padIdx = hitTestPad(xMm, yMm);
        if (padIdx >= 0) return new HitInfo(ObjectType.PAD, padIdx);
        int trackIdx = hitTestTrack(xMm, yMm);
        if (trackIdx >= 0) return new HitInfo(ObjectType.TRACK, trackIdx);
        int holeIdx = hitTestHole(xMm, yMm);
        if (holeIdx >= 0) return new HitInfo(ObjectType.HOLE, holeIdx);
        int textIdx = hitTestText(xMm, yMm);
        if (textIdx >= 0) return new HitInfo(ObjectType.TEXT, textIdx);
        return new HitInfo();
    }

    // ===== Lookup =====

    public Pad   getPad(int i)   { return i < 0 || i >= state.pads.size()   ? null : state.pads.get(i); }
    public Track getTrack(int i) { return i < 0 || i >= state.tracks.size() ? null : state.tracks.get(i); }

    public Pad findPadById(int id) {
        for (Pad p : state.pads) if (p.id == id) return p; return null;
    }
    public int indexOfPadById(int id) {
        for (int i = 0; i < state.pads.size(); i++) if (state.pads.get(i).id == id) return i; return -1;
    }
    public Track findTrackById(int id) {
        for (Track t : state.tracks) if (t.id == id) return t; return null;
    }
    public int indexOfTrackById(int id) {
        for (int i = 0; i < state.tracks.size(); i++) if (state.tracks.get(i).id == id) return i; return -1;
    }
    public Hole findHoleById(int id) {
        for (Hole h : state.holes) if (h.id == id) return h; return null;
    }
    public int indexOfHoleById(int id) {
        for (int i = 0; i < state.holes.size(); i++) if (state.holes.get(i).id == id) return i; return -1;
    }

    public PcbText findTextById(int id) {
        for (PcbText t : state.texts) if (t.id == id) return t; return null;
    }

    // ===== Selection =====

    public void clearSelection() {
        for (Pad p : state.pads)   p.selected = false;
        for (Track t : state.tracks) t.selected = false;
        for (Hole h : state.holes) h.selected = false;
        for (PcbText t : state.texts) t.selected = false;
        state.connectedStartPadId = -1;
        state.flashingPadId       = -1;
        ui.stopPadFlashTimer();
    }

    public int selectedPadsCount()   { int c = 0; for (Pad p   : state.pads)   if (p.selected)   c++; return c; }
    public int selectedTracksCount() { int c = 0; for (Track t : state.tracks) if (t.selected)   c++; return c; }
    public int selectedHolesCount()  { int c = 0; for (Hole h  : state.holes)  if (h.selected)   c++; return c; }
    public int selectedTextsCount()  { int c = 0; for (PcbText t : state.texts) if (t.selected) c++; return c; }
    public int selectedObjectsCount() { return selectedPadsCount() + selectedTracksCount() + selectedHolesCount() + selectedTextsCount(); }

    public boolean getSelectedPadCenters(Point2D.Double[] out) {
        boolean foundA = false;
        for (Pad p : state.pads) {
            if (!p.selected) continue;
            if (!foundA) { out[0] = new Point2D.Double(p.xMm, p.yMm); foundA = true; }
            else         { out[1] = new Point2D.Double(p.xMm, p.yMm); return true; }
        }
        return false;
    }

    public void selectSingleObject(HitInfo hit) {
        clearSelection();
        if (!hit.isValid()) return;
        if (hit.type == ObjectType.PAD   && hit.index < state.pads.size())   state.pads.get(hit.index).selected   = true;
        if (hit.type == ObjectType.TRACK && hit.index < state.tracks.size()) {
            state.tracks.get(hit.index).selected = true;
            triggerTrackSelectionHighlight(state.tracks.get(hit.index));
        }
        if (hit.type == ObjectType.HOLE  && hit.index < state.holes.size())  state.holes.get(hit.index).selected  = true;
        if (hit.type == ObjectType.TEXT  && hit.index < state.texts.size())  state.texts.get(hit.index).selected  = true;
    }

    private void triggerTrackSelectionHighlight(Track t) {
        int spIdx = hitTestPad(t.x1Mm, t.y1Mm);
        if (spIdx >= 0) state.connectedStartPadId = state.pads.get(spIdx).id;
        else if (t.startAnchor.type == AnchorType.PAD_CENTER) state.connectedStartPadId = t.startAnchor.targetId;

        int epIdx = hitTestPad(t.x2Mm, t.y2Mm);
        int epId = (epIdx >= 0) ? state.pads.get(epIdx).id
                 : (t.endAnchor.type == AnchorType.PAD_CENTER ? t.endAnchor.targetId : -1);
        if (epId >= 0) {
            state.flashingPadId = epId;
            ui.startPadFlashTimer(1000, () -> {
                state.flashingPadId = -1;
                ui.repaintCanvas();
            });
        }
    }

    public void toggleObjectSelection(HitInfo hit) {
        if (!hit.isValid()) return;
        if (hit.type == ObjectType.PAD   && hit.index < state.pads.size())   state.pads.get(hit.index).selected   = !state.pads.get(hit.index).selected;
        if (hit.type == ObjectType.TRACK && hit.index < state.tracks.size()) state.tracks.get(hit.index).selected = !state.tracks.get(hit.index).selected;
        if (hit.type == ObjectType.HOLE  && hit.index < state.holes.size())  state.holes.get(hit.index).selected  = !state.holes.get(hit.index).selected;
        if (hit.type == ObjectType.TEXT  && hit.index < state.texts.size())  state.texts.get(hit.index).selected  = !state.texts.get(hit.index).selected;
    }

    public boolean getSingleSelectedObject(HitInfo[] hitOut) {
        HitInfo hit = new HitInfo(); int found = 0;
        for (int i = 0; i < state.pads.size();   i++) if (state.pads.get(i).selected)   { hit = new HitInfo(ObjectType.PAD, i);   found++; }
        for (int i = 0; i < state.tracks.size(); i++) if (state.tracks.get(i).selected) { hit = new HitInfo(ObjectType.TRACK, i); found++; }
        for (int i = 0; i < state.holes.size();  i++) if (state.holes.get(i).selected)  { hit = new HitInfo(ObjectType.HOLE, i);  found++; }
        for (int i = 0; i < state.texts.size();  i++) if (state.texts.get(i).selected)  { hit = new HitInfo(ObjectType.TEXT, i);  found++; }
        hitOut[0] = hit;
        return found == 1;
    }

    public ObjectType getHomogeneousSelectionType() {
        int p = selectedPadsCount(), t = selectedTracksCount(), h = selectedHolesCount();
        int x = selectedTextsCount();
        if (p > 0 && t == 0 && h == 0 && x == 0) return ObjectType.PAD;
        if (t > 0 && p == 0 && h == 0 && x == 0) return ObjectType.TRACK;
        if (h > 0 && p == 0 && t == 0 && x == 0) return ObjectType.HOLE;
        if (x > 0 && p == 0 && t == 0 && h == 0) return ObjectType.TEXT;
        return ObjectType.NONE;
    }

    public boolean selectedPadsHaveSameShape(PadShape[] shapeOut) {
        PadShape shape = null; int count = 0;
        for (Pad p : state.pads) {
            if (!p.selected) continue;
            if (shape == null) shape = p.shape;
            else if (shape != p.shape) return false;
            count++;
        }
        if (count == 0) return false;
        shapeOut[0] = shape;
        return true;
    }

    public Object allSelectedShowName() {
        Boolean value = null;
        for (Pad p   : state.pads)   { if (!p.selected) continue; if (value == null) value = p.showName; else if (value != p.showName) return Messages.get("prop.val.mixed"); }
        for (Track t : state.tracks) { if (!t.selected) continue; if (value == null) value = t.showName; else if (value != t.showName) return Messages.get("prop.val.mixed"); }
        return value == null ? Boolean.FALSE : value;
    }

    public void selectObjectsInRectangle(Rectangle2D.Double rect, boolean additive) {
        if (!additive) clearSelection();
        if (rect.width < 0.001 || rect.height < 0.001) return;
        for (Pad p   : state.pads)   if (rect.intersects(padBounds(p)) || rect.contains(p.xMm, p.yMm)) p.selected = true;
        for (Track t : state.tracks) if (trackIntersectsRectangle(t, rect)) t.selected = true;
        for (Hole h  : state.holes)  if (rect.contains(h.xMm, h.yMm)) h.selected = true;
        for (PcbText t : state.texts) if (rect.intersects(TextOutlines.bounds(t))) t.selected = true;
    }

    // ===== Anchors =====

    public AnchorRef findBestAnchor(double xMm, double yMm) { return findBestAnchor(xMm, yMm, 0); }

    public AnchorRef findBestAnchor(double xMm, double yMm, int excludeTrackId) {
        AnchorRef best = new AnchorRef();
        double bestDist = ANCHOR_HIT_TOLERANCE_MM;
        for (Pad p : state.pads) {
            double d = Point2D.distance(xMm, yMm, p.xMm, p.yMm);
            if (d <= bestDist) { best.type = AnchorType.PAD_CENTER; best.targetId = p.id; bestDist = d; }
        }
        for (Track t : state.tracks) {
            if (t.id == excludeTrackId) continue;
            double d1 = Point2D.distance(xMm, yMm, t.x1Mm, t.y1Mm);
            if (d1 <= bestDist) { best.type = AnchorType.TRACK_START; best.targetId = t.id; bestDist = d1; }
            double d2 = Point2D.distance(xMm, yMm, t.x2Mm, t.y2Mm);
            if (d2 <= bestDist) { best.type = AnchorType.TRACK_END; best.targetId = t.id; bestDist = d2; }
        }
        return best;
    }

    public boolean resolveAnchorPoint(AnchorRef a, Point2D.Double[] pt) {
        if (a == null) return false;
        if (a.type == AnchorType.PAD_CENTER)  { Pad p = findPadById(a.targetId);     if (p == null) return false; pt[0] = new Point2D.Double(p.xMm, p.yMm); return true; }
        if (a.type == AnchorType.TRACK_START) { Track t = findTrackById(a.targetId); if (t == null) return false; pt[0] = new Point2D.Double(t.x1Mm, t.y1Mm); return true; }
        if (a.type == AnchorType.TRACK_END)   { Track t = findTrackById(a.targetId); if (t == null) return false; pt[0] = new Point2D.Double(t.x2Mm, t.y2Mm); return true; }
        return false;
    }

    public void resolveAllTrackAnchors() {
        for (int pass = 0; pass < 8; pass++) {
            boolean changed = false;
            for (Track t : state.tracks) {
                Point2D.Double[] pt = new Point2D.Double[1];
                if (resolveAnchorPoint(t.startAnchor, pt) && (Math.abs(t.x1Mm - pt[0].x) > 1e-4 || Math.abs(t.y1Mm - pt[0].y) > 1e-4)) { t.x1Mm = pt[0].x; t.y1Mm = pt[0].y; changed = true; }
                if (resolveAnchorPoint(t.endAnchor,   pt) && (Math.abs(t.x2Mm - pt[0].x) > 1e-4 || Math.abs(t.y2Mm - pt[0].y) > 1e-4)) { t.x2Mm = pt[0].x; t.y2Mm = pt[0].y; changed = true; }
            }
            if (!changed) break;
        }
    }

    // ===== Object operations =====

    public Pad addPadAt(double xMm, double yMm, PadShape shape) {
        ComponentDefaults d = state.defaults;
        return addPadAt(xMm, yMm, shape, d.padWidth(shape), d.padHeight(shape), d.padDrill(shape));
    }

    /** Variante programmabile: dimensioni esplicite. Restituisce null se la piazzola si sovrappone. */
    public Pad addPadAt(double xMm, double yMm, PadShape shape, double wMm, double hMm, double drillMm) {
        if (wouldOverlapExistingPad(xMm, yMm, wMm, hMm)) return null;
        pushUndoSnapshot();
        Pad p = new Pad();
        p.id = state.nextPadId++;
        p.appName = (shape == PadShape.ROUND ? "PAD_ROUND_" : "PAD_RECT_") + p.id;
        p.userName = p.appName;
        p.xMm = xMm; p.yMm = yMm;
        p.drillMm = drillMm;
        p.shape = shape;
        p.selected = false;
        ComponentDefaults.Label label = state.defaults.padLabel(shape);
        p.showName = label.show; p.labelOffsetXMm = label.offsetXMm; p.labelOffsetYMm = label.offsetYMm;
        p.widthMm = wMm; p.heightMm = hMm;
        state.pads.add(p);
        return p;
    }

    public Track addTrackTo(double xMm, double yMm, AnchorRef endAnchor) {
        return createTrack(state.trackStartMm.x, state.trackStartMm.y, xMm, yMm,
                state.pendingTrackStartAnchor, endAnchor, state.defaults.trackWidthMm);
    }

    /** Crea una traccia fra due punti arbitrari; gli anchor possono essere null. */
    public Track createTrack(double x1Mm, double y1Mm, double x2Mm, double y2Mm,
                             AnchorRef startAnchor, AnchorRef endAnchor, double widthMm) {
        pushUndoSnapshot();
        Track t = new Track();
        t.id = state.nextTrackId++;
        t.appName = "TRACK_" + t.id;
        t.userName = t.appName;
        t.x1Mm = x1Mm; t.y1Mm = y1Mm;
        t.x2Mm = x2Mm; t.y2Mm = y2Mm;
        t.widthMm = widthMm > 0 ? widthMm : state.defaults.trackWidthMm;
        t.selected = false;
        ComponentDefaults.Label label = state.defaults.trackLabel;
        t.showName = label.show; t.labelOffsetXMm = label.offsetXMm; t.labelOffsetYMm = label.offsetYMm;
        t.startAnchor = copyAnchor(startAnchor == null ? new AnchorRef() : startAnchor);
        t.endAnchor   = copyAnchor(endAnchor   == null ? new AnchorRef() : endAnchor);
        state.tracks.add(t);
        resolveAllTrackAnchors();
        return t;
    }

    /** Imposta l'Area PCB in modo programmatico (equivale al disegno col mouse). */
    public void setBoardArea(double xMm, double yMm, double widthMm, double heightMm) {
        pushUndoSnapshot();
        state.boardArea.xMm = Math.min(xMm, xMm + widthMm);
        state.boardArea.yMm = Math.min(yMm, yMm + heightMm);
        state.boardArea.widthMm  = Math.abs(widthMm);
        state.boardArea.heightMm = Math.abs(heightMm);
        state.boardArea.defined  = state.boardArea.widthMm > 0.001 && state.boardArea.heightMm > 0.001;
        if (!state.boardArea.defined) state.negative = false;
        ui.onEditorStateChanged();
    }

    // ===== Ridimensionamento Area PCB =====

    /**
     * Restituisce i lati dell'Area PCB vicini al punto schermo indicato (bitmask {@link BoardEdge}).
     * Due lati adiacenti insieme indicano un angolo. Per ogni asse viene scelto il lato più vicino,
     * così un'area molto piccola (o uno zoom basso) non aggancia lati opposti contemporaneamente.
     */
    public int hitTestBoardEdges(int screenX, int screenY) {
        if (!state.boardArea.defined) return BoardEdge.NONE;
        BoardArea b = state.boardArea;
        double tol = pxToMm(BOARD_EDGE_HIT_TOLERANCE_PX);
        Point2D.Double p = screenToWorldMm(screenX, screenY, false);
        double left = b.xMm, right = b.xMm + b.widthMm, top = b.yMm, bottom = b.yMm + b.heightMm;

        boolean withinX = p.x >= left - tol && p.x <= right  + tol;
        boolean withinY = p.y >= top  - tol && p.y <= bottom + tol;
        int mask = BoardEdge.NONE;
        if (withinY) {
            double dl = Math.abs(p.x - left), dr = Math.abs(p.x - right);
            if (dl <= tol && dl <= dr) mask |= BoardEdge.LEFT;
            else if (dr <= tol)        mask |= BoardEdge.RIGHT;
        }
        if (withinX) {
            double dt = Math.abs(p.y - top), db = Math.abs(p.y - bottom);
            if (dt <= tol && dt <= db) mask |= BoardEdge.TOP;
            else if (db <= tol)        mask |= BoardEdge.BOTTOM;
        }
        return mask;
    }

    /** Avvia il trascinamento dei lati indicati; pressMm è il punto (senza snap) in cui è stato premuto il mouse. */
    public void beginBoardResize(int edges, Point2D.Double pressMm) {
        BoardArea b = state.boardArea;
        state.resizingBoardEdges = edges;
        state.boardResizeOrigin  = copyBoardArea(b);
        double gx = BoardEdge.has(edges, BoardEdge.LEFT)  ? b.xMm
                  : BoardEdge.has(edges, BoardEdge.RIGHT) ? b.xMm + b.widthMm  : pressMm.x;
        double gy = BoardEdge.has(edges, BoardEdge.TOP)    ? b.yMm
                  : BoardEdge.has(edges, BoardEdge.BOTTOM) ? b.yMm + b.heightMm : pressMm.y;
        state.boardResizeGrabOffsetMm = new Point2D.Double(gx - pressMm.x, gy - pressMm.y);
        state.dragUndoSaved = false;
    }

    /**
     * Aggiorna l'Area PCB durante il trascinamento. Si muovono solo i lati agganciati; quelli opposti
     * restano fermi. Il lato non può superare quello opposto (dimensione minima BOARD_MIN_SIZE_MM).
     * Lo snapshot di undo viene salvato solo al primo spostamento effettivo (un semplice clic non sporca la storia).
     */
    public void updateBoardResize(Point2D.Double cursorMm) {
        int edges = state.resizingBoardEdges;
        if (edges == BoardEdge.NONE) return;
        BoardArea o = state.boardResizeOrigin;
        double left = o.xMm, right = o.xMm + o.widthMm, top = o.yMm, bottom = o.yMm + o.heightMm;

        double x = cursorMm.x + state.boardResizeGrabOffsetMm.x;
        double y = cursorMm.y + state.boardResizeGrabOffsetMm.y;
        // Con lo snap attivo la dimensione minima è un passo di griglia, così anche il lato bloccato resta sulla griglia.
        double minSize = BOARD_MIN_SIZE_MM;
        if (chkSnap.isSelected()) { x = snapValueMm(x); y = snapValueMm(y); minSize = Math.max(minSize, getGridStepMm()); }

        if (BoardEdge.has(edges, BoardEdge.LEFT))   left   = Math.min(x, right  - minSize);
        if (BoardEdge.has(edges, BoardEdge.RIGHT))  right  = Math.max(x, left   + minSize);
        if (BoardEdge.has(edges, BoardEdge.TOP))    top    = Math.min(y, bottom - minSize);
        if (BoardEdge.has(edges, BoardEdge.BOTTOM)) bottom = Math.max(y, top    + minSize);

        BoardArea b = state.boardArea;
        double nw = right - left, nh = bottom - top;
        boolean changed = Math.abs(b.xMm - left) > 1e-9 || Math.abs(b.yMm - top) > 1e-9
                       || Math.abs(b.widthMm - nw) > 1e-9 || Math.abs(b.heightMm - nh) > 1e-9;
        if (!changed) return;
        if (!state.dragUndoSaved) { pushUndoSnapshot(); state.dragUndoSaved = true; }
        b.xMm = left; b.yMm = top; b.widthMm = nw; b.heightMm = nh;
    }

    public void endBoardResize() {
        state.resizingBoardEdges = BoardEdge.NONE;
        state.dragUndoSaved = false;
    }

    public void clearBoardArea() {
        pushUndoSnapshot();
        state.boardArea.defined = false;
        state.negative = false;
        ui.setNegativeSelected(false);
        ui.onEditorStateChanged();
    }

    public void deleteSelectedObjects() {
        if (selectedObjectsCount() == 0) return;
        pushUndoSnapshot();
        Set<Integer> selPadIds   = new HashSet<>();
        Set<Integer> selTrackIds = new HashSet<>();
        for (Pad p   : state.pads)   if (p.selected)   selPadIds.add(p.id);
        for (Track t : state.tracks) if (t.selected)   selTrackIds.add(t.id);
        state.tracks.removeIf(t -> selTrackIds.contains(t.id));
        state.pads.removeIf(p -> selPadIds.contains(p.id));
        state.holes.removeIf(h -> h.selected);
        state.texts.removeIf(t -> t.selected);
        removeTracksThatLostBothConnections(selPadIds, selTrackIds);
        detachAnchorsReferencingDeletedPadsAndTracks(selPadIds, selTrackIds);
        clearSelection(); resolveAllTrackAnchors();
        ui.onEditorStateChanged();
    }

    public void deleteObjectCascade(HitInfo hit) {
        pushUndoSnapshot();
        Set<Integer> padIds = new HashSet<>(), trackIds = new HashSet<>();
        collectCascadeForObject(hit, padIds, trackIds);
        if (hit.type == ObjectType.HOLE && hit.index < state.holes.size()) state.holes.remove(hit.index);
        if (hit.type == ObjectType.TEXT && hit.index < state.texts.size()) state.texts.remove(hit.index);
        state.tracks.removeIf(t -> trackIds.contains(t.id));
        state.pads.removeIf(p -> padIds.contains(p.id));
        detachAnchorsReferencingDeletedTracks(trackIds);
        clearSelection(); resolveAllTrackAnchors();
        ui.onEditorStateChanged();
    }

    /**
     * Duplica la piazzola indicata copiandone tutte le caratteristiche (forma, dimensioni,
     * foratura, nome utente, visibilità e offset dell'etichetta). Cambiano soltanto
     * l'identità (id/appName) e la posizione: il clone viene posto a destra dell'originale,
     * nella prima posizione libera da sovrapposizioni.
     *
     * @return la nuova piazzola, oppure {@code null} se l'oggetto non è una piazzola
     *         o non è stato trovato spazio libero.
     */
    public Pad cloneObject(HitInfo hit) {
        if (hit == null || !hit.isValid() || hit.type != ObjectType.PAD || hit.index >= state.pads.size()) return null;
        Pad src = state.pads.get(hit.index);
        Point2D.Double pos = findFreeClonePosition(src);
        if (pos == null) return null;

        pushUndoSnapshot();
        Pad p = copyPad(src);
        p.id = state.nextPadId++;
        p.appName = (p.shape == PadShape.ROUND ? "PAD_ROUND_" : "PAD_RECT_") + p.id;
        // Se l'originale ha il nome "di default" (userName == appName) il clone deve seguire
        // il proprio appName, altrimenti mostrerebbe come etichetta il nome tecnico dell'originale.
        p.userName = (src.userName == null || src.userName.equals(src.appName)) ? p.appName : src.userName;
        p.xMm = pos.x;
        p.yMm = pos.y;
        p.selected = false;
        state.pads.add(p);

        clearSelection(); resolveAllTrackAnchors();
        ui.onEditorStateChanged();
        return p;
    }

    /** Cerca, verso destra, la prima posizione in cui il clone di {@code src} non si sovrappone ad altre piazzole. */
    private Point2D.Double findFreeClonePosition(Pad src) {
        double step = src.widthMm + CLONE_GAP_MM;
        if (chkSnap != null && chkSnap.isSelected()) {
            double grid = getGridStepMm();
            step = Math.ceil(step / grid - 1e-9) * grid;   // passo multiplo della griglia: il clone resta allineato
        }
        for (int i = 1; i <= CLONE_MAX_ATTEMPTS; i++) {
            double x = src.xMm + step * i;
            if (!wouldOverlapExistingPad(x, src.yMm, src.widthMm, src.heightMm)) return new Point2D.Double(x, src.yMm);
        }
        return null;
    }

    public void moveSelectedObjects(double dx, double dy) {
        if (Math.abs(dx) < 1e-6 && Math.abs(dy) < 1e-6) return;
        for (Pad p   : state.pads)   if (p.selected) { p.xMm += dx; p.yMm += dy; }
        for (Track t : state.tracks) if (t.selected) {
            t.x1Mm += dx; t.y1Mm += dy; t.x2Mm += dx; t.y2Mm += dy;
            for (Point2D.Double bp : t.bendPoints) { bp.x += dx; bp.y += dy; }
        }
        for (Hole h : state.holes) if (h.selected) { h.xMm += dx; h.yMm += dy; }
        for (PcbText t : state.texts) if (t.selected) { t.xMm += dx; t.yMm += dy; }
        resolveAllTrackAnchors();
    }

    public void clearTrackBends(Track t) { t.bendPoints.clear(); }

    public void applyMirrorAction(boolean vertical, JToggleButton btnMirrorV, JToggleButton btnMirrorH) {
        // Il JToggleButton ha già invertito il proprio stato al click: lo stato vero è in EditorState,
        // quindi in ogni caso (riuscito o no) riallineiamo i pulsanti allo stato del modello.
        applyMirror(vertical);
        btnMirrorV.setSelected(state.mirrorV);
        btnMirrorH.setSelected(state.mirrorH);
    }

    /**
     * Specchia piazzole, tracce, fori e scritte; restituisce false se non c'è nulla da specchiare.
     * <p>
     * Asse dello specchio: se l'Area PCB è definita, il suo centro (il rettangolo della scheda è simmetrico,
     * quindi resta invariato e contenuto e contorno restano allineati anche nel Gerber); altrimenti il centro
     * dell'ingombro degli oggetti.
     */
    public boolean applyMirror(boolean vertical) {
        if (state.pads.isEmpty() && state.tracks.isEmpty() && state.holes.isEmpty() && state.texts.isEmpty()) return false;
        pushUndoSnapshot();
        double cx, cy;
        if (state.boardArea.defined) {
            cx = state.boardArea.xMm + state.boardArea.widthMm  / 2.0;
            cy = state.boardArea.yMm + state.boardArea.heightMm / 2.0;
        } else {
            double[] b = getDrawingBounds();
            cx = (b[0] + b[2]) / 2.0; cy = (b[1] + b[3]) / 2.0;
        }
        for (Pad p : state.pads) {
            if (vertical) { p.xMm = 2.0 * cx - p.xMm; p.labelFlipX = !p.labelFlipX; }
            else          { p.yMm = 2.0 * cy - p.yMm; p.labelFlipY = !p.labelFlipY; }
        }
        for (Hole h : state.holes) {
            if (vertical) h.xMm = 2.0 * cx - h.xMm; else h.yMm = 2.0 * cy - h.yMm;
        }
        for (PcbText t : state.texts) {
            TextOutlines.mirrorWithBoard(t, vertical, vertical ? cx : cy);
        }
        for (Track t : state.tracks) {
            if (vertical) {
                t.x1Mm = 2.0 * cx - t.x1Mm; t.x2Mm = 2.0 * cx - t.x2Mm;
                for (Point2D.Double bp : t.bendPoints) bp.x = 2.0 * cx - bp.x;
                t.labelFlipX = !t.labelFlipX;
            } else {
                t.y1Mm = 2.0 * cy - t.y1Mm; t.y2Mm = 2.0 * cy - t.y2Mm;
                for (Point2D.Double bp : t.bendPoints) bp.y = 2.0 * cy - bp.y;
                t.labelFlipY = !t.labelFlipY;
            }
        }
        if (vertical) state.mirrorV = !state.mirrorV; else state.mirrorH = !state.mirrorH;
        ui.setMirrorSelected(state.mirrorV, state.mirrorH);
        resolveAllTrackAnchors();
        ui.onEditorStateChanged();
        return true;
    }

    // ===== Negativo =====

    /** Inverte il rame all'interno dell'Area PCB: piazzole, tracce e fori diventano zone scoperte. */
    public void applyNegativeAction(JToggleButton btnNot) {
        if (!state.boardArea.defined) {
            btnNot.setSelected(false);
            JOptionPane.showMessageDialog(btnNot,
                    Messages.get("dialog.negative.noBoardArea"),
                    Messages.get("dialog.negative.title"),
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        state.negative = btnNot.isSelected();
        state.dirty = true;
        ui.onEditorStateChanged();
    }

    /** Versione programmabile del negativo; false se manca l'Area PCB. */
    public boolean setNegative(boolean enabled) {
        if (enabled && !state.boardArea.defined) return false;
        state.negative = enabled;
        state.dirty = true;
        ui.setNegativeSelected(state.negative);
        ui.onEditorStateChanged();
        return true;
    }

    /**
     * Aggancia una traccia a una piazzola.
     * @param end "start", "end" oppure "auto" (estremo libero più vicino)
     * @return l'estremo effettivamente agganciato, oppure null se non è stato possibile
     */
    public String attachTrackToPad(Track t, Pad p, String end) {
        if (t == null || p == null) return null;
        boolean startFree = t.startAnchor.type != AnchorType.PAD_CENTER;
        boolean endFree   = t.endAnchor.type   != AnchorType.PAD_CENTER;
        boolean attachStart;
        if ("start".equalsIgnoreCase(end))      attachStart = true;
        else if ("end".equalsIgnoreCase(end))   attachStart = false;
        else {
            if (!startFree && !endFree) return null;
            attachStart = startFree && endFree
                    ? Point2D.distance(t.x1Mm, t.y1Mm, p.xMm, p.yMm) <= Point2D.distance(t.x2Mm, t.y2Mm, p.xMm, p.yMm)
                    : startFree;
        }
        pushUndoSnapshot();
        AnchorRef anchor = new AnchorRef();
        anchor.type = AnchorType.PAD_CENTER;
        anchor.targetId = p.id;
        if (attachStart) { t.startAnchor = anchor; t.x1Mm = p.xMm; t.y1Mm = p.yMm; }
        else             { t.endAnchor   = anchor; t.x2Mm = p.xMm; t.y2Mm = p.yMm; }
        resolveAllTrackAnchors();
        ui.onEditorStateChanged();
        return attachStart ? "start" : "end";
    }

    /** Sgancia un estremo di traccia dal suo anchor. */
    public void detachTrackAnchor(Track t, boolean startEnd) {
        if (t == null) return;
        pushUndoSnapshot();
        if (startEnd) t.startAnchor = new AnchorRef(); else t.endAnchor = new AnchorRef();
        ui.onEditorStateChanged();
    }

    // ===== Track attach =====

    public boolean trackHasEndNotAttachedToPad(Track t) {
        return t.startAnchor.type != AnchorType.PAD_CENTER || t.endAnchor.type != AnchorType.PAD_CENTER;
    }

    public void attachWaitingTrackToPad(Pad p) {
        if (!state.waitingPadForTrackAttach || p == null) return;
        Track t = findTrackById(state.trackIdWaitingAttach);
        if (t == null) { state.waitingPadForTrackAttach = false; state.trackIdWaitingAttach = -1; return; }
        boolean startFree = t.startAnchor.type != AnchorType.PAD_CENTER;
        boolean endFree   = t.endAnchor.type   != AnchorType.PAD_CENTER;
        if (!startFree && !endFree) { state.waitingPadForTrackAttach = false; state.trackIdWaitingAttach = -1; return; }
        pushUndoSnapshot();
        boolean attachStart = startFree && endFree
                ? Point2D.distance(t.x1Mm, t.y1Mm, p.xMm, p.yMm) <= Point2D.distance(t.x2Mm, t.y2Mm, p.xMm, p.yMm)
                : startFree;
        AnchorRef anchor = new AnchorRef(); anchor.type = AnchorType.PAD_CENTER; anchor.targetId = p.id;
        if (attachStart) { t.startAnchor = anchor; t.x1Mm = p.xMm; t.y1Mm = p.yMm; }
        else             { t.endAnchor   = anchor; t.x2Mm = p.xMm; t.y2Mm = p.yMm; }
        state.waitingPadForTrackAttach = false; state.trackIdWaitingAttach = -1;
        resolveAllTrackAnchors(); clearSelection(); p.selected = true; t.selected = true;
        ui.onEditorStateChanged();
    }

    // ===== Cascade helpers =====

    private boolean trackDependsOnPadId(Track t, int padId) {
        Pad p = findPadById(padId); if (p == null) return false;
        double eps = 0.001;
        if (t.startAnchor.type == AnchorType.PAD_CENTER && t.startAnchor.targetId == padId
         && Math.abs(t.x1Mm - p.xMm) <= eps && Math.abs(t.y1Mm - p.yMm) <= eps) return true;
        if (t.endAnchor.type   == AnchorType.PAD_CENTER && t.endAnchor.targetId   == padId
         && Math.abs(t.x2Mm - p.xMm) <= eps && Math.abs(t.y2Mm - p.yMm) <= eps) return true;
        return false;
    }

    private void collectCascadeForObject(HitInfo hit, Set<Integer> padIds, Set<Integer> trackIds) {
        if (!hit.isValid()) return;
        if (hit.type == ObjectType.PAD) {
            int padId = state.pads.get(hit.index).id;
            if (!padIds.add(padId)) return;
            for (int i = 0; i < state.tracks.size(); i++)
                if (trackDependsOnPadId(state.tracks.get(i), padId))
                    collectCascadeForObject(new HitInfo(ObjectType.TRACK, i), padIds, trackIds);
        } else if (hit.type == ObjectType.TRACK) {
            trackIds.add(state.tracks.get(hit.index).id);
        }
    }

    private void detachAnchorsReferencingDeletedPadsAndTracks(Set<Integer> delPadIds, Set<Integer> delTrackIds) {
        for (Track t : state.tracks) {
            if (t.startAnchor.type == AnchorType.PAD_CENTER && delPadIds.contains(t.startAnchor.targetId)) t.startAnchor = new AnchorRef();
            if (t.endAnchor.type   == AnchorType.PAD_CENTER && delPadIds.contains(t.endAnchor.targetId))   t.endAnchor   = new AnchorRef();
            if ((t.startAnchor.type == AnchorType.TRACK_START || t.startAnchor.type == AnchorType.TRACK_END) && delTrackIds.contains(t.startAnchor.targetId)) t.startAnchor = new AnchorRef();
            if ((t.endAnchor.type   == AnchorType.TRACK_START || t.endAnchor.type   == AnchorType.TRACK_END) && delTrackIds.contains(t.endAnchor.targetId))   t.endAnchor   = new AnchorRef();
        }
    }

    private void detachAnchorsReferencingDeletedTracks(Set<Integer> delTrackIds) {
        for (Track t : state.tracks) {
            if (t.startAnchor.type != AnchorType.NONE && (t.startAnchor.type == AnchorType.TRACK_START || t.startAnchor.type == AnchorType.TRACK_END) && delTrackIds.contains(t.startAnchor.targetId)) t.startAnchor = new AnchorRef();
            if (t.endAnchor.type   != AnchorType.NONE && (t.endAnchor.type   == AnchorType.TRACK_START || t.endAnchor.type   == AnchorType.TRACK_END) && delTrackIds.contains(t.endAnchor.targetId))   t.endAnchor   = new AnchorRef();
        }
    }

    private void removeTracksThatLostBothConnections(Set<Integer> delPadIds, Set<Integer> delTrackIds) {
        boolean removed;
        do {
            removed = false;
            Iterator<Track> it = state.tracks.iterator();
            while (it.hasNext()) {
                Track t = it.next();
                boolean sL = (t.startAnchor.type == AnchorType.PAD_CENTER && delPadIds.contains(t.startAnchor.targetId))
                          || ((t.startAnchor.type == AnchorType.TRACK_START || t.startAnchor.type == AnchorType.TRACK_END) && delTrackIds.contains(t.startAnchor.targetId));
                boolean eL = (t.endAnchor.type   == AnchorType.PAD_CENTER && delPadIds.contains(t.endAnchor.targetId))
                          || ((t.endAnchor.type   == AnchorType.TRACK_START || t.endAnchor.type   == AnchorType.TRACK_END) && delTrackIds.contains(t.endAnchor.targetId));
                if (sL && eL) { delTrackIds.add(t.id); it.remove(); removed = true; }
            }
        } while (removed);
    }

    // ===== Undo =====

    public void pushUndoSnapshot() {
        if (restoringUndo) return;
        state.undoStack.push(createSnapshot());
        while (state.undoStack.size() > MAX_UNDO_STEPS) state.undoStack.removeLast();
        state.dirty = true;
        ui.onUndoStackChanged();
    }

    public EditorSnapshot createSnapshot() {
        EditorSnapshot snap = new EditorSnapshot();
        snap.boardArea   = copyBoardArea(state.boardArea);
        snap.nextPadId   = state.nextPadId;
        snap.nextTrackId = state.nextTrackId;
        snap.nextHoleId  = state.nextHoleId;
        snap.nextTextId  = state.nextTextId;
        snap.pendingTrack = state.pendingTrack;
        snap.mirrorV = state.mirrorV;
        snap.mirrorH = state.mirrorH;
        snap.trackStartMm = new Point2D.Double(state.trackStartMm.x, state.trackStartMm.y);
        snap.pendingTrackStartAnchor = copyAnchor(state.pendingTrackStartAnchor);
        for (Pad p   : state.pads)   snap.pads.add(copyPad(p));
        for (Track t : state.tracks) snap.tracks.add(copyTrack(t));
        for (Hole h  : state.holes)  snap.holes.add(copyHole(h));
        for (PcbText t : state.texts) snap.texts.add(copyText(t));
        return snap;
    }

    public void restoreSnapshot(EditorSnapshot snap) {
        restoringUndo = true;
        try {
            state.pads.clear(); state.tracks.clear(); state.holes.clear(); state.texts.clear();
            for (Pad p   : snap.pads)   state.pads.add(copyPad(p));
            for (Track t : snap.tracks) state.tracks.add(copyTrack(t));
            for (Hole h  : snap.holes)  state.holes.add(copyHole(h));
            for (PcbText t : snap.texts) state.texts.add(copyText(t));
            BoardArea ba = copyBoardArea(snap.boardArea);
            state.boardArea.xMm = ba.xMm; state.boardArea.yMm = ba.yMm;
            state.boardArea.widthMm = ba.widthMm; state.boardArea.heightMm = ba.heightMm;
            state.boardArea.defined = ba.defined;
            state.nextPadId   = snap.nextPadId;
            state.nextTrackId = snap.nextTrackId;
            state.nextHoleId  = snap.nextHoleId;
            state.nextTextId  = snap.nextTextId;
            state.pendingTrack = snap.pendingTrack;
            state.mirrorV = snap.mirrorV;
            state.mirrorH = snap.mirrorH;
            ui.setMirrorSelected(state.mirrorV, state.mirrorH);
            state.trackStartMm = new Point2D.Double(snap.trackStartMm.x, snap.trackStartMm.y);
            state.pendingTrackStartAnchor = copyAnchor(snap.pendingTrackStartAnchor);
            state.draggingSelection = false; state.draggingTrackBend = false;
            state.draggingLabel = false; state.selectingByRectangle = false;
            state.possibleRectangleSelection = false; state.panningView = false;
            resolveAllTrackAnchors();
            ui.onEditorStateChanged();
        } finally {
            restoringUndo = false;
        }
    }

    public void undoLastAction() {
        if (state.undoStack.isEmpty()) return;
        restoreSnapshot(state.undoStack.pop());
        ui.onUndoStackChanged();
    }

    // ===== Copy helpers =====

    public BoardArea copyBoardArea(BoardArea src) {
        BoardArea dst = new BoardArea();
        dst.xMm = src.xMm; dst.yMm = src.yMm; dst.widthMm = src.widthMm;
        dst.heightMm = src.heightMm; dst.defined = src.defined;
        return dst;
    }

    public Pad copyPad(Pad src) {
        Pad dst = new Pad();
        dst.id = src.id; dst.appName = src.appName; dst.userName = src.userName;
        dst.xMm = src.xMm; dst.yMm = src.yMm; dst.widthMm = src.widthMm;
        dst.heightMm = src.heightMm; dst.drillMm = src.drillMm; dst.shape = src.shape;
        dst.selected = src.selected; dst.showName = src.showName;
        dst.labelOffsetXMm = src.labelOffsetXMm; dst.labelOffsetYMm = src.labelOffsetYMm;
        dst.labelFlipX = src.labelFlipX; dst.labelFlipY = src.labelFlipY;
        return dst;
    }

    public Track copyTrack(Track src) {
        Track dst = new Track();
        dst.id = src.id; dst.appName = src.appName; dst.userName = src.userName;
        dst.x1Mm = src.x1Mm; dst.y1Mm = src.y1Mm; dst.x2Mm = src.x2Mm; dst.y2Mm = src.y2Mm;
        dst.widthMm = src.widthMm; dst.selected = src.selected; dst.showName = src.showName;
        dst.labelOffsetXMm = src.labelOffsetXMm; dst.labelOffsetYMm = src.labelOffsetYMm;
        dst.labelFlipX = src.labelFlipX; dst.labelFlipY = src.labelFlipY;
        dst.startAnchor = copyAnchor(src.startAnchor);
        dst.endAnchor   = copyAnchor(src.endAnchor);
        for (Point2D.Double bp : src.bendPoints) dst.bendPoints.add(new Point2D.Double(bp.x, bp.y));
        return dst;
    }

    public AnchorRef copyAnchor(AnchorRef src) {
        AnchorRef dst = new AnchorRef(); dst.type = src.type; dst.targetId = src.targetId; return dst;
    }

    public Hole copyHole(Hole src) {
        Hole dst = new Hole();
        dst.id = src.id; dst.appName = src.appName; dst.userName = src.userName;
        dst.xMm = src.xMm; dst.yMm = src.yMm; dst.radiusMm = src.radiusMm;
        dst.selected = src.selected;
        return dst;
    }

    public PcbText copyText(PcbText src) {
        PcbText dst = new PcbText();
        dst.id = src.id; dst.appName = src.appName; dst.text = src.text;
        dst.xMm = src.xMm; dst.yMm = src.yMm; dst.heightMm = src.heightMm;
        dst.monospaced = src.monospaced; dst.millInside = src.millInside;
        dst.flipX = src.flipX; dst.flipY = src.flipY; dst.flipWithBoard = src.flipWithBoard; dst.selected = src.selected;
        return dst;
    }

    /** Aggiunge una scritta con i valori predefiniti; null se il testo è vuoto. */
    public PcbText addTextAt(double xMm, double yMm, String text) {
        String clean = TextOutlines.clean(text);
        if (clean.isEmpty()) return null;
        pushUndoSnapshot();
        PcbText t = new PcbText();
        t.id = state.nextTextId++;
        t.appName = "TEXT_" + t.id;
        t.text = clean;
        t.xMm = xMm; t.yMm = yMm;
        t.heightMm = state.defaults.textHeightMm;
        t.monospaced = state.defaults.textMonospaced;
        t.millInside = state.defaults.textMillInside;
        t.flipWithBoard = state.defaults.textFlipWithBoard;
        state.texts.add(t);
        return t;
    }

    public Hole addHoleAt(double xMm, double yMm) {
        return addHoleAt(xMm, yMm, state.defaults.holeRadiusMm);
    }

    public Hole addHoleAt(double xMm, double yMm, double radiusMm) {
        pushUndoSnapshot();
        Hole h = new Hole();
        h.id = state.nextHoleId++;
        h.appName = "HOLE_" + h.id;
        h.userName = h.appName;
        h.xMm = xMm; h.yMm = yMm;
        h.radiusMm = radiusMm > 0 ? radiusMm : state.defaults.holeRadiusMm;
        h.selected = false;
        state.holes.add(h);
        return h;
    }
}
