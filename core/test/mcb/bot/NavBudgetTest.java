package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class NavBudgetTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static Grid site() {
        int sx = 9, sy = 6, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    static Nav newNav() {
        return new Nav(site(), new IntOpenHashSet());
    }

    static boolean distant(Nav nav, int budget) {
        return nav.search(1, 1, 1, 7, 1, 7, budget, (x, y, z) -> false);
    }

    @Test void tinyBudgetsReturnFalseForDistantGoal() {
        for (int budget : new int[] {1, 2, 3, 4}) {
            Nav nav = newNav();
            assertFalse(distant(nav, budget));
        }
    }

    @Test void tinyBudgetReturnsFalseAcrossDistantCornerPairs() {
        int[][] pairs = {
            {1, 1, 7, 7},
            {7, 1, 1, 7},
            {1, 7, 7, 1},
            {7, 7, 1, 1}
        };
        for (int[] p : pairs) {
            Nav nav = newNav();
            assertFalse(nav.search(p[0], 1, p[1], p[2], 1, p[3], 2, (x, y, z) -> false));
        }
    }

    @Test void restrictedMovementStillStopsCleanlyUnderTinyBudget() {
        for (int budget : new int[] {1, 2, 4}) {
            Nav nav = newNav();
            nav.towersOn = false;
            nav.gapOn = false;
            nav.maxFall16 = 56;
            assertFalse(distant(nav, budget));
        }
    }

    @Test void failedTinySearchLeavesNavReusable() {
        Nav nav = newNav();
        assertFalse(distant(nav, 1));
        assertFalse(distant(nav, 2));
        assertTrue(distant(nav, 100000));
        int k = (nav.length - 1) * 3;
        assertEquals(7, nav.path[k]);
        assertEquals(1, nav.path[k + 1]);
        assertEquals(7, nav.path[k + 2]);
    }

    @Test void tinyBudgetResultIsDeterministicAcrossFreshSearches() {
        for (int budget : new int[] {1, 2, 3, 4}) {
            Nav first = newNav();
            Nav second = newNav();
            boolean a = distant(first, budget);
            boolean b = distant(second, budget);
            assertFalse(a);
            assertFalse(b);
            assertEquals(a, b);
        }
    }
}
