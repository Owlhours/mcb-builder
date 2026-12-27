package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_WATERMOVE: a route along a corridor whose floor carries running water (run with MCB_WATERMOVE=1 MCB_FLUIDS=1). */
class NavWadeTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static Grid corridor() {
        int sx = 14, sy = 5, sz = 3;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        g.noWade = true;   // (as in a build that pours; WATERMOVE lifts it for shallow water)
        for (int x = -2; x < 16; x++) for (int y = 1; y <= 4; y++) { g.set(x, y, -1, SimplePalette.GLASS); g.set(x, y, 3, SimplePalette.GLASS); }
        for (int x = 3; x < 14; x++) for (int z = 0; z < 3; z++) g.set(x, 1, z, SimplePalette.WATER_FLOW);
        return g;
    }

    @Test void standsInRunningWater() {
        assumeTrue(Grid.WATERMOVE);
        assertEquals(0, corridor().stand16(5, 1, 1));
    }

    @Test void walksAlongTheStream() {
        assumeTrue(Grid.WATERMOVE);
        Nav nav = new Nav(corridor(), new IntOpenHashSet());
        nav.towersOn = false;
        assertTrue(nav.search(0, 1, 1, 11, 1, 1, 10000, (x, y, z) -> false));
    }
}
