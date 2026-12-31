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
import it.maxdev.pcbminieditor.util.Messages;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;

public class MouseInputHandler {

    /** Sotto questo spostamento (pixel) il tracciamento dell'Area PCB vale come semplice clic. */
    private static final double BOARD_CLICK_TOLERANCE_PX = 5.0;

    private final EditorState      state;
    private final EditorController ctrl;
    private final EditorUiCallbacks ui;

    public MouseInputHandler(EditorState state, EditorController ctrl, EditorUiCallbacks ui) {
        this.state = state;
        this.ctrl  = ctrl;
        this.ui    = ui;
    }

    // ===== Mouse down =====

    public void paintAreaMouseDown(MouseEvent e) {
        if (state.waitingPadForTrackAttach && SwingUtilities.isLeftMouseButton(e)) {
            Point2D.Double w = ctrl.screenToWorldMm(e.getX(), e.getY(), false);
            int padIndex = ctrl.hitTestPad(w.x, w.y);
            if (padIndex >= 0) ctrl.attachWaitingTrackToPad(state.pads.get(padIndex));
            return;
        }
        if (state.boardMode && SwingUtilities.isLeftMouseButton(e)) {
            state.drawingBoard = true;
            state.boardStart   = ctrl.screenToWorldMm(e.getX(), e.getY(), true);
            state.boardCurrent = state.boardStart;
            ui.repaintCanvas(); return;
        }

        Point2D.Double worldSnap   = ctrl.screenToWorldMm(e.getX(), e.getY(), state.toolMode != ToolMode.SELECT);
        Point2D.Double worldNoSnap = ctrl.screenToWorldMm(e.getX(), e.getY(), false);

        if (SwingUtilities.isMiddleMouseButton(e)) {
            state.panningView = true; state.lastPanScreenPoint = e.getPoint();
            ui.setCanvasCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)); return;
        }
        if (SwingUtilities.isRightMouseButton(e)) {
            handleRightClick(e, worldNoSnap); return;
        }
        if (!SwingUtilities.isLeftMouseButton(e)) return;

        // In modalità disegno, un clic su oggetto esistente passa automaticamente in SELECT
        if (state.toolMode != ToolMode.SELECT && state.toolMode != ToolMode.ADD_TRACK) {
            HitInfo hit = ctrl.hitTestObject(worldNoSnap.x, worldNoSnap.y);
            if (hit.isValid()) {
                ui.setToolModeSelect();
                ctrl.selectSingleObject(hit);
                ui.onEditorStateChanged();
                return;
            }
        }

        switch (state.toolMode) {
            case SELECT       -> handleSelectMouseDown(e, worldNoSnap);
            case ADD_ROUND_PAD -> { ctrl.addPadAt(worldSnap.x, worldSnap.y, PadShape.ROUND);       ui.onEditorStateChanged(); }
            case ADD_RECT_PAD  -> { ctrl.addPadAt(worldSnap.x, worldSnap.y, PadShape.RECTANGULAR); ui.onEditorStateChanged(); }
            case ADD_TRACK     -> handleTrackClick(worldSnap, worldNoSnap);
            case ADD_HOLE      -> { ctrl.addHoleAt(worldSnap.x, worldSnap.y); ui.onEditorStateChanged(); }
            case ADD_TEXT      -> SwingUtilities.invokeLater(() -> addText(worldSnap));   // finestra fuori dall'evento del mouse
        }
    }

    private void addText(Point2D.Double at) {
        String text = ui.askEngravingText();
        if (text == null) return;
        if (ctrl.addTextAt(at.x, at.y, text) == null) return;
        // Selezionata: le proprietà sono subito modificabili nel pannello
        ctrl.selectSingleObject(new HitInfo(ObjectType.TEXT, state.texts.size() - 1));
        ui.onEditorStateChanged();
    }

    private void handleRightClick(MouseEvent e, Point2D.Double worldNoSnap) {
        if (state.drawingBoard) return;   // trascinamento Area PCB in corso: lo chiude il rilascio del sinistro
        if (state.resizingBoardEdges != BoardEdge.NONE) return;   // ridimensionamento Area PCB in corso
        HitInfo hit = ctrl.hitTestObject(worldNoSnap.x, worldNoSnap.y);
        state.contextMenuHit = hit;
        state.contextMenuWorldPointMm = worldNoSnap;
        if (hit.isValid()) {
            ctrl.selectSingleObject(hit);
            ui.onEditorStateChanged();
            ui.showContextMenu(e, hit);
        } else if (state.toolMode != ToolMode.SELECT || state.boardMode) {
            // Tasto destro sul vuoto in una modalità di disegno (piazzola, traccia, foro, area PCB):
            // torna a "Seleziona". setMode annulla anche una traccia lasciata a metà.
            ui.setToolModeSelect();
            ui.onEditorStateChanged();
        }
    }

    private void handleTrackClick(Point2D.Double worldSnap, Point2D.Double worldNoSnap) {
        AnchorRef anchor = ctrl.findBestAnchor(worldNoSnap.x, worldNoSnap.y);
        Point2D.Double point = worldSnap;
        Point2D.Double[] apt = new Point2D.Double[1];
        if (ctrl.resolveAnchorPoint(anchor, apt)) point = apt[0];

        if (!state.pendingTrack) {
            state.trackStartMm = point;
            state.pendingTrackStartAnchor = anchor;
            state.pendingTrack = true;
            ui.stopPadFlashTimer();
            state.flashingPadId = -1;
            int spIdx = (anchor.type == AnchorType.PAD_CENTER)
                    ? ctrl.indexOfPadById(anchor.targetId)
                    : ctrl.hitTestPad(worldNoSnap.x, worldNoSnap.y);
            state.connectedStartPadId = spIdx >= 0 ? state.pads.get(spIdx).id : -1;
        } else {
            int epIdx = (anchor.type == AnchorType.PAD_CENTER)
                    ? ctrl.indexOfPadById(anchor.targetId)
                    : ctrl.hitTestPad(worldNoSnap.x, worldNoSnap.y);
            int epId = epIdx >= 0 ? state.pads.get(epIdx).id : -1;
            ctrl.addTrackTo(point.x, point.y, anchor);
            state.pendingTrack = false;
            state.pendingTrackStartAnchor = new AnchorRef();
            if (epId >= 0) {
                state.flashingPadId = epId;
                ui.startPadFlashTimer(1000, () -> {
                    state.connectedStartPadId = -1;
                    state.flashingPadId = -1;
                    ui.repaintCanvas();
                });
            } else {
                state.connectedStartPadId = -1;
            }
        }
        ui.onEditorStateChanged();
    }

    private void handleSelectMouseDown(MouseEvent e, Point2D.Double worldNoSnap) {
        boolean shift = e.isShiftDown();

        HitInfo labelHit = ctrl.hitTestLabel(worldNoSnap.x, worldNoSnap.y);
        if (labelHit.isValid()) {
            ctrl.selectSingleObject(labelHit);
            state.draggingLabel = true; state.dragUndoSaved = false;
            state.draggingLabelParent = labelHit; state.draggingSelection = false;
            state.draggingTrackBend = false; state.draggingBoardArea = false; state.panningView = false;
            state.lastDragPointMm = ctrl.chkSnap().isSelected()
                    ? ctrl.snapPointMm(worldNoSnap.x, worldNoSnap.y) : worldNoSnap;
            ui.onEditorStateChanged(); return;
        }

        int[] bendTrackIndex = new int[]{-1};
        int bendIndex = ctrl.hitTestTrackBendPoint(worldNoSnap.x, worldNoSnap.y, bendTrackIndex);
        if (bendIndex >= 0) {
            ctrl.selectSingleObject(new HitInfo(ObjectType.TRACK, bendTrackIndex[0]));
            state.draggingTrackBend = true; state.dragUndoSaved = false;
            state.dragTrackIndex = bendTrackIndex[0]; state.dragBendIndex = bendIndex;
            state.draggingSelection = false; state.draggingBoardArea = false; state.panningView = false;
            ui.onEditorStateChanged(); return;
        }

        HitInfo hit = ctrl.hitTestObject(worldNoSnap.x, worldNoSnap.y);
        if (hit.isValid()) {
            if (shift || e.isControlDown()) ctrl.toggleObjectSelection(hit); else ctrl.selectSingleObject(hit);
            state.draggingSelection = ctrl.selectedObjectsCount() > 0; state.dragUndoSaved = false;
            state.draggingBoardArea = false; state.panningView = false;
            state.lastDragPointMm = ctrl.chkSnap().isSelected()
                    ? ctrl.snapPointMm(worldNoSnap.x, worldNoSnap.y) : worldNoSnap;
            ui.onEditorStateChanged(); return;
        }

        // Lato (o angolo) dell'Area PCB: ridimensionamento. Viene dopo gli oggetti, così una piazzola
        // o una traccia posata sul bordo resta selezionabile; il lato si può prendere in un altro punto.
        // Con Ctrl/Shift si mantengono i comportamenti esistenti (pan / selezione additiva).
        int edges = (shift || e.isControlDown()) ? BoardEdge.NONE : ctrl.hitTestBoardEdges(e.getX(), e.getY());
        if (edges != BoardEdge.NONE) {
            ctrl.clearSelection();   // senza selezione il pannello proprietà mostra l'Area PCB (L/A aggiornati dal vivo)
            state.draggingSelection = false; state.draggingTrackBend = false;
            state.draggingBoardArea = false; state.draggingLabel = false; state.panningView = false;
            state.selectingByRectangle = false; state.possibleRectangleSelection = false;
            ctrl.beginBoardResize(edges, worldNoSnap);
            state.hoverBoardEdges = edges;
            ui.setCanvasCursor(resizeCursorFor(edges));
            ui.onEditorStateChanged(); return;
        }

        ctrl.clearSelection();
        state.draggingSelection = false; state.draggingTrackBend = false;
        state.draggingBoardArea = false; state.draggingLabel = false;
        state.selectingByRectangle = false; state.possibleRectangleSelection = false;
        state.dragTrackIndex = -1; state.dragBendIndex = -1;
        if (e.isControlDown()) {
            state.panningView = true; state.lastPanScreenPoint = e.getPoint();
            ui.setCanvasCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        } else {
            state.possibleRectangleSelection = true;
            state.rectangleSelectionStartScreen = e.getPoint();
            state.rectangleSelectionStartMm = worldNoSnap;
            state.rectangleSelectionCurrentMm = worldNoSnap;
            ui.setCanvasCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        }
        ui.onEditorStateChanged();
    }

    // ===== Mouse move =====

    public void paintAreaMouseMove(MouseEvent e) {
        if (state.drawingBoard) {
            state.boardCurrent = ctrl.screenToWorldMm(e.getX(), e.getY(), true);
            ui.repaintCanvas(); return;
        }
        if (state.resizingBoardEdges != BoardEdge.NONE) {
            ctrl.updateBoardResize(ctrl.screenToWorldMm(e.getX(), e.getY(), false));
            ui.onEditorStateChanged(); return;
        }
        if (state.panningView) {
            state.viewOffsetXPx += e.getX() - state.lastPanScreenPoint.x;
            state.viewOffsetYPx += e.getY() - state.lastPanScreenPoint.y;
            state.lastPanScreenPoint = e.getPoint(); ui.repaintCanvas(); return;
        }
        if (state.toolMode != ToolMode.SELECT || !SwingUtilities.isLeftMouseButton(e)) return;

        if (state.possibleRectangleSelection) {
            Point2D.Double cur = ctrl.screenToWorldMm(e.getX(), e.getY(), false);
            state.rectangleSelectionCurrentMm = cur;
            int dx = e.getX() - state.rectangleSelectionStartScreen.x;
            int dy = e.getY() - state.rectangleSelectionStartScreen.y;
            if (!state.selectingByRectangle && dx * dx + dy * dy >= 25) state.selectingByRectangle = true;
            if (state.selectingByRectangle) {
                ctrl.selectObjectsInRectangle(ctrl.normalizedSelectionRectangle(), e.isShiftDown());
                ui.onEditorStateChanged();
            }
            ui.repaintCanvas(); return;
        }

        if (state.draggingLabel && state.draggingLabelParent.isValid()) {
            if (!state.dragUndoSaved) { ctrl.pushUndoSnapshot(); state.dragUndoSaved = true; }
            Point2D.Double cur = ctrl.screenToWorldMm(e.getX(), e.getY(), ctrl.chkSnap().isSelected());
            double dx = cur.x - state.lastDragPointMm.x, dy = cur.y - state.lastDragPointMm.y;
            if (state.draggingLabelParent.type == ObjectType.PAD && state.draggingLabelParent.index < state.pads.size()) {
                Pad p = state.pads.get(state.draggingLabelParent.index); p.labelOffsetXMm += p.labelFlipX ? -dx : dx; p.labelOffsetYMm += p.labelFlipY ? -dy : dy;
            } else if (state.draggingLabelParent.type == ObjectType.TRACK && state.draggingLabelParent.index < state.tracks.size()) {
                Track t = state.tracks.get(state.draggingLabelParent.index); t.labelOffsetXMm += t.labelFlipX ? -dx : dx; t.labelOffsetYMm += t.labelFlipY ? -dy : dy;
            }
            state.lastDragPointMm = cur; ui.repaintCanvas(); return;
        }

        if (state.draggingTrackBend && state.dragTrackIndex >= 0 && state.dragTrackIndex < state.tracks.size()) {
            if (!state.dragUndoSaved) { ctrl.pushUndoSnapshot(); state.dragUndoSaved = true; }
            Point2D.Double cur = ctrl.screenToWorldMm(e.getX(), e.getY(), true);
            Track t = state.tracks.get(state.dragTrackIndex);
            if (state.dragBendIndex >= 0 && state.dragBendIndex < t.bendPoints.size()) {
                t.bendPoints.set(state.dragBendIndex, cur);
                ui.onEditorStateChanged();
            }
            return;
        }

        if (!state.draggingSelection) return;
        if (!state.dragUndoSaved) { ctrl.pushUndoSnapshot(); state.dragUndoSaved = true; }
        Point2D.Double cur = ctrl.screenToWorldMm(e.getX(), e.getY(), ctrl.chkSnap().isSelected());
        ctrl.moveSelectedObjects(cur.x - state.lastDragPointMm.x, cur.y - state.lastDragPointMm.y);
        state.lastDragPointMm = cur;
        ui.onEditorStateChanged();
    }

    // ===== Mouse up =====

    public void paintAreaMouseUp(MouseEvent e) {
        if (state.drawingBoard) {
            ctrl.pushUndoSnapshot();
            Point2D.Double end = ctrl.screenToWorldMm(e.getX(), e.getY(), true);
            state.boardArea.xMm = Math.min(state.boardStart.x, end.x);
            state.boardArea.yMm = Math.min(state.boardStart.y, end.y);
            state.boardArea.widthMm  = Math.abs(end.x - state.boardStart.x);
            state.boardArea.heightMm = Math.abs(end.y - state.boardStart.y);
            if (ctrl.mmToPx(Math.max(state.boardArea.widthMm, state.boardArea.heightMm)) < BOARD_CLICK_TOLERANCE_PX) {
                // Clic senza trascinare: area con le dimensioni predefinite, angolo alto-sinistro nel punto premuto
                state.boardArea.xMm = state.boardStart.x;
                state.boardArea.yMm = state.boardStart.y;
                state.boardArea.widthMm  = state.defaults.boardWidthMm;
                state.boardArea.heightMm = state.defaults.boardHeightMm;
            }
            state.boardArea.defined  = state.boardArea.widthMm > 0.001 && state.boardArea.heightMm > 0.001;
            state.drawingBoard = false; state.boardMode = false;
            ui.onBoardDrawingFinished();
            ui.onEditorStateChanged(); return;
        }
        if (SwingUtilities.isLeftMouseButton(e) || SwingUtilities.isMiddleMouseButton(e)) {
            if (state.selectingByRectangle) {
                state.rectangleSelectionCurrentMm = ctrl.screenToWorldMm(e.getX(), e.getY(), false);
                ctrl.selectObjectsInRectangle(ctrl.normalizedSelectionRectangle(), e.isShiftDown());
            }
            if (state.resizingBoardEdges != BoardEdge.NONE) ctrl.endBoardResize();
            state.hoverBoardEdges = BoardEdge.NONE;   // il cursore torna di default: l'hover verrà ricalcolato al prossimo movimento
            state.selectingByRectangle = false; state.possibleRectangleSelection = false;
            state.draggingSelection = false; state.draggingTrackBend = false;
            state.draggingLabel = false; state.draggingBoardArea = false; state.panningView = false;
            state.draggingLabelParent = new HitInfo();
            state.dragTrackIndex = -1; state.dragBendIndex = -1; state.dragUndoSaved = false;
            ui.setCanvasCursor(Cursor.getDefaultCursor());
            ctrl.resolveAllTrackAnchors();
            ui.onEditorStateChanged();
        }
    }

    // ===== Hover (movimento senza tasti premuti) =====

    /**
     * Aggiorna cursore ed evidenziazione quando il mouse passa su un lato dell'Area PCB.
     * Segue la stessa priorità del clic in modo SELECT: etichette, punti di piega e oggetti vincono sul bordo.
     */
    public void paintAreaMouseHover(MouseEvent e) {
        boolean selectIdle = state.toolMode == ToolMode.SELECT && !state.boardMode && !state.drawingBoard
                && !state.waitingPadForTrackAttach && !state.panningView;
        Point2D.Double w = ctrl.screenToWorldMm(e.getX(), e.getY(), false);
        HitInfo objectHit = selectIdle ? ctrl.hitTestObject(w.x, w.y) : new HitInfo();

        // Distanze: l'oggetto sotto il mouse diventa il riferimento (solo con il toggle attivo).
        setDistanceFocus(state.showDistances ? objectHit : new HitInfo());

        int edges = BoardEdge.NONE;
        if (selectIdle && state.boardArea.defined && !objectHit.isValid()) {
            edges = ctrl.hitTestBoardEdges(e.getX(), e.getY());
            if (edges != BoardEdge.NONE
                    && (ctrl.hitTestLabel(w.x, w.y).isValid()
                        || ctrl.hitTestTrackBendPoint(w.x, w.y, new int[]{-1}) >= 0)) edges = BoardEdge.NONE;
        }
        setHoverEdges(edges);
    }

    public void paintAreaMouseExit() {
        // Durante un trascinamento il mouse può uscire dal pannello: si mantengono riferimento ed evidenziazione.
        boolean dragging = state.resizingBoardEdges != BoardEdge.NONE || state.draggingSelection
                || state.draggingTrackBend || state.draggingLabel;
        if (dragging) return;
        setHoverEdges(BoardEdge.NONE);
        setDistanceFocus(new HitInfo());
    }

    /** Attiva/disattiva la visualizzazione delle distanze (toggle "Distanze" della toolbar). */
    public void setShowDistances(boolean enabled) {
        state.showDistances = enabled;
        if (!enabled) setDistanceFocus(new HitInfo());
        ui.repaintCanvas();
    }

    /** Imposta l'oggetto di riferimento per le distanze, memorizzandolo per tipo + id; ridisegna solo se cambia. */
    private void setDistanceFocus(HitInfo hit) {
        ObjectType type = ObjectType.NONE;
        int id = -1;
        if (hit.isValid()) {
            switch (hit.type) {
                case PAD   -> { if (hit.index < state.pads.size())   id = state.pads.get(hit.index).id; }
                case TRACK -> { if (hit.index < state.tracks.size()) id = state.tracks.get(hit.index).id; }
                case HOLE  -> { if (hit.index < state.holes.size())  id = state.holes.get(hit.index).id; }
                case TEXT  -> { if (hit.index < state.texts.size())  id = state.texts.get(hit.index).id; }
                default    -> { }
            }
            if (id >= 0) type = hit.type;
        }
        if (type == state.distanceFocusType && id == state.distanceFocusId) return;
        state.distanceFocusType = type;
        state.distanceFocusId   = id;
        ui.repaintCanvas();
    }

    private void setHoverEdges(int edges) {
        if (edges == state.hoverBoardEdges) return;
        boolean hadHover = state.hoverBoardEdges != BoardEdge.NONE;
        state.hoverBoardEdges = edges;
        // Il cursore viene toccato solo se entra/esce dal bordo, per non sovrascrivere quelli impostati da altri modi.
        if (edges != BoardEdge.NONE) ui.setCanvasCursor(resizeCursorFor(edges));
        else if (hadHover)           ui.setCanvasCursor(Cursor.getDefaultCursor());
        ui.repaintCanvas();
    }

    static Cursor resizeCursorFor(int edges) {
        boolean l = BoardEdge.has(edges, BoardEdge.LEFT),  r = BoardEdge.has(edges, BoardEdge.RIGHT);
        boolean t = BoardEdge.has(edges, BoardEdge.TOP),   b = BoardEdge.has(edges, BoardEdge.BOTTOM);
        int type;
        if      (l && t) type = Cursor.NW_RESIZE_CURSOR;
        else if (r && t) type = Cursor.NE_RESIZE_CURSOR;
        else if (l && b) type = Cursor.SW_RESIZE_CURSOR;
        else if (r && b) type = Cursor.SE_RESIZE_CURSOR;
        else if (l)      type = Cursor.W_RESIZE_CURSOR;
        else if (r)      type = Cursor.E_RESIZE_CURSOR;
        else if (t)      type = Cursor.N_RESIZE_CURSOR;
        else if (b)      type = Cursor.S_RESIZE_CURSOR;
        else             type = Cursor.DEFAULT_CURSOR;
        return Cursor.getPredefinedCursor(type);
    }

    // ===== Context menu actions =====

    public void menuDeleteObjectClick() {
        if (state.contextMenuHit.isValid()) ctrl.deleteObjectCascade(state.contextMenuHit);
        else { HitInfo[] out = new HitInfo[1]; if (ctrl.getSingleSelectedObject(out)) ctrl.deleteObjectCascade(out[0]); }
    }

    public void menuCloneObjectClick() {
        // Come per "Elimina": si clona l'oggetto su cui è stato aperto il menu contestuale,
        // con fallback sulla selezione singola.
        HitInfo target = null;
        if (state.contextMenuHit.isValid()) target = state.contextMenuHit;
        else { HitInfo[] out = new HitInfo[1]; if (ctrl.getSingleSelectedObject(out)) target = out[0]; }
        if (target != null && ctrl.cloneObject(target) == null) ui.setStatusText(Messages.get("status.cloneNoSpace"));
    }

    public void menuAddTrackBendClick() {
        if (state.contextMenuHit.type != ObjectType.TRACK || state.contextMenuHit.index < 0
                || state.contextMenuHit.index >= state.tracks.size()) return;
        int[] segIdx = new int[]{-1};
        Track t = state.tracks.get(state.contextMenuHit.index);
        Point2D.Double bendPt = ctrl.closestPointOnTrack(
                t, state.contextMenuWorldPointMm.x, state.contextMenuWorldPointMm.y, segIdx);
        if (segIdx[0] < 0) return;
        if (ctrl.chkSnap().isSelected()) bendPt = ctrl.snapPointMm(bendPt.x, bendPt.y);
        ctrl.pushUndoSnapshot();
        t.bendPoints.add(Math.min(segIdx[0], t.bendPoints.size()), bendPt);
        ctrl.selectSingleObject(new HitInfo(ObjectType.TRACK, state.contextMenuHit.index));
        ui.setToolModeSelect();
        ui.onEditorStateChanged();
    }

    public void menuClearTrackBendsClick() {
        if (state.contextMenuHit.type == ObjectType.TRACK && state.contextMenuHit.index >= 0
                && state.contextMenuHit.index < state.tracks.size()) {
            ctrl.pushUndoSnapshot();
            ctrl.clearTrackBends(state.tracks.get(state.contextMenuHit.index));
            ctrl.resolveAllTrackAnchors();
            ui.onEditorStateChanged();
        }
    }

    public void menuAttachTrackToPadClick() {
        if (state.contextMenuHit.type != ObjectType.TRACK || state.contextMenuHit.index < 0
                || state.contextMenuHit.index >= state.tracks.size()) return;
        Track t = state.tracks.get(state.contextMenuHit.index);
        if (!ctrl.trackHasEndNotAttachedToPad(t)) return;
        state.waitingPadForTrackAttach = true;
        state.trackIdWaitingAttach = t.id;
        ui.setToolModeSelect();
        ctrl.selectSingleObject(new HitInfo(ObjectType.TRACK, state.contextMenuHit.index));
        ui.setStatusText(Messages.get("status.attachTrack"));
        ui.repaintCanvas();
    }
}
