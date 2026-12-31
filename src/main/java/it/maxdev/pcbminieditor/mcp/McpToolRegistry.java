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

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Registro dei tool e delle risorse MCP. Ogni invocazione viene eseguita
 * sull'Event Dispatch Thread, perché tocca lo stato dell'editor Swing.
 */
public final class McpToolRegistry {

    /** Fornitore delle risorse MCP esposte dall'editor. */
    public interface ResourceProvider {
        List<Object> descriptors();
        List<Object> read(String uri) throws Exception;
    }

    private final Map<String, McpTool> tools = new LinkedHashMap<>();
    private final String           instructions;
    private final ResourceProvider resources;

    public McpToolRegistry(String instructions, ResourceProvider resources) {
        this.instructions = instructions;
        this.resources    = resources;
    }

    public void add(McpTool tool) { tools.put(tool.name, tool); }

    public Collection<McpTool> tools() { return tools.values(); }

    public String instructions() { return instructions; }

    public List<Object> resourceDescriptors() {
        return resources == null ? new ArrayList<>() : resources.descriptors();
    }

    public List<Object> readResource(String uri) throws Exception {
        if (resources == null) throw new McpHttpServer.McpException("No resource available");
        return onEdt(() -> resources.read(uri));
    }

    /** Esegue il tool e restituisce il payload {@code CallToolResult}. */
    public Map<String, Object> callTool(String name, Map<String, Object> arguments) throws Exception {
        McpTool tool = tools.get(name);
        if (tool == null) throw new McpHttpServer.McpException("Unknown tool: " + name);
        Map<String, Object> args = arguments == null ? new LinkedHashMap<>() : arguments;
        try {
            Object result = onEdt(() -> tool.handler.call(args));
            return successResult(result);
        } catch (Exception ex) {
            String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return Json.obj(
                    "content", Json.arr(Json.obj("type", "text", "text", "Error: " + message)),
                    "isError", Boolean.TRUE);
        }
    }

    private static Map<String, Object> successResult(Object result) {
        if (result instanceof McpTool.Image img) {
            return Json.obj("content", Json.arr(
                    Json.obj("type", "image", "data", img.base64Data(), "mimeType", img.mimeType())),
                    "isError", Boolean.FALSE);
        }
        if (result instanceof String s) {
            return Json.obj("content", Json.arr(Json.obj("type", "text", "text", s)),
                    "isError", Boolean.FALSE);
        }
        Object payload = result == null ? Json.obj("ok", Boolean.TRUE) : result;
        Map<String, Object> out = Json.obj(
                "content", Json.arr(Json.obj("type", "text", "text", Json.write(payload))),
                "isError", Boolean.FALSE);
        Map<String, Object> structured = Json.asObj(payload);
        if (structured != null) out.put("structuredContent", structured);
        return out;
    }

    // ===== Esecuzione sull'EDT =====

    private interface EdtCall<T> { T run() throws Exception; }

    private static <T> T onEdt(EdtCall<T> call) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) return call.run();
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try { result.set(call.run()); }
                catch (Exception ex) { failure.set(ex); }
            });
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ex;
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            throw cause instanceof Exception e ? e : new RuntimeException(cause);
        }
        if (failure.get() != null) throw failure.get();
        return result.get();
    }
}
