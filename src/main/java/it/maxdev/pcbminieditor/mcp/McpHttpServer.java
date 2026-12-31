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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * Server MCP con transport "Streamable HTTP" (JSON-RPC 2.0 su POST /mcp).
 * Ascolta solo su loopback; opzionalmente protetto da un token nell'header
 * {@code Authorization: Bearer &lt;token&gt;} oppure {@code X-MCP-Token}.
 */
public final class McpHttpServer {

    public static final String  PROTOCOL_VERSION = "2025-06-18";
    public static final String  SERVER_NAME      = "minipcbeditor";
    public static final String  SERVER_VERSION   = it.maxdev.pcbminieditor.util.AppInfo.version();
    public static final String  ENDPOINT_PATH    = "/mcp";
    public static final int     DEFAULT_PORT     = 8765;

    private static final int PARSE_ERROR      = -32700;
    private static final int INVALID_REQUEST  = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS   = -32602;
    private static final int INTERNAL_ERROR   = -32603;

    private final McpToolRegistry registry;
    private final String          token;

    private HttpServer       httpServer;
    private volatile int     port;
    private volatile String  sessionId;
    private volatile boolean initialized;
    private volatile String  lastActivity = "-";

    public McpHttpServer(McpToolRegistry registry, String token) {
        this.registry = registry;
        this.token    = (token == null || token.isBlank()) ? null : token.trim();
    }

    // ===== Ciclo di vita =====

