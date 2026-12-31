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

/** Lavorazioni previste: ognuna ha punta, mandrino, discesa Z e avanzamenti propri. */
public enum OperationType {
    ENGRAVE("engrave"), DRILL("drill"), CUT("cut");

    /** Prefisso delle chiavi nel file di impostazioni e dei testi in messages.properties. */
    public final String key;
    OperationType(String key) { this.key = key; }
}
