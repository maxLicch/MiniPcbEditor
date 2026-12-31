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

/** Scritta da incidere sulla scheda. (xMm, yMm) è l'inizio della riga di base: l'angolo in basso a sinistra delle maiuscole. */
public class PcbText {
    public int     id;
    public String  appName;
    public String  text = "";
    public double  xMm;
    public double  yMm;
    /** Altezza delle lettere maiuscole. */
    public double  heightMm = 3.0;
    /** Tutti i caratteri della stessa larghezza. */
    public boolean monospaced;
    /** true: fresa anche l'interno delle lettere; false: solo il contorno. */
    public boolean millInside;
    /** Con lo specchio del disegno: true ribalta anche le lettere, false sposta soltanto la scritta. */
    public boolean flipWithBoard;
    /** Ribaltamenti rispetto agli assi, applicati dallo specchio del disegno o dalla proprietà "specchiato". */
    public boolean flipX, flipY;
    public boolean selected;

    /** Vero se la scritta si legge al contrario. */
    public boolean isMirrored() { return flipX != flipY; }
}
