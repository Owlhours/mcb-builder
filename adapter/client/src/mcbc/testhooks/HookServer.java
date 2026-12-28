package mcbc.testhooks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

/**
 * Loopback-only JSON endpoint with bearer-token authentication. It knows nothing about Minecraft:
 * each route's handler decides what it reads (and must hop to the client thread itself), which keeps
 * the transport testable headlessly.
 */
final class HookServer {
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    /** A route body; returns any Gson-serializable value (maps, lists, strings, numbers). */
    interface Handler {
        Object handle(JsonObject body) throws Exception;
    }

    /** A handler failure that maps to a specific HTTP status instead of 500. */
    static final class HookException extends RuntimeException {
        final int status;

        HookException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private record Route(String method, Handler handler) {
    }

    private final String token;
    private final Map<String, Route> routes = new LinkedHashMap<>();
    private HttpServer server;
    private ExecutorService executor;

    HookServer(String token) {
        this.token = token;
    }

    HookServer route(String method, String path, Handler handler) {
        routes.put(path, new Route(method, handler));
        return this;
    }

    /** Binds 127.0.0.1 only; never a wildcard or external interface. */
    void start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
        server.createContext("/", this::exchange);
        executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "mcbc-testhooks-http");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    void stop() {
        if (server != null) server.stop(0);
        if (executor != null) executor.shutdownNow();
    }

    private void exchange(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!HookAuth.authorized(exchange.getRequestHeaders().getFirst("Authorization"), token)) {
                respond(exchange, 401, error("missing or wrong bearer token"));
                return;
            }
            Route route = routes.get(exchange.getRequestURI().getPath());
            if (route == null) {
                respond(exchange, 404, error("no such endpoint " + exchange.getRequestURI().getPath()));
                return;
            }
            if (!route.method().equals(exchange.getRequestMethod())) {
                respond(exchange, 405, error("use " + route.method()));
                return;
            }
            JsonObject body;
            try {
                body = parse(exchange.getRequestBody());
            }
            catch (JsonParseException | IllegalStateException | IOException bad) {
                respond(exchange, 400, error("body must be a JSON object: " + bad.getMessage()));
                return;
            }
            try {
                respond(exchange, 200, route.handler().handle(body));
            }
            catch (HookException refused) {
                respond(exchange, refused.status, error(refused.getMessage()));
            }
            catch (TimeoutException slow) {
                respond(exchange, 503, error("client thread did not answer in time"));
            }
            catch (Exception failure) {
                respond(exchange, 500, error(failure.getClass().getSimpleName() + ": " + failure.getMessage()));
            }
        }
    }

    /** The value as it is now: what changes later, on another thread, is no part of it. */
    static com.google.gson.JsonElement tree(Object value) { return GSON.toJsonTree(value); }

    private static JsonObject parse(InputStream in) throws IOException {
        byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) throw new IOException("body over " + MAX_BODY_BYTES + " bytes");
        String text = new String(bytes, StandardCharsets.UTF_8).trim();
        if (text.isEmpty()) return new JsonObject();
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("error", message);
        return json;
    }

    private static void respond(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] bytes = GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
