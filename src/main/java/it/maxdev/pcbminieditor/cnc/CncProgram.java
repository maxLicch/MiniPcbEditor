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

import java.util.List;

/**
 * Programma G-code di una singola punta. GRBL 1.1 non gestisce il cambio utensile (M6), perciò ogni punta
 * ha il proprio programma: fra uno e l'altro si cambia punta e si rifà lo zero Z.
 */
public final class CncProgram {

    /** Movimento lineare nelle coordinate pezzo; {@code line} è l'indice della riga G-code che lo produce. */
    public record Move(boolean rapid, double x0, double y0, double z0,
                       double x1, double y1, double z1, double feed, int line) {
        public double length() {
            double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    public final OperationType     type;
    public final String            name;
    public final String            toolLabel;
    /** Parametri usati (copia): servono all'anteprima per la larghezza di taglio. */
    public final OperationSettings settings;
    public final List<String>      lines;
    public final List<Move>        moves;
    public final double            cutLengthMm;
    public final double            estimatedSec;
    /** Ingombro del centro punta: minX, minY, maxX, maxY. */
    public final double[]          bounds;

    CncProgram(OperationType type, String name, String toolLabel, OperationSettings settings,
               List<String> lines, List<Move> moves, double extraSec) {
        this.type = type; this.name = name; this.toolLabel = toolLabel; this.settings = settings;
        this.lines = List.copyOf(lines); this.moves = List.copyOf(moves);
        double len = 0, sec = extraSec;
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Move m : moves) {
            if (!m.rapid()) len += m.length();
            sec += m.length() / m.feed() * 60.0;
            b[0] = Math.min(b[0], m.x1()); b[1] = Math.min(b[1], m.y1());
            b[2] = Math.max(b[2], m.x1()); b[3] = Math.max(b[3], m.y1());
        }
        cutLengthMm = len; estimatedSec = sec; bounds = b;
    }
}
