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

import it.maxdev.pcbminieditor.io.GerberExporter;
import it.maxdev.pcbminieditor.io.SvgExporter;
import it.maxdev.pcbminieditor.io.XmlLoadResult;
import it.maxdev.pcbminieditor.io.XmlSerializer;
import it.maxdev.pcbminieditor.model.AnchorRef;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
import java.io.IOException;
import java.util.Locale;

public class FileController {

    private final EditorState      state;
    private final EditorController ctrl;
    private final EditorUiCallbacks ui;
    private final JFrame           parent;
    private final JComboBox<String> cmbZoom;
    private final JTextField       edtGridMm;

    private final XmlSerializer  xmlSerializer  = new XmlSerializer();
    private final SvgExporter    svgExporter    = new SvgExporter();
    private final GerberExporter gerberExporter = new GerberExporter();
    private final RecentFiles    recent         = RecentFiles.standard();

    public FileController(EditorState state, EditorController ctrl, EditorUiCallbacks ui,
                          JFrame parent, JComboBox<String> cmbZoom, JTextField edtGridMm) {
        this.state    = state;
        this.ctrl     = ctrl;
        this.ui       = ui;
        this.parent   = parent;
        this.cmbZoom  = cmbZoom;
        this.edtGridMm = edtGridMm;
    }

    // ===== SVG =====

