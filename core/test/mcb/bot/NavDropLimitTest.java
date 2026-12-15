package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Drop-cap checks for {@link Nav} on made-up states ({@link SimplePalette}). */
class NavDropLimitTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static Grid site() {
        int sx = 9, sy = 6, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    static Nav nav(Grid g, int maxFall16) {
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.maxFall16 = maxFall16;
        nav.gapOn = false;
        return nav;
    }

    static int moves(Nav nav, byte kind) {
        int n = 0;
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == kind) n++;
        return n;
    }

    static void assertEndsAt(Nav nav, int x, int y, int z) {
        int k = (nav.length - 1) * 3;
        assertEquals(x, nav.path[k]);
        assertEquals(y, nav.path[k + 1]);
        assertEquals(z, nav.path[k + 2]);
    }

    @Test void permitsThreeBlockDropWithinFallCap() {
        Grid g = site();
        g.set(1, 3, 1, SimplePalette.STONE);
        Nav nav = nav(g, 56);
        assertTrue(nav.search(1, 4, 1, 4, 1, 4, 100000, (x, y, z) -> false));
        assertTrue(moves(nav, Nav.DROP) >= 1);
        assertEndsAt(nav, 4, 1, 4);
    }

    @Test void refusesFourBlockDropAboveFallCap() {
        Grid g = site();
        g.set(1, 4, 1, SimplePalette.STONE);
        Nav nav = nav(g, 56);
        assertFalse(nav.search(1, 5, 1, 4, 1, 4, 100000, (x, y, z) -> false));
    }

    @Test void refusesFiveBlockDropAboveFallCap() {
        Grid g = site();
        g.set(1, 5, 1, SimplePalette.STONE);
        Nav nav = nav(g, 56);
        assertFalse(nav.search(1, 6, 1, 4, 1, 4, 100000, (x, y, z) -> false));
    }

    @Test void sameFiveBlockDropIsReachableWithoutFallCap() {
        Grid g = site();
        g.set(1, 5, 1, SimplePalette.STONE);
        Nav nav = nav(g, Nav.NO_FALL_LIMIT);
        assertTrue(nav.search(1, 6, 1, 4, 1, 4, 100000, (x, y, z) -> false));
        assertTrue(moves(nav, Nav.DROP) >= 1);
        assertEndsAt(nav, 4, 1, 4);
    }
}
