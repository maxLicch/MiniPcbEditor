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
package it.maxdev.pcbminieditor.mcp;

import it.maxdev.pcbminieditor.MiniPcbEditor;
import it.maxdev.pcbminieditor.controller.EditorController;
import it.maxdev.pcbminieditor.controller.EditorState;
import it.maxdev.pcbminieditor.controller.FileController;
import it.maxdev.pcbminieditor.model.AnchorRef;
import it.maxdev.pcbminieditor.model.AnchorType;
import it.maxdev.pcbminieditor.model.BoardArea;
import it.maxdev.pcbminieditor.model.HitInfo;
import it.maxdev.pcbminieditor.model.Hole;
import it.maxdev.pcbminieditor.model.ObjectType;
import it.maxdev.pcbminieditor.model.Pad;
import it.maxdev.pcbminieditor.model.PadShape;
import it.maxdev.pcbminieditor.model.ToolMode;
import it.maxdev.pcbminieditor.model.Track;

import it.maxdev.pcbminieditor.model.PcbText;
import it.maxdev.pcbminieditor.util.TextOutlines;
import javax.imageio.ImageIO;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Espone l'intero editor come insieme di tool MCP: creazione e modifica di
 * piazzole, tracce, fori e area PCB, selezione, trasformazioni, vista,
 * griglia, file, export, undo e ispezione (incluso lo screenshot del canvas).
 */
public final class EditorMcpTools {

    private final MiniPcbEditor editor;

    private EditorMcpTools(MiniPcbEditor editor) { this.editor = editor; }

    /** Costruisce il server MCP completo per l'editor indicato. */
    public static McpHttpServer createServer(MiniPcbEditor editor, String token) {
        EditorMcpTools tools = new EditorMcpTools(editor);
        McpToolRegistry registry = new McpToolRegistry(INSTRUCTIONS, tools.resourceProvider());
        tools.register(registry);
        return new McpHttpServer(registry, token);
    }

    private static final String INSTRUCTIONS = """
            MiniPcbEditor - editor PCB a singola faccia. Tutte le coordinate e le dimensioni sono
            in millimetri; l'asse Y cresce verso il basso. Gli oggetti sono identificati da un id
            numerico stabile (pad, track, hole, text hanno contatori separati). I text sono scritte incise dalla CNC.
            Flusso consigliato: usa get_state per leggere il disegno, poi i tool add_*/update_*
            per modificarlo e screenshot per verificare il risultato visivamente.
            Le tracce possono essere ancorate al centro di una piazzola (anchor PAD_CENTER):
            spostando la piazzola l'estremo agganciato la segue.
            Ogni modifica registra uno snapshot di undo, recuperabile con il tool undo.
            I tool cnc_* preparano il lavoro CNC e comandano la macchina reale. Per muoverla l'utente deve
            averlo abilitato nel pannello CNC; dopo ogni comando attendi ready=true in cnc_status. Le coordinate
            CNC hanno la Y verso l'alto. In caso di dubbio usa cnc_control con STOP.
            """;

    private EditorState      state() { return editor.getEditorState(); }
    private EditorController ctrl()  { return editor.getController(); }
    private FileController   files() { return editor.getFileController(); }

    // ===================================================================
    // Registrazione dei tool
    // ===================================================================

    private void register(McpToolRegistry r) {
        registerInspection(r);
        registerCreation(r);
        registerModification(r);
        registerBoard(r);
        registerSelection(r);
        registerViewAndTools(r);
        registerFiles(r);
        CncMcpTools.register(r, editor);
    }

    // ---------- Ispezione ----------

    private void registerInspection(McpToolRegistry r) {
        r.add(new McpTool("get_state", "Read the project",
                "Returns the full state of the drawing: pads, tracks, holes, engraved texts, PCB area, view, "
                        + "tool mode, current file and modified flag.",
                McpTool.schema(null,
                        "includePads", McpTool.flag("Include the pad list (default true)"),
                        "includeTracks", McpTool.flag("Include the track list (default true)"),
                        "includeHoles", McpTool.flag("Include the hole list (default true)"),
                        "includeTexts", McpTool.flag("Include the engraved text list (default true)")),
                true,
                args -> {
                    Map<String, Object> out = summary();
                    if (Json.bool(args, "includePads", true))   out.put("pads", padList());
                    if (Json.bool(args, "includeTracks", true)) out.put("tracks", trackList());
                    if (Json.bool(args, "includeHoles", true))  out.put("holes", holeList());
                    if (Json.bool(args, "includeTexts", true))  out.put("texts", textList());
                    return out;
                }));

        r.add(new McpTool("get_status", "Status summary",
                "Quick summary: object counts, current mode, zoom, status bar text.",
                McpTool.noArgs(), true, args -> summary()));

        r.add(new McpTool("get_bounds", "Drawing extent",
                "Returns the bounding box (mm) of the whole drawing and of the selection only.",
                McpTool.noArgs(), true, args -> {
                    double[] all = ctrl().getDrawingBounds();
                    double[] sel = ctrl().getSelectionBounds();
                    return Json.obj("drawing", boundsToJson(all), "selection", boundsToJson(sel));
                }));

        r.add(new McpTool("screenshot", "Canvas screenshot",
                "Captures the drawing area as a PNG image. Use it to visually check the result "
                        + "of a change.",
                McpTool.schema(null,
                        "full", McpTool.flag("true = whole canvas, false = visible portion only (default false)"),
                        "fitFirst", McpTool.flag("Fit the view to the drawing before capturing (default false)"),
                        "maxWidth", McpTool.integer("Maximum width in pixels (default 1200)")),
                true,
                args -> {
                    if (Json.bool(args, "fitFirst", false)) editor.fitAllToView();
                    BufferedImage image = editor.renderCanvasImage(
                            Json.bool(args, "full", false), Json.integer(args, "maxWidth", 1200));
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    ImageIO.write(image, "png", buffer);
                    return new McpTool.Image(Base64.getEncoder().encodeToString(buffer.toByteArray()), "image/png");
                }));

        r.add(new McpTool("hit_test", "Object at a point",
                "Reports which object is at the given coordinates (equivalent to a click at that point).",
                McpTool.schema(List.of("x", "y"), "x", McpTool.num("X (mm)"), "y", McpTool.num("Y (mm)")),
                true,
                args -> {
                    double x = Json.dbl(args, "x", 0), y = Json.dbl(args, "y", 0);
                    HitInfo hit = ctrl().hitTestObject(x, y);
                    if (!hit.isValid()) return Json.obj("found", Boolean.FALSE);
                    return Json.obj("found", Boolean.TRUE, "type", hit.type.name(),
                            "object", objectAt(hit));
                }));

        r.add(new McpTool("find_objects", "Find objects",
                "Searches pads, tracks, holes and engraved texts by name (substring, case-insensitive) and/or by proximity to a point.",
                McpTool.schema(null,
                        "name", McpTool.text("Substring of the user name or application name"),
                        "type", McpTool.enumOf("Filter by type", "PAD", "TRACK", "HOLE", "TEXT", "ANY"),
                        "nearX", McpTool.num("X of the reference point in mm"),
                        "nearY", McpTool.num("Y of the reference point in mm"),
                        "radius", McpTool.num("Maximum radius in mm from the reference point")),
                true, this::findObjects));

        r.add(new McpTool("measure", "Measure distance",
                "Distance between two points, given as coordinates or as pad/hole centers.",
                McpTool.schema(null,
                        "fromPadId", McpTool.integer("Start pad id"),
                        "toPadId", McpTool.integer("End pad id"),
                        "fromX", McpTool.num("Start X (mm)"), "fromY", McpTool.num("Start Y (mm)"),
                        "toX", McpTool.num("End X (mm)"), "toY", McpTool.num("End Y (mm)")),
                true, this::measure));
    }