    public synchronized void start(int requestedPort) throws IOException {
        if (httpServer != null) return;
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        httpServer = HttpServer.create(new InetSocketAddress(loopback, requestedPort), 0);
        httpServer.createContext(ENDPOINT_PATH, this::handle);
        httpServer.setExecutor(Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "mcp-http");
            t.setDaemon(true);
            return t;
        }));
        httpServer.start();
        port = httpServer.getAddress().getPort();
        initialized = false;
        sessionId = null;
    }

    public synchronized void stop() {
        if (httpServer == null) return;
        httpServer.stop(0);
        httpServer = null;
        initialized = false;
        sessionId = null;
    }

    public boolean isRunning()     { return httpServer != null; }
    public int     getPort()       { return port; }
    public boolean isInitialized() { return initialized; }
    public String  getLastActivity() { return lastActivity; }
    public boolean hasToken()      { return token != null; }
    public String  getToken()      { return token; }

    public String getEndpointUrl() { return "http://127.0.0.1:" + port + ENDPOINT_PATH; }

    // ===== Handler HTTP =====

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equalsIgnoreCase(method)) { respondEmpty(exchange, 204); return; }
            if (!isAuthorized(exchange)) {
                respondText(exchange, 401, "application/json",
                        Json.write(rpcError(null, INVALID_REQUEST, "MCP token invalid or missing")));
                return;
            }
            if ("GET".equalsIgnoreCase(method)) {
                // Nessuno stream SSE lato server: il client deve usare POST.
                respondText(exchange, 405, "text/plain", "MCP: use POST on " + ENDPOINT_PATH);
                return;
            }
            if ("DELETE".equalsIgnoreCase(method)) {
                initialized = false;
                sessionId = null;
                respondEmpty(exchange, 204);
                return;
            }
            if (!"POST".equalsIgnoreCase(method)) { respondEmpty(exchange, 405); return; }

            String body = readBody(exchange);
            Object parsed;
            try {
                parsed = Json.parse(body);
            } catch (Exception ex) {
                respondText(exchange, 400, "application/json",
                        Json.write(rpcError(null, PARSE_ERROR, "Invalid JSON: " + ex.getMessage())));
                return;
            }

            List<Object> responses = new ArrayList<>();
            List<Object> batch = Json.asArr(parsed);
            if (batch != null) {
                for (Object item : batch) {
                    Object r = dispatch(Json.asObj(item));
                    if (r != null) responses.add(r);
                }
            } else {
                Object r = dispatch(Json.asObj(parsed));
                if (r != null) responses.add(r);
            }

            if (responses.isEmpty()) { respondEmpty(exchange, 202); return; }
            Object payload = (batch != null) ? responses : responses.get(0);
            if (sessionId != null) exchange.getResponseHeaders().set("Mcp-Session-Id", sessionId);
            respondText(exchange, 200, "application/json", Json.write(payload));
        } catch (Exception ex) {
            try {
                respondText(exchange, 500, "application/json",
                        Json.write(rpcError(null, INTERNAL_ERROR, String.valueOf(ex.getMessage()))));
            } catch (IOException ignored) { }
        } finally {
            exchange.close();
        }
    }

    private boolean isAuthorized(HttpExchange exchange) {
        if (token == null) return true;
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)
                && token.equals(auth.substring(7).trim())) return true;
        return token.equals(exchange.getRequestHeaders().getFirst("X-MCP-Token"));
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void respondText(HttpExchange exchange, int status, String contentType, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private static void respondEmpty(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
    }

    // ===== Dispatch JSON-RPC =====

    /** Restituisce la risposta JSON-RPC, oppure {@code null} per le notifiche. */
    private Object dispatch(Map<String, Object> request) {
        if (request == null) return rpcError(null, INVALID_REQUEST, "Invalid JSON-RPC message");
        Object id = request.get("id");
        String method = Json.str(request, "method", null);
        if (method == null) return null; // risposta del client: ignorata
        Map<String, Object> params = Json.asObj(request.get("params"));
        lastActivity = method;

        boolean isNotification = !request.containsKey("id");
        try {
            Object result = invoke(method, params);
            if (result == NO_RESPONSE || isNotification) return null;
            return Json.obj("jsonrpc", "2.0", "id", id, "result", result);
        } catch (McpException ex) {
            if (isNotification) return null;
            return rpcError(id, ex.code, ex.getMessage());
        } catch (Exception ex) {
            if (isNotification) return null;
            return rpcError(id, INTERNAL_ERROR, String.valueOf(ex.getMessage()));
        }
    }

    private static final Object NO_RESPONSE = new Object();

    private Object invoke(String method, Map<String, Object> params) throws Exception {
        switch (method) {
            case "initialize" -> {
                sessionId = UUID.randomUUID().toString();
                String requested = Json.str(params, "protocolVersion", PROTOCOL_VERSION);
                return Json.obj(
                        "protocolVersion", requested.compareTo(PROTOCOL_VERSION) <= 0 ? requested : PROTOCOL_VERSION,
                        "capabilities", Json.obj(
                                "tools", Json.obj("listChanged", Boolean.FALSE),
                                "resources", Json.obj("listChanged", Boolean.FALSE, "subscribe", Boolean.FALSE)),
                        "serverInfo", Json.obj("name", SERVER_NAME, "title", "MiniPcbEditor",
                                "version", SERVER_VERSION),
                        "instructions", registry.instructions());
            }
            case "notifications/initialized" -> { initialized = true; return NO_RESPONSE; }
            case "ping" -> { return Json.obj(); }
            case "tools/list" -> {
                List<Object> tools = new ArrayList<>();
                for (McpTool t : registry.tools()) tools.add(t.toListEntry());
                return Json.obj("tools", tools);
            }
            case "tools/call" -> {
                String name = Json.str(params, "name", null);
                if (name == null) throw new McpException(INVALID_PARAMS, "Missing parameter 'name'");
                Map<String, Object> args = Json.asObj(params == null ? null : params.get("arguments"));
                return registry.callTool(name, args);
            }
            case "resources/list" -> { return Json.obj("resources", registry.resourceDescriptors()); }
            case "resources/read" -> {
                String uri = Json.str(params, "uri", null);
                if (uri == null) throw new McpException(INVALID_PARAMS, "Missing parameter 'uri'");
                return Json.obj("contents", registry.readResource(uri));
            }
            case "resources/templates/list" -> { return Json.obj("resourceTemplates", new ArrayList<>()); }
            case "prompts/list" -> { return Json.obj("prompts", new ArrayList<>()); }
            case "logging/setLevel" -> { return Json.obj(); }
            default -> {
                if (method.startsWith("notifications/")) return NO_RESPONSE;
                throw new McpException(METHOD_NOT_FOUND, "Unsupported method: " + method);
            }
        }
    }

    private static Map<String, Object> rpcError(Object id, int code, String message) {
        return Json.obj("jsonrpc", "2.0", "id", id,
                "error", Json.obj("code", code, "message", message == null ? "Error" : message));
    }

    /** Errore JSON-RPC con codice esplicito. */
    public static final class McpException extends Exception {
        public final int code;
        public McpException(int code, String message) { super(message); this.code = code; }
        public McpException(String message) { this(INVALID_PARAMS, message); }
    }
}
