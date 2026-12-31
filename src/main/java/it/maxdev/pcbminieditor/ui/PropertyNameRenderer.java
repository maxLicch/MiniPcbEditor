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

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.TableCellRenderer;
import java.awt.*;

public class PropertyNameRenderer extends JLabel implements TableCellRenderer {

    public PropertyNameRenderer() {
        setOpaque(true);
        setFont(getFont().deriveFont(Font.BOLD, 12f));
        setForeground(new Color(55, 67, 82));
        setBorder(new EmptyBorder(0, 10, 0, 8));
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value,
            boolean isSelected, boolean hasFocus, int row, int column) {
        setText(value == null ? "" : String.valueOf(value));
        setBackground(isSelected ? table.getSelectionBackground() : Color.WHITE);
        return this;
    }
}