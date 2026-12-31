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

public class PropertyValueRenderer implements TableCellRenderer {

    private final JLabel label = new JLabel();
    private final JCheckBox checkBox = new JCheckBox();

    public PropertyValueRenderer() {
        label.setOpaque(true);
        label.setBorder(new EmptyBorder(0, 8, 0, 8));
        checkBox.setOpaque(true);
        checkBox.setHorizontalAlignment(SwingConstants.LEFT);
        checkBox.setBorder(new EmptyBorder(0, 8, 0, 8));
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value,
            boolean isSelected, boolean hasFocus, int row, int column) {
        Color bg = isSelected ? table.getSelectionBackground() : Color.WHITE;
        if (value instanceof Boolean bool) {
            checkBox.setSelected(bool);
            checkBox.setBackground(bg);
            return checkBox;
        }
        label.setText(value == null ? "" : String.valueOf(value));
        label.setBackground(bg);
        label.setForeground(new Color(25, 32, 42));
        return label;
    }
}