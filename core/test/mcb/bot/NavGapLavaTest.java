package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** With fall damage on, no gap jump over lava (nor with lava behind the landing), and no stand on a narrow top beside a drop into it.
 *  (The made-up palette has no lava: its lantern stands for it.) */
class NavGapLavaTest {
    static final int LAVA = SimplePalette.LANTERN;
    static byte wasTop, wasAny, wasBottom;
    static boolean wasThrough, wasNoCollision;

    @BeforeAll static void tables() {
        SimplePalette.install();
        wasTop = StateInfo.colTop[LAVA]; wasAny = StateInfo.anyTop[LAVA]; wasBottom = StateInfo.anyBottom[LAVA];
        wasThrough = StateInfo.walkThrough[LAVA]; wasNoCollision = StateInfo.noCollision[LAVA];
        StateInfo.colTop[LAVA] = StateInfo.anyTop[LAVA] = StateInfo.anyBottom[LAVA] = 0;
        StateInfo.lava[LAVA] = StateInfo.fluid[LAVA] = StateInfo.noCollision[LAVA] = true;
        guard(true);
    }
    @AfterAll static void restore() {
        StateInfo.colTop[LAVA] = wasTop; StateInfo.anyTop[LAVA] = wasAny; StateInfo.anyBottom[LAVA] = wasBottom;
        StateInfo.lava[LAVA] = StateInfo.fluid[LAVA] = StateInfo.hazard[LAVA] = false;
        StateInfo.walkThrough[LAVA] = wasThrough; StateInfo.noCollision[LAVA] = wasNoCollision;
    }
    /** the tables as BlockFacts fills them with MCB_LAVAGUARD, or without it */
    static void guard(boolean on) { StateInfo.walkThrough[LAVA] = !on; StateInfo.hazard[LAVA] = on; }

    /** Two floors (feet at 4) with two open columns between them and one beyond the second; below those, at level 2, the given blocks. */
    static boolean across(int between, int beyond) {
        int sx = 9, sy = 9, sz = 1;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 1, 1, 1, 1, SimplePalette.STONE);
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) {
            boolean lane = z == 0 && x >= 0 && x < sx;
            for (int y = 1; y < g.y0 + g.ny; y++) g.set(x, y, z, !lane || y == 1 ? SimplePalette.STONE : SimplePalette.AIR);
        }
        for (int x = 0; x < sx; x++) {
            boolean floor = x <= 2 || x == 5;
            g.set(x, 2, 0, floor ? SimplePalette.STONE : x < 5 ? between : beyond);
            if (floor) g.set(x, 3, 0, SimplePalette.STONE);
        }
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.maxFall16 = 56;
        nav.gapOn = true;
        if (!nav.search(1, 4, 0, 5, 4, 0, 100000, null)) return false;
        int gaps = 0;
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == Nav.GAP) gaps++;
        assertEquals(1, gaps);
        return true;
    }

    @Test void aJumpOverAHarmlessDrop() { assertTrue(across(SimplePalette.AIR, SimplePalette.AIR)); }

    @Test void notOverLava() {
        assertFalse(across(LAVA, SimplePalette.AIR));
        guard(false);
        try { assertFalse(across(LAVA, SimplePalette.AIR), "lava that counts as walked through"); } finally { guard(true); }
    }

    @Test void notWithLavaBehindTheLanding() { assertFalse(across(SimplePalette.AIR, LAVA)); }

    /** Along a row of closed gates (a top half a block up, a quarter wide), three above the ground beside it. */
    static boolean alongGates(int beside, int over) {
        int sx = 7, sy = 9, sz = 3;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 1, 1, 1, 1, SimplePalette.STONE);
        for (int x = 0; x < sx; x++) {
            boolean end = x < 2 || x > 4;
            for (int y = 1; y <= 3; y++) g.set(x, y, 1, SimplePalette.STONE);
            g.set(x, 4, 1, end ? SimplePalette.STONE : SimplePalette.GATE_SHUT);
            for (int z = 0; z < 3; z += 2) { g.set(x, 2, z, beside); g.set(x, 3, z, over); }
        }
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.maxFall16 = 56;
        nav.gapOn = false;
        return nav.search(0, 5, 1, 6, 5, 1, 100000, null);
    }

    @Test void noNarrowTopBesideLava() {
        assertTrue(alongGates(SimplePalette.STONE, SimplePalette.AIR));
        assertFalse(alongGates(LAVA, SimplePalette.AIR));
        assertTrue(alongGates(LAVA, SimplePalette.SLAB_BOTTOM), "a slab covers the lava");
    }
}
