package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** No way through the dry cells that lava poured by the bot is about to run into (507ec583): round them, or none; out of them always. */
class NavKeepOutTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Floor at y = 1 with a trough one deep across it at x = 3..5, z from {@code from} on (its bottom is y = 0). */
    private final Grid g = new Grid(0, 1, 0, 9, 3, 9, new char[243], 2, 2, 2, 2, SimplePalette.STONE);
    private final IntOpenHashSet trough = new IntOpenHashSet();
    private Nav nav(int from) {
        for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) {
            boolean dry = x >= 3 && x <= 5 && z >= from;
            for (int y = g.y0; y < 1; y++) g.set(x, y, z, SimplePalette.STONE);
            g.set(x, 1, z, dry ? 0 : SimplePalette.STONE);
            if (dry) trough.add(g.idx(x, 1, z));
        }
        Nav n = new Nav(g, new IntOpenHashSet());
        n.towersOn = false; n.startH = 0; n.gapOn = false;
        return n;
    }
    private boolean through(Nav n) {
        for (int k = 0; k < n.length; k++) if (trough.contains(g.idx(n.path[3 * k], n.path[3 * k + 1], n.path[3 * k + 2]))) return true;
        return false;
    }

    @Test void theWayLeadsRoundThem() {
        Nav n = nav(1);
        assertTrue(n.search(2, 2, 6, 6, 2, 6, 100000, null));
        assertTrue(through(n), "the short way is through the dry trough");
        n.keepOutOf(trough);
        assertTrue(n.search(2, 2, 6, 6, 2, 6, 100000, null));
        assertFalse(through(n));
    }

    @Test void noWayIsNoWay() {
        Nav n = nav(g.z0);
        assertTrue(n.search(2, 2, 4, 6, 2, 4, 100000, null));
        n.keepOutOf(trough);
        assertFalse(n.search(2, 2, 4, 6, 2, 4, 100000, null));
    }

    @Test void aBotInsideGetsOut() {
        Nav n = nav(g.z0);
        n.keepOutOf(trough);
        assertTrue(n.search(4, 1, 4, 6, 2, 4, 100000, null));
        assertEquals(trough.size(), n.keepOutN());
    }
}
