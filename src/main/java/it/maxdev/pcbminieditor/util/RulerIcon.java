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

import javax.swing.*;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/**
 * Icona "righello" disegnata in Java2D (nessuna risorsa da caricare, quindi nessun metadata per native-image).
 * Usa il colore di primo piano del componente, così segue il tema FlatLaf e lo stato del pulsante.
 */
public final class RulerIcon implements Icon {

    private final int width;
    private final int height;

    public RulerIcon(int width, int height) {
        this.width = width;
        this.height = height;
    }

    @Override public int getIconWidth()  { return width; }
    @Override public int getIconHeight() { return height; }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            Color fg = c != null ? c.getForeground() : Color.DARK_GRAY;
            if (c != null && !c.isEnabled()) fg = UIManager.getColor("Label.disabledForeground");
            if (fg == null) fg = Color.DARK_GRAY;

            // Corpo del righello, leggermente inclinato
            double bodyH = height * 0.55;
            double bx = x + 1.0, by = y + (height - bodyH) / 2.0, bw = width - 2.0;
            g2.rotate(Math.toRadians(-12), x + width / 2.0, y + height / 2.0);
            RoundRectangle2D.Double body = new RoundRectangle2D.Double(bx, by, bw, bodyH, 3, 3);
            g2.setColor(new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 40));
            g2.fill(body);
            g2.setColor(fg);
            g2.setStroke(new BasicStroke(1.4f));
            g2.draw(body);

            // Tacche: lunga a metà, medie sulle pari, corte sulle dispari
            g2.setStroke(new BasicStroke(1.0f));
            int ticks = 10;
            double step = (bw - 4.0) / ticks;
            for (int i = 1; i < ticks; i++) {
                double tx = bx + 2.0 + i * step;
                double len = (i % 5 == 0) ? bodyH * 0.65 : (i % 2 == 0 ? bodyH * 0.45 : bodyH * 0.30);
                g2.draw(new java.awt.geom.Line2D.Double(tx, by, tx, by + len));
            }
        } finally {
            g2.dispose();
        }
    }
}
