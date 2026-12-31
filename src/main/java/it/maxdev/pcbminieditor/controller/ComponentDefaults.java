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

import it.maxdev.pcbminieditor.model.PadShape;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * Valori con cui nascono i nuovi componenti, salvati in {@code ~/.minipcbeditor/defaults.properties}.
 * Valgono solo per gli oggetti creati dopo: disegni aperti e oggetti esistenti non cambiano.
 */
public final class ComponentDefaults {

    public static final double MIN_SIZE_MM = 0.1, MAX_SIZE_MM = 1000, MAX_OFFSET_MM = 100;

    /** Etichetta: visibilità e distanza dall'oggetto. */
    public static final class Label {
        public boolean show = true;
        public double  offsetXMm = 0.4, offsetYMm = 0.4;

        private void read(Properties p, String key) {
            show      = NumberUtils.parseBoolDef(p.getProperty(key + ".showLabel"), show);
            offsetXMm = number(p, key + ".labelOffsetX", offsetXMm, -MAX_OFFSET_MM, MAX_OFFSET_MM);
            offsetYMm = number(p, key + ".labelOffsetY", offsetYMm, -MAX_OFFSET_MM, MAX_OFFSET_MM);
        }
        private void write(Properties p, String key) {
            p.setProperty(key + ".showLabel", String.valueOf(show));
            p.setProperty(key + ".labelOffsetX", String.valueOf(offsetXMm));
            p.setProperty(key + ".labelOffsetY", String.valueOf(offsetYMm));
        }
    }

    // Piazzola tonda
    public double roundRadiusMm = 1.10, roundDrillMm = 0.80;
    public final Label roundLabel = new Label();
    // Piazzola rettangolare
    public double rectWidthMm = 3.20, rectHeightMm = 1.80, rectDrillMm = 0.80;
    public final Label rectLabel = new Label();
    // Traccia
    public double trackWidthMm = 0.80;
    public final Label trackLabel = new Label();
    // Foro
    public double holeRadiusMm = 1.50;
    // Testo da incidere
    public double  textHeightMm = 3.0;
    public boolean textMonospaced = false, textMillInside = false, textFlipWithBoard = false;
    // Area PCB
    public double boardWidthMm = 50, boardHeightMm = 50;

    public double padWidth(PadShape s)  { return s == PadShape.ROUND ? roundRadiusMm * 2 : rectWidthMm; }
    public double padHeight(PadShape s) { return s == PadShape.ROUND ? roundRadiusMm * 2 : rectHeightMm; }
    public double padDrill(PadShape s)  { return s == PadShape.ROUND ? roundDrillMm : rectDrillMm; }
    public Label  padLabel(PadShape s)  { return s == PadShape.ROUND ? roundLabel : rectLabel; }

    /** Il foro deve lasciare del rame attorno. */
    public static boolean drillFits(double drillMm, double widthMm, double heightMm) {
        return drillMm < Math.min(widthMm, heightMm);
    }

    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), ".minipcbeditor", "defaults.properties");
    }

    /** Un valore mancante o non valido torna a quello di fabbrica, senza perdere gli altri. */
    public static ComponentDefaults load(Path file) {
        ComponentDefaults d = new ComponentDefaults(), factory = new ComponentDefaults();
        if (!Files.isRegularFile(file)) return d;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { p.load(r); }
        catch (IOException | IllegalArgumentException ex) {
            System.err.println("Cannot read " + file + ": " + ex.getMessage());
            return d;
        }
        d.roundRadiusMm = size(p, "roundPad.radius", d.roundRadiusMm);
        d.roundDrillMm  = size(p, "roundPad.drill", d.roundDrillMm);
        if (!drillFits(d.roundDrillMm, d.roundRadiusMm * 2, d.roundRadiusMm * 2)) {
            d.roundRadiusMm = factory.roundRadiusMm; d.roundDrillMm = factory.roundDrillMm;
        }
        d.roundLabel.read(p, "roundPad");
        d.rectWidthMm  = size(p, "rectPad.width", d.rectWidthMm);
        d.rectHeightMm = size(p, "rectPad.height", d.rectHeightMm);
        d.rectDrillMm  = size(p, "rectPad.drill", d.rectDrillMm);
        if (!drillFits(d.rectDrillMm, d.rectWidthMm, d.rectHeightMm)) {
            d.rectWidthMm = factory.rectWidthMm; d.rectHeightMm = factory.rectHeightMm; d.rectDrillMm = factory.rectDrillMm;
        }
        d.rectLabel.read(p, "rectPad");
        d.trackWidthMm = size(p, "track.width", d.trackWidthMm);
        d.trackLabel.read(p, "track");
        d.holeRadiusMm  = size(p, "hole.radius", d.holeRadiusMm);
        d.textHeightMm   = number(p, "text.height", d.textHeightMm, TextOutlines.MIN_HEIGHT_MM, TextOutlines.MAX_HEIGHT_MM);
        d.textMonospaced = NumberUtils.parseBoolDef(p.getProperty("text.monospaced"), d.textMonospaced);
        d.textMillInside = NumberUtils.parseBoolDef(p.getProperty("text.millInside"), d.textMillInside);
        d.textFlipWithBoard = NumberUtils.parseBoolDef(p.getProperty("text.flipWithBoard"), d.textFlipWithBoard);
        d.boardWidthMm  = size(p, "board.width", d.boardWidthMm);
        d.boardHeightMm = size(p, "board.height", d.boardHeightMm);
        return d;
    }

    public void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("roundPad.radius", String.valueOf(roundRadiusMm));
        p.setProperty("roundPad.drill", String.valueOf(roundDrillMm));
        roundLabel.write(p, "roundPad");
        p.setProperty("rectPad.width", String.valueOf(rectWidthMm));
        p.setProperty("rectPad.height", String.valueOf(rectHeightMm));
        p.setProperty("rectPad.drill", String.valueOf(rectDrillMm));
        rectLabel.write(p, "rectPad");
        p.setProperty("track.width", String.valueOf(trackWidthMm));
        trackLabel.write(p, "track");
        p.setProperty("hole.radius", String.valueOf(holeRadiusMm));
        p.setProperty("text.height", String.valueOf(textHeightMm));
        p.setProperty("text.monospaced", String.valueOf(textMonospaced));
        p.setProperty("text.millInside", String.valueOf(textMillInside));
        p.setProperty("text.flipWithBoard", String.valueOf(textFlipWithBoard));
        p.setProperty("board.width", String.valueOf(boardWidthMm));
        p.setProperty("board.height", String.valueOf(boardHeightMm));
        // File temporaneo e poi sostituzione: un errore a metà non rovina i valori precedenti
        Path dir = file.toAbsolutePath().getParent(), tmp = dir.resolve(file.getFileName() + ".tmp");
        Files.createDirectories(dir);
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) { p.store(w, "MiniPcbEditor - component defaults (mm)"); }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static double size(Properties p, String key, double def) { return number(p, key, def, MIN_SIZE_MM, MAX_SIZE_MM); }

    private static double number(Properties p, String key, double def, double min, double max) {
        double v = NumberUtils.parseInvariantFloatDef(p.getProperty(key), def);
        return v >= min && v <= max ? v : def;      // esclude anche NaN
    }
}
