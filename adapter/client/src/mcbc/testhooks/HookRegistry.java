package mcbc.testhooks;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Named read-only state sections for {@code GET /state}. Later phases add a section by registering a
 * provider (for example storage or schedules) instead of editing one monolithic dump. Providers run
 * on the client thread; one failing section is reported in place and never hides the others.
 */
public final class HookRegistry {
    private static final Map<String, Supplier<Object>> PROVIDERS = new LinkedHashMap<>();

    private HookRegistry() {
    }

    public static synchronized void register(String section, Supplier<Object> provider) {
        PROVIDERS.put(section, provider);
    }

    static synchronized Map<String, Object> snapshot() {
        Map<String, Object> state = new LinkedHashMap<>();
        for (Map.Entry<String, Supplier<Object>> entry : PROVIDERS.entrySet()) {
            try {
                state.put(entry.getKey(), entry.getValue().get());
            }
            catch (RuntimeException failure) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("error", failure.getClass().getSimpleName() + ": " + failure.getMessage());
                state.put(entry.getKey(), error);
            }
        }
        return state;
    }

    /** Tests only: start from an empty registry. */
    static synchronized void clear() {
        PROVIDERS.clear();
    }
}
