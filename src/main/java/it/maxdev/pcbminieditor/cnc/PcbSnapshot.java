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
import it.maxdev.pcbminieditor.model.BoardArea;
import it.maxdev.pcbminieditor.model.Hole;
import it.maxdev.pcbminieditor.model.Pad;
import it.maxdev.pcbminieditor.model.PadShape;
import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.model.Track;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Copia immutabile della sola geometria del disegno: permette di generare i percorsi fuori dall'EDT e,
 * tramite {@code equals}, di sapere se il disegno è cambiato dall'ultima generazione.
 */
public record PcbSnapshot(List<PadGeo> pads, List<TrackGeo> tracks, List<HoleGeo> holes, List<TextGeo> texts,
                          boolean boardDefined, double bx, double by, double bw, double bh, boolean negative) {

    public record PadGeo(String name, double x, double y, double w, double h, double drill, boolean round) {}
    public record TrackGeo(String name, List<Point2D.Double> points, double width) {}
    public record HoleGeo(String name, double x, double y, double radius) {}
    /** Solo i dati e non le forme, che non si confrontano con {@code equals}. */
    public record TextGeo(String name, String text, double x, double y, double height,
                          boolean monospaced, boolean millInside, boolean flipX, boolean flipY) {
        PcbText toText() {
            PcbText t = new PcbText();
            t.text = text; t.xMm = x; t.yMm = y; t.heightMm = height;
            t.monospaced = monospaced; t.millInside = millInside; t.flipX = flipX; t.flipY = flipY;
            return t;
        }
    }

    /** Da chiamare sull'EDT. */
    public static PcbSnapshot of(EditorState s) {
        List<PadGeo> pads = new ArrayList<>();
        for (Pad p : s.pads)
            pads.add(new PadGeo(name(p.userName, p.appName), p.xMm, p.yMm, p.widthMm, p.heightMm, p.drillMm,
                    p.shape == PadShape.ROUND));
        List<TrackGeo> tracks = new ArrayList<>();
        for (Track t : s.tracks) tracks.add(new TrackGeo(name(t.userName, t.appName), t.buildPolyline(), t.widthMm));
        List<HoleGeo> holes = new ArrayList<>();
        for (Hole h : s.holes) holes.add(new HoleGeo(name(h.userName, h.appName), h.xMm, h.yMm, h.radiusMm));
        List<TextGeo> texts = new ArrayList<>();
        for (PcbText t : s.texts) texts.add(new TextGeo("\"" + t.text + "\"", t.text, t.xMm, t.yMm, t.heightMm,
                t.monospaced, t.millInside, t.flipX, t.flipY));
        BoardArea b = s.boardArea;
        return new PcbSnapshot(pads, tracks, holes, texts, b.defined, b.xMm, b.yMm, b.widthMm, b.heightMm, s.negative);
    }

    private static String name(String user, String app) {
        return user != null && !user.isBlank() ? user : String.valueOf(app);
    }

    public boolean isEmpty() { return pads.isEmpty() && tracks.isEmpty() && holes.isEmpty() && texts.isEmpty() && !boardDefined; }
}
