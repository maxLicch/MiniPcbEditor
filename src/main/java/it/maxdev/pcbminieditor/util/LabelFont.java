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
package it.maxdev.pcbminieditor.util;

import javax.swing.UIManager;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;

/**
 * Carattere delle etichette dei componenti: cresce e si riduce con lo zoom, quindi rispetto al disegno l'etichetta
 * occupa sempre lo stesso spazio. Le misure sono in mm e non dipendono dallo zoom.
 */
public final class LabelFont {

    /** Zoom a cui l'etichetta ha la dimensione normale dei testi dell'interfaccia. Più basso = etichette più grandi. */
    public static final double REFERENCE_ZOOM = 1.5;

    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    private LabelFont() {}

    private static Font base() {
        Font f = UIManager.getFont("Label.font");
        return f != null ? f : new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    }

    public static Font at(double zoom) {
        Font f = base();
        return f.deriveFont((float) (f.getSize2D() * zoom / REFERENCE_ZOOM));
    }

    /** Ingombro del testo in mm rispetto all'inizio della riga di base, con la Y verso il basso. */
    public static Rectangle2D boundsMm(String text, double pixelsPerMmAt100) {
        double k = 1 / (pixelsPerMmAt100 * REFERENCE_ZOOM);
        Rectangle2D b = base().getStringBounds(text, FRC);
        return new Rectangle2D.Double(b.getX() * k, b.getY() * k, b.getWidth() * k, b.getHeight() * k);
    }

    /** Altezza delle maiuscole in mm. */
    public static double capHeightMm(double pixelsPerMmAt100) {
        return base().createGlyphVector(FRC, "H").getVisualBounds().getHeight() / (pixelsPerMmAt100 * REFERENCE_ZOOM);
    }
}
