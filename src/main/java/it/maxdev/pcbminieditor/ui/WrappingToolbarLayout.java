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
package it.maxdev.pcbminieditor.ui;

import javax.swing.JSeparator;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

/**
 * Dispone la pulsantiera su una riga e, quando non c'è spazio, va a capo su più righe. I componenti fra due
 * separatori restano insieme; il separatore su cui si va a capo sparisce. Un gruppo più largo della finestra si divide.
 */
public class WrappingToolbarLayout implements LayoutManager {

    private static final int ROW_GAP = 6;

    /** Altezza necessaria se la pulsantiera è larga {@code width}, bordi compresi. */
    public int heightFor(Container bar, int width) { return arrange(bar, width, null); }

    private static Dimension sizeOf(Component c) {
        Dimension p = c.getPreferredSize(), m = c.getMaximumSize();
        return new Dimension(Math.min(p.width, m.width), Math.min(p.height, m.height));
    }

    /** Calcola la posizione di ogni componente (se {@code out} non è null) e restituisce l'altezza totale. */
    private static int arrange(Container bar, int width, Rectangle[] out) {
        Insets in = bar.getInsets();
        int right = width - in.right, x = in.left, y = in.top, rowHeight = 0, n = bar.getComponentCount(), i = 0;
        List<Integer> row = new ArrayList<>();
        Rectangle[] r = new Rectangle[n];
        while (i < n) {
            int first = i, gap = 0, group = 0;
            while (i < n && bar.getComponent(i) instanceof JSeparator) gap += sizeOf(bar.getComponent(i++)).width;
            int content = i;
            while (i < n && !(bar.getComponent(i) instanceof JSeparator)) group += sizeOf(bar.getComponent(i++)).width;
            boolean wrap = !row.isEmpty() && x + gap + group > right;
            for (int k = first; k < i; k++) {
                Dimension d = sizeOf(bar.getComponent(k));
                if (k < content && (wrap || row.isEmpty())) { r[k] = new Rectangle(); continue; }   // niente separatore a inizio riga
                if (!row.isEmpty() && (wrap && k == content || k >= content && x + d.width > right)) {
                    center(r, row, y, rowHeight);
                    y += rowHeight + ROW_GAP; x = in.left; rowHeight = 0;
                }
                r[k] = new Rectangle(x, 0, d.width, d.height);
                row.add(k);
                x += d.width;
                rowHeight = Math.max(rowHeight, d.height);
            }
        }
        center(r, row, y, rowHeight);
        if (out != null) System.arraycopy(r, 0, out, 0, n);
        return y + rowHeight + in.bottom;
    }

    private static void center(Rectangle[] r, List<Integer> row, int y, int rowHeight) {
        for (int k : row) r[k].y = y + (rowHeight - r[k].height) / 2;
        row.clear();
    }

    @Override public void layoutContainer(Container bar) {
        Rectangle[] r = new Rectangle[bar.getComponentCount()];
        arrange(bar, bar.getWidth(), r);
        for (int i = 0; i < r.length; i++) bar.getComponent(i).setBounds(r[i]);
    }

    @Override public Dimension preferredLayoutSize(Container bar) {
        Insets in = bar.getInsets();
        int width = in.left + in.right;
        for (Component c : bar.getComponents()) width += sizeOf(c).width;
        return new Dimension(width, heightFor(bar, width));
    }

    @Override public Dimension minimumLayoutSize(Container bar) { return new Dimension(0, 0); }
    @Override public void addLayoutComponent(String name, Component c) { }
    @Override public void removeLayoutComponent(Component c) { }
}
