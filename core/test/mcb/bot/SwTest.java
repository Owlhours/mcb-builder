package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The switch defaults ({@link Sw}): how a set variable, "off" and MCB_STOCK combine with the baked-in defaults, the
 *  owner's decided defaults, and that every default is read through Sw.env (a default read with System.getenv, or
 *  under a misspelt name, would silently do nothing). */
class SwTest {
    @Test void setValueWinsOverDefault() {
        assertEquals("1", Sw.resolve("MCB_GAP", null, false));          // default on
        assertEquals("2", Sw.resolve("MCB_GAP", "2", false));           // a set value wins
        assertEquals("7", Sw.resolve("MCB_EG_SF2", "7", false));
        assertEquals("5", Sw.resolve("MCB_EG_SF2", null, false));
    }

    @Test void offTurnsOneOff() {
        assertNull(Sw.resolve("MCB_ANYFACE", "off", false));
        assertNull(Sw.resolve("MCB_ANYFACE", "off", true));
        assertNull(Sw.resolve("MCB_NOT_A_SWITCH", "off", false));
        // only the exact word: anything else set is a value
        assertEquals("OFF", Sw.resolve("MCB_ANYFACE", "OFF", false));
        assertEquals("0", Sw.resolve("MCB_ANYFACE", "0", false));
    }

    @Test void stockDropsEveryDefaultButNotWhatIsSet() {
        for (String k : Sw.DEFAULTS.keySet()) {
            assertNull(Sw.resolve(k, null, true), k);
            assertEquals("x", Sw.resolve(k, "x", true), k);
        }
    }

    @Test void unsetSwitchWithoutDefaultIsOff() {
        assertNull(Sw.resolve("MCB_FASTUNDO", null, false));
        assertNull(Sw.resolve("MCB_NOT_A_SWITCH", null, false));
    }

    /** Owner decisions 2026-12-04 (micro-SUMMARY): ANYFACE, ATTACHFIRST and GAP on; FASTUNDO, ONMOVE and the descent
     *  moves off; int2's defaults (2026-12-06, int2 REPORT). A change here is a change of the bot's defaults: update the test with the owner's decision. */
    @Test void ownerDefaults() {
        for (String on : new String[] {"MCB_ANYFACE", "MCB_ATTACHFIRST", "MCB_GAP", "MCB_HANGGUARD", "MCB_STEPOFF",
                "MCB_ROPESTAY", "MCB_SAFEUNDO", "MCB_CLIMBSWEEP", "MCB_MINEFIX", "MCB_NO_TAKEBACK",
                // int2 (2026-12-06): CATCH on by measurement, the deaths fixes (client only), the hugefix supply upkeep
                // (finite supply only), CLIMBH=12 scoped to the capped depot
                "MCB_CATCH", "MCB_SAFEPUSH", "MCB_EDGEGUARD", "MCB_BOUND", "MCB_QUARRY", "MCB_UNDOPICK", "MCB_CLIMBH_SCOPE"})
            assertNotNull(Sw.resolve(on, null, false), on + " should be on by default");
        for (String off : new String[] {"MCB_FASTUNDO", "MCB_ONMOVE", "MCB_TBRIDGE", "MCB_RIDE", "MCB_SLIDE", "MCB_EG_HOPE",
                "MCB_ANYLAST", "MCB_RECYCLE", "MCB_ROPESEAL", "MCB_COLREUSE", "MCB_REACHDOWN",
                "MCB_ROPEROOF", "MCB_FALLGUARD", "MCB_FUTILE", "MCB_STARVE"})
            assertNull(Sw.resolve(off, null, false), off + " should be off by default");
        assertEquals("12", Sw.resolve("MCB_CLIMBH", null, false));
        // default3 (owner 12-08, "Make it default now"): survival3's recommended survival set
        for (String on : new String[] {"MCB_STRAYBOX", "MCB_LAVAGUARD", "MCB_SNOWGUARD", "MCB_SWIM", "MCB_CLEARSTOCK",
                "MCB_FLOODSEAL", "MCB_CELLCLEAR", "MCB_FIGHT", "MCB_TILL", "MCB_HARVEST", "MCB_GRASSDIRT"})
            assertNotNull(Sw.resolve(on, null, false), on + " should be on by default");
        assertNull(Sw.resolve("MCB_ROPENIGHT", null, false), "MCB_ROPENIGHT stays off (owner 12-08)");
        assertEquals("last", Sw.resolve("MCB_SNOWDIG", null, false));
        assertEquals("3%,1", Sw.resolve("MCB_SURV_SLACK", null, false));
        assertEquals("18", Sw.resolve("MCB_EAT_HP", null, false));
        assertEquals("4", Sw.resolve("MCB_LEVEL", null, false));
        // ... in a survival world only: elsewhere (depot, client) they stay off unless set, and set they act everywhere
        for (String k : Sw.SURVIVAL_ONLY) {
            assertNotNull(Sw.DEFAULTS.get(k), k);
            assertNull(Sw.resolve(k, null, false, false), k + " is survival-only");
            assertEquals("1", Sw.resolve(k, "1", false, false), k);
        }
        for (String k : new String[] {"MCB_EAT", "MCB_TOOLS", "MCB_HUTNIGHT", "MCB_RECOVER", "MCB_SILK", "MCB_ANYFACE"})
            assertNotNull(Sw.resolve(k, null, false, false), k + " stays on outside survival");
        // and each one still turns off (MCB_X=off) or with MCB_STOCK=1
        assertNull(Sw.resolve("MCB_FIGHT", "off", false));
        assertNull(Sw.resolve("MCB_LEVEL", null, true));
    }

