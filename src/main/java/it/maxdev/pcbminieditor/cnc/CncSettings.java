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
package it.maxdev.pcbminieditor.cnc;

import it.maxdev.pcbminieditor.util.NumberUtils;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Impostazioni del modulo CNC. Dipendono dalla macchina e dalle punte, non dal disegno: sono quindi salvate
 * nel profilo utente ({@code ~/.minipcbeditor/cnc.properties}) e non nell'XML del progetto.
 */
public final class CncSettings {

    public final OperationSettings engrave = new OperationSettings();
    public final OperationSettings drill   = new OperationSettings();
    public final OperationSettings cut     = new OperationSettings();

    public OriginMode origin = OriginMode.BOTTOM_LEFT;
    /** Quota di trasferimento sopra lo zero Z. */
    public double safeZMm = 2.0;
    /** Quota di fine lavorazione, per poter cambiare punta. */
    public double endZMm = 15.0;
    /** Attesa dopo l'accensione del mandrino, in secondi. */
    public double spinUpSec = 3.0;
    /** Giri corrispondenti al 100% ($30 di GRBL): aggiornato alla connessione. */
    public double maxRpm = 10000;

    // Isolamento
    public int    passes = 2;
    public double overlapPct = 40;
    // Foratura
    /** true: tutti i fori con la punta impostata; false: un programma per ogni diametro del disegno. */
    public boolean singleDrill = false;
    // Contorno
    public int    tabs = 4;
    public double tabWidthMm = 2.0;
    public double tabHeightMm = 0.6;

    // Connessione, jog e sonda
    public String port = "";
    public int    baud = 115200;
    /** true: la CNC si raggiunge in rete tramite CNCBridge; false: cavo USB su questo computer. */
    public boolean network = false;
    public String host = "";
    public int    netPort = BridgeProtocol.DEFAULT_PORT;
    public String token = "";
    public double jogFeedXy = 800;
    public double jogFeedZ  = 200;
    public double probePlateMm = 0.0;
    public double probeMaxMm   = 10.0;

    public CncSettings() {
        engrave.toolType = ToolType.V_BIT; engrave.diameterMm = 3.175;
        engrave.depthMm = 0.10; engrave.stepMm = 0.10;
        drill.depthMm = 1.8; drill.stepMm = 0.9; drill.plungeMmMin = 60;
        cut.diameterMm = 1.0; cut.depthMm = 1.8; cut.stepMm = 0.4; cut.feedMmMin = 120; cut.plungeMmMin = 40;
    }

    public OperationSettings op(OperationType type) {
        return switch (type) { case ENGRAVE -> engrave; case DRILL -> drill; case CUT -> cut; };
    }

    public CncSettings copy() {
        CncSettings c = new CncSettings();
        c.apply(toProperties());
        return c;
    }

    /** Errori che impediscono la generazione; lista vuota se le impostazioni sono coerenti. */
    public List<String> validate() {
        List<String> e = new ArrayList<>();
        for (OperationType t : OperationType.values()) {
            OperationSettings o = op(t);
            if (!o.enabled) continue;
            String n = CncText.opName(t) + ": ";
            if (!(o.depthMm > 0))     e.add(n + CncText.get("err.depth"));
            if (!(o.stepMm > 0))      e.add(n + CncText.get("err.step"));
            if (!(o.feedMmMin > 0) || !(o.plungeMmMin > 0)) e.add(n + CncText.get("err.feed"));
            if (!(o.spindlePct > 0) || o.spindlePct > 100)  e.add(n + CncText.get("err.spindle"));
            if (!(o.diameterMm > 0))  e.add(n + CncText.get("err.diameter"));
            if (o.toolType == ToolType.V_BIT
                    && (!(o.angleDeg > 0) || o.angleDeg >= 180 || o.tipMm < 0 || o.tipMm > o.diameterMm))
                e.add(n + CncText.get("err.vbit"));
        }
        if (!(safeZMm > 0) || endZMm < safeZMm) e.add(CncText.get("err.safeZ"));
        if (!(maxRpm > 0))                      e.add(CncText.get("err.maxRpm"));
        if (passes < 1 || passes > 50 || overlapPct < 0 || overlapPct > 90) e.add(CncText.get("err.passes"));
        if (spinUpSec < 0)                      e.add(CncText.get("err.spinUp"));
        if (cut.enabled && tabs > 0 && (!(tabWidthMm > 0) || !(tabHeightMm > 0) || tabHeightMm >= cut.depthMm))
            e.add(CncText.get("err.tabs"));
        return e;
    }

    // ===== Persistenza =====

    public static File defaultFile() {
        return new File(System.getProperty("user.home"), ".minipcbeditor" + File.separator + "cnc.properties");
    }

