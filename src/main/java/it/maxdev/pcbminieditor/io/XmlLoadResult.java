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
package it.maxdev.pcbminieditor.io;

import it.maxdev.pcbminieditor.model.BoardArea;
import it.maxdev.pcbminieditor.model.Hole;
import it.maxdev.pcbminieditor.model.Pad;
import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.model.Track;

import java.util.ArrayList;
import java.util.List;

public class XmlLoadResult {
    public final List<Pad>   pads   = new ArrayList<>();
    public final List<Track> tracks = new ArrayList<>();
    public final List<Hole>  holes  = new ArrayList<>();
    public final List<PcbText> texts = new ArrayList<>();
    public final BoardArea   boardArea = new BoardArea();
    public double gridMm = 1.27;
    public double zoom   = 1.0;
    public boolean negative = false;
    public boolean mirrorV  = false;
    public boolean mirrorH  = false;
    public int nextPadId   = 1;
    public int nextTrackId = 1;
    public int nextHoleId  = 1;
    public int nextTextId  = 1;
}