    @Test void defaultsAreWellFormed() {
        for (var e : Sw.DEFAULTS.entrySet()) {
            assertTrue(e.getKey().matches("MCB_[A-Z0-9_]+"), e.getKey());
            assertFalse(e.getValue().isEmpty() || "off".equals(e.getValue()), e.getKey());
        }
        // the numeric ones are parsed with Integer.parseInt when the class loads: a bad value would stop the bot
        for (String k : new String[] {"MCB_EG_SF2", "MCB_ATTACH_PEN", "MCB_ATTACH_MINH", "MCB_CLIMBH", "MCB_LEVEL"})
            Integer.parseInt(Sw.DEFAULTS.get(k));
        Double.parseDouble(Sw.DEFAULTS.get("MCB_EAT_HP"));
    }

    @Test void everyDefaultIsReadThroughSwEnv() throws IOException {
        // core and the adapters (a survival-only switch such as MCB_RECOVER is read in adapter/headless and adapter/server)
        List<Path> roots = new ArrayList<>(List.of(Path.of("core/src")));
        if (!Files.isDirectory(roots.get(0))) return;   // (run from somewhere other than the repository root: nothing to scan)
        if (Files.isDirectory(Path.of("adapter/src"))) roots.add(Path.of("adapter/src"));   // shared adapter code (BlockFacts: MCB_SNOWGUARD)
        if (Files.isDirectory(Path.of("adapter")))
            try (Stream<Path> ads = Files.list(Path.of("adapter"))) { ads.map(a -> a.resolve("src")).filter(Files::isDirectory).forEach(roots::add); }
        StringBuilder all = new StringBuilder();
        for (Path src : roots)
            try (Stream<Path> files = Files.walk(src)) {
                for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java") && !f.endsWith("Sw.java"))::iterator)
                    all.append(Files.readString(p)).append('\n');
            }
        String text = all.toString();
        List<String> unread = new ArrayList<>(), bypassed = new ArrayList<>();
        for (String k : Sw.DEFAULTS.keySet()) {
            if (!text.contains('"' + k + '"')) unread.add(k);
            if (text.contains("System.getenv(\"" + k + "\")") || text.contains("getOrDefault(\"" + k + "\"")) bypassed.add(k);
        }
        assertTrue(unread.isEmpty(), "defaults that no code reads: " + unread);
        assertTrue(bypassed.isEmpty(), "defaults read past Sw.env (the default never applies): " + bypassed);
    }
}
