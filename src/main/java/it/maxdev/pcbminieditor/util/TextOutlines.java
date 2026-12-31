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
package it.maxdev.pcbminieditor.util;

import it.maxdev.pcbminieditor.model.PcbText;

import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Contorni delle lettere da incidere, letti da una risorsa del programma e non dai font del sistema: la stessa scritta
 * dà la stessa incisione su ogni computer, e l'eseguibile nativo non dipende da AWT per i caratteri.
 */
public final class TextOutlines {

    public static final double MIN_HEIGHT_MM = 0.5, MAX_HEIGHT_MM = 100;
    public static final int    MAX_LENGTH    = 200;

    /** Spessore dei tratti più sottili in rapporto all'altezza delle maiuscole. */
    public static final double STROKE_RATIO = 0.114;

    private static final String RESOURCE = "/it/maxdev/pcbminieditor/fonts/engraving.txt";

    private record Glyph(double advance, Path2D.Double path) {}

    /** Un alfabeto: contorni in unità del font, Y verso l'alto. */
    private static final class Face {
        double capHeight = 1493;
        final Map<Integer, Glyph> glyphs = new HashMap<>();
        Glyph get(int codePoint) {
            Glyph g = glyphs.get(codePoint);
            return g != null ? g : glyphs.get((int) '?');
        }
    }

    private static final Face SANS = new Face(), MONO = new Face();
    static { load(); }

    private TextOutlines() {}

    private static void load() {
        try (InputStream in = TextOutlines.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing resource " + RESOURCE);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                String[] t = line.split(" ");
                Face face = t[0].equals("M") ? MONO : SANS;
                if (t[1].equals("CAP")) { face.capHeight = Double.parseDouble(t[2]); continue; }
                Path2D.Double p = new Path2D.Double(Path2D.WIND_NON_ZERO);
                for (int i = 3; i < t.length; ) {
                    switch (t[i]) {
                        case "M" -> { p.moveTo(num(t[i + 1]), num(t[i + 2])); i += 3; }
                        case "L" -> { p.lineTo(num(t[i + 1]), num(t[i + 2])); i += 3; }
                        case "Q" -> { p.quadTo(num(t[i + 1]), num(t[i + 2]), num(t[i + 3]), num(t[i + 4])); i += 5; }
                        case "Z" -> { p.closePath(); i++; }
                        default  -> throw new IllegalStateException("Bad outline: " + t[1]);
                    }
                }
                face.glyphs.put(Integer.parseInt(t[1], 16), new Glyph(Double.parseDouble(t[2]), p));
            }
        } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
    }

    private static double num(String s) { return Integer.parseInt(s); }

    /** Una sola riga, senza spazi agli estremi né caratteri di controllo. Può risultare vuota. */
    public static String clean(String text) {
        if (text == null) return "";
        String s = text.replaceAll("\\p{Cntrl}+", " ").strip();
        return s.length() > MAX_LENGTH ? s.substring(0, MAX_LENGTH).strip() : s;
    }

    /** Altezza ammessa. */
    public static boolean validHeight(double mm) { return mm >= MIN_HEIGHT_MM && mm <= MAX_HEIGHT_MM; }

    /** Una forma per ogni lettera visibile, in mm nelle coordinate dell'editor (Y verso il basso). */
    public static List<Path2D.Double> letters(PcbText t) {
        Face face = t.monospaced ? MONO : SANS;
        double k = t.heightMm / face.capHeight, pen = 0;
        List<Path2D.Double> out = new ArrayList<>();
        for (int cp : t.text.codePoints().toArray()) {
            Glyph g = face.get(cp);
            if (g.path.getCurrentPoint() != null) {
                // Dal font (Y in alto) all'editor (Y in basso), con gli eventuali ribaltamenti attorno al punto di inserimento
                AffineTransform at = new AffineTransform(t.flipX ? -k : k, 0, 0, t.flipY ? k : -k, t.xMm, t.yMm);
                at.translate(pen, 0);
                out.add(new Path2D.Double(g.path, at));
            }
            pen += g.advance;
        }
        return out;
    }

    /** Tutta la scritta in un'unica forma. */
    public static Path2D.Double shape(PcbText t) {
        Path2D.Double all = new Path2D.Double(Path2D.WIND_NON_ZERO);
        for (Path2D.Double p : letters(t)) all.append(p, false);
        return all;
    }

    /** Ingombro della scritta in mm. */
    public static Rectangle2D bounds(PcbText t) {
        Rectangle2D b = null;
        for (Path2D.Double p : letters(t)) {
            Rectangle2D r = p.getBounds2D();
            if (b == null) b = r; else b.add(r);
        }
        return b != null ? b : new Rectangle2D.Double(t.xMm, t.yMm, 0, 0);
    }

    /** Mette le lettere dritte, specchiate da destra a sinistra oppure no, lasciando la scritta nello stesso posto. */
    public static void setMirrored(PcbText t, boolean mirrored) {
        Rectangle2D before = bounds(t);
        t.flipX = mirrored;
        t.flipY = false;                 // toglie anche il capovolgimento lasciato da uno specchio orizzontale
        Rectangle2D after = bounds(t);
        t.xMm += before.getCenterX() - after.getCenterX();
        t.yMm += before.getCenterY() - after.getCenterY();
    }

    /** Specchia la posizione rispetto all'asse indicato; le lettere si ribaltano solo se la scritta lo prevede. */
    public static void mirrorWithBoard(PcbText t, boolean vertical, double axis) {
        if (t.flipWithBoard) {
            if (vertical) { t.xMm = 2 * axis - t.xMm; t.flipX = !t.flipX; }
            else          { t.yMm = 2 * axis - t.yMm; t.flipY = !t.flipY; }
        } else {
            Rectangle2D b = bounds(t);
            if (vertical) t.xMm += 2 * (axis - b.getCenterX());
            else          t.yMm += 2 * (axis - b.getCenterY());
        }
    }
}
