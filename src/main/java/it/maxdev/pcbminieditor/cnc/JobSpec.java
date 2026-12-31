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

import java.io.IOException;
import java.util.List;

/** Job da eseguire: una fase per ogni punta. Fra una fase e l'altra la macchina si ferma per il cambio punta. */
public record JobSpec(String id, String name, List<Phase> phases) {

    public record Phase(String name, String tool, List<String> lines) {}

    /** Limite prudenziale di GRBL 1.1 (80 caratteri compreso il terminatore). */
    static final int LINE_MAX = 78;

    public int totalLines() {
        int n = 0;
        for (Phase p : phases) n += p.lines().size();
        return n;
    }

    /** Ammette solo righe G-code semplici: niente comandi $ né caratteri realtime. */
    public void validate() throws IOException {
        if (phases.isEmpty()) throw new IOException(CncText.get("err.jobEmpty"));
        for (Phase p : phases) {
            if (p.lines().isEmpty()) throw new IOException(CncText.get("err.jobEmpty"));
            for (String l : p.lines()) {
                if (l.length() > LINE_MAX) throw new IOException(CncText.get("err.lineLong"));
                if (!l.matches("[A-Z0-9 .\\-]+")) throw new IOException(CncText.get("err.jobLine", l));
            }
        }
    }
}
