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
import it.maxdev.pcbminieditor.model.Hole;

import java.awt.Point;
import java.awt.geom.Point2D;
import java.io.File;
import java.util.*;

public class EditorState {

    // ===== PCB data =====
    public final List<Pad>   pads      = new ArrayList<>();
    public final List<Track> tracks    = new ArrayList<>();
    public final List<Hole>  holes     = new ArrayList<>();
    public final List<PcbText> texts   = new ArrayList<>();
    public final BoardArea   boardArea = new BoardArea();

    // ===== Valori predefiniti dei nuovi componenti =====
    public ComponentDefaults defaults = new ComponentDefaults();

    // ===== ID counters =====
    public int nextPadId   = 1;
    public int nextTrackId = 1;
    public int nextHoleId  = 1;
    public int nextTextId  = 1;

    // ===== Tool / mode =====
    public ToolMode toolMode    = ToolMode.SELECT;
    public boolean  boardMode   = false;
    public boolean  drawingBoard = false;

    // ===== Distanze (vista: non salvato nell'XML né nello snapshot di undo) =====
    /** Toggle "Distanze" della toolbar: mostra l'isolamento verso gli oggetti vicini a quello sotto il mouse. */
    public boolean    showDistances      = false;
    /** Oggetto di riferimento per le distanze, per tipo + id (robusto a undo/cancellazioni, a differenza dell'indice). */
    public ObjectType distanceFocusType  = ObjectType.NONE;
    public int        distanceFocusId    = -1;

    // ===== Negativo (rame invertito dentro l'Area PCB) =====
    public boolean negative = false;

    // ===== Specchio (stato persistente: salvato nell'XML e nello snapshot di undo) =====
    public boolean mirrorV = false;   // specchiato rispetto all'asse verticale (sinistra <-> destra)
    public boolean mirrorH = false;   // specchiato rispetto all'asse orizzontale (alto <-> basso)

    // ===== Board drawing =====
    public Point2D.Double boardStart   = new Point2D.Double();
    public Point2D.Double boardCurrent = new Point2D.Double();

    // ===== Track drawing =====
    public boolean        pendingTrack            = false;
    public Point2D.Double trackStartMm            = new Point2D.Double(0, 0);
    public AnchorRef      pendingTrackStartAnchor = new AnchorRef();

    // ===== Drag =====
    public boolean        draggingSelection       = false;
    public boolean        dragUndoSaved           = false;
    public boolean        draggingTrackBend       = false;
    public boolean        draggingLabel           = false;
    public boolean        draggingBoardArea       = false;
    public int            dragTrackIndex          = -1;
    public int            dragBendIndex           = -1;
    public HitInfo        draggingLabelParent     = new HitInfo();
    public Point2D.Double lastDragPointMm         = new Point2D.Double(0, 0);

    // ===== Ridimensionamento Area PCB (trascinamento dei lati) =====
    /** Lati dell'Area PCB in trascinamento (bitmask di {@link BoardEdge}); NONE se nessun ridimensionamento. */
    public int            resizingBoardEdges      = BoardEdge.NONE;
    /** Lati dell'Area PCB sotto il cursore (solo evidenziazione/cursore). */
    public int            hoverBoardEdges         = BoardEdge.NONE;
    /** Rettangolo all'inizio del trascinamento: i lati non trascinati restano ancorati a questo. */
    public BoardArea      boardResizeOrigin       = new BoardArea();
    /** Distanza lato-cursore al momento della presa, così il lato non "salta" sotto il mouse. */
    public Point2D.Double boardResizeGrabOffsetMm = new Point2D.Double(0, 0);

    // ===== Rectangle selection =====
    public boolean        selectingByRectangle         = false;
    public boolean        possibleRectangleSelection   = false;
    public Point          rectangleSelectionStartScreen = new Point(0, 0);
    public Point2D.Double rectangleSelectionStartMm    = new Point2D.Double(0, 0);
    public Point2D.Double rectangleSelectionCurrentMm  = new Point2D.Double(0, 0);

    // ===== Panning =====
    public boolean panningView        = false;
    public Point   lastPanScreenPoint = new Point(0, 0);
    public double  viewOffsetXPx      = 0.0;
    public double  viewOffsetYPx      = 0.0;

    // ===== Zoom =====
    public double zoomFactor = 1.0;

    // ===== Context menu =====
    public HitInfo        contextMenuHit          = new HitInfo();
    public Point2D.Double contextMenuWorldPointMm = new Point2D.Double(0, 0);

    // ===== Highlight / flash =====
    public int connectedStartPadId = -1;
    public int flashingPadId       = -1;

    // ===== Track-attach workflow =====
    public boolean waitingPadForTrackAttach = false;
    public int     trackIdWaitingAttach     = -1;

    // ===== File =====
    public File currentXmlFile = null;

    // ===== Undo =====
    public final Deque<EditorSnapshot> undoStack = new ArrayDeque<>();

    // ===== Dirty flag =====
    public boolean dirty = false;
}
