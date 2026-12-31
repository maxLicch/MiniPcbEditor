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

import it.maxdev.pcbminieditor.mcp.Json;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * CNC raggiunta in rete tramite CNCBridge. Tiene una copia dello stato ricevuto; i comandi partono subito e il loro
 * esito arriva dopo con {@link CncMachine.Listener#onReply}. Se la rete cade si ricollega da solo: il job, che gira
 * su CNCBridge, nel frattempo prosegue.
 */
public final class RemoteMachine implements CncMachine {

    private static final long RETRY_MS = 3000;
    private static final int CONNECT_TIMEOUT_MS = 4000;

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    /** Identifica questo editor: ricollegandosi riprende il posto della connessione caduta. */
    private final String clientId = UUID.randomUUID().toString();

    private String host = "", token = "";
    private int port;
    private boolean wanted;                 // l'utente vuole restare collegato
    private int session;
    private BridgeConnection conn;
    private boolean welcomed, control, confirmOnBridge;
    private String bridgeName = "";
    private ScheduledExecutorService timer;
    private long lastPing, retryAt;

    private Link link = Link.DISCONNECTED;
    private String cncDetail = "";
    private String version = "";
    private Status status;
    private Map<Integer, Double> settings = new TreeMap<>();
    private Job job = Job.NONE;
    private boolean ready;
    private int nextId, acknowledged;       // ultimo comando di cui il bridge ha tenuto conto nello stato
    private boolean jogging;
    private long lastKeep;

    @Override public void addListener(Listener l) { listeners.add(l); }

    /** Bloccante per qualche secondo al massimo; l'esito definitivo arriva con onLink. */
    public void connect(String host, int port, String token) throws IOException {
        synchronized (this) {
            if (link != Link.DISCONNECTED) return;
            this.host = host; this.port = port; this.token = token;
            wanted = true;
            session++;
            reset();
            setLink(Link.CONNECTING, CncText.get("net.connecting", host, String.valueOf(port)));
        }
        try { open(); }
        catch (IOException ex) {
            synchronized (this) { wanted = false; setLink(Link.DISCONNECTED, ex.getMessage()); }
            throw ex;
        }
        synchronized (this) {
            if (timer == null) {
                timer = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "bridge-timer");
                    t.setDaemon(true);
                    return t;
                });
                timer.scheduleWithFixedDelay(() -> {
                    try { tick(); } catch (RuntimeException ex) { ex.printStackTrace(); }
                }, 20, 20, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void open() throws IOException {
        int id;
        synchronized (this) { id = session; }
        Socket s = new Socket();
        try { s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS); }
        catch (UnknownHostException | IllegalArgumentException ex) {
            s.close();
            throw new IOException(CncText.get("net.unknownHost", host));
        } catch (java.net.SocketTimeoutException ex) {
            s.close();
            throw new IOException(CncText.get("net.timeout", host));
        } catch (IOException ex) {
            s.close();
            throw new IOException(String.valueOf(ex.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("refused")
                    ? CncText.get("net.refused", host, String.valueOf(port)) : CncText.get("net.unreachable", host, String.valueOf(port)));
        }
        BridgeConnection c = new BridgeConnection(s, new BridgeConnection.Handler() {
            @Override public void onMessage(BridgeConnection c, Map<String, Object> m) { receive(c, m); }
            @Override public void onClosed(BridgeConnection c, String reason)          { closed(c, reason); }
        }, 32 * 1024 * 1024);
        synchronized (this) {
            if (id != session || !wanted) { s.close(); return; }
            conn = c;
            welcomed = false;
        }
        c.start();
    }

    private void reset() {
        status = null; settings = new TreeMap<>(); ready = false; jogging = false;
        version = ""; cncDetail = ""; acknowledged = nextId;
    }

    @Override public void disconnect() {
        BridgeConnection c;
        synchronized (this) {
            if (link == Link.DISCONNECTED) return;
            wanted = false;
            session++;
            c = conn;
            conn = null;
            retryAt = 0;
            reset();
            job = Job.NONE;
            setLink(Link.DISCONNECTED, "");
        }
        if (c != null) c.close("");
    }

    private void setLink(Link l, String detail) {
        link = l;
        for (Listener x : listeners) x.onLink(l, detail);
    }

    private void closed(BridgeConnection c, String reason) {
        synchronized (this) {
            if (c != conn) return;
            conn = null;
            boolean was = welcomed;
            welcomed = false;
            reset();
            if (!wanted) return;
            if (!was && retryAt == 0) {         // mai entrati: errore di configurazione, inutile insistere
                wanted = false;
                setLink(Link.DISCONNECTED, reason);
                return;
            }
            retryAt = System.currentTimeMillis() + RETRY_MS;
            setLink(Link.CONNECTING, CncText.get("net.retrying", reason));
        }
    }

    private void tick() {
        boolean retry = false;
        synchronized (this) {
            long now = System.currentTimeMillis();
            if (conn != null) {
                if (conn.silence() > BridgeProtocol.SILENCE_MS) { conn.close(CncText.get("net.silence")); return; }
                if (welcomed && now - lastPing > BridgeProtocol.PING_MS) { lastPing = now; conn.send(Json.obj("t", "ping")); }
                if (jogging && now - lastKeep >= BridgeProtocol.JOG_KEEP_MS) {
                    lastKeep = now;
                    conn.send(Json.obj("t", "cmd", "id", 0, "op", "jogKeep"));
                }
            } else if (wanted && retryAt != 0 && now >= retryAt) {
                retryAt = Long.MAX_VALUE;
                retry = true;
            }
        }
        if (retry) {
            try { open(); }
            catch (IOException ex) {
                synchronized (this) {
                    if (wanted) {
                        retryAt = System.currentTimeMillis() + RETRY_MS;
                        setLink(Link.CONNECTING, CncText.get("net.retrying", ex.getMessage()));
                    }
                }
            }
        }
    }

    // ===== Ricezione =====

    private synchronized void receive(BridgeConnection c, Map<String, Object> m) {
        if (c != conn) return;
        switch (Json.str(m, "t", "")) {
            case "hello" -> {
                if (Json.integer(m, "version", 0) != BridgeProtocol.VERSION) {
                    wanted = false;
                    denied(c, CncText.get("net.version"));
                    return;
                }
                String nonce = Json.str(m, "nonce", "");
                c.send(Json.obj("t", "auth", "client", clientId, "name", System.getProperty("user.name", "?"),
                        "proof", BridgeProtocol.proof(token, nonce, clientId)));
            }
            case "denied" -> denied(c, Json.str(m, "reason", ""));
            case "welcome" -> {
                welcomed = true;
                retryAt = 0;
                bridgeName = Json.str(m, "name", "");
                control = Json.bool(m, "control", false);
                confirmOnBridge = Json.bool(m, "confirm", true);
            }
            case "role" -> {
                control = Json.bool(m, "control", false);
                confirmOnBridge = Json.bool(m, "confirm", true);
                setLink(link, linkDetail(link));
            }
            case "state" -> {
                acknowledged = Math.max(acknowledged, Json.integer(m, "ack", 0));
                ready = Json.bool(m, "ready", false);
                version = Json.str(m, "version", "");
                Link cnc = Link.valueOf(Json.str(m, "link", "DISCONNECTED"));
                Link now = cnc == Link.CONNECTED ? Link.CONNECTED : Link.CONNECTING;
                String detail = Json.str(m, "detail", "");
                Map<String, Object> st = Json.asObj(m.get("status"));
                status = st == null || now != Link.CONNECTED ? null : BridgeProtocol.decodeStatus(st);
                if (now != link || !detail.equals(cncDetail) || Json.bool(m, "first", false)) {
                    cncDetail = detail;
                    setLink(now, linkDetail(now));
                }
                if (status != null) for (Listener l : listeners) l.onStatus(status);
            }
            case "settings" -> {
                settings = BridgeProtocol.decodeSettings(Json.asObj(m.get("values")));
                Map<Integer, Double> copy = settings();
                for (Listener l : listeners) l.onSettings(copy);
            }
            case "console" -> {
                for (Listener l : listeners) l.onConsole(Json.str(m, "text", ""), Json.bool(m, "sent", false));
            }
            case "lines" -> {
                int n = Json.integer(m, "from", 1);
                for (Object o : Json.asArr(m.get("lines"))) {
                    for (Listener l : listeners) l.onJobLine(n, String.valueOf(o));
                    n++;
                }
            }
            case "job" -> {
                Job j = BridgeProtocol.decodeJob(m);
                // CNCBridge riavviato: il job che seguivamo non esiste più
                if (j.state() == JobState.NONE && (job.active() || job.waiting())) {
                    j = new Job(job.id(), job.name(), JobState.ABORTED, job.done(), job.total(), job.phase(), job.phases(),
                            job.phaseDone(), job.phaseName(), job.tool(), false, CncText.get("net.jobLost"));
                }
                job = j;
                for (Listener l : listeners) l.onJob(j);
            }
            case "reply" -> reply(m);
            default -> { /* messaggi di versioni future */ }
        }
    }

    private void denied(BridgeConnection c, String reason) {
        wanted = false;
        conn = null;
        retryAt = 0;
        reset();
        setLink(Link.DISCONNECTED, reason);
        c.close("");
    }

    private void reply(Map<String, Object> m) {
        String op = Json.str(m, "op", ""), result = Json.str(m, "result", ""), msg = Json.str(m, "message", "");
        boolean error = result.equals("rejected") || result.equals("failed");
        if (error && op.startsWith("jog")) jogging = false;
        String name = CncText.get("op.name." + op);
        String text = CncText.get("reply." + result, name.startsWith("!") ? op : name, msg);
        for (Listener l : listeners) l.onReply(text, error);
        if (error && op.equals("loadJob")) {
            Job j = new Job(Json.str(m, "jobId", ""), "", JobState.ABORTED, 0, 0, 0, 0, 0, "", "", false, msg);
            for (Listener l : listeners) l.onJob(j);
        }
    }

    private String linkDetail(Link link) {
        String s = CncText.get("net.bridge", bridgeName, host);
        s += link == Link.CONNECTED ? " " + CncText.get("net.cncOn", version)
                : " " + CncText.get("net.cncOff") + (cncDetail.isEmpty() ? "" : " " + cncDetail);
        if (!control) s += " " + CncText.get("net.viewer");
        return s;
    }

    // ===== Stato =====

    @Override public synchronized Link link()       { return link; }
    @Override public synchronized Status status()   { return status; }
    @Override public synchronized String version()  { return version; }
    @Override public synchronized Map<Integer, Double> settings() { return new TreeMap<>(settings); }
    @Override public synchronized Job job()         { return job; }
    @Override public synchronized boolean isIdle() {
        return link == Link.CONNECTED && !job.active() && status != null && status.is("Idle");
    }
    @Override public synchronized boolean isSettled() { return isIdle() && ready && acknowledged >= nextId; }
    @Override public synchronized boolean canContinue() { return !confirmOnBridge && control; }

    // ===== Comandi =====

    private synchronized void send(String op, Object... args) throws IOException {
        if (conn == null || !welcomed) throw new IOException(CncText.get("err.notConnected"));
        Map<String, Object> m = Json.obj(args);
        m.put("t", "cmd");
        m.put("id", ++nextId);
        m.put("op", op);
        conn.send(m);
    }

    private void sendQuietly(String op, Object... args) {
        try { send(op, args); } catch (IOException ignored) { /* scollegati: non c'è nulla da comandare */ }
    }

    /** Chiede a CNCBridge di aprire la porta USB con le sue impostazioni. */
    public void connectCnc() throws IOException { send("connectCnc"); }

    @Override public void command(String line) throws IOException { requireConnected(); send("command", "line", line.trim()); }
    @Override public void zero(String axes, String zeroFor) throws IOException {
        requireConnected();
        send("zero", "axes", axes, "zeroFor", zeroFor);
    }
    @Override public void probeZ(double max, double plate, String zeroFor) throws IOException {
        requireIdle();
        send("probe", "max", max, "plate", plate, "zeroFor", zeroFor);
    }
    @Override public void raiseZ(double z) throws IOException     { requireIdle(); send("raiseZ", "z", z); }
    @Override public void goToZero(double z) throws IOException   { requireIdle(); send("goToZero", "z", z); }

    @Override public void jogStep(double dx, double dy, double dz, double feed) throws IOException {
        requireConnected();
        send("jogStep", "dx", dx, "dy", dy, "dz", dz, "feed", feed);
    }

    @Override public synchronized void jogStart(double dx, double dy, double dz, double feed) throws IOException {
        requireConnected();
        if (jogging) return;
        send("jogStart", "dx", dx, "dy", dy, "dz", dz, "feed", feed);
        jogging = true;
        lastKeep = System.currentTimeMillis();
    }

    @Override public synchronized void jogStop() {
        if (!jogging && (status == null || !status.is("Jog"))) return;
        jogging = false;
        sendQuietly("jogStop");
    }

    @Override public void realtime(int b) { sendQuietly("realtime", "byte", b); }

    @Override public synchronized void loadJob(JobSpec spec) throws IOException {
        requireConnected();
        if (job.active() || job.waiting()) throw new IOException(CncText.get("err.jobActive"));
        spec.validate();
        send("loadJob", BridgeProtocol.encode(spec).entrySet().stream()
                .flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray());
    }

    @Override public void continueJob() throws IOException { send("continueJob"); }
    @Override public void pause()            { sendQuietly("pause"); }
    @Override public void resume()           { sendQuietly("resume"); }
    @Override public void stop(String why)   { sendQuietly("stop", "reason", why); }
    @Override public void emergencyReset()   { sendQuietly("reset"); }
}
