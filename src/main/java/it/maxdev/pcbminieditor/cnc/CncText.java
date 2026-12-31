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

import it.maxdev.pcbminieditor.util.Messages;

/** Accesso ai testi del modulo CNC (chiavi {@code cnc.*} di messages.properties). */
public final class CncText {
    private CncText() {}
    public static String get(String key)                 { return Messages.get("cnc." + key); }
    public static String get(String key, Object... args) { return Messages.get("cnc." + key, args); }
    public static String opName(OperationType t)         { return get("op." + t.key); }
    /** Numero con al più 3 decimali, senza zeri finali: i testi MessageFormat ricevono stringhe già pronte. */
    public static String n(double v) {
        String s = it.maxdev.pcbminieditor.util.NumberUtils.floatInvariant(v, 3);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.equals("-0") ? "0" : s;
    }
}
