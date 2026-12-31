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

public interface EditorUiCallbacks {
    void repaintCanvas();
    void onEditorStateChanged();     // updateInfo + repaint
    void onUndoStackChanged();       // enable/disable undo button
    void setStatusText(String text);
    void onFileChanged();            // progetto aperto, salvato con nome o nuovo: aggiorna il titolo
    void startPadFlashTimer(int delayMs, Runnable onDone);
    void stopPadFlashTimer();
    void showContextMenu(java.awt.event.MouseEvent e, it.maxdev.pcbminieditor.model.HitInfo hit);
    void onBoardDrawingFinished();   // reset btnBoardArea font
    void setToolModeSelect();        // switch tool to SELECT mode
    void setNegativeSelected(boolean selected); // allinea il toggle NOT allo stato
    void setMirrorSelected(boolean vertical, boolean horizontal); // allinea i toggle Mirror allo stato
    void fitAllToView(double maxZoom); // adatta la vista all'intero disegno senza superare maxZoom
    void setCanvasCursor(java.awt.Cursor cursor);
    String askEngravingText();       // chiede la scritta da incidere; null se annullato o vuota
}
