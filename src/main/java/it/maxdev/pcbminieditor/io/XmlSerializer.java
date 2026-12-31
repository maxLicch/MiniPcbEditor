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

import it.maxdev.pcbminieditor.model.*;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;
import org.w3c.dom.*;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.awt.geom.Point2D;
import java.io.File;
import java.util.List;
import java.util.Locale;

public class XmlSerializer {

    private static final double DEFAULT_PAD_RADIUS_MM = 1.10;
    private static final double DEFAULT_DRILL_MM = 0.80;
    private static final double DEFAULT_TRACK_WIDTH_MM = 0.80;

    public void save(File file, List<Pad> pads, List<Track> tracks, List<Hole> holes, List<PcbText> texts,
                     BoardArea boardArea, double gridMm, double zoomFactor, boolean negative,
                     boolean mirrorV, boolean mirrorH) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        DocumentBuilder b = f.newDocumentBuilder();
        Document doc = b.newDocument();

        Element root = doc.createElement("pcb");
        doc.appendChild(root);
        root.setAttribute("grid_mm", NumberUtils.floatInvariant(gridMm, 3));
        root.setAttribute("zoom", NumberUtils.floatInvariant(zoomFactor, 3));
        root.setAttribute("negative", negative ? "1" : "0");
        root.setAttribute("mirror_v", mirrorV ? "1" : "0");
        root.setAttribute("mirror_h", mirrorH ? "1" : "0");

        Element boardNode = doc.createElement("board_area");
        root.appendChild(boardNode);
        boardNode.setAttribute("defined", boardArea.defined ? "1" : "0");
        boardNode.setAttribute("x_mm", NumberUtils.floatInvariant(boardArea.xMm, 6));
        boardNode.setAttribute("y_mm", NumberUtils.floatInvariant(boardArea.yMm, 6));
        boardNode.setAttribute("width_mm", NumberUtils.floatInvariant(boardArea.widthMm, 6));
        boardNode.setAttribute("height_mm", NumberUtils.floatInvariant(boardArea.heightMm, 6));

        Element padsNode = doc.createElement("pads");
        root.appendChild(padsNode);
        for (Pad p : pads) {
            Element n = doc.createElement("pad");
            padsNode.appendChild(n);
            n.setAttribute("id", String.valueOf(p.id));
            n.setAttribute("app_name", p.appName);
            n.setAttribute("user_name", p.userName);
            n.setAttribute("x_mm", NumberUtils.floatInvariant(p.xMm, 6));
            n.setAttribute("y_mm", NumberUtils.floatInvariant(p.yMm, 6));
            n.setAttribute("width_mm", NumberUtils.floatInvariant(p.widthMm, 6));
            n.setAttribute("height_mm", NumberUtils.floatInvariant(p.heightMm, 6));
            n.setAttribute("drill_mm", NumberUtils.floatInvariant(p.drillMm, 6));
            n.setAttribute("shape", p.shape == PadShape.ROUND ? "round" : "rect");
            n.setAttribute("show_name", p.showName ? "1" : "0");
            n.setAttribute("label_offset_x_mm", NumberUtils.floatInvariant(p.labelOffsetXMm, 6));
            n.setAttribute("label_offset_y_mm", NumberUtils.floatInvariant(p.labelOffsetYMm, 6));
            n.setAttribute("label_flip_x", p.labelFlipX ? "1" : "0");
            n.setAttribute("label_flip_y", p.labelFlipY ? "1" : "0");
        }

