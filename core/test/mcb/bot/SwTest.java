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
        assertEquals("1", Sw.resolve("MCB_ANYFACE", null, false));      // default on
        assertEquals("2", Sw.resolve("MCB_ANYFACE", "2", false));       // a set value wins
        assertEquals("7", Sw.resolve("MCB_CLIMBH", "7", false));
        assertEquals("12", Sw.resolve("MCB_CLIMBH", null, false));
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

    /** The hold in running water is on in every world and can be turned off (WaterHold asks for != null). */
    @Test void waterHoldCanBeTurnedOff() {
        assertNotNull(Sw.resolveClient("MCB_WATERHOLD", null, false)); assertNotNull(Sw.resolveClientSurvival("MCB_WATERHOLD", null, false));
        assertNull(Sw.resolveClient("MCB_WATERHOLD", "off", false)); assertNull(Sw.resolveClientSurvival("MCB_WATERHOLD", "off", false));
    }

    /** Owner decisions 2026-12-04 (micro-SUMMARY): ANYFACE and ATTACHFIRST on, FASTUNDO off; int2's defaults
     *  (2026-12-06, int2 REPORT) and int3's (2026-12-07, int3 REPORT). A change here is a change of the bot's defaults:
     *  update the test with the owner's decision. */
    @Test void ownerDefaults() {
        for (String on : new String[] {"MCB_ANYFACE", "MCB_ATTACHFIRST", "MCB_CATCH", "MCB_SAFEPUSH", "MCB_CLIMBH_SCOPE",
                "MCB_EAT", "MCB_TOOLS", "MCB_HUTNIGHT", "MCB_RECOVER", "MCB_RECOVER_WAIT",
                // reach (2026-12-08): stand on hoppers, finish cells started in passing, seal check after landing
                "MCB_HOPPERFLOOR", "MCB_SWEEPBACK", "MCB_SEALGROUND"})
            assertNotNull(Sw.resolve(on, null, false), on + " should be on by default");
        for (String off : new String[] {"MCB_FASTUNDO", "MCB_SHULKER", "MCB_FLEE", "MCB_ROPENIGHT",
                // reach (2026-12-08): AIMX cost a dev130 build in the capped depot; LOWCOL and HELPEARLY gave nothing
                "MCB_AIMX", "MCB_LOWCOL", "MCB_HELPEARLY"})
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
        assertEquals("1", Sw.resolve("MCB_EATROUTE", null, false));    // (proven improvements are on)
        assertEquals("1", Sw.resolve("MCB_SANDFLOOR", null, false));
        assertEquals("1", Sw.resolve("MCB_BREATHE", null, false));
        assertNull(Sw.resolve("MCB_ENDDOWN", null, false), "MCB_ENDDOWN stays off (owner 12-14)");
        // owner 12-13: the catch fix, on by default everywhere; =off and MCB_STOCK turn it off
        for (String k : new String[] {"MCB_CATCHSIDE", "MCB_BLOCKDOWN", "MCB_EXACTSELF"}) {   // (+ EXACTSELF: owner 12-14)
            assertEquals("1", Sw.resolve(k, null, false), k);
            assertNull(Sw.resolve(k, "off", false), k + "=off");
            assertNull(Sw.resolve(k, null, true), k + " with MCB_STOCK");
        }
        // owner 12-12 ("Yes, on in survival"): PUTSPARE on in a survival world, off in depot/client, =off turns it off
        assertEquals("1", Sw.resolve("MCB_PUTSPARE", null, false, true));
        assertNull(Sw.resolve("MCB_PUTSPARE", null, false, false));
        assertNull(Sw.resolve("MCB_PUTSPARE", "off", false, true));
        // ... in a survival world only: elsewhere (depot, client) they stay off unless set, and set they act everywhere
        for (String k : Sw.SURVIVAL_ONLY) {
            assertNotNull(Sw.DEFAULTS.get(k), k);
            assertNull(Sw.resolve(k, null, false, false), k + " is survival-only");
            assertEquals("1", Sw.resolve(k, "1", false, false), k);
        }
        for (String k : new String[] {"MCB_EAT", "MCB_TOOLS", "MCB_HUTNIGHT", "MCB_RECOVER", "MCB_ANYFACE"})
            assertNotNull(Sw.resolve(k, null, false, false), k + " stays on outside survival");
        // and each one still turns off (MCB_X=off) or with MCB_STOCK=1
        assertNull(Sw.resolve("MCB_FIGHT", "off", false));
        assertNull(Sw.resolve("MCB_LEVEL", null, true));
        // reach (2026-12-08): free look on (the owner's answer of 12-07: allowed on 9b9t), pistons only after the end game
        assertEquals("5", Sw.resolve("MCB_FREELOOK", null, false));
        // MCB_FLUIDS on in every env (it was off until the bot no longer drowned in its own water)
        assertEquals("1", Sw.resolve("MCB_FLUIDS", null, false, false));
        assertEquals("1", Sw.resolve("MCB_FLUIDS", null, false, true));
        assertEquals("1", Sw.resolve("MCB_FLUIDS", "1", false, true));
        assertNull(Sw.resolve("MCB_FLUIDS", "off", false));
        assertNull(Sw.resolve("MCB_FLUIDS", null, true));
        for (String off : new String[] {"MCB_FLUIDJUDGE", "MCB_PASSFULL", "MCB_FLUIDS_EARLY", "MCB_FLUIDS_STRICT"})
            assertNull(Sw.resolve(off, null, false), off + " should be off by default");
    }

    /** A client world takes only the placing into water of MCB_FLOODSEAL (value `place`), and no other
     *  survival-only switch beyond the six of CLIENT_TOO: which more it should have is an open question. */
    @Test void clientDefaults() {
        assertEquals("place", Sw.resolveClient("MCB_FLOODSEAL", null, false));
        assertNull(Sw.resolveClient("MCB_FLOODSEAL", "off", false));
        assertNull(Sw.resolveClient("MCB_FLOODSEAL", null, true));
        assertEquals("1", Sw.resolveClient("MCB_FLOODSEAL", "1", false));   // (set: the whole switch, as before)
        assertEquals("1", Sw.resolve("MCB_FLOODSEAL", null, false, true));   // survival keeps all of it
        for (String k : Sw.SURVIVAL_ONLY) {
            if (Sw.CLIENT_DEFAULTS.containsKey(k)) continue;
            assertEquals(Sw.CLIENT_TOO.contains(k) ? Sw.DEFAULTS.get(k) : null, Sw.resolveClient(k, null, false), k);
        }
        assertEquals(6, Sw.CLIENT_TOO.size());
        // MCB_HOTFLOOR, MCB_DECAYSTAND: on in the client mod, with -Dmcbc.berryHurt.
        assertEquals(java.util.Set.of("MCB_FLOODSEAL", "MCB_TOOLWORK", "MCB_GRASSDIRT", "MCB_HOTFLOOR", "MCB_DECAYSTAND", "MCB_CELLCLEAR", "MCB_LEFTPAIR"), Sw.CLIENT_DEFAULTS.keySet());
        assertEquals("1", Sw.resolveClient("MCB_TOOLWORK", null, false));   // (the client uses both only for builds that ask for it)
        assertNull(Sw.resolveClient("MCB_TOOLWORK", "off", false));
        assertNull(Sw.resolve("MCB_TOOLWORK", null, false, true));   // survival has MCB_TILL
        assertNull(Sw.resolveClient("MCB_TILL", null, false));
        assertNotNull(Sw.resolveClient("MCB_ANYFACE", null, false));
    }

    /** BigSet: the defaults of a client world only, each set or turned off by its own name; every name in it is one the code knows. */
    @Test void bigSet() {
        for (var e : BigSet.VALUES.entrySet()) {
            String n = e.getKey();
            assertEquals(e.getValue(), Sw.resolveClient(n, null, false), n);
            assertEquals(e.getValue(), Sw.resolveClientSurvival(n, null, false), n);
            assertNull(Sw.resolveClient(n, "off", false), n);
            assertEquals("7", Sw.resolveClient(n, "7", false), n);
            assertEquals(Sw.resolve(n, null, true), Sw.resolveClient(n, null, true), n);
            assertEquals(Sw.DEFAULTS.get(n), Sw.resolve(n, null, false), n + ": the depot keeps its own");
            assertTrue(!Sw.CLIENT_DEFAULTS.containsKey(n) && !Sw.SURVIVAL_ONLY.contains(n), n);
        }
    }

    @Test void defaultsAreWellFormed() {
        for (var e : Sw.DEFAULTS.entrySet()) {
            assertTrue(e.getKey().matches("MCB_[A-Z0-9_]+"), e.getKey());
            assertFalse(e.getValue().isEmpty() || "off".equals(e.getValue()), e.getKey());
        }
        // the numeric ones are parsed with Integer.parseInt when the class loads: a bad value would stop the bot
        for (String k : new String[] {"MCB_ATTACH_PEN", "MCB_ATTACH_MINH", "MCB_CLIMBH", "MCB_LEVEL"})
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
    @org.junit.jupiter.api.Test
    void aClientSurvivalLaunchBuildsAsTheClientAndTakesOnlyTheFightingSwitches() {
        for (String n : new String[] {"MCB_CLEARSTOCK", "MCB_PUTSPARE", "MCB_TREEFELL", "MCB_LEVEL", "MCB_LEFTCLEAR", "MCB_OOSMEMO", "MCB_SWIM", "MCB_LAVAGUARD"}) {
            org.junit.jupiter.api.Assertions.assertEquals(Sw.resolveClient(n, null, false), Sw.resolveClientSurvival(n, null, false), n);
            org.junit.jupiter.api.Assertions.assertEquals("1", Sw.resolveClientSurvival(n, "1", false), n);
        }
        for (String n : new String[] {"MCB_HOTFLOOR", "MCB_DECAYSTAND", "MCB_TOOLWORK", "MCB_FIGHT", "MCB_CREEPER", "MCB_EAT_HP"})
            org.junit.jupiter.api.Assertions.assertNotNull(Sw.resolveClientSurvival(n, null, false), n);
    }

}
