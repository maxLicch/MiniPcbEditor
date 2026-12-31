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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Controller GRBL 1.1f simulato: consente di provare jog, zero e lavorazioni senza macchina.
 * Riproduce buffer seriale da 128 byte, coda di 15 movimenti, stati e comandi realtime usati dall'applicazione;
 * non simula accelerazioni, finecorsa né sonda.
 */
public final class GrblSimulator implements SerialLink {

    private static final int RX = 128, PLANNER = 15;
    private static final Pattern WORD = Pattern.compile("([A-Z])(-?[0-9.]+)");

    private record Block(double[] target, double feed, double dwellSec, double spindle, boolean jog) {}

    private final double speed;
    private final LinkedBlockingQueue<Integer> out = new LinkedBlockingQueue<>();
    private final Deque<String> lines = new ArrayDeque<>();
    private final StringBuilder partial = new StringBuilder();
    private final Deque<Block> plan = new ArrayDeque<>();
    private int rxBytes;
    private boolean overflow;

    private final double[] pos = {0, 0, 0}, wco = {0, 0, 0};
    private double[] planned = {0, 0, 0};
    private double feed = 100, spindle = 0, nextSpindle = 0, laser = 0, dwellLeft = -1;
    private boolean absolute = true, rapid = true, hold;
    private String waiting;              // riga che attende lo svuotamento dei movimenti
    private int feedOvr = 100, spindleOvr = 100, reports;
    private volatile boolean open;

    /** @param speed moltiplicatore del tempo simulato (1 = tempo reale) */
    public GrblSimulator(double speed) { this.speed = speed; }

    @Override public void open() {
        open = true;
        Thread t = new Thread(this::loop, "grbl-simulator");
        t.setDaemon(true);
        t.start();
        welcome();
    }

    @Override public void close() { open = false; }

    @Override public int read(byte[] buffer) throws IOException {
        if (!open) throw new IOException("closed");
        try {
            Integer b = out.poll(100, TimeUnit.MILLISECONDS);
            int n = 0;
            while (b != null) {
                buffer[n++] = b.byteValue();
                if (n == buffer.length) break;
                b = out.poll();
            }
            return n;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException(ex);
        }
    }

    @Override public synchronized void write(byte[] data) {
        for (byte raw : data) {
            int b = raw & 0xFF;
            switch (b) {
                case '?'  -> report();
                case '!'  -> { if (!plan.isEmpty()) hold = true; }
                case '~'  -> hold = false;
                case 0x18 -> reset();
                case 0x85 -> { if (!plan.isEmpty() && plan.peek().jog()) flushMotion(); }
                case 0x90 -> feedOvr = 100;
                case 0x91 -> feedOvr = Math.min(200, feedOvr + 10);
                case 0x92 -> feedOvr = Math.max(10, feedOvr - 10);
                case 0x99 -> spindleOvr = 100;
                case 0x9A -> spindleOvr = Math.min(200, spindleOvr + 10);
                case 0x9B -> spindleOvr = Math.max(10, spindleOvr - 10);
                default -> {
                    if (b >= 0x80) break;
                    if (++rxBytes > RX) overflow = true;
                    if (b == '\n') { lines.add(partial.toString()); partial.setLength(0); }
                    else if (b == '\r') rxBytes--;
                    else partial.append((char) b);
                }
            }
        }
    }

    /** true se il mittente ha superato il buffer seriale: su una macchina vera avrebbe perso caratteri. */
    public synchronized boolean overflowed() { return overflow; }
    public synchronized double[] position()  { return pos.clone(); }
    public synchronized double spindle()     { return spindle; }

    private void loop() {
        long last = System.nanoTime();
        while (open) {
            try { Thread.sleep(5); } catch (InterruptedException ex) { return; }
            long now = System.nanoTime();
            synchronized (this) {
                advance((now - last) / 1e9 * speed);
                parseAvailable();
            }
            last = now;
        }
    }

    private void advance(double dt) {
        if (hold) return;
        while (dt > 0 && !plan.isEmpty()) {
            Block b = plan.peek();
            if (b.dwellSec() > 0) {
                if (dwellLeft < 0) dwellLeft = b.dwellSec();
                double used = Math.min(dt, dwellLeft);
                dwellLeft -= used; dt -= used;
                if (dwellLeft <= 0) { dwellLeft = -1; plan.poll(); }
                continue;
            }
            double dx = b.target()[0] - pos[0], dy = b.target()[1] - pos[1], dz = b.target()[2] - pos[2];
            double left = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double v = b.feed() / 60.0 * (b.jog() ? 1 : feedOvr / 100.0), step = v * dt;
            if (step >= left) {
                System.arraycopy(b.target(), 0, pos, 0, 3);
                dt -= left / v;
                plan.poll();
            } else {
                double k = step / left;
                pos[0] += dx * k; pos[1] += dy * k; pos[2] += dz * k;
                dt = 0;
            }
        }
    }

    private void parseAvailable() {
        while (true) {
            if (waiting != null) {
                if (!plan.isEmpty()) return;
                waiting = null;
                spindle = nextSpindle;          // M3/M5 agiscono a movimenti conclusi, come in GRBL
                send("ok");
            }
            if (lines.isEmpty() || plan.size() >= PLANNER) return;
            String l = lines.poll();
            rxBytes -= l.length() + 1;
            execute(l.trim().toUpperCase(Locale.ROOT).replace(" ", ""));
        }
    }