    // ---------- Creazione ----------

    private void registerCreation(McpToolRegistry r) {
        r.add(new McpTool("add_pad", "Add pad",
                "Creates a round or rectangular pad. Fails if it overlaps an existing pad. "
                        + "Omitted sizes use the defaults set by the user in the editor.",
                McpTool.schema(List.of("x", "y"),
                        "x", McpTool.num("X of the center in mm"),
                        "y", McpTool.num("Y of the center in mm"),
                        "shape", McpTool.enumOf("Shape (default ROUND)", "ROUND", "RECTANGULAR"),
                        "width", McpTool.num("Width in mm (for ROUND it is the diameter)"),
                        "height", McpTool.num("Height in mm"),
                        "drill", McpTool.num("Hole diameter in mm"),
                        "name", McpTool.text("User name of the pad"),
                        "showName", McpTool.flag("Show the label on the drawing"),
                        "snap", McpTool.flag("Apply grid snap (default false)")),
                false,
                args -> {
                    double[] p = point(args, "x", "y", Json.bool(args, "snap", false));
                    PadShape shape = "RECTANGULAR".equalsIgnoreCase(Json.str(args, "shape", "ROUND"))
                            ? PadShape.RECTANGULAR : PadShape.ROUND;
                    var defaults = ctrl().state.defaults;
                    double w = Json.dbl(args, "width", defaults.padWidth(shape));
                    double h = Json.dbl(args, "height", shape == PadShape.ROUND ? w : defaults.padHeight(shape));
                    Pad pad = ctrl().addPadAt(p[0], p[1], shape, w, h, Json.dbl(args, "drill", defaults.padDrill(shape)));
                    if (pad == null) throw new McpHttpServer.McpException(
                            "Pad not created: it overlaps an existing pad at (" + p[0] + ", " + p[1] + ")");
                    if (Json.has(args, "name")) { pad.userName = Json.str(args, "name", pad.userName); }
                    pad.showName = Json.bool(args, "showName", pad.showName);
                    refresh();
                    return Json.obj("created", padJson(pad));
                }));

        r.add(new McpTool("add_hole", "Add hole",
                "Creates a mechanical (non-plated) hole.",
                McpTool.schema(List.of("x", "y"),
                        "x", McpTool.num("X of the center in mm"),
                        "y", McpTool.num("Y of the center in mm"),
                        "radius", McpTool.num("Radius in mm (default: set by the user in the editor)"),
                        "name", McpTool.text("User name of the hole"),
                        "snap", McpTool.flag("Apply grid snap (default false)")),
                false,
                args -> {
                    double[] p = point(args, "x", "y", Json.bool(args, "snap", false));
                    Hole hole = ctrl().addHoleAt(p[0], p[1], Json.dbl(args, "radius", ctrl().state.defaults.holeRadiusMm));
                    if (Json.has(args, "name")) hole.userName = Json.str(args, "name", hole.userName);
                    refresh();
                    return Json.obj("created", holeJson(hole));
                }));

        r.add(new McpTool("add_text", "Add engraved text",
                "Adds a text to be engraved by the CNC. (x, y) is the start of the baseline: the bottom-left corner of the "
                        + "capitals. Omitted values use the defaults set by the user in the editor.",
                McpTool.schema(List.of("x", "y", "text"),
                        "x", McpTool.num("X of the baseline start in mm"),
                        "y", McpTool.num("Y of the baseline in mm"),
                        "text", McpTool.text("Text to engrave, one line"),
                        "height", McpTool.num("Height of the capitals in mm (0.5-100)"),
                        "monospaced", McpTool.flag("All characters with the same width"),
                        "millInside", McpTool.flag("true = also mill inside the letters, false = outline only"),
                        "mirrored", McpTool.flag("Mirrored text (default false)"),
                        "flipWithBoard", McpTool.flag("true = the letters also flip when the drawing is mirrored, false = the text only moves"),
                        "snap", McpTool.flag("Apply grid snap (default false)")),
                false,
                args -> {
                    checkText(args);
                    double[] p = point(args, "x", "y", Json.bool(args, "snap", false));
                    PcbText t = ctrl().addTextAt(p[0], p[1], Json.str(args, "text", ""));
                    if (t == null) throw new McpHttpServer.McpException("The text is empty");
                    applyText(t, args);
                    refresh();
                    return Json.obj("created", textJson(t));
                }));

        r.add(new McpTool("add_track", "Add track",
                "Creates a track between two points. It can attach automatically to nearby pads "
                        + "or to explicitly given pads, and accept intermediate bend points.",
                McpTool.schema(null,
                        "x1", McpTool.num("Start X (mm)"), "y1", McpTool.num("Start Y (mm)"),
                        "x2", McpTool.num("End X (mm)"),  "y2", McpTool.num("End Y (mm)"),
                        "startPadId", McpTool.integer("Id of the pad to attach the starting end to"),
                        "endPadId", McpTool.integer("Id of the pad to attach the finishing end to"),
                        "width", McpTool.num("Track width in mm (default: set by the user in the editor)"),
                        "name", McpTool.text("User name of the track"),
                        "showName", McpTool.flag("Show the label on the drawing"),
                        "autoAnchor", McpTool.flag("Automatically attach nearby ends (default true)"),
                        "bends", McpTool.pointArray("Intermediate bend points in mm"),
                        "snap", McpTool.flag("Apply grid snap (default false)")),
                false, this::addTrack));
    }

    // ---------- Modifica ----------

