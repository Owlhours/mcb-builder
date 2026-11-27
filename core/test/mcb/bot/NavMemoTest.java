package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.Random;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The route search remembers footing answers for one search (Nav: stand16, hang, the landing level of a column).
 * Remembering must never change a search: on made-up tall sites (stone, slabs, ladders, scaffolding, gaps) the same
 * questions, asked with and without the memo, give the same answer, route, cost and number of cells expanded.
 */
class NavMemoTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static final int[] KINDS = {SimplePalette.STONE, SimplePalette.SLAB_BOTTOM, SimplePalette.SLAB_TOP, SimplePalette.LADDER_NORTH,
        SimplePalette.SCAFFOLDING, SimplePalette.GLASS, SimplePalette.TORCH, SimplePalette.LANTERN, SimplePalette.PLANKS};

    static Grid randomSite(Random r) {
        int sx = 10, sy = 24, sz = 10;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        // floors at random heights with holes, columns, ladders on the columns' sides
        for (int y = 1; y < sy; y++) {
            double fill = y % 4 == 0 ? 0.7 : 0.12;
            for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++)
                if (r.nextDouble() < fill) g.set(x, y, z, KINDS[r.nextInt(KINDS.length)]);
        }
        return g;
    }

    static String run(Grid g, boolean memo, int sx, int sy, int sz, int gx, int gy, int gz, boolean temp) {
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.footMemoOff = !memo;
        boolean ok = nav.search(sx, sy, sz, gx, gy, gz, 50000, temp ? (x, y, z) -> (x + z) % 3 != 0 : null);
        int[] p = java.util.Arrays.copyOf(nav.path, nav.length * 3);
        return ok + " len=" + nav.length + " cost=" + (ok ? nav.goalCost : -1) + " expanded=" + nav.expanded + " exhausted=" + nav.exhausted
            + " path=" + java.util.Arrays.toString(p);
    }

    @Test void sameSearchWithAndWithoutTheMemo() {
        Random r = new Random(20261127);
        int found = 0;
        for (int site = 0; site < 40; site++) {
            Grid g = randomSite(r);
            for (int q = 0; q < 25; q++) {
                int sx = r.nextInt(10), sz = r.nextInt(10), gx = r.nextInt(10), gz = r.nextInt(10);
                int sy = 1 + r.nextInt(20), gy = 1 + r.nextInt(20);
                boolean temp = r.nextBoolean();
                String a = run(g, true, sx, sy, sz, gx, gy, gz, temp), b = run(g, false, sx, sy, sz, gx, gy, gz, temp);
                assertEquals(b, a, "site " + site + " question " + q);
                if (a.startsWith("true")) found++;
            }
        }
        // (the made-up sites must give the search real work: many questions have a route)
        org.junit.jupiter.api.Assertions.assertTrue(found > 100, "routes found: " + found);
    }

    @Test void oneNavAskedTwiceGivesTheSameAnswer() {
        // the memo of one search must not leak into the next one on a changed grid
        Random r = new Random(7);
        Grid g = randomSite(r);
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.search(1, 1, 1, 8, 12, 8, 50000, (x, y, z) -> true);
        for (int y = 1; y < 24; y++) g.set(5, y, 5, SimplePalette.AIR);
        g.set(5, 1, 5, SimplePalette.STONE);
        boolean ok = nav.search(5, 2, 5, 8, 12, 8, 50000, (x, y, z) -> true);
        int[] p = java.util.Arrays.copyOf(nav.path, nav.length * 3);
        Nav fresh = new Nav(g, new IntOpenHashSet());
        fresh.footMemoOff = true;
        assertEquals(fresh.search(5, 2, 5, 8, 12, 8, 50000, (x, y, z) -> true), ok);
        assertArrayEquals(java.util.Arrays.copyOf(fresh.path, fresh.length * 3), p);
        assertEquals(fresh.expanded, nav.expanded);
    }
}
