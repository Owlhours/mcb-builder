package mcbc.testhooks;

import mcbc.tactical.Log;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

/**
 * Test-only control hook for automated tests that drive a real client.
 *
 * <p>Inert unless the JVM is started with {@code -Dmcbc.testhooks=true}: the mod checks that
 * property once and only then loads this class (the property name is a compile-time constant, so the
 * check itself does not load it). When enabled it binds 127.0.0.1 on {@code mcbc.testhooks.port},
 * requires the bearer token from {@code mcbc.testhooks.tokenFile}, and serves:</p>
 * <ul>
 *   <li>{@code GET /state} - read-only state from every registered {@link HookRegistry} section;</li>
 *   <li>{@code GET /ui}, {@code POST /project} - window-pixel geometry so the harness can drive the
 *       real UI with real OS input (XTEST);</li>
 *   <li>test setup: {@code POST /chat} (a chat line or command as typed), {@code POST /blocks} (read-only
 *       block counts) and {@code POST /areatask} (an area executor run directly);</li>
 * </ul>
 * There is deliberately no endpoint that creates or changes area jobs: tests must use the real UI.
 * Every game-state access runs on the client thread; the HTTP thread only waits for it.
 */
public final class TestHooks {
    /** Enabling property; a constant so {@code Boolean.getBoolean(PROPERTY)} does not load this class. */
    public static final String PROPERTY = "mcbc.testhooks";
    static final long CLIENT_TIMEOUT_MS = 5_000;

    private static HookServer server;

    private TestHooks() {
    }

    /** Called once from addon initialization, only when {@link #PROPERTY} is true. */
    public static synchronized void start() {
        if (server != null) return;
        HookConfig config;
        try {
            config = HookConfig.from(System::getProperty, path -> {
                try {
                    return Files.readString(path, StandardCharsets.UTF_8);
                }
                catch (IOException unreadable) {
                    throw new UncheckedIOException(unreadable);
                }
            });
        }
        catch (IllegalArgumentException refused) {
            Log.LOG.error("mcb-client TEST HOOKS refused to start: {}", refused.getMessage());
            return;
        }
        GameStateProviders.registerDefaults();
        AreaTaskHook.install();
        HookServer candidate = new HookServer(config.token())
            .route("GET", "/state", body -> onClient(() -> HookServer.tree(HookRegistry.snapshot())))   // (made into JSON on the client thread: it holds the run's own live maps)
            .route("GET", "/ui", body -> onClient(UiGeometry::describe))
            .route("POST", "/project", body -> onClient(() -> UiGeometry.project(
                number(body, "x"), number(body, "y"), number(body, "z"))))
            .route("POST", "/chat", body -> onClient(() -> HookActions.chat(text(body, "text"))))
            .route("POST", "/blocks", body -> onClient(() -> HookActions.blocks(body)))
            .route("POST", "/quit", body -> onClient(() -> { net.minecraft.client.Minecraft.getInstance().stop(); return true; }))   // (as the window's close button)
            .route("POST", "/world", body -> onClient(() -> HookActions.world(text(body, "name"), text(body, "how").equals("leave"))))
            .route("POST", "/areatask", body -> onClient(() -> AreaTaskHook.command(body)))
            .route("GET", "/ping", body -> {
                Map<String, Object> pong = new LinkedHashMap<>();
                pong.put("ok", true);
                return pong;
            });
        try {
            candidate.start(config.port());
        }
        catch (IOException bindFailed) {
            Log.LOG.error("mcb-client TEST HOOKS could not bind 127.0.0.1:{}: {}", config.port(), bindFailed.getMessage());
            return;
        }
        server = candidate;
        Log.LOG.warn("mcb-client TEST HOOKS ENABLED on 127.0.0.1:{} (mcbc.testhooks=true). "
            + "Test/harness builds only; never enable on a real account.", config.port());
    }

    /** Runs {@code work} on the Minecraft client thread and waits a bounded time for its result. */
    static <T> T onClient(Supplier<T> work) throws Exception {
        CompletableFuture<T> future = Minecraft.getInstance().submit(work);
        try {
            return future.get(CLIENT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException slow) {
            future.cancel(false);
            throw slow;
        }
        catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            throw failed;
        }
    }

    static double number(JsonObject body, String name) {
        JsonElement value = body.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new HookServer.HookException(400, "number field '" + name + "' is required");
        }
        return value.getAsDouble();
    }

    static String text(JsonObject body, String name) {
        JsonElement value = body.get(name);
        if (value == null || !value.isJsonPrimitive()) {
            throw new HookServer.HookException(400, "string field '" + name + "' is required");
        }
        return value.getAsString();
    }
}
