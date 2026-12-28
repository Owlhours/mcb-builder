package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A drop picked up in a pass that must not put anything up leaves that rule in force (MCB_NSNKEEP). */
class DropNoScaffoldTest {
    private static final Map<String, Integer> DEFAULTS = new java.util.HashMap<>();
    @BeforeAll static void tables() {
        SimplePalette.install();
        DEFAULTS.putAll(StateInfo.defaults);
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the palette has two of them)
    }
    @AfterAll static void untables() { StateInfo.defaults.keySet().retainAll(DEFAULTS.keySet()); }

    /** Flat ground, one stone lying at (3, 2, 5): picked up by standing on it. */
    static final class Drop extends WaterCellTest.World {
        int[] lying = {3, 2, 5, SimplePalette.I_STONE, 1};
        Drop() { super(1, (char) SimplePalette.STONE, 0.5, 2, 5.5); }
        @Override public int[] lyingItems(double r) { return lying; }
        @Override public void tick() {
            super.tick();
            if (lying.length > 0 && Math.floor(x) == lying[0] && Math.floor(z) == lying[2]) { put(30, lying[3], lying[4]); lying = new int[0]; }
        }
    }

    static boolean ruleAfterPickUp(boolean before, boolean keep) {
        Drop c = new Drop();
        Target t = new Target(new mcb.schem.Schem(1, 1, 1, new char[] {(char) SimplePalette.STONE}));
        Grid g = new Grid(0, 2, 0, 1, 1, 1, t.ids, 12, 12, 12, 12, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(t, 0, 2, 0, Map.of());
        Site.Stock s = new Site.Stock(SimplePalette.I_AIR, 0, 0, 2, 5, 0);
        s.ax = 0; s.ay = 2; s.az = 5; s.px = 0.5; s.py = 2; s.pz = 5.5;
        site.looseStates = java.util.Arrays.stream(site.looseStates).distinct().toArray();
        site.stock.add(s);
        Builder b = new Builder(c, g, site, new WaterCellTest.Rulebook(c), Rules.client(48));
        for (int k = 0; k < 5; k++) b.tick();
        b.nsnKeep = keep;
        b.noScaffoldNav = before;
        b.lastCollect = -1000;
        assertTrue(b.collectDrops(SimplePalette.I_STONE));
        assertEquals(1, c.count(SimplePalette.I_STONE));
        return b.noScaffoldNav;
    }

    @Test void theRuleStaysInForce() {
        assertEquals(true, ruleAfterPickUp(true, true));
        assertEquals(false, ruleAfterPickUp(false, true));
        assertEquals(false, ruleAfterPickUp(true, false), "switch off: as before");
    }
}
