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
package it.maxdev.pcbminieditor.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser/serializzatore JSON minimale, senza dipendenze esterne.
 * Modello: Map&lt;String,Object&gt;, List&lt;Object&gt;, String, Double, Boolean, null.
 */
public final class Json {

    private Json() {}

    // ===== Costruzione =====

    /** Crea un oggetto JSON da coppie chiave/valore alternate. */
    public static Map<String, Object> obj(Object... keyValuePairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValuePairs.length; i += 2) {
            map.put(String.valueOf(keyValuePairs[i]), keyValuePairs[i + 1]);
        }
        return map;
    }

    public static List<Object> arr(Object... items) {
        List<Object> list = new ArrayList<>();
        for (Object item : items) list.add(item);
        return list;
    }

    // ===== Serializzazione =====

    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        writeValue(sb, value);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, Object value) {
        if (value == null) { sb.append("null"); return; }
        if (value instanceof String s) { writeString(sb, s); return; }
        if (value instanceof Boolean b) { sb.append(b ? "true" : "false"); return; }
        if (value instanceof Number n) { sb.append(writeNumber(n)); return; }
        if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                writeValue(sb, entry.getValue());
            }
            sb.append('}');
            return;
        }
        if (value instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object item : it) {
                if (!first) sb.append(',');
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
            return;
        }
        if (value instanceof double[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(writeNumber(a[i])); }
            sb.append(']');
            return;
        }
        if (value instanceof int[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(a[i]); }
            sb.append(']');
            return;
        }
        if (value instanceof Object[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); writeValue(sb, a[i]); }
            sb.append(']');
            return;
        }
        if (value instanceof Enum<?> e) { writeString(sb, e.name()); return; }
        writeString(sb, String.valueOf(value));
    }

    private static String writeNumber(Number n) {
        double d = n.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) return "null";
        if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
            return String.valueOf(n.longValue());
        }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20 || (c >= 0x7f && c <= 0x9f)) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // ===== Parsing =====

    public static Object parse(String text) {
        Parser p = new Parser(text);
        p.skipWs();
        Object value = p.readValue();
        p.skipWs();
        if (p.pos < p.src.length()) throw new IllegalArgumentException("JSON: extra characters at offset " + p.pos);
        return value;
    }

    private static final class Parser {
        final String src;
        int pos;

        Parser(String src) { this.src = src; }

        void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        Object readValue() {
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("JSON: unexpected end of input");
            char c = src.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default  -> readNumber();
            };
        }

        Object readLiteral(String literal, Object value) {
            if (!src.startsWith(literal, pos)) throw new IllegalArgumentException("JSON: invalid token at offset " + pos);
            pos += literal.length();
            return value;
        }

        Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWs();
            if (pos < src.length() && src.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWs();
                String key = readString();
                skipWs();
                expect(':');
                map.put(key, readValue());
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("JSON: unclosed object");
                char c = src.charAt(pos++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("JSON: expected ',' or '}' at offset " + (pos - 1));
            }
        }

        List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWs();
            if (pos < src.length() && src.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(readValue());
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("JSON: unclosed array");
                char c = src.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("JSON: expected ',' or ']' at offset " + (pos - 1));
            }
        }

        String readString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= src.length()) throw new IllegalArgumentException("JSON: unclosed string");
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c != '\\') { sb.append(c); continue; }
                if (pos >= src.length()) throw new IllegalArgumentException("JSON: incomplete escape");
                char e = src.charAt(pos++);
                switch (e) {
                    case '"'  -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/'  -> sb.append('/');
                    case 'b'  -> sb.append('\b');
                    case 'f'  -> sb.append('\f');
                    case 'n'  -> sb.append('\n');
                    case 'r'  -> sb.append('\r');
                    case 't'  -> sb.append('\t');
                    case 'u'  -> { sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16)); pos += 4; }
                    default   -> throw new IllegalArgumentException("JSON: invalid escape");
                }
            }
        }

        Double readNumber() {
            int start = pos;
            if (pos < src.length() && (src.charAt(pos) == '-' || src.charAt(pos) == '+')) pos++;
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') pos++;
                else break;
            }
            if (start == pos) throw new IllegalArgumentException("JSON: invalid number at offset " + start);
            return Double.valueOf(src.substring(start, pos));
        }

        void expect(char c) {
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != c)
                throw new IllegalArgumentException("JSON: expected '" + c + "' at offset " + pos);
            pos++;
        }
    }

    // ===== Accessori =====

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArr(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static boolean has(Map<String, Object> map, String key) {
        return map != null && map.get(key) != null;
    }

    public static String str(Map<String, Object> map, String key, String def) {
        Object v = map == null ? null : map.get(key);
        if (v == null) return def;
        if (v instanceof String s) return s;
        return String.valueOf(v);
    }

    public static double dbl(Map<String, Object> map, String key, double def) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) { try { return Double.parseDouble(s.trim()); } catch (Exception ignored) { return def; } }
        return def;
    }

    public static int integer(Map<String, Object> map, String key, int def) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number n) return (int) Math.round(n.doubleValue());
        if (v instanceof String s) { try { return (int) Math.round(Double.parseDouble(s.trim())); } catch (Exception ignored) { return def; } }
        return def;
    }

    public static boolean bool(Map<String, Object> map, String key, boolean def) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s.trim());
        if (v instanceof Number n) return n.doubleValue() != 0.0;
        return def;
    }

    /** Legge una lista di interi (accetta anche un singolo numero). */
    public static List<Integer> intList(Map<String, Object> map, String key) {
        List<Integer> out = new ArrayList<>();
        Object v = map == null ? null : map.get(key);
        if (v == null) return out;
        if (v instanceof Number n) { out.add((int) Math.round(n.doubleValue())); return out; }
        List<Object> list = asArr(v);
        if (list == null) return out;
        for (Object item : list) {
            if (item instanceof Number n) out.add((int) Math.round(n.doubleValue()));
            else if (item instanceof String s) {
                try { out.add((int) Math.round(Double.parseDouble(s.trim()))); } catch (Exception ignored) { }
            }
        }
        return out;
    }
}
