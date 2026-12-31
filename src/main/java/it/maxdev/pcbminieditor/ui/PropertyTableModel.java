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

import javax.swing.table.AbstractTableModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

public class PropertyTableModel extends AbstractTableModel {

    private final List<PropertyRow> rows = new ArrayList<>();
    private final BiConsumer<String, Object> onEdit;

    public PropertyTableModel(BiConsumer<String, Object> onEdit) {
        this.onEdit = onEdit;
    }

    public void setRows(List<PropertyRow> newRows) {
        rows.clear();
        rows.addAll(newRows);
        fireTableDataChanged();
    }

    public boolean hasSameRows(List<PropertyRow> other) {
        if (other.size() != rows.size()) return false;
        for (int i = 0; i < rows.size(); i++) {
            PropertyRow a = rows.get(i), b = other.get(i);
            if (a.editable != b.editable || !a.name.equals(b.name) || !Objects.equals(a.value, b.value)) return false;
        }
        return true;
    }

    @Override
    public int getRowCount() { return rows.size(); }

    @Override
    public int getColumnCount() { return 2; }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        PropertyRow row = rows.get(rowIndex);
        return columnIndex == 0 ? row.name : row.value;
    }

    @Override
    public void setValueAt(Object value, int rowIndex, int columnIndex) {
        if (columnIndex != 1 || rowIndex < 0 || rowIndex >= rows.size()) return;
        PropertyRow row = rows.get(rowIndex);
        if (!row.editable) return;
        // Cella aperta e lasciata com'era: niente passo di annullamento e niente arrotondamento al valore mostrato
        if (Objects.equals(value, row.value == null ? "" : row.value)) return;
        row.value = value;
        fireTableCellUpdated(rowIndex, columnIndex);
        onEdit.accept(row.name, value);
    }

    @Override
    public boolean isCellEditable(int rowIndex, int columnIndex) {
        return columnIndex == 1 && rowIndex >= 0 && rowIndex < rows.size() && rows.get(rowIndex).editable;
    }
}