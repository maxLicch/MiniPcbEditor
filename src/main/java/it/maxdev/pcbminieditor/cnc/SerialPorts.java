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

import com.fazecast.jSerialComm.SerialPort;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Accesso alle porte seriali tramite jSerialComm. Il collegamento USB delle schede GRBL è una seriale virtuale
 * (chip CH340/CP210x/FTDI o CDC): in Windows compare come COMx.
 */
public final class SerialPorts {

    /** Nome della porta fittizia che collega il simulatore interno. */
    public static final String SIMULATOR = "SIMULATOR";
    /** Nome usato prima della versione in inglese: può essere ancora in cnc.properties. */
    private static final String OLD_SIMULATOR = "SIMULATORE";

    /** Converte il vecchio nome del simulatore in quello attuale; le altre porte restano invariate. */
    public static String canonical(String name) { return OLD_SIMULATOR.equals(name) ? SIMULATOR : name; }

    /** @param usb true se la porta appartiene a un dispositivo USB, come le schede GRBL */
    public record Info(String name, String description, boolean usb) {
        @Override public String toString() { return description.isBlank() ? name : name + " - " + description; }
    }

    private SerialPorts() {}

    /** Porte presenti più il simulatore. Se la libreria nativa non si carica, resta solo il simulatore. */
    public static List<Info> list() {
        List<Info> out = new ArrayList<>();
        try {
            for (SerialPort p : SerialPort.getCommPorts()) {
                // Le porte senza identificativo USB (COM1 della scheda madre) non sono la CNC
                boolean usb = p.getVendorID() > 0;
                String text = String.valueOf(p.getPortDescription());
                out.add(new Info(p.getSystemPortName(), usb ? text : CncText.get("port.notUsb", text), usb));
            }
        } catch (Throwable ex) {   // UnsatisfiedLinkError e simili: non devono bloccare l'editor
            System.err.println("jSerialComm not available: " + ex);
        }
        out.sort(java.util.Comparator.comparing(i -> !i.usb()));       // prima le USB
        out.add(new Info(SIMULATOR, CncText.get("port.simulator"), false));
        return out;
    }

    public static SerialLink create(String name, int baud) {
        return SIMULATOR.equals(name) ? new GrblSimulator(1.0) : new AsyncSerialLink(new Port(name, baud), name);
    }

    private static final class Port implements SerialLink {
        private final String name;
        private final int baud;
        private volatile SerialPort port;

        Port(String name, int baud) { this.name = name; this.baud = baud; }

        @Override public void open() throws IOException {
            SerialPort p;
            try { p = SerialPort.getCommPort(name); }
            catch (RuntimeException | LinkageError ex) { throw new IOException(CncText.get("err.portOpen", name), ex); }
            p.setComPortParameters(baud, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
            p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
            p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING | SerialPort.TIMEOUT_WRITE_BLOCKING, 100, 500);
            if (!p.openPort()) throw new IOException(CncText.get("err.portOpen", name));
            port = p;
        }

        @Override public int read(byte[] buffer) throws IOException {
            SerialPort p = port;
            if (p == null || !p.isOpen()) throw new IOException(CncText.get("err.portLost"));
            int n = p.readBytes(buffer, buffer.length);
            if (n < 0) throw new IOException(CncText.get("err.portLost"));
            return n;
        }

        @Override public void write(byte[] data) throws IOException {
            SerialPort p = port;
            int off = 0;
            while (off < data.length) {
                int n = p == null ? -1 : p.writeBytes(Arrays.copyOfRange(data, off, data.length), data.length - off);
                if (n <= 0) throw new IOException(CncText.get("err.portLost"));
                off += n;
            }
        }

        @Override public void close() {
            SerialPort p = port;
            port = null;
            if (p != null) p.closePort();
        }
    }
}
