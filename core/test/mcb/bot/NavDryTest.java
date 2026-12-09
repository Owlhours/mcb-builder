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

/**
 * MCBX_PFDRY (dry pockets) with a "special" start: a start cell the bot cannot stand in by the grid (stand16 &lt; 0: on a
 * ladder; or, with a fall limit, a narrow-exposed stand) while the caller says it stands there (startH = 0, as
 * Moves.wayOut / plainWayOut do). Such a pocket does not hold its start cell. The same plain question is asked twice,
 * and between the two asks the start cell becomes a stop cell (Moves adds learned path nodes to exitNodes, the stopAt /
 * thoughtNodes set). The search without pockets answers "found" at once (search0 tests the start, the first node popped,
 * against stopAt), so the pocket must not answer (review 12-09 of set F, defect 1).
 *
 * Meaningful only with MCBX_PFDRY set in the environment of the test JVM (the switch is read once, at class load):
 * MCBX_PFDRY=check makes the old code throw ("a pocket said no way"), MCBX_PFDRY=1 makes it answer false. Without the
 * switch the tests are skipped. Run: MCBX_PFDRY=check tools/test.sh core
 */
class NavDryTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static Grid grid(int sy) {
        int sx = 9, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    static void column(Grid g, int x, int z, int y0, int y1, int s) { for (int y = y0; y <= y1; y++) g.set(x, y, z, s); }

    /** asks the plain question twice from (sx,sy,sz) to (1,1,1); the start becomes a stop cell in between */
    static void askTwice(Grid g, Nav nav, int sx, int sy, int sz) {
        nav.dryAsk = true; nav.towersOn = false; nav.startH = 0;
        nav.stopAt = new IntOpenHashSet();
        long stores = Nav.dryStores;
        // first ask: shut in, the search runs dry and the pocket is kept
        assertFalse(nav.search(sx, sy, sz, 1, 1, 1, 100000, null), "first ask: no way out");
        assertTrue(nav.exhausted, "first ask: ran dry");
        assertEquals(stores + 1, Nav.dryStores, "first ask: a pocket was stored");
        // the start cell is learned as a place with a known way out
        nav.stopAt.add(g.idx(sx, sy, sz));
        Nav fresh = new Nav(g, new IntOpenHashSet());
        fresh.towersOn = false; fresh.startH = 0; fresh.maxFall16 = nav.maxFall16; fresh.stopAt = nav.stopAt;
        assertTrue(fresh.search(sx, sy, sz, 1, 1, 1, 100000, null), "without pockets: the start is a stop cell, found");
        // second ask: must give the same answer (old code: MCBX_PFDRY=check throws here, MCBX_PFDRY=1 answers false)
        assertTrue(nav.search(sx, sy, sz, 1, 1, 1, 100000, null), "second ask with the start in stopAt");
        assertEquals(g.idx(sx, sy, sz), nav.reached);
    }

    /** (a) the bot hangs in a walled 1x1 ladder shaft */
    @Test void ladderShaftStartBecomesStopCell() {
        assumeTrue(Nav.DRY, "MCBX_PFDRY not set: nothing to test");
        Grid g = grid(6);
        for (int y = 1; y <= 6; y++) { g.set(3, y, 4, SimplePalette.STONE); g.set(5, y, 4, SimplePalette.STONE); g.set(4, y, 3, SimplePalette.STONE); g.set(4, y, 5, SimplePalette.STONE); }
        column(g, 4, 4, 1, 4, SimplePalette.LADDER_SOUTH);
        assertTrue(g.stand16(4, 3, 4) < 0, "the start is a ladder cell, no stand");
        assertTrue(g.hang(4, 3, 4), "the bot hangs at the start");
        askTwice(g, new Nav(g, new IntOpenHashSet()), 4, 3, 4);
    }

    /** (b) capped env: a stand on a narrow post top (a fence) beside a drop deeper than the fall limit */
    @Test void narrowExposedStandBecomesStopCell() throws Exception {
        assumeTrue(Nav.DRY, "MCBX_PFDRY not set: nothing to test");
        // a fence-like post: SimplePalette has none, so the chest state is made one for this test (and put back)
        int P = SimplePalette.CHEST;
        byte ct = StateInfo.colTop[P], at = StateInfo.anyTop[P];
        float[] ol = StateInfo.outline[P];
        try {
            StateInfo.colTop[P] = 24; StateInfo.anyTop[P] = 24;
            StateInfo.outline[P] = new float[] {0.375f, 0, 0.375f, 0.625f, 1.5f, 0.625f};
            resetTables();
            Grid g = grid(8);
            column(g, 4, 4, 1, 4, SimplePalette.STONE);
            g.set(4, 5, 4, P);
            // walls on three sides of the stand; a 1x1 pit (floor at y=1, 5 blocks down) on the fourth
            column(g, 3, 4, 1, 8, SimplePalette.STONE); column(g, 4, 3, 1, 8, SimplePalette.STONE); column(g, 4, 5, 1, 8, SimplePalette.STONE);
            column(g, 6, 4, 1, 8, SimplePalette.STONE); column(g, 5, 3, 1, 8, SimplePalette.STONE); column(g, 5, 5, 1, 8, SimplePalette.STONE);
            assertEquals(8, g.stand16(4, 6, 4), "on the post top");
            Nav nav = new Nav(g, new IntOpenHashSet());
            nav.maxFall16 = 3 * 16;
            assertTrue(Nav.narrowTop(P), "the post is narrow");
            var ne = Nav.class.getDeclaredMethod("narrowExposed", int.class, int.class, int.class); ne.setAccessible(true);
            assertTrue((Boolean) ne.invoke(nav, 4, 6, 4), "the stand is narrow-exposed (a side drops deeper than the fall limit)");
            askTwice(g, nav, 4, 6, 4);
        } finally {
            StateInfo.colTop[P] = ct; StateInfo.anyTop[P] = at; StateInfo.outline[P] = ol;
            resetTables();
        }
    }

    /** Nav and Grid keep tables made from StateInfo once: made again from the changed (or restored) states */
    static void resetTables() throws Exception {
        for (String f : new String[] {"standCol", "standAny"}) { var fl = Grid.class.getDeclaredField(f); fl.setAccessible(true); fl.set(null, null); }
        var n = Nav.class.getDeclaredField("NARROW"); n.setAccessible(true); n.set(null, null);
    }
}