    private void execute(String l) {
        if (l.isEmpty()) { send("ok"); return; }
        if (l.startsWith("$J=")) { jog(l.substring(3)); return; }
        if (l.equals("$$")) {
            send("$10=1"); send("$13=0"); send("$20=0"); send("$22=0"); send("$30=10000"); send("$31=0");
            send("$32=" + (int) laser);
            send("$110=2000.000"); send("$111=2000.000"); send("$112=800.000");
            send("$130=400.000"); send("$131=400.000"); send("$132=75.000"); send("ok");
            return;
        }
        if (l.startsWith("$32=")) { laser = Double.parseDouble(l.substring(4)); send("ok"); return; }
        if (l.equals("$I")) { send("[VER:1.1f.SIM:]"); send("[OPT:V,15,128]"); send("ok"); return; }
        if (l.equals("$X") || l.equals("$H")) { send("ok"); return; }
        if (l.startsWith("$")) { send("error:3"); return; }

        double[] t = planned.clone();
        boolean axis = false, setZero = false, dwell = false, sync = false, inc = !absolute;
        double p = 0, s = spindle;
        double[] val = {Double.NaN, Double.NaN, Double.NaN};
        Matcher m = WORD.matcher(l);
        while (m.find()) {
            double v = Double.parseDouble(m.group(2));
            switch (m.group(1).charAt(0)) {
                case 'G' -> {
                    if (v == 0) rapid = true; else if (v == 1) rapid = false;
                    else if (v == 90) { absolute = true; inc = false; } else if (v == 91) { absolute = false; inc = true; }
                    else if (v == 10) setZero = true; else if (v == 4) dwell = true;
                    else if (v == 38.2) { send("ALARM:5"); send("ok"); return; }
                    else if (v != 21 && v != 17 && v != 94 && v != 54) { send("error:20"); return; }
                }
                case 'M' -> {
                    if (v == 5) { s = 0; sync = true; } else if (v == 2 || v == 30) { s = 0; sync = true; }
                    else if (v == 3) sync = true; else { send("error:20"); return; }
                }
                case 'X' -> { val[0] = v; axis = true; }
                case 'Y' -> { val[1] = v; axis = true; }
                case 'Z' -> { val[2] = v; axis = true; }
                case 'F' -> feed = v;
                case 'S' -> s = v;
                case 'P' -> p = v;
                case 'L' -> { }
                default  -> { send("error:20"); return; }
            }
        }
        if (setZero) {
            for (int i = 0; i < 3; i++) if (!Double.isNaN(val[i])) wco[i] = pos[i] - val[i];
            reports = 0;
            send("ok");
            return;
        }
        nextSpindle = s;
        if (dwell) { plan.add(new Block(null, 0, p, s, false)); waiting = l; return; }
        if (!sync) spindle = s;
        if (axis) {
            for (int i = 0; i < 3; i++)
                if (!Double.isNaN(val[i])) t[i] = inc ? planned[i] + val[i] : val[i] + wco[i];
            planned = t;
            plan.add(new Block(t, rapid ? 2000 : feed, 0, s, false));
        }
        if (sync) waiting = l; else send("ok");
    }

    private void jog(String l) {
        if (!plan.isEmpty() && !plan.peek().jog()) { send("error:8"); return; }
        double[] t = planned.clone();
        double f = 0;
        Matcher m = WORD.matcher(l);
        while (m.find()) {
            double v = Double.parseDouble(m.group(2));
            switch (m.group(1).charAt(0)) {
                case 'X' -> t[0] += v; case 'Y' -> t[1] += v; case 'Z' -> t[2] += v;
                case 'F' -> f = v;
                default -> { }
            }
        }
        if (f <= 0) { send("error:22"); return; }
        planned = t;
        plan.add(new Block(t, f, 0, 0, true));
        send("ok");
    }

    private void flushMotion() { plan.clear(); dwellLeft = -1; planned = pos.clone(); }

    private void reset() {
        boolean moving = !plan.isEmpty() && !hold;
        flushMotion();
        lines.clear(); partial.setLength(0); rxBytes = 0; waiting = null;
        hold = false; spindle = nextSpindle = 0; absolute = true; rapid = true; feedOvr = spindleOvr = 100;
        if (moving) send("ALARM:3");
        welcome();
    }

    private void welcome() { send(""); send("Grbl 1.1f ['$' for help]"); }

    private void report() {
        String st = hold ? "Hold:0" : plan.isEmpty() ? "Idle" : plan.peek().jog() ? "Jog" : "Run";
        StringBuilder sb = new StringBuilder("<").append(st).append(String.format(Locale.US,
                "|MPos:%.3f,%.3f,%.3f|FS:%.0f,%.0f", pos[0], pos[1], pos[2],
                plan.isEmpty() || hold ? 0 : plan.peek().feed(), spindle * spindleOvr / 100.0));
        if (reports % 10 == 0) sb.append(String.format(Locale.US, "|WCO:%.3f,%.3f,%.3f", wco[0], wco[1], wco[2]));
        else if (reports % 10 == 1) sb.append("|Ov:").append(feedOvr).append(",100,").append(spindleOvr);
        reports++;
        send(sb.append('>').toString());
    }

    private void send(String s) {
        for (byte b : (s + "\r\n").getBytes(StandardCharsets.US_ASCII)) out.add((int) b);
    }
}
