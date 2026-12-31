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
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Icona del pannello CNC: mandrino con la punta sopra la piastra. Disegnata in Java2D come {@link RulerIcon}. */
public final class CncIcon implements Icon {

    private final int width;
    private final int height;

    public CncIcon(int width, int height) {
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
            Color light = new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 40);
            double cx = x + width / 2.0, top = y + 1, h = height - 2;

            // Mandrino
            g2.setStroke(new BasicStroke(1.4f));
            RoundRectangle2D.Double spindle = new RoundRectangle2D.Double(cx - h * 0.28, top, h * 0.56, h * 0.42, 3, 3);
            g2.setColor(light); g2.fill(spindle);
            g2.setColor(fg);    g2.draw(spindle);

            // Punta
            Path2D.Double bit = new Path2D.Double();
            bit.moveTo(cx - h * 0.11, top + h * 0.42);
            bit.lineTo(cx + h * 0.11, top + h * 0.42);
            bit.lineTo(cx + h * 0.11, top + h * 0.62);
            bit.lineTo(cx, top + h * 0.80);
            bit.lineTo(cx - h * 0.11, top + h * 0.62);
            bit.closePath();
            g2.fill(bit);

            // Piastra, con l'incisione sotto la punta
            double plateY = top + h * 0.84;
            g2.draw(new Line2D.Double(x + 2, plateY, cx - 3, plateY));
            g2.draw(new Line2D.Double(cx + 3, plateY, x + width - 2, plateY));
            g2.draw(new Line2D.Double(x + 2, top + h, x + width - 2, top + h));
        } finally {
            g2.dispose();
        }
    }
}
