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

/** Parametri di una lavorazione. Le profondità sono positive verso il basso rispetto allo zero Z. */
public final class OperationSettings {
    public boolean  enabled = true;
    public ToolType toolType = ToolType.CYLINDRICAL;
    /** Diametro della punta cilindrica; per la punta a V è il diametro del gambo (limite massimo del cono). */
    public double diameterMm = 0.8;
    /** Punta a V: larghezza del piatto in punta (0 = punta ideale). */
    public double tipMm = 0.1;
    /** Punta a V: angolo totale al vertice, in gradi. */
    public double angleDeg = 30;
    public double spindlePct = 100;
    public double depthMm = 0.1;
    /** Profondità massima per passata; se >= depthMm la lavorazione è a passata singola. */
    public double stepMm = 0.1;
    public double feedMmMin = 200;
    public double plungeMmMin = 60;

    /** Diametro effettivo di taglio a filo della superficie quando la punta è scesa di {@code depth}. */
    public double diameterAt(double depth) {
        if (toolType == ToolType.CYLINDRICAL) return diameterMm;
        double d = tipMm + 2.0 * Math.max(0, depth) * Math.tan(Math.toRadians(angleDeg / 2.0));
        return Math.min(d, diameterMm);
    }

    /** Diametro effettivo alla profondità impostata. */
    public double effectiveDiameter() { return diameterAt(depthMm); }

    /** Profondità con cui una punta a V incide la larghezza indicata; NaN se non ottenibile. */
    public double depthForWidth(double width) {
        if (toolType != ToolType.V_BIT || width <= tipMm || width > diameterMm) return Double.NaN;
        return (width - tipMm) / (2.0 * Math.tan(Math.toRadians(angleDeg / 2.0)));
    }

    public OperationSettings copy() {
        OperationSettings c = new OperationSettings();
        c.enabled = enabled; c.toolType = toolType; c.diameterMm = diameterMm; c.tipMm = tipMm;
        c.angleDeg = angleDeg; c.spindlePct = spindlePct; c.depthMm = depthMm; c.stepMm = stepMm;
        c.feedMmMin = feedMmMin; c.plungeMmMin = plungeMmMin;
        return c;
    }
}
