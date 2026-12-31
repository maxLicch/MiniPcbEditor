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
import java.awt.*;

public class PropertyValueEditor extends AbstractCellEditor implements javax.swing.table.TableCellEditor {

    private final JTextField textField = new JTextField();
    private final JCheckBox checkBox = new JCheckBox();
    private Component currentEditor;

    public PropertyValueEditor() {
        textField.setBorder(new EmptyBorder(0, 8, 0, 8));
        checkBox.setOpaque(false);
        checkBox.setHorizontalAlignment(SwingConstants.LEFT);
        checkBox.addActionListener(e -> stopCellEditing());
    }

    @Override
    public Component getTableCellEditorComponent(JTable table, Object value,
            boolean isSelected, int row, int column) {
        if (value instanceof Boolean bool) {
            checkBox.setSelected(bool);
            currentEditor = checkBox;
            return checkBox;
        }
        textField.setText(value == null ? "" : String.valueOf(value));
        currentEditor = textField;
        return textField;
    }

    @Override
    public Object getCellEditorValue() {
        return currentEditor == checkBox ? checkBox.isSelected() : textField.getText();
    }
}