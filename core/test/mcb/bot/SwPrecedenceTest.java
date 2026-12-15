package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Default switch table sanity and STOCK-override consistency. */
class SwPrecedenceTest {

    @Test void defaultsMapIsPresentAndPopulated() {
        assertNotNull(Sw.DEFAULTS);
        assertFalse(Sw.DEFAULTS.isEmpty(), "Sw.DEFAULTS should contain baked-in defaults");
    }

    @Test void defaultKeysAreMcbPrefixedNames() {
        assertNotNull(Sw.DEFAULTS);
        for (String key : Sw.DEFAULTS.keySet()) {
            assertNotNull(key);
            assertTrue(key.startsWith("MCB_"), key);
            assertTrue(key.matches("MCB_[A-Z0-9_]+"), key);
            assertTrue(key.length() > "MCB_".length(), key);
        }
    }

    @Test void defaultValuesArePresentAndNotOffMarkers() {
        assertNotNull(Sw.DEFAULTS);
        for (Map.Entry<String, String> entry : Sw.DEFAULTS.entrySet()) {
            String value = entry.getValue();
            assertNotNull(value, entry.getKey());
            String trimmed = value.trim();
            assertFalse(trimmed.isEmpty(), entry.getKey());
            assertFalse("off".equalsIgnoreCase(trimmed), entry.getKey());
        }
    }

    @Test void stockFlagMatchesMcbStockPresence() {
        boolean stockEnvPresent = System.getenv("MCB_STOCK") != null;
        assertEquals(stockEnvPresent, Sw.STOCK, "STOCK should follow MCB_STOCK presence");
    }
}