        Element tracksNode = doc.createElement("tracks");
        root.appendChild(tracksNode);
        for (Track t : tracks) {
            Element n = doc.createElement("track");
            tracksNode.appendChild(n);
            n.setAttribute("id", String.valueOf(t.id));
            n.setAttribute("app_name", t.appName);
            n.setAttribute("user_name", t.userName);
            n.setAttribute("x1_mm", NumberUtils.floatInvariant(t.x1Mm, 6));
            n.setAttribute("y1_mm", NumberUtils.floatInvariant(t.y1Mm, 6));
            n.setAttribute("x2_mm", NumberUtils.floatInvariant(t.x2Mm, 6));
            n.setAttribute("y2_mm", NumberUtils.floatInvariant(t.y2Mm, 6));
            n.setAttribute("width_mm", NumberUtils.floatInvariant(t.widthMm, 6));
            n.setAttribute("show_name", t.showName ? "1" : "0");
            n.setAttribute("label_offset_x_mm", NumberUtils.floatInvariant(t.labelOffsetXMm, 6));
            n.setAttribute("label_offset_y_mm", NumberUtils.floatInvariant(t.labelOffsetYMm, 6));
            n.setAttribute("label_flip_x", t.labelFlipX ? "1" : "0");
            n.setAttribute("label_flip_y", t.labelFlipY ? "1" : "0");

            Element s = doc.createElement("start_anchor");
            n.appendChild(s);
            s.setAttribute("type", String.valueOf(anchorTypeToInt(t.startAnchor.type)));
            s.setAttribute("target_id", String.valueOf(t.startAnchor.targetId));

            Element e = doc.createElement("end_anchor");
            n.appendChild(e);
            e.setAttribute("type", String.valueOf(anchorTypeToInt(t.endAnchor.type)));
            e.setAttribute("target_id", String.valueOf(t.endAnchor.targetId));

            Element bends = doc.createElement("bend_points");
            n.appendChild(bends);
            for (Point2D.Double bp : t.bendPoints) {
                Element pt = doc.createElement("pt");
                bends.appendChild(pt);
                pt.setAttribute("x_mm", NumberUtils.floatInvariant(bp.x, 6));
                pt.setAttribute("y_mm", NumberUtils.floatInvariant(bp.y, 6));
            }
        }

        Element holesNode = doc.createElement("holes");
        root.appendChild(holesNode);
        for (Hole h : holes) {
            Element n = doc.createElement("hole");
            holesNode.appendChild(n);
            n.setAttribute("id", String.valueOf(h.id));
            n.setAttribute("app_name", h.appName);
            n.setAttribute("user_name", h.userName);
            n.setAttribute("x_mm", NumberUtils.floatInvariant(h.xMm, 6));
            n.setAttribute("y_mm", NumberUtils.floatInvariant(h.yMm, 6));
            n.setAttribute("radius_mm", NumberUtils.floatInvariant(h.radiusMm, 6));
        }

