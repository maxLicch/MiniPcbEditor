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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Messaggi del protocollo CNCBridge (campo {@code t} = tipo).
 * <pre>
 * bridge: hello {version, nonce}                 editor: auth {client, name, proof}
 * bridge: welcome {name, control, confirm}       oppure denied {reason}
 * editor: cmd {id, op, ...}                      bridge: reply {id, op, result, message}
 * editor: ping                                   bridge: state, settings, console, job, lines, role
 * </pre>
 * Il codice di accesso non viaggia mai: si dimostra di conoscerlo con un HMAC sul nonce. Il traffico non è cifrato,
 * quindi il collegamento è pensato per la rete locale.
 */
public final class BridgeProtocol {

    public static final int VERSION = 1;
    public static final int DEFAULT_PORT = 4210;
    /** Oltre questo silenzio l'altra parte è considerata persa. */
    public static final long SILENCE_MS = 5000;
    public static final long PING_MS = 1000;
    /** Jog continuo: il segnale "sto ancora premendo" arriva ogni KEEP, oltre LIMIT la macchina si ferma. */
    public static final long JOG_KEEP_MS = 80, JOG_LIMIT_MS = 300;

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private BridgeProtocol() {}

    public static String newToken() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    public static String newNonce() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    public static String proof(String token, String nonce, String client) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            String key = "cncbridge:" + token.trim().toUpperCase(java.util.Locale.ROOT);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((nonce + ":" + client).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
    }

    public static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    // ===== Job =====

    public static String digest(JobSpec j) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (JobSpec.Phase p : j.phases()) {
                d.update((p.name() + "\n" + p.tool() + "\n").getBytes(StandardCharsets.UTF_8));
                for (String l : p.lines()) d.update((l + "\n").getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(d.digest());
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
    }

    public static Map<String, Object> encode(JobSpec j) {
        List<Object> phases = new ArrayList<>();
        for (JobSpec.Phase p : j.phases())
            phases.add(Json.obj("name", p.name(), "tool", p.tool(), "lines", new ArrayList<Object>(p.lines())));
        return Json.obj("jobId", j.id(), "name", j.name(), "phases", phases, "sha256", digest(j));
    }

    public static JobSpec decodeSpec(Map<String, Object> m) {
        List<JobSpec.Phase> phases = new ArrayList<>();
        for (Object o : Json.asArr(m.get("phases"))) {
            Map<String, Object> p = Json.asObj(o);
            List<String> lines = new ArrayList<>();
            for (Object l : Json.asArr(p.get("lines"))) lines.add(String.valueOf(l));
            phases.add(new JobSpec.Phase(Json.str(p, "name", ""), Json.str(p, "tool", ""), List.copyOf(lines)));
        }
        return new JobSpec(Json.str(m, "jobId", ""), Json.str(m, "name", ""), List.copyOf(phases));
    }

    public static Map<String, Object> encode(CncMachine.Job j) {
        return Json.obj("jobId", j.id(), "name", j.name(), "state", j.state().name(), "done", j.done(), "total", j.total(),
                "phase", j.phase(), "phases", j.phases(), "phaseDone", j.phaseDone(), "phaseName", j.phaseName(),
                "tool", j.tool(), "zeroZ", j.zeroZDone(), "detail", j.detail());
    }

    public static CncMachine.Job decodeJob(Map<String, Object> m) {
        return new CncMachine.Job(Json.str(m, "jobId", ""), Json.str(m, "name", ""),
                CncMachine.JobState.valueOf(Json.str(m, "state", "NONE")), Json.integer(m, "done", 0),
                Json.integer(m, "total", 0), Json.integer(m, "phase", 0), Json.integer(m, "phases", 0),
                Json.integer(m, "phaseDone", 0), Json.str(m, "phaseName", ""), Json.str(m, "tool", ""),
                Json.bool(m, "zeroZ", false), Json.str(m, "detail", ""));
    }

    // ===== Stato =====

    public static Map<String, Object> encode(CncMachine.Status s) {
        return Json.obj("state", s.state(), "sub", s.sub(), "m", vector(s.machine()), "w", vector(s.work()),
                "feed", s.feed(), "rpm", s.rpm(), "fo", s.feedOvr(), "so", s.spindleOvr(), "pins", s.pins());
    }

    public static CncMachine.Status decodeStatus(Map<String, Object> m) {
        return new CncMachine.Status(Json.str(m, "state", "?"), Json.str(m, "sub", ""), vector(m.get("m")), vector(m.get("w")),
                Json.dbl(m, "feed", 0), Json.dbl(m, "rpm", 0), Json.integer(m, "fo", 100), Json.integer(m, "so", 100),
                Json.str(m, "pins", ""));
    }

    public static Map<String, Object> encode(Map<Integer, Double> settings) {
        Map<String, Object> m = Json.obj();
        settings.forEach((k, v) -> m.put(String.valueOf(k), v));
        return m;
    }

    public static Map<Integer, Double> decodeSettings(Map<String, Object> m) {
        Map<Integer, Double> out = new TreeMap<>();
        m.forEach((k, v) -> out.put(Integer.parseInt(k), ((Number) v).doubleValue()));
        return out;
    }

    private static List<Object> vector(double[] v) { return Json.arr(v[0], v[1], v[2]); }

    private static double[] vector(Object o) {
        List<Object> l = Json.asArr(o);
        return new double[]{((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue(), ((Number) l.get(2)).doubleValue()};
    }
}
