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

import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.List;

/** Risultato della generazione: programmi, geometria per l'anteprima (mm, Y verso l'alto) e avvisi. */
public final class CncJob {

    /** Punto più stretto della punta fra due parti di rame che devono restare separate. */
    public record Conflict(double x1, double y1, double x2, double y2, double gapMm) {}

    /** Foro previsto dal disegno (per l'anteprima). */
    public record HoleMark(double x, double y, double diameterMm) {}

    /** Job da inviare alla macchina: tutti i programmi della stessa lavorazione, una fase per punta. */
    public record Plan(OperationType type, int first, List<CncProgram> programs) {
        public String name() { return CncText.opName(type); }
        /** Punta, o elenco delle punte se le fasi sono più di una. */
        public String tools() {
            if (programs.size() == 1) return programs.get(0).toolLabel;
            StringBuilder sb = new StringBuilder(CncText.get("plan.tools", String.valueOf(programs.size())));
            for (int i = 0; i < programs.size(); i++)
                sb.append(i == 0 ? " " : ", ").append("Ø").append(CncText.n(programs.get(i).settings.effectiveDiameter()));
            return sb.toString();
        }
        public int moves() { return programs.stream().mapToInt(p -> p.moves.size()).sum(); }
        public double seconds() { return programs.stream().mapToDouble(p -> p.estimatedSec).sum(); }
        public JobSpec toSpec() {
            List<JobSpec.Phase> phases = new java.util.ArrayList<>();
            for (CncProgram p : programs) phases.add(new JobSpec.Phase(p.name, p.toolLabel, p.lines));
            return new JobSpec(java.util.UUID.randomUUID().toString(), name(), List.copyOf(phases));
        }
    }

    public final List<CncProgram> programs;
    public final Path2D           copper;
    /** Scheda nelle coordinate pezzo; null se l'Area PCB non è definita. */
    public final Rectangle2D      board;
    public final List<HoleMark>   holes;
    public final List<Conflict>   conflicts;
    public final List<String>     errors;
    public final List<String>     warnings;

    CncJob(List<CncProgram> programs, Path2D copper, Rectangle2D board, List<HoleMark> holes,
           List<Conflict> conflicts, List<String> errors, List<String> warnings) {
        this.programs = List.copyOf(programs); this.copper = copper; this.board = board;
        this.holes = List.copyOf(holes); this.conflicts = List.copyOf(conflicts);
        this.errors = List.copyOf(errors); this.warnings = List.copyOf(warnings);
    }

    /** I job nell'ordine di esecuzione: incisione, foratura, taglio. */
    public List<Plan> plans() {
        List<Plan> out = new java.util.ArrayList<>();
        for (OperationType t : OperationType.values()) {
            List<CncProgram> p = programs.stream().filter(x -> x.type == t).toList();
            if (!p.isEmpty()) out.add(new Plan(t, programs.indexOf(p.get(0)), p));
        }
        return out;
    }
}
