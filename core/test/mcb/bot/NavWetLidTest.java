package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** WET_LID: afloat in a pool under a lid, a bank one up beside: the lid is broken from the water. */
class NavWetLidTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** solid rock but for a pool two deep (4,1..2,4), air over it, the bank (5,3,4); glass two over the water */
    static Grid grid;
    static Nav nav(int water, boolean lid) {
        int n = 9, h = 6;
        Grid g = new Grid(0, 1, 0, n, h, n, new char[n * h * n], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = 0; x < n; x++) for (int y = 1; y <= h; y++) for (int z = 0; z < n; z++) g.set(x, y, z, SimplePalette.STONE);
        g.set(4, 1, 4, SimplePalette.WATER); g.set(4, 2, 4, water);
        for (int y = 3; y <= 5; y++) { g.set(4, y, 4, SimplePalette.AIR); g.set(5, y, 4, SimplePalette.AIR); }
        if (lid) g.set(4, 4, 4, SimplePalette.GLASS);
        g.swimOn = true; grid = g;
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.towersOn = false; nav.gapOn = false; nav.startH = -1;
        return nav;
    }
    static boolean out(Nav v) { return v.search(4, 2, 4, 5, 3, 4, 100000, null); }

    @Test void theLidIsBroken() {
        assumeTrue(Nav.WET_LID && Grid.WATERMOVE);
        Nav v = nav(SimplePalette.WATER, true);
        v.mine = (x, y, z) -> x == 4 && y == 4 && z == 4 ? 50 : -1;
        assertTrue(out(v));
        assertEquals(Nav.MINE, v.move[1]);
    }
    @Test void notWithoutAMineRule() { assertFalse(out(nav(SimplePalette.WATER, true))); }
    @Test void notWhereItMayNotBeBroken() { Nav v = nav(SimplePalette.WATER, true); v.mine = (x, y, z) -> -1; assertFalse(out(v)); }
    @Test void noBreakingWithoutALid() {
        assumeTrue(Grid.WATERMOVE);
        Nav v = nav(SimplePalette.WATER, false);
        v.mine = (x, y, z) -> 50;
        assertTrue(out(v));
        assertEquals(Nav.SWIM, v.move[1]);
    }
    /** the lid with something in the cell over it, or beside it (one row up from the bank's head) */
    static boolean outWith(int x, int y, int z, int what) {
        Nav v = nav(SimplePalette.WATER, true);
        grid.set(x, y, z, what);
        v.mine = (a, b, c) -> a == 4 && b == 4 && c == 4 ? 50 : -1;
        return out(v);
    }
    @Test void notWithWaterOrLavaOverIt() {
        for (int f : new int[] {SimplePalette.WATER, SimplePalette.WATER_FLOW, SimplePalette.LAVA}) assertFalse(outWith(4, 5, 4, f), "over " + f);
    }
    @Test void notWithWaterOrLavaBesideIt() {
        for (int f : new int[] {SimplePalette.WATER, SimplePalette.WATER_FLOW, SimplePalette.LAVA}) assertFalse(outWith(3, 4, 4, f), "beside " + f);
    }
    @Test void notWithSandOverIt() {
        assumeTrue(Nav.WET_LID && Grid.WATERMOVE);
        assertTrue(outWith(4, 5, 4, SimplePalette.DIRT));   // a block that stays up does not matter
        StateInfo.gravity[SimplePalette.DIRT] = true;
        try { assertFalse(outWith(4, 5, 4, SimplePalette.DIRT)); } finally { StateInfo.gravity[SimplePalette.DIRT] = false; }
    }
}
