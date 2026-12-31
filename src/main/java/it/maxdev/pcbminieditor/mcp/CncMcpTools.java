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
import it.maxdev.pcbminieditor.cnc.CncJob;
import it.maxdev.pcbminieditor.cnc.CncPreviewPanel;
import it.maxdev.pcbminieditor.cnc.CncProgram;
import it.maxdev.pcbminieditor.cnc.CncSettings;
import it.maxdev.pcbminieditor.cnc.CncWindow;
import it.maxdev.pcbminieditor.cnc.CncMachine;
import it.maxdev.pcbminieditor.cnc.OperationSettings;
import it.maxdev.pcbminieditor.cnc.OperationType;
import it.maxdev.pcbminieditor.cnc.OriginMode;
import it.maxdev.pcbminieditor.cnc.PcbSnapshot;
import it.maxdev.pcbminieditor.cnc.SerialPorts;
import it.maxdev.pcbminieditor.cnc.ToolType;
import it.maxdev.pcbminieditor.cnc.ToolpathGenerator;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Tool MCP del modulo CNC: impostazioni, percorsi, anteprima, export e comandi alla macchina.
 * <p>
 * I movimenti funzionano solo se l'utente li ha abilitati nel pannello CNC. Jog, azzeramento e spostamenti sono
 * diretti ma limitati; avvio, sonda e homing aprono una conferma a schermo. Pausa e arresto sono sempre permessi.
 */
final class CncMcpTools {

    private CncMcpTools() {}