    private void registerModification(McpToolRegistry r) {
        r.add(new McpTool("update_pad", "Edit pad",
                "Updates the properties of an existing pad. Only the given fields are applied.",
                McpTool.schema(List.of("id"),
                        "id", McpTool.integer("Pad id"),
                        "x", McpTool.num("New X (mm)"), "y", McpTool.num("New Y (mm)"),
                        "width", McpTool.num("Width in mm"), "height", McpTool.num("Height in mm"),
                        "drill", McpTool.num("Hole diameter in mm"),
                        "shape", McpTool.enumOf("Shape", "ROUND", "RECTANGULAR"),
                        "name", McpTool.text("User name"),
                        "showName", McpTool.flag("Show label"),
                        "labelOffsetX", McpTool.num("Label X offset in mm"),
                        "labelOffsetY", McpTool.num("Label Y offset in mm")),
                false,
                args -> {
                    Pad p = requirePad(Json.integer(args, "id", -1));
                    ctrl().pushUndoSnapshot();
                    if (Json.has(args, "x")) p.xMm = Json.dbl(args, "x", p.xMm);
                    if (Json.has(args, "y")) p.yMm = Json.dbl(args, "y", p.yMm);
                    if (Json.has(args, "width"))  p.widthMm  = Json.dbl(args, "width", p.widthMm);
                    if (Json.has(args, "height")) p.heightMm = Json.dbl(args, "height", p.heightMm);
                    if (Json.has(args, "drill"))  p.drillMm  = Json.dbl(args, "drill", p.drillMm);
                    if (Json.has(args, "shape"))
                        p.shape = "RECTANGULAR".equalsIgnoreCase(Json.str(args, "shape", "")) ?
                                PadShape.RECTANGULAR : PadShape.ROUND;
                    if (Json.has(args, "name")) p.userName = Json.str(args, "name", p.userName);
                    if (Json.has(args, "showName")) p.showName = Json.bool(args, "showName", p.showName);
                    if (Json.has(args, "labelOffsetX")) p.labelOffsetXMm = Json.dbl(args, "labelOffsetX", p.labelOffsetXMm);
                    if (Json.has(args, "labelOffsetY")) p.labelOffsetYMm = Json.dbl(args, "labelOffsetY", p.labelOffsetYMm);
                    ctrl().resolveAllTrackAnchors();
                    refresh();
                    return Json.obj("updated", padJson(p));
                }));

        r.add(new McpTool("update_track", "Edit track",
                "Updates an existing track: ends, width, name, label and bend points.",
                McpTool.schema(List.of("id"),
                        "id", McpTool.integer("Track id"),
                        "x1", McpTool.num("Start X (mm)"), "y1", McpTool.num("Start Y (mm)"),
                        "x2", McpTool.num("End X (mm)"),  "y2", McpTool.num("End Y (mm)"),
                        "width", McpTool.num("Width in mm"),
                        "name", McpTool.text("User name"),
                        "showName", McpTool.flag("Show label"),
                        "labelOffsetX", McpTool.num("Label X offset in mm"),
                        "labelOffsetY", McpTool.num("Label Y offset in mm"),
                        "bends", McpTool.pointArray("Fully replaces the bend points")),
                false,
                args -> {
                    Track t = requireTrack(Json.integer(args, "id", -1));
                    ctrl().pushUndoSnapshot();
                    if (Json.has(args, "x1")) t.x1Mm = Json.dbl(args, "x1", t.x1Mm);
                    if (Json.has(args, "y1")) t.y1Mm = Json.dbl(args, "y1", t.y1Mm);
                    if (Json.has(args, "x2")) t.x2Mm = Json.dbl(args, "x2", t.x2Mm);
                    if (Json.has(args, "y2")) t.y2Mm = Json.dbl(args, "y2", t.y2Mm);
                    if (Json.has(args, "width")) t.widthMm = Json.dbl(args, "width", t.widthMm);
                    if (Json.has(args, "name")) t.userName = Json.str(args, "name", t.userName);
                    if (Json.has(args, "showName")) t.showName = Json.bool(args, "showName", t.showName);
                    if (Json.has(args, "labelOffsetX")) t.labelOffsetXMm = Json.dbl(args, "labelOffsetX", t.labelOffsetXMm);
                    if (Json.has(args, "labelOffsetY")) t.labelOffsetYMm = Json.dbl(args, "labelOffsetY", t.labelOffsetYMm);
                    if (Json.has(args, "bends")) {
                        t.bendPoints.clear();
                        t.bendPoints.addAll(readPoints(args.get("bends")));
                    }
                    ctrl().resolveAllTrackAnchors();
                    refresh();
                    return Json.obj("updated", trackJson(t));
                }));

        r.add(new McpTool("update_hole", "Edit hole",
                "Updates position, radius or name of a hole.",
                McpTool.schema(List.of("id"),
                        "id", McpTool.integer("Hole id"),
                        "x", McpTool.num("New X (mm)"), "y", McpTool.num("New Y (mm)"),
                        "radius", McpTool.num("Radius in mm"),
                        "name", McpTool.text("User name")),
                false,
                args -> {
                    Hole h = requireHole(Json.integer(args, "id", -1));
                    ctrl().pushUndoSnapshot();
                    if (Json.has(args, "x")) h.xMm = Json.dbl(args, "x", h.xMm);
                    if (Json.has(args, "y")) h.yMm = Json.dbl(args, "y", h.yMm);
                    if (Json.has(args, "radius")) h.radiusMm = Json.dbl(args, "radius", h.radiusMm);
                    if (Json.has(args, "name")) h.userName = Json.str(args, "name", h.userName);
                    refresh();
                    return Json.obj("updated", holeJson(h));
                }));

        r.add(new McpTool("update_text", "Edit engraved text",
                "Updates an engraved text. Only the given fields are applied.",
                McpTool.schema(List.of("id"),
                        "id", McpTool.integer("Text id"),
                        "x", McpTool.num("New X of the baseline start (mm)"), "y", McpTool.num("New Y of the baseline (mm)"),
                        "text", McpTool.text("Text to engrave, one line"),
                        "height", McpTool.num("Height of the capitals in mm (0.5-100)"),
                        "monospaced", McpTool.flag("All characters with the same width"),
                        "millInside", McpTool.flag("true = also mill inside the letters, false = outline only"),
                        "mirrored", McpTool.flag("Mirrored text"),
                        "flipWithBoard", McpTool.flag("true = the letters also flip when the drawing is mirrored, false = the text only moves")),
                false,
                args -> {
                    PcbText t = ctrl().findTextById(Json.integer(args, "id", -1));
                    if (t == null) throw new McpHttpServer.McpException("Text does not exist: id " + Json.integer(args, "id", -1));
                    checkText(args);
                    ctrl().pushUndoSnapshot();
                    if (Json.has(args, "x")) t.xMm = Json.dbl(args, "x", t.xMm);
                    if (Json.has(args, "y")) t.yMm = Json.dbl(args, "y", t.yMm);
                    if (Json.has(args, "text")) t.text = TextOutlines.clean(Json.str(args, "text", t.text));
                    applyText(t, args);
                    refresh();
                    return Json.obj("updated", textJson(t));
                }));

        r.add(new McpTool("delete_objects", "Delete objects",
                "Deletes pads, tracks, holes and engraved texts by id. Tracks that lose both connections "
                        + "are removed in cascade.",
                McpTool.schema(null,
                        "padIds", McpTool.intArray("Ids of the pads to delete"),
                        "trackIds", McpTool.intArray("Ids of the tracks to delete"),
                        "holeIds", McpTool.intArray("Ids of the holes to delete"),
                        "textIds", McpTool.intArray("Ids of the engraved texts to delete")),
                false, this::deleteObjects));

        r.add(new McpTool("move_objects", "Move objects",
                "Translates the given objects (or the whole selection) by a delta in mm.",
                McpTool.schema(List.of("dx", "dy"),
                        "dx", McpTool.num("X offset in mm"),
                        "dy", McpTool.num("Y offset in mm"),
                        "padIds", McpTool.intArray("Pad ids; if omitted, acts on the selection"),
                        "trackIds", McpTool.intArray("Track ids"),
                        "holeIds", McpTool.intArray("Hole ids"),
                        "textIds", McpTool.intArray("Engraved text ids")),
                false, this::moveObjects));

        r.add(new McpTool("clone_pad", "Duplicate pad",
                "Duplicates a pad with all its characteristics (shape, size, drilling, name, label), "
                        + "placing it to the right of the original in the first free position.",
                McpTool.schema(List.of("id"), "id", McpTool.integer("Id of the pad to duplicate")),
                false,
                args -> {
                    int id = Json.integer(args, "id", -1);
                    requirePad(id);
                    Pad clone = ctrl().cloneObject(new HitInfo(ObjectType.PAD, ctrl().indexOfPadById(id)));
                    refresh();
                    return Json.obj("cloned", clone != null,
                            "pad", clone != null ? padJson(clone) : null);
                }));

        r.add(new McpTool("add_track_bend", "Add bend",
                "Inserts a bend point on a track, in the segment closest to the given point.",
                McpTool.schema(List.of("trackId", "x", "y"),
                        "trackId", McpTool.integer("Track id"),
                        "x", McpTool.num("X of the point in mm"),
                        "y", McpTool.num("Y of the point in mm"),
                        "snapToTrack", McpTool.flag("Projects the point onto the track (default true)")),
                false,
                args -> {
                    Track t = requireTrack(Json.integer(args, "trackId", -1));
                    double x = Json.dbl(args, "x", 0), y = Json.dbl(args, "y", 0);
                    int[] seg = new int[1];
                    Point2D.Double onTrack = ctrl().closestPointOnTrack(t, x, y, seg);
                    Point2D.Double p = Json.bool(args, "snapToTrack", true) ? onTrack : new Point2D.Double(x, y);
                    int index = Math.max(0, Math.min(t.bendPoints.size(), seg[0]));
                    ctrl().pushUndoSnapshot();
                    t.bendPoints.add(index, new Point2D.Double(p.x, p.y));
                    refresh();
                    return Json.obj("track", trackJson(t), "insertedAt", index);
                }));

        r.add(new McpTool("clear_track_bends", "Remove bends",
                "Deletes all bend points of a track.",
                McpTool.schema(List.of("trackId"), "trackId", McpTool.integer("Track id")),
                false,
                args -> {
                    Track t = requireTrack(Json.integer(args, "trackId", -1));
                    ctrl().pushUndoSnapshot();
                    ctrl().clearTrackBends(t);
                    refresh();
                    return Json.obj("track", trackJson(t));
                }));

        r.add(new McpTool("attach_track_to_pad", "Attach track to pad",
                "Connects one end of the track to the center of a pad; from then on the end follows it.",
                McpTool.schema(List.of("trackId", "padId"),
                        "trackId", McpTool.integer("Track id"),
                        "padId", McpTool.integer("Pad id"),
                        "end", McpTool.enumOf("End to attach (default auto)", "start", "end", "auto")),
                false,
                args -> {
                    Track t = requireTrack(Json.integer(args, "trackId", -1));
                    Pad p   = requirePad(Json.integer(args, "padId", -1));
                    String attached = ctrl().attachTrackToPad(t, p, Json.str(args, "end", "auto"));
                    if (attached == null) throw new McpHttpServer.McpException(
                            "No free end: track " + t.id + " is already attached to two pads");
                    return Json.obj("attachedEnd", attached, "track", trackJson(t));
                }));

        r.add(new McpTool("detach_track_anchor", "Detach track end",
                "Removes the anchor of a track end, leaving it free at its current coordinates.",
                McpTool.schema(List.of("trackId", "end"),
                        "trackId", McpTool.integer("Track id"),
                        "end", McpTool.enumOf("End to detach", "start", "end")),
                false,
                args -> {
                    Track t = requireTrack(Json.integer(args, "trackId", -1));
                    boolean startEnd = !"end".equalsIgnoreCase(Json.str(args, "end", "start"));
                    ctrl().detachTrackAnchor(t, startEnd);
                    return Json.obj("track", trackJson(t));
                }));

        r.add(new McpTool("undo", "Undo",
                "Undoes the last change by restoring the previous snapshot.",
                McpTool.noArgs(), false,
                args -> {
                    boolean available = !state().undoStack.isEmpty();
                    ctrl().undoLastAction();
                    return Json.obj("undone", available, "remainingUndoSteps", state().undoStack.size());
                }));
    }

