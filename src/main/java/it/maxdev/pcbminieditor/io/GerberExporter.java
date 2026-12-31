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
package it.maxdev.pcbminieditor.io;

import it.maxdev.pcbminieditor.model.BoardArea;
import it.maxdev.pcbminieditor.model.Hole;
import it.maxdev.pcbminieditor.model.Pad;
import it.maxdev.pcbminieditor.model.PadShape;
import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.model.Track;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class GerberExporter {

    public void export(File gerberFile, List<Pad> pads, List<Track> tracks, BoardArea boardArea, List<Hole> holes,
                       List<PcbText> texts, boolean negative) throws IOException {
        boolean invert = negative && boardArea.defined;

        // Origine (0,0) comune a rame, foratura e contorno:
        //  - con Area PCB: angolo in basso a sinistra della scheda (zero macchina della CNC), nessun margine;
        //  - senza Area PCB: ingombro degli oggetti con 2 mm di margine.
        // L'editor ha la Y verso il basso (Swing), Gerber/Excellon verso l'alto: Y_file = topY - Y_editor.
        final double originX, topY;
        if (boardArea.defined) {
            originX = boardArea.xMm;
            topY    = boardArea.yMm + boardArea.heightMm;   // bordo inferiore nell'editor = Y 0 nel file
        } else {
            double[] bounds = calculateBounds(pads, tracks, holes, texts, null, 2.0);
            originX = bounds[0];
            topY    = bounds[3];
        }
        writeGerberTopCopper(gerberFile, pads, tracks, boardArea, holes, invert, originX, topY);

        String name = gerberFile.getName();
        int dot = name.lastIndexOf('.');
        String baseName = dot >= 0 ? name.substring(0, dot) : name;

        File drillFile = new File(gerberFile.getParentFile(), baseName + ".drl");
        writeExcellonDrill(drillFile, pads, originX, topY);

        if (boardArea.defined || !holes.isEmpty()) {
            File outlineFile = new File(gerberFile.getParentFile(), baseName + ".gko");
            writeGerberBoardOutline(outlineFile, boardArea, holes, originX, topY);
        }

        // Le scritte sono incisioni, non rame: file a parte, con la stessa origine
        if (!texts.isEmpty())
            writeGerberEngraving(new File(gerberFile.getParentFile(), baseName + "-engraving.gbr"), texts, originX, topY);
    }

    private void writeGerberTopCopper(File file, List<Pad> pads, List<Track> tracks,
                                      BoardArea boardArea, List<Hole> holes, boolean negative,
                                      double offsetXMm, double topYMm) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("%FSLAX24Y24*%");
        lines.add("%MOMM*%");
        lines.add("G01*");

        Map<Integer, Integer> trackApertures = new TreeMap<>();
        Map<Integer, Integer> roundPadApertures = new TreeMap<>();
        int nextCode = 10;

        for (Track t : tracks) {
            int key = (int) Math.round(t.widthMm * 1000.0);
            if (!trackApertures.containsKey(key)) trackApertures.put(key, nextCode++);
        }
        for (Pad p : pads) {
            if (p.shape == PadShape.ROUND) {
                int key = (int) Math.round(p.widthMm * 1000.0);
                if (!roundPadApertures.containsKey(key)) roundPadApertures.put(key, nextCode++);
            }
        }

        for (Map.Entry<Integer, Integer> e : trackApertures.entrySet()) {
            lines.add("%ADD" + e.getValue() + "C," + NumberUtils.floatInvariant(e.getKey() / 1000.0, 3) + "*%");
        }
        for (Map.Entry<Integer, Integer> e : roundPadApertures.entrySet()) {
            lines.add("%ADD" + e.getValue() + "C," + NumberUtils.floatInvariant(e.getKey() / 1000.0, 3) + "*%");
        }

        int rectCodeBase = nextCode;
        int rectCounter = 0;
        Map<Integer, Integer> rectIndexCode = new HashMap<>();
        for (int i = 0; i < pads.size(); i++) {
            Pad p = pads.get(i);
            if (p.shape == PadShape.RECTANGULAR) {
                int code = rectCodeBase + rectCounter++;
                rectIndexCode.put(i, code);
                lines.add("%ADD" + code + "R," + NumberUtils.floatInvariant(p.widthMm, 3)
                        + "X" + NumberUtils.floatInvariant(p.heightMm, 3) + "*%");
            }
        }
        nextCode = rectCodeBase + rectCounter;

        // In negativo anche i fori meccanici devono restare liberi dal rame
        Map<Integer, Integer> holeApertures = new TreeMap<>();
        if (negative) {
            for (Hole h : holes) {
                int key = (int) Math.round(h.radiusMm * 2000.0);
                if (!holeApertures.containsKey(key)) holeApertures.put(key, nextCode++);
            }
            for (Map.Entry<Integer, Integer> e : holeApertures.entrySet()) {
                lines.add("%ADD" + e.getValue() + "C," + NumberUtils.floatInvariant(e.getKey() / 1000.0, 3) + "*%");
            }
        }

        if (negative) {
            // Piano di rame pieno su tutta l'Area PCB...
            double x1 = boardArea.xMm - offsetXMm;
            double y1 = topYMm - boardArea.yMm;
            double x2 = x1 + boardArea.widthMm;
            double y2 = y1 - boardArea.heightMm;
            lines.add("%LPD*%");
            lines.add("G36*");
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y1) + "D02*");
            lines.add("X" + gerberCoord(x2) + "Y" + gerberCoord(y1) + "D01*");
            lines.add("X" + gerberCoord(x2) + "Y" + gerberCoord(y2) + "D01*");
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y2) + "D01*");
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y1) + "D01*");
            lines.add("G37*");
            // ...da cui tracce, piazzole e fori vengono sottratti in polarita' chiara
            lines.add("%LPC*%");
        }

        for (Track t : tracks) {
            int key = (int) Math.round(t.widthMm * 1000.0);
            int code = trackApertures.get(key);
            lines.add("D" + code + "*");
            List<Point2D.Double> pts = t.buildPolyline();
            if (!pts.isEmpty()) {
                Point2D.Double first = pts.get(0);
                lines.add("X" + gerberCoord(first.x - offsetXMm) + "Y" + gerberCoord(topYMm - first.y) + "D02*");
                for (int i = 1; i < pts.size(); i++) {
                    Point2D.Double pt = pts.get(i);
                    lines.add("X" + gerberCoord(pt.x - offsetXMm) + "Y" + gerberCoord(topYMm - pt.y) + "D01*");
                }
            }
        }

        for (int i = 0; i < pads.size(); i++) {
            Pad p = pads.get(i);
            int code = p.shape == PadShape.ROUND
                    ? roundPadApertures.get((int) Math.round(p.widthMm * 1000.0))
                    : rectIndexCode.get(i);
            lines.add("D" + code + "*");
            lines.add("X" + gerberCoord(p.xMm - offsetXMm) + "Y" + gerberCoord(topYMm - p.yMm) + "D03*");
        }

        if (negative) {
            for (Hole h : holes) {
                int code = holeApertures.get((int) Math.round(h.radiusMm * 2000.0));
                lines.add("D" + code + "*");
                lines.add("X" + gerberCoord(h.xMm - offsetXMm) + "Y" + gerberCoord(topYMm - h.yMm) + "D03*");
            }
            lines.add("%LPD*%");
        }

        lines.add("M02*");
        writeAsciiLines(file, lines);
    }

    private void writeExcellonDrill(File file, List<Pad> pads,
                                    double offsetXMm, double topYMm) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("M48");
        lines.add("METRIC,TZ");

        Map<Integer, Integer> drillTools = new TreeMap<>();
        int nextTool = 1;
        for (Pad p : pads) {
            int key = (int) Math.round(p.drillMm * 1000.0);
            if (!drillTools.containsKey(key)) drillTools.put(key, nextTool++);
        }
        for (Map.Entry<Integer, Integer> e : drillTools.entrySet()) {
            lines.add("T" + NumberUtils.twoDigits(e.getValue())
                    + "C" + NumberUtils.floatInvariant(e.getKey() / 1000.0, 3));
        }
        lines.add("%");

        int currentTool = -1;
        for (Pad p : pads) {
            int key = (int) Math.round(p.drillMm * 1000.0);
            int tool = drillTools.get(key);
            if (tool != currentTool) {
                currentTool = tool;
                lines.add("T" + NumberUtils.twoDigits(currentTool));
            }
            lines.add("X" + excellonCoord(p.xMm - offsetXMm) + "Y" + excellonCoord(topYMm - p.yMm));
        }
        lines.add("M30");
        writeAsciiLines(file, lines);
    }

    private void writeGerberBoardOutline(File file, BoardArea boardArea, List<Hole> holes,
                                          double offsetXMm, double topYMm) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("%FSLAX24Y24*%");
        lines.add("%MOMM*%");
        lines.add("%ADD10C,0.100*%");
        lines.add("D10*");
        lines.add("%LPD*%");
        lines.add("G01*");

        if (boardArea.defined) {
            double x1 = boardArea.xMm - offsetXMm;
            double y1 = topYMm - boardArea.yMm;
            double x2 = x1 + boardArea.widthMm;
            double y2 = y1 - boardArea.heightMm;
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y1) + "D02*");
            lines.add("X" + gerberCoord(x2) + "Y" + gerberCoord(y1) + "D01*");
            lines.add("X" + gerberCoord(x2) + "Y" + gerberCoord(y2) + "D01*");
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y2) + "D01*");
            lines.add("X" + gerberCoord(x1) + "Y" + gerberCoord(y1) + "D01*");
        }

        // Fori come cerchi RS-274X G03 (arco CCW intero)
        if (!holes.isEmpty()) {
            lines.add("G75*");
            lines.add("G03*");
            for (Hole h : holes) {
                double cx = h.xMm - offsetXMm;
                double cy = topYMm - h.yMm;
                double r  = h.radiusMm;
                // start point: (cx, cy-r) — top of circle
                // arc center offset: I=0, J=+r → center at (cx+0, cy-r+r) = (cx, cy) ✓
                lines.add("X" + gerberCoord(cx) + "Y" + gerberCoord(cy - r) + "D02*");
                lines.add("X" + gerberCoord(cx) + "Y" + gerberCoord(cy - r)
                        + "I" + gerberCoord(0) + "J" + gerberCoord(r) + "D01*");
            }
            lines.add("G01*");
        }

        lines.add("M02*");
        writeAsciiLines(file, lines);
    }

    private void writeGerberEngraving(File file, List<PcbText> texts, double offsetXMm, double topYMm) throws IOException {
        List<String> lines = new ArrayList<>(List.of("%FSLAX24Y24*%", "%MOMM*%", "%ADD10C,0.100*%", "%LPD*%", "D10*", "G01*"));
        AffineTransform toFile = new AffineTransform(1, 0, 0, -1, -offsetXMm, topYMm);
        for (PcbText t : texts) {
            for (Path2D.Double letter : TextOutlines.letters(t)) {
                List<Path2D.Double> rings = rings(new Area(new Path2D.Double(letter, toFile)));
                if (!t.millInside) {
                    for (Path2D.Double r : rings) addContour(lines, r);
                    continue;
                }
                // Dall'esterno verso l'interno: pieno, vuoto (l'occhiello della "o"), di nuovo pieno...
                int[] depth = new int[rings.size()];
                int deepest = 0;
                for (int i = 0; i < depth.length; i++) {
                    Point2D p = firstPoint(rings.get(i));
                    for (int j = 0; j < depth.length; j++) if (j != i && rings.get(j).contains(p)) depth[i]++;
                    deepest = Math.max(deepest, depth[i]);
                }
                for (int d = 0; d <= deepest; d++) {
                    lines.add(d % 2 == 0 ? "%LPD*%" : "%LPC*%");
                    for (int i = 0; i < depth.length; i++) {
                        if (depth[i] != d) continue;
                        lines.add("G36*");
                        addContour(lines, rings.get(i));
                        lines.add("G37*");
                    }
                }
                lines.add("%LPD*%");
            }
        }
        lines.add("M02*");
        writeAsciiLines(file, lines);
    }

    /** Scompone l'area nei suoi anelli chiusi, a segmenti. */
    private static List<Path2D.Double> rings(Area area) {
        List<Path2D.Double> out = new ArrayList<>();
        double[] c = new double[6];
        for (PathIterator it = area.getPathIterator(null, 0.005); !it.isDone(); it.next()) {
            switch (it.currentSegment(c)) {
                case PathIterator.SEG_MOVETO -> { out.add(new Path2D.Double()); out.get(out.size() - 1).moveTo(c[0], c[1]); }
                case PathIterator.SEG_LINETO -> out.get(out.size() - 1).lineTo(c[0], c[1]);
                default                      -> out.get(out.size() - 1).closePath();
            }
        }
        return out;
    }

    private static Point2D firstPoint(Path2D p) {
        double[] c = new double[6];
        p.getPathIterator(null).currentSegment(c);
        return new Point2D.Double(c[0], c[1]);
    }

    private static void addContour(List<String> lines, Path2D ring) {
        double[] c = new double[6];
        String start = null, last = null;
        for (PathIterator it = ring.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(c);
            String at = type == PathIterator.SEG_CLOSE ? start : "X" + gerberCoord(c[0]) + "Y" + gerberCoord(c[1]);
            if (type == PathIterator.SEG_MOVETO) { start = at; lines.add(at + "D02*"); }
            else if (!at.equals(last)) lines.add(at + "D01*");
            last = at;
        }
    }

    private double[] calculateBounds(List<Pad> pads, List<Track> tracks, List<Hole> holes,
                                     List<PcbText> texts, BoardArea boardArea, double marginMm) {
        double minX = 0, minY = 0, maxX = 50, maxY = 50;
        boolean first = true;
        if (boardArea != null) {
            minX = boardArea.xMm; minY = boardArea.yMm;
            maxX = minX + boardArea.widthMm; maxY = minY + boardArea.heightMm;
            first = false;
        }
        for (Pad p : pads) {
            double l = p.xMm - p.widthMm / 2.0, t = p.yMm - p.heightMm / 2.0;
            double r = p.xMm + p.widthMm / 2.0, b = p.yMm + p.heightMm / 2.0;
            if (first) { minX = l; minY = t; maxX = r; maxY = b; first = false; }
            else { minX = Math.min(minX, l); minY = Math.min(minY, t); maxX = Math.max(maxX, r); maxY = Math.max(maxY, b); }
        }
        for (Track tr : tracks) {
            double half = tr.widthMm / 2.0;
            for (Point2D.Double pt : tr.buildPolyline()) {
                double l = pt.x - half, t = pt.y - half, r = pt.x + half, b = pt.y + half;
                if (first) { minX = l; minY = t; maxX = r; maxY = b; first = false; }
                else { minX = Math.min(minX, l); minY = Math.min(minY, t); maxX = Math.max(maxX, r); maxY = Math.max(maxY, b); }
            }
        }
        for (Hole h : holes) {
            double l = h.xMm - h.radiusMm, t = h.yMm - h.radiusMm;
            double r = h.xMm + h.radiusMm, b = h.yMm + h.radiusMm;
            if (first) { minX = l; minY = t; maxX = r; maxY = b; first = false; }
            else { minX = Math.min(minX, l); minY = Math.min(minY, t); maxX = Math.max(maxX, r); maxY = Math.max(maxY, b); }
        }
        for (PcbText x : texts) {
            Rectangle2D q = TextOutlines.bounds(x);
            double l = q.getMinX(), t = q.getMinY(), r = q.getMaxX(), b = q.getMaxY();
            if (first) { minX = l; minY = t; maxX = r; maxY = b; first = false; }
            else { minX = Math.min(minX, l); minY = Math.min(minY, t); maxX = Math.max(maxX, r); maxY = Math.max(maxY, b); }
        }
        return new double[]{minX - marginMm, minY - marginMm, maxX + marginMm, maxY + marginMm};
    }

    private static String gerberCoord(double valueMm) {
        int v = (int) Math.round(valueMm * 10000.0);
        boolean neg = v < 0;
        if (neg) v = -v;
        String s = Integer.toString(v);
        while (s.length() < 6) s = "0" + s;
        return neg ? "-" + s : s;
    }

    private static String excellonCoord(double valueMm) {
        int v = (int) Math.round(valueMm * 1000.0);
        boolean neg = v < 0;
        if (neg) v = -v;
        String s = Integer.toString(v);
        while (s.length() < 6) s = "0" + s;
        return neg ? "-" + s : s;
    }

    private static void writeAsciiLines(File file, List<String> lines) throws IOException {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.US_ASCII)) {
            for (String line : lines) {
                w.write(line + System.lineSeparator());
            }
        }
    }
}
