package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_SIDEHEAD: a cell broken or cleared into from the side has a block over the head still: no jump from it onto a step. */
class NavSideHeadTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static final int N = 9, H = 6;
    final IntOpenHashSet own = new IntOpenHashSet();
    Grid g;

    /** solid rock but for: a niche (3,2..3,4), the hole to be (4,2..3,4), room on a step one up behind it (5,3..5,4) */
    Nav nav(boolean sideHead) {
        g = new Grid(0, 1, 0, N, H, N, new char[N * H * N], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = 0; x < N; x++) for (int y = 1; y <= H; y++) for (int z = 0; z < N; z++) g.set(x, y, z, SimplePalette.STONE);
        g.set(3, 2, 4, SimplePalette.AIR); g.set(3, 3, 4, SimplePalette.AIR);
        for (int y = 3; y <= 5; y++) g.set(5, y, 4, SimplePalette.AIR);
        Nav nav = new Nav(g, own);
        nav.towersOn = false; nav.gapOn = false; nav.startH = 0; nav.sideHead = sideHead;
        return nav;
    }

    boolean way(Nav nav) { return nav.search(3, 2, 4, 5, 3, 4, 100000, null); }
    static void wall(Nav nav) { nav.mine = (x, y, z) -> x == 4 && y <= 3 ? 10 : -1; }
    void ownBlocks() { for (int y = 2; y <= 3; y++) { g.set(4, y, 4, SimplePalette.DIRT); own.add(g.idx(4, y, 4)); } }

    @Test void noJumpOutOfAHoleBrokenFromTheSide() {
        Nav was = nav(false); wall(was);
        assertTrue(way(was), "off: the jump into the rock overhead is planned");
        Nav nav = nav(true); wall(nav);
        assertFalse(way(nav));
    }

    @Test void noJumpOutOfAPassageClearedFromTheSide() {
        Nav was = nav(false); ownBlocks();
        assertTrue(way(was), "off: the jump into the rock overhead is planned");
        Nav nav = nav(true); ownBlocks();
        assertFalse(way(nav));
    }

    @Test void theJumpStaysWhereTheHeadIsFree() {
        Nav nav = nav(true); wall(nav); g.set(4, 4, 4, SimplePalette.AIR);
        assertTrue(way(nav));
        nav = nav(true); ownBlocks(); g.set(4, 4, 4, SimplePalette.AIR);
        assertTrue(way(nav));
    }
}