    static void register(McpToolRegistry r, MiniPcbEditor editor) {
        r.add(new McpTool("cnc_get_settings", "CNC settings",
                "Reads the CNC settings: zero point, Z heights, maximum spindle speed and engraving (engrave) parameters, "
                        + "drilling (drill) and cutting (cut) parameters, with the effective bit diameter.",
                McpTool.noArgs(), true, args -> settingsJson(editor.getCncWindow().getSettings())));

        r.add(new McpTool("cnc_set_settings", "Edit CNC settings",
                "Updates the CNC settings; only the given fields are applied. The bit and job fields "
                        + "require 'operation'. Rejected while a job is running.",
                McpTool.schema(null,
                        "operation", McpTool.enumOf("Job to modify", "ENGRAVE", "DRILL", "CUT"),
                        "enabled", McpTool.flag("Job enabled"),
                        "toolType", McpTool.enumOf("Bit type", "V_BIT", "CYLINDRICAL"),
                        "diameter", McpTool.num("Diameter in mm (for V_BIT it is the shank)"),
                        "tip", McpTool.num("V-bit: tip width in mm"),
                        "angle", McpTool.num("V-bit: total angle in degrees"),
                        "spindlePct", McpTool.num("Spindle speed as a percentage (1-100)"),
                        "depth", McpTool.num("Depth below Z zero in mm, positive"),
                        "step", McpTool.num("Maximum depth per pass in mm"),
                        "feed", McpTool.num("X/Y feed rate in mm/min"),
                        "plunge", McpTool.num("Plunge speed in mm/min"),
                        "origin", McpTool.enumOf("Zero point", "BOTTOM_LEFT", "BOTTOM_RIGHT", "TOP_LEFT", "TOP_RIGHT", "CENTER"),
                        "safeZ", McpTool.num("Safe height in mm"),
                        "passes", McpTool.integer("Isolation passes"),
                        "overlapPct", McpTool.num("Pass overlap as a percentage"),
                        "singleDrill", McpTool.flag("One bit for all holes"),
                        "tabs", McpTool.integer("Number of outline tabs (even)")),
                false, args -> {
                    CncWindow w = editor.getCncWindow();
                    if (w.getController().jobActive() || w.remotePending() != null)
                        throw new McpHttpServer.McpException(
                                "Job running or awaiting confirmation: settings cannot be changed");
                    CncSettings next = w.getSettings().copy();
                    apply(next, args);
                    List<String> errors = next.validate();
                    if (!errors.isEmpty()) throw new McpHttpServer.McpException(String.join("; ", errors));
                    apply(w.getSettings(), args);
                    w.settingsChangedExternally();
                    return settingsJson(w.getSettings());
                }));

        r.add(new McpTool("cnc_generate", "Generate CNC toolpaths",
                "Computes the toolpaths from the current drawing and returns the jobs (engraving, drilling, cutting) with their phases, one per bit, estimated times, errors and warnings "
                        + "(for example points too narrow for the bit).",
                McpTool.noArgs(), true, args -> jobJson(generate(editor))));

        r.add(new McpTool("cnc_preview", "CNC preview",
                "PNG image of the board as it will look after machining, with the real bit width.",
                McpTool.schema(null,
                        "job", McpTool.integer("Index of the job returned by cnc_generate (default: all)"),
                        "showRapids", McpTool.flag("Show rapid moves (default false)"),
                        "width", McpTool.integer("Width in pixels, 200-3000 (default 1200)")),
                true, args -> {
                    int width = Math.max(200, Math.min(3000, Json.integer(args, "width", 1200)));
                    CncPreviewPanel p = new CncPreviewPanel();
                    p.setSize(width, width * 3 / 4);
                    CncJob job = generate(editor);
                    int index = Json.integer(args, "job", -1);
                    List<CncJob.Plan> plans = job.plans();
                    if (index >= plans.size()) throw new McpHttpServer.McpException("Job does not exist: " + index);
                    p.setJob(job);
                    if (index >= 0) p.setSelected(plans.get(index).first(), plans.get(index).first() + plans.get(index).programs().size());
                    p.setShowRapids(Json.bool(args, "showRapids", false));
                    BufferedImage img = new BufferedImage(p.getWidth(), p.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = img.createGraphics();
                    p.paint(g);
                    g.dispose();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    ImageIO.write(img, "png", out);
                    return new McpTool.Image(Base64.getEncoder().encodeToString(out.toByteArray()), "image/png");
                }));

        r.add(new McpTool("cnc_export_gcode", "Export G-code",
                "Writes a .nc file for each program (one per bit).",
                McpTool.schema(List.of("path"), "path", McpTool.text("Absolute base path, e.g. C:/jobs/board.nc")),
                false, args -> {
                    String path = Json.str(args, "path", null);
                    if (path == null || path.isBlank()) throw new McpHttpServer.McpException("Specify 'path'");
                    CncJob job = generate(editor);
                    if (!job.errors.isEmpty()) throw new McpHttpServer.McpException(String.join("; ", job.errors));
                    List<Object> files = new ArrayList<>();
                    for (File f : CncWindow.export(new File(path), job.programs)) files.add(f.getAbsolutePath());
                    return Json.obj("files", files, "warnings", new ArrayList<Object>(job.warnings));
                }));

        r.add(new McpTool("cnc_status", "CNC status",
                "Connection state, position, job progress and on-screen confirmations. "
                        + "ready=true: stopped and ready for the next command.",
                McpTool.noArgs(), true, args -> {
                    CncWindow w = editor.getCncWindow();
                    CncMachine g = w.getController();
                    Map<String, Object> out = Json.obj("link", g.link().name(), "version", g.version(),
                            "ready", g.isSettled(), "aiControlEnabled", w.remoteEnabled());
                    if (w.remotePending() != null)     out.put("awaitingConfirmation", w.remotePending());
                    if (!w.remoteOutcome().isEmpty())  out.put("lastConfirmation", w.remoteOutcome());
                    CncMachine.Status s = g.status();
                    if (s != null) {
                        out.put("state", s.state());
                        out.put("work", Json.arr(s.work()[0], s.work()[1], s.work()[2]));
                        out.put("machine", Json.arr(s.machine()[0], s.machine()[1], s.machine()[2]));
                        out.put("feed", s.feed());
                        out.put("rpm", s.rpm());
                    }
                    CncMachine.Job j = g.job();
                    if (j.state() != CncMachine.JobState.NONE)
                        out.put("job", Json.obj("name", j.name(), "state", j.state().name(), "percent", j.percent(),
                                "phase", j.phase() + 1, "phases", j.phases(), "phaseName", j.phaseName(), "tool", j.tool(),
                                "detail", j.detail()));
                    out.put("connection", w.getSettings().network ? "NETWORK" : "USB");
                    if (!w.lastReply().isEmpty()) out.put("lastReply", w.lastReply());
                    return out;
                }));

        registerMachine(r, editor);
    }

    // ===== Comandi alla macchina =====

    private static void registerMachine(McpToolRegistry r, MiniPcbEditor editor) {
        r.add(new McpTool("cnc_list_ports", "Serial ports",
                "Lists the serial ports; SIMULATOR is a virtual machine for trying things out risk-free.",
                McpTool.noArgs(), true, args -> {
                    List<Object> ports = new ArrayList<>();
                    for (SerialPorts.Info i : SerialPorts.list())
                        ports.add(Json.obj("port", i.name(), "description", i.description()));
                    return Json.obj("ports", ports);
                }));

        r.add(new McpTool("cnc_connect", "Connect the CNC",
                "Connects the machine as chosen by the user in the Connection tab: USB cable or network (CNCBridge). "
                        + "Takes a few seconds: check with cnc_status.",
                McpTool.schema(null,
                        "port", McpTool.text("USB cable only: port, e.g. COM5 (default: the last one used)"),
                        "baud", McpTool.integer("Speed (default: the last one used, usually 115200)")),
                false, args -> {
                    CncWindow w = editor.getCncWindow();
                    w.remoteConnect(Json.str(args, "port", null), Json.integer(args, "baud", 0));
                    return Json.obj("connecting", Boolean.TRUE);
                }));

        r.add(new McpTool("cnc_disconnect", "Disconnect the CNC",
                "Closes the connection. Rejected while a job is running.", McpTool.noArgs(), false, args -> {
                    editor.getCncWindow().remoteDisconnect();
                    return null;
                }));

        r.add(new McpTool("cnc_jog", "Move the CNC",
                "MOVES THE REAL MACHINE by an increment in mm (positive Y and Z: toward the back and upward). "
                        + "At most 100 mm in X/Y and 10 mm in Z per call. The AI cannot see clamps and obstacles: "
                        + "raise Z before moving in X/Y and proceed in small steps near the workpiece. "
                        + "The command returns immediately: wait for ready=true in cnc_status.",
                McpTool.schema(null,
                        "dx", McpTool.num("X increment in mm"),
                        "dy", McpTool.num("Y increment in mm"),
                        "dz", McpTool.num("Z increment in mm, positive upward"),
                        "feed", McpTool.num("Speed in mm/min, limited to the panel value")),
                false, args -> {
                    editor.getCncWindow().remoteJog(Json.dbl(args, "dx", 0), Json.dbl(args, "dy", 0),
                            Json.dbl(args, "dz", 0), Json.dbl(args, "feed", 0));
                    return Json.obj("moving", Boolean.TRUE);
                }));

        r.add(new McpTool("cnc_zero", "Set the work zero",
                "Zeroes the work coordinates of the given axes at the current bit position. Z zero is valid only for the bit "
                        + "of one job: redo it after every bit change.",
                McpTool.schema(List.of("axes"), "axes", McpTool.enumOf("Axes", "X", "Y", "Z", "XY", "XYZ"),
                        "job", McpTool.integer("Index of the job returned by cnc_generate whose first bit is mounted"
                                + ": Z zero is valid only for that bit (default: the job chosen in the panel)")),
                false, args -> {
                    editor.getCncWindow().remoteZero(Json.str(args, "axes", ""), Json.integer(args, "job", -1));
                    return null;
                }));

        r.add(new McpTool("cnc_move", "Preset moves",
                "MOVES THE REAL MACHINE. RAISE_Z raises the bit to the safe height; GOTO_ZERO raises Z and goes to X0 Y0.",
                McpTool.schema(List.of("target"), "target", McpTool.enumOf("Target", "RAISE_Z", "GOTO_ZERO")),
                false, args -> {
                    switch (Json.str(args, "target", "")) {
                        case "RAISE_Z"   -> editor.getCncWindow().remoteRaiseZ();
                        case "GOTO_ZERO" -> editor.getCncWindow().remoteGoToZero();
                        default -> throw new McpHttpServer.McpException("Invalid value: target");
                    }
                    return Json.obj("moving", Boolean.TRUE);
                }));

        r.add(new McpTool("cnc_start", "Start a job",
                "Asks the user to confirm on screen that the job is sent. Returns immediately, without having started anything: "
                        + "the outcome is in cnc_status (awaitingConfirmation, lastConfirmation, job). With state=WAITING the job "
                        + "waits for a person to mount the bit and give the go-ahead: the AI cannot do this in their place.",
                McpTool.schema(List.of("job"), "job", McpTool.integer("Index of the job returned by cnc_generate")),
                false, args -> {
                    CncJob.Plan p = editor.getCncWindow().remoteStart(Json.integer(args, "job", -1));
                    return Json.obj("awaitingConfirmation", p.name(), "tools", p.tools());
                }));

        r.add(new McpTool("cnc_probe", "Find Z zero with the probe",
                "Asks for confirmation on screen, then lowers the bit onto the plate and sets Z zero.",
                McpTool.schema(null, "job", McpTool.integer("Index of the job returned by cnc_generate whose first bit is mounted"
                        + ": Z zero is valid only for that bit (default: the job chosen in the panel)")),
                false, args -> {
                    editor.getCncWindow().remoteProbe(Json.integer(args, "job", -1));
                    return Json.obj("awaitingConfirmation", "probe");
                }));

        r.add(new McpTool("cnc_home", "Homing",
                "Asks for confirmation on screen, then runs homing (only if enabled on the machine).",
                McpTool.noArgs(), false, args -> {
                    editor.getCncWindow().remoteHome();
                    return Json.obj("awaitingConfirmation", "home");
                }));

        r.add(new McpTool("cnc_control", "Pause, resume and stop",
                "PAUSE suspends, RESUME resumes, STOP decelerates and cancels keeping the zero, RESET halts instantly "
                        + "(if the machine is moving, its position is lost). Pause and stops always work.",
                McpTool.schema(List.of("action"), "action", McpTool.enumOf("Action", "PAUSE", "RESUME", "STOP", "RESET")),
                false, args -> {
                    CncWindow w = editor.getCncWindow();
                    switch (Json.str(args, "action", "")) {
                        case "PAUSE"  -> w.getController().pause();
                        case "RESUME" -> w.remoteResume();
                        case "STOP"   -> w.getController().stop("Stop requested by the AI.");
                        case "RESET"  -> w.getController().emergencyReset();
                        default -> throw new McpHttpServer.McpException("Invalid value: action");
                    }
                    return null;
                }));
    }

    private static CncJob generate(MiniPcbEditor editor) {
        return ToolpathGenerator.generate(PcbSnapshot.of(editor.getEditorState()), editor.getCncWindow().getSettings());
    }

    private static void apply(CncSettings s, Map<String, Object> a) throws McpHttpServer.McpException {
        String name = Json.str(a, "operation", null);
        if (name != null) {
            OperationSettings o = s.op(parse(OperationType.class, name));
            o.enabled = Json.bool(a, "enabled", o.enabled);
            if (Json.has(a, "toolType")) o.toolType = parse(ToolType.class, Json.str(a, "toolType", ""));
            o.diameterMm  = Json.dbl(a, "diameter", o.diameterMm);
            o.tipMm       = Json.dbl(a, "tip", o.tipMm);
            o.angleDeg    = Json.dbl(a, "angle", o.angleDeg);
            o.spindlePct  = Json.dbl(a, "spindlePct", o.spindlePct);
            o.depthMm     = Json.dbl(a, "depth", o.depthMm);
            o.stepMm      = Json.dbl(a, "step", o.stepMm);
            o.feedMmMin   = Json.dbl(a, "feed", o.feedMmMin);
            o.plungeMmMin = Json.dbl(a, "plunge", o.plungeMmMin);
        } else {
            for (String k : List.of("enabled", "toolType", "diameter", "tip", "angle", "spindlePct", "depth", "step", "feed", "plunge"))
                if (Json.has(a, k)) throw new McpHttpServer.McpException("The field '" + k + "' requires 'operation'");
        }
        if (Json.has(a, "origin")) s.origin = parse(OriginMode.class, Json.str(a, "origin", ""));
        s.safeZMm     = Json.dbl(a, "safeZ", s.safeZMm);
        s.passes      = Json.integer(a, "passes", s.passes);
        s.overlapPct  = Json.dbl(a, "overlapPct", s.overlapPct);
        s.singleDrill = Json.bool(a, "singleDrill", s.singleDrill);
        s.tabs        = Json.integer(a, "tabs", s.tabs);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String v) throws McpHttpServer.McpException {
        try { return Enum.valueOf(type, v); }
        catch (IllegalArgumentException ex) { throw new McpHttpServer.McpException("Invalid value: " + v); }
    }

    private static Map<String, Object> settingsJson(CncSettings s) {
        Map<String, Object> out = Json.obj("origin", s.origin.name(), "safeZ", s.safeZMm, "endZ", s.endZMm,
                "maxRpm", s.maxRpm, "passes", s.passes, "overlapPct", s.overlapPct, "singleDrill", s.singleDrill,
                "tabs", s.tabs, "tabWidth", s.tabWidthMm, "tabHeight", s.tabHeightMm);
        for (OperationType t : OperationType.values()) {
            OperationSettings o = s.op(t);
            out.put(t.key, Json.obj("enabled", o.enabled, "toolType", o.toolType.name(), "diameter", o.diameterMm,
                    "tip", o.tipMm, "angle", o.angleDeg, "effectiveDiameter", o.effectiveDiameter(),
                    "spindlePct", o.spindlePct, "depth", o.depthMm, "step", o.stepMm,
                    "feed", o.feedMmMin, "plunge", o.plungeMmMin));
        }
        return out;
    }

    private static Map<String, Object> jobJson(CncJob job) {
        List<Object> jobs = new ArrayList<>(), conflicts = new ArrayList<>();
        for (CncJob.Plan plan : job.plans()) {
            List<Object> phases = new ArrayList<>();
            for (CncProgram p : plan.programs())
                phases.add(Json.obj("name", p.name, "tool", p.toolLabel, "lines", p.lines.size(),
                        "cutLengthMm", p.cutLengthMm, "estimatedSeconds", p.estimatedSec));
            jobs.add(Json.obj("index", jobs.size(), "name", plan.name(), "estimatedSeconds", plan.seconds(), "phases", phases));
        }
        for (CncJob.Conflict c : job.conflicts)
            conflicts.add(Json.obj("x", (c.x1() + c.x2()) / 2, "y", (c.y1() + c.y2()) / 2, "gapMm", c.gapMm()));
        return Json.obj("jobs", jobs, "conflicts", conflicts,
                "errors", new ArrayList<Object>(job.errors), "warnings", new ArrayList<Object>(job.warnings));
    }
}
