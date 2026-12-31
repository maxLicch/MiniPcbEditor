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

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

public class Track {
    public int id;
    public String appName;
    public String userName;
    public double x1Mm;
    public double y1Mm;
    public double x2Mm;
    public double y2Mm;
    public double widthMm;
    public boolean selected;
    public boolean showName;
    public double labelOffsetXMm = 0.4;
    public double labelOffsetYMm = 0.4;
    /** Dopo uno specchio l'etichetta si misura dal lato opposto: destro invece di sinistro, inferiore invece di superiore. */
    public boolean labelFlipX, labelFlipY;

    /** Punto di aggancio dell'etichetta, a partire dal punto medio fra gli estremi. */
    public double labelXMm() { return (x1Mm + x2Mm) / 2.0 + (labelFlipX ? -labelOffsetXMm : labelOffsetXMm); }
    public double labelYMm() { return (y1Mm + y2Mm) / 2.0 + (labelFlipY ? -labelOffsetYMm : labelOffsetYMm); }
    public AnchorRef startAnchor = new AnchorRef();
    public AnchorRef endAnchor = new AnchorRef();
    public List<Point2D.Double> bendPoints = new ArrayList<>();

    public List<Point2D.Double> buildPolyline() {
        List<Point2D.Double> pts = new ArrayList<>();
        pts.add(new Point2D.Double(x1Mm, y1Mm));
        for (Point2D.Double bp : bendPoints) {
            pts.add(new Point2D.Double(bp.x, bp.y));
        }
        pts.add(new Point2D.Double(x2Mm, y2Mm));
        return pts;
    }
}