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
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Client del protocollo GRBL 1.1.
 * <p>
 * Invio a conteggio di caratteri: si tengono nel buffer di ricezione del controller al massimo {@value #RX_LIMIT} byte,
 * così i segmenti corti degli archi non fanno rallentare la macchina. I comandi che toccano la EEPROM (G10, G54, $...)
 * viaggiano invece da soli, perché durante quegli accessi alcuni controller perdono caratteri.
 * I comandi realtime (?, !, ~, 0x18, 0x85, override) saltano la coda.
 * <p>
 * Tutto lo stato è protetto dal monitor dell'oggetto. I listener sono chiamati da thread interni: non devono bloccare.
 */
public final class GrblController implements CncMachine {

    private static final int RX_LIMIT = 127;
    private static final int POLL_MS = 200;
    private static final long SILENCE_MS = 4000;
    private static final Pattern EXCLUSIVE = Pattern.compile("^\\$(?!J).*|.*\\bG(10|28|30|5[4-9]).*|.*\\bG38.*");

    private static final class Cmd {
        final String text; final boolean job; final boolean jog; final boolean exclusive; final boolean silent;
        final int number;
        String zeroFor = "";                    // per i comandi che azzerano Z: lavorazione e punta montata, "" se ignota
        Cmd(String text, boolean job, boolean silent) { this(text, job, silent, 0); }
        Cmd(String text, boolean job, boolean silent, int number) {
            this.text = text; this.job = job; this.silent = silent; this.number = number;
            this.jog = text.startsWith("$J=");
            this.exclusive = EXCLUSIVE.matcher(text).matches();
        }
        int bytes() { return text.length() + 1; }
    }

    private static final java.util.regex.Pattern ZERO_Z = java.util.regex.Pattern.compile("(?i)G10L20P[01].*Z.*");

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Map<Integer, Double> settings = new TreeMap<>();
    private final Deque<Cmd> queue = new ArrayDeque<>();
    private final Deque<Cmd> inFlight = new ArrayDeque<>();
    private int inFlightBytes;

    private SerialLink serial;
    private boolean opening;
    private Link link = Link.DISCONNECTED;
    private ScheduledExecutorService timer;
    private int session;                    // invalida i thread di una connessione precedente
    private Status status;
    private double[] wco = {0, 0, 0};
    private int feedOvr = 100, spindleOvr = 100;
    private long connectAt, lastRx;
    private boolean handshakeRetried;
    private String version = "";

    private JobSpec spec;
    private JobState jobState = JobState.NONE;
    private int phase, phaseDone, doneBefore, idleSeen;     // doneBefore: righe delle fasi già concluse
    // Lo zero Z vale per la punta con cui è stato fatto: con un'altra, più sporgente, la "Z sicura" è dentro il pezzo
    private String  zeroTool = "";          // lavorazione e punta con cui è stato fatto l'ultimo zero Z, "" se ignota
    private int commandErrors;
    private String lastError = "";
    private int reportsSinceCommand;        // rapporti di stato arrivati dopo l'ultima attività sui comandi
    private long stopAt;
    private String stopReason;

    private double[] jogDir;                // jog continuo attivo: direzione
    private double jogFeed;
    private long jogNext;
    private boolean cancelPending;

    // ===== Connessione =====

    public void addListener(Listener l) { listeners.add(l); }

    /** Può durare alcuni secondi: da un thread proprio. L'apertura avviene fuori dal monitor per non fermare chi legge lo stato. */
    public void connect(SerialLink l) throws IOException {
        synchronized (this) {
            if (link != Link.DISCONNECTED || opening) return;
            opening = true;
        }
        try {
            l.open();
            begin(l);
        } finally {
            synchronized (this) { opening = false; }
        }
    }

    private synchronized void begin(SerialLink l) {
        serial = l;
        session++;
        final int id = session;
        settings.clear(); clearQueues();
        status = null; wco = new double[]{0, 0, 0}; version = "";
        feedOvr = spindleOvr = 100;
        forgetZeroZ();                          // all'apertura della porta la scheda di solito si riavvia: posizione non affidabile
        jobState = JobState.NONE; spec = null; jogDir = null; cancelPending = false;
        connectAt = lastRx = System.currentTimeMillis();
        handshakeRetried = false;
        setLink(Link.CONNECTING, "");
        Thread reader = new Thread(() -> readLoop(l, id), "grbl-reader");
        reader.setDaemon(true);
        reader.start();
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "grbl-timer");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> { try { tick(id); } catch (RuntimeException ex) { ex.printStackTrace(); } },
                50, 25, TimeUnit.MILLISECONDS);
    }

    public synchronized void disconnect() { drop(""); }

    private synchronized void drop(String reason) {
        if (link == Link.DISCONNECTED) return;
        // Mai arrivata una risposta: più che un collegamento perso, è la porta sbagliata
        if (link == Link.CONNECTING && !reason.isEmpty()) reason = CncText.get("err.noGrbl");
        if (jobActive() || jobState == JobState.WAITING) endJob(JobState.ABORTED, reason.isEmpty() ? CncText.get("job.disconnected") : reason);
        session++;
        timer.shutdown();
        serial.close();
        serial = null;
        jogDir = null;
        clearQueues();
        status = null;
        setLink(Link.DISCONNECTED, reason);
    }

    private void setLink(Link l, String detail) {
        link = l;
        for (Listener x : listeners) x.onLink(l, detail);
    }

    public synchronized Link link()     { return link; }
    public synchronized Status status() { return status; }
    public synchronized String version() { return version; }
    public synchronized Map<Integer, Double> settings() { return new TreeMap<>(settings); }
    @Override public synchronized Job job() { return snapshot(""); }
    /** Comandi manuali rifiutati da GRBL dall'apertura del collegamento, con l'ultimo errore. */
    public synchronized int commandErrors() { return commandErrors; }
    public synchronized String lastError()  { return lastError; }
    @Override public boolean canContinue()  { return true; }
    @Override public synchronized boolean jobActive() { return jobState == JobState.RUNNING || jobState == JobState.STOPPING; }
    /** Macchina collegata e ferma, senza lavorazioni né comandi in corso. */
    public synchronized boolean isIdle() {
        return link == Link.CONNECTED && !jobActive() && status != null && status.is("Idle")
                && queue.isEmpty() && inFlight.isEmpty();
    }

    /**
     * Come {@link #isIdle()}, ma con due rapporti di stato successivi all'ultimo comando: subito dopo un jog lo
     * stato noto è ancora "Idle" e la posizione vecchia. Serve a chi comanda senza guardare la macchina.
     */
    public synchronized boolean isSettled() { return isIdle() && jogDir == null && reportsSinceCommand >= 2; }

    // ===== Comandi =====

    /** Comando manuale; rifiutato durante una lavorazione. */
    public void command(String line) throws IOException { command(line, ""); }

    private synchronized void command(String line, String zeroFor) throws IOException {
        String c = line.trim();
        if (c.isEmpty()) return;
        requireConnected();
        if (jobActive()) throw new IOException(CncText.get("err.jobActive"));
        if (c.length() > JobSpec.LINE_MAX) throw new IOException(CncText.get("err.lineLong"));
        Cmd cmd = new Cmd(c, false, false);
        // A job in attesa la punta montata è quella della fase, qualunque cosa dica chi azzera
        cmd.zeroFor = jobState == JobState.WAITING
                ? CncMachine.toolKey(spec.name(), spec.phases().get(phase).tool()) : zeroFor;
        queue.add(cmd);
        pump();
    }

    /** Azzera le coordinate pezzo (G54) degli assi indicati nella posizione corrente. */
    @Override public void zero(String axes, String zeroFor) throws IOException {
        StringBuilder sb = new StringBuilder("G10 L20 P1");
        for (char a : axes.toCharArray()) sb.append(' ').append(a).append('0');
        command(sb.toString(), zeroFor);
    }

    /** Tocca il piano con la sonda e imposta lo zero Z tenendo conto dello spessore della piastrina. */
    @Override public synchronized void probeZ(double maxMm, double plateMm, String zeroFor) throws IOException {
        requireIdle();
        command("G21 G91 G38.2 Z-" + f(maxMm) + " F50");
        command("G10 L20 P1 Z" + f(plateMm), zeroFor);
        command("G0 Z2");
        command("G90");
    }

    /** Solo verso l'alto: una punta già più in alto della quota sicura non viene abbassata. */
    @Override public synchronized void raiseZ(double safeZ) throws IOException {
        requireIdle();
        if (status.work()[2] < safeZ) command("G21 G90 G0 Z" + f(safeZ));
    }

    @Override public synchronized void goToZero(double safeZ) throws IOException {
        requireIdle();
        // Senza zero Z la quota attuale non dice nulla: una punta a contatto verrebbe trascinata sul pezzo
        if (jobState == JobState.WAITING) {
            String tool = spec.phases().get(phase).tool();
            if (!zeroZReady(spec.name(), tool)) throw new IOException(CncText.get("err.zeroZ", tool));
        }
        raiseZ(safeZ);
        command("G21 G90 G0 X0 Y0");
    }

    static String f(double v) {
        String t = String.format(java.util.Locale.ROOT, "%.3f", v);
        return t.equals("-0.000") ? "0.000" : t;
    }

    // ===== Jog =====

    /** Spostamento incrementale. */
    public synchronized void jogStep(double dx, double dy, double dz, double feed) throws IOException {
        requireJog();
        // Clic più rapidi delle conferme del controller vengono ignorati
        if (jogDir != null || cancelPending || queue.size() + inFlight.size() > 1) throw new IOException(CncText.get("err.jogBusy"));
        queue.add(new Cmd(jogLine(dx, dy, dz, feed), false, false));
        pump();
    }

    /**
     * Jog continuo finché non si chiama {@link #jogStop()}. Procede a piccoli tratti: se l'interfaccia o il
     * collegamento si bloccano, la macchina si ferma da sola in una frazione di secondo.
     */
    public synchronized void jogStart(double dx, double dy, double dz, double feed) throws IOException {
        requireJog();
        if (jogDir != null || cancelPending) return;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len == 0) return;
        jogDir = new double[]{dx / len, dy / len, dz / len};
        jogFeed = feed;
        jogNext = System.currentTimeMillis();
        sendJogSegment();
        sendJogSegment();
    }

    public synchronized void jogStop() {
        if (jogDir == null && !hasJog() && (status == null || !status.is("Jog"))) return;
        jogDir = null;
        queue.removeIf(c -> c.jog);
        realtime(0x85);
        // I tratti già spediti ma non ancora interpretati ripartirebbero dopo l'annullamento: si ripete a buffer vuoto
        cancelPending = true;
    }

    private void requireJog() throws IOException {
        requireConnected();
        if (jobActive() || status == null || !(status.is("Idle") || status.is("Jog")))
            throw new IOException(CncMachine.notReady(status));
    }

    private boolean hasJog() {
        for (Cmd c : inFlight) if (c.jog) return true;
        for (Cmd c : queue)    if (c.jog) return true;
        return false;
    }

    private static final long JOG_MS = 100;

    private void sendJogSegment() {
        if (jogDir == null) return;             // collegamento caduto durante l'invio precedente
        double mm = jogFeed / 60000.0 * JOG_MS;
        queue.add(new Cmd(jogLine(jogDir[0] * mm, jogDir[1] * mm, jogDir[2] * mm, jogFeed), false, true));
        jogNext += JOG_MS;
        pump();
    }

    private static String jogLine(double dx, double dy, double dz, double feed) {
        StringBuilder sb = new StringBuilder("$J=G21G91");
        if (dx != 0) sb.append('X').append(f(dx));
        if (dy != 0) sb.append('Y').append(f(dy));
        if (dz != 0) sb.append('Z').append(f(dz));
        return sb.append('F').append(f(feed)).toString();
    }

    // ===== Lavorazione =====

    @Override public synchronized void loadJob(JobSpec job) throws IOException {
        requireConnected();
        if (jobActive() || jobState == JobState.WAITING) throw new IOException(CncText.get("err.jobActive"));
        job.validate();
        spec = job;
        phase = phaseDone = doneBefore = 0;
        stopReason = null;
        jobState = JobState.WAITING;
        fireJob("");
    }

    @Override public synchronized void continueJob() throws IOException {
        if (jobState != JobState.WAITING) throw new IOException(CncText.get("err.noJobWaiting"));
        requireIdle();
        // Senza la lettura di $$ non si conoscono né il laser mode né i giri massimi: meglio non partire
        if (settings.isEmpty()) throw new IOException(CncText.get("err.noSettings"));
        if (settings.getOrDefault(32, 0.0) != 0) throw new IOException(CncText.get("err.laserMode"));
        String tool = spec.phases().get(phase).tool();
        if (!zeroZReady(spec.name(), tool)) throw new IOException(CncText.get("err.zeroZ", tool));
        int n = doneBefore;
        for (String l : spec.phases().get(phase).lines()) queue.add(new Cmd(l, true, true, ++n));
        phaseDone = idleSeen = 0;
        jobState = JobState.RUNNING;
        fireJob("");
        pump();
    }

    /** Vero se l'ultimo zero Z è stato fatto con questa punta. Uno zero senza punta nota non vale per nessuna. */
    @Override public synchronized boolean zeroZReady(String job, String tool) {
        return zeroTool.equals(CncMachine.toolKey(job, tool));
    }

    private void forgetZeroZ() { zeroTool = ""; }

    public synchronized void pause()  { if (jobState == JobState.RUNNING) realtime('!'); }
    public synchronized void resume() { if (jobState == JobState.RUNNING) realtime('~'); }

    /** Arresto controllato: frena, poi reset a macchina ferma. La posizione (e lo zero) resta valida. */
    public synchronized void stop(String reason) {
        if (link != Link.CONNECTED) return;
        if (jogDir != null || hasJog()) { jogStop(); if (!jobActive()) return; }
        if (jobState == JobState.STOPPING) return;
        if (jobState == JobState.WAITING) {         // nulla in moto: basta scartare il job
            endJob(JobState.ABORTED, reason);
            if (isIdle()) return;
        }
        boolean job = jobState == JobState.RUNNING;
        queue.clear();
        stopReason = reason;
        if (job) { jobState = JobState.STOPPING; fireJob(reason); }
        realtime('!');
        stopAt = System.currentTimeMillis();
        idleSeen = 0;
    }

    /** Reset immediato (Ctrl-X): se la macchina era in movimento la posizione non è più affidabile. */
    public synchronized void emergencyReset() {
        if (link == Link.DISCONNECTED) return;
        jogDir = null;
        stopAt = 0;
        realtime(0x18);
        forgetZeroZ();
        if (jobActive() || jobState == JobState.WAITING) endJob(JobState.ABORTED, CncText.get("job.reset"));
        clearQueues();
    }

    /** Comando realtime a un byte (override, hold, ...). */
    public synchronized void realtime(int b) {
        if (link == Link.DISCONNECTED) return;
        write(new byte[]{(byte) b});
    }

    private void endJob(JobState end, String detail) {
        // Dopo un'interruzione la punta può essere rotta o scivolata nella pinza
        if (end == JobState.ABORTED && jobActive()) forgetZeroZ();
        jobState = end;
        stopAt = 0;
        queue.removeIf(c -> c.job);
        fireJob(detail);
    }

    private void fireJob(String detail) {
        Job j = snapshot(detail == null ? "" : detail);
        for (Listener l : listeners) l.onJob(j);
    }

    private Job snapshot(String detail) {
        if (spec == null) return Job.NONE;
        JobSpec.Phase p = spec.phases().get(phase);
        return new Job(spec.id(), spec.name(), jobState, doneBefore + phaseDone, spec.totalLines(), phase,
                spec.phases().size(), phaseDone, p.name(), p.tool(), zeroZReady(spec.name(), p.tool()), detail);
    }

    /** Fase conclusa: si passa alla successiva, in attesa del cambio punta, oppure il job è finito. */
    private void phaseCompleted() {
        if (phase + 1 >= spec.phases().size()) { endJob(JobState.FINISHED, ""); return; }
        doneBefore += phaseDone;
        phaseDone = 0;
        phase++;
        jobState = JobState.WAITING;
        fireJob("");
    }

    // ===== Trasmissione =====

    private void pump() {
        while (!queue.isEmpty()) {
            Cmd c = queue.peek();
            boolean alone = c.exclusive || (!inFlight.isEmpty() && inFlight.peekLast().exclusive);
            if (alone ? !inFlight.isEmpty() : inFlightBytes + c.bytes() > RX_LIMIT) return;
            queue.poll();
            inFlight.add(c);
            inFlightBytes += c.bytes();
            reportsSinceCommand = 0;
            if (!c.silent) console(c.text, true);
            if (c.job) for (Listener l : listeners) l.onJobLine(c.number, c.text);
            if (!write((c.text + "\n").getBytes(StandardCharsets.US_ASCII))) return;
        }
    }

    private boolean write(byte[] data) {
        try {
            serial.write(data);
            return true;
        } catch (IOException ex) {
            drop(ex.getMessage());
            return false;
        }
    }

    private void clearQueues() { queue.clear(); inFlight.clear(); inFlightBytes = 0; }

    // ===== Ricezione =====

    private void readLoop(SerialLink l, int id) {
        byte[] buf = new byte[256];
        StringBuilder sb = new StringBuilder();
        try {
            while (true) {
                synchronized (this) { if (id != session) return; }
                int n = l.read(buf);
                for (int i = 0; i < n; i++) {
                    char c = (char) (buf[i] & 0xFF);
                    if (c == '\n' || c == '\r') {
                        String line = sb.toString().trim();
                        sb.setLength(0);
                        if (!line.isEmpty()) synchronized (this) {
                            if (id != session) return;
                            handle(line);
                        }
                    } else if (sb.length() < 1024) sb.append(c);
                }
            }
        } catch (IOException ex) {
            synchronized (this) { if (id == session) drop(ex.getMessage()); }
        }
    }

    private void handle(String line) {
        lastRx = System.currentTimeMillis();
        if (line.startsWith("<") && line.endsWith(">")) { parseStatus(line.substring(1, line.length() - 1)); return; }
        if (line.equals("ok") || line.startsWith("error")) { acknowledge(line); return; }
        console(line, false);
        if (line.startsWith("Grbl")) {
            // Il messaggio di benvenuto arriva dopo ogni reset: tutto ciò che era in volo è perso
            boolean wasJob = jobActive() || jobState == JobState.WAITING;
            clearQueues();
            jogDir = null; cancelPending = false;
            if (wasJob) endJob(JobState.ABORTED, stopReason != null ? stopReason : CncText.get("job.reset"));
            stopAt = 0;
            version = line;
            established();
        } else if (line.startsWith("ALARM")) {
            forgetZeroZ();
            jogDir = null;
            queue.clear();
            if (jobActive()) endJob(JobState.ABORTED, CncText.get("job.alarm", line + " " + alarmText(line)));
        } else if (line.startsWith("[VER:")) {
            version = line.substring(5).replace("]", "");
        } else if (line.startsWith("$") && line.indexOf('=') > 1) {
            int eq = line.indexOf('=');
            try {
                String v = line.substring(eq + 1).trim().split("[ (]")[0];
                settings.put(Integer.parseInt(line.substring(1, eq)), Double.parseDouble(v));
            } catch (NumberFormatException ignored) { /* $N0=... e simili */ }
        }
    }

    private void acknowledge(String line) {
        Cmd c = inFlight.poll();
        if (c == null) { if (!line.equals("ok")) console(line, false); return; }
        inFlightBytes -= c.bytes();
        reportsSinceCommand = 0;
        boolean error = !line.equals("ok");
        if (!error && !c.job && ZERO_Z.matcher(c.text.replace(" ", "")).matches()) {
            zeroTool = c.zeroFor;
            if (jobState == JobState.WAITING) fireJob("");
        }
        if (!c.job && !c.silent) {
            String reply = error ? CncText.get("cmd.error", c.text, line + " " + errorText(line)) : CncText.get("cmd.ok", c.text);
            for (Listener l : listeners) l.onReply(reply, error);
        }
        if (error && !c.job) { commandErrors++; lastError = line + " " + errorText(line); }
        if (error) console(line + " " + errorText(line) + "  [" + c.text + "]", false);
        else if (c.text.equals("$$")) {
            Map<Integer, Double> copy = Collections.unmodifiableMap(new TreeMap<>(settings));
            for (Listener l : listeners) l.onSettings(copy);
        } else if (c.text.matches("\\$\\d+=.*")) {
            queue.add(new Cmd("$$", false, true));
        }
        if (c.jog && error && jogDir != null) jogDir = null;      // es. error:15, oltre i soft limit
        if (c.job && jobActive()) {
            if (error && jobState == JobState.RUNNING) {
                stop(CncText.get("job.error", line + " " + errorText(line), c.text));
                return;
            }
            phaseDone++;
            fireJob("");
        } else if (error && !c.jog) {
            // Una sequenza manuale (es. la sonda) non deve proseguire dopo un errore
            queue.removeIf(q -> !q.job);
        }
        pump();
    }

    private void established() {
        if (link == Link.CONNECTED) return;
        setLink(Link.CONNECTED, version);
        queue.add(new Cmd("$I", false, true));
        queue.add(new Cmd("$$", false, true));
        pump();
    }

    private void parseStatus(String body) {
        String[] f = body.split("\\|");
        String state = f[0], sub = "";
        int colon = state.indexOf(':');
        if (colon > 0) { sub = state.substring(colon + 1); state = state.substring(0, colon); }
        // Con $13=1 GRBL riporta in pollici
        double k = settings.getOrDefault(13, 0.0) != 0 ? 25.4 : 1.0;
        double[] m = null, w = null;
        double feed = 0, rpm = 0;
        String pins = "";
        for (int i = 1; i < f.length; i++) {
            int c = f[i].indexOf(':');
            if (c < 0) continue;
            String key = f[i].substring(0, c);
            double[] v = "Pn".equals(key) || "A".equals(key) ? null : numbers(f[i].substring(c + 1));
            switch (key) {
                case "MPos" -> m = scale(v, k);
                case "WPos" -> w = scale(v, k);
                case "WCO"  -> { if (v.length >= 3) wco = scale(v, k); }
                case "FS"   -> { feed = v[0] * k; if (v.length > 1) rpm = v[1]; }
                case "F"    -> feed = v[0] * k;
                case "Ov"   -> { if (v.length >= 3) { feedOvr = (int) v[0]; spindleOvr = (int) v[2]; } }
                case "Pn"   -> pins = f[i].substring(c + 1);
                default     -> { }
            }
        }
        if (m == null && w == null || (m != null ? m : w).length < 3) return;
        if (m == null) m = new double[]{w[0] + wco[0], w[1] + wco[1], w[2] + wco[2]};
        else           w = new double[]{m[0] - wco[0], m[1] - wco[1], m[2] - wco[2]};
        status = new Status(state, sub, m, w, feed, rpm, feedOvr, spindleOvr, pins);
        reportsSinceCommand++;
        established();
        if (jobState == JobState.RUNNING) {
            if (phaseDone >= spec.phases().get(phase).lines().size() && state.equals("Idle")) {
                if (++idleSeen >= 2) phaseCompleted();
            } else idleSeen = 0;
        }
        for (Listener l : listeners) l.onStatus(status);
    }

    private static double[] numbers(String s) {
        String[] p = s.split(",");
        double[] v = new double[p.length];
        for (int i = 0; i < p.length; i++) {
            try { v[i] = Double.parseDouble(p[i].trim()); } catch (NumberFormatException ex) { v[i] = 0; }
        }
        return v;
    }

    private static double[] scale(double[] v, double k) {
        double[] o = v.clone();
        for (int i = 0; i < o.length; i++) o[i] *= k;
        return o;
    }

    // ===== Attività periodiche =====

    private long lastPoll;

    private synchronized void tick(int id) {
        if (id != session) return;
        long now = System.currentTimeMillis();
        if (now - lastPoll >= POLL_MS) {
            lastPoll = now;
            // Le prime richieste attendono l'eventuale riavvio della scheda all'apertura della porta (DTR)
            if (link == Link.CONNECTED || now - connectAt > 1500) realtime('?');
        }
        if (link == Link.CONNECTING) {
            if (now - connectAt > 2500 && !handshakeRetried) { handshakeRetried = true; write(new byte[]{'\r', '\n'}); }
            if (now - connectAt > 6000) { drop(CncText.get("err.noGrbl")); return; }
        }
        // Durante l'homing e gli accessi EEPROM GRBL non risponde al '?'
        boolean quiet = !inFlight.isEmpty() && inFlight.peek().exclusive;
        if (link == Link.CONNECTED && !quiet && now - lastRx > SILENCE_MS) {
            drop(CncText.get("err.silence"));
            return;
        }
        if (jogDir != null) {
            // Se le conferme tardano non si accumulano altri tratti
            if (now >= jogNext - JOG_MS * 2 && inFlight.size() + queue.size() < 4) {
                if (jogNext < now) jogNext = now;
                sendJogSegment();
            }
        } else if (cancelPending && !hasJog()) {
            cancelPending = false;
            realtime(0x85);
        }
        if (stopAt != 0) {
            boolean still = status != null && (status.is("Hold") && status.sub().equals("0") || status.is("Idle"));
            if (now - stopAt > 250 && still && lastRx > stopAt || now - stopAt > 5000) {
                stopAt = 0;
                realtime(0x18);     // la risposta "Grbl 1.1..." chiude la lavorazione
            }
        }
    }

    private void console(String text, boolean sent) { for (Listener l : listeners) l.onConsole(text, sent); }

    // ===== Descrizioni dei codici GRBL più comuni =====

    /** Allarme con la sua spiegazione, per la barra dei messaggi. */
    static String describe(String alarm) { return CncText.get("job.alarm", alarm + " " + alarmText(alarm)); }

    private static String errorText(String line) { return code("grbl.error.", line); }
    private static String alarmText(String line) { return code("grbl.alarm.", line); }

    private static String code(String prefix, String line) {
        String t = CncText.get(prefix + line.replaceAll("\\D", ""));
        return t.startsWith("!") ? "" : "(" + t + ")";
    }
}