    public void saveSvgAction() {
        Boolean originOnBoard = askSvgOriginOnBoardTopLeft();
        if (originOnBoard == null) return;
        JFileChooser chooser = createChooser("svg", Messages.get("fileFilter.svg"));
        if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            try {
                svgExporter.save(ensureExt(chooser.getSelectedFile(), ".svg"),
                        state.pads, state.tracks, state.holes, state.texts, state.boardArea, originOnBoard, state.negative);
                JOptionPane.showMessageDialog(parent, Messages.get("dialog.svgSaved"));
            } catch (IOException ex) { showError(ex); }
        }
    }

    private Boolean askSvgOriginOnBoardTopLeft() {
        JCheckBox chkOriginBoard = new JCheckBox(Messages.get("dialog.svgOptions.originOnBoard"), state.boardArea.defined);
        chkOriginBoard.setEnabled(state.boardArea.defined);
        JPanel panel = new JPanel(new java.awt.BorderLayout(0, 8));
        panel.add(new JLabel(Messages.get("dialog.svgOptions.title")), java.awt.BorderLayout.NORTH);
        panel.add(chkOriginBoard, java.awt.BorderLayout.CENTER);
        if (!state.boardArea.defined)
            panel.add(new JLabel(Messages.get("dialog.svgOptions.noBoardArea")), java.awt.BorderLayout.SOUTH);
        int result = JOptionPane.showConfirmDialog(parent, panel,
                Messages.get("dialog.exportSvg.title"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (result != JOptionPane.OK_OPTION) return null;
        return state.boardArea.defined && chkOriginBoard.isSelected();
    }

    // ===== XML =====

    public void saveXmlAction() {
        try {
            if (state.currentXmlFile != null) {
                xmlSerializer.save(state.currentXmlFile, state.pads, state.tracks, state.holes, state.texts,
                        state.boardArea, ctrl.getGridStepMm(), state.zoomFactor, state.negative,
                        state.mirrorV, state.mirrorH);
                state.dirty = false;
                JOptionPane.showMessageDialog(parent, Messages.get("dialog.xmlSaved"));
            } else saveXmlWithChooser();
        } catch (Exception ex) { showError(ex); }
    }

    public void saveXmlAsAction() { saveXmlWithChooser(); }

    public boolean saveXmlWithChooser() {
        JFileChooser chooser = createChooser("xml", Messages.get("fileFilter.xml"));
        if (state.currentXmlFile != null) chooser.setSelectedFile(state.currentXmlFile);
        if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            try {
                state.currentXmlFile = ensureExt(chooser.getSelectedFile(), ".xml");
                xmlSerializer.save(state.currentXmlFile, state.pads, state.tracks, state.holes, state.texts,
                        state.boardArea, ctrl.getGridStepMm(), state.zoomFactor, state.negative,
                        state.mirrorV, state.mirrorH);
                state.dirty = false;
                recent.add(state.currentXmlFile);
                ui.onFileChanged();
                JOptionPane.showMessageDialog(parent, Messages.get("dialog.xmlSaved"));
                return true;
            } catch (Exception ex) { showError(ex); return false; }
        }
        return false;
    }

    public boolean saveXmlCurrentOrAsk() {
        try {
            if (state.currentXmlFile != null) {
                xmlSerializer.save(state.currentXmlFile, state.pads, state.tracks, state.holes, state.texts,
                        state.boardArea, ctrl.getGridStepMm(), state.zoomFactor, state.negative,
                        state.mirrorV, state.mirrorH);
                return true;
            }
            return saveXmlWithChooser();
        } catch (Exception ex) { showError(ex); return false; }
    }

    public RecentFiles recentFiles() { return recent; }

    /** Riapre un progetto dell'elenco; se il file non c'è più lo toglie dall'elenco. */
    public void openRecent(File file) {
        if (!file.isFile()) {
            recent.remove(file);
            JOptionPane.showMessageDialog(parent, Messages.get("dialog.recent.missing", file.getPath()),
                    Messages.get("dialog.error.title"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!confirmDiscardChanges()) return;
        try { loadXmlFrom(file); }
        catch (Exception ex) { showError(ex); }
    }

    /** Con modifiche non salvate chiede se salvarle; false se l'utente rinuncia ad aprire un altro disegno. */
    private boolean confirmDiscardChanges() {
        if (!state.dirty) return true;
        int choice = JOptionPane.showConfirmDialog(parent, Messages.get("dialog.open.confirm"),
                Messages.get("dialog.open.title"), JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (choice == JOptionPane.YES_OPTION) return saveXmlCurrentOrAsk();
        return choice == JOptionPane.NO_OPTION;
    }

    public void loadXmlAction() {
        if (!confirmDiscardChanges()) return;
        JFileChooser chooser = createChooser("xml", Messages.get("fileFilter.xml"));
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            try {
                loadXmlFrom(chooser.getSelectedFile());
            } catch (Exception ex) { showError(ex); }
        }
    }

    private void applyLoadResult(XmlLoadResult r) {
        state.pads.clear(); state.tracks.clear(); state.holes.clear(); state.texts.clear();
        ctrl.clearSelection();
        state.pendingTrack = false; state.draggingSelection = false;
        state.pads.addAll(r.pads); state.tracks.addAll(r.tracks); state.holes.addAll(r.holes); state.texts.addAll(r.texts);
        state.boardArea.defined = r.boardArea.defined;
        state.boardArea.xMm = r.boardArea.xMm; state.boardArea.yMm = r.boardArea.yMm;
        state.boardArea.widthMm = r.boardArea.widthMm; state.boardArea.heightMm = r.boardArea.heightMm;
        state.negative = r.negative && r.boardArea.defined;
        ui.setNegativeSelected(state.negative);
        state.mirrorV = r.mirrorV;
        state.mirrorH = r.mirrorH;
        ui.setMirrorSelected(state.mirrorV, state.mirrorH);
        edtGridMm.setText(NumberUtils.floatInvariant(r.gridMm, 3));
        state.nextPadId = r.nextPadId; state.nextTrackId = r.nextTrackId; state.nextHoleId = r.nextHoleId; state.nextTextId = r.nextTextId;
        state.dirty = false;
        ctrl.resolveAllTrackAnchors();
        // Zoom automatico all'apertura: mostra l'intero disegno se possibile;
        // un disegno piccolo resta al 100% (non viene ingrandito). Lo zoom salvato nell'XML è ignorato.
        ui.fitAllToView(LOAD_MAX_ZOOM);
        ui.onEditorStateChanged();
    }

    /** Zoom massimo applicato dal fit automatico all'apertura di un XML. */
    private static final double LOAD_MAX_ZOOM = 1.0;

    // ===== Gerber =====

    public void exportGerberAction() {
        JFileChooser chooser = createChooser("gbr", Messages.get("fileFilter.gerber"));
        if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            try {
                gerberExporter.export(ensureExt(chooser.getSelectedFile(), ".gbr"),
                        state.pads, state.tracks, state.boardArea, state.holes, state.texts, state.negative);
                JOptionPane.showMessageDialog(parent, Messages.get("dialog.gerberExported"));
            } catch (IOException ex) { showError(ex); }
        }
    }

    // ===== New / Reset / Clear =====

    public void newFileAction() {
        if (!state.pads.isEmpty() || !state.tracks.isEmpty() || !state.holes.isEmpty() || !state.texts.isEmpty() || state.boardArea.defined) {
            int choice = JOptionPane.showConfirmDialog(parent,
                    Messages.get("dialog.newFile.confirm"), Messages.get("dialog.newFile.title"),
                    JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) return;
            if (choice == JOptionPane.YES_OPTION && !saveXmlCurrentOrAsk()) return;
        }
        resetEditorCompletely();
    }

    public void resetEditorCompletely() {
        state.pads.clear(); state.tracks.clear(); state.holes.clear(); state.texts.clear();
        state.boardArea.defined = false; state.boardArea.xMm = 0; state.boardArea.yMm = 0;
        state.boardArea.widthMm = 50; state.boardArea.heightMm = 50;
        state.pendingTrack = false; state.pendingTrackStartAnchor = new AnchorRef();
        state.trackStartMm = new java.awt.geom.Point2D.Double(0, 0);
        state.drawingBoard = false; state.boardMode = false;
        state.draggingSelection = false; state.draggingTrackBend = false;
        state.draggingLabel = false; state.selectingByRectangle = false;
        state.possibleRectangleSelection = false; state.panningView = false;
        state.nextPadId = 1; state.nextTrackId = 1; state.nextHoleId = 1; state.nextTextId = 1;
        state.currentXmlFile = null; state.undoStack.clear(); state.dirty = false;
        ui.onFileChanged();
        state.negative = false; ui.setNegativeSelected(false);
        state.mirrorV = false; state.mirrorH = false; ui.setMirrorSelected(false, false);
        cmbZoom.setSelectedItem("100%");
        ctrl.clearSelection();
        ui.onUndoStackChanged();
        ui.setToolModeSelect();
        ui.onEditorStateChanged();
    }

    public void clearAll() {
        if (state.pads.isEmpty() && state.tracks.isEmpty() && state.holes.isEmpty() && state.texts.isEmpty() && !state.boardArea.defined) return;
        ctrl.pushUndoSnapshot();
        state.pads.clear(); state.tracks.clear(); state.holes.clear(); state.texts.clear();
        state.pendingTrack = false; state.draggingSelection = false;
        state.nextPadId = 1; state.nextTrackId = 1; state.nextHoleId = 1; state.nextTextId = 1;
        state.mirrorV = false; state.mirrorH = false;          // disegno vuoto: nessun orientamento
        ui.setMirrorSelected(false, false);                    // (l'undo li ripristina dallo snapshot)
        ctrl.clearSelection();
        ui.onEditorStateChanged();
    }

    // ===== API non interattiva (usata dal server MCP) =====

    /** Salva su un percorso esplicito e lo rende il file corrente. Nessun dialog. */
    public File saveXmlTo(File file) throws Exception {
        File target = ensureExt(file, ".xml");
        xmlSerializer.save(target, state.pads, state.tracks, state.holes, state.texts,
                state.boardArea, ctrl.getGridStepMm(), state.zoomFactor, state.negative,
                        state.mirrorV, state.mirrorH);
        state.currentXmlFile = target;
        state.dirty = false;
        recent.add(target);
        ui.onFileChanged();
        return target;
    }

    /** Carica un XML da un percorso esplicito. Nessun dialog. */
    public void loadXmlFrom(File file) throws Exception {
        XmlLoadResult result = xmlSerializer.load(file);
        applyLoadResult(result);
        state.currentXmlFile = file;
        recent.add(file);
        ui.onFileChanged();
        state.undoStack.clear();
        ui.onUndoStackChanged();
    }

    /** Esporta il disegno in un file XML temporaneo/di appoggio senza toccare lo stato corrente. */
    public void writeXmlSnapshot(File file) throws Exception {
        xmlSerializer.save(file, state.pads, state.tracks, state.holes, state.texts,
                state.boardArea, ctrl.getGridStepMm(), state.zoomFactor, state.negative,
                        state.mirrorV, state.mirrorH);
    }

    public File exportSvgTo(File file, boolean originOnBoardTopLeft) throws IOException {
        File target = ensureExt(file, ".svg");
        svgExporter.save(target, state.pads, state.tracks, state.holes, state.texts, state.boardArea,
                originOnBoardTopLeft && state.boardArea.defined, state.negative);
        return target;
    }

    public File exportGerberTo(File file) throws IOException {
        File target = ensureExt(file, ".gbr");
        gerberExporter.export(target, state.pads, state.tracks, state.boardArea, state.holes, state.texts, state.negative);
        return target;
    }

    // ===== Exit =====

    public void confirmSaveAndExit() {
        if (!state.dirty) { System.exit(0); return; }
        int choice = JOptionPane.showConfirmDialog(parent,
                Messages.get("dialog.exit.confirm"),
                Messages.get("dialog.exit.title"),
                JOptionPane.YES_NO_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) return;
        if (choice == JOptionPane.YES_OPTION && !saveXmlCurrentOrAsk()) return;
        System.exit(0);
    }

    // ===== Grid =====

    public void showGridInputDialog() {
        String value = JOptionPane.showInputDialog(parent,
                Messages.get("dialog.gridSize.prompt"), edtGridMm.getText());
        if (value != null && !value.trim().isEmpty()) {
            edtGridMm.setText(value.trim());
            ui.onEditorStateChanged();
        }
    }

    // ===== Helpers =====

    public JFileChooser createChooser(String ext, String description) {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter(description, ext));
        return chooser;
    }

    public File ensureExt(File file, String ext) {
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(ext)) return file;
        return new File(file.getParentFile(), file.getName() + ext);
    }

    public void showError(Exception ex) {
        JOptionPane.showMessageDialog(parent, ex.getMessage(),
                Messages.get("dialog.error.title"), JOptionPane.ERROR_MESSAGE);
    }
}
