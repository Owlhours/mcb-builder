package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The way down from a rim does not go past running water when a dry way down is a few steps longer. */
class NavStreamDropTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** x of the first drop from a rim (feet 4, z 4..5) to the ground (feet 2, z 3), a channel at z 2, y 3 along x 1..6 beside it. */
    private static int dropX(int inChannel) {
        int sx = 13, sy = 8, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 3, SimplePalette.AIR);
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) {
            g.set(x, 1, z, SimplePalette.STONE);
            if (z >= 4) { g.set(x, 2, z, SimplePalette.STONE); g.set(x, 3, z, SimplePalette.STONE); }
            if (z <= 2) for (int y = 2; y <= 6; y++) g.set(x, y, z, SimplePalette.STONE);
            if (z == 2 && x >= 1 && x <= 6) g.set(x, 3, z, inChannel);
        }
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.streamCost = Nav.C_STREAM;
        assertTrue(nav.search(3, 4, 4, 2, 2, 3, 200000, (x, y, z) -> false), "a way down");
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == Nav.DROP) return nav.path[k * 3];
        return -1;
    }

    @Test void straightDownBesideAStillSource() { assertTrue(dropX(SimplePalette.WATER) <= 3); }

    @Test void roundTheEndOfRunningWater() {
        int x = dropX(SimplePalette.WATER_FLOW);
        assertTrue(x >= 7 || x < 1, "dropped at x " + x);
    }

    /** Cells of running water stepped into on level ground, from (1,2,1) to (9,2,1): thin water at x 5 for z 0..3, dry at z 4. */
    private static int wet(int streamCost) {
        int sx = 11, sy = 6, sz = 5;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 1, SimplePalette.AIR);
        for (int x = 0; x < sx; x++) for (int z = 0; z < sz; z++) g.set(x, 1, z, SimplePalette.STONE);
        for (int z = 0; z < 4; z++) g.set(5, 2, z, SimplePalette.WATER_FLOW);
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.streamCost = streamCost;
        assertTrue(nav.search(1, 2, 1, 9, 2, 1, 200000, (x, y, z) -> false), "a way across");
        int n = 0;
        for (int k = 0; k < nav.length; k++) if (g.get(nav.path[k * 3], nav.path[k * 3 + 1], nav.path[k * 3 + 2]) == SimplePalette.WATER_FLOW) n++;
        return n;
    }

    @Test void roundTheStreamOnTheLevel() { assertTrue(wet(Nav.C_STREAM) == 0); }

    @Test void theOwnWalkerWadesAsBefore() { assertTrue(wet(0) == 1); }

    /** A river two wide across a plain, 64 x 64: is a way over it found, with nothing put up. */
    @Test void throughTheRiverWhenLookingRoundItUsesUpTheBudget() {
        int n = 64, sy = 16;
        Grid g = new Grid(0, 0, 0, n, sy, n, new char[n * sy * n], 1, 1, 1, 1, SimplePalette.AIR);
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) {
            g.set(x, 0, z, SimplePalette.STONE);
            if (x == 32 || x == 33) g.set(x, 1, z, SimplePalette.WATER_FLOW);
        }
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.streamCost = Nav.C_STREAM;
        assertTrue(nav.search(29, 1, 32, 36, 1, 32, 20000, (x, y, z) -> false), "a way through");
        assertTrue(nav.streamCost == Nav.C_STREAM && nav.goalCost >= Nav.C_STREAM, "the way counts as one through a stream");
    }
}