        Element textsNode = doc.createElement("texts");
        root.appendChild(textsNode);
        for (PcbText t : texts) {
            Element n = doc.createElement("text");
            textsNode.appendChild(n);
            n.setAttribute("id", String.valueOf(t.id));
            n.setAttribute("app_name", t.appName);
            n.setAttribute("value", t.text);
            n.setAttribute("x_mm", NumberUtils.floatInvariant(t.xMm, 6));
            n.setAttribute("y_mm", NumberUtils.floatInvariant(t.yMm, 6));
            n.setAttribute("height_mm", NumberUtils.floatInvariant(t.heightMm, 6));
            n.setAttribute("monospaced", t.monospaced ? "1" : "0");
            n.setAttribute("mill_inside", t.millInside ? "1" : "0");
            n.setAttribute("flip_x", t.flipX ? "1" : "0");
            n.setAttribute("flip_y", t.flipY ? "1" : "0");
            n.setAttribute("flip_with_board", t.flipWithBoard ? "1" : "0");
        }

        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        transformer.transform(new DOMSource(doc), new StreamResult(file));
    }

    public XmlLoadResult load(File file) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        DocumentBuilder b = f.newDocumentBuilder();
        Document doc = b.parse(file);
        Element root = doc.getDocumentElement();
        if (root == null || !"pcb".equals(root.getNodeName())) {
            throw new IllegalArgumentException(Messages.get("error.invalidXml"));
        }

        XmlLoadResult result = new XmlLoadResult();
        result.gridMm = NumberUtils.parseInvariantFloatDef(attr(root, "grid_mm", "1.27"), 1.27);
        result.zoom = NumberUtils.parseInvariantFloatDef(attr(root, "zoom", "1.0"), 1.0);
        result.negative = attrBool(root, "negative", false);
        result.mirrorV  = attrBool(root, "mirror_v", false);   // assenti nei file vecchi -> false
        result.mirrorH  = attrBool(root, "mirror_h", false);

        Element boardNode = firstChild(root, "board_area");
        if (boardNode != null) {
            result.boardArea.defined = attrBool(boardNode, "defined", false);
            result.boardArea.xMm = attrFloat(boardNode, "x_mm", 0.0);
            result.boardArea.yMm = attrFloat(boardNode, "y_mm", 0.0);
            result.boardArea.widthMm = attrFloat(boardNode, "width_mm", 50.0);
            result.boardArea.heightMm = attrFloat(boardNode, "height_mm", 50.0);
        }

        int maxPadId = 0;
        int maxTrackId = 0;

        Element padsNode = firstChild(root, "pads");
        if (padsNode != null) {
            NodeList nodes = padsNode.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                if (!(nodes.item(i) instanceof Element n) || !"pad".equals(n.getNodeName())) continue;
                Pad p = new Pad();
                p.id = attrInt(n, "id", 0);
                p.appName = attr(n, "app_name", "Pad");
                p.userName = attr(n, "user_name", "");
                p.xMm = attrFloat(n, "x_mm", 0.0);
                p.yMm = attrFloat(n, "y_mm", 0.0);
                p.widthMm = attrFloat(n, "width_mm", DEFAULT_PAD_RADIUS_MM * 2.0);
                p.heightMm = attrFloat(n, "height_mm", DEFAULT_PAD_RADIUS_MM * 2.0);
                p.drillMm = attrFloat(n, "drill_mm", DEFAULT_DRILL_MM);
                String shapeValue = attr(n, "shape", "round").toLowerCase(Locale.ROOT);
                p.shape = shapeValue.equals("rect") || shapeValue.equals("rectangular")
                        ? PadShape.RECTANGULAR : PadShape.ROUND;
                p.selected = false;
                p.showName = attrBool(n, "show_name", true);
                p.labelOffsetXMm = attrFloat(n, "label_offset_x_mm", 0.4);
                p.labelOffsetYMm = attrFloat(n, "label_offset_y_mm", 0.4);
                // File precedenti: lo specchio spostava gli oggetti ma non le etichette, che vanno ribaltate ora
                p.labelFlipX = attrBool(n, "label_flip_x", result.mirrorV);
                p.labelFlipY = attrBool(n, "label_flip_y", result.mirrorH);
                result.pads.add(p);
                maxPadId = Math.max(maxPadId, p.id);
            }
        }

        Element tracksNode = firstChild(root, "tracks");
        if (tracksNode != null) {
            NodeList nodes = tracksNode.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                if (!(nodes.item(i) instanceof Element n) || !"track".equals(n.getNodeName())) continue;
                Track t = new Track();
                t.id = attrInt(n, "id", 0);
                t.appName = attr(n, "app_name", "Track");
                t.userName = attr(n, "user_name", "");
                t.x1Mm = attrFloat(n, "x1_mm", 0.0);
                t.y1Mm = attrFloat(n, "y1_mm", 0.0);
                t.x2Mm = attrFloat(n, "x2_mm", 0.0);
                t.y2Mm = attrFloat(n, "y2_mm", 0.0);
                t.widthMm = attrFloat(n, "width_mm", DEFAULT_TRACK_WIDTH_MM);
                t.selected = false;
                t.showName = attrBool(n, "show_name", true);
                t.labelOffsetXMm = attrFloat(n, "label_offset_x_mm", 0.4);
                t.labelOffsetYMm = attrFloat(n, "label_offset_y_mm", 0.4);
                t.labelFlipX = attrBool(n, "label_flip_x", result.mirrorV);
                t.labelFlipY = attrBool(n, "label_flip_y", result.mirrorH);

                Element s = firstChild(n, "start_anchor");
                t.startAnchor.type = intToAnchorType(attrInt(s, "type", 0));
                t.startAnchor.targetId = attrInt(s, "target_id", 0);

                Element e = firstChild(n, "end_anchor");
                t.endAnchor.type = intToAnchorType(attrInt(e, "type", 0));
                t.endAnchor.targetId = attrInt(e, "target_id", 0);

                Element bends = firstChild(n, "bend_points");
                if (bends != null) {
                    NodeList bps = bends.getChildNodes();
                    for (int j = 0; j < bps.getLength(); j++) {
                        if (!(bps.item(j) instanceof Element bp) || !"pt".equals(bp.getNodeName())) continue;
                        t.bendPoints.add(new Point2D.Double(attrFloat(bp, "x_mm", 0.0), attrFloat(bp, "y_mm", 0.0)));
                    }
                }

                result.tracks.add(t);
                maxTrackId = Math.max(maxTrackId, t.id);
            }
        }

        int maxHoleId = 0;
        Element holesNode = firstChild(root, "holes");
        if (holesNode != null) {
            NodeList nodes = holesNode.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                if (!(nodes.item(i) instanceof Element n) || !"hole".equals(n.getNodeName())) continue;
                Hole h = new Hole();
                h.id = attrInt(n, "id", 0);
                h.appName = attr(n, "app_name", "Hole");
                h.userName = attr(n, "user_name", "");
                h.xMm = attrFloat(n, "x_mm", 0.0);
                h.yMm = attrFloat(n, "y_mm", 0.0);
                h.radiusMm = attrFloat(n, "radius_mm", 1.5);
                h.selected = false;
                result.holes.add(h);
                maxHoleId = Math.max(maxHoleId, h.id);
            }
        }

        int maxTextId = 0;
        Element textsNode = firstChild(root, "texts");        // assente nei file precedenti
        if (textsNode != null) {
            NodeList nodes = textsNode.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                if (!(nodes.item(i) instanceof Element n) || !"text".equals(n.getNodeName())) continue;
                PcbText t = new PcbText();
                t.id = attrInt(n, "id", 0);
                t.appName = attr(n, "app_name", "TEXT_" + t.id);
                t.text = TextOutlines.clean(attr(n, "value", ""));
                t.xMm = attrFloat(n, "x_mm", 0.0);
                t.yMm = attrFloat(n, "y_mm", 0.0);
                double height = attrFloat(n, "height_mm", 3.0);
                t.heightMm = TextOutlines.validHeight(height) ? height : 3.0;
                t.monospaced = attrBool(n, "monospaced", false);
                t.millInside = attrBool(n, "mill_inside", false);
                t.flipX = attrBool(n, "flip_x", false);
                t.flipY = attrBool(n, "flip_y", false);
                t.flipWithBoard = attrBool(n, "flip_with_board", false);
                maxTextId = Math.max(maxTextId, t.id);
                if (!t.text.isEmpty()) result.texts.add(t);
            }
        }

        result.nextPadId = maxPadId + 1;
        result.nextTrackId = maxTrackId + 1;
        result.nextHoleId = maxHoleId + 1;
        result.nextTextId = maxTextId + 1;
        return result;
    }

    private static String attr(Element e, String name, String defValue) {
        if (e == null || !e.hasAttribute(name)) return defValue;
        return e.getAttribute(name);
    }

    private static double attrFloat(Element e, String name, double defValue) {
        return NumberUtils.parseInvariantFloatDef(attr(e, name, ""), defValue);
    }

    private static int attrInt(Element e, String name, int defValue) {
        return NumberUtils.parseIntDef(attr(e, name, ""), defValue);
    }

    private static boolean attrBool(Element e, String name, boolean defValue) {
        return NumberUtils.parseBoolDef(attr(e, name, ""), defValue);
    }

    private static Element firstChild(Element parent, String name) {
        if (parent == null) return null;
        NodeList list = parent.getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            if (list.item(i) instanceof Element e && name.equals(e.getNodeName())) return e;
        }
        return null;
    }

    private static int anchorTypeToInt(AnchorType type) {
        return switch (type) {
            case NONE -> 0;
            case PAD_CENTER -> 1;
            case TRACK_START -> 2;
            case TRACK_END -> 3;
        };
    }

    private static AnchorType intToAnchorType(int value) {
        return switch (value) {
            case 1 -> AnchorType.PAD_CENTER;
            case 2 -> AnchorType.TRACK_START;
            case 3 -> AnchorType.TRACK_END;
            default -> AnchorType.NONE;
        };
    }
}
