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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Connessione fra MiniPcbEditor e CNCBridge: un oggetto JSON per riga su TCP. Lettura e scrittura hanno thread propri,
 * così chi invia non si blocca mai sulla rete.
 */
public final class BridgeConnection {

    public interface Handler {
        void onMessage(BridgeConnection c, Map<String, Object> message);
        /** Chiamato una sola volta. */
        void onClosed(BridgeConnection c, String reason);
    }

    private static final int MAX_MESSAGE = 32 * 1024 * 1024;
    private static final int MAX_QUEUE = 5000;
    private static final byte[] END = new byte[0];

    private final Socket socket;
    private final Handler handler;
    private final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private volatile long lastRx = System.currentTimeMillis();
    private volatile int maxMessage;
    private boolean closed;

    /** @param maxBeforeAuth dimensione massima dei messaggi finché non si chiama {@link #trust()} */
    public BridgeConnection(Socket socket, Handler handler, int maxBeforeAuth) {
        this.socket = socket; this.handler = handler; this.maxMessage = maxBeforeAuth;
    }

    public void start() throws IOException {
        socket.setTcpNoDelay(true);
        InputStream in = socket.getInputStream();
        OutputStream os = socket.getOutputStream();
        thread("bridge-reader", () -> readLoop(in));
        thread("bridge-writer", () -> writeLoop(os));
    }

    private static void thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    /** Dopo l'autenticazione si accettano messaggi grandi (i job). */
    public void trust() { maxMessage = MAX_MESSAGE; }

    public String peer() { return socket.getInetAddress().getHostAddress(); }

    /** Millisecondi dall'ultimo byte ricevuto. */
    public long silence() { return System.currentTimeMillis() - lastRx; }

    public void send(Map<String, Object> message) {
        if (out.size() > MAX_QUEUE) { close(CncText.get("net.slow")); return; }
        out.add((Json.write(message) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** Chiude dopo aver spedito quanto già accodato. */
    public void closeAfterSending() { out.add(END); }

    public void close(String reason) {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        out.add(END);
        try { socket.close(); } catch (IOException ignored) { /* si sta già chiudendo */ }
        handler.onClosed(this, reason);
    }

    private void writeLoop(OutputStream os) {
        try {
            while (true) {
                byte[] b = out.take();
                if (b == END) break;
                os.write(b);
                os.flush();
            }
            close("");
        } catch (IOException ex) {
            close(CncText.get("net.lost"));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void readLoop(InputStream in) {
        byte[] buf = new byte[16384];
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                lastRx = System.currentTimeMillis();
                int from = 0;
                for (int i = 0; i < n; i++) {
                    if (buf[i] != '\n') continue;
                    line.write(buf, from, i - from);
                    from = i + 1;
                    Map<String, Object> m = Json.asObj(Json.parse(line.toString(StandardCharsets.UTF_8)));
                    line.reset();
                    if (m == null) throw new IOException(CncText.get("net.badMessage"));
                    handler.onMessage(this, m);
                }
                line.write(buf, from, n - from);
                if (line.size() > maxMessage) throw new IOException(CncText.get("net.badMessage"));
            }
            close(CncText.get("net.lost"));
        } catch (IOException ex) {
            close(CncText.get("net.lost"));
        } catch (RuntimeException | StackOverflowError ex) {   // JSON malformato o campi inattesi
            close(CncText.get("net.badMessage"));
        }
    }
}