    // ---------- Area PCB, negativo, specchio ----------

    private void registerBoard(McpToolRegistry r) {
        r.add(new McpTool("set_board_area", "Define PCB area",
                "Sets the PCB area rectangle (board). Required for the negative and for Gerber export "
                        + "with outline.",
                McpTool.schema(List.of("x", "y", "width", "height"),
                        "x", McpTool.num("X of the top-left corner in mm"),
                        "y", McpTool.num("Y of the top-left corner in mm"),
                        "width", McpTool.num("Width in mm"),
                        "height", McpTool.num("Height in mm"),
                        "fitView", McpTool.flag("Fit the view after the operation (default true)")),
                false,
                args -> {
                    ctrl().setBoardArea(Json.dbl(args, "x", 0), Json.dbl(args, "y", 0),
                            Json.dbl(args, "width", 50), Json.dbl(args, "height", 50));
                    if (Json.bool(args, "fitView", true)) editor.fitAllToView();
                    return Json.obj("boardArea", boardJson());
                }));

        r.add(new McpTool("clear_board_area", "Remove PCB area",
                "Deletes the PCB area definition and turns off the negative.",
                McpTool.noArgs(), false,
                args -> { ctrl().clearBoardArea(); return Json.obj("boardArea", boardJson()); }));

        r.add(new McpTool("board_area_mode", "PCB area drawing mode",
                "Activates the mode in which the user draws the PCB area by dragging the mouse on the canvas.",
                McpTool.noArgs(), false,
                args -> { editor.activateBoardAreaMode(); return Json.obj("boardMode", Boolean.TRUE); }));

        r.add(new McpTool("set_negative", "Negative",
                "Turns the negative view/export on or off (copper inverted inside the PCB area). "
                        + "Requires a defined PCB area.",
                McpTool.schema(List.of("enabled"), "enabled", McpTool.flag("true to enable the negative")),
                false,
                args -> {
                    boolean enabled = Json.bool(args, "enabled", false);
                    if (!editor.setNegativeMode(enabled)) throw new McpHttpServer.McpException(
                            "To enable the negative, first define the PCB area (set_board_area)");
                    return Json.obj("negative", state().negative);
                }));

        r.add(new McpTool("mirror", "Mirror drawing",
                "Mirrors pads, tracks, holes and engraved texts horizontally or vertically. The axis passes through the center of the PCB area "
                        + "if defined (the outline stays unchanged), otherwise through the center of the drawing extent.",
                McpTool.schema(List.of("axis"),
                        "axis", McpTool.enumOf("Mirror axis", "vertical", "horizontal")),
                false,
                args -> {
                    boolean vertical = !"horizontal".equalsIgnoreCase(Json.str(args, "axis", "vertical"));
                    if (!editor.mirrorDrawing(vertical)) throw new McpHttpServer.McpException(
                            "No object to mirror");
                    return Json.obj("mirrored", vertical ? "vertical" : "horizontal",
                            "mirrorV", state().mirrorV, "mirrorH", state().mirrorH,
                            "bounds", boundsToJson(ctrl().getDrawingBounds()));
                }));
    }

    // ---------- Selezione ----------

    private void registerSelection(McpToolRegistry r) {
        r.add(new McpTool("select", "Select objects",
                "Selects by pad, track, hole and engraved text id.",
                McpTool.schema(null,
                        "padIds", McpTool.intArray("Pad ids"),
                        "trackIds", McpTool.intArray("Track ids"),
                        "holeIds", McpTool.intArray("Hole ids"),
                        "textIds", McpTool.intArray("Engraved text ids"),
                        "mode", McpTool.enumOf("replace replaces the selection, add extends it, "
                                + "toggle inverts it (default replace)", "replace", "add", "toggle")),
                false, this::select));

        r.add(new McpTool("select_all", "Select all",
                "Selects all objects, optionally filtering by type.",
                McpTool.schema(null,
                        "types", Json.obj("type", "array", "description", "Types to select",
                                "items", McpTool.enumOf("Type", "PAD", "TRACK", "HOLE", "TEXT"))),
                false,
                args -> {
                    List<Object> types = Json.asArr(args.get("types"));
                    boolean all = types == null || types.isEmpty();
                    boolean pads   = all || types.contains("PAD");
                    boolean tracks = all || types.contains("TRACK");
                    boolean holes  = all || types.contains("HOLE");
                    ctrl().clearSelection();
                    if (pads)   for (Pad p : state().pads)     p.selected = true;
                    if (tracks) for (Track t : state().tracks) t.selected = true;
                    if (holes)  for (Hole h : state().holes)   h.selected = true;
                    if (all || types.contains("TEXT")) for (PcbText t : state().texts) t.selected = true;
                    refresh();
                    return selectionJson();
                }));

        r.add(new McpTool("clear_selection", "Deselect all",
                "Clears the current selection.",
                McpTool.noArgs(), false,
                args -> { ctrl().clearSelection(); refresh(); return selectionJson(); }));

        r.add(new McpTool("select_in_rect", "Select by area",
                "Selects all objects falling inside the given rectangle (window selection).",
                McpTool.schema(List.of("x", "y", "width", "height"),
                        "x", McpTool.num("X (mm)"), "y", McpTool.num("Y (mm)"),
                        "width", McpTool.num("Width in mm"), "height", McpTool.num("Height in mm"),
                        "additive", McpTool.flag("Adds to the existing selection (default false)")),
                false,
                args -> {
                    Rectangle2D.Double rect = new Rectangle2D.Double(
                            Json.dbl(args, "x", 0), Json.dbl(args, "y", 0),
                            Math.abs(Json.dbl(args, "width", 0)), Math.abs(Json.dbl(args, "height", 0)));
                    ctrl().selectObjectsInRectangle(rect, Json.bool(args, "additive", false));
                    refresh();
                    return selectionJson();
                }));

        r.add(new McpTool("delete_selected", "Delete selection",
                "Deletes all currently selected objects.",
                McpTool.noArgs(), false,
                args -> {
                    int count = ctrl().selectedObjectsCount();
                    ctrl().deleteSelectedObjects();
                    return Json.obj("deleted", count, "state", summary());
                }));

        r.add(new McpTool("move_selected", "Move selection",
                "Translates the selected objects by a delta in mm.",
                McpTool.schema(List.of("dx", "dy"),
                        "dx", McpTool.num("X offset in mm"),
                        "dy", McpTool.num("Y offset in mm")),
                false,
                args -> {
                    if (ctrl().selectedObjectsCount() == 0)
                        throw new McpHttpServer.McpException("No object selected");
                    ctrl().pushUndoSnapshot();
                    ctrl().moveSelectedObjects(Json.dbl(args, "dx", 0), Json.dbl(args, "dy", 0));
                    refresh();
                    return selectionJson();
                }));

        r.add(new McpTool("get_selection", "Read selection",
                "Lists the currently selected objects.",
                McpTool.noArgs(), true, args -> selectionJson()));
    }

