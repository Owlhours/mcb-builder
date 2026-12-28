package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A question that ran dry before the bot's first breath (Moves.breathe sets nav.swimUp) is searched anew after it: the
 *  way out of the water onto a bank one block up is offered only from then on. */
class NavSwimMemoTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** solid rock but for: a low niche (3,2..3,4), a pool two deep beside it (4,1..2,4), a bank one up behind it (5,3,4) */
    static Nav nav() {
        int n = 9, h = 6;
        Grid g = new Grid(0, 1, 0, n, h, n, new char[n * h * n], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = 0; x < n; x++) for (int y = 1; y <= h; y++) for (int z = 0; z < n; z++) g.set(x, y, z, SimplePalette.STONE);
        g.set(3, 2, 4, SimplePalette.AIR); g.set(3, 3, 4, SimplePalette.AIR);
        g.set(4, 1, 4, SimplePalette.WATER); g.set(4, 2, 4, SimplePalette.WATER);
        for (int y = 3; y <= 5; y++) { g.set(4, y, 4, SimplePalette.AIR); g.set(5, y, 4, SimplePalette.AIR); }
        g.swimOn = true;
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.towersOn = false; nav.gapOn = false; nav.startH = 0;
        return nav;
    }

    static void ask(Nav nav, Nav.CellRule rule) {
        assertFalse(nav.search(3, 2, 4, 5, 3, 4, 100000, rule), "before the first breath: no way");
        assertTrue(nav.exhausted, "ran dry");
        nav.swimUp = true;
        assertTrue(nav.search(3, 2, 4, 5, 3, 4, 100000, rule), "after it: out by the bank");
    }

    @Test void dryPocket() {
        assumeTrue(Nav.DRY && !Nav.SWIM_UP && !Grid.WATERMOVE);
        Nav nav = nav(); nav.dryAsk = true;
        long stores = Nav.dryStores;
        ask(nav, null);
        assertTrue(Nav.dryStores > stores, "a pocket was kept");
    }

    @Test void replay() {
        assumeTrue(Nav.QM && !Nav.SWIM_UP && !Grid.WATERMOVE);
        Nav nav = nav(); nav.q2memo = true;
        long stores = Nav.rplStores;
        ask(nav, (x, y, z) -> false);
        assertTrue(Nav.rplStores > stores, "a replay was kept");
    }
}
