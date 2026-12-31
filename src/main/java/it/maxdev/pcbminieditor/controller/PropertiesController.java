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
package it.maxdev.pcbminieditor.controller;

import it.maxdev.pcbminieditor.model.*;
import it.maxdev.pcbminieditor.ui.PropertyRow;
import it.maxdev.pcbminieditor.ui.PropertyTableModel;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public class PropertiesController {

    private final EditorState      state;
    private final EditorController ctrl;
    private final PropertyTableModel tableModel;
    private final JTable           propertyTable;
    private final JLabel           posXValue, posYValue, posWValue, posHValue;
    private final JTextField       edtUserObjName;
    private final JTextField       edtSpecificValue;
    private final JTextField       edtBoardHeightValue;
    private final JCheckBox        chkShowName;
    private final EditorUiCallbacks ui;

    private boolean updatingProperties = false;

    public PropertiesController(EditorState state, EditorController ctrl, EditorUiCallbacks ui,
                                PropertyTableModel tableModel, JTable propertyTable,
                                JLabel posXValue, JLabel posYValue, JLabel posWValue, JLabel posHValue,
                                JTextField edtUserObjName, JTextField edtSpecificValue,
                                JTextField edtBoardHeightValue, JCheckBox chkShowName) {
        this.state               = state;
        this.ctrl                = ctrl;
        this.ui                  = ui;
        this.tableModel          = tableModel;
        this.propertyTable       = propertyTable;
        this.posXValue           = posXValue;
        this.posYValue           = posYValue;
        this.posWValue           = posWValue;
        this.posHValue           = posHValue;
        this.edtUserObjName      = edtUserObjName;
        this.edtSpecificValue    = edtSpecificValue;
        this.edtBoardHeightValue = edtBoardHeightValue;
        this.chkShowName         = chkShowName;
    }

    public void updatePropertiesPanel() {
        if (updatingProperties) return;
        updatingProperties = true;
        try {
            List<PropertyRow> rows = new ArrayList<>();
            HitInfo[] hitOut = new HitInfo[1];
            int selectedCount = ctrl.selectedObjectsCount();
            posXValue.setText("-"); posYValue.setText("-"); posWValue.setText("-"); posHValue.setText("-");

            if (ctrl.getSingleSelectedObject(hitOut)) {
                HitInfo hit = hitOut[0];
                if (hit.type == ObjectType.PAD) {
                    Pad p = ctrl.getPad(hit.index);
                    if (p != null) {
                        rows.add(new PropertyRow(Messages.get("prop.type"), p.shape == PadShape.ROUND ? Messages.get("prop.val.roundPad") : Messages.get("prop.val.rectPad"), false));
                        rows.add(new PropertyRow(Messages.get("prop.appName"), p.appName, false));
                        rows.add(new PropertyRow(Messages.get("prop.userName"), p.userName, true));
                        rows.add(new PropertyRow(Messages.get("prop.showName"), p.showName, true));
                        rows.add(new PropertyRow(p.shape == PadShape.ROUND ? Messages.get("prop.radius") : Messages.get("prop.widthMm"),
                                NumberUtils.fmt(p.shape == PadShape.ROUND ? p.widthMm / 2.0 : p.widthMm), true));
                        if (p.shape == PadShape.RECTANGULAR)
                            rows.add(new PropertyRow(Messages.get("prop.heightMm"), NumberUtils.fmt(p.heightMm), true));
                        edtUserObjName.setText(p.userName);
                        edtSpecificValue.setText(NumberUtils.fmt(p.shape == PadShape.ROUND ? p.widthMm / 2.0 : p.widthMm));
                        edtBoardHeightValue.setText(NumberUtils.fmt(p.heightMm));
                        chkShowName.setSelected(p.showName);
                        posXValue.setText(NumberUtils.fmt(p.xMm)); posYValue.setText(NumberUtils.fmt(p.yMm));
                        posWValue.setText(NumberUtils.fmt(p.widthMm)); posHValue.setText(NumberUtils.fmt(p.heightMm));
                    }
                } else if (hit.type == ObjectType.TRACK) {
                    Track t = ctrl.getTrack(hit.index);
                    if (t != null) {
                        rows.add(new PropertyRow(Messages.get("prop.type"), Messages.get("prop.val.track"), false));
                        rows.add(new PropertyRow(Messages.get("prop.appName"), t.appName, false));
                        rows.add(new PropertyRow(Messages.get("prop.userName"), t.userName, true));
                        rows.add(new PropertyRow(Messages.get("prop.showName"), t.showName, true));
                        rows.add(new PropertyRow(Messages.get("prop.thickness"), NumberUtils.fmt(t.widthMm), true));
                        edtUserObjName.setText(t.userName);
                        edtSpecificValue.setText(NumberUtils.fmt(t.widthMm));
                        chkShowName.setSelected(t.showName);
                        double minX = Math.min(t.x1Mm, t.x2Mm), minY = Math.min(t.y1Mm, t.y2Mm);
                        double maxX = Math.max(t.x1Mm, t.x2Mm), maxY = Math.max(t.y1Mm, t.y2Mm);
                        for (var bp : t.bendPoints) { minX = Math.min(minX, bp.x); minY = Math.min(minY, bp.y); maxX = Math.max(maxX, bp.x); maxY = Math.max(maxY, bp.y); }
                        posXValue.setText(NumberUtils.fmt(minX)); posYValue.setText(NumberUtils.fmt(minY));
                        posWValue.setText(NumberUtils.fmt(maxX - minX)); posHValue.setText(NumberUtils.fmt(maxY - minY));
                    }
                } else if (hit.type == ObjectType.HOLE) {
                    Hole h = hit.index < state.holes.size() ? state.holes.get(hit.index) : null;
                    if (h != null) {
                        rows.add(new PropertyRow(Messages.get("prop.type"), Messages.get("prop.val.hole"), false));
                        rows.add(new PropertyRow(Messages.get("prop.appName"), h.appName, false));
                        rows.add(new PropertyRow(Messages.get("prop.userName"), h.userName, true));
                        rows.add(new PropertyRow(Messages.get("prop.radius"), NumberUtils.fmt(h.radiusMm), true));
                        edtUserObjName.setText(h.userName);
                        edtSpecificValue.setText(NumberUtils.fmt(h.radiusMm));
                        posXValue.setText(NumberUtils.fmt(h.xMm)); posYValue.setText(NumberUtils.fmt(h.yMm));
                        posWValue.setText(NumberUtils.fmt(h.radiusMm * 2.0)); posHValue.setText(NumberUtils.fmt(h.radiusMm * 2.0));
                    }
                } else if (hit.type == ObjectType.TEXT && hit.index < state.texts.size()) {
                    PcbText t = state.texts.get(hit.index);
                    rows.add(new PropertyRow(Messages.get("prop.type"), Messages.get("prop.val.text"), false));
                    rows.add(new PropertyRow(Messages.get("prop.appName"), t.appName, false));
                    rows.add(new PropertyRow(Messages.get("prop.text"), t.text, true));
                    rows.add(new PropertyRow(Messages.get("prop.textHeight"), NumberUtils.fmt(t.heightMm), true));
                    rows.add(new PropertyRow(Messages.get("prop.monospaced"), t.monospaced, true));
                    rows.add(new PropertyRow(Messages.get("prop.millInside"), t.millInside, true));
                    rows.add(new PropertyRow(Messages.get("prop.mirrored"), t.isMirrored(), true));
                    rows.add(new PropertyRow(Messages.get("prop.flipWithBoard"), t.flipWithBoard, true));
                    var b = TextOutlines.bounds(t);
                    posXValue.setText(NumberUtils.fmt(b.getX())); posYValue.setText(NumberUtils.fmt(b.getY()));
                    posWValue.setText(NumberUtils.fmt(b.getWidth())); posHValue.setText(NumberUtils.fmt(b.getHeight()));
                }
            } else if (selectedCount > 1) {
                ObjectType ht = ctrl.getHomogeneousSelectionType();
                rows.add(new PropertyRow(Messages.get("prop.type"),
                        ht == ObjectType.PAD ? Messages.get("prop.val.multiplePads")
                      : ht == ObjectType.TRACK ? Messages.get("prop.val.multipleTracks")
                      : ht == ObjectType.HOLE ? Messages.get("prop.val.multipleHoles")
                      : ht == ObjectType.TEXT ? Messages.get("prop.val.multipleTexts")
                      : Messages.get("prop.val.mixedSelection"), false));
                rows.add(new PropertyRow(Messages.get("prop.appName"), Messages.get("prop.val.multipleSelection", selectedCount), false));
                if (ht != ObjectType.NONE) {
                    if (ht == ObjectType.PAD) {
                        rows.add(new PropertyRow(Messages.get("prop.showName"), ctrl.allSelectedShowName(), true));
                        PadShape[] sh = new PadShape[1];
                        if (ctrl.selectedPadsHaveSameShape(sh))
                            rows.add(new PropertyRow(sh[0] == PadShape.ROUND ? Messages.get("prop.radius") : Messages.get("prop.widthMm"), "", true));
                    } else if (ht == ObjectType.TRACK) {
                        rows.add(new PropertyRow(Messages.get("prop.showName"), ctrl.allSelectedShowName(), true));
                        rows.add(new PropertyRow(Messages.get("prop.thickness"), "", true));
                    } else if (ht == ObjectType.HOLE) {
                        rows.add(new PropertyRow(Messages.get("prop.radius"), "", true));
                    } else if (ht == ObjectType.TEXT) {
                        boolean mono = true, inside = true, flip = true;       // la spunta c'è solo se vale per tutte
                        for (PcbText t : state.texts) if (t.selected) { mono &= t.monospaced; inside &= t.millInside; flip &= t.flipWithBoard; }
                        rows.add(new PropertyRow(Messages.get("prop.textHeight"), "", true));
                        rows.add(new PropertyRow(Messages.get("prop.monospaced"), mono, true));
                        rows.add(new PropertyRow(Messages.get("prop.millInside"), inside, true));
                        rows.add(new PropertyRow(Messages.get("prop.flipWithBoard"), flip, true));
                    }
                }
                chkShowName.setSelected(Boolean.TRUE.equals(ctrl.allSelectedShowName()));
            } else if (state.boardArea.defined) {
                rows.add(new PropertyRow(Messages.get("prop.type"), Messages.get("prop.val.boardArea"), false));
                rows.add(new PropertyRow(Messages.get("prop.appName"), "PCB_AREA", false));
                rows.add(new PropertyRow(Messages.get("prop.widthMm"), NumberUtils.fmt(state.boardArea.widthMm), true));
                rows.add(new PropertyRow(Messages.get("prop.heightMm"), NumberUtils.fmt(state.boardArea.heightMm), true));
                edtSpecificValue.setText(NumberUtils.fmt(state.boardArea.widthMm));
                edtBoardHeightValue.setText(NumberUtils.fmt(state.boardArea.heightMm));
                posXValue.setText(NumberUtils.fmt(state.boardArea.xMm)); posYValue.setText(NumberUtils.fmt(state.boardArea.yMm));
                posWValue.setText(NumberUtils.fmt(state.boardArea.widthMm)); posHValue.setText(NumberUtils.fmt(state.boardArea.heightMm));
            } else {
                rows.add(new PropertyRow(Messages.get("prop.type"), Messages.get("prop.val.noSelection"), false));
                rows.add(new PropertyRow(Messages.get("prop.appName"), "-", false));
                rows.add(new PropertyRow(Messages.get("prop.userName"), "-", false));
                rows.add(new PropertyRow(Messages.get("prop.showName"), Boolean.FALSE, false));
            }
            if (!tableModel.hasSameRows(rows)) {
                // Le righe cambiano sotto una cella aperta: il testo non deve finire su un'altra proprietà o un altro componente
                if (propertyTable.isEditing()) propertyTable.getCellEditor().cancelCellEditing();
                tableModel.setRows(rows);
            }
            int tableHeight = Math.max(4, propertyTable.getRowCount()) * propertyTable.getRowHeight();
            propertyTable.setPreferredScrollableViewportSize(new Dimension(320, tableHeight));
        } finally {
            updatingProperties = false;
        }
    }

    /** Accoglie il valore della cella che si sta modificando, come se fosse stato premuto Invio. */
    public void commitPropertyEdit() {
        if (propertyTable.isEditing()) propertyTable.getCellEditor().stopCellEditing();
    }

    /** Scrive nel campo senza far scattare il suo listener: la modifica si applica una volta sola, con un solo annullamento. */
    private void setQuietly(JTextField field, String text) {
        updatingProperties = true;
        try { field.setText(text); } finally { updatingProperties = false; }
    }

    public void applyPropertyTableEdit(String name, Object value) {
        if (updatingProperties) return;
        String textValue = value == null ? "" : String.valueOf(value).trim();
        if (applyTextEdit(name, value, textValue)) { updatePropertiesPanel(); return; }
        if (Messages.get("prop.userName").equals(name))  { setQuietly(edtUserObjName, textValue); edtUserObjNameChange(); updatePropertiesPanel(); return; }
        if (Messages.get("prop.showName").equals(name) && value instanceof Boolean bool) { chkShowName.setSelected(bool); chkShowNameClick(); updatePropertiesPanel(); return; }
        if (Messages.get("prop.radius").equals(name) || Messages.get("prop.widthMm").equals(name) || Messages.get("prop.thickness").equals(name)) { setQuietly(edtSpecificValue, textValue); edtSpecificValueChange(); updatePropertiesPanel(); return; }
        if (Messages.get("prop.heightMm").equals(name)) {
            HitInfo[] out = new HitInfo[1];
            if (ctrl.getSingleSelectedObject(out) && out[0].type == ObjectType.PAD) {
                double v = NumberUtils.parseInvariantFloatDef(textValue, -1.0);
                Pad p = ctrl.getPad(out[0].index);
                if (p != null && v > 0) { ctrl.pushUndoSnapshot(); p.heightMm = v; if (p.shape == PadShape.ROUND) p.widthMm = v; ctrl.resolveAllTrackAnchors(); ui.repaintCanvas(); }
            } else { setQuietly(edtBoardHeightValue, textValue); edtBoardHeightValueChange(); }
            updatePropertiesPanel();
        }
    }

    /** Proprietà delle scritte selezionate; false se il nome non è di una proprietà delle scritte. */
    private boolean applyTextEdit(String name, Object value, String textValue) {
        java.util.function.Consumer<PcbText> change;
        if (Messages.get("prop.text").equals(name)) {
            String clean = TextOutlines.clean(textValue);
            if (clean.isEmpty()) return true;                    // una scritta vuota non si vedrebbe più: resta la precedente
            change = t -> t.text = clean;
        } else if (Messages.get("prop.textHeight").equals(name)) {
            double h = NumberUtils.parseInvariantFloatDef(textValue, -1.0);
            if (!TextOutlines.validHeight(h)) return true;
            change = t -> t.heightMm = h;
        } else if (Messages.get("prop.monospaced").equals(name) && value instanceof Boolean b) change = t -> t.monospaced = b;
        else if (Messages.get("prop.millInside").equals(name) && value instanceof Boolean b)   change = t -> t.millInside = b;
        else if (Messages.get("prop.flipWithBoard").equals(name) && value instanceof Boolean b) change = t -> t.flipWithBoard = b;
        else if (Messages.get("prop.mirrored").equals(name) && value instanceof Boolean b)
            change = t -> { if (t.isMirrored() != b) TextOutlines.setMirrored(t, b); };
        else return false;
        if (ctrl.selectedTextsCount() == 0) return true;
        ctrl.pushUndoSnapshot();
        for (PcbText t : state.texts) if (t.selected) change.accept(t);
        ui.repaintCanvas();
        return true;
    }

    public void edtUserObjNameChange() {
        if (updatingProperties) return;
        HitInfo[] out = new HitInfo[1]; if (!ctrl.getSingleSelectedObject(out)) return;
        ctrl.pushUndoSnapshot();
        HitInfo hit = out[0];
        if (hit.type == ObjectType.PAD)   { Pad p   = ctrl.getPad(hit.index);   if (p != null) p.userName = edtUserObjName.getText(); }
        if (hit.type == ObjectType.TRACK) { Track t = ctrl.getTrack(hit.index); if (t != null) t.userName = edtUserObjName.getText(); }
        if (hit.type == ObjectType.HOLE && hit.index < state.holes.size()) state.holes.get(hit.index).userName = edtUserObjName.getText();
        ui.repaintCanvas();
    }

    public void edtSpecificValueChange() {
        if (updatingProperties) return;
        double value = NumberUtils.parseInvariantFloatDef(edtSpecificValue.getText(), -1.0);
        if (value <= 0.0) return;
        HitInfo[] out = new HitInfo[1];
        if (!ctrl.getSingleSelectedObject(out)) {
            int selCount = ctrl.selectedObjectsCount();
            if (selCount > 1) {
                ObjectType type = ctrl.getHomogeneousSelectionType();
                if (type == ObjectType.PAD) {
                    PadShape[] shapeOut = new PadShape[1]; if (!ctrl.selectedPadsHaveSameShape(shapeOut)) return;
                    ctrl.pushUndoSnapshot();
                    for (Pad p : state.pads) if (p.selected) {
                        if (shapeOut[0] == PadShape.ROUND) { p.widthMm = value * 2.0; p.heightMm = value * 2.0; } else p.widthMm = value;
                    }
                } else if (type == ObjectType.TRACK) {
                    ctrl.pushUndoSnapshot(); for (Track t : state.tracks) if (t.selected) t.widthMm = value;
                } else if (type == ObjectType.HOLE) {
                    ctrl.pushUndoSnapshot(); for (Hole h : state.holes) if (h.selected) h.radiusMm = value;
                } else return;
                ctrl.resolveAllTrackAnchors(); ui.repaintCanvas(); return;
            }
            if (state.boardArea.defined) { ctrl.pushUndoSnapshot(); state.boardArea.widthMm = value; ui.repaintCanvas(); }
            return;
        }
        ctrl.pushUndoSnapshot();
        HitInfo hit = out[0];
        if (hit.type == ObjectType.PAD) {
            Pad p = ctrl.getPad(hit.index); if (p == null) return;
            if (p.shape == PadShape.ROUND) { p.widthMm = value * 2.0; p.heightMm = value * 2.0; } else p.widthMm = value;
        } else if (hit.type == ObjectType.TRACK) {
            Track t = ctrl.getTrack(hit.index); if (t == null) return; t.widthMm = value;
        } else if (hit.type == ObjectType.HOLE && hit.index < state.holes.size()) {
            state.holes.get(hit.index).radiusMm = value;
        }
        ctrl.resolveAllTrackAnchors(); ui.repaintCanvas();
    }

    public void edtBoardHeightValueChange() {
        if (updatingProperties || !state.boardArea.defined) return;
        HitInfo[] out = new HitInfo[1]; if (ctrl.getSingleSelectedObject(out)) return;
        double value = NumberUtils.parseInvariantFloatDef(edtBoardHeightValue.getText(), -1.0);
        if (value <= 0.0) return;
        ctrl.pushUndoSnapshot(); state.boardArea.heightMm = value; ui.repaintCanvas();
    }

    public void chkShowNameClick() {
        if (updatingProperties) return;
        boolean nv = chkShowName.isSelected();
        HitInfo[] out = new HitInfo[1];
        if (!ctrl.getSingleSelectedObject(out)) {
            if (ctrl.selectedObjectsCount() > 1 && ctrl.getHomogeneousSelectionType() != ObjectType.NONE) {
                ctrl.pushUndoSnapshot();
                for (Pad p   : state.pads)   if (p.selected) p.showName = nv;
                for (Track t : state.tracks) if (t.selected) t.showName = nv;
                ui.repaintCanvas();
            }
            return;
        }
        ctrl.pushUndoSnapshot();
        HitInfo hit = out[0];
        if (hit.type == ObjectType.PAD)   { Pad p   = ctrl.getPad(hit.index);   if (p != null) p.showName = nv; }
        if (hit.type == ObjectType.TRACK) { Track t = ctrl.getTrack(hit.index); if (t != null) t.showName = nv; }
        ui.repaintCanvas();
    }
}