    // ---------- Strumenti, vista, griglia ----------

    private void registerViewAndTools(McpToolRegistry r) {
        r.add(new McpTool("set_tool_mode", "Change tool",
                "Sets the active tool in the toolbar (equivalent to pressing its button).",
                McpTool.schema(List.of("mode"),
                        "mode", McpTool.enumOf("Tool", "SELECT", "ADD_ROUND_PAD", "ADD_RECT_PAD",
                                "ADD_TRACK", "ADD_HOLE", "ADD_TEXT")),
                false,
                args -> {
                    String mode = Json.str(args, "mode", "SELECT").toUpperCase(Locale.ROOT);
                    try { editor.setMode(ToolMode.valueOf(mode)); }
                    catch (IllegalArgumentException ex) {
                        throw new McpHttpServer.McpException("Invalid tool: " + mode);
                    }
                    return Json.obj("toolMode", state().toolMode.name());
                }));

        r.add(new McpTool("set_zoom", "Set zoom",
                "Sets the zoom to the nearest available level to the requested percentage (50-500%).",
                McpTool.schema(List.of("percent"), "percent", McpTool.num("Zoom percentage")),
                false,
                args -> Json.obj("zoom", editor.applyZoomPercent(Json.dbl(args, "percent", 100)),
                        "availableLevels", editor.getZoomLevels())));

        r.add(new McpTool("fit_view", "Fit view",
                "Fits zoom and scrolling to frame the whole drawing.",
                McpTool.noArgs(), false,
                args -> { editor.fitAllToView(); return viewJson(); }));

        r.add(new McpTool("pan_view", "Move view",
                "Scrolls the view by a delta in pixels, or centers the view on a point in mm.",
                McpTool.schema(null,
                        "dxPx", McpTool.num("Horizontal scroll in pixels"),
                        "dyPx", McpTool.num("Vertical scroll in pixels"),
                        "centerXMm", McpTool.num("X of the point to center on, in mm"),
                        "centerYMm", McpTool.num("Y of the point to center on, in mm")),
                false,
                args -> {
                    if (Json.has(args, "centerXMm") || Json.has(args, "centerYMm")) {
                        editor.centerViewOn(Json.dbl(args, "centerXMm", 0), Json.dbl(args, "centerYMm", 0));
                    } else {
                        editor.panViewBy(Json.dbl(args, "dxPx", 0), Json.dbl(args, "dyPx", 0));
                    }
                    return viewJson();
                }));

        r.add(new McpTool("set_grid", "Set grid",
                "Changes the grid step in millimeters (also used by snap).",
                McpTool.schema(List.of("stepMm"), "stepMm", McpTool.num("Grid step in mm, e.g. 1.27 or 2.54")),
                false,
                args -> {
                    double step = Json.dbl(args, "stepMm", 1.27);
                    if (step <= 0) throw new McpHttpServer.McpException("The grid step must be positive");
                    editor.setGridMm(step);
                    return Json.obj("gridMm", editor.getGridMm());
                }));

        r.add(new McpTool("set_snap", "Enable/disable snap",
                "Enables or disables snapping to the grid.",
                McpTool.schema(List.of("enabled"), "enabled", McpTool.flag("true to enable snap")),
                false,
                args -> {
                    editor.setSnapEnabled(Json.bool(args, "enabled", true));
                    return Json.obj("snap", editor.isSnapEnabled(), "gridMm", editor.getGridMm());
                }));
    }

    // ---------- File ed export ----------

    private void registerFiles(McpToolRegistry r) {
        r.add(new McpTool("new_project", "New project",
                "Clears the editor completely. WARNING: unsaved changes will be lost; "
                        + "use save_project first if needed.",
                McpTool.schema(null, "confirm", McpTool.flag("Must be true to proceed")),
                false,
                args -> {
                    if (!Json.bool(args, "confirm", false)) throw new McpHttpServer.McpException(
                            "Destructive operation: call again with confirm=true");
                    files().resetEditorCompletely();
                    return summary();
                }));

        r.add(new McpTool("clear_all", "Clear drawing",
                "Deletes all objects, keeping the PCB area and settings. Can be undone with undo.",
                McpTool.noArgs(), false,
                args -> { files().clearAll(); return summary(); }));

        r.add(new McpTool("open_project", "Open XML file",
                "Loads a PCB project from an XML file and fits the zoom to show the whole drawing (maximum 100%).",
                McpTool.schema(List.of("path"), "path", McpTool.text("Absolute path of the .xml file")),
                false,
                args -> {
                    File file = requireExistingFile(Json.str(args, "path", null));
                    files().loadXmlFrom(file);   // include già il fit automatico (max 100%)
                    Map<String, Object> out = summary();
                    out.put("loadedFrom", file.getAbsolutePath());
                    return out;
                }));

        r.add(new McpTool("save_project", "Save XML file",
                "Saves the project in XML format. Without 'path' it reuses the current file.",
                McpTool.schema(null, "path", McpTool.text("Destination .xml path (optional)")),
                false,
                args -> {
                    String path = Json.str(args, "path", null);
                    File target;
                    if (path == null || path.isBlank()) {
                        if (state().currentXmlFile == null) throw new McpHttpServer.McpException(
                                "No current file: specify 'path'");
                        target = files().saveXmlTo(state().currentXmlFile);
                    } else {
                        target = files().saveXmlTo(new File(path));
                    }
                    return Json.obj("savedTo", target.getAbsolutePath(), "dirty", state().dirty);
                }));

        r.add(new McpTool("export_svg", "Export SVG",
                "Exports the drawing in SVG format.",
                McpTool.schema(List.of("path"),
                        "path", McpTool.text("Destination .svg path"),
                        "originOnBoard", McpTool.flag("Use the PCB area corner as origin (default true "
                                + "if the area is defined)")),
                false,
                args -> {
                    File target = files().exportSvgTo(requireWritableFile(Json.str(args, "path", null)),
                            Json.bool(args, "originOnBoard", true));
                    return Json.obj("exportedTo", target.getAbsolutePath());
                }));

        r.add(new McpTool("export_gerber", "Export Gerber",
                "Exports copper, drill holes (Excellon) and board outline from the given .gbr path.",
                McpTool.schema(List.of("path"), "path", McpTool.text("Destination .gbr path")),
                false,
                args -> {
                    File target = files().exportGerberTo(requireWritableFile(Json.str(args, "path", null)));
                    return Json.obj("exportedTo", target.getAbsolutePath());
                }));
    }

