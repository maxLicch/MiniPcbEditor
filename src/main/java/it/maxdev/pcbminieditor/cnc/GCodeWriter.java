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

import it.maxdev.pcbminieditor.util.NumberUtils;

import java.util.ArrayList;
import java.util.List;

/** Scrive il G-code e, insieme, i movimenti corrispondenti: l'anteprima mostra esattamente ciò che verrà inviato. */
final class GCodeWriter {

    /** Velocità dei rapidi usata solo per la stima dei tempi. */
    private static final double RAPID_ESTIMATE_MM_MIN = 1500;

    private final CncSettings       s;
    private final OperationSettings op;
    private final List<String>          lines = new ArrayList<>();
    private final List<CncProgram.Move> moves = new ArrayList<>();
    private double x = 0, y = 0, z;
    private double lastFeed = -1;

    GCodeWriter(CncSettings s, OperationSettings op) {
        this.s = s; this.op = op;
        z = s.safeZMm;
        lines.add("G21 G90 G17 G94");
        lines.add("G54");
        lines.add("G0 Z" + f(s.safeZMm));
        lines.add("M3 S" + Math.round(s.maxRpm * op.spindlePct / 100.0));
        if (s.spinUpSec > 0) lines.add("G4 P" + f(s.spinUpSec));
    }

    double x() { return x; }
    double y() { return y; }

    /** Alza alla quota sicura e si sposta in rapido sopra il punto. */
    void travelTo(double nx, double ny) {
        if (!moves.isEmpty()) rapid(x, y, s.safeZMm);
        rapid(nx, ny, s.safeZMm);
    }

    void rapidZ(double nz) { rapid(x, y, nz); }

    private void rapid(double nx, double ny, double nz) {
        String w = words(nx, ny, nz);
        if (w.isEmpty()) return;
        lines.add("G0" + w);
        move(true, nx, ny, nz, RAPID_ESTIMATE_MM_MIN);
    }

    void plunge(double nz)              { cut(x, y, nz, op.plungeMmMin); }
    void cutTo(double nx, double ny)    { cut(nx, ny, z, op.feedMmMin); }

    private void cut(double nx, double ny, double nz, double feed) {
        String w = words(nx, ny, nz);
        if (w.isEmpty()) return;
        String fw = "";
        if (feed != lastFeed) { fw = " F" + f(feed); lastFeed = feed; }
        lines.add("G1" + w + fw);
        move(false, nx, ny, nz, feed);
    }

    CncProgram finish(OperationType type, String name, String toolLabel) {
        rapid(x, y, s.endZMm);
        lines.add("M5");
        rapid(0, 0, s.endZMm);
        lines.add("M2");
        return new CncProgram(type, name, toolLabel, op, lines, moves, s.spinUpSec);
    }

    private void move(boolean rapid, double nx, double ny, double nz, double feed) {
        moves.add(new CncProgram.Move(rapid, x, y, z, nx, ny, nz, feed, lines.size() - 1));
        x = nx; y = ny; z = nz;
    }

    /** Solo gli assi che cambiano, alla risoluzione di scrittura. */
    private String words(double nx, double ny, double nz) {
        StringBuilder sb = new StringBuilder();
        // Il primo spostamento scrive sempre X e Y: la posizione di partenza reale non è nota
        boolean first = moves.isEmpty();
        if (first || !f(nx).equals(f(x))) sb.append(" X").append(f(nx));
        if (first || !f(ny).equals(f(y))) sb.append(" Y").append(f(ny));
        if (!f(nz).equals(f(z))) sb.append(" Z").append(f(nz));
        return sb.toString();
    }

    static String f(double v) {
        String t = NumberUtils.floatInvariant(v, 3);
        return t.equals("-0.000") ? "0.000" : t;
    }
}
