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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Isola il programma da una porta che non risponde. Con driver o dispositivi difettosi apertura, scrittura e chiusura
 * possono bloccarsi anche per sempre: qui avvengono su thread propri, e chi usa il canale non aspetta mai.
 */
final class AsyncSerialLink implements SerialLink {

    private static final long OPEN_TIMEOUT_MS = 6000, CLOSE_WAIT_MS = 3000;
    private static final byte[] END = new byte[0];
    /** Porte ancora in chiusura: riaprirle prima che abbia finito darebbe "porta occupata". */
    private static final Map<String, CountDownLatch> BUSY = new ConcurrentHashMap<>();

    private final SerialLink raw;
    private final String name;
    private final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private final CountDownLatch readerDone = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private volatile IOException failure;
    private volatile boolean closed, opened;

    AsyncSerialLink(SerialLink raw, String name) { this.raw = raw; this.name = name; }

    @Override public void open() throws IOException {
        CountDownLatch previous = BUSY.get(name);
        if (previous != null && !await(previous, CLOSE_WAIT_MS)) throw new IOException(CncText.get("err.portStuck", name));
        BUSY.put(name, released);
        CountDownLatch done = new CountDownLatch(1);
        IOException[] error = {null};
        thread("serial-open", () -> {
            try { raw.open(); opened = true; }
            catch (IOException ex) { error[0] = ex; }
            catch (RuntimeException | LinkageError ex) { error[0] = new IOException(CncText.get("err.portOpen", name), ex); }
            done.countDown();
            // Aperta quando ormai nessuno la vuole più
            if (closed && opened) raw.close();
            if (closed || error[0] != null) release();
        });
        if (!await(done, OPEN_TIMEOUT_MS)) {
            closed = true;
            throw new IOException(CncText.get("err.portStuck", name));
        }
        if (error[0] != null) throw error[0];
        thread("serial-writer", this::writeLoop);
    }

    private void writeLoop() {
        try {
            for (byte[] b; (b = out.take()) != END && !closed; ) raw.write(b);
        } catch (IOException ex) { failure = ex; }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }

    @Override public int read(byte[] buffer) throws IOException {
        try {
            if (failure != null) throw failure;
            if (closed) throw new IOException(CncText.get("err.portLost"));
            return raw.read(buffer);
        } catch (IOException ex) {
            readerDone.countDown();
            throw ex;
        }
    }

    /** Accoda soltanto: un errore di scrittura emerge dalla lettura successiva. */
    @Override public void write(byte[] data) throws IOException {
        if (failure != null) throw failure;
        out.add(data);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        out.add(END);
        thread("serial-close", () -> {
            await(readerDone, 500);         // la lettura in corso finisce da sola in un decimo di secondo
            try { raw.close(); } finally { release(); }
        });
    }

    private void release() {
        released.countDown();
        BUSY.remove(name, released);
    }

    private static boolean await(CountDownLatch l, long ms) {
        try { return l.await(ms, TimeUnit.MILLISECONDS); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); return false; }
    }

    private static void thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }
}