    // ===================================================================
    // Implementazioni condivise
    // ===================================================================

    private Object addTrack(Map<String, Object> args) throws Exception {
        boolean snap = Json.bool(args, "snap", false);
        boolean auto = Json.bool(args, "autoAnchor", true);

        AnchorRef startAnchor = new AnchorRef();
        AnchorRef endAnchor   = new AnchorRef();
        Double x1 = null, y1 = null, x2 = null, y2 = null;

        if (Json.has(args, "startPadId")) {
            Pad p = requirePad(Json.integer(args, "startPadId", -1));
            startAnchor.type = AnchorType.PAD_CENTER; startAnchor.targetId = p.id;
            x1 = p.xMm; y1 = p.yMm;
        }
        if (Json.has(args, "endPadId")) {
            Pad p = requirePad(Json.integer(args, "endPadId", -1));
            endAnchor.type = AnchorType.PAD_CENTER; endAnchor.targetId = p.id;
            x2 = p.xMm; y2 = p.yMm;
        }
        if (Json.has(args, "x1")) x1 = snapValue(Json.dbl(args, "x1", 0), snap);
        if (Json.has(args, "y1")) y1 = snapValue(Json.dbl(args, "y1", 0), snap);
        if (Json.has(args, "x2")) x2 = snapValue(Json.dbl(args, "x2", 0), snap);
        if (Json.has(args, "y2")) y2 = snapValue(Json.dbl(args, "y2", 0), snap);

        if (x1 == null || y1 == null || x2 == null || y2 == null) throw new McpHttpServer.McpException(
                "x1,y1,x2,y2 or startPadId/endPadId are required to determine the track ends");

        if (auto && startAnchor.type == AnchorType.NONE) startAnchor = ctrl().findBestAnchor(x1, y1);
        if (auto && endAnchor.type == AnchorType.NONE)   endAnchor   = ctrl().findBestAnchor(x2, y2);

        Track t = ctrl().createTrack(x1, y1, x2, y2, startAnchor, endAnchor,
                Json.dbl(args, "width", ctrl().state.defaults.trackWidthMm));
        if (Json.has(args, "name")) t.userName = Json.str(args, "name", t.userName);
        if (Json.has(args, "showName")) t.showName = Json.bool(args, "showName", t.showName);
        if (Json.has(args, "bends")) t.bendPoints.addAll(readPoints(args.get("bends")));
        refresh();
        return Json.obj("created", trackJson(t));
    }

    private Object deleteObjects(Map<String, Object> args) throws Exception {
        List<Integer> padIds   = Json.intList(args, "padIds");
        List<Integer> trackIds = Json.intList(args, "trackIds");
        List<Integer> holeIds  = Json.intList(args, "holeIds");
        List<Integer> textIds  = Json.intList(args, "textIds");
        if (padIds.isEmpty() && trackIds.isEmpty() && holeIds.isEmpty() && textIds.isEmpty())
            throw new McpHttpServer.McpException("Specify at least one id in padIds, trackIds, holeIds or textIds");

        boolean[] previous = saveSelection();
        try {
            ctrl().clearSelection();
            int found = 0;
            for (int id : padIds)   { Pad p = ctrl().findPadById(id);   if (p != null) { p.selected = true; found++; } }
            for (int id : trackIds) { Track t = ctrl().findTrackById(id); if (t != null) { t.selected = true; found++; } }
            for (int id : holeIds)  { Hole h = ctrl().findHoleById(id);  if (h != null) { h.selected = true; found++; } }
            for (int id : textIds)  { PcbText t = ctrl().findTextById(id); if (t != null) { t.selected = true; found++; } }
            if (found == 0) throw new McpHttpServer.McpException("No object found with the given ids");
            ctrl().deleteSelectedObjects();
            return Json.obj("deleted", found, "state", summary());
        } catch (Exception ex) {
            restoreSelection(previous);
            throw ex;
        }
    }

    private Object moveObjects(Map<String, Object> args) throws Exception {
        double dx = Json.dbl(args, "dx", 0), dy = Json.dbl(args, "dy", 0);
        List<Integer> padIds   = Json.intList(args, "padIds");
        List<Integer> trackIds = Json.intList(args, "trackIds");
        List<Integer> holeIds  = Json.intList(args, "holeIds");
        List<Integer> textIds  = Json.intList(args, "textIds");

        ctrl().pushUndoSnapshot();
        if (padIds.isEmpty() && trackIds.isEmpty() && holeIds.isEmpty() && textIds.isEmpty()) {
            if (ctrl().selectedObjectsCount() == 0)
                throw new McpHttpServer.McpException("No id given and no object selected");
            ctrl().moveSelectedObjects(dx, dy);
        } else {
            for (int id : padIds)   { Pad p = ctrl().findPadById(id);   if (p != null) { p.xMm += dx; p.yMm += dy; } }
            for (int id : holeIds)  { Hole h = ctrl().findHoleById(id); if (h != null) { h.xMm += dx; h.yMm += dy; } }
            for (int id : textIds)  { PcbText t = ctrl().findTextById(id); if (t != null) { t.xMm += dx; t.yMm += dy; } }
            for (int id : trackIds) {
                Track t = ctrl().findTrackById(id);
                if (t == null) continue;
                t.x1Mm += dx; t.y1Mm += dy; t.x2Mm += dx; t.y2Mm += dy;
                for (Point2D.Double bp : t.bendPoints) { bp.x += dx; bp.y += dy; }
            }
            ctrl().resolveAllTrackAnchors();
        }
        refresh();
        return Json.obj("dx", dx, "dy", dy, "bounds", boundsToJson(ctrl().getDrawingBounds()));
    }

    private Object select(Map<String, Object> args) {
        String mode = Json.str(args, "mode", "replace").toLowerCase(Locale.ROOT);
        if ("replace".equals(mode)) ctrl().clearSelection();
        for (int id : Json.intList(args, "padIds")) {
            Pad p = ctrl().findPadById(id);
            if (p != null) p.selected = "toggle".equals(mode) ? !p.selected : true;
        }
        for (int id : Json.intList(args, "trackIds")) {
            Track t = ctrl().findTrackById(id);
            if (t != null) t.selected = "toggle".equals(mode) ? !t.selected : true;
        }
        for (int id : Json.intList(args, "holeIds")) {
            Hole h = ctrl().findHoleById(id);
            if (h != null) h.selected = "toggle".equals(mode) ? !h.selected : true;
        }
        for (int id : Json.intList(args, "textIds")) {
            PcbText t = ctrl().findTextById(id);
            if (t != null) t.selected = "toggle".equals(mode) ? !t.selected : true;
        }
        refresh();
        return selectionJson();
    }

