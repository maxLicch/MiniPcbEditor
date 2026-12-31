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
package it.maxdev.pcbminieditor.model;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

public class EditorSnapshot {
    public List<Pad>   pads   = new ArrayList<>();
    public List<Track> tracks = new ArrayList<>();
    public List<Hole>  holes  = new ArrayList<>();
    public List<PcbText> texts = new ArrayList<>();
    public BoardArea   boardArea = new BoardArea();
    public int nextPadId;
    public int nextTrackId;
    public int nextHoleId;
    public int nextTextId;
    public boolean pendingTrack;
    public boolean mirrorV;
    public boolean mirrorH;
    public Point2D.Double trackStartMm = new Point2D.Double(0, 0);
    public AnchorRef pendingTrackStartAnchor = new AnchorRef();
}