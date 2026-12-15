package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** BRIDGE planning across a chasm, with and without permission to place temporary blocks. */
class NavPillarBridgeTest {
    private static final int START_X = 1;
    private static final int GOAL_X = 15;
    private static final int STAND_Y = 5;
    private static final int PATH_Z = 1;
    private static final int WIDE_CHASM = 8;

    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Plateau at feet height 5, with a bottomless gap of {@code gapWidth} columns in the middle. */
    static Grid site(int gapWidth) {
        int sx = 17, sy = 8, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 3, SimplePalette.AIR);
        int rightStart = 5 + gapWidth;
        for (int x = g.x0; x < g.x0 + g.nx; x++) {
            if (x > 4 && x < rightStart) continue;
            for (int z = g.z0; z < g.z0 + g.nz; z++) {
                for (int y = 1; y <= 4; y++) g.set(x, y, z, SimplePalette.STONE);
            }
        }
        return g;
    }

    static Nav makeNav(Grid g, boolean gaps) {
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.towersOn = false;
        nav.gapOn = gaps;
        return nav;
    }

    static boolean search(Nav nav, boolean allowTemporaryBlocks) {
        return nav.search(START_X, STAND_Y, PATH_Z, GOAL_X, STAND_Y, PATH_Z, 200000,
                (x, y, z) -> allowTemporaryBlocks);
    }

    static int moves(Nav nav, byte kind) {
        int n = 0;
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == kind) n++;
        return n;
    }

    static void assertAtGoal(Nav nav) {
        int k = (nav.length - 1) * 3;
        assertEquals(GOAL_X, nav.path[k]);
        assertEquals(STAND_Y, nav.path[k + 1]);
        assertEquals(PATH_Z, nav.path[k + 2]);
    }

    @Test void walksAcrossWhenThereIsNoChasm() {
        Nav nav = makeNav(site(0), false);
        assertTrue(search(nav, false));
        assertEquals(0, moves(nav, Nav.BRIDGE));
        assertEquals(0, moves(nav, Nav.GAP));
        assertAtGoal(nav);
    }

    @Test void bridgesWideChasmWhenTemporaryBlocksAreAllowed() {
        Nav nav = makeNav(site(WIDE_CHASM), false);
        assertTrue(search(nav, true));
        assertTrue(moves(nav, Nav.BRIDGE) >= WIDE_CHASM);
        assertEquals(0, moves(nav, Nav.GAP));
        assertAtGoal(nav);
    }

    @Test void failsWithoutTemporaryBlocksWhenGapJumpsAreDisabled() {
        Nav nav = makeNav(site(WIDE_CHASM), false);
        assertFalse(search(nav, false));
    }

    @Test void wideChasmCannotBeCrossedByGapJumps() {
        Nav nav = makeNav(site(WIDE_CHASM), true);
        assertFalse(search(nav, false));
    }

    @Test void bridgesWideChasmEvenWhenGapJumpsAreEnabled() {
        Nav nav = makeNav(site(WIDE_CHASM), true);
        assertTrue(search(nav, true));
        assertTrue(moves(nav, Nav.BRIDGE) >= WIDE_CHASM);
        assertEquals(0, moves(nav, Nav.GAP));
        assertAtGoal(nav);
    }
}