    private Object findObjects(Map<String, Object> args) {
        String needle = Json.str(args, "name", null);
        String lower  = needle == null ? null : needle.toLowerCase(Locale.ROOT);
        String type   = Json.str(args, "type", "ANY").toUpperCase(Locale.ROOT);
        boolean useNear = Json.has(args, "nearX") && Json.has(args, "nearY");
        double nx = Json.dbl(args, "nearX", 0), ny = Json.dbl(args, "nearY", 0);
        double radius = Json.dbl(args, "radius", 5.0);

        List<Object> pads = new ArrayList<>(), tracks = new ArrayList<>(), holes = new ArrayList<>();
        if (type.equals("ANY") || type.equals("PAD")) {
            for (Pad p : state().pads) {
                if (!nameMatches(lower, p.userName, p.appName)) continue;
                if (useNear && Point2D.distance(nx, ny, p.xMm, p.yMm) > radius) continue;
                pads.add(padJson(p));
            }
        }
        if (type.equals("ANY") || type.equals("TRACK")) {
            for (Track t : state().tracks) {
                if (!nameMatches(lower, t.userName, t.appName)) continue;
                if (useNear) {
                    Point2D.Double closest = ctrl().closestPointOnTrack(t, nx, ny, new int[1]);
                    if (Point2D.distance(nx, ny, closest.x, closest.y) > radius) continue;
                }
                tracks.add(trackJson(t));
            }
        }
        if (type.equals("ANY") || type.equals("HOLE")) {
            for (Hole h : state().holes) {
                if (!nameMatches(lower, h.userName, h.appName)) continue;
                if (useNear && Point2D.distance(nx, ny, h.xMm, h.yMm) > radius) continue;
                holes.add(holeJson(h));
            }
        }
        List<Object> texts = new ArrayList<>();
        if (type.equals("ANY") || type.equals("TEXT")) {
            for (PcbText t : state().texts) {
                if (!nameMatches(lower, t.text, t.appName)) continue;
                if (useNear) {
                    Rectangle2D b = TextOutlines.bounds(t);
                    double ex = Math.max(0, Math.max(b.getMinX() - nx, nx - b.getMaxX())), ey = Math.max(0, Math.max(b.getMinY() - ny, ny - b.getMaxY()));
                    if (Math.hypot(ex, ey) > radius) continue;
                }
                texts.add(textJson(t));
            }
        }
        return Json.obj("pads", pads, "tracks", tracks, "holes", holes, "texts", texts,
                "total", pads.size() + tracks.size() + holes.size() + texts.size());
    }

    private Object measure(Map<String, Object> args) throws Exception {
        double[] from = resolveMeasurePoint(args, "fromPadId", "fromX", "fromY");
        double[] to   = resolveMeasurePoint(args, "toPadId", "toX", "toY");
        double dx = to[0] - from[0], dy = to[1] - from[1];
        return Json.obj("from", Json.obj("x", from[0], "y", from[1]),
                "to", Json.obj("x", to[0], "y", to[1]),
                "dxMm", dx, "dyMm", dy, "distanceMm", Math.hypot(dx, dy));
    }

    private double[] resolveMeasurePoint(Map<String, Object> args, String padKey, String xKey, String yKey)
            throws Exception {
        if (Json.has(args, padKey)) {
            Pad p = requirePad(Json.integer(args, padKey, -1));
            return new double[]{p.xMm, p.yMm};
        }
        if (Json.has(args, xKey) && Json.has(args, yKey)) {
            return new double[]{Json.dbl(args, xKey, 0), Json.dbl(args, yKey, 0)};
        }
        throw new McpHttpServer.McpException("Point not specified: provide " + padKey
                + " or " + xKey + "/" + yKey);
    }

    // ===================================================================
    // Risorse MCP
    // ===================================================================

    private McpToolRegistry.ResourceProvider resourceProvider() {
        return new McpToolRegistry.ResourceProvider() {
            @Override public List<Object> descriptors() {
                return Json.arr(
                        Json.obj("uri", "pcb://project/state", "name", "Project state",
                                "description", "Full drawing state in JSON", "mimeType", "application/json"),
                        Json.obj("uri", "pcb://project/xml", "name", "Project XML",
                                "description", "Native XML serialization of the project", "mimeType", "application/xml"),
                        Json.obj("uri", "pcb://project/svg", "name", "SVG preview",
                                "description", "SVG render of the current drawing", "mimeType", "image/svg+xml"));
            }

            @Override public List<Object> read(String uri) throws Exception {
                switch (uri) {
                    case "pcb://project/state" -> {
                        Map<String, Object> out = summary();
                        out.put("pads", padList());
                        out.put("tracks", trackList());
                        out.put("holes", holeList());
                        out.put("texts", textList());
                        return Json.arr(Json.obj("uri", uri, "mimeType", "application/json",
                                "text", Json.write(out)));
                    }
                    case "pcb://project/xml" -> {
                        Path tmp = Files.createTempFile("minipcb-", ".xml");
                        try {
                            files().writeXmlSnapshot(tmp.toFile());
                            return Json.arr(Json.obj("uri", uri, "mimeType", "application/xml",
                                    "text", Files.readString(tmp, StandardCharsets.UTF_8)));
                        } finally { Files.deleteIfExists(tmp); }
                    }
                    case "pcb://project/svg" -> {
                        Path tmp = Files.createTempFile("minipcb-", ".svg");
                        try {
                            files().exportSvgTo(tmp.toFile(), state().boardArea.defined);
                            return Json.arr(Json.obj("uri", uri, "mimeType", "image/svg+xml",
                                    "text", Files.readString(tmp, StandardCharsets.UTF_8)));
                        } finally { Files.deleteIfExists(tmp); }
                    }
                    default -> throw new McpHttpServer.McpException("Unknown resource: " + uri);
                }
            }
        };
    }

    // ===================================================================
    // Serializzazione dello stato
    // ===================================================================

    private Map<String, Object> summary() {
        EditorState s = state();
        return Json.obj(
                "pads", s.pads.size(),
                "tracks", s.tracks.size(),
                "holes", s.holes.size(),
                "texts", s.texts.size(),
                "selected", ctrl().selectedObjectsCount(),
                "toolMode", s.toolMode.name(),
                "boardMode", s.boardMode,
                "negative", s.negative,
                "mirrorV", s.mirrorV,
                "mirrorH", s.mirrorH,
                "boardArea", boardJson(),
                "view", viewJson(),
                "gridMm", editor.getGridMm(),
                "snap", editor.isSnapEnabled(),
                "currentFile", s.currentXmlFile == null ? null : s.currentXmlFile.getAbsolutePath(),
                "dirty", s.dirty,
                "undoSteps", s.undoStack.size(),
                "statusText", editor.getStatusText());
    }

    private Map<String, Object> viewJson() {
        return Json.obj("zoom", editor.getZoomLabel(),
                "zoomFactor", state().zoomFactor,
                "offsetXPx", state().viewOffsetXPx,
                "offsetYPx", state().viewOffsetYPx);
    }

    private Map<String, Object> boardJson() {
        BoardArea b = state().boardArea;
        return Json.obj("defined", b.defined, "x", b.xMm, "y", b.yMm,
                "width", b.widthMm, "height", b.heightMm);
    }

    private static Map<String, Object> boundsToJson(double[] b) {
        if (b == null || b[0] >= Double.MAX_VALUE / 2) return Json.obj("empty", Boolean.TRUE);
        return Json.obj("empty", Boolean.FALSE, "minX", b[0], "minY", b[1], "maxX", b[2], "maxY", b[3],
                "width", b[2] - b[0], "height", b[3] - b[1]);
    }

    private List<Object> padList() {
        List<Object> out = new ArrayList<>();
        for (Pad p : state().pads) out.add(padJson(p));
        return out;
    }

    private List<Object> trackList() {
        List<Object> out = new ArrayList<>();
        for (Track t : state().tracks) out.add(trackJson(t));
        return out;
    }

    private List<Object> holeList() {
        List<Object> out = new ArrayList<>();
        for (Hole h : state().holes) out.add(holeJson(h));
        return out;
    }

    private List<Object> textList() {
        List<Object> out = new ArrayList<>();
        for (PcbText t : state().texts) out.add(textJson(t));
        return out;
    }

    private static Map<String, Object> textJson(PcbText t) {
        Rectangle2D b = TextOutlines.bounds(t);
        return Json.obj("id", t.id, "appName", t.appName, "text", t.text, "x", t.xMm, "y", t.yMm, "height", t.heightMm,
                "monospaced", t.monospaced, "millInside", t.millInside, "mirrored", t.isMirrored(), "flipWithBoard", t.flipWithBoard, "selected", t.selected,
                "bounds", boundsToJson(new double[]{b.getMinX(), b.getMinY(), b.getMaxX(), b.getMaxY()}));
    }

