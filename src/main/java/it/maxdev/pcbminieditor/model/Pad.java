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

public class Pad {
    public int id;
    public String appName;
    public String userName;
    public double xMm;
    public double yMm;
    public double widthMm;
    public double heightMm;
    public double drillMm;
    public PadShape shape;
    public boolean selected;
    public boolean showName;
    public double labelOffsetXMm = 0.4;
    public double labelOffsetYMm = 0.4;
    /** Dopo uno specchio l'etichetta si misura dal lato opposto: destro invece di sinistro, inferiore invece di superiore. */
    public boolean labelFlipX, labelFlipY;

    /** Punto di aggancio dell'etichetta: inizio della riga di base, o l'angolo speculare se ribaltata. */
    public double labelXMm() { return labelFlipX ? xMm + widthMm / 2.0 - labelOffsetXMm : xMm - widthMm / 2.0 + labelOffsetXMm; }
    public double labelYMm() { return labelFlipY ? yMm + heightMm / 2.0 - labelOffsetYMm : yMm - heightMm / 2.0 + labelOffsetYMm; }
}