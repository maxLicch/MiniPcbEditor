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

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class SvgExporter {

    private static final double MARGIN_MM = 2.0;

    public void save(File file, List<Pad> pads, List<Track> tracks, List<Hole> holes, List<PcbText> texts,
                     BoardArea boardArea, boolean originOnBoardTopLeft, boolean negative) throws IOException {
        boolean invert = negative && boardArea.defined;
        double offsetXMm = originOnBoardTopLeft ? boardArea.xMm : 0.0;
        double offsetYMm = originOnBoardTopLeft ? boardArea.yMm : 0.0;
        Rectangle2D.Double bounds = calculateBounds(pads, tracks, holes, texts, boardArea, offsetXMm, offsetYMm);

        List<String> lines = new ArrayList<>();
        lines.add("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>");
        lines.add("<svg xmlns=\"http://www.w3.org/2000/svg\" version=\"1.1\""
                + " width=\"" + fmt(bounds.width) + "mm\""
                + " height=\"" + fmt(bounds.height) + "mm\""
                + " viewBox=\"" + fmt(bounds.x) + " " + fmt(bounds.y) + " "
                + fmt(bounds.width) + " " + fmt(bounds.height) + "\">");

        lines.add("  <g id=\"board\">");
        if (boardArea.defined) {
            lines.add("    <rect x=\"" + fmt(boardArea.xMm - offsetXMm) + "\" y=\""
                    + fmt(boardArea.yMm - offsetYMm) + "\" width=\"" + fmt(boardArea.widthMm)
                    + "\" height=\"" + fmt(boardArea.heightMm)
                    + "\" fill=\"none\" stroke=\"gray\" stroke-width=\"0.2\" />");
        }
        lines.add("  </g>");

        if (invert) {
            appendNegativePlane(lines, pads, tracks, holes, boardArea, offsetXMm, offsetYMm);
        } else {
            lines.add("  <g id=\"tracks\">");
            for (Track t : tracks) {
                lines.add("    <polyline points=\"" + polylinePoints(t, offsetXMm, offsetYMm)
                        + "\" fill=\"none\" stroke=\"navy\" stroke-width=\""
                        + fmt(t.widthMm) + "\" stroke-linecap=\"round\" stroke-linejoin=\"round\" />");
            }
            lines.add("  </g>");

            lines.add("  <g id=\"pads\">");
            for (Pad p : pads) {
                double px = p.xMm - offsetXMm;
                double py = p.yMm - offsetYMm;
                lines.add("    " + padShapeTag(p, px, py, "#b0d8ff", "black"));
                lines.add("    <circle cx=\"" + fmt(px) + "\" cy=\"" + fmt(py)
                        + "\" r=\"" + fmt(p.drillMm / 2.0) + "\" fill=\"white\" stroke=\"black\" />");
            }
            lines.add("  </g>");
        }

        lines.add("  <g id=\"holes\">");
        for (Hole h : holes) {
            double hx = h.xMm - offsetXMm;
            double hy = h.yMm - offsetYMm;
            lines.add("    <circle cx=\"" + fmt(hx) + "\" cy=\"" + fmt(hy)
                    + "\" r=\"" + fmt(h.radiusMm) + "\" fill=\"white\" stroke=\"gray\" stroke-width=\"0.15\" />");
        }
        lines.add("  </g>");

        if (!texts.isEmpty()) {
            lines.add("  <g id=\"engraving\">");
            for (PcbText t : texts)
                lines.add("    <path d=\"" + pathData(TextOutlines.shape(t), offsetXMm, offsetYMm) + "\" fill=\""
                        + (t.millInside ? "#b05800" : "none") + "\" stroke=\"#b05800\" stroke-width=\"0.1\" />");
            lines.add("  </g>");
        }

        lines.add("</svg>");

        try (Writer w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            for (String line : lines) {
                w.write(line + System.lineSeparator());
            }
        }
    }

    /** Rame pieno sull'Area PCB, forato via mask da tracce, piazzole e fori: l'immagine negativa. */
    private void appendNegativePlane(List<String> lines, List<Pad> pads, List<Track> tracks, List<Hole> holes,
                                     BoardArea boardArea, double offsetXMm, double offsetYMm) {
        String bx = fmt(boardArea.xMm - offsetXMm);
        String by = fmt(boardArea.yMm - offsetYMm);
        String bw = fmt(boardArea.widthMm);
        String bh = fmt(boardArea.heightMm);

        lines.add("  <defs>");
        lines.add("    <mask id=\"pcb-negative\" maskUnits=\"userSpaceOnUse\""
                + " x=\"" + bx + "\" y=\"" + by + "\" width=\"" + bw + "\" height=\"" + bh + "\">");
        lines.add("      <rect x=\"" + bx + "\" y=\"" + by + "\" width=\"" + bw + "\" height=\"" + bh
                + "\" fill=\"white\" />");
        for (Track t : tracks) {
            lines.add("      <polyline points=\"" + polylinePoints(t, offsetXMm, offsetYMm)
                    + "\" fill=\"none\" stroke=\"black\" stroke-width=\"" + fmt(t.widthMm)
                    + "\" stroke-linecap=\"round\" stroke-linejoin=\"round\" />");
        }
        for (Pad p : pads) {
            lines.add("      " + padShapeTag(p, p.xMm - offsetXMm, p.yMm - offsetYMm, "black", "none"));
        }
        for (Hole h : holes) {
            lines.add("      <circle cx=\"" + fmt(h.xMm - offsetXMm) + "\" cy=\"" + fmt(h.yMm - offsetYMm)
                    + "\" r=\"" + fmt(h.radiusMm) + "\" fill=\"black\" />");
        }
        lines.add("    </mask>");
        lines.add("  </defs>");
        lines.add("  <g id=\"negative\">");
        lines.add("    <rect x=\"" + bx + "\" y=\"" + by + "\" width=\"" + bw + "\" height=\"" + bh
                + "\" fill=\"#262e3a\" mask=\"url(#pcb-negative)\" />");
        lines.add("  </g>");
    }

    private static String pathData(Path2D path, double offsetXMm, double offsetYMm) {
        StringBuilder d = new StringBuilder();
        double[] c = new double[6];
        for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(c), points = switch (type) {
                case PathIterator.SEG_QUADTO -> 2; case PathIterator.SEG_CUBICTO -> 3; case PathIterator.SEG_CLOSE -> 0; default -> 1;
            };
            d.append("MLQCZ".charAt(type));
            for (int i = 0; i < points; i++)
                d.append(i > 0 ? " " : "").append(fmt(c[2 * i] - offsetXMm)).append(' ').append(fmt(c[2 * i + 1] - offsetYMm));
        }
        return d.toString();
    }

    private static String polylinePoints(Track t, double offsetXMm, double offsetYMm) {
        StringBuilder pts = new StringBuilder();
        List<Point2D.Double> poly = t.buildPolyline();
        for (int i = 0; i < poly.size(); i++) {
            if (i > 0) pts.append(' ');
            pts.append(fmt(poly.get(i).x - offsetXMm)).append(',').append(fmt(poly.get(i).y - offsetYMm));
        }
        return pts.toString();
    }

    private static String padShapeTag(Pad p, double px, double py, String fill, String stroke) {
        if (p.shape == PadShape.ROUND) {
            return "<circle cx=\"" + fmt(px) + "\" cy=\"" + fmt(py)
                    + "\" r=\"" + fmt(p.widthMm / 2.0) + "\" fill=\"" + fill + "\" stroke=\"" + stroke + "\" />";
        }
        return "<rect x=\"" + fmt(px - p.widthMm / 2.0) + "\" y=\"" + fmt(py - p.heightMm / 2.0)
                + "\" width=\"" + fmt(p.widthMm) + "\" height=\"" + fmt(p.heightMm)
                + "\" fill=\"" + fill + "\" stroke=\"" + stroke + "\" />";
    }

    private Rectangle2D.Double calculateBounds(List<Pad> pads, List<Track> tracks, List<Hole> holes, List<PcbText> texts,
                                               BoardArea boardArea, double offsetXMm, double offsetYMm) {
        Rectangle2D.Double bounds = null;

        if (boardArea.defined) {
            bounds = union(bounds,
                    boardArea.xMm - offsetXMm, boardArea.yMm - offsetYMm,
                    boardArea.widthMm, boardArea.heightMm);
        }

        for (Pad p : pads) {
            bounds = union(bounds,
                    p.xMm - offsetXMm - p.widthMm / 2.0, p.yMm - offsetYMm - p.heightMm / 2.0,
                    p.widthMm, p.heightMm);
        }

        for (Track t : tracks) {
            double expand = Math.max(0.2, t.widthMm / 2.0);
            for (Point2D.Double pt : t.buildPolyline()) {
                bounds = union(bounds,
                        pt.x - offsetXMm - expand, pt.y - offsetYMm - expand,
                        expand * 2.0, expand * 2.0);
            }
        }

        for (Hole h : holes) {
            bounds = union(bounds,
                    h.xMm - offsetXMm - h.radiusMm, h.yMm - offsetYMm - h.radiusMm,
                    h.radiusMm * 2.0, h.radiusMm * 2.0);
        }

        for (PcbText t : texts) {
            Rectangle2D b = TextOutlines.bounds(t);
            bounds = union(bounds, b.getX() - offsetXMm, b.getY() - offsetYMm, b.getWidth(), b.getHeight());
        }

        if (bounds == null) bounds = new Rectangle2D.Double(0, 0, 100, 100);
        bounds.x -= MARGIN_MM;
        bounds.y -= MARGIN_MM;
        bounds.width += MARGIN_MM * 2.0;
        bounds.height += MARGIN_MM * 2.0;
        if (bounds.width < 1.0) bounds.width = 1.0;
        if (bounds.height < 1.0) bounds.height = 1.0;
        return bounds;
    }

    private static Rectangle2D.Double union(Rectangle2D.Double current, double x, double y, double w, double h) {
        Rectangle2D.Double r = new Rectangle2D.Double(x, y, w, h);
        if (current == null) return r;
        Rectangle2D.union(current, r, current);
        return current;
    }

    private static String fmt(double value) {
        return NumberUtils.floatInvariant(value, 3);
    }
}