    /** Controlli prima di modificare il disegno: un errore non deve lasciare passi di undo a vuoto. */
    private static void checkText(Map<String, Object> args) throws McpHttpServer.McpException {
        if (Json.has(args, "text") && TextOutlines.clean(Json.str(args, "text", "")).isEmpty())
            throw new McpHttpServer.McpException("The text is empty");
        if (Json.has(args, "height") && !TextOutlines.validHeight(Json.dbl(args, "height", 0)))
            throw new McpHttpServer.McpException("The text height must be between 0.5 and 100 mm");
    }

    private static void applyText(PcbText t, Map<String, Object> args) {
        t.heightMm   = Json.dbl(args, "height", t.heightMm);
        t.monospaced = Json.bool(args, "monospaced", t.monospaced);
        t.millInside = Json.bool(args, "millInside", t.millInside);
        t.flipWithBoard = Json.bool(args, "flipWithBoard", t.flipWithBoard);
        boolean mirrored = Json.bool(args, "mirrored", t.isMirrored());
        if (mirrored != t.isMirrored()) TextOutlines.setMirrored(t, mirrored);
    }

    private static Map<String, Object> padJson(Pad p) {
        return Json.obj("id", p.id, "name", p.userName, "appName", p.appName,
                "x", p.xMm, "y", p.yMm, "width", p.widthMm, "height", p.heightMm,
                "drill", p.drillMm, "shape", p.shape == null ? "ROUND" : p.shape.name(),
                "selected", p.selected, "showName", p.showName,
                "labelOffsetX", p.labelOffsetXMm, "labelOffsetY", p.labelOffsetYMm);
    }

    private static Map<String, Object> trackJson(Track t) {
        List<Object> bends = new ArrayList<>();
        for (Point2D.Double bp : t.bendPoints) bends.add(Json.obj("x", bp.x, "y", bp.y));
        return Json.obj("id", t.id, "name", t.userName, "appName", t.appName,
                "x1", t.x1Mm, "y1", t.y1Mm, "x2", t.x2Mm, "y2", t.y2Mm,
                "width", t.widthMm, "selected", t.selected, "showName", t.showName,
                "startAnchor", anchorJson(t.startAnchor), "endAnchor", anchorJson(t.endAnchor),
                "bends", bends,
                "labelOffsetX", t.labelOffsetXMm, "labelOffsetY", t.labelOffsetYMm);
    }

    private static Map<String, Object> holeJson(Hole h) {
        return Json.obj("id", h.id, "name", h.userName, "appName", h.appName,
                "x", h.xMm, "y", h.yMm, "radius", h.radiusMm, "selected", h.selected);
    }

    private static Map<String, Object> anchorJson(AnchorRef a) {
        if (a == null || a.type == AnchorType.NONE) return Json.obj("type", "NONE");
        return Json.obj("type", a.type.name(), "targetId", a.targetId);
    }

    private Map<String, Object> selectionJson() {
        List<Object> pads = new ArrayList<>(), tracks = new ArrayList<>(), holes = new ArrayList<>();
        for (Pad p : state().pads)     if (p.selected) pads.add(padJson(p));
        for (Track t : state().tracks) if (t.selected) tracks.add(trackJson(t));
        for (Hole h : state().holes)   if (h.selected) holes.add(holeJson(h));
        List<Object> texts = new ArrayList<>();
        for (PcbText t : state().texts) if (t.selected) texts.add(textJson(t));
        return Json.obj("count", pads.size() + tracks.size() + holes.size() + texts.size(),
                "pads", pads, "tracks", tracks, "holes", holes, "texts", texts,
                "bounds", boundsToJson(ctrl().getSelectionBounds()));
    }

    private Object objectAt(HitInfo hit) {
        return switch (hit.type) {
            case PAD   -> padJson(state().pads.get(hit.index));
            case TRACK -> trackJson(state().tracks.get(hit.index));
            case HOLE  -> holeJson(state().holes.get(hit.index));
            case TEXT  -> textJson(state().texts.get(hit.index));
            case NONE  -> null;
        };
    }

    // ===================================================================
    // Utility
    // ===================================================================

    private void refresh() {
        editor.updateInfo();
        editor.repaintCanvas();
    }

    private double snapValue(double v, boolean snap) {
        return snap ? ctrl().snapValueMm(v) : v;
    }

    private double[] point(Map<String, Object> args, String xKey, String yKey, boolean snap) {
        double x = Json.dbl(args, xKey, 0), y = Json.dbl(args, yKey, 0);
        return new double[]{snapValue(x, snap), snapValue(y, snap)};
    }

    private static List<Point2D.Double> readPoints(Object value) {
        List<Point2D.Double> out = new ArrayList<>();
        List<Object> list = Json.asArr(value);
        if (list == null) return out;
        for (Object item : list) {
            Map<String, Object> p = Json.asObj(item);
            if (p == null) continue;
            out.add(new Point2D.Double(Json.dbl(p, "x", 0), Json.dbl(p, "y", 0)));
        }
        return out;
    }

    private static boolean nameMatches(String lowerNeedle, String userName, String appName) {
        if (lowerNeedle == null || lowerNeedle.isEmpty()) return true;
        String u = userName == null ? "" : userName.toLowerCase(Locale.ROOT);
        String a = appName  == null ? "" : appName.toLowerCase(Locale.ROOT);
        return u.contains(lowerNeedle) || a.contains(lowerNeedle);
    }

    private Pad requirePad(int id) throws McpHttpServer.McpException {
        Pad p = ctrl().findPadById(id);
        if (p == null) throw new McpHttpServer.McpException("Pad does not exist: id " + id);
        return p;
    }

    private Track requireTrack(int id) throws McpHttpServer.McpException {
        Track t = ctrl().findTrackById(id);
        if (t == null) throw new McpHttpServer.McpException("Track does not exist: id " + id);
        return t;
    }

    private Hole requireHole(int id) throws McpHttpServer.McpException {
        Hole h = ctrl().findHoleById(id);
        if (h == null) throw new McpHttpServer.McpException("Hole does not exist: id " + id);
        return h;
    }

    private static File requireExistingFile(String path) throws McpHttpServer.McpException {
        if (path == null || path.isBlank()) throw new McpHttpServer.McpException("Missing path");
        File file = new File(path);
        if (!file.isFile()) throw new McpHttpServer.McpException("File not found: " + file.getAbsolutePath());
        return file;
    }

    private static File requireWritableFile(String path) throws McpHttpServer.McpException {
        if (path == null || path.isBlank()) throw new McpHttpServer.McpException("Missing path");
        File file = new File(path);
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.isDirectory())
            throw new McpHttpServer.McpException("Folder does not exist: " + parent.getAbsolutePath());
        return file;
    }

    private boolean[] saveSelection() {
        EditorState s = state();
        boolean[] flags = new boolean[s.pads.size() + s.tracks.size() + s.holes.size() + s.texts.size()];
        int i = 0;
        for (Pad p : s.pads)     flags[i++] = p.selected;
        for (Track t : s.tracks) flags[i++] = t.selected;
        for (Hole h : s.holes)   flags[i++] = h.selected;
        for (PcbText t : s.texts) flags[i++] = t.selected;
        return flags;
    }

    private void restoreSelection(boolean[] flags) {
        EditorState s = state();
        if (flags.length != s.pads.size() + s.tracks.size() + s.holes.size() + s.texts.size()) return;
        int i = 0;
        for (Pad p : s.pads)     p.selected = flags[i++];
        for (Track t : s.tracks) t.selected = flags[i++];
        for (Hole h : s.holes)   h.selected = flags[i++];
        for (PcbText t : s.texts) t.selected = flags[i++];
    }
}
