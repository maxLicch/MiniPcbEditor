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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Descrittore di un tool MCP: metadati, JSON Schema degli argomenti e implementazione. */
public final class McpTool {

    /** Implementazione del tool. Viene invocata sull'Event Dispatch Thread di Swing. */
    public interface Handler {
        Object call(Map<String, Object> arguments) throws Exception;
    }

    /** Risultato immagine: viene emesso come content block di tipo "image". */
    public record Image(String base64Data, String mimeType) {}

    public final String name;
    public final String title;
    public final String description;
    public final Map<String, Object> inputSchema;
    public final boolean readOnly;
    public final Handler handler;

    public McpTool(String name, String title, String description,
                   Map<String, Object> inputSchema, boolean readOnly, Handler handler) {
        this.name        = name;
        this.title       = title;
        this.description = description;
        this.inputSchema = inputSchema;
        this.readOnly    = readOnly;
        this.handler     = handler;
    }

    /** Rappresentazione del tool per la risposta {@code tools/list}. */
    public Map<String, Object> toListEntry() {
        return Json.obj(
                "name", name,
                "title", title,
                "description", description,
                "inputSchema", inputSchema,
                "annotations", Json.obj(
                        "title", title,
                        "readOnlyHint", readOnly,
                        "destructiveHint", !readOnly,
                        "openWorldHint", false));
    }

    // ===== Helper per costruire i JSON Schema =====

    /** Schema oggetto con proprietà alternate nome/definizione; {@code required} elenca i campi obbligatori. */
    public static Map<String, Object> schema(List<String> required, Object... nameAndProperty) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (int i = 0; i + 1 < nameAndProperty.length; i += 2) {
            props.put(String.valueOf(nameAndProperty[i]), nameAndProperty[i + 1]);
        }
        Map<String, Object> s = Json.obj("type", "object", "properties", props);
        if (required != null && !required.isEmpty()) s.put("required", required);
        s.put("additionalProperties", Boolean.FALSE);
        return s;
    }

    public static Map<String, Object> noArgs() {
        return Json.obj("type", "object", "properties", new LinkedHashMap<String, Object>(),
                "additionalProperties", Boolean.FALSE);
    }

    public static Map<String, Object> num(String description) {
        return Json.obj("type", "number", "description", description);
    }

    public static Map<String, Object> integer(String description) {
        return Json.obj("type", "integer", "description", description);
    }

    public static Map<String, Object> text(String description) {
        return Json.obj("type", "string", "description", description);
    }

    public static Map<String, Object> flag(String description) {
        return Json.obj("type", "boolean", "description", description);
    }

    public static Map<String, Object> enumOf(String description, String... values) {
        return Json.obj("type", "string", "description", description, "enum", Json.arr((Object[]) values));
    }

    public static Map<String, Object> intArray(String description) {
        return Json.obj("type", "array", "description", description, "items", Json.obj("type", "integer"));
    }

    /** Array di punti {x, y} in millimetri. */
    public static Map<String, Object> pointArray(String description) {
        return Json.obj("type", "array", "description", description,
                "items", schema(List.of("x", "y"), "x", num("X (mm)"), "y", num("Y (mm)")));
    }
}
