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

/**
 * Macchina comandabile, indipendentemente da come è collegata: {@link GrblController} sulla porta USB locale
 * oppure un client di rete verso CNCBridge.
 */
public interface CncMachine {

    enum Link { DISCONNECTED, CONNECTING, CONNECTED }

    /** WAITING: job caricato, in attesa che una persona monti la punta e dia il via alla fase. */
    enum JobState { NONE, WAITING, RUNNING, STOPPING, FINISHED, ABORTED }

    /** Rapporto di stato; le posizioni sono sempre in mm. */
    record Status(String state, String sub, double[] machine, double[] work, double feed, double rpm,
                  int feedOvr, int spindleOvr, String pins) {
        public boolean is(String s) { return state.equals(s); }
    }

    /**
     * Avanzamento. {@code done}/{@code total} contano le righe confermate su tutte le fasi, {@code phaseDone} quelle
     * della fase corrente; {@code zeroZDone} dice se lo zero Z vale per la punta di questa fase: senza, la fase non parte.
     */
    record Job(String id, String name, JobState state, int done, int total, int phase, int phases, int phaseDone,
               String phaseName, String tool, boolean zeroZDone, String detail) {
        public static final Job NONE = new Job("", "", JobState.NONE, 0, 0, 0, 0, 0, "", "", false, "");
        /** 100 solo a job davvero concluso. */
        public int percent() {
            if (state == JobState.FINISHED) return 100;
            return total == 0 ? 0 : Math.min(99, (int) (100L * done / total));
        }
        public boolean active()  { return state == JobState.RUNNING || state == JobState.STOPPING; }
        public boolean waiting() { return state == JobState.WAITING; }
    }

    interface Listener {
        default void onLink(Link link, String detail) {}
        default void onStatus(Status status) {}
        default void onConsole(String text, boolean sent) {}
        default void onSettings(Map<Integer, Double> settings) {}
        default void onJob(Job job) {}
        /** Riga del job appena spedita alla CNC; {@code number} è progressivo sull'intero job, da 1. */
        default void onJobLine(int number, String text) {}
        /** Esito di un comando manuale: accettato dalla CNC, rifiutato o, in rete, anche completato. */
        default void onReply(String text, boolean error) {}
    }

    void addListener(Listener l);
    void disconnect();
    Link link();
    Status status();
    String version();
    Map<Integer, Double> settings();
    Job job();
    default boolean jobActive() { return job().active(); }
    /** Collegata e ferma, senza lavorazioni né comandi in corso. */
    boolean isIdle();
    /** Come {@link #isIdle()}, ma con posizione e stato sicuramente successivi all'ultimo comando. */
    boolean isSettled();

    /** Perché la macchina non può ricevere il comando, in parole comprensibili. */
    static String notReady(Status s) {
        if (s == null || s.is("Idle")) return CncText.get("err.busy");      // ferma, ma con un comando appena partito
        String name = CncText.get("state." + s.state());
        return CncText.get("err.notIdle", name.startsWith("!") ? s.state() : name);
    }

    default void requireConnected() throws IOException {
        if (link() != Link.CONNECTED) throw new IOException(CncText.get("err.notConnected"));
    }
    default void requireIdle() throws IOException {
        requireConnected();
        if (!isIdle()) throw new IOException(notReady(status()));
    }

    void command(String line) throws IOException;
    /**
     * Azzera gli assi nella posizione corrente. Lo zero Z vale solo per la punta con cui è fatto: {@code zeroFor} la
     * indica con {@link #toolKey}. Con "" non vale per nessuna lavorazione, tranne quella già in attesa.
     */
    void zero(String axes, String zeroFor) throws IOException;
    default void zero(String axes) throws IOException { zero(axes, ""); }
    /** Come {@link #zero(String, String)}, cercando il piano con la sonda. */
    void probeZ(double maxMm, double plateMm, String zeroFor) throws IOException;
    /** Conta anche la lavorazione: una punta da foro e una fresa dello stesso diametro sono punte diverse. */
    static String toolKey(String job, String tool) { return job + "|" + tool; }
    void raiseZ(double safeZ) throws IOException;
    void goToZero(double safeZ) throws IOException;
    void jogStep(double dx, double dy, double dz, double feed) throws IOException;
    void jogStart(double dx, double dy, double dz, double feed) throws IOException;
    void jogStop();
    /** Comando realtime a un byte (correzioni di velocità). */
    void realtime(int b);

    /** Carica il job senza muovere nulla: resta in attesa della prima fase. */
    void loadJob(JobSpec job) throws IOException;
    /** Avvia la fase in attesa. */
    void continueJob() throws IOException;
    /** false se il via può essere dato solo da CNCBridge, davanti alla macchina. */
    boolean canContinue();
    /** Falso se si sa già che manca lo zero Z per questa punta; in rete lo verifica CNCBridge all'avvio. */
    default boolean zeroZReady(String job, String tool) { return true; }
    void pause();
    void resume();
    void stop(String reason);
    void emergencyReset();
}