    public static CncSettings load(File file) {
        CncSettings s = new CncSettings();
        if (file.isFile()) {
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                p.load(r);
                s.apply(p);
            } catch (IOException | IllegalArgumentException ignored) {
                // File illeggibile o corrotto: si riparte dai valori predefiniti
            }
        }
        return s;
    }

    public void save(File file) throws IOException {
        Files.createDirectories(file.getAbsoluteFile().getParentFile().toPath());
        try (Writer w = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
            toProperties().store(w, "MiniPcbEditor CNC");
        }
    }

    private Properties toProperties() {
        Properties p = new Properties();
        for (OperationType t : OperationType.values()) {
            OperationSettings o = op(t);
            String k = t.key + ".";
            p.setProperty(k + "enabled", String.valueOf(o.enabled));
            p.setProperty(k + "toolType", o.toolType.name());
            put(p, k + "diameter", o.diameterMm); put(p, k + "tip", o.tipMm); put(p, k + "angle", o.angleDeg);
            put(p, k + "spindlePct", o.spindlePct); put(p, k + "depth", o.depthMm); put(p, k + "step", o.stepMm);
            put(p, k + "feed", o.feedMmMin); put(p, k + "plunge", o.plungeMmMin);
        }
        p.setProperty("origin", origin.name());
        put(p, "safeZ", safeZMm); put(p, "endZ", endZMm); put(p, "spinUp", spinUpSec); put(p, "maxRpm", maxRpm);
        put(p, "passes", passes); put(p, "overlapPct", overlapPct);
        p.setProperty("singleDrill", String.valueOf(singleDrill));
        put(p, "tabs", tabs); put(p, "tabWidth", tabWidthMm); put(p, "tabHeight", tabHeightMm);
        p.setProperty("port", port == null ? "" : port);
        p.setProperty("network", String.valueOf(network)); p.setProperty("host", host);
        put(p, "netPort", netPort); p.setProperty("token", token);
        put(p, "baud", baud); put(p, "jogFeedXy", jogFeedXy); put(p, "jogFeedZ", jogFeedZ);
        put(p, "probePlate", probePlateMm); put(p, "probeMax", probeMaxMm);
        return p;
    }

    private void apply(Properties p) {
        for (OperationType t : OperationType.values()) {
            OperationSettings o = op(t);
            String k = t.key + ".";
            o.enabled     = bool(p, k + "enabled", o.enabled);
            o.toolType    = ToolType.valueOf(p.getProperty(k + "toolType", o.toolType.name()));
            o.diameterMm  = num(p, k + "diameter", o.diameterMm);
            o.tipMm       = num(p, k + "tip", o.tipMm);
            o.angleDeg    = num(p, k + "angle", o.angleDeg);
            o.spindlePct  = num(p, k + "spindlePct", o.spindlePct);
            o.depthMm     = num(p, k + "depth", o.depthMm);
            o.stepMm      = num(p, k + "step", o.stepMm);
            o.feedMmMin   = num(p, k + "feed", o.feedMmMin);
            o.plungeMmMin = num(p, k + "plunge", o.plungeMmMin);
        }
        origin = OriginMode.valueOf(p.getProperty("origin", origin.name()));
        safeZMm = num(p, "safeZ", safeZMm); endZMm = num(p, "endZ", endZMm);
        spinUpSec = num(p, "spinUp", spinUpSec); maxRpm = num(p, "maxRpm", maxRpm);
        passes = (int) num(p, "passes", passes); overlapPct = num(p, "overlapPct", overlapPct);
        singleDrill = bool(p, "singleDrill", singleDrill);
        tabs = (int) num(p, "tabs", tabs); tabWidthMm = num(p, "tabWidth", tabWidthMm);
        tabHeightMm = num(p, "tabHeight", tabHeightMm);
        port = SerialPorts.canonical(p.getProperty("port", port)); baud = (int) num(p, "baud", baud);
        network = bool(p, "network", network); host = p.getProperty("host", host);
        netPort = (int) num(p, "netPort", netPort); token = p.getProperty("token", token);
        jogFeedXy = num(p, "jogFeedXy", jogFeedXy); jogFeedZ = num(p, "jogFeedZ", jogFeedZ);
        probePlateMm = num(p, "probePlate", probePlateMm); probeMaxMm = num(p, "probeMax", probeMaxMm);
    }

    private static void put(Properties p, String k, double v) { p.setProperty(k, String.valueOf(v)); }
    private static double num(Properties p, String k, double def) {
        return NumberUtils.parseInvariantFloatDef(p.getProperty(k), def);
    }
    private static boolean bool(Properties p, String k, boolean def) {
        return NumberUtils.parseBoolDef(p.getProperty(k), def);
    }
}
