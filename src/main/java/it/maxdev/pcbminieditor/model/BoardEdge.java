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
package it.maxdev.pcbminieditor.model;

/**
 * Lati dell'Area PCB, come bitmask: un lato singolo ridimensiona in una direzione,
 * la combinazione di due lati adiacenti (angolo) ridimensiona in entrambe.
 */
public final class BoardEdge {
    public static final int NONE   = 0;
    public static final int LEFT   = 1;
    public static final int RIGHT  = 1 << 1;
    public static final int TOP    = 1 << 2;
    public static final int BOTTOM = 1 << 3;

    private BoardEdge() {}

    public static boolean has(int mask, int edge) { return (mask & edge) != 0; }
}